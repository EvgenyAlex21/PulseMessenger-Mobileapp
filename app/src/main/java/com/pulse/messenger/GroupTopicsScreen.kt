package com.pulse.messenger

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.cloud.GroupTopicUi
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.PendingTextMessage
import com.pulse.messenger.data.RichMessageText
import com.pulse.messenger.data.ChatUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TopicInk = Color(0xFF20243A)
private val TopicMuted = Color(0xFF85899D)
private val TopicPrimary = Color(0xFF5865E8)
private val TopicBackground = Color(0xFFF6F7FB)

@Composable
fun GroupTopicsScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    chat: ChatUi,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val outbox = remember(session.userId) { PendingMessageOutbox(context) }
    var topics by remember(chat.id) { mutableStateOf<List<GroupTopicUi>>(emptyList()) }
    var selectedTopic by remember(chat.id) { mutableStateOf<GroupTopicUi?>(null) }
    var canCreateTopics by remember(chat.id) { mutableStateOf(false) }
    var canManageTopics by remember(chat.id) { mutableStateOf(false) }
    var messages by remember(chat.id) { mutableStateOf<List<MessageUi>>(emptyList()) }
    var selectedThreadRoot by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var draft by remember(chat.id, selectedTopic?.id, selectedThreadRoot?.serverId) { mutableStateOf("") }
    var loading by remember(chat.id) { mutableStateOf(true) }
    var busy by remember(chat.id) { mutableStateOf(false) }
    var error by remember(chat.id) { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }

    suspend fun refreshTopics() {
        loading = true
        val result = gateway.listGroupTopics(session, chat.id)
        topics = result.value.orEmpty()
        error = result.error
        loading = false
    }

    suspend fun refreshMessages(topic: GroupTopicUi, threadRoot: String? = selectedThreadRoot?.serverId) {
        val result = gateway.loadGroupTopicMessages(session, chat.id, topic.id, threadRoot)
        if (result.value != null) {
            val pending = withContext(Dispatchers.IO) {
                outbox.pending(session.userId).filter { it.chatId == chat.id && it.topicId == topic.id && it.threadRootId == threadRoot }
            }
            val local = pending.map { item ->
                MessageUi(
                    id = item.createdAtEpochMs,
                    text = item.attachmentName ?: item.text,
                    time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.createdAtEpochMs)),
                    isMine = true,
                    read = false,
                    deliveryStatus = DeliveryStatus.QUEUED,
                    messageType = item.attachmentMessageType ?: "text",
                    clientMessageId = item.clientMessageId,
                    topicId = item.topicId,
                    threadRootId = item.threadRootId
                )
            }
            val byClient = result.value.orEmpty().mapNotNull { it.clientMessageId }.toSet()
            messages = (result.value.orEmpty() + local.filterNot { localMessage -> localMessage.clientMessageId?.let(byClient::contains) == true })
                .distinctBy { it.serverId ?: it.clientMessageId ?: "local:${it.id}" }
                .sortedBy { it.createdAt ?: it.id.toString() }
        } else error = result.error
    }

    LaunchedEffect(chat.id, session.userId) {
        val permissions = gateway.canCurrentUserCreateGroupTopics(session, chat.id)
        canCreateTopics = permissions.value == true
        val members = gateway.loadGroupMembers(session, chat.id).value.orEmpty()
        val role = members.firstOrNull { it.userId == session.userId }?.role
        canManageTopics = role == "owner" || role == "admin"
        refreshTopics()
    }

    LaunchedEffect(selectedTopic?.id, selectedThreadRoot?.serverId) {
        val topic = selectedTopic ?: return@LaunchedEffect
        refreshMessages(topic, selectedThreadRoot?.serverId)
        while (true) {
            delay(15_000L)
            refreshMessages(topic, selectedThreadRoot?.serverId)
        }
    }

    Column(Modifier.fillMaxSize().background(TopicBackground)) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (selectedThreadRoot != null) selectedThreadRoot = null
                else if (selectedTopic != null) { selectedTopic = null; messages = emptyList() }
                else onClose()
            }) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = TopicInk) }
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        selectedThreadRoot != null -> "Ветка обсуждения"
                        selectedTopic != null -> selectedTopic!!.title
                        else -> "Темы группы"
                    }, color = TopicInk, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(chat.title, color = TopicMuted, fontSize = 11.sp)
            }
            IconButton(onClick = { scope.launch { if (selectedTopic == null) refreshTopics() else refreshMessages(selectedTopic!!, selectedThreadRoot?.serverId) } }) {
                Icon(Icons.Default.Refresh, contentDescription = "Обновить", tint = TopicPrimary)
            }
            if (selectedTopic == null && canCreateTopics) {
                IconButton(onClick = { showCreateDialog = true }) { Icon(Icons.Default.Add, contentDescription = "Создать тему", tint = TopicPrimary) }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp), fontSize = 12.sp) }

        if (selectedTopic == null) {
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }
            } else if (topics.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Forum, contentDescription = null, tint = TopicMuted, modifier = Modifier.size(42.dp))
                        Text("В группе пока нет тем", color = TopicInk, fontWeight = FontWeight.SemiBold)
                        Text("Создайте тему, чтобы разделить обсуждения по направлениям.", color = TopicMuted, fontSize = 12.sp)
                        if (canCreateTopics) Button(onClick = { showCreateDialog = true }) { Text("Создать первую тему") }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(topics, key = { it.id }) { topic ->
                        Card(
                            Modifier.fillMaxWidth().clickable { selectedTopic = topic; selectedThreadRoot = null },
                            shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(topic.title, color = TopicInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text(if (topic.isClosed) "Закрыта" else "Открыта", color = if (topic.isClosed) Color(0xFFB3261E) else Color(0xFF23865F), fontSize = 10.sp)
                                }
                                if (topic.description.isNotBlank()) Text(topic.description, color = TopicMuted, fontSize = 12.sp)
                                Text("${topic.messageCount} сообщений", color = TopicMuted, fontSize = 10.sp)
                                if (canManageTopics) {
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                val updated = gateway.setGroupTopicClosed(session, chat.id, topic.id, !topic.isClosed)
                                                if (updated.value == true) refreshTopics() else error = updated.error
                                            }
                                        }) { Text(if (topic.isClosed) "Открыть" else "Закрыть", fontSize = 11.sp) }
                                        TextButton(onClick = {
                                            scope.launch {
                                                val deleted = gateway.deleteGroupTopic(session, chat.id, topic.id)
                                                if (deleted.value == true) refreshTopics() else error = deleted.error
                                            }
                                        }) { Text("Удалить", color = Color(0xFFB3261E), fontSize = 11.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val topic = selectedTopic!!
            if (selectedThreadRoot != null) {
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Исходное сообщение", color = TopicPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        RichMessageText(selectedThreadRoot!!.text, color = TopicInk)
                    }
                }
            }
            if (topic.isClosed && !canManageTopics) {
                Text("Тема закрыта администраторами. Новые сообщения отправлять нельзя.", color = TopicMuted, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                items(messages, key = { it.serverId ?: it.clientMessageId ?: "${it.id}" }) { msg ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (msg.isMine) "Вы" else (msg.replyAuthorName ?: "Участник"), color = TopicPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                Text(msg.time, color = TopicMuted, fontSize = 9.sp)
                                if (msg.deliveryStatus == DeliveryStatus.QUEUED) Text(" · в очереди", color = TopicMuted, fontSize = 9.sp)
                            }
                            if (msg.text.isNotBlank()) RichMessageText(msg.text, color = TopicInk)
                            if (selectedThreadRoot == null && !msg.serverId.isNullOrBlank()) {
                                TextButton(onClick = { selectedThreadRoot = msg }) { Text("Ответить в ветке") }
                            }
                        }
                    }
                }
            }
            if (!topic.isClosed || canManageTopics) {
                Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                        placeholder = { Text(if (selectedThreadRoot == null) "Сообщение в теме…" else "Ответ в ветке…") },
                        maxLines = 4, colors = TextFieldDefaults.colors(
                            focusedContainerColor = TopicBackground, unfocusedContainerColor = TopicBackground,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                        ), shape = RoundedCornerShape(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(
                        onClick = {
                            val text = draft.trim()
                            if (text.isNotBlank()) {
                                val clientId = UUID.randomUUID().toString()
                                val now = System.currentTimeMillis()
                                val item = PendingTextMessage(
                                    clientMessageId = clientId, chatId = chat.id, text = text, replyToServerId = null,
                                    createdAtEpochMs = now, topicId = topic.id, threadRootId = selectedThreadRoot?.serverId
                                )
                                busy = true
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { outbox.enqueue(session.userId, item) } }
                                        .onSuccess {
                                            messages = messages + MessageUi(
                                                id = now, text = text, time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)),
                                                isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED,
                                                clientMessageId = clientId, topicId = topic.id, threadRootId = selectedThreadRoot?.serverId
                                            )
                                            draft = ""
                                            OutboxSyncWorker.enqueue(context)
                                        }
                                        .onFailure { error = it.message ?: "Не удалось сохранить сообщение в очередь." }
                                    busy = false
                                }
                            }
                        }, enabled = draft.isNotBlank() && !busy, modifier = Modifier.size(44.dp), shape = CircleShape
                    ) { Icon(Icons.Default.Add, contentDescription = "Отправить") }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Новая тема") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newTitle, { newTitle = it.take(80) }, label = { Text("Название") }, singleLine = true)
                    OutlinedTextField(newDescription, { newDescription = it.take(500) }, label = { Text("Описание") }, minLines = 2, maxLines = 4)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        val result = gateway.createGroupTopic(session, chat.id, newTitle, newDescription)
                        if (result.value != null) {
                            showCreateDialog = false; newTitle = ""; newDescription = ""; refreshTopics()
                        } else error = result.error
                        busy = false
                    }
                }, enabled = newTitle.trim().isNotBlank() && !busy) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("Отмена") } }
        )
    }
}
