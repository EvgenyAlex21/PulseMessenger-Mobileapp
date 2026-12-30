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

private data class BusinessHourDraft(val weekday: Int, val opensAt: String, val closesAt: String, val isClosed: Boolean)

private enum class BusinessSuiteTab(val label: String) {
    PROFILE("Бизнес"), PRODUCTS("Каталог"), PAYMENTS("Платежи"), ANALYTICS("Аналитика"), ADS("Реклама"), IMPORT("Импорт истории")
}

@Composable
fun BusinessSuiteScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(BusinessSuiteTab.PROFILE) }
    var workspace by remember { mutableStateOf<BusinessProfileUi?>(null) }
    var products by remember { mutableStateOf<List<BusinessProductUi>>(emptyList()) }
    var quickReplies by remember { mutableStateOf<List<BusinessQuickReplyUi>>(emptyList()) }
    var templates by remember { mutableStateOf<List<BusinessTemplateUi>>(emptyList()) }
    var autoReplies by remember { mutableStateOf<List<BusinessAutoReplyUi>>(emptyList()) }
    var labels by remember { mutableStateOf<List<BusinessLabelUi>>(emptyList()) }
    var assignments by remember { mutableStateOf<List<BusinessAssignmentUi>>(emptyList()) }
    var hours by remember { mutableStateOf((0..6).map { BusinessHourDraft(it, "09:00", "18:00", it == 0 || it == 6) }) }
    var payments by remember { mutableStateOf<List<BusinessPaymentUi>>(emptyList()) }
    var mySubscriptions by remember { mutableStateOf<List<CommerceSubscriptionUi>>(emptyList()) }
    var analytics by remember { mutableStateOf<BusinessAnalyticsUi?>(null) }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var csvToSave by remember { mutableStateOf<String?>(null) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val csv = csvToSave
        csvToSave = null
        if (uri != null && csv != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write("\uFEFF"); it.write(csv) } ?: error("Не удалось записать CSV") } }
                .onSuccess { notice = "CSV-отчёт сохранён." }.onFailure { notice = it.message ?: "Ошибка сохранения CSV." }
        }
    }

    suspend fun refresh() {
        loading = true
        try {
            mySubscriptions = gateway.loadMyCommerceSubscriptions(session).value.orEmpty()
            val loaded = gateway.loadBusinessWorkspace(session)
            workspace = loaded.value
            notice = loaded.error
            val id = loaded.value?.id
            if (id != null) {
                val p = gateway.listBusinessProducts(session, id)
                val q = gateway.listBusinessQuickReplies(session, id)
                val t = gateway.listBusinessTemplates(session, id)
                val a = gateway.listBusinessAutoReplies(session, id)
                val l = gateway.listBusinessLabels(session, id)
                val h = gateway.listBusinessHours(session, id)
                val routing = gateway.listBusinessAssignments(session, id)
                products = p.value.orEmpty(); quickReplies = q.value.orEmpty(); templates = t.value.orEmpty(); autoReplies = a.value.orEmpty(); labels = l.value.orEmpty(); assignments = routing.value.orEmpty()
                val savedHours = h.value.orEmpty().associateBy { it.weekday }
                hours = (0..6).map { day -> savedHours[day]?.let { BusinessHourDraft(day, it.opensAt?.take(5) ?: "09:00", it.closesAt?.take(5) ?: "18:00", it.isClosed) } ?: BusinessHourDraft(day, "09:00", "18:00", day == 0 || day == 6) }
                if (p.error != null || q.error != null || t.error != null || a.error != null || l.error != null || h.error != null || routing.error != null) notice = p.error ?: q.error ?: t.error ?: a.error ?: l.error ?: h.error ?: routing.error
            }
        } finally { loading = false }
    }
    LaunchedEffect(session.userId) { refresh() }
    LaunchedEffect(workspace?.id) {
        val id = workspace?.id ?: return@LaunchedEffect
        payments = gateway.listBusinessPayments(session, id).value.orEmpty()
        analytics = gateway.loadBusinessAnalytics(session, id).value
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Бизнес Pulse", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("Клиенты, платежи, статистика и перенос истории", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { scope.launch { refresh() } }, enabled = !loading) { Icon(Icons.Default.Refresh, contentDescription = "Обновить") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BusinessSuiteTab.entries.forEach { item -> FilterChip(selected = tab == item, onClick = { tab = item }, label = { Text(item.label, fontSize = 11.sp) }) }
        }
        notice?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        if (loading && workspace == null && tab != BusinessSuiteTab.IMPORT) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (tab) {
            BusinessSuiteTab.PROFILE -> BusinessProfilePanel(
                gateway, session, workspace, quickReplies, templates, autoReplies, labels, hours, assignments,
                onAssignmentsChanged = { assignments = it },
                onWorkspaceChanged = { workspace = it; scope.launch { refresh() } },
                onQuickRepliesChanged = { quickReplies = it }, onTemplatesChanged = { templates = it }, onAutoRepliesChanged = { autoReplies = it }, onLabelsChanged = { labels = it }, onHoursChanged = { hours = it },
                onNotice = { notice = it }
            )
            BusinessSuiteTab.PRODUCTS -> BusinessProductsPanel(gateway, session, workspace, products,
                onProductsChanged = { products = it }, onNotice = { notice = it })
            BusinessSuiteTab.PAYMENTS -> BusinessPaymentsPanel(gateway, session, workspace?.id, products, payments, mySubscriptions,
                onPaymentsChanged = { payments = it }, onSubscriptionsChanged = { mySubscriptions = it }, onNotice = { notice = it })
            BusinessSuiteTab.ANALYTICS -> BusinessAnalyticsPanel(analytics, onReload = { days ->
                val id = workspace?.id
                if (id != null) scope.launch { analytics = gateway.loadBusinessAnalytics(session, id, days).value }
            }, onExport = { value -> csvToSave = value; csvLauncher.launch("pulse-business-analytics.csv") })
            BusinessSuiteTab.ADS -> AdsCampaignPanel(gateway, session, workspace, onNotice = { notice = it })
            BusinessSuiteTab.IMPORT -> HistoryImportPanel(gateway, session, onNotice = { notice = it })
        }
    }
}

private data class AdsCampaignRow(
    val id: String, val name: String, val objective: String, val status: String,
    val budgetMinor: Long, val spentMinor: Long, val currency: String
)

