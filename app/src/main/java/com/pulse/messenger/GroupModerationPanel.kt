package com.pulse.messenger

import com.pulse.messenger.cloud.*

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.messenger.cloud.GroupJoinRequestUi
import com.pulse.messenger.cloud.GroupInviteUi
import com.pulse.messenger.cloud.GroupMemberPermissionUi
import com.pulse.messenger.cloud.GroupMemberUi
import com.pulse.messenger.cloud.GroupPermissionsUi
import com.pulse.messenger.cloud.GroupReportUi
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.PendingChatMutation
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.data.OutboxRetryPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.launch

private val ModInk = Color(0xFF20243A)
private val ModMuted = Color(0xFF85899D)
private val ModRed = Color(0xFFB3261E)
private val ModGreen = Color(0xFF23865F)

@Composable
fun GroupModerationPanel(
    gateway: SupabaseGateway,
    session: SupabaseSession,
    chatId: String,
    outbox: PendingMessageOutbox? = null,
    baseRevision: Long? = null,
    members: List<GroupMemberUi>,
    isOwner: Boolean,
    canManage: Boolean,
    permissions: GroupPermissionsUi,
    permissionsLoading: Boolean,
    onSavePermissions: (GroupPermissionsUi) -> Unit,
    onRefreshMembers: () -> Unit,
    onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var requests by remember(chatId) { mutableStateOf<List<GroupJoinRequestUi>>(emptyList()) }
    var reports by remember(chatId) { mutableStateOf<List<GroupReportUi>>(emptyList()) }
    var inviteLinks by remember(chatId) { mutableStateOf<List<GroupInviteUi>>(emptyList()) }
    var busy by remember(chatId) { mutableStateOf(false) }
    var inviteCode by remember(chatId) { mutableStateOf<String?>(null) }
    var selectedIds by remember(chatId) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedOverride by remember(chatId) { mutableStateOf<GroupMemberUi?>(null) }
    var overridePermissions by remember(chatId) { mutableStateOf(GroupMemberPermissionUi(true, true, true, false)) }
    var overrideLoading by remember(chatId) { mutableStateOf(false) }
    var showRequests by remember(chatId) { mutableStateOf(true) }
    var showReports by remember(chatId) { mutableStateOf(true) }
    var reportReviewNotes by remember(chatId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var slowSeconds by remember(chatId, permissions.slowModeSeconds) { mutableStateOf(permissions.slowModeSeconds.toFloat()) }
    var maxPerWindow by remember(chatId, permissions.maxMessagesPer10Seconds) { mutableStateOf(permissions.maxMessagesPer10Seconds.toFloat()) }
    var effectiveCanInvite by remember(chatId, session.userId) { mutableStateOf(false) }

    val canCreateInvite = canManage || effectiveCanInvite

    fun refreshInvites() {
        if (!canCreateInvite) return
        scope.launch {
            val result = gateway.listGroupInviteLinks(session, chatId)
            inviteLinks = result.value.orEmpty()
            result.error?.let(onError)
        }
    }

    fun refreshModeration() {
        if (!canManage) return
        scope.launch {
            val joinResult = gateway.listGroupJoinRequests(session, chatId)
            requests = joinResult.value.orEmpty()
            joinResult.error?.let(onError)
            val reportResult = gateway.listGroupReports(session, chatId)
            reports = reportResult.value.orEmpty()
            reportResult.error?.let(onError)
        }
    }

    fun bulk(action: String) {
        val ids = selectedIds.toList()
        if (ids.isEmpty()) return
        scope.launch {
            busy = true
            val result = gateway.bulkModerateGroupMembers(session, chatId, ids, action, 60)
            if (result.value != null) {
                selectedIds = emptySet()
                onRefreshMembers()
                refreshModeration()
            } else result.error?.let(onError)
            busy = false
        }
    }

    fun reviewReport(report: GroupReportUi, status: String) {
        scope.launch {
            val note = reportReviewNotes[report.id].orEmpty().trim()
            val result = gateway.reviewGroupReport(session, chatId, report.id, status, note)
            if (result.value == true) {
                reportReviewNotes = reportReviewNotes - report.id
                refreshModeration()
            } else result.error?.let(onError)
        }
    }

    LaunchedEffect(chatId, session.userId, canManage) {
        if (canManage) {
            effectiveCanInvite = true
        } else {
            val permission = gateway.canCurrentUserInviteToGroup(session, chatId)
            effectiveCanInvite = permission.value == true
            permission.error?.let(onError)
        }
    }
    LaunchedEffect(chatId, canManage, canCreateInvite) {
        refreshModeration()
        refreshInvites()
    }

    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Безопасность и управление", color = ModInk, fontWeight = FontWeight.SemiBold)

            if (isOwner && !permissionsLoading) {
                Text("Глобальные разрешения", color = ModMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                PermissionRow("Участники отправляют медиа", permissions.membersCanSendMedia) { onSavePermissions(permissions.copy(membersCanSendMedia = it)) }
                PermissionRow("Участники создают темы", permissions.membersCanCreateTopics) { onSavePermissions(permissions.copy(membersCanCreateTopics = it)) }
                PermissionRow("Участники приглашают людей", permissions.membersCanInvite) { onSavePermissions(permissions.copy(membersCanInvite = it)) }
                PermissionRow("Заявки на вступление обязательны", permissions.requireJoinApproval) { onSavePermissions(permissions.copy(requireJoinApproval = it)) }
                PermissionRow("Автоматическая антиспам-защита", permissions.antiSpamEnabled) { onSavePermissions(permissions.copy(antiSpamEnabled = it)) }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Медленный режим: ${permissions.slowModeSeconds} сек.", color = ModInk, fontSize = 12.sp)
                    Slider(
                        value = slowSeconds,
                        onValueChange = { slowSeconds = it },
                        valueRange = 0f..60f,
                        steps = 11
                    )
                    Text("0 — отключён. Максимум 60 секунд между сообщениями участника.", color = ModMuted, fontSize = 10.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Лимит сообщений за 10 секунд: ${permissions.maxMessagesPer10Seconds}", color = ModInk, fontSize = 12.sp)
                    Slider(
                        value = maxPerWindow,
                        onValueChange = { maxPerWindow = it },
                        valueRange = 2f..50f,
                        steps = 23
                    )
                }
                Button(
                    onClick = { onSavePermissions(permissions.copy(slowModeSeconds = slowSeconds.toInt(), maxMessagesPer10Seconds = maxPerWindow.toInt().coerceIn(2, 50))) },
                    modifier = Modifier.align(Alignment.End)
                ) { Text("Сохранить лимиты", fontSize = 11.sp) }
                Divider(color = Color(0xFFE9EAF1))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Пригласительная ссылка", color = ModInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("Одноразовые коды с ограничением срока и числа использований.", color = ModMuted, fontSize = 10.sp)
                }
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        val result = gateway.createGroupInviteLink(session, chatId, expiresInHours = 168, maxUses = 20)
                        inviteCode = result.value
                        result.error?.let(onError)
                        refreshInvites()
                        busy = false
                    }
                }, enabled = canCreateInvite && !busy) { Text("Создать") }
            }
            inviteCode?.let { code ->
                Column(Modifier.fillMaxWidth().background(Color(0xFFF2F3FF), RoundedCornerShape(10.dp)).padding(10.dp)) {
                    Text("Код приглашения", color = ModMuted, fontSize = 10.sp)
                    Text(code, color = ModInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Копировать") }
                        TextButton(onClick = { inviteCode = null }) { Text("Скрыть") }
                    }
                }
            }
            if (inviteLinks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Последние приглашения", color = ModMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    inviteLinks.forEach { link ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Использовано ${link.usesCount}/${link.maxUses}", color = ModInk, fontSize = 11.sp)
                                Text("До: ${link.expiresAt}", color = ModMuted, fontSize = 9.sp)
                                if (link.revokedAt != null) Text("Отозвано", color = ModRed, fontSize = 9.sp)
                            }
                            if (canManage && link.revokedAt == null) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val result = gateway.revokeGroupInviteLink(session, chatId, link.id)
                                        if (result.value == true) refreshInvites()
                                        else if (OutboxRetryPolicy.isRetryableNetworkError(result.error) && outbox != null) {
                                            withContext(Dispatchers.IO) {
                                                outbox.enqueueMutation(session.userId, PendingChatMutation(
                                                    operationId = UUID.randomUUID().toString(), kind = "group_invite_revoke", chatId = chatId,
                                                    baseRevision = baseRevision, payloadJson = JSONObject().put("invite_id", link.id).toString()
                                                ))
                                            }
                                            OutboxSyncWorker.enqueue(context)
                                            onError("Отзыв приглашения поставлен в очередь и завершится после восстановления сети.")
                                        } else result.error?.let(onError)
                                    }
                                }) { Text("Отозвать", color = ModRed, fontSize = 10.sp) }
                            }
                        }
                    }
                }
            }

            if (isOwner) {
                Divider(color = Color(0xFFE9EAF1))
                Text("Индивидуальные разрешения", color = ModInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("Исключения конкретного участника имеют приоритет над общими настройками группы.", color = ModMuted, fontSize = 10.sp)
                members.filter { it.role != "owner" && it.userId != session.userId }.forEach { member ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(member.displayName, color = ModInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            selectedOverride = member
                            scope.launch {
                                overrideLoading = true
                                val result = gateway.loadGroupMemberPermissions(session, chatId, member.userId)
                                result.value?.let { overridePermissions = it }
                                result.error?.let(onError)
                                overrideLoading = false
                            }
                        }) { Text("Настроить") }
                    }
                }
            }

            if (canManage) {
                Divider(color = Color(0xFFE9EAF1))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Массовое управление", color = ModInk, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text("${selectedIds.size}/50", color = ModMuted, fontSize = 10.sp)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    items(members.filter { it.userId != session.userId && it.role != "owner" }, key = { it.userId }) { member ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selectedIds = if (member.userId in selectedIds) selectedIds - member.userId
                            else if (selectedIds.size < 50) selectedIds + member.userId else selectedIds
                        }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = member.userId in selectedIds, onCheckedChange = { checked ->
                                selectedIds = if (checked && selectedIds.size < 50) selectedIds + member.userId else selectedIds - member.userId
                            })
                            Column(Modifier.weight(1f)) {
                                Text(member.displayName, color = ModInk, fontSize = 12.sp)
                                Text(if (member.role == "admin") "Администратор" else "Участник", color = ModMuted, fontSize = 10.sp)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { selectedIds = members.filter { it.userId != session.userId && it.role == "member" }.map { it.userId }.take(50).toSet() }) { Text("Все участники", fontSize = 10.sp) }
                    TextButton(onClick = { selectedIds = emptySet() }) { Text("Снять выбор", fontSize = 10.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = selectedIds.isNotEmpty() && !busy, onClick = { bulk("restrict") }) { Text("Ограничить", fontSize = 10.sp) }
                    TextButton(enabled = selectedIds.isNotEmpty() && !busy, onClick = { bulk("unrestrict") }) { Text("Разрешить", fontSize = 10.sp) }
                    TextButton(enabled = selectedIds.isNotEmpty() && !busy, onClick = { bulk("remove") }) { Text("Удалить", color = ModRed, fontSize = 10.sp) }
                    if (isOwner) {
                        TextButton(enabled = selectedIds.isNotEmpty() && !busy, onClick = { bulk("promote_admin") }) { Text("Назначить админом", fontSize = 10.sp) }
                        TextButton(enabled = selectedIds.isNotEmpty() && !busy, onClick = { bulk("demote_admin") }) { Text("Снять админа", fontSize = 10.sp) }
                    }
                }

                Divider(color = Color(0xFFE9EAF1))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Заявки на вступление (${requests.size})", color = ModInk, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showRequests = !showRequests; if (showRequests) refreshModeration() }) { Text(if (showRequests) "Скрыть" else "Показать") }
                }
                if (showRequests) {
                    if (requests.isEmpty()) Text("Новых заявок нет.", color = ModMuted, fontSize = 11.sp)
                    requests.forEach { request ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(request.displayName, color = ModInk, fontSize = 12.sp)
                                request.username?.let { Text("@$it", color = ModMuted, fontSize = 10.sp) }
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = gateway.reviewGroupJoinRequest(session, chatId, request.id, true)
                                    if (result.value == true) { refreshModeration(); onRefreshMembers() } else result.error?.let(onError)
                                }
                            }) { Text("Принять", color = ModGreen, fontSize = 10.sp) }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = gateway.reviewGroupJoinRequest(session, chatId, request.id, false)
                                    if (result.value == true) refreshModeration() else result.error?.let(onError)
                                }
                            }) { Text("Отклонить", color = ModRed, fontSize = 10.sp) }
                        }
                    }
                }

                Divider(color = Color(0xFFE9EAF1))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Жалобы (${reports.size})", color = ModInk, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showReports = !showReports; if (showReports) refreshModeration() }) { Text(if (showReports) "Скрыть" else "Показать") }
                }
                if (showReports) {
                    if (reports.isEmpty()) Text("Новых жалоб нет.", color = ModMuted, fontSize = 11.sp)
                    reports.forEach { report ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("${report.reason} · ${report.status}", color = ModInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(if (report.messageId != null) "На сообщение" else "На участника: ${report.reportedUserName ?: "неизвестно"}", color = ModMuted, fontSize = 10.sp)
                            Text("От: ${report.reporterName}", color = ModMuted, fontSize = 10.sp)
                            if (report.details.isNotBlank()) Text(report.details, color = ModMuted, fontSize = 10.sp)
                            if (report.reviewNote.isNotBlank()) Text("Комментарий модератора: ${report.reviewNote}", color = ModMuted, fontSize = 10.sp)
                            if (report.status == "open" || report.status == "reviewing") {
                                OutlinedTextField(
                                    value = reportReviewNotes[report.id].orEmpty(),
                                    onValueChange = { value -> reportReviewNotes = reportReviewNotes + (report.id to value.take(1000)) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Комментарий к решению") },
                                    placeholder = { Text("Причина решения, контекст или дальнейшие действия") },
                                    minLines = 1,
                                    maxLines = 3
                                )
                                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = { reviewReport(report, "dismissed") }) { Text("Отклонить", color = ModMuted, fontSize = 10.sp) }
                                    TextButton(onClick = { reviewReport(report, "resolved") }) { Text("Решено", color = ModGreen, fontSize = 10.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedOverride?.let { member ->
        AlertDialog(
            onDismissRequest = { selectedOverride = null },
            title = { Text("Права: ${member.displayName}") },
            text = {
                if (overrideLoading) androidx.compose.material3.CircularProgressIndicator()
                else Column {
                    PermissionRow("Отправлять сообщения", overridePermissions.canSendMessages) { overridePermissions = overridePermissions.copy(canSendMessages = it) }
                    PermissionRow("Отправлять медиа", overridePermissions.canSendMedia) { overridePermissions = overridePermissions.copy(canSendMedia = it) }
                    PermissionRow("Создавать темы", overridePermissions.canCreateTopics) { overridePermissions = overridePermissions.copy(canCreateTopics = it) }
                    PermissionRow("Приглашать участников", overridePermissions.canInvite) { overridePermissions = overridePermissions.copy(canInvite = it) }
                }
            },
            confirmButton = {
                TextButton(enabled = !overrideLoading, onClick = {
                    scope.launch {
                        val result = gateway.setGroupMemberPermissions(session, chatId, member.userId, overridePermissions)
                        if (result.value == true) selectedOverride = null else result.error?.let(onError)
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { selectedOverride = null }) { Text("Отмена") } }
        )
    }

}

@Composable
private fun PermissionRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChecked(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = ModInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

