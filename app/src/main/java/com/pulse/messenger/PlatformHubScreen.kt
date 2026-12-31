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
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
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
import androidx.compose.material.icons.filled.ArrowBack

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

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(androidx.compose.material.icons.Icons.Default.ArrowBack, contentDescription = "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Платформа", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = PulseInk)
                Text("Устройства, боты, приложения и сообщества", fontSize = 12.sp, color = PulseMuted)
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


