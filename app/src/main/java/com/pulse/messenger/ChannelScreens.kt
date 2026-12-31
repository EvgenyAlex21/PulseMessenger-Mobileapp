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
import androidx.compose.material3.OutlinedButton



@Composable
internal fun ChannelsScreen(gateway: SupabaseGateway, session: SupabaseSession) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var channels by remember(session.userId) { mutableStateOf<List<ChannelUi>>(emptyList()) }
    var selected by remember { mutableStateOf<ChannelUi?>(null) }
    var privateInviteCode by remember { mutableStateOf("") }
    var generatedInviteCode by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<ChannelMessageUi>>(emptyList()) }
    var channelMembers by remember { mutableStateOf<List<ChannelMemberUi>>(emptyList()) }
    var editChannelTitle by remember { mutableStateOf("") }
    var editChannelDescription by remember { mutableStateOf("") }
    var transferUsername by remember { mutableStateOf("") }
    var showDeleteChannelDialog by remember { mutableStateOf(false) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var channelMediaDrafts by remember { mutableStateOf<List<ChannelUpload>>(emptyList()) }
    var mediaUploading by remember { mutableStateOf(false) }
    var expandedComments by remember { mutableStateOf<Set<String>>(emptySet()) }
    var commentsByPost by remember { mutableStateOf<Map<String, List<ChannelCommentUi>>>(emptyMap()) }
    var commentDrafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showPollDialog by remember { mutableStateOf(false) }
    var pollQuestion by remember { mutableStateOf("") }
    var pollOptions by remember { mutableStateOf(listOf("", "")) }
    var showStatisticsDialog by remember { mutableStateOf(false) }
    var channelStatistics by remember { mutableStateOf<ChannelStatisticsUi?>(null) }
    var showScheduledDialog by remember { mutableStateOf(false) }
    var scheduledPosts by remember { mutableStateOf<List<ChannelScheduledPostUi>>(emptyList()) }
    var channelAdminActions by remember { mutableStateOf<List<ChannelAdminActionUi>>(emptyList()) }
    var showAdminActionsDialog by remember { mutableStateOf(false) }
    var scheduleBusy by remember { mutableStateOf(false) }
    var channelSubscriptionTarget by remember { mutableStateOf<ChannelUi?>(null) }
    var channelSubscriptionTiers by remember { mutableStateOf<List<ChannelSubscriptionTierUi>>(emptyList()) }
    var showChannelSubscriptionDialog by remember { mutableStateOf(false) }
    var newChannelTierTitle by remember { mutableStateOf("") }
    var newChannelTierDescription by remember { mutableStateOf("") }
    var newChannelTierPrice by remember { mutableStateOf("4.99") }
    var newChannelTierInterval by remember { mutableStateOf("month") }
    val channelImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            if (channelMediaDrafts.any { it.mimeType.startsWith("video/") }) { error = "Видео публикуется отдельным постом. Уберите его перед добавлением фото."; return@launch }
            if (uris.size > 10) { error = "В альбом можно добавить не более 10 изображений."; return@launch }
            val loaded = mutableListOf<ChannelUpload>()
            for ((index, uri) in uris.withIndex()) {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                if (bytes == null || bytes.isEmpty()) { error = "Не удалось прочитать одно из изображений."; return@launch }
                if (bytes.size > 15 * 1024 * 1024) { error = "Каждое изображение должно быть не больше 15 МБ."; return@launch }
                if (!mime.startsWith("image/")) { error = "В альбом можно добавлять только изображения."; return@launch }
                loaded += ChannelUpload("channel-image-${System.currentTimeMillis()}-$index", mime, bytes)
            }
            val combined = channelMediaDrafts + loaded
            if (combined.size > 10) error = "В публикации допускается до 10 вложений."
            else channelMediaDrafts = combined
        }
    }
    val channelVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val mime = context.contentResolver.getType(uri) ?: "video/mp4"
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            if (bytes == null || bytes.isEmpty()) error = "Не удалось прочитать видео."
            else if (!mime.startsWith("video/")) error = "Выберите видеофайл."
            else if (bytes.size > 60 * 1024 * 1024) error = "Видео должно быть не больше 60 МБ."
            else if (channelMediaDrafts.isNotEmpty()) error = "Видео публикуется отдельным постом. Уберите другие вложения."
            else channelMediaDrafts = listOf(ChannelUpload("channel-video-${System.currentTimeMillis()}", mime, bytes))
        }
    }
    suspend fun refreshChannelMessages(channelId: String) {
        val loaded = gateway.loadChannelMessages(session, channelId)
        messages = loaded.value.orEmpty()
        error = loaded.error
    }
    suspend fun refreshScheduledPosts(channelId: String) {
        val result = gateway.loadScheduledChannelMessages(session, channelId)
        scheduledPosts = result.value.orEmpty()
        if (result.error != null) error = result.error
    }
    suspend fun refreshChannels() {
        val publicResult = gateway.loadChannels(session)
        val mineResult = gateway.loadMyChannels(session)
        val merged = (publicResult.value.orEmpty() + mineResult.value.orEmpty()).associateBy { it.id }.values.toList()
        channels = merged
        error = publicResult.error ?: mineResult.error
    }
    LaunchedEffect(session.userId) { refreshChannels() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (selected == null) "Каналы" else selected!!.title, modifier = Modifier.weight(1f), color = PulseInk, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (selected != null) TextButton(onClick = { selected = null; messages = emptyList(); channelMembers = emptyList() }) { Text("Назад") }
        }
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        if (selected == null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Создать канал", color = PulseInk, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(title, { title = it.take(60) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Название") })
                    OutlinedTextField(description, { description = it.take(280) }, modifier = Modifier.fillMaxWidth(), label = { Text("Описание") }, minLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            scope.launch { creating = true; val result = gateway.createChannel(session, title, description); creating = false
                                if (result.value != null) { title = ""; description = ""; refreshChannels() } else error = result.error }
                        }, enabled = !creating && title.trim().length >= 3) { Text(if (creating) "Создание…" else "Публичный") }
                        TextButton(onClick = {
                            scope.launch { creating = true; val result = gateway.createPrivateChannel(session, title, description); creating = false
                                if (result.value != null) { title = ""; description = ""; refreshChannels() } else error = result.error }
                        }, enabled = !creating && title.trim().length >= 3) { Text("Приватный") }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(privateInviteCode, { privateInviteCode = it.take(20).uppercase() }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Код приглашения") })
                    TextButton(onClick = {
                        scope.launch {
                            val resolved = gateway.resolveChannelInvite(session, privateInviteCode)
                            val target = resolved.value
                            if (target == null) error = resolved.error
                            else if (target.subscriptionRequired && !target.isMember) {
                                val tiers = gateway.loadChannelSubscriptionTiers(session, target.channelId)
                                if (tiers.value.isNullOrEmpty()) error = tiers.error ?: "У канала пока нет действующих тарифов."
                                else {
                                    channelSubscriptionTarget = ChannelUi(target.channelId, target.title, target.description, "Автор", false, 0, false, true, true)
                                    channelSubscriptionTiers = tiers.value.orEmpty()
                                    showChannelSubscriptionDialog = true
                                }
                            } else {
                                val joined = gateway.joinChannelByInvite(session, privateInviteCode)
                                if (joined.value != null) { privateInviteCode = ""; refreshChannels() } else error = joined.error
                            }
                        }
                    }, enabled = privateInviteCode.length >= 8) { Text("Вступить / оплатить") }
                }
            }
            Text("Каналы", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            if (channels.isEmpty()) Text("Пока нет публичных каналов. Создайте первый!", color = PulseMuted, modifier = Modifier.padding(top = 12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(channels, key = { it.id }) { channel ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable {
                        if (channel.isMember) scope.launch { selected = channel; editChannelTitle = channel.title; editChannelDescription = channel.description; refreshChannelMessages(channel.id); channelMembers = if (channel.canPost) gateway.loadChannelMembers(session, channel.id).value.orEmpty() else emptyList(); if (channel.canPost) refreshScheduledPosts(channel.id) }
                        else if (channel.subscriptionRequired) scope.launch {
                            val tierResult = gateway.loadChannelSubscriptionTiers(session, channel.id)
                            if (tierResult.value.isNullOrEmpty()) error = tierResult.error ?: "У канала пока нет доступных тарифов."
                            else { channelSubscriptionTarget = channel; channelSubscriptionTiers = tierResult.value.orEmpty(); showChannelSubscriptionDialog = true }
                        } else scope.launch { val joined = gateway.joinChannel(session, channel.id); if (joined.value == true) refreshChannels() else error = joined.error }
                    }) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Text(channel.title, modifier = Modifier.weight(1f), color = PulseInk, fontWeight = FontWeight.Bold); Text(if (channel.isPrivate) "Приватный" else "Публичный", color = PulseMuted, fontSize = 10.sp); Spacer(Modifier.width(8.dp)); Text(if (channel.isMember) "Открыть" else if (channel.subscriptionRequired) "Платная подписка" else "Подписаться", color = PulsePrimary, fontSize = 12.sp) }
                            if (channel.description.isNotBlank()) Text(channel.description, color = PulseMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                            Text("${channel.membersCount} подписчиков · ${channel.ownerName}", color = PulseMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        } else {
            val currentChannelRole = channelMembers.firstOrNull { it.userId == session.userId }?.role
            Text("Публикации канала", color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected?.canPost == true) {
                    TextButton(onClick = {
                        val active = selected ?: return@TextButton
                        scope.launch { val result = gateway.loadChannelStatistics(session, active.id, 30); channelStatistics = result.value; error = result.error; if (result.value != null) showStatisticsDialog = true }
                    }) { Text("Статистика") }
                    TextButton(onClick = {
                        val active = selected ?: return@TextButton
                        scope.launch { refreshScheduledPosts(active.id); showScheduledDialog = true }
                    }) { Text("Отложенные (${scheduledPosts.size})") }
                }
                if (selected?.isPrivate == false) {
                    TextButton(onClick = {
                        val active = selected ?: return@TextButton
                        val url = gateway.publicChannelUrl(active.id)
                        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${active.title} — ${active.description}\n$url") }
                        runCatching { context.startActivity(Intent.createChooser(share, "Поделиться каналом")) }.onFailure { error = "Не удалось открыть меню отправки." }
                    }) { Text("Поделиться каналом") }
                }
            }
            if (selected?.isPrivate == true && (currentChannelRole == "owner" || currentChannelRole == "admin")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Приглашение для участников", color = PulseMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.createChannelInvite(session, active.id); if (result.value != null) generatedInviteCode = result.value else error = result.error } }) { Text("Создать код") }
                }
                generatedInviteCode?.let { code ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF1FF)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(code, modifier = Modifier.weight(1f), color = PulseInk, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { android.content.ClipData.newPlainText("Код приглашения", code).also { clip -> (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.setPrimaryClip(clip) } }) { Text("Копировать") }
                            TextButton(onClick = {
                                val active = selected ?: return@TextButton
                                scope.launch { val result = gateway.revokeChannelInvite(session, active.id); if (result.value == true) generatedInviteCode = null else error = result.error }
                            }) { Text("Отозвать") }
                        }
                    }
                }
            }

            if (currentChannelRole == "owner") {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Управление каналом", color = PulseInk, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(editChannelTitle, { editChannelTitle = it.take(60) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Название") })
                        OutlinedTextField(editChannelDescription, { editChannelDescription = it.take(280) }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Описание") })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.updateChannelDetails(session, active.id, editChannelTitle, editChannelDescription, active.isPrivate); if (result.value == true) { refreshChannels(); selected = active.copy(title = editChannelTitle.trim(), description = editChannelDescription.trim()) } else error = result.error } }) { Text("Сохранить") }
                            TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.updateChannelDetails(session, active.id, editChannelTitle, editChannelDescription, !active.isPrivate); if (result.value == true) { val changed = active.copy(title = editChannelTitle.trim(), description = editChannelDescription.trim(), isPrivate = !active.isPrivate); selected = changed; refreshChannels() } else error = result.error } }) { Text(if (selected?.isPrivate == true) "Сделать публичным" else "Сделать приватным") }
                        }
                        Divider(color = PulseLine)
                        Text("Платные подписки на канал", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selected?.subscriptionRequired == true, onCheckedChange = { required ->
                                selected?.let { active -> scope.launch {
                                    val result = gateway.setChannelSubscriptionRequired(session, active.id, required)
                                    if (result.value == true) { selected = active.copy(subscriptionRequired = required); refreshChannels(); channelMembers = gateway.loadChannelMembers(session, active.id).value.orEmpty() }
                                    else error = result.error
                                } }
                            })
                            Column(Modifier.weight(1f)) {
                                Text("Доступ только по оплаченной подписке", color = PulseInk, fontSize = 12.sp)
                                Text("При включении обычные участники без активного тарифа будут удалены из канала.", color = PulseMuted, fontSize = 10.sp)
                            }
                        }
                        OutlinedTextField(newChannelTierTitle, { newChannelTierTitle = it.take(80) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Название тарифа") })
                        OutlinedTextField(newChannelTierDescription, { newChannelTierDescription = it.take(500) }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Описание тарифа") })
                        OutlinedTextField(newChannelTierPrice, { value -> newChannelTierPrice = value.filter { it.isDigit() || it == '.' || it == ',' }.take(12) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Цена в EUR") })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { newChannelTierInterval = "month" }) { Text(if (newChannelTierInterval == "month") "✓ Ежемесячно" else "Ежемесячно") }
                            TextButton(onClick = { newChannelTierInterval = "year" }) { Text(if (newChannelTierInterval == "year") "✓ Ежегодно" else "Ежегодно") }
                            TextButton(onClick = {
                                val active = selected ?: return@TextButton
                                val amount = newChannelTierPrice.replace(',', '.').toDoubleOrNull()
                                if (amount == null || amount !in 1.0..1_000_000.0) { error = "Укажите корректную цену в EUR."; return@TextButton }
                                scope.launch {
                                    val result = gateway.createChannelSubscriptionTier(session, active.id, newChannelTierTitle, newChannelTierDescription, (amount * 100).toLong(), "EUR", newChannelTierInterval)
                                    if (result.value != null) { newChannelTierTitle = ""; newChannelTierDescription = ""; error = "Тариф создан. Подключите Stripe Connect и включите платный доступ." }
                                    else error = result.error
                                }
                            }, enabled = newChannelTierTitle.isNotBlank()) { Text("Создать тариф") }
                        }
                        Divider(color = PulseLine)
                        OutlinedTextField(transferUsername, { transferUsername = it.take(33) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Username нового владельца") }, placeholder = { Text("@username") })
                        TextButton(onClick = { showTransferDialog = true }, enabled = transferUsername.trim().removePrefix("@").length >= 2) { Text("Передать владение") }
                        TextButton(onClick = { showDeleteChannelDialog = true }) { Text("Удалить канал", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (selected?.canPost == true) {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        val myChannelRole = channelMembers.firstOrNull { it.userId == session.userId }?.role
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Участники · ${channelMembers.size}", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (myChannelRole == "owner" || myChannelRole == "admin") TextButton(onClick = {
                                val active = selected ?: return@TextButton
                                scope.launch { val result = gateway.loadChannelAdminActions(session, active.id); channelAdminActions = result.value.orEmpty(); error = result.error; if (result.value != null) showAdminActionsDialog = true }
                            }) { Text("Журнал") }
                            TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.loadChannelMembers(session, active.id); channelMembers = result.value.orEmpty(); error = result.error } }) { Text("Обновить") }
                        }
                        if (channelMembers.isEmpty()) Text("Список участников пока пуст.", color = PulseMuted, fontSize = 12.sp)
                        channelMembers.forEach { member ->
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(member.displayName, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text("@${member.username ?: "без_username"} · " + when (member.role) { "owner" -> "владелец"; "admin" -> "администратор"; "editor" -> "редактор"; else -> "участник" }, color = PulseMuted, fontSize = 10.sp)
                                }
                                if (member.role != "owner" && member.userId != session.userId) {
                                    if (myChannelRole == "owner") {
                                        if (member.role != "admin") TextButton(onClick = {
                                            val active = selected ?: return@TextButton
                                            scope.launch { val result = gateway.setChannelMemberRole(session, active.id, member.userId, "admin"); if (result.value == true) channelMembers = gateway.loadChannelMembers(session, active.id).value.orEmpty() else error = result.error }
                                        }) { Text("Админ") }
                                        if (member.role != "editor") TextButton(onClick = {
                                            val active = selected ?: return@TextButton
                                            scope.launch { val result = gateway.setChannelMemberRole(session, active.id, member.userId, "editor"); if (result.value == true) channelMembers = gateway.loadChannelMembers(session, active.id).value.orEmpty() else error = result.error }
                                        }) { Text("Редактор") }
                                        if (member.role != "member") TextButton(onClick = {
                                            val active = selected ?: return@TextButton
                                            scope.launch { val result = gateway.setChannelMemberRole(session, active.id, member.userId, "member"); if (result.value == true) channelMembers = gateway.loadChannelMembers(session, active.id).value.orEmpty() else error = result.error }
                                        }) { Text("Участник") }
                                    }
                                    if (myChannelRole == "owner" || (myChannelRole == "admin" && member.role == "member")) {
                                        TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.removeChannelMember(session, active.id, member.userId); if (result.value == true) channelMembers = gateway.loadChannelMembers(session, active.id).value.orEmpty() else error = result.error } }) { Text("Удалить") }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.leaveChannel(session, active.id); if (result.value == true) { selected = null; messages = emptyList(); channelMembers = emptyList(); refreshChannels() } else error = result.error } }) { Text("Покинуть канал") }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(messages, key = { it.id }) { message ->
                    // Count a unique view when the item enters the visible LazyColumn composition,
                    // rather than marking every post in the fetched page as viewed at once.
                    LaunchedEffect(selected?.id, message.id) {
                        val visibleChannelId = selected?.id ?: return@LaunchedEffect
                        gateway.recordChannelPostViews(session, visibleChannelId, listOf(message.id))
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(message.authorName, modifier = Modifier.weight(1f), color = PulsePrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                if (message.isPinned) Text("Закреплено", color = PulsePrimary, fontSize = 10.sp)
                            }
                            if (message.body.isNotBlank() && message.poll == null) Text(message.body, color = PulseInk, modifier = Modifier.padding(top = 5.dp))
                            message.mediaItems.forEach { media ->
                                if (media.mimeType.startsWith("image/")) {
                                    AsyncImage(model = media.url, contentDescription = "Медиа публикации", contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 300.dp).clip(RoundedCornerShape(12.dp)).padding(top = 8.dp))
                                } else if (media.mimeType.startsWith("video/")) {
                                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFEAF1FF)).clickable {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(media.url)).setDataAndType(Uri.parse(media.url), media.mimeType)) }
                                            .onFailure { error = "Не удалось открыть видео." }
                                    }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = PulsePrimary)
                                        Text("Открыть видео", color = PulsePrimary, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            message.poll?.let { poll ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF4F6FB)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 9.dp)) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Опрос", color = PulsePrimary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text(poll.question, color = PulseInk, fontWeight = FontWeight.Medium)
                                        poll.options.forEach { option ->
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                                RadioButton(selected = option.votedByMe, onClick = {
                                                    val active = selected ?: return@RadioButton
                                                    scope.launch { val result = gateway.voteChannelPoll(session, active.id, poll.id, option.id); if (result.value == true) refreshChannelMessages(active.id) else error = result.error }
                                                }, enabled = !poll.isClosed)
                                                Text(option.text, modifier = Modifier.weight(1f), color = PulseInk, fontSize = 13.sp)
                                                Text(option.votes.toString(), color = PulseMuted, fontSize = 12.sp)
                                            }
                                        }
                                        Text(if (poll.isClosed) "Опрос завершён" else "Голос можно изменить до закрытия опроса", color = PulseMuted, fontSize = 10.sp)
                                        if ((currentChannelRole == "owner" || currentChannelRole == "admin") && !poll.isClosed) TextButton(onClick = {
                                            val active = selected ?: return@TextButton
                                            scope.launch { val result = gateway.closeChannelPoll(session, active.id, poll.id); if (result.value == true) refreshChannelMessages(active.id) else error = result.error }
                                        }) { Text("Закрыть опрос") }
                                    }
                                }
                            }
                            Text(message.createdAt.take(16).replace('T', ' '), color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = {
                                    val active = selected ?: return@TextButton
                                    scope.launch { val result = gateway.toggleChannelPostReaction(session, active.id, message.id); if (result.error != null) error = result.error else refreshChannelMessages(active.id) }
                                }) { Text((if (message.likedByMe) "♥" else "♡") + " ${message.reactionsCount}") }
                                TextButton(onClick = {
                                    val active = selected ?: return@TextButton
                                    val isExpanded = message.id in expandedComments
                                    expandedComments = if (isExpanded) expandedComments - message.id else expandedComments + message.id
                                    if (!isExpanded) scope.launch { val result = gateway.loadChannelPostComments(session, active.id, message.id); commentsByPost = commentsByPost + (message.id to result.value.orEmpty()); error = result.error }
                                }) { Text("Обсуждение · ${message.commentsCount}") }
                                TextButton(onClick = {
                                    val active = selected ?: return@TextButton
                                    scope.launch {
                                        val recorded = gateway.recordChannelPostForward(session, active.id, message.id)
                                        if (recorded.error != null) { error = recorded.error; return@launch }
                                        val channelLink = if (active.isPrivate) "" else "\n${gateway.publicChannelUrl(active.id)}"
                                        val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${message.body}$channelLink") }
                                        runCatching { context.startActivity(Intent.createChooser(share, "Переслать публикацию")) }.onFailure { error = "Не удалось открыть меню отправки." }
                                        refreshChannelMessages(active.id)
                                    }
                                }) { Text("Переслать · ${message.forwardsCount}") }
                                Spacer(Modifier.weight(1f))
                                Text("${message.viewsCount} просмотров", color = PulseMuted, fontSize = 10.sp)
                            }
                            if (message.id in expandedComments) {
                                Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    commentsByPost[message.id].orEmpty().forEach { comment ->
                                        Column(Modifier.fillMaxWidth().background(Color(0xFFF4F6FB), RoundedCornerShape(10.dp)).padding(8.dp)) {
                                            Text(comment.authorName, color = PulsePrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                            Text(comment.body, color = PulseInk, fontSize = 12.sp)
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(commentDrafts[message.id].orEmpty(),
                                            { value -> commentDrafts = commentDrafts + (message.id to value.take(1000)) },
                                            modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Комментарий") })
                                        IconButton(onClick = {
                                            val active = selected ?: return@IconButton
                                            val body = commentDrafts[message.id].orEmpty()
                                            scope.launch {
                                                val result = gateway.createChannelPostComment(session, active.id, message.id, body)
                                                if (result.value != null) {
                                                    commentDrafts = commentDrafts + (message.id to "")
                                                    val loadedComments = gateway.loadChannelPostComments(session, active.id, message.id)
                                                    commentsByPost = commentsByPost + (message.id to loadedComments.value.orEmpty())
                                                    refreshChannelMessages(active.id)
                                                } else error = result.error
                                            }
                                        }, enabled = commentDrafts[message.id].orEmpty().isNotBlank()) { Icon(Icons.Default.Send, contentDescription = "Отправить комментарий", tint = PulsePrimary) }
                                    }
                                }
                            }
                            if (currentChannelRole == "owner" || currentChannelRole == "admin") {
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = {
                                        val active = selected ?: return@TextButton
                                        scope.launch {
                                            val result = gateway.setChannelMessagePinned(session, active.id, message.id, !message.isPinned)
                                            if (result.value == true) messages = gateway.loadChannelMessages(session, active.id).value ?: messages else error = result.error
                                        }
                                    }) { Text(if (message.isPinned) "Открепить" else "Закрепить") }
                                    TextButton(onClick = {
                                        val active = selected ?: return@TextButton
                                        scope.launch {
                                            val result = gateway.deleteChannelMessage(session, active.id, message.id)
                                            if (result.value == true) messages = messages.filterNot { it.id == message.id } else error = result.error
                                        }
                                    }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            }
            if (selected?.canPost == true) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (channelMediaDrafts.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().background(Color(0xFFEAF1FF), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Вложений: ${channelMediaDrafts.size} · ${if (channelMediaDrafts.any { it.mimeType.startsWith("video/") }) "видео" else "фото/альбом"}", modifier = Modifier.weight(1f), color = PulseInk, fontSize = 12.sp)
                            TextButton(onClick = { channelMediaDrafts = emptyList() }) { Text("Убрать") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { channelImagePicker.launch("image/*") }, enabled = !mediaUploading && channelMediaDrafts.none { it.mimeType.startsWith("video/") }) { Icon(Icons.Default.Image, contentDescription = null); Text("Фото") }
                        TextButton(onClick = { channelVideoPicker.launch("video/*") }, enabled = !mediaUploading && channelMediaDrafts.isEmpty()) { Icon(Icons.Default.VideoLibrary, contentDescription = null); Text("Видео") }
                        TextButton(onClick = { showPollDialog = true }) { Icon(Icons.Default.Add, contentDescription = null); Text("Опрос") }
                        TextButton(onClick = {
                            val active = selected ?: return@TextButton
                            if (draft.isBlank()) { error = "Введите текст отложенной публикации."; return@TextButton }
                            val now = Calendar.getInstance()
                            DatePickerDialog(context, { _, year, month, day ->
                                val target = Calendar.getInstance().apply { set(Calendar.YEAR, year); set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day) }
                                TimePickerDialog(context, { _, hour, minute ->
                                    target.set(Calendar.HOUR_OF_DAY, hour); target.set(Calendar.MINUTE, minute); target.set(Calendar.SECOND, 0); target.set(Calendar.MILLISECOND, 0)
                                    if (target.timeInMillis < System.currentTimeMillis() + 60_000L) {
                                        error = "Выберите время минимум через одну минуту."
                                    } else {
                                        val scheduledIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(java.util.Date(target.timeInMillis))
                                        scope.launch {
                                            scheduleBusy = true
                                            val result = gateway.scheduleChannelMessage(session, active.id, draft, scheduledIso)
                                            scheduleBusy = false
                                            if (result.value != null) { draft = ""; refreshScheduledPosts(active.id); showScheduledDialog = true }
                                            else error = result.error
                                        }
                                    }
                                }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true).show()
                            }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show()
                        }, enabled = draft.isNotBlank() && channelMediaDrafts.isEmpty() && !scheduleBusy) { Text(if (scheduleBusy) "…" else "По времени") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(draft, { draft = it.take(2000) }, modifier = Modifier.weight(1f), placeholder = { Text("Новая публикация") }, maxLines = 4)
                        IconButton(onClick = {
                            val active = selected ?: return@IconButton
                            scope.launch {
                                mediaUploading = true
                                val result = if (channelMediaDrafts.isNotEmpty()) gateway.sendChannelMessageWithMedia(session, active.id, draft, channelMediaDrafts)
                                    else gateway.sendChannelMessage(session, active.id, draft)
                                mediaUploading = false
                                if (result.value != null) { draft = ""; channelMediaDrafts = emptyList(); refreshChannelMessages(active.id) }
                                else error = result.error
                            }
                        }, enabled = !mediaUploading && (draft.isNotBlank() || channelMediaDrafts.isNotEmpty())) {
                            if (mediaUploading) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Send, contentDescription = "Опубликовать", tint = PulsePrimary)
                        }
                    }
                }
            } else {
                Text("Публиковать в этом канале могут владелец, администраторы и редакторы.", color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 10.dp))
            }
        }
    }
    if (showChannelSubscriptionDialog) {
        val target = channelSubscriptionTarget
        AlertDialog(
            onDismissRequest = { showChannelSubscriptionDialog = false; channelSubscriptionTarget = null },
            title = { Text("Подписка на канал ${target?.title.orEmpty()}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Выберите тариф. Оплата и дальнейшее продление оформляются через Stripe Checkout.", color = PulseMuted, fontSize = 12.sp)
                    channelSubscriptionTiers.forEach { tier ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF4F6FB))) {
                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(tier.title, color = PulseInk, fontWeight = FontWeight.SemiBold)
                                if (tier.description.isNotBlank()) Text(tier.description, color = PulseMuted, fontSize = 11.sp)
                                Text("${"%.2f".format(Locale.US, tier.amountMinor / 100.0)} ${tier.currency} / ${if (tier.interval == "year") "год" else "месяц"}", color = PulseInk, fontSize = 12.sp)
                                TextButton(onClick = {
                                    showChannelSubscriptionDialog = false
                                    scope.launch {
                                        val result = gateway.createChannelSubscriptionCheckout(session, tier.id, tier.currency, UUID.randomUUID().toString())
                                        if (result.value != null) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.value))) }
                                            .onFailure { error = "Не удалось открыть платёжную страницу." }
                                        else error = result.error
                                    }
                                }) { Text("Оформить подписку") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showChannelSubscriptionDialog = false; channelSubscriptionTarget = null }) { Text("Закрыть") } }
        )
    }
    if (showPollDialog) {
        AlertDialog(
            onDismissRequest = { showPollDialog = false },
            title = { Text("Новый опрос") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pollQuestion, { pollQuestion = it.take(300) }, modifier = Modifier.fillMaxWidth(), label = { Text("Вопрос") })
                    pollOptions.forEachIndexed { index, option ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(option, { value -> pollOptions = pollOptions.toMutableList().also { it[index] = value.take(80) } }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Вариант ${index + 1}") })
                            if (pollOptions.size > 2) IconButton(onClick = { pollOptions = pollOptions.filterIndexed { i, _ -> i != index } }) { Icon(Icons.Default.Close, contentDescription = "Удалить вариант") }
                        }
                    }
                    if (pollOptions.size < 10) TextButton(onClick = { pollOptions = pollOptions + "" }) { Text("Добавить вариант") }
                    Text("Один ответ на участника. Голос можно изменить до закрытия опроса.", color = PulseMuted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val active = selected
                    showPollDialog = false
                    if (active != null) scope.launch {
                        val result = gateway.createChannelPoll(session, active.id, pollQuestion, pollOptions)
                        if (result.value != null) { pollQuestion = ""; pollOptions = listOf("", ""); refreshChannelMessages(active.id) }
                        else error = result.error
                    }
                }, enabled = pollQuestion.trim().length >= 3 && pollOptions.count { it.isNotBlank() } >= 2) { Text("Опубликовать опрос") }
            },
            dismissButton = { TextButton(onClick = { showPollDialog = false }) { Text("Отмена") } }
        )
    }
    if (showStatisticsDialog) {
        val stats = channelStatistics
        AlertDialog(
            onDismissRequest = { showStatisticsDialog = false },
            title = { Text("Статистика канала") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (stats == null) Text("Статистика пока недоступна.", color = PulseMuted)
                    else {
                        Text("${stats.followersCount} подписчиков", color = PulseInk, fontWeight = FontWeight.Bold)
                        Text("${stats.viewsTotal} просмотров · ${stats.uniqueReach} уникальный охват · ${stats.forwardsTotal} пересылок · ${stats.postsCount} публикаций", color = PulseMuted, fontSize = 12.sp)
                        Text("Активные за 7 дней: ${stats.activeMembers7d} · удержание 7-дневной когорты: ${"%.1f".format(java.util.Locale.US, stats.retention7d)}%", color = PulseMuted, fontSize = 11.sp)
                        if (stats.joinSources.isNotEmpty()) {
                            Text("Источники подписок", color = PulseInk, fontWeight = FontWeight.SemiBold)
                            stats.joinSources.forEach { source -> Text("${when(source.source){"profile"->"Профиль";"search"->"Поиск";"shared_link"->"Общая ссылка";"invite"->"Приглашение";"suggested"->"Рекомендации";"direct"->"Прямой переход";else->"До учёта источников"}} · ${source.count}", color = PulseMuted, fontSize = 11.sp) }
                        }
                        Text("Динамика за 30 дней", color = PulseInk, fontWeight = FontWeight.SemiBold)
                        Text("Просмотры / пересылки · новые подписки / отписки", color = PulseMuted, fontSize = 10.sp)
                        stats.daily.takeLast(14).forEach { day ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(day.day.takeLast(5), modifier = Modifier.width(48.dp), color = PulseMuted, fontSize = 10.sp)
                                Column(Modifier.weight(1f)) {
                                    val maxViews = (stats.daily.maxOfOrNull { it.views } ?: 1).coerceAtLeast(1)
                                    Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFE8ECF4))) {
                                        Box(Modifier.fillMaxWidth(day.views.toFloat() / maxViews).height(7.dp).background(PulsePrimary))
                                    }
                                }
                                Text("${day.views}/${day.forwards} · +${day.joins}/-${day.leaves}", modifier = Modifier.width(86.dp), color = PulseMuted, fontSize = 9.sp, textAlign = TextAlign.End)
                            }
                        }
                        if (stats.topPosts.isNotEmpty()) {
                            Text("Лучшие публикации", color = PulseInk, fontWeight = FontWeight.SemiBold)
                            stats.topPosts.forEach { post -> Text("${post.views} просмотров · ${post.forwards} пересылок — ${post.body}", color = PulseMuted, fontSize = 11.sp) }
                        }
                        OutlinedButton(onClick = {
                            val csv = buildString {
                                append("day,joins,leaves,views,forwards\n")
                                stats.daily.forEach { append("${it.day},${it.joins},${it.leaves},${it.views},${it.forwards}\n") }
                                append("\nsource,count\n")
                                stats.joinSources.forEach { append("${it.source},${it.count}\n") }
                            }
                            val intent = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_SUBJECT,"Pulse channel analytics").putExtra(Intent.EXTRA_TEXT,csv)
                            context.startActivity(Intent.createChooser(intent,"Экспорт аналитики канала"))
                        }) { Text("Экспорт CSV") }
                        Text("Исторические значения подписчиков собираются с момента установки этой миграции.", color = PulseMuted, fontSize = 10.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showStatisticsDialog = false }) { Text("Закрыть") } }
        )
    }
    if (showScheduledDialog) {
        AlertDialog(
            onDismissRequest = { showScheduledDialog = false },
            title = { Text("Отложенные публикации") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (scheduledPosts.isEmpty()) Text("Запланированных публикаций нет.", color = PulseMuted)
                    scheduledPosts.forEach { post ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF4F6FB))) {
                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(post.scheduledAt.take(16).replace('T', ' '), color = PulsePrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(post.body, color = PulseInk, fontSize = 13.sp)
                                TextButton(onClick = {
                                    val active = selected ?: return@TextButton
                                    scope.launch { val result = gateway.cancelScheduledChannelMessage(session, active.id, post.id); if (result.value == true) refreshScheduledPosts(active.id) else error = result.error }
                                }) { Text("Отменить публикацию", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                    Text("Публикации выйдут автоматически, только когда включено выполнение Edge Function по расписанию в Supabase.", color = PulseMuted, fontSize = 10.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showScheduledDialog = false }) { Text("Готово") } }
        )
    }
    if (showAdminActionsDialog) {
        AlertDialog(
            onDismissRequest = { showAdminActionsDialog = false },
            title = { Text("Журнал управления каналом") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (channelAdminActions.isEmpty()) Text("Записей пока нет.", color = PulseMuted)
                    channelAdminActions.forEach { action ->
                        Column(Modifier.fillMaxWidth().background(Color(0xFFF4F6FB), RoundedCornerShape(10.dp)).padding(9.dp)) {
                            Text(action.actorName + " → " + action.targetName, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(action.details ?: action.action, color = PulseMuted, fontSize = 11.sp)
                            Text(action.createdAt.take(16).replace('T', ' '), color = PulseMuted, fontSize = 10.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAdminActionsDialog = false }) { Text("Закрыть") } }
        )
    }
    if (showTransferDialog) {
        AlertDialog(onDismissRequest = { showTransferDialog = false },
            title = { Text("Передать владение каналом?") },
            text = { Text("Пользователь @${transferUsername.trim().removePrefix("@")} станет владельцем. Вы потеряете права владельца и останетесь обычным участником.") },
            confirmButton = { TextButton(onClick = { val active = selected; showTransferDialog = false; if (active != null) scope.launch { val result = gateway.transferChannelOwnership(session, active.id, transferUsername); if (result.value == true) { transferUsername = ""; selected = null; messages = emptyList(); channelMembers = emptyList(); refreshChannels() } else error = result.error } }) { Text("Передать") } },
            dismissButton = { TextButton(onClick = { showTransferDialog = false }) { Text("Отмена") } })
    }
    if (showDeleteChannelDialog) {
        AlertDialog(onDismissRequest = { showDeleteChannelDialog = false },
            title = { Text("Удалить канал?") },
            text = { Text("Канал, публикации и список участников будут удалены без возможности восстановления.") },
            confirmButton = { TextButton(onClick = { val active = selected; showDeleteChannelDialog = false; if (active != null) scope.launch { val result = gateway.deleteChannel(session, active.id); if (result.value == true) { selected = null; messages = emptyList(); channelMembers = emptyList(); refreshChannels() } else error = result.error } }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { showDeleteChannelDialog = false }) { Text("Отмена") } })
    }
}

@Composable
internal fun FriendHubScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    phoneMatches: List<FriendUi> = emptyList(),
    phoneMatchesLoading: Boolean = false,
    onSyncPhoneBook: () -> Unit = {},
    onSendPhoneMatchRequest: (FriendUi) -> Unit = {},
    onBlockUser: (FriendUi) -> Unit = {},
    onReportUser: (FriendUi, String, String) -> Unit = { _, _, _ -> },
    onFindUsers: () -> Unit,
    onOpenFriend: (FriendUi) -> Unit
) {
    val scope = rememberCoroutineScope()
    var friends by remember(session.userId) { mutableStateOf<List<FriendUi>>(emptyList()) }
    var requests by remember(session.userId) { mutableStateOf<List<FriendRequestUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var username by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var blockTarget by remember { mutableStateOf<FriendUi?>(null) }
    var reportTarget by remember { mutableStateOf<FriendUi?>(null) }
    var reportReason by remember { mutableStateOf("spam") }
    var reportDetails by remember { mutableStateOf("") }

    suspend fun refresh() {
        loading = true
        val friendResult = gateway.loadFriends(session)
        val requestResult = gateway.loadFriendRequests(session)
        friends = friendResult.value.orEmpty()
        requests = requestResult.value.orEmpty()
        message = friendResult.error ?: requestResult.error
        loading = false
    }
    LaunchedEffect(session.userId) { refresh() }

    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Друзья", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSyncPhoneBook, enabled = !phoneMatchesLoading) {
                    if (phoneMatchesLoading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Contacts, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Телефонная книга")
                }
                TextButton(onClick = onFindUsers) { Icon(Icons.Default.Search, null); Spacer(Modifier.width(4.dp)); Text("Найти") }
            }
        }
        Text(
            "Поиск проверяет до 100 номеров за раз. Номера не сохраняются в профиле; совпадения доступны только для аккаунтов, разрешивших поиск по телефону.",
            color = PulseMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(bottom = 9.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = username, onValueChange = { username = it.take(32) }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Username") }, placeholder = { Text("@username") })
            Spacer(Modifier.width(8.dp))
            FilledIconButton(enabled = username.trim().removePrefix("@").length >= 2 && !busy, onClick = {
                scope.launch {
                    busy = true
                    val result = gateway.sendFriendRequest(session, username)
                    message = result.error ?: "Заявка отправлена"
                    username = ""
                    refresh()
                    busy = false
                }
            }) { Icon(Icons.Default.Add, contentDescription = "Добавить") }
        }
        message?.let { Text(it, color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp)) }
        if (loading) Text("Загружаем…", color = PulseMuted, modifier = Modifier.padding(top = 16.dp))
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 14.dp)) {
            if (phoneMatches.isNotEmpty()) {
                item { Text("Найдены в телефонной книге · ${phoneMatches.size}", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) }
                items(phoneMatches, key = { "phone:${it.id}" }) { person ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEDEEFF)), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).background(PulsePrimary.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                                Text(person.displayName.take(1).uppercase(), color = PulsePrimary, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(person.displayName, color = PulseInk, fontWeight = FontWeight.Medium)
                                Text(person.username?.let { "@$it" } ?: "Номер подтверждён в Pulse", color = PulseMuted, fontSize = 11.sp)
                            }
                            TextButton(enabled = !busy, onClick = { onSendPhoneMatchRequest(person) }) { Text("Добавить") }
                            var menu by remember(person.id) { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Действия") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Пожаловаться") }, onClick = { reportTarget = person; reportReason = "spam"; menu = false })
                                    DropdownMenuItem(text = { Text("Заблокировать") }, onClick = { blockTarget = person; menu = false })
                                }
                            }
                        }
                    }
                }
            } else if (phoneMatchesLoading) {
                item { Text("Сопоставляем контакты…", color = PulseMuted, fontSize = 12.sp) }
            }
            if (requests.isNotEmpty()) {
                item { Text("Заявки в друзья", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) }
                items(requests, key = { it.requestId }) { request ->
                    Card(colors = CardDefaults.cardColors(containerColor = PulseBackground), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(request.user.displayName, color = PulseInk, fontWeight = FontWeight.Medium)
                                Text("@${request.user.username ?: "user"} · ${if (request.incoming) "входящая" else "исходящая"}", color = PulseMuted, fontSize = 12.sp)
                            }
                            if (request.incoming) {
                                TextButton(enabled = !busy, onClick = { scope.launch { busy = true; val r = gateway.respondFriendRequest(session, request.requestId, true); message = r.error ?: "Теперь вы друзья"; refresh(); busy = false } }) { Text("Принять") }
                                TextButton(enabled = !busy, onClick = { scope.launch { busy = true; val r = gateway.respondFriendRequest(session, request.requestId, false); message = r.error ?: "Заявка отклонена"; refresh(); busy = false } }) { Text("Отклонить") }
                            }
                        }
                    }
                }
            }
            item { Text("Мои друзья · ${friends.size}", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(top = 8.dp)) }
            if (friends.isEmpty()) item { Text("Пока нет друзей. Найдите человека по @username или синхронизируйте телефонную книгу.", color = PulseMuted, fontSize = 13.sp) }
            items(friends, key = { it.id }) { friend ->
                Card(colors = CardDefaults.cardColors(containerColor = PulseBackground), modifier = Modifier.fillMaxWidth().clickable { onOpenFriend(friend) }) {
                    Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).background(PulsePrimary.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                            Text(friend.displayName.take(1).uppercase(), color = PulsePrimary, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f).padding(start = 11.dp)) {
                            Text(friend.displayName, color = PulseInk, fontWeight = FontWeight.Medium)
                            Text("@${friend.username ?: "user"}", color = PulseMuted, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.Chat, contentDescription = "Написать", tint = PulsePrimary)
                        var menu by remember(friend.id) { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Действия") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Пожаловаться") }, onClick = { reportTarget = friend; reportReason = "spam"; menu = false })
                                DropdownMenuItem(text = { Text("Заблокировать") }, onClick = { blockTarget = friend; menu = false })
                            }
                        }
                    }
                }
            }
        }
    }

    blockTarget?.let { person ->
        AlertDialog(
            onDismissRequest = { blockTarget = null },
            title = { Text("Заблокировать пользователя?") },
            text = { Text("${person.displayName} не сможет отправлять вам сообщения. Связь дружбы также будет удалена.") },
            confirmButton = { TextButton(onClick = { onBlockUser(person); blockTarget = null }) { Text("Заблокировать") } },
            dismissButton = { TextButton(onClick = { blockTarget = null }) { Text("Отмена") } }
        )
    }
    reportTarget?.let { person ->
        AlertDialog(
            onDismissRequest = { reportTarget = null },
            title = { Text("Пожаловаться на ${person.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("Спам" to "spam", "Оскорбления или травля" to "harassment", "Выдаёт себя за другого" to "impersonation", "Мошенничество" to "scam", "Неподходящий контент" to "inappropriate_content", "Другое" to "other").forEach { (label, value) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { reportReason = value }) {
                            RadioButton(selected = reportReason == value, onClick = { reportReason = value })
                            Text(label, color = PulseInk, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(value = reportDetails, onValueChange = { reportDetails = it.take(1000) }, label = { Text("Комментарий (необязательно)") }, minLines = 2, maxLines = 4)
                }
            },
            confirmButton = { TextButton(onClick = { onReportUser(person, reportReason, reportDetails); reportTarget = null; reportDetails = "" }) { Text("Отправить жалобу") } },
            dismissButton = { TextButton(onClick = { reportTarget = null }) { Text("Отмена") } }
        )
    }
}
