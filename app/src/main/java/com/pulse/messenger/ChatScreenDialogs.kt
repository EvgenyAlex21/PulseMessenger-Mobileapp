package com.pulse.messenger

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.PendingChatMutation
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.EncryptedDraftSnapshot
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.data.PortableDraftCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class ChatScreenDialogState(
    val draft: MutableState<String>,
    val showRetentionDialog: MutableState<Boolean>,
    val showMutationConflicts: MutableState<Boolean>,
    val visibleMutationConflicts: MutableState<List<PendingChatMutation>>,
    val retentionTtlSeconds: MutableState<Long>,
    val retentionStartFrom: MutableState<String>,
    val retentionSaving: MutableState<Boolean>,
    val retentionCategory: MutableState<String>,
    val retentionExcludedSenders: MutableState<String>,
    val showCloudDraftDialog: MutableState<Boolean>,
    val cloudDraftPassphrase: MutableState<String>,
    val cloudDraftBusy: MutableState<Boolean>,
    val draftConflictRemote: MutableState<EncryptedDraftSnapshot?>,
    val draftConflictText: MutableState<String?>,
    val showDraftConflict: MutableState<Boolean>,
    val replyTarget: MutableState<MessageUi?>,
    val actionTarget: MutableState<MessageUi?>,
    val editTarget: MutableState<MessageUi?>,
    val editDraft: MutableState<String>,
    val showStickerReactionPicker: MutableState<Boolean>,
    val stickerReactionTarget: MutableState<MessageUi?>,
    val showScheduledMessages: MutableState<Boolean>,
    val reportTarget: MutableState<MessageUi?>
)

