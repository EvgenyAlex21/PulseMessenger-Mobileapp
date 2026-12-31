package com.pulse.messenger

import com.pulse.messenger.cloud.*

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
    onClose: () -> Unit,
    dontMarkRead: Boolean = false
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val outbox = remember(session.userId) { PendingMessageOutbox(context) }
    var topics by remember(chat.id) { mutableStateOf<List<GroupTopicUi>>(emptyList()) }
    var selectedTopic by remember(chat.id) { mutableStateOf<GroupTopicUi?>(null) }
    var canCreateTopics by remember(chat.id) { mutableStateOf(false) }
    var canManageTopics by remember(chat.id) { mutableStateOf(false) }
    var canDeleteTopics by remember(chat.id) { mutableStateOf(false) }
    var messages by remember(chat.id) { mutableStateOf<List<MessageUi>>(emptyList()) }
    var hasOlderMessages by remember(chat.id) { mutableStateOf(false) }
    var loadingOlderMessages by remember(chat.id) { mutableStateOf(false) }
    var selectedThreadRoot by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var draft by remember(chat.id, selectedTopic?.id, selectedThreadRoot?.serverId) { mutableStateOf("") }
    var loading by remember(chat.id) { mutableStateOf(true) }
    var busy by remember(chat.id) { mutableStateOf(false) }
    var error by remember(chat.id) { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var showEditDialog by remember { mutableStateOf(false) }
    var editTitle by remember { mutableStateOf("") }
    var editDescription by remember { mutableStateOf("") }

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
            val fetched = result.value.orEmpty()
            val oldestFetched = fetched.firstOrNull()?.createdAt
            val preservedOlder = if (oldestFetched.isNullOrBlank()) emptyList() else messages.filter {
                !it.createdAt.isNullOrBlank() && it.createdAt!! < oldestFetched
            }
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
            val byClient = fetched.mapNotNull { it.clientMessageId }.toSet()
            messages = (preservedOlder + fetched + local.filterNot { localMessage -> localMessage.clientMessageId?.let(byClient::contains) == true })
                .distinctBy { it.serverId ?: it.clientMessageId ?: "local:${it.id}" }
                .sortedBy { it.createdAt ?: it.id.toString() }
            hasOlderMessages = fetched.size == 100
        } else error = result.error
    }

    fun loadOlderMessages() {
        val topic = selectedTopic ?: return
        if (loadingOlderMessages || !hasOlderMessages) return
        val cursor = messages.firstOrNull { !it.serverId.isNullOrBlank() }?.createdAt
        if (cursor.isNullOrBlank()) {
            hasOlderMessages = false
            return
        }
        loadingOlderMessages = true
        scope.launch {
            val result = gateway.loadGroupTopicMessages(session, chat.id, topic.id, selectedThreadRoot?.serverId, cursor)
            if (result.error != null) error = result.error
            else {
                val older = result.value.orEmpty()
                messages = (older + messages)
                    .distinctBy { it.serverId ?: it.clientMessageId ?: "local:${it.id}" }
                    .sortedBy { it.createdAt ?: it.id.toString() }
                hasOlderMessages = older.size == 100
            }
            loadingOlderMessages = false
        }
    }

    LaunchedEffect(chat.id, session.userId) {
        val permissions = gateway.canCurrentUserCreateGroupTopics(session, chat.id)
        canCreateTopics = permissions.value == true
        val members = gateway.loadGroupMembers(session, chat.id).value.orEmpty()
        val role = members.firstOrNull { it.userId == session.userId }?.role
        canManageTopics = role == "owner" || role == "admin"
        canDeleteTopics = role == "owner"
        refreshTopics()
    }

    LaunchedEffect(selectedTopic?.id, selectedThreadRoot?.serverId, dontMarkRead) {
        val topic = selectedTopic ?: return@LaunchedEffect
        messages = emptyList()
        hasOlderMessages = false
        refreshMessages(topic, selectedThreadRoot?.serverId)
        if (selectedThreadRoot == null && !dontMarkRead) {
            gateway.markGroupTopicRead(session, chat.id, topic.id)
            refreshTopics()
        }
        while (true) {
            delay(15_000L)
            refreshMessages(topic, selectedThreadRoot?.serverId)
            if (selectedThreadRoot == null && !dontMarkRead) gateway.markGroupTopicRead(session, chat.id, topic.id)
        }
    }

    Column(Modifier.fillMaxSize().background(TopicBackground)) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (selectedThreadRoot != null) selectedThreadRoot = null
                else if (selectedTopic != null) {
                    selectedTopic = null
                    messages = emptyList()
                    hasOlderMessages = false
                    scope.launch { refreshTopics() }
                } else onClose()
            }) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = TopicInk) }
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        selectedThreadRoot != null -> "Ветка обсуждения"
                        selectedTopic != null -> selectedTopic!!.title
                        else -> "Темы группы"
                    }, color = TopicInk, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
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
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("${topic.messageCount} сообщений", color = TopicMuted, fontSize = 10.sp)
                                    if (topic.unreadCount > 0) {
                                        Text("${topic.unreadCount} непрочитано", color = TopicPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (topic.isPinned) Text("Закреплена", color = TopicPrimary, fontSize = 10.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = {
                                        val next = when (topic.notificationMode) { "all" -> "mentions"; "mentions" -> "muted"; else -> "all" }
                                        scope.launch {
                                            val saved = gateway.setGroupTopicPreferences(session, chat.id, topic.id, notificationMode = next)
                                            if (saved.value == true) refreshTopics() else error = saved.error
                                        }
                                    }) { Text(when (topic.notificationMode) { "mentions" -> "Только упоминания"; "muted" -> "Уведомления выкл."; else -> "Все уведомления" }, fontSize = 10.sp) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            val saved = gateway.setGroupTopicPreferences(session, chat.id, topic.id, pinned = !topic.isPinned)
                                            if (saved.value == true) refreshTopics() else error = saved.error
                                        }
                                    }) { Text(if (topic.isPinned) "Открепить" else "Закрепить", fontSize = 10.sp) }
                                    if (canManageTopics) {
                                        TextButton(onClick = {
                                            editTitle = topic.title
                                            editDescription = topic.description
                                            selectedTopic = topic
                                            showEditDialog = true
                                        }) { Text("Изменить", fontSize = 10.sp) }
                                    }
                                }
                                if (canManageTopics) {
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                val updated = gateway.setGroupTopicClosed(session, chat.id, topic.id, !topic.isClosed)
                                                if (updated.value == true) refreshTopics() else error = updated.error
                                            }
                                        }) { Text(if (topic.isClosed) "Открыть" else "Закрыть", fontSize = 11.sp) }
                                        if (canDeleteTopics) TextButton(onClick = {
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
            if (topic.isClosed) {
                Text("Тема закрыта администраторами. Новые сообщения отправлять нельзя.", color = TopicMuted, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                if (hasOlderMessages) item(key = "load_older_topic_messages") {
                    TextButton(onClick = { loadOlderMessages() }, enabled = !loadingOlderMessages,
                        modifier = Modifier.fillMaxWidth()) {
                        if (loadingOlderMessages) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Загрузить предыдущие сообщения")
                    }
                }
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
            if (!topic.isClosed) {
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

    if (showEditDialog) {
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("Изменить тему") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(editTitle, { editTitle = it.take(80) }, label = { Text("Название") }, singleLine = true)
                    OutlinedTextField(editDescription, { editDescription = it.take(500) }, label = { Text("Описание") }, minLines = 2, maxLines = 4)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val topic = selectedTopic ?: return@TextButton
                    scope.launch {
                        busy = true
                        val result = gateway.updateGroupTopic(session, chat.id, topic.id, editTitle, editDescription)
                        if (result.value == true) {
                            selectedTopic = topic.copy(title = editTitle.trim(), description = editDescription.trim())
                            showEditDialog = false
                            refreshTopics()
                        } else error = result.error
                        busy = false
                    }
                }, enabled = editTitle.isNotBlank() && !busy) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showEditDialog = false }) { Text("Отмена") } }
        )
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
