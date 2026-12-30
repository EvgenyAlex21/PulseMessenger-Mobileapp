package com.pulse.messenger.cloud

import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.PendingAlbumUploadState
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.EncryptedDraftSnapshot
import com.pulse.messenger.data.ScheduledMessagePolicy
import com.pulse.messenger.calls.WebRtcQualitySnapshot
import android.net.Uri
import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.ProfileRules
import com.pulse.messenger.data.SocialFeedPolicies
import com.pulse.messenger.data.StoryMediaPolicy
import com.pulse.messenger.data.StickerAssetPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.io.File
import java.text.SimpleDateFormat
import java.text.ParsePosition
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest


suspend fun SupabaseGateway.loadBusinessWorkspace(session: SupabaseSession): GatewayResult<BusinessProfileUi?> = withContext(Dispatchers.IO) {
    val response = request("GET", "rest/v1/business_profiles?select=id,public_name,description,email,phone,website,timezone,currency,is_published&owner_id=eq.${enc(session.userId)}&limit=1", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    if (row == null) GatewayResult(value = null) else GatewayResult(value = BusinessProfileUi(
        row.optString("id"), row.optString("public_name"), row.optString("description"), row.optString("email"),
        row.optString("phone"), row.optString("website"), row.optString("timezone", "UTC"),
        row.optString("currency", "EUR"), row.optBoolean("is_published")
    ))
}


suspend fun SupabaseGateway.createBusinessWorkspace(session: SupabaseSession, publicName: String, description: String): GatewayResult<BusinessProfileUi> = withContext(Dispatchers.IO) {
    val name = publicName.trim().take(100)
    if (name.length < 2) return@withContext GatewayResult(error = "Название бизнеса должно содержать минимум два символа.")
    val body = JSONObject().put("owner_id", session.userId).put("public_name", name)
        .put("description", description.trim().take(2000)).put("currency", "EUR")
    val response = request("POST", "rest/v1/business_profiles", session, body, "return=representation")
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер не вернул созданный бизнес-профиль.")
    GatewayResult(value = BusinessProfileUi(row.optString("id"), row.optString("public_name"), row.optString("description"),
        row.optString("email"), row.optString("phone"), row.optString("website"), row.optString("timezone", "UTC"), row.optString("currency", "EUR"), row.optBoolean("is_published")))
}


suspend fun SupabaseGateway.updateBusinessWorkspace(
    session: SupabaseSession, businessId: String, publicName: String, description: String,
    email: String, phone: String, website: String, timezone: String, currency: String, isPublished: Boolean
): GatewayResult<BusinessProfileUi> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный ID бизнес-профиля.")
    val name = publicName.trim().take(100)
    if (name.length < 2 || email.length > 254 || phone.length > 40 || website.length > 500 || description.length > 2000 || currency !in setOf("EUR","USD","RUB","GBP")) {
        return@withContext GatewayResult(error = "Проверьте название, контакты, описание и валюту бизнеса.")
    }
    val body = JSONObject().put("public_name", name).put("description", description.trim()).put("email", email.trim())
        .put("phone", phone.trim()).put("website", website.trim()).put("timezone", timezone.take(80))
        .put("currency", currency).put("is_published", isPublished).put("updated_at", java.time.Instant.now().toString())
    val response = request("PATCH", "rest/v1/business_profiles?id=eq.${enc(businessId)}", session, body, "return=representation")
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Не удалось сохранить бизнес-профиль.")
    GatewayResult(value = BusinessProfileUi(row.optString("id"), row.optString("public_name"), row.optString("description"), row.optString("email"),
        row.optString("phone"), row.optString("website"), row.optString("timezone"), row.optString("currency"), row.optBoolean("is_published")))
}


suspend fun SupabaseGateway.listBusinessProducts(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessProductUi>> = withContext(Dispatchers.IO) {
    val response = request("GET", "rest/v1/business_products?select=id,title,description,product_type,price_minor,currency,billing_interval,is_active,is_public&business_id=eq.${enc(businessId)}&order=sort_order.asc,created_at.desc&limit=200", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
    GatewayResult(value = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let { row -> BusinessProductUi(
        row.optString("id"), row.optString("title"), row.optString("description"), row.optString("product_type"),
        row.optLong("price_minor"), row.optString("currency"), row.optString("billing_interval").takeIf { it.isNotBlank() && it != "null" },
        row.optBoolean("is_active"), row.optBoolean("is_public")) } })
}


suspend fun SupabaseGateway.listPublicCommerceProducts(session:SupabaseSession):GatewayResult<List<BusinessProductUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/business_products?select=id,business_id,title,description,product_type,price_minor,currency,billing_interval,is_active,is_public&is_public=eq.true&is_active=eq.true&order=created_at.desc&limit=100",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessProductUi(r.optString("id"),r.optString("title"),r.optString("description"),r.optString("product_type"),r.optLong("price_minor"),r.optString("currency"),r.optString("billing_interval").takeIf{it.isNotBlank()&&it!="null"},r.optBoolean("is_active"),r.optBoolean("is_public"),r.optString("business_id").takeIf{it.isNotBlank()&&it!="null"})}})
}


