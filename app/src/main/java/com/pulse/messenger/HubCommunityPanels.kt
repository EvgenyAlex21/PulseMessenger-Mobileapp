package com.pulse.messenger

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import android.Manifest
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.material3.FilterChip



@Composable
internal fun WalletPanel(gateway: SupabaseGateway, session: SupabaseSession, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf<JSONObject?>(null) }
    suspend fun refresh() {
        loading = true
        val result = gateway.walletAccountApi(session, JSONObject().put("action", "overview"))
        overview = result.value
        loading = false
        if (result.error != null) onMessage(result.error)
    }
    LaunchedEffect(session.userId) { refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pulse Wallet", modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            TextButton(enabled = !loading, onClick = { scope.launch { refresh() } }) { Text(if (loading) "…" else "Обновить") }
        }
        val runtime = overview?.optJSONObject("runtime")
        val transfers = runtime?.optBoolean("transfers_enabled") == true
        val escrow = runtime?.optBoolean("escrow_enabled") == true
        val topups = runtime?.optBoolean("provider_topups_enabled") == true
        val withdrawals = runtime?.optBoolean("withdrawals_enabled") == true
        HubCard("Состояние финансовых функций") {
            if (runtime == null) {
                Text("Серверное состояние не получено. Статус операций неизвестен; интерфейс остаётся закрытым.", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
            } else {
                Text(if (transfers && escrow && topups && withdrawals) "Функции включены сервером" else "Денежные операции отключены", fontWeight = FontWeight.SemiBold,
                    color = if (transfers || escrow || topups || withdrawals) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Text("P2P: ${if (transfers) "включено" else "отключено"} · Escrow: ${if (escrow) "включено" else "отключено"}", fontSize = 12.sp)
                Text("Пополнение: ${if (topups) "включено" else "отключено"} · Вывод: ${if (withdrawals) "включено" else "отключено"}", fontSize = 12.sp)
                Text("Юридическая проверка: ${if (runtime.optBoolean("legal_review_passed")) "подтверждена" else "не подтверждена"}", fontSize = 11.sp)
                Text("Приёмка PSP: ${if (runtime.optBoolean("psp_live_acceptance_passed")) "подтверждена" else "не подтверждена"}", fontSize = 11.sp)
            }
            Text("В этой версии экран работает в режиме просмотра. Переводы и escrow нельзя включить из приложения; это требует юридической и платёжной приёмки и серверного решения.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои балансы") {
            val accounts = overview?.optJSONArray("accounts")
            if (overview == null) Text("Баланс пока недоступен: сервер не подтвердил состояние кошелька.", fontSize = 12.sp)
            else if (accounts == null || accounts.length() == 0) Text("Кошельки ещё не созданы.", fontSize = 12.sp)
            else for (i in 0 until accounts.length()) {
                val row = accounts.optJSONObject(i) ?: continue
                val currency = row.optString("currency", "EUR")
                val minor = row.optLong("balance_minor")
                Text("${String.format(Locale.ROOT, "%.2f", minor / 100.0)} $currency · ${row.optString("status")}", fontWeight = FontWeight.SemiBold)
            }
        }
        HubCard("Последние операции") {
            val tx = overview?.optJSONArray("transactions")
            if (overview == null) Text("История операций недоступна.", fontSize = 12.sp)
            else if (tx == null || tx.length() == 0) Text("Операций пока нет.", fontSize = 12.sp)
            else for (i in 0 until minOf(tx.length(), 30)) {
                val row = tx.optJSONObject(i) ?: continue
                Text("${row.optString("transaction_type")} · ${row.optLong("amount_minor") / 100.0} ${row.optString("currency")} · ${row.optString("status")}", fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun OperationsPanel(gateway: SupabaseGateway, session: SupabaseSession, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var dashboard by remember { mutableStateOf<JSONObject?>(null) }
    var tickets by remember { mutableStateOf<JSONArray?>(null) }
    var hours by remember { mutableStateOf(24) }
    suspend fun refresh() {
        loading = true
        val dash = gateway.opsAdminApi(session, JSONObject().put("action", "dashboard").put("hours", hours))
        val ticketResult = gateway.opsAdminApi(session, JSONObject().put("action", "list_tickets").put("limit", 50))
        dashboard = dash.value?.optJSONObject("dashboard")
        tickets = ticketResult.value?.optJSONArray("tickets")
        loading = false
        if (dash.error != null || ticketResult.error != null) onMessage(dash.error ?: ticketResult.error ?: "Operations API недоступен.")
    }
    LaunchedEffect(session.userId, hours) { refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Support / Operations", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(enabled = !loading, onClick = { scope.launch { refresh() } }) { Text(if (loading) "…" else "Обновить") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(24, 72, 168).forEach { value -> FilterChip(selected = hours == value, onClick = { hours = value }, label = { Text("${value} ч") }) }
        }
        HubCard("Операционная сводка") {
            if (dashboard == null) Text("Доступ разрешается только сотрудникам Operations. Если вы не назначены в соответствующую роль, сервер вернёт отказ.", fontSize = 12.sp)
            else SelectionContainer { Text(dashboard!!.toString(2), fontSize = 10.sp) }
        }
        HubCard("Очередь поддержки") {
            val rows = tickets
            if (rows == null) Text("Очередь недоступна или у аккаунта нет роли поддержки.", fontSize = 12.sp)
            else if (rows.length() == 0) Text("Открытых обращений нет.", fontSize = 12.sp)
            else for (i in 0 until minOf(rows.length(), 50)) {
                val row = rows.optJSONObject(i) ?: continue
                Text("${row.optString("subject", "Обращение")} · ${row.optString("status")} · ${row.optString("priority")}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text(row.optString("created_at"), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Этот экран не заменяет 24/7 дежурную команду и внешний paging/monitoring. Требуются назначенные сотрудники, runbooks и проверенные alert endpoints.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun CommunitiesPanel(
    gateway: SupabaseGateway, session: SupabaseSession, communities: List<CommunityUi>, chats: List<ChatUi>,
    onRefresh: () -> Unit, onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var privateCommunity by remember { mutableStateOf(false) }
    var inviteCode by remember { mutableStateOf("") }
    var publicQuery by remember { mutableStateOf("") }
    var publicCommunities by remember { mutableStateOf<List<PublicCommunityUi>>(emptyList()) }
    var isAnnouncementChannel by remember { mutableStateOf(false) }
    var selectedCommunity by remember { mutableStateOf("") }
    var selectedChat by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf("") }
    var communityChildren by remember { mutableStateOf<List<CommunityChildUi>>(emptyList()) }
    var communityAnalytics by remember { mutableStateOf<CommunityAnalyticsUi?>(null) }
    var communityAnalyticsError by remember { mutableStateOf<String?>(null) }
    var hierarchy by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityHierarchyUi>>(emptyList()) }
    var communityMembers by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityMemberUi>>(emptyList()) }
    var communityAudit by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityAuditUi>>(emptyList()) }
    var selectedParent by remember { mutableStateOf("") }
    var selectedMember by remember { mutableStateOf("") }
    var memberRole by remember { mutableStateOf("member") }
    LaunchedEffect(selectedCommunity) {
        communityChildren = if (selectedCommunity.isBlank()) emptyList() else gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty()
        hierarchy = if (selectedCommunity.isBlank()) emptyList() else gateway.loadCommunityHierarchy(session, selectedCommunity).value.orEmpty()
        val selected = communities.firstOrNull { it.id == selectedCommunity }
        if (selected?.role in setOf("owner", "admin")) {
            val result = gateway.loadCommunityAnalytics(session, selectedCommunity)
            communityAnalytics = result.value
            communityAnalyticsError = result.error
            communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty()
            communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty()
        } else { communityAnalytics = null; communityAnalyticsError = null; communityMembers = emptyList(); communityAudit = emptyList() }
    }
    val groups = chats.filter { it.kind == ChatKind.GROUP }
    val channels = chats.filter { it.kind == ChatKind.CHANNEL }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Создать сообщество") {
            OutlinedTextField(title, { title = it.take(80) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(500) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(privateCommunity, { privateCommunity = it }); Text("Приватное сообщество", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.createCommunity(session, title, description, privateCommunity); onMessage(result.error ?: "Сообщество создано. Код приглашения: ${result.value?.second}"); title = ""; onRefresh() } }, enabled = title.trim().length >= 3) { Text("Создать") }
        }
        HubCard("Вступить по приглашению") {
            OutlinedTextField(inviteCode, { inviteCode = it.filter(Char::isLetterOrDigit).take(32) }, label = { Text("32-символьный код") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { scope.launch { val result = gateway.joinCommunity(session, inviteCode); onMessage(result.error ?: "Вы вступили в сообщество."); inviteCode = ""; onRefresh() } }, enabled = inviteCode.length == 32) { Text("Вступить") }
        }
        HubCard("Открытые сообщества") {
            OutlinedTextField(publicQuery, { publicQuery = it.take(80) }, label = { Text("Поиск по названию") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { scope.launch { val result = gateway.discoverPublicCommunities(session, publicQuery); publicCommunities = result.value.orEmpty(); if (result.error != null) onMessage(result.error) } }) { Text("Найти") }
            publicCommunities.forEach { community ->
                HorizontalDivider()
                Text(community.title, fontWeight = FontWeight.SemiBold)
                Text("${community.membersCount} участников · ${community.groupsCount} групп · ${community.channelsCount} каналов", fontSize = 10.sp)
                Text(community.description, fontSize = 11.sp)
                TextButton(onClick = { scope.launch { val result = gateway.joinPublicCommunity(session, community.id); onMessage(result.error ?: "Вы вступили в ${community.title}."); publicCommunities = publicCommunities.filterNot { it.id == community.id }; onRefresh() } }) { Text("Вступить") }
            }
            if (publicCommunities.isEmpty()) Text("Найдите открытые сообщества — приватные доступны только по коду приглашения.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Структура сообщества") {
            EntityDropdown("Сообщество", communities.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Группа", groups.map { it.id to it.title }, selectedChat) { selectedChat = it }
            Button(onClick = { scope.launch { val result = gateway.linkCommunityChat(session, selectedCommunity, selectedChat); onMessage(result.error ?: "Группа добавлена в сообщество."); onRefresh() } }, enabled = selectedCommunity.isNotBlank() && selectedChat.isNotBlank()) { Text("Добавить группу") }
            EntityDropdown("Канал", channels.map { it.id to it.title }, selectedChannel) { selectedChannel = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(isAnnouncementChannel, { isAnnouncementChannel = it }); Text("Это канал объявлений", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.linkCommunityChannel(session, selectedCommunity, selectedChannel, isAnnouncementChannel); onMessage(result.error ?: "Канал добавлен в структуру сообщества."); communityChildren = gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty(); onRefresh() } }, enabled = selectedCommunity.isNotBlank() && selectedChannel.isNotBlank()) { Text("Добавить канал") }
            Text("Сообщество связывает группы, каналы обсуждений и отдельный канал объявлений. Членство распространяется на подключённые дочерние ресурсы; исходные роли владельцев/администраторов сохраняются.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои сообщества") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            if (selectedCommunity.isNotBlank()) {
                communityAnalytics?.let { stats ->
                    Text("Аналитика сообщества за 30 дней", fontWeight = FontWeight.SemiBold)
                    Text("${stats.members} участников · ${stats.groups} групп · ${stats.channels} каналов", fontSize = 12.sp)
                    Text("${stats.activeMembers30d} активных участников · ${stats.groupMessages30d} сообщений в группах · ${stats.channelPosts30d} публикаций в каналах", fontSize = 11.sp)
                }
                communityAnalyticsError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 10.sp) }
            }
            if (selectedCommunity.isNotBlank()) {
                Text("Структура выбранного сообщества", fontWeight = FontWeight.SemiBold)
                communityChildren.forEach { child ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(when (child.kind) { "group" -> "Группа · ${child.title}"; "announcement" -> "Объявления · ${child.title}"; else -> "Канал · ${child.title}" }, fontSize = 12.sp)
                            Text(child.id, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { scope.launch { val result = gateway.unlinkCommunityChild(session, selectedCommunity, child); onMessage(result.error ?: "Связь удалена."); communityChildren = gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty(); onRefresh() } }) { Text("Убрать", color = MaterialTheme.colorScheme.error) }
                    }
                }
                if (communityChildren.isEmpty()) Text("В сообщество пока не добавлены группы и каналы.", fontSize = 11.sp)
            }
            communities.forEach { community ->
                HorizontalDivider()
                Text(community.title, fontWeight = FontWeight.SemiBold)
                Text("${community.membersCount} участников · ${community.groupsCount} групп · ${community.channelsCount} каналов · ${community.role}", fontSize = 11.sp)
                community.inviteCode?.let { Text("Код приглашения: $it", fontSize = 10.sp) }
                if (community.role != "owner") TextButton(onClick = { scope.launch { val result = gateway.leaveCommunity(session, community.id); onMessage(result.error ?: "Вы вышли из сообщества."); onRefresh() } }) { Text("Выйти", color = MaterialTheme.colorScheme.error) }
                else {
                    Text("Вы владелец сообщества.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { scope.launch { val result = gateway.deleteCommunity(session, community.id); onMessage(result.error ?: "Сообщество удалено."); onRefresh() } }) { Text("Удалить сообщество", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        HubCard("Вложенная структура") {
            Text("Глубина иерархии ограничена восемью уровнями. Родительская роль owner/admin наследуется как admin; прямые роли дочернего сообщества имеют приоритет.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            EntityDropdown("Дочернее сообщество", communities.filter { it.id != selectedCommunity }.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Родительское сообщество", listOf("" to "Без родителя") + communities.filter { it.id != selectedCommunity }.map { it.id to it.title }, selectedParent) { selectedParent = it }
            Button(enabled = selectedCommunity.isNotBlank(), onClick = {
                scope.launch { val result = gateway.setCommunityParent(session, selectedCommunity, selectedParent.takeIf { it.isNotBlank() }); onMessage(result.error ?: "Иерархия обновлена."); hierarchy = gateway.loadCommunityHierarchy(session, selectedCommunity).value.orEmpty(); onRefresh() }
            }) { Text("Сохранить родительскую связь") }
            hierarchy.forEach { node ->
                Text("${"  ".repeat(node.depth)}${node.title} · ${node.role}", fontSize = 11.sp)
            }
        }
        HubCard("Участники и роли") {
            Text("Выберите сообщество для управления. Администратор не может назначить другого администратора или удалить владельца.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            EntityDropdown("Сообщество", communities.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Участник", communityMembers.map { it.userId to "${it.displayName.ifBlank { it.username }} (@${it.username}) · ${it.role}" }, selectedMember) { selectedMember = it }
            EntityDropdown("Роль", listOf("member" to "Участник", "admin" to "Администратор"), memberRole) { memberRole = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = selectedCommunity.isNotBlank() && selectedMember.isNotBlank(), onClick = {
                    scope.launch { val result = gateway.setCommunityMemberRole(session, selectedCommunity, selectedMember, memberRole); onMessage(result.error ?: "Роль участника изменена."); communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty(); communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() }
                }) { Text("Изменить роль") }
                TextButton(enabled = selectedCommunity.isNotBlank() && selectedMember.isNotBlank(), onClick = {
                    scope.launch { val result = gateway.removeCommunityMember(session, selectedCommunity, selectedMember); onMessage(result.error ?: "Участник удалён."); communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty(); communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            }
            communityMembers.forEach { member -> Text("${member.displayName.ifBlank { member.username }} · ${member.role}", fontSize = 11.sp) }
        }
        HubCard("Журнал действий сообщества") {
            TextButton(onClick = { scope.launch { communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() } }, enabled = selectedCommunity.isNotBlank()) { Text("Обновить журнал") }
            communityAudit.forEach { event ->
                HorizontalDivider()
                Text(event.action, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Text("${event.createdAt.take(19).replace('T',' ')} · ${event.actorId ?: "Система"} · ${event.targetUserId ?: "—"}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(event.details.toString().take(500), fontSize = 10.sp)
            }
            if (communityAudit.isEmpty()) Text("Событий пока нет или у текущей роли нет доступа к журналу.", fontSize = 10.sp)
        }
    }
}
