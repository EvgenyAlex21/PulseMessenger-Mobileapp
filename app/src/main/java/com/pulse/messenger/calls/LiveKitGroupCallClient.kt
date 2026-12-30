package com.pulse.messenger.calls

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.room.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** LiveKit SFU client. Tokens are short-lived and must come from the authenticated Edge Function. */
class LiveKitGroupCallClient(context: Context) {
    private val appContext = context.applicationContext
    private var room: Room? = null

    suspend fun connect(serverUrl: String, token: String, video: Boolean): Result<Unit> = withContext(Dispatchers.Main) {
        runCatching {
            disconnect()
            val created = LiveKit.create(appContext)
            room = created
            created.connect(serverUrl, token)
            created.localParticipant.setMicrophoneEnabled(true)
            if (video) created.localParticipant.setCameraEnabled(true)
        }
    }

    suspend fun setMicrophoneEnabled(enabled: Boolean) {
        room?.localParticipant?.setMicrophoneEnabled(enabled)
    }

    suspend fun setCameraEnabled(enabled: Boolean) {
        room?.localParticipant?.setCameraEnabled(enabled)
    }

    suspend fun disconnect() = withContext(Dispatchers.Main) {
        val current = room
        room = null
        runCatching { current?.disconnect() }
    }
}

@androidx.compose.runtime.Composable
fun GroupCallDialog(
    credentials: com.pulse.messenger.cloud.SupabaseGateway.GroupRoomToken,
    roomTitle: String,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val client = androidx.compose.runtime.remember { LiveKitGroupCallClient(context) }
    var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("Подключение к конференции…") }
    var connected by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var micEnabled by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    var cameraEnabled by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val audioGranted = grants[android.Manifest.permission.RECORD_AUDIO] == true ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (audioGranted) {
            scope.launch {
                val result = client.connect(credentials.serverUrl, credentials.token, video = false)
                connected = result.isSuccess
                status = if (result.isSuccess) "Вы подключены к конференции" else "Не удалось подключиться: ${result.exceptionOrNull()?.message ?: "ошибка соединения"}"
            }
        } else status = "Для группового звонка необходимо разрешение на микрофон."
    }
    val cameraPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraEnabled = true
            scope.launch { client.setCameraEnabled(true) }
        } else status = "Разрешение на камеру не предоставлено."
    }
    androidx.compose.runtime.LaunchedEffect(credentials.token) {
        val required = listOf(android.Manifest.permission.RECORD_AUDIO).filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (required.isEmpty()) {
            val result = client.connect(credentials.serverUrl, credentials.token, video = false)
            connected = result.isSuccess
            status = if (result.isSuccess) "Вы подключены к конференции" else "Не удалось подключиться: ${result.exceptionOrNull()?.message ?: "ошибка соединения"}"
        } else permissionLauncher.launch(required.toTypedArray())
    }
    androidx.compose.runtime.DisposableEffect(client) {
        onDispose { scope.launch { client.disconnect() } }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text(roomTitle) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.Text(status)
                androidx.compose.material3.Text("Групповой звук передаётся через LiveKit SFU. Видео участников будет показано после подключения видеотреков в следующем обновлении.", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                androidx.compose.material3.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedButton(enabled = connected, onClick = {
                        micEnabled = !micEnabled
                        scope.launch { client.setMicrophoneEnabled(micEnabled) }
                    }) { androidx.compose.material3.Text(if (micEnabled) "Микрофон вкл." else "Микрофон выкл.") }
                    androidx.compose.material3.OutlinedButton(enabled = connected, onClick = {
                        val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (!hasCamera) {
                            cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
                        } else {
                            cameraEnabled = !cameraEnabled
                            scope.launch { client.setCameraEnabled(cameraEnabled) }
                        }
                    }) { androidx.compose.material3.Text(if (cameraEnabled) "Камера вкл." else "Камера выкл.") }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { androidx.compose.material3.Text("Выйти") } }
    )
}
