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
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Hub



@Composable
internal fun ProfileQrDialog(username: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val payload = "pulse://user/$username"
    val bitmap = remember(payload) { createPulseQrBitmap(payload) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR-профиль") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (bitmap != null) Image(bitmap = bitmap.asImageBitmap(), contentDescription = "QR-профиль Pulse", modifier = Modifier.size(230.dp))
                else Text("Не удалось сформировать QR-код.", color = MaterialTheme.colorScheme.error)
                Text("@${username}", color = PulseInk, fontWeight = FontWeight.SemiBold)
                Text("После сканирования Pulse откроет поиск этого профиля.", color = PulseMuted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clipboard = android.content.ClipData.newPlainText("Pulse profile", payload)
                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.setPrimaryClip(clipboard)
                onDismiss()
            }) { Text("Скопировать ссылку") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

internal fun createPulseQrBitmap(payload: String): Bitmap? = runCatching {
    val hints = mapOf(
        com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
        com.google.zxing.EncodeHintType.MARGIN to 1,
        com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val matrix = com.google.zxing.MultiFormatWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 640, 640, hints)
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
        pixels[y * matrix.width + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}.getOrNull()

@Composable
internal fun ProfileScreen(
    email: String? = null,
    isCloudAccount: Boolean = email != null,
    profile: CloudUserProfile? = null,
    messagingPrivacy: MessagingPrivacyUi = MessagingPrivacyUi(),
    blockedUsers: List<BlockedUserUi> = emptyList(),
    onMessagingPrivacyChange: (MessagingPrivacyUi) -> Unit = {},
    onRefreshBlockedUsers: () -> Unit = {},
    onUnblockUser: (BlockedUserUi) -> Unit = {},
    profileSaving: Boolean = false,
    profileSaveRevision: Int = 0,
    avatarUploading: Boolean = false,
    mediaCacheUsageBytes: Long = 0L,
    mediaCacheQuotaMb: Int = 200,
    onMediaCacheQuotaChange: (Int) -> Unit = {},
    onClearMediaCache: () -> Unit = {},
    onPickAvatar: () -> Unit = {},
    onProfileSave: (String, String, String) -> Unit = { _, _, _ -> },
    notificationsEnabled: Boolean = true,
    onNotificationsChanged: (Boolean) -> Unit = {},
    pushConfigured: Boolean = false,
    saveMediaEnabled: Boolean = false,
    onSaveMediaChanged: (Boolean) -> Unit = {},
    fullScreenCallsEnabled: Boolean = true,
    onOpenFullScreenCallSettings: () -> Unit = {},
    showOnlineStatus: Boolean = true,
    showLastSeen: Boolean = true,
    onPrivacyChanged: (Boolean, Boolean) -> Unit = { _, _ -> },
    passkeys: List<PasskeyUi> = emptyList(),
    mfaGateway: SupabaseGateway? = null,
    mfaSession: SupabaseSession? = null,
    onMfaSessionUpdated: (SupabaseSession) -> Unit = {},
    authSessions: List<AuthSessionUi> = emptyList(),
    authSessionsError: String? = null,
    deviceProofs: List<DeviceProofUi> = emptyList(),
    deviceProofsError: String? = null,
    deviceProofsBusy: Boolean = false,
    deviceProofEnrollmentBusy: Boolean = false,
    onRefreshDeviceProofs: () -> Unit = {},
    onEnrollCurrentDeviceProof: () -> Unit = {},
    onRevokeDeviceProof: (String) -> Unit = {},
    authSessionsBusy: Boolean = false,
    onRefreshAuthSessions: () -> Unit = {},
    onRevokeOtherAuthSessions: () -> Unit = {},
    onRevokeAuthSession: (String) -> Unit = {},
    passkeyBusy: Boolean = false,
    onRefreshPasskeys: () -> Unit = {},
    onRegisterPasskey: () -> Unit = {},
    onRenamePasskey: (String, String) -> Unit = { _, _ -> },
    onDeletePasskey: (String) -> Unit = {},
    accountDataBusy: Boolean = false,
    onExportAccountData: () -> Unit = {},
    onCreateAccountBackup: (String) -> Unit = {},
    onRestoreAccountBackup: (String) -> Unit = {},
    onDeleteAccount: () -> Unit = {},
    onOpenPlatformHub: () -> Unit = {},
    onOpenBusinessSuite: () -> Unit = {},
    onOpenPulseSettings: () -> Unit = {},
    onSignOut: (() -> Unit)? = null,
    onSignIn: (() -> Unit)? = null
) {
    var showEditProfile by remember { mutableStateOf(false) }
    var editName by remember(profile?.id, profile?.displayName) { mutableStateOf(profile?.displayName.orEmpty()) }
    var editUsername by remember(profile?.id, profile?.username) { mutableStateOf(profile?.username.orEmpty()) }
    var editBio by remember(profile?.id, profile?.bio) { mutableStateOf(profile?.bio.orEmpty()) }
    var renamePasskeyTarget by remember { mutableStateOf<PasskeyUi?>(null) }
    var renamePasskeyValue by remember { mutableStateOf("") }
    var deletePasskeyTarget by remember { mutableStateOf<PasskeyUi?>(null) }
    var revokeSessionTarget by remember { mutableStateOf<AuthSessionUi?>(null) }
    var revokeDeviceTarget by remember { mutableStateOf<DeviceProofUi?>(null) }
    var showRevokeOtherSessionsDialog by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    var showBackupPasswordDialog by remember { mutableStateOf(false) }
    var showRestorePasswordDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showAppLockSettings by remember { mutableStateOf(false) }
    val profileContext = androidx.compose.ui.platform.LocalContext.current
    val appLockEnabled = mfaSession?.userId?.let { com.pulse.messenger.security.AppLockStore.isEnabled(profileContext, it) } ?: false
    var backupPassword by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    var deleteConfirmation by remember { mutableStateOf("") }
    var e2eBlockedOutbox by remember(mfaSession?.userId) { mutableStateOf<List<PendingTextMessage>>(emptyList()) }
    var e2eBlockedMutations by remember(mfaSession?.userId) { mutableStateOf<List<PendingChatMutation>>(emptyList()) }
    var e2eProtectedChatIds by remember(mfaSession?.userId) { mutableStateOf<Set<String>>(emptySet()) }
    var e2eStateVerified by remember(mfaSession?.userId) { mutableStateOf(false) }
    var pendingPlaintextRelease by remember { mutableStateOf<Pair<String, String>?>(null) }
    val profileOutbox = remember(profileContext) { PendingMessageOutbox(profileContext) }
    val profileScope = rememberCoroutineScope()

    fun refreshE2EBlockedQueue() {
        val activeSession = mfaSession
        val userId = activeSession?.userId
        if (userId.isNullOrBlank() || activeSession == null) {
            e2eBlockedOutbox = emptyList()
            e2eBlockedMutations = emptyList()
            e2eProtectedChatIds = emptySet()
            e2eStateVerified = false
            return
        }
        profileScope.launch {
            val queued = withContext(Dispatchers.IO) {
                profileOutbox.pending(userId).filter { it.lastError?.startsWith("E2E_BLOCKED:") == true } to
                    profileOutbox.pendingMutations(userId).filter { it.lastError?.startsWith("E2E_BLOCKED:") == true }
            }
            e2eBlockedOutbox = queued.first
            e2eBlockedMutations = queued.second
            val remoteResult = mfaGateway?.loadChats(activeSession)
            if (mfaSession?.userId != userId) return@launch
            if (remoteResult?.value != null && remoteResult.error == null) {
                e2eProtectedChatIds = remoteResult.value.orEmpty().filter { it.isE2EProtected }.map { it.id }.toSet()
                e2eStateVerified = true
            } else {
                // A failed security-state lookup must never be treated as "not E2E".
                e2eProtectedChatIds = emptySet()
                e2eStateVerified = false
            }
        }
    }

    LaunchedEffect(mfaSession?.userId) { refreshE2EBlockedQueue() }

    LaunchedEffect(profileSaveRevision) {
        if (profileSaveRevision > 0) showEditProfile = false
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState())) {
        Text(
            "Настройки",
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 12.dp),
            color = PulseInk,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable(onClick = onOpenPulseSettings),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF17191C)),
            shape = RoundedCornerShape(18.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF243746)), contentAlignment = Alignment.Center) {
                    Text("◈", color = Color(0xFF62B4F1), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text("Настройки Pulse", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Оформление, чаты, приватность и хранилище", color = Color(0xFF9AA0A6), fontSize = 10.sp)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color(0xFF62B4F1))
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(72.dp).clip(CircleShape).background(PulsePrimary).clickable { onPickAvatar() },
                        contentAlignment = Alignment.Center
                    ) {
                        val avatarUrl = profile?.avatarUrl
                        if (!avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = avatarUrl,
                                contentDescription = "Фото профиля",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text(
                                profile?.displayName?.firstOrNull()?.uppercase() ?: email?.firstOrNull()?.uppercase() ?: "П",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 27.sp
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile?.displayName ?: email ?: "Ваш профиль", color = PulseInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            profile?.username?.let { "@$it" } ?: if (isCloudAccount) "Облачный аккаунт Pulse" else "Локальный демо-профиль",
                            color = PulseMuted,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = {
                        editName = profile?.displayName.orEmpty()
                        editUsername = profile?.username.orEmpty()
                        editBio = profile?.bio.orEmpty()
                        showEditProfile = true
                    }, enabled = profile != null) {
                        Icon(Icons.Default.Edit, contentDescription = "Редактировать профиль", tint = PulsePrimary)
                    }
                }
                if (!profile?.bio.isNullOrBlank()) {
                    Text(profile?.bio.orEmpty(), modifier = Modifier.padding(top = 12.dp), color = PulseInk, fontSize = 13.sp)
                }
                TextButton(onClick = { showQrDialog = true }, enabled = !profile?.username.isNullOrBlank(), modifier = Modifier.padding(top = 3.dp)) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, tint = PulsePrimary)
                    Spacer(Modifier.width(6.dp))
                    Text("QR-профиль")
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onPickAvatar, enabled = profile != null && !avatarUploading) {
                        Text(if (avatarUploading) "Загружаем фото…" else "Изменить фотографию")
                    }
                    Spacer(Modifier.weight(1f))
                    if (profile == null && email != null) {
                        Text("Загрузка профиля…", color = PulseMuted, fontSize = 10.sp)
                    }
                }
            }
        }
        Text("НАСТРОЙКИ", modifier = Modifier.padding(start = 21.dp, top = 22.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        SettingToggle(Icons.Default.Notifications, "Уведомления", "Главный переключатель push-уведомлений для всех категорий и устройств", notificationsEnabled, onNotificationsChanged, enabled = isCloudAccount)
        if (isCloudAccount && !pushConfigured) {
            Text("Служба push-уведомлений не настроена. Параметры сохраняются, но доставка уведомлений станет доступна после настройки серверной службы Pulse.", color = Color(0xFF9A5A00), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp))
        }
        SettingToggle(Icons.Default.Shield, "Статус «в сети»", "Разрешить видеть, когда вы онлайн", showOnlineStatus, { onPrivacyChanged(it, showLastSeen) }, enabled = isCloudAccount)
        SettingToggle(Icons.Default.Person, "Время посещения", "Показывать последнее посещение", showLastSeen, { onPrivacyChanged(showOnlineStatus, it) }, enabled = isCloudAccount)
        SettingToggle(Icons.Default.Image, "Автозагрузка медиа", "Кэшировать открытые фото, видео и аудио на устройстве", saveMediaEnabled, onSaveMediaChanged)
        if (mfaSession != null && (e2eBlockedOutbox.isNotEmpty() || e2eBlockedMutations.isNotEmpty())) {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Операции, ожидающие поддержки E2E", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { refreshE2EBlockedQueue() }) { Text("Обновить") }
                    }
                    Text(
                        if (e2eStateVerified) "Pulse не отправляет эти данные открытым текстом в защищённый чат. Разрешение отправки без E2E доступно только после повторной проверки сервера."
                        else "Текущий режим защиты пока не подтверждён сервером. Отправка без E2E заблокирована до успешной проверки.",
                        color = PulseMuted, fontSize = 11.sp
                    )
                    e2eBlockedOutbox.forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (item.attachmentName.isNullOrBlank()) "Текстовое сообщение" else "Вложение: ${item.attachmentName}", color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    when {
                                        !e2eStateVerified -> "Не удалось проверить режим безопасности чата"
                                        item.chatId in e2eProtectedChatIds -> "Чат всё ещё защищён E2E"
                                        else -> "Чат сейчас без активного E2E"
                                    }, color = PulseMuted, fontSize = 10.sp
                                )
                            }
                            TextButton(onClick = { profileScope.launch { withContext(Dispatchers.IO) { profileOutbox.remove(mfaSession.userId, item.clientMessageId) }; refreshE2EBlockedQueue() } }) { Text("Удалить") }
                            if (e2eStateVerified && item.chatId !in e2eProtectedChatIds) TextButton(onClick = { pendingPlaintextRelease = "message" to item.clientMessageId }) { Text("Отправить без E2E") }
                        }
                    }
                    e2eBlockedMutations.forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Отложенное изменение: ${item.kind}", color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    when {
                                        !e2eStateVerified -> "Не удалось проверить режим безопасности чата"
                                        item.chatId in e2eProtectedChatIds -> "Чат всё ещё защищён E2E"
                                        else -> "Чат сейчас без активного E2E"
                                    }, color = PulseMuted, fontSize = 10.sp
                                )
                            }
                            TextButton(onClick = { profileScope.launch { withContext(Dispatchers.IO) { profileOutbox.removeMutation(mfaSession.userId, item.operationId) }; refreshE2EBlockedQueue() } }) { Text("Удалить") }
                            if (e2eStateVerified && item.chatId !in e2eProtectedChatIds) TextButton(onClick = { pendingPlaintextRelease = "mutation" to item.operationId }) { Text("Разрешить") }
                        }
                    }
                }
            }
        }
        if (pendingPlaintextRelease != null) {
            val selected = pendingPlaintextRelease!!
            AlertDialog(
                onDismissRequest = { pendingPlaintextRelease = null },
                title = { Text("Подтвердить отправку без E2E", color = PulseInk) },
                text = { Text("Вы разрешаете выполнить эту отложенную операцию в обычном облачном режиме без сквозного шифрования. Содержимое будет доступно серверной инфраструктуре Pulse. Продолжить?", color = PulseMuted) },
                confirmButton = {
                    TextButton(onClick = {
                        val activeSession = mfaSession
                        profileScope.launch {
                            val userId = activeSession?.userId
                            if (activeSession == null || userId.isNullOrBlank() || mfaGateway == null) {
                                Toast.makeText(profileContext, "Не удалось проверить текущий режим безопасности. Отправка не разрешена.", Toast.LENGTH_LONG).show()
                                pendingPlaintextRelease = null
                                refreshE2EBlockedQueue()
                                return@launch
                            }
                            val latest = withContext(Dispatchers.IO) { mfaGateway.loadChats(activeSession) }
                            val currentChats = latest.value
                            if (latest.error != null || currentChats == null) {
                                Toast.makeText(profileContext, "Не удалось проверить режим безопасности чата. Повторите при подключении к сети.", Toast.LENGTH_LONG).show()
                                pendingPlaintextRelease = null
                                refreshE2EBlockedQueue()
                                return@launch
                            }
                            val selectedChatId = if (selected.first == "message") {
                                withContext(Dispatchers.IO) { profileOutbox.pending(userId).firstOrNull { it.clientMessageId == selected.second }?.chatId }
                            } else {
                                withContext(Dispatchers.IO) { profileOutbox.pendingMutations(userId).firstOrNull { it.operationId == selected.second }?.chatId }
                            }
                            if (selectedChatId.isNullOrBlank() || currentChats.any { it.id == selectedChatId && it.isE2EProtected }) {
                                Toast.makeText(profileContext, "Чат защищён E2E или операция уже отсутствует. Открытая отправка запрещена.", Toast.LENGTH_LONG).show()
                                pendingPlaintextRelease = null
                                refreshE2EBlockedQueue()
                                return@launch
                            }
                            withContext(Dispatchers.IO) {
                                if (selected.first == "message") profileOutbox.releaseE2EBlock(userId, selected.second)
                                else profileOutbox.releaseMutationE2EBlock(userId, selected.second)
                            }
                            OutboxSyncWorker.enqueue(profileContext)
                            pendingPlaintextRelease = null
                            refreshE2EBlockedQueue()
                        }
                    }) { Text("Да, разрешить без E2E") }
                },
                dismissButton = { TextButton(onClick = { pendingPlaintextRelease = null }) { Text("Отмена") } },
                containerColor = Color.White
            )
        }
        if (mfaSession != null) {
            Row(Modifier.fillMaxWidth().clickable { showAppLockSettings = true }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, null, tint = PulsePrimary)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Блокировка приложения", color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(if (appLockEnabled) "PIN и системная биометрия настроены; скрытые чаты доступны после разблокировки" else "Настройте PIN, чтобы защитить Pulse и скрытые чаты", color = PulseMuted, fontSize = 10.sp)
                }
                Text(if (appLockEnabled) "Вкл." else "Настроить", color = PulsePrimary, fontSize = 11.sp)
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Полноэкранные входящие звонки", color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(if (fullScreenCallsEnabled) "Разрешение Android включено" else "Разрешите показ поверх экрана блокировки в настройках Android", color = PulseMuted, fontSize = 10.sp)
                }
                TextButton(onClick = onOpenFullScreenCallSettings) { Text(if (fullScreenCallsEnabled) "Настройки" else "Разрешить") }
            }
        }
        if (isCloudAccount) {
            Text("ПРИВАТНОСТЬ СООБЩЕНИЙ", modifier = Modifier.padding(start = 21.dp, top = 18.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Кто может написать первым?", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    listOf("everyone" to "Все пользователи", "friends" to "Только друзья", "nobody" to "Никто").forEach { (value, label) ->
                        Row(Modifier.fillMaxWidth().clickable { onMessagingPrivacyChange(messagingPrivacy.copy(whoCanMessageFirst = value)) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = messagingPrivacy.whoCanMessageFirst == value, onClick = { onMessagingPrivacyChange(messagingPrivacy.copy(whoCanMessageFirst = value)) })
                            Text(label, color = PulseInk, fontSize = 13.sp)
                        }
                    }
                    Divider(color = PulseLine)
                    SettingToggle(
                        Icons.Default.Search,
                        "Поиск по номеру телефона",
                        "Разрешить находить мой профиль по подтверждённому номеру",
                        checked = messagingPrivacy.allowPhoneDiscovery,
                        onCheckedChange = { checked ->
                            onMessagingPrivacyChange(
                                messagingPrivacy.copy(allowPhoneDiscovery = checked)
                            )
                        }
                    )
                    Text("Изменения применяются на сервере. Запрет первых сообщений проверяется до записи сообщения в базу.", color = PulseMuted, fontSize = 10.sp)
                }
            }
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Заблокированные · ${blockedUsers.size}", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = onRefreshBlockedUsers) { Text("Обновить") }
                    }
                    if (blockedUsers.isEmpty()) Text("Список пуст. Заблокировать пользователя можно в разделе «Друзья».", color = PulseMuted, fontSize = 11.sp)
                    blockedUsers.forEach { user ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(user.displayName, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(user.username?.let { "@$it" } ?: "Пользователь Pulse", color = PulseMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = { onUnblockUser(user) }) { Text("Разблокировать") }
                        }
                    }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Медиакэш", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text("Занято: ${formatBytes(mediaCacheUsageBytes)} · лимит: ${mediaCacheQuotaMb} МБ", color = PulseMuted, fontSize = 11.sp)
                Slider(value = mediaCacheQuotaMb.toFloat(), onValueChange = { onMediaCacheQuotaChange(it.toInt()) }, valueRange = 50f..2048f, steps = 39)
                TextButton(onClick = onClearMediaCache, modifier = Modifier.align(Alignment.End)) { Text("Очистить кэш") }
            }
        }
        if (isCloudAccount) {
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onOpenPlatformHub).padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Hub, contentDescription = null, tint = PulsePrimary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Платформа и связанные устройства", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("QR-привязка, боты, Mini Apps, сообщества и live location", color = PulseMuted, fontSize = 10.sp)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = PulseMuted)
                }
            }
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onOpenBusinessSuite).padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.BusinessCenter, contentDescription = null, tint = PulsePrimary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Бизнес, платежи и импорт истории", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("CRM, Bot/API, каталог, коммерция, аналитика и перенос переписок", color = PulseMuted, fontSize = 10.sp)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = PulseMuted)
                }
            }
            Text("БЕЗОПАСНОСТЬ АККАУНТА", modifier = Modifier.padding(start = 21.dp, top = 20.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ключи доступа", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Вход без пароля через экранную блокировку или менеджер паролей. Для работы требуется включить регистрацию ключей доступа на сервере Pulse и настроить домен авторизации для сборки приложения.", color = PulseMuted, fontSize = 11.sp)
                    Text("Passkey — это способ входа, а не автоматическая двухфакторная защита. MFA (например, TOTP) настраивается отдельно; для обязательной защиты сервер должен проверять уровень AAL2.", color = PulseMuted, fontSize = 10.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onRegisterPasskey, enabled = !passkeyBusy) { Text(if (passkeyBusy) "Обрабатываем…" else "Добавить ключ") }
                        TextButton(onClick = onRefreshPasskeys, enabled = !passkeyBusy) { Text("Обновить список") }
                    }
                    if (passkeys.isEmpty()) Text("Сохранённых ключей пока нет.", color = PulseMuted, fontSize = 11.sp)
                    passkeys.forEach { key ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(key.friendlyName.ifBlank { "Ключ доступа" }, color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                if (key.createdAt.isNotBlank() && key.createdAt != "null") Text("Добавлен: ${key.createdAt.take(10)}", color = PulseMuted, fontSize = 10.sp)
                                if (!key.lastUsedAt.isNullOrBlank()) Text("Использован: ${key.lastUsedAt.take(10)}", color = PulseMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = { renamePasskeyTarget = key; renamePasskeyValue = key.friendlyName }, enabled = !passkeyBusy) { Text("Имя") }
                            TextButton(onClick = { deletePasskeyTarget = key }, enabled = !passkeyBusy) { Text("Удалить") }
                        }
                    }
                }
            }
            if (mfaGateway != null && mfaSession != null) {
                TotpSecurityPanel(
                    gateway = mfaGateway,
                    session = mfaSession,
                    onSessionUpdated = onMfaSessionUpdated
                )
            }
            Text("ДОВЕРЕННЫЕ УСТРОЙСТВА", modifier = Modifier.padding(start = 21.dp, top = 18.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Криптографическое подтверждение установки", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Каждая установка Pulse подтверждает владение отдельным ключом ECDSA P-256 в Android Keystore. Он защищает регистрацию устройства и не является MLS-ключом и не шифрует переписку.", color = PulseMuted, fontSize = 10.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = onRefreshDeviceProofs, enabled = !deviceProofsBusy) {
                            Text(if (deviceProofsBusy) "Обновляем список…" else "Обновить список")
                        }
                        TextButton(onClick = onEnrollCurrentDeviceProof, enabled = !deviceProofEnrollmentBusy) {
                            Text(if (deviceProofEnrollmentBusy) "Подтверждаем…" else "Подтвердить это устройство")
                        }
                    }
                    if (deviceProofsError != null) {
                        Text("Не удалось загрузить доверенные устройства: $deviceProofsError. Проверьте миграцию 4.47.0 и Edge Function device-enrollment.", color = Color(0xFFB54747), fontSize = 10.sp)
                    } else if (deviceProofs.isEmpty() && !deviceProofsBusy) {
                        Text("Подтверждённых установок пока нет. Для регистрации примените миграцию 4.47.0 и разверните Edge Function device-enrollment.", color = PulseMuted, fontSize = 10.sp)
                    }
                    deviceProofs.forEach { device ->
                        Divider(color = PulseLine)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(device.deviceName, color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    if (device.isCurrent) Text("ЭТО УСТРОЙСТВО", color = PulsePrimary, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                }
                                Text("${device.platform.uppercase()} · ${device.appVersion} · ${device.status}", color = PulseMuted, fontSize = 10.sp)
                                Text("Отпечаток: ${device.fingerprint.take(24)}…", color = PulseMuted, fontSize = 9.sp)
                                Text("Последняя проверка: ${device.lastSeenAt.take(19).replace('T', ' ')}", color = PulseMuted, fontSize = 9.sp)
                            }
                            if (!device.isCurrent && device.status == "active") {
                                TextButton(onClick = { revokeDeviceTarget = device }) { Text("Отозвать", color = Color(0xFFB54747)) }
                            }
                        }
                    }
                }
            }
            Text("АКТИВНЫЕ СЕАНСЫ", modifier = Modifier.padding(start = 21.dp, top = 18.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Устройства, на которых открыт ваш аккаунт", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Можно завершить любой другой сеанс. Уже выданный access token может оставаться действительным до истечения срока его действия.", color = PulseMuted, fontSize = 10.sp)
                    TextButton(onClick = onRefreshAuthSessions, enabled = !authSessionsBusy) {
                        Text(if (authSessionsBusy) "Обновляем список…" else "Обновить список устройств")
                    }
                    TextButton(
                        onClick = { showRevokeOtherSessionsDialog = true },
                        enabled = !authSessionsBusy && authSessions.count { !it.isCurrent } > 0
                    ) { Text("Завершить все остальные сеансы", color = Color(0xFFB54747)) }
                    if (authSessionsError != null) {
                        Text("Не удалось получить список сеансов: $authSessionsError. Проверьте миграцию auth_session_management и соединение.", color = Color(0xFFB54747), fontSize = 11.sp)
                    } else if (authSessions.isEmpty() && !authSessionsBusy) {
                        Text("Активные сеансы не найдены либо сервер ещё не зарегистрировал ни одного устройства. Примените миграцию backend/migrations/20261226_auth_session_management.sql.", color = PulseMuted, fontSize = 11.sp)
                    }
                    authSessions.forEach { authSession ->
                        Divider(color = PulseLine)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(authSession.deviceName, color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    if (authSession.isCurrent) Text("ТЕКУЩЕЕ", color = PulsePrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    "${authSession.platform.uppercase()}${authSession.appVersion?.let { " · версия $it" }.orEmpty()}",
                                    color = PulseMuted,
                                    fontSize = 10.sp
                                )
                                Text("Последняя активность: ${authSession.lastSeenAt.take(19).replace('T', ' ')}", color = PulseMuted, fontSize = 10.sp)
                                Text("Создан: ${authSession.createdAt.take(19).replace('T', ' ')}", color = PulseMuted, fontSize = 10.sp)
                            }
                            if (!authSession.isCurrent) {
                                TextButton(onClick = { revokeSessionTarget = authSession }) { Text("Завершить") }
                            }
                        }
                    }
                }
            }
        }
        if (isCloudAccount) {
            Text("ДАННЫЕ И АККАУНТ", modifier = Modifier.padding(start = 21.dp, top = 18.dp, bottom = 8.dp), color = PulseMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onExportAccountData, enabled = !accountDataBusy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (accountDataBusy) "Обрабатываем…" else "Экспортировать мои данные")
                    }
                    Text("Зашифрованный архив данных аккаунта и бинарных медиафайлов из доступного Storage-манифеста.", color = PulseMuted, fontSize = 10.sp)
                    Divider(color = PulseLine)
                    TextButton(onClick = { backupPassword = ""; showBackupPasswordDialog = true }, enabled = !accountDataBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Создать зашифрованную резервную копию")
                    }
                    TextButton(onClick = { restorePassword = ""; showRestorePasswordDialog = true }, enabled = !accountDataBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Восстановить из резервной копии")
                    }
                    Text("Файл использует потоковое AES-256-GCM-шифрование и включает бинарные медиа. Восстановление переносит персональные настройки; переписки и связи медиа между аккаунтами пока не мигрируются.", color = PulseMuted, fontSize = 10.sp)
                    Divider(color = PulseLine)
                    TextButton(onClick = { deleteConfirmation = ""; showDeleteAccountDialog = true }, enabled = !accountDataBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Удалить аккаунт", color = Color(0xFFB3261E))
                    }
                    Text("Удаляются аккаунт и персональные данные. В общих чатах текст сообщений может сохраниться без ссылки на автора. Требуется повторный вход в последние 30 минут.", color = PulseMuted, fontSize = 10.sp)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Settings, contentDescription = null, tint = PulseMuted)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("О приложении", color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Pulse Messenger · версия ${BuildConfig.VERSION_NAME}", color = PulseMuted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.weight(1f))
        if (onSignOut != null) {
            TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Text("Выйти из аккаунта")
            }
        }
        if (onSignIn != null) {
            TextButton(onClick = onSignIn, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Text("Войти в облачный аккаунт")
            }
        }
        Text(
            if (email != null) "Профиль, чаты и сообщения синхронизируются с облачным аккаунтом Pulse." else "Демо-переписка хранится локально на этом устройстве.",
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            color = PulseMuted,
            fontSize = 11.sp
        )
    }

    if (showAppLockSettings && mfaSession != null) {
        com.pulse.messenger.security.AppLockSettingsDialog(userId = mfaSession.userId, onDismiss = { showAppLockSettings = false }) { enabled ->
            Toast.makeText(profileContext, if (enabled) "Блокировка Pulse включена." else "Блокировка Pulse отключена.", Toast.LENGTH_SHORT).show()
        }
    }
    if (showQrDialog && !profile?.username.isNullOrBlank()) {
        ProfileQrDialog(username = profile!!.username!!, onDismiss = { showQrDialog = false })
    }

    if (showBackupPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showBackupPasswordDialog = false },
            title = { Text("Защитить резервную копию") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Придумайте пароль не короче 12 символов. Без него восстановить файл будет невозможно.", color = PulseMuted, fontSize = 12.sp)
                    OutlinedTextField(value = backupPassword, onValueChange = { backupPassword = it.take(128) }, label = { Text("Пароль резервной копии") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = { showBackupPasswordDialog = false; onCreateAccountBackup(backupPassword); backupPassword = "" }, enabled = backupPassword.length >= 12 && !accountDataBusy) { Text("Продолжить") }
            },
            dismissButton = { TextButton(onClick = { showBackupPasswordDialog = false; backupPassword = "" }) { Text("Отмена") } }
        )
    }
    if (showRestorePasswordDialog) {
        AlertDialog(
            onDismissRequest = { showRestorePasswordDialog = false },
            title = { Text("Восстановить резервную копию") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Выберите файл .pulsebackup на следующем шаге и введите пароль, которым он был создан. Файл можно восстановить только в исходный аккаунт.", color = PulseMuted, fontSize = 12.sp)
                    OutlinedTextField(value = restorePassword, onValueChange = { restorePassword = it.take(128) }, label = { Text("Пароль резервной копии") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = { showRestorePasswordDialog = false; onRestoreAccountBackup(restorePassword); restorePassword = "" }, enabled = restorePassword.length >= 10 && !accountDataBusy) { Text("Выбрать файл") }
            },
            dismissButton = { TextButton(onClick = { showRestorePasswordDialog = false; restorePassword = "" }) { Text("Отмена") } }
        )
    }
    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text("Безвозвратно удалить аккаунт?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Будут удалены профиль, вход, контакты, публикации, истории, реакции и принадлежащие вам медиафайлы. В общих чатах отправленные сообщения останутся без автора, чтобы не разрушать историю других участников. Сначала сохраните резервную копию.", color = PulseMuted, fontSize = 12.sp)
                    OutlinedTextField(value = deleteConfirmation, onValueChange = { deleteConfirmation = it.take(16) }, label = { Text("Введите УДАЛИТЬ") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeleteAccountDialog = false; onDeleteAccount(); deleteConfirmation = "" }, enabled = deleteConfirmation == "УДАЛИТЬ" && !accountDataBusy) {
                    Text("Удалить навсегда", color = Color(0xFFB3261E))
                }
            },
            dismissButton = { TextButton(onClick = { showDeleteAccountDialog = false; deleteConfirmation = "" }) { Text("Отмена") } }
        )
    }

    if (showRevokeOtherSessionsDialog) {
        AlertDialog(
            onDismissRequest = { showRevokeOtherSessionsDialog = false },
            title = { Text("Завершить все остальные сеансы?") },
            text = { Text("На всех других устройствах потребуется войти заново. Текущий сеанс останется активным. Уже выданные access token могут действовать до истечения срока.") },
            confirmButton = {
                TextButton(onClick = { showRevokeOtherSessionsDialog = false; onRevokeOtherAuthSessions() }) {
                    Text("Завершить остальные", color = Color(0xFFB3261E))
                }
            },
            dismissButton = { TextButton(onClick = { showRevokeOtherSessionsDialog = false }) { Text("Отмена") } }
        )
    }

    revokeDeviceTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { revokeDeviceTarget = null },
            title = { Text("Отозвать доверие к устройству?") },
            text = { Text("${target.deviceName}: ключ установки больше не сможет подтверждать новые запросы. Auth-сеанс управляется отдельно; в будущих MLS-чатах отзыв также должен сопровождаться протокольным rekey.") },
            confirmButton = {
                TextButton(onClick = { onRevokeDeviceProof(target.id); revokeDeviceTarget = null }) {
                    Text("Отозвать устройство", color = Color(0xFFB3261E))
                }
            },
            dismissButton = { TextButton(onClick = { revokeDeviceTarget = null }) { Text("Отмена") } }
        )
    }

    revokeSessionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { revokeSessionTarget = null },
            title = { Text("Завершить сеанс на устройстве?") },
            text = { Text("${target.deviceName}: refresh-сессия будет отозвана. Выбранный access token может действовать до своего exp.") },
            confirmButton = {
                TextButton(onClick = { onRevokeAuthSession(target.sessionId); revokeSessionTarget = null }) {
                    Text("Завершить", color = Color(0xFFB3261E))
                }
            },
            dismissButton = { TextButton(onClick = { revokeSessionTarget = null }) { Text("Отмена") } }
        )
    }

    renamePasskeyTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!passkeyBusy) renamePasskeyTarget = null },
            title = { Text("Название ключа доступа") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = renamePasskeyValue,
                        onValueChange = { renamePasskeyValue = it.take(PasskeyInputPolicy.MAX_FRIENDLY_NAME_LENGTH + 1) },
                        singleLine = true,
                        label = { Text("Например, Pixel или рабочий телефон") },
                        supportingText = { Text("${renamePasskeyValue.length}/120") }
                    )
                    if (PasskeyInputPolicy.normalizeFriendlyName(renamePasskeyValue) == null) {
                        Text("Введите от 1 до 120 символов без управляющих символов.", color = Color(0xFFB54747), fontSize = 10.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onRenamePasskey(target.id, renamePasskeyValue); renamePasskeyTarget = null },
                    enabled = !passkeyBusy && PasskeyInputPolicy.normalizeFriendlyName(renamePasskeyValue) != null
                ) { Text(if (passkeyBusy) "Сохраняем…" else "Сохранить") }
            },
            dismissButton = { TextButton(onClick = { renamePasskeyTarget = null }, enabled = !passkeyBusy) { Text("Отмена") } }
        )
    }

    deletePasskeyTarget?.let { target ->
        val isLastPasskey = passkeys.size <= 1
        AlertDialog(
            onDismissRequest = { if (!passkeyBusy) deletePasskeyTarget = null },
            title = { Text(if (isLastPasskey) "Удалить последний ключ доступа?" else "Удалить ключ доступа?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${target.friendlyName}: запись ключа будет удалена из аккаунта Pulse. Запись в менеджере паролей или на устройстве может сохраниться, но больше не сможет использоваться для входа в этот аккаунт.")
                    if (isLastPasskey) {
                        Text("Это последний Passkey в аккаунте. Перед удалением убедитесь, что у вас работает другой способ входа — пароль, подтверждённая почта/телефон или настроенный OAuth.", color = Color(0xFF9A6700), fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onDeletePasskey(target.id); deletePasskeyTarget = null },
                    enabled = !passkeyBusy
                ) { Text(if (passkeyBusy) "Удаляем…" else "Удалить", color = Color(0xFFB3261E)) }
            },
            dismissButton = { TextButton(onClick = { deletePasskeyTarget = null }, enabled = !passkeyBusy) { Text("Отмена") } }
        )
    }

    if (showEditProfile) {
        AlertDialog(
            onDismissRequest = { if (!profileSaving) showEditProfile = false },
            title = { Text("Редактировать профиль") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it.take(50) },
                        label = { Text("Имя") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editUsername,
                        onValueChange = { editUsername = ProfileRules.normalizeUsername(it).filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }.take(24) },
                        label = { Text("Username") },
                        leadingIcon = { Text("@") },
                        supportingText = { Text("3–24 символа: латиница, цифры и _") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editBio,
                        onValueChange = { editBio = it.take(160) },
                        label = { Text("О себе") },
                        supportingText = { Text("${editBio.length}/160") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onProfileSave(editName, editUsername, editBio) },
                    enabled = !profileSaving && editName.isNotBlank() && editUsername.length in 3..24
                ) { Text(if (profileSaving) "Сохраняем…" else "Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showEditProfile = false }, enabled = !profileSaving) { Text("Отмена") }
            }
        )
    }
}

