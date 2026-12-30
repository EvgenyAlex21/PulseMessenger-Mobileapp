package com.pulse.messenger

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

private val PulsePrimary = Color(0xFF5865E8)
private val PulseBackground = Color(0xFFF6F7FB)
private val PulseInk = Color(0xFF20243A)
private val PulseMuted = Color(0xFF85899D)
private val PulseLine = Color(0xFFE9EAF1)
private val PulseGreen = Color(0xFF2DBE88)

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
                        context,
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


private fun messageDayLabel(createdAt: String?): String {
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
            secondary = PulseGreen,
            background = PulseBackground,
            surface = Color.White,
            onSurface = PulseInk,
            onBackground = PulseInk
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
    onSignIn: (() -> Unit)? = null
) {
    val conversationCache = remember { com.pulse.messenger.data.EncryptedConversationCache(this@MainActivity) }
    var chats by remember(session?.userId) {
        mutableStateOf(if (session == null) store.loadChats() else conversationCache.loadInbox(session.userId))
    }
    var callHistory by remember(session?.userId) { mutableStateOf<List<CallHistoryItem>>(emptyList()) }
    var selectedChatId by remember { mutableStateOf(initialChatId) }
    var pendingGlobalSearchMessageId by remember { mutableStateOf<String?>(null) }
    var currentTab by remember { mutableStateOf(MainTab.CHATS) }
    var showGlobalSearch by remember { mutableStateOf(false) }
    var showGroupManagement by remember { mutableStateOf(false) }
    var showGroupActivities by remember { mutableStateOf(false) }
    var showGroupTopics by remember { mutableStateOf(false) }
    var showNewChat by remember { mutableStateOf(false) }
    var showPlatformHub by remember { mutableStateOf(false) }
    var showBusinessSuite by remember { mutableStateOf(false) }
    LaunchedEffect(initialProfileUsername) {
        if (!initialProfileUsername.isNullOrBlank()) showNewChat = true
    }
    var cloudChatIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loadingOlderChatId by remember { mutableStateOf<String?>(null) }
    var hasOlderMessages by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var appLocked by remember(session?.userId) { mutableStateOf(session?.userId?.let { com.pulse.messenger.security.AppLockStore.isEnabled(context, it) } ?: false) }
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
    var masterNotificationsEnabled by remember(session?.userId) {
        mutableStateOf(com.pulse.messenger.push.NotificationSettingsCache.isMasterEnabled(context, session?.userId))
    }
    var mediaCacheUsage by remember { mutableStateOf(mediaCache.usageBytes()) }
    var mediaCacheQuotaMb by remember { mutableStateOf((mediaCache.quotaBytes / (1024L * 1024L)).toInt()) }
    var ocrBusy by remember { mutableStateOf(false) }
    var ocrResult by remember { mutableStateOf<String?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val callController = remember(gateway, session, scope) {
        if (gateway != null && session != null) CallController(context, gateway, session, scope) else null
    }
    var pendingOutgoingCall by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var groupCallCredentials by remember { mutableStateOf<SupabaseGateway.GroupRoomToken?>(null) }
    var groupCallTitle by remember { mutableStateOf("Групповой звонок") }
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
    var showAttachmentDialog by remember { mutableStateOf(false) }
    var attachmentViewOnce by remember { mutableStateOf(false) }
    var viewOnceTempFile by remember { mutableStateOf<File?>(null) }
    var viewOnceViewerActive by remember { mutableStateOf(false) }
    var viewOnceContentPresented by remember { mutableStateOf(false) }
    var pendingViewOnceCompletion by remember { mutableStateOf<PendingViewOnceCompletion?>(null) }
    var viewOnceCompletionJob by remember { mutableStateOf<Job?>(null) }
    var attachmentUploadBusy by remember { mutableStateOf(false) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var voiceRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceOutputFile by remember { mutableStateOf<File?>(null) }
    var mediaViewer by remember { mutableStateOf<MediaViewerContent?>(null) }
    var mediaViewerTempFile by remember { mutableStateOf<File?>(null) }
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
    var peerTyping by remember(selectedChatId) { mutableStateOf(false) }
    var activeChatSocket by remember { mutableStateOf<WebSocket?>(null) }
    var typingStopJob by remember { mutableStateOf<Job?>(null) }
    var forwardMessage by remember { mutableStateOf<MessageUi?>(null) }
    var showOnlineStatus by remember(session?.userId) { mutableStateOf(true) }
    var showLastSeen by remember(session?.userId) { mutableStateOf(true) }
    var privacyLoaded by remember(session?.userId) { mutableStateOf(session == null) }
    var ownProfile by remember(session?.userId) { mutableStateOf<CloudUserProfile?>(null) }
    var messagingPrivacy by remember(session?.userId) { mutableStateOf(MessagingPrivacyUi()) }
    var blockedUsers by remember(session?.userId) { mutableStateOf<List<BlockedUserUi>>(emptyList()) }
    var phoneMatches by remember(session?.userId) { mutableStateOf<List<FriendUi>>(emptyList()) }
    var phoneMatchesLoading by remember { mutableStateOf(false) }
    var passkeys by remember(session?.userId) { mutableStateOf<List<PasskeyUi>>(emptyList()) }
    var passkeyBusy by remember { mutableStateOf(false) }
    var passkeyRefreshRevision by remember { mutableStateOf(0) }
    var authSessions by remember(session?.userId) { mutableStateOf<List<AuthSessionUi>>(emptyList()) }
    var authSessionsError by remember { mutableStateOf<String?>(null) }
    var authSessionsBusy by remember { mutableStateOf(false) }
    var authSessionsRefreshRevision by remember { mutableStateOf(0) }
    var deviceProofs by remember(session?.userId) { mutableStateOf<List<DeviceProofUi>>(emptyList()) }
    var deviceProofsError by remember { mutableStateOf<String?>(null) }
    var deviceProofsBusy by remember { mutableStateOf(false) }
    var deviceProofEnrollmentBusy by remember { mutableStateOf(false) }
    var deviceProofsRefreshRevision by remember { mutableStateOf(0) }
    var profileSaving by remember { mutableStateOf(false) }
    var profileSaveRevision by remember { mutableStateOf(0) }
    var avatarUploading by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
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

    LaunchedEffect(session?.userId, BuildConfig.FCM_CONFIGURED) {
        val active = session
        if (active != null && gateway != null && BuildConfig.FCM_CONFIGURED) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            runCatching {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                    scope.launch {
                        val registered = gateway.registerPushToken(active, token)
                        registered.error?.let { error ->
                            Toast.makeText(context, "Не удалось зарегистрировать push-токен: $error", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }.onFailure {
                Toast.makeText(context, "Firebase не инициализирован. Проверьте google-services.json.", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(session?.userId) {
        val active = session
        if (active != null && gateway != null) {
            val master = gateway.loadNotificationsMasterEnabled(active)
            master.value?.let { setting ->
                masterNotificationsEnabled = setting.enabled
                com.pulse.messenger.push.NotificationSettingsCache.cacheServerMasterEnabled(
                    context, active.userId, setting.enabled, setting.updatedAtEpochMs
                )
            }
            privacyLoaded = false
            val settings = gateway.loadPrivacySettings(active).value
            if (settings != null) {
                showOnlineStatus = settings.showOnlineStatus
                showLastSeen = settings.showLastSeen
            }
            privacyLoaded = true
        }
    }

    LaunchedEffect(session?.userId) {
        ownProfile = null
        val active = session ?: return@LaunchedEffect
        val profileResult = gateway?.loadOwnProfile(active)
        ownProfile = profileResult?.value
        profileResult?.error?.let { error ->
            Toast.makeText(context, "Не удалось загрузить профиль: $error", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(session?.userId) {
        val active = session ?: return@LaunchedEffect
        val api = gateway ?: return@LaunchedEffect
        messagingPrivacy = api.loadMessagingPrivacy(active).value ?: MessagingPrivacyUi()
        blockedUsers = api.loadBlockedUsers(active).value.orEmpty()
        phoneMatches = emptyList()
    }

    LaunchedEffect(session?.userId, currentTab, passkeyRefreshRevision) {
        val active = session
        if (active != null && gateway != null && currentTab == MainTab.PROFILE) {
            gateway.listPasskeys(active).let { result ->
                result.value?.let { passkeys = it }
                result.error?.let { Toast.makeText(context, "Не удалось загрузить ключи доступа: $it", Toast.LENGTH_LONG).show() }
            }
        } else if (active == null) passkeys = emptyList()
    }
    LaunchedEffect(session?.userId, currentTab, authSessionsRefreshRevision) {
        val active = session
        val api = gateway
        if (active != null && api != null && currentTab == MainTab.PROFILE) {
            authSessionsBusy = true
            val result = api.listAuthSessions(active)
            result.value?.let {
                authSessions = it
                authSessionsError = null
            }
            result.error?.let {
                authSessionsError = it
                Toast.makeText(context, "Не удалось загрузить активные сеансы: $it. Проверьте применение миграции auth_session_management.", Toast.LENGTH_LONG).show()
            }
            authSessionsBusy = false
        } else if (active == null) {
            authSessions = emptyList()
            authSessionsError = null
        }
    }
    LaunchedEffect(session?.userId, currentTab, deviceProofsRefreshRevision) {
        val active = session
        val api = gateway
        if (active != null && api != null && currentTab == MainTab.PROFILE) {
            deviceProofsBusy = true
            val currentDeviceId = runCatching {
                com.pulse.messenger.security.DeviceProofKeyStore(context).installationId()
            }.getOrNull()
            if (currentDeviceId == null) {
                deviceProofsError = "Не удалось безопасно определить текущую установку; действия отзыва отключены."
            } else {
                val result = api.listDeviceProofs(active, currentDeviceId)
                result.value?.let {
                    deviceProofs = it
                    deviceProofsError = null
                }
                result.error?.let { deviceProofsError = it }
            }
            deviceProofsBusy = false
        } else if (active == null) {
            deviceProofs = emptyList()
            deviceProofsError = null
        }
    }

    LaunchedEffect(session?.sessionId) {
        val active = session ?: return@LaunchedEffect
        val api = gateway ?: return@LaunchedEffect
        val installationId = runCatching { com.pulse.messenger.security.DeviceProofKeyStore(context).installationId() }.getOrNull()
            ?: return@LaunchedEffect
        var transientFailures = 0
        while (true) {
            val proofs = api.listDeviceProofs(active, installationId)
            val proof = proofs.value?.firstOrNull { it.isCurrent && it.status == "active" }
            if (proof == null) {
                if (proofs.error == null) {
                    activeChatSocket?.close(4001, "device proof revoked")
                    activeChatSocket = null
                    onSignOut?.invoke()
                    break
                }
                transientFailures++
            } else {
                val heartbeat = api.touchLinkedDevice(active, proof.id)
                when {
                    heartbeat.value == true -> transientFailures = 0
                    heartbeat.value == false -> {
                        activeChatSocket?.close(4001, "linked device revoked")
                        activeChatSocket = null
                        onSignOut?.invoke()
                        break
                    }
                    heartbeat.statusCode == 401 || heartbeat.statusCode == 403 -> {
                        activeChatSocket?.close(4001, "linked device authorization revoked")
                        activeChatSocket = null
                        onSignOut?.invoke()
                        break
                    }
                    else -> transientFailures++
                }
            }
            // Do not keep a potentially revoked Realtime socket alive during a prolonged
            // inability to verify the device. Retry the auth check, but close live streams.
            if (transientFailures >= 3) {
                activeChatSocket?.close(4002, "linked device status cannot be verified")
                activeChatSocket = null
            }
            delay(30_000L)
        }
    }

    LaunchedEffect(session?.userId, privacyLoaded, showOnlineStatus, showLastSeen) {
        val active = session
        if (active != null && gateway != null && privacyLoaded) {
            while (true) {
                gateway.updatePresence(active, true, showOnlineStatus, showLastSeen)
                delay(45_000L)
            }
        }
    }

    fun uploadSelectedUri(uri: Uri, chatId: String) {
        if (gateway == null || session == null || chatId !in cloudChatIds) {
            Toast.makeText(context, "Отправка файлов доступна в облачном чате после входа в аккаунт.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            attachmentUploadBusy = true
            var preparedFile: File? = null
            try {
                val providerMime = context.contentResolver.getType(uri)
                val originalName = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "attachment"
                val sourceMime = MediaPreparation.resolveMimeType(providerMime, originalName)
                val prepared = when {
                    sourceMime.startsWith("image/") -> MediaPreparation.prepareImage(context, uri)
                    sourceMime.startsWith("video/") -> MediaPreparation.prepareVideo(context, uri)
                    else -> null
                }
                preparedFile = prepared?.file
                val mime = prepared?.mimeType ?: sourceMime
                val fileName = when {
                    prepared == null -> originalName
                    mime.startsWith("image/") -> originalName.substringBeforeLast('.', "photo") + ".jpg"
                    else -> originalName.substringBeforeLast('.', "video") + "_compressed.mp4"
                }
                val declaredSize = if (prepared != null) prepared.file.length() else try {
                    withContext(Dispatchers.IO) { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } } ?: -1L
                } catch (_: Exception) { -1L }
                if (declaredSize > MediaPreparation.MAX_ATTACHMENT_BYTES) throw IllegalArgumentException("После сжатия файл всё ещё превышает лимит 30 МБ.")
                val bytes = if (prepared != null) {
                    if (prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                        throw IllegalArgumentException("После подготовки файл превышает лимит 30 МБ.")
                    }
                    withContext(Dispatchers.IO) { prepared.file.readBytes() }
                } else {
                    MediaPreparation.readUriBytesBounded(context, uri, MediaPreparation.MAX_ATTACHMENT_BYTES)
                }
                if (bytes.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("Максимальный размер вложения — 30 МБ.")
                }
                val type = when {
                    mime.startsWith("image/") -> "image"
                    mime.startsWith("video/") -> "video"
                    mime.startsWith("audio/") -> "audio"
                    else -> "file"
                }
                val clientId = UUID.randomUUID().toString()
                val queued = PendingTextMessage(
                    clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                    createdAtEpochMs = System.currentTimeMillis(), attachmentName = fileName,
                    attachmentMimeType = mime, attachmentMessageType = type,
                    viewOnce = attachmentViewOnce && type in setOf("image", "video", "audio", "voice")
                )
                withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, bytes) }
                val preview = when (type) { "image" -> if (queued.viewOnce) "Фото · просмотр один раз" else "Фотография"; "video" -> if (queued.viewOnce) "Видео · просмотр один раз" else "Видео"; "audio" -> if (queued.viewOnce) "Аудио · просмотр один раз" else "Аудио"; else -> fileName }
                val optimistic = MessageUi(
                    id = queued.createdAtEpochMs, text = preview, time = LocalMessengerStore.currentTime(),
                    isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED, messageType = type,
                    clientMessageId = clientId,
                    viewOnce = queued.viewOnce
                )
                chats = chats.map { current -> if (current.id == chatId) current.copy(
                    lastMessage = preview, time = optimistic.time,
                    messages = mergeMessageWindow(current.messages, listOf(optimistic))
                ) else current }
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Файл подготовлен и отправляется в фоне.", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "Ошибка подготовки файла", Toast.LENGTH_LONG).show()
            } finally {
                preparedFile?.delete()
                attachmentUploadBusy = false
            }
        }
    }

    fun uploadAlbumUris(uris: List<Uri>, chatId: String) {
        if (uris.size == 1) { uploadSelectedUri(uris.first(), chatId); return }
        if (uris.size !in 2..10) {
            Toast.makeText(context, "Выберите от 2 до 10 фото или видео.", Toast.LENGTH_LONG).show()
            return
        }
        if (gateway == null || session == null || chatId !in cloudChatIds) {
            Toast.makeText(context, "Альбомы доступны только в облачном чате.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            attachmentUploadBusy = true
            val temporaryFiles = mutableListOf<File>()
            try {
                val zipped = ByteArrayOutputStream()
                ZipOutputStream(zipped).use { zip ->
                    uris.forEachIndexed { index, uri ->
                        val providerMime = context.contentResolver.getType(uri)
                        val originalName = runCatching {
                            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(0) else null
                            }
                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "media_${index + 1}"
                        val sourceMime = MediaPreparation.resolveMimeType(providerMime, originalName)
                        val prepared = when {
                            sourceMime.startsWith("image/") -> MediaPreparation.prepareImage(context, uri)
                            sourceMime.startsWith("video/") -> MediaPreparation.prepareVideo(context, uri)
                            else -> throw IllegalArgumentException("Альбомы поддерживают только фото и видео поддерживаемых Android форматов.")
                        }
                        temporaryFiles += prepared.file
                        val ext = if (prepared.mimeType == "image/jpeg") "jpg" else "mp4"
                        val safeName = originalName.substringBeforeLast('.', "media_${index + 1}").replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(60)
                        if (prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES ||
                            zipped.size().toLong() + prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                            throw IllegalArgumentException("Суммарный размер альбома превышает лимит 30 МБ.")
                        }
                        val bytes = withContext(Dispatchers.IO) { prepared.file.readBytes() }
                        if (zipped.size().toLong() + bytes.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                            throw IllegalArgumentException("Суммарный размер альбома превышает лимит 30 МБ.")
                        }
                        zip.putNextEntry(ZipEntry("${index + 1}_${safeName}.$ext"))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                }
                val archive = zipped.toByteArray()
                if (archive.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) throw IllegalArgumentException("Сжатый альбом превышает лимит 30 МБ.")
                val clientId = UUID.randomUUID().toString()
                val queued = PendingTextMessage(
                    clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                    createdAtEpochMs = System.currentTimeMillis(), attachmentName = "pulse_album.zip",
                    attachmentMimeType = "application/zip", attachmentMessageType = "album"
                )
                withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, archive) }
                val optimistic = MessageUi(
                    id = queued.createdAtEpochMs, text = "Альбом · ${uris.size} файла", time = LocalMessengerStore.currentTime(),
                    isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED, messageType = "album", clientMessageId = clientId
                )
                chats = chats.map { current -> if (current.id == chatId) current.copy(
                    lastMessage = optimistic.text, time = optimistic.time,
                    messages = mergeMessageWindow(current.messages, listOf(optimistic))
                ) else current }
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Альбом сохранён и отправляется как одно сообщение.", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "Не удалось подготовить альбом", Toast.LENGTH_LONG).show()
            } finally {
                temporaryFiles.forEach { it.delete() }
                attachmentUploadBusy = false
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val chatId = selectedChatId
        if (uri != null && chatId != null) uploadSelectedUri(uri, chatId)
    }

    val scannerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdfUri = scan?.pdf?.uri
            val chatId = selectedChatId
            if (pdfUri != null && chatId != null) {
                uploadSelectedUri(pdfUri, chatId)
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
        if (uris.isNotEmpty() && chatId != null) uploadAlbumUris(uris, chatId)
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

    fun startVoiceRecording() {
        try {
            val output = File(context.cacheDir, "pulse_voice_${System.currentTimeMillis()}.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            voiceRecorder = recorder
            voiceOutputFile = output
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioEncodingBitRate(96_000)
            recorder.setAudioSamplingRate(44_100)
            recorder.setOutputFile(output.absolutePath)
            recorder.prepare()
            recorder.start()
            isRecordingVoice = true
            Toast.makeText(context, "Идёт запись голосового сообщения…", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            runCatching { voiceRecorder?.release() }
            voiceOutputFile?.delete()
            voiceRecorder = null
            voiceOutputFile = null
            isRecordingVoice = false
            Toast.makeText(context, "Не удалось начать запись: ${error.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun stopVoiceRecordingAndSend() {
        val output = voiceOutputFile
        val recorder = voiceRecorder
        voiceRecorder = null
        voiceOutputFile = null
        isRecordingVoice = false
        try {
            recorder?.stop()
        } catch (_: RuntimeException) {
            Toast.makeText(context, "Запись слишком короткая и не сохранена", Toast.LENGTH_SHORT).show()
            output?.delete()
        } finally {
            runCatching { recorder?.release() }
        }
        val chatId = selectedChatId
        if (output != null && output.exists() && output.length() > 0 && chatId != null) {
            if (gateway != null && session != null && chatId in cloudChatIds) {
                scope.launch {
                    attachmentUploadBusy = true
                    try {
                        val voiceBytes = withContext(Dispatchers.IO) { output.readBytes() }
                        val clientId = UUID.randomUUID().toString()
                        val queued = PendingTextMessage(
                            clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                            createdAtEpochMs = System.currentTimeMillis(), attachmentName = output.name,
                            attachmentMimeType = "audio/mp4", attachmentMessageType = "voice"
                        )
                        withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, voiceBytes) }
                        val optimistic = MessageUi(
                            id = queued.createdAtEpochMs, text = "Голосовое сообщение", time = LocalMessengerStore.currentTime(),
                            isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED,
                            messageType = "voice", clientMessageId = clientId
                        )
                        chats = chats.map { current -> if (current.id == chatId) current.copy(
                            lastMessage = "Голосовое сообщение", time = optimistic.time,
                            messages = mergeMessageWindow(current.messages, listOf(optimistic))
                        ) else current }
                        OutboxSyncWorker.enqueue(context)
                        Toast.makeText(context, "Голосовое сообщение сохранено в зашифрованную очередь и отправляется в фоне.", Toast.LENGTH_SHORT).show()
                    } catch (error: Exception) {
                        Toast.makeText(context, "Не удалось сохранить голосовое сообщение: ${error.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        attachmentUploadBusy = false
                        output.delete()
                    }
                }
            } else {
                Toast.makeText(context, "Голосовые сообщения требуют входа и облачного чата.", Toast.LENGTH_LONG).show()
                output.delete()
            }
        }
    }

    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording()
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

    suspend fun refreshCloudChatSafely(activeSession: SupabaseSession, chatId: String, markRead: Boolean) {
        val api = gateway ?: return
        val result = api.loadMessages(activeSession, chatId)
        if (result.statusCode == 409) {
            // The server activated E2E since the last inbox snapshot. Purge old plaintext
            // before rendering any result from the previously cached conversation.
            val cachedBeforePurge = withContext(Dispatchers.IO) {
                conversationCache.loadMessages(activeSession.userId, chatId)
            }
            val paths = cachedBeforePurge.flatMap { message ->
                (message.attachments + listOfNotNull(message.attachment)).map { it.storagePath }
            }.toSet()
            withContext(Dispatchers.IO) {
                conversationCache.clearChat(activeSession.userId, chatId)
                mediaCache.clearStoragePaths(paths)
            }
            chats = chats.map { current ->
                if (current.id == chatId) current.copy(
                    isE2EProtected = true,
                    isSecurityStateVerified = true,
                    messages = emptyList(),
                    lastMessage = "Сообщения защищены E2E",
                    unread = 0
                ) else current
            }
            withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, chats) }
            return
        }

        val remoteMessages = result.value
        if (remoteMessages == null) {
            // An offline cache is not enough to prove the latest E2E state: hide it until
            // an authenticated server read succeeds again.
            chats = chats.map { current ->
                if (current.id == chatId) current.copy(
                    isSecurityStateVerified = false,
                    messages = emptyList(),
                    lastMessage = "Подключитесь к сети для проверки безопасности",
                    unread = 0,
                    online = false
                ) else current
            }
            withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, chats) }
            return
        }

        val cacheMerged = withContext(Dispatchers.IO) {
            conversationCache.mergeMessages(activeSession.userId, chatId, remoteMessages)
        }
        val queued = withContext(Dispatchers.IO) {
            outbox.pending(activeSession.userId).filter {
                it.chatId == chatId && it.lastError?.startsWith("E2E_BLOCKED:") != true
            }
        }
        val merged = mergeMessageWindow(cacheMerged, queued.map { it.toPendingMessageUi() })
        hasOlderMessages = hasOlderMessages + (chatId to (remoteMessages.size >= 50))
        chats = chats.map { current ->
            if (current.id == chatId) current.copy(
                isE2EProtected = false,
                isSecurityStateVerified = true,
                messages = merged,
                lastMessage = merged.lastOrNull()?.text ?: "Нет сообщений",
                time = merged.lastOrNull()?.time ?: current.time
            ) else current
        }
        withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, chats) }

        if (markRead) {
            val readResult = api.markChatRead(activeSession, chatId)
            if (com.pulse.messenger.data.OutboxRetryPolicy.isRetryableNetworkError(readResult.error)) {
                withContext(Dispatchers.IO) {
                    outbox.enqueueMutation(activeSession.userId, com.pulse.messenger.data.PendingChatMutation(
                        operationId = java.util.UUID.randomUUID().toString(), kind = "read_chat", chatId = chatId
                    ))
                }
                OutboxSyncWorker.enqueue(context)
            }
        }
    }


    LaunchedEffect(chats, session?.userId) {
        if (session == null) store.saveChats(chats)
    }

    LaunchedEffect(session?.userId) {
        val active = session
        if (gateway != null && active != null) {
            OutboxSyncWorker.enqueue(context)
            com.pulse.messenger.data.ConversationCacheSyncWorker.enqueue(context)
            com.pulse.messenger.data.ConversationCacheSyncWorker.schedulePeriodic(context)
            val deliveredAll = gateway.markAllChatsDelivered(active)
            val result = gateway.loadChats(active)
            if (com.pulse.messenger.data.OutboxRetryPolicy.isRetryableNetworkError(deliveredAll.error)) {
                result.value?.forEach { remoteChat ->
                    withContext(Dispatchers.IO) {
                        outbox.enqueueMutation(active.userId, com.pulse.messenger.data.PendingChatMutation(
                            operationId = java.util.UUID.randomUUID().toString(), kind = "delivered_chat", chatId = remoteChat.id
                        ))
                    }
                }
                OutboxSyncWorker.enqueue(context)
            }
            result.value?.let { remoteChats ->
                val hydrated = withContext(Dispatchers.IO) {
                    conversationCache.saveInbox(active.userId, remoteChats)
                    conversationCache.hydrateChats(active.userId, remoteChats)
                }
                val pending = withContext(Dispatchers.IO) { outbox.pending(active.userId).filter { it.lastError?.startsWith("E2E_BLOCKED:") != true } }
                chats = mergePendingOutbox(hydrated, pending)
                conversationCache.saveInbox(active.userId, chats)
                cloudChatIds = remoteChats.map { it.id }.toSet()
            }
            result.error?.let { error ->
                Toast.makeText(context, "Не удалось загрузить облачные чаты: $error", Toast.LENGTH_LONG).show()
            }
        }
    }

    // WorkManager owns durable delivery. This foreground poll reconciles visible UI and
    // continues scheduling the worker after a user returns to the application.
    LaunchedEffect(session?.userId) {
        val active = session ?: return@LaunchedEffect
        if (gateway == null) return@LaunchedEffect
        var lastChatRefreshAt = 0L
        while (true) {
            delay(15_000L)
            val currentChatId = selectedChatId
            if (currentChatId != null && currentChatId in cloudChatIds) {
                refreshCloudChatSafely(active, currentChatId, markRead = false)
            }
            if (System.currentTimeMillis() - lastChatRefreshAt >= 30_000L) {
                lastChatRefreshAt = System.currentTimeMillis()
                val refreshedInbox = gateway.loadChats(active)
                if (refreshedInbox.value != null) {
                    val remoteChats = refreshedInbox.value.orEmpty()
                    val hydrated = withContext(Dispatchers.IO) {
                        conversationCache.saveInbox(active.userId, remoteChats)
                        conversationCache.hydrateChats(active.userId, remoteChats)
                    }
                    val latestPending = withContext(Dispatchers.IO) { outbox.pending(active.userId).filter { it.lastError?.startsWith("E2E_BLOCKED:") != true } }
                    chats = mergePendingOutbox(hydrated, latestPending)
                    withContext(Dispatchers.IO) { conversationCache.saveInbox(active.userId, chats) }
                    cloudChatIds = remoteChats.map { it.id }.toSet()
                } else {
                    // A previously verified cache is no longer sufficient after a failed
                    // server revalidation. Hide previews/history until the authenticated state
                    // check succeeds again; do not assume offline means non-E2E.
                    chats = chats.map { chat ->
                        if (chat.id in cloudChatIds) chat.copy(
                            isSecurityStateVerified = false,
                            messages = emptyList(),
                            lastMessage = "Подключитесь к сети для проверки безопасности",
                            unread = 0,
                            online = false
                        ) else chat
                    }
                    withContext(Dispatchers.IO) { conversationCache.saveInbox(active.userId, chats) }
                }
            }
        }
    }

    // A cached inbox is locked until the authenticated server response confirms the current
    // E2E state. This prevents a stale pre-activation plaintext preview from being reopened offline.
    val selectedChatIsE2EProtected = chats.firstOrNull { it.id == selectedChatId }?.let {
        it.isE2EProtected || !it.isSecurityStateVerified
    } == true

    LaunchedEffect(selectedChatId, session?.userId, cloudChatIds, selectedChatIsE2EProtected) {
        val active = session
        val chatId = selectedChatId
        if (gateway != null && active != null && chatId != null && chatId in cloudChatIds && !selectedChatIsE2EProtected) {
            refreshCloudChatSafely(active, chatId, markRead = true)
        }
    }

    DisposableEffect(selectedChatId, session?.accessToken, cloudChatIds, selectedChatIsE2EProtected) {
        val chatId = selectedChatId
        val socket = if (gateway != null && session != null && chatId != null && chatId in cloudChatIds && !selectedChatIsE2EProtected) {
            gateway.observeChatMessages(session, chatId, onIncoming = { message ->
                // Realtime event payloads are not rendered directly. The guarded REST read
                // checks current E2E status before any message body enters UI or local cache.
                scope.launch {
                    if (message.messageType != "text") delay(650)
                    refreshCloudChatSafely(session, chatId, markRead = true)
                }
            }, onReceiptsChanged = {
                scope.launch {
                    refreshCloudChatSafely(session, chatId, markRead = false)
                }
            }, onTyping = { typing ->
                mainHandler.post { peerTyping = typing }
            })
        } else null
        activeChatSocket = socket
        peerTyping = false
        onDispose {
            typingStopJob?.cancel()
            typingStopJob = null
            if (session != null && chatId != null) gateway?.sendTyping(socket, chatId, session.userId, false)
            socket?.close(1000, "chat closed")
            if (activeChatSocket === socket) activeChatSocket = null
        }
    }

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
            if (selectedChat == null) {
                NavigationBar(
                    containerColor = Color.White,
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
                            label = { Text(tab.label, fontSize = 11.sp) },
                            alwaysShowLabel = true
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (selectedChat == null && currentTab == MainTab.CHATS) {
                FilledIconButton(
                    onClick = { showNewChat = true },
                    modifier = Modifier.size(58.dp),
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Новый чат", modifier = Modifier.size(28.dp))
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
                GroupTopicsScreen(gateway, session, selectedChat, onClose = { showGroupTopics = false })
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
                ChatScreen(
                    chat = selectedChat,
                    draftOwnerId = session?.userId,
                    initialMessageId = pendingGlobalSearchMessageId,
                    gateway = gateway,
                    session = session,
                    mutationOutbox = outbox,
                    onConflictResolved = {
                        val active = session; val api = gateway
                        if (active != null && api != null) scope.launch {
                            api.loadMessages(active, selectedChat.id).value?.let { refreshed ->
                                chats = chats.map { it.copy(messages = if (it.id == selectedChat.id) mergeMessageWindow(it.messages, refreshed) else it.messages) }
                            }
                        }
                    },
                    onShareLocation = {
                        val activeSession = session
                        val activeGateway = gateway
                        if (activeSession == null || activeGateway == null || selectedChat.id !in cloudChatIds) {
                            Toast.makeText(context, "Отправка геолокации доступна только в облачном чате.", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                try {
                                    val location = awaitCurrentLocation(context)
                                    if (location == null) {
                                        Toast.makeText(context, "Не удалось получить текущее местоположение. Проверьте службы геолокации.", Toast.LENGTH_LONG).show()
                                    } else {
                                        val sent = activeGateway.sendLocationMessage(
                                            activeSession, selectedChat.id,
                                            location.latitude, location.longitude, location.accuracy.toDouble()
                                        )
                                        val message = sent.value
                                        if (message != null) {
                                            chats = chats.map { current ->
                                                if (current.id == selectedChat.id) current.copy(lastMessage = "Местоположение", time = message.time, messages = current.messages + message)
                                                else current
                                            }
                                        } else Toast.makeText(context, sent.error ?: "Не удалось отправить геолокацию.", Toast.LENGTH_LONG).show()
                                    }
                                } catch (error: Exception) {
                                    Toast.makeText(context, error.message ?: "Ошибка получения местоположения.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    onSendSticker = { sticker ->
                        val activeSession = session
                        val activeGateway = gateway
                        if (activeSession == null || activeGateway == null || selectedChat.id !in cloudChatIds) {
                            Toast.makeText(context, "Стикеры доступны в облачных чатах.", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                val sent = if (sticker.startsWith("pulse-gif-url:")) {
                                    activeGateway.sendGifFromUrl(activeSession, selectedChat.id, sticker.removePrefix("pulse-gif-url:"))
                                } else activeGateway.sendStickerMessage(activeSession, selectedChat.id, sticker)
                                val message = sent.value
                                if (message != null) {
                                    chats = chats.map { current ->
                                        if (current.id == selectedChat.id) current.copy(lastMessage = when {
                                            sticker.startsWith("pulse-gif-url:") -> "GIF"
                                            sticker.startsWith("pulse-sticker:") -> "Стикер"
                                            else -> "Стикер $sticker"
                                        }, time = message.time, messages = current.messages + message)
                                        else current
                                    }
                                } else Toast.makeText(context, sent.error ?: "Не удалось отправить стикер/GIF.", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onBack = { selectedChatId = null; pendingGlobalSearchMessageId = null },
                    onCall = { video ->
                        val peerId = selectedChat.otherUserId
                        if (callController == null || peerId.isNullOrBlank()) {
                            Toast.makeText(context, "Для звонка нужен личный облачный чат с пользователем.", Toast.LENGTH_LONG).show()
                        } else {
                            requestOutgoingCall(peerId, selectedChat.title, video)
                        }
                    },
                    onGroupInfo = { showGroupManagement = true },
                    onGroupActivities = { showGroupActivities = true },
                    onGroupTopics = { showGroupTopics = true },
                    onReportMessage = { message, reason ->
                        if (gateway != null && session != null && selectedChat.kind == ChatKind.GROUP && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val result = gateway.reportGroupMessage(session, selectedChat.id, message.serverId!!, reason)
                                if (result.value != null) Toast.makeText(context, "Жалоба отправлена модераторам.", Toast.LENGTH_SHORT).show()
                                else Toast.makeText(context, result.error ?: "Не удалось отправить жалобу.", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onGroupCall = {
                        if (gateway == null || session == null || selectedChat.kind != ChatKind.GROUP) {
                            Toast.makeText(context, "Групповые звонки доступны в облачных групповых чатах.", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                val room = gateway.createGroupCallRoom(session, selectedChat.id)
                                if (!room.isSuccess || room.value == null) {
                                    Toast.makeText(context, room.error ?: "Не удалось создать конференцию.", Toast.LENGTH_LONG).show()
                                } else {
                                    val token = gateway.fetchGroupCallToken(session, room.value.id)
                                    if (token.isSuccess && token.value != null) {
                                        groupCallTitle = selectedChat.title
                                        groupCallCredentials = token.value
                                    } else Toast.makeText(context, token.error ?: "Не удалось получить токен конференции.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    onSend = { text, replyTo ->
                        val now = LocalMessengerStore.currentTime()
                        val clientId = UUID.randomUUID().toString()
                        val optimistic = MessageUi(
                            id = System.currentTimeMillis(), text = text, time = now, isMine = true,
                            read = false, deliveryStatus = if (session != null) DeliveryStatus.QUEUED else DeliveryStatus.SENDING,
                            clientMessageId = clientId, replyToServerId = replyTo?.serverId,
                            replyPreview = replyTo?.text
                        )
                        chats = chats.map { current ->
                            if (current.id == selectedChat.id) current.copy(
                                lastMessage = text, time = now, unread = 0, messages = current.messages + optimistic
                            ) else current
                        }
                        if (gateway != null && session != null && selectedChat.id in cloudChatIds) {
                            val queuedItem = PendingTextMessage(
                                clientMessageId = clientId, chatId = selectedChat.id, text = text,
                                replyToServerId = replyTo?.serverId, createdAtEpochMs = System.currentTimeMillis()
                            )
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        outbox.enqueue(session.userId, queuedItem)
                                        conversationCache.mergeMessages(session.userId, selectedChat.id, listOf(optimistic))
                                    }
                                    OutboxSyncWorker.enqueue(context)
                                } catch (error: Exception) {
                                    chats = chats.map { current -> if (current.id == selectedChat.id) current.copy(messages = current.messages.filterNot { it.clientMessageId == clientId }) else current }
                                    Toast.makeText(context, "Не удалось сохранить сообщение в очередь: ${error.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    canLoadOlderMessages = hasOlderMessages[selectedChat.id] == true,
                    isLoadingOlderMessages = loadingOlderChatId == selectedChat.id,
                    onLoadOlderMessages = {
                        val activeChat = selectedChat
                        val activeSession = session
                        val oldest = activeChat.messages.firstOrNull()?.createdAt
                        if (gateway != null && activeSession != null && oldest != null &&
                            loadingOlderChatId != activeChat.id && hasOlderMessages[activeChat.id] != false
                        ) {
                            loadingOlderChatId = activeChat.id
                            scope.launch {
                                val older = gateway.loadOlderMessages(activeSession, activeChat.id, oldest)
                                older.value?.let { page ->
                                    withContext(Dispatchers.IO) { conversationCache.mergeMessages(activeSession.userId, activeChat.id, page) }
                                    chats = chats.map { current ->
                                        if (current.id == activeChat.id) {
                                            val known = current.messages.mapNotNull { it.serverId }.toSet()
                                            val uniqueOlder = page.filter { it.serverId == null || it.serverId !in known }
                                            current.copy(messages = uniqueOlder + current.messages)
                                        } else current
                                    }
                                    hasOlderMessages = hasOlderMessages + (activeChat.id to (page.size >= 50))
                                }
                                older.error?.let { error ->
                                    Toast.makeText(context, "Не удалось загрузить старые сообщения: $error", Toast.LENGTH_LONG).show()
                                }
                                loadingOlderChatId = null
                            }
                        }
                    },
                    onLoadReplyMessage = { replyServerId ->
                        val activeChat = selectedChat
                        val activeSession = session
                        val activeGateway = gateway
                        if (activeGateway != null && activeSession != null) {
                            scope.launch {
                                val loaded = activeGateway.loadMessageById(activeSession, activeChat.id, replyServerId)
                                val message = loaded.value
                                if (message != null) {
                                    chats = chats.map { current ->
                                        if (current.id != activeChat.id) current
                                        else {
                                            val exists = current.messages.any { it.serverId == message.serverId }
                                            if (exists) current
                                            else current.copy(
                                                messages = (current.messages + message)
                                                    .distinctBy { it.serverId ?: "local:${it.id}" }
                                                    .sortedWith(compareBy<MessageUi> { it.createdAt ?: "\uFFFF" }.thenBy { it.id })
                                            )
                                        }
                                    }
                                } else {
                                    Toast.makeText(
                                        context,
                                        loaded.error ?: "Не удалось загрузить исходное сообщение.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        } else {
                            Toast.makeText(context, "Переход доступен для облачных сообщений.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onSearchEntireChat = { query, onFinished ->
                        val activeChat = selectedChat
                        val activeSession = session
                        val activeGateway = gateway
                        if (activeGateway != null && activeSession != null) {
                            scope.launch {
                                val result = activeGateway.searchChatMessages(activeSession, activeChat.id, query)
                                result.value?.let { matches ->
                                    chats = chats.map { current ->
                                        if (current.id != activeChat.id) current
                                        else {
                                            val known = current.messages.mapNotNull { it.serverId }.toSet()
                                            val added = matches.filter { it.serverId == null || it.serverId !in known }
                                            current.copy(
                                                messages = (current.messages + added)
                                                    .distinctBy { it.serverId ?: "local:${it.id}" }
                                                    .sortedWith(compareBy<MessageUi> { it.createdAt ?: "\\uFFFF" }.thenBy { it.id })
                                            )
                                        }
                                    }
                                    Toast.makeText(
                                        context,
                                        if (matches.isEmpty()) "Совпадений во всей истории не найдено."
                                        else "Загружено совпадений: ${matches.size}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                result.error?.let { error ->
                                    Toast.makeText(context, "Ошибка поиска: $error", Toast.LENGTH_LONG).show()
                                }
                                onFinished(false)
                            }
                        } else {
                            Toast.makeText(context, "Поиск по всей истории доступен в облачных чатах.", Toast.LENGTH_LONG).show()
                            onFinished(false)
                        }
                    },
                    onAttachment = {
                        if (session != null && selectedChat.id in cloudChatIds) showAttachmentDialog = true
                        else Toast.makeText(context, "Вложения доступны в облачных чатах после входа в аккаунт.", Toast.LENGTH_LONG).show()
                    },
                    onVoiceToggle = {
                        if (isRecordingVoice) stopVoiceRecordingAndSend()
                        else if (session == null || selectedChat.id !in cloudChatIds) {
                            Toast.makeText(context, "Голосовые сообщения доступны в облачных чатах.", Toast.LENGTH_LONG).show()
                        } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    isRecordingVoice = isRecordingVoice,
                    isUploadingAttachment = attachmentUploadBusy,
                    isPeerTyping = peerTyping,
                    onTypingChange = { typing ->
                        if (gateway != null && session != null && selectedChat.id in cloudChatIds) {
                            gateway.sendTyping(activeChatSocket, selectedChat.id, session.userId, typing)
                            if (typing) {
                                typingStopJob?.cancel()
                                typingStopJob = scope.launch {
                                    delay(1800L)
                                    gateway.sendTyping(activeChatSocket, selectedChat.id, session.userId, false)
                                }
                            }
                        }
                    },
                    onEditMessage = { message, editedText ->
                        if (gateway != null && session != null && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val result = gateway.editMessage(session, message.serverId!!, editedText)
                                if (result.error == null) {
                                    gateway.loadMessages(session, selectedChat.id).value?.let { updated ->
                                        chats = chats.map { if (it.id == selectedChat.id) it.copy(messages = mergeMessageWindow(it.messages, updated)) else it }
                                    }
                                } else if (isRetryableNetworkError(result.error)) {
                                    withContext(Dispatchers.IO) { outbox.enqueueMutation(session.userId, PendingChatMutation(
                                        operationId = java.util.UUID.randomUUID().toString(), kind = "edit", chatId = selectedChat.id,
                                        messageId = message.serverId!!, text = editedText, baseRevision = message.revision
                                    )) }
                                    chats = chats.map { chat -> if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(text = editedText, edited = true) else it }) else chat }
                                    OutboxSyncWorker.enqueue(context)
                                    Toast.makeText(context, "Изменение сохранено и отправится при восстановлении сети.", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(context, "Не удалось изменить сообщение: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            chats = chats.map { chat -> if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(text = editedText, edited = true) else it }) else chat }
                        }
                    },
                    onDeleteMessage = { message ->
                        if (gateway != null && session != null && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val result = gateway.deleteMessage(session, message.serverId!!)
                                if (result.error == null) {
                                    gateway.loadMessages(session, selectedChat.id).value?.let { updated -> chats = chats.map { if (it.id == selectedChat.id) it.copy(messages = mergeMessageWindow(it.messages, updated)) else it } }
                                } else if (isRetryableNetworkError(result.error)) {
                                    withContext(Dispatchers.IO) { outbox.enqueueMutation(session.userId, PendingChatMutation(
                                        operationId = java.util.UUID.randomUUID().toString(), kind = "delete", chatId = selectedChat.id,
                                        messageId = message.serverId!!, baseRevision = message.revision
                                    )) }
                                    chats = chats.map { chat -> if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(text = "Сообщение удалено", deleted = true, attachment = null) else it }) else chat }
                                    OutboxSyncWorker.enqueue(context)
                                    Toast.makeText(context, "Удаление сохранено и завершится при восстановлении сети.", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(context, "Не удалось удалить сообщение: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            chats = chats.map { chat ->
                                if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(text = "Сообщение удалено", deleted = true, attachment = null) else it }) else chat
                            }
                        }
                    },
                    onModerateDeleteMessage = { message ->
                        if (gateway != null && session != null && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val result = gateway.moderateDeleteGroupMessage(session, selectedChat.id, message.serverId!!)
                                if (result.error == null) {
                                    gateway.loadMessages(session, selectedChat.id).value?.let { updated ->
                                        chats = chats.map { if (it.id == selectedChat.id) it.copy(messages = mergeMessageWindow(it.messages, updated)) else it }
                                    }
                                } else Toast.makeText(context, "Удаление отклонено: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onReactMessage = { message, emoji ->
                        if (gateway != null && session != null && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val desired = message.reactions.firstOrNull { it.emoji == emoji }?.reactedByMe != true
                                val result = gateway.setReactionState(session, message.serverId!!, emoji, desired)
                                if (result.error == null) gateway.loadMessages(session, selectedChat.id).value?.let { updated -> chats = chats.map { if (it.id == selectedChat.id) it.copy(messages = mergeMessageWindow(it.messages, updated)) else it } }
                                else if (isRetryableNetworkError(result.error)) {
                                    withContext(Dispatchers.IO) { outbox.enqueueMutation(session.userId, PendingChatMutation(
                                        operationId = java.util.UUID.randomUUID().toString(), kind = "reaction", chatId = selectedChat.id,
                                        messageId = message.serverId!!, emoji = emoji, desiredReactionState = desired, baseRevision = message.revision
                                    )) }
                                    chats = chats.map { chat -> if (chat.id != selectedChat.id) chat else chat.copy(messages = chat.messages.map { current ->
                                        if (current.id != message.id) current else {
                                            val old = current.reactions.firstOrNull { it.emoji == emoji }
                                            val next = when {
                                                old == null && desired -> current.reactions + MessageReaction(emoji, 1, true)
                                                old == null -> current.reactions
                                                desired && !old.reactedByMe -> current.reactions.map { if (it == old) it.copy(count = it.count + 1, reactedByMe = true) else it }
                                                !desired && old.reactedByMe && old.count <= 1 -> current.reactions - old
                                                !desired && old.reactedByMe -> current.reactions.map { if (it == old) it.copy(count = it.count - 1, reactedByMe = false) else it }
                                                else -> current.reactions
                                            }
                                            current.copy(reactions = next)
                                        }
                                    }) }
                                    OutboxSyncWorker.enqueue(context)
                                    Toast.makeText(context, "Реакция сохранена и отправится при восстановлении сети.", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(context, "Реакция не отправлена: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            chats = chats.map { chat ->
                                if (chat.id != selectedChat.id) chat else chat.copy(messages = chat.messages.map { current ->
                                    if (current.id != message.id) current else {
                                        val old = current.reactions.firstOrNull { it.emoji == emoji }
                                        val next = when {
                                            old == null -> current.reactions + MessageReaction(emoji, 1, true)
                                            old.reactedByMe && old.count <= 1 -> current.reactions - old
                                            old.reactedByMe -> current.reactions.map { if (it == old) it.copy(count = it.count - 1, reactedByMe = false) else it }
                                            else -> current.reactions.map { if (it == old) it.copy(count = it.count + 1, reactedByMe = true) else it }
                                        }
                                        current.copy(reactions = next)
                                    }
                                })
                            }
                        }
                    },
                    onPinMessage = { message, pinned ->
                        if (gateway != null && session != null && !message.serverId.isNullOrBlank()) {
                            scope.launch {
                                val result = gateway.setPinned(session, selectedChat.id, message.serverId!!, pinned)
                                if (result.error == null) gateway.loadMessages(session, selectedChat.id).value?.let { updated -> chats = chats.map { if (it.id == selectedChat.id) it.copy(messages = mergeMessageWindow(it.messages, updated)) else it } }
                                else if (isRetryableNetworkError(result.error)) {
                                    withContext(Dispatchers.IO) { outbox.enqueueMutation(session.userId, PendingChatMutation(
                                        operationId = java.util.UUID.randomUUID().toString(), kind = "pin", chatId = selectedChat.id,
                                        messageId = message.serverId, pinned = pinned, baseRevision = message.revision
                                    )) }
                                    chats = chats.map { chat -> if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(pinned = pinned) else it }) else chat }
                                    OutboxSyncWorker.enqueue(context)
                                    Toast.makeText(context, "Закрепление сохранено и применится при восстановлении сети.", Toast.LENGTH_SHORT).show()
                                } else Toast.makeText(context, "Не удалось изменить закрепление: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            chats = chats.map { chat -> if (chat.id == selectedChat.id) chat.copy(messages = chat.messages.map { if (it.id == message.id) it.copy(pinned = pinned) else it }) else chat }
                        }
                    },
                    onForwardMessage = { forwardMessage = it },
                    onIndexAttachment = { attachment ->
                        val api = gateway
                        val activeSession = session
                        if (api == null || activeSession == null) {
                            Toast.makeText(context, "Индексация доступна только в облачном аккаунте.", Toast.LENGTH_SHORT).show()
                        } else scope.launch {
                            ocrBusy = true
                            var ocrTempFile: File? = null
                            try {
                                val resultText = if (attachment.mimeType.startsWith("audio/")) {
                                    val transcript = api.transcribeAttachment(activeSession, attachment.storagePath)
                                    transcript.value ?: error(transcript.error ?: "Не удалось распознать аудио")
                                } else {
                                    require(attachment.mimeType.startsWith("image/") || attachment.mimeType.equals("application/pdf", true)) {
                                        "OCR поддерживает изображения и PDF."
                                    }
                                    val signed = api.createSignedAttachmentUrl(activeSession, attachment.storagePath)
                                    val signedUrl = signed.value ?: error(signed.error ?: "Не удалось получить ссылку на вложение")
                                    val cached = withContext(Dispatchers.IO) {
                                        mediaCache.getCachedOrDownload(signedUrl, "${activeSession.userId}:${attachment.storagePath}")
                                    }
                                    ocrTempFile = cached
                                    MediaPreparation.extractText(context, Uri.fromFile(cached), attachment.mimeType)
                                }
                                if (resultText.isBlank()) error("Текст не обнаружен.")
                                val saved = api.saveAttachmentSearchText(
                                    activeSession, attachment.storagePath, resultText,
                                    if (attachment.mimeType.startsWith("audio/")) "transcription" else "ocr"
                                )
                                if (saved.error != null) error(saved.error)
                                ocrResult = resultText
                                Toast.makeText(context, "Текст вложения добавлен в поиск.", Toast.LENGTH_SHORT).show()
                            } catch (error: Exception) {
                                Toast.makeText(context, error.message ?: "Не удалось обработать вложение", Toast.LENGTH_LONG).show()
                            } finally {
                                withContext(Dispatchers.IO) { mediaCache.deletePlaintextTemp(ocrTempFile) }
                                ocrBusy = false
                            }
                        }
                    },
                    onOpenAttachment = { attachment ->
                        val api = gateway
                        val activeSession = session
                        if (api == null || activeSession == null) {
                            Toast.makeText(context, "Файл доступен только в облачном чате.", Toast.LENGTH_SHORT).show()
                        } else scope.launch {
                            val link = api.createSignedAttachmentUrl(activeSession, attachment.storagePath)
                            val url = link.value
                            if (url != null) {
                                val previewable = attachment.mimeType.startsWith("image/") || attachment.mimeType.startsWith("video/") || attachment.mimeType.startsWith("audio/")
                                val cached = if (previewable && mediaCache.autoDownloadEnabled) runCatching {
                                    withContext(Dispatchers.IO) {
                                        mediaCache.getCachedOrDownload(url, "${activeSession.userId}:${attachment.storagePath}")
                                    }
                                }.getOrNull() else null
                                val localUrl = cached?.let { Uri.fromFile(it).toString() } ?: url
                                mediaCacheUsage = mediaCache.usageBytes()
                                if (previewable) {
                                    mediaViewerTempFile?.let { withContext(Dispatchers.IO) { mediaCache.deletePlaintextTemp(it) } }
                                    mediaViewerTempFile = cached
                                    mediaViewer = MediaViewerContent(localUrl, attachment.fileName, attachment.mimeType)
                                } else {
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(url), attachment.mimeType)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching { context.startActivity(Intent.createChooser(intent, "Открыть вложение")) }
                                        .onFailure { Toast.makeText(context, "Нет приложения для открытия этого файла", Toast.LENGTH_LONG).show() }
                                }
                            } else Toast.makeText(context, "Не удалось получить файл: ${link.error}", Toast.LENGTH_LONG).show()
                        }
                    },
                    onOpenViewOnce = { message, attachment ->
                        val api = gateway; val active = session; val messageId = message.serverId
                        if (api == null || active == null || messageId.isNullOrBlank()) {
                            Toast.makeText(context, "Одноразовое медиа недоступно.", Toast.LENGTH_LONG).show()
                        } else scope.launch {
                            var acquiredLease: String? = null
                            var openedFile: File? = null
                            try {
                                val claimed = api.claimViewOnceMessage(active, messageId)
                                val claim = claimed.value ?: error(claimed.error ?: "Просмотр уже использован.")
                                acquiredLease = claim.leaseToken
                                val downloaded = api.downloadViewOnceToTempFile(
                                    active, messageId, acquiredLease, attachment.storagePath, attachment.fileName, context.cacheDir
                                )
                                val file = downloaded.value ?: error(downloaded.error ?: "Не удалось загрузить одноразовый файл.")
                                openedFile = file
                                // Open the viewer first and wait for an actual Compose frame. A crash
                                // during claim/download does not burn the view; only a successfully
                                // displayed file is committed by the lease-fenced RPC.
                                viewOnceTempFile?.delete()
                                viewOnceContentPresented = false
                                viewOnceTempFile = file
                                viewOnceViewerActive = true
                                (context as? Activity)?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                                if (claim.status == "claimed") {
                                    pendingViewOnceCompletion = PendingViewOnceCompletion(api, active, messageId, requireNotNull(acquiredLease))
                                    acquiredLease = null // ownership transferred to the viewer lifecycle
                                }
                                mediaViewer = MediaViewerContent(Uri.fromFile(file).toString(), attachment.fileName, attachment.mimeType, ephemeral = true)
                            } catch (error: Exception) {
                                if (acquiredLease != null) {
                                    // A network/download failure must not permanently consume the
                                    // one-time opening. The server releases only this exact lease.
                                    runCatching { api.releaseViewOnceClaim(active, messageId, acquiredLease) }
                                }
                                openedFile?.let { file ->
                                    if (viewOnceTempFile == file) {
                                        mediaViewer = null
                                        finishViewOnceViewer()
                                    } else {
                                        runCatching { file.delete() }
                                    }
                                }
                                if (error is CancellationException) throw error
                                Toast.makeText(context, error.message ?: "Не удалось открыть одноразовое медиа.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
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
                            Text("Каналы Pulse", color = PulseInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы находить каналы и подписываться на них.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.FEED -> if (session != null && gateway != null) {
                        SocialFeedScreen(gateway = gateway, session = session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Социальная лента", color = PulseInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы публиковать записи и видеть ленту.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.MUSIC -> if (session != null && gateway != null) {
                        com.pulse.messenger.music.MusicLibraryScreen(gateway, session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Музыкальная библиотека", color = PulseInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            Text("Войдите в облачный аккаунт, чтобы хранить и синхронизировать личную аудиотеку.", color = PulseMuted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    MainTab.NOTIFICATIONS -> if (session != null && gateway != null) {
                        NotificationCenterScreen(gateway = gateway, session = session)
                    } else {
                        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                            Text("Уведомления", color = PulseInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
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
                    MainTab.PROFILE -> if (showBusinessSuite && gateway != null && session != null) {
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
                        email = session?.email,
                        isCloudAccount = session != null,
                        profile = ownProfile,
                        messagingPrivacy = messagingPrivacy,
                        blockedUsers = blockedUsers,
                        onMessagingPrivacyChange = { next ->
                            messagingPrivacy = next
                            scope.launch {
                                val result = gateway?.updateMessagingPrivacy(session ?: return@launch, next)
                                if (result?.error != null) Toast.makeText(context, "Не удалось сохранить приватность: ${result.error}", Toast.LENGTH_LONG).show()
                            }
                        },
                        onRefreshBlockedUsers = {
                            scope.launch { blockedUsers = gateway?.loadBlockedUsers(session ?: return@launch)?.value.orEmpty() }
                        },
                        onUnblockUser = { user ->
                            scope.launch {
                                val result = gateway?.setUserBlock(session ?: return@launch, user.id, false)
                                if (result?.error == null) blockedUsers = gateway?.loadBlockedUsers(session ?: return@launch)?.value.orEmpty()
                                else Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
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
                                gateway.updatePresence(session, true, online, lastSeen)
                            }
                        },
                        passkeys = passkeys,
                        mfaGateway = gateway,
                        mfaSession = session,
                        onMfaSessionUpdated = { upgraded ->
                            scope.launch {
                                if (SessionRefreshCoordinator.persistSession(sessionStore, upgraded)) {
                                    session = upgraded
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
                                passkeyBusy = true
                                scope.launch {
                                    try {
                                        val result = registerPasskeyWithCredentialManager(api, active)
                                        if (result.value != null) {
                                            passkeys = api.listPasskeys(active).value ?: (passkeys + result.value)
                                            Toast.makeText(context, "Ключ доступа добавлен.", Toast.LENGTH_SHORT).show()
                                        } else Toast.makeText(context, result.error ?: "Не удалось добавить ключ доступа.", Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, error.message ?: "Регистрация ключа отменена или недоступна.", Toast.LENGTH_LONG).show()
                                    } finally { passkeyBusy = false }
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


private data class MediaViewerContent(
    val url: String,
    val title: String,
    val mimeType: String,
    val ephemeral: Boolean = false
)

private data class PendingViewOnceCompletion(
    val gateway: SupabaseGateway,
    val session: SupabaseSession,
    val messageId: String,
    val leaseToken: String
)

@Composable
private fun AttachmentViewerDialog(
    content: MediaViewerContent,
    onDismiss: () -> Unit,
    onContentPresented: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var contentWasPresented by remember(content.url) { mutableStateOf(false) }
    val reportContentPresented: () -> Unit = {
        if (!contentWasPresented) {
            contentWasPresented = true
            onContentPresented()
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, content.ephemeral) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (content.ephemeral && event == androidx.lifecycle.Lifecycle.Event.ON_STOP) onDismiss()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val isImage = content.mimeType.startsWith("image/")
    val player = remember(content.url, content.mimeType) {
        if (isImage) null else ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(content.url))
            prepare()
        }
    }
    DisposableEffect(player, content.url, content.mimeType) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() {
                reportContentPresented()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && content.mimeType.startsWith("audio/")) reportContentPresented()
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            player?.release()
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color(0xFF171927),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        content.title,
                        modifier = Modifier.weight(1f),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = Color.White)
                    }
                }
                if (isImage) {
                    AsyncImage(
                        model = if (content.ephemeral) coil.request.ImageRequest.Builder(context).data(content.url)
                            .memoryCachePolicy(coil.request.CachePolicy.DISABLED).diskCachePolicy(coil.request.CachePolicy.DISABLED)
                            .networkCachePolicy(coil.request.CachePolicy.DISABLED).build() else content.url,
                        contentDescription = content.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(480.dp),
                        onSuccess = { reportContentPresented() }
                    )
                } else {
                    val activePlayer = requireNotNull(player)
                    AndroidView(
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                useController = true
                                this.player = activePlayer
                            }
                        },
                        update = { it.player = activePlayer },
                        modifier = Modifier.fillMaxWidth().height(if (content.mimeType.startsWith("video/")) 320.dp else 150.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelsScreen(gateway: SupabaseGateway, session: SupabaseSession) {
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
            Text(if (selected == null) "Каналы и сообщества" else selected!!.title, modifier = Modifier.weight(1f), color = PulseInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (selected != null) TextButton(onClick = { selected = null; messages = emptyList(); channelMembers = emptyList() }) { Text("Назад") }
        }
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        if (selected == null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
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
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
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
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable {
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
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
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
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Участники · ${channelMembers.size}", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (myChannelRole == "owner" || myChannelRole == "admin") TextButton(onClick = {
                                val active = selected ?: return@TextButton
                                scope.launch { val result = gateway.loadChannelAdminActions(session, active.id); channelAdminActions = result.value.orEmpty(); error = result.error; if (result.value != null) showAdminActionsDialog = true }
                            }) { Text("Журнал") }
                            TextButton(onClick = { val active = selected ?: return@TextButton; scope.launch { val result = gateway.loadChannelMembers(session, active.id); channelMembers = result.value.orEmpty(); error = result.error } }) { Text("Обновить") }
                        }
                        if (channelMembers.isEmpty()) Text("Список участников пока пуст.", color = PulseMuted, fontSize = 12.sp)
                        val myChannelRole = channelMembers.firstOrNull { it.userId == session.userId }?.role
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
private fun FriendHubScreen(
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
            Text("Друзья", color = PulseInk, fontSize = 25.sp, fontWeight = FontWeight.Bold)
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

@Composable
private fun ChatListScreen(
    chats: List<ChatUi>,
    onOpen: (ChatUi) -> Unit,
    onNewChat: () -> Unit,
    onGlobalSearch: () -> Unit,
    userId: String? = null,
    hiddenAccessGranted: Boolean = false,
    onHiddenUnlocked: () -> Unit = {},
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
    val filters = listOf("Все", "Личные", "Группы", "Каналы", "Избранное", "Архив", "Скрытые") + folders
    val visibleChats = if (filter == "Скрытые" && !hiddenUnlocked) emptyList() else organizeChats(chats, filter, search)

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(PulsePrimary),
                contentAlignment = Alignment.Center
            ) { Text("P", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 23.sp) }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("pulse", color = PulseInk, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp)
                Text("Твои люди. Твои разговоры.", color = PulseMuted, fontSize = 11.sp)
            }
            IconButton(onClick = onGlobalSearch) { Icon(Icons.Default.Search, contentDescription = "Поиск по Pulse", tint = PulsePrimary) }
            IconButton(onClick = onNewChat) { Icon(Icons.Default.Edit, contentDescription = "Создать чат", tint = PulsePrimary) }
        }

        OutlinedTextField(
            value = search, onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text("Поиск по чатам", color = PulseMuted) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = PulseMuted) },
            shape = RoundedCornerShape(16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEach { item ->
                val selected = filter == item
                Surface(
                    color = if (selected) PulsePrimary else Color.White,
                    shape = RoundedCornerShape(30.dp),
                    border = if (selected) null else androidx.compose.foundation.BorderStroke(1.dp, PulseLine),
                    modifier = Modifier.clickable {
                        if (item == "Скрытые") {
                            if (userId != null && com.pulse.messenger.security.AppLockStore.isEnabled(context, userId)) {
                                showHiddenPinDialog = true; hiddenPin = ""; hiddenPinError = null
                            } else Toast.makeText(context, "Сначала включите блокировку приложения с PIN в настройках профиля.", Toast.LENGTH_LONG).show()
                        } else { filter = item; hiddenUnlocked = false }
                    }
                ) {
                    Text(item, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        color = if (selected) Color.White else PulseMuted, fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }

        if (filter == "Все" && search.isBlank()) {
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
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 82.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(visibleChats, key = { it.id }) { chat ->
                    ChatListItem(chat = chat, userId = userId, onClick = { onOpen(chat) }, onUpdateSettings = onUpdateSettings)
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
private fun StoryAvatar(name: String, label: String, viewed: Boolean, isAdd: Boolean = false) {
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
private fun ChatListItem(
    chat: ChatUi,
    userId: String?,
    onClick: () -> Unit,
    onUpdateSettings: (ChatUi, Boolean, Boolean, String?, Boolean, Boolean, Boolean) -> Unit
) {
    val itemContext = androidx.compose.ui.platform.LocalContext.current
    var menuExpanded by remember(chat.id) { mutableStateOf(false) }
    var showFolderDialog by remember(chat.id) { mutableStateOf(false) }
    var showVaultActionDialog by remember(chat.id) { mutableStateOf(false) }
    var folderDraft by remember(chat.id, chat.folderName) { mutableStateOf(chat.folderName.orEmpty()) }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White)
            .clickable(onClick = onClick).padding(start = 11.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(chat.initials, size = 53, online = chat.online)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(chat.title, color = PulseInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (chat.pinned) { Spacer(Modifier.width(5.dp)); Text("◆", color = PulseMuted, fontSize = 8.sp) }
                if (chat.favorite) { Spacer(Modifier.width(5.dp)); Icon(Icons.Default.Favorite, contentDescription = "Избранное", tint = PulsePrimary, modifier = Modifier.size(12.dp)) }
                if (chat.muted) { Spacer(Modifier.width(4.dp)); Text("◌", color = PulseMuted, fontSize = 10.sp) }
            }
            Spacer(Modifier.height(4.dp))
            Text(chat.folderName?.let { "$it · ${chat.lastMessage}" } ?: chat.lastMessage, color = PulseMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
            Text(chat.time, color = if (chat.unread > 0) PulsePrimary else PulseMuted, fontSize = 10.sp)
            Spacer(Modifier.height(7.dp))
            if (chat.unread > 0) {
                Box(modifier = Modifier.clip(CircleShape).background(PulsePrimary).padding(horizontal = 7.dp, vertical = 3.dp)) {
                    Text(chat.unread.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            } else if (chat.messages.lastOrNull()?.isMine == true) {
                val status = chat.messages.last().deliveryStatus
                Icon(imageVector = if (status == DeliveryStatus.SENDING || status == DeliveryStatus.SENT) Icons.Default.Done else Icons.Default.DoneAll,
                    contentDescription = when (status) {
                        DeliveryStatus.QUEUED -> "В очереди на отправку"; DeliveryStatus.SENDING -> "Отправляется"
                        DeliveryStatus.SENT -> "Отправлено"; DeliveryStatus.DELIVERED -> "Доставлено"; DeliveryStatus.READ -> "Прочитано"
                    }, tint = if (status == DeliveryStatus.READ) PulsePrimary else PulseMuted, modifier = Modifier.size(15.dp))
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

private fun isRetryableNetworkError(error: String?): Boolean =
    com.pulse.messenger.data.OutboxRetryPolicy.isRetryableNetworkError(error)

private fun PendingTextMessage.toPendingMessageUi(): MessageUi = MessageUi(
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

private fun mergePendingOutbox(chats: List<ChatUi>, pending: List<PendingTextMessage>): List<ChatUi> {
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

private fun mergeMessageWindow(existing: List<MessageUi>, latestPage: List<MessageUi>): List<MessageUi> {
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
private fun ChatScreen(
    chat: ChatUi,
    draftOwnerId: String? = null,
    initialMessageId: String? = null,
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
                modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk) }
                Avatar(chat.initials, size = 42, online = false)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(chat.title, color = PulseInk, fontWeight = FontWeight.Bold, fontSize = 15.sp)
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
    var showRetentionDialog by remember(chat.id) { mutableStateOf(false) }
    var showMutationConflicts by remember(chat.id) { mutableStateOf(false) }
    var visibleMutationConflicts by remember(chat.id) { mutableStateOf(emptyList<PendingChatMutation>()) }
    var showStickerPicker by remember(chat.id) { mutableStateOf(false) }
    var retentionTtlSeconds by remember(chat.id) { mutableStateOf(0L) }
    var retentionStartFrom by remember(chat.id) { mutableStateOf("after_read") }
    var retentionSaving by remember(chat.id) { mutableStateOf(false) }
    var retentionCategory by remember(chat.id) { mutableStateOf("all") }
    var retentionExcludedSenders by remember(chat.id) { mutableStateOf("") }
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
    var draft by remember(chat.id, draftScope) { mutableStateOf("") }
    fun clearComposerDraft() {
        draft = ""
        draftPersistenceScope.launch(Dispatchers.IO) { draftOutbox.deleteDraft(draftScope, chat.id) }
        val api = gateway
        val active = session
        if (api != null && active != null) draftPersistenceScope.launch(Dispatchers.IO) { api.deleteEncryptedChatDraft(active, chat.id) }
    }
    var draftLoaded by remember(chat.id, draftScope) { mutableStateOf(false) }
    var showCloudDraftDialog by remember(chat.id) { mutableStateOf(false) }
    var cloudDraftPassphrase by remember(chat.id) { mutableStateOf("") }
    var cloudDraftBusy by remember(chat.id) { mutableStateOf(false) }
    var draftConflictRemote by remember(chat.id) { mutableStateOf<com.pulse.messenger.data.EncryptedDraftSnapshot?>(null) }
    var draftConflictText by remember(chat.id) { mutableStateOf<String?>(null) }
    var showDraftConflict by remember(chat.id) { mutableStateOf(false) }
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
    var replyTarget by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var actionTarget by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var editTarget by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var editDraft by remember(chat.id) { mutableStateOf("") }
    var isChatSearchOpen by remember(chat.id) { mutableStateOf(false) }
    var showMoreMenu by remember(chat.id) { mutableStateOf(false) }
    var showStickerReactionPicker by remember(chat.id) { mutableStateOf(false) }
    var stickerReactionTarget by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
    var showScheduledMessages by remember(chat.id) { mutableStateOf(false) }
    var showPinnedOnly by remember(chat.id) { mutableStateOf(false) }
    var reportTarget by remember(chat.id) { mutableStateOf<MessageUi?>(null) }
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
            if (message.text.contains(query, ignoreCase = true) ||
                (message.attachment?.fileName?.contains(query, ignoreCase = true) == true)) index else null
        }
    }
    val visibleMessages = remember(chat.messages, showPinnedOnly) {
        if (showPinnedOnly) chat.messages.filter { it.pinned } else chat.messages
    }
    LaunchedEffect(chat.messages.lastOrNull()?.id) {
        if (chat.messages.isNotEmpty() && highlightedMessageId == null) {
            listState.animateScrollToItem(chat.messages.lastIndex + 1)
        }
    }
    LaunchedEffect(pendingReplyServerId, chat.messages) {
        val pendingId = pendingReplyServerId ?: return@LaunchedEffect
        val targetIndex = chat.messages.indexOfFirst { it.serverId == pendingId }
        if (targetIndex >= 0) {
            highlightedMessageId = chat.messages[targetIndex].id
            listState.animateScrollToItem(targetIndex + 1)
            pendingReplyServerId = null
        }
    }
    LaunchedEffect(initialMessageId, chat.id) {
        val targetId = initialMessageId ?: return@LaunchedEffect
        val targetIndex = chat.messages.indexOfFirst { it.serverId == targetId }
        if (targetIndex >= 0) {
            highlightedMessageId = chat.messages[targetIndex].id
            listState.animateScrollToItem(targetIndex + 1)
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
                listState.animateScrollToItem(messageIndex + 1)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(PulseBackground)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk) }
            Avatar(chat.initials, size = 42, online = chat.online)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(chat.title, color = PulseInk, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when { isPeerTyping -> "печатает…"; chat.online -> "в сети"; else -> chat.subtitle },
                    color = if (isPeerTyping || chat.online) PulseGreen else PulseMuted,
                    fontSize = 11.sp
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
            Box {
                IconButton(onClick = { showMoreMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Ещё", tint = PulseMuted) }
                DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                    DropdownMenuItem(text = { Text("Поиск в переписке") }, onClick = { showMoreMenu = false; isChatSearchOpen = true })
                    if (session != null && !chat.isBackupArchive) DropdownMenuItem(text = { Text("Запланированные сообщения") }, onClick = { showMoreMenu = false; showScheduledMessages = true })
                    if (gateway != null && session != null && !chat.isBackupArchive) {
                        DropdownMenuItem(text = { Text("Черновик на других устройствах") }, onClick = { showMoreMenu = false; showCloudDraftDialog = true })
                    }
                    DropdownMenuItem(text = { Text(if (showPinnedOnly) "Все сообщения" else "Закреплённые сообщения") }, onClick = { showMoreMenu = false; showPinnedOnly = !showPinnedOnly })
                    val conflictsCount = mutationOutbox?.mutationConflicts(draftOwnerId.orEmpty())?.count { it.chatId == chat.id } ?: 0
                    DropdownMenuItem(text = { Text("Конфликты синхронизации${if (conflictsCount > 0) " · $conflictsCount" else ""}") }, onClick = {
                        visibleMutationConflicts = mutationOutbox?.mutationConflicts(draftOwnerId.orEmpty())?.filter { it.chatId == chat.id }.orEmpty()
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
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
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
                                                listState.animateScrollToItem(targetIndex + 1)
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
                                    listState.animateScrollToItem(chat.messages.lastIndex + 1)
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
            modifier = Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onAttachment) { Icon(Icons.Default.AttachFile, contentDescription = "Прикрепить", tint = PulseMuted) }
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
                placeholder = { Text("Сообщение…", color = PulseMuted, fontSize = 14.sp) },
                shape = RoundedCornerShape(18.dp),
                singleLine = false,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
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
                modifier = Modifier.size(46.dp),
                shape = CircleShape,
                enabled = !isUploadingAttachment
            ) {
                Icon(
                    when { isRecordingVoice -> Icons.Default.Stop; draft.isNotBlank() -> Icons.Default.Send; else -> Icons.Default.Mic },
                    contentDescription = if (isRecordingVoice) "Остановить запись" else if (draft.isBlank()) "Записать голосовое сообщение" else "Отправить"
                )
            }
        }
    }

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
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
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
                                withContext(Dispatchers.IO) { outbox.enqueueMutation(active.userId, PendingChatMutation(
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

    if (showScheduledMessages && session != null) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: MessageUi,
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
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (message.isMine) Color(0xFFE8EAFE) else Color.White,
            shape = RoundedCornerShape(
                topStart = 17.dp,
                topEnd = 17.dp,
                bottomEnd = if (message.isMine) 5.dp else 17.dp,
                bottomStart = if (message.isMine) 17.dp else 5.dp
            ),
            shadowElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(0.84f).combinedClickable(
                onClick = {},
                onLongClick = { onLongClick(message) }
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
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
                        StickerMessageAsset(gateway, session, message.stickerId)
                    } else {
                        Text(message.text, color = PulseInk, fontSize = 38.sp, modifier = Modifier.padding(vertical = 3.dp))
                    }
                }
                if (message.text.isNotBlank() && message.messageType !in setOf("album", "sticker") && (message.attachment == null || message.text !in setOf("Фотография", "Видео", "Аудио", "Голосовое сообщение", "Файл"))) {
                    if (messageAttachments.isNotEmpty()) Spacer(Modifier.height(7.dp))
                    RichMessageText(message.text, color = PulseInk, fontSize = 14.sp, lineHeight = 19.sp)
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
                    if (message.edited) Text("изменено · ", color = PulseMuted, fontSize = 9.sp)
                    Text(message.time, color = PulseMuted, fontSize = 9.sp)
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
                            tint = if (status == DeliveryStatus.READ) PulsePrimary else PulseMuted,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun retentionLabel(seconds: Long): String = when (seconds) {
    3_600L -> "1 ч"
    86_400L -> "1 д"
    604_800L -> "7 д"
    2_592_000L -> "30 д"
    else -> "выкл."
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
    else -> String.format(Locale.getDefault(), "%.1f МБ", bytes / (1024.0 * 1024.0))
}

@Composable
private fun ContactsScreen(contacts: List<ContactUi>, onOpen: (ContactUi) -> Unit, onCall: (ContactUi) -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text("Контакты", modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 5.dp), color = PulseInk, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Люди, с которыми вы общаетесь", modifier = Modifier.padding(start = 20.dp, bottom = 15.dp), color = PulseMuted, fontSize = 12.sp)
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(contacts, key = { it.name }) { contact ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).clickable { onOpen(contact) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(contact.initials, size = 48, online = contact.online)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(contact.name, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(contact.subtitle, color = PulseMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { onCall(contact) }) { Icon(Icons.Default.Call, contentDescription = "Позвонить", tint = PulsePrimary) }
                }
            }
        }
    }
}

@Composable
private fun CallOverlay(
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
private fun CallsScreen(
    history: List<CallHistoryItem>,
    isCloud: Boolean,
    onCall: (CallHistoryItem) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text("Звонки", modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 5.dp), color = PulseInk, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("История вызовов", modifier = Modifier.padding(start = 20.dp, bottom = 15.dp), color = PulseMuted, fontSize = 12.sp)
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
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(history, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(item.peerName.take(1), size = 48)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.peerName, color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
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

@Composable
private fun ProfileQrDialog(username: String, onDismiss: () -> Unit) {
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

private fun createPulseQrBitmap(payload: String): Bitmap? = runCatching {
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
private fun ProfileScreen(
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

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Профиль", modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 18.dp), color = PulseInk, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(17.dp)) {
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
        SettingToggle(Icons.Default.Notifications, "Уведомления", "Главный переключатель push-уведомлений для всех категорий и устройств", notificationsEnabled, onNotificationsChanged)
        if (isCloudAccount && !pushConfigured) {
            Text("Firebase не настроен: добавьте app/google-services.json для включения push-доставки. Настройки сохраняются в аккаунте, но уведомления не будут приходить до настройки FCM.", color = Color(0xFF9A5A00), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp))
        }
        SettingToggle(Icons.Default.Shield, "Статус «в сети»", "Разрешить видеть, когда вы онлайн", showOnlineStatus) { onPrivacyChanged(it, showLastSeen) }
        SettingToggle(Icons.Default.Person, "Время посещения", "Показывать последнее посещение", showLastSeen) { onPrivacyChanged(showOnlineStatus, it) }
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
                    SettingToggle(Icons.Default.Search, "Поиск по номеру телефона", "Разрешить находить мой профиль по подтверждённому номеру", messagingPrivacy.allowPhoneDiscovery) {
                        onMessagingPrivacyChange(messagingPrivacy.copy(allowPhoneDiscovery = it))
                    }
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
                    Text("Вход без пароля через экранную блокировку или менеджер паролей. Для работы требуется включить экспериментальную функцию Passkeys в Supabase и настроить WebAuthn RP ID/origin для release-подписи.", color = PulseMuted, fontSize = 11.sp)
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
            if (email != null) "Профиль, чаты и сообщения синхронизируются через Supabase." else "Демо-переписка хранится локально на этом устройстве.",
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
private fun SettingToggle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = PulsePrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = PulseMuted, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NewChatDialog(contacts: List<ContactUi>, onDismiss: () -> Unit, onSelect: (ContactUi) -> Unit) {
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
private fun Avatar(initials: String, size: Int, online: Boolean = false) {
    Box(modifier = Modifier.size(size.dp)) {
        Box(
            modifier = Modifier.fillMaxSize().clip(CircleShape).background(avatarColor(initials)),
            contentAlignment = Alignment.Center
        ) {
            Text(initials.take(2), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size / 2.8f).sp)
        }
        if (online) {
            Box(
                modifier = Modifier.size(12.dp).align(Alignment.BottomEnd).clip(CircleShape).background(PulseGreen).border(2.dp, Color.White, CircleShape)
            )
        }
    }
}

private fun avatarColor(seed: String): Color {
    val palette = listOf(
        Color(0xFF8A78D7), Color(0xFFE39B70), Color(0xFF58A9A1),
        Color(0xFF6D8EDB), Color(0xFFD77C9B), Color(0xFF8AAB67),
        Color(0xFFB18A65), Color(0xFF6587A8)
    )
    val index = (seed.hashCode().toLong().and(0x7FFFFFFF) % palette.size).toInt()
    return palette[index]
}


@Composable
private fun GroupActivitiesScreen(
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
                Text("Активности группы", color = PulseInk, fontWeight = FontWeight.Bold)
                Text(chat.title, color = PulseMuted, fontSize = 11.sp)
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
private fun GroupManagementScreen(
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
                Text("Настройки группы", color = PulseInk, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Text("${members.size} участников", color = PulseMuted, fontSize = 11.sp)
            }
            IconButton(onClick = { refreshMembers(); refreshPermissions(); refreshAudit() }) { Icon(Icons.Default.Refresh, contentDescription = "Обновить", tint = PulsePrimary) }
        }
        if (error != null) Text(error.orEmpty(), color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.padding(14.dp))
        if (canManage) {
            Card(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(16.dp),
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
                shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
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
                shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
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

@Composable
private data class SavedGlobalSearch(
    val query: String,
    val fromDate: String?,
    val toDate: String?,
    val author: String,
    val messageType: String,
    val minSizeMb: String,
    val maxSizeMb: String,
    val sortMode: String
)

private fun GlobalSearchScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onClose: () -> Unit,
    onSelect: (GlobalSearchResultUi) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<GlobalSearchResultUi>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(false) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var searchGeneration by remember { mutableStateOf(0) }
    var sortMode by remember { mutableStateOf("relevance") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("Всё") }
    var filtersExpanded by remember { mutableStateOf(false) }
    var fromDate by remember { mutableStateOf<String?>(null) }
    var toDate by remember { mutableStateOf<String?>(null) }
    var authorFilter by remember { mutableStateOf("") }
    var messageTypeFilter by remember { mutableStateOf("") }
    var minFileSizeMb by remember { mutableStateOf("") }
    var maxFileSizeMb by remember { mutableStateOf("") }
    val context = LocalContext.current
    val searchScope = rememberCoroutineScope()
    val searchPrefs = remember(session.userId) {
        context.getSharedPreferences("pulse_global_search_${session.userId}", android.content.Context.MODE_PRIVATE)
    }

    fun readRecentQueries(): List<String> {
        val array = runCatching { JSONArray(searchPrefs.getString("recent_queries", "[]")) }.getOrNull()
            ?: JSONArray()
        return (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { value -> value.isNotBlank() } }
            .distinct().take(12)
    }

    fun readSavedSearches(): List<SavedGlobalSearch> {
        val array = runCatching { JSONArray(searchPrefs.getString("saved_searches", "[]")) }.getOrNull()
            ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val savedQuery = item.optString("query").trim()
            if (savedQuery.isBlank()) return@mapNotNull null
            SavedGlobalSearch(
                query = savedQuery,
                fromDate = item.optString("fromDate").takeIf { it.isNotBlank() && it != "null" },
                toDate = item.optString("toDate").takeIf { it.isNotBlank() && it != "null" },
                author = item.optString("author"),
                messageType = item.optString("messageType"),
                minSizeMb = item.optString("minSizeMb"),
                maxSizeMb = item.optString("maxSizeMb"),
                sortMode = if (item.optString("sortMode") == "newest") "newest" else "relevance"
            )
        }.distinctBy { listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType, it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|") }
            .take(20)
    }

    var recentQueries by remember(session.userId) { mutableStateOf(readRecentQueries()) }
    var savedSearches by remember(session.userId) { mutableStateOf(readSavedSearches()) }
    var savedSearchSyncStatus by remember(session.userId) { mutableStateOf("Синхронизация сохранённых поисков…") }
    var recentSearchSyncStatus by remember(session.userId) { mutableStateOf("Синхронизация истории…") }

    fun persistSavedSearches() {
        val array = JSONArray()
        savedSearches.forEach { saved ->
            array.put(JSONObject()
                .put("query", saved.query)
                .put("fromDate", saved.fromDate ?: JSONObject.NULL)
                .put("toDate", saved.toDate ?: JSONObject.NULL)
                .put("author", saved.author)
                .put("messageType", saved.messageType)
                .put("minSizeMb", saved.minSizeMb)
                .put("maxSizeMb", saved.maxSizeMb)
                .put("sortMode", saved.sortMode))
        }
        searchPrefs.edit().putString("saved_searches", array.toString()).apply()
    }

    fun toCloudSavedSearch(saved: SavedGlobalSearch) = SavedGlobalSearchCloudUi(
        saved.query, saved.fromDate, saved.toDate, saved.author, saved.messageType,
        saved.minSizeMb, saved.maxSizeMb, saved.sortMode
    )

    LaunchedEffect(session.userId) {
        val clearPending = searchPrefs.getBoolean("pending_clear_recent_queries", false)
        if (clearPending) {
            val cleared = gateway.clearRecentGlobalSearches(session)
            if (cleared.isSuccess) searchPrefs.edit().putBoolean("pending_clear_recent_queries", false).apply()
        }
        if (!searchPrefs.getBoolean("pending_clear_recent_queries", false)) {
            val cloudHistory = gateway.listRecentGlobalSearches(session)
            if (cloudHistory.error == null) {
                val localOnly = recentQueries.filterNot { local ->
                    cloudHistory.value.orEmpty().any { it.equals(local, ignoreCase = true) }
                }
                recentQueries = (cloudHistory.value.orEmpty() + localOnly).distinctBy { it.lowercase(Locale.ROOT) }.take(12)
                val historyJson = JSONArray().apply { recentQueries.forEach { put(it) } }
                searchPrefs.edit().putString("recent_queries", historyJson.toString()).apply()
                var failed = false
                localOnly.forEach { local ->
                    if (!gateway.upsertRecentGlobalSearch(session, local).isSuccess) failed = true
                }
                recentSearchSyncStatus = if (failed) "История сохранена локально; часть запросов ожидает синхронизации" else "История синхронизирована"
            } else {
                recentSearchSyncStatus = "Облако недоступно — история хранится на устройстве"
            }
        } else {
            recentSearchSyncStatus = "Ожидается очистка истории в облаке"
        }
    }

    LaunchedEffect(session.userId) {
        val response = gateway.listSavedGlobalSearches(session)
        if (response.error != null) {
            savedSearchSyncStatus = "Облако недоступно — используются локальные поиски"
        } else {
            val pendingArray = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
            val pendingDeleteKeys = (0 until pendingArray.length()).mapNotNull { pendingArray.optString(it).takeIf(String::isNotBlank) }.toMutableSet()
            val fetchedCloud = response.value.orEmpty()
            fetchedCloud.filter { gateway.savedGlobalSearchKey(it) in pendingDeleteKeys }.forEach { deletedPreset ->
                if (gateway.deleteSavedGlobalSearch(session, deletedPreset).isSuccess) {
                    pendingDeleteKeys.remove(gateway.savedGlobalSearchKey(deletedPreset))
                }
            }
            val pendingJson = JSONArray().apply { pendingDeleteKeys.forEach { put(it) } }
            searchPrefs.edit().putString("pending_delete_keys", pendingJson.toString()).apply()
            val remote = fetchedCloud.filter { gateway.savedGlobalSearchKey(it) !in pendingDeleteKeys }.map { cloud ->
                SavedGlobalSearch(cloud.query, cloud.fromDate, cloud.toDate, cloud.author,
                    cloud.messageType, cloud.minSizeMb, cloud.maxSizeMb, cloud.sortMode)
            }
            val remoteKeys = remote.map {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|")
            }.toSet()
            val localOnly = savedSearches.filter {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|") !in remoteKeys
            }
            savedSearches = (remote + localOnly).distinctBy {
                listOf(it.query, it.fromDate, it.toDate, it.author, it.messageType,
                    it.minSizeMb, it.maxSizeMb, it.sortMode).joinToString("|")
            }.take(20)
            persistSavedSearches()
            var uploadFailed = false
            localOnly.forEach { localPreset ->
                if (!gateway.upsertSavedGlobalSearch(session, toCloudSavedSearch(localPreset)).isSuccess) {
                    uploadFailed = true
                }
            }
            savedSearchSyncStatus = if (uploadFailed) "Часть локальных поисков пока не удалось отправить в облако" else
                "Сохранённые поиски синхронизированы"
        }
    }

    fun rememberRecentQuery(value: String) {
        val clean = value.trim()
        if (clean.length < 2) return
        recentQueries = (listOf(clean) + recentQueries.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
        val array = JSONArray()
        recentQueries.forEach { value -> array.put(value) }
        searchPrefs.edit().putString("recent_queries", array.toString()).apply()
        searchScope.launch {
            val result = gateway.upsertRecentGlobalSearch(session, clean)
            recentSearchSyncStatus = if (result.isSuccess) "История синхронизирована" else
                "Запрос сохранён на устройстве; синхронизация повторится позже"
        }
    }

    fun saveCurrentSearch() {
        val clean = query.trim()
        if (clean.length < 2) return
        val preset = SavedGlobalSearch(
            clean, fromDate, toDate, authorFilter.trim(), messageTypeFilter,
            minFileSizeMb, maxFileSizeMb, sortMode
        )
        savedSearches = (listOf(preset) + savedSearches.filterNot {
            it.query == preset.query && it.fromDate == preset.fromDate && it.toDate == preset.toDate &&
                it.author == preset.author && it.messageType == preset.messageType &&
                it.minSizeMb == preset.minSizeMb && it.maxSizeMb == preset.maxSizeMb &&
                it.sortMode == preset.sortMode
        }).take(20)
        persistSavedSearches()
        val presetKey = gateway.savedGlobalSearchKey(toCloudSavedSearch(preset))
        val pendingKeys = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
        val remainingPending = (0 until pendingKeys.length()).map { pendingKeys.optString(it) }.filterNot { it == presetKey }
        searchPrefs.edit().putString("pending_delete_keys", JSONArray(remainingPending).toString()).apply()
        searchScope.launch {
            val cloudResult = gateway.upsertSavedGlobalSearch(session, toCloudSavedSearch(preset))
            savedSearchSyncStatus = if (cloudResult.isSuccess) "Поиск сохранён в облаке" else
                "Сохранено на устройстве; облако недоступно"
        }
    }

    fun applySavedSearch(saved: SavedGlobalSearch) {
        query = saved.query
        fromDate = saved.fromDate
        toDate = saved.toDate
        authorFilter = saved.author
        messageTypeFilter = saved.messageType
        minFileSizeMb = saved.minSizeMb
        maxFileSizeMb = saved.maxSizeMb
        sortMode = saved.sortMode
        filtersExpanded = saved.fromDate != null || saved.toDate != null || saved.author.isNotBlank() ||
            saved.messageType.isNotBlank() || saved.minSizeMb.isNotBlank() || saved.maxSizeMb.isNotBlank()
        filter = "Всё"
    }

    fun removeSavedSearch(saved: SavedGlobalSearch) {
        savedSearches = savedSearches.filterNot { it == saved }
        persistSavedSearches()
        searchScope.launch {
            val cloudSaved = toCloudSavedSearch(saved)
            val cloudResult = gateway.deleteSavedGlobalSearch(session, cloudSaved)
            if (!cloudResult.isSuccess) {
                val pending = runCatching { JSONArray(searchPrefs.getString("pending_delete_keys", "[]")) }.getOrNull() ?: JSONArray()
                val keys = (0 until pending.length()).map { pending.optString(it) }.toMutableSet()
                keys.add(gateway.savedGlobalSearchKey(cloudSaved))
                searchPrefs.edit().putString("pending_delete_keys", JSONArray(keys.toList()).toString()).apply()
            }
            savedSearchSyncStatus = if (cloudResult.isSuccess) "Удалено на всех устройствах" else
                "Удаление сохранено и будет повторено при следующей синхронизации"
        }
    }

    fun openDatePicker(isFromDate: Boolean) {
        val currentDate = if (isFromDate) fromDate else toDate
        val calendar = Calendar.getInstance()
        if (!currentDate.isNullOrBlank()) {
            val parsed = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(currentDate)
            }.getOrNull()
            if (parsed != null) calendar.time = parsed
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val selected = Calendar.getInstance().apply {
                    set(year, month, day, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val value = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(selected.time)
                if (isFromDate) fromDate = value else toDate = value
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun sizeMbToBytes(value: String): Long? {
        if (value.isBlank()) return null
        val mb = value.trim().toLongOrNull() ?: return null
        if (mb < 0 || mb > Long.MAX_VALUE / (1024L * 1024L)) return null
        return mb * 1024L * 1024L
    }

    val minBytes = sizeMbToBytes(minFileSizeMb)
    val maxBytes = sizeMbToBytes(maxFileSizeMb)
    val hasSizeInput = minFileSizeMb.isNotBlank() || maxFileSizeMb.isNotBlank()
    val hasAdvancedFilters = fromDate != null || toDate != null ||
        authorFilter.isNotBlank() || messageTypeFilter.isNotBlank() || hasSizeInput
    val hasInvalidSize = hasSizeInput &&
        ((minFileSizeMb.isNotBlank() && minBytes == null) ||
            (maxFileSizeMb.isNotBlank() && maxBytes == null))
    val invalidSizeRange = minBytes != null && maxBytes != null && minBytes > maxBytes
    val invalidDateRange = fromDate != null && toDate != null && fromDate!! > toDate!!

    LaunchedEffect(
        query, session.userId, fromDate, toDate, authorFilter,
        messageTypeFilter, minFileSizeMb, maxFileSizeMb, sortMode
    ) {
        searchGeneration += 1
        val generation = searchGeneration
        val clean = query.trim()
        loadingMore = false
        hasMore = false
        loadMoreError = null
        if (clean.length < 2) {
            results = emptyList()
            loading = false
            error = null
        } else if (hasInvalidSize || invalidSizeRange || invalidDateRange) {
            results = emptyList()
            loading = false
            error = when {
                hasInvalidSize -> "Укажите размер файла целым неотрицательным числом в МБ."
                invalidSizeRange -> "Минимальный размер не может быть больше максимального."
                else -> "Начальная дата не может быть позже конечной."
            }
        } else {
            delay(350)
            loading = true
            rememberRecentQuery(clean)
            results = emptyList()
            error = null
            val response = gateway.searchEverythingAdvanced(
                session = session,
                query = clean,
                fromDate = fromDate,
                toDate = toDate,
                authorQuery = authorFilter,
                messageType = messageTypeFilter,
                minSizeBytes = minBytes,
                maxSizeBytes = maxBytes,
                sortMode = sortMode,
                pageSize = 51,
                offset = 0
            )
            if (generation == searchGeneration) {
                val fetched = response.value.orEmpty()
                results = fetched.take(50)
                hasMore = fetched.size > 50
                error = response.error
                loading = false
            }
        }
    }

    fun loadMoreResults() {
        if (loading || loadingMore || !hasMore) return
        val generation = searchGeneration
        searchScope.launch {
            loadingMore = true
            loadMoreError = null
            val response = gateway.searchEverythingAdvanced(
                session = session,
                query = query.trim(),
                fromDate = fromDate,
                toDate = toDate,
                authorQuery = authorFilter,
                messageType = messageTypeFilter,
                minSizeBytes = minBytes,
                maxSizeBytes = maxBytes,
                sortMode = sortMode,
                pageSize = 51,
                offset = results.size
            )
            if (generation == searchGeneration) {
                if (response.error != null) {
                    loadMoreError = response.error
                } else {
                    val fetched = response.value.orEmpty()
                    val nextPage = fetched.take(50)
                    results = (results + nextPage).distinctBy { "${it.type}:${it.id}" }
                    hasMore = fetched.size > 50
                }
                loadingMore = false
            }
        }
    }

    val filters = listOf("Всё", "Сообщения", "Вложения", "Чаты", "Лента", "Каналы", "Люди")
    val filtered = results.filter { item ->
        when (filter) {
            "Сообщения" -> item.type == "message"
            "Вложения" -> item.type == "message_attachment"
            "Чаты" -> item.type == "chat"
            "Лента" -> item.type == "social_post"
            "Каналы" -> item.type == "channel" || item.type == "channel_message"
            "Люди" -> item.type == "profile"
            else -> true
        }
    }
    val messageTypeOptions = listOf(
        "" to "Любой тип",
        "text" to "Текст",
        "image" to "Фото",
        "video" to "Видео",
        "audio" to "Аудио",
        "file" to "Файл",
        "voice" to "Голосовое",
        "system" to "Системное"
    )

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = PulseInk)
            }
            Text("Поиск по Pulse", color = PulseInk, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Сообщения, файлы, люди, каналы…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotBlank()) IconButton(onClick = { query = "" }) {
                    Icon(Icons.Default.Close, contentDescription = "Очистить")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
        Text(
            "Операторы: from:@имя · after:ГГГГ-ММ-ДД · before:ГГГГ-ММ-ДД · type:photo · in:\"Название чата\"",
            color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filters.forEach { option ->
                Surface(
                    color = if (filter == option) PulsePrimary else Color.White,
                    shape = RoundedCornerShape(24.dp),
                    border = if (filter == option) null else androidx.compose.foundation.BorderStroke(1.dp, PulseLine),
                    modifier = Modifier.clickable { filter = option }
                ) {
                    Text(option, color = if (filter == option) Color.White else PulseMuted,
                        fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }


        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Сортировка", color = PulseMuted, fontSize = 12.sp)
            listOf("relevance" to "По релевантности", "newest" to "Сначала новые").forEach { (value, label) ->
                Surface(
                    color = if (sortMode == value) PulsePrimary else Color(0xFFF4F6FA),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.clickable { sortMode = value }
                ) {
                    Text(
                        label,
                        color = if (sortMode == value) Color.White else PulseMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { saveCurrentSearch() },
                enabled = query.trim().length >= 2
            ) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Сохранить", fontSize = 11.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { filtersExpanded = !filtersExpanded }) {
                Text(if (filtersExpanded) "Скрыть фильтры" else "Дополнительные фильтры")
            }
            if (hasAdvancedFilters) {
                TextButton(onClick = {
                    fromDate = null
                    toDate = null
                    authorFilter = ""
                    messageTypeFilter = ""
                    minFileSizeMb = ""
                    maxFileSizeMb = ""
                }) {
                    Text("Сбросить")
                }
            }
        }

        if (filtersExpanded) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Период", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { openDatePicker(true) }) {
                            Text(fromDate?.let { "С: $it" } ?: "С даты")
                        }
                        TextButton(onClick = { openDatePicker(false) }) {
                            Text(toDate?.let { "По: $it" } ?: "По дату")
                        }
                    }

                    OutlinedTextField(
                        value = authorFilter,
                        onValueChange = { authorFilter = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Автор (имя или username)") },
                        placeholder = { Text("Например, @alex") },
                        shape = RoundedCornerShape(12.dp)
                    )

                    Text(
                        "Тип сообщения",
                        color = PulseInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        messageTypeOptions.forEach { (value, label) ->
                            Surface(
                                color = if (messageTypeFilter == value) PulsePrimary else Color(0xFFF4F6FA),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.clickable { messageTypeFilter = value }
                            ) {
                                Text(
                                    label,
                                    color = if (messageTypeFilter == value) Color.White else PulseMuted,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Text(
                        "Размер вложения, МБ",
                        color = PulseInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = minFileSizeMb,
                            onValueChange = { minFileSizeMb = it.filter { char -> char.isDigit() } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("От") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp)
                        )
                        OutlinedTextField(
                            value = maxFileSizeMb,
                            onValueChange = { maxFileSizeMb = it.filter { char -> char.isDigit() } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("До") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                    Text(
                        "Дополнительные фильтры применяются к сообщениям и вложениям.",
                        color = PulseMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }

        when {
            query.trim().length < 2 -> Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Введите минимум два символа для поиска.", color = PulseMuted, fontSize = 13.sp)
                Text(savedSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                if (savedSearches.isNotEmpty()) {
                    Text("Сохранённые поиски", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(savedSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                    savedSearches.forEach { saved ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().clickable { applySavedSearch(saved) }.padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(saved.query, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    val details = buildList {
                                        if (saved.author.isNotBlank()) add("Автор: ${saved.author}")
                                        if (saved.fromDate != null || saved.toDate != null) add("${saved.fromDate ?: "…"} — ${saved.toDate ?: "…"}")
                                        if (saved.messageType.isNotBlank()) add("Тип: ${saved.messageType}")
                                        if (saved.minSizeMb.isNotBlank() || saved.maxSizeMb.isNotBlank()) add("Размер: ${saved.minSizeMb.ifBlank { "0" }}–${saved.maxSizeMb.ifBlank { "∞" }} МБ")
                                        add(if (saved.sortMode == "newest") "Сначала новые" else "По релевантности")
                                    }.joinToString(" · ")
                                    Text(details, color = PulseMuted, fontSize = 10.sp, maxLines = 2)
                                }
                                IconButton(onClick = { removeSavedSearch(saved) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Удалить сохранённый поиск", tint = PulseMuted)
                                }
                            }
                        }
                    }
                }
                if (recentQueries.isNotEmpty()) {
                    Text("Недавние запросы", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    recentQueries.forEach { recent ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { query = recent }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(18.dp))
                            Text(recent, color = PulseInk, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 10.dp))
                            Icon(Icons.Default.NorthWest, contentDescription = "Повторить поиск", tint = PulseMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(recentSearchSyncStatus, color = PulseMuted, fontSize = 10.sp)
                    TextButton(onClick = {
                        recentQueries = emptyList()
                        searchPrefs.edit().remove("recent_queries").putBoolean("pending_clear_recent_queries", true).apply()
                        searchScope.launch {
                            val cleared = gateway.clearRecentGlobalSearches(session)
                            if (cleared.isSuccess) {
                                searchPrefs.edit().putBoolean("pending_clear_recent_queries", false).apply()
                                recentSearchSyncStatus = "История очищена на всех устройствах"
                            } else {
                                recentSearchSyncStatus = "История очищена здесь; очистка облака будет повторена при следующем входе"
                            }
                        }
                    }) { Text("Очистить историю на всех устройствах") }
                }
            }
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            error != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(error.orEmpty(), color = Color(0xFFB3261E), fontSize = 13.sp)
            }
            filtered.isEmpty() && !hasMore -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    if (results.isEmpty()) "Ничего не найдено." else "В этой категории результатов нет.",
                    color = PulseMuted,
                    fontSize = 13.sp
                )
            }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (filtered.isEmpty()) {
                    item(key = "empty_page_category") {
                        Text(
                            "В этой странице нет результатов выбранной категории. Можно загрузить следующую.",
                            color = PulseMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)
                        )
                    }
                }
                items(filtered, key = { "${it.type}:${it.id}" }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(item) },
                        shape = RoundedCornerShape(15.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xFFEAF0FF)),
                                contentAlignment = Alignment.Center) {
                                Icon(
                                    when (item.type) {
                                        "message", "chat" -> Icons.Default.Chat
                                        "message_attachment" -> Icons.Default.AttachFile
                                        "social_post" -> Icons.Default.Forum
                                        "channel", "channel_message" -> Icons.Default.Groups
                                        else -> Icons.Default.Person
                                    },
                                    contentDescription = null, tint = PulsePrimary
                                )
                            }
                            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                                Text(item.title, color = PulseInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(item.subtitle, color = PulseMuted, fontSize = 11.sp)
                                if (item.preview.isNotBlank()) Text(item.preview, color = PulseInk,
                                    fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = PulseMuted)
                        }
                    }
                }
                item(key = "search_pagination_footer") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Загружено результатов: ${results.size}", color = PulseMuted, fontSize = 11.sp)
                        if (loadMoreError != null) {
                            Text(loadMoreError.orEmpty(), color = Color(0xFFB3261E), fontSize = 11.sp)
                        }
                        if (hasMore) {
                            TextButton(
                                onClick = { loadMoreResults() },
                                enabled = !loadingMore
                            ) {
                                if (loadingMore) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("Загрузить ещё")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationCenterScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession
) {
    var notifications by remember(session.userId) { mutableStateOf<List<AppNotificationUi>>(emptyList()) }
    var preferences by remember(session.userId) { mutableStateOf<List<NotificationPreferenceUi>>(emptyList()) }
    var showPreferences by remember(session.userId) { mutableStateOf(false) }
    var editingDeliveryPreference by remember(session.userId) { mutableStateOf<NotificationPreferenceUi?>(null) }
    var savingDeliveryPreference by remember(session.userId) { mutableStateOf(false) }
    var quietHours by remember(session.userId) { mutableStateOf(NotificationQuietHoursUi()) }
    var savingQuietHours by remember(session.userId) { mutableStateOf(false) }
    var loadingQuietHours by remember(session.userId) { mutableStateOf(false) }
    var showQuietHoursDetails by remember(session.userId) { mutableStateOf(false) }
    val context = LocalContext.current
    var loading by remember(session.userId) { mutableStateOf(true) }
    var error by remember(session.userId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        loading = true
        val result = gateway.loadNotifications(session)
        notifications = result.value.orEmpty()
        error = result.error
        loading = false
    }

    LaunchedEffect(session.userId) {
        NotificationQuietHours.readCache(context, session.userId)?.let { quietHours = it }
        refresh()
        val prefs = gateway.loadNotificationPreferences(session)
        preferences = prefs.value.orEmpty()
        if (prefs.error != null) error = prefs.error
        loadingQuietHours = true
        val quietResult = gateway.loadNotificationQuietHours(session)
        quietResult.value?.let {
            quietHours = it
            NotificationQuietHours.cache(context, session.userId, it)
        }
        if (quietResult.error != null) error = quietResult.error
        loadingQuietHours = false
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Уведомления", color = PulseInk, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                val unread = notifications.count { !it.isRead }
                Text(if (unread == 0) "Все события просмотрены" else "$unread непрочитанных", color = PulseMuted, fontSize = 12.sp)
            }
            IconButton(onClick = {
                val opening = !showPreferences
                showPreferences = opening
                if (opening) scope.launch {
                    val latestPreferences = gateway.loadNotificationPreferences(session)
                    latestPreferences.value?.let { preferences = it }
                    if (latestPreferences.error != null) error = latestPreferences.error
                    loadingQuietHours = true
                    val latestQuietHours = gateway.loadNotificationQuietHours(session)
                    latestQuietHours.value?.let {
                        quietHours = it
                        NotificationQuietHours.cache(context, session.userId, it)
                    }
                    if (latestQuietHours.error != null) error = latestQuietHours.error
                    loadingQuietHours = false
                }
            }) {
                Icon(Icons.Default.Settings, contentDescription = "Настройки уведомлений")
            }
            TextButton(
                enabled = notifications.any { !it.isRead },
                onClick = {
                    scope.launch {
                        val result = gateway.markAllNotificationsRead(session)
                        if (result.value == true) refresh() else error = result.error
                    }
                }
            ) { Text("Прочитать всё") }
            IconButton(onClick = { scope.launch { refresh() } }) {
                Icon(Icons.Default.Notifications, contentDescription = "Обновить")
            }
        }
        if (showPreferences) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("Какие события показывать", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    val labels = mapOf(
                        "new_message" to ("Новые сообщения" to "Push-уведомления о сообщениях в личных и групповых чатах"),
                        "message_mention" to ("Упоминания в группах" to "Когда участник упоминает вас через @username"),
                        "incoming_call" to ("Входящие звонки" to "Уведомления о входящих аудио- и видеозвонках"),
                        "social_comment" to ("Комментарии" to "Когда кто-то комментирует вашу публикацию"),
                        "social_like" to ("Отметки «Нравится»" to "Реакции на ваши публикации"),
                        "friend_request" to ("Заявки в друзья" to "Новые входящие заявки"),
                        "channel_post" to ("Публикации каналов" to "Новые записи в каналах, на которые вы подписаны")
                    )
                    val categoryOrder = listOf("new_message", "message_mention", "incoming_call", "social_comment", "social_like", "friend_request", "channel_post")
                    preferences.sortedBy { categoryOrder.indexOf(it.eventType).let { index -> if (index < 0) Int.MAX_VALUE else index } }.forEach { preference ->
                        val label = labels[preference.eventType]
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(label?.first ?: preference.eventType, color = PulseInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(label?.second.orEmpty(), color = PulseMuted, fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Switch(
                                    checked = preference.enabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            val result = gateway.setNotificationPreference(session, preference.eventType, enabled)
                                            if (result.value == true) {
                                                preferences = preferences.map { if (it.eventType == preference.eventType) it.copy(enabled = enabled) else it }
                                            } else error = result.error
                                        }
                                    }
                                )
                                TextButton(
                                    onClick = { editingDeliveryPreference = preference },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                ) { Text("Звук · вибрация · важность", fontSize = 10.sp) }
                            }
                        }
                    }
                    Text("Настройки категорий и параметры звука синхронизируются между устройствами. Android также позволяет отдельно переопределить канал уведомлений в системных настройках.", color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        if (showPreferences) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Не беспокоить", color = PulseInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Автоматически скрывать push в выбранные часы", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(
                            checked = quietHours.enabled,
                            enabled = !loadingQuietHours && !savingQuietHours,
                            onCheckedChange = { quietHours = quietHours.copy(enabled = it) }
                        )
                    }
                    TextButton(
                        onClick = { showQuietHoursDetails = !showQuietHoursDetails },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                    ) { Text(if (showQuietHoursDetails) "Свернуть настройки" else "Настроить расписание", fontSize = 11.sp) }
                    if (showQuietHoursDetails) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Начало", color = PulseMuted, fontSize = 10.sp)
                            TextButton(
                                enabled = !savingQuietHours,
                                onClick = {
                                    val parts = quietHours.startTime.split(":")
                                    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 22
                                    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                    TimePickerDialog(context, { _, h, m -> quietHours = quietHours.copy(startTime = "%02d:%02d".format(Locale.ROOT, h, m)) }, hour, minute, true).show()
                                }
                            ) { Text(quietHours.startTime, color = PulsePrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Окончание", color = PulseMuted, fontSize = 10.sp)
                            TextButton(
                                enabled = !savingQuietHours,
                                onClick = {
                                    val parts = quietHours.endTime.split(":")
                                    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
                                    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                    TimePickerDialog(context, { _, h, m -> quietHours = quietHours.copy(endTime = "%02d:%02d".format(Locale.ROOT, h, m)) }, hour, minute, true).show()
                                }
                            ) { Text(quietHours.endTime, color = PulsePrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    Text("Дни недели", color = PulseInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    val dayOptions = listOf("Пн" to 1, "Вт" to 2, "Ср" to 4, "Чт" to 8, "Пт" to 16, "Сб" to 32, "Вс" to 64)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        dayOptions.forEach { (label, bit) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Checkbox(
                                    checked = (quietHours.daysMask and bit) != 0,
                                    enabled = !savingQuietHours,
                                    onCheckedChange = { checked -> quietHours = quietHours.copy(daysMask = if (checked) quietHours.daysMask or bit else quietHours.daysMask and bit.inv()) }
                                )
                                Text(label, color = PulseMuted, fontSize = 9.sp)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Разрешать входящие звонки", color = PulseInk, fontSize = 12.sp)
                            Text("Звонки не будут заглушаться расписанием", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(checked = quietHours.allowCalls, enabled = !savingQuietHours, onCheckedChange = { quietHours = quietHours.copy(allowCalls = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Разрешать важные уведомления", color = PulseInk, fontSize = 12.sp)
                            Text("Пропускать категории с высокой важностью", color = PulseMuted, fontSize = 10.sp)
                        }
                        Switch(checked = quietHours.allowHighPriority, enabled = !savingQuietHours, onCheckedChange = { quietHours = quietHours.copy(allowHighPriority = it) })
                    }
                    Text("При сохранении используется часовой пояс этого устройства. Расписание синхронизируется с ним между устройствами и поддерживает переход через полночь.", color = PulseMuted, fontSize = 10.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            enabled = !savingQuietHours && !loadingQuietHours,
                            onClick = {
                                if (quietHours.daysMask == 0) {
                                    error = "Выберите хотя бы один день недели."
                                } else if (quietHours.startTime == quietHours.endTime) {
                                    error = "Время начала и окончания не должно совпадать."
                                } else {
                                    savingQuietHours = true
                                    val updated = quietHours.copy(timeZone = TimeZone.getDefault().id)
                                    quietHours = updated
                                    NotificationQuietHours.cache(context, session.userId, updated)
                                    scope.launch {
                                        val result = gateway.setNotificationQuietHours(session, updated)
                                        if (result.value == true) {
                                            quietHours = updated
                                            error = null
                                        } else {
                                            error = "Настройки сохранены на этом устройстве, но не синхронизированы: ${result.error ?: "ошибка сервера"}"
                                        }
                                        savingQuietHours = false
                                    }
                                }
                            }
                        ) { Text(if (savingQuietHours) "Сохранение…" else "Сохранить расписание") }
                    }
                }
            }
        }
        editingDeliveryPreference?.let { initialPreference ->
            var soundEnabled by remember(initialPreference.eventType) { mutableStateOf(initialPreference.soundEnabled) }
            var vibrationEnabled by remember(initialPreference.eventType) { mutableStateOf(initialPreference.vibrationEnabled) }
            var importance by remember(initialPreference.eventType) { mutableStateOf(initialPreference.importance.coerceIn(1, 3)) }
            val categoryTitle = when (initialPreference.eventType) {
                "new_message" -> "Новые сообщения"
                "message_mention" -> "Упоминания в группах"
                "incoming_call" -> "Входящие звонки"
                "social_comment" -> "Комментарии"
                "social_like" -> "Отметки «Нравится»"
                "friend_request" -> "Заявки в друзья"
                "channel_post" -> "Публикации каналов"
                else -> initialPreference.eventType
            }
            AlertDialog(
                onDismissRequest = { if (!savingDeliveryPreference) editingDeliveryPreference = null },
                title = { Text("Параметры: $categoryTitle") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Звуковой сигнал", modifier = Modifier.weight(1f), color = PulseInk)
                            Checkbox(checked = soundEnabled, onCheckedChange = { soundEnabled = it })
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Вибрация", modifier = Modifier.weight(1f), color = PulseInk)
                            Checkbox(checked = vibrationEnabled, onCheckedChange = { vibrationEnabled = it })
                        }
                        Text("Важность уведомления", color = PulseInk, fontWeight = FontWeight.SemiBold)
                        listOf(1 to "Низкая", 2 to "Обычная", 3 to "Высокая").forEach { (value, label) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { importance = value },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = importance == value, onClick = { importance = value })
                                Text(label, color = PulseInk, fontSize = 13.sp)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !savingDeliveryPreference,
                        onClick = {
                            savingDeliveryPreference = true
                            scope.launch {
                                val result = gateway.setNotificationDeliveryPreference(
                                    session, initialPreference.eventType, soundEnabled, vibrationEnabled, importance
                                )
                                if (result.value == true) {
                                    preferences = preferences.map {
                                        if (it.eventType == initialPreference.eventType) it.copy(
                                            soundEnabled = soundEnabled,
                                            vibrationEnabled = vibrationEnabled,
                                            importance = importance
                                        ) else it
                                    }
                                    editingDeliveryPreference = null
                                } else {
                                    error = result.error
                                }
                                savingDeliveryPreference = false
                            }
                        }
                    ) { Text(if (savingDeliveryPreference) "Сохранение…" else "Сохранить") }
                },
                dismissButton = {
                    TextButton(enabled = !savingDeliveryPreference, onClick = { editingDeliveryPreference = null }) {
                        Text("Отмена")
                    }
                }
            )
        }
        error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp)) }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            notifications.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = PulseMuted, modifier = Modifier.size(42.dp))
                    Text("Пока нет уведомлений", color = PulseInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    Text("Здесь появятся заявки в друзья, упоминания, реакции и события каналов.", color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(notifications, key = { it.id }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = if (item.isRead) Color.White else Color(0xFFEAF1FF))
                    ) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(if (item.isRead) Color(0xFFF0F2F7) else Color(0xFFDCE7FF)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when (item.type) {
                                        "social_like" -> Icons.Default.Favorite
                                        "social_comment" -> Icons.Default.ChatBubbleOutline
                                        "friend_request" -> Icons.Default.Person
                                        "channel_post" -> Icons.Default.Groups
                                        "message_mention" -> Icons.Default.AlternateEmail
                                        else -> Icons.Default.Notifications
                                    },
                                    contentDescription = null,
                                    tint = PulsePrimary
                                )
                            }
                            Column(Modifier.weight(1f).padding(start = 11.dp).clickable {
                                if (!item.isRead) scope.launch {
                                    val result = gateway.markNotificationRead(session, item.id)
                                    if (result.value == true) notifications = notifications.map { if (it.id == item.id) it.copy(isRead = true) else it }
                                    else error = result.error
                                }
                            }) {
                                Text(item.title, color = PulseInk, fontWeight = if (item.isRead) FontWeight.Medium else FontWeight.Bold, fontSize = 13.sp)
                                if (item.body.isNotBlank()) Text(item.body, color = PulseMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                                Text(item.createdAt.replace("T", " ").take(16), color = PulseMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
                            }
                            if (!item.isRead) {
                                Box(Modifier.padding(end = 4.dp).size(7.dp).clip(CircleShape).background(PulsePrimary))
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val result = gateway.deleteNotification(session, item.id)
                                    if (result.value == true) notifications = notifications.filterNot { it.id == item.id }
                                    else error = result.error
                                }
                            }) { Icon(Icons.Default.Close, contentDescription = "Удалить уведомление", tint = PulseMuted) }
                        }
                    }
                }
            }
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
