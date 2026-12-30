package com.pulse.messenger

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import android.Manifest
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject



@Composable
internal fun LinkedDevicesPanel(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    currentProof: DeviceProofUi?,
    devices: List<LinkedDeviceUi>,
    requests: List<DevicePairingRequestUi>,
    onRefresh: () -> Unit,
    onMessage: (String) -> Unit,
    onDevicesChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pairing by remember { mutableStateOf<DevicePairingUi?>(null) }
    var qrText by remember { mutableStateOf("") }
    var pendingPairId by remember { mutableStateOf<String?>(null) }
    var targetProofId by remember { mutableStateOf<String?>(null) }
    var deviceLabel by remember { mutableStateOf("${Build.MANUFACTURER} ${Build.MODEL}".trim().take(80)) }
    var busy by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf("Синхронизация ещё не выполнялась.") }
    val syncStore = remember(context, session.userId) { com.pulse.messenger.security.DeviceSyncKeyStore(context) }
    val outbox = remember(context) { com.pulse.messenger.data.PendingMessageOutbox(context) }

    suspend fun registerSyncKey(): Boolean {
        val proof = currentProof ?: return false
        return try {
            val publicKey = syncStore.publicKeyBase64Url(session.userId)
            val fingerprint = syncStore.fingerprint(session.userId)
            val result = gateway.registerDeviceSyncKey(context, session, proof.id, publicKey, fingerprint)
            if (result.error != null) { syncStatus = result.error; false } else true
        } catch (error: Exception) {
            syncStatus = error.message ?: "Не удалось подготовить ключ синхронизации."
            false
        }
    }

    suspend fun receiveDeviceSync(): Pair<Int, Int> {
        val proof = currentProof ?: return 0 to 0
        val pending = gateway.listPendingDeviceSyncEnvelopes(session)
        if (pending.error != null) { syncStatus = pending.error; return 0 to 0 }
        var applied = 0
        var conflicts = 0
        pending.value.orEmpty().forEach { envelope ->
            var clear: ByteArray? = null
            try {
                val senderFingerprint = java.security.MessageDigest.getInstance("SHA-256").digest(android.util.Base64.decode(envelope.senderSyncPublicKey, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                val senderPayload = listOf("PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1", session.userId, envelope.senderDeviceProofId, senderFingerprint, envelope.senderSyncPublicKey).joinToString("\n")
                if (envelope.senderProofPublicKey.isBlank() || !com.pulse.messenger.security.DeviceProofKeyStore(context).verifyPeerPayload(envelope.senderProofPublicKey, senderPayload, envelope.senderSyncKeySignature)) throw SecurityException("Подпись ключа отправителя не прошла проверку.")
                clear = syncStore.decryptFromPeer(session.userId, envelope.senderDeviceProofId, proof.id, envelope.syncKind, envelope.revision, envelope.senderSyncPublicKey, envelope.encryptedPayload, envelope.payloadSha256)
                val payload = JSONObject(String(clear, Charsets.UTF_8))
                when (envelope.syncKind) {
                    "preferences" -> {
                        val notifications = payload.optJSONObject("notifications") ?: JSONObject()
                        com.pulse.messenger.push.NotificationSettingsCache.cacheMasterEnabled(context, session.userId, notifications.optBoolean("master_enabled", true))
                        notifications.optJSONObject("quiet_hours")?.let { q ->
                            com.pulse.messenger.push.NotificationQuietHours.cache(context, session.userId, NotificationQuietHoursUi(
                                enabled = q.optBoolean("enabled"), startTime = q.optString("start_time", "22:00"), endTime = q.optString("end_time", "07:00"),
                                daysMask = q.optInt("days_mask", 127).coerceIn(1,127), allowCalls = q.optBoolean("allow_calls", true),
                                allowHighPriority = q.optBoolean("allow_high_priority", false), timeZone = q.optString("time_zone", "UTC")
                            ))
                        }
                        applied++
                    }
                    "drafts" -> {
                        val rows = payload.optJSONArray("items") ?: JSONArray()
                        val drafts = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
                            val chatId = row.optString("chat_id"); val text = row.optString("text")
                            if (chatId.matches(Regex("[0-9a-fA-F-]{36}")) && text.isNotBlank() && text.length <= 20_000) com.pulse.messenger.data.DeviceDraftSyncItem(chatId, text) else null
                        } }
                        val merged = outbox.mergeDeviceDrafts(session.userId, drafts)
                        applied += merged.imported + merged.unchanged
                        conflicts += merged.conflicts
                    }
                    else -> throw IllegalArgumentException("Тип синхронизации ${envelope.syncKind} пока не поддерживается этим клиентом.")
                }
                val ack = gateway.ackDeviceSyncEnvelope(session, envelope.id)
                if (ack.error != null) throw IllegalStateException(ack.error)
            } catch (error: Exception) {
                syncStatus = "Пакет от ${envelope.senderDeviceName} не применён: ${error.message ?: "ошибка проверки"}. Он оставлен в очереди."
            } finally { clear?.fill(0) }
        }
        return applied to conflicts
    }

    suspend fun publishDeviceSync(): Int {
        val proof = currentProof ?: return 0
        if (!registerSyncKey()) return 0
        val targets = gateway.listDeviceSyncTargets(session)
        if (targets.error != null) { syncStatus = targets.error; return 0 }
        val peers = targets.value.orEmpty().filter { !it.isCurrent && it.syncPublicKey.isNotBlank() && it.proofPublicKey.isNotBlank() && it.syncKeySignature.isNotBlank() }
        if (peers.isEmpty()) { syncStatus = "Нет другого связанного устройства с зарегистрированным ключом синхронизации. Откройте Pulse 4.58 на втором устройстве."; return 0 }
        val quiet = com.pulse.messenger.push.NotificationQuietHours.readCache(context, session.userId)
        val prefsPayload = JSONObject().put("version", 1).put("notifications", JSONObject()
            .put("master_enabled", com.pulse.messenger.push.NotificationSettingsCache.isMasterEnabled(context, session.userId))
            .put("quiet_hours", quiet?.let { q -> JSONObject().put("enabled",q.enabled).put("start_time",q.startTime).put("end_time",q.endTime).put("days_mask",q.daysMask).put("allow_calls",q.allowCalls).put("allow_high_priority",q.allowHighPriority).put("time_zone",q.timeZone) } ?: JSONObject.NULL))
        val draftItems = outbox.exportDraftsForDeviceSync(session.userId)
        val draftsPayload = JSONObject().put("version",1).put("items",JSONArray().apply { draftItems.forEach { put(JSONObject().put("chat_id",it.chatId).put("text",it.text)) } })
        var sent = 0
        peers.forEach { peer ->
            val revision = System.currentTimeMillis()
            listOf("preferences" to prefsPayload, "drafts" to draftsPayload).forEach kindLoop@ { (kind, json) ->
                val clear = json.toString().toByteArray(Charsets.UTF_8)
                try {
                    val peerPayload = listOf("PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1", session.userId, peer.deviceProofId, peer.syncKeyFingerprint, peer.syncPublicKey).joinToString("\n")
                    if (!com.pulse.messenger.security.DeviceProofKeyStore(context).verifyPeerPayload(peer.proofPublicKey, peerPayload, peer.syncKeySignature)) {
                        syncStatus = "Ключ устройства ${peer.deviceName} не подтверждён подписью. Передача запрещена."
                        return@kindLoop
                    }
                    val envelope = syncStore.encryptForPeer(session.userId, proof.id, peer.deviceProofId, kind, revision, peer.syncPublicKey, clear)
                    val result = gateway.putDeviceSyncEnvelope(session, peer.linkedDeviceId, kind, revision, envelope.ciphertext, envelope.sha256)
                    if (result.error == null) sent++ else syncStatus = "${peer.deviceName}: ${result.error}"
                } finally { clear.fill(0) }
            }
        }
        syncStatus = "Отправлено $sent зашифрованных пакетов на ${peers.size} устройств. Черновиков в снимке: ${draftItems.size}. Конфликты при получении не перезаписывают локальный текст."
        return sent
    }
    val scanOptions = remember { GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build() }

    LaunchedEffect(currentProof?.id, session.userId) {
        if (currentProof == null) return@LaunchedEffect
        if (!registerSyncKey()) return@LaunchedEffect
        while (true) {
            if (!busy) {
                val (received, conflicts) = receiveDeviceSync()
                if (received > 0 || conflicts > 0) syncStatus = "Автосинхронизация: обработано $received; конфликтов $conflicts."
            }
            delay(45_000)
        }
    }

    LaunchedEffect(pendingPairId, targetProofId) {
        val pairId = pendingPairId ?: return@LaunchedEffect
        val proofId = targetProofId ?: return@LaunchedEffect
        repeat(150) {
            delay(2000)
            val result = gateway.devicePairingStatus(session, pairId, proofId)
            when (result.value) {
                "approved" -> { onMessage("Устройство подтверждено и связано с аккаунтом."); pendingPairId = null; targetProofId = null; onDevicesChanged(); return@LaunchedEffect }
                "expired", "rejected" -> { onMessage("Запрос привязки: ${result.value}."); pendingPairId = null; targetProofId = null; return@LaunchedEffect }
            }
        }
        onMessage("Ожидание подтверждения продолжается. Проверьте список запросов на старом устройстве.")
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Синхронизация устройств") {
            Text("История облачных сообщений и Storage загружается из аккаунта. Локальные настройки уведомлений и черновики передаются отдельно: ECDH P-256 → HKDF-SHA256 → AES-256-GCM; AAD привязывает аккаунт, отправителя, получателя, тип и revision. Ключ шифрования отличается от ECDSA-ключа подтверждения устройства.", fontSize = 12.sp)
            Text("Синхронизируются: главный переключатель уведомлений, тихие часы и локальные черновики. При конфликте разных текстов существующий черновик не перезаписывается.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("MLS identity/epoch keys, закрытые ключи Passkeys, локальные секреты и медиа-кеш не экспортируются этим механизмом.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                scope.launch {
                    busy = true
                    try {
                        if (registerSyncKey()) {
                            val (received, conflicts) = receiveDeviceSync()
                            val sent = publishDeviceSync()
                            if (syncStatus.startsWith("Отправлено")) syncStatus += " Получено/обработано: $received; конфликтов: $conflicts."
                            else if (sent > 0) syncStatus += " Получено/обработано: $received; конфликтов: $conflicts."
                        }
                    } catch (error: Exception) { syncStatus = error.message ?: "Ошибка синхронизации." }
                    finally { busy = false }
                }
            }, enabled = currentProof != null && !busy) { Text(if (busy) "Синхронизируем…" else "Синхронизировать настройки и черновики") }
            Text(syncStatus, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Привязать новое устройство") {
            OutlinedTextField(deviceLabel, { deviceLabel = it.take(80) }, label = { Text("Имя этого устройства") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (currentProof == null) {
                Text("Сначала откройте Профиль → Доверенные устройства и подтвердите эту установку. Для QR-привязки оба устройства должны иметь активный proof.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            } else {
                Button(onClick = {
                    busy = true
                    scope.launch {
                        val created = gateway.createDevicePairing(session, currentProof.id)
                        pairing = created.value
                        onMessage(created.error ?: "QR-код действует 10 минут. Отсканируйте его на новом устройстве.")
                        busy = false
                    }
                }, enabled = !busy) { Text(if (busy) "Создаём…" else "Создать QR для привязки") }
            }
            pairing?.let { data ->
                val qr = remember(data.qrPayload) { makeHubQr(data.qrPayload) }
                qr?.let { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { Image(it.asImageBitmap(), contentDescription = "QR привязки устройства", modifier = Modifier.size(220.dp)) } }
                Text("QR-код содержит краткоживущий секрет. Не отправляйте его в чат и не публикуйте.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
                Text("Действует до ${data.expiresAt.take(19).replace('T',' ')}", fontSize = 10.sp)
            }
            OutlinedButton(onClick = {
                val scanner = GmsBarcodeScanning.getClient(context, scanOptions)
                scanner.startScan().addOnSuccessListener { barcode ->
                    val payload = barcode.rawValue.orEmpty()
                    qrText = payload
                    if (payload.isBlank()) onMessage("QR-код пуст.")
                    else if (currentProof == null) onMessage("Сначала подтвердите установку этого устройства в разделе Профиль → Доверенные устройства.")
                    else {
                        busy = true
                        scope.launch {
                            val result = gateway.requestDevicePairing(session, payload, currentProof.id, deviceLabel)
                            val pairUri = runCatching { Uri.parse(payload) }.getOrNull()
                            pendingPairId = pairUri?.getQueryParameter("pairing_id")
                            targetProofId = currentProof.id
                            onMessage(result.error ?: "Запрос отправлен. Подтвердите его на старом устройстве.")
                            busy = false
                        }
                    }
                }.addOnFailureListener { onMessage("Не удалось просканировать QR: ${it.message ?: "ошибка сканера"}") }
            }, enabled = !busy) { Text("Сканировать QR на этом устройстве") }
            if (pendingPairId != null) Text("Ожидаем подпись старого устройства…", fontSize = 11.sp)
        }
        HubCard("Запросы на привязку") {
            TextButton(onClick = onRefresh) { Text("Обновить запросы") }
            if (requests.isEmpty()) Text("Новых запросов нет.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            requests.forEach { request ->
                HorizontalDivider()
                Text(request.deviceName, fontWeight = FontWeight.SemiBold)
                Text("${request.platform} · ${request.appVersion} · ${request.createdAt.take(16)}", fontSize = 10.sp)
                Text("Отпечаток: ${request.fingerprint.take(32)}…", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val proof = currentProof
                        if (proof == null) onMessage("Текущее устройство не подтверждено.")
                        else scope.launch {
                            busy = true
                            val result = gateway.approveDevicePairing(context, session, proof.id, request)
                            onMessage(result.error ?: "Новая установка подтверждена.")
                            busy = false
                            onDevicesChanged()
                        }
                    }, enabled = !busy && currentProof != null) { Text("Подтвердить") }
                    TextButton(onClick = {
                        val proof = currentProof
                        if (proof == null) onMessage("Текущее устройство не подтверждено.")
                        else scope.launch { val result = gateway.rejectDevicePairing(session, proof.id, request.requestId); onMessage(result.error ?: "Запрос привязки отклонён."); onRefresh() }
                    }, enabled = !busy && currentProof != null) { Text("Отклонить", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        HubCard("Связанные устройства") {
            if (devices.isEmpty()) Text("Связанных устройств пока нет. Привязка не создаёт мгновенный доступ к локальным файлам старого телефона.", fontSize = 12.sp)
            devices.forEach { device ->
                HorizontalDivider()
                Text(device.deviceName + if (device.isCurrent) " · Это устройство" else "", fontWeight = FontWeight.SemiBold)
                Text("${device.platform} · ${device.appVersion} · ${device.status}", fontSize = 11.sp)
                Text("Добавлено: ${device.linkedAt.take(19).replace('T',' ')} · Активность: ${device.lastSeenAt.take(19).replace('T',' ')}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Отпечаток: ${device.fingerprint.take(36)}…", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!device.isCurrent && device.status == "active") TextButton(onClick = {
                    scope.launch { val result = gateway.revokeLinkedDevice(session, device.id); onMessage(result.error ?: "Связанное устройство отключено."); onDevicesChanged() }
                }) { Text("Удалённо отключить", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

internal fun makeHubQr(payload: String): Bitmap? = runCatching {
    val matrix = com.google.zxing.MultiFormatWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 640, 640)
    Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
        for (x in 0 until 640) for (y in 0 until 640) bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
}.getOrNull()
