package com.pulse.messenger.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun PulseAuthScreen(
    gateway: SupabaseGateway,
    onAuthenticated: (SupabaseSession) -> Unit,
    onDemoMode: () -> Unit,
    onLaunchOAuth: (provider: String) -> Unit = {},
    onPasskeySignIn: suspend () -> Unit = {},
    recoveryRedirectUri: String = "com.pulse.messenger://auth/callback"
) {
    var authMethod by remember { mutableStateOf("email") }
    var isSignUp by remember { mutableStateOf(false) }
    var isPhoneSignUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var otpRequested by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var messageIsError by remember { mutableStateOf(false) }
    var resendCooldown by remember { mutableStateOf(0) }
    var passkeySigningIn by remember { mutableStateOf(false) }
    var canResendConfirmation by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(resendCooldown) {
        if (resendCooldown > 0) {
            delay(1_000L)
            resendCooldown -= 1
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("P", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("Pulse", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Быстрый и безопасный мессенджер",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!gateway.isConfigured) {
                    Text(
                        "Облачный вход пока недоступен: добавьте SUPABASE_URL и SUPABASE_PUBLISHABLE_KEY в secrets.properties. Можно продолжить в демо-режиме.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = authMethod == "email",
                        onClick = { authMethod = "email"; otpRequested = false; otp = ""; resendCooldown = 0; message = ""; isPhoneSignUp = false },
                        label = { Text("Почта") }
                    )
                    FilterChip(
                        selected = authMethod == "phone",
                        onClick = { authMethod = "phone"; otpRequested = false; otp = ""; resendCooldown = 0; message = "" },
                        label = { Text("Телефон") }
                    )
                }

                if (authMethod == "phone") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilterChip(
                            selected = !isPhoneSignUp,
                            onClick = { isPhoneSignUp = false; otpRequested = false; otp = ""; resendCooldown = 0; message = "" },
                            label = { Text("Вход") }
                        )
                        FilterChip(
                            selected = isPhoneSignUp,
                            onClick = { isPhoneSignUp = true; otpRequested = false; otp = ""; resendCooldown = 0; message = "" },
                            label = { Text("Регистрация") }
                        )
                    }
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it; otpRequested = false; otp = ""; resendCooldown = 0 },
                        label = { Text("Номер телефона") },
                        placeholder = { Text("+31612345678") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                    )
                    if (otpRequested) {
                        OutlinedTextField(
                            value = otp,
                            onValueChange = { otp = it.filter(Char::isDigit).take(8) },
                            label = { Text("Код из SMS") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                    }
                    if (isPhoneSignUp) {
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it.take(80) },
                            label = { Text("Имя в Pulse") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    Button(
                        onClick = {
                            if (!gateway.isConfigured) {
                                messageIsError = true
                                message = "Сначала настройте подключение к Supabase."
                            } else if (!AuthInputPolicy.isValidPhone(phone) || (isPhoneSignUp && !AuthInputPolicy.isValidDisplayName(displayName))) {
                                messageIsError = true
                                message = if (isPhoneSignUp) "Введите номер в международном формате и имя длиной 2–80 символов." else "Введите номер в международном формате, например +31612345678."
                            } else if (!otpRequested) {
                                loading = true
                                message = ""
                                scope.launch {
                                    val result = gateway.requestPhoneOtp(phone, createUser = isPhoneSignUp, displayName = displayName.takeIf { isPhoneSignUp })
                                    loading = false
                                    if (result.error == null) {
                                        otpRequested = true
                                        resendCooldown = 60
                                        messageIsError = false
                                        message = "Код отправлен. Проверьте SMS и введите его ниже."
                                    } else { messageIsError = true; message = result.error }
                                }
                            } else {
                                loading = true
                                message = ""
                                scope.launch {
                                    when (val result = gateway.verifyPhoneOtp(phone, otp, if (isPhoneSignUp) displayName else "")) {
                                        is AuthOutcome.SignedIn -> onAuthenticated(result.session)
                                        is AuthOutcome.NeedsEmailConfirmation -> { messageIsError = false; message = result.message }
                                        is AuthOutcome.Failed -> { messageIsError = true; message = result.message }
                                    }
                                    loading = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !loading && gateway.isConfigured && AuthInputPolicy.isValidPhone(phone) &&
                            (!isPhoneSignUp || AuthInputPolicy.isValidDisplayName(displayName)) && (!otpRequested || AuthInputPolicy.isValidOtp(otp))
                    ) {
                        if (loading) CircularProgressIndicator(modifier = Modifier.width(20.dp), strokeWidth = 2.dp)
                        else Text(if (otpRequested) { if (isPhoneSignUp) "Подтвердить код и создать аккаунт" else "Подтвердить код и войти" } else "Отправить SMS-код")
                    }
                    if (otpRequested) {
                        TextButton(
                            onClick = {
                                loading = true
                                scope.launch {
                                    val result = gateway.requestPhoneOtp(phone, createUser = isPhoneSignUp, displayName = displayName.takeIf { isPhoneSignUp })
                                    loading = false
                                    if (result.error == null) {
                                        resendCooldown = 60
                                        messageIsError = false
                                        message = "Новый код отправлен."
                                    } else {
                                        messageIsError = true
                                        message = result.error
                                    }
                                }
                            },
                            enabled = !loading && resendCooldown == 0
                        ) { Text(if (resendCooldown > 0) "Повторить через ${resendCooldown} с" else "Отправить код повторно") }
                    }
                    Text(
                        if (isPhoneSignUp) "Режим регистрации: Supabase создаст аккаунт после успешной проверки SMS. Для уже существующего номера используйте режим «Вход»."
                        else "Режим входа: новый аккаунт не создаётся. Номер должен быть заранее зарегистрирован. В Supabase необходимо включить Phone Auth и настроить SMS-провайдера.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    if (isSignUp) {
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Имя в мессенджере") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Электронная почта") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    if (isSignUp) {
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = { Text("Повторите пароль") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                    }
                    Button(
                        onClick = {
                            if (!gateway.isConfigured) {
                                messageIsError = true
                                message = "Сначала настройте подключение к Supabase."
                            } else if (!AuthInputPolicy.isValidEmail(email) || password.isBlank() ||
                                (isSignUp && (!AuthInputPolicy.isValidPassword(password) || !AuthInputPolicy.passwordsMatch(password, confirmPassword) || !AuthInputPolicy.isValidDisplayName(displayName)))) {
                                messageIsError = true
                                message = if (isSignUp) "Проверьте почту, имя (2–80 символов), пароль (не менее 8 символов) и совпадение паролей."
                                    else "Введите корректную почту и пароль."
                            } else {
                                loading = true
                                message = ""
                                messageIsError = false
                                scope.launch {
                                    val result = if (isSignUp) gateway.signUp(email, password, displayName, recoveryRedirectUri)
                                    else gateway.signIn(email, password)
                                    loading = false
                                    when (result) {
                                        is AuthOutcome.SignedIn -> onAuthenticated(result.session)
                                        is AuthOutcome.NeedsEmailConfirmation -> {
                                            messageIsError = false
                                            message = result.message
                                            isSignUp = false
                                            canResendConfirmation = true
                                        }
                                        is AuthOutcome.Failed -> { messageIsError = true; message = result.message; canResendConfirmation = false }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !loading && gateway.isConfigured
                    ) {
                        if (loading) CircularProgressIndicator(modifier = Modifier.width(20.dp), strokeWidth = 2.dp)
                        else Text(if (isSignUp) "Создать аккаунт" else "Войти")
                    }
                    TextButton(
                        onClick = { isSignUp = !isSignUp; message = ""; canResendConfirmation = false; confirmPassword = "" },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isSignUp) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться")
                    }
                    if (!isSignUp) {
                        TextButton(
                            onClick = {
                                if (!AuthInputPolicy.isValidEmail(email)) {
                                    messageIsError = true
                                    message = "Сначала введите корректный адрес электронной почты."
                                } else {
                                    loading = true
                                    scope.launch {
                                        val result = gateway.requestPasswordRecovery(email, recoveryRedirectUri)
                                        loading = false
                                        messageIsError = result.error != null
                                        message = result.error ?: "Если аккаунт с таким адресом существует, на почту отправлена ссылка для смены пароля."
                                    }
                                }
                            },
                            enabled = !loading && gateway.isConfigured,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Забыли пароль?") }
                    }
                    if (canResendConfirmation && !isSignUp) {
                        TextButton(
                            onClick = {
                                loading = true
                                scope.launch {
                                    val result = gateway.resendSignupConfirmation(email, recoveryRedirectUri)
                                    loading = false
                                    messageIsError = result.error != null
                                    message = result.error ?: "Если подтверждение ещё требуется, письмо отправлено повторно. Проверьте входящие и папку «Спам»."
                                    canResendConfirmation = result.error != null
                                }
                            },
                            enabled = !loading && gateway.isConfigured,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Отправить письмо подтверждения повторно") }
                    }
                }

                if (message.isNotBlank()) {
                    Text(message, style = MaterialTheme.typography.bodySmall,
                        color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                TextButton(
                    onClick = {
                        if (!passkeySigningIn) {
                            passkeySigningIn = true
                            scope.launch {
                                try { onPasskeySignIn() }
                                finally { passkeySigningIn = false }
                            }
                        }
                    },
                    enabled = !loading && !passkeySigningIn && gateway.isConfigured,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (passkeySigningIn) CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
                    else Text("Войти с помощью ключа доступа")
                }
                Text("Или продолжить через", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { onLaunchOAuth("google") }, enabled = !loading && gateway.isConfigured, modifier = Modifier.weight(1f)) {
                        Text("Google")
                    }
                    Button(onClick = { onLaunchOAuth("apple") }, enabled = !loading && gateway.isConfigured, modifier = Modifier.weight(1f)) {
                        Text("Apple")
                    }
                }
                Text(
                    "Google и Apple должны быть включены в Supabase Authentication → Providers и настроены у соответствующих провайдеров.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (!gateway.isConfigured) {
                    Button(
                        onClick = onDemoMode,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Продолжить в демо-режиме", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    TextButton(onClick = onDemoMode, modifier = Modifier.fillMaxWidth()) {
                        Text("Продолжить в демо-режиме")
                    }
                }
            }
        }
    }
}

@Composable
fun PulsePasswordRecoveryScreen(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onCompleted: (PasswordUpdateState) -> Unit,
    onCancel: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().padding(22.dp), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Новый пароль", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Придумайте новый пароль для аккаунта Pulse. Минимум 8 символов.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Новый пароль") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { confirmation = it },
                    label = { Text("Повторите новый пароль") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Button(
                    onClick = {
                        if (!AuthInputPolicy.isValidPassword(password) || !AuthInputPolicy.passwordsMatch(password, confirmation)) {
                            error = true
                            message = "Пароли должны совпадать и содержать не менее 8 символов."
                        } else {
                            busy = true
                            scope.launch {
                                val result = gateway.updatePassword(session, password)
                                busy = false
                                error = result.error != null
                                if (result.error == null) result.value?.let(onCompleted)
                                else message = result.error
                            }
                        }
                    },
                    enabled = !busy && gateway.isConfigured && password.isNotBlank() && confirmation.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.width(20.dp), strokeWidth = 2.dp)
                    else Text("Сохранить новый пароль")
                }
                if (message.isNotBlank()) Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Отмена") }
            }
        }
    }
}

@Composable
fun CloudNewChatDialog(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    initialQuery: String? = null,
    onDismiss: () -> Unit,
    onCreate: (type: String, title: String?, members: List<CloudProfile>) -> Unit,
    onJoinGroup: (String) -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var profiles by remember { mutableStateOf<List<CloudProfile>>(emptyList()) }
    var message by remember { mutableStateOf("Найдите собеседников по имени или username.") }
    var loading by remember { mutableStateOf(false) }
    var chatType by remember { mutableStateOf("personal") }
    var chatTitle by remember { mutableStateOf("") }
    var selectedProfiles by remember { mutableStateOf<List<CloudProfile>>(emptyList()) }
    var inviteCode by remember { mutableStateOf("") }
    var joiningByInvite by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialQuery) {
        val incomingQuery = initialQuery?.trim()?.removePrefix("@")?.take(40).orEmpty()
        if (incomingQuery.length >= 2) {
            query = incomingQuery
            loading = true
            message = "Ищем пользователя из QR-профиля…"
            val result = gateway.searchProfiles(session, incomingQuery)
            loading = false
            profiles = result.value.orEmpty()
            message = result.error ?: if (profiles.isEmpty()) "Профиль по QR не найден." else "Профиль найден. Выберите пользователя:"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый чат") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("personal" to "Личный", "group" to "Группа", "channel" to "Канал").forEach { (value, label) ->
                        FilterChip(
                            selected = chatType == value,
                            onClick = { chatType = value; selectedProfiles = emptyList() },
                            label = { Text(label) }
                        )
                    }
                }
                if (chatType != "personal") {
                    OutlinedTextField(
                        value = chatTitle,
                        onValueChange = { chatTitle = it },
                        label = { Text(if (chatType == "group") "Название группы" else "Название канала") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Имя или username") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Button(
                    onClick = {
                        if (query.trim().length < 2) {
                            message = "Введите минимум два символа."
                        } else {
                            loading = true
                            message = "Ищем пользователей…"
                            scope.launch {
                                val result = gateway.searchProfiles(session, query)
                                loading = false
                                profiles = result.value.orEmpty()
                                message = result.error ?: if (profiles.isEmpty()) "Ничего не найдено." else "Выберите пользователя:"
                            }
                        }
                    },
                    enabled = !loading && query.trim().length >= 2,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (loading) CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
                    else Text("Найти")
                }
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(modifier = Modifier.height(190.dp)) {
                    items(profiles, key = { it.id }) { profile ->
                        val selected = selectedProfiles.any { it.id == profile.id }
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    selectedProfiles = if (chatType == "personal") listOf(profile)
                                    else if (selected) selectedProfiles.filterNot { it.id == profile.id }
                                    else selectedProfiles + profile
                                }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = {
                                    selectedProfiles = if (chatType == "personal") listOf(profile)
                                    else if (selected) selectedProfiles.filterNot { it.id == profile.id }
                                    else selectedProfiles + profile
                                }
                            )
                            Column {
                                Text(profile.displayName.ifBlank { "Пользователь" }, fontWeight = FontWeight.SemiBold)
                                profile.username?.let { Text("@$it", style = MaterialTheme.typography.bodySmall, color = Color.Gray) }
                            }
                        }
                    }
                }
                Divider(color = Color(0xFFE9EAF1))
                Text("Вступить в группу по приглашению", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = inviteCode,
                    onValueChange = { inviteCode = it.filter { ch -> ch.isLetterOrDigit() }.take(48) },
                    label = { Text("Код приглашения") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                TextButton(
                    onClick = {
                        joiningByInvite = true
                        scope.launch {
                            val result = gateway.acceptGroupInvite(session, inviteCode)
                            joiningByInvite = false
                            val chatId = result.value
                            if (chatId != null) onJoinGroup(chatId) else message = result.error ?: "Приглашение не принято."
                        }
                    },
                    enabled = !joiningByInvite && inviteCode.length == 48,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(if (joiningByInvite) "Проверяем…" else "Присоединиться по коду")
                }

                Text("Выбрано: ${selectedProfiles.size}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(
                onClick = { onCreate(chatType, chatTitle.takeIf { it.isNotBlank() }, selectedProfiles) },
                enabled = selectedProfiles.isNotEmpty() && (chatType == "personal" || chatTitle.isNotBlank())
            ) { Text(if (chatType == "personal") "Создать чат" else "Создать") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
