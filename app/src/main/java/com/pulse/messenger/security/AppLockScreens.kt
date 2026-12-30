package com.pulse.messenger.security

import android.app.Activity
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.hardware.biometrics.BiometricPrompt

@Composable
fun AppLockOverlay(userId: String, onUnlocked: () -> Unit, onRecoverySignOut: (() -> Unit)? = null) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val cfg = remember(userId) { AppLockStore.config(context, userId) }
    val recoveryRequired = remember(userId) { AppLockStore.isRecoveryRequired(context) }
    Box(Modifier.fillMaxSize().background(Color(0xFF101426)), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(52.dp))
            Text("Pulse заблокирован", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 23.sp)
            Text(if (recoveryRequired) "Защищённые настройки не удалось расшифровать. Для безопасности требуется выйти из аккаунта и повторно настроить блокировку." else "Введите PIN-код для доступа к перепискам.", color = Color(0xFFB8BED3))
            if (!recoveryRequired) OutlinedTextField(value = pin, onValueChange = { pin = it.filter(Char::isDigit).take(12); error = null },
                label = { Text("PIN-код") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = Color(0xFFFF9B9B), fontSize = 12.sp) }
            if (!recoveryRequired) Button(onClick = {
                if (AppLockStore.verifyPin(context, userId, pin)) onUnlocked()
                else { pin = ""; error = "Неверный PIN или временная блокировка после нескольких попыток." }
            }, modifier = Modifier.fillMaxWidth()) { Text("Разблокировать") }
            if (recoveryRequired && onRecoverySignOut != null) OutlinedButton(onClick = onRecoverySignOut, modifier = Modifier.fillMaxWidth()) { Text("Выйти и восстановить защиту") }
            if (!recoveryRequired && cfg?.biometricEnabled == true && Build.VERSION.SDK_INT >= 30 && context is Activity) {
                OutlinedButton(onClick = { authenticateBiometric(context, onUnlocked) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Биометрия / блокировка устройства")
                }
            }
        }
    }
}

private fun authenticateBiometric(activity: Activity, onSuccess: () -> Unit) {
    if (Build.VERSION.SDK_INT < 30) return
    runCatching {
        val prompt = BiometricPrompt.Builder(activity).setTitle("Разблокировать Pulse")
            .setSubtitle("Подтвердите личность для доступа к чатам")
            .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
        })
    }
}

