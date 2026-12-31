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
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.ui.zIndex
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

internal val PulsePrimary = Color(0xFF2AABEE)
internal val PulsePrimaryDark = Color(0xFF229ED9)
internal val PulseBackground = Color(0xFFEFF2F5)
internal val PulseInk = Color(0xFF0E1621)
internal val PulseMuted = Color(0xFF707579)
internal val PulseLine = Color(0xFFD7DCE0)
internal val PulseGreen = Color(0xFF4FAE4E)
internal val PulseBubbleMine = Color(0xFFEFFDDE)
internal val PulseBubblePeer = Color(0xFFFFFFFF)
internal val PulseOnline = Color(0xFF4FAE4E)
internal val PulseDanger = Color(0xFFE53935)

class MainActivity : ComponentActivity() {
    private var notificationChatId by mutableStateOf<String?>(null)
    private var notificationCallId by mutableStateOf<String?>(null)
    private var notificationCallAction by mutableStateOf<String?>(null)
    private var pendingOAuthCallbackUri by mutableStateOf<Uri?>(null)
    private var pendingProfileUsername by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationChatId = intent.getStringExtra(EXTRA_OPEN_CHAT_ID)
        notificationCallId = intent.getStringExtra(EXTRA_CALL_ID)
        notificationCallAction = intent.getStringExtra(EXTRA_CALL_ACTION)
        pendingOAuthCallbackUri = intent.data?.takeIf { it.isPulseAuthCallback() }
        pendingProfileUsername = intent.data?.takeIf { it.scheme == "pulse" && it.host == "user" }?.lastPathSegment
        configureCallLockScreen(!notificationCallId.isNullOrBlank())
        val store = LocalMessengerStore(this)
        val sessionStore = SecureSessionStore(this)
        val oauthPkceStore = OAuthPkceStore(this)
        val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        setContent {
            PulseTheme {
                var session by remember { mutableStateOf(sessionStore.read()) }
                var passwordRecoverySession by remember { mutableStateOf<SupabaseSession?>(null) }
                var demoMode by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val activeSession = session
                var mfaCheckRevision by remember { mutableStateOf(0) }
                var mfaGateState by remember(activeSession?.userId, activeSession?.accessToken, mfaCheckRevision) {
                    mutableStateOf(MfaGateUiState(checking = activeSession != null))
                }

                LaunchedEffect(activeSession?.userId, activeSession?.accessToken, mfaCheckRevision) {
                    val current = activeSession
                    if (current == null) {
                        mfaGateState = MfaGateUiState(checking = false)
                    } else {
                        mfaGateState = MfaGateUiState(checking = true)
                        val assurance = gateway.loadMfaAssurance(current)
                        val value = assurance.value
                        mfaGateState = when {
                            value == null -> MfaGateUiState(
                                checking = false,
                                error = assurance.error ?: "Не удалось получить подтверждённое состояние MFA."
                            )
                            value.requiresSecondFactor -> MfaGateUiState(
                                checking = false,
                                required = true,
                                factors = value.verifiedFactors
                            )
                            else -> MfaGateUiState(checking = false)
                        }
                    }
                }

                LaunchedEffect(pendingOAuthCallbackUri) {
                    val callback = pendingOAuthCallbackUri ?: return@LaunchedEffect
                    pendingOAuthCallbackUri = null
                    val callbackType = callback.authCallbackParameter("type").orEmpty().lowercase()
                    val providerError = callback.authCallbackParameter("error_description")
                        ?: callback.authCallbackParameter("error")
                    if (!providerError.isNullOrBlank()) {
                        oauthPkceStore.clear()
                        Toast.makeText(this@MainActivity, providerError, Toast.LENGTH_LONG).show()
                    } else {
                        val code = callback.authCallbackParameter("code")
                        val tokenHash = callback.authCallbackParameter("token_hash")
                        val accessToken = callback.authCallbackParameter("access_token")
                        val refreshToken = callback.authCallbackParameter("refresh_token")
                        val result = when {
                            !tokenHash.isNullOrBlank() -> gateway.verifyEmailToken(
                                tokenHash,
                                callbackType.ifBlank { "signup" }
                            )
                            !accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank() ->
                                gateway.sessionFromCallbackTokens(accessToken, refreshToken)
                            !code.isNullOrBlank() -> gateway.completeOAuthCallback(code, oauthPkceStore)
                            else -> {
                                oauthPkceStore.clear()
                                com.pulse.messenger.cloud.AuthOutcome.Failed(
                                    "Ссылка не содержит ожидаемых данных входа. Проверьте шаблон письма и redirect URL в Supabase."
                                )
                            }
                        }
                        when (result) {
                            is com.pulse.messenger.cloud.AuthOutcome.SignedIn -> {
                                if (callbackType == "recovery") {
                                    passwordRecoverySession = result.session
                                } else if (SessionRefreshCoordinator.persistSession(sessionStore, result.session)) {
                                    session = result.session
                                } else {
                                    Toast.makeText(this@MainActivity, "Не удалось безопасно сохранить сессию. Проверьте блокировку устройства и повторите вход.", Toast.LENGTH_LONG).show()
                                }
                            }
                            is com.pulse.messenger.cloud.AuthOutcome.NeedsEmailConfirmation ->
                                Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                            is com.pulse.messenger.cloud.AuthOutcome.Failed ->
                                Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }

                LaunchedEffect(activeSession?.refreshToken) {
                    val initial = activeSession ?: return@LaunchedEffect
                    var retryIndex = 0
                    val retrySeconds = listOf(2L, 5L, 15L, 30L, 60L)
                    while (true) {
                        val latest = sessionStore.read() ?: break
                        if (latest.userId != initial.userId) break
                        val delayMillis = latest.expiresAtEpochSeconds * 1000L - System.currentTimeMillis() - 90_000L
                        if (delayMillis > 0L) delay(delayMillis)
                        when (val outcome = SessionRefreshCoordinator.refreshIfNeeded(gateway, sessionStore, latest)) {
                            is SessionRefreshOutcome.Active -> {
                                if (session?.refreshToken != outcome.session.refreshToken ||
                                    session?.expiresAtEpochSeconds != outcome.session.expiresAtEpochSeconds) {
                                    session = outcome.session
                                }
                                break
                            }
                            is SessionRefreshOutcome.Retryable -> {
                                // Network and rate-limit failures are not sign-outs. Keep the saved
                                // session and retry with bounded exponential backoff.
                                val seconds = retrySeconds.getOrElse(retryIndex) { 60L }
                                retryIndex = (retryIndex + 1).coerceAtMost(retrySeconds.lastIndex)
                                delay(seconds * 1000L)
                            }
                            SessionRefreshOutcome.SignedOut -> {
                                session = null
                                break
                            }
                            SessionRefreshOutcome.Superseded -> break
                        }
                    }
                }

                LaunchedEffect(activeSession?.sessionId, activeSession?.accessToken) {
                    val current = activeSession ?: return@LaunchedEffect
                    if (current.sessionId.isNullOrBlank()) return@LaunchedEffect
                    while (true) {
                        val registered = gateway.registerAuthSessionDevice(
                            current,
                            "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(120),
                            BuildConfig.VERSION_NAME
                        )
                        registered.error?.let {
                            // Older JWTs or an unapplied migration must not block messaging sign-in.
                            android.util.Log.w("PulseAuth", "Session device registration skipped: $it")
                        }
                        delay(5 * 60 * 1000L)
                    }
                }
                LaunchedEffect(activeSession?.sessionId, activeSession?.userId) {
                    val current = activeSession ?: return@LaunchedEffect
                    if (current.sessionId.isNullOrBlank()) return@LaunchedEffect
                    val proof = gateway.enrollDeviceProof(
                        this@MainActivity,
                        current,
                        "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(80),
                        BuildConfig.VERSION_NAME
                    )
                    proof.error?.let {
                        // Enrollment is a security-management feature; network/configuration failure must not block sign-in.
                        android.util.Log.w("PulseSecurity", "Device proof enrollment unavailable: $it")
                    }
                }

                when {
                    passwordRecoverySession != null -> PulsePasswordRecoveryScreen(
                        gateway = gateway,
                        session = passwordRecoverySession!!,
                        onCompleted = { result ->
                            scope.launch {
                                val updated = result.session
                                if (updated != null && SessionRefreshCoordinator.persistSession(sessionStore, updated)) {
                                    session = updated
                                    passwordRecoverySession = null
                                    Toast.makeText(this@MainActivity, "Пароль успешно изменён.", Toast.LENGTH_LONG).show()
                                } else {
                                    SessionRefreshCoordinator.clearSession(sessionStore, deleteKey = true)
                                    session = null
                                    passwordRecoverySession = null
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Пароль изменён. Для безопасности войдите в аккаунт заново.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onCancel = { passwordRecoverySession = null }
                    )
                    activeSession != null && mfaGateState.checking -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text("Проверяем второй фактор безопасности…", color = PulseMuted, fontSize = 12.sp)
                        }
                    }
                    activeSession != null && mfaGateState.error != null -> MfaGateUnavailableScreen(
                        error = mfaGateState.error.orEmpty(),
                        onRetry = { mfaCheckRevision += 1 },
                        onSignOut = {
                            scope.launch {
                                SessionRefreshCoordinator.clearSession(sessionStore, deleteKey = true)
                                session = null
                                gateway.signOut(activeSession)
                            }
                        }
                    )
                    activeSession != null && mfaGateState.required -> PulseMfaChallengeScreen(
                        gateway = gateway,
                        session = activeSession,
                        factors = mfaGateState.factors,
                        onVerified = { upgraded ->
                            scope.launch {
                                if (SessionRefreshCoordinator.persistSession(sessionStore, upgraded)) {
                                    session = upgraded
                                } else {
                                    mfaGateState = MfaGateUiState(
                                        checking = false,
                                        error = "Не удалось безопасно сохранить сессию после MFA. Войдите заново."
                                    )
                                }
                            }
                        },
                        onSignOut = {
                            scope.launch {
                                SessionRefreshCoordinator.clearSession(sessionStore, deleteKey = true)
                                session = null
                                gateway.signOut(activeSession)
                            }
                        }
                    )
                    activeSession != null -> MessengerApp(
                        store = store,
                        gateway = gateway,
                        session = activeSession,
                        initialChatId = notificationChatId,
                        initialCallId = notificationCallId,
                        initialCallAction = notificationCallAction,
                        initialProfileUsername = pendingProfileUsername,
                        onSessionUpdated = { session = it },
                        onRegisterPasskey = { api, active -> registerPasskeyWithCredentialManager(api, active) },
                        onSignOut = {
                            scope.launch {
                                // Clear under the same process mutex used by refresh. A network
                                // response arriving later must never recreate this local session.
                                SessionRefreshCoordinator.clearSession(sessionStore, deleteKey = true)
                                session = null
                                if (com.pulse.messenger.security.AppLockStore.isRecoveryRequired(this@MainActivity)) {
                                    com.pulse.messenger.security.AppLockStore.recoverAfterSignOut(this@MainActivity)
                                }
                                gateway.markOffline(activeSession)
                                if (BuildConfig.FCM_CONFIGURED) {
                                    runCatching {
                                        FirebaseMessaging.getInstance().token
                                            .addOnSuccessListener { token ->
                                                scope.launch {
                                                    gateway.removePushToken(activeSession, token)
                                                    gateway.signOut(activeSession)
                                                }
                                            }
                                            .addOnFailureListener { scope.launch { gateway.signOut(activeSession) } }
                                    }.onFailure { gateway.signOut(activeSession) }
                                } else {
                                    gateway.signOut(activeSession)
                                }
                            }
                        }
                    )
                    demoMode -> MessengerApp(store = store, onSignIn = { demoMode = false })
                    else -> PulseAuthScreen(
                        gateway = gateway,
                        onAuthenticated = { authenticated ->
                            scope.launch {
                                if (SessionRefreshCoordinator.persistSession(sessionStore, authenticated)) session = authenticated
                                else Toast.makeText(this@MainActivity, "Не удалось безопасно сохранить сессию. Повторите вход.", Toast.LENGTH_LONG).show()
                            }
                        },
                        onDemoMode = { demoMode = true },
                        recoveryRedirectUri = "com.pulse.messenger://auth/callback",
                        onLaunchOAuth = { provider ->
                            val result = gateway.beginOAuth(provider, "com.pulse.messenger://auth/callback", oauthPkceStore)
                            val url = result.value
                            if (url.isNullOrBlank()) {
                                oauthPkceStore.clear()
                                Toast.makeText(this@MainActivity, result.error ?: "Не удалось начать вход.", Toast.LENGTH_LONG).show()
                            } else runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                .onFailure {
                                    oauthPkceStore.clear()
                                    Toast.makeText(this@MainActivity, "Не удалось открыть браузер для входа.", Toast.LENGTH_LONG).show()
                                }
                        },
                        onPasskeySignIn = {
                            try {
                                when (val result = signInWithPasskeyCredentialManager(gateway)) {
                                    is com.pulse.messenger.cloud.AuthOutcome.SignedIn -> {
                                        if (SessionRefreshCoordinator.persistSession(sessionStore, result.session)) session = result.session
                                        else Toast.makeText(this@MainActivity, "Не удалось сохранить сессию.", Toast.LENGTH_LONG).show()
                                    }
                                    is com.pulse.messenger.cloud.AuthOutcome.NeedsEmailConfirmation ->
                                        Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                                    is com.pulse.messenger.cloud.AuthOutcome.Failed ->
                                        Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                                }
                            } catch (error: Exception) {
                                Toast.makeText(this@MainActivity, error.message ?: "Вход с ключом доступа не выполнен.", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationChatId = intent.getStringExtra(EXTRA_OPEN_CHAT_ID)
        notificationCallId = intent.getStringExtra(EXTRA_CALL_ID)
        notificationCallAction = intent.getStringExtra(EXTRA_CALL_ACTION)
        pendingOAuthCallbackUri = intent.data?.takeIf { it.isPulseAuthCallback() }
        pendingProfileUsername = intent.data?.takeIf { it.scheme == "pulse" && it.host == "user" }?.lastPathSegment
        configureCallLockScreen(!notificationCallId.isNullOrBlank())
    }

    private suspend fun registerPasskeyWithCredentialManager(
        gateway: SupabaseGateway,
        session: SupabaseSession
    ): com.pulse.messenger.cloud.GatewayResult<PasskeyUi> {
        val challenge = gateway.passkeyRegistrationOptions(session)
        val data = challenge.value ?: return com.pulse.messenger.cloud.GatewayResult(error = challenge.error ?: "Не удалось получить параметры регистрации.")
        val request = CreatePublicKeyCredentialRequest(
            data.options.toString(), null, false, null, false, false
        )
        val credential = CredentialManager.create(this).createCredential(this, request) as? CreatePublicKeyCredentialResponse
            ?: return com.pulse.messenger.cloud.GatewayResult(error = "Провайдер Android не вернул созданный passkey.")
        return gateway.verifyPasskeyRegistration(session, data.challengeId, credential.registrationResponseJson)
    }

    private suspend fun signInWithPasskeyCredentialManager(
        gateway: SupabaseGateway
    ): com.pulse.messenger.cloud.AuthOutcome {
        val challenge = gateway.passkeyAuthenticationOptions()
        val data = challenge.value ?: return com.pulse.messenger.cloud.AuthOutcome.Failed(challenge.error ?: "Не удалось получить параметры входа.")
        val option = GetPublicKeyCredentialOption(data.options.toString(), null, emptySet())
        val request = GetCredentialRequest(listOf(option))
        val credential = CredentialManager.create(this).getCredential(this, request).credential as? PublicKeyCredential
            ?: return com.pulse.messenger.cloud.AuthOutcome.Failed("Провайдер Android не вернул passkey assertion.")
        return gateway.verifyPasskeyAuthentication(data.challengeId, credential.authenticationResponseJson)
    }

    @Suppress("DEPRECATION")
    private fun configureCallLockScreen(enabled: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(enabled)
            setTurnScreenOn(enabled)
        } else {
            val flags = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (enabled) window.addFlags(flags) else window.clearFlags(flags)
        }
    }

    companion object {
        const val EXTRA_OPEN_CHAT_ID = "com.pulse.messenger.OPEN_CHAT_ID"
        const val EXTRA_CALL_ID = "com.pulse.messenger.CALL_ID"
        const val EXTRA_CALL_ACTION = "com.pulse.messenger.CALL_ACTION"
    }
}


internal fun messageDayLabel(createdAt: String?): String {
    if (createdAt.isNullOrBlank()) return "Дата не указана"
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )
    val date = patterns.firstNotNullOfOrNull { pattern ->
        runCatching {
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
                isLenient = false
            }.parse(createdAt)
        }.getOrNull()
    } ?: return "Дата не указана"

    val today = java.util.Calendar.getInstance()
    val messageDay = java.util.Calendar.getInstance().apply { time = date }
    fun sameDay(a: java.util.Calendar, b: java.util.Calendar): Boolean =
        a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
            a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)

    if (sameDay(today, messageDay)) return "Сегодня"
    val yesterday = (today.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.DAY_OF_YEAR, -1)
    }
    if (sameDay(yesterday, messageDay)) return "Вчера"
    return java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale("ru")).format(date)
}

@Composable
private fun PulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = PulsePrimary,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD6F0FC),
            onPrimaryContainer = Color(0xFF0A3A4A),
            secondary = PulseGreen,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFE8F5E9),
            onSecondaryContainer = Color(0xFF1B5E20),
            tertiary = Color(0xFF7B68EE),
            background = PulseBackground,
            onBackground = PulseInk,
            surface = Color.White,
            onSurface = PulseInk,
            surfaceVariant = Color(0xFFF0F2F5),
            onSurfaceVariant = PulseMuted,
            outline = PulseLine,
            outlineVariant = Color(0xFFE8EBEE),
            error = PulseDanger,
            onError = Color.White
        ),
        content = content
    )
}

