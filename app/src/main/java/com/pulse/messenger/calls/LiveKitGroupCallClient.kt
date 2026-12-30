package com.pulse.messenger.calls

import com.pulse.messenger.cloud.*

import android.Manifest
import android.content.pm.PackageManager
import android.app.Activity
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.livekit.android.compose.local.RoomScope
import io.livekit.android.compose.state.rememberParticipants
import io.livekit.android.compose.state.rememberTracks
import io.livekit.android.compose.ui.VideoTrackView
import io.livekit.android.room.Room
import io.livekit.android.RoomOptions
import io.livekit.android.compose.state.rememberConnectionState
import livekit.org.webrtc.RTCStatsCollectorCallback
import livekit.org.webrtc.RTCStatsReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.CallQualityBand
import com.pulse.messenger.data.classifyCallQuality
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/** Group conference UI backed by a real LiveKit Room and subscribed camera tracks. */
@Composable
fun GroupCallDialog(
    credentials: GroupRoomToken,
    roomTitle: String,
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showParticipants by remember { mutableStateOf(false) }
    var participantsLoading by remember { mutableStateOf(false) }
    var managementError by remember { mutableStateOf<String?>(null) }
    var management by remember { mutableStateOf<GroupCallManagementData?>(null) }
    var leaving by remember { mutableStateOf(false) }
    fun loadParticipants(action: String = "list", targetUserId: String? = null) {
        participantsLoading = true
        managementError = null
        scope.launch {
            val result = gateway.manageGroupCall(session, credentials.roomId, action, targetUserId)
            participantsLoading = false
            if (result.value != null) management = result.value else managementError = result.error ?: "Не удалось выполнить действие."
        }
    }
    fun leaveConference() {
        if (leaving) return
        leaving = true
        scope.launch {
            val result = gateway.leaveGroupCall(session, credentials.roomId)
            if (result.error != null) managementError = result.error
            onDismiss()
        }
    }
    var permissionReady by remember { mutableStateOf(false) }
    var permissionError by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val audio = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        permissionReady = audio
        if (!audio) permissionError = "Разрешите доступ к микрофону, чтобы войти в конференцию."
    }

    LaunchedEffect(Unit) {
        val missing = listOf(Manifest.permission.RECORD_AUDIO).filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) permissionReady = true else permissionLauncher.launch(missing.toTypedArray())
    }

    AlertDialog(
        onDismissRequest = { leaveConference() },
        title = { Text(roomTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    permissionError != null -> Text(permissionError!!, color = MaterialTheme.colorScheme.error)
                    permissionReady -> RoomScope(
                        url = credentials.serverUrl,
                        token = credentials.token,
                        audio = true,
                        video = false,
                        connect = true,
                        roomOptions = RoomOptions(adaptiveStream = true, dynacast = true),
                        onError = { _, error -> permissionError = error?.message ?: "Не удалось подключиться к LiveKit." }
                    ) { room ->
                        GroupCallRoomContent(room = room, roomId = credentials.roomId, gateway = gateway, session = session)
                    }
                    else -> Text("Запрашиваем разрешение на микрофон…")
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showParticipants = true; loadParticipants() }) { Text("Участники") }
                TextButton(onClick = { leaveConference() }, enabled = !leaving) { Text("Выйти") }
            }
        }
    )
    if (showParticipants) {
        AlertDialog(
            onDismissRequest = { showParticipants = false },
            title = { Text("Участники конференции") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (participantsLoading) Text("Обновляем список…")
                    managementError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    val state = management
                    if (state == null && !participantsLoading) Text("Список участников пока не загружен.")
                    state?.participants?.forEach { participant ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(participant.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = when (participant.role) { "host" -> "Ведущий"; "moderator" -> "Модератор"; else -> "Участник" } +
                                    if (participant.microphoneMuted) " · микрофон выключен" else " · микрофон включён",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (state.canManage && participant.userId != session.userId && participant.role != "host") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!participant.microphoneMuted) TextButton(onClick = { loadParticipants("mute", participant.userId) }, enabled = !participantsLoading) { Text("Выключить микрофон") }
                                    TextButton(onClick = { loadParticipants("remove", participant.userId) }, enabled = !participantsLoading) { Text("Удалить") }
                                }
                                if (state.canPromote && participant.role == "participant") {
                                    TextButton(onClick = { loadParticipants("promote_moderator", participant.userId) }, enabled = !participantsLoading) { Text("Назначить модератором") }
                                }
                                if (state.canPromote && participant.role == "moderator") {
                                    TextButton(onClick = { loadParticipants("demote_moderator", participant.userId) }, enabled = !participantsLoading) { Text("Снять роль модератора") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { loadParticipants() }, enabled = !participantsLoading) { Text("Обновить") }
                    TextButton(onClick = { showParticipants = false }) { Text("Готово") }
                }
            }
        )
    }
}