suspend fun SupabaseGateway.createBusinessProduct(
    session: SupabaseSession, businessId: String, title: String, description: String,
    productType: String, priceMinor: Long, currency: String, billingInterval: String?, isPublic: Boolean
): GatewayResult<BusinessProductUi> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || title.trim().isEmpty() || title.length > 120 || description.length > 4000 ||
        productType !in setOf("physical","digital","subscription","service") || priceMinor !in 0..1_000_000_000L ||
        currency !in setOf("EUR","USD","RUB","GBP") || (productType == "subscription") != (billingInterval in setOf("week","month","year"))) {
        return@withContext GatewayResult(error = "Проверьте параметры товара, цену и период подписки.")
    }
    val body = JSONObject().put("business_id",businessId).put("title",title.trim()).put("description",description.trim())
        .put("product_type",productType).put("price_minor",priceMinor).put("currency",currency)
        .put("billing_interval",billingInterval ?: JSONObject.NULL).put("is_public",isPublic).put("is_active",true)
    val response=request("POST","rest/v1/business_products",session,body,"return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull() ?: return@withContext GatewayResult(error="Сервер не вернул товар.")
    GatewayResult(value=BusinessProductUi(row.optString("id"),row.optString("title"),row.optString("description"),row.optString("product_type"),row.optLong("price_minor"),row.optString("currency"),row.optString("billing_interval").takeIf{it!="null"&&it.isNotBlank()},row.optBoolean("is_active"),row.optBoolean("is_public")))
}


suspend fun SupabaseGateway.saveBusinessHours(session:SupabaseSession,businessId:String,hours:List<Triple<Int,String?,String?>>):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||hours.size!=7||hours.map{it.first}.toSet()!= (0..6).toSet()) return@withContext GatewayResult(error="Нужно указать расписание для всех семи дней.")
    val rows=JSONArray()
    for((day,open,close) in hours){
        val closed=open.isNullOrBlank()&&close.isNullOrBlank()
        if(!closed && (open==null||close==null||!open.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d"))||!close.matches(Regex("([01]\\d|2[0-3]):[0-5]\\d"))||open==close))
            return@withContext GatewayResult(error="Неверное время работы для дня ${day+1}.")
        rows.put(JSONObject().put("business_id",businessId).put("weekday",day).put("opens_at",open?:JSONObject.NULL).put("closes_at",close?:JSONObject.NULL).put("is_closed",closed))
    }
    val response=request("POST","rest/v1/rpc/save_business_hours",session,JSONObject().put("p_business_id",businessId).put("p_rows",rows))
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.listBusinessAutoReplies(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessAutoReplyUi>> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный бизнес-профиль.")
    val response = request("GET", "rest/v1/business_auto_replies?select=id,trigger_type,keyword,body,enabled,active_from,active_until,weekdays&business_id=eq.${enc(businessId)}&order=updated_at.desc&limit=100", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
        val days = row.optJSONArray("weekdays") ?: JSONArray()
        BusinessAutoReplyUi(row.optString("id"), row.optString("trigger_type"), row.optString("keyword"), row.optString("body"),
            row.optBoolean("enabled"), row.optString("active_from").takeIf { it.isNotBlank() && it != "null" },
            row.optString("active_until").takeIf { it.isNotBlank() && it != "null" },
            (0 until days.length()).mapNotNull { days.optInt(it, -1).takeIf { d -> d in 0..6 } })
    } })
}


