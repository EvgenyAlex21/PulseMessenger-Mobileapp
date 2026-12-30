package com.pulse.messenger.calls

import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.SurfaceViewRenderer

internal data class ActiveCallUi(
    val id: String,
    val peerUserId: String,
    val peerName: String,
    val isVideo: Boolean,
    val incoming: Boolean,
    val statusText: String,
    val microphoneEnabled: Boolean = true,
    val cameraEnabled: Boolean = true,
    val remoteVideoAvailable: Boolean = false,
    val isScreenSharing: Boolean = false,
    val startedAtMillis: Long = System.currentTimeMillis()
)

/** Coordinates the database signaling rows and the peer-to-peer WebRTC engine. */
internal class CallController(
    context: Context,
    private val gateway: SupabaseGateway,
    private val session: SupabaseSession,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    var activeCall by mutableStateOf<ActiveCallUi?>(null)
        private set

    private var engine: WebRtcCallClient? = null
    private var incomingWatchJob: Job? = null
    private var signalingJob: Job? = null
    private var lastSignalCursor = 0L
    @Volatile private var preferredIncomingCallId: String? = null

    fun startListening(preferredCallId: String? = null) {
        if (!preferredCallId.isNullOrBlank()) preferredIncomingCallId = preferredCallId
        if (incomingWatchJob?.isActive == true) return
        incomingWatchJob = scope.launch {
            while (isActive) {
                if (activeCall == null) {
                    val result = gateway.findIncomingCall(session, preferredIncomingCallId)
                    val incoming = result.value
                    if (incoming != null && incoming.status == "ringing") {
                        preferredIncomingCallId = null
                        val callerName = gateway.loadProfilePreview(session, incoming.callerId).value?.displayName ?: "Входящий вызов"
                        activeCall = ActiveCallUi(
                            id = incoming.id,
                            peerUserId = incoming.callerId,
                            peerName = callerName,
                            isVideo = incoming.callType == "video",
                            incoming = true,
                            statusText = if (incoming.callType == "video") "Входящий видеозвонок" else "Входящий аудиозвонок"
                        )
                    }
                }
                delay(1800)
            }
        }
    }

    fun startOutgoing(peerUserId: String, peerName: String, isVideo: Boolean) {
        if (activeCall != null) return
        scope.launch {
            val created = gateway.createCallSession(session, peerUserId, if (isVideo) "video" else "audio")
            val row = created.value
            if (row == null) {
                setStatus("Не удалось начать вызов: ${created.error ?: "ошибка сервера"}")
                return@launch
            }
            activeCall = ActiveCallUi(
                id = row.id,
                peerUserId = peerUserId,
                peerName = peerName,
                isVideo = isVideo,
                incoming = false,
                statusText = "Вызов…"
            )
            configureAudio(isVideo)
            if (!createEngine(isVideo, peerUserId, row.id)) {
                gateway.updateCallSession(session, row.id, status = "ended")
                return@launch
            }
            PulseCallForegroundService.start(appContext, isVideo)
            engine?.createOffer(
                onCreated = { sdp ->
                    scope.launch {
                        val updated = gateway.updateCallSession(session, row.id, offerSdp = sdp)
                        if (updated.error != null) {
                            setStatus("Не удалось отправить предложение: ${updated.error}")
                            finishLocal()
                        } else {
                            activeCall = activeCall?.copy(statusText = "Ожидание ответа…")
                            startSignalingLoop(row.id, peerUserId, isCaller = true)
                        }
                    }
                },
                onError = { error -> mainHandler.post { setStatus("Ошибка WebRTC: $error"); scope.launch { gateway.updateCallSession(session, row.id, status = "ended"); finishLocal() } } }
            )
        }
    }

    fun acceptIncoming() {
        val current = activeCall ?: return
        if (!current.incoming) return
        cancelCallNotification(current.id)
        scope.launch {
            activeCall = current.copy(statusText = "Подключаемся…")
            var call = gateway.getCallSession(session, current.id).value
            var attempts = 0
            while (call?.offerSdp.isNullOrBlank() && attempts < 12) {
                delay(700)
                call = gateway.getCallSession(session, current.id).value
                attempts++
            }
            val offer = call?.offerSdp
            if (offer.isNullOrBlank()) {
                setStatus("Не удалось получить данные входящего вызова.")
                declineIncoming()
                return@launch
            }
            val status = gateway.updateCallSession(session, current.id, status = "accepted")
            if (status.error != null) {
                setStatus("Не удалось принять вызов: ${status.error}")
                finishLocal()
                return@launch
            }
            configureAudio(current.isVideo)
            if (!createEngine(current.isVideo, current.peerUserId, current.id)) {
                gateway.updateCallSession(session, current.id, status = "ended")
                return@launch
            }
            PulseCallForegroundService.start(appContext, current.isVideo)
            engine?.acceptOffer(
                offerSdp = offer,
                onAnswerCreated = { sdp ->
                    scope.launch {
                        val result = gateway.updateCallSession(session, current.id, answerSdp = sdp)
                        if (result.error != null) {
                            setStatus("Не удалось отправить ответ: ${result.error}")
                            finishLocal()
                        } else {
                            activeCall = activeCall?.copy(statusText = "Соединяем…", incoming = false)
                            startSignalingLoop(current.id, current.peerUserId, isCaller = false)
                        }
                    }
                },
                onError = { error -> mainHandler.post { setStatus("Ошибка WebRTC: $error"); scope.launch { gateway.updateCallSession(session, current.id, status = "ended"); finishLocal() } } }
            )
        }
    }

    fun declineIncoming() {
        val current = activeCall ?: return
        if (!current.incoming) return
        cancelCallNotification(current.id)
        scope.launch {
            gateway.updateCallSession(session, current.id, status = "rejected")
            finishLocal()
        }
    }

    fun hangUp() {
        val current = activeCall ?: return
        cancelCallNotification(current.id)
        scope.launch {
            gateway.updateCallSession(session, current.id, status = "ended")
            finishLocal()
        }
    }

    fun toggleMicrophone() {
        val current = activeCall ?: return
        val next = !current.microphoneEnabled
        engine?.setMicrophoneEnabled(next)
        activeCall = current.copy(microphoneEnabled = next)
    }

    fun toggleCamera() {
        val current = activeCall ?: return
        if (!current.isVideo) return
        val next = !current.cameraEnabled
        engine?.setCameraEnabled(next)
        activeCall = current.copy(cameraEnabled = next)
    }

    fun startScreenShare(permissionData: Intent): Boolean {
        val current = activeCall ?: return false
        if (!current.isVideo || current.incoming) return false
        PulseCallForegroundService.enableScreenProjection(
            appContext,
            onReady = {
                val started = engine?.startScreenShare(permissionData) == true
                if (started) activeCall = activeCall?.copy(isScreenSharing = true)
                else {
                    PulseCallForegroundService.start(appContext, video = true, screen = false)
                    setStatus("Не удалось запустить захват экрана")
                }
            },
            onError = { error ->
                setStatus("Демонстрация экрана недоступна: $error")
                PulseCallForegroundService.start(appContext, video = true, screen = false)
            }
        )
        return true
    }

    fun stopScreenShare() {
        val current = activeCall ?: return
        if (engine?.stopScreenShare() == true) {
            activeCall = current.copy(isScreenSharing = false)
            PulseCallForegroundService.start(appContext, current.isVideo, screen = false)
        }
    }

    fun bindRemoteRenderer(renderer: SurfaceViewRenderer) {
        engine?.bindRemoteRenderer(renderer)
    }

    fun unbindRemoteRenderer(renderer: SurfaceViewRenderer) {
        engine?.unbindRemoteRenderer(renderer)
    }

    private suspend fun createEngine(isVideo: Boolean, peerUserId: String, callId: String): Boolean {
        return try {
            engine?.close()
            val turn = if (BuildConfig.WEBRTC_TURN_URL.isNotBlank()) gateway.fetchTurnCredentials(session).value else null
            engine = WebRtcCallClient(
                context = appContext,
                videoEnabled = isVideo,
                stunUrl = BuildConfig.WEBRTC_STUN_URL,
                turnUrl = turn?.urls?.firstOrNull().orEmpty(),
                turnUsername = turn?.username.orEmpty(),
                turnCredential = turn?.credential.orEmpty(),
                onIceCandidate = { candidate: IceCandidate ->
                    scope.launch {
                        gateway.sendCallIceCandidate(
                            session, callId, peerUserId, candidate.sdp,
                            candidate.sdpMid, candidate.sdpMLineIndex
                        )
                    }
                },
                onConnectionState = { message ->
                    mainHandler.post { activeCall = activeCall?.copy(statusText = message) }
                },
                onRemoteVideo = {
                    mainHandler.post { activeCall = activeCall?.copy(remoteVideoAvailable = true) }
                },
                onScreenShareStopped = {
                    mainHandler.post {
                        engine?.restoreCameraAfterScreenShare()
                        activeCall = activeCall?.copy(isScreenSharing = false)
                        activeCall?.let { PulseCallForegroundService.start(appContext, it.isVideo, screen = false) }
                    }
                }
            )
            true
        } catch (error: Exception) {
            setStatus("Не удалось инициализировать WebRTC: ${error.message ?: "ошибка"}")
            finishLocal()
            false
        }
    }

    private fun startSignalingLoop(callId: String, peerUserId: String, isCaller: Boolean) {
        signalingJob?.cancel()
        lastSignalCursor = 0L
        signalingJob = scope.launch {
            var answerApplied = !isCaller
            var answerApplying = false
            val startedAt = System.currentTimeMillis()
            while (isActive && activeCall?.id == callId) {
                val stateResult = gateway.getCallSession(session, callId)
                val call = stateResult.value
                if (call != null) {
                    when (call.status) {
                        "rejected" -> { setStatus("Вызов отклонён"); finishLocal(); return@launch }
                        "ended", "missed" -> { setStatus("Звонок завершён"); finishLocal(); return@launch }
                        "accepted" -> if (activeCall?.statusText == "Ожидание ответа…") {
                            activeCall = activeCall?.copy(statusText = "Соединяем…")
                        }
                    }
                    if (isCaller && !answerApplied && !answerApplying && !call.answerSdp.isNullOrBlank()) {
                        answerApplying = true
                        engine?.applyAnswer(
                            call.answerSdp,
                            onApplied = { mainHandler.post { answerApplied = true; answerApplying = false } },
                            onError = { error -> mainHandler.post { setStatus("Ошибка ответа WebRTC: $error"); answerApplying = false } }
                        )
                    }
                }

                // ICE candidates are applied only after the remote SDP is installed.
                if (answerApplied) {
                    val candidates = gateway.loadCallIceCandidates(session, callId, lastSignalCursor).value.orEmpty()
                    candidates.forEach { candidate ->
                        engine?.addRemoteCandidate(candidate.candidate, candidate.sdpMid, candidate.sdpMLineIndex)
                        lastSignalCursor = maxOf(lastSignalCursor, candidate.id)
                    }
                }

                if (isCaller && call?.status == "ringing" && System.currentTimeMillis() - startedAt > 55_000L) {
                    gateway.updateCallSession(session, callId, status = "missed")
                    setStatus("Нет ответа")
                    finishLocal()
                    return@launch
                }
                delay(900)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureAudio(video: Boolean) {
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = video
        }
    }

    private fun setStatus(message: String) {
        activeCall = activeCall?.copy(statusText = message)
    }

    private fun cancelCallNotification(callId: String) {
        runCatching {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(callId.hashCode())
        }
    }

    @Suppress("DEPRECATION")
    private fun finishLocal() {
        activeCall?.id?.let(::cancelCallNotification)
        signalingJob?.cancel()
        signalingJob = null
        engine?.close()
        engine = null
        PulseCallForegroundService.stop(appContext)
        runCatching {
            audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        }
        activeCall = null
    }

    @Suppress("DEPRECATION")
    fun dispose() {
        incomingWatchJob?.cancel()
        signalingJob?.cancel()
        engine?.close()
        engine = null
        PulseCallForegroundService.stop(appContext)
        runCatching {
            audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }
}
