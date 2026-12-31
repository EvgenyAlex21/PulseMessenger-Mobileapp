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
internal fun HistoryImportPanel(gateway: SupabaseGateway, session: SupabaseSession, onNotice: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var parsed by remember { mutableStateOf<com.pulse.messenger.data.ParsedHistoryImport?>(null) }
    var mediaFiles by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<HistoryImportResultUi?>(null) }
    var whatsappDateOrder by remember { mutableStateOf(com.pulse.messenger.data.WhatsAppDateOrder.LOCALE) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            loading = true; error = null; parsed = null; mediaFiles = emptyMap(); result = null
            val local = File(context.cacheDir, "pulse-history-${UUID.randomUUID()}.bin")
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input -> local.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while (true) { val n = input.read(buffer); if (n < 0) break; total += n; require(total <= 350L*1024*1024) { "Файл импорта больше 350 МБ." }; output.write(buffer,0,n) }
                    } } ?: error("Не удалось открыть выбранный файл.")
                }
                selectedFile = local
                if (isZipFile(local)) {
                    val extracted = withContext(Dispatchers.IO) { parseZipImport(local, context.cacheDir, whatsappDateOrder) }
                    parsed = extracted.first; mediaFiles = extracted.second
                } else {
                    val raw = withContext(Dispatchers.IO) { local.readText(Charsets.UTF_8) }
                    parsed = if (raw.trimStart().startsWith("{")) HistoryImportParser.parseJson(raw) else HistoryImportParser.parseWhatsAppText(raw, whatsappDateOrder)
                }
            } catch (e: Exception) { error = e.message ?: "Не удалось прочитать экспорт." }
            finally { loading = false }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Импорт истории переписки", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        Text("Поддерживаются совместимые JSON/ZIP-архивы переписок и текстовые экспорты. Импорт создаёт отдельные архивные чаты только для чтения: сообщения не отправляются заново, а участники не связываются с аккаунтами Pulse.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Формат дат текстового экспорта", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.LOCALE, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.LOCALE }, label = { Text("Системная локаль") })
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.DAY_MONTH, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.DAY_MONTH }, label = { Text("День / месяц") })
            FilterChip(selected = whatsappDateOrder == com.pulse.messenger.data.WhatsAppDateOrder.MONTH_DAY, onClick = { whatsappDateOrder = com.pulse.messenger.data.WhatsAppDateOrder.MONTH_DAY }, label = { Text("Месяц / день") })
        }
        Button(onClick = { picker.launch(arrayOf("application/zip","application/json","text/plain","application/octet-stream")) }, enabled = !loading) { Text(if (loading) "Читаем архив…" else "Выбрать экспорт") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        parsed?.let { archive ->
            BusinessCard("Предпросмотр импорта") {
                Text("Источник: ${when (archive.source) {
                    "telegram" -> "Архив сообщений"
                    "whatsapp" -> "Текстовый экспорт"
                    "vk" -> "Архив публикаций и переписки"
                    else -> "Импортированный архив"
                }}")
                Text("Чатов: ${archive.conversations.size} · сообщений: ${archive.messageCount} · вложений в манифесте: ${archive.mediaCount}")
                archive.warnings.forEach { warning -> Text("Проверьте: $warning", color = MaterialTheme.colorScheme.tertiary, fontSize = 10.sp) }
                archive.conversations.forEach { conversation ->
                    Text(conversation.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text("${conversation.messages.size} сообщений · ${conversation.memberNames.size} имён участников", fontSize = 10.sp)
                    conversation.messages.take(3).forEach { Text("${it.sender}: ${it.text.take(120)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Button(onClick = {
                    scope.launch {
                        loading = true; error = null
                        val jobId = UUID.randomUUID().toString()
                        try {
                            val stagedRows = JSONArray()
                            var uploadIndex = 0
                            val mediaBySourceId = mutableMapOf<String, HistoryStagedMediaUi>()
                            for (conversation in archive.conversations) for (message in conversation.messages) {
                                val mediaPath = message.mediaPath ?: continue
                                val file = findImportedMedia(mediaFiles, mediaPath) ?: continue
                                val sourceKey = "${conversation.sourceId}::${message.sourceId}"
                                val uploaded = gateway.uploadHistoryImportMedia(session, jobId, uploadIndex++, file,
                                    message.mediaName ?: file.name, message.mediaMime ?: "application/octet-stream", sourceKey)
                                if (uploaded.value != null) {
                                    val m = uploaded.value
                                    mediaBySourceId[sourceKey] = m
                                    stagedRows.put(JSONObject().put("staging_path",m.stagingPath).put("message_source_id",m.messageSourceId)
                                        .put("file_name",m.fileName).put("mime_type",m.mimeType).put("size_bytes",m.sizeBytes))
                                } else throw IllegalStateException(uploaded.error ?: "Ошибка загрузки вложения")
                            }
                            val chatRows = JSONArray()
                            archive.conversations.forEach { conversation ->
                                val messageRows = JSONArray()
                                conversation.messages.forEach { message ->
                                    val reactionArray = JSONArray().apply { message.reactions.forEach { (emoji,count) -> put(JSONObject().put("emoji",emoji).put("count",count)) } }
                                    val sourceKey = "${conversation.sourceId}::${message.sourceId}"
                                    messageRows.put(JSONObject().put("source_id",message.sourceId).put("sender_name",message.sender)
                                        .put("body",message.text).put("message_type",message.type).put("created_at",message.createdAt)
                                        .put("reply_to_source_id",message.replyToSourceId ?: JSONObject.NULL).put("reactions",reactionArray)
                                        .put("has_media",message.mediaPath != null).put("source_key",sourceKey))
                                }
                                chatRows.put(JSONObject().put("source_chat_id",conversation.sourceId).put("title",conversation.title)
                                    .put("members",JSONArray(conversation.memberNames)).put("messages",messageRows))
                            }
                            val imported = gateway.submitHistoryImport(session,jobId,archive.source,chatRows,stagedRows)
                            result = imported.value
                            if (imported.value != null) onNotice("Импорт завершён: ${imported.value.chats} чатов и ${imported.value.messages} сообщений. Они доступны в архивных чатах.")
                            else throw IllegalStateException(imported.error ?: "Импорт не завершён")
                        } catch (e: Exception) { error = e.message ?: "Ошибка импорта"; onNotice(error!!) }
                        finally { loading = false }
                    }
                }, enabled = !loading && archive.messageCount in 1..20000) { Text(if (loading) "Импортируем…" else "Импортировать архив") }
            }
        }
        result?.let { Text("Готово: ${it.chats} чатов, ${it.messages} сообщений, ${it.attachments} вложений; недостающие файлы: ${it.missingMedia}.", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
        Text("Важно: E2E-чаты не импортируются как активные MLS-группы. Импорт создаёт исторические копии без подтверждения авторства участников. Существующие исходные архивы на устройстве не изменяются.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun isZipFile(file: File): Boolean = runCatching { file.inputStream().use { input -> val header = ByteArray(4); input.read(header) == 4 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte() } }.getOrDefault(false)

private suspend fun parseZipImport(zipFile: File, tempDir: File, whatsappDateOrder: com.pulse.messenger.data.WhatsAppDateOrder): Pair<com.pulse.messenger.data.ParsedHistoryImport, Map<String, File>> = withContext(Dispatchers.IO) {
    ZipFile(zipFile).use { zip ->
        val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
        require(entries.size <= 10000) { "В ZIP слишком много файлов." }
        val resultEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("result.json", true) }
        val messageEntries = entries.filter { it.name.substringAfterLast('/').equals("messages.json", true) }
        require(messageEntries.size <= 100) { "В архиве более 100 файлов messages.json. Разбейте экспорт на несколько частей." }
        val txtEntry = entries.firstOrNull { it.name.endsWith(".txt", true) && it.name.length < 240 }
        val profileEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("profiles.json", true) }
        val groupsEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("groups.json", true) }
        fun readJson(entry: java.util.zip.ZipEntry, maxBytes: Long = 24L * 1024 * 1024): String {
            require(entry.size in 1..maxBytes) { "JSON экспорта пустой или слишком большой." }
            return zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        val profileRaw = profileEntry?.let { readJson(it, 16L * 1024 * 1024) }
        val groupsRaw = groupsEntry?.let { readJson(it, 8L * 1024 * 1024) }
        val parsed = when {
            resultEntry != null -> HistoryImportParser.parseJson(readJson(resultEntry), profileRaw, groupsRaw)
            messageEntries.isNotEmpty() -> {
                var aggregateSource = "vk"
                var aggregateMessages = 0
                val aggregate = mutableListOf<com.pulse.messenger.data.ImportedHistoryConversation>()
                var totalJsonBytes = 0L
                messageEntries.forEachIndexed { index, entry ->
                    totalJsonBytes += entry.size.coerceAtLeast(0)
                    require(totalJsonBytes <= 100L * 1024 * 1024) { "Суммарный размер JSON сообщений превышает 100 МБ." }
                    val parsedPart = HistoryImportParser.parseJson(readJson(entry), profileRaw, groupsRaw)
                    aggregateSource = if (messageEntries.size > 1 || profileRaw != null || groupsRaw != null || parsedPart.source == "vk") "vk" else parsedPart.source
                    val parent = entry.name.substringBeforeLast('/', "")
                    parsedPart.conversations.forEach { conversation ->
                        val scopedMessages = conversation.messages.map { message ->
                            val path = message.mediaPath
                            val scopedPath = if (!path.isNullOrBlank() && parent.isNotBlank() && !path.startsWith("/") && !path.startsWith(parent + "/")) "$parent/$path" else path
                            message.copy(mediaPath = scopedPath)
                        }
                        aggregateMessages += scopedMessages.size
                        require(aggregateMessages <= 20000) { "В архиве более 20 000 сообщений." }
                        val sourceEntryKey = UUID.nameUUIDFromBytes(entry.name.toByteArray(Charsets.UTF_8)).toString()
                        aggregate += conversation.copy(
                            sourceId = "vk-$sourceEntryKey::${conversation.sourceId}".take(200),
                            title = if (conversation.title == "Импортированная переписка" || conversation.title.startsWith("JSON")) parent.substringAfterLast('/').take(100).ifBlank { conversation.title } else conversation.title,
                            messages = scopedMessages
                        )
                    }
                }
                require(aggregate.isNotEmpty()) { "В ZIP не найдены сообщения." }
                com.pulse.messenger.data.ParsedHistoryImport(aggregateSource, aggregate)
            }
            txtEntry != null -> HistoryImportParser.parseWhatsAppText(readJson(txtEntry), whatsappDateOrder)
            else -> error("В ZIP не найден поддерживаемый файл с сообщениями.")
        }
        val requested = parsed.conversations.flatMap { it.messages }.mapNotNull { it.mediaPath }.toSet()
        val extracted = linkedMapOf<String, File>()
        var total = 0L
        requested.forEach { ref ->
            val normalized = ref.replace('\\','/').removePrefix("./").trimStart('/')
            val exact = entries.firstOrNull { it.name == normalized }
            val suffixMatches = if (exact == null) entries.filter { it.name.endsWith("/$normalized") } else emptyList()
            val basenameMatches = if (exact == null && suffixMatches.isEmpty()) entries.filter { it.name.substringAfterLast('/') == normalized.substringAfterLast('/') } else emptyList()
            val entry = exact ?: suffixMatches.singleOrNull() ?: basenameMatches.singleOrNull()
            if (entry != null && entry.size in 1..(32L*1024*1024)) {
                total += entry.size
                require(total <= 200L*1024*1024) { "Медиафайлы импорта превышают 200 МБ." }
                val out = File.createTempFile("pulse-import-", ".bin", tempDir)
                zip.getInputStream(entry).use { input -> out.outputStream().use { output ->
                    val buffer = ByteArray(64*1024); var copied=0L
                    while(true){ val n=input.read(buffer); if(n<0)break; copied+=n; require(copied<=entry.size&&copied<=32L*1024*1024); output.write(buffer,0,n) }
                    require(copied==entry.size)
                } }
                extracted[ref] = out
            }
        }
        parsed to extracted
    }
}

internal fun findImportedMedia(files: Map<String,File>, path:String):File? = files[path]
