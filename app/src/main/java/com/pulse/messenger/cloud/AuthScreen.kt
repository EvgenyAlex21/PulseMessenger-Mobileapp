package com.pulse.messenger.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

@Composable
fun PulseAuthScreen(
    gateway: SupabaseGateway,
    onAuthenticated: (SupabaseSession) -> Unit,
    onDemoMode: () -> Unit
) {
    var isSignUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier.fillMaxSize().padding(22.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Pulse", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("Мессенджер для общения и сообществ", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))

                if (!gateway.isConfigured) {
                    Text(
                        "Supabase пока не настроен. Для сетевого режима добавьте SUPABASE_URL и SUPABASE_PUBLISHABLE_KEY в local.properties в корне проекта.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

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
                if (message.isNotBlank()) {
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        if (!gateway.isConfigured) {
                            message = "Сначала настройте подключение к Supabase."
                        } else if (!email.contains('@') || password.length < 6 || (isSignUp && displayName.isBlank())) {
                            message = "Введите корректную почту, пароль не короче 6 символов и имя для регистрации."
                        } else {
                            loading = true
                            message = ""
                            scope.launch {
                                val result = if (isSignUp) gateway.signUp(email, password, displayName)
                                else gateway.signIn(email, password)
                                loading = false
                                when (result) {
                                    is AuthOutcome.SignedIn -> onAuthenticated(result.session)
                                    is AuthOutcome.NeedsEmailConfirmation -> message = result.message
                                    is AuthOutcome.Failed -> message = result.message
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && gateway.isConfigured
                ) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.width(20.dp), strokeWidth = 2.dp)
                    } else {
                        Text(if (isSignUp) "Создать аккаунт" else "Войти")
                    }
                }
                TextButton(
                    onClick = { isSignUp = !isSignUp; message = "" },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isSignUp) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться")
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = onDemoMode, modifier = Modifier.fillMaxWidth()) {
                    Text("Продолжить в демо-режиме")
                }
            }
        }
    }
}


@Composable
fun CloudNewChatDialog(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    onDismiss: () -> Unit,
    onCreate: (type: String, title: String?, members: List<CloudProfile>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var profiles by remember { mutableStateOf<List<CloudProfile>>(emptyList()) }
    var message by remember { mutableStateOf("Найдите собеседников по имени или username.") }
    var loading by remember { mutableStateOf(false) }
    var chatType by remember { mutableStateOf("personal") }
    var chatTitle by remember { mutableStateOf("") }
    var selectedProfiles by remember { mutableStateOf<List<CloudProfile>>(emptyList()) }
    val scope = rememberCoroutineScope()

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
