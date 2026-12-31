package com.pulse.messenger

import com.pulse.messenger.cloud.*

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.content.pm.PackageManager
import android.telephony.PhoneNumberUtils
import android.graphics.Bitmap
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.ContactsContract
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.credentials.CredentialManager
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.BusinessCenter
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Button
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.BotInlineButtonUi
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.ContactUi
import com.pulse.messenger.data.LocalMessengerStore
import com.pulse.messenger.data.MainTab
import com.pulse.messenger.data.PortableDraftCrypto
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.PendingChatMutation
import com.pulse.messenger.data.PendingTextMessage
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.data.RichMessageText
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.organizeChats
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.ProfileRules
import com.pulse.messenger.media.MediaPreparation
import com.pulse.messenger.media.MediaCacheManager
import com.pulse.messenger.cloud.PulseAuthScreen
import com.pulse.messenger.cloud.PulsePasswordRecoveryScreen
import com.pulse.messenger.cloud.CloudNewChatDialog
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.OAuthPkceStore
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.account.AccountBackupCrypto
import com.pulse.messenger.account.AccountBackupArchive
import com.pulse.messenger.account.ChunkedBackupCrypto
import com.pulse.messenger.cloud.SavedGlobalSearchCloudUi
import com.pulse.messenger.cloud.CloudUserProfile
import com.pulse.messenger.cloud.BlockedUserUi
import com.pulse.messenger.cloud.MessagingPrivacyUi
import com.pulse.messenger.cloud.PasskeyUi
import com.pulse.messenger.cloud.PasskeyInputPolicy
import com.pulse.messenger.cloud.MfaGateUiState
import com.pulse.messenger.cloud.PulseMfaChallengeScreen
import com.pulse.messenger.cloud.MfaGateUnavailableScreen
import com.pulse.messenger.cloud.TotpSecurityPanel
import com.pulse.messenger.cloud.ChannelUi
import com.pulse.messenger.cloud.ChannelMessageUi
import com.pulse.messenger.cloud.ChannelMemberUi
import com.pulse.messenger.cloud.ChannelUpload
import com.pulse.messenger.cloud.ChannelCommentUi
import com.pulse.messenger.cloud.ChannelStatisticsUi
import com.pulse.messenger.cloud.ChannelScheduledPostUi
import com.pulse.messenger.cloud.ChannelAdminActionUi
import com.pulse.messenger.cloud.ChannelSubscriptionTierUi
import com.pulse.messenger.cloud.AppNotificationUi
import com.pulse.messenger.cloud.NotificationPreferenceUi
import com.pulse.messenger.cloud.NotificationMasterSettingUi
import com.pulse.messenger.cloud.NotificationQuietHoursUi
import com.pulse.messenger.cloud.GlobalSearchResultUi
import com.pulse.messenger.cloud.GroupMemberUi
import com.pulse.messenger.cloud.GroupAdminActionUi
import com.pulse.messenger.cloud.GroupPermissionsUi
import com.pulse.messenger.cloud.FriendUi
import com.pulse.messenger.cloud.FriendRequestUi
import com.pulse.messenger.cloud.SocialPostUi
import com.pulse.messenger.cloud.SocialCommentUi
import com.pulse.messenger.cloud.StoryUi
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.cloud.AuthSessionUi
import com.pulse.messenger.cloud.DeviceProofUi
import com.pulse.messenger.cloud.SessionRefreshCoordinator
import com.pulse.messenger.cloud.SessionRefreshOutcome
import java.util.UUID
import java.util.Calendar
import java.util.TimeZone
import java.text.SimpleDateFormat
import java.util.Locale
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.firebase.messaging.FirebaseMessaging
import com.pulse.messenger.push.PulseMessagingService
import com.pulse.messenger.location.awaitCurrentLocation
import com.pulse.messenger.push.NotificationQuietHours
import com.pulse.messenger.calls.CallController
import com.pulse.messenger.calls.GroupCallDialog
import com.pulse.messenger.calls.ActiveCallUi
import org.webrtc.SurfaceViewRenderer
import androidx.compose.ui.window.DialogProperties
import okhttp3.WebSocket
import kotlinx.coroutines.Job



