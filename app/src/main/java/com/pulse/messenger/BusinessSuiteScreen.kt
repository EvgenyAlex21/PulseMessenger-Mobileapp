package com.pulse.messenger

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.HistoryImportParser
import com.pulse.messenger.data.ImportedHistoryConversation
import com.pulse.messenger.data.ImportedHistoryMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

internal data class BusinessHourDraft(val weekday: Int, val opensAt: String, val closesAt: String, val isClosed: Boolean)

private enum class BusinessSuiteTab(val label: String) {
    PROFILE("Бизнес"), PRODUCTS("Каталог"), PAYMENTS("Платежи"), ANALYTICS("Аналитика"), ADS("Реклама"), IMPORT("Импорт истории")
}

@Composable
fun BusinessSuiteScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(BusinessSuiteTab.PROFILE) }
    var workspace by remember { mutableStateOf<BusinessProfileUi?>(null) }
    var products by remember { mutableStateOf<List<BusinessProductUi>>(emptyList()) }
    var quickReplies by remember { mutableStateOf<List<BusinessQuickReplyUi>>(emptyList()) }
    var templates by remember { mutableStateOf<List<BusinessTemplateUi>>(emptyList()) }
    var autoReplies by remember { mutableStateOf<List<BusinessAutoReplyUi>>(emptyList()) }
    var labels by remember { mutableStateOf<List<BusinessLabelUi>>(emptyList()) }
    var assignments by remember { mutableStateOf<List<BusinessAssignmentUi>>(emptyList()) }
    var hours by remember { mutableStateOf((0..6).map { BusinessHourDraft(it, "09:00", "18:00", it == 0 || it == 6) }) }
    var payments by remember { mutableStateOf<List<BusinessPaymentUi>>(emptyList()) }
    var mySubscriptions by remember { mutableStateOf<List<CommerceSubscriptionUi>>(emptyList()) }
    var analytics by remember { mutableStateOf<BusinessAnalyticsUi?>(null) }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var csvToSave by remember { mutableStateOf<String?>(null) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val csv = csvToSave
        csvToSave = null
        if (uri != null && csv != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write("\uFEFF"); it.write(csv) } ?: error("Не удалось записать CSV") } }
                .onSuccess { notice = "CSV-отчёт сохранён." }.onFailure { notice = it.message ?: "Ошибка сохранения CSV." }
        }
    }

    suspend fun refresh() {
        loading = true
        try {
            mySubscriptions = gateway.loadMyCommerceSubscriptions(session).value.orEmpty()
            val loaded = gateway.loadBusinessWorkspace(session)
            workspace = loaded.value
            notice = loaded.error
            val id = loaded.value?.id
            if (id != null) {
                val p = gateway.listBusinessProducts(session, id)
                val q = gateway.listBusinessQuickReplies(session, id)
                val t = gateway.listBusinessTemplates(session, id)
                val a = gateway.listBusinessAutoReplies(session, id)
                val l = gateway.listBusinessLabels(session, id)
                val h = gateway.listBusinessHours(session, id)
                val routing = gateway.listBusinessAssignments(session, id)
                products = p.value.orEmpty(); quickReplies = q.value.orEmpty(); templates = t.value.orEmpty(); autoReplies = a.value.orEmpty(); labels = l.value.orEmpty(); assignments = routing.value.orEmpty()
                val savedHours = h.value.orEmpty().associateBy { it.weekday }
                hours = (0..6).map { day -> savedHours[day]?.let { BusinessHourDraft(day, it.opensAt?.take(5) ?: "09:00", it.closesAt?.take(5) ?: "18:00", it.isClosed) } ?: BusinessHourDraft(day, "09:00", "18:00", day == 0 || day == 6) }
                if (p.error != null || q.error != null || t.error != null || a.error != null || l.error != null || h.error != null || routing.error != null) notice = p.error ?: q.error ?: t.error ?: a.error ?: l.error ?: h.error ?: routing.error
            }
        } finally { loading = false }
    }
    LaunchedEffect(session.userId) { refresh() }
    LaunchedEffect(workspace?.id) {
        val id = workspace?.id ?: return@LaunchedEffect
        payments = gateway.listBusinessPayments(session, id).value.orEmpty()
        analytics = gateway.loadBusinessAnalytics(session, id).value
    }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Бизнес", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = PulseInk)
                Text("Клиенты, платежи, статистика и перенос истории", fontSize = 12.sp, color = PulseMuted)
            }
            IconButton(onClick = { scope.launch { refresh() } }, enabled = !loading) { Icon(Icons.Default.Refresh, contentDescription = "Обновить") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BusinessSuiteTab.entries.forEach { item -> FilterChip(selected = tab == item, onClick = { tab = item }, label = { Text(item.label, fontSize = 11.sp) }) }
        }
        notice?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        if (loading && workspace == null && tab != BusinessSuiteTab.IMPORT) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (tab) {
            BusinessSuiteTab.PROFILE -> BusinessProfilePanel(
                gateway, session, workspace, quickReplies, templates, autoReplies, labels, hours, assignments,
                onAssignmentsChanged = { assignments = it },
                onWorkspaceChanged = { workspace = it; scope.launch { refresh() } },
                onQuickRepliesChanged = { quickReplies = it }, onTemplatesChanged = { templates = it }, onAutoRepliesChanged = { autoReplies = it }, onLabelsChanged = { labels = it }, onHoursChanged = { hours = it },
                onNotice = { notice = it }
            )
            BusinessSuiteTab.PRODUCTS -> BusinessProductsPanel(gateway, session, workspace, products,
                onProductsChanged = { products = it }, onNotice = { notice = it })
            BusinessSuiteTab.PAYMENTS -> BusinessPaymentsPanel(gateway, session, workspace?.id, products, payments, mySubscriptions,
                onPaymentsChanged = { payments = it }, onSubscriptionsChanged = { mySubscriptions = it }, onNotice = { notice = it })
            BusinessSuiteTab.ANALYTICS -> BusinessAnalyticsPanel(analytics, onReload = { days ->
                val id = workspace?.id
                if (id != null) scope.launch { analytics = gateway.loadBusinessAnalytics(session, id, days).value }
            }, onExport = { value -> csvToSave = value; csvLauncher.launch("pulse-business-analytics.csv") })
            BusinessSuiteTab.ADS -> AdsCampaignPanel(gateway, session, workspace, onNotice = { notice = it })
            BusinessSuiteTab.IMPORT -> HistoryImportPanel(gateway, session, onNotice = { notice = it })
        }
    }
}

