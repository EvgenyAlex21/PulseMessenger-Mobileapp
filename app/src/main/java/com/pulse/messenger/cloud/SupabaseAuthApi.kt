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


suspend fun SupabaseGateway.signIn(email: String, password: String): AuthOutcome = withContext(Dispatchers.IO) {
    if (!AuthInputPolicy.isValidEmail(email) || password.isBlank()) {
        return@withContext AuthOutcome.Failed("Введите корректный адрес электронной почты и пароль.")
    }
    if (!isConfigured) return@withContext AuthOutcome.Failed("Конфигурация Supabase некорректна. Проверьте HTTPS URL и publishable/anon key.")
    val body = JSONObject().put("email", email.trim()).put("password", password)
    val response = request("POST", "auth/v1/token?grant_type=password", body = body)
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseSession(response.second)
        ?: return@withContext AuthOutcome.Failed("Сервер не вернул токен сессии.")
    AuthOutcome.SignedIn(session)
}


suspend fun SupabaseGateway.signUp(email: String, password: String, displayName: String, redirectUri: String? = null): AuthOutcome = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext AuthOutcome.Failed("Конфигурация Supabase некорректна. Проверьте HTTPS URL и publishable/anon key.")
    if (!isValidEmail(email)) return@withContext AuthOutcome.Failed("Введите корректный адрес электронной почты.")
    if (!AuthInputPolicy.isValidPassword(password)) return@withContext AuthOutcome.Failed("Пароль должен содержать не менее 8 символов.")
    if (!AuthInputPolicy.isValidDisplayName(displayName)) return@withContext AuthOutcome.Failed("Имя должно содержать от 2 до 80 символов.")
    if (redirectUri != null && !AuthRedirectPolicy.isAllowed(redirectUri)) {
        return@withContext AuthOutcome.Failed("Недопустимый адрес возврата после регистрации.")
    }
    val body = JSONObject()
        .put("email", email.trim())
        .put("password", password)
        .put("data", JSONObject().put("display_name", displayName.trim()))
    val signupPath = "auth/v1/signup" + redirectUri?.takeIf { it.isNotBlank() }?.let { "?redirect_to=${enc(it)}" }.orEmpty()
    val response = request("POST", signupPath, body = body)
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseSession(response.second)
    if (session != null) {
        val profile = upsertProfile(session, displayName.trim())
        if (profile.first !in 200..299) {
            AuthOutcome.Failed("Аккаунт создан и подтверждён, но профиль не сохранился. Войдите повторно и завершите настройку профиля.")
        } else AuthOutcome.SignedIn(session)
    } else {
        AuthOutcome.NeedsEmailConfirmation("Аккаунт создан. Подтвердите адрес электронной почты по ссылке из письма, затем войдите.")
    }
}


suspend fun SupabaseGateway.requestPasswordRecovery(email: String, redirectUri: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext GatewayResult(error = "Сначала настройте Supabase.")
    if (!isValidEmail(email)) return@withContext GatewayResult(error = "Введите корректный адрес электронной почты.")
    if (!AuthRedirectPolicy.isAllowed(redirectUri)) return@withContext GatewayResult(error = "Недопустимый адрес возврата после восстановления пароля.")
    val response = request("POST", "auth/v1/recover?redirect_to=${enc(redirectUri)}", body = JSONObject().put("email", email.trim()))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.resendSignupConfirmation(email: String, redirectUri: String? = null): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext GatewayResult(error = "Сначала настройте Supabase.")
    if (!isValidEmail(email)) return@withContext GatewayResult(error = "Введите корректный адрес электронной почты.")
    if (redirectUri != null && !AuthRedirectPolicy.isAllowed(redirectUri)) {
        return@withContext GatewayResult(error = "Недопустимый адрес возврата после подтверждения почты.")
    }
    val body = JSONObject().put("type", "signup").put("email", email.trim())
    redirectUri?.takeIf { it.isNotBlank() }?.let { body.put("options", JSONObject().put("email_redirect_to", it)) }
    val response = request("POST", "auth/v1/resend", body = body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.verifyEmailToken(tokenHash: String, type: String): AuthOutcome = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
    if (tokenHash.isBlank() || type !in setOf("signup", "recovery", "email", "invite", "magiclink")) {
        return@withContext AuthOutcome.Failed("Ссылка подтверждения недействительна или устарела.")
    }
    val response = request("POST", "auth/v1/verify", body = JSONObject().put("token_hash", tokenHash).put("type", type))
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseSession(response.second)
        ?: return@withContext AuthOutcome.Failed("Подтверждение выполнено, но сервер не вернул сессию. Попробуйте войти.")
    AuthOutcome.SignedIn(session)
}


suspend fun SupabaseGateway.sessionFromCallbackTokens(accessToken: String, refreshToken: String): AuthOutcome = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
    if (accessToken.isBlank() || refreshToken.isBlank()) return@withContext AuthOutcome.Failed("Callback не содержит полный набор токенов.")
    val response = request("GET", "auth/v1/user", accessTokenOverride = accessToken)
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseUserAndTokens(response.second, accessToken, refreshToken)
        ?: return@withContext AuthOutcome.Failed("Сервер вернул некорректный профиль для callback.")
    AuthOutcome.SignedIn(session)
}