@Composable
fun AppLockSettingsDialog(userId: String, onDismiss: () -> Unit, onSaved: (Boolean) -> Unit) {
    val context = LocalContext.current
    val existing = remember(userId) { AppLockStore.config(context, userId) }
    var enabled by remember { mutableStateOf(existing != null) }
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var biometric by remember { mutableStateOf(existing?.biometricEnabled == true) }
    var error by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(20.dp), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Блокировка приложения", style = MaterialTheme.typography.titleLarge)
                Text("PIN хранится в зашифрованном виде. После пяти неверных попыток включается растущая задержка. Биометрия использует системную проверку Android.", style = MaterialTheme.typography.bodySmall)
                if (existing != null) {
                    OutlinedTextField(currentPin, { currentPin = it.filter(Char::isDigit).take(12) }, label = { Text("Текущий PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(enabled, { enabled = it }); Text("Блокировать Pulse при сворачивании") }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(enabled, { enabled = it }); Text("Включить блокировку приложения") }
                }
                if (enabled) {
                    OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(12) }, label = { Text(if (existing == null) "Новый PIN (6–12 цифр)" else "Новый PIN (оставьте пустым без изменений)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(confirmPin, { confirmPin = it.filter(Char::isDigit).take(12) }, label = { Text("Повторите новый PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(biometric, { biometric = it }); Text("Разрешить системную биометрию / PIN устройства (Android 11+)") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Отмена") }
                    Button(onClick = {
                        if (existing != null && !AppLockStore.verifyPin(context, userId, currentPin)) { error = "Текущий PIN неверен."; return@Button }
                        if (!enabled) {
                            val ok = if (existing == null) true else AppLockStore.disable(context, userId, currentPin)
                            if (ok) { onSaved(false); onDismiss() } else error = "Не удалось отключить блокировку."
                        } else if (newPin.isNotBlank()) {
                            if (!newPin.matches(Regex("[0-9]{6,12}")) || newPin != confirmPin) error = "PIN должен содержать 6–12 цифр; значения должны совпадать."
                            else if (AppLockStore.configure(context, userId, newPin, biometric)) { onSaved(true); onDismiss() } else error = "Не удалось сохранить PIN в Android Keystore."
                        } else if (existing != null) {
                            if (AppLockStore.configure(context, userId, currentPin, biometric)) { onSaved(true); onDismiss() }
                            else error = "Не удалось обновить настройки блокировки в Android Keystore."
                        }
                        else error = "Укажите PIN-код."
                    }) { Text("Сохранить") }
                }
            }
        }
    }
}

@Composable
fun HiddenChatVaultOverlay(userId: String, chatId: String, chatTitle: String, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    var status by remember(userId, chatId) { mutableStateOf(HiddenChatVaultStore.status(context, userId, chatId)) }
    var pin by remember(userId, chatId) { mutableStateOf("") }
    var appPin by remember(userId, chatId) { mutableStateOf("") }
    var confirm by remember(userId, chatId) { mutableStateOf("") }
    var biometric by remember(userId, chatId) { mutableStateOf(status.biometricAllowed) }
    var error by remember { mutableStateOf<String?>(null) }
    val needsMigration = !status.configured || status.corrupt
    Box(Modifier.fillMaxSize().background(Color(0xFF101426)), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Lock, null, tint = Color.White, modifier = Modifier.size(48.dp))
            Text("Скрытый чат", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(chatTitle, color = Color(0xFFB8BED3), maxLines = 1)
            if (needsMigration) {
                Text(if (status.corrupt) "Защищённая запись этого чата повреждена. Для безопасного восстановления подтвердите PIN Pulse и создайте новый PIN беседы." else "Для этого чата ещё не создан отдельный PIN. Подтвердите PIN Pulse и задайте собственный PIN беседы.", color = Color(0xFFB8BED3), fontSize = 12.sp)
                OutlinedTextField(appPin, { appPin = it.filter(Char::isDigit).take(12) }, label = { Text("PIN приложения") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, label = { Text("Новый PIN этого чата") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(confirm, { confirm = it.filter(Char::isDigit).take(12) }, label = { Text("Повторите PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                if (Build.VERSION.SDK_INT >= 30) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = biometric, onCheckedChange = { biometric = it })
                    Text("Разрешить системную биометрию / PIN устройства")
                }
            } else {
                Text("Введите отдельный PIN этой беседы.", color = Color(0xFFB8BED3), fontSize = 12.sp)
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12); error = null }, label = { Text("PIN чата") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                if (status.lockedUntilEpochMs > System.currentTimeMillis()) {
                    Text("Временная блокировка после неверных попыток.", color = Color(0xFFFFB4AB), fontSize = 11.sp)
                }
            }
            error?.let { Text(it, color = Color(0xFFFF9B9B), fontSize = 12.sp) }
            Button(onClick = {
                if (needsMigration) {
                    val globalValid = AppLockStore.verifyPin(context, userId, appPin)
                    if (!globalValid) error = "PIN приложения неверен."
                    else if (!pin.matches(Regex("[0-9]{6,12}")) || pin != confirm) error = "PIN чата должен содержать 6–12 цифр; значения должны совпадать."
                    else if (status.corrupt && !HiddenChatVaultStore.remove(context, userId, chatId)) error = "Не удалось безопасно удалить повреждённую запись."
                    else if (HiddenChatVaultStore.configure(context, userId, chatId, pin, biometric)) onUnlocked()
                    else { status = HiddenChatVaultStore.status(context, userId, chatId); error = "Не удалось создать локальный ключ хранилища." }
                } else if (HiddenChatVaultStore.verify(context, userId, chatId, pin)) onUnlocked()
                else { status = HiddenChatVaultStore.status(context, userId, chatId); pin = ""; error = if (status.lockedUntilEpochMs > System.currentTimeMillis()) "Слишком много попыток. Попробуйте позже." else "Неверный PIN." }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (needsMigration) "Создать защищённое хранилище" else "Открыть чат") }
            if (!needsMigration && status.biometricAllowed && Build.VERSION.SDK_INT >= 30 && context is Activity) {
                OutlinedButton(onClick = { authenticateHiddenChatBiometric(context, chatTitle, onUnlocked) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text("Открыть с биометрией / PIN устройства")
                }
            }
        }
    }
}

@Composable
fun HiddenChatVaultActionDialog(userId: String, chatId: String, hiding: Boolean, onDismiss: () -> Unit, onConfirmed: () -> Unit) {
    val context = LocalContext.current
    var pin by remember(userId, chatId, hiding) { mutableStateOf("") }
    var confirm by remember(userId, chatId, hiding) { mutableStateOf("") }
    var biometric by remember(userId, chatId, hiding) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hiding) "Создать PIN скрытого чата" else "Показать скрытый чат") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hiding) "У каждой скрытой беседы свой PIN. Он отличается от PIN блокировки Pulse." else "Введите индивидуальный PIN этой беседы.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12); error = null }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(if (hiding) "Новый PIN (6–12 цифр)" else "PIN чата") }, modifier = Modifier.fillMaxWidth())
                if (hiding) OutlinedTextField(confirm, { confirm = it.filter(Char::isDigit).take(12) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text("Повторите PIN") }, modifier = Modifier.fillMaxWidth())
                if (hiding && Build.VERSION.SDK_INT >= 30) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = biometric, onCheckedChange = { biometric = it })
                    Text("Разрешить биометрию / PIN устройства для этого чата")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
            }
        },
        confirmButton = { TextButton(onClick = {
            val ok = if (hiding) {
                if (!pin.matches(Regex("[0-9]{6,12}")) || pin != confirm) false
                else HiddenChatVaultStore.configure(context, userId, chatId, pin, biometric)
            } else HiddenChatVaultStore.verify(context, userId, chatId, pin) && HiddenChatVaultStore.remove(context, userId, chatId)
            if (ok) onConfirmed() else error = if (hiding) "PIN должен содержать 6–12 одинаково введённых цифр." else "Неверный PIN или временная блокировка."
        }) { Text(if (hiding) "Создать и скрыть" else "Показать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}


private fun authenticateHiddenChatBiometric(activity: Activity, chatTitle: String, onSuccess: () -> Unit) {
    if (Build.VERSION.SDK_INT < 30) return
    runCatching {
        val prompt = BiometricPrompt.Builder(activity).setTitle("Открыть скрытый чат")
            .setSubtitle(chatTitle.take(80))
            .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onSuccess() }
        })
    }
}
