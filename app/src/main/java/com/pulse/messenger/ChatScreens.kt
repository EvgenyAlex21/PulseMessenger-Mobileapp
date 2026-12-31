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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.filled.KeyboardArrowDown



@Composable
internal fun ChatListScreen(
    chats: List<ChatUi>,
    onOpen: (ChatUi) -> Unit,
    onNewChat: () -> Unit,
    onGlobalSearch: () -> Unit,
    userId: String? = null,
    hiddenAccessGranted: Boolean = false,
    onHiddenUnlocked: () -> Unit = {},
    settings: PulseSettings = PulseSettings(),
    onUpdateSettings: (ChatUi, Boolean, Boolean, String?, Boolean, Boolean, Boolean) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Все") }
    var hiddenUnlocked by remember(userId) { mutableStateOf(hiddenAccessGranted) }
    LaunchedEffect(hiddenAccessGranted) {
        hiddenUnlocked = hiddenAccessGranted
        if (!hiddenAccessGranted && filter == "Скрытые") filter = "Все"
    }
    var showHiddenPinDialog by remember { mutableStateOf(false) }
    var hiddenPin by remember { mutableStateOf("") }
    var hiddenPinError by remember { mutableStateOf<String?>(null) }
    val folders = chats.mapNotNull { it.folderName }.distinct().sorted()
    val filters = (if (settings.hideAllChatsTab) emptyList() else listOf("Все")) +
        listOf("Личные", "Группы", "Каналы", "Избранное") +
        (if (settings.hideArchiveFromList) emptyList() else listOf("Архив")) + listOf("Скрытые") + folders
    LaunchedEffect(settings.showChatFilters) { if (!settings.showChatFilters) filter = "Все" }
    val visibleChats = if (filter == "Скрытые" && !hiddenUnlocked) emptyList() else organizeChats(chats, filter, search)

    Column(modifier = Modifier.fillMaxSize().background(Color.White)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(PulsePrimary),
                contentAlignment = Alignment.Center
            ) {
                Text("P", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(settings.chatHeaderText, color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = if (settings.centerChatTitle) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start)
                if (!settings.hideProfileStatus) Text("Мессенджер", color = PulseMuted, fontSize = 12.sp, textAlign = if (settings.centerChatTitle) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start)
            }
            if (settings.showChatSearch) {
                IconButton(onClick = onGlobalSearch) {
                    Icon(Icons.Default.Search, contentDescription = "Поиск", tint = PulseInk)
                }
            }
            if (!settings.hideNewChatButton) {
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Default.Edit, contentDescription = "Новый чат", tint = PulsePrimary)
                }
            }
        }

        if (settings.showChatSearch) {
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                singleLine = true,
                placeholder = { Text("Поиск", color = PulseMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = PulseMuted) },
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = PulseBackground,
                    unfocusedContainerColor = PulseBackground,
                    disabledContainerColor = PulseBackground,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                ),
                shape = RoundedCornerShape(22.dp)
            )
        }

        if (settings.showChatFilters) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                filters.forEach { item ->
                    val selected = filter == item
                    val folderIcon = when (item) {
                        "Все" -> "▦"; "Личные" -> "●"; "Группы" -> "♧"; "Каналы" -> "◉"
                        "Избранное" -> "★"; "Архив" -> "▣"; "Скрытые" -> "▤"; else -> "▱"
                    }
                    val folderTitle = when (settings.folderHeaderStyle) {
                        "Только иконки" -> folderIcon
                        "Иконки и названия" -> "$folderIcon  $item"
                        else -> item
                    }
                    val folderUnread = when (settings.folderUnreadCounter) {
                        "Все чаты" -> organizeChats(chats, item, "").sumOf { it.unread }
                        "Текущая папка" -> if (item == filter) visibleChats.sumOf { it.unread } else 0
                        else -> 0
                    }
                    val filterLabel = if (folderUnread > 0) "$folderTitle  $folderUnread" else folderTitle
                    Surface(
                        color = if (selected) PulsePrimary else PulseBackground,
                        shape = RoundedCornerShape(16.dp),
                        border = null,
                        modifier = Modifier.clickable {
                            if (item == "Скрытые") {
                                if (userId != null && com.pulse.messenger.security.AppLockStore.isEnabled(context, userId)) {
                                    showHiddenPinDialog = true; hiddenPin = ""; hiddenPinError = null
                                } else Toast.makeText(context, "Сначала включите блокировку приложения с PIN в настройках профиля.", Toast.LENGTH_LONG).show()
                            } else { filter = item; hiddenUnlocked = false }
                        }
                    ) {
                        Text(filterLabel, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            color = if (selected) Color.White else PulseMuted, fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }

        if (filter == "Все" && search.isBlank() && !settings.hideStories) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(15.dp)
            ) {
                StoryAvatar("М", "Мария", true); StoryAvatar("Д", "Дмитрий", true)
                StoryAvatar("А", "Анна", false); StoryAvatar("И", "Иван", true)
                StoryAvatar("+", "Добавить", false, isAdd = true)
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when (filter) { "Архив" -> "Архив чатов"; "Избранное" -> "Избранное"; else -> "Сообщения" }, color = PulseInk, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.weight(1f)); Text("${visibleChats.size}", color = PulseMuted, fontSize = 12.sp)
        }
        if (visibleChats.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Chat, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(if (filter == "Архив") "Архив пока пуст" else "Ничего не найдено", color = PulseMuted)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 0.dp, end = 0.dp, top = 4.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(visibleChats, key = { it.id }) { chat ->
                    ChatListItem(chat = chat, userId = userId, settings = settings, onClick = { onOpen(chat) }, onUpdateSettings = onUpdateSettings)
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(start = 78.dp),
                        thickness = 0.5.dp,
                        color = PulseLine
                    )
                }
            }
        }
    }
    if (showHiddenPinDialog) {
        AlertDialog(onDismissRequest = { showHiddenPinDialog = false }, title = { Text("Открыть скрытые чаты") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Введите PIN блокировки Pulse.", color = PulseMuted, fontSize = 12.sp)
                OutlinedTextField(hiddenPin, { hiddenPin = it.filter(Char::isDigit).take(12) }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), label = { Text("PIN-код") })
                hiddenPinError?.let { Text(it, color = Color(0xFFB3261E), fontSize = 11.sp) }
            } },
            confirmButton = { TextButton(onClick = {
                val valid = userId?.let { com.pulse.messenger.security.AppLockStore.verifyPin(context, it, hiddenPin) } == true
                if (valid) { hiddenUnlocked = true; filter = "Скрытые"; showHiddenPinDialog = false; onHiddenUnlocked() }
                else { hiddenPin = ""; hiddenPinError = "Неверный PIN или активна временная блокировка." }
            }) { Text("Открыть") } },
            dismissButton = { TextButton(onClick = { showHiddenPinDialog = false }) { Text("Отмена") } })
    }
}