suspend fun SupabaseGateway.setBusinessAutoReplyEnabled(session: SupabaseSession, businessId: String, ruleId: String, enabled: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !ruleId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное правило автоответа.")
    val response = request("PATCH", "rest/v1/business_auto_replies?id=eq.${enc(ruleId)}&business_id=eq.${enc(businessId)}", session,
        JSONObject().put("enabled", enabled).put("updated_at", java.time.Instant.now().toString()), "return=minimal")
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteBusinessAutoReply(session: SupabaseSession, businessId: String, ruleId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !ruleId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное правило автоответа.")
    val response = request("DELETE", "rest/v1/business_auto_replies?id=eq.${enc(ruleId)}&business_id=eq.${enc(businessId)}", session)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.createBusinessAutoReply(
    session: SupabaseSession, businessId: String, trigger: String, keyword: String,
    bodyText: String, enabled: Boolean, activeFrom: String? = null, activeUntil: String? = null,
    weekdays: List<Int> = (0..6).toList()
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val timePattern = Regex("([01]\\d|2[0-3]):[0-5]\\d")
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || trigger !in setOf("welcome", "away", "keyword") ||
        bodyText.isBlank() || bodyText.length > 4000 || (trigger == "keyword" && keyword.isBlank()) || keyword.length > 100 ||
        (activeFrom != null && !timePattern.matches(activeFrom)) || (activeUntil != null && !timePattern.matches(activeUntil)) ||
        (activeFrom != null && activeUntil != null && activeFrom == activeUntil) ||
        weekdays.isEmpty() || weekdays.size > 7 || weekdays.any { it !in 0..6 } || weekdays.distinct().size != weekdays.size)
        return@withContext GatewayResult(error = "Проверьте тип, текст, дни недели и временное окно автоответа.")
    val dayArray = JSONArray().apply { weekdays.sorted().forEach { put(it) } }
    val body = JSONObject().put("business_id", businessId).put("trigger_type", trigger)
        .put("keyword", keyword.take(100)).put("body", bodyText.trim()).put("enabled", enabled)
        .put("active_from", activeFrom ?: JSONObject.NULL).put("active_until", activeUntil ?: JSONObject.NULL)
        .put("weekdays", dayArray)
    val response = request("POST", "rest/v1/business_auto_replies", session, body, "return=minimal")
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.createBusinessCrmConnection(session:SupabaseSession,businessId:String,name:String,endpoint:String):GatewayResult<String> = withContext(Dispatchers.IO) {
    val parsed=runCatching{endpoint.trim().toHttpUrl()}.getOrNull()
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||name.trim().isEmpty()||name.length>100||parsed==null||parsed.scheme!="https"||parsed.port!=443||parsed.host.isBlank()||parsed.host in setOf("localhost","127.0.0.1","0.0.0.0","::1"))
        return@withContext GatewayResult(error="CRM webhook должен использовать публичный HTTPS endpoint на стандартном порту.")
    val response=request("POST","rest/v1/business_crm_connections",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("endpoint_url",parsed.toString()).put("enabled",false).put("created_by",session.userId),"return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val id=runCatching{JSONArray(response.second).optJSONObject(0)?.optString("id")}.getOrNull()?.takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
        ?: return@withContext GatewayResult(error="CRM connection was not returned by the server.")
    GatewayResult(value=id)
}


suspend fun SupabaseGateway.setBusinessCrmConnectionEnabled(session:SupabaseSession,businessId:String,connectionId:String,enabled:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!connectionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный CRM connection.")
    val response=request("PATCH","rest/v1/business_crm_connections?id=eq.${enc(connectionId)}&business_id=eq.${enc(businessId)}",session,JSONObject().put("enabled",enabled).put("updated_at",java.time.Instant.now().toString()),"return=minimal")
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.linkBusinessChat(session:SupabaseSession,businessId:String,chatId:String,customerId:String):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!chatId.matches(Regex("[0-9a-fA-F-]{36}"))||!customerId.matches(Regex("[0-9a-fA-F-]{36}"))||customerId==session.userId)
        return@withContext GatewayResult(error="Проверьте ID бизнеса, чата и клиента.")
    val body=JSONObject().put("business_id",businessId).put("chat_id",chatId).put("customer_id",customerId).put("linked_by",session.userId)
    val response=request("POST","rest/v1/business_chat_links",session,body,"resolution=merge-duplicates,return=minimal")
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.loadBusinessSlaPolicy(session:SupabaseSession,businessId:String):GatewayResult<BusinessSlaPolicyUi> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("POST","rest/v1/rpc/get_business_sla_policy",session,JSONObject().put("p_business_id",businessId))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ SLA.")
    GatewayResult(value=BusinessSlaPolicyUi(raw.optInt("first_response_minutes",15),raw.optInt("resolution_minutes",480)))
}


suspend fun SupabaseGateway.saveBusinessSlaPolicy(session:SupabaseSession,businessId:String,firstResponseMinutes:Int,resolutionMinutes:Int):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||firstResponseMinutes !in 1..10080||resolutionMinutes !in firstResponseMinutes..43200)
        return@withContext GatewayResult(error="Первый ответ — 1–10080 минут, решение — не меньше времени ответа и не больше 43200 минут.")
    val response=request("POST","rest/v1/rpc/save_business_sla_policy",session,JSONObject().put("p_business_id",businessId).put("p_first_response_minutes",firstResponseMinutes).put("p_resolution_minutes",resolutionMinutes))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    GatewayResult(value=response.second.trim().equals("true",true))
}


suspend fun SupabaseGateway.recordBusinessCrmTestEvent(session:SupabaseSession,businessId:String,connectionId:String):GatewayResult<String> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!connectionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректное CRM connection.")
    val response=request("POST","rest/v1/rpc/record_business_crm_test_event",session,JSONObject().put("p_business_id",businessId).put("p_connection_id",connectionId))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val eventId=response.second.trim().trim('"').takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
    GatewayResult(value=eventId,error=if(eventId==null) "CRM test event did not return an ID." else null)
}


suspend fun SupabaseGateway.loadBusinessCrmHealth(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessCrmHealthUi>> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("POST","rest/v1/rpc/get_business_crm_health",session,JSONObject().put("p_business_id",businessId))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessCrmHealthUi(r.optString("connection_id"),r.optString("connection_name"),r.optBoolean("enabled"),r.optLong("pending_jobs"),r.optLong("failed_jobs"),r.optLong("sent_jobs"),r.optString("last_sent_at").takeIf{it.isNotBlank()&&it!="null"})}})
}


suspend fun SupabaseGateway.retryBusinessCrmFailedJobs(session:SupabaseSession,businessId:String,limit:Int=20):GatewayResult<Int> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("POST","rest/v1/rpc/retry_business_crm_failed_jobs",session,JSONObject().put("p_business_id",businessId).put("p_limit",limit.coerceIn(1,100)))
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=response.second.trim().toIntOrNull()?:0)
}