@Composable
private fun MessengerApp(
    store: LocalMessengerStore,
    gateway: SupabaseGateway? = null,
    session: SupabaseSession? = null,
    initialChatId: String? = null,
    initialCallId: String? = null,
    initialCallAction: String? = null,
    initialProfileUsername: String? = null,
    onSignOut: (() -> Unit)? = null,
    onSignIn: (() -> Unit)? = null,
    onSessionUpdated: (SupabaseSession) -> Unit = {},
    onRegisterPasskey: (suspend (SupabaseGateway, SupabaseSession) -> GatewayResult<PasskeyUi>)? = null
) {
    val context = LocalContext.current
    val sessionStore = remember(context) { SecureSessionStore(context) }
    val conversationCache = remember(context) { com.pulse.messenger.data.EncryptedConversationCache(context.applicationContext) }
    val chatsState = remember(session?.userId) {
        mutableStateOf(if (session == null) store.loadChats() else conversationCache.loadInbox(session.userId))
    }
    var chats by chatsState
    var callHistory by remember(session?.userId) { mutableStateOf<List<CallHistoryItem>>(emptyList()) }
    val selectedChatIdState = remember { mutableStateOf(initialChatId) }
    var selectedChatId by selectedChatIdState
    var pendingGlobalSearchMessageId by remember { mutableStateOf<String?>(null) }
    var currentTab by remember { mutableStateOf(MainTab.CHATS) }
    var showGlobalSearch by remember { mutableStateOf(false) }
    var showGroupManagement by remember { mutableStateOf(false) }
    var showGroupActivities by remember { mutableStateOf(false) }
    var showGroupTopics by remember { mutableStateOf(false) }
    var showNewChat by remember { mutableStateOf(false) }
    var showPlatformHub by remember { mutableStateOf(false) }
    var showBusinessSuite by remember { mutableStateOf(false) }
    var showPulseSettings by remember { mutableStateOf(false) }
    var pulseSettings by remember(context) { mutableStateOf(PulseSettingsStore.load(context)) }
    LaunchedEffect(initialProfileUsername) {
        if (!initialProfileUsername.isNullOrBlank()) showNewChat = true
    }
    val cloudChatIdsState = remember { mutableStateOf<Set<String>>(emptySet()) }
    var cloudChatIds by cloudChatIdsState
    val loadingOlderChatIdState = remember { mutableStateOf<String?>(null) }
    var loadingOlderChatId by loadingOlderChatIdState
    val hasOlderMessagesState = remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var hasOlderMessages by hasOlderMessagesState
    var appLocked by remember(session?.userId) {
        val userId = session?.userId
        mutableStateOf(userId != null && com.pulse.messenger.security.AppLockStore.isEnabled(context, userId))
    }
    var hiddenChatsUnlocked by remember(session?.userId) { mutableStateOf(false) }
    var unlockedHiddenChatIds by remember(session?.userId) { mutableStateOf<Set<String>>(emptySet()) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, session?.userId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val userId = session?.userId
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && userId != null) {
                // Hidden chats always relock on background, even when the optional global
                // app lock has been disabled. A per-chat PIN must not remain bypassed.
                unlockedHiddenChatIds = emptySet()
                hiddenChatsUnlocked = false
                if (com.pulse.messenger.security.AppLockStore.isEnabled(context, userId)) {
                    appLocked = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            context.cacheDir.listFiles()?.filter { file ->
                file.isFile && (file.name.startsWith("pulse-view-once-") ||
                    file.name.startsWith("pulse-restore-") || file.name.startsWith("pulse-backup-snapshot-") ||
                    (file.name.startsWith("pulse-") && file.name.endsWith(".zip")))
            }?.forEach { runCatching { it.delete() } }
        }
    }
    // Seed cloud chat ids from the encrypted inbox before networking starts, so cached
    // conversations remain writable/offline-capable immediately after process restart.
    LaunchedEffect(session?.userId) {
        val userId = session?.userId
        if (userId.isNullOrBlank()) cloudChatIds = emptySet()
        else {
            val cached = withContext(Dispatchers.IO) { conversationCache.loadInbox(userId) }
            cloudChatIds = cached.map { it.id }.toSet()
        }
    }
    val scope = rememberCoroutineScope()
    var accountDataBusy by remember(session?.userId) { mutableStateOf(false) }
    var pendingBackupPassword by remember { mutableStateOf<String?>(null) }
    var pendingRestorePassword by remember { mutableStateOf<String?>(null) }

    val exportAccountFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) scope.launch {
            val active = session
            val api = gateway
            if (active == null || api == null) {
                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
            } else {
                accountDataBusy = true
                try {
                    val exported = api.exportAccountData(active)
                    val payload = exported.value
                    if (payload == null) throw IllegalStateException(exported.error ?: "Не удалось подготовить экспорт.")
                    val bytes = payload.toString(2).toByteArray(Charsets.UTF_8)
                    require(bytes.size <= 50 * 1024 * 1024) { "Экспорт превышает лимит 50 МБ. Обратитесь к администратору для выгрузки больших архивов." }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                            ?: throw IllegalStateException("Не удалось открыть выбранный файл.")
                    }
                    Toast.makeText(context, "Экспорт данных сохранён.", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Ошибка экспорта данных.", Toast.LENGTH_LONG).show()
                } finally { accountDataBusy = false }
            }
        }
    }

    val createBackupFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingBackupPassword
        pendingBackupPassword = null
        if (uri != null && password != null) scope.launch {
            val active = session
            val api = gateway
            if (active == null || api == null) {
                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
            } else {
                accountDataBusy = true
                try {
                    val exported = api.exportAccountData(active)
                    val payload = exported.value ?: throw IllegalStateException(exported.error ?: "Не удалось подготовить резервную копию.")
                    val archive = AccountBackupArchive.build(payload, context.cacheDir) { bucket, path, sink, limit ->
                        val copied = api.copyStorageObjectTo(active, bucket, path, sink, limit)
                        copied.value ?: throw IllegalStateException(copied.error ?: "Не удалось включить медиафайл $path в резервную копию.")
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openOutputStream(uri, "wt")?.use { target ->
                                archive.file.inputStream().buffered().use { source ->
                                    ChunkedBackupCrypto.encrypt(source, target, password)
                                }
                            } ?: throw IllegalStateException("Не удалось открыть выбранный файл.")
                        }
                    } finally {
                        archive.file.delete()
                    }
                    Toast.makeText(context, "Зашифрованная копия создана: ${archive.mediaCount} медиафайлов, ${archive.mediaBytes / 1024 / 1024} МБ.", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Не удалось создать резервную копию.", Toast.LENGTH_LONG).show()
                } finally { accountDataBusy = false }
            }
        }
    }

    val restoreBackupFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val password = pendingRestorePassword
        pendingRestorePassword = null
        if (uri != null && password != null) scope.launch {
            val active = session
            val api = gateway
            if (active == null || api == null) {
                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
            } else {
                accountDataBusy = true
                try {
                    val backupFile = File(context.cacheDir, "pulse-restore-${System.nanoTime()}.zip")
                    try {
                        val legacyBackup = withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)?.buffered()?.use { source ->
                                source.mark(32)
                                val marker = ByteArray("PULSEBACKUP2".length)
                                var read = 0
                                while (read < marker.size) {
                                    val count = source.read(marker, read, marker.size - read)
                                    if (count < 0) break
                                    read += count
                                }
                                source.reset()
                                if (read == marker.size && marker.contentEquals("PULSEBACKUP2".toByteArray(Charsets.US_ASCII))) {
                                    backupFile.outputStream().buffered().use { target ->
                                        ChunkedBackupCrypto.decrypt(source, target, password)
                                    }
                                    null
                                } else {
                                    val output = java.io.ByteArrayOutputStream()
                                    val buffer = ByteArray(8192)
                                    var total = 0
                                    while (true) {
                                        val count = source.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        require(total <= 50 * 1024 * 1024) { "Старая резервная копия превышает лимит 50 МБ." }
                                        output.write(buffer, 0, count)
                                    }
                                    val plain = AccountBackupCrypto.decrypt(output.toByteArray(), password)
                                    JSONObject(String(plain, Charsets.UTF_8))
                                }
                            } ?: throw IllegalStateException("Не удалось прочитать выбранный файл.")
                        }
                        val archivePreview = if (legacyBackup == null) {
                            withContext(Dispatchers.IO) { AccountBackupArchive.inspect(backupFile) }
                        } else null
                        val backup = legacyBackup ?: requireNotNull(archivePreview).accountSnapshot
                        val restored = if (archivePreview != null) {
                            val restoreId = java.util.UUID.randomUUID().toString()
                            val snapshotFile = File.createTempFile("pulse-backup-snapshot-", ".json", context.cacheDir)
                            var stagingUploadAttempted = false
                            var restoreRequestStarted = false
                            try {
                                snapshotFile.writeText(backup.toString(), Charsets.UTF_8)
                                val snapshotPath = "${active.userId}/$restoreId/snapshot.json"
                                stagingUploadAttempted = true
                                val snapshotUpload = api.uploadBackupStagingObject(active, snapshotPath, snapshotFile, "application/json")
                                if (snapshotUpload.error != null) throw IllegalStateException(snapshotUpload.error)
                                val staged = AccountBackupArchive.stageMedia(
                                    backupFile, active.userId, restoreId, context.cacheDir
                                ) { stagingPath, mediaFile, mime ->
                                    val uploaded = api.uploadBackupStagingObject(active, stagingPath, mediaFile, mime)
                                    if (uploaded.error != null) throw IllegalStateException(uploaded.error)
                                }
                                // Once the server restore RPC starts, preserve the staging folder:
                                // the Edge Function may have partially committed and needs it for retry cleanup.
                                restoreRequestStarted = true
                                var restoreResult = api.restoreFullAccountArchive(active, restoreId, snapshotPath, staged.rows)
                                // The Edge Function marks explicit failures as retryable in its job ledger.
                                // Replay once with the same id so the server can clean partial rows safely.
                                if (restoreResult.value == null && restoreResult.statusCode in 500..599) {
                                    delay(1_200L)
                                    restoreResult = api.restoreFullAccountArchive(active, restoreId, snapshotPath, staged.rows)
                                }
                                restoreResult.also { result ->
                                    if (result.value == null) throw IllegalStateException(result.error ?: "Полное восстановление архива не выполнено.")
                                }
                            } finally {
                                snapshotFile.delete()
                                if (stagingUploadAttempted && !restoreRequestStarted) {
                                    // Best-effort cleanup for failed snapshot/media upload before restore starts.
                                    runCatching { api.abortFullAccountRestoreStaging(active, restoreId) }
                                }
                            }
                        } else api.restoreAccountData(active, backup)
                        val result = restored.value
                        if (result == null) throw IllegalStateException(restored.error ?: "Восстановление не выполнено.")
                        val mediaNote = if (archivePreview != null) " Импортированные чаты созданы как отдельные архивы только для чтения; исходный аккаунт и исходные ID не перезаписывались." else ""
                        Toast.makeText(context, result.optString("note", "Восстановление завершено.") + mediaNote, Toast.LENGTH_LONG).show()
                    } finally {
                        backupFile.delete()
                    }
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Не удалось восстановить резервную копию.", Toast.LENGTH_LONG).show()
                } finally { accountDataBusy = false }
            }
        }
    }

    val outbox = remember(session?.userId) { PendingMessageOutbox(context) }
    val mediaCache = remember(context) { MediaCacheManager(context) }
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            context.cacheDir.listFiles()?.filter { it.name.startsWith("pulse-view-once-") }?.forEach { it.delete() }
            mediaCache.cleanupPlaintextTemps()
        }
    }
    var autoSaveMedia by remember { mutableStateOf(mediaCache.autoDownloadEnabled) }
    val masterNotificationsEnabledState = remember(session?.userId) {
        mutableStateOf(com.pulse.messenger.push.NotificationSettingsCache.isMasterEnabled(context, session?.userId))
    }
    var masterNotificationsEnabled by masterNotificationsEnabledState
    val mediaCacheUsageState = remember { mutableStateOf(mediaCache.usageBytes()) }
    var mediaCacheUsage by mediaCacheUsageState
    var mediaCacheQuotaMb by remember { mutableStateOf((mediaCache.quotaBytes / (1024L * 1024L)).toInt()) }
    val ocrBusyState = remember { mutableStateOf(false) }
    var ocrBusy by ocrBusyState
    val ocrResultState = remember { mutableStateOf<String?>(null) }
    var ocrResult by ocrResultState
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val callController = remember(gateway, session, scope) {
        if (gateway != null && session != null) CallController(context, gateway, session, scope) else null
    }
    var pendingOutgoingCall by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    val groupCallCredentialsState = remember { mutableStateOf<GroupRoomToken?>(null) }
    var groupCallCredentials by groupCallCredentialsState
    val groupCallTitleState = remember { mutableStateOf("Групповой звонок") }
    var groupCallTitle by groupCallTitleState
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val pending = pendingOutgoingCall
        pendingOutgoingCall = null
        if (pending != null) {
            val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val cameraGranted = !pending.third || grants[Manifest.permission.CAMERA] == true ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (audioGranted && cameraGranted) {
                callController?.startOutgoing(pending.first, pending.second, pending.third)
            } else {
                Toast.makeText(context, "Для звонка нужны разрешения на микрофон${if (pending.third) " и камеру" else ""}.", Toast.LENGTH_LONG).show()
            }
        }
    }

    var pendingIncomingCallAccept by remember { mutableStateOf(false) }
    val incomingCallPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val current = callController?.activeCall
        val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cameraGranted = current?.isVideo != true || grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (pendingIncomingCallAccept && audioGranted && cameraGranted) callController?.acceptIncoming()
        else if (pendingIncomingCallAccept) callController?.declineIncoming()
        pendingIncomingCallAccept = false
    }
    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            val started = callController?.startScreenShare(data) == true
            if (!started) Toast.makeText(context, "Не удалось начать демонстрацию экрана.", Toast.LENGTH_LONG).show()
        }
    }

    fun requestOutgoingCall(peerUserId: String, peerName: String, video: Boolean) {
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (video && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.CAMERA)
            }
        }
        if (needed.isEmpty()) callController?.startOutgoing(peerUserId, peerName, video)
        else {
            pendingOutgoingCall = Triple(peerUserId, peerName, video)
            callPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    LaunchedEffect(callController, initialCallId) { callController?.startListening(initialCallId) }

    var handledCallActionKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialCallId, callController?.activeCall?.id) {
        if (!initialCallId.isNullOrBlank() && callController?.activeCall?.id == initialCallId) {
            val manager = context.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.cancel(initialCallId.hashCode())
        }
    }
    LaunchedEffect(initialCallId, initialCallAction, callController?.activeCall?.id) {
        val call = callController?.activeCall
        val actionKey = "${initialCallId.orEmpty()}:${initialCallAction.orEmpty()}"
        if (initialCallAction in setOf("accept", "decline") &&
            !initialCallId.isNullOrBlank() && call != null && call.id == initialCallId && call.incoming &&
            handledCallActionKey != actionKey
        ) {
            handledCallActionKey = actionKey
            if (initialCallAction == "decline") {
                callController?.declineIncoming()
            } else {
                val required = buildList {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
                    if (call.isVideo && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
                }
                if (required.isEmpty()) callController?.acceptIncoming()
                else {
                    pendingIncomingCallAccept = true
                    incomingCallPermissionLauncher.launch(required.toTypedArray())
                }
            }
        }
    }
    LaunchedEffect(currentTab, session?.userId) {
        if (currentTab == MainTab.CALLS && gateway != null && session != null) {
            callHistory = gateway.loadCallHistory(session).value.orEmpty()
        }
    }
    DisposableEffect(callController) {
        onDispose { callController?.dispose() }
    }
    val showAttachmentDialogState = remember { mutableStateOf(false) }
    var showAttachmentDialog by showAttachmentDialogState
    val attachmentViewOnceState = remember { mutableStateOf(false) }
    var attachmentViewOnce by attachmentViewOnceState
    val viewOnceTempFileState = remember { mutableStateOf<File?>(null) }
    var viewOnceTempFile by viewOnceTempFileState
    val viewOnceViewerActiveState = remember { mutableStateOf(false) }
    var viewOnceViewerActive by viewOnceViewerActiveState
    val viewOnceContentPresentedState = remember { mutableStateOf(false) }
    var viewOnceContentPresented by viewOnceContentPresentedState
    val pendingViewOnceCompletionState = remember { mutableStateOf<PendingViewOnceCompletion?>(null) }
    var pendingViewOnceCompletion by pendingViewOnceCompletionState
    var viewOnceCompletionJob by remember { mutableStateOf<Job?>(null) }
    val attachmentUploadBusyState = remember { mutableStateOf(false) }
    var attachmentUploadBusy by attachmentUploadBusyState
    val isRecordingVoiceState = remember { mutableStateOf(false) }
    var isRecordingVoice by isRecordingVoiceState
    val voiceRecorderState = remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceRecorder by voiceRecorderState
    val voiceOutputFileState = remember { mutableStateOf<File?>(null) }
    var voiceOutputFile by voiceOutputFileState
    val mediaViewerState = remember { mutableStateOf<MediaViewerContent?>(null) }
    var mediaViewer by mediaViewerState
    val mediaViewerTempFileState = remember { mutableStateOf<File?>(null) }
    var mediaViewerTempFile by mediaViewerTempFileState
    val finishViewOnceViewer: () -> Unit = {
        if (viewOnceViewerActive) {
            // If content never decoded/rendered, release the exact claim so an interrupted
            // preview does not consume the recipient's only opening. Once shown, keep the
            // completion retry job alive even if the viewer is dismissed.
            val pending = pendingViewOnceCompletion
            if (!viewOnceContentPresented && pending != null) {
                pendingViewOnceCompletion = null
                scope.launch { runCatching { pending.gateway.releaseViewOnceClaim(pending.session, pending.messageId, pending.leaseToken) } }
            }
            viewOnceViewerActive = false
            viewOnceContentPresented = false
            viewOnceTempFile?.let { runCatching { it.delete() } }
            viewOnceTempFile = null
        }
    }
    val markViewOnceContentPresented: () -> Unit = {
        if (!viewOnceContentPresented) {
            viewOnceContentPresented = true
            val pending = pendingViewOnceCompletion
            if (pending != null && viewOnceCompletionJob?.isActive != true) {
                viewOnceCompletionJob = scope.launch {
                    var lastError = "Не удалось подтвердить просмотр на сервере."
                    val retryDelays = listOf(0L, 1_500L, 4_000L, 10_000L)
                    for (waitMillis in retryDelays) {
                        if (waitMillis > 0) delay(waitMillis)
                        val completed = runCatching {
                            pending.gateway.completeViewOnceMessage(pending.session, pending.messageId, pending.leaseToken)
                        }.getOrNull()
                        if (completed?.error == null && completed?.value != null) {
                            if (pendingViewOnceCompletion == pending) pendingViewOnceCompletion = null
                            return@launch
                        }
                        lastError = completed?.error ?: "Нет подтверждения от сервера."
                    }
                    Toast.makeText(context, "Медиа уже показано, но сервер не подтвердил завершение просмотра: $lastError", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, viewOnceViewerActive) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && viewOnceViewerActive) {
                mediaViewer = null
                finishViewOnceViewer()
                (context as? Activity)?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val peerTypingState = remember(selectedChatId) { mutableStateOf(false) }
    var peerTyping by peerTypingState
    val activeChatSocketState = remember { mutableStateOf<WebSocket?>(null) }
    var activeChatSocket by activeChatSocketState
    val typingStopJobState = remember { mutableStateOf<Job?>(null) }
    var typingStopJob by typingStopJobState
    val forwardMessageState = remember { mutableStateOf<MessageUi?>(null) }
    var forwardMessage by forwardMessageState
    val showOnlineStatusState = remember(session?.userId) { mutableStateOf(true) }
    var showOnlineStatus by showOnlineStatusState
    val showLastSeenState = remember(session?.userId) { mutableStateOf(true) }
    var showLastSeen by showLastSeenState
    val privacyLoadedState = remember(session?.userId) { mutableStateOf(session == null) }
    var privacyLoaded by privacyLoadedState
    val ownProfileState = remember(session?.userId) { mutableStateOf<CloudUserProfile?>(null) }
    var ownProfile by ownProfileState
    val messagingPrivacyState = remember(session?.userId) { mutableStateOf(MessagingPrivacyUi()) }
    var messagingPrivacy by messagingPrivacyState
    val blockedUsersState = remember(session?.userId) { mutableStateOf<List<BlockedUserUi>>(emptyList()) }
    var blockedUsers by blockedUsersState
    val phoneMatchesState = remember(session?.userId) { mutableStateOf<List<FriendUi>>(emptyList()) }
    var phoneMatches by phoneMatchesState
    var phoneMatchesLoading by remember { mutableStateOf(false) }
    val passkeysState = remember(session?.userId) { mutableStateOf<List<PasskeyUi>>(emptyList()) }
    var passkeys by passkeysState
    var passkeyBusy by remember { mutableStateOf(false) }
    var passkeyRefreshRevision by remember { mutableStateOf(0) }
    val authSessionsState = remember(session?.userId) { mutableStateOf<List<AuthSessionUi>>(emptyList()) }
    var authSessions by authSessionsState
    val authSessionsErrorState = remember { mutableStateOf<String?>(null) }
    var authSessionsError by authSessionsErrorState
    val authSessionsBusyState = remember { mutableStateOf(false) }
    var authSessionsBusy by authSessionsBusyState
    var authSessionsRefreshRevision by remember { mutableStateOf(0) }
    val deviceProofsState = remember(session?.userId) { mutableStateOf<List<DeviceProofUi>>(emptyList()) }
    var deviceProofs by deviceProofsState
    val deviceProofsErrorState = remember { mutableStateOf<String?>(null) }
    var deviceProofsError by deviceProofsErrorState
    val deviceProofsBusyState = remember { mutableStateOf(false) }
    var deviceProofsBusy by deviceProofsBusyState
    var deviceProofEnrollmentBusy by remember { mutableStateOf(false) }
    var deviceProofsRefreshRevision by remember { mutableStateOf(0) }
    var profileSaving by remember { mutableStateOf(false) }
    var profileSaveRevision by remember { mutableStateOf(0) }
    var avatarUploading by remember { mutableStateOf(false) }
    var syncPhoneBookAfterPermission by remember { mutableStateOf(false) }
    val contactPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) syncPhoneBookAfterPermission = true
        else Toast.makeText(context, "Доступ к контактам не предоставлен.", Toast.LENGTH_SHORT).show()
    }

    fun syncPhoneBookContacts() {
        val active = session
        val api = gateway
        if (active == null || api == null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            contactPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
            return
        }
        scope.launch {
            phoneMatchesLoading = true
            try {
                val numbers = withContext(Dispatchers.IO) {
                    val found = linkedSetOf<String>()
                    context.contentResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                        null, null, null
                    )?.use { cursor ->
                        val column = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                        if (column >= 0) while (cursor.moveToNext() && found.size < 100) {
                            val raw = cursor.getString(column).orEmpty()
                            val normalized = PhoneNumberUtils.normalizeNumber(raw)
                            if (normalized.filter(Char::isDigit).length in 8..15) found += normalized
                        }
                    }
                    found.toList()
                }
                if (numbers.isEmpty()) {
                    phoneMatches = emptyList()
                    Toast.makeText(context, "В адресной книге не найдено подходящих номеров.", Toast.LENGTH_LONG).show()
                } else {
                    val result = api.findUsersByPhone(active, numbers)
                    phoneMatches = result.value.orEmpty()
                    result.error?.let { Toast.makeText(context, "Поиск контактов: $it", Toast.LENGTH_LONG).show() }
                    if (result.error == null) Toast.makeText(context, "Найдено пользователей Pulse: ${phoneMatches.size}", Toast.LENGTH_SHORT).show()
                }
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "Не удалось прочитать адресную книгу.", Toast.LENGTH_LONG).show()
            } finally { phoneMatchesLoading = false }
        }
    }

    LaunchedEffect(syncPhoneBookAfterPermission) {
        if (syncPhoneBookAfterPermission) {
            syncPhoneBookAfterPermission = false
            syncPhoneBookContacts()
        }
    }

    LaunchedEffect(initialChatId) {
        if (!initialChatId.isNullOrBlank()) selectedChatId = initialChatId
    }

    MessengerCloudAccountEffects(
        context = context,
        session = session,
        gateway = gateway,
        currentTab = currentTab,
        scope = scope,
        masterNotificationsEnabledState = masterNotificationsEnabledState,
        showOnlineStatusState = showOnlineStatusState,
        showLastSeenState = showLastSeenState,
        privacyLoadedState = privacyLoadedState,
        ownProfileState = ownProfileState,
        messagingPrivacyState = messagingPrivacyState,
        blockedUsersState = blockedUsersState,
        phoneMatchesState = phoneMatchesState,
        passkeysState = passkeysState,
        passkeyRefreshRevision = passkeyRefreshRevision,
        authSessionsState = authSessionsState,
        authSessionsErrorState = authSessionsErrorState,
        authSessionsBusyState = authSessionsBusyState,
        authSessionsRefreshRevision = authSessionsRefreshRevision,
        deviceProofsState = deviceProofsState,
        deviceProofsErrorState = deviceProofsErrorState,
        deviceProofsBusyState = deviceProofsBusyState,
        deviceProofsRefreshRevision = deviceProofsRefreshRevision,
        activeChatSocketState = activeChatSocketState,
        ghostDoNotPublishOnline = pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendOnline,
        onSignOut = onSignOut
    )

    val mediaActions = remember(context, gateway, session, cloudChatIds, scope, outbox) {
        MessengerMediaActions(
            context = context,
            gateway = gateway,
            session = session,
            cloudChatIds = cloudChatIds,
            scope = scope,
            outbox = outbox,
            chatsState = chatsState,
            selectedChatIdState = selectedChatIdState,
            attachmentUploadBusyState = attachmentUploadBusyState,
            attachmentViewOnceState = attachmentViewOnceState,
            isRecordingVoiceState = isRecordingVoiceState,
            voiceRecorderState = voiceRecorderState,
            voiceOutputFileState = voiceOutputFileState
        )
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val chatId = selectedChatId
        if (uri != null && chatId != null) mediaActions.uploadSelectedUri(uri, chatId)
    }

    val scannerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdfUri = scan?.pdf?.uri
            val chatId = selectedChatId
            if (pdfUri != null && chatId != null) {
                mediaActions.uploadSelectedUri(pdfUri, chatId)
            } else {
                Toast.makeText(context, "Сканер не вернул PDF. Попробуйте ещё раз.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun startDocumentScanner() {
        // LocalContext can be wrapped by Compose/theme contexts; unwrap before
        // asking ML Kit for an Activity-backed IntentSender.
        var baseContext: android.content.Context? = context
        while (baseContext is ContextWrapper) baseContext = baseContext.baseContext
        val activity = baseContext as? Activity
        if (activity == null) {
            Toast.makeText(context, "Не удалось открыть сканер в этом окне.", Toast.LENGTH_LONG).show()
            return
        }
        val options = com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(options)
            .getStartScanIntent(activity)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                Toast.makeText(context, "Не удалось запустить сканер: ${error.message}", Toast.LENGTH_LONG).show()
            }
    }

    val albumPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val chatId = selectedChatId
        if (uris.isNotEmpty() && chatId != null) mediaActions.uploadAlbumUris(uris, chatId)
    }

    val ocrPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            ocrBusy = true
            try {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val extracted = MediaPreparation.extractText(context, uri, mime)
                ocrResult = extracted.ifBlank { "Текст на документе не обнаружен." }
            } catch (error: Exception) {
                Toast.makeText(context, "Не удалось распознать документ: ${error.message}", Toast.LENGTH_LONG).show()
            } finally { ocrBusy = false }
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val active = session
        val api = gateway
        if (uri != null && active != null && api != null) {
            scope.launch {
                avatarUploading = true
                try {
                    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val fileName = runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                    }.getOrNull() ?: "avatar"
                    val declaredSize = withContext(Dispatchers.IO) {
                        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                    } ?: -1L
                    if (declaredSize > 5L * 1024L * 1024L) throw IllegalArgumentException("Аватар должен быть не больше 5 МБ.")
                    val bytes = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    } ?: throw IllegalStateException("Не удалось прочитать изображение.")
                    val result = api.uploadProfileAvatar(active, fileName, mime, bytes)
                    if (result.value != null) {
                        ownProfile = result.value
                        Toast.makeText(context, "Фотография профиля обновлена", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Не удалось обновить фотографию: ${result.error}", Toast.LENGTH_LONG).show()
                    }
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Ошибка загрузки аватара", Toast.LENGTH_LONG).show()
                } finally {
                    avatarUploading = false
                }
            }
        }
    }

    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) mediaActions.startVoiceRecording()
        else Toast.makeText(context, "Нужно разрешение на запись звука", Toast.LENGTH_SHORT).show()
    }

    DisposableEffect(selectedChatId) {
        onDispose {
            if (isRecordingVoice) {
                runCatching { voiceRecorder?.stop() }
                runCatching { voiceRecorder?.release() }
                voiceOutputFile?.delete()
                voiceRecorder = null
                voiceOutputFile = null
                isRecordingVoice = false
            }
        }
    }

    val contacts = remember {
        listOf(
            ContactUi("Александр", "АС", "был(а) недавно", true),
            ContactUi("Мария", "М", "в сети", true),
            ContactUi("Иван Петров", "ИП", "был(а) 15 минут назад"),
            ContactUi("Екатерина", "Е", "была сегодня"),
            ContactUi("Дмитрий", "Д", "в сети", true),
            ContactUi("Анна", "А", "была вчера"),
            ContactUi("Команда проекта", "КП", "Групповой чат")
        )
    }

    MessengerChatSyncEffects(
        context = context,
        store = store,
        gateway = gateway,
        session = session,
        chatsState = chatsState,
        selectedChatIdState = selectedChatIdState,
        cloudChatIdsState = cloudChatIdsState,
        hasOlderMessagesState = hasOlderMessagesState,
        outbox = outbox,
        conversationCache = conversationCache,
        mediaCache = mediaCache,
        activeChatSocketState = activeChatSocketState,
        peerTypingState = peerTypingState,
        typingStopJobState = typingStopJobState,
        ghostDontMarkRead = pulseSettings.ghostModeEnabled && pulseSettings.ghostDontReadMessages,
        scope = scope,
        mainHandler = mainHandler
    )

    fun openContact(contact: ContactUi) {
        val existing = chats.firstOrNull {
            it.title == contact.name && it.kind == if (contact.name == "Команда проекта") ChatKind.GROUP else ChatKind.PERSONAL
        }
        if (existing != null) {
            selectedChatId = existing.id
        } else {
            val newChat = ChatUi(
                id = UUID.randomUUID().toString(),
                title = contact.name,
                initials = contact.initials,
                subtitle = if (contact.online) "в сети" else contact.subtitle,
                lastMessage = "Начните общение",
                time = "сейчас",
                online = contact.online,
                kind = if (contact.name == "Команда проекта") ChatKind.GROUP else ChatKind.PERSONAL,
                messages = emptyList()
            )
            chats = listOf(newChat) + chats
            selectedChatId = newChat.id
        }
    }

    val selectedChat = chats.firstOrNull { it.id == selectedChatId }
    androidx.compose.runtime.DisposableEffect(selectedChat?.id, selectedChat?.hidden, mediaViewer?.ephemeral, viewOnceViewerActive) {
        val window = (context as? Activity)?.window
        val secureContent = selectedChat?.hidden == true || mediaViewer?.ephemeral == true || viewOnceViewerActive
        if (secureContent) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            // Re-evaluate the secure flag on every state transition; never leave it
            // permanently set or clear it while protected content is still visible.
            if (secureContent) window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    Scaffold(
        containerColor = PulseBackground,
        contentWindowInsets = WindowInsets.statusBars,
        bottomBar = {
            if (selectedChat == null && !showPulseSettings) {
                NavigationBar(
                    containerColor = Color.White,
                    tonalElevation = 0.dp,
                    windowInsets = WindowInsets.navigationBars
                ) {
                    MainTab.values().forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = when (tab) {
                                        MainTab.CHATS -> Icons.Default.Chat
                                        MainTab.FEED -> Icons.Default.Home
                                        MainTab.CHANNELS -> Icons.Default.Groups
                                        MainTab.MUSIC -> Icons.Default.MusicNote
                                        MainTab.NOTIFICATIONS -> Icons.Default.Notifications
                                        MainTab.CONTACTS -> Icons.Default.Contacts
                                        MainTab.CALLS -> Icons.Default.Call
                                        MainTab.PROFILE -> Icons.Default.Person
                                    },
                                    contentDescription = tab.label
                                )
                            },
                            label = {
                                Text(
                                    tab.label,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            },
                            alwaysShowLabel = true,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = PulsePrimary,
                                selectedTextColor = PulsePrimary,
                                indicatorColor = Color(0xFFD6F0FC),
                                unselectedIconColor = PulseMuted,
                                unselectedTextColor = PulseMuted
                            )
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (selectedChat == null && currentTab == MainTab.CHATS && !pulseSettings.hideNewChatButton) {
                FilledIconButton(
                    onClick = { showNewChat = true },
                    modifier = Modifier.size(56.dp),
                    shape = CircleShape,
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                        containerColor = PulsePrimary,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Новый чат", modifier = Modifier.size(26.dp))
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (ocrResult != null) {
                AlertDialog(
                    onDismissRequest = { ocrResult = null },
                    title = { Text("Результат распознавания") },
                    text = { OutlinedTextField(value = ocrResult.orEmpty(), onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp)) },
                    confirmButton = { TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Pulse OCR", ocrResult.orEmpty()))
                        Toast.makeText(context, "Текст скопирован", Toast.LENGTH_SHORT).show()
                    }) { Text("Копировать") } },
                    dismissButton = { TextButton(onClick = { ocrResult = null }) { Text("Закрыть") } }
                )
            }
            if (showAttachmentDialog) {
                AlertDialog(
                    onDismissRequest = { showAttachmentDialog = false },
                    title = { Text("Прикрепить файл") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = attachmentViewOnce, onCheckedChange = { attachmentViewOnce = it })
                                Text("Просмотр один раз (фото/видео/аудио)", fontSize = 12.sp)
                            }
                            TextButton(onClick = { showAttachmentDialog = false; documentPicker.launch(arrayOf("image/*")) }) { Text("Фотография (со сжатием)") }
                            TextButton(onClick = { showAttachmentDialog = false; documentPicker.launch(arrayOf("video/*")) }) { Text("Видео (сжатие до 720p)") }
                            TextButton(onClick = { attachmentViewOnce = false; showAttachmentDialog = false; albumPicker.launch("*/*") }) { Text("Альбом фото/видео (2–10 файлов)") }
                            TextButton(onClick = { attachmentViewOnce = false; showAttachmentDialog = false; documentPicker.launch(arrayOf("*/*")) }) { Text("Документ или другой файл") }
                            TextButton(onClick = { showAttachmentDialog = false; startDocumentScanner() }) { Text("Сканировать бумажный документ (PDF)") }
                            TextButton(onClick = { showAttachmentDialog = false; ocrPicker.launch(arrayOf("image/*", "application/pdf")) }) { Text(if (ocrBusy) "Распознаём…" else "Распознать текст в файле (OCR)") }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showAttachmentDialog = false }) { Text("Закрыть") } }
                )
            }
            if (selectedChat != null && showGroupTopics && selectedChat.kind == ChatKind.GROUP && gateway != null && session != null) {
                GroupTopicsScreen(
                    gateway, session, selectedChat,
                    onClose = { showGroupTopics = false },
                    dontMarkRead = pulseSettings.ghostModeEnabled && pulseSettings.ghostDontReadMessages
                )
            } else if (selectedChat != null && showGroupActivities && selectedChat.kind == ChatKind.GROUP && gateway != null && session != null) {
                GroupActivitiesScreen(gateway, session, selectedChat, onClose = { showGroupActivities = false })
            } else if (selectedChat != null && showGroupManagement && selectedChat.kind == ChatKind.GROUP && gateway != null && session != null) {
                GroupManagementScreen(
                    gateway = gateway,
                    session = session,
                    chat = selectedChat,
                    outbox = outbox,
                    onClose = { showGroupManagement = false },
                    onRenamed = { newTitle ->
                        chats = chats.map { if (it.id == selectedChat.id) it.copy(title = newTitle, initials = newTitle.split(" ").take(2).mapNotNull { part -> part.firstOrNull()?.toString() }.joinToString("").uppercase()) else it }
                    },
                    onLeft = {
                        showGroupManagement = false
                        selectedChatId = null
                        scope.launch { gateway.loadChats(session).value?.let { chats = it } }
                    }
                )
            } else if (selectedChat != null && selectedChat.hidden && selectedChat.id !in unlockedHiddenChatIds && session != null) {
                com.pulse.messenger.security.HiddenChatVaultOverlay(
                    userId = session.userId,
                    chatId = selectedChat.id,
                    chatTitle = selectedChat.title,
                    onUnlocked = { unlockedHiddenChatIds = unlockedHiddenChatIds + selectedChat.id }
                )
            } else if (selectedChat != null) {
                val chatActions = MessengerChatActions(
                    context = context,
                    scope = scope,
                    chat = selectedChat,
                    gateway = gateway,
                    session = session,
                    cloudChatIds = cloudChatIds,
                    outbox = outbox,
                    conversationCache = conversationCache,
                    mediaCache = mediaCache,
                    chats = chatsState,
                    loadingOlderChatId = loadingOlderChatIdState,
                    hasOlderMessages = hasOlderMessagesState,
                    groupCallCredentials = groupCallCredentialsState,
                    groupCallTitle = groupCallTitleState,
                    showAttachmentDialog = showAttachmentDialogState,
                    forwardMessage = forwardMessageState,
                    ocrBusy = ocrBusyState,
                    ocrResult = ocrResultState,
                    mediaCacheUsage = mediaCacheUsageState,
                    mediaViewer = mediaViewerState,
                    mediaViewerTempFile = mediaViewerTempFileState,
                    viewOnceTempFile = viewOnceTempFileState,
                    viewOnceViewerActive = viewOnceViewerActiveState,
                    viewOnceContentPresented = viewOnceContentPresentedState,
                    pendingViewOnceCompletion = pendingViewOnceCompletionState,
                    activeChatSocket = activeChatSocketState,
                    typingStopJob = typingStopJobState,
                    callController = callController,
                    requestOutgoingCall = ::requestOutgoingCall,
                    isRecordingVoice = isRecordingVoice,
                    stopVoiceRecordingAndSend = mediaActions::stopVoiceRecordingAndSend,
                    audioPermission = audioPermission,
                    finishViewOnceViewer = finishViewOnceViewer
                )
                ChatScreen(
                    chat = selectedChat,
                    draftOwnerId = session?.userId,
                    initialMessageId = pendingGlobalSearchMessageId,
                    settings = pulseSettings,
                    gateway = gateway,
                    session = session,
                    mutationOutbox = outbox,
                    onConflictResolved = chatActions::onConflictResolved,
                    onShareLocation = chatActions::onShareLocation,
                    onSendSticker = chatActions::onSendSticker,
                    onBack = { selectedChatId = null; pendingGlobalSearchMessageId = null },
                    onCall = chatActions::onCall,
                    onGroupInfo = { showGroupManagement = true },
                    onGroupActivities = { showGroupActivities = true },
                    onGroupTopics = { showGroupTopics = true },
                    onReportMessage = chatActions::onReportMessage,
                    onGroupCall = chatActions::onGroupCall,
                    onSend = chatActions::onSend,
                    canLoadOlderMessages = hasOlderMessages[selectedChat.id] == true,
                    isLoadingOlderMessages = loadingOlderChatId == selectedChat.id,
                    onLoadOlderMessages = chatActions::onLoadOlderMessages,
                    onLoadReplyMessage = chatActions::onLoadReplyMessage,
                    onSearchEntireChat = chatActions::onSearchEntireChat,
                    onAttachment = chatActions::onAttachment,
                    onVoiceToggle = chatActions::onVoiceToggle,
                    isRecordingVoice = isRecordingVoice,
                    isUploadingAttachment = attachmentUploadBusy,
                    isPeerTyping = peerTyping,
                    onTypingChange = { typing ->
                        // Always send the stop event so a previously published typing state clears.
                        if (!typing || !(pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendTyping)) {
                            chatActions.onTypingChange(typing)
                        }
                    },
                    onEditMessage = chatActions::onEditMessage,
                    onDeleteMessage = chatActions::onDeleteMessage,
                    onModerateDeleteMessage = chatActions::onModerateDeleteMessage,
                    onReactMessage = chatActions::onReactMessage,
                    onPinMessage = chatActions::onPinMessage,
                    onForwardMessage = chatActions::onForwardMessage,
                    onIndexAttachment = chatActions::onIndexAttachment,
                    onOpenAttachment = chatActions::onOpenAttachment,
                    onOpenViewOnce = chatActions::onOpenViewOnce
                )
            } else if (showGlobalSearch && gateway != null && session != null) {
                GlobalSearchScreen(
                    gateway = gateway,
                    session = session,
                    onClose = { showGlobalSearch = false },
                    onSelect = { result ->
                        showGlobalSearch = false
                        when (result.type) {
                            "message", "message_attachment" -> {
                                pendingGlobalSearchMessageId = result.id
                                selectedChatId = result.parentId
                                currentTab = MainTab.CHATS
                            }
                            "chat" -> {
                                pendingGlobalSearchMessageId = null
                                selectedChatId = result.parentId
                                currentTab = MainTab.CHATS
                            }
                            "social_post" -> currentTab = MainTab.FEED
                            "channel", "channel_message" -> currentTab = MainTab.CHANNELS
                            "profile" -> currentTab = MainTab.CONTACTS
                        }
                    }
                )
            } else {
                when (currentTab) {
                    MainTab.CHATS -> ChatListScreen(
                        chats = chats,
                        settings = pulseSettings,
                        userId = session?.userId,
                        hiddenAccessGranted = hiddenChatsUnlocked,
                        onHiddenUnlocked = { hiddenChatsUnlocked = true },
                        onOpen = { selectedChatId = it.id },
                        onNewChat = { showNewChat = true },
                        onGlobalSearch = { showGlobalSearch = true },
                        onUpdateSettings = { chat, archived, favorite, folderName, pinned, hidden, hideNotificationContent ->
                            val updated = chat.copy(archived = archived, favorite = favorite, folderName = folderName, pinned = pinned, hidden = hidden, hideNotificationContent = hideNotificationContent)
                            if (session != null && gateway != null) {
                                scope.launch {
                                    val saved = gateway.updateChatUserSettings(session, chat.id, archived, favorite, folderName, pinned, hidden, hideNotificationContent)
                                    if (saved.error == null) {
                                        chats = chats.map { if (it.id == chat.id) updated else it }
                                    } else if (isRetryableNetworkError(saved.error)) {
                                        withContext(Dispatchers.IO) { outbox.enqueueMutation(session.userId, PendingChatMutation(
                                            operationId = java.util.UUID.randomUUID().toString(), kind = "chat_settings", chatId = chat.id,
                                            archived = archived, favorite = favorite, folderName = folderName, pinned = pinned,
                                            hidden = hidden, hideNotificationContent = hideNotificationContent,
                                            payloadJson = org.json.JSONObject().put("is_archived", archived).put("is_favorite", favorite)
                                                .put("folder_name", folderName).put("is_pinned", pinned).put("is_hidden", hidden)
                                                .put("hide_notification_content", hideNotificationContent).toString(),
                                            baseRevision = chat.syncRevision
                                        )) }
                                        chats = chats.map { if (it.id == chat.id) updated else it }
                                        OutboxSyncWorker.enqueue(context)
                                        Toast.makeText(context, "Настройки чата сохранены и синхронизируются при появлении сети.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Не удалось сохранить настройки чата: ${saved.error}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            } else {
                                chats = chats.map { if (it.id == chat.id) updated else it }
                                store.saveChats(chats)
                            }
                        }
                    )
                    MainTab.CHANNELS -> if (session != null && gateway != null) {
                        ChannelsScreen(gateway = gateway, session = session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Каналы", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы находить каналы и подписываться на них.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.FEED -> if (session != null && gateway != null) {
                        SocialFeedScreen(gateway = gateway, session = session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Лента", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы публиковать записи и видеть ленту.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.MUSIC -> if (session != null && gateway != null) {
                        com.pulse.messenger.music.MusicLibraryScreen(gateway, session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Музыка", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы хранить и синхронизировать личную аудиотеку.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.NOTIFICATIONS -> if (session != null && gateway != null) {
                        NotificationCenterScreen(gateway = gateway, session = session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                            Text("Уведомления", color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы получать уведомления о событиях.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.CONTACTS -> if (session != null && gateway != null) {
                        FriendHubScreen(
                            gateway = gateway,
                            session = session,
                            phoneMatches = phoneMatches,
                            phoneMatchesLoading = phoneMatchesLoading,
                            onSyncPhoneBook = { syncPhoneBookContacts() },
                            onSendPhoneMatchRequest = { friend ->
                                scope.launch {
                                    val result = gateway.sendFriendRequestByUserId(session, friend.id)
                                    Toast.makeText(context, result.error ?: "Заявка отправлена", Toast.LENGTH_LONG).show()
                                }
                            },
                            onBlockUser = { friend ->
                                scope.launch {
                                    val result = gateway.setUserBlock(session, friend.id, true)
                                    if (result.error == null) {
                                        blockedUsers = gateway.loadBlockedUsers(session).value.orEmpty()
                                        phoneMatches = phoneMatches.filterNot { it.id == friend.id }
                                    }
                                    Toast.makeText(context, result.error ?: "Пользователь заблокирован", Toast.LENGTH_LONG).show()
                                }
                            },
                            onReportUser = { friend, reason, details ->
                                scope.launch {
                                    val result = gateway.reportUser(session, friend.id, reason, details)
                                    Toast.makeText(context, result.error ?: "Жалоба отправлена модерации", Toast.LENGTH_LONG).show()
                                }
                            },
                            onFindUsers = { showNewChat = true },
                            onOpenFriend = { friend ->
                                scope.launch {
                                    val created = gateway.createChat(session, "personal", null, listOf(friend.id))
                                    val newId = created.value
                                    if (newId != null) {
                                        val refreshed = gateway.loadChats(session)
                                        refreshed.value?.let { remote ->
                                            chats = remote
                                            cloudChatIds = remote.map { it.id }.toSet()
                                            selectedChatId = newId
                                            currentTab = MainTab.CHATS
                                        }
                                    } else Toast.makeText(context, "Не удалось открыть чат: ${created.error}", Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    } else {
                        ContactsScreen(
                            contacts = contacts,
                            onOpen = { openContact(it) },
                            onCall = { contact ->
                                Toast.makeText(context, "Звонок: ${contact.name} — функция требует серверной телефонии", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    MainTab.CALLS -> CallsScreen(
                        history = callHistory,
                        isCloud = session != null,
                        onCall = { item -> requestOutgoingCall(item.peerUserId, item.peerName, item.isVideo) }
                    )
                    MainTab.PROFILE -> if (showPulseSettings) {
                        PulseSettingsScreen(
                            settings = pulseSettings,
                            onSettingsChange = { next ->
                                pulseSettings = next
                                PulseSettingsStore.save(context, next)
                            },
                            onBack = { showPulseSettings = false },
                            chats = chats,
                            onUpdateChatFolder = { chat, folderName ->
                                val updated = chat.copy(folderName = folderName)
                                val active = session
                                val api = gateway
                                if (active != null && api != null) {
                                    scope.launch {
                                        val saved = api.updateChatUserSettings(active, chat.id, chat.archived, chat.favorite, folderName, chat.pinned, chat.hidden, chat.hideNotificationContent)
                                        if (saved.error == null) {
                                            chats = chats.map { if (it.id == chat.id) updated else it }
                                        } else if (isRetryableNetworkError(saved.error)) {
                                            withContext(Dispatchers.IO) { outbox.enqueueMutation(active.userId, PendingChatMutation(
                                                operationId = java.util.UUID.randomUUID().toString(), kind = "chat_settings", chatId = chat.id,
                                                archived = chat.archived, favorite = chat.favorite, folderName = folderName, pinned = chat.pinned,
                                                hidden = chat.hidden, hideNotificationContent = chat.hideNotificationContent,
                                                payloadJson = org.json.JSONObject().put("is_archived", chat.archived).put("is_favorite", chat.favorite)
                                                    .put("folder_name", folderName).put("is_pinned", chat.pinned).put("is_hidden", chat.hidden)
                                                    .put("hide_notification_content", chat.hideNotificationContent).toString(),
                                                baseRevision = chat.syncRevision
                                            )) }
                                            chats = chats.map { if (it.id == chat.id) updated else it }
                                            OutboxSyncWorker.enqueue(context)
                                            Toast.makeText(context, "Папка сохранена и синхронизируется при появлении сети.", Toast.LENGTH_SHORT).show()
                                        } else Toast.makeText(context, "Не удалось изменить папку: ${saved.error}", Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    chats = chats.map { if (it.id == chat.id) updated else it }
                                    store.saveChats(chats)
                                }
                            },
                            authSessions = authSessions,
                            authSessionsError = authSessionsError,
                            authSessionsBusy = authSessionsBusy,
                            onRefreshAuthSessions = { authSessionsRefreshRevision += 1 },
                            onRevokeOtherAuthSessions = {
                                val active = session
                                val api = gateway
                                if (active != null && api != null) scope.launch {
                                    val result = api.revokeOtherAuthSessions(active)
                                    if (result.error == null) {
                                        val refreshed = api.listAuthSessions(active)
                                        authSessions = refreshed.value ?: listOfNotNull(authSessions.firstOrNull { it.isCurrent })
                                        authSessionsError = refreshed.error
                                        Toast.makeText(context, "Завершено других сеансов: ${result.value ?: 0}.", Toast.LENGTH_LONG).show()
                                    } else Toast.makeText(context, "Не удалось завершить другие сеансы: ${result.error}", Toast.LENGTH_LONG).show()
                                }
                            },
                            onRevokeAuthSession = { targetId ->
                                val active = session
                                val api = gateway
                                if (active != null && api != null) scope.launch {
                                    val result = api.revokeAuthSession(active, targetId)
                                    if (result.error == null) {
                                        val refreshed = api.listAuthSessions(active)
                                        authSessions = refreshed.value ?: authSessions.filterNot { it.sessionId == targetId }
                                        authSessionsError = refreshed.error
                                        Toast.makeText(context, "Сеанс завершён.", Toast.LENGTH_LONG).show()
                                    } else Toast.makeText(context, "Не удалось завершить сеанс: ${result.error}", Toast.LENGTH_LONG).show()
                                }
                            },
                            mediaCacheUsageBytes = mediaCacheUsage,
                            mediaCacheQuotaMb = mediaCacheQuotaMb,
                            onMediaCacheQuotaChange = { quota ->
                                mediaCacheQuotaMb = quota
                                mediaCache.quotaBytes = quota.toLong() * 1024L * 1024L
                                mediaCacheUsage = mediaCache.usageBytes()
                            },
                            autoDownloadEnabled = autoSaveMedia,
                            onAutoDownloadChange = { enabled ->
                                autoSaveMedia = enabled
                                mediaCache.autoDownloadEnabled = enabled
                            },
                            onClearMediaCache = { mediaCache.clear(); mediaCacheUsage = mediaCache.usageBytes() },
                            notificationsEnabled = masterNotificationsEnabled,
                            onNotificationsChanged = { enabled ->
                                val active = session
                                masterNotificationsEnabled = enabled
                                if (active != null) com.pulse.messenger.push.NotificationSettingsCache.cacheMasterEnabled(context, active.userId, enabled)
                                if (active == null || gateway == null) {
                                    Toast.makeText(context, "Главные настройки push доступны после входа в облачный аккаунт.", Toast.LENGTH_LONG).show()
                                } else scope.launch {
                                    val saved = gateway.setNotificationsMasterEnabled(active, enabled)
                                    val setting = saved.value
                                    if (setting == null) {
                                        masterNotificationsEnabled = !enabled
                                        com.pulse.messenger.push.NotificationSettingsCache.cacheMasterEnabled(context, active.userId, !enabled)
                                        Toast.makeText(context, "Не удалось синхронизировать уведомления: ${saved.error}", Toast.LENGTH_LONG).show()
                                    } else {
                                        masterNotificationsEnabled = setting.enabled
                                        com.pulse.messenger.push.NotificationSettingsCache.cacheServerMasterEnabled(context, active.userId, setting.enabled, setting.updatedAtEpochMs)
                                    }
                                }
                            },
                            onOpenNotificationCenter = { showPulseSettings = false; currentTab = MainTab.NOTIFICATIONS },
                            accountControlsEnabled = session != null && gateway != null,
                            showOnlineStatus = showOnlineStatus,
                            showLastSeen = showLastSeen,
                            onPrivacyChanged = { online, lastSeen ->
                                showOnlineStatus = online
                                showLastSeen = lastSeen
                                val active = session
                                val api = gateway
                                if (active != null && api != null) scope.launch {
                                    val result = api.updatePresence(
                                        active,
                                        !(pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendOnline),
                                        online && !(pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendOnline),
                                        lastSeen
                                    )
                                    if (result.error != null) Toast.makeText(context, "Не удалось сохранить параметры видимости: ${result.error}", Toast.LENGTH_LONG).show()
                                }
                            },
                            onOpenProfileSecurity = { showPulseSettings = false }
                        )
                    } else if (showBusinessSuite && gateway != null && session != null) {
                        BusinessSuiteScreen(
                            gateway = gateway,
                            session = session,
                            onBack = { showBusinessSuite = false }
                        )
                    } else if (showPlatformHub && gateway != null && session != null) {
                        PlatformHubScreen(
                            gateway = gateway,
                            session = session,
                            chats = chats,
                            deviceProofs = deviceProofs,
                            onBack = { showPlatformHub = false },
                            onOpenChat = { chatId ->
                                if (chats.any { it.id == chatId }) {
                                    selectedChatId = chatId
                                    currentTab = MainTab.CHATS
                                    showPlatformHub = false
                                } else Toast.makeText(context, "Чат недоступен или вы больше не участник.", Toast.LENGTH_LONG).show()
                            }
                        )
                    } else ProfileScreen(
                        onOpenPlatformHub = { showPlatformHub = true; showBusinessSuite = false },
                        onOpenBusinessSuite = { showBusinessSuite = true; showPlatformHub = false },
                        onOpenPulseSettings = { showPulseSettings = true; showPlatformHub = false; showBusinessSuite = false },
                        email = session?.email,
                        isCloudAccount = session != null,
                        profile = ownProfile,
                        messagingPrivacy = messagingPrivacy,
                        blockedUsers = blockedUsers,
                        onMessagingPrivacyChange = { next ->
                            messagingPrivacy = next
                            scope.launch {
                                val active = session
                                val api = gateway
                                if (active == null || api == null) return@launch
                                val result = api.updateMessagingPrivacy(active, next)
                                val error = result.error
                                if (error != null) Toast.makeText(context, "Не удалось сохранить приватность: $error", Toast.LENGTH_LONG).show()
                            }
                        },
                        onRefreshBlockedUsers = {
                            scope.launch {
                                val active = session
                                val api = gateway
                                if (active == null || api == null) return@launch
                                val refreshed = api.loadBlockedUsers(active)
                                blockedUsers = refreshed.value.orEmpty()
                            }
                        },
                        onUnblockUser = { user ->
                            scope.launch {
                                val active = session
                                val api = gateway
                                if (active == null || api == null) return@launch
                                val result = api.setUserBlock(active, user.id, false)
                                val error = result.error
                                if (error == null) {
                                    val refreshed = api.loadBlockedUsers(active)
                                    blockedUsers = refreshed.value.orEmpty()
                                } else {
                                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        profileSaving = profileSaving,
                        profileSaveRevision = profileSaveRevision,
                        avatarUploading = avatarUploading,
                        mediaCacheUsageBytes = mediaCacheUsage,
                        mediaCacheQuotaMb = mediaCacheQuotaMb,
                        onMediaCacheQuotaChange = { quota -> mediaCacheQuotaMb = quota; mediaCache.quotaBytes = quota.toLong() * 1024L * 1024L; mediaCacheUsage = mediaCache.usageBytes() },
                        onClearMediaCache = { mediaCache.clear(); mediaCacheUsage = mediaCache.usageBytes() },
                        notificationsEnabled = masterNotificationsEnabled,
                        pushConfigured = BuildConfig.FCM_CONFIGURED,
                        onNotificationsChanged = { enabled ->
                            val active = session
                            masterNotificationsEnabled = enabled
                            if (active != null) com.pulse.messenger.push.NotificationSettingsCache.cacheMasterEnabled(context, active.userId, enabled)
                            if (active == null || gateway == null) {
                                Toast.makeText(context, "Главные настройки push доступны после входа в облачный аккаунт.", Toast.LENGTH_LONG).show()
                            } else scope.launch {
                                val saved = gateway.setNotificationsMasterEnabled(active, enabled)
                                val setting = saved.value
                                if (setting == null) {
                                    masterNotificationsEnabled = !enabled
                                    com.pulse.messenger.push.NotificationSettingsCache.cacheMasterEnabled(context, active.userId, !enabled)
                                    Toast.makeText(context, "Не удалось синхронизировать уведомления: ${saved.error}", Toast.LENGTH_LONG).show()
                                } else {
                                    masterNotificationsEnabled = setting.enabled
                                    com.pulse.messenger.push.NotificationSettingsCache.cacheServerMasterEnabled(
                                        context, active.userId, setting.enabled, setting.updatedAtEpochMs
                                    )
                                }
                            }
                        },
                        saveMediaEnabled = autoSaveMedia,
                        onSaveMediaChanged = { enabled -> autoSaveMedia = enabled; mediaCache.autoDownloadEnabled = enabled },
                        fullScreenCallsEnabled = android.os.Build.VERSION.SDK_INT < 34 ||
                            (context.getSystemService(android.app.NotificationManager::class.java)?.canUseFullScreenIntent() == true),
                        onOpenFullScreenCallSettings = {
                            if (android.os.Build.VERSION.SDK_INT >= 34) {
                                runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply { data = Uri.parse("package:${context.packageName}") }) }
                                    .onFailure { Toast.makeText(context, "Не удалось открыть настройку полноэкранных уведомлений.", Toast.LENGTH_LONG).show() }
                            }
                        },
                        onPickAvatar = { avatarPicker.launch(arrayOf("image/*")) },
                        onProfileSave = { name, username, bio ->
                            val active = session
                            val api = gateway
                            if (active == null || api == null) {
                                Toast.makeText(context, "Редактирование профиля доступно после входа в облачный аккаунт.", Toast.LENGTH_LONG).show()
                            } else {
                                scope.launch {
                                    profileSaving = true
                                    val result = api.updateOwnProfile(active, name, username, bio)
                                    if (result.value != null) {
                                        ownProfile = result.value
                                        profileSaveRevision += 1
                                        Toast.makeText(context, "Профиль сохранён", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Не удалось сохранить профиль: ${result.error}", Toast.LENGTH_LONG).show()
                                    }
                                    profileSaving = false
                                }
                            }
                        },
                        showOnlineStatus = showOnlineStatus,
                        showLastSeen = showLastSeen,
                        onPrivacyChanged = { online, lastSeen ->
                            showOnlineStatus = online
                            showLastSeen = lastSeen
                            if (gateway != null && session != null) scope.launch {
                                gateway.updatePresence(
                                    session,
                                    !(pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendOnline),
                                    online && !(pulseSettings.ghostModeEnabled && pulseSettings.ghostDontSendOnline),
                                    lastSeen
                                )
                            }
                        },
                        passkeys = passkeys,
                        mfaGateway = gateway,
                        mfaSession = session,
                        onMfaSessionUpdated = { upgraded ->
                            scope.launch {
                                if (SessionRefreshCoordinator.persistSession(sessionStore, upgraded)) {
                                    onSessionUpdated(upgraded)
                                    Toast.makeText(context, "Уровень MFA обновлён (aal2).", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(context, "Не удалось сохранить обновлённую MFA-сессию.", Toast.LENGTH_LONG).show()
                            }
                        },
                        authSessions = authSessions,
                        authSessionsError = authSessionsError,
                        deviceProofs = deviceProofs,
                        deviceProofsError = deviceProofsError,
                        deviceProofsBusy = deviceProofsBusy,
                        onRefreshDeviceProofs = { deviceProofsRefreshRevision += 1 },
                        deviceProofEnrollmentBusy = deviceProofEnrollmentBusy,
                        onEnrollCurrentDeviceProof = {
                            val active = session
                            val api = gateway
                            if (active != null && api != null && !deviceProofEnrollmentBusy) scope.launch {
                                deviceProofEnrollmentBusy = true
                                val result = api.enrollDeviceProof(
                                    context,
                                    active,
                                    "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(80),
                                    BuildConfig.VERSION_NAME
                                )
                                if (result.error == null) {
                                    deviceProofsRefreshRevision += 1
                                    Toast.makeText(context, "Установка подтверждена криптографическим ключом.", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, "Не удалось подтвердить устройство: ${result.error}", Toast.LENGTH_LONG).show()
                                }
                                deviceProofEnrollmentBusy = false
                            }
                        },
                        onRevokeDeviceProof = { proofId ->
                            val active = session
                            val api = gateway
                            if (active != null && api != null) scope.launch {
                                val result = api.revokeDeviceProof(active, proofId)
                                if (result.error == null) {
                                    deviceProofsRefreshRevision += 1
                                    Toast.makeText(context, "Доверие к устройству отозвано. MLS-переписки потребуют отдельного rekey после появления MLS-клиента.", Toast.LENGTH_LONG).show()
                                } else Toast.makeText(context, "Не удалось отозвать устройство: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        },
                        authSessionsBusy = authSessionsBusy,
                        onRefreshAuthSessions = { authSessionsRefreshRevision += 1 },
                        onRevokeOtherAuthSessions = {
                            val active = session
                            val api = gateway
                            if (active != null && api != null) scope.launch {
                                val result = api.revokeOtherAuthSessions(active)
                                if (result.error == null) {
                                    val refreshedList = api.listAuthSessions(active)
                                    authSessions = refreshedList.value ?: listOfNotNull(authSessions.firstOrNull { it.isCurrent })
                                    authSessionsError = refreshedList.error
                                    Toast.makeText(context, "Завершено других сеансов: ${result.value ?: 0}. Уже выданные access token могут работать до истечения срока.", Toast.LENGTH_LONG).show()
                                } else Toast.makeText(context, "Не удалось завершить другие сеансы: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        },
                        onRevokeAuthSession = { targetId ->
                            val active = session
                            val api = gateway
                            if (active != null && api != null) scope.launch {
                                val result = api.revokeAuthSession(active, targetId)
                                if (result.error == null) {
                                    val refreshedList = api.listAuthSessions(active)
                                    authSessions = refreshedList.value ?: authSessions.filterNot { it.sessionId == targetId }
                                    authSessionsError = refreshedList.error
                                    Toast.makeText(context, "Сеанс завершён. Выход на удалённом устройстве произойдёт при следующей проверке токена.", Toast.LENGTH_LONG).show()
                                } else Toast.makeText(context, "Не удалось завершить сеанс: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        },
                        passkeyBusy = passkeyBusy,
                        onRefreshPasskeys = { passkeyRefreshRevision += 1 },
                        onRegisterPasskey = {
                            val active = session
                            val api = gateway
                            if (active == null || api == null) {
                                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
                            } else if (!passkeyBusy) {
                                val register = onRegisterPasskey
                                if (register == null) {
                                    Toast.makeText(context, "Регистрация ключа доступа недоступна.", Toast.LENGTH_LONG).show()
                                } else {
                                passkeyBusy = true
                                scope.launch {
                                    try {
                                        val result = register(api, active)
                                        if (result.value != null) {
                                            passkeys = api.listPasskeys(active).value ?: (passkeys + result.value)
                                            Toast.makeText(context, "Ключ доступа добавлен.", Toast.LENGTH_SHORT).show()
                                        } else Toast.makeText(context, result.error ?: "Не удалось добавить ключ доступа.", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, error.message ?: "Регистрация ключа отменена или недоступна.", Toast.LENGTH_LONG).show()
                                    } finally { passkeyBusy = false }
                                }
                                }
                            }
                        },
                        onRenamePasskey = { id, name ->
                            val active = session
                            val api = gateway
                            if (active == null || api == null) {
                                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
                            } else if (!passkeyBusy) {
                                passkeyBusy = true
                                scope.launch {
                                    try {
                                        val result = api.renamePasskey(active, id, name)
                                        if (result.error == null) {
                                            val refreshed = api.listPasskeys(active)
                                            passkeys = refreshed.value ?: passkeys.map { if (it.id == id) it.copy(friendlyName = PasskeyInputPolicy.normalizeFriendlyName(name) ?: name.trim()) else it }
                                            Toast.makeText(context, "Название ключа обновлено.", Toast.LENGTH_SHORT).show()
                                            if (refreshed.error != null) Toast.makeText(context, "Список ключей не обновлён: ${refreshed.error}", Toast.LENGTH_LONG).show()
                                        } else Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, error.message ?: "Не удалось переименовать ключ доступа.", Toast.LENGTH_LONG).show()
                                    } finally { passkeyBusy = false }
                                }
                            }
                        },
                        onDeletePasskey = { id ->
                            val active = session
                            val api = gateway
                            if (active == null || api == null) {
                                Toast.makeText(context, "Сначала войдите в облачный аккаунт.", Toast.LENGTH_LONG).show()
                            } else if (!passkeyBusy) {
                                passkeyBusy = true
                                scope.launch {
                                    try {
                                        val result = api.deletePasskey(active, id)
                                        if (result.error == null) {
                                            val refreshed = api.listPasskeys(active)
                                            passkeys = refreshed.value ?: passkeys.filterNot { it.id == id }
                                            Toast.makeText(context, "Ключ доступа удалён.", Toast.LENGTH_SHORT).show()
                                            if (refreshed.error != null) Toast.makeText(context, "Список ключей не обновлён: ${refreshed.error}", Toast.LENGTH_LONG).show()
                                        } else Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, error.message ?: "Не удалось удалить ключ доступа.", Toast.LENGTH_LONG).show()
                                    } finally { passkeyBusy = false }
                                }
                            }
                        },
                        accountDataBusy = accountDataBusy,
                        onExportAccountData = {
                            exportAccountFileLauncher.launch("pulse-personal-data.json")
                        },
                        onCreateAccountBackup = { password ->
                            pendingBackupPassword = password
                            createBackupFileLauncher.launch("pulse-account-backup.pulsebackup")
                        },
                        onRestoreAccountBackup = { password ->
                            pendingRestorePassword = password
                            restoreBackupFileLauncher.launch(arrayOf("*/*"))
                        },
                        onDeleteAccount = {
                            val active = session
                            val api = gateway
                            if (active == null || api == null) {
                                Toast.makeText(context, "Облачный аккаунт не найден.", Toast.LENGTH_LONG).show()
                            } else scope.launch {
                                accountDataBusy = true
                                val result = api.deleteAccount(active)
                                accountDataBusy = false
                                if (result.error == null) {
                                    Toast.makeText(context, "Аккаунт удалён.", Toast.LENGTH_LONG).show()
                                    onSignOut?.invoke()
                                } else {
                                    Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        onSignOut = onSignOut,
                        onSignIn = onSignIn
                    )
                }
            }
        }
    }

    groupCallCredentials?.let { credentials ->
        val activeGateway = gateway
        val activeSession = session
        if (activeGateway != null && activeSession != null) {
            GroupCallDialog(
                credentials = credentials,
                roomTitle = groupCallTitle,
                gateway = activeGateway,
                session = activeSession,
                onDismiss = { groupCallCredentials = null }
            )
        }
    }

    callController?.activeCall?.let { call ->
        CallOverlay(
            call = call,
            controller = callController,
            onAccept = { callController.acceptIncoming() },
            onDecline = { callController.declineIncoming() },
            onHangUp = { callController.hangUp() },
            onToggleMic = { callController.toggleMicrophone() },
            onToggleCamera = { callController.toggleCamera() },
            onCycleAudioRoute = { callController.cycleAudioRoute() },
            onStartScreenShare = {
                val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
            },
            onStopScreenShare = { callController?.stopScreenShare() }
        )
    }

    mediaViewer?.let { content ->
        AttachmentViewerDialog(
            content = content,
            onDismiss = {
                mediaViewer = null
                mediaViewerTempFile?.let { mediaCache.deletePlaintextTemp(it) }
                mediaViewerTempFile = null
                if (viewOnceViewerActive) {
                    (context as? Activity)?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    finishViewOnceViewer()
                }
            },
            onContentPresented = { if (content.ephemeral) markViewOnceContentPresented() }
        )
    }

    if (showNewChat) {
        if (gateway != null && session != null) {
            CloudNewChatDialog(
                gateway = gateway,
                session = session,
                initialQuery = initialProfileUsername,
                onDismiss = { showNewChat = false },
                onJoinGroup = { joinedChatId ->
                    showNewChat = false
                    scope.launch {
                        val refreshed = gateway.loadChats(session)
                        refreshed.value?.let { remote ->
                            chats = remote
                            cloudChatIds = remote.map { it.id }.toSet()
                            if (remote.any { it.id == joinedChatId }) {
                                selectedChatId = joinedChatId
                                currentTab = MainTab.CHATS
                            } else {
                                Toast.makeText(context, "Заявка на вступление отправлена. Дождитесь решения администраторов.", Toast.LENGTH_LONG).show()
                            }
                        }
                        refreshed.error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                    }
                },
                onCreate = { type, title, members ->
                    showNewChat = false
                    scope.launch {
                        val created = gateway.createChat(session, type, title, members.map { it.id })
                        val newId = created.value
                        if (newId == null) {
                            Toast.makeText(context, "Не удалось создать чат: ${created.error}", Toast.LENGTH_LONG).show()
                        } else {
                            val refreshed = gateway.loadChats(session)
                            refreshed.value?.let { remoteChats ->
                                chats = remoteChats
                                cloudChatIds = remoteChats.map { it.id }.toSet()
                                selectedChatId = newId
                            }
                            refreshed.error?.let { error ->
                                Toast.makeText(context, "Чат создан, но список не обновился: $error", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            )
        } else {
            NewChatDialog(
                contacts = contacts,
                onDismiss = { showNewChat = false },
                onSelect = { contact ->
                    showNewChat = false
                    openContact(contact)
                }
            )
        }
    }

    forwardMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { forwardMessage = null },
            title = { Text("Переслать сообщение") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (message.attachment != null) "Вложение будет скопировано в выбранный чат. Исходный файл останется на месте."
                        else "Выберите чат, в который переслать сообщение.",
                        color = PulseMuted, fontSize = 12.sp
                    )
                    chats.filter { it.id != selectedChatId && it.id in cloudChatIds }.forEach { target ->
                        TextButton(onClick = {
                            val attachment = message.attachment
                            forwardMessage = null
                            if (gateway != null && session != null) scope.launch {
                                val result = if (attachment != null && !message.deleted) {
                                    gateway.forwardAttachment(
                                        session, attachment.storagePath, target.id,
                                        attachment.fileName, attachment.mimeType, message.messageType
                                    )
                                } else {
                                    val body = if (message.deleted) "Пересланное сообщение" else "Переслано: ${message.text}"
                                    gateway.sendMessage(session, target.id, body)
                                }
                                if (result.error != null) Toast.makeText(context, "Не удалось переслать: ${result.error}", Toast.LENGTH_LONG).show()
                                else {
                                    val updatedChats = gateway.loadChats(session).value
                                    if (updatedChats != null) chats = updatedChats
                                    Toast.makeText(context, "Сообщение переслано в «${target.title}»", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text(target.title) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { forwardMessage = null }) { Text("Закрыть") } }
        )
    }

    if (appLocked && session != null) {
        Box(Modifier.fillMaxSize().zIndex(1000f)) {
            com.pulse.messenger.security.AppLockOverlay(
                session.userId,
                onUnlocked = { appLocked = false },
                onRecoverySignOut = { onSignOut?.invoke() }
            )
        }
    }
}


private fun Uri.isPulseAuthCallback(): Boolean =
    com.pulse.messenger.cloud.AuthRedirectPolicy.isAllowedCallback(toString())

private fun Uri.authCallbackParameter(name: String): String? {
    getQueryParameter(name)?.takeIf { it.isNotBlank() }?.let { return it }
    val fragmentQuery = fragment?.removePrefix("#")?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { Uri.parse("https://callback.invalid/?$fragmentQuery").getQueryParameter(name) }.getOrNull()
}
