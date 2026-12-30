package com.pulse.messenger.scheduling

import com.pulse.messenger.cloud.*

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.CloudScheduledMessageUi
import com.pulse.messenger.data.LocalScheduledMessage
import com.pulse.messenger.data.ScheduledMessagePolicy
import com.pulse.messenger.data.ScheduledMessageStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun ScheduledMessagesDialog(gateway: SupabaseGateway, session: SupabaseSession, chatId: String, initialText: String, onDismiss: () -> Unit, onScheduled: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { ScheduledMessageStore(context) }
    var rows by remember { mutableStateOf(store.list(session.userId).filter { it.chatId == chatId }) }
    var cloudRows by remember { mutableStateOf<List<CloudScheduledMessageUi>>(emptyList()) }
    var cloudMode by remember { mutableStateOf(true) }
    var cloudLoading by remember { mutableStateOf(false) }
    var storageCorrupt by remember { mutableStateOf(store.isCorrupt()) }
    val scope = rememberCoroutineScope()
    var body by remember { mutableStateOf(initialText) }
    var time by remember { mutableLongStateOf(System.currentTimeMillis() + 60 * 60 * 1000L) }
    var editing by remember { mutableStateOf<LocalScheduledMessage?>(null) }
    var editingCloud by remember { mutableStateOf<CloudScheduledMessageUi?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val formatter = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }

    fun refresh() { rows = store.list(session.userId).filter { it.chatId == chatId }; storageCorrupt = store.isCorrupt() }
    suspend fun refreshCloud() {
        cloudLoading = true
        val result = gateway.listCloudScheduledMessages(session, chatId)
        cloudRows = result.value.orEmpty()
        error = result.error
        cloudLoading = false
    }
    LaunchedEffect(session.userId, chatId, cloudMode) { if (cloudMode) refreshCloud() }
    fun pickDate() {
        val cal = Calendar.getInstance().apply { timeInMillis = time }
        DatePickerDialog(context, { _, year, month, day ->
            val next = Calendar.getInstance().apply { timeInMillis = time; set(Calendar.YEAR, year); set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day) }
            time = next.timeInMillis
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }
    fun pickTime() {
        val cal = Calendar.getInstance().apply { timeInMillis = time }
        TimePickerDialog(context, { _, hour, minute ->
            val next = Calendar.getInstance().apply { timeInMillis = time; set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            time = next.timeInMillis
        }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.82f).padding(12.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Запланированные сообщения", style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(if (cloudMode) "Облачное расписание" else "Локальное расписание", style = MaterialTheme.typography.titleSmall)
                        Text(if (cloudMode) "Сервер отправит сообщение в назначенное время; очередь синхронизируется между устройствами." else "Очередь зашифрована на этом устройстве; Android должен запустить задачу.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = cloudMode, onCheckedChange = { cloudMode = it; editing = null; editingCloud = null; error = null })
                }
                if (cloudMode) Text("Важно: для облачной отправки текст временно хранится на сервере так же, как обычные сообщения в облачных чатах. В чатах с E2E/MLS этот режим запрещён.", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(body, { body = it.take(20_000) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4, label = { Text("Текст сообщения") }, enabled = !storageCorrupt || cloudMode)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = ::pickDate, modifier = Modifier.weight(1f)) { Text("Дата") }
                    OutlinedButton(onClick = ::pickTime, modifier = Modifier.weight(1f)) { Text("Время") }
                }
                Text("Отправка: ${formatter.format(Date(time))}", style = MaterialTheme.typography.bodySmall)
                if (time - System.currentTimeMillis() < 60_000L) Text("Выберите время как минимум через одну минуту.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                if (!cloudMode) Text("Локальная очередь хранится с шифрованием Android Keystore. Это устройство должно оставаться включённым и иметь сеть. Очередь не синхронизируется с другими устройствами.", style = MaterialTheme.typography.bodySmall)
                if (storageCorrupt) Text(
                    if (cloudMode) "Локальная очередь повреждена, но это не блокирует облачное расписание. Локальный режим остаётся недоступен до восстановления данных."
                    else "Зашифрованную локальную очередь не удалось прочитать. Она заблокирована от перезаписи до безопасного восстановления данных приложения.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { editing = null; editingCloud = null; body = initialText; time = System.currentTimeMillis() + 60 * 60 * 1000L }) { Text("Сбросить") }
                    Button(enabled = body.isNotBlank() && (!storageCorrupt || cloudMode) && time - System.currentTimeMillis() >= 60_000L && !cloudLoading, onClick = {
                        if (cloudMode) scope.launch {
                            cloudLoading = true
                            val result = if (editingCloud == null) gateway.scheduleCloudMessage(session, chatId, body, time)
                                else gateway.rescheduleCloudMessage(session, editingCloud!!.id, body, time)
                            cloudLoading = false
                            if (result.error == null) { error = null; editing = null; editingCloud = null; body = ""; refreshCloud(); onScheduled() }
                            else error = result.error
                        } else {
                            val result = if (editing == null) ScheduledMessageScheduler.schedule(context, session, chatId, body, time)
                            else ScheduledMessageScheduler.reschedule(context, session, editing!!.id, chatId, body, time)
                            result.onSuccess { error = null; editing = null; body = ""; refresh(); onScheduled() }
                                .onFailure { error = it.message ?: "Не удалось запланировать сообщение." }
                        }
                    }) { Text(if (cloudLoading) "Сохранение…" else if ((cloudMode && editingCloud != null) || (!cloudMode && editing != null)) "Сохранить" else "Запланировать") }
                }
                HorizontalDivider()
                val queueCount = if (cloudMode) cloudRows.size else rows.size
                Text("Очередь этого чата ($queueCount)", style = MaterialTheme.typography.titleSmall)
                if (cloudMode && cloudLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (queueCount == 0) Text("Запланированных сообщений нет.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (cloudMode) items(cloudRows, key = { it.id }) { item ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(item.body.ifBlank { "Текст удалён: расписание больше не может быть отправлено." }, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                                Text("${formatter.format(Date(item.scheduledAtEpochMs))} · ${item.status}", style = MaterialTheme.typography.labelSmall)
                                item.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    if (item.status == "pending") TextButton(onClick = { editingCloud = item; editing = null; body = item.body; time = item.scheduledAtEpochMs }) { Text("Изменить") }
                                    if (item.status == "pending" || item.status == "failed") TextButton(onClick = { scope.launch {
                                        val result = gateway.cancelCloudScheduledMessage(session, item.id)
                                        if (result.error != null) error = result.error else { error = null; refreshCloud(); if (editingCloud?.id == item.id) editingCloud = null }
                                    } }) { Text("Отменить") }
                                }
                            }
                        }
                    }
                    else items(rows.sortedBy { it.scheduledAtEpochMs }, key = { it.id }) { item ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(item.text, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                                Text("${formatter.format(Date(item.scheduledAtEpochMs))} · ${item.status}", style = MaterialTheme.typography.labelSmall)
                                item.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    if (item.status == "pending" || item.status == "failed") TextButton(onClick = {
                                        editing = item; editingCloud = null; body = item.text; time = item.scheduledAtEpochMs
                                    }) { Text("Изменить") }
                                    if (item.status == "pending" || item.status == "failed") TextButton(onClick = {
                                        ScheduledMessageScheduler.cancel(context, item.id); refresh()
                                    }) { Text("Отменить") }
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(androidx.compose.ui.Alignment.End)) { Text("Закрыть") }
            }
        }
    }
}