suspend fun SupabaseGateway.setBusinessOperatorProfile(session:SupabaseSession,businessId:String,skills:List<String>,capacity:Int,isAvailable:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||skills.size>20||skills.any{it.length>40}) return@withContext GatewayResult(error="Проверьте навыки оператора и лимиты.")
    val response=request("POST","rest/v1/rpc/set_business_operator_profile",session,JSONObject().put("p_business_id",businessId).put("p_skills",JSONArray(skills)).put("p_max_open_assignments",capacity.coerceIn(1,50)).put("p_is_available",isAvailable))
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=response.second.trim().equals("true",true))
}


suspend fun SupabaseGateway.autoAssignBusinessConversation(session:SupabaseSession,businessId:String,chatId:String,requiredSkill:String?=null):GatewayResult<String> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||!chatId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес или чат.")
    val response=request("POST","rest/v1/rpc/auto_assign_business_conversation",session,JSONObject().put("p_business_id",businessId).put("p_chat_id",chatId).put("p_required_skill",requiredSkill?.take(40)?:JSONObject.NULL))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val id=response.second.trim().trim('"').takeIf{it.matches(Regex("[0-9a-fA-F-]{36}"))}
    GatewayResult(value=id,error=if(id==null) "Нет доступного оператора с нужным навыком или свободной ёмкостью." else null)
}


suspend fun SupabaseGateway.requestCommerceRefund(session:SupabaseSession,paymentId:String,reason:String="requested_by_customer"):GatewayResult<String> = withContext(Dispatchers.IO) {
    if(!paymentId.matches(Regex("[0-9a-fA-F-]{36}"))||reason !in setOf("requested_by_customer","duplicate","fraudulent","other")) return@withContext GatewayResult(error="Некорректный запрос возврата.")
    val response=request("POST","functions/v1/commerce-refund-request",session,JSONObject().put("payment_id",paymentId).put("reason",reason).put("idempotency_key",java.util.UUID.randomUUID().toString()))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ платёжного сервера.")
    GatewayResult(value=raw.optString("status").ifBlank{"pending"})
}


suspend fun SupabaseGateway.listBusinessHours(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessHourUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/business_hours?select=weekday,opens_at,closes_at,is_closed&business_id=eq.${enc(businessId)}&order=weekday.asc",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessHourUi(r.optInt("weekday"),r.optString("opens_at").takeIf{it.isNotBlank()&&it!="null"},r.optString("closes_at").takeIf{it.isNotBlank()&&it!="null"},r.optBoolean("is_closed"))}})
}


suspend fun SupabaseGateway.listBusinessQuickReplies(session: SupabaseSession, businessId: String): GatewayResult<List<BusinessQuickReplyUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/business_quick_replies?select=id,shortcut,title,body&business_id=eq.${enc(businessId)}&order=shortcut.asc&limit=200",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessQuickReplyUi(r.optString("id"),r.optString("shortcut"),r.optString("title"),r.optString("body"))}})
}


suspend fun SupabaseGateway.createBusinessQuickReply(session: SupabaseSession,businessId:String,shortcut:String,title:String,bodyText:String):GatewayResult<BusinessQuickReplyUi> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !shortcut.matches(Regex("/[a-zA-Z0-9_]{1,32}")) || title.trim().isEmpty() || title.length>80 || bodyText.isBlank() || bodyText.length>4000)
        return@withContext GatewayResult(error="Некорректная быстрая команда или текст ответа.")
    val response=request("POST","rest/v1/business_quick_replies",session,JSONObject().put("business_id",businessId).put("shortcut",shortcut).put("title",title.trim()).put("body",bodyText.trim()).put("created_by",session.userId),"return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val r=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Не удалось сохранить быстрый ответ.")
    GatewayResult(value=BusinessQuickReplyUi(r.optString("id"),r.optString("shortcut"),r.optString("title"),r.optString("body")))
}


suspend fun SupabaseGateway.listBusinessLabels(session: SupabaseSession,businessId:String):GatewayResult<List<BusinessLabelUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/business_labels?select=id,name,color&business_id=eq.${enc(businessId)}&order=name.asc&limit=200",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessLabelUi(r.optString("id"),r.optString("name"),r.optString("color"))}})
}


suspend fun SupabaseGateway.createBusinessLabel(session:SupabaseSession,businessId:String,name:String,color:String):GatewayResult<BusinessLabelUi> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || name.trim().isEmpty() || name.length>40 || !color.matches(Regex("#[0-9A-Fa-f]{6}"))) return@withContext GatewayResult(error="Проверьте название и цвет метки.")
    val response=request("POST","rest/v1/business_labels",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("color",color),"return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val r=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Не удалось создать метку.")
    GatewayResult(value=BusinessLabelUi(r.optString("id"),r.optString("name"),r.optString("color")))
}


