package com.pulse.messenger.cloud

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

data class MfaGateUiState(
    val checking: Boolean = true,
    val required: Boolean = false,
    val factors: List<MfaFactorUi> = emptyList(),
    val error: String? = null
)

@Composable
fun PulseMfaChallengeScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    factors: List<MfaFactorUi>,
    onVerified: (SupabaseSession) -> Unit,
    onSignOut: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedFactorId by remember(session.userId, factors) { mutableStateOf(factors.firstOrNull()?.id.orEmpty()) }
    var challengeId by remember(session.accessToken, selectedFactorId) { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val selectedFactor = factors.firstOrNull { it.id == selectedFactorId }

    Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Дополнительная проверка", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Для этого аккаунта включена двухфакторная защита. Подтвердите вход, прежде чем открывать чаты и данные аккаунта.", fontSize = 13.sp)
                if (factors.isEmpty()) {
                    Text("В аккаунте обнаружен активный MFA-фактор, но его описание недоступно. Доступ закрыт до успешной проверки.", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                } else {
                    if (factors.size > 1) {
                        Text("Выберите способ подтверждения", fontWeight = FontWeight.SemiBold)
                        factors.forEach { factor ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    selectedFactorId = factor.id
                                    challengeId = null
                                    code = ""
                                    error = null
                                    info = null
                                }.padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selectedFactor?.id == factor.id, onClick = {
                                    selectedFactorId = factor.id
                                    challengeId = null
                                    code = ""
                                    error = null
                                    info = null
                                })
                                Column {
                                    Text(factor.friendlyName, fontWeight = FontWeight.Medium)
                                    Text(if (factor.factorType == "totp") "Приложение-аутентификатор" else "SMS-подтверждение", fontSize = 11.sp)
                                }
                            }
                        }
                    } else {
                        Text("Способ: ${if (selectedFactor?.factorType == "totp") "приложение-аутентификатор" else "SMS"}", fontWeight = FontWeight.SemiBold)
                        Text(selectedFactor?.friendlyName.orEmpty(), fontSize = 12.sp)
                    }
                    if (challengeId == null) {
                        Button(
                            onClick = {
                                val factor = selectedFactor ?: return@Button
                                busy = true
                                error = null
                                info = null
                                scope.launch {
                                    val result = gateway.createMfaChallenge(session, factor.id)
                                    challengeId = result.value
                                    error = result.error
                                    if (result.value != null && factor.factorType == "phone") info = "Код подтверждения отправлен на номер, связанный с фактором."
                                    busy = false
                                }
                            },
                            enabled = !busy && selectedFactor != null
                        ) { Text(if (busy) "Готовим проверку…" else if (selectedFactor?.factorType == "phone") "Отправить код" else "Подготовить проверку") }
                    } else {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.filter { ch -> ch in '0'..'9' }.take(8) },
                            label = { Text(if (selectedFactor?.factorType == "phone") "Код из SMS" else "Код из приложения") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val factor = selectedFactor ?: return@Button
                                val challenge = challengeId ?: return@Button
                                busy = true
                                error = null
                                scope.launch {
                                    val result = gateway.verifyMfaChallenge(session, factor.id, challenge, code, factor.factorType)
                                    val upgraded = result.value
                                    if (upgraded != null) onVerified(upgraded) else {
                                        error = result.error ?: "Код не принят. Создайте новый запрос и повторите попытку."
                                        challengeId = null
                                        code = ""
                                    }
                                    busy = false
                                }
                            },
                            enabled = !busy && code.length in 6..8
                        ) { Text(if (busy) "Проверяем…" else "Подтвердить вход") }
                    }
                }
                error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                info?.let { Text(it, fontSize = 12.sp) }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = onSignOut, enabled = !busy) { Text("Выйти из аккаунта") }
            }
        }
    }
}

@Composable
fun MfaGateUnavailableScreen(error: String, onRetry: () -> Unit, onSignOut: () -> Unit) {
    Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Не удалось проверить защиту аккаунта", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Pulse не откроет чаты, пока сервер не подтвердит состояние MFA. Это предотвращает обход второго фактора при сетевой ошибке.", fontSize = 13.sp)
                Text(error, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Button(onClick = onRetry) { Text("Повторить проверку") }
                TextButton(onClick = onSignOut) { Text("Выйти") }
            }
        }
    }
}

