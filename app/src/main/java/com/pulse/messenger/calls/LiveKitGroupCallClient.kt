package com.pulse.messenger.calls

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
import androidx.compose.material.icons.filled.CameraOff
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
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import kotlinx.coroutines.launch

/** Group conference UI backed by a real LiveKit Room and subscribed camera tracks. */
@Composable
fun GroupCallDialog(
    credentials: SupabaseGateway.GroupRoomToken,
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
    var management by remember { mutableStateOf<SupabaseGateway.GroupCallManagementData?>(null) }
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
                        onError = { _, error -> permissionError = error?.message ?: "Не удалось подключиться к LiveKit." }
                    ) { room ->
                        GroupCallRoomContent(room = room)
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

@Composable
private fun GroupCallRoomContent(room: Room) {
    val participants by rememberParticipants(room)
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
            Text("LiveKit SFU", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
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
                Icon(if (cameraEnabled) Icons.Default.CameraAlt else Icons.Default.CameraOff, contentDescription = null)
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