suspend fun SupabaseGateway.updatePassword(session: SupabaseSession, newPassword: String): GatewayResult<PasswordUpdateState> = withContext(Dispatchers.IO) {
    if (!AuthInputPolicy.isValidPassword(newPassword)) return@withContext GatewayResult(error = "Новый пароль должен содержать не менее 8 символов.")
    val response = request("PUT", "auth/v1/user", session = session, body = JSONObject().put("password", newPassword))
    if (response.first !in 200..299) {
        return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    }
    // Password changes can terminate Auth sessions. Do not race a direct token refresh
    // against the process-wide refresh coordinator; require a fresh sign-in after recovery.
    GatewayResult(value = PasswordUpdateState(
        session = null,
        reauthenticationRequired = true
    ))
}


suspend fun SupabaseGateway.requestPhoneOtp(
    phone: String,
    createUser: Boolean = false,
    displayName: String? = null
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext GatewayResult(error = "Конфигурация Supabase некорректна.")
    if (createUser && !AuthInputPolicy.isValidDisplayName(displayName.orEmpty())) {
        return@withContext GatewayResult(error = "Для регистрации укажите имя длиной 2–80 символов.")
    }
    val normalized = AuthInputPolicy.normalizePhone(phone)
    if (!AuthInputPolicy.isValidPhone(normalized)) {
        return@withContext GatewayResult(error = "Введите номер в международном формате, например +31612345678.")
    }
    val body = JSONObject().put("phone", normalized).put("create_user", createUser)
    if (createUser) body.put("data", JSONObject().put("display_name", displayName.orEmpty().trim()))
    val response = request("POST", "auth/v1/otp", body = body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.verifyPhoneOtp(phone: String, token: String, displayName: String = ""): AuthOutcome = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
    val normalized = AuthInputPolicy.normalizePhone(phone)
    if (displayName.isNotBlank() && !AuthInputPolicy.isValidDisplayName(displayName)) {
        return@withContext AuthOutcome.Failed("Имя должно содержать от 2 до 80 символов.")
    }
    if (!AuthInputPolicy.isValidPhone(normalized) || !AuthInputPolicy.isValidOtp(token)) {
        return@withContext AuthOutcome.Failed("Проверьте номер телефона и SMS-код.")
    }
    val response = request("POST", "auth/v1/verify", body = JSONObject()
        .put("phone", normalized)
        .put("token", token.trim())
        .put("type", "sms"))
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseSession(response.second)
        ?: return@withContext AuthOutcome.Failed("Supabase не вернул токен сессии после проверки номера.")
    if (displayName.isNotBlank()) {
        val profile = upsertProfile(session, displayName.trim())
        if (profile.first !in 200..299) {
            return@withContext AuthOutcome.Failed("Телефон подтверждён, но профиль не сохранился. Войдите по SMS повторно и завершите настройку профиля.")
        }
    }
    AuthOutcome.SignedIn(session)
}


fun SupabaseGateway.beginOAuth(provider: String, redirectUri: String, store: OAuthPkceStore): GatewayResult<String> {
    val normalizedProvider = provider.lowercase(Locale.ROOT)
    if (normalizedProvider !in setOf("google", "apple")) return GatewayResult(error = "Поддерживаются Google и Apple.")
    if (!isConfigured) return GatewayResult(error = "Сначала настройте Supabase.")
    if (!AuthRedirectPolicy.isAllowed(redirectUri)) return GatewayResult(error = "Недопустимый адрес возврата после OAuth-входа.")
    return runCatching {
        val random = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(random, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        check(store.write(OAuthPkceState(verifier = verifier, createdAtEpochMillis = System.currentTimeMillis(), provider = normalizedProvider))) {
            "Не удалось безопасно сохранить данные OAuth-входа."
        }
        // Supabase Auth owns OAuth state/CSRF for the external provider flow. Do not override its `state` parameter.
        val url = projectUrl.trimEnd('/') + "/auth/v1/authorize" +
            "?provider=${enc(normalizedProvider)}" +
            "&redirect_to=${enc(redirectUri)}" +
            "&code_challenge=${enc(challenge)}" +
            "&code_challenge_method=s256"
        GatewayResult(value = url)
    }.getOrElse { GatewayResult(error = it.message ?: "Не удалось подготовить OAuth-вход.") }
}


suspend fun SupabaseGateway.completeOAuthCallback(code: String, store: OAuthPkceStore): AuthOutcome = withContext(Dispatchers.IO) {
    if (!isConfigured) return@withContext AuthOutcome.Failed("Сначала настройте Supabase.")
    if (code.isBlank()) return@withContext AuthOutcome.Failed("OAuth callback не содержит authorization code.")
    val pending = store.consume() ?: return@withContext AuthOutcome.Failed("Сессия входа истекла. Повторите вход.")
    val response = request("POST", "auth/v1/token?grant_type=pkce", body = JSONObject()
        .put("auth_code", code)
        .put("code_verifier", pending.verifier))
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
    val session = parseSession(response.second)
        ?: return@withContext AuthOutcome.Failed("Провайдер не вернул токен сессии.")
    AuthOutcome.SignedIn(session)
}

/** Starts a native WebAuthn registration ceremony. Supabase validates the signed credential. */

suspend fun SupabaseGateway.passkeyRegistrationOptions(session: SupabaseSession): GatewayResult<PasskeyChallengeUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "auth/v1/passkeys/registration/options", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase вернул некорректные параметры passkey.")
    val challengeId = json.optString("challenge_id")
    val options = json.optJSONObject("options")
    if (!PasskeyInputPolicy.isValidOpaqueId(challengeId) || options == null || !hasValidRegistrationOptions(options)) {
        GatewayResult(error = "Supabase вернул неполные или некорректные параметры регистрации passkey.")
    } else GatewayResult(value = PasskeyChallengeUi(challengeId, options))
}


suspend fun SupabaseGateway.verifyPasskeyRegistration(
    session: SupabaseSession,
    challengeId: String,
    credentialResponseJson: String
): GatewayResult<PasskeyUi> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
        return@withContext GatewayResult(error = "Сценарий регистрации passkey истёк или имеет некорректный идентификатор. Повторите попытку.")
    }
    val credential = parsePasskeyCredential(credentialResponseJson, registration = true)
        ?: return@withContext GatewayResult(error = "Android вернул неполный или некорректный ответ регистрации passkey.")
    val response = request("POST", "auth/v1/passkeys/registration/verify", session = session,
        body = JSONObject().put("challenge_id", challengeId).put("credential", credential))
    if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase не вернул данные созданного passkey.")
    val id = json.optString("id")
    if (!PasskeyInputPolicy.isValidOpaqueId(id)) {
        return@withContext GatewayResult(error = "Supabase подтвердил регистрацию без корректного идентификатора ключа.")
    }
    GatewayResult(value = PasskeyUi(id, json.optString("friendly_name", "Ключ доступа"),
        json.optString("created_at"), json.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" }))
}

/** Authentication challenge is intentionally anonymous; the passkey identifies the account. */

suspend fun SupabaseGateway.passkeyAuthenticationOptions(): GatewayResult<PasskeyChallengeUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "auth/v1/passkeys/authentication/options", body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase вернул некорректные параметры passkey.")
    val challengeId = json.optString("challenge_id")
    val options = json.optJSONObject("options")
    if (!PasskeyInputPolicy.isValidOpaqueId(challengeId) || options == null || !hasValidAuthenticationOptions(options)) {
        GatewayResult(error = "Supabase вернул неполные или некорректные параметры входа с passkey.")
    } else GatewayResult(value = PasskeyChallengeUi(challengeId, options))
}