private data class LiveKitStatsBaseline(val sampledAtMs: Long, val bytesReceived: Long)

internal fun estimateInboundBitrateKbps(previousBytes: Long, currentBytes: Long, elapsedMs: Long): Int? {
    if (previousBytes < 0L || currentBytes < previousBytes || elapsedMs !in 1..120_000) return null
    return (((currentBytes - previousBytes).toDouble() * 8.0) / elapsedMs)
        .toInt().coerceIn(0, 100_000)
}

private data class LiveKitQualitySample(
    val rttMs: Int?,
    val jitterMs: Int?,
    val packetLossPercent: Double?,
    val bitrateKbps: Int?,
    val videoFps: Double?,
    val connectionState: String
)

private fun readLiveKitQuality(
    report: RTCStatsReport,
    connectionState: String,
    baseline: AtomicReference<LiveKitStatsBaseline?>,
    nowMs: Long = System.currentTimeMillis()
): LiveKitQualitySample {
    val stats = report.statsMap.values.toList()
    fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0.0 }
    val pair = stats.firstOrNull { row ->
        row.type == "candidate-pair" && (
            row.members["selected"] == true ||
                (row.members["nominated"] == true && row.members["state"] == "succeeded")
        )
    }
    val rtt = number(pair?.members?.get("currentRoundTripTime"))?.times(1000.0)?.toInt()
    val inbound = stats.filter { it.type == "inbound-rtp" }
    val received = inbound.sumOf { number(it.members["packetsReceived"]) ?: 0.0 }
    val lost = inbound.sumOf { number(it.members["packetsLost"]) ?: 0.0 }
    val loss = if (received + lost > 0) lost / (received + lost) * 100.0 else null
    val jitter = inbound.mapNotNull { number(it.members["jitter"])?.times(1000.0) }.maxOrNull()?.toInt()
    val bytesReceived = inbound.sumOf { number(it.members["bytesReceived"])?.toLong() ?: 0L }
    val previous = baseline.getAndSet(LiveKitStatsBaseline(nowMs, bytesReceived))
    val bitrateKbps = previous?.let { old ->
        estimateInboundBitrateKbps(old.bytesReceived, bytesReceived, nowMs - old.sampledAtMs)
    }
    val videoFps = inbound.filter { row -> row.members["kind"] == "video" || row.members["mediaType"] == "video" }
        .mapNotNull { number(it.members["framesPerSecond"]) }.maxOrNull()
    val state = connectionState.lowercase(java.util.Locale.ROOT).let {
        if (it in setOf("new", "connecting", "connected", "disconnected", "failed", "closed")) it else "connecting"
    }
    return LiveKitQualitySample(rtt, jitter, loss, bitrateKbps, videoFps, state)
}

private fun summarizeLiveKitStats(sample: LiveKitQualitySample): String {
    if (sample.rttMs == null && sample.jitterMs == null && sample.packetLossPercent == null && sample.bitrateKbps == null && sample.videoFps == null) {
        return "Качество: статистика пока недоступна · ${sample.connectionState}"
    }
    val band = classifyCallQuality(sample.rttMs, sample.jitterMs, sample.packetLossPercent)
    val title = when (band) {
        CallQualityBand.EXCELLENT -> "Отличное"
        CallQualityBand.GOOD -> "Хорошее"
        CallQualityBand.POOR -> "Низкое"
        CallQualityBand.CRITICAL -> "Критическое"
        CallQualityBand.UNKNOWN -> "Оценивается"
    }
    val details = listOfNotNull(
        sample.rttMs?.let { "RTT ${it} мс" },
        sample.jitterMs?.let { "джиттер ${it} мс" },
        sample.packetLossPercent?.let { "потери ${"%.1f".format(java.util.Locale.US, it)}%" },
        sample.bitrateKbps?.let { "${it} кбит/с" },
        sample.videoFps?.let { "${"%.0f".format(java.util.Locale.US, it)} FPS" }
    ).joinToString(" · ")
    return "Качество LiveKit: $title · $details"
}