@Composable
private fun AdsCampaignPanel(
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

@Composable
private fun BusinessProfilePanel(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    workspace: BusinessProfileUi?,
    quickReplies: List<BusinessQuickReplyUi>,
    templates: List<BusinessTemplateUi>,
    autoReplies: List<BusinessAutoReplyUi>,
    labels: List<BusinessLabelUi>,
    hours: List<BusinessHourDraft>,
    assignments: List<BusinessAssignmentUi>,
    onAssignmentsChanged: (List<BusinessAssignmentUi>) -> Unit,
    onWorkspaceChanged: (BusinessProfileUi?) -> Unit,
    onQuickRepliesChanged: (List<BusinessQuickReplyUi>) -> Unit,
    onTemplatesChanged: (List<BusinessTemplateUi>) -> Unit,
    onAutoRepliesChanged: (List<BusinessAutoReplyUi>) -> Unit,
    onLabelsChanged: (List<BusinessLabelUi>) -> Unit,
    onHoursChanged: (List<BusinessHourDraft>) -> Unit,
    onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember(workspace?.id, workspace?.publicName) { mutableStateOf(workspace?.publicName.orEmpty()) }
    var description by remember(workspace?.id, workspace?.description) { mutableStateOf(workspace?.description.orEmpty()) }
    var email by remember(workspace?.id, workspace?.email) { mutableStateOf(workspace?.email.orEmpty()) }
    var phone by remember(workspace?.id, workspace?.phone) { mutableStateOf(workspace?.phone.orEmpty()) }
    var website by remember(workspace?.id, workspace?.website) { mutableStateOf(workspace?.website.orEmpty()) }
    var timezone by remember(workspace?.id, workspace?.timezone) { mutableStateOf(workspace?.timezone ?: "Europe/Moscow") }
    var currency by remember(workspace?.id, workspace?.currency) { mutableStateOf(workspace?.currency ?: "EUR") }
    var published by remember(workspace?.id, workspace?.isPublished) { mutableStateOf(workspace?.isPublished ?: false) }
    var busy by remember { mutableStateOf(false) }
    var replyShortcut by remember { mutableStateOf("/hello") }
    var replyTitle by remember { mutableStateOf("Приветствие") }
    var replyBody by remember { mutableStateOf("Здравствуйте! Спасибо за обращение. Мы скоро ответим.") }
    var autoReply by remember { mutableStateOf("Сейчас мы не в сети. Оставьте сообщение — мы ответим в рабочее время.") }
    var autoReplyTrigger by remember { mutableStateOf("away") }
    var autoReplyKeyword by remember { mutableStateOf("") }
    var autoReplyFrom by remember { mutableStateOf("") }
    var autoReplyUntil by remember { mutableStateOf("") }
    var autoReplyWeekdays by remember { mutableStateOf((0..6).toSet()) }
    var templateName by remember { mutableStateOf("") }
    var templateBody by remember { mutableStateOf("") }
    var templateLocale by remember { mutableStateOf("ru") }
    var templateCategory by remember { mutableStateOf("utility") }
    var labelName by remember { mutableStateOf("") }
    var labelColor by remember { mutableStateOf("#64748B") }
    var crmName by remember { mutableStateOf("CRM") }
    var crmUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf<CreatedBusinessApiKeyUi?>(null) }
    var chatId by remember { mutableStateOf("") }
    var operatorId by remember { mutableStateOf("") }
    var assignedStatus by remember { mutableStateOf("open") }
    var customerId by remember { mutableStateOf("") }
    var crmConnectionId by remember { mutableStateOf<String?>(null) }
    var crmHealth by remember { mutableStateOf<List<BusinessCrmHealthUi>>(emptyList()) }
    var operatorSkills by remember { mutableStateOf("") }
    var operatorCapacity by remember { mutableStateOf("8") }
    var operatorAvailable by remember { mutableStateOf(true) }
    var requiredSkill by remember { mutableStateOf("") }
    var slaFirstResponseMinutes by remember(workspace?.id) { mutableStateOf("15") }
    var slaResolutionMinutes by remember(workspace?.id) { mutableStateOf("480") }
    var slaBusy by remember { mutableStateOf(false) }
    LaunchedEffect(workspace?.id) {
        val businessId = workspace?.id ?: return@LaunchedEffect
        val policy = gateway.loadBusinessSlaPolicy(session, businessId).value
        if (policy != null) {
            slaFirstResponseMinutes = policy.firstResponseMinutes.toString()
            slaResolutionMinutes = policy.resolutionMinutes.toString()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (workspace == null) {
            Text("Создайте бизнес-профиль", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Профиль объединит каталог, обращения клиентов, операторов, быстрые ответы и аналитику.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Название бизнеса") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(2000) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = { scope.launch { busy = true; val result = gateway.createBusinessWorkspace(session, name, description); busy = false; if (result.value != null) onWorkspaceChanged(result.value) else onNotice(result.error ?: "Ошибка создания профиля") } }, enabled = !busy && name.trim().length >= 2) { Text(if (busy) "Создаём…" else "Создать бизнес-профиль") }
            return@Column
        }
        BusinessCard("Бизнес-профиль и контакты") {
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(2000) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(email, { email = it.take(254) }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it.take(40) }, label = { Text("Телефон") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(website, { website = it.take(500) }, label = { Text("Сайт") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(timezone, { timezone = it.take(80) }, label = { Text("Часовой пояс IANA") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(currency, { currency = it.uppercase().take(3) }, label = { Text("Валюта (EUR/USD/RUB/GBP)") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(published, { published = it }); Text("Публичный бизнес-профиль") }
            Button(onClick = { scope.launch { busy = true; val result = gateway.updateBusinessWorkspace(session, workspace.id, name, description, email, phone, website, timezone, currency, published); busy = false; if (result.value != null) { onWorkspaceChanged(result.value); onNotice("Бизнес-профиль сохранён.") } else onNotice(result.error ?: "Ошибка сохранения") } }, enabled = !busy) { Text(if (busy) "Сохраняем…" else "Сохранить профиль") }
        }
        BusinessCard("График работы · ${timezone}") {
            val dayNames = listOf("Воскресенье", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота")
            hours.sortedBy { it.weekday }.forEach { day ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(dayNames[day.weekday].take(3), modifier = Modifier.width(38.dp), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(day.opensAt, { value -> onHoursChanged(hours.map { if (it.weekday == day.weekday) it.copy(opensAt = value.filter { c -> c.isDigit() || c == ':' }.take(5)) else it }) },
                        enabled = !day.isClosed, label = { Text("С") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(day.closesAt, { value -> onHoursChanged(hours.map { if (it.weekday == day.weekday) it.copy(closesAt = value.filter { c -> c.isDigit() || c == ':' }.take(5)) else it }) },
                        enabled = !day.isClosed, label = { Text("До") }, modifier = Modifier.weight(1f), singleLine = true)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Checkbox(checked = day.isClosed, onCheckedChange = { closed -> onHoursChanged(hours.map { if (it.weekday == day.weekday) it.copy(isClosed = closed) else it }) })
                        Text("Вых.", fontSize = 8.sp)
                    }
                }
            }
            OutlinedButton(onClick = { scope.launch {
                val rows = hours.map { day -> Triple(day.weekday, if (day.isClosed) null else day.opensAt, if (day.isClosed) null else day.closesAt) }
                val result = gateway.saveBusinessHours(session, workspace.id, rows)
                onNotice(result.error ?: "График работы сохранён.")
            } }) { Text("Сохранить график") }
        }
        BusinessCard("Быстрые ответы") {
            val clipboard = LocalClipboardManager.current
            quickReplies.forEach { reply ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${reply.shortcut} — ${reply.title}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(reply.body, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(reply.body)); onNotice("Текст быстрого ответа скопирован.") }) { Text("Копировать") }
                }
            }
            OutlinedTextField(replyShortcut, { replyShortcut = it.take(33) }, label = { Text("Команда, например /hello") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(replyTitle, { replyTitle = it.take(80) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(replyBody, { replyBody = it.take(4000) }, label = { Text("Текст ответа") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedButton(onClick = { scope.launch { val result = gateway.createBusinessQuickReply(session, workspace.id, replyShortcut, replyTitle, replyBody); if (result.value != null) { onQuickRepliesChanged(quickReplies + result.value); onNotice("Быстрый ответ добавлен.") } else onNotice(result.error ?: "Ошибка") } }) { Text("Добавить быстрый ответ") }
        }
        BusinessCard("Шаблоны уведомлений и сообщений") {
            Text("Шаблоны создаются как черновики. Для отправки через Business API статус должен быть подтверждён внешним каналом/провайдером; приложение не выдаёт себе approval автоматически.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            templates.forEach { item ->
                Text("${item.name} · ${item.locale} · ${item.category} · ${item.status}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text(item.body, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
            }
            OutlinedTextField(templateName,{templateName=it.take(100)},label={Text("Название шаблона")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(templateBody,{templateBody=it.take(4000)},label={Text("Текст")},modifier=Modifier.fillMaxWidth(),minLines=2)
            OutlinedTextField(templateLocale,{templateLocale=it.take(16)},label={Text("Язык (например ru-RU)")},modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { listOf("utility","marketing","authentication").forEach { value -> FilterChip(selected=templateCategory==value,onClick={templateCategory=value},label={Text(value,fontSize=10.sp)}) } }
            OutlinedButton(onClick={scope.launch { val result=gateway.createBusinessTemplate(session,workspace.id,templateName,templateLocale,templateBody,templateCategory); if(result.value!=null){onTemplatesChanged(templates+result.value);templateName="";templateBody="";onNotice("Черновик шаблона сохранён.")}else onNotice(result.error?:"Ошибка сохранения шаблона") } },enabled=templateName.isNotBlank()&&templateBody.isNotBlank()) { Text("Сохранить шаблон") }
        }
        BusinessCard("Автоответы") {
            Text("Правила срабатывают только в явно связанных клиентских чатах. Время задаётся в часовом поясе бизнес-профиля. Пустое начало и конец означают отсутствие дополнительного временного ограничения.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            autoReplies.forEach { rule ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Column(Modifier.weight(1f)) {
                        val dayLabels = listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб")
                        val dayText = rule.weekdays.sorted().joinToString(" ") { dayLabels[it] }
                        Text("${when(rule.trigger){"welcome"->"Первое обращение";"away"->"Вне графика";else->"Слово: ${rule.keyword}"}} · ${rule.activeFrom ?: "00:00"}–${rule.activeUntil ?: "24:00"}", fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                        Text("$dayText · ${rule.body}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                    Switch(checked = rule.enabled, onCheckedChange = { enabled -> scope.launch {
                        val changed = gateway.setBusinessAutoReplyEnabled(session, workspace.id, rule.id, enabled)
                        if (changed.value == true) onAutoRepliesChanged(autoReplies.map { if(it.id==rule.id) it.copy(enabled=enabled) else it })
                        else onNotice(changed.error ?: "Не удалось изменить правило")
                    } })
                    IconButton(onClick = { scope.launch {
                        val deleted = gateway.deleteBusinessAutoReply(session, workspace.id, rule.id)
                        if (deleted.value == true) onAutoRepliesChanged(autoReplies.filterNot { it.id==rule.id })
                        else onNotice(deleted.error ?: "Не удалось удалить правило")
                    } }) { Icon(Icons.Default.Delete, contentDescription = "Удалить автоответ") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("welcome" to "Первое обращение", "away" to "Вне графика", "keyword" to "По ключевому слову").forEach { (value, label) ->
                    FilterChip(selected = autoReplyTrigger == value, onClick = { autoReplyTrigger = value }, label = { Text(label, fontSize = 10.sp) })
                }
            }
            if (autoReplyTrigger == "keyword") OutlinedTextField(autoReplyKeyword, { autoReplyKeyword = it.take(100) }, label = { Text("Ключевое слово") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(autoReplyFrom, { autoReplyFrom = it.filter { c -> c.isDigit() || c == ':' }.take(5) }, label = { Text("Активно с (HH:mm)") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(autoReplyUntil, { autoReplyUntil = it.filter { c -> c.isDigit() || c == ':' }.take(5) }, label = { Text("Активно до") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Text("Дни недели (в часовом поясе бизнеса)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб").forEachIndexed { day, label ->
                    FilterChip(selected = day in autoReplyWeekdays, onClick = {
                        autoReplyWeekdays = if (day in autoReplyWeekdays) autoReplyWeekdays - day else autoReplyWeekdays + day
                    }, label = { Text(label, fontSize = 10.sp) })
                }
            }
            OutlinedTextField(autoReply, { autoReply = it.take(4000) }, label = { Text("Текст автоответа") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = { scope.launch {
                val result = gateway.createBusinessAutoReply(session, workspace.id, autoReplyTrigger, autoReplyKeyword, autoReply, true,
                    autoReplyFrom.takeIf { it.isNotBlank() }, autoReplyUntil.takeIf { it.isNotBlank() }, autoReplyWeekdays.toList())
                if (result.value == true) {
                    val latest = gateway.listBusinessAutoReplies(session, workspace.id)
                    onAutoRepliesChanged(latest.value.orEmpty())
                }
                onNotice(result.error ?: "Правило автоответа сохранено.")
            } }, enabled = autoReply.isNotBlank() && autoReplyWeekdays.isNotEmpty() && (autoReplyTrigger != "keyword" || autoReplyKeyword.isNotBlank())) {
                Text("Сохранить правило автоответа")
            }
        }
        BusinessCard("Метки клиентских диалогов") {
            labels.forEach { Text("${it.name}  ${it.color}", fontSize = 12.sp) }
            OutlinedTextField(labelName, { labelName = it.take(40) }, label = { Text("Название метки") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(labelColor, { labelColor = it.take(7) }, label = { Text("Цвет #RRGGBB") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { scope.launch { val result = gateway.createBusinessLabel(session, workspace.id, labelName, labelColor); if (result.value != null) { onLabelsChanged(labels + result.value); labelName = "" } else onNotice(result.error ?: "Ошибка") } }) { Text("Создать метку") }
        }
        BusinessCard("Привязка клиентского чата и маршрутизация") {
            Text("Сначала свяжите чат с бизнес-профилем и укажите ID клиента. Оператор должен быть участником чата; автоответы и Business API действуют только для явно связанных диалогов.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(chatId, { chatId = it.take(36) }, label = { Text("ID чата клиента") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(customerId, { customerId = it.take(36) }, label = { Text("ID клиента") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { scope.launch { val result = gateway.linkBusinessChat(session, workspace.id, chatId.trim(), customerId.trim()); onNotice(result.error ?: "Чат связан с бизнес-профилем.") } }, enabled = chatId.length == 36 && customerId.length == 36) { Text("Связать чат с бизнесом") }
            OutlinedTextField(operatorId, { operatorId = it.take(36) }, label = { Text("ID оператора (пусто — без назначения)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(assignedStatus, { assignedStatus = it.take(12) }, label = { Text("Статус: open/pending/resolved/closed") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(operatorSkills, { operatorSkills = it.take(500) }, label = { Text("Навыки оператора через запятую") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(operatorCapacity, { operatorCapacity = it.filter(Char::isDigit).take(2) }, label = { Text("Максимум открытых обращений (1–50)") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = operatorAvailable, onCheckedChange = { operatorAvailable = it })
                Text("Я доступен для автоматического назначения")
            }
            OutlinedButton(onClick = { scope.launch {
                val skills = operatorSkills.split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
                val result = gateway.setBusinessOperatorProfile(session, workspace.id, skills, operatorCapacity.toIntOrNull() ?: 8, operatorAvailable)
                onNotice(result.error ?: "Профиль маршрутизации оператора сохранён.")
            } }, enabled = operatorCapacity.toIntOrNull()?.let { it in 1..50 } == true) { Text("Сохранить профиль оператора") }
            OutlinedTextField(requiredSkill, { requiredSkill = it.take(40) }, label = { Text("Требуемый навык для автоназначения (необязательно)") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { scope.launch {
                val result = gateway.autoAssignBusinessConversation(session, workspace.id, chatId.trim(), requiredSkill.trim().takeIf { it.isNotBlank() })
                if (result.value != null) {
                    val latest = gateway.listBusinessAssignments(session, workspace.id)
                    if (latest.value != null) onAssignmentsChanged(latest.value)
                    onNotice("Обращение автоматически назначено оператору ${result.value.take(8)}…")
                } else onNotice(result.error ?: "Не удалось назначить оператора")
            } }, enabled = chatId.length == 36) { Text("Автоматически назначить по навыку и загрузке") }
            Button(onClick = { scope.launch {
                val result = gateway.assignBusinessConversation(session, workspace.id, chatId.trim(), operatorId.trim().takeIf { it.isNotBlank() }, assignedStatus, 2)
                if (result.value == true) {
                    val latest = gateway.listBusinessAssignments(session, workspace.id)
                    onAssignmentsChanged(latest.value.orEmpty())
                }
                onNotice(result.error ?: "Обращение обновлено.")
            } }, enabled = chatId.length == 36 && (operatorId.isBlank() || operatorId.length == 36) && assignedStatus in setOf("open","pending","resolved","closed")) { Text("Назначить обращение") }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Очередь обращений", fontWeight=FontWeight.Bold, modifier=Modifier.weight(1f))
                TextButton(onClick={scope.launch { val latest=gateway.listBusinessAssignments(session,workspace.id); if(latest.value!=null) onAssignmentsChanged(latest.value) else onNotice(latest.error?:"Не удалось обновить очередь") }}) { Text("Обновить") }
            }
            if(assignments.isEmpty()) Text("Назначенных обращений пока нет.",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            assignments.forEach { item ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Чат ${item.chatId.take(8)}… · ${item.status}",fontWeight=FontWeight.SemiBold,fontSize=12.sp)
                        Text("Оператор: ${item.operatorId?.take(8) ?: "не назначен"} · приоритет ${item.priority}",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick={chatId=item.chatId;operatorId=item.operatorId.orEmpty();assignedStatus=item.status}) { Text("Изменить") }
                }
                HorizontalDivider()
            }
        }
        BusinessCard("SLA и сроки обработки обращений") {
            Text("Срок первого ответа считается от создания обращения до первого сообщения сотрудника. Срок решения — от создания до статуса «решено/закрыто». Переоткрытие начинает новый срок решения.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(slaFirstResponseMinutes, { slaFirstResponseMinutes = it.filter(Char::isDigit).take(5) },
                label = { Text("Первый ответ, минут (1–10080)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(slaResolutionMinutes, { slaResolutionMinutes = it.filter(Char::isDigit).take(5) },
                label = { Text("Решение, минут (не меньше первого ответа)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(onClick = { scope.launch {
                val first = slaFirstResponseMinutes.toIntOrNull() ?: 0
                val resolution = slaResolutionMinutes.toIntOrNull() ?: 0
                slaBusy = true
                val result = gateway.saveBusinessSlaPolicy(session, workspace.id, first, resolution)
                slaBusy = false
                onNotice(result.error ?: "Политика SLA сохранена. Новые и переоткрытые обращения будут учитывать эти сроки.")
            } }, enabled = !slaBusy && slaFirstResponseMinutes.toIntOrNull()?.let { it in 1..10080 } == true &&
                slaResolutionMinutes.toIntOrNull()?.let { it >= (slaFirstResponseMinutes.toIntOrNull() ?: Int.MAX_VALUE) && it <= 43200 } == true) {
                Text(if (slaBusy) "Сохраняем…" else "Сохранить SLA")
            }
        }
        BusinessCard("CRM и официальный API") {
            Text("CRM webhook включается только после внесения домена в BUSINESS_CRM_ALLOWED_HOSTS в серверном окружении. Для API-ключа задайте только необходимые scopes.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(crmName, { crmName = it.take(100) }, label = { Text("Название CRM") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(crmUrl, { crmUrl = it.take(500) }, label = { Text("HTTPS webhook URL") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { scope.launch { val result = gateway.createBusinessCrmConnection(session, workspace.id, crmName, crmUrl); if (result.value != null) { crmConnectionId = result.value; onNotice("CRM endpoint сохранён выключенным. Сначала добавьте hostname в BUSINESS_CRM_ALLOWED_HOSTS.") } else onNotice(result.error ?: "Не удалось создать CRM connection") } }) { Text("Добавить CRM") }
            crmConnectionId?.let { connectionId ->
                OutlinedButton(onClick = { scope.launch { val result = gateway.setBusinessCrmConnectionEnabled(session, workspace.id, connectionId, true); onNotice(result.error ?: "CRM включена. Доставка возможна только на hostname из server allowlist.") } }) { Text("Активировать CRM после allowlist") }
                OutlinedButton(onClick = { scope.launch {
                    val result = gateway.recordBusinessCrmTestEvent(session, workspace.id, connectionId)
                    onNotice(result.error ?: "Тестовое событие добавлено в очередь доставки CRM.")
                    crmHealth = gateway.loadBusinessCrmHealth(session, workspace.id).value.orEmpty()
                } }) { Text("Отправить тестовое событие") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Состояние CRM", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { scope.launch { val result = gateway.loadBusinessCrmHealth(session, workspace.id); if (result.value != null) crmHealth = result.value else onNotice(result.error ?: "Не удалось получить состояние CRM") } }) { Text("Обновить") }
            }
            crmHealth.forEach { health ->
                Text("${health.connectionName} · ${if (health.enabled) "включена" else "выключена"} · очередь ${health.pendingJobs} · ошибки ${health.failedJobs} · доставлено ${health.sentJobs}", fontSize = 11.sp)
            }
            OutlinedButton(onClick = { scope.launch {
                val result = gateway.retryBusinessCrmFailedJobs(session, workspace.id, 50)
                onNotice(result.error ?: "Повторно поставлено в очередь: ${result.value ?: 0}")
                crmHealth = gateway.loadBusinessCrmHealth(session, workspace.id).value.orEmpty()
            } }) { Text("Повторить неудачные CRM-доставки") }
            Button(onClick = { scope.launch { val result = gateway.createBusinessApiKey(session, workspace.id, listOf("business.read","products.read","messages.send")); if (result.value != null) apiKey = result.value else onNotice(result.error ?: "Не удалось создать API-ключ") } }) { Text("Создать API-ключ") }
            apiKey?.let { key ->
                Text("Скопируйте ключ сейчас. Повторно он не отображается:", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                SelectionContainer { Text(key.token, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun BusinessProductsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, workspace: BusinessProfileUi?, products: List<BusinessProductUi>,
    onProductsChanged: (List<BusinessProductUi>) -> Unit, onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }; var description by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("0.00") }; var type by remember { mutableStateOf("service") }
    var public by remember { mutableStateOf(false) }; var interval by remember { mutableStateOf("month") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (workspace == null) { Text("Сначала создайте бизнес-профиль."); return@Column }
        Text("Каталог товаров и услуг", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        products.forEach { product ->
            BusinessCard(product.title) {
                Text(product.description, fontSize = 11.sp)
                Text("${formatMinor(product.priceMinor, product.currency)} · ${product.productType} · ${if (product.isPublic) "Публичный" else "Скрытый"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        BusinessCard("Новый товар / услуга") {
            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(4000) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, label = { Text("Цена в ${workspace.currency}, например 9.99") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("service","physical","digital","subscription").forEach { value -> FilterChip(selected = type == value, onClick = { type = value }, label = { Text(value) }) }
            }
            if (type == "subscription") Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("week","month","year").forEach { value -> FilterChip(selected = interval == value, onClick = { interval = value }, label = { Text(value) }) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(public, { public = it }); Text("Показывать в публичном каталоге") }
            Button(onClick = {
                val amount = price.replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if (amount == null) { onNotice("Некорректная цена."); return@Button }
                scope.launch {
                    val result = gateway.createBusinessProduct(session, workspace.id, title, description, type, amount, workspace.currency,
                        if (type == "subscription") interval else null, public)
                    if (result.value != null) { onProductsChanged(products + result.value); title = ""; description = ""; onNotice("Товар добавлен.") }
                    else onNotice(result.error ?: "Ошибка создания товара")
                }
            }, enabled = title.isNotBlank()) { Text("Добавить в каталог") }
        }
    }
}

@Composable
private fun BusinessPaymentsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, businessId: String?, ownProducts: List<BusinessProductUi>, payments: List<BusinessPaymentUi>,
    mySubscriptions: List<CommerceSubscriptionUi>, onPaymentsChanged: (List<BusinessPaymentUi>) -> Unit,
    onSubscriptionsChanged: (List<CommerceSubscriptionUi>) -> Unit, onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var publicProducts by remember { mutableStateOf<List<BusinessProductUi>>(emptyList()) }
    var expandedPublicProductId by remember { mutableStateOf<String?>(null) }
    var recipient by remember { mutableStateOf("") }; var tipAmount by remember { mutableStateOf("5.00") }
    var loading by remember { mutableStateOf(false) }
    var countryCode by remember { mutableStateOf("") }
    var creatorTipsEnabled by remember { mutableStateOf(false) }
    var creatorMinTip by remember { mutableStateOf("5.00") }
    var creatorCurrency by remember { mutableStateOf("EUR") }
    var connectBusinessStatus by remember { mutableStateOf<JSONObject?>(null) }
    var connectCreatorStatus by remember { mutableStateOf<JSONObject?>(null) }
    var creatorTiers by remember { mutableStateOf<List<CreatorSubscriptionTierUi>>(emptyList()) }
    var tierTitle by remember { mutableStateOf("") }
    var tierAmount by remember { mutableStateOf("4.99") }
    var tierInterval by remember { mutableStateOf("month") }
    LaunchedEffect(session.userId, businessId) {
        publicProducts = gateway.listPublicCommerceProducts(session).value.orEmpty()
        creatorTiers = gateway.loadCreatorSubscriptionTiers(session, session.userId).value.orEmpty()
        gateway.loadCreatorMonetizationSettings(session).value?.let { creatorTipsEnabled = it.enabled; creatorMinTip = (it.minTipMinor / 100.0).toString(); creatorCurrency = it.currency }
        connectCreatorStatus = gateway.loadStripeConnectStatus(session).value
        connectBusinessStatus = businessId?.let { gateway.loadStripeConnectStatus(session,it).value }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Платежи и коммерция", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text("Оплаты проходят через hosted Stripe Checkout. До настройки Stripe secrets, webhook и налоговых параметров платежи остаются недоступны.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BusinessCard("Подключение выплат Stripe") {
            OutlinedTextField(countryCode, { countryCode = it.uppercase().filter(Char::isLetter).take(2) }, label = { Text("Страна регистрации (ISO 3166-1 alpha-2)") }, modifier = Modifier.fillMaxWidth())
            Text("Для подключения используется Stripe Connect Express. Страну необходимо указать фактическую — приложение её не определяет автоматически.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (businessId != null) {
                val status = connectBusinessStatus
                Text(if(status?.optBoolean("ready")==true) "Выплаты бизнеса подключены." else if(status?.optBoolean("connected")==true) "Аккаунт создан, завершите проверку Stripe." else "Выплаты бизнеса ещё не подключены.", fontSize = 12.sp)
                Button(onClick = { scope.launch {
                    loading = true
                    val result = gateway.createStripeConnectOnboarding(session,countryCode,businessId)
                    loading = false
                    if(result.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(result.value))) else onNotice(result.error?:"Не удалось открыть Stripe Connect")
                } }, enabled = !loading && countryCode.length==2) { Text("Подключить выплаты бизнеса") }
            }
            val creatorStatus = connectCreatorStatus
            Text(if(creatorStatus?.optBoolean("ready")==true) "Выплаты автора подключены." else if(creatorStatus?.optBoolean("connected")==true) "Аккаунт автора требует завершения проверки." else "Личные выплаты автора не подключены.", fontSize = 12.sp)
            Button(onClick = { scope.launch {
                loading = true
                val result = gateway.createStripeConnectOnboarding(session,countryCode,null)
                loading = false
                if(result.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(result.value))) else onNotice(result.error?:"Не удалось открыть Stripe Connect")
            } }, enabled = !loading && countryCode.length==2) { Text("Подключить выплаты автора") }
        }
        BusinessCard("Монетизация автора") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = creatorTipsEnabled, onCheckedChange = { creatorTipsEnabled = it })
                Text("Принимать чаевые")
            }
            OutlinedTextField(creatorMinTip,{creatorMinTip=it.filter{c->c.isDigit()||c=='.'||c==','}.take(12)},label={Text("Минимальные чаевые")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(creatorCurrency,{creatorCurrency=it.uppercase().filter(Char::isLetter).take(3)},label={Text("Валюта (EUR/USD/GBP/RUB)")},modifier=Modifier.fillMaxWidth())
            Button(onClick={
                val minor=creatorMinTip.replace(',','.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if(minor==null){onNotice("Некорректная минимальная сумма.");return@Button}
                scope.launch { val result=gateway.updateCreatorMonetization(session,creatorTipsEnabled,minor,creatorCurrency); if(result.value==true) onNotice("Настройки монетизации сохранены.") else onNotice(result.error?:"Не удалось сохранить") }
            }) { Text("Сохранить настройки") }
        }
        BusinessCard("Подписки на автора") {
            OutlinedTextField(tierTitle,{tierTitle=it.take(80)},label={Text("Название уровня")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(tierAmount,{tierAmount=it.filter{c->c.isDigit()||c=='.'||c==','}.take(12)},label={Text("Цена в $creatorCurrency")},modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=tierInterval=="month",onClick={tierInterval="month"},label={Text("Месяц")})
                FilterChip(selected=tierInterval=="year",onClick={tierInterval="year"},label={Text("Год")})
            }
            Button(onClick={
                val minor=tierAmount.replace(',','.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if(minor==null){onNotice("Некорректная цена уровня.");return@Button}
                scope.launch { val result=gateway.createCreatorSubscriptionTier(session,tierTitle,"",minor,creatorCurrency,tierInterval); if(result.value!=null){tierTitle="";creatorTiers=gateway.loadCreatorSubscriptionTiers(session,session.userId).value.orEmpty();onNotice("Уровень подписки создан.")}else onNotice(result.error?:"Не удалось создать тариф") }
            },enabled=tierTitle.isNotBlank()) { Text("Создать уровень подписки") }
            creatorTiers.forEach { tier ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(tier.title,fontWeight=FontWeight.SemiBold);Text("${formatMinor(tier.amountMinor,tier.currency)} / ${tier.interval}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        BusinessCard("Чаевые автору") {
            OutlinedTextField(recipient, { recipient = it.take(36) }, label = { Text("ID получателя") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(tipAmount, { tipAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, label = { Text("Сумма EUR") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val minor = tipAmount.replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if (minor == null) { onNotice("Некорректная сумма."); return@Button }
                scope.launch { loading = true; val r = gateway.createCommerceCheckout(session,"tip",null,recipient.trim(),minor,"EUR",UUID.randomUUID().toString()); loading = false
                    if (r.value != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.value))) else onNotice(r.error ?: "Платёж не создан") }
            }, enabled = !loading && recipient.matches(Regex("[0-9a-fA-F-]{36}"))) { Text(if (loading) "Создаём checkout…" else "Перейти к оплате чаевых") }
        }
        BusinessCard("Публичный каталог") {
            if (publicProducts.isEmpty()) Text("Публичных товаров пока нет.", fontSize = 12.sp)
            publicProducts.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, fontWeight = FontWeight.SemiBold)
                    Text("${formatMinor(item.priceMinor,item.currency)} · ${item.productType}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        val expanding = expandedPublicProductId != item.id
                        expandedPublicProductId = if (expanding) item.id else null
                        if (expanding) scope.launch {
                            val ownerBusinessId = item.businessId
                            if (ownerBusinessId != null) gateway.recordPublicBusinessView(session, ownerBusinessId, item.id)
                        }
                    }) { Text(if (expandedPublicProductId == item.id) "Скрыть описание" else "Подробнее") }
                    if (expandedPublicProductId == item.id) Text(item.description, fontSize = 12.sp)
                    Button(onClick = { scope.launch { val action=if(item.productType=="subscription") "subscription" else "purchase"; val r=gateway.createCommerceCheckout(session,action,item.id,null,null,item.currency,UUID.randomUUID().toString()); if(r.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.value))) else onNotice(r.error?:"Ошибка оплаты") } }) { Text(if(item.productType=="subscription") "Подписаться" else "Купить") }
                }
                HorizontalDivider()
            }
        }
        BusinessCard("Мои подписки") {
            if (mySubscriptions.isEmpty()) Text("Активных подписок пока нет.", fontSize = 12.sp)
            mySubscriptions.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text("${item.status} · ${item.currentPeriodEnd?.take(10) ?: "дата окончания неизвестна"}${if (item.cancelAtPeriodEnd) " · отмена по окончании периода" else ""}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.canManage && item.status !in setOf("cancelled", "canceled", "unpaid", "incomplete_expired")) {
                        TextButton(onClick = { scope.launch {
                            val update = gateway.setMyCommerceSubscriptionCancellation(session, item.id, !item.cancelAtPeriodEnd)
                            if (update.value != null) {
                                onSubscriptionsChanged(mySubscriptions.map { if(it.id==item.id) it.copy(status=update.value.status,currentPeriodEnd=update.value.currentPeriodEnd,cancelAtPeriodEnd=update.value.cancelAtPeriodEnd) else it })
                                onNotice(if(update.value.cancelAtPeriodEnd) "Подписка отменится по окончании оплаченного периода." else "Автопродление восстановлено.")
                            } else onNotice(update.error ?: "Не удалось изменить подписку")
                        } }) { Text(if(item.cancelAtPeriodEnd) "Возобновить" else "Отменить") }
                    }
                }
            }
        }
        BusinessCard("Платёжные операции бизнеса") {
            if (payments.isEmpty()) Text("Поступивших платежей нет.", fontSize = 12.sp)
            payments.forEach { p ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${formatMinor(p.amountMinor,p.currency)} · ${p.paymentType} · ${p.status}\n${p.createdAt.take(16).replace('T',' ')}", fontSize = 12.sp)
                    if (p.status in setOf("succeeded", "partially_refunded")) {
                        TextButton(onClick = { scope.launch {
                            val result = gateway.requestCommerceRefund(session, p.id)
                            if (result.error == null) {
                                onNotice("Запрос возврата создан. Текущий статус: ${result.value}.")
                                businessId?.let { onPaymentsChanged(gateway.listBusinessPayments(session, it).value.orEmpty()) }
                            } else onNotice(result.error)
                        } }) { Text("Запросить полный оставшийся возврат") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun BusinessAnalyticsPanel(
    analytics: BusinessAnalyticsUi?, onReload: (Int) -> Unit, onExport: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Аналитика бизнеса", fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f)); TextButton(onClick = { onReload(analytics?.days ?: 30) }) { Text("Обновить") } }
        if (analytics == null) Text("Нет данных. Создайте профиль и начните получать обращения и события.", fontSize = 12.sp)
        else {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(7, 30, 90, 365).forEach { period ->
                    FilterChip(selected = analytics.days == period, onClick = { if (analytics.days != period) onReload(period) },
                        label = { Text(when(period) { 7 -> "7 дн."; 30 -> "30 дн."; 90 -> "90 дн."; else -> "Год" }, fontSize = 10.sp) })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Просмотры", analytics.views.toString(), Modifier.weight(1f))
                MetricCard("Обращения", analytics.conversations.toString(), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Решено", analytics.resolved.toString(), Modifier.weight(1f))
                MetricCard("Заказы", analytics.orders.toString(), Modifier.weight(1f))
            }
            MetricCard("Выручка (учтённые успешные платежи)", "${formatMinor(analytics.revenueMinor,analytics.currency)}", Modifier.fillMaxWidth())
            BusinessCard("Конверсия и финансовая сверка") {
                Text("Просмотр → обращение: ${(analytics.viewToConversationRate * 100).formatPercent()}%")
                Text("Обращение → заказ: ${(analytics.conversationToOrderRate * 100).formatPercent()}%")
                Text("Заказ → оплата: ${(analytics.orderToPaidRate * 100).formatPercent()}%")
                Text("Оплачено операций: ${analytics.paidPayments} · Споров: ${analytics.disputes}")
                Text("Возвраты: ${analytics.refundCount} · в обработке ${analytics.refundPending} · ошибки ${analytics.refundFailed}")
                Text("Споры: открыто ${analytics.openDisputes} · выиграно ${analytics.disputesWon} · проиграно ${analytics.disputesLost}")
                Text("Выплаты Connect: ожидают ${analytics.payoutsPending} · оплачены ${analytics.payoutsPaid} · ошибки ${analytics.payoutsFailed}")
                Text("SLA: открыто ${analytics.slaOpenAssignments} · просрочен первый ответ ${analytics.slaFirstResponseBreached} · просрочено решение ${analytics.slaResolutionBreached}")
                Text("Среднее время ответа: ${analytics.slaAverageFirstResponseMinutes.formatPercent()} мин · решения: ${analytics.slaAverageResolutionMinutes.formatPercent()} мин")
                Text("Валовая выручка: ${formatMinor(analytics.grossRevenueMinor, analytics.currency)}")
                Text("Возвраты: ${formatMinor(analytics.refundMinor, analytics.currency)}")
                Text("Чистая выручка: ${formatMinor(analytics.netRevenueMinor, analytics.currency)}")
                if (analytics.payoutRecent.isNotEmpty()) {
                    Text("Последние события выплат", fontWeight = FontWeight.SemiBold)
                    analytics.payoutRecent.forEach { payout ->
                        Text("${payout.eventType} · ${payout.status} · ${formatMinor(payout.amountMinor, payout.currency)} · ${payout.occurredAt.take(16).replace('T',' ')}", fontSize = 10.sp)
                    }
                }
            }
            BusinessCard("Динамика за ${analytics.days} дней") {
                val max = analytics.daily.maxOfOrNull { it.views + it.conversations + it.orders }?.coerceAtLeast(1L) ?: 1L
                analytics.daily.takeLast(30).forEach { day ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("${day.day.take(10)} · просмотры ${day.views} · обращения ${day.conversations} · заказы ${day.orders}", fontSize = 10.sp)
                        LinearProgressIndicator(progress = ((day.views + day.conversations + day.orders).toFloat() / max).coerceIn(0f,1f), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            OutlinedButton(onClick = {
                val header = "day,views,conversations,resolved,orders,revenue_minor,currency\n"
                val lines = analytics.daily.joinToString("\n") { "${it.day},${it.views},${it.conversations},${it.resolved},${it.orders},${it.revenueMinor},${analytics.currency}" }
                onExport(header + lines + "\n")
            }) { Text("Экспортировать CSV") }
        }
        Text("Охват и удержание аудитории, источники подписок и просмотры постов доступны в существующей аналитике каналов и авторов. Этот отчёт содержит бизнес-события, записанные через Pulse.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HistoryImportPanel(gateway: SupabaseGateway, session: SupabaseSession, onNotice: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var parsed by remember { mutableStateOf<com.pulse.messenger.data.ParsedHistoryImport?>(null) }
    var mediaFiles by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<HistoryImportResultUi?>(null) }
    var whatsappDateOrder by remember { mutableStateOf(com.pulse.messenger.data.WhatsAppDateOrder.LOCALE) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            loading = true; error = null; parsed = null; mediaFiles = emptyMap(); result = null
            val local = File(context.cacheDir, "pulse-history-${UUID.randomUUID()}.bin")
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input -> local.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while (true) { val n = input.read(buffer); if (n < 0) break; total += n; require(total <= 350L*1024*1024) { "Файл импорта больше 350 МБ." }; output.write(buffer,0,n) }
                    } } ?: error("Не удалось открыть выбранный файл.")
                }
                selectedFile = local
                if (isZipFile(local)) {
                    val extracted = withContext(Dispatchers.IO) { parseZipImport(local, context.cacheDir, whatsappDateOrder) }
                    parsed = extracted.first; mediaFiles = extracted.second
                } else {
                    val raw = withContext(Dispatchers.IO) { local.readText(Charsets.UTF_8) }
                    parsed = if (raw.trimStart().startsWith("{")) HistoryImportParser.parseJson(raw) else HistoryImportParser.parseWhatsAppText(raw, whatsappDateOrder)
                }
            } catch (e: Exception) { error = e.message ?: "Не удалось прочитать экспорт." }
            finally { loading = false }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Импорт истории переписки", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text("Поддерживаются Telegram Desktop JSON/ZIP, WhatsApp TXT/ZIP и VK JSON-экспорты совместимой структуры. Импорт создаёт отдельные read-only архивные чаты: сообщения не отправляются заново, участники не получают старые Pulse-аккаунты.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Формат дат WhatsApp", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.LOCALE, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.LOCALE }, label = { Text("Системная локаль") })
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.DAY_MONTH, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.DAY_MONTH }, label = { Text("День / месяц") })
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.MONTH_DAY, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.MONTH_DAY }, label = { Text("Месяц / день") })
        }
        Button(onClick = { picker.launch(arrayOf("application/zip","application/json","text/plain","application/octet-stream")) }, enabled = !loading) { Text(if (loading) "Читаем архив…" else "Выбрать экспорт") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        parsed?.let { archive ->
            BusinessCard("Предпросмотр импорта") {
                Text("Источник: ${archive.source}")
                Text("Чатов: ${archive.conversations.size} · сообщений: ${archive.messageCount} · вложений в манифесте: ${archive.mediaCount}")
                archive.warnings.forEach { warning -> Text("Проверьте: $warning", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp) }
                archive.conversations.forEach { conversation ->
                    Text(conversation.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("${conversation.messages.size} сообщений · ${conversation.memberNames.size} имён участников", fontSize = 10.sp)
                    conversation.messages.take(3).forEach { Text("${it.sender}: ${it.text.take(120)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Button(onClick = {
                    scope.launch {
                        loading = true; error = null
                        val jobId = UUID.randomUUID().toString()
                        try {
                            val stagedRows = JSONArray()
                            var uploadIndex = 0
                            val mediaBySourceId = mutableMapOf<String, HistoryStagedMediaUi>()
                            for (conversation in archive.conversations) for (message in conversation.messages) {
                                val mediaPath = message.mediaPath ?: continue
                                val file = findImportedMedia(mediaFiles, mediaPath) ?: continue
                                val sourceKey = "${conversation.sourceId}::${message.sourceId}"
                                val uploaded = gateway.uploadHistoryImportMedia(session, jobId, uploadIndex++, file,
                                    message.mediaName ?: file.name, message.mediaMime ?: "application/octet-stream", sourceKey)
                                if (uploaded.value != null) {
                                    val m = uploaded.value
                                    mediaBySourceId[sourceKey] = m
                                    stagedRows.put(JSONObject().put("staging_path",m.stagingPath).put("message_source_id",m.messageSourceId)
                                        .put("file_name",m.fileName).put("mime_type",m.mimeType).put("size_bytes",m.sizeBytes))
                                } else throw IllegalStateException(uploaded.error ?: "Ошибка загрузки вложения")
                            }
                            val chatRows = JSONArray()
                            archive.conversations.forEach { conversation ->
                                val messageRows = JSONArray()
                                conversation.messages.forEach { message ->
                                    val reactionArray = JSONArray().apply { message.reactions.forEach { (emoji,count) -> put(JSONObject().put("emoji",emoji).put("count",count)) } }
                                    val sourceKey = "${conversation.sourceId}::${message.sourceId}"
                                    messageRows.put(JSONObject().put("source_id",message.sourceId).put("sender_name",message.sender)
                                        .put("body",message.text).put("message_type",message.type).put("created_at",message.createdAt)
                                        .put("reply_to_source_id",message.replyToSourceId ?: JSONObject.NULL).put("reactions",reactionArray)
                                        .put("has_media",message.mediaPath != null).put("source_key",sourceKey))
                                }
                                chatRows.put(JSONObject().put("source_chat_id",conversation.sourceId).put("title",conversation.title)
                                    .put("members",JSONArray(conversation.memberNames)).put("messages",messageRows))
                            }
                            val imported = gateway.submitHistoryImport(session,jobId,archive.source,chatRows,stagedRows)
                            result = imported.value
                            if (imported.value != null) onNotice("Импорт завершён: ${imported.value.chats} чатов и ${imported.value.messages} сообщений. Они доступны в архивных чатах.")
                            else throw IllegalStateException(imported.error ?: "Импорт не завершён")
                        } catch (e: Exception) { error = e.message ?: "Ошибка импорта"; onNotice(error!!) }
                        finally { loading = false }
                    }
                }, enabled = !loading && archive.messageCount in 1..20000) { Text(if (loading) "Импортируем…" else "Импортировать архив") }
            }
        }
        result?.let { Text("Готово: ${it.chats} чатов, ${it.messages} сообщений, ${it.attachments} вложений; недостающие файлы: ${it.missingMedia}.", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        Text("Важно: E2E-чаты не импортируются как активные MLS-группы. Импорт создаёт исторические копии без подтверждения авторства участников. Существующие исходные архивы на устройстве не изменяются.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun isZipFile(file: File): Boolean = runCatching { file.inputStream().use { input -> val header = ByteArray(4); input.read(header) == 4 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte() } }.getOrDefault(false)

private suspend fun parseZipImport(zipFile: File, tempDir: File, whatsappDateOrder: com.pulse.messenger.data.WhatsAppDateOrder): Pair<com.pulse.messenger.data.ParsedHistoryImport, Map<String, File>> = withContext(Dispatchers.IO) {
    ZipFile(zipFile).use { zip ->
        val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
        require(entries.size <= 10000) { "В ZIP слишком много файлов." }
        val resultEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("result.json", true) }
        val messageEntries = entries.filter { it.name.substringAfterLast('/').equals("messages.json", true) }
        require(messageEntries.size <= 100) { "В архиве более 100 файлов messages.json. Разбейте экспорт на несколько частей." }
        val txtEntry = entries.firstOrNull { it.name.endsWith(".txt", true) && it.name.length < 240 }
        val profileEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("profiles.json", true) }
        val groupsEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("groups.json", true) }
        fun readJson(entry: java.util.zip.ZipEntry, maxBytes: Long = 24L * 1024 * 1024): String {
            require(entry.size in 1..maxBytes) { "JSON экспорта пустой или слишком большой." }
            return zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val profileRaw = profileEntry?.let { readJson(it, 16L * 1024 * 1024) }
        val groupsRaw = groupsEntry?.let { readJson(it, 8L * 1024 * 1024) }
        val parsed = when {
            resultEntry != null -> HistoryImportParser.parseJson(readJson(resultEntry), profileRaw, groupsRaw)
            messageEntries.isNotEmpty() -> {
                var aggregateSource = "vk"
                var aggregateMessages = 0
                val aggregate = mutableListOf<com.pulse.messenger.data.ImportedHistoryConversation>()
                var totalJsonBytes = 0L
                messageEntries.forEachIndexed { index, entry ->
                    totalJsonBytes += entry.size.coerceAtLeast(0)
                    require(totalJsonBytes <= 100L * 1024 * 1024) { "Суммарный размер JSON сообщений превышает 100 МБ." }
                    val parsedPart = HistoryImportParser.parseJson(readJson(entry), profileRaw, groupsRaw)
                    aggregateSource = if (messageEntries.size > 1 || profileRaw != null || groupsRaw != null || parsedPart.source == "vk") "vk" else parsedPart.source
                    val parent = entry.name.substringBeforeLast('/', "")
                    parsedPart.conversations.forEach { conversation ->
                        val scopedMessages = conversation.messages.map { message ->
                            val path = message.mediaPath
                            val scopedPath = if (!path.isNullOrBlank() && parent.isNotBlank() && !path.startsWith("/") && !path.startsWith(parent + "/")) "$parent/$path" else path
                            message.copy(mediaPath = scopedPath)
                        }
                        aggregateMessages += scopedMessages.size
                        require(aggregateMessages <= 20000) { "В архиве более 20 000 сообщений." }
                        val sourceEntryKey = UUID.nameUUIDFromBytes(entry.name.toByteArray(Charsets.UTF_8)).toString()
                        aggregate += conversation.copy(
                            sourceId = "vk-$sourceEntryKey::${conversation.sourceId}".take(200),
                            title = if (conversation.title == "Импортированная переписка" || conversation.title.startsWith("JSON")) parent.substringAfterLast('/').take(100).ifBlank { conversation.title } else conversation.title,
                            messages = scopedMessages
                        )
                    }
                }
                require(aggregate.isNotEmpty()) { "В ZIP не найдены сообщения." }
                com.pulse.messenger.data.ParsedHistoryImport(aggregateSource, aggregate)
            }
            txtEntry != null -> HistoryImportParser.parseWhatsAppText(readJson(txtEntry), whatsappDateOrder)
            else -> error("В ZIP не найден result.json, messages.json или WhatsApp TXT.")
        }
        val requested = parsed.conversations.flatMap { it.messages }.mapNotNull { it.mediaPath }.toSet()
        val extracted = linkedMapOf<String, File>()
        var total = 0L
        requested.forEach { ref ->
            val normalized = ref.replace('\\','/').removePrefix("./").trimStart('/')
            val exact = entries.firstOrNull { it.name == normalized }
            val suffixMatches = if (exact == null) entries.filter { it.name.endsWith("/$normalized") } else emptyList()
            val basenameMatches = if (exact == null && suffixMatches.isEmpty()) entries.filter { it.name.substringAfterLast('/') == normalized.substringAfterLast('/') } else emptyList()
            val entry = exact ?: suffixMatches.singleOrNull() ?: basenameMatches.singleOrNull()
            if (entry != null && entry.size in 1..(32L*1024*1024)) {
                total += entry.size
                require(total <= 200L*1024*1024) { "Медиафайлы импорта превышают 200 МБ." }
                val out = File.createTempFile("pulse-import-", ".bin", tempDir)
                zip.getInputStream(entry).use { input -> out.outputStream().use { output ->
                    val buffer = ByteArray(64*1024); var copied=0L
                    while(true){ val n=input.read(buffer); if(n<0)break; copied+=n; require(copied<=entry.size&&copied<=32L*1024*1024); output.write(buffer,0,n) }
                    require(copied==entry.size)
                } }
                extracted[ref] = out
            }
        }
        parsed to extracted
    }
}

private fun findImportedMedia(files: Map<String,File>, path:String):File? = files[path]

@Composable
private fun BusinessCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); content()
    }) }
}

@Composable
private fun MetricCard(title:String,value:String,modifier:Modifier=Modifier) {
    ElevatedCard(modifier) { Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(title,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant); Text(value,fontSize=22.sp,fontWeight=FontWeight.Bold)
    } }
}

private fun formatMinor(amount:Long,currencyCode:String):String = runCatching {
    val currency = java.util.Currency.getInstance(currencyCode)
    java.text.NumberFormat.getCurrencyInstance(java.util.Locale("ru","RU")).apply { this.currency = currency }.format(amount / 100.0)
}.getOrDefault("${amount/100.0} $currencyCode")


private fun Double.formatPercent(): String = String.format(java.util.Locale.ROOT, "%.1f", this)
