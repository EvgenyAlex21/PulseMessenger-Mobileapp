package com.pulse.messenger

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.MainTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import okhttp3.WebSocket

/**
 * Cloud account side effects are isolated from MessengerApp's large UI/state function.
 * Keeping these effects in a separate composable gives the Kotlin FIR analyzer smaller,
 * independent control-flow graphs while preserving the original Compose effect keys.
 */
@Composable
internal fun MessengerCloudAccountEffects(
    context: Context,
    session: SupabaseSession?,
    gateway: SupabaseGateway?,
    currentTab: MainTab,
    scope: CoroutineScope,
    masterNotificationsEnabledState: MutableState<Boolean>,
    showOnlineStatusState: MutableState<Boolean>,
    showLastSeenState: MutableState<Boolean>,
    privacyLoadedState: MutableState<Boolean>,
    ownProfileState: MutableState<CloudUserProfile?>,
    messagingPrivacyState: MutableState<MessagingPrivacyUi>,
    blockedUsersState: MutableState<List<BlockedUserUi>>,
    phoneMatchesState: MutableState<List<FriendUi>>,
    passkeysState: MutableState<List<PasskeyUi>>,
    passkeyRefreshRevision: Int,
    authSessionsState: MutableState<List<AuthSessionUi>>,
    authSessionsErrorState: MutableState<String?>,
    authSessionsBusyState: MutableState<Boolean>,
    authSessionsRefreshRevision: Int,
    deviceProofsState: MutableState<List<DeviceProofUi>>,
    deviceProofsErrorState: MutableState<String?>,
    deviceProofsBusyState: MutableState<Boolean>,
    deviceProofsRefreshRevision: Int,
    activeChatSocketState: MutableState<WebSocket?>,
    ghostDoNotPublishOnline: Boolean = false,
    onSignOut: (() -> Unit)?
) {
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(session?.userId, BuildConfig.FCM_CONFIGURED) {
        val active = session
        val api = gateway
        if (active != null && api != null && BuildConfig.FCM_CONFIGURED) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            runCatching {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                    // The callback can arrive after this effect has left composition. The
                    // captured session/api are immutable references from this effect run.
                    scope.launch {
                        val registered = api.registerPushToken(active, token)
                        val error = registered.error
                        if (error != null) {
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
        val api = gateway
        if (active != null && api != null) {
            val master = api.loadNotificationsMasterEnabled(active)
            val setting = master.value
            if (setting != null) {
                masterNotificationsEnabledState.value = setting.enabled
                com.pulse.messenger.push.NotificationSettingsCache.cacheServerMasterEnabled(
                    context, active.userId, setting.enabled, setting.updatedAtEpochMs
                )
            }

            privacyLoadedState.value = false
            val settings = api.loadPrivacySettings(active).value
            if (settings != null) {
                showOnlineStatusState.value = settings.showOnlineStatus
                showLastSeenState.value = settings.showLastSeen
            }
            privacyLoadedState.value = true
        }
    }

    LaunchedEffect(session?.userId) {
        ownProfileState.value = null
        val active = session ?: return@LaunchedEffect
        val api = gateway
        val profileResult = api?.loadOwnProfile(active)
        ownProfileState.value = profileResult?.value
        val error = profileResult?.error
        if (error != null) {
            Toast.makeText(context, "Не удалось загрузить профиль: $error", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(session?.userId) {
        val active = session ?: return@LaunchedEffect
        val api = gateway ?: return@LaunchedEffect
        val privacyResult = api.loadMessagingPrivacy(active)
        messagingPrivacyState.value = privacyResult.value ?: MessagingPrivacyUi()
        blockedUsersState.value = api.loadBlockedUsers(active).value.orEmpty()
        phoneMatchesState.value = emptyList()
    }

    LaunchedEffect(session?.userId, currentTab, passkeyRefreshRevision) {
        val active = session
        val api = gateway
        if (active != null && api != null && currentTab == MainTab.PROFILE) {
            val result = api.listPasskeys(active)
            val passkeys = result.value
            if (passkeys != null) passkeysState.value = passkeys
            val error = result.error
            if (error != null) {
                Toast.makeText(context, "Не удалось загрузить ключи доступа: $error", Toast.LENGTH_LONG).show()
            }
        } else if (active == null) {
            passkeysState.value = emptyList()
        }
    }

    LaunchedEffect(session?.userId, currentTab, authSessionsRefreshRevision) {
        val active = session
        val api = gateway
        if (active != null && api != null && currentTab == MainTab.PROFILE) {
            authSessionsBusyState.value = true
            val result = api.listAuthSessions(active)
            val sessions = result.value
            if (sessions != null) {
                authSessionsState.value = sessions
                authSessionsErrorState.value = null
            }
            val error = result.error
            if (error != null) {
                authSessionsErrorState.value = error
                Toast.makeText(
                    context,
                    "Не удалось загрузить активные сеансы: $error. Проверьте применение миграции auth_session_management.",
                    Toast.LENGTH_LONG
                ).show()
            }
            authSessionsBusyState.value = false
        } else if (active == null) {
            authSessionsState.value = emptyList()
            authSessionsErrorState.value = null
        }
    }

    LaunchedEffect(session?.userId, currentTab, deviceProofsRefreshRevision) {
        val active = session
        val api = gateway
        if (active != null && api != null && currentTab == MainTab.PROFILE) {
            deviceProofsBusyState.value = true
            val currentDeviceId = runCatching {
                com.pulse.messenger.security.DeviceProofKeyStore(context).installationId()
            }.getOrNull()
            if (currentDeviceId == null) {
                deviceProofsErrorState.value = "Не удалось безопасно определить текущую установку; действия отзыва отключены."
            } else {
                val result = api.listDeviceProofs(active, currentDeviceId)
                val proofs = result.value
                if (proofs != null) {
                    deviceProofsState.value = proofs
                    deviceProofsErrorState.value = null
                }
                val error = result.error
                if (error != null) deviceProofsErrorState.value = error
            }
            deviceProofsBusyState.value = false
        } else if (active == null) {
            deviceProofsState.value = emptyList()
            deviceProofsErrorState.value = null
        }
    }

    LaunchedEffect(session?.sessionId) {
        val active = session ?: return@LaunchedEffect
        val api = gateway ?: return@LaunchedEffect
        val installationId = runCatching {
            com.pulse.messenger.security.DeviceProofKeyStore(context).installationId()
        }.getOrNull() ?: return@LaunchedEffect

        var transientFailures = 0
        while (true) {
            val proofs = api.listDeviceProofs(active, installationId)
            val proof = proofs.value?.firstOrNull { it.isCurrent && it.status == "active" }
            if (proof == null) {
                if (proofs.error == null) {
                    activeChatSocketState.value?.close(4001, "device proof revoked")
                    activeChatSocketState.value = null
                    onSignOut?.invoke()
                    break
                }
                transientFailures++
            } else {
                val heartbeat = api.touchLinkedDevice(active, proof.id)
                when {
                    heartbeat.value == true -> transientFailures = 0
                    heartbeat.value == false -> {
                        activeChatSocketState.value?.close(4001, "linked device revoked")
                        activeChatSocketState.value = null
                        onSignOut?.invoke()
                        break
                    }
                    heartbeat.statusCode == 401 || heartbeat.statusCode == 403 -> {
                        activeChatSocketState.value?.close(4001, "linked device authorization revoked")
                        activeChatSocketState.value = null
                        onSignOut?.invoke()
                        break
                    }
                    else -> transientFailures++
                }
            }

            // Do not keep a potentially revoked Realtime socket alive during a prolonged
            // inability to verify the device. Retry the auth check, but close live streams.
            if (transientFailures >= 3) {
                activeChatSocketState.value?.close(4002, "linked device status cannot be verified")
                activeChatSocketState.value = null
            }
            delay(30_000L)
        }
    }

    LaunchedEffect(session?.userId, privacyLoadedState.value, showOnlineStatusState.value, showLastSeenState.value, ghostDoNotPublishOnline) {
        val active = session
        val api = gateway
        if (active != null && api != null && privacyLoadedState.value) {
            while (true) {
                api.updatePresence(
                    active,
                    !ghostDoNotPublishOnline,
                    showOnlineStatusState.value && !ghostDoNotPublishOnline,
                    showLastSeenState.value
                )
                delay(45_000L)
            }
        }
    }
}