suspend fun SupabaseGateway.assignBusinessConversation(session:SupabaseSession,businessId:String,chatId:String,operatorId:String?,status:String,priority:Int):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || !chatId.matches(Regex("[0-9a-fA-F-]{36}")) || (operatorId!=null&&!operatorId.matches(Regex("[0-9a-fA-F-]{36}"))) || status !in setOf("open","pending","resolved","closed") || priority !in 1..3)
        return@withContext GatewayResult(error="Некорректные параметры маршрутизации обращения.")
    val body=JSONObject().put("business_id",businessId).put("chat_id",chatId).put("operator_id",operatorId?:JSONObject.NULL).put("status",status).put("priority",priority).put("assigned_by",session.userId)
    val response=request("POST","rest/v1/business_assignments?on_conflict=business_id,chat_id",session,body,"resolution=merge-duplicates,return=minimal")
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second),statusCode=response.first) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.listBusinessAssignments(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessAssignmentUi>> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("GET","rest/v1/business_assignments?select=id,chat_id,operator_id,status,priority,updated_at&business_id=eq.${enc(businessId)}&order=updated_at.desc&limit=100",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный список обращений.")
    GatewayResult(value=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
        BusinessAssignmentUi(row.optString("id"),row.optString("chat_id"),row.optString("operator_id").takeIf{it.isNotBlank()&&it!="null"},row.optString("status"),row.optInt("priority",2),row.optString("updated_at").takeIf{it.isNotBlank()&&it!="null"})
    } })
}


suspend fun SupabaseGateway.listBusinessTemplates(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessTemplateUi>> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("GET","rest/v1/business_templates?select=id,name,locale,body,category,status&business_id=eq.${enc(businessId)}&order=created_at.desc&limit=100",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessTemplateUi(r.optString("id"),r.optString("name"),r.optString("locale"),r.optString("body"),r.optString("category"),r.optString("status"))}})
}


suspend fun SupabaseGateway.createBusinessTemplate(session:SupabaseSession,businessId:String,name:String,locale:String,body:String,category:String):GatewayResult<BusinessTemplateUi> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||name.trim().length !in 1..100||locale.length !in 2..16||body.trim().length !in 1..4000||category !in setOf("utility","marketing","authentication"))
        return@withContext GatewayResult(error="Проверьте название, язык, категорию и текст шаблона.")
    val response=request("POST","rest/v1/business_templates",session,JSONObject().put("business_id",businessId).put("name",name.trim()).put("locale",locale).put("body",body.trim()).put("category",category).put("status","draft"),"return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ шаблона.")
    GatewayResult(value=BusinessTemplateUi(row.optString("id"),row.optString("name"),row.optString("locale"),row.optString("body"),row.optString("category"),row.optString("status")))
}



suspend fun SupabaseGateway.recordPublicBusinessView(session: SupabaseSession, businessId: String, productId: String? = null): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!businessId.matches(Regex("[0-9a-fA-F-]{36}")) || (productId != null && !productId.matches(Regex("[0-9a-fA-F-]{36}"))))
        return@withContext GatewayResult(error = "Некорректный бизнес или товар.")
    val response = request("POST", "rest/v1/rpc/record_public_business_view", session,
        JSONObject().put("p_business_id", businessId).put("p_product_id", productId ?: JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.loadBusinessAnalytics(session:SupabaseSession,businessId:String,days:Int=30):GatewayResult<BusinessAnalyticsUi> = withContext(Dispatchers.IO) {
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный бизнес-профиль.")
    val response=request("POST","rest/v1/rpc/get_business_analytics",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val raw=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ аналитики.")
    val daily=raw.optJSONArray("daily")?:JSONArray()
    val funnelResponse=request("POST","rest/v1/rpc/get_business_conversion_funnel",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
    val funnel=if(funnelResponse.first in 200..299) runCatching{JSONObject(funnelResponse.second)}.getOrNull() else null
    val reconciliationResponse=request("POST","rest/v1/rpc/get_business_commerce_reconciliation",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
    val reconciliation=if(reconciliationResponse.first in 200..299) runCatching{JSONObject(reconciliationResponse.second)}.getOrNull() else null
    val slaResponse=request("POST","rest/v1/rpc/get_business_sla_summary",session,JSONObject().put("p_business_id",businessId).put("p_days",days.coerceIn(1,365)))
    val sla=if(slaResponse.first in 200..299) runCatching{JSONObject(slaResponse.second)}.getOrNull() else null
    val payoutRows=reconciliation?.optJSONArray("payout_recent")?:JSONArray()
    val payoutRecent=(0 until payoutRows.length()).mapNotNull{payoutRows.optJSONObject(it)?.let{r->BusinessPayoutUi(r.optString("event_type"),r.optString("status"),r.optLong("amount_minor"),r.optString("currency","EUR"),r.optString("occurred_at"))}}
    GatewayResult(value=BusinessAnalyticsUi(raw.optInt("days",days),raw.optString("currency","EUR"),raw.optLong("views"),raw.optLong("conversations"),raw.optLong("resolved"),raw.optLong("orders"),raw.optLong("revenue_minor"),
        (0 until daily.length()).mapNotNull{daily.optJSONObject(it)?.let{r->BusinessAnalyticsDayUi(r.optString("day"),r.optLong("views"),r.optLong("conversations"),r.optLong("resolved"),r.optLong("orders"),r.optLong("revenue_minor"))}},
        funnel?.optLong("paid_payments") ?: 0L,funnel?.optLong("refund_minor") ?: 0L,funnel?.optLong("gross_revenue_minor") ?: raw.optLong("revenue_minor"),
        funnel?.optLong("net_revenue_minor") ?: raw.optLong("revenue_minor"),funnel?.optDouble("view_to_conversation_rate") ?: 0.0,
        funnel?.optDouble("conversation_to_order_rate") ?: 0.0,funnel?.optDouble("order_to_paid_rate") ?: 0.0,funnel?.optLong("disputes") ?: 0L,
        reconciliation?.optLong("refund_count")?:0L,reconciliation?.optLong("refund_pending")?:0L,reconciliation?.optLong("refund_failed")?:0L,
        reconciliation?.optLong("open_disputes")?:0L,reconciliation?.optLong("disputes_won")?:0L,reconciliation?.optLong("disputes_lost")?:0L,
        reconciliation?.optLong("payout_pending")?:0L,reconciliation?.optLong("payout_paid")?:0L,reconciliation?.optLong("payout_failed")?:0L,payoutRecent,
        sla?.optLong("open_assignments")?:0L,sla?.optLong("first_response_breached")?:0L,sla?.optLong("resolution_breached")?:0L,
        sla?.optDouble("average_first_response_minutes")?:0.0,sla?.optDouble("average_resolution_minutes")?:0.0))
}


suspend fun SupabaseGateway.listBusinessPayments(session:SupabaseSession,businessId:String):GatewayResult<List<BusinessPaymentUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/commerce_payments?select=id,payment_type,amount_minor,currency,status,description,created_at&business_id=eq.${enc(businessId)}&order=created_at.desc&limit=100",session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val rows=runCatching{JSONArray(response.second)}.getOrNull()?:JSONArray()
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{r->BusinessPaymentUi(r.optString("id"),r.optString("payment_type"),r.optLong("amount_minor"),r.optString("currency"),r.optString("status"),r.optString("description"),r.optString("created_at"))}})
}


suspend fun SupabaseGateway.loadMyCommerceSubscriptions(session: SupabaseSession): GatewayResult<List<CommerceSubscriptionUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/commerce-subscription-manage", session, JSONObject().put("action", "list"))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val array = runCatching { JSONObject(response.second).optJSONArray("subscriptions") }.getOrNull() ?: JSONArray()
    GatewayResult(value = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { row ->
        CommerceSubscriptionUi(row.optString("id"), row.optString("title", "Подписка Pulse"), row.optString("status"),
            row.optString("current_period_end").takeIf { it.isNotBlank() && it != "null" }, row.optBoolean("cancel_at_period_end"), row.optBoolean("can_manage"))
    } })
}


