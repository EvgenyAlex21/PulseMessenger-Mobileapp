package com.pulse.messenger.calls


import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.RtpTransceiver
import org.webrtc.StatsObserver
import org.webrtc.StatsReport
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A small 1:1 WebRTC peer client. Signaling (SDP/ICE) is intentionally delegated
 * to CallController/SupabaseGateway; media packets are sent peer-to-peer.
 */
data class WebRtcQualitySnapshot(
    val connectionState: String,
    val transport: String,
    val rttMs: Int?,
    val jitterMs: Int?,
    val packetLossPercent: Double?,
    val bitrateKbps: Int?,
    val videoFps: Double?
)

class WebRtcCallClient(
    context: Context,
    private val videoEnabled: Boolean,
    private val stunUrl: String,
    private val turnUrls: List<String>,
    private val turnUsername: String,
    private val turnCredential: String,
    private val onIceCandidate: (IceCandidate) -> Unit,
    private val onConnectionState: (String) -> Unit,
    private val onRemoteVideo: (VideoTrack) -> Unit,
    private val onScreenShareStopped: () -> Unit = {}
) : PeerConnection.Observer {
    private val appContext = context.applicationContext
    private val disposed = AtomicBoolean(false)
    private val eglBase: EglBase
    private val factory: PeerConnectionFactory
    private val peerConnection: PeerConnection
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var screenCaptureActive = false
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var remoteVideoTrack: VideoTrack? = null
    @Volatile private var remoteDescriptionReady = false
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private val configuredIceServers = mutableListOf<PeerConnection.IceServer>()
    @Volatile private var relayOnlyTransport = false
    @Volatile private var lastConnectionState = "new"

    init {
        synchronized(INIT_LOCK) {
            if (!factoryInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                factoryInitialized = true
            }
        }
        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()

        configuredIceServers += PeerConnection.IceServer.builder(stunUrl.ifBlank { "stun:stun.l.google.com:19302" })
            .createIceServer()
        // Keep every TURN URI returned by the credential service. Providers often
        // return UDP/TCP/TLS alternatives; using only the first silently removes
        // fallback transports on restrictive networks.
        turnUrls.filter { it.isNotBlank() }.distinct().forEach { uri ->
            configuredIceServers += PeerConnection.IceServer.builder(uri)
                .setUsername(turnUsername)
                .setPassword(turnCredential)
                .createIceServer()
        }
        val rtcConfig = buildRtcConfiguration(relayOnly = false)
        peerConnection = factory.createPeerConnection(rtcConfig, this)
            ?: error("WebRTC не удалось создать PeerConnection")

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("pulse-audio", audioSource).apply { setEnabled(true) }
        peerConnection.addTrack(audioTrack, listOf("pulse-stream"))

        if (videoEnabled) createCameraTrack()
    }

    private fun buildRtcConfiguration(relayOnly: Boolean): PeerConnection.RTCConfiguration =
        PeerConnection.RTCConfiguration(configuredIceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = if (relayOnly) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
        }

    /** Replaces short-lived TURN credentials while retaining the configured STUN server. */
    fun updateTurnServers(urls: List<String>, username: String, credential: String): Boolean {
        if (disposed.get() || urls.isEmpty() || username.isBlank() || credential.isBlank()) return false
        return runCatching {
            val refreshed = mutableListOf<PeerConnection.IceServer>()
            configuredIceServers.firstOrNull()?.let(refreshed::add)
            urls.filter { it.startsWith("turn:") || it.startsWith("turns:") }.distinct().forEach { uri ->
                refreshed += PeerConnection.IceServer.builder(uri)
                    .setUsername(username)
                    .setPassword(credential)
                    .createIceServer()
            }
            if (refreshed.size <= 1) return false
            val config = PeerConnection.RTCConfiguration(refreshed).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
                iceTransportsType = if (relayOnlyTransport) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
            }
            val accepted = peerConnection.setConfiguration(config)
            if (accepted) {
                configuredIceServers.clear()
                configuredIceServers.addAll(refreshed)
            }
            accepted
        }.getOrDefault(false)
    }

    /** Switches ICE to TURN-only before a new ICE-restart offer. Returns false when TURN is absent. */
    fun preferRelayTransport(): Boolean {
        if (disposed.get() || configuredIceServers.size <= 1) return false
        return runCatching {
            val accepted = peerConnection.setConfiguration(buildRtcConfiguration(relayOnly = true))
            if (accepted) relayOnlyTransport = true
            accepted
        }.getOrDefault(false)
    }

    fun isUsingRelayOnlyPolicy(): Boolean = relayOnlyTransport

    private fun createCameraTrack() {
        val enumerator = Camera2Enumerator(appContext)
        val frontCamera = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
        val backCamera = enumerator.deviceNames.firstOrNull { enumerator.isBackFacing(it) }
        val cameraName = frontCamera ?: backCamera ?: return
        val capturer = enumerator.createCapturer(cameraName, null) ?: return
        replaceVideoCapturer(capturer, "PulseCameraCapture")
    }

    private fun replaceVideoCapturer(capturer: VideoCapturer, threadName: String) {
        releaseVideoCapturer()
        val source = factory.createVideoSource(false)
        val textureHelper = SurfaceTextureHelper.create(threadName, eglBase.eglBaseContext)
        try {
            capturer.initialize(textureHelper, appContext, source.capturerObserver)
            capturer.startCapture(1280, 720, if (capturer is ScreenCapturerAndroid) 15 else 24)
            val track = factory.createVideoTrack(
                if (capturer is ScreenCapturerAndroid) "pulse-screen" else "pulse-camera",
                source
            ).apply { setEnabled(true) }
            val sender = videoSender
            if (sender == null) {
                videoSender = peerConnection.addTrack(track, listOf("pulse-stream"))
                    ?: error("Не удалось добавить видеодорожку WebRTC")
            } else if (!sender.setTrack(track, false)) {
                error("Не удалось переключить видеодорожку WebRTC")
            }
            videoSource = source
            surfaceTextureHelper = textureHelper
            videoCapturer = capturer
            videoTrack = track
        } catch (error: Exception) {
            runCatching { capturer.stopCapture() }
            runCatching { capturer.dispose() }
            runCatching { textureHelper.dispose() }
            runCatching { source.dispose() }
            throw error
        }
    }

    private fun releaseVideoCapturer() {
        runCatching { videoSender?.setTrack(null, false) }
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        videoCapturer = null
        videoTrack = null
        videoSource = null
        surfaceTextureHelper = null
    }

    /** Starts an Android MediaProjection capture and replaces the outgoing camera track. */
    fun startScreenShare(permissionData: Intent): Boolean {
        if (disposed.get() || !videoEnabled || screenCaptureActive) return false
        return runCatching {
            val capturer = ScreenCapturerAndroid(permissionData, object : MediaProjection.Callback() {
                override fun onStop() {
                    val wasActive = screenCaptureActive
                    screenCaptureActive = false
                    if (wasActive) onScreenShareStopped()
                }
            })
            replaceVideoCapturer(capturer, "PulseScreenCapture")
            screenCaptureActive = true
            true
        }.getOrElse {
            Log.e(TAG, "Could not start screen sharing", it)
            false
        }
    }

    fun stopScreenShare(): Boolean {
        if (!screenCaptureActive || disposed.get()) return false
        screenCaptureActive = false
        return restoreCameraAfterScreenShare()
    }

    fun restoreCameraAfterScreenShare(): Boolean {
        if (disposed.get()) return false
        return runCatching {
            releaseVideoCapturer()
            createCameraTrack()
            videoCapturer != null
        }.getOrDefault(false)
    }

    fun createOffer(onCreated: (String) -> Unit, onError: (String) -> Unit) {
        if (disposed.get()) return
        peerConnection.createOffer(sdpObserver(
            onCreate = { description ->
                peerConnection.setLocalDescription(sdpObserver(
                    onSet = { onCreated(description.description) },
                    onFailure = onError
                ), description)
            },
            onFailure = onError
        ), MediaConstraints())
    }

    /** Creates an SDP offer that explicitly requests an ICE restart on the existing peer. */
    fun createIceRestartOffer(onCreated: (String) -> Unit, onError: (String) -> Unit) {
        if (disposed.get()) return
        remoteDescriptionReady = false
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        peerConnection.createOffer(sdpObserver(
            onCreate = { description ->
                peerConnection.setLocalDescription(sdpObserver(
                    onSet = { onCreated(description.description) },
                    onFailure = onError
                ), description)
            },
            onFailure = onError
        ), constraints)
    }

    /** Applies a remote ICE-restart offer and returns the matching answer. */
    fun acceptRenegotiationOffer(offerSdp: String, onAnswerCreated: (String) -> Unit, onError: (String) -> Unit) {
        if (disposed.get()) return
        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        remoteDescriptionReady = false
        peerConnection.setRemoteDescription(sdpObserver(
            onSet = {
                remoteDescriptionReady = true
                flushRemoteCandidates()
                peerConnection.createAnswer(sdpObserver(
                    onCreate = { answer ->
                        peerConnection.setLocalDescription(sdpObserver(
                            onSet = { onAnswerCreated(answer.description) },
                            onFailure = onError
                        ), answer)
                    },
                    onFailure = onError
                ), MediaConstraints())
            },
            onFailure = onError
        ), offer)
    }

    /** Applies the answer to an ICE-restart offer without rebuilding media tracks. */
    fun applyRenegotiationAnswer(answerSdp: String, onApplied: () -> Unit, onError: (String) -> Unit) {
        if (disposed.get()) return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
        remoteDescriptionReady = false
        peerConnection.setRemoteDescription(sdpObserver(
            onSet = { remoteDescriptionReady = true; flushRemoteCandidates(); onApplied() },
            onFailure = onError
        ), answer)
    }

    fun acceptOffer(offerSdp: String, onAnswerCreated: (String) -> Unit, onError: (String) -> Unit) {
        if (disposed.get()) return
        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        remoteDescriptionReady = false
        peerConnection.setRemoteDescription(sdpObserver(
            onSet = {
                remoteDescriptionReady = true
                flushRemoteCandidates()
                peerConnection.createAnswer(sdpObserver(
                    onCreate = { answer ->
                        peerConnection.setLocalDescription(sdpObserver(
                            onSet = { onAnswerCreated(answer.description) },
                            onFailure = onError
                        ), answer)
                    },
                    onFailure = onError
                ), MediaConstraints())
            },
            onFailure = onError
        ), offer)
    }

    fun applyAnswer(
        answerSdp: String,
        onApplied: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (disposed.get()) return
        remoteDescriptionReady = false
        peerConnection.setRemoteDescription(
            sdpObserver(onSet = { remoteDescriptionReady = true; flushRemoteCandidates(); onApplied() }, onFailure = onError),
            SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
        )
    }

    @Synchronized
    fun addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
        if (disposed.get()) return
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        if (remoteDescriptionReady) peerConnection.addIceCandidate(ice) else pendingRemoteCandidates.add(ice)
    }

    @Synchronized
    private fun flushRemoteCandidates() {
        if (disposed.get()) return
        pendingRemoteCandidates.forEach { peerConnection.addIceCandidate(it) }
        pendingRemoteCandidates.clear()
    }

    /** Collects bounded aggregate call metrics; no audio, video, IP address or SDP is exported. */
    @Suppress("DEPRECATION")
    fun collectQualitySnapshot(onResult: (WebRtcQualitySnapshot?) -> Unit) {
        if (disposed.get()) return
        val started = runCatching {
            peerConnection.getStats(object : StatsObserver {
                override fun onComplete(reports: Array<StatsReport>) {
                    if (disposed.get()) return
                    onResult(parseQualityReports(reports, lastConnectionState))
                }
            }, null)
        }.getOrDefault(false)
        if (!started) onResult(null)
    }

    private fun parseQualityReports(reports: Array<StatsReport>, connectionState: String): WebRtcQualitySnapshot? {
        fun values(report: StatsReport): Map<String, String> = report.values.associate { it.name to it.value.toString() }
        fun number(map: Map<String, String>, vararg keys: String): Double? = keys.firstNotNullOfOrNull { key ->
            map[key]?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        }
        val mapped = reports.map { it to values(it) }
        val pair = mapped.firstOrNull { (report, row) ->
            (report.type == "googCandidatePair" && row["googActiveConnection"] in setOf("true", "1")) ||
                (report.type == "candidate-pair" && (row["selected"] == "true" || (row["nominated"] == "true" && row["state"] == "succeeded")))
        }
        val pairValues = pair?.second.orEmpty()
        val rtt = number(pairValues, "currentRoundTripTime", "roundTripTime")?.times(1000.0)
            ?: number(pairValues, "googRtt")
        var received = 0.0
        var lost = 0.0
        var maxJitterMs: Double? = null
        var maxFps: Double? = null
        mapped.filter { (report, _) -> report.type == "ssrc" || report.type == "inbound-rtp" || report.type == "outbound-rtp" }.forEach { (report, row) ->
            if (report.type != "outbound-rtp") {
                received += number(row, "packetsReceived", "googSpeechInputLevel").takeIf { "packetsReceived" in row } ?: 0.0
                lost += number(row, "packetsLost").orEmptyNumber()
                val jitter = number(row, "jitter")?.times(1000.0) ?: number(row, "googJitterReceived")
                if (jitter != null) maxJitterMs = maxOf(maxJitterMs ?: 0.0, jitter)
            }
            val fps = number(row, "framesPerSecond", "googFrameRateSent", "googFrameRateReceived")
            if (fps != null) maxFps = maxOf(maxFps ?: 0.0, fps)
        }
        val packetLoss = if (received + lost > 0) (lost / (received + lost) * 100.0).coerceIn(0.0, 100.0) else null
        val bandwidth = number(pairValues, "availableOutgoingBitrate", "googAvailableSendBandwidth")
        val localCandidateId = pairValues["localCandidateId"]
        val localCandidate = mapped.firstOrNull { (report, _) -> report.id == localCandidateId }?.second.orEmpty()
        val candidateType = localCandidate["candidateType"] ?: pairValues["googLocalCandidateType"]
        val transport = if (candidateType.equals("relay", ignoreCase = true)) "turn" else "p2p"
        if (rtt == null && maxJitterMs == null && packetLoss == null && bandwidth == null && maxFps == null) return null
        return WebRtcQualitySnapshot(
            connectionState = connectionState,
            transport = transport,
            rttMs = rtt?.toInt()?.coerceIn(0, 60_000),
            jitterMs = maxJitterMs?.toInt()?.coerceIn(0, 10_000),
            packetLossPercent = packetLoss?.coerceIn(0.0, 100.0),
            bitrateKbps = bandwidth?.div(1000.0)?.toInt()?.coerceIn(0, 100_000),
            videoFps = maxFps?.coerceIn(0.0, 240.0)
        )
    }

    private fun Double?.orEmptyNumber(): Double = this ?: 0.0

    fun setMicrophoneEnabled(enabled: Boolean) {
        audioTrack.setEnabled(enabled)
    }

    fun setCameraEnabled(enabled: Boolean) {
        videoTrack?.setEnabled(enabled)
        if (enabled && videoCapturer == null) createCameraTrack()
    }

    fun bindRemoteRenderer(renderer: SurfaceViewRenderer) {
        remoteRenderer = renderer
        renderer.init(eglBase.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setMirror(false)
        renderer.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        remoteVideoTrack?.addSink(renderer)
    }

    fun unbindRemoteRenderer(renderer: SurfaceViewRenderer) {
        remoteVideoTrack?.removeSink(renderer)
        renderer.release()
        if (remoteRenderer === renderer) remoteRenderer = null
    }

    override fun onIceCandidate(candidate: IceCandidate?) {
        candidate?.let(onIceCandidate)
    }

    override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
        lastConnectionState = when (state) {
            PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "connected"
            PeerConnection.IceConnectionState.CHECKING -> "connecting"
            PeerConnection.IceConnectionState.DISCONNECTED -> "disconnected"
            PeerConnection.IceConnectionState.FAILED -> "failed"
            PeerConnection.IceConnectionState.CLOSED -> "closed"
            else -> "new"
        }
        onConnectionState(when (state) {
            PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Соединение установлено"
            PeerConnection.IceConnectionState.CHECKING -> "Устанавливаем соединение…"
            PeerConnection.IceConnectionState.DISCONNECTED -> "Связь прервана, переподключаемся…"
            PeerConnection.IceConnectionState.FAILED -> "Не удалось установить соединение. Проверьте TURN-сервер."
            PeerConnection.IceConnectionState.CLOSED -> "Звонок завершён"
            else -> "Ожидание соединения…"
        })
    }
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
    override fun onAddStream(stream: org.webrtc.MediaStream?) = Unit
    override fun onRemoveStream(stream: org.webrtc.MediaStream?) = Unit
    override fun onDataChannel(channel: org.webrtc.DataChannel?) = Unit
    override fun onRenegotiationNeeded() = Unit
    override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out org.webrtc.MediaStream>?) {
        (receiver?.track() as? VideoTrack)?.let(::attachRemoteVideo)
    }
    override fun onTrack(transceiver: RtpTransceiver?) {
        (transceiver?.receiver?.track() as? VideoTrack)?.let(::attachRemoteVideo)
    }
    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
        if (newState == PeerConnection.PeerConnectionState.FAILED) {
            onConnectionState("Соединение не установлено")
        }
    }

    private fun attachRemoteVideo(track: VideoTrack) {
        remoteVideoTrack = track
        remoteRenderer?.let(track::addSink)
        onRemoteVideo(track)
    }

    private fun sdpObserver(
        onCreate: ((SessionDescription) -> Unit)? = null,
        onSet: (() -> Unit)? = null,
        onFailure: (String) -> Unit = {}
    ) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) {
            if (description != null) onCreate?.invoke(description) else onFailure("SDP не создан")
        }
        override fun onSetSuccess() { onSet?.invoke() }
        override fun onCreateFailure(error: String?) { onFailure(error ?: "Ошибка создания SDP") }
        override fun onSetFailure(error: String?) { onFailure(error ?: "Ошибка установки SDP") }
    }

    fun close() {
        if (!disposed.compareAndSet(false, true)) return
        runCatching { remoteVideoTrack?.let { track -> remoteRenderer?.let(track::removeSink) } }
        runCatching { remoteRenderer?.release() }
        remoteRenderer = null
        screenCaptureActive = false
        releaseVideoCapturer()
        runCatching { videoSender?.setTrack(null, false) }
        videoSender = null
        runCatching { audioTrack.dispose() }
        runCatching { audioSource.dispose() }
        runCatching { peerConnection.close() }
        runCatching { peerConnection.dispose() }
        runCatching { factory.dispose() }
        runCatching { eglBase.release() }
    }

    companion object {
        private const val TAG = "PulseWebRTC"
        private val INIT_LOCK = Any()
        @Volatile private var factoryInitialized = false
    }
}
