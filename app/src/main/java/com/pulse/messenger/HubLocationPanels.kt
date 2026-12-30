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
import androidx.compose.material3.Switch



@Composable
internal fun LiveLocationPanel(gateway: SupabaseGateway, session: SupabaseSession, chats: List<ChatUi>, onMessage: (String) -> Unit) {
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
internal fun LiveLocationMap(points: List<LiveLocationUi>, route: List<LiveLocationRoutePointUi>) {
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