suspend fun SupabaseGateway.setMyCommerceSubscriptionCancellation(session: SupabaseSession, subscriptionId: String, cancel: Boolean): GatewayResult<CommerceSubscriptionUi> = withContext(Dispatchers.IO) {
    if (!subscriptionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректная подписка.")
    val response = request("POST", "functions/v1/commerce-subscription-manage", session,
        JSONObject().put("action", if (cancel) "cancel" else "resume").put("subscription_id", subscriptionId).put("idempotency_key", java.util.UUID.randomUUID().toString()))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ платёжного сервера.")
    GatewayResult(value = CommerceSubscriptionUi(subscriptionId, "Подписка Pulse", row.optString("status"),
        row.optString("current_period_end").takeIf { it.isNotBlank() && it != "null" }, row.optBoolean("cancel_at_period_end"), true))
}


suspend fun SupabaseGateway.createCommerceCheckout(
    session:SupabaseSession,action:String,productId:String?,recipientId:String?,amountMinor:Long?,currency:String,idempotencyKey:String,creatorTierId:String?=null
):GatewayResult<String> = withContext(Dispatchers.IO) {
    if(action !in setOf("purchase","subscription","tip","creator_subscription") || (productId!=null&&!productId.matches(Regex("[0-9a-fA-F-]{36}"))) || (recipientId!=null&&!recipientId.matches(Regex("[0-9a-fA-F-]{36}"))) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}")) || currency !in setOf("EUR","USD","RUB","GBP") || (action=="tip"&&amountMinor !in 100..100_000_000L))
        return@withContext GatewayResult(error="Некорректные параметры оплаты.")
    val body=JSONObject().put("action",action).put("product_id",productId?:JSONObject.NULL).put("recipient_id",recipientId?:JSONObject.NULL)
        .put("amount_minor",amountMinor?:JSONObject.NULL).put("creator_tier_id",creatorTierId?:JSONObject.NULL).put("currency",currency).put("idempotency_key",idempotencyKey)
    val response=request("POST","functions/v1/commerce-checkout",session,body)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val url=runCatching{JSONObject(response.second).optString("checkout_url")}.getOrNull()?.takeIf{it.startsWith("https://")}
        ?:return@withContext GatewayResult(error="Платёжный сервер не вернул безопасную HTTPS-ссылку.")
    GatewayResult(value=url)
}


suspend fun SupabaseGateway.createStripeConnectOnboarding(session: SupabaseSession, countryCode: String, businessId: String? = null): GatewayResult<String> = withContext(Dispatchers.IO) {
    val country = countryCode.trim().uppercase(Locale.ROOT)
    if (country !in java.util.Locale.getISOCountries() || (businessId != null && !businessId.matches(Regex("[0-9a-fA-F-]{36}"))))
        return@withContext GatewayResult(error = "Укажите корректную двухбуквенную страну регистрации.")
    val body = JSONObject().put("action", "start").put("country_code", country).put("business_id", businessId ?: JSONObject.NULL)
    val response = request("POST", "functions/v1/commerce-connect-onboarding", session, body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val link = runCatching { JSONObject(response.second).optString("onboarding_url") }.getOrNull()
        ?.takeIf { it.startsWith("https://connect.stripe.com/") }
        ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку подключения.")
    GatewayResult(value = link)
}


suspend fun SupabaseGateway.loadStripeConnectStatus(session: SupabaseSession, businessId: String? = null): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/commerce-connect-onboarding", session,
        JSONObject().put("action", "status").put("business_id", businessId ?: JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный статус Stripe Connect.")
    GatewayResult(value = json)
}


suspend fun SupabaseGateway.loadCreatorMonetizationSettings(session: SupabaseSession): GatewayResult<CreatorMonetizationSettingsUi> = withContext(Dispatchers.IO) {
    val response = request("GET", "rest/v1/creator_monetization?select=enabled,min_tip_minor,currency&creator_id=eq.${enc(session.userId)}&limit=1", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    GatewayResult(value = CreatorMonetizationSettingsUi(row?.optBoolean("enabled") ?: false,row?.optLong("min_tip_minor") ?: 500L,row?.optString("currency") ?: "EUR"))
}


suspend fun SupabaseGateway.loadPublicCreatorMonetization(session: SupabaseSession, creatorId: String): GatewayResult<CreatorMonetizationSettingsUi> = withContext(Dispatchers.IO) {
    if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
    val response = request("GET", "rest/v1/creator_monetization?select=enabled,min_tip_minor,currency&creator_id=eq.${enc(creatorId)}&enabled=eq.true&limit=1", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(value = CreatorMonetizationSettingsUi(false, 100, "EUR"))
    GatewayResult(value = CreatorMonetizationSettingsUi(row.optBoolean("enabled"), row.optLong("min_tip_minor", 100), row.optString("currency", "EUR")))
}


suspend fun SupabaseGateway.updateCreatorMonetization(session: SupabaseSession, enabled: Boolean, minTipMinor: Long, currency: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (minTipMinor !in 100..100_000_000L || currency !in setOf("EUR", "USD", "GBP", "RUB")) return@withContext GatewayResult(error = "Некорректные настройки чаевых.")
    val body = JSONObject().put("creator_id", session.userId).put("enabled", enabled).put("min_tip_minor", minTipMinor).put("currency", currency)
    val response = request("POST", "rest/v1/creator_monetization?on_conflict=creator_id", session, body, "resolution=merge-duplicates,return=minimal")
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadCreatorSubscriptionTiers(session: SupabaseSession, creatorId: String): GatewayResult<List<CreatorSubscriptionTierUi>> = withContext(Dispatchers.IO) {
    if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
    val response = request("GET", "rest/v1/creator_subscription_tiers?select=id,creator_id,title,description,amount_minor,currency,billing_interval,is_active&creator_id=eq.${enc(creatorId)}&is_active=eq.true&order=amount_minor.asc", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: JSONArray()
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { CreatorSubscriptionTierUi(it.optString("id"),it.optString("creator_id"),it.optString("title"),it.optString("description"),it.optLong("amount_minor"),it.optString("currency"),it.optString("billing_interval"),it.optBoolean("is_active")) } })
}


suspend fun SupabaseGateway.createCreatorSubscriptionTier(session: SupabaseSession, title: String, description: String, amountMinor: Long, currency: String, interval: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (title.trim().length !in 1..80 || description.length > 1000 || amountMinor !in 100..100_000_000L || currency !in setOf("EUR","USD","GBP","RUB") || interval !in setOf("month","year"))
        return@withContext GatewayResult(error = "Проверьте название, сумму, валюту и период подписки.")
    val response = request("POST", "rest/v1/creator_subscription_tiers", session,
        JSONObject().put("creator_id",session.userId).put("title",title.trim()).put("description",description.take(1000)).put("amount_minor",amountMinor).put("currency",currency).put("billing_interval",interval).put("is_active",true),
        "return=representation")
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val id = runCatching { JSONArray(response.second).optJSONObject(0)?.optString("id") }.getOrNull()?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
        ?: return@withContext GatewayResult(error = "Не удалось получить ID тарифного плана.")
    GatewayResult(value = id)
}


suspend fun SupabaseGateway.createCreatorSubscriptionCheckout(session: SupabaseSession, tierId: String, currency: String, idempotencyKey: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!tierId.matches(Regex("[0-9a-fA-F-]{36}")) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный тариф.")
    val response = request("POST", "functions/v1/commerce-checkout", session,
        JSONObject().put("action","creator_subscription").put("creator_tier_id",tierId).put("currency",currency).put("idempotency_key",idempotencyKey))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val link = runCatching { JSONObject(response.second).optString("checkout_url") }.getOrNull()?.takeIf { it.startsWith("https://checkout.stripe.com/") }
        ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку оплаты.")
    GatewayResult(value = link)
}


suspend fun SupabaseGateway.loadCommunityAnalytics(session: SupabaseSession, communityId: String): GatewayResult<CommunityAnalyticsUi> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
    val response = request("POST", "rest/v1/rpc/get_community_analytics", session, JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная аналитика сообщества.")
    GatewayResult(value = CommunityAnalyticsUi(row.optInt("members"),row.optInt("groups"),row.optInt("channels"),row.optInt("group_messages_30d"),row.optInt("channel_posts_30d"),row.optInt("active_members_30d")))
}


suspend fun SupabaseGateway.followCreator(session: SupabaseSession, creatorId: String, source: String = "profile"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!creatorId.matches(Regex("[0-9a-fA-F-]{36}")) || source !in setOf("profile","feed","search","shared_link","suggested")) return@withContext GatewayResult(error = "Некорректный автор или источник подписки.")
    val response = request("POST", "rest/v1/rpc/follow_creator", session, JSONObject().put("p_creator_id", creatorId).put("p_source", source))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.createBusinessApiKey(session:SupabaseSession,businessId:String,scopes:List<String>):GatewayResult<CreatedBusinessApiKeyUi> = withContext(Dispatchers.IO) {
    val allowed=setOf("business.read","products.read","messages.send","templates.send","analytics.read")
    val safe=scopes.distinct().filter{it in allowed}.take(5)
    if(!businessId.matches(Regex("[0-9a-fA-F-]{36}"))||safe.isEmpty()) return@withContext GatewayResult(error="Выберите допустимые права API.")
    val response=request("POST","functions/v1/business-api-key",session,JSONObject().put("action","create").put("business_id",businessId).put("scopes",JSONArray(safe)))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val row=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Некорректный ответ API-ключа.")
    val token=row.optString("token").takeIf{it.startsWith("pbiz_")}?:return@withContext GatewayResult(error="Сервер не вернул API-ключ.")
    GatewayResult(value=CreatedBusinessApiKeyUi(row.optString("id"),token,row.optString("key_prefix")))
}


suspend fun SupabaseGateway.uploadHistoryImportMedia(
    session:SupabaseSession,jobId:String,index:Int,file:File,fileName:String,mimeType:String,messageSourceId:String
):GatewayResult<HistoryStagedMediaUi> = withContext(Dispatchers.IO) {
    if(!jobId.matches(Regex("[0-9a-fA-F-]{36}"))||index !in 0..10000||!file.isFile||file.length() !in 1..(32L*1024*1024)||messageSourceId.length !in 1..420)
        return@withContext GatewayResult(error="Вложение импорта превышает допустимый размер или имеет неверный идентификатор.")
    val digest=MessageDigest.getInstance("SHA-256").digest("$index:$messageSourceId:$fileName".toByteArray()).joinToString(""){"%02x".format(it)}.take(20)
    val safeName=fileName.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"),"_").take(100).ifBlank{"attachment.bin"}
    val sourcePath="${session.userId}/$jobId/$digest-$safeName"
    val encoded=sourcePath.split('/').joinToString("/"){enc(it)}
    val upload=Request.Builder().url(projectUrl.trimEnd('/')+"/storage/v1/object/pulse-history-import-staging/$encoded")
        .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
        .header("Content-Type",mimeType.take(120).ifBlank{"application/octet-stream"}).header("x-upsert","false")
        .post(file.asRequestBody(mimeType.take(120).ifBlank{"application/octet-stream"}.toMediaType())).build()
    try {
        mediaUploadClient.newCall(upload).execute().use{r->
            if(!r.isSuccessful) return@withContext GatewayResult(error="Не удалось загрузить вложение импорта (HTTP ${r.code}): ${r.body?.string().orEmpty().take(300)}",statusCode=r.code)
        }
    } catch(e:Exception){return@withContext GatewayResult(error="Ошибка загрузки вложения: ${e.message}")}
    GatewayResult(value=HistoryStagedMediaUi(sourcePath,sourcePath,messageSourceId,safeName,mimeType.take(120),file.length()))
}


suspend fun SupabaseGateway.submitHistoryImport(
    session:SupabaseSession,jobId:String,source:String,chats:JSONArray,media:JSONArray
):GatewayResult<HistoryImportResultUi> = withContext(Dispatchers.IO) {
    if(!jobId.matches(Regex("[0-9a-fA-F-]{36}"))||source !in setOf("telegram","whatsapp","vk","json")||chats.length() !in 1..100||chats.toString().length>12*1024*1024||media.length()>1000||media.toString().length>2*1024*1024)
        return@withContext GatewayResult(error="Импорт превышает лимит или имеет неверный формат.")
    val response=request("POST","functions/v1/history-import",session,JSONObject().put("job_id",jobId).put("source",source).put("chats",chats).put("staged_media",media))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second),statusCode=response.first)
    val row=runCatching{JSONObject(response.second)}.getOrNull()?:return@withContext GatewayResult(error="Сервер вернул некорректный результат импорта.")
    GatewayResult(value=HistoryImportResultUi(jobId,row.optInt("chats"),row.optInt("messages"),row.optInt("attachments"),row.optInt("missing_media")))
}


suspend fun SupabaseGateway.adsCampaignApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/ads-campaign-api", session, body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else runCatching { JSONObject(response.second) }
        .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Сервер вернул некорректный ответ рекламного API.") })
}


suspend fun SupabaseGateway.createAdsCheckout(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/ads-checkout", session, body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else runCatching { JSONObject(response.second) }
        .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Сервер вернул некорректный ответ оплаты рекламы.") })
}