@Composable
internal fun ChatScreenDialogs(
    chat: ChatUi,
    context: Context,
    gateway: SupabaseGateway?,
    session: SupabaseSession?,
    draftOutbox: PendingMessageOutbox,
    draftScope: String,
    draftPersistenceScope: CoroutineScope,
    mutationOutbox: PendingMessageOutbox?,
    draftOwnerId: String?,
    onConflictResolved: () -> Unit,
    onReactMessage: (MessageUi, String) -> Unit,
    onReportMessage: (MessageUi, String) -> Unit,
    onEditMessage: (MessageUi, String) -> Unit,
    onDeleteMessage: (MessageUi) -> Unit,
    onModerateDeleteMessage: (MessageUi) -> Unit,
    onPinMessage: (MessageUi, Boolean) -> Unit,
    onForwardMessage: (MessageUi) -> Unit,
    onIndexAttachment: (com.pulse.messenger.data.AttachmentUi) -> Unit,
    clearComposerDraft: () -> Unit,
    state: ChatScreenDialogState
) {
    var draft by state.draft
    var showRetentionDialog by state.showRetentionDialog
    var showMutationConflicts by state.showMutationConflicts
    var visibleMutationConflicts by state.visibleMutationConflicts
    var retentionTtlSeconds by state.retentionTtlSeconds
    var retentionStartFrom by state.retentionStartFrom
    var retentionSaving by state.retentionSaving
    var retentionCategory by state.retentionCategory
    var retentionExcludedSenders by state.retentionExcludedSenders
    var showCloudDraftDialog by state.showCloudDraftDialog
    var cloudDraftPassphrase by state.cloudDraftPassphrase
    var cloudDraftBusy by state.cloudDraftBusy
    var draftConflictRemote by state.draftConflictRemote
    var draftConflictText by state.draftConflictText
    var showDraftConflict by state.showDraftConflict
    var replyTarget by state.replyTarget
    var actionTarget by state.actionTarget
    var editTarget by state.editTarget
    var editDraft by state.editDraft
    var showStickerReactionPicker by state.showStickerReactionPicker
    var stickerReactionTarget by state.stickerReactionTarget
    var showScheduledMessages by state.showScheduledMessages
    var reportTarget by state.reportTarget

    if (showCloudDraftDialog) {
        AlertDialog(
            onDismissRequest = { if (!cloudDraftBusy) { showCloudDraftDialog = false; cloudDraftPassphrase = "" } },
            title = { Text("Черновик на других устройствах") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введите одну и ту же фразу-пароль на каждом устройстве. Сервер хранит только шифротекст; ключ Android Keystore не используется для межустройственной синхронизации.", color = PulseMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = cloudDraftPassphrase, onValueChange = { cloudDraftPassphrase = it.take(128) },
                        label = { Text("Общая фраза-пароль (от 12 символов)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    Text("Локальная версия остаётся зашифрованной на этом устройстве.", color = PulseMuted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(enabled = !cloudDraftBusy && cloudDraftPassphrase.length >= 12 && draft.isNotBlank(), onClick = {
                        val api = gateway; val active = session
                        if (api == null || active == null) return@TextButton
                        cloudDraftBusy = true
                        draftPersistenceScope.launch {
                            try {
                                val latest = api.loadEncryptedChatDraft(active, chat.id)
                                val remote = latest.value ?: if (latest.error == null) null else throw IllegalStateException(latest.error)
                                val base = remote?.revision ?: 0L
                                val envelope = PortableDraftCrypto.encrypt(active.userId, chat.id, draft, cloudDraftPassphrase.toCharArray())
                                val saved = api.saveEncryptedChatDraftCas(active, chat.id, PortableDraftCrypto.deviceId(context), base, base + 1L, envelope.ciphertext, envelope.sha256)
                                val result = saved.value
                                if (result?.optString("status") == "applied") {
                                    Toast.makeText(context, "Зашифрованный черновик синхронизирован.", Toast.LENGTH_SHORT).show()
                                    showCloudDraftDialog = false; cloudDraftPassphrase = ""
                                } else if (result?.optString("status") == "conflict") {
                                    val fresh = api.loadEncryptedChatDraft(active, chat.id).value
                                    val plain = fresh?.let { PortableDraftCrypto.decrypt(active.userId, chat.id, it.encryptedPayload, it.payloadHash, cloudDraftPassphrase.toCharArray()) }
                                    draftConflictRemote = fresh; draftConflictText = plain
                                    showCloudDraftDialog = false; showDraftConflict = true
                                } else throw IllegalStateException(saved.error ?: "Не удалось сохранить черновик.")
                            } catch (error: Exception) {
                                Toast.makeText(context, error.message ?: "Ошибка синхронизации черновика.", Toast.LENGTH_LONG).show()
                            } finally { cloudDraftBusy = false }
                        }
                    }) { Text(if (cloudDraftBusy) "Сохранение…" else "Сохранить текущий черновик") }
                    TextButton(enabled = !cloudDraftBusy && cloudDraftPassphrase.length >= 12, onClick = {
                        val api = gateway; val active = session
                        if (api == null || active == null) return@TextButton
                        cloudDraftBusy = true
                        draftPersistenceScope.launch {
                            try {
                                val loaded = api.loadEncryptedChatDraft(active, chat.id)
                                val remote = loaded.value ?: if (loaded.error == null) null else throw IllegalStateException(loaded.error)
                                if (remote == null) throw IllegalStateException("Облачного черновика пока нет.")
                                val plain = PortableDraftCrypto.decrypt(active.userId, chat.id, remote.encryptedPayload, remote.payloadHash, cloudDraftPassphrase.toCharArray())
                                if (draft.isNotBlank() && draft != plain) {
                                    draftConflictRemote = remote; draftConflictText = plain
                                    showCloudDraftDialog = false; showDraftConflict = true
                                } else {
                                    draft = plain
                                    withContext(Dispatchers.IO) { draftOutbox.saveDraft(draftScope, chat.id, plain) }
                                    Toast.makeText(context, "Облачный черновик загружен.", Toast.LENGTH_SHORT).show()
                                    showCloudDraftDialog = false; cloudDraftPassphrase = ""
                                }
                            } catch (error: Exception) {
                                Toast.makeText(context, error.message ?: "Не удалось открыть облачный черновик. Проверьте фразу-пароль.", Toast.LENGTH_LONG).show()
                            } finally { cloudDraftBusy = false }
                        }
                    }) { Text("Загрузить из облака") }
                }
            },
            dismissButton = { TextButton(enabled = !cloudDraftBusy, onClick = { showCloudDraftDialog = false; cloudDraftPassphrase = "" }) { Text("Закрыть") } }
        )
    }

    if (showDraftConflict) {
        AlertDialog(
            onDismissRequest = { showDraftConflict = false; cloudDraftPassphrase = "" },
            title = { Text("Конфликт черновиков") },
            text = { Text("На другом устройстве черновик был изменён. Выберите версию, которую оставить. Серверная запись не перезаписывается автоматически.", color = PulseMuted) },
            confirmButton = {
                TextButton(onClick = {
                    draft = draftConflictText.orEmpty()
                    draftPersistenceScope.launch(Dispatchers.IO) { draftOutbox.saveDraft(draftScope, chat.id, draft) }
                    showDraftConflict = false; cloudDraftPassphrase = ""; draftConflictRemote = null; draftConflictText = null
                }) { Text("Использовать облачную") }
            },
            dismissButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = {
                        val api = gateway; val active = session; val remote = draftConflictRemote
                        if (api != null && active != null && remote != null && cloudDraftPassphrase.length >= 12) {
                            cloudDraftBusy = true
                            draftPersistenceScope.launch {
                                try {
                                    val envelope = PortableDraftCrypto.encrypt(active.userId, chat.id, draft, cloudDraftPassphrase.toCharArray())
                                    val saved = api.saveEncryptedChatDraftCas(active, chat.id, PortableDraftCrypto.deviceId(context), remote.revision, remote.revision + 1L, envelope.ciphertext, envelope.sha256)
                                    if (saved.value?.optString("status") == "applied") Toast.makeText(context, "Локальная версия сохранена поверх облачной.", Toast.LENGTH_SHORT).show()
                                    else Toast.makeText(context, "Облачная версия успела измениться. Повторите сравнение.", Toast.LENGTH_LONG).show()
                                } catch (error: Exception) { Toast.makeText(context, error.message ?: "Не удалось разрешить конфликт.", Toast.LENGTH_LONG).show() }
                                finally { cloudDraftBusy = false; showDraftConflict = false; cloudDraftPassphrase = ""; draftConflictRemote = null; draftConflictText = null }
                            }
                        } else { showDraftConflict = false; cloudDraftPassphrase = "" }
                    }) { Text("Оставить локальную") }
                }
            }
        )
    }

    if (showMutationConflicts) {
        AlertDialog(
            onDismissRequest = { showMutationConflicts = false },
            title = { Text("Конфликты синхронизации") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (visibleMutationConflicts.isEmpty()) Text("Неразрешённых конфликтов для этого чата нет.", color = PulseMuted)
                    visibleMutationConflicts.forEach { conflict ->
                        Column(Modifier.fillMaxWidth().background(PulseBackground, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(conflict.kind.replace('_', ' ').replaceFirstChar { it.uppercase() }, color = PulseInk, fontWeight = FontWeight.SemiBold)
                            Text(conflict.lastError ?: "Серверная версия изменилась.", color = PulseMuted, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = {
                                    mutationOutbox?.removeMutation(draftOwnerId.orEmpty(), conflict.operationId)
                                    visibleMutationConflicts = visibleMutationConflicts.filterNot { it.operationId == conflict.operationId }
                                    onConflictResolved()
                                }) { Text("Оставить серверную") }
                                TextButton(enabled = conflict.serverRevision != null, onClick = {
                                    val box = mutationOutbox
                                    if (box != null && conflict.serverRevision != null) {
                                        box.removeMutation(draftOwnerId.orEmpty(), conflict.operationId)
                                        box.enqueueMutation(draftOwnerId.orEmpty(), conflict.copy(
                                            operationId = java.util.UUID.randomUUID().toString(), baseRevision = conflict.serverRevision,
                                            serverRevision = null, attempts = 0, nextAttemptAtEpochMs = 0L,
                                            lastError = null, createdAtEpochMs = System.currentTimeMillis()
                                        ))
                                        visibleMutationConflicts = visibleMutationConflicts.filterNot { it.operationId == conflict.operationId }
                                        OutboxSyncWorker.enqueue(context)
                                        Toast.makeText(context, "Изменение поставлено в очередь с новой базовой версией.", Toast.LENGTH_SHORT).show()
                                    }
                                }) { Text("Повторить моё") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMutationConflicts = false }) { Text("Закрыть") } }
        )
    }

    if (showRetentionDialog) {
        AlertDialog(
            onDismissRequest = { if (!retentionSaving) showRetentionDialog = false },
            title = { Text("Исчезающие сообщения") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Новые сообщения будут автоматически удаляться по выбранному сроку. История до изменения настройки не затрагивается.", color = PulseMuted, fontSize = 12.sp)
                    Text("Категория", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("all" to "Все", "text" to "Текст", "media" to "Медиа", "voice" to "Голос", "file" to "Файлы", "sticker" to "Стикеры").forEach { (key, label) ->
                            FilterChip(selected = retentionCategory == key, onClick = { retentionCategory = key }, label = { Text(label, fontSize = 11.sp) })
                        }
                    }
                    Text("Срок хранения", fontWeight = FontWeight.SemiBold)
                    listOf(0L to "Выключено", 3_600L to "1 час", 86_400L to "1 день", 604_800L to "7 дней", 2_592_000L to "30 дней").forEach { (seconds, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { retentionTtlSeconds = seconds }) {
                            RadioButton(selected = retentionTtlSeconds == seconds, onClick = { retentionTtlSeconds = seconds })
                            Text(label, color = PulseInk, fontSize = 13.sp)
                        }
                    }
                    if (retentionCategory != "all") {
                        OutlinedTextField(
                            value = retentionExcludedSenders,
                            onValueChange = { retentionExcludedSenders = it.take(4000) },
                            label = { Text("Исключить отправителей (UUID через запятую)") },
                            supportingText = { Text("Пустое поле — без исключений. Не более 100 UUID.") },
                            minLines = 1, maxLines = 3
                        )
                    }
                    if (retentionTtlSeconds > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text("Начало отсчёта", fontWeight = FontWeight.SemiBold)
                        listOf("after_send" to "С момента отправки", "after_read" to "После прочтения получателем").forEach { (mode, label) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { retentionStartFrom = mode }) {
                                RadioButton(selected = retentionStartFrom == mode, onClick = { retentionStartFrom = mode })
                                Text(label, color = PulseInk, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !retentionSaving, onClick = {
                    val api = gateway
                    val active = session
                    if (api == null || active == null) {
                        Toast.makeText(context, "Настройка доступна только в облачном чате.", Toast.LENGTH_LONG).show()
                        showRetentionDialog = false
                    } else {
                        retentionSaving = true
                        draftPersistenceScope.launch {
                            val excluded = if (retentionCategory == "all") emptyList() else
                                retentionExcludedSenders.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
                            val result = if (retentionCategory == "all") {
                                api.updateChatRetentionSettings(active, chat.id, retentionTtlSeconds, retentionStartFrom)
                            } else {
                                api.updateChatRetentionCategory(active, chat.id, retentionCategory, retentionTtlSeconds, retentionStartFrom, excluded)
                            }
                            retentionSaving = false
                            if (result.error == null) {
                                Toast.makeText(context, "Настройки исчезающих сообщений сохранены.", Toast.LENGTH_SHORT).show()
                                showRetentionDialog = false
                            } else if (isRetryableNetworkError(result.error)) {
                                val payload = org.json.JSONObject().put("category", retentionCategory).put("ttl_seconds", retentionTtlSeconds)
                                    .put("start_from", retentionStartFrom).put("excluded_sender_ids", org.json.JSONArray(excluded))
                                withContext(Dispatchers.IO) { (mutationOutbox ?: PendingMessageOutbox(context)).enqueueMutation(active.userId, PendingChatMutation(
                                    operationId = UUID.randomUUID().toString(), kind = "retention_policy", chatId = chat.id,
                                    baseRevision = chat.syncRevision, payloadJson = payload.toString()
                                )) }
                                OutboxSyncWorker.enqueue(context)
                                Toast.makeText(context, "Настройка сохранена в офлайн-очередь и синхронизируется после подключения.", Toast.LENGTH_LONG).show()
                                showRetentionDialog = false
                            } else Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text(if (retentionSaving) "Сохранение…" else "Сохранить") }
            },
            dismissButton = { TextButton(enabled = !retentionSaving, onClick = { showRetentionDialog = false }) { Text("Отмена") } }
        )
    }

    if (showScheduledMessages && session != null && gateway != null) {
        com.pulse.messenger.scheduling.ScheduledMessagesDialog(gateway, session, chat.id, draft,
            onDismiss = { showScheduledMessages = false },
            onScheduled = { clearComposerDraft(); replyTarget = null })
    }
    if (showStickerReactionPicker && session != null && gateway != null && stickerReactionTarget != null) {
        StickerPickerDialog(gateway, session, onDismiss = { showStickerReactionPicker = false; stickerReactionTarget = null },
            onSend = { reaction -> onReactMessage(stickerReactionTarget!!, reaction); showStickerReactionPicker = false; stickerReactionTarget = null },
            onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }, asReaction = true)
    }

    actionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(if (target.deleted) "Сообщение удалено" else "Действия с сообщением") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!target.deleted) {
                        TextButton(onClick = { replyTarget = target; actionTarget = null }) { Text("Ответить") }
                        if (target.attachment == null) {
                            if (target.serverId != null) TextButton(onClick = { onForwardMessage(target); actionTarget = null }) { Text("Переслать") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("👍", "❤️", "😂", "😮", "😢", "🔥").forEach { emoji ->
                                TextButton(onClick = { onReactMessage(target, emoji); actionTarget = null }) { Text(emoji) }
                            }
                            if (gateway != null && session != null) TextButton(onClick = { stickerReactionTarget = target; showStickerReactionPicker = true; actionTarget = null }) { Text("🎨") }
                        }
                        val indexedAttachments = target.attachments.ifEmpty { listOfNotNull(target.attachment) }
                        indexedAttachments.forEach { attachment ->
                            when {
                                attachment.mimeType.startsWith("image/") || attachment.mimeType.equals("application/pdf", true) ->
                                    TextButton(onClick = { onIndexAttachment(attachment); actionTarget = null }) {
                                        Text("Распознать и индексировать: ${attachment.fileName.take(24)}")
                                    }
                                attachment.mimeType.startsWith("audio/") ->
                                    TextButton(onClick = { onIndexAttachment(attachment); actionTarget = null }) {
                                        Text("Транскрибировать и индексировать: ${attachment.fileName.take(24)}")
                                    }
                            }
                        }
                        TextButton(onClick = { onPinMessage(target, !target.pinned); actionTarget = null }) {
                            Text(if (target.pinned) "Открепить" else "Закрепить")
                        }
                        if (target.isMine && target.serverId != null && target.messageType == "text") {
                            TextButton(onClick = { editDraft = target.text; editTarget = target; actionTarget = null }) { Text("Изменить") }
                            TextButton(onClick = { onDeleteMessage(target); actionTarget = null }) { Text("Удалить") }
                        }
                        if (chat.kind == ChatKind.GROUP && !target.isMine && target.serverId != null) {
                            TextButton(onClick = { reportTarget = target; actionTarget = null }) {
                                Text("Пожаловаться модераторам", color = Color(0xFFB3261E))
                            }
                            TextButton(onClick = { onModerateDeleteMessage(target); actionTarget = null }) {
                                Text("Удалить у всех (модератор)", color = Color(0xFFB3261E))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionTarget = null }) { Text("Закрыть") } }
        )
    }

    reportTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { reportTarget = null },
            title = { Text("Пожаловаться на сообщение") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Выберите причину. Жалоба попадёт в очередь модерации группы.", color = PulseMuted, fontSize = 12.sp)
                    listOf("Спам", "Оскорбления или травля", "Насилие или угрозы", "Запрещённый контент", "Другое").forEach { reason ->
                        TextButton(onClick = { onReportMessage(target, reason); reportTarget = null }) { Text(reason) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { reportTarget = null }) { Text("Отмена") } }
        )
    }

    editTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("Изменить сообщение") },
            text = {
                OutlinedTextField(value = editDraft, onValueChange = { editDraft = it }, minLines = 2, maxLines = 5)
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleaned = editDraft.trim()
                    if (cleaned.isNotEmpty()) onEditMessage(target, cleaned)
                    editTarget = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("Отмена") } }
        )
    }
}
