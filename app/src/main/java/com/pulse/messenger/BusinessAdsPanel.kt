package com.pulse.messenger

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.HistoryImportParser
import com.pulse.messenger.data.ImportedHistoryConversation
import com.pulse.messenger.data.ImportedHistoryMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile



internal data class AdsCampaignRow(
    val id: String, val name: String, val objective: String, val status: String,
    val budgetMinor: Long, val spentMinor: Long, val currency: String
)

@Composable
internal fun AdsCampaignPanel(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    workspace: BusinessProfileUi?,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var campaigns by remember(workspace?.id) { mutableStateOf<List<AdsCampaignRow>>(emptyList()) }
    var selectedId by remember(workspace?.id) { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("Новая кампания") }
    var objective by remember { mutableStateOf("reach") }
    var placement by remember { mutableStateOf("feed") }
    var budget by remember { mutableStateOf("50") }
    var headline by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("https://") }
    var topUp by remember { mutableStateOf("50") }
    val currency = workspace?.currency?.uppercase()?.takeIf { it.matches(Regex("[A-Z]{3}")) } ?: "EUR"

    suspend fun reload() {
        val businessId = workspace?.id ?: return
        busy = true
        val result = gateway.adsCampaignApi(session, JSONObject().put("action", "list_campaigns").put("business_id", businessId))
        busy = false
        val array = result.value?.optJSONArray("campaigns")
        if (result.error != null) onNotice(result.error)
        else campaigns = (0 until (array?.length() ?: 0)).mapNotNull { index ->
            val row = array?.optJSONObject(index) ?: return@mapNotNull null
            AdsCampaignRow(
                row.optString("id"), row.optString("name"), row.optString("objective"), row.optString("status"),
                row.optLong("budget_minor"), row.optLong("spent_minor"), row.optString("currency", currency)
            )
        }
    }
    LaunchedEffect(workspace?.id) { reload() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (workspace == null) {
            Text("Сначала создайте бизнес-профиль: рекламный кабинет привязан к нему.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        BusinessCard("Рекламный баланс") {
            Text("Пополнение проходит через Stripe Checkout. Средства резервируются под рекламные кампании; списание зависит от подтверждённых показов/кликов. Не пополняйте кабинет до проверки налоговых и рекламных требований вашего региона.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(topUp, { topUp = it.filter { ch -> ch.isDigit() }.take(7) }, label = { Text("Сумма пополнения ($currency)") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && (topUp.toLongOrNull() ?: 0L) >= 5, onClick = {
                val amountMinor = ((topUp.toLongOrNull() ?: 0L) * 100L)
                scope.launch {
                    busy = true
                    val result = gateway.createAdsCheckout(session, JSONObject()
                        .put("business_id", workspace.id).put("amount_minor", amountMinor).put("currency", currency)
                        .put("idempotency_key", UUID.randomUUID().toString()))
                    busy = false
                    val url = result.value?.optString("checkout_url").orEmpty()
                    if (result.error != null) onNotice(result.error)
                    else if (!url.startsWith("https://checkout.stripe.com/")) onNotice("Сервер не вернул допустимую ссылку Stripe Checkout.")
                    else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { onNotice("Не удалось открыть Stripe Checkout: ${it.message}") }
                }
            }) { Text(if (busy) "Подготавливаем оплату…" else "Пополнить через Stripe") }
        }
        BusinessCard("Создать рекламную кампанию") {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Название кампании") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("reach", "traffic", "engagement", "conversions").forEach { value ->
                    FilterChip(selected = objective == value, onClick = { objective = value }, label = { Text(value, fontSize = 10.sp) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("feed", "clips", "channels", "communities").forEach { value ->
                    FilterChip(selected = placement == value, onClick = { placement = value }, label = { Text(value, fontSize = 10.sp) })
                }
            }
            OutlinedTextField(budget, { budget = it.filter { ch -> ch.isDigit() }.take(9) }, label = { Text("Общий бюджет ($currency)") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && name.trim().length >= 2 && (budget.toLongOrNull() ?: 0) >= 1, onClick = {
                scope.launch {
                    busy = true
                    val result = gateway.adsCampaignApi(session, JSONObject().put("action", "create_campaign")
                        .put("business_id", workspace.id).put("name", name.trim()).put("objective", objective)
                        .put("currency", currency).put("budget_minor", (budget.toLongOrNull() ?: 0L) * 100L)
                        .put("placements", JSONArray().put(placement)).put("targeting", JSONObject()))
                    busy = false
                    if (result.error != null) onNotice(result.error)
                    else { name = "Новая кампания"; onNotice("Кампания создана в статусе черновика."); reload() }
                }
            }) { Text("Создать черновик") }
        }
        BusinessCard("Креатив для кампании") {
            Text("Сначала выберите кампанию ниже. В этой версии можно добавить текстовый креатив; загрузка изображений и видео на модерацию выполняется через отдельный media pipeline.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(headline, { headline = it.take(90) }, label = { Text("Заголовок") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it.take(2000) }, label = { Text("Текст объявления") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(destination, { destination = it.take(1000) }, label = { Text("HTTPS-ссылка перехода") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && selectedId != null && headline.trim().length >= 2 && destination.startsWith("https://"), onClick = {
                scope.launch {
                    val digest = java.security.MessageDigest.getInstance("SHA-256").digest("${headline.trim()}\n${body.trim()}\n${destination.trim()}".toByteArray(Charsets.UTF_8))
                        .joinToString("") { byte -> "%02x".format(byte) }
                    busy = true
                    val result = gateway.adsCampaignApi(session, JSONObject().put("action", "add_creative")
                        .put("campaign_id", selectedId).put("format", "text").put("headline", headline.trim())
                        .put("body", body.trim()).put("destination_url", destination.trim()).put("creative_sha256", digest))
                    busy = false
                    if (result.error != null) onNotice(result.error)
                    else { headline = ""; body = ""; onNotice("Креатив добавлен. Отправьте кампанию на модерацию.") }
                }
            }) { Text("Добавить креатив") }
        }
        BusinessCard("Мои кампании") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Кампании бизнеса", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(enabled = !busy, onClick = { scope.launch { reload() } }) { Text("Обновить") }
            }
            if (campaigns.isEmpty()) Text("Кампаний пока нет.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            campaigns.forEach { campaign ->
                ElevatedCard(onClick = { selectedId = campaign.id; report = null }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(campaign.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(campaign.status, fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("${campaign.objective} · ${formatMinor(campaign.spentMinor, campaign.currency)} из ${formatMinor(campaign.budgetMinor, campaign.currency)}", fontSize = 11.sp)
                        if (selectedId == campaign.id) Text("Выбрана для добавления креатива", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            TextButton(enabled = !busy, onClick = { scope.launch {
                                busy = true; val r = gateway.adsCampaignApi(session, JSONObject().put("action", "submit_campaign").put("campaign_id", campaign.id)); busy = false
                                onNotice(r.error ?: if (r.value?.optBoolean("ok") == true) "Кампания отправлена на модерацию." else "Кампания не принята на модерацию."); reload()
                            } }) { Text("На модерацию") }
                            TextButton(enabled = !busy && campaign.status in setOf("approved", "paused", "active"), onClick = { scope.launch {
                                val next = if (campaign.status == "active") "paused" else "active"
                                busy = true; val r = gateway.adsCampaignApi(session, JSONObject().put("action", "set_state").put("campaign_id", campaign.id).put("state", next)); busy = false
                                onNotice(r.error ?: if (r.value?.optBoolean("ok") == true) "Статус кампании обновлён." else "Статус кампании не изменён."); reload()
                            } }) { Text(if (campaign.status == "active") "Пауза" else "Запустить") }
                            TextButton(enabled = !busy, onClick = { scope.launch {
                                busy = true; val r = gateway.adsCampaignApi(session, JSONObject().put("action", "campaign_report").put("campaign_id", campaign.id)); busy = false
                                report = r.value?.optJSONObject("report"); onNotice(r.error ?: if (report != null) "Отчёт загружен." else "Отчёт недоступен.")
                            } }) { Text("Отчёт") }
                        }
                    }
                }
            }
            report?.let { value -> SelectionContainer { Text(value.toString(2), fontSize = 10.sp) } }
        }
    }
}
