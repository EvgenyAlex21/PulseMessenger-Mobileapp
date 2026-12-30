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
import com.google.android.gms.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.android.gms.mlkit.vision.codescanner.GmsBarcodeScanning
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

private enum class HubTab(val label: String) {
    DEVICES("Устройства"), BOTS("Боты"), APPS("Mini Apps"), COMMUNITIES("Сообщества"), LOCATION("Геопозиция"),
    WALLET("Кошелёк"), OPS("Поддержка / Ops")
}

@Composable
fun PlatformHubScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    chats: List<ChatUi>,
    deviceProofs: List<DeviceProofUi>,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit = {}
) {
    var tab by remember { mutableStateOf(HubTab.DEVICES) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var linkedDevices by remember { mutableStateOf<List<LinkedDeviceUi>>(emptyList()) }
    var pairRequests by remember { mutableStateOf<List<DevicePairingRequestUi>>(emptyList()) }
    var bots by remember { mutableStateOf<List<BotUi>>(emptyList()) }
    var miniApps by remember { mutableStateOf<List<MiniAppUi>>(emptyList()) }
    var communities by remember { mutableStateOf<List<CommunityUi>>(emptyList()) }
    var createdBot by remember { mutableStateOf<CreatedBotUi?>(null) }
    var miniAppLaunch by remember { mutableStateOf<Pair<MiniAppUi, MiniAppLaunchUi>?>(null) }
    val sourceProof = deviceProofs.firstOrNull { it.isCurrent && it.status == "active" }
    val scope = rememberCoroutineScope()

    fun refreshAll() {
        scope.launch {
            loading = true
            val devices = gateway.listLinkedDevices(session)
            linkedDevices = devices.value.orEmpty()
            if (sourceProof != null) pairRequests = gateway.listDevicePairingRequests(session, sourceProof.id).value.orEmpty()
            bots = gateway.loadMyBots(session).value.orEmpty()
            miniApps = gateway.loadMiniApps(session).value.orEmpty()
            communities = gateway.loadCommunities(session).value.orEmpty()
            loading = false
        }
    }
    LaunchedEffect(session.userId, sourceProof?.id) { refreshAll() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(androidx.compose.material.icons.Icons.Default.ArrowBack, contentDescription = "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Платформа Pulse", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("Устройства, боты, приложения и сообщества", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { refreshAll() }, enabled = !loading) { Text(if (loading) "…" else "Обновить") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HubTab.entries.forEach { item ->
                androidx.compose.material3.FilterChip(selected = tab == item, onClick = { tab = item }, label = { Text(item.label, fontSize = 11.sp) })
            }
        }
        message?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        when (tab) {
            HubTab.DEVICES -> LinkedDevicesPanel(gateway, session, sourceProof, linkedDevices, pairRequests,
                onRefresh = { refreshAll() }, onMessage = { message = it }, onDevicesChanged = { refreshAll() })
            HubTab.BOTS -> BotsPanel(gateway, session, bots, chats, createdBot,
                onCreated = { createdBot = it; refreshAll() }, onRefresh = { refreshAll() }, onMessage = { message = it }, onBotCreatedConsumed = { createdBot = null })
            HubTab.APPS -> MiniAppsPanel(gateway, session, miniApps, onRefresh = { refreshAll() }, onMessage = { message = it }, onLaunch = { app, grant -> miniAppLaunch = app to grant })
            HubTab.COMMUNITIES -> CommunitiesPanel(gateway, session, communities, chats, onRefresh = { refreshAll() }, onMessage = { message = it })
            HubTab.LOCATION -> LiveLocationPanel(gateway, session, chats, onMessage = { message = it })
            HubTab.WALLET -> WalletPanel(gateway, session, onMessage = { message = it })
            HubTab.OPS -> OperationsPanel(gateway, session, onMessage = { message = it })
        }
    }
    miniAppLaunch?.let { (app, grant) ->
        MiniAppWebViewScreen(
            app = app, grant = grant, supabaseUrl = BuildConfig.SUPABASE_URL,
            onClose = { scope.launch { gateway.revokeMiniAppLaunch(session, grant.launchId); miniAppLaunch = null } },
            onOpenChat = { chatId -> scope.launch { gateway.revokeMiniAppLaunch(session, grant.launchId); miniAppLaunch = null; onOpenChat(chatId) } }
        )
    }
}


@Composable
private fun LinkedDevicesPanel(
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

@Composable
private fun BotsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, bots: List<BotUi>, chats: List<ChatUi>, createdBot: CreatedBotUi?,
    onCreated: (CreatedBotUi) -> Unit, onRefresh: () -> Unit, onMessage: (String) -> Unit, onBotCreatedConsumed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var chosenBot by remember { mutableStateOf("") }
    val chosenBotRole = bots.firstOrNull { it.id == chosenBot }?.accessRole ?: "owner"
    var chosenChat by remember { mutableStateOf("") }
    var chosenChannel by remember { mutableStateOf("") }
    var allowRead by remember { mutableStateOf(true) }
    var allowSend by remember { mutableStateOf(false) }
    var botStartMessage by remember(chosenBot) { mutableStateOf("") }
    var botCommandsDraft by remember(chosenBot) { mutableStateOf("start - Начать работу\nhelp - Список команд") }
    var allowPost by remember { mutableStateOf(false) }
    var inlineEnabled by remember(chosenBot) { mutableStateOf(true) }
    var teamMembers by remember(chosenBot) { mutableStateOf<List<com.pulse.messenger.cloud.BotTeamMemberUi>>(emptyList()) }
    var developerUsername by remember(chosenBot) { mutableStateOf("") }
    var developerRole by remember(chosenBot) { mutableStateOf("developer") }
    var botAnalytics by remember(chosenBot) { mutableStateOf<com.pulse.messenger.cloud.BotAnalyticsUi?>(null) }
    var inlineQuery by remember(chosenBot) { mutableStateOf("") }
    var inlineResults by remember(chosenBot) { mutableStateOf<List<com.pulse.messenger.cloud.BotInlineResultUi>>(emptyList()) }
    val groups = chats.filter { it.kind == ChatKind.GROUP }
    val channels = chats.filter { it.kind == ChatKind.CHANNEL }
    LaunchedEffect(chosenBot) {
        if (chosenBot.isNotBlank()) {
            teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty()
            botAnalytics = gateway.getBotAnalytics(session, chosenBot).value
            gateway.getBotInlineEnabled(session, chosenBot).value?.let { inlineEnabled = it }
        } else { teamMembers = emptyList(); botAnalytics = null; inlineEnabled = true }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Создать бота") {
            OutlinedTextField(name, { name = it.take(64) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(username, { username = it.filter { c -> c.isLetterOrDigit() || c == '_' }.take(31) }, label = { Text("Username (например, helper_bot)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(description, { description = it.take(300) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = {
                scope.launch {
                    val result = gateway.createBot(session, name, username, description)
                    result.value?.let(onCreated)
                    onMessage(result.error ?: "Бот создан. Секрет показывается только один раз.")
                }
            }, enabled = name.trim().length >= 2 && username.matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$"))) { Text("Создать бота") }
            Text("Bot API: POST ${BuildConfig.SUPABASE_URL.trimEnd('/')}/functions/v1/bot-api с Authorization: Bearer pbot_… и JSON action. Методы: getMe, sendMessage, getUpdates (long polling), setWebhook, deleteWebhook, getWebhookInfo.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        createdBot?.let { bot ->
            HubCard("Сохраните токен — он больше не будет показан") {
                Text("@${bot.username}", fontWeight = FontWeight.Bold)
                Text(bot.token, fontSize = 11.sp)
                Button(onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Pulse Bot API token", bot.token))
                    onMessage("Токен скопирован. Храните его как пароль.")
                    onBotCreatedConsumed()
                }) { Text("Скопировать и скрыть") }
                TextButton(onClick = onBotCreatedConsumed) { Text("Скрыть") }
            }
        }
        HubCard("Разрешения бота в группах") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            EntityDropdown("Группа", groups.map { it.id to it.title }, chosenChat) { chosenChat = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowRead, { allowRead = it }); Text("Читать сообщения и получать обновления", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowSend, { allowSend = it }); Text("Отправлять сообщения", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.setBotChatPermission(session, chosenBot, chosenChat, allowRead, allowSend); onMessage(result.error ?: "Права бота сохранены.") } }, enabled = chosenBot.isNotBlank() && chosenChat.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить права группы") }
        }
        HubCard("Разрешения бота в каналах") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            EntityDropdown("Канал", channels.map { it.id to it.title }, chosenChannel) { chosenChannel = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowRead, { allowRead = it }); Text("Получать события канала", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowPost, { allowPost = it }); Text("Публиковать от имени бота", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.setBotChannelPermission(session, chosenBot, chosenChannel, allowRead, allowPost); onMessage(result.error ?: "Права канала сохранены.") } }, enabled = chosenBot.isNotBlank() && chosenChannel.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить права канала") }
        }
        HubCard("Приветствие и команды бота") {
            EntityDropdown("Бот для настройки", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            LaunchedEffect(chosenBot, bots) { botStartMessage = bots.firstOrNull { it.id == chosenBot }?.startMessage.orEmpty() }
            OutlinedTextField(botStartMessage, { botStartMessage = it.take(2000) }, label = { Text("Ответ на /start") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = { scope.launch { val result = gateway.setBotStartMessage(session, chosenBot, botStartMessage); onMessage(result.error ?: "Ответ /start сохранён."); onRefresh() } }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить /start") }
            OutlinedTextField(botCommandsDraft, { botCommandsDraft = it.take(12000) }, label = { Text("Команды: одна на строку, формат help - Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 4)
            Button(onClick = {
                val parsed = botCommandsDraft.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
                    val pair = line.split("-", limit = 2); if (pair.size != 2) null else pair[0].trim() to pair[1].trim()
                }.toList()
                scope.launch { val result = gateway.setBotCommands(session, chosenBot, parsed); onMessage(result.error ?: "Команды сохранены.") }
            }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer")) { Text("Сохранить меню команд") }
            Text("Bot API методы setMyCommands и getMyCommands доступны с токеном бота. /help выводит сохранённый список команд в разрешённой группе.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Inline mode и inline-запросы") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(inlineEnabled, { next ->
                    inlineEnabled = next
                    scope.launch { val result = gateway.setBotInlineEnabled(session, chosenBot, next); if (result.error != null) { inlineEnabled = !next; onMessage(result.error) } else onMessage("Inline mode ${if (next) "включён" else "выключен"}.") }
                }, enabled = chosenBot.isNotBlank() && chosenBotRole in setOf("owner", "manager", "developer"))
                Text("Разрешить @bot запросы", fontSize = 11.sp)
            }
            OutlinedTextField(inlineQuery, { inlineQuery = it.take(256) }, label = { Text("Текст inline-запроса") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = chosenBot.isNotBlank() && inlineEnabled && inlineQuery.length <= 256, onClick = {
                scope.launch {
                    val bot = bots.firstOrNull { it.id == chosenBot }
                    if (bot == null) { onMessage("Выберите бота."); return@launch }
                    val created = gateway.submitBotInlineQuery(session, bot.username, inlineQuery)
                    if (created.value == null) { onMessage(created.error ?: "Inline-запрос не создан."); return@launch }
                    var found: JSONObject? = null
                    for (attempt in 0 until 15) {
                        val result = gateway.getBotInlineQueryResults(session, created.value!!)
                        if (result.value?.optBoolean("answered") == true) {
                            found = result.value
                            break
                        }
                        if (attempt < 14) delay(400)
                    }
                    val rows = found?.optJSONArray("results")
                    inlineResults = if (rows == null) emptyList() else (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
                        com.pulse.messenger.cloud.BotInlineResultUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optString("message_text"))
                    } }
                    onMessage(if (found == null) "Бот не ответил на inline-запрос за 6 секунд." else "Получено результатов: ${inlineResults.size}.")
                }
            }) { Text("Запустить inline-запрос") }
            inlineResults.forEach { result ->
                HorizontalDivider()
                Text(result.title, fontWeight = FontWeight.SemiBold)
                Text(result.description, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(result.messageText, fontSize = 11.sp)
                Button(
                    enabled = chosenChat.isNotBlank() && result.messageText.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val sent = gateway.sendMessage(session, chosenChat, result.messageText)
                            onMessage(sent.error ?: "Результат отправлен в выбранный чат.")
                        }
                    }
                ) { Text("Отправить в выбранный чат") }
            }
            Text("Bot API методы answerInlineQuery, sendMessage с inline_keyboard и callback-query доступны для интеграций; интерфейс Pulse показывает результаты тестового inline-запроса.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Команда разработчиков и аналитика") {
            EntityDropdown("Бот", bots.map { it.id to "${it.name} (@${it.username})" }, chosenBot) { chosenBot = it }
            OutlinedTextField(developerUsername, { developerUsername = it.trim().removePrefix("@").take(64) }, label = { Text("Username разработчика") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            EntityDropdown("Роль", listOf("manager" to "Менеджер", "developer" to "Разработчик", "analyst" to "Аналитик"), developerRole) { developerRole = it }
            Button(enabled = chosenBot.isNotBlank() && chosenBotRole == "owner" && developerUsername.length >= 3, onClick = {
                scope.launch { val result = gateway.setBotDeveloper(session, chosenBot, developerUsername, developerRole); onMessage(result.error ?: "Участник добавлен в команду."); teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty(); developerUsername = "" }
            }) { Text("Добавить в команду") }
            teamMembers.forEach { member ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("@${member.username} · ${member.displayName}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(member.role, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (chosenBotRole == "owner") TextButton(onClick = { scope.launch { val result = gateway.removeBotDeveloper(session, chosenBot, member.userId); onMessage(result.error ?: "Участник исключён."); teamMembers = gateway.listBotTeam(session, chosenBot).value.orEmpty() } }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                }
            }
            botAnalytics?.let { stats ->
                HorizontalDivider()
                Text("Аналитика за ${stats.days} дней", fontWeight = FontWeight.SemiBold)
                Text("Обновления: ${stats.updates} · Сообщения: ${stats.messages} · Callback: ${stats.callbacks} · Inline: ${stats.inlineQueries} · Вступления: ${stats.memberships} · Активные пользователи: ${stats.activeUsers}", fontSize = 11.sp)
            }
            Text(if (chosenBotRole == "owner") "Владелец управляет составом команды. Менеджер/разработчик могут изменять настройки бота, аналитик имеет доступ только к статистике." else "Ваша роль: $chosenBotRole. Изменять состав команды может только владелец; аналитик не может менять настройки бота.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои боты") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            bots.forEach { bot ->
                HorizontalDivider()
                Text("${bot.name} · @${bot.username}", fontWeight = FontWeight.SemiBold)
                Text(if (bot.enabled) "Активен · токен ${bot.tokenPrefix.orEmpty()}…" else "Отключён", fontSize = 11.sp)
                Text("Ваша роль: ${bot.accessRole} · Создан: ${bot.createdAt.take(10)} · Использован: ${bot.lastUsedAt?.take(19) ?: "никогда"}", fontSize = 10.sp)
                if (bot.enabled && bot.accessRole == "owner") TextButton(onClick = { scope.launch { val result = gateway.revokeBot(session, bot.id); onMessage(result.error ?: "Токен бота отозван."); onRefresh() } }) { Text("Отозвать токен", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun MiniAppsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, apps: List<MiniAppUi>, onRefresh: () -> Unit,
    onMessage: (String) -> Unit, onLaunch: (MiniAppUi, MiniAppLaunchUi) -> Unit
) {
    val scope = rememberCoroutineScope()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var origin by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/") }
    var developerContact by remember { mutableStateOf("") }
    var privacyPolicyUrl by remember { mutableStateOf("") }
    var termsUrl by remember { mutableStateOf("") }
    var iconUrl by remember { mutableStateOf("") }
    var catalogQuery by remember { mutableStateOf("") }
    var catalogResults by remember { mutableStateOf<List<MiniAppUi>>(emptyList()) }
    var publicApp by remember { mutableStateOf(false) }
    var basic by remember { mutableStateOf(true) }
    var chatsScope by remember { mutableStateOf(false) }
    var sendScope by remember { mutableStateOf(false) }
    var launchCandidate by remember { mutableStateOf<MiniAppUi?>(null) }
    var versionHistory by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Зарегистрировать Mini App") {
            OutlinedTextField(title, { title = it.take(64) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(description, { description = it.take(280) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(origin, { origin = it.trim().take(240) }, label = { Text("HTTPS origin, например https://apps.example.com") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(path, { path = it.take(512) }, label = { Text("Путь запуска") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(developerContact, { developerContact = it.take(254) }, label = { Text("Контакт разработчика (email)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(privacyPolicyUrl, { privacyPolicyUrl = it.take(2048) }, label = { Text("HTTPS URL политики конфиденциальности") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(termsUrl, { termsUrl = it.take(2048) }, label = { Text("HTTPS URL условий использования") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(iconUrl, { iconUrl = it.take(2048) }, label = { Text("HTTPS URL иконки") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(basic, { basic = it }); Text("Профиль пользователя", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(chatsScope, { chatsScope = it }); Text("Список доступных чатов", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sendScope, { sendScope = it }); Text("Отправка сообщений", fontSize = 11.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(publicApp, { publicApp = it }); Text("Публичное приложение", fontSize = 11.sp) }
            Text("Платёжные операции не включены: их нельзя безопасно разрешить без подключённого платёжного провайдера, серверного checkout и проверки webhook.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                val permissions = buildList { if (basic) add("basic_profile"); if (chatsScope) add("open_chat"); if (sendScope) add("send_message") }
                scope.launch {
                    val result = gateway.registerMiniApp(session, title, description, origin, path, permissions, publicApp, developerContact, privacyPolicyUrl, termsUrl, iconUrl)
                    onMessage(result.error ?: "Mini App зарегистрировано.")
                    if (result.value != null) { title = ""; description = ""; developerContact = ""; privacyPolicyUrl = ""; termsUrl = ""; iconUrl = ""; onRefresh() }
                }
            }, enabled = title.trim().length >= 2 && origin.startsWith("https://") && path.startsWith("/") && (basic || chatsScope || sendScope)) { Text("Зарегистрировать") }
        }
        HubCard("Публичный каталог Mini Apps") {
            OutlinedTextField(catalogQuery, { catalogQuery = it.take(80) }, label = { Text("Поиск по названию и описанию") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { scope.launch { val result = gateway.discoverMiniApps(session, catalogQuery); catalogResults = result.value.orEmpty(); if (result.error != null) onMessage(result.error) } }) { Text("Найти приложения") }
            catalogResults.forEach { app ->
                HorizontalDivider()
                Text(app.title, fontWeight = FontWeight.SemiBold)
                Text(app.description, fontSize = 11.sp)
                Text("Разработчик: ${app.developerContact.ifBlank { "контакт не опубликован" }}", fontSize = 10.sp)
                if (app.privacyPolicyUrl.isNotBlank()) TextButton(onClick = { runCatching { uriHandler.openUri(app.privacyPolicyUrl) } }) { Text("Политика конфиденциальности") }
                if (app.termsUrl.isNotBlank()) TextButton(onClick = { runCatching { uriHandler.openUri(app.termsUrl) } }) { Text("Условия использования") }
                Button(onClick = { launchCandidate = app }) { Text("Открыть") }
            }
        }
        HubCard("Мои Mini Apps") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            apps.forEach { app ->
                HorizontalDivider()
                Text(app.title, fontWeight = FontWeight.SemiBold)
                Text("${app.origin}${app.launchPath}", fontSize = 10.sp)
                Text("Разрешения: ${app.permissions.joinToString()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Разработчик: ${app.developerContact.ifBlank { "не указан" }}", fontSize = 10.sp)
                if (app.privacyPolicyUrl.isNotBlank()) Text("Политика: ${app.privacyPolicyUrl}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (app.termsUrl.isNotBlank()) Text("Условия: ${app.termsUrl}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { launchCandidate = app }) { Text("Открыть") }
                    if (app.ownerId == session.userId) {
                        TextButton(onClick = { scope.launch {
                            val manifest = JSONObject().put("title", app.title).put("description", app.description)
                                .put("origin", app.origin).put("launch_path", app.launchPath)
                                .put("permissions", JSONArray(app.permissions)).put("developer_contact", app.developerContact)
                                .put("privacy_policy_url", app.privacyPolicyUrl).put("terms_url", app.termsUrl).put("icon_url", app.iconUrl)
                            val result = gateway.miniAppDeveloperApi(session, JSONObject().put("action", "submit_version").put("app_id", app.id).put("manifest", manifest))
                            onMessage(result.error ?: "Новая версия отправлена на проверку (${result.value?.optString("version_id") ?: ""}).")
                            onRefresh()
                        } }) { Text("Новая версия") }
                        TextButton(onClick = { scope.launch {
                            val result = gateway.miniAppDeveloperApi(session, JSONObject().put("action", "version_history").put("app_id", app.id))
                            val versions = result.value?.optJSONArray("versions")
                            versionHistory = versionHistory + (app.id to (versions?.toString(2) ?: "История недоступна"))
                            if (result.error != null) onMessage(result.error)
                        } }) { Text("История") }
                        TextButton(onClick = { scope.launch { val result = gateway.removeMiniApp(session, app.id); onMessage(result.error ?: "Mini App отключено."); onRefresh() } }) { Text("Отключить", color = MaterialTheme.colorScheme.error) }
                    }
                }
                versionHistory[app.id]?.let { history -> SelectionContainer { Text(history, fontSize = 9.sp) } }
            }
            if (apps.isEmpty()) Text("Список приложений пока пуст.", fontSize = 12.sp)
        }
    }
    launchCandidate?.let { app ->
        AlertDialog(
            onDismissRequest = { launchCandidate = null },
            title = { Text("Разрешения Mini App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${app.title} запрашивает доступ к следующим возможностям:")
                    Text("Разработчик: ${app.developerContact.ifBlank { "контакт не указан" }}", fontSize = 11.sp)
                    app.permissions.forEach { permission ->
                        Text("• " + when (permission) {
                            "basic_profile" -> "Основные данные профиля"
                            "open_chat" -> "Открытие выбранного вами чата"
                            "send_message" -> "Отправка сообщений после вашего действия"
                            else -> "Неизвестное разрешение: $permission"
                        }, fontSize = 13.sp)
                    }
                    if (app.privacyPolicyUrl.isNotBlank()) Text("Политика: ${app.privacyPolicyUrl}", fontSize = 10.sp)
                    if (app.termsUrl.isNotBlank()) Text("Условия: ${app.termsUrl}", fontSize = 10.sp)
                    Text("Доступ ограничен короткоживущим разрешением. Mini App не получает ваш Supabase access/refresh token. Это WebView в процессе приложения, а не отдельный OS sandbox.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(enabled = app.permissions.all { it in setOf("basic_profile", "open_chat", "send_message") }, onClick = {
                    launchCandidate = null
                    scope.launch {
                        val result = gateway.createMiniAppLaunch(session, app.id)
                        if (result.value != null) onLaunch(app, result.value)
                        else onMessage(result.error ?: "Не удалось запустить приложение.")
                    }
                }) { Text("Разрешить и открыть") }
            },
            dismissButton = { TextButton(onClick = { launchCandidate = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun WalletPanel(gateway: SupabaseGateway, session: SupabaseSession, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var overview by remember { mutableStateOf<JSONObject?>(null) }
    suspend fun refresh() {
        loading = true
        val result = gateway.walletAccountApi(session, JSONObject().put("action", "overview"))
        overview = result.value
        loading = false
        if (result.error != null) onMessage(result.error)
    }
    LaunchedEffect(session.userId) { refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pulse Wallet", modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            TextButton(enabled = !loading, onClick = { scope.launch { refresh() } }) { Text(if (loading) "…" else "Обновить") }
        }
        val runtime = overview?.optJSONObject("runtime")
        val transfers = runtime?.optBoolean("transfers_enabled") == true
        val escrow = runtime?.optBoolean("escrow_enabled") == true
        val topups = runtime?.optBoolean("provider_topups_enabled") == true
        val withdrawals = runtime?.optBoolean("withdrawals_enabled") == true
        HubCard("Состояние финансовых функций") {
            if (runtime == null) {
                Text("Серверное состояние не получено. Статус операций неизвестен; интерфейс остаётся закрытым.", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
            } else {
                Text(if (transfers && escrow && topups && withdrawals) "Функции включены сервером" else "Денежные операции отключены", fontWeight = FontWeight.SemiBold,
                    color = if (transfers || escrow || topups || withdrawals) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Text("P2P: ${if (transfers) "включено" else "отключено"} · Escrow: ${if (escrow) "включено" else "отключено"}", fontSize = 12.sp)
                Text("Пополнение: ${if (topups) "включено" else "отключено"} · Вывод: ${if (withdrawals) "включено" else "отключено"}", fontSize = 12.sp)
                Text("Юридическая проверка: ${if (runtime.optBoolean("legal_review_passed")) "подтверждена" else "не подтверждена"}", fontSize = 11.sp)
                Text("Приёмка PSP: ${if (runtime.optBoolean("psp_live_acceptance_passed")) "подтверждена" else "не подтверждена"}", fontSize = 11.sp)
            }
            Text("В этой версии экран работает в режиме просмотра. Переводы и escrow нельзя включить из приложения; это требует юридической и платёжной приёмки и серверного решения.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои балансы") {
            val accounts = overview?.optJSONArray("accounts")
            if (overview == null) Text("Баланс пока недоступен: сервер не подтвердил состояние кошелька.", fontSize = 12.sp)
            else if (accounts == null || accounts.length() == 0) Text("Кошельки ещё не созданы.", fontSize = 12.sp)
            else for (i in 0 until accounts.length()) {
                val row = accounts.optJSONObject(i) ?: continue
                val currency = row.optString("currency", "EUR")
                val minor = row.optLong("balance_minor")
                Text("${String.format(Locale.ROOT, "%.2f", minor / 100.0)} $currency · ${row.optString("status")}", fontWeight = FontWeight.SemiBold)
            }
        }
        HubCard("Последние операции") {
            val tx = overview?.optJSONArray("transactions")
            if (overview == null) Text("История операций недоступна.", fontSize = 12.sp)
            else if (tx == null || tx.length() == 0) Text("Операций пока нет.", fontSize = 12.sp)
            else for (i in 0 until minOf(tx.length(), 30)) {
                val row = tx.optJSONObject(i) ?: continue
                Text("${row.optString("transaction_type")} · ${row.optLong("amount_minor") / 100.0} ${row.optString("currency")} · ${row.optString("status")}", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun OperationsPanel(gateway: SupabaseGateway, session: SupabaseSession, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var dashboard by remember { mutableStateOf<JSONObject?>(null) }
    var tickets by remember { mutableStateOf<JSONArray?>(null) }
    var hours by remember { mutableStateOf(24) }
    suspend fun refresh() {
        loading = true
        val dash = gateway.opsAdminApi(session, JSONObject().put("action", "dashboard").put("hours", hours))
        val ticketResult = gateway.opsAdminApi(session, JSONObject().put("action", "list_tickets").put("limit", 50))
        dashboard = dash.value?.optJSONObject("dashboard")
        tickets = ticketResult.value?.optJSONArray("tickets")
        loading = false
        if (dash.error != null || ticketResult.error != null) onMessage(dash.error ?: ticketResult.error ?: "Operations API недоступен.")
    }
    LaunchedEffect(session.userId, hours) { refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Support / Operations", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(enabled = !loading, onClick = { scope.launch { refresh() } }) { Text(if (loading) "…" else "Обновить") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(24, 72, 168).forEach { value -> FilterChip(selected = hours == value, onClick = { hours = value }, label = { Text("${value} ч") }) }
        }
        HubCard("Операционная сводка") {
            if (dashboard == null) Text("Доступ разрешается только сотрудникам Operations. Если вы не назначены в соответствующую роль, сервер вернёт отказ.", fontSize = 12.sp)
            else SelectionContainer { Text(dashboard!!.toString(2), fontSize = 10.sp) }
        }
        HubCard("Очередь поддержки") {
            val rows = tickets
            if (rows == null) Text("Очередь недоступна или у аккаунта нет роли поддержки.", fontSize = 12.sp)
            else if (rows.length() == 0) Text("Открытых обращений нет.", fontSize = 12.sp)
            else for (i in 0 until minOf(rows.length(), 50)) {
                val row = rows.optJSONObject(i) ?: continue
                Text("${row.optString("subject", "Обращение")} · ${row.optString("status")} · ${row.optString("priority")}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text(row.optString("created_at"), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Этот экран не заменяет 24/7 дежурную команду и внешний paging/monitoring. Требуются назначенные сотрудники, runbooks и проверенные alert endpoints.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CommunitiesPanel(
    gateway: SupabaseGateway, session: SupabaseSession, communities: List<CommunityUi>, chats: List<ChatUi>,
    onRefresh: () -> Unit, onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var privateCommunity by remember { mutableStateOf(false) }
    var inviteCode by remember { mutableStateOf("") }
    var publicQuery by remember { mutableStateOf("") }
    var publicCommunities by remember { mutableStateOf<List<PublicCommunityUi>>(emptyList()) }
    var isAnnouncementChannel by remember { mutableStateOf(false) }
    var selectedCommunity by remember { mutableStateOf("") }
    var selectedChat by remember { mutableStateOf("") }
    var selectedChannel by remember { mutableStateOf("") }
    var communityChildren by remember { mutableStateOf<List<CommunityChildUi>>(emptyList()) }
    var communityAnalytics by remember { mutableStateOf<CommunityAnalyticsUi?>(null) }
    var communityAnalyticsError by remember { mutableStateOf<String?>(null) }
    var hierarchy by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityHierarchyUi>>(emptyList()) }
    var communityMembers by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityMemberUi>>(emptyList()) }
    var communityAudit by remember { mutableStateOf<List<com.pulse.messenger.cloud.CommunityAuditUi>>(emptyList()) }
    var selectedParent by remember { mutableStateOf("") }
    var selectedMember by remember { mutableStateOf("") }
    var memberRole by remember { mutableStateOf("member") }
    LaunchedEffect(selectedCommunity) {
        communityChildren = if (selectedCommunity.isBlank()) emptyList() else gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty()
        hierarchy = if (selectedCommunity.isBlank()) emptyList() else gateway.loadCommunityHierarchy(session, selectedCommunity).value.orEmpty()
        val selected = communities.firstOrNull { it.id == selectedCommunity }
        if (selected?.role in setOf("owner", "admin")) {
            val result = gateway.loadCommunityAnalytics(session, selectedCommunity)
            communityAnalytics = result.value
            communityAnalyticsError = result.error
            communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty()
            communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty()
        } else { communityAnalytics = null; communityAnalyticsError = null; communityMembers = emptyList(); communityAudit = emptyList() }
    }
    val groups = chats.filter { it.kind == ChatKind.GROUP }
    val channels = chats.filter { it.kind == ChatKind.CHANNEL }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Создать сообщество") {
            OutlinedTextField(title, { title = it.take(80) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(500) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(privateCommunity, { privateCommunity = it }); Text("Приватное сообщество", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.createCommunity(session, title, description, privateCommunity); onMessage(result.error ?: "Сообщество создано. Код приглашения: ${result.value?.second}"); title = ""; onRefresh() } }, enabled = title.trim().length >= 3) { Text("Создать") }
        }
        HubCard("Вступить по приглашению") {
            OutlinedTextField(inviteCode, { inviteCode = it.filter(Char::isLetterOrDigit).take(32) }, label = { Text("32-символьный код") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { scope.launch { val result = gateway.joinCommunity(session, inviteCode); onMessage(result.error ?: "Вы вступили в сообщество."); inviteCode = ""; onRefresh() } }, enabled = inviteCode.length == 32) { Text("Вступить") }
        }
        HubCard("Открытые сообщества") {
            OutlinedTextField(publicQuery, { publicQuery = it.take(80) }, label = { Text("Поиск по названию") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = { scope.launch { val result = gateway.discoverPublicCommunities(session, publicQuery); publicCommunities = result.value.orEmpty(); if (result.error != null) onMessage(result.error) } }) { Text("Найти") }
            publicCommunities.forEach { community ->
                HorizontalDivider()
                Text(community.title, fontWeight = FontWeight.SemiBold)
                Text("${community.membersCount} участников · ${community.groupsCount} групп · ${community.channelsCount} каналов", fontSize = 10.sp)
                Text(community.description, fontSize = 11.sp)
                TextButton(onClick = { scope.launch { val result = gateway.joinPublicCommunity(session, community.id); onMessage(result.error ?: "Вы вступили в ${community.title}."); publicCommunities = publicCommunities.filterNot { it.id == community.id }; onRefresh() } }) { Text("Вступить") }
            }
            if (publicCommunities.isEmpty()) Text("Найдите открытые сообщества — приватные доступны только по коду приглашения.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Структура сообщества") {
            EntityDropdown("Сообщество", communities.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Группа", groups.map { it.id to it.title }, selectedChat) { selectedChat = it }
            Button(onClick = { scope.launch { val result = gateway.linkCommunityChat(session, selectedCommunity, selectedChat); onMessage(result.error ?: "Группа добавлена в сообщество."); onRefresh() } }, enabled = selectedCommunity.isNotBlank() && selectedChat.isNotBlank()) { Text("Добавить группу") }
            EntityDropdown("Канал", channels.map { it.id to it.title }, selectedChannel) { selectedChannel = it }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(isAnnouncementChannel, { isAnnouncementChannel = it }); Text("Это канал объявлений", fontSize = 11.sp) }
            Button(onClick = { scope.launch { val result = gateway.linkCommunityChannel(session, selectedCommunity, selectedChannel, isAnnouncementChannel); onMessage(result.error ?: "Канал добавлен в структуру сообщества."); communityChildren = gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty(); onRefresh() } }, enabled = selectedCommunity.isNotBlank() && selectedChannel.isNotBlank()) { Text("Добавить канал") }
            Text("Сообщество связывает группы, каналы обсуждений и отдельный канал объявлений. Членство распространяется на подключённые дочерние ресурсы; исходные роли владельцев/администраторов сохраняются.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Мои сообщества") {
            TextButton(onClick = onRefresh) { Text("Обновить") }
            if (selectedCommunity.isNotBlank()) {
                communityAnalytics?.let { stats ->
                    Text("Аналитика сообщества за 30 дней", fontWeight = FontWeight.SemiBold)
                    Text("${stats.members} участников · ${stats.groups} групп · ${stats.channels} каналов", fontSize = 12.sp)
                    Text("${stats.activeMembers30d} активных участников · ${stats.groupMessages30d} сообщений в группах · ${stats.channelPosts30d} публикаций в каналах", fontSize = 11.sp)
                }
                communityAnalyticsError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 10.sp) }
            }
            if (selectedCommunity.isNotBlank()) {
                Text("Структура выбранного сообщества", fontWeight = FontWeight.SemiBold)
                communityChildren.forEach { child ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(when (child.kind) { "group" -> "Группа · ${child.title}"; "announcement" -> "Объявления · ${child.title}"; else -> "Канал · ${child.title}" }, fontSize = 12.sp)
                            Text(child.id, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { scope.launch { val result = gateway.unlinkCommunityChild(session, selectedCommunity, child); onMessage(result.error ?: "Связь удалена."); communityChildren = gateway.loadCommunityChildren(session, selectedCommunity).value.orEmpty(); onRefresh() } }) { Text("Убрать", color = MaterialTheme.colorScheme.error) }
                    }
                }
                if (communityChildren.isEmpty()) Text("В сообщество пока не добавлены группы и каналы.", fontSize = 11.sp)
            }
            communities.forEach { community ->
                HorizontalDivider()
                Text(community.title, fontWeight = FontWeight.SemiBold)
                Text("${community.membersCount} участников · ${community.groupsCount} групп · ${community.channelsCount} каналов · ${community.role}", fontSize = 11.sp)
                community.inviteCode?.let { Text("Код приглашения: $it", fontSize = 10.sp) }
                if (community.role != "owner") TextButton(onClick = { scope.launch { val result = gateway.leaveCommunity(session, community.id); onMessage(result.error ?: "Вы вышли из сообщества."); onRefresh() } }) { Text("Выйти", color = MaterialTheme.colorScheme.error) }
                else {
                    Text("Вы владелец сообщества.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { scope.launch { val result = gateway.deleteCommunity(session, community.id); onMessage(result.error ?: "Сообщество удалено."); onRefresh() } }) { Text("Удалить сообщество", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        HubCard("Вложенная структура") {
            Text("Глубина иерархии ограничена восемью уровнями. Родительская роль owner/admin наследуется как admin; прямые роли дочернего сообщества имеют приоритет.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            EntityDropdown("Дочернее сообщество", communities.filter { it.id != selectedCommunity }.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Родительское сообщество", listOf("" to "Без родителя") + communities.filter { it.id != selectedCommunity }.map { it.id to it.title }, selectedParent) { selectedParent = it }
            Button(enabled = selectedCommunity.isNotBlank(), onClick = {
                scope.launch { val result = gateway.setCommunityParent(session, selectedCommunity, selectedParent.takeIf { it.isNotBlank() }); onMessage(result.error ?: "Иерархия обновлена."); hierarchy = gateway.loadCommunityHierarchy(session, selectedCommunity).value.orEmpty(); onRefresh() }
            }) { Text("Сохранить родительскую связь") }
            hierarchy.forEach { node ->
                Text("${"  ".repeat(node.depth)}${node.title} · ${node.role}", fontSize = 11.sp)
            }
        }
        HubCard("Участники и роли") {
            Text("Выберите сообщество для управления. Администратор не может назначить другого администратора или удалить владельца.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            EntityDropdown("Сообщество", communities.map { it.id to it.title }, selectedCommunity) { selectedCommunity = it }
            EntityDropdown("Участник", communityMembers.map { it.userId to "${it.displayName.ifBlank { it.username }} (@${it.username}) · ${it.role}" }, selectedMember) { selectedMember = it }
            EntityDropdown("Роль", listOf("member" to "Участник", "admin" to "Администратор"), memberRole) { memberRole = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = selectedCommunity.isNotBlank() && selectedMember.isNotBlank(), onClick = {
                    scope.launch { val result = gateway.setCommunityMemberRole(session, selectedCommunity, selectedMember, memberRole); onMessage(result.error ?: "Роль участника изменена."); communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty(); communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() }
                }) { Text("Изменить роль") }
                TextButton(enabled = selectedCommunity.isNotBlank() && selectedMember.isNotBlank(), onClick = {
                    scope.launch { val result = gateway.removeCommunityMember(session, selectedCommunity, selectedMember); onMessage(result.error ?: "Участник удалён."); communityMembers = gateway.loadCommunityMembers(session, selectedCommunity).value.orEmpty(); communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            }
            communityMembers.forEach { member -> Text("${member.displayName.ifBlank { member.username }} · ${member.role}", fontSize = 11.sp) }
        }
        HubCard("Журнал действий сообщества") {
            TextButton(onClick = { scope.launch { communityAudit = gateway.loadCommunityAudit(session, selectedCommunity).value.orEmpty() } }, enabled = selectedCommunity.isNotBlank()) { Text("Обновить журнал") }
            communityAudit.forEach { event ->
                HorizontalDivider()
                Text(event.action, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Text("${event.createdAt.take(19).replace('T',' ')} · ${event.actorId ?: "Система"} · ${event.targetUserId ?: "—"}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(event.details.toString().take(500), fontSize = 10.sp)
            }
            if (communityAudit.isEmpty()) Text("Событий пока нет или у текущей роли нет доступа к журналу.", fontSize = 10.sp)
        }
    }
}

@Composable
private fun LiveLocationPanel(gateway: SupabaseGateway, session: SupabaseSession, chats: List<ChatUi>, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedChat by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf(60) }
    var activeSessionId by remember { mutableStateOf<String?>(null) }
    var locations by remember { mutableStateOf<List<LiveLocationUi>>(emptyList()) }
    var routePoints by remember { mutableStateOf<List<LiveLocationRoutePointUi>>(emptyList()) }
    var selectedRouteSession by remember { mutableStateOf<String?>(null) }
    var recordRoute by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun refresh() {
        val chatId = selectedChat
        if (chatId.isBlank()) return
        scope.launch { val result = gateway.listLiveLocations(session, chatId); locations = result.value.orEmpty(); if (result.error != null) onMessage(result.error) }
    }
    fun startServiceFor(id: String, expiresAt: Long, includeRoute: Boolean) {
        val intent = Intent(context, com.pulse.messenger.location.LiveLocationService::class.java).apply {
            action = com.pulse.messenger.location.LiveLocationService.ACTION_START
            putExtra(com.pulse.messenger.location.LiveLocationService.EXTRA_SESSION_ID, id)
            putExtra(com.pulse.messenger.location.LiveLocationService.EXTRA_EXPIRES_AT, expiresAt)
            putExtra(com.pulse.messenger.location.LiveLocationService.EXTRA_RECORD_ROUTE, includeRoute)
        }
        ContextCompat.startForegroundService(context, intent)
    }
    fun startLocationSession() {
        if (selectedChat.isBlank() || busy) return
        scope.launch {
            busy = true
            val created = gateway.startLiveLocation(session, selectedChat, duration, recordRoute = recordRoute)
            if (created.value != null) {
                activeSessionId = created.value
                startServiceFor(created.value, System.currentTimeMillis() + duration * 60_000L, recordRoute)
                onMessage("Трансляция геопозиции запущена на $duration минут.")
                refresh()
            } else onMessage(created.error ?: "Не удалось запустить трансляцию.")
            busy = false
        }
    }
    val requestLocationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true) startLocationSession()
        else onMessage("Разрешение на геолокацию не выдано.")
    }
    LaunchedEffect(session.userId) {
        val saved = com.pulse.messenger.location.LiveLocationSessionStore(context).read()
        if (saved != null) {
            activeSessionId = saved.sessionId
            startServiceFor(saved.sessionId, saved.expiresAtEpochMs, saved.recordRoute)
        }
    }
    LaunchedEffect(selectedChat) { routePoints = emptyList(); selectedRouteSession = null; refresh() }
    LaunchedEffect(selectedChat) {
        while (selectedChat.isNotBlank()) { delay(10_000); refresh() }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubCard("Непрерывная геопозиция") {
            EntityDropdown("Группа", chats.filter { it.kind == ChatKind.GROUP }.map { it.id to it.title }, selectedChat) { selectedChat = it }
            Text("Срок: ${if (duration >= 60) "${duration / 60} ч" else "$duration мин"}", fontSize = 12.sp)
            Slider(value = duration.toFloat(), onValueChange = { duration = listOf(15,30,60,120,240,480,720,1440).minBy { n -> kotlin.math.abs(n - it.toInt()) } }, valueRange = 15f..1440f)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) { listOf(15,30,60,120,240,480,720,1440).forEach { value -> FilterChoice(if (value >= 60) "${value / 60} ч" else "$value м", duration == value) { duration = value } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Сохранять маршрут", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text("Точки маршрута доступны участникам группы 24 часа. По умолчанию выключено.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = recordRoute, onCheckedChange = { recordRoute = it }, enabled = activeSessionId == null && !busy)
            }
            Button(onClick = {
                val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (fine || coarse) startLocationSession()
                else requestLocationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }, enabled = selectedChat.isNotBlank() && !busy && activeSessionId == null) { Text(if (busy) "Запуск…" else "Начать трансляцию") }
            activeSessionId?.let { id ->
                Text("Активный сеанс: $id", fontSize = 10.sp)
                TextButton(onClick = { scope.launch { gateway.stopLiveLocation(session,id); context.stopService(Intent(context, com.pulse.messenger.location.LiveLocationService::class.java)); activeSessionId = null; refresh(); onMessage("Трансляция остановлена.") } }) { Text("Остановить трансляцию", color = MaterialTheme.colorScheme.error) }
            }
            Text("Обновление выполняется в foreground service примерно каждые 15 секунд. Геолокация автоматически прекращается по окончании выбранного срока.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HubCard("Участники на карте") {
            TextButton(onClick = { refresh() }, enabled = selectedChat.isNotBlank()) { Text("Обновить карту") }
            if (locations.isNotEmpty()) LiveLocationMap(locations, routePoints)

            locations.forEach { point ->
                HorizontalDivider()
                Text(point.displayName, fontWeight = FontWeight.SemiBold)
                Text("${"%.5f".format(Locale.US, point.latitude)}, ${"%.5f".format(Locale.US, point.longitude)} · точность ${point.accuracyMeters?.let { "%.0f м".format(Locale.US,it) } ?: "неизвестна"}", fontSize = 11.sp)
                Text("Обновлено: ${point.updatedAt.take(19).replace('T',' ')} · до ${point.expiresAt.take(19).replace('T',' ')}", fontSize = 10.sp)
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${point.latitude},${point.longitude}?q=${point.latitude},${point.longitude}(${Uri.encode(point.displayName)})"))) }) { Text("Открыть во внешней карте") }
                if (point.userId == session.userId || point.sessionId == activeSessionId) TextButton(onClick = { scope.launch {
                    val route = gateway.listLiveLocationRoute(session, point.sessionId)
                    if (route.error != null) onMessage(route.error) else { routePoints = route.value.orEmpty(); selectedRouteSession = point.sessionId }
                } }) { Text(if (selectedRouteSession == point.sessionId) "Обновить маршрут" else "Показать маршрут") }
                if (point.userId == session.userId) TextButton(onClick = { scope.launch { gateway.stopLiveLocation(session, point.sessionId); if (activeSessionId == point.sessionId) { context.stopService(Intent(context, com.pulse.messenger.location.LiveLocationService::class.java)); activeSessionId = null }; refresh(); onMessage("Ваша трансляция остановлена.") } }) { Text("Остановить", color = MaterialTheme.colorScheme.error) }
            }
            if (locations.isEmpty()) Text("Пока нет действующих трансляций в выбранной группе.", fontSize = 12.sp)
        }
    }
}

@Composable
private fun MiniAppWebViewScreen(app: MiniAppUi, grant: MiniAppLaunchUi, supabaseUrl: String, onClose: () -> Unit, onOpenChat: (String) -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    val registered = remember(app.origin) { Uri.parse(app.origin) }
    // Never put a launch bearer token in a URL fragment/query: it can leak through
    // browser history, screenshots, copied links and referrer handling.
    val url = remember(app.id) { app.origin.trimEnd('/') + app.launchPath }
    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading(); loadUrl("about:blank"); clearHistory(); removeAllViews(); destroy()
            }
            webView = null
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(app.title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = onClose) { Text("Закрыть") }
        }
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
            WebView.setWebContentsDebuggingEnabled(false)
            WebView(ctx).apply {
                webView = this
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.allowFileAccessFromFileURLs = false
                settings.allowUniversalAccessFromFileURLs = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mediaPlaybackRequiresUserGesture = true
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.databaseEnabled = false
                if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
                android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url
                        if (target.scheme == "pulse" && target.host == "open-chat") {
                            val id = target.getQueryParameter("chat_id").orEmpty()
                            if (id.matches(Regex("[0-9a-fA-F-]{36}"))) onOpenChat(id)
                            return true
                        }
                        val targetPort = if (target.port == -1) 443 else target.port
                        val originPort = if (registered.port == -1) 443 else registered.port
                        val allowed = target.scheme == "https" && target.userInfo == null &&
                            target.host.equals(registered.host, true) && targetPort == originPort
                        return !allowed
                    }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                        val target = request.url
                        val targetPort = if (target.port == -1) 443 else target.port
                        val originPort = if (registered.port == -1) 443 else registered.port
                        val sameAppOrigin = target.scheme == "https" && target.userInfo == null && target.host.equals(registered.host, true) && targetPort == originPort
                        val apiUri = Uri.parse(supabaseUrl.trimEnd('/') + "/functions/v1/mini-app-api")
                        val isPulseApi = target.scheme == "https" && target.host.equals(apiUri.host, true) &&
                            (if (target.port == -1) 443 else target.port) == (if (apiUri.port == -1) 443 else apiUri.port) &&
                            target.path == apiUri.path
                        if (sameAppOrigin || isPulseApi || target.scheme == "data" || target.scheme == "blob") return null
                        return android.webkit.WebResourceResponse("text/plain", "UTF-8", 403, "Blocked by Mini App origin policy", mapOf("Cache-Control" to "no-store"), java.io.ByteArrayInputStream(byteArrayOf()))
                    }
                    override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                        handler.cancel()
                    }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        // A crashed/evicted renderer loses all page authority; close the Mini App
                        // rather than attempting to resurrect a potentially stale launch grant.
                        runCatching { view.stopLoading(); view.loadUrl("about:blank"); view.destroy() }
                        if (webView === view) webView = null
                        onClose()
                        return true
                    }
                    override fun onPageFinished(view: WebView, pageUrl: String?) {
                        super.onPageFinished(view, pageUrl)
                        val loaded = runCatching { Uri.parse(pageUrl.orEmpty()) }.getOrNull()
                        val loadedPort = loaded?.port?.takeIf { it != -1 } ?: 443
                        val originPort = registered.port.takeIf { it != -1 } ?: 443
                        if (loaded?.scheme != "https" || loaded.userInfo != null || !loaded.host.equals(registered.host, true) || loadedPort != originPort) return
                        val token = JSONObject.quote(grant.token)
                        val api = JSONObject.quote(supabaseUrl.trimEnd('/') + "/functions/v1/mini-app-api")
                        val scopes = JSONArray(grant.permissions).toString()
                        val sdk = """
                            (() => {
                              if (Object.prototype.hasOwnProperty.call(window, 'Pulse')) return;
                              const token = $token, api = $api, scopes = new Set($scopes);
                              const sdk = Object.freeze({
                                permissions: Object.freeze(Array.from(scopes)),
                                async request(action, payload = {}) {
                                  const response = await fetch(api, {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({...payload, action, launch_token:token})});
                                  const data = await response.json(); if (!response.ok) throw new Error(data.error || 'pulse_api_error'); return data.result;
                                },
                                openChat(chatId) { if (!scopes.has('open_chat')) throw new Error('permission_denied'); if (!/^[0-9a-f-]{36}$/i.test(chatId)) throw new Error('invalid_chat_id'); location.href = 'pulse://open-chat?chat_id=' + encodeURIComponent(chatId); }
                              });
                              Object.defineProperty(window, 'Pulse', { value: sdk, enumerable: true, configurable: false, writable: false });
                            })();
                        """.trimIndent()
                        view.evaluateJavascript(sdk, null)
                    }
                }
                loadUrl(url)
            }
        }, update = { })
    }
}

@Composable
private fun LiveLocationMap(points: List<LiveLocationUi>, route: List<LiveLocationRoutePointUi>) {
    val json = remember(points, route) {
        val markers = JSONArray().apply {
            points.forEach { point -> put(JSONObject().put("lat", point.latitude).put("lon", point.longitude).put("name", point.displayName).put("updated", point.updatedAt)) }
        }
        val routeJson = JSONArray().apply { route.forEach { point -> put(JSONArray().put(point.latitude).put(point.longitude)) } }
        JSONObject().put("markers", markers).put("route", routeJson).toString()
    }
    val html = remember {
        """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0"><link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css"><style>html,body,#map{height:100%;margin:0;background:#f2f2f2}</style></head><body><div id="map"></div><script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script><script>
        const map=L.map('map').setView([55.75,37.61],4); L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap contributors'}).addTo(map); const markers=L.featureGroup().addTo(map);
        let routeLine=null; window.updatePoints=(payload)=>{markers.clearLayers(); const bounds=[]; const items=payload.markers||[]; (items).forEach(p=>{const m=L.marker([p.lat,p.lon]).addTo(markers); const box=document.createElement('div'); const title=document.createElement('strong'); title.textContent=String(p.name||'Участник'); const sub=document.createElement('div'); sub.textContent=String(p.updated||''); box.append(title,sub); m.bindPopup(box); bounds.push([p.lat,p.lon]);}); if(routeLine){map.removeLayer(routeLine);routeLine=null;} const route=payload.route||[]; if(route.length>1){routeLine=L.polyline(route,{color:'#5865D8',weight:5,opacity:.85}).addTo(map); route.forEach(p=>bounds.push(p));} if(bounds.length===1) map.setView(bounds[0],14); else if(bounds.length>1) map.fitBounds(bounds,{padding:[24,24],maxZoom:15});};
        </script></body></html>""".trimIndent()
    }
    var webView by remember { mutableStateOf<WebView?>(null) }
    AndroidView(modifier = Modifier.fillMaxWidth().height(300.dp), factory = { ctx ->
        WebView(ctx).apply {
            webView = this
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    return !(uri.scheme == "https" && (uri.host == "unpkg.com" || uri.host == "tile.openstreetmap.org" || uri.host?.endsWith(".tile.openstreetmap.org") == true))
                }
            }
            loadDataWithBaseURL("https://pulse-map.local/", html, "text/html", "UTF-8", null)
        }
    }, update = { view -> view.evaluateJavascript("window.updatePoints && window.updatePoints($json);", null) })
    DisposableEffect(Unit) { onDispose { webView?.apply { stopLoading(); loadUrl("about:blank"); removeAllViews(); destroy() }; webView = null } }
}

@Composable
private fun HubCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            content()
        }
    }
}

@Composable
private fun EntityDropdown(label: String, options: List<Pair<String, String>>, selected: String, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val shown = options.firstOrNull { it.first == selected }?.second ?: "Выбрать"
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text("$label: $shown", maxLines = 1) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.take(100).forEach { option -> DropdownMenuItem(text = { Text(option.second) }, onClick = { onSelected(option.first); expanded = false }) }
        }
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.FilterChip(selected = selected, onClick = onClick, label = { Text(label, fontSize = 10.sp) })
}

private fun makeHubQr(payload: String): Bitmap? = runCatching {
    val matrix = com.google.zxing.MultiFormatWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 640, 640)
    Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
        for (x in 0 until 640) for (y in 0 until 640) bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
}.getOrNull()
