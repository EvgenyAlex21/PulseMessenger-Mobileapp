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
import androidx.compose.material.icons.filled.Delete



@Composable
internal fun BusinessProfilePanel(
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