suspend fun SupabaseGateway.verifyPasskeyAuthentication(challengeId: String, credentialResponseJson: String): AuthOutcome = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
        return@withContext AuthOutcome.Failed("Сценарий входа с passkey истёк. Начните вход заново.")
    }
    val credential = parsePasskeyCredential(credentialResponseJson, registration = false)
        ?: return@withContext AuthOutcome.Failed("Android вернул неполный или некорректный ответ входа с passkey.")
    val response = request("POST", "auth/v1/passkeys/authentication/verify", body = JSONObject()
        .put("challenge_id", challengeId).put("credential", credential))
    if (response.first !in 200..299) return@withContext AuthOutcome.Failed(passkeyErrorMessage(response.second))
    val session = parseSession(response.second)
        ?: return@withContext AuthOutcome.Failed("Supabase не вернул сессию после входа с passkey.")
    AuthOutcome.SignedIn(session)
}


suspend fun SupabaseGateway.listPasskeys(session: SupabaseSession): GatewayResult<List<PasskeyUi>> = withContext(Dispatchers.IO) {
    val response = request("GET", "auth/v1/passkeys", session = session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = passkeyErrorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase вернул некорректный список ключей.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optString("id")
        PasskeyUi(id, row.optString("friendly_name", "Ключ доступа").ifBlank { "Ключ доступа" },
            row.optString("created_at"), row.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" })
            .takeIf { PasskeyInputPolicy.isValidOpaqueId(it.id) }
    })
}

