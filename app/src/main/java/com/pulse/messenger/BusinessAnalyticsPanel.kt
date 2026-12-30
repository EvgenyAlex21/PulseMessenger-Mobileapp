package com.pulse.messenger

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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



@Composable
internal fun BusinessAnalyticsPanel(
    analytics: BusinessAnalyticsUi?, onReload: (Int) -> Unit, onExport: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Аналитика бизнеса", fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f)); TextButton(onClick = { onReload(analytics?.days ?: 30) }) { Text("Обновить") } }
        if (analytics == null) Text("Нет данных. Создайте профиль и начните получать обращения и события.", fontSize = 12.sp)
        else {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(7, 30, 90, 365).forEach { period ->
                    FilterChip(selected = analytics.days == period, onClick = { if (analytics.days != period) onReload(period) },
                        label = { Text(when(period) { 7 -> "7 дн."; 30 -> "30 дн."; 90 -> "90 дн."; else -> "Год" }, fontSize = 10.sp) })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Просмотры", analytics.views.toString(), Modifier.weight(1f))
                MetricCard("Обращения", analytics.conversations.toString(), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Решено", analytics.resolved.toString(), Modifier.weight(1f))
                MetricCard("Заказы", analytics.orders.toString(), Modifier.weight(1f))
            }
            MetricCard("Выручка (учтённые успешные платежи)", "${formatMinor(analytics.revenueMinor,analytics.currency)}", Modifier.fillMaxWidth())
            BusinessCard("Конверсия и финансовая сверка") {
                Text("Просмотр → обращение: ${(analytics.viewToConversationRate * 100).formatPercent()}%")
                Text("Обращение → заказ: ${(analytics.conversationToOrderRate * 100).formatPercent()}%")
                Text("Заказ → оплата: ${(analytics.orderToPaidRate * 100).formatPercent()}%")
                Text("Оплачено операций: ${analytics.paidPayments} · Споров: ${analytics.disputes}")
                Text("Возвраты: ${analytics.refundCount} · в обработке ${analytics.refundPending} · ошибки ${analytics.refundFailed}")
                Text("Споры: открыто ${analytics.openDisputes} · выиграно ${analytics.disputesWon} · проиграно ${analytics.disputesLost}")
                Text("Выплаты Connect: ожидают ${analytics.payoutsPending} · оплачены ${analytics.payoutsPaid} · ошибки ${analytics.payoutsFailed}")
                Text("SLA: открыто ${analytics.slaOpenAssignments} · просрочен первый ответ ${analytics.slaFirstResponseBreached} · просрочено решение ${analytics.slaResolutionBreached}")
                Text("Среднее время ответа: ${analytics.slaAverageFirstResponseMinutes.formatPercent()} мин · решения: ${analytics.slaAverageResolutionMinutes.formatPercent()} мин")
                Text("Валовая выручка: ${formatMinor(analytics.grossRevenueMinor, analytics.currency)}")
                Text("Возвраты: ${formatMinor(analytics.refundMinor, analytics.currency)}")
                Text("Чистая выручка: ${formatMinor(analytics.netRevenueMinor, analytics.currency)}")
                if (analytics.payoutRecent.isNotEmpty()) {
                    Text("Последние события выплат", fontWeight = FontWeight.SemiBold)
                    analytics.payoutRecent.forEach { payout ->
                        Text("${payout.eventType} · ${payout.status} · ${formatMinor(payout.amountMinor, payout.currency)} · ${payout.occurredAt.take(16).replace('T',' ')}", fontSize = 10.sp)
                    }
                }
            }
            BusinessCard("Динамика за ${analytics.days} дней") {
                val max = analytics.daily.maxOfOrNull { it.views + it.conversations + it.orders }?.coerceAtLeast(1L) ?: 1L
                analytics.daily.takeLast(30).forEach { day ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("${day.day.take(10)} · просмотры ${day.views} · обращения ${day.conversations} · заказы ${day.orders}", fontSize = 10.sp)
                        LinearProgressIndicator(progress = ((day.views + day.conversations + day.orders).toFloat() / max).coerceIn(0f,1f), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            OutlinedButton(onClick = {
                val header = "day,views,conversations,resolved,orders,revenue_minor,currency\n"
                val lines = analytics.daily.joinToString("\n") { "${it.day},${it.views},${it.conversations},${it.resolved},${it.orders},${it.revenueMinor},${analytics.currency}" }
                onExport(header + lines + "\n")
            }) { Text("Экспортировать CSV") }
        }
        Text("Охват и удержание аудитории, источники подписок и просмотры постов доступны в существующей аналитике каналов и авторов. Этот отчёт содержит бизнес-события, записанные через Pulse.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun BusinessCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); content()
    }) }
}

@Composable
internal fun MetricCard(title:String,value:String,modifier:Modifier=Modifier) {
    ElevatedCard(modifier) { Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(title,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant); Text(value,fontSize=22.sp,fontWeight=FontWeight.Bold)
    } }
}

internal fun formatMinor(amount:Long,currencyCode:String):String = runCatching {
    val currency = java.util.Currency.getInstance(currencyCode)
    java.text.NumberFormat.getCurrencyInstance(java.util.Locale("ru","RU")).apply { this.currency = currency }.format(amount / 100.0)
}.getOrDefault("${amount/100.0} $currencyCode")

internal fun Double.formatPercent(): String = String.format(java.util.Locale.ROOT, "%.1f", this)