@Composable
internal fun StoryAvatar(name: String, label: String, viewed: Boolean, isAdd: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
        Box(
            modifier = Modifier
                .size(55.dp)
                .then(if (!isAdd && !viewed) Modifier.border(2.dp, PulsePrimary, CircleShape) else Modifier.border(1.dp, PulseLine, CircleShape))
                .padding(4.dp)
                .clip(CircleShape)
                .background(if (isAdd) Color(0xFFEEF0FF) else avatarColor(label)),
            contentAlignment = Alignment.Center
        ) {
            if (isAdd) Icon(Icons.Default.Add, contentDescription = null, tint = PulsePrimary)
            else Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = PulseMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ChatListItem(
    chat: ChatUi,
    userId: String?,
    settings: PulseSettings = PulseSettings(),
    onClick: () -> Unit,
    onUpdateSettings: (ChatUi, Boolean, Boolean, String?, Boolean, Boolean, Boolean) -> Unit
) {
    val itemContext = androidx.compose.ui.platform.LocalContext.current
    var menuExpanded by remember(chat.id) { mutableStateOf(false) }
    var showFolderDialog by remember(chat.id) { mutableStateOf(false) }
    var showVaultActionDialog by remember(chat.id) { mutableStateOf(false) }
    var folderDraft by remember(chat.id, chat.folderName) { mutableStateOf(chat.folderName.orEmpty()) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (settings.showChatAvatars) {
            Avatar(chat.initials, size = if (settings.showMiniAvatars) 46 else 54, online = chat.online, rounding = settings.avatarRounding)
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    chat.title,
                    color = PulseInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (chat.pinned) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.PushPin, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(12.dp))
                }
                if (chat.favorite) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.Favorite, contentDescription = "Избранное", tint = Color(0xFFE53935), modifier = Modifier.size(12.dp))
                }
                if (chat.muted) {
                    Spacer(Modifier.width(4.dp))
                    Text("🔕", fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                chat.folderName?.let { "$it · ${chat.lastMessage}" } ?: chat.lastMessage,
                color = if (chat.unread > 0) PulseInk else PulseMuted,
                fontSize = 14.sp,
                fontWeight = if (chat.unread > 0) FontWeight.Medium else FontWeight.Normal,
                maxLines = if (settings.chatListStyle == "Трёхстрочный") 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            if (settings.chatListStyle == "Трёхстрочный" && chat.subtitle.isNotBlank()) {
                Text(chat.subtitle, color = PulseMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
            Text(
                chat.time,
                color = if (chat.unread > 0) PulsePrimary else PulseMuted,
                fontSize = 12.sp,
                fontWeight = if (chat.unread > 0) FontWeight.Medium else FontWeight.Normal
            )
            Spacer(Modifier.height(6.dp))
            if (chat.unread > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (chat.muted) PulseMuted else PulsePrimary)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (chat.unread > 99) "99+" else chat.unread.toString(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (chat.messages.lastOrNull()?.isMine == true) {
                val status = chat.messages.last().deliveryStatus
                Icon(imageVector = if (status == DeliveryStatus.SENDING || status == DeliveryStatus.SENT) Icons.Default.Done else Icons.Default.DoneAll,
                    contentDescription = when (status) {
                        DeliveryStatus.QUEUED -> "В очереди на отправку"; DeliveryStatus.SENDING -> "Отправляется"
                        DeliveryStatus.SENT -> "Отправлено"; DeliveryStatus.DELIVERED -> "Доставлено"; DeliveryStatus.READ -> "Прочитано"
                    }, tint = if (status == DeliveryStatus.READ) Color(0xFF4FC3F7) else PulseMuted, modifier = Modifier.size(15.dp))
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Настройки чата", tint = PulseMuted) }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(text = { Text(if (chat.pinned) "Открепить чат" else "Закрепить чат") }, onClick = {
                    menuExpanded = false; onUpdateSettings(chat, chat.archived, chat.favorite, chat.folderName, !chat.pinned, chat.hidden, chat.hideNotificationContent)
                })
                DropdownMenuItem(text = { Text(if (chat.favorite) "Убрать из избранного" else "В избранное") }, onClick = {
                    menuExpanded = false; onUpdateSettings(chat, chat.archived, !chat.favorite, chat.folderName, chat.pinned, chat.hidden, chat.hideNotificationContent)
                })
                DropdownMenuItem(text = { Text(if (chat.archived) "Вернуть из архива" else "В архив") }, onClick = {
                    menuExpanded = false; onUpdateSettings(chat, !chat.archived, chat.favorite, chat.folderName, chat.pinned, chat.hidden, chat.hideNotificationContent)
                })
                DropdownMenuItem(text = { Text("Переместить в папку…") }, onClick = { menuExpanded = false; showFolderDialog = true })
                DropdownMenuItem(text = { Text(if (chat.hidden) "Показать чат" else "Скрыть и задать PIN чата") }, onClick = {
                    menuExpanded = false
                    val enabled = userId != null && com.pulse.messenger.security.AppLockStore.isEnabled(itemContext, userId)
                    if (!chat.hidden && !enabled) Toast.makeText(itemContext, "Сначала включите общую блокировку Pulse в настройках профиля. Затем задайте отдельный PIN для каждой скрытой беседы.", Toast.LENGTH_LONG).show()
                    else if (userId == null) Toast.makeText(itemContext, "Для скрытых чатов требуется облачный аккаунт.", Toast.LENGTH_LONG).show()
                    else showVaultActionDialog = true
                })
                DropdownMenuItem(text = { Text(if (chat.hideNotificationContent) "Показывать содержимое уведомлений" else "Скрывать содержимое уведомлений") }, onClick = {
                    menuExpanded = false
                    onUpdateSettings(chat, chat.archived, chat.favorite, chat.folderName, chat.pinned, chat.hidden, !chat.hideNotificationContent)
                })
            }
        }
    }
    if (showVaultActionDialog && userId != null) {
        com.pulse.messenger.security.HiddenChatVaultActionDialog(
            userId = userId,
            chatId = chat.id,
            hiding = !chat.hidden,
            onDismiss = { showVaultActionDialog = false },
            onConfirmed = {
                showVaultActionDialog = false
                val nextHidden = !chat.hidden
                onUpdateSettings(chat, chat.archived, chat.favorite, chat.folderName, chat.pinned, nextHidden,
                    if (nextHidden) true else chat.hideNotificationContent)
            }
        )
    }
    if (showFolderDialog) {
        AlertDialog(
            onDismissRequest = { showFolderDialog = false },
            title = { Text("Папка чата") },
            text = {
                Column {
                    Text("Введите название папки (до 32 символов). Оставьте поле пустым, чтобы убрать чат из папки.", color = PulseMuted, fontSize = 13.sp)
                    OutlinedTextField(value = folderDraft, onValueChange = { folderDraft = it.take(32) }, singleLine = true, label = { Text("Название папки") })
                }
            },
            confirmButton = { TextButton(onClick = {
                val normalized = folderDraft.trim()
                if (normalized in setOf("Все", "Личные", "Группы", "Каналы", "Избранное", "Архив", "Скрытые")) {
                    Toast.makeText(itemContext, "Это название зарезервировано. Выберите другое.", Toast.LENGTH_SHORT).show()
                } else {
                    showFolderDialog = false
                    onUpdateSettings(chat, chat.archived, chat.favorite, normalized.takeIf { it.isNotBlank() }, chat.pinned, chat.hidden, chat.hideNotificationContent)
                }
            }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { showFolderDialog = false }) { Text("Отмена") } }
        )
    }
}

internal fun isRetryableNetworkError(error: String?): Boolean =
    com.pulse.messenger.data.OutboxRetryPolicy.isRetryableNetworkError(error)

internal fun PendingTextMessage.toPendingMessageUi(): MessageUi = MessageUi(
    id = createdAtEpochMs,
    text = when {
        attachmentMessageType == "voice" -> "Голосовое сообщение"
        !attachmentName.isNullOrBlank() -> attachmentName
        else -> text
    },
    time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(createdAtEpochMs)),
    isMine = true,
    read = false,
    deliveryStatus = DeliveryStatus.QUEUED,
    messageType = attachmentMessageType ?: "text",
    clientMessageId = clientMessageId,
    topicId = topicId,
    threadRootId = threadRootId,
    viewOnce = viewOnce
)

internal fun mergePendingOutbox(chats: List<ChatUi>, pending: List<PendingTextMessage>): List<ChatUi> {
    return chats.map { chat ->
        if (chat.isE2EProtected || !chat.isSecurityStateVerified) return@map chat.copy(messages = emptyList())
        val items = pending.filter { it.chatId == chat.id }.map { it.toPendingMessageUi() }
        if (items.isEmpty()) chat else {
            val merged = mergeMessageWindow(chat.messages, items)
            chat.copy(messages = merged, lastMessage = merged.lastOrNull()?.text ?: chat.lastMessage,
                time = merged.lastOrNull()?.time ?: chat.time)
        }
    }
}