/** Lists Auth MFA factors and reads the AAL claim issued by Supabase Auth. */

suspend fun SupabaseGateway.loadMfaAssurance(session: SupabaseSession): GatewayResult<MfaAssuranceUi> = withContext(Dispatchers.IO) {
    val response = request("GET", "auth/v1/factors", session = session)
    if (response.first !in 200..299) {
        return@withContext GatewayResult(error = "Не удалось проверить второй фактор входа: ${errorMessage(response.second)}", statusCode = response.first)
    }
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase вернул некорректный список факторов безопасности.")
    val rows = if (json.has("all")) {
        json.optJSONArray("all")
            ?: return@withContext GatewayResult(error = "Supabase вернул поле all в неожиданном формате. Вход закрыт до проверки MFA.")
    } else {
        // Compatibility fallback for older Auth responses. A valid JSON object
        // without any recognized factor collection must not be interpreted as
        // an account with no MFA, otherwise a malformed response could bypass
        // the client-side second-factor gate.
        if (!json.has("totp") && !json.has("phone")) {
            return@withContext GatewayResult(error = "Ответ Supabase не содержит списка MFA-факторов. Вход закрыт до проверки безопасности.")
        }
        JSONArray().apply {
            listOf("totp", "phone").forEach { key ->
                if (!json.has(key)) return@forEach
                val typed = json.optJSONArray(key)
                    ?: return@withContext GatewayResult(error = "Список MFA-факторов Supabase имеет некорректный формат. Вход закрыт.")
                for (index in 0 until typed.length()) {
                    val item = typed.optJSONObject(index)
                        ?: return@withContext GatewayResult(error = "В ответе Supabase найден некорректный MFA-фактор. Вход закрыт.")
                    put(item)
                }
            }
        }
    }
    val factors = mutableListOf<MfaFactorUi>()
    for (index in 0 until rows.length()) {
        val row = rows.optJSONObject(index)
            ?: return@withContext GatewayResult(error = "Supabase вернул пустой или некорректный MFA-фактор. Вход временно закрыт до проверки безопасности.")
        val id = row.optString("id")
        val type = row.optString("factor_type", row.optString("type")).lowercase(Locale.ROOT)
        val status = row.optString("status").lowercase(Locale.ROOT)
        if (status !in setOf("verified", "unverified")) {
            return@withContext GatewayResult(error = "Supabase вернул неизвестное состояние MFA-фактора. Вход временно закрыт до проверки конфигурации.")
        }
        if (status == "verified" && (!PasskeyInputPolicy.isValidOpaqueId(id) || type !in setOf("totp", "phone"))) {
            return@withContext GatewayResult(error = "Найден подтверждённый MFA-фактор неподдерживаемого типа или с некорректным ID. Вход закрыт, чтобы не обходить второй фактор.")
        }
        if (!PasskeyInputPolicy.isValidOpaqueId(id) || type !in setOf("totp", "phone")) continue
        factors += MfaFactorUi(
            id = id,
            factorType = type,
            friendlyName = row.optString("friendly_name").ifBlank { if (type == "totp") "Authenticator app" else "Phone" },
            status = status,
            createdAt = row.optString("created_at"),
            lastChallengedAt = row.optString("last_challenged_at").takeIf { it.isNotBlank() && it != "null" }
        )
    }
    val current = jwtClaims(session.accessToken)?.optString("aal")?.takeIf { it in setOf("aal1", "aal2") } ?: "aal1"
    val next = if (factors.any { it.status == "verified" }) "aal2" else "aal1"
    GatewayResult(value = MfaAssuranceUi(current, next, factors.filter { it.status == "verified" }, factors.toList()))
}

