package com.pulse.messenger.calls

import com.pulse.messenger.cloud.*

import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.classifyCallQuality
import com.pulse.messenger.data.CallQualityBand
import com.pulse.messenger.data.CallQualityRecoveryPolicy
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
    val audioRouteLabel: String = "Авто",
    val qualityLabel: String = "",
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
    private val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkWasLost = false
    @Volatile private var callInitiator = false

    var activeCall by mutableStateOf<ActiveCallUi?>(null)
        private set

    private var engine: WebRtcCallClient? = null
    private var incomingWatchJob: Job? = null
    private var signalingJob: Job? = null
    private var qualitySamplingJob: Job? = null
    private var automaticRecoveryAttempts = 0
    private var lastAutomaticRecoveryAt = 0L
    private var turnRelayAvailable = false
    private var relayFallbackAttempted = false
    private val qualityRecoveryPolicy = CallQualityRecoveryPolicy()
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
        callInitiator = true
        automaticRecoveryAttempts = 0
        lastAutomaticRecoveryAt = 0L
        turnRelayAvailable = false
        relayFallbackAttempted = false
        qualityRecoveryPolicy.reset()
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
        callInitiator = false
        automaticRecoveryAttempts = 0
        lastAutomaticRecoveryAt = 0L
        turnRelayAvailable = false
        relayFallbackAttempted = false
        qualityRecoveryPolicy.reset()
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
            // Credentials are issued by the server; do not gate TURN on a static
            // URL compiled into the APK. The server may return several URI fallbacks.
            val turnResult = gateway.fetchTurnCredentials(session)
            val turn = turnResult.value
            turnRelayAvailable = turn != null && turn.urls.isNotEmpty() && turn.username.isNotBlank() && turn.credential.isNotBlank()
            relayFallbackAttempted = false
            if (!turnRelayAvailable) {
                setStatus("TURN relay не настроен или недоступен. Сначала пробуем прямое WebRTC-соединение; при ограниченной сети звонок может не подключиться. ${turnResult.error.orEmpty()}")
            }
            engine = WebRtcCallClient(
                context = appContext,
                videoEnabled = isVideo,
                stunUrl = BuildConfig.WEBRTC_STUN_URL,
                turnUrls = turn?.urls.orEmpty(),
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
                    mainHandler.post {
                        activeCall = activeCall?.copy(statusText = message)
                        when {
                            message == "Соединение установлено" || message == "Связь восстановлена" -> automaticRecoveryAttempts = 0
                            message.startsWith("Связь прервана") || message.startsWith("Не удалось установить соединение") ->
                                requestAutomaticIceRecovery(callId, peerUserId)
                        }
                    }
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
            startCallQualitySampling(callId)
            var answerApplied = !isCaller
            var answerApplying = false
            var lastNegotiationIdSeen = 0L
            val startedAt = System.currentTimeMillis()
            var lastHeartbeatAttemptAt = 0L
            while (isActive && activeCall?.id == callId) {
                val heartbeatNow = System.currentTimeMillis()
                if (heartbeatNow - lastHeartbeatAttemptAt >= 20_000L) {
                    lastHeartbeatAttemptAt = heartbeatNow
                    val heartbeat = gateway.heartbeatCallSession(session, callId)
                    if (heartbeat.error == "Сеанс звонка завершён или потерял участника.") {
                        setStatus("Сервер завершил сеанс звонка. Подключитесь повторно.")
                        finishLocal()
                        return@launch
                    } else if (heartbeat.error != null) {
                        setStatus("Восстанавливаем связь с сервером звонка…")
                    }
                }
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

                val negotiationEvents = gateway.loadCallNegotiationEvents(session, callId, lastNegotiationIdSeen).value.orEmpty()
                negotiationEvents.forEach { event ->
                    lastNegotiationIdSeen = maxOf(lastNegotiationIdSeen, event.id)
                    when {
                        event.eventType == "relay_restart_request" && isCaller -> {
                            if (!relayFallbackAttempted) {
                                relayFallbackAttempted = true
                                refreshTurnAndRestart(callId, peerUserId, event.negotiationId)
                            }
                        }
                        event.eventType == "restart_request" && isCaller -> createRestartOffer(callId, peerUserId, event.negotiationId)
                        event.eventType == "offer" && !isCaller && !event.sdp.isNullOrBlank() -> {
                            engine?.acceptRenegotiationOffer(
                                event.sdp,
                                onAnswerCreated = { answer ->
                                    scope.launch {
                                        val sent = gateway.sendCallNegotiationEvent(session, callId, peerUserId, "answer", event.negotiationId, answer)
                                        if (sent.error != null) setStatus("Не удалось подтвердить восстановление: ${sent.error}")
                                    }
                                },
                                onError = { error -> mainHandler.post { setStatus("Не удалось применить новое соединение: $error") } }
                            )
                        }
                        event.eventType == "answer" && isCaller && !event.sdp.isNullOrBlank() -> {
                            engine?.applyRenegotiationAnswer(
                                event.sdp,
                                onApplied = { mainHandler.post { setStatus("Связь восстановлена") } },
                                onError = { error -> mainHandler.post { setStatus("Не удалось завершить восстановление: $error") } }
                            )
                        }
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

    private fun startCallQualitySampling(callId: String) {
        qualitySamplingJob?.cancel()
        qualitySamplingJob = scope.launch {
            // A 15-second cadence is sufficient for quality trends and bounds telemetry volume.
            while (isActive && activeCall?.id == callId) {
                engine?.collectQualitySnapshot { snapshot ->
                    if (snapshot != null) scope.launch {
                        val current = activeCall?.takeIf { it.id == callId } ?: return@launch
                        val band = classifyCallQuality(snapshot.rttMs, snapshot.jitterMs, snapshot.packetLossPercent)
                        val qualityName = when (band) {
                            CallQualityBand.EXCELLENT -> "Отличное"
                            CallQualityBand.GOOD -> "Хорошее"
                            CallQualityBand.POOR -> "Низкое"
                            CallQualityBand.CRITICAL -> "Критическое"
                            CallQualityBand.UNKNOWN -> "Оценивается"
                        }
                        val details = listOfNotNull(
                            snapshot.rttMs?.let { "RTT ${it} мс" },
                            snapshot.packetLossPercent?.let { "потери ${"%.1f".format(java.util.Locale.US, it)}%" }
                        ).joinToString(" · ")
                        activeCall = current.copy(qualityLabel = "Качество: $qualityName${if (details.isBlank()) "" else " · $details"} · ${if (snapshot.transport == "turn") "TURN" else "P2P"}")
                        gateway.recordCallQualitySample(session, callId, snapshot)
                        if (qualityRecoveryPolicy.observe(band, System.currentTimeMillis())) {
                            requestAutomaticIceRecovery(callId, current.peerUserId)
                        } else if (qualityRecoveryPolicy.hasReachedLimit() && band in setOf(CallQualityBand.POOR, CallQualityBand.CRITICAL)) {
                            requestRelayFallback(callId, current.peerUserId)
                        }
                    }
                }
                delay(15_000L)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureAudio(video: Boolean) {
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val outputs = availableCommunicationOutputs()
                val preferred = outputs.firstOrNull { it.type == if (video) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    ?: outputs.firstOrNull()
                if (preferred != null) audioManager.setCommunicationDevice(preferred)
                activeCall = activeCall?.copy(audioRouteLabel = preferred?.let(::audioDeviceLabel) ?: "Авто")
            } else {
                audioManager.isSpeakerphoneOn = video
                activeCall = activeCall?.copy(audioRouteLabel = if (video) "Динамик" else "Телефон / гарнитура")
            }
        }
        registerNetworkCallback()
    }

    /** Cycles through Android's currently available call outputs, including Bluetooth and wired headsets. */
    @Suppress("DEPRECATION")
    fun cycleAudioRoute() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val outputs = availableCommunicationOutputs()
                if (outputs.isEmpty()) return
                val selectedId = audioManager.communicationDevice?.id
                val selectedIndex = outputs.indexOfFirst { it.id == selectedId }
                val next = outputs[(selectedIndex + 1).mod(outputs.size)]
                if (audioManager.setCommunicationDevice(next)) activeCall = activeCall?.copy(audioRouteLabel = audioDeviceLabel(next))
                else setStatus("Android не разрешил переключить аудиоустройство")
            } else {
                val nextSpeaker = !audioManager.isSpeakerphoneOn
                audioManager.isSpeakerphoneOn = nextSpeaker
                activeCall = activeCall?.copy(audioRouteLabel = if (nextSpeaker) "Динамик" else "Телефон / гарнитура")
                // Android < 12 owns Bluetooth routing for communication mode; the system
                // selects a paired headset when it is connected and authorized.
            }
        }.onFailure { setStatus("Не удалось переключить звук: ${it.message ?: "ошибка"}") }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun availableCommunicationOutputs(): List<AudioDeviceInfo> = audioManager.availableCommunicationDevices.filter { device ->
        device.type in setOf(
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID
        )
    }

    private fun audioDeviceLabel(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Телефон"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Динамик"
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Проводная гарнитура"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-гарнитура"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
        AudioDeviceInfo.TYPE_HEARING_AID -> "Слуховое устройство"
        else -> device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Аудиоустройство"
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                networkWasLost = true
                mainHandler.post { setStatus("Сеть изменилась или временно недоступна. Проверяем маршрут…") }
                // A default-network handover can report onAvailable(new) before onLost(old).
                // Debounce and query activeNetwork instead of treating every old-network loss as outage.
                scope.launch {
                    delay(1_500L)
                    if (networkWasLost && activeCall != null && connectivityManager.activeNetwork != null) {
                        networkWasLost = false
                        restartAfterNetworkChange()
                    }
                }
            }
            override fun onAvailable(network: Network) {
                if (!networkWasLost || activeCall == null) return
                networkWasLost = false
                restartAfterNetworkChange()
            }
        }
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }
    }

    private fun restartAfterNetworkChange() {
        val call = activeCall ?: return
        requestAutomaticIceRecovery(call.id, call.peerUserId, networkHandover = true)
    }

    /** Bounded ICE restart policy avoids an uncontrolled restart loop on persistently bad networks. */
    private fun requestAutomaticIceRecovery(callId: String, peerUserId: String, networkHandover: Boolean = false) {
        if (activeCall?.id != callId) return
        val now = System.currentTimeMillis()
        if (now - lastAutomaticRecoveryAt < 12_000L) return
        if (automaticRecoveryAttempts >= 3) {
            requestRelayFallback(callId, peerUserId)
            return
        }
        lastAutomaticRecoveryAt = now
        automaticRecoveryAttempts++
        val attempt = automaticRecoveryAttempts
        scope.launch {
            delay(if (networkHandover) 1_000L else 1_500L * attempt)
            if (activeCall?.id != callId) return@launch
            setStatus("Восстанавливаем соединение (попытка $attempt/3)…")
            val negotiationId = java.util.UUID.randomUUID().toString()
            if (callInitiator) createRestartOffer(callId, peerUserId, negotiationId)
            else {
                val request = gateway.sendCallNegotiationEvent(session, callId, peerUserId, "restart_request", negotiationId)
                if (request.error != null) setStatus("Не удалось запросить восстановление: ${request.error}")
            }
        }
    }

    private fun requestRelayFallback(callId: String, peerUserId: String) {
        if (activeCall?.id != callId || relayFallbackAttempted) return
        relayFallbackAttempted = true
        val negotiationId = java.util.UUID.randomUUID().toString()
        if (callInitiator) {
            refreshTurnAndRestart(callId, peerUserId, negotiationId)
        } else {
            setStatus("Запрашиваем у собеседника переключение на TURN relay…")
            scope.launch {
                val request = gateway.sendCallNegotiationEvent(session, callId, peerUserId, "relay_restart_request", negotiationId)
                if (request.error != null) setStatus("Не удалось запросить TURN relay: ${request.error}")
            }
        }
    }

    /** Refreshes expiring coturn credentials immediately before enabling relay-only ICE. */
    private fun refreshTurnAndRestart(callId: String, peerUserId: String, negotiationId: String) {
        scope.launch {
            val result = gateway.fetchTurnCredentials(session)
            val credentials = result.value
            if (credentials == null) {
                turnRelayAvailable = false
                setStatus("TURN relay недоступен. Проверьте TURN_URLS, TURN_SHARED_SECRET и работу Edge Function. ${result.error.orEmpty()}")
                return@launch
            }
            val updated = engine?.updateTurnServers(credentials.urls, credentials.username, credentials.credential) == true
            turnRelayAvailable = updated
            if (!updated || engine?.preferRelayTransport() != true) {
                setStatus("Не удалось обновить TURN relay на устройстве. Проверьте TURN URI и сетевую доступность coturn.")
                return@launch
            }
            setStatus("Прямое соединение нестабильно. Переключаемся на TURN relay…")
            createRestartOffer(callId, peerUserId, negotiationId)
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        networkCallback = null
        networkWasLost = false
    }

    private fun createRestartOffer(callId: String, peerUserId: String, negotiationId: String) {
        if (activeCall?.id != callId || !callInitiator) return
        setStatus("Восстанавливаем ICE-соединение…")
        engine?.createIceRestartOffer(
            onCreated = { sdp ->
                scope.launch {
                    val sent = gateway.sendCallNegotiationEvent(session, callId, peerUserId, "offer", negotiationId, sdp)
                    if (sent.error != null) setStatus("Не удалось отправить предложение восстановления: ${sent.error}")
                }
            },
            onError = { error -> mainHandler.post { setStatus("Ошибка ICE restart: $error") } }
        )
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
        qualitySamplingJob?.cancel()
        qualitySamplingJob = null
        automaticRecoveryAttempts = 0
        lastAutomaticRecoveryAt = 0L
        turnRelayAvailable = false
        relayFallbackAttempted = false
        qualityRecoveryPolicy.reset()
        engine?.close()
        engine = null
        PulseCallForegroundService.stop(appContext)
        unregisterNetworkCallback()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audioManager.clearCommunicationDevice()
            else audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        }
        activeCall = null
    }

    @Suppress("DEPRECATION")
    fun dispose() {
        incomingWatchJob?.cancel()
        signalingJob?.cancel()
        qualitySamplingJob?.cancel()
        qualitySamplingJob = null
        automaticRecoveryAttempts = 0
        lastAutomaticRecoveryAt = 0L
        turnRelayAvailable = false
        relayFallbackAttempted = false
        qualityRecoveryPolicy.reset()
        engine?.close()
        engine = null
        PulseCallForegroundService.stop(appContext)
        unregisterNetworkCallback()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audioManager.clearCommunicationDevice()
            else audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }
}