@Composable
internal fun GroupActivitiesScreen(
    gateway: SupabaseGateway, session: SupabaseSession, chat: ChatUi, onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var tab by remember(chat.id) { mutableStateOf(0) }
    var polls by remember(chat.id) { mutableStateOf<List<GroupPollUi>>(emptyList()) }
    var events by remember(chat.id) { mutableStateOf<List<GroupEventUi>>(emptyList()) }
    var loading by remember(chat.id) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var createPoll by remember { mutableStateOf(false) }
    var createEvent by remember { mutableStateOf(false) }
    var editingEvent by remember { mutableStateOf<GroupEventUi?>(null) }
    var pollPendingDelete by remember { mutableStateOf<GroupPollUi?>(null) }
    var editingPoll by remember { mutableStateOf<GroupPollUi?>(null) }
    var question by remember { mutableStateOf("") }
    var optionsText by remember { mutableStateOf("Да\nНет") }
    var pollAnonymous by remember { mutableStateOf(false) }
    var eventTitle by remember { mutableStateOf("") }
    var eventDescription by remember { mutableStateOf("") }
    var eventDate by remember { mutableStateOf("") }

    fun refresh(showLoading: Boolean = true) {
        scope.launch {
            if (showLoading) loading = true
            val p = gateway.loadGroupPolls(session, chat.id)
            val e = gateway.loadGroupEvents(session, chat.id)
            polls = p.value.orEmpty(); events = e.value.orEmpty()
            error = p.error ?: e.error
            loading = false
        }
    }
    LaunchedEffect(chat.id) {
        refresh()
        while (true) {
            delay(15_000)
            refresh(showLoading = false)
        }
    }

    Column(Modifier.fillMaxSize().background(PulseBackground)) {
        Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk) }
            Column(Modifier.weight(1f)) {
                Text("Активности", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text(chat.title, color = PulseMuted, fontSize = 13.sp)
            }
            TextButton(onClick = { refresh() }) { Text("Обновить") }
        }
        Row(Modifier.fillMaxWidth().background(Color.White), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { tab = 0 }) { Text("Опросы (${polls.size})", color = if (tab == 0) PulsePrimary else PulseMuted) }
            TextButton(onClick = { tab = 1 }) { Text("События (${events.size})", color = if (tab == 1) PulsePrimary else PulseMuted) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { if (tab == 0) createPoll = true else createEvent = true }) {
                Text(if (tab == 0) "+ Опрос" else "+ Событие", color = PulsePrimary)
            }
        }
        error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.padding(12.dp)) }
        if (loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (tab == 0) {
            if (polls.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Опросов пока нет", color = PulseMuted) }
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(polls, key = { it.id }) { poll ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(poll.question, color = PulseInk, fontWeight = FontWeight.SemiBold)
                            if (poll.isAnonymous) Text("Анонимный опрос · личности участников не показываются", color = PulsePrimary, fontSize = 10.sp)
                            poll.options.forEach { option ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(option.text, color = PulseInk, fontSize = 13.sp)
                                        Text("${option.votes} голосов", color = PulseMuted, fontSize = 10.sp)
                                    }
                                    if (!poll.isClosed) TextButton(onClick = {
                                        scope.launch {
                                            val r = gateway.voteGroupPoll(session, poll.id, option.id)
                                            if (r.error != null) error = r.error else refresh()
                                        }
                                    }) { Text(if (option.votedByMe) "Ваш голос" else "Голосовать") }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (poll.isClosed) "Завершён" else "Открыт", color = PulseMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                if (!poll.isClosed && (poll.createdBy == session.userId)) TextButton(onClick = {
                                    scope.launch {
                                        val r = gateway.closeGroupPoll(session, poll.id)
                                        if (r.error != null) error = r.error else refresh()
                                    }
                                }) { Text("Завершить") }
                                if (poll.createdBy == session.userId && !poll.isClosed && poll.options.sumOf { it.votes } == 0) TextButton(onClick = {
                                    editingPoll = poll
                                    question = poll.question
                                    optionsText = poll.options.joinToString("\n") { it.text }
                                    pollAnonymous = poll.isAnonymous
                                }) { Text("Изменить") }
                                if (poll.createdBy == session.userId) TextButton(onClick = {
                                    pollPendingDelete = poll
                                }) { Text("Удалить", color = Color(0xFFB3261E)) }
                            }
                        }
                    }
                }
            }
        } else {
            if (events.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Событий пока нет", color = PulseMuted) }
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(events, key = { it.id }) { event ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(event.title, color = PulseInk, fontWeight = FontWeight.SemiBold)
                            Text(event.startsAt.replace("T", " ").replace("Z", " UTC"), color = PulsePrimary, fontSize = 12.sp)
                            if (event.description.isNotBlank()) Text(event.description, color = PulseMuted, fontSize = 12.sp)
                            Text("Пойдут: ${event.goingCount} · Возможно: ${event.maybeCount} · Не пойдут: ${event.declinedCount}",
                                color = PulseMuted, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val r = gateway.respondToGroupEvent(session, event.id, "going")
                                        if (r.error != null) error = r.error else refresh()
                                    }
                                }) { Text(if (event.myStatus == "going") "✓ Пойду" else "Пойду") }
                                TextButton(onClick = {
                                    scope.launch {
                                        val r = gateway.respondToGroupEvent(session, event.id, "maybe")
                                        if (r.error != null) error = r.error else refresh()
                                    }
                                }) { Text(if (event.myStatus == "maybe") "✓ Возможно" else "Возможно") }
                                TextButton(onClick = {
                                    scope.launch {
                                        val r = gateway.respondToGroupEvent(session, event.id, "declined")
                                        if (r.error != null) error = r.error else refresh()
                                    }
                                }) { Text(if (event.myStatus == "declined") "✓ Не пойду" else "Не пойду") }
                            }
                            if (event.createdBy == session.userId) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        editingEvent = event
                                        eventTitle = event.title
                                        eventDescription = event.description
                                        eventDate = event.startsAt.replace(Regex("""\.\d+"""), "")
                                    }) { Text("Изменить") }
                                    TextButton(onClick = {
                                    scope.launch {
                                        val r = gateway.deleteGroupEvent(session, event.id)
                                        if (r.error != null) error = r.error else refresh()
                                    }
                                    }) { Text("Отменить событие", color = Color(0xFFB3261E)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    pollPendingDelete?.let { target -> AlertDialog(
        onDismissRequest = { pollPendingDelete = null },
        title = { Text("Удалить опрос?") },
        text = { Text("Опрос «${target.question}» и все связанные голоса будут удалены без возможности восстановления.") },
        confirmButton = { TextButton(onClick = {
            scope.launch {
                val r = gateway.deleteGroupPoll(session, target.id)
                if (r.error != null) error = r.error else { pollPendingDelete = null; refresh() }
            }
        }) { Text("Удалить", color = Color(0xFFB3261E)) } },
        dismissButton = { TextButton(onClick = { pollPendingDelete = null }) { Text("Отмена") } }
    ) }
    if (createPoll || editingPoll != null) AlertDialog(
        onDismissRequest = { createPoll = false; editingPoll = null }, title = { Text(if (editingPoll == null) "Новый опрос" else "Изменить опрос") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(question, { question = it }, label = { Text("Вопрос") }, singleLine = true)
            OutlinedTextField(optionsText, { optionsText = it }, label = { Text("Варианты — каждый с новой строки") }, minLines = 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = pollAnonymous, onCheckedChange = { pollAnonymous = it })
                Text("Анонимный опрос", color = PulseInk, fontSize = 13.sp)
            }
        } },
        confirmButton = { TextButton(onClick = {
            val opts = optionsText.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (question.isNotBlank() && opts.size >= 2) scope.launch {
                val target = editingPoll
                val r = if (target == null) gateway.createGroupPoll(session, chat.id, question.trim(), opts, pollAnonymous)
                    else gateway.updateGroupPoll(session, target.id, question.trim(), opts, pollAnonymous)
                if (r.error != null) error = r.error else {
                    createPoll = false; editingPoll = null
                    question = ""; optionsText = "Да\nНет"; pollAnonymous = false; refresh()
                }
            } else error = "Нужны вопрос и минимум два варианта."
        }) { Text(if (editingPoll == null) "Создать" else "Сохранить") } },
        dismissButton = { TextButton(onClick = { createPoll = false; editingPoll = null }) { Text("Отмена") } }
    )
    if (createEvent || editingEvent != null) AlertDialog(
        onDismissRequest = { createEvent = false; editingEvent = null }, title = { Text(if (editingEvent == null) "Новое событие" else "Редактирование события") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(eventTitle, { eventTitle = it }, label = { Text("Название") }, singleLine = true)
            OutlinedTextField(eventDate, { eventDate = it }, label = { Text("Дата и время ISO 8601") }, placeholder = { Text("2027-01-15T18:30:00Z") }, singleLine = true)
            OutlinedTextField(eventDescription, { eventDescription = it }, label = { Text("Описание") }, minLines = 2)
        } },
        confirmButton = { TextButton(onClick = {
            val valid = eventDate.matches(Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?(Z|[+-]\d{2}:\d{2})"""))
            if (eventTitle.isNotBlank() && valid) scope.launch {
                val target = editingEvent
                val r = if (target == null) {
                    gateway.createGroupEvent(session, chat.id, eventTitle.trim(), eventDescription.trim(), eventDate)
                } else {
                    gateway.updateGroupEvent(session, target.id, eventTitle.trim(), eventDescription.trim(), eventDate)
                }
                if (r.error != null) error = r.error else {
                    createEvent = false; editingEvent = null
                    eventTitle = ""; eventDescription = ""; eventDate = ""; refresh()
                }
            } else error = "Введите название и дату в формате ISO 8601."
        }) { Text(if (editingEvent == null) "Создать" else "Сохранить") } },
        dismissButton = { TextButton(onClick = { createEvent = false; editingEvent = null }) { Text("Отмена") } }
    )
}

@Composable
internal fun GroupManagementScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    chat: ChatUi,
    outbox: PendingMessageOutbox? = null,
    onClose: () -> Unit,
    onRenamed: (String) -> Unit,
    onLeft: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var members by remember(chat.id) { mutableStateOf<List<GroupMemberUi>>(emptyList()) }
    var loading by remember(chat.id) { mutableStateOf(true) }
    var error by remember(chat.id) { mutableStateOf<String?>(null) }
    var username by remember(chat.id) { mutableStateOf("") }
    var title by remember(chat.id) { mutableStateOf(chat.title) }
    var busy by remember(chat.id) { mutableStateOf(false) }
    var confirmLeave by remember(chat.id) { mutableStateOf(false) }
    var permissions by remember(chat.id) { mutableStateOf(GroupPermissionsUi()) }
    var permissionsLoading by remember(chat.id) { mutableStateOf(true) }
    var adminActions by remember(chat.id) { mutableStateOf<List<GroupAdminActionUi>>(emptyList()) }
    var auditLoading by remember(chat.id) { mutableStateOf(true) }
    var showFullAudit by remember(chat.id) { mutableStateOf(false) }
    var reportMemberTarget by remember(chat.id) { mutableStateOf<GroupMemberUi?>(null) }
    var memberReportReason by remember(chat.id) { mutableStateOf("spam") }
    var memberReportDetails by remember(chat.id) { mutableStateOf("") }
    var memberReportSubmitting by remember(chat.id) { mutableStateOf(false) }
    val context = LocalContext.current

    fun queueOfflineGroupOperation(kind: String, payload: org.json.JSONObject, errorMessage: String?): Boolean {
        if (!isRetryableNetworkError(errorMessage) || outbox == null) return false
        scope.launch {
            withContext(Dispatchers.IO) {
                outbox.enqueueMutation(session.userId, PendingChatMutation(
                    operationId = java.util.UUID.randomUUID().toString(), kind = kind, chatId = chat.id,
                    baseRevision = chat.syncRevision, payloadJson = payload.toString()
                ))
            }
            OutboxSyncWorker.enqueue(context)
            error = "Изменение сохранено на устройстве и будет синхронизировано после восстановления сети."
        }
        return true
    }

    fun refreshAudit() {
        if (members.none { it.userId == session.userId && (it.role == "owner" || it.role == "admin") }) {
            adminActions = emptyList()
            auditLoading = false
            return
        }
        scope.launch {
            auditLoading = true
            val result = gateway.loadGroupAdminActions(session, chat.id)
            adminActions = result.value.orEmpty()
            if (result.error != null) error = result.error
            auditLoading = false
        }
    }

    fun refreshMembers() {
        scope.launch {
            loading = true
            val result = gateway.loadGroupMembers(session, chat.id)
            members = result.value.orEmpty()
            error = result.error
            loading = false
            if (members.any { it.userId == session.userId && (it.role == "owner" || it.role == "admin") }) refreshAudit()
        }
    }
    fun refreshPermissions() {
        scope.launch {
            permissionsLoading = true
            val result = gateway.loadGroupPermissions(session, chat.id)
            result.value?.let { permissions = it }
            if (result.error != null) error = result.error
            permissionsLoading = false
        }
    }
    LaunchedEffect(chat.id) { refreshMembers(); refreshPermissions() }

    fun savePermissions(next: GroupPermissionsUi) {
        scope.launch {
            busy = true
            val result = gateway.updateGroupPermissions(session, chat.id, next)
            if (result.value == true) permissions = next
            else if (queueOfflineGroupOperation("group_permissions", org.json.JSONObject()
                    .put("members_can_send", next.membersCanSend)
                    .put("admins_can_edit_info", next.adminsCanEditInfo)
                    .put("admins_can_pin", next.adminsCanPin)
                    .put("members_can_send_media", next.membersCanSendMedia)
                    .put("members_can_create_topics", next.membersCanCreateTopics)
                    .put("members_can_invite", next.membersCanInvite)
                    .put("require_join_approval", next.requireJoinApproval)
                    .put("slow_mode_seconds", next.slowModeSeconds)
                    .put("max_messages_per_10s", next.maxMessagesPer10Seconds)
                    .put("anti_spam_enabled", next.antiSpamEnabled), result.error)) {
                permissions = next
            } else error = result.error
            busy = false
        }
    }

    val myRole = members.firstOrNull { it.userId == session.userId }?.role
    val canManage = myRole == "owner" || myRole == "admin"
    val isOwner = myRole == "owner"
    val canEditGroupInfo = isOwner || (myRole == "admin" && permissions.adminsCanEditInfo)

    Column(Modifier.fillMaxSize().background(PulseBackground)) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk) }
            Column(Modifier.weight(1f)) {
                Text("Настройки группы", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text("${members.size} участников", color = PulseMuted, fontSize = 13.sp)
            }
            IconButton(onClick = { refreshMembers(); refreshPermissions(); refreshAudit() }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить", tint = PulsePrimary) }
        }
        if (error != null) Text(error.orEmpty(), color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.padding(14.dp))
        if (canManage) {
            Card(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canEditGroupInfo) {
                        Text("Название группы", color = PulseInk, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true, placeholder = { Text("Название") })
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    val result = gateway.renameGroup(session, chat.id, title)
                                    if (result.value == true) onRenamed(title.trim())
                                    else if (queueOfflineGroupOperation("group_rename", org.json.JSONObject().put("title", title.trim()), result.error)) onRenamed(title.trim())
                                    else error = result.error
                                    busy = false
                                }
                            },
                            enabled = !busy && title.trim().isNotBlank() && title.trim() != chat.title,
                            modifier = Modifier.align(Alignment.End)
                        ) { Text("Сохранить название") }
                        Divider(color = PulseLine)
                    }
                    Text("Добавить участника", color = PulseInk, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = username, onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("@username") })
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                val result = gateway.addGroupMember(session, chat.id, username)
                                if (result.value == true) { username = ""; refreshMembers() } else error = result.error
                                busy = false
                            }
                        },
                        enabled = !busy && username.trim().removePrefix("@").isNotBlank(),
                        modifier = Modifier.align(Alignment.End)
                    ) { Text("Добавить") }
                }
            }
        }
        if (isOwner) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Права участников", color = PulseInk, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp))
                    if (permissionsLoading) {
                        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    } else {
                        SettingToggle(Icons.Default.Chat, "Участники могут отправлять сообщения",
                            "Если выключить, писать смогут только владелец и администраторы",
                            permissions.membersCanSend, onCheckedChange = { savePermissions(permissions.copy(membersCanSend = it)) })
                        SettingToggle(Icons.Default.Edit, "Администраторы меняют информацию",
                            "Разрешить администраторам переименовывать группу",
                            permissions.adminsCanEditInfo, onCheckedChange = { savePermissions(permissions.copy(adminsCanEditInfo = it)) })
                        SettingToggle(Icons.Default.PushPin, "Администраторы закрепляют сообщения",
                            "Участники без роли администратора не могут закреплять сообщения",
                            permissions.adminsCanPin, onCheckedChange = { savePermissions(permissions.copy(adminsCanPin = it)) })
                    }
                }
            }
        }
        GroupModerationPanel(
            gateway = gateway,
            session = session,
            chatId = chat.id,
            outbox = outbox,
            baseRevision = chat.syncRevision,
            members = members,
            isOwner = isOwner,
            canManage = canManage,
            permissions = permissions,
            permissionsLoading = permissionsLoading,
            onSavePermissions = ::savePermissions,
            onRefreshMembers = ::refreshMembers,
            onError = { error = it }
        )
        Text("Участники", color = PulseInk, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        when {
            loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            members.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Список участников пуст.", color = PulseMuted)
            }
            else -> LazyColumn(Modifier.weight(0.78f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(members, key = { it.userId }) { member ->
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(member.displayName.split(" ").take(2).mapNotNull { it.firstOrNull()?.toString() }.joinToString("").uppercase(), size = 38)
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(member.displayName + if (member.userId == session.userId) " (вы)" else "",
                                    color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(member.username?.let { "@$it" } ?: when (member.role) {
                                    "owner" -> "Владелец"
                                    "admin" -> "Администратор"
                                    else -> "Участник"
                                }, color = PulseMuted, fontSize = 11.sp)
                                if (!member.mutedUntil.isNullOrBlank()) {
                                    Text("Временно ограничен", color = Color(0xFFB3261E), fontSize = 10.sp)
                                }
                                if (member.userId != session.userId) {
                                    TextButton(
                                        onClick = {
                                            reportMemberTarget = member
                                            memberReportReason = "spam"
                                            memberReportDetails = ""
                                        },
                                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                                    ) { Text("Пожаловаться", color = Color(0xFFB3261E), fontSize = 10.sp) }
                                }
                            }
                            if (member.role == "owner") {
                                Text("Владелец", color = PulsePrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            } else if (isOwner && member.userId != session.userId) {
                                Column(horizontalAlignment = Alignment.End) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            val nextRole = if (member.role == "admin") "member" else "admin"
                                            val result = gateway.setGroupMemberRole(session, chat.id, member.userId, nextRole)
                                            if (result.value == true) refreshMembers()
                                            else if (!queueOfflineGroupOperation("group_member_role", org.json.JSONObject().put("target_user_id", member.userId).put("role", nextRole), result.error)) error = result.error
                                        }
                                    }) { Text(if (member.role == "admin") "Снять админа" else "Назначить админом", fontSize = 10.sp) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            val duration = if (member.mutedUntil.isNullOrBlank()) 60 else null
                                            val result = gateway.setGroupMemberRestriction(session, chat.id, member.userId, duration)
                                            if (result.value == true) { refreshMembers(); refreshAudit() } else error = result.error
                                        }
                                    }) { Text(if (member.mutedUntil.isNullOrBlank()) "Ограничить на 1 ч." else "Снять ограничение", fontSize = 10.sp) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            val result = gateway.removeGroupMember(session, chat.id, member.userId)
                                            if (result.value == true) { refreshMembers(); refreshAudit() }
                                            else if (!queueOfflineGroupOperation("group_member_remove", org.json.JSONObject().put("target_user_id", member.userId), result.error)) error = result.error
                                        }
                                    }) { Text("Удалить", color = Color(0xFFB3261E), fontSize = 10.sp) }
                                }
                            } else if (myRole == "admin" && member.role == "member") {
                                Column(horizontalAlignment = Alignment.End) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            val duration = if (member.mutedUntil.isNullOrBlank()) 60 else null
                                            val result = gateway.setGroupMemberRestriction(session, chat.id, member.userId, duration)
                                            if (result.value == true) { refreshMembers(); refreshAudit() } else error = result.error
                                        }
                                    }) { Text(if (member.mutedUntil.isNullOrBlank()) "Ограничить на 1 ч." else "Снять ограничение", fontSize = 10.sp) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            val result = gateway.removeGroupMember(session, chat.id, member.userId)
                                            if (result.value == true) { refreshMembers(); refreshAudit() }
                                            else if (!queueOfflineGroupOperation("group_member_remove", org.json.JSONObject().put("target_user_id", member.userId), result.error)) error = result.error
                                        }
                                    }) { Text("Удалить", color = Color(0xFFB3261E), fontSize = 10.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (canManage) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Журнал действий", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { refreshAudit() }) { Text("Обновить", fontSize = 11.sp) }
                    }
                    when {
                        auditLoading -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        adminActions.isEmpty() -> Text("Пока нет действий модерации.", color = PulseMuted, fontSize = 12.sp)
                        else -> {
                            Column(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                adminActions.take(if (showFullAudit) 100 else 8).forEach { action ->
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${action.actorName}: ${action.action} — ${action.targetName}",
                                            color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        action.details?.let { Text(it, color = PulseMuted, fontSize = 10.sp) }
                                    }
                                }
                            }
                            if (adminActions.size > 8) {
                                TextButton(onClick = { showFullAudit = !showFullAudit }, modifier = Modifier.align(Alignment.End)) {
                                    Text(if (showFullAudit) "Свернуть историю" else "Показать все ${adminActions.size} записей", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        TextButton(onClick = { confirmLeave = true }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp)) {
            Text("Покинуть группу", color = Color(0xFFB3261E))
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Покинуть группу?") },
            text = { Text(if (isOwner) "Права владельца будут переданы другому участнику. Если вы единственный участник, группа будет удалена." else "Вы больше не будете получать сообщения этой группы.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        busy = true
                        val result = gateway.leaveGroup(session, chat.id)
                        if (result.value == true) onLeft() else error = result.error
                        busy = false
                    }
                }) { Text("Покинуть", color = Color(0xFFB3261E)) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Отмена") } }
        )
    }
    reportMemberTarget?.let { target ->
        val reasons = listOf(
            "spam" to "Спам",
            "harassment" to "Оскорбления или травля",
            "scam" to "Мошенничество",
            "violence" to "Угрозы или насилие",
            "other" to "Другое"
        )
        AlertDialog(
            onDismissRequest = { if (!memberReportSubmitting) reportMemberTarget = null },
            title = { Text("Жалоба на ${target.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Выберите причину", color = PulseMuted, fontSize = 12.sp)
                    reasons.forEach { (value, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = memberReportReason == value, onClick = { memberReportReason = value })
                            Text(label, color = PulseInk, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(
                        value = memberReportDetails,
                        onValueChange = { memberReportDetails = it.take(1000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Комментарий (необязательно)") },
                        minLines = 2,
                        maxLines = 4
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !memberReportSubmitting, onClick = {
                    scope.launch {
                        memberReportSubmitting = true
                        val result = gateway.reportGroupMember(session, chat.id, target.userId, memberReportReason, memberReportDetails)
                        memberReportSubmitting = false
                        if (result.value != null) {
                            reportMemberTarget = null
                            Toast.makeText(context, "Жалоба отправлена администрации группы", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, result.error ?: "Не удалось отправить жалобу", Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text(if (memberReportSubmitting) "Отправка…" else "Отправить жалобу") }
            },
            dismissButton = {
                TextButton(enabled = !memberReportSubmitting, onClick = { reportMemberTarget = null }) { Text("Отмена") }
            }
        )
    }
}