/** Starts TOTP enrolment. The returned secret is shown once and is never persisted by the app. */

suspend fun SupabaseGateway.enrollTotpFactor(session: SupabaseSession, friendlyName: String): GatewayResult<TotpEnrollmentUi> = withContext(Dispatchers.IO) {
    val safeName = friendlyName.trim().replace(Regex("\\s+"), " ")
    if (safeName.length !in 1..80 || safeName.any(Char::isISOControl)) {
        return@withContext GatewayResult(error = "Название второго фактора должно содержать от 1 до 80 символов.")
    }
    val response = request("POST", "auth/v1/factors", session = session, body = JSONObject()
        .put("factor_type", "totp")
        .put("friendly_name", safeName)
        .put("issuer", "Pulse Messenger"))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Supabase вернул некорректные данные для настройки TOTP.")
    val totp = json.optJSONObject("totp")
    val id = json.optString("id")
    val secret = totp?.optString("secret").orEmpty()
    val uri = totp?.optString("uri").orEmpty()
    val qr = totp?.optString("qr_code").orEmpty()
    if (!PasskeyInputPolicy.isValidOpaqueId(id) || secret.length !in 16..256 || !uri.startsWith("otpauth://totp/") || qr.length > 131072) {
        return@withContext GatewayResult(error = "Supabase вернул неполные данные настройки TOTP. Не закрывайте экран и повторите настройку.")
    }
    GatewayResult(value = TotpEnrollmentUi(id, safeName, qr, secret, uri))
}


suspend fun SupabaseGateway.createMfaChallenge(session: SupabaseSession, factorId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(factorId)) return@withContext GatewayResult(error = "Некорректный идентификатор второго фактора.")
    val response = request("POST", "auth/v1/factors/${enc(factorId)}/challenge", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val id = runCatching { JSONObject(response.second).optString("id") }.getOrNull().orEmpty()
    if (!PasskeyInputPolicy.isValidOpaqueId(id)) GatewayResult(error = "Supabase не вернул корректный идентификатор MFA challenge.")
    else GatewayResult(value = id)
}

/** Verifies a fresh TOTP challenge and returns the upgraded AAL2 Supabase session. */