@Composable
private fun GroupCallRoomContent(room: Room, roomId: String, gateway: SupabaseGateway, session: SupabaseSession) {
    val participants by rememberParticipants(room)
    val connectionState by rememberConnectionState(room)
    var qualityLabel by remember(room) { mutableStateOf("Качество: собираем статистику…") }
    val statsScope = rememberCoroutineScope()
    val statsBaseline = remember(room) { AtomicReference<LiveKitStatsBaseline?>(null) }
    // The database lease mirrors app-level presence; LiveKit SFU presence remains
    // authoritative for the actual media transport. Stop heartbeats on any server denial.
    LaunchedEffect(roomId, session.userId) {
        var consecutiveFailures = 0
        while (isActive) {
            val heartbeat = gateway.heartbeatGroupCall(session, roomId)
            if (heartbeat.error == null) {
                consecutiveFailures = 0
                delay(20_000L)
            } else if (heartbeat.error == "Участие в конференции завершено или недоступно.") {
                qualityLabel = "Конференция: требуется повторное подключение"
                break
            } else {
                consecutiveFailures++
                qualityLabel = "Конференция: восстанавливаем присутствие…"
                // A transient timeout must not mark a live participant as departed.
                // Retry with bounded backoff; the server's 90-second lease closes truly orphaned clients.
                delay((3_000L * consecutiveFailures.coerceAtMost(5)).coerceAtMost(15_000L))
            }
        }
    }
    // Include connectionState in the effect key: otherwise the callback keeps the
    // state captured at the first render and telemetry can report stale "connecting".
    LaunchedEffect(room, connectionState) {
        while (isActive) {
            room.getSubscriberRTCStats(object : RTCStatsCollectorCallback {
                override fun onStatsDelivered(report: RTCStatsReport) {
                    val sample = readLiveKitQuality(report, connectionState.name, statsBaseline)
                    val label = summarizeLiveKitStats(sample)
                    statsScope.launch(Dispatchers.Main) { qualityLabel = label }
                    if (sample.connectionState == "connected" && (sample.rttMs != null || sample.jitterMs != null || sample.packetLossPercent != null || sample.bitrateKbps != null || sample.videoFps != null)) {
                        statsScope.launch(Dispatchers.IO) {
                            gateway.recordGroupCallQualitySample(
                                session, roomId, sample.rttMs, sample.jitterMs, sample.packetLossPercent,
                                sample.connectionState, sample.bitrateKbps, sample.videoFps
                            )
                        }
                    }
                }
            })
            delay(15_000L)
        }
    }
    val cameraTracks by rememberTracks(
        sources = listOf(Track.Source.CAMERA, Track.Source.SCREEN_SHARE),
        passedRoom = room
    )
    var micEnabled by remember { mutableStateOf(true) }
    var cameraEnabled by remember { mutableStateOf(false) }
    var screenSharing by remember { mutableStateOf(false) }
    var cameraPermissionDenied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val screenCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            screenSharing = true
            scope.launch { room.localParticipant.setScreenShareEnabled(true, ScreenCaptureParams(data)) }
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            cameraEnabled = true
            scope.launch { room.localParticipant.setCameraEnabled(true) }
        } else cameraPermissionDenied = true
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Участники: ${participants.size}", style = MaterialTheme.typography.titleSmall)
            Text("LiveKit SFU · ${connectionState.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(qualityLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (cameraTracks.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Групповой аудиозвонок активен", style = MaterialTheme.typography.titleMedium)
                    Text("Когда участники включат камеры или демонстрацию экрана, видеопотоки появятся здесь.", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 130.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(cameraTracks) { index, trackRef ->
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Box {
                            VideoTrackView(trackReference = trackRef, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
                            Text(
                                text = if (trackRef.source == Track.Source.SCREEN_SHARE) "Экран ${index + 1}" else "Участник ${index + 1}",
                                modifier = Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f)).padding(6.dp),
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
        if (cameraPermissionDenied) Text("Доступ к камере не предоставлен.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = {
                micEnabled = !micEnabled
                scope.launch { room.localParticipant.setMicrophoneEnabled(micEnabled) }
            }) {
                Icon(if (micEnabled) Icons.Default.Mic else Icons.Default.MicOff, contentDescription = null)
                Text(if (micEnabled) "Микрофон" else "Без звука")
            }
            OutlinedButton(onClick = {
                if (!cameraEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                } else {
                    cameraEnabled = !cameraEnabled
                    scope.launch { room.localParticipant.setCameraEnabled(cameraEnabled) }
                }
            }) {
                Icon(if (cameraEnabled) Icons.Default.CameraAlt else Icons.Default.VideocamOff, contentDescription = null)
                Text(if (cameraEnabled) "Камера" else "Включить видео")
            }
            OutlinedButton(onClick = {
                if (screenSharing) {
                    screenSharing = false
                    scope.launch { room.localParticipant.setScreenShareEnabled(false) }
                } else {
                    val manager = context.getSystemService(MediaProjectionManager::class.java)
                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                }
            }) { Text(if (screenSharing) "Остановить экран" else "Показать экран") }
        }
    }
}