internal fun mergeMessageWindow(existing: List<MessageUi>, latestPage: List<MessageUi>): List<MessageUi> {
    val latestIds = latestPage.mapNotNull { it.serverId }.toSet()
    val latestClientIds = latestPage.mapNotNull { it.clientMessageId }.toSet()
    val retained = existing.filter { message ->
        (message.serverId == null || message.serverId !in latestIds) &&
            (message.clientMessageId.isNullOrBlank() || message.clientMessageId !in latestClientIds)
    }
    return (retained + latestPage).distinctBy { message ->
        message.serverId?.let { "server:$it" } ?: message.clientMessageId?.let { "client:$it" } ?: "local:${message.id}"
    }.sortedWith(compareBy<MessageUi> { it.createdAt ?: "\uFFFF" }.thenBy { it.id })
}

@Composable
internal fun ChatScreen(
    chat: ChatUi,
    draftOwnerId: String? = null,
    initialMessageId: String? = null,
    settings: PulseSettings = PulseSettings(),
    gateway: SupabaseGateway? = null,
    session: SupabaseSession? = null,
    mutationOutbox: PendingMessageOutbox? = null,
    onConflictResolved: () -> Unit = {},
    onShareLocation: () -> Unit = {},
    onSendSticker: (String) -> Unit = {},
    onBack: () -> Unit,
    onCall: (Boolean) -> Unit,
    onGroupCall: () -> Unit = {},
    onGroupInfo: () -> Unit = {},
    onGroupActivities: () -> Unit = {},
    onGroupTopics: () -> Unit = {},
    onReportMessage: (MessageUi, String) -> Unit = { _, _ -> },
    onSend: (String, MessageUi?) -> Unit,
    onAttachment: () -> Unit,
    onVoiceToggle: () -> Unit,
    isRecordingVoice: Boolean,
    isUploadingAttachment: Boolean,
    isPeerTyping: Boolean = false,
    onTypingChange: (Boolean) -> Unit = {},
    onEditMessage: (MessageUi, String) -> Unit = { _, _ -> },
    onDeleteMessage: (MessageUi) -> Unit = {},
    onModerateDeleteMessage: (MessageUi) -> Unit = {},
    onReactMessage: (MessageUi, String) -> Unit = { _, _ -> },
    onPinMessage: (MessageUi, Boolean) -> Unit = { _, _ -> },
    onForwardMessage: (MessageUi) -> Unit = {},
    canLoadOlderMessages: Boolean = false,
    isLoadingOlderMessages: Boolean = false,
    onLoadOlderMessages: () -> Unit = {},
    onLoadReplyMessage: (String) -> Unit = {},
    onSearchEntireChat: (String, (Boolean) -> Unit) -> Unit = { _, finished -> finished(false) },
    onIndexAttachment: (AttachmentUi) -> Unit = {},
    onOpenAttachment: (AttachmentUi) -> Unit,
    onOpenViewOnce: (MessageUi, AttachmentUi) -> Unit = { _, attachment -> onOpenAttachment(attachment) }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (chat.isE2EProtected || !chat.isSecurityStateVerified) {
        val securityUnknown = !chat.isSecurityStateVerified
        Column(Modifier.fillMaxSize().background(PulseBackground)) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk) }
                Avatar(chat.initials, size = 40, online = false)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(chat.title, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (securityUnknown) "Проверка безопасности" else "Защищённый чат", color = PulseMuted, fontSize = 11.sp)
                }
                Icon(Icons.Default.Lock, contentDescription = "E2E", tint = PulsePrimary)
            }
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = PulsePrimary, modifier = Modifier.size(42.dp))
                Spacer(Modifier.height(16.dp))
                Text(if (securityUnknown) "Нужно проверить безопасность чата" else "Чат защищён сквозным шифрованием", color = PulseInk, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (securityUnknown) "Последняя сохранённая копия списка чатов не подтверждает текущее состояние E2E. Подключитесь к сети, чтобы Pulse безопасно обновил состояние. До проверки история и отправка отключены."
                    else "В этой версии Pulse нет проверенного MLS-клиента для расшифровки истории и вложений. Поэтому содержимое чата, локальный кеш и обычная отправка здесь отключены.",
                    color = PulseMuted, fontSize = 13.sp
                )
            }
        }
        return
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) onShareLocation()
        else Toast.makeText(context, "Разрешение на геолокацию не предоставлено.", Toast.LENGTH_LONG).show()
    }
    val showRetentionDialogState = remember(chat.id) { mutableStateOf(false) }
    var showRetentionDialog by showRetentionDialogState
    val showMutationConflictsState = remember(chat.id) { mutableStateOf(false) }
    var showMutationConflicts by showMutationConflictsState
    val visibleMutationConflictsState = remember(chat.id) { mutableStateOf(emptyList<PendingChatMutation>()) }
    var visibleMutationConflicts by visibleMutationConflictsState
    var showStickerPicker by remember(chat.id) { mutableStateOf(false) }
    val retentionTtlSecondsState = remember(chat.id) { mutableStateOf(0L) }
    var retentionTtlSeconds by retentionTtlSecondsState
    val retentionStartFromState = remember(chat.id) { mutableStateOf("after_read") }
    var retentionStartFrom by retentionStartFromState
    val retentionSavingState = remember(chat.id) { mutableStateOf(false) }
    var retentionSaving by retentionSavingState
    val retentionCategoryState = remember(chat.id) { mutableStateOf("all") }
    var retentionCategory by retentionCategoryState
    val retentionExcludedSendersState = remember(chat.id) { mutableStateOf("") }
    var retentionExcludedSenders by retentionExcludedSendersState
    LaunchedEffect(chat.id, gateway, session?.userId) {
        val api = gateway
        val active = session
        if (api != null && active != null) {
            val loaded = api.loadChatRetentionSettings(active, chat.id)
            loaded.value?.let {
                retentionTtlSeconds = it.ttlSeconds
                retentionStartFrom = it.startFrom
            }
        } else {
            retentionTtlSeconds = 0L
            retentionStartFrom = "after_read"
        }
    }
    fun requestLocationShare() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) onShareLocation()
        else locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    val draftOutbox = remember(context) { PendingMessageOutbox(context) }
    val draftPersistenceScope = rememberCoroutineScope()
    val draftScope = draftOwnerId?.takeIf { it.isNotBlank() } ?: "local-device"
    val draftState = remember(chat.id, draftScope) { mutableStateOf("") }
    var draft by draftState
    fun clearComposerDraft() {
        draft = ""
        draftPersistenceScope.launch(Dispatchers.IO) { draftOutbox.deleteDraft(draftScope, chat.id) }
        val api = gateway
        val active = session
        if (api != null && active != null) draftPersistenceScope.launch(Dispatchers.IO) { api.deleteEncryptedChatDraft(active, chat.id) }
    }
    var draftLoaded by remember(chat.id, draftScope) { mutableStateOf(false) }
    val showCloudDraftDialogState = remember(chat.id) { mutableStateOf(false) }
    var showCloudDraftDialog by showCloudDraftDialogState
    val cloudDraftPassphraseState = remember(chat.id) { mutableStateOf("") }
    var cloudDraftPassphrase by cloudDraftPassphraseState
    val cloudDraftBusyState = remember(chat.id) { mutableStateOf(false) }
    var cloudDraftBusy by cloudDraftBusyState
    val draftConflictRemoteState = remember(chat.id) { mutableStateOf<com.pulse.messenger.data.EncryptedDraftSnapshot?>(null) }
    var draftConflictRemote by draftConflictRemoteState
    val draftConflictTextState = remember(chat.id) { mutableStateOf<String?>(null) }
    var draftConflictText by draftConflictTextState
    val showDraftConflictState = remember(chat.id) { mutableStateOf(false) }
    var showDraftConflict by showDraftConflictState
    LaunchedEffect(chat.id, draftScope) {
        draftLoaded = false
        draft = withContext(Dispatchers.IO) { draftOutbox.loadDraft(draftScope, chat.id).orEmpty() }
        draftLoaded = true
    }
    LaunchedEffect(chat.id, draftScope, draft, draftLoaded) {
        if (!draftLoaded) return@LaunchedEffect
        delay(350L)
        withContext(Dispatchers.IO) { draftOutbox.saveDraft(draftScope, chat.id, draft) }
    }
    val replyTargetState = remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var replyTarget by replyTargetState
    val actionTargetState = remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var actionTarget by actionTargetState
    val editTargetState = remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var editTarget by editTargetState
    val editDraftState = remember(chat.id) { mutableStateOf("") }
    var editDraft by editDraftState
    var isChatSearchOpen by remember(chat.id) { mutableStateOf(false) }
    var showMoreMenu by remember(chat.id) { mutableStateOf(false) }
    val showStickerReactionPickerState = remember(chat.id) { mutableStateOf(false) }
    var showStickerReactionPicker by showStickerReactionPickerState
    val stickerReactionTargetState = remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var stickerReactionTarget by stickerReactionTargetState
    val showScheduledMessagesState = remember(chat.id) { mutableStateOf(false) }
    var showScheduledMessages by showScheduledMessagesState
    var showPinnedOnly by remember(chat.id) { mutableStateOf(false) }
    val reportTargetState = remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var reportTarget by reportTargetState
    var chatSearchQuery by remember(chat.id) { mutableStateOf("") }
    var selectedSearchMatch by remember(chat.id) { mutableStateOf(0) }
    var isSearchingEntireChat by remember(chat.id) { mutableStateOf(false) }
    var highlightedMessageId by remember(chat.id) { mutableStateOf<Long?>(null) }
    var pendingReplyServerId by remember(chat.id) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val searchScope = rememberCoroutineScope()
    val showScrollToLatest = listState.firstVisibleItemIndex < (chat.messages.size - 4).coerceAtLeast(0)
    val chatSearchMatches = remember(chat.messages, chatSearchQuery) {
        val query = chatSearchQuery.trim()
        if (query.length < 2) emptyList()
        else chat.messages.mapIndexedNotNull { index, message ->
            val attachmentName = message.attachment?.fileName
            val textMatches = message.text.contains(query, ignoreCase = true)
            val attachmentMatches = attachmentName != null && attachmentName.contains(query, ignoreCase = true)
            if (textMatches || attachmentMatches) index else null
        }
    }
    val visibleMessages = remember(chat.messages, showPinnedOnly, settings.filtersEnabled, settings.filterKeywords, settings.filterUseRegex) {
        val baseMessages = if (showPinnedOnly) chat.messages.filter { it.pinned } else chat.messages
        val filterTerms = settings.filterKeywords
            .split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (!settings.filtersEnabled || filterTerms.isEmpty()) baseMessages else baseMessages.filterNot { message ->
            filterTerms.any { term ->
                if (settings.filterUseRegex) runCatching { Regex(term, RegexOption.IGNORE_CASE).containsMatchIn(message.text) }.getOrDefault(false)
                else message.text.contains(term, ignoreCase = true)
            }
        }
    }
    LaunchedEffect(chat.messages.lastOrNull()?.id) {
        if (chat.messages.isNotEmpty() && highlightedMessageId == null) {
            if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(chat.messages.lastIndex + 1) else listState.scrollToItem(chat.messages.lastIndex + 1)
        }
    }
    LaunchedEffect(pendingReplyServerId, chat.messages) {
        val pendingId = pendingReplyServerId ?: return@LaunchedEffect
        val targetIndex = chat.messages.indexOfFirst { it.serverId == pendingId }
        if (targetIndex >= 0) {
            highlightedMessageId = chat.messages[targetIndex].id
            if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(targetIndex + 1) else listState.scrollToItem(targetIndex + 1)
            pendingReplyServerId = null
        }
    }
    LaunchedEffect(initialMessageId, chat.id) {
        val targetId = initialMessageId ?: return@LaunchedEffect
        val targetIndex = chat.messages.indexOfFirst { it.serverId == targetId }
        if (targetIndex >= 0) {
            highlightedMessageId = chat.messages[targetIndex].id
            if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(targetIndex + 1) else listState.scrollToItem(targetIndex + 1)
        } else {
            pendingReplyServerId = targetId
            onLoadReplyMessage(targetId)
        }
    }
    LaunchedEffect(chatSearchMatches) {
        selectedSearchMatch = 0
    }

    fun navigateToSearchMatch(matchPosition: Int) {
        if (chatSearchMatches.isNotEmpty()) {
            val safePosition = ((matchPosition % chatSearchMatches.size) + chatSearchMatches.size) % chatSearchMatches.size
            selectedSearchMatch = safePosition
            val messageIndex = chatSearchMatches[safePosition]
            highlightedMessageId = chat.messages[messageIndex].id
            searchScope.launch {
                if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(messageIndex + 1) else listState.scrollToItem(messageIndex + 1)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(PulseBackground)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk)
            }
            Avatar(chat.initials, size = 40, online = chat.online)
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onGroupInfo)
            ) {
                Text(
                    chat.title,
                    color = PulseInk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    when {
                        isPeerTyping -> "печатает…"
                        chat.online -> "в сети"
                        else -> chat.subtitle
                    },
                    color = if (isPeerTyping || chat.online) PulseGreen else PulseMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (chat.kind == ChatKind.PERSONAL) {
                IconButton(onClick = { onCall(false) }) { Icon(Icons.Default.Phone, contentDescription = "Позвонить", tint = PulsePrimary) }
                IconButton(onClick = { onCall(true) }) { Icon(Icons.Default.VideoCall, contentDescription = "Видеозвонок", tint = PulsePrimary) }
            } else if (chat.kind == ChatKind.GROUP) {
                TextButton(onClick = onGroupActivities) { Text("Активности", color = PulsePrimary, fontSize = 11.sp) }
                IconButton(onClick = onGroupCall) { Icon(Icons.Default.Groups, contentDescription = "Групповой звонок", tint = PulsePrimary) }
                IconButton(onClick = onGroupInfo) { Icon(Icons.Default.Info, contentDescription = "Участники и настройки группы", tint = PulsePrimary) }
            }
            IconButton(onClick = { isChatSearchOpen = !isChatSearchOpen; if (!isChatSearchOpen) { chatSearchQuery = ""; highlightedMessageId = null; isSearchingEntireChat = false } }) {
                Icon(Icons.Default.Search, contentDescription = "Поиск в переписке", tint = if (isChatSearchOpen) PulsePrimary else PulseMuted)
            }
            val allMutationConflicts = if (showMoreMenu) {
                mutationOutbox?.mutationConflicts(draftOwnerId.orEmpty()) ?: emptyList()
            } else emptyList()
            val chatMutationConflicts = allMutationConflicts.filter { it.chatId == chat.id }
            Box {
                IconButton(onClick = { showMoreMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Ещё", tint = PulseMuted) }
                DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                    DropdownMenuItem(text = { Text("Поиск в переписке") }, onClick = { showMoreMenu = false; isChatSearchOpen = true })
                    if (session != null && !chat.isBackupArchive) DropdownMenuItem(text = { Text("Запланированные сообщения") }, onClick = { showMoreMenu = false; showScheduledMessages = true })
                    if (gateway != null && session != null && !chat.isBackupArchive) {
                        DropdownMenuItem(text = { Text("Черновик на других устройствах") }, onClick = { showMoreMenu = false; showCloudDraftDialog = true })
                    }
                    DropdownMenuItem(text = { Text(if (showPinnedOnly) "Все сообщения" else "Закреплённые сообщения") }, onClick = { showMoreMenu = false; showPinnedOnly = !showPinnedOnly })
                    val conflictsCount = chatMutationConflicts.size
                    DropdownMenuItem(text = { Text("Конфликты синхронизации${if (conflictsCount > 0) " · $conflictsCount" else ""}") }, onClick = {
                        visibleMutationConflicts = chatMutationConflicts
                        showMoreMenu = false
                        showMutationConflicts = true
                    })
                    DropdownMenuItem(
                        text = { Text("Исчезающие сообщения${if (retentionTtlSeconds == 0L) " · выкл." else " · ${retentionLabel(retentionTtlSeconds)}"}") },
                        onClick = { showMoreMenu = false; showRetentionDialog = true }
                    )
                    if (chat.kind == ChatKind.GROUP) {
                        DropdownMenuItem(text = { Text("Темы и обсуждения") }, onClick = { showMoreMenu = false; onGroupTopics() })
                        DropdownMenuItem(text = { Text("Опросы и события") }, onClick = { showMoreMenu = false; onGroupActivities() })
                        DropdownMenuItem(text = { Text("Участники и настройки") }, onClick = { showMoreMenu = false; onGroupInfo() })
                    }
                }
            }
        }

        if (isChatSearchOpen) {
            Column(
                Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = chatSearchQuery,
                    onValueChange = { chatSearchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Найти в этой переписке…", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (chatSearchQuery.isNotEmpty()) IconButton(onClick = {
                            chatSearchQuery = ""
                            highlightedMessageId = null
                            isSearchingEntireChat = false
                        }) { Icon(Icons.Default.Close, contentDescription = "Очистить") }
                    },
                    shape = RoundedCornerShape(13.dp)
                )
                if (chatSearchQuery.trim().length >= 2) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (chatSearchMatches.isEmpty()) "Совпадений нет"
                            else "${selectedSearchMatch + 1} из ${chatSearchMatches.size}",
                            color = PulseMuted, fontSize = 11.sp, modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { navigateToSearchMatch(selectedSearchMatch - 1) },
                            enabled = chatSearchMatches.isNotEmpty()
                        ) { Text("↑ Ранее") }
                        TextButton(
                            onClick = { navigateToSearchMatch(selectedSearchMatch + 1) },
                            enabled = chatSearchMatches.isNotEmpty()
                        ) { Text("Позже ↓") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Локально: ${chatSearchMatches.size}.",
                            color = PulseMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                isSearchingEntireChat = true
                                onSearchEntireChat(chatSearchQuery.trim()) { isSearchingEntireChat = it }
                            },
                            enabled = !isSearchingEntireChat && chatSearchQuery.trim().length >= 2
                        ) {
                            Text(
                                if (isSearchingEntireChat) "Ищем…" else "Искать во всей истории",
                                fontSize = 11.sp
                            )
                        }
                    }
                    Text(
                        "Поиск по серверной истории загружает найденные сообщения в чат (до 100 результатов).",
                        color = PulseMuted, fontSize = 10.sp
                    )
                } else {
                    Text("Введите минимум два символа.", color = PulseMuted, fontSize = 10.sp)
                }
            }
        }

        chat.messages.filter { it.pinned }.take(3).forEachIndexed { index, pinned ->
            Row(
                modifier = Modifier.fillMaxWidth().background(if (index == 0) Color(0xFFEDEFFF) else Color(0xFFF4F4FC))
                    .clickable { actionTarget = pinned }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.PushPin, contentDescription = null, tint = PulsePrimary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (index == 0) "Закреплённое сообщение" else "Ещё одно закрепление",
                        fontSize = 9.sp, color = PulsePrimary, fontWeight = FontWeight.SemiBold)
                    Text(pinned.text, fontSize = 11.sp, color = PulseInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (chat.messages.isEmpty()) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(chat.initials, size = 72, online = chat.online)
                    Spacer(Modifier.height(12.dp))
                    Text("Это начало вашей переписки", color = PulseMuted, fontSize = 13.sp)
                    Text("Отправьте первое сообщение 👋", color = PulseMuted, fontSize = 12.sp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().background(PulseBackground),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "load_older_messages") {
                        if (canLoadOlderMessages || isLoadingOlderMessages) {
                            TextButton(
                                onClick = onLoadOlderMessages,
                                enabled = !isLoadingOlderMessages,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (isLoadingOlderMessages) "Загружаем сообщения…" else "Загрузить предыдущие сообщения",
                                    color = PulsePrimary,
                                    fontSize = 12.sp
                                )
                            }
                        } else {
                            Spacer(Modifier.height(0.dp))
                        }
                    }
                    if (visibleMessages.isEmpty() && chat.messages.isNotEmpty()) {
                        item(key = "messages_hidden_by_filters") {
                            Text(
                                "Сообщения скрыты активными фильтрами",
                                color = PulseMuted, fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    itemsIndexed(visibleMessages, key = { _, message -> message.id }) { index, message ->
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val dayLabel = messageDayLabel(message.createdAt)
                            val previousDayLabel = visibleMessages.getOrNull(index - 1)?.let {
                                messageDayLabel(it.createdAt)
                            }
                            if (index == 0 || dayLabel != previousDayLabel) {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(color = Color(0xFFE9EAF2), shape = RoundedCornerShape(20.dp)) {
                                        Text(
                                            dayLabel,
                                            color = PulseMuted,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            Box(
                                Modifier.fillMaxWidth()
                                    .background(
                                        if (highlightedMessageId == message.id) Color(0xFFFFF0C2) else Color.Transparent,
                                        RoundedCornerShape(15.dp)
                                    )
                                    .padding(if (highlightedMessageId == message.id) 3.dp else 0.dp)
                            ) {
                                MessageBubble(
                                    message = message,
                                    settings = settings,
                                    gateway = gateway,
                                    session = session,
                                    onOpenAttachment = onOpenAttachment,
                                    onOpenViewOnce = onOpenViewOnce,
                                    onIndexAttachment = onIndexAttachment,
                                    onLongClick = { if (!chat.isBackupArchive && !it.viewOnce) actionTarget = it },
                                    onReaction = { target, emoji -> if (!chat.isBackupArchive) onReactMessage(target, emoji) },
                                    onReplyReferenceClick = { replyServerId ->
                                        val targetIndex = chat.messages.indexOfFirst { it.serverId == replyServerId }
                                        if (targetIndex >= 0) {
                                            val target = chat.messages[targetIndex]
                                            highlightedMessageId = target.id
                                            searchScope.launch {
                                                if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(targetIndex + 1) else listState.scrollToItem(targetIndex + 1)
                                            }
                                        } else {
                                            pendingReplyServerId = replyServerId
                                            onLoadReplyMessage(replyServerId)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                if (showScrollToLatest) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                        shape = CircleShape,
                        color = Color.White,
                        shadowElevation = 6.dp
                    ) {
                        IconButton(
                            onClick = {
                                searchScope.launch {
                                    if (settings.smoothTransitionsEnabled && !settings.energySaverEnabled) listState.animateScrollToItem(chat.messages.lastIndex + 1) else listState.scrollToItem(chat.messages.lastIndex + 1)
                                }
                            }
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "К последним сообщениям", tint = PulsePrimary)
                        }
                    }
                }
            }
        }

        if (isUploadingAttachment || isRecordingVoice) {
            Text(
                text = when { isUploadingAttachment -> "Загрузка вложения…"; else -> "● Запись голосового сообщения — нажмите стоп для отправки" },
                color = if (isRecordingVoice) Color(0xFFE05260) else PulseMuted,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 18.dp, vertical = 4.dp)
            )
        }
        replyTarget?.let { reply ->
            Row(
                modifier = Modifier.fillMaxWidth().background(Color.White).padding(start = 16.dp, end = 8.dp, top = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).background(Color(0xFFF0F1FF), RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Text(
                        "Ответ ${reply.replyAuthorName?.let { "от $it" } ?: "на сообщение"} • ${reply.time}",
                        color = PulsePrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        reply.text.ifBlank {
                            when (reply.messageType) {
                                "image" -> "Фотография"
                                "video" -> "Видео"
                                "voice" -> "Голосовое сообщение"
                                "audio" -> "Аудио"
                                "file" -> reply.attachment?.fileName ?: "Файл"
                                else -> "Вложение"
                            }
                        },
                        color = PulseInk,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { replyTarget = null }) { Icon(Icons.Default.Close, contentDescription = "Отменить ответ") }
            }
        }
        if (chat.kind == ChatKind.GROUP) {
            Text(
                "Упомяните участника через @username — он получит уведомление.",
                color = PulseMuted, fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth().background(Color.White).padding(start = 18.dp, end = 12.dp, top = 5.dp)
            )
        }
        if (draft.isNotBlank()) {
            Row(Modifier.fillMaxWidth().background(Color.White).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Жирный" to "**", "Курсив" to "*", "Зачёрк." to "~~", "Код" to "`", "Спойлер" to "||").forEach { (label, marker) ->
                    TextButton(onClick = { draft = "$marker${draft}$marker" }) { Text(label, fontSize = 10.sp) }
                }
                TextButton(onClick = { draft = "```\n${draft}\n```" }) { Text("Блок кода", fontSize = 10.sp) }
            }
        }
        if (chat.isBackupArchive) {
            Row(Modifier.fillMaxWidth().background(Color(0xFFF4F1E8)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Info, contentDescription = null, tint = PulseMuted)
                Spacer(Modifier.width(8.dp))
                Text("Это восстановленная резервная копия. Архив доступен только для чтения.", color = PulseMuted, fontSize = 12.sp)
            }
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onAttachment) {
                Icon(Icons.Default.AttachFile, contentDescription = "Прикрепить", tint = PulseMuted)
            }
            IconButton(onClick = { requestLocationShare() }) {
                Icon(Icons.Default.LocationOn, contentDescription = "Отправить геопозицию", tint = PulsePrimary)
            }
            Box {
                TextButton(onClick = { showStickerPicker = true }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                    Text("☺", color = PulsePrimary, fontSize = 23.sp)
                }
                if (showStickerPicker) {
                    val activeGateway = gateway
                    val activeSession = session
                    if (activeGateway != null && activeSession != null) {
                        StickerPickerDialog(
                            gateway = activeGateway, session = activeSession,
                            onDismiss = { showStickerPicker = false },
                            onSend = { onSendSticker(it); showStickerPicker = false },
                            onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                        )
                    } else {
                        DropdownMenu(expanded = true, onDismissRequest = { showStickerPicker = false }) {
                            listOf("😀", "🥰", "😂", "😎", "🤔", "🔥", "👏", "💯", "🎉", "❤️").forEach { sticker ->
                                DropdownMenuItem(text = { Text(sticker, fontSize = 25.sp) }, onClick = { showStickerPicker = false; onSendSticker(sticker) })
                            }
                        }
                    }
                }
            }
            TextField(
                value = draft,
                onValueChange = {
                    draft = it
                    onTypingChange(it.isNotBlank())
                },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Сообщение", color = PulseMuted, fontSize = 15.sp) },
                shape = RoundedCornerShape(22.dp),
                singleLine = false,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(imeAction = if (settings.sendByEnter) ImeAction.Send else ImeAction.Default),
                keyboardActions = KeyboardActions(onSend = {
                    val ready = draft.trim()
                    if (ready.isNotEmpty()) { onSend(ready, replyTarget); clearComposerDraft(); replyTarget = null; onTypingChange(false) }
                }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = PulseBackground,
                    unfocusedContainerColor = PulseBackground,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = PulsePrimary
                )
            )
            Spacer(Modifier.width(7.dp))
            FilledIconButton(
                onClick = {
                    if (isRecordingVoice) onVoiceToggle()
                    else {
                        val ready = draft.trim()
                        if (ready.isNotEmpty()) { onSend(ready, replyTarget); clearComposerDraft(); replyTarget = null; onTypingChange(false) }
                        else onVoiceToggle()
                    }
                },
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                enabled = !isUploadingAttachment,
                colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (isRecordingVoice) PulseDanger else PulsePrimary,
                    contentColor = Color.White,
                    disabledContainerColor = PulseLine,
                    disabledContentColor = PulseMuted
                )
            ) {
                Icon(
                    when {
                        isRecordingVoice -> Icons.Default.Stop
                        draft.isNotBlank() -> Icons.Default.Send
                        else -> Icons.Default.Mic
                    },
                    contentDescription = if (isRecordingVoice) "Остановить запись" else if (draft.isBlank()) "Записать голосовое сообщение" else "Отправить",
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    ChatScreenDialogs(
        chat = chat,
        context = context,
        gateway = gateway,
        session = session,
        draftOutbox = draftOutbox,
        draftScope = draftScope,
        draftPersistenceScope = draftPersistenceScope,
        mutationOutbox = mutationOutbox,
        draftOwnerId = draftOwnerId,
        onConflictResolved = onConflictResolved,
        onReactMessage = onReactMessage,
        onReportMessage = onReportMessage,
        onEditMessage = onEditMessage,
        onDeleteMessage = onDeleteMessage,
        onModerateDeleteMessage = onModerateDeleteMessage,
        onPinMessage = onPinMessage,
        onForwardMessage = onForwardMessage,
        onIndexAttachment = onIndexAttachment,
        clearComposerDraft = ::clearComposerDraft,
        state = ChatScreenDialogState(
            draft = draftState,
            showRetentionDialog = showRetentionDialogState,
            showMutationConflicts = showMutationConflictsState,
            visibleMutationConflicts = visibleMutationConflictsState,
            retentionTtlSeconds = retentionTtlSecondsState,
            retentionStartFrom = retentionStartFromState,
            retentionSaving = retentionSavingState,
            retentionCategory = retentionCategoryState,
            retentionExcludedSenders = retentionExcludedSendersState,
            showCloudDraftDialog = showCloudDraftDialogState,
            cloudDraftPassphrase = cloudDraftPassphraseState,
            cloudDraftBusy = cloudDraftBusyState,
            draftConflictRemote = draftConflictRemoteState,
            draftConflictText = draftConflictTextState,
            showDraftConflict = showDraftConflictState,
            replyTarget = replyTargetState,
            actionTarget = actionTargetState,
            editTarget = editTargetState,
            editDraft = editDraftState,
            showStickerReactionPicker = showStickerReactionPickerState,
            stickerReactionTarget = stickerReactionTargetState,
            showScheduledMessages = showScheduledMessagesState,
            reportTarget = reportTargetState
        )
    )
}

@OptIn(ExperimentalFoundationApi::class)

@Composable
internal fun MessageBubble(
    message: MessageUi,
    settings: PulseSettings = PulseSettings(),
    gateway: SupabaseGateway? = null,
    session: SupabaseSession? = null,
    onOpenAttachment: (AttachmentUi) -> Unit,
    onOpenViewOnce: (MessageUi, AttachmentUi) -> Unit = { _, attachment -> onOpenAttachment(attachment) },
    onIndexAttachment: (AttachmentUi) -> Unit,
    onLongClick: (MessageUi) -> Unit,
    onReaction: (MessageUi, String) -> Unit,
    onReplyReferenceClick: (String) -> Unit
) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val callbackScope = rememberCoroutineScope()
    val callbackContext = LocalContext.current
    var callbackFeedback by remember(message.id) { mutableStateOf("") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 1.dp),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (message.deleted && settings.semiTransparentDeleted) {
                (if (message.isMine) PulseBubbleMine else PulseBubblePeer).copy(alpha = 0.38f)
            } else if (message.isMine) PulseBubbleMine else PulseBubblePeer,
            shape = if (settings.removeMessageTail) RoundedCornerShape(settings.chatBubbleRadius.coerceIn(0, 32).dp) else RoundedCornerShape(
                topStart = settings.chatBubbleRadius.coerceIn(0, 32).dp,
                topEnd = settings.chatBubbleRadius.coerceIn(0, 32).dp,
                bottomEnd = if (message.isMine) 4.dp else settings.chatBubbleRadius.coerceIn(0, 32).dp,
                bottomStart = if (message.isMine) settings.chatBubbleRadius.coerceIn(0, 32).dp else 4.dp
            ),
            shadowElevation = if (message.isMine) 0.dp else 0.5.dp,
            tonalElevation = 0.dp,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .combinedClickable(
                    onClick = {},
                    onLongClick = { onLongClick(message) }
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                message.archivedSenderName?.takeIf { it.isNotBlank() }?.let { archivedName ->
                    Text(archivedName, color = PulsePrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                }
                if (!message.replyPreview.isNullOrBlank() && !message.deleted) {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Color(0x1A5865E8), RoundedCornerShape(7.dp))
                            .then(
                                if (!message.replyToServerId.isNullOrBlank()) {
                                    Modifier.clickable { onReplyReferenceClick(message.replyToServerId) }
                                } else Modifier
                            )
                            .padding(7.dp)
                    ) {
                        Text("Ответ ${message.replyAuthorName?.let { "от $it" } ?: "на сообщение"}", color = PulsePrimary, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        Text(message.replyPreview!!.ifBlank { "Исходное сообщение недоступно" }, color = PulseInk, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                val messageAttachments = message.attachments.ifEmpty { listOfNotNull(message.attachment) }
                messageAttachments.forEachIndexed { attachmentIndex, attachment ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (message.isMine) Color(0xFFDCE0FF) else PulseBackground)
                            .clickable { if (message.viewOnce) onOpenViewOnce(message, attachment) else onOpenAttachment(attachment) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when {
                                attachment.mimeType.startsWith("image/") -> Icons.Default.Image
                                attachment.mimeType.startsWith("video/") -> Icons.Default.VideoLibrary
                                attachment.mimeType.startsWith("audio/") -> Icons.Default.PlayArrow
                                else -> Icons.Default.Description
                            },
                            contentDescription = null,
                            tint = PulsePrimary,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                attachment.fileName,
                                color = PulseInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${if (message.messageType == "album") "Элемент ${attachmentIndex + 1} · " else ""}${formatBytes(attachment.sizeBytes)} · ${attachment.mimeType}",
                                color = PulseMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Default.AttachFile, contentDescription = "Открыть", tint = PulsePrimary, modifier = Modifier.size(18.dp))
                    }
                    if (attachmentIndex < messageAttachments.lastIndex) Spacer(Modifier.height(5.dp))
                }
                if (message.messageType == "location" && message.locationLatitude != null && message.locationLongitude != null) {
                    TextButton(onClick = {
                        val lat = message.locationLatitude
                        val lon = message.locationLongitude
                        runCatching { uriHandler.openUri("geo:$lat,$lon?q=$lat,$lon") }
                            .onFailure { uriHandler.openUri("https://maps.google.com/?q=$lat,$lon") }
                    }) { Text("Открыть на карте", color = PulsePrimary, fontSize = 12.sp) }
                    message.locationAccuracyMeters?.let { Text("Точность около ${it.toInt()} м", color = PulseMuted, fontSize = 10.sp) }
                }
                if (message.messageType == "sticker") {
                    if (!message.stickerId.isNullOrBlank()) {
                        StickerMessageAsset(gateway, session, message.stickerId, size = (settings.stickerSize * 12.5f).dp, animated = settings.stickerAnimationsEnabled && settings.emojiAnimationsEnabled && settings.chatAnimationsEnabled && !settings.energySaverEnabled)
                    } else {
                        Text(message.text, color = PulseInk, fontSize = 38.sp, modifier = Modifier.padding(vertical = 3.dp))
                    }
                }
                if (message.text.isNotBlank() && message.messageType !in setOf("album", "sticker") && (message.attachment == null || message.text !in setOf("Фотография", "Видео", "Аудио", "Голосовое сообщение", "Файл"))) {
                    if (messageAttachments.isNotEmpty()) Spacer(Modifier.height(7.dp))
                    RichMessageText(message.text, color = if (message.deleted) PulseMuted else PulseInk, fontSize = settings.chatMessageTextSize.coerceIn(12, 22).sp, lineHeight = (settings.chatMessageTextSize.coerceIn(12, 22) * 1.35f).sp)
                }
                if (message.botInlineKeyboard.isNotEmpty() && !message.deleted) {
                    Spacer(Modifier.height(6.dp))
                    message.botInlineKeyboard.forEach { buttonRow ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            buttonRow.forEach { button ->
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        when {
                                            button.url != null -> runCatching { uriHandler.openUri(button.url) }
                                            button.callbackData != null && gateway != null && session != null && !message.serverId.isNullOrBlank() -> callbackScope.launch {
                                                callbackFeedback = "Отправляем действие…"
                                                val created = gateway.pressBotCallback(session, message.serverId!!, button.callbackData)
                                                if (created.value == null) {
                                                    callbackFeedback = created.error ?: "Не удалось отправить callback."
                                                } else {
                                                    var response: JSONObject? = null
                                                    for (attempt in 0 until 12) {
                                                        val polled = gateway.getBotCallbackResult(session, created.value!!)
                                                        if (polled.value?.optBoolean("answered") == true) { response = polled.value; break }
                                                        delay(350)
                                                    }
                                                    val answer = response?.optString("text").orEmpty()
                                                    callbackFeedback = answer.ifBlank { if (response == null) "Бот ещё не ответил." else "Действие выполнено." }
                                                    if (response?.optBoolean("show_alert") == true && answer.isNotBlank()) Toast.makeText(callbackContext, answer, Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        }
                                    },
                                    enabled = button.url != null || (button.callbackData != null && gateway != null && session != null && !message.serverId.isNullOrBlank())
                                ) { Text(button.text, maxLines = 2, fontSize = 10.sp) }
                            }
                        }
                    }
                    if (callbackFeedback.isNotBlank()) Text(callbackFeedback, fontSize = 10.sp, color = PulsePrimary)
                }
                if (message.reactions.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                        message.reactions.forEach { reaction ->
                            Surface(
                                color = if (reaction.reactedByMe) Color(0xFFDCE0FF) else PulseBackground,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.clickable { onReaction(message, reaction.emoji) }
                            ) {
                                if (reaction.emoji.startsWith("sticker:") && reaction.emoji.removePrefix("sticker:").matches(Regex("[0-9a-fA-F-]{36}"))) {
                                    Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        StickerMessageAsset(gateway, session, reaction.emoji.removePrefix("sticker:"), size = 25.dp)
                                        Text(" ${reaction.count}", fontSize = 10.sp, color = PulseInk)
                                    }
                                } else Text("${reaction.emoji} ${reaction.count}", modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp), fontSize = 10.sp, color = PulseInk)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (message.deleted) {
                        val markerTint = runCatching { Color(android.graphics.Color.parseColor(settings.deletedMarkerColor)) }.getOrDefault(Color(0xFFF44336))
                        Text("● удалено · ", color = markerTint, fontSize = 9.sp)
                    }
                    if (message.edited) Text("изменено · ", color = PulseMuted, fontSize = 9.sp)
                    if (message.messageType != "sticker" || settings.stickerTime) {
                        Text(message.time, color = PulseMuted, fontSize = 9.sp)
                    }
                    if (message.isMine) {
                        Spacer(Modifier.width(4.dp))
                        val status = message.deliveryStatus
                        Icon(
                            imageVector = if (status == DeliveryStatus.SENDING || status == DeliveryStatus.SENT) Icons.Default.Done else Icons.Default.DoneAll,
                            contentDescription = when (status) {
                                DeliveryStatus.QUEUED -> "В очереди на отправку"
                                DeliveryStatus.SENDING -> "Отправляется"
                                DeliveryStatus.SENT -> "Отправлено"
                                DeliveryStatus.DELIVERED -> "Доставлено"
                                DeliveryStatus.READ -> "Прочитано"
                            },
                            tint = if (status == DeliveryStatus.READ) Color(0xFF4FC3F7) else PulseMuted,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ContactsScreen(contacts: List<ContactUi>, onOpen: (ContactUi) -> Unit, onCall: (ContactUi) -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(Color.White)) {
        Text(
            "Контакты",
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 2.dp),
            color = PulseInk,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Люди, с которыми вы общаетесь",
            modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
            color = PulseMuted,
            fontSize = 13.sp
        )
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            items(contacts, key = { it.name }) { contact ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(contact) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(contact.initials, size = 48, online = contact.online)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(contact.name, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(contact.subtitle, color = PulseMuted, fontSize = 13.sp)
                    }
                    IconButton(onClick = { onCall(contact) }) {
                        Icon(Icons.Default.Call, contentDescription = "Позвонить", tint = PulsePrimary)
                    }
                }
                androidx.compose.material3.HorizontalDivider(
                    modifier = Modifier.padding(start = 72.dp),
                    thickness = 0.5.dp,
                    color = PulseLine
                )
            }
        }
    }
}

@Composable
internal fun CallOverlay(
    call: ActiveCallUi,
    controller: CallController,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onHangUp: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleCamera: () -> Unit,
    onCycleAudioRoute: () -> Unit,
    onStartScreenShare: () -> Unit,
    onStopScreenShare: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bluetoothPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) onCycleAudioRoute() else Toast.makeText(context, "Разрешение Bluetooth не выдано. Доступны системные аудиомаршруты.", Toast.LENGTH_SHORT).show() }
    fun requestOrCycleAudioRoute() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) bluetoothPermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        else onCycleAudioRoute()
    }
    var elapsedSeconds by remember(call.id) { mutableStateOf(0) }
    LaunchedEffect(call.id, call.incoming) {
        if (!call.incoming) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - call.startedAtMillis) / 1000L).toInt().coerceAtLeast(0)
                delay(1000)
            }
        }
    }
    val timeLabel = "%02d:%02d".format(elapsedSeconds / 60, elapsedSeconds % 60)
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (call.incoming) onDecline() else onHangUp() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF121626)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 34.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (call.isVideo) "Видеозвонок" else "Аудиозвонок", color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp)
                    Text(call.peerName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 25.sp)
                    Text(if (call.incoming) call.statusText else "$timeLabel · ${call.statusText}", color = Color(0xFFBFC5D8), fontSize = 13.sp)
                    if (call.qualityLabel.isNotBlank()) Text(call.qualityLabel, color = Color(0xFF81E6B5), fontSize = 11.sp)
                    if (call.isScreenSharing) Text("Вы демонстрируете экран", color = Color(0xFF81E6B5), fontSize = 12.sp)
                    if (!call.incoming) Text("Звук: ${call.audioRouteLabel}", color = Color(0xFFBFC5D8), fontSize = 12.sp)
                }

                if (call.isVideo && !call.incoming) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 22.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF252C42))) {
                        if (call.remoteVideoAvailable) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext ->
                                    SurfaceViewRenderer(viewContext).also(controller::bindRemoteRenderer)
                                }
                            )
                        } else {
                            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.VideoCall, contentDescription = null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(52.dp))
                                Text("Ожидание видео собеседника", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Surface(shape = CircleShape, color = Color(0xFF2C3550), modifier = Modifier.size(150.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(call.peerName.take(1).uppercase(), color = Color.White, fontSize = 54.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (call.incoming) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(onClick = onDecline, modifier = Modifier.size(68.dp), shape = CircleShape, colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFD94B58))) {
                            Icon(Icons.Default.Close, contentDescription = "Отклонить", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                        FilledIconButton(onClick = onAccept, modifier = Modifier.size(68.dp), shape = CircleShape, colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF25B77B))) {
                            Icon(Icons.Default.Call, contentDescription = "Принять", tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onToggleMic, modifier = Modifier.weight(1f)) {
                            Text(if (call.microphoneEnabled) "Микрофон: вкл." else "Микрофон: выкл.", color = Color.White, fontSize = 11.sp)
                        }
                        TextButton(onClick = ::requestOrCycleAudioRoute, modifier = Modifier.weight(1f)) {
                            Text("Сменить звук", color = Color.White, fontSize = 11.sp)
                        }
                        if (call.isVideo) {
                            if (!call.isScreenSharing) {
                                TextButton(onClick = onToggleCamera, modifier = Modifier.weight(1f)) {
                                    Text(if (call.cameraEnabled) "Камера: вкл." else "Камера: выкл.", color = Color.White, fontSize = 11.sp)
                                }
                            }
                            TextButton(
                                onClick = if (call.isScreenSharing) onStopScreenShare else onStartScreenShare,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (call.isScreenSharing) "Экран: стоп" else "Показать экран", color = if (call.isScreenSharing) Color(0xFF81E6B5) else Color.White, fontSize = 11.sp)
                            }
                        }
                        FilledIconButton(onClick = onHangUp, modifier = Modifier.size(64.dp), shape = CircleShape, colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFD94B58))) {
                            Icon(Icons.Default.Close, contentDescription = "Завершить вызов", tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CallsScreen(
    history: List<CallHistoryItem>,
    isCloud: Boolean,
    onCall: (CallHistoryItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().background(Color.White)) {
        Text(
            "Звонки",
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 2.dp),
            color = PulseInk,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "История вызовов",
            modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
            color = PulseMuted,
            fontSize = 13.sp
        )
        if (!isCloud || history.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(42.dp))
                    Text(if (isCloud) "История звонков пока пуста" else "Войдите в облачный аккаунт, чтобы звонить", color = PulseMuted, fontSize = 13.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(history, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCall(item) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(item.peerName.take(1), size = 48)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.peerName, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            val direction = if (item.isOutgoing) "Исходящий" else "Входящий"
                            val kind = if (item.isVideo) "видеозвонок" else "аудиозвонок"
                            val status = when (item.status) {
                                "rejected" -> " · отклонён"
                                "missed" -> " · пропущен"
                                "ended" -> " · завершён"
                                "accepted" -> " · состоялся"
                                else -> " · ${item.status}"
                            }
                            Text("$direction · $kind$status", color = if (item.status == "missed" || item.status == "rejected") Color(0xFFE05C67) else PulseMuted, fontSize = 11.sp)
                            Text(item.time, color = PulseMuted, fontSize = 10.sp)
                        }
                        IconButton(onClick = { onCall(item) }) {
                            Icon(if (item.isVideo) Icons.Default.VideoCall else Icons.Default.Call, contentDescription = "Повторить вызов", tint = PulsePrimary)
                        }
                    }
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFEDEEFF)),
            shape = RoundedCornerShape(18.dp)
        ) {
            Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.VideoCall, contentDescription = null, tint = PulsePrimary, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Голосовые и видеозвонки", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("Звонки доступны из личного облачного чата.", color = PulseMuted, fontSize = 11.sp)
                }
            }
        }
    }
}

internal fun retentionLabel(seconds: Long): String = when (seconds) {
    3_600L -> "1 ч"
    86_400L -> "1 д"
    604_800L -> "7 д"
    2_592_000L -> "30 д"
    else -> "выкл."
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
    else -> String.format(Locale.getDefault(), "%.1f МБ", bytes / (1024.0 * 1024.0))
}