suspend fun SupabaseGateway.verifyMfaChallenge(
    session: SupabaseSession,
    factorId: String,
    challengeId: String,
    code: String,
    factorType: String = "totp"
): GatewayResult<SupabaseSession> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(factorId) || !PasskeyInputPolicy.isValidOpaqueId(challengeId)) {
        return@withContext GatewayResult(error = "Некорректный идентификатор MFA challenge. Создайте новый запрос.")
    }
    if (factorType !in setOf("totp", "phone")) return@withContext GatewayResult(error = "Неподдерживаемый тип MFA-фактора.")
    if (code.any { it !in '0'..'9' }) return@withContext GatewayResult(error = "Код должен содержать только цифры.")
    val normalizedCode = code
    val validLength = if (factorType == "totp") normalizedCode.length == 6 else normalizedCode.length in 6..8
    if (!validLength) return@withContext GatewayResult(error = if (factorType == "totp") "Код приложения-аутентификатора должен содержать 6 цифр." else "Код из SMS должен содержать от 6 до 8 цифр.")
    val response = request("POST", "auth/v1/factors/${enc(factorId)}/verify", session = session,
        body = JSONObject().put("challenge_id", challengeId).put("code", normalizedCode))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val upgraded = parseSession(response.second)
        ?: return@withContext GatewayResult(error = "Проверка второго фактора завершилась без обновлённой сессии.")
    val assurance = jwtClaims(upgraded.accessToken)?.optString("aal")
    if (!MfaAssurancePolicy.isAal2(assurance)) return@withContext GatewayResult(error = "Supabase принял ответ, но не выдал сессию уровня aal2. Доступ остаётся закрытым.")
    GatewayResult(value = upgraded)
}


suspend fun SupabaseGateway.removeMfaFactor(
    session: SupabaseSession,
    factorId: String,
    factorIsVerified: Boolean = true
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(factorId)) return@withContext GatewayResult(error = "Некорректный идентификатор MFA-фактора.")
    if (factorIsVerified && !MfaAssurancePolicy.isAal2(jwtClaims(session.accessToken)?.optString("aal"))) {
        return@withContext GatewayResult(error = "Для удаления подтверждённого фактора сначала подтвердите вход кодом второго фактора (aal2).")
    }
    val response = request("DELETE", "auth/v1/factors/${enc(factorId)}", session = session)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.renamePasskey(session: SupabaseSession, passkeyId: String, friendlyName: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(passkeyId)) return@withContext GatewayResult(error = "Некорректный идентификатор ключа доступа.")
    val name = PasskeyInputPolicy.normalizeFriendlyName(friendlyName)
        ?: return@withContext GatewayResult(error = "Название должно содержать от 1 до 120 символов без управляющих символов.")
    val response = request("PATCH", "auth/v1/passkeys/${enc(passkeyId)}", session = session,
        body = JSONObject().put("friendly_name", name))
    if (response.first !in 200..299) GatewayResult(error = passkeyErrorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.deletePasskey(session: SupabaseSession, passkeyId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!PasskeyInputPolicy.isValidOpaqueId(passkeyId)) return@withContext GatewayResult(error = "Некорректный идентификатор ключа доступа.")
    val response = request("DELETE", "auth/v1/passkeys/${enc(passkeyId)}", session = session)
    if (response.first !in 200..299) GatewayResult(error = passkeyErrorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.refresh(session: SupabaseSession): GatewayResult<SupabaseSession> = withContext(Dispatchers.IO) {
    val body = JSONObject().put("refresh_token", session.refreshToken)
    val response = request("POST", "auth/v1/token?grant_type=refresh_token", body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = parseSession(response.second), statusCode = response.first)
}


fun SupabaseGateway.isTerminalRefreshFailure(result: GatewayResult<SupabaseSession>): Boolean {
    val status = result.statusCode ?: return false
    if (status !in setOf(400, 401)) return false
    val error = result.error.orEmpty().lowercase(Locale.ROOT)
    return listOf(
        "refresh", "invalid_grant", "invalid token", "invalid jwt", "session_not_found",
        "already used", "expired", "revoked", "session not found"
    ).any { marker -> marker in error }
}


suspend fun SupabaseGateway.signOut(session: SupabaseSession) = withContext(Dispatchers.IO) {
    request("POST", "auth/v1/logout?scope=local", session = session)
}