@Composable
fun TotpSecurityPanel(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onSessionUpdated: (SupabaseSession) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var factors by remember(session.userId) { mutableStateOf<List<MfaFactorUi>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var enrollment by remember(session.userId) { mutableStateOf<TotpEnrollmentUi?>(null) }
    var enrollmentName by remember { mutableStateOf("Мой телефон") }
    var enrollmentCode by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MfaFactorUi?>(null) }
    var pendingVerifyFactor by remember { mutableStateOf<MfaFactorUi?>(null) }
    var pendingVerifyCode by remember { mutableStateOf("") }

    suspend fun refreshFactors() {
        loading = true
        val result = gateway.loadMfaAssurance(session)
        if (result.value != null) {
            factors = result.value.factors
            error = null
        } else error = result.error
        loading = false
    }

    LaunchedEffect(session.userId, session.accessToken) { refreshFactors() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Двухфакторная защита (TOTP)", modifier = Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { scope.launch { refreshFactors() } }, enabled = !loading && !busy) { Text("Обновить") }
                }
                Text("Код генерируется отдельным приложением-аутентификатором. После включения каждый новый вход сначала проходит обычную авторизацию, затем требует TOTP-код.", fontSize = 11.sp, color = androidx.compose.ui.graphics.Color.DarkGray)
                if (loading) CircularProgressIndicator(Modifier.size(20.dp))
                if (error != null) Text(error!!, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 11.sp)
                if (enrollment == null) {
                    Text(
                        if (factors.any { it.factorType == "totp" }) "Можно добавить дополнительный TOTP-фактор как резервный способ входа." else "TOTP пока не подключён.",
                        fontSize = 11.sp
                    )
                    OutlinedTextField(value = enrollmentName, onValueChange = { enrollmentName = it.take(80) }, label = { Text("Название фактора") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        if (!busy) scope.launch {
                            busy = true; error = null; message = null
                            val result = gateway.enrollTotpFactor(session, enrollmentName)
                            enrollment = result.value
                            error = result.error
                            busy = false
                        }
                    }, enabled = !busy && enrollmentName.trim().isNotEmpty()) { Text(if (busy) "Создаём…" else if (factors.any { it.factorType == "totp" }) "Добавить резервный TOTP" else "Подключить приложение-аутентификатор") }
                }
                factors.forEach { factor ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(factor.friendlyName, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (factor.status == "verified") "Подтверждён · ${factor.factorType.uppercase()}" else "Настройка не подтверждена · ${factor.factorType.uppercase()}",
                                fontSize = 10.sp,
                                color = if (factor.status == "verified") androidx.compose.ui.graphics.Color.DarkGray else androidx.compose.material3.MaterialTheme.colorScheme.error
                            )
                        }
                        if (factor.status == "unverified") {
                            TextButton(onClick = { pendingVerifyFactor = factor; pendingVerifyCode = "" }, enabled = !busy) { Text("Подтвердить") }
                        }
                        TextButton(onClick = { deleteTarget = factor }, enabled = !busy) { Text(if (factor.status == "verified") "Отключить" else "Удалить") }
                    }
                }
                enrollment?.let { pending ->
                    Divider()
                    Text("Шаг 1. Добавьте фактор в приложение-аутентификатор", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    val qrBitmap = remember(pending.uri) { makeTotpQrBitmap(pending.uri) }
                    qrBitmap?.let { Image(it.asImageBitmap(), contentDescription = "QR для настройки двухфакторной защиты", modifier = Modifier.size(190.dp).align(Alignment.CenterHorizontally)) }
                    Text("Секрет для ручного ввода", fontSize = 10.sp, color = androidx.compose.ui.graphics.Color.DarkGray)
                    Text(pending.secret, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Pulse TOTP setup key", pending.secret))
                        message = "Секрет скопирован. Не отправляйте его другим людям."
                    }) { Text("Скопировать секрет") }
                    Text("Шаг 2. Введите текущий шестизначный код, чтобы подтвердить настройку.", fontSize = 11.sp)
                    OutlinedTextField(value = enrollmentCode, onValueChange = { enrollmentCode = it.filter { ch -> ch in '0'..'9' }.take(6) }, label = { Text("Код из приложения") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (!busy) scope.launch {
                                busy = true; error = null; message = null
                                val challenge = gateway.createMfaChallenge(session, pending.factorId)
                                val verified = if (challenge.value != null) gateway.verifyMfaChallenge(session, pending.factorId, challenge.value, enrollmentCode) else GatewayResult<SupabaseSession>(error = challenge.error)
                                if (verified.value != null) {
                                    onSessionUpdated(verified.value)
                                    enrollment = null; enrollmentCode = ""
                                    message = "Двухфакторная защита включена. Текущая сессия переведена на AAL2."
                                    refreshFactors()
                                } else error = verified.error
                                busy = false
                            }
                        }, enabled = !busy && enrollmentCode.length == 6) { Text(if (busy) "Проверяем…" else "Подтвердить и включить") }
                        TextButton(onClick = { enrollment = null; enrollmentCode = "" }, enabled = !busy) { Text("Отмена") }
                    }
                }
                message?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
            }
        }
    }

    pendingVerifyFactor?.let { factor ->
        AlertDialog(
            onDismissRequest = { if (!busy) { pendingVerifyFactor = null; pendingVerifyCode = "" } },
            title = { Text("Завершить настройку MFA") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введите текущий код для фактора «${factor.friendlyName}». Для TOTP код берётся из приложения-аутентификатора; для SMS — из сообщения.")
                    OutlinedTextField(
                        value = pendingVerifyCode,
                        onValueChange = { pendingVerifyCode = it.filter { ch -> ch in '0'..'9' }.take(8) },
                        label = { Text(if (factor.factorType == "totp") "Код из приложения" else "Код из SMS") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!busy) scope.launch {
                        busy = true; error = null
                        val challenge = gateway.createMfaChallenge(session, factor.id)
                        val verified = if (challenge.value != null) {
                            gateway.verifyMfaChallenge(session, factor.id, challenge.value, pendingVerifyCode, factor.factorType)
                        } else GatewayResult<SupabaseSession>(error = challenge.error)
                        if (verified.value != null) {
                            onSessionUpdated(verified.value)
                            message = "MFA-фактор подтверждён. Сессия обновлена до AAL2."
                            pendingVerifyFactor = null; pendingVerifyCode = ""
                            refreshFactors()
                        } else error = verified.error
                        busy = false
                    }
                }, enabled = !busy && (if (factor.factorType == "totp") pendingVerifyCode.length == 6 else pendingVerifyCode.length in 6..8)) {
                    Text(if (busy) "Проверяем…" else "Подтвердить")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingVerifyFactor = null; pendingVerifyCode = "" }, enabled = !busy) { Text("Отмена") }
            }
        )
    }

    deleteTarget?.let { factor ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text("Отключить второй фактор?") },
            text = {
                Text(
                    if (factor.status == "verified" && factors.count { it.status == "verified" } == 1)
                        "Это последний подтверждённый MFA-фактор. После удаления второй фактор больше не будет требоваться для входа. Убедитесь, что у вас есть доступ к основному способу входа."
                    else if (factor.status == "verified")
                        "После удаления этот способ больше нельзя будет использовать для второго фактора. Остальные подтверждённые способы останутся активными."
                    else "Это незавершённая настройка MFA, которая ещё не защищает вход. Удалить её и начать заново?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    if (!busy) scope.launch {
                        busy = true; error = null
                        val result = gateway.removeMfaFactor(session, factor.id, factor.status == "verified")
                        if (result.error == null) {
                            message = "Фактор отключён. Обновите сессию, чтобы получить актуальный уровень доступа."
                            refreshFactors()
                        } else error = result.error
                        busy = false
                    }
                }, enabled = !busy) { Text("Отключить", color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }, enabled = !busy) { Text("Отмена") } }
        )
    }
}

private fun makeTotpQrBitmap(payload: String): Bitmap? = runCatching {
    val hints = mapOf(
        com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
        com.google.zxing.EncodeHintType.MARGIN to 1,
        com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val matrix = com.google.zxing.MultiFormatWriter().encode(payload, com.google.zxing.BarcodeFormat.QR_CODE, 600, 600, hints)
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
        pixels[y * matrix.width + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}.getOrNull()
