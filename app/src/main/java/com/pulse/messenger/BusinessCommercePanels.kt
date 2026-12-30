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
internal fun BusinessProductsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, workspace: BusinessProfileUi?, products: List<BusinessProductUi>,
    onProductsChanged: (List<BusinessProductUi>) -> Unit, onNotice: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }; var description by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("0.00") }; var type by remember { mutableStateOf("service") }
    var public by remember { mutableStateOf(false) }; var interval by remember { mutableStateOf("month") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (workspace == null) { Text("Сначала создайте бизнес-профиль."); return@Column }
        Text("Каталог товаров и услуг", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        products.forEach { product ->
            BusinessCard(product.title) {
                Text(product.description, fontSize = 11.sp)
                Text("${formatMinor(product.priceMinor, product.currency)} · ${product.productType} · ${if (product.isPublic) "Публичный" else "Скрытый"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        BusinessCard("Новый товар / услуга") {
            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(description, { description = it.take(4000) }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, label = { Text("Цена в ${workspace.currency}, например 9.99") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("service","physical","digital","subscription").forEach { value -> FilterChip(selected = type == value, onClick = { type = value }, label = { Text(value) }) }
            }
            if (type == "subscription") Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("week","month","year").forEach { value -> FilterChip(selected = interval == value, onClick = { interval = value }, label = { Text(value) }) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(public, { public = it }); Text("Показывать в публичном каталоге") }
            Button(onClick = {
                val amount = price.replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if (amount == null) { onNotice("Некорректная цена."); return@Button }
                scope.launch {
                    val result = gateway.createBusinessProduct(session, workspace.id, title, description, type, amount, workspace.currency,
                        if (type == "subscription") interval else null, public)
                    if (result.value != null) { onProductsChanged(products + result.value); title = ""; description = ""; onNotice("Товар добавлен.") }
                    else onNotice(result.error ?: "Ошибка создания товара")
                }
            }, enabled = title.isNotBlank()) { Text("Добавить в каталог") }
        }
    }
}

@Composable
internal fun BusinessPaymentsPanel(
    gateway: SupabaseGateway, session: SupabaseSession, businessId: String?, ownProducts: List<BusinessProductUi>, payments: List<BusinessPaymentUi>,
    mySubscriptions: List<CommerceSubscriptionUi>, onPaymentsChanged: (List<BusinessPaymentUi>) -> Unit,
    onSubscriptionsChanged: (List<CommerceSubscriptionUi>) -> Unit, onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var publicProducts by remember { mutableStateOf<List<BusinessProductUi>>(emptyList()) }
    var expandedPublicProductId by remember { mutableStateOf<String?>(null) }
    var recipient by remember { mutableStateOf("") }; var tipAmount by remember { mutableStateOf("5.00") }
    var loading by remember { mutableStateOf(false) }
    var countryCode by remember { mutableStateOf("") }
    var creatorTipsEnabled by remember { mutableStateOf(false) }
    var creatorMinTip by remember { mutableStateOf("5.00") }
    var creatorCurrency by remember { mutableStateOf("EUR") }
    var connectBusinessStatus by remember { mutableStateOf<JSONObject?>(null) }
    var connectCreatorStatus by remember { mutableStateOf<JSONObject?>(null) }
    var creatorTiers by remember { mutableStateOf<List<CreatorSubscriptionTierUi>>(emptyList()) }
    var tierTitle by remember { mutableStateOf("") }
    var tierAmount by remember { mutableStateOf("4.99") }
    var tierInterval by remember { mutableStateOf("month") }
    LaunchedEffect(session.userId, businessId) {
        publicProducts = gateway.listPublicCommerceProducts(session).value.orEmpty()
        creatorTiers = gateway.loadCreatorSubscriptionTiers(session, session.userId).value.orEmpty()
        gateway.loadCreatorMonetizationSettings(session).value?.let { creatorTipsEnabled = it.enabled; creatorMinTip = (it.minTipMinor / 100.0).toString(); creatorCurrency = it.currency }
        connectCreatorStatus = gateway.loadStripeConnectStatus(session).value
        connectBusinessStatus = businessId?.let { gateway.loadStripeConnectStatus(session,it).value }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Платежи и коммерция", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text("Оплаты проходят через hosted Stripe Checkout. До настройки Stripe secrets, webhook и налоговых параметров платежи остаются недоступны.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BusinessCard("Подключение выплат Stripe") {
            OutlinedTextField(countryCode, { countryCode = it.uppercase().filter(Char::isLetter).take(2) }, label = { Text("Страна регистрации (ISO 3166-1 alpha-2)") }, modifier = Modifier.fillMaxWidth())
            Text("Для подключения используется Stripe Connect Express. Страну необходимо указать фактическую — приложение её не определяет автоматически.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (businessId != null) {
                val status = connectBusinessStatus
                Text(if(status?.optBoolean("ready")==true) "Выплаты бизнеса подключены." else if(status?.optBoolean("connected")==true) "Аккаунт создан, завершите проверку Stripe." else "Выплаты бизнеса ещё не подключены.", fontSize = 12.sp)
                Button(onClick = { scope.launch {
                    loading = true
                    val result = gateway.createStripeConnectOnboarding(session,countryCode,businessId)
                    loading = false
                    if(result.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(result.value))) else onNotice(result.error?:"Не удалось открыть Stripe Connect")
                } }, enabled = !loading && countryCode.length==2) { Text("Подключить выплаты бизнеса") }
            }
            val creatorStatus = connectCreatorStatus
            Text(if(creatorStatus?.optBoolean("ready")==true) "Выплаты автора подключены." else if(creatorStatus?.optBoolean("connected")==true) "Аккаунт автора требует завершения проверки." else "Личные выплаты автора не подключены.", fontSize = 12.sp)
            Button(onClick = { scope.launch {
                loading = true
                val result = gateway.createStripeConnectOnboarding(session,countryCode,null)
                loading = false
                if(result.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(result.value))) else onNotice(result.error?:"Не удалось открыть Stripe Connect")
            } }, enabled = !loading && countryCode.length==2) { Text("Подключить выплаты автора") }
        }
        BusinessCard("Монетизация автора") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = creatorTipsEnabled, onCheckedChange = { creatorTipsEnabled = it })
                Text("Принимать чаевые")
            }
            OutlinedTextField(creatorMinTip,{creatorMinTip=it.filter{c->c.isDigit()||c=='.'||c==','}.take(12)},label={Text("Минимальные чаевые")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(creatorCurrency,{creatorCurrency=it.uppercase().filter(Char::isLetter).take(3)},label={Text("Валюта (EUR/USD/GBP/RUB)")},modifier=Modifier.fillMaxWidth())
            Button(onClick={
                val minor=creatorMinTip.replace(',','.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if(minor==null){onNotice("Некорректная минимальная сумма.");return@Button}
                scope.launch { val result=gateway.updateCreatorMonetization(session,creatorTipsEnabled,minor,creatorCurrency); if(result.value==true) onNotice("Настройки монетизации сохранены.") else onNotice(result.error?:"Не удалось сохранить") }
            }) { Text("Сохранить настройки") }
        }
        BusinessCard("Подписки на автора") {
            OutlinedTextField(tierTitle,{tierTitle=it.take(80)},label={Text("Название уровня")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(tierAmount,{tierAmount=it.filter{c->c.isDigit()||c=='.'||c==','}.take(12)},label={Text("Цена в $creatorCurrency")},modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=tierInterval=="month",onClick={tierInterval="month"},label={Text("Месяц")})
                FilterChip(selected=tierInterval=="year",onClick={tierInterval="year"},label={Text("Год")})
            }
            Button(onClick={
                val minor=tierAmount.replace(',','.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if(minor==null){onNotice("Некорректная цена уровня.");return@Button}
                scope.launch { val result=gateway.createCreatorSubscriptionTier(session,tierTitle,"",minor,creatorCurrency,tierInterval); if(result.value!=null){tierTitle="";creatorTiers=gateway.loadCreatorSubscriptionTiers(session,session.userId).value.orEmpty();onNotice("Уровень подписки создан.")}else onNotice(result.error?:"Не удалось создать тариф") }
            },enabled=tierTitle.isNotBlank()) { Text("Создать уровень подписки") }
            creatorTiers.forEach { tier ->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(tier.title,fontWeight=FontWeight.SemiBold);Text("${formatMinor(tier.amountMinor,tier.currency)} / ${tier.interval}",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        BusinessCard("Чаевые автору") {
            OutlinedTextField(recipient, { recipient = it.take(36) }, label = { Text("ID получателя") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(tipAmount, { tipAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, label = { Text("Сумма EUR") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val minor = tipAmount.replace(',', '.').toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                if (minor == null) { onNotice("Некорректная сумма."); return@Button }
                scope.launch { loading = true; val r = gateway.createCommerceCheckout(session,"tip",null,recipient.trim(),minor,"EUR",UUID.randomUUID().toString()); loading = false
                    if (r.value != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.value))) else onNotice(r.error ?: "Платёж не создан") }
            }, enabled = !loading && recipient.matches(Regex("[0-9a-fA-F-]{36}"))) { Text(if (loading) "Создаём checkout…" else "Перейти к оплате чаевых") }
        }
        BusinessCard("Публичный каталог") {
            if (publicProducts.isEmpty()) Text("Публичных товаров пока нет.", fontSize = 12.sp)
            publicProducts.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, fontWeight = FontWeight.SemiBold)
                    Text("${formatMinor(item.priceMinor,item.currency)} · ${item.productType}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = {
                        val expanding = expandedPublicProductId != item.id
                        expandedPublicProductId = if (expanding) item.id else null
                        if (expanding) scope.launch {
                            val ownerBusinessId = item.businessId
                            if (ownerBusinessId != null) gateway.recordPublicBusinessView(session, ownerBusinessId, item.id)
                        }
                    }) { Text(if (expandedPublicProductId == item.id) "Скрыть описание" else "Подробнее") }
                    if (expandedPublicProductId == item.id) Text(item.description, fontSize = 12.sp)
                    Button(onClick = { scope.launch { val action=if(item.productType=="subscription") "subscription" else "purchase"; val r=gateway.createCommerceCheckout(session,action,item.id,null,null,item.currency,UUID.randomUUID().toString()); if(r.value!=null) context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.value))) else onNotice(r.error?:"Ошибка оплаты") } }) { Text(if(item.productType=="subscription") "Подписаться" else "Купить") }
                }
                HorizontalDivider()
            }
        }
        BusinessCard("Мои подписки") {
            if (mySubscriptions.isEmpty()) Text("Активных подписок пока нет.", fontSize = 12.sp)
            mySubscriptions.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        Text("${item.status} · ${item.currentPeriodEnd?.take(10) ?: "дата окончания неизвестна"}${if (item.cancelAtPeriodEnd) " · отмена по окончании периода" else ""}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.canManage && item.status !in setOf("cancelled", "canceled", "unpaid", "incomplete_expired")) {
                        TextButton(onClick = { scope.launch {
                            val update = gateway.setMyCommerceSubscriptionCancellation(session, item.id, !item.cancelAtPeriodEnd)
                            if (update.value != null) {
                                onSubscriptionsChanged(mySubscriptions.map { if(it.id==item.id) it.copy(status=update.value.status,currentPeriodEnd=update.value.currentPeriodEnd,cancelAtPeriodEnd=update.value.cancelAtPeriodEnd) else it })
                                onNotice(if(update.value.cancelAtPeriodEnd) "Подписка отменится по окончании оплаченного периода." else "Автопродление восстановлено.")
                            } else onNotice(update.error ?: "Не удалось изменить подписку")
                        } }) { Text(if(item.cancelAtPeriodEnd) "Возобновить" else "Отменить") }
                    }
                }
            }
        }
        BusinessCard("Платёжные операции бизнеса") {
            if (payments.isEmpty()) Text("Поступивших платежей нет.", fontSize = 12.sp)
            payments.forEach { p ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${formatMinor(p.amountMinor,p.currency)} · ${p.paymentType} · ${p.status}\n${p.createdAt.take(16).replace('T',' ')}", fontSize = 12.sp)
                    if (p.status in setOf("succeeded", "partially_refunded")) {
                        TextButton(onClick = { scope.launch {
                            val result = gateway.requestCommerceRefund(session, p.id)
                            if (result.error == null) {
                                onNotice("Запрос возврата создан. Текущий статус: ${result.value}.")
                                businessId?.let { onPaymentsChanged(gateway.listBusinessPayments(session, it).value.orEmpty()) }
                            } else onNotice(result.error)
                        } }) { Text("Запросить полный оставшийся возврат") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
