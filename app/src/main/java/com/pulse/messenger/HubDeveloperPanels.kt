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



@Composable
internal fun BotsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, bots: List<BotUi>, chats: List<ChatUi>, createdBot: CreatedBotUi?,
    onCreated: (CreatedBotUi) -> Unit, onRefresh: () -> Unit, onMessage: (String) -> Unit, onBotCreatedConsumed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var chosenBot by remember { mutableStateOf("") }
    val chosenBotRole = bots.firstOrNull { it.id == chosenBot }?.accessRole ?: "owner"
    var chosenChat by remember { mutableStateOf("") }
    var chosenChannel by remember { mutableStateOf("") }
    var allowRead by remember { mutableStateOf(true) }
    var allowSend by remember { mutableStateOf(false) }
    var botStartMessage by remember(chosenBot) { mutableStateOf("") }
    var botCommandsDraft by remember(chosenBot) { mutableStateOf("start - Начать работу\nhelp - Список команд") }
    var allowPost by remember { mutableStateOf(false) }
    var inlineEnabled by remember(chosenBot) { mutableStateOf(true) }
    var teamMembers by remember(chosenBot) { mutableStateOf<List<com.pulse.messenger.cloud.BotTeamMemberUi>>(emptyList()) }
    var developerUsername by remember(chosenBot) { mutableStateOf("") }
    var developerRole by remember(chosenBot) { mutableStateOf("developer") }
    var botAnalytics by remember(chosenBot) { mutableStateOf<com.pulse.messenger.cloud.BotAnalyticsUi?>(null) }
    var inlineQuery by remember(chosenBot) { mutableStateOf("") }
    var inlineResults by remember(chosenBot) { mutableStateOf<List<com.pulse.messenger.cloud.BotInlineResultUi>>(emptyList()) }
    val groups = chats.filter { it.kind == ChatKind.GROUP }
    val channels = chats.filter { it.kind == ChatKind.CHANNEL }
    LaunchedEffect(chosenBot) {
        if (chosenBot.isNotBlank()) {
            teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty()
            botAnalytics = gateway.getBotAnalytics(session, chosenBot).value
            gateway.getBotInlineEnabled(session, chosenBot).value?.let { inlineEnabled = it }
        } else { teamMembers = emptyList(); botAnalytics = null; inlineEnabled = true }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Создать бота") {
            OutlinedTextField(name, { name = it.take(64) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(username, { username = it.filter { c -> c.isLetterOrDigit() || c == '_' }.take(31) }, label = { Text("Username (например, helper_bot)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(description, { description = it.take(300) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = {
                scope.launch {
                    val result = gateway.createBot(session, name, username, description)
                    result.value?.let(onCreated)
                    onMessage(result.error ?: "Бот создан. Секрет показывается только один раз.")
                }
            }, enabled = name.trim().length >= 2 && username.matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$"))) { Text("Создать бота") }
            Text("Bot API: POST ${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/bot-api с Authorization: Bearer pbot_… и JSON action. Методы: getMe, sendMessage, getUpdates (long polling), setWebhook, deleteWebhook, getWebhookInfo.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        createdBot?.let { bot ->
            HubCard("Сохраните токен — он больше не будет показан") {
                Text("@${bot.username}", fontWeight = FontWeight.Bold)
                Text(bot.token, fontSize = 11.sp)
                Button(onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Pulse Bot API token", bot.token))
                    onMessage("Токен скопирован. Храните его как пароль.")
                    onBotCreatedConsumed()
                }) { Text("Скопировать и скрыть") }
                TextButton(onClick = onBotCreatedConsumed) { Text("Скрыть") }
            }
        }
        HubCard("Разрешения бота в группах") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            EntityDropdown("Группа", groups.map { it.id to it.title }, chosenChat) { chosenChat = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowRead, { allowRead = it }); Text("Читать сообщения и получать обновления", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowSend, { allowSend = it }); Text("Отправлять сообщения", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.setBotChatPermission(session, chosenBot, chosenChat, allowRead, allowSend); onMessage(result.error ?: "Права бота сохранены.") } }, enabled = chosenBot.isNotBlank() && chosenChat.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить права группы") }
        }
        HubCard("Разрешения бота в каналах") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            EntityDropdown("Канал", channels.map { it.id to it.title }, chosenChannel) { chosenChannel = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowRead, { allowRead = it }); Text("Получать события канала", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowPost, { allowPost = it }); Text("Публиковать от имени бота", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.setBotChannelPermission(session, chosenBot, chosenChannel, allowRead, allowPost); onMessage(result.error ?: "Права канала сохранены.") } }, enabled = chosenBot.isNotBlank() && chosenChannel.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить права канала") }
        }
        HubCard("Приветствие и команды бота") {
            EntityDropdown("Бот для настройки", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            LaunchedEffect(chosenBot, bots) { botStartMessage = bots.firstOrNull { it.id == chosenBot }?.startMessage.orEmpty() }
            OutlinedTextField(botStartMessage, { botStartMessage = it.take(2000) }, label = { Text("Ответ на /start") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = { scope.launch { val result = gateway.setBotStartMessage(session, chosenBot, botStartMessage); onMessage(result.error ?: "Ответ /start сохранён."); onRefresh() } }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить /start") }
            OutlinedTextField(botCommandsDraft, { botCommandsDraft = it.take(12000) }, label = { Text("Команды: одна на строку, формат help - Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 4)
            Button(onClick = {
                val parsed = botCommandsDraft.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                    val pair = line.split("-", limit = 2); if (pair.size != 2) null else pair[0].trim() to pair[1].trim()
                }.toList()
                scope.launch { val result = gateway.setBotCommands(session, chosenBot, parsed); onMessage(result.error ?: "Команды сохранены.") }
            }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить меню команд") }
            Text("Bot API методы setMyCommands и getMyCommands доступны с токеном бота. /help выводит сохранённый список команд в разрешённой группе.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Inline mode и inline-запросы") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(inlineEnabled, { next ->
                    inlineEnabled = next
                    scope.launch { val result = gateway.setBotInlineEnabled(session, chosenBot, next); if (result.error != null) { inlineEnabled = !next; onMessage(result.error) } else onMessage("Inline mode ${if (next) "включён" else "выключен"}.") }
                }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer"))
                Text("Разрешить @bot запросы", fontSize = 11.sp)
            }
            OutlinedTextField(inlineQuery, { inlineQuery = it.take(256) }, label = { Text("Текст inline-запроса") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = chosenBot.isNotBlank() && inlineEnabled && inlineQuery.length <= 256, onClick = {
                scope.launch {
                    val bot = bots.firstOrNull { it.id == chosenBot }
                    if (bot == null) { onMessage("Выберите бота."); return@launch }
                    val created = gateway.submitBotInlineQuery(session, bot.username, inlineQuery)
                    if (created.value == null) { onMessage(created.error ?: "Inline-запрос не создан."); return@launch }
                    var found: JSONObject? = null
                    for (attempt in 0 until 15) {
                        val result = gateway.getBotInlineQueryResults(session, created.value!!)
                        if (result.value?.optBoolean("answered") == true) {
                            found = result.value
                            break
                        }
                        if (attempt < 14) delay(400)
                    }
                    val rows = found?.optJSONArray("results")
                    inlineResults = if (rows == null) emptyList() else (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
                        com.pulse.messenger.cloud.BotInlineResultUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optString("message_text"))
                    } }
                    onMessage(if (found == null) "Бот не ответил на inline-запрос за 6 секунд." else "Получено результатов: ${inlineResults.size}.")
                }
            }) { Text("Запустить inline-запрос") }
            inlineResults.forEach { result ->
                HorizontalDivider()
                Text(result.title, fontWeight = FontWeight.SemiBold)
                Text(result.description, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(result.messageText, fontSize = 11.sp)
                Button(
                    enabled = chosenChat.isNotBlank() && result.messageText.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val sent = gateway.sendMessage(session, chosenChat, result.messageText)
                            onMessage(sent.error ?: "Результат отправлен в выбранный чат.")
                        }
                    }
                ) { Text("Отправить в выбранный чат") }
            }
            Text("Bot API методы answerInlineQuery, sendMessage с inline_keyboard и callback-query доступны для интеграций; интерфейс Pulse показывает результаты тестового inline-запроса.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Команда разработчиков и аналитика") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            OutlinedTextField(developerUsername, { developerUsername = it.trim().removePrefix("@").take(64) }, label = { Text("Username разработчика") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            EntityDropdown("Роль", listOf("manager" to "Менеджер", "developer" to "Разработчик", "analyst" to "Аналитик"), developerRole) { developerRole = it }
            Button(enabled = chosenBot.isNotBlank() && chosenBotRole == "owner" && developerUsername.length >= 3, onClick = {
                scope.launch { val result = gateway.setBotDeveloper(session, chosenBot, developerUsername, developerRole); onMessage(result.error ?: "Участник добавлен в команду."); teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty(); developerUsername = "" }
            }) { Text("Добавить в команду") }
            teamMembers.forEach { member ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("@${member.username} · ${member.displayName}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(member.role, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (chosenBotRole == "owner") TextButton(onClick = { scope.launch { val result = gateway.removeBotDeveloper(session, chosenBot, member.userId); onMessage(result.error ?: "Участник исключён."); teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty() } }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                }
            }
            botAnalytics?.let { stats ->
                HorizontalDivider()
                Text("Аналитика за ${stats.days} дней", fontWeight = FontWeight.SemiBold)
                Text("Обновления: ${stats.updates} · Сообщения: ${stats.messages} · Callback: ${stats.callbacks} · Inline: ${stats.inlineQueries} · Вступления: ${stats.memberships} · Активные пользователи: ${stats.activeUsers}", fontSize = 11.sp)
            }
            Text(if (chosenBotRole == "owner") "Владелец управляет составом команды. Менеджер/разработчик могут изменять настройки бота, аналитик имеет доступ только к статистике." else "Ваша роль: $chosenBotRole. Изменять состав команды может только владелец; аналитик не может менять настройки бота.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои боты") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            bots.forEach { bot ->
                HorizontalDivider()
                Text("${bot.name} · @${bot.username}", fontWeight = FontWeight.SemiBold)
                Text(if (bot.enabled) "Активен · токен ${bot.tokenPrefix.orEmpty()}…" else "Отключён", fontSize = 11.sp)
                Text("Ваша роль: ${bot.accessRole} · Создан: ${bot.createdAt.take(10)} · Использован: ${bot.lastUsedAt?.take(19) ?: "никогда"}", fontSize = 10.sp)
                if (bot.enabled && bot.accessRole == "owner") TextButton(onClick = { scope.launch { val result = gateway.revokeBot(session, bot.id); onMessage(result.error ?: "Токен бота отозван."); onRefresh() } }) { Text("Отозвать токен", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
internal fun MiniAppsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, apps: List<MiniAppUi>, onRefresh: () -> Unit,
    onMessage: (String) -> Unit, onLaunch: (MiniAppUi, MiniAppLaunchUi) -> Unit
) {
    val scope = rememberCoroutineScope()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var origin by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/") }
    var developerContact by remember { mutableStateOf("") }
    var privacyPolicyUrl by remember { mutableStateOf("") }
    var termsUrl by remember { mutableStateOf("") }
    var iconUrl by remember { mutableStateOf("") }
    var catalogQuery by remember { mutableStateOf("") }
    var catalogResults by remember { mutableStateOf<List<MiniAppUi>>(emptyList()) }
    var publicApp by remember { mutableStateOf(false) }
    var basic by remember { mutableStateOf(true) }
    var chatsScope by remember { mutableStateOf(false) }
    var sendScope by remember { mutableStateOf(false) }
    var launchCandidate by remember { mutableStateOf<MiniAppUi?>(null) }
    var versionHistory by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Зарегистрировать Mini App") {
            OutlinedTextField(title, { title = it.take(64) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(description, { description = it.take(280) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(origin, { origin = it.trim().take(240) }, label = { Text("HTTPS origin, например https://apps.example.com") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(path, { path = it.take(512) }, label = { Text("Путь запуска") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(developerContact, { developerContact = it.take(254) }, label = { Text("Контакт разработчика (email)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(privacyPolicyUrl, { privacyPolicyUrl = it.take(2048) }, label = { Text("HTTPS URL политики конфиденциальности") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(termsUrl, { termsUrl = it.take(2048) }, label = { Text("HTTPS URL условий использования") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(iconUrl, { iconUrl = it.take(2048) }, label = { Text("HTTPS URL иконки") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(basic, { basic = it }); Text("Профиль пользователя", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(chatsScope, { chatsScope = it }); Text("Список доступных чатов", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sendScope, { sendScope = it }); Text("Отправка сообщений", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(publicApp, { publicApp = it }); Text("Публичное приложение", fontSize = 11.sp) }
            Text("Платёжные операции не включены: их нельзя безопасно разрешить без подключённого платёжного провайдера, серверного checkout и проверки webhook.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                val permissions = buildList { if (basic) add("basic_profile"); if (chatsScope) add("open_chat"); if (sendScope) add("send_message") }
                scope.launch {
                    val result = gateway.registerMiniApp(session, title, description, origin, path, permissions, publicApp, developerContact, privacyPolicyUrl, termsUrl, iconUrl)
                    onMessage(result.error ?: "Mini App зарегистрировано.")
                    if (result.value != null) { title = ""; description = ""; developerContact = ""; privacyPolicyUrl = ""; termsUrl = ""; iconUrl = ""; onRefresh() }
                }
            }, enabled = title.trim().length >= 2 && origin.startsWith("https://") && path.startsWith("/") && (basic || chatsScope || sendScope)) { Text("Зарегистрировать") }
        }
        HubCard("Публичный каталог Mini Apps") {
            OutlinedTextField(catalogQuery, { catalogQuery = it.take(80) }, label = { Text("Поиск по названию и описанию") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { scope.launch { val result = gateway.discoverMiniApps(session, catalogQuery); catalogResults = result.value.orEmpty(); if (result.error != null) onMessage(result.error) } }) { Text("Найти приложения") }
            catalogResults.forEach { app ->
                HorizontalDivider()
                Text(app.title, fontWeight = FontWeight.SemiBold)
                Text(app.description, fontSize = 11.sp)
                Text("Разработчик: ${app.developerContact.ifBlank { "контакт не опубликован" }}", fontSize = 10.sp)
                if (app.privacyPolicyUrl.isNotBlank()) TextButton(onClick = { runCatching { uriHandler.openUri(app.privacyPolicyUrl) } }) { Text("Политика конфиденциальности") }
                if (app.termsUrl.isNotBlank()) TextButton(onClick = { runCatching { uriHandler.openUri(app.termsUrl) } }) { Text("Условия использования") }
                Button(onClick = { launchCandidate = app }) { Text("Открыть") }
            }
        }
        HubCard("Мои Mini Apps") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            apps.forEach { app ->
                HorizontalDivider()
                Text(app.title, fontWeight = FontWeight.SemiBold)
                Text("${app.origin}${app.launchPath}", fontSize = 10.sp)
                Text("Разрешения: ${app.permissions.joinToString()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Разработчик: ${app.developerContact.ifBlank { "не указан" }}", fontSize = 10.sp)
                if (app.privacyPolicyUrl.isNotBlank()) Text("Политика: ${app.privacyPolicyUrl}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (app.termsUrl.isNotBlank()) Text("Условия: ${app.termsUrl}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { launchCandidate = app }) { Text("Открыть") }
                    if (app.ownerId == session.userId) {
                        TextButton(onClick = { scope.launch {
                            val manifest = JSONObject().put("title", app.title).put("description", app.description)
                                .put("origin", app.origin).put("launch_path", app.launchPath)
                                .put("permissions", JSONArray(app.permissions)).put("developer_contact", app.developerContact)
                                .put("privacy_policy_url", app.privacyPolicyUrl).put("terms_url", app.termsUrl).put("icon_url", app.iconUrl)
                            val result = gateway.miniAppDeveloperApi(session, JSONObject().put("action", "submit_version").put("app_id", app.id).put("manifest", manifest))
                            onMessage(result.error ?: "Новая версия отправлена на проверку (${result.value?.optString("version_id") ?: ""}).")
                            onRefresh()
                        } }) { Text("Новая версия") }
                        TextButton(onClick = { scope.launch {
                            val result = gateway.miniAppDeveloperApi(session, JSONObject().put("action", "version_history").put("app_id", app.id))
                            val versions = result.value?.optJSONArray("versions")
                            versionHistory = versionHistory + (app.id to (versions?.toString(2) ?: "История недоступна"))
                            if (result.error != null) onMessage(result.error)
                        } }) { Text("История") }
                        TextButton(onClick = { scope.launch { val result = gateway.removeMiniApp(session, app.id); onMessage(result.error ?: "Mini App отключено."); onRefresh() } }) { Text("Отключить", color = MaterialTheme.colorScheme.error) }
                    }
                }
                versionHistory[app.id]?.let { history -> SelectionContainer { Text(history, fontSize = 9.sp) } }
            }
            if (apps.isEmpty()) Text("Список приложений пока пуст.", fontSize = 12.sp)
        }
    }
    launchCandidate?.let { app ->
        AlertDialog(
            onDismissRequest = { launchCandidate = null },
            title = { Text("Разрешения Mini App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${app.title} запрашивает доступ к следующим возможностям:")
                    Text("Разработчик: ${app.developerContact.ifBlank { "контакт не указан" }}", fontSize = 11.sp)
                    app.permissions.forEach { permission ->
                        Text("• " + when (permission) {
                            "basic_profile" -> "Основные данные профиля"
                            "open_chat" -> "Открытие выбранного вами чата"
                            "send_message" -> "Отправка сообщений после вашего действия"
                            else -> "Неизвестное разрешение: $permission"
                        }, fontSize = 13.sp)
                    }
                    if (app.privacyPolicyUrl.isNotBlank()) Text("Политика: ${app.privacyPolicyUrl}", fontSize = 10.sp)
                    if (app.termsUrl.isNotBlank()) Text("Условия: ${app.termsUrl}", fontSize = 10.sp)
                    Text("Доступ ограничен короткоживущим разрешением. Mini App не получает ваш Supabase access/refresh token. Это WebView в процессе приложения, а не отдельный OS sandbox.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(enabled = app.permissions.all { it in setOf("basic_profile", "open_chat", "send_message") }, onClick = {
                    launchCandidate = null
                    scope.launch {
                        val result = gateway.createMiniAppLaunch(session, app.id)
                        if (result.value != null) onLaunch(app, result.value)
                        else onMessage(result.error ?: "Не удалось запустить приложение.")
                    }
                }) { Text("Разрешить и открыть") }
            },
            dismissButton = { TextButton(onClick = { launchCandidate = null }) { Text("Отмена") } }
        )
    }
}

@Composable
internal fun MiniAppWebViewScreen(app: MiniAppUi, grant: MiniAppLaunchUi, supabaseUrl: String, onClose: () -> Unit, onOpenChat: (String) -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    val registered = remember(app.origin) { Uri.parse(app.origin) }
    // Never put a launch bearer token in a URL fragment/query: it can leak through
    // browser history, screenshots, copied links and referrer handling.
    val url = remember(app.id) { app.origin.trimEnd('/') + app.launchPath }
    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading(); loadUrl("about:blank"); clearHistory(); removeAllViews(); destroy()
            }
            webView = null
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(app.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = onClose) { Text("Закрыть") }
        }
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
            WebView.setWebContentsDebuggingEnabled(false)
            WebView(ctx).apply {
                webView = this
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.allowFileAccessFromFileURLs = false
                settings.allowUniversalAccessFromFileURLs = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mediaPlaybackRequiresUserGesture = true
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.databaseEnabled = false
                if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
                android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url
                        if (target.scheme == "pulse" && target.host == "open-chat") {
                            val id = target.getQueryParameter("chat_id").orEmpty()
                            if (id.matches(Regex("[0-9a-fA-F-]{36}"))) onOpenChat(id)
                            return true
                        }
                        val targetPort = if (target.port == -1) 443 else target.port
                        val originPort = if (registered.port == -1) 443 else registered.port
                        val allowed = target.scheme == "https" && target.userInfo == null &&
                            target.host.equals(registered.host, true) && targetPort == originPort
                        return !allowed
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                        val target = request.url
                        val targetPort = if (target.port == -1) 443 else target.port
                        val originPort = if (registered.port == -1) 443 else registered.port
                        val sameAppOrigin = target.scheme == "https" && target.userInfo == null && target.host.equals(registered.host, true) && targetPort == originPort
                        val apiUri = Uri.parse(supabaseUrl.trimEnd('/') + "/functions/v1/mini-app-api")
                        val isPulseApi = target.scheme == "https" && target.host.equals(apiUri.host, true) &&
                            (if (target.port == -1) 443 else target.port) == (if (apiUri.port == -1) 443 else apiUri.port) &&
                            target.path == apiUri.path
                        if (sameAppOrigin || isPulseApi || target.scheme == "data" || target.scheme == "blob") return null
                        return android.webkit.WebResourceResponse("text/plain", "UTF-8", 403, "Blocked by Mini App origin policy", mapOf("Cache-Control" to "no-store"), java.io.ByteArrayInputStream(byteArrayOf()))
                    }
                    override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                        handler.cancel()
                    }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        // A crashed/evicted renderer loses all page authority; close the Mini App
                        // rather than attempting to resurrect a potentially stale launch grant.
                        runCatching { view.stopLoading(); view.loadUrl("about:blank"); view.destroy() }
                        if (webView === view) webView = null
                        onClose()
                        return true
                    }
                    override fun onPageFinished(view: WebView, pageUrl: String?) {
                        super.onPageFinished(view, pageUrl)
                        val loaded = runCatching { Uri.parse(pageUrl.orEmpty()) }.getOrNull()
                        val loadedPort = loaded?.port?.takeIf { it != -1 } ?: 443
                        val originPort = registered.port.takeIf { it != -1 } ?: 443
                        if (loaded?.scheme != "https" || loaded.userInfo != null || !loaded.host.equals(registered.host, true) || loadedPort != originPort) return
                        val token = JSONObject.quote(grant.token)
                        val api = JSONObject.quote(supabaseUrl.trimEnd('/') + "/functions/v1/mini-app-api")
                        val scopes = JSONArray(grant.permissions).toString()
                        val sdk = """
                            (() => {
                              if (Object.prototype.hasOwnProperty.call(window, 'Pulse')) return;
                              const token = $token, api = $api, scopes = new Set($scopes);
                              const sdk = Object.freeze({
                                permissions: Object.freeze(Array.from(scopes)),
                                async request(action, payload = {}) {
                                  const response = await fetch(api, {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({...payload, action, launch_token:token})});
                                  const data = await response.json(); if (!response.ok) throw new Error(data.error || 'pulse_api_error'); return data.result;
                                },
                                openChat(chatId) { if (!scopes.has('open_chat')) throw new Error('permission_denied'); if (!/^[0-9a-f-]{36}$/i.test(chatId)) throw new Error('invalid_chat_id'); location.href = 'pulse://open-chat?chat_id=' + encodeURIComponent(chatId); }
                              });
                              Object.defineProperty(window, 'Pulse', { value: sdk, enumerable: true, configurable: false, writable: false });
                            })();
                        """.trimIndent()
                        view.evaluateJavascript(sdk, null)
                    }
                }
                loadUrl(url)
            }
        }, update = { })
    }
}