@Composable
internal fun SettingToggle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = PulsePrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = if (enabled) PulseInk else PulseMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = PulseMuted, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
internal fun NewChatDialog(contacts: List<ContactUi>, onDismiss: () -> Unit, onSelect: (ContactUi) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новое сообщение", color = PulseInk, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Выберите контакт, чтобы начать переписку", color = PulseMuted, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                contacts.forEach { contact ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onSelect(contact) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(contact.initials, size = 40, online = contact.online)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(contact.name, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(contact.subtitle, color = PulseMuted, fontSize = 10.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        containerColor = Color.White
    )
}

@Composable
internal fun Avatar(initials: String, size: Int, online: Boolean = false, rounding: Int = 100) {
    val avatarShape = if (rounding >= 100) CircleShape else RoundedCornerShape((size * rounding / 200f).dp)
    Box(modifier = Modifier.size(size.dp)) {
        Box(
            modifier = Modifier.fillMaxSize().clip(avatarShape).background(avatarColor(initials)),
            contentAlignment = Alignment.Center
        ) {
            Text(initials.take(2), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.8f).sp)
        }
        if (online) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(PulseGreen)
                    .border(2.dp, Color.White, CircleShape)
            )
        }
    }
}

internal fun avatarColor(seed: String): Color {
    val palette = listOf(
        Color(0xFF539BDB), Color(0xFF4FAE4E), Color(0xFFE17055),
        Color(0xFF9B59B6), Color(0xFF1ABC9C), Color(0xFFE67E22),
        Color(0xFF3498DB), Color(0xFFE74C3C),
        Color(0xFF2ECC71), Color(0xFFF39C12), Color(0xFF8E44AD), Color(0xFF16A085)
    )
    val index = (seed.hashCode().toLong().and(0x7FFFFFFF) % palette.size).toInt()
    return palette[index]
}
