package com.pulse.messenger.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.text.ParsePosition
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Normalized source archive. Imported sender IDs are labels only, never Pulse auth IDs. */
data class ImportedHistoryMessage(
    val sourceId: String,
    val sender: String,
    val text: String,
    val type: String,
    val createdAt: String,
    val replyToSourceId: String? = null,
    val reactions: List<Pair<String, Int>> = emptyList(),
    val mediaPath: String? = null,
    val mediaName: String? = null,
    val mediaMime: String? = null
)

data class ImportedHistoryConversation(
    val sourceId: String,
    val title: String,
    val messages: List<ImportedHistoryMessage>,
    val memberNames: List<String> = emptyList()
)

data class ParsedHistoryImport(
    val source: String,
    val conversations: List<ImportedHistoryConversation>,
    val warnings: List<String> = emptyList()
) {
    val messageCount: Int get() = conversations.sumOf { it.messages.size }
    val mediaCount: Int get() = conversations.sumOf { c -> c.messages.count { !it.mediaPath.isNullOrBlank() } }
}

enum class WhatsAppDateOrder { LOCALE, DAY_MONTH, MONTH_DAY }

object HistoryImportParser {
    private val telegramDateFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd"
    )

    fun parseJson(raw: String, vkProfilesRaw: String? = null, vkGroupsRaw: String? = null): ParsedHistoryImport {
        require(raw.isNotBlank() && raw.length <= 24 * 1024 * 1024) { "JSON экспорта пустой или превышает 24 МБ." }
        val root = JSONObject(raw)
        // VK Desktop may keep sender names in adjacent profiles/groups JSON files.
        vkProfilesRaw?.takeIf { it.isNotBlank() }?.let { runCatching { root.put("_import_profiles", JSONObject(it).optJSONArray("profiles") ?: JSONArray()) } }
        vkGroupsRaw?.takeIf { it.isNotBlank() }?.let { runCatching { root.put("_import_groups", JSONObject(it).optJSONArray("groups") ?: JSONArray()) } }
        val chatsRoot = root.optJSONObject("chats")
        val telegramList = chatsRoot?.optJSONArray("list")
        if (telegramList != null) return parseTelegram(telegramList)
        val messages = root.optJSONArray("messages") ?: root.optJSONArray("items")
            ?: root.optJSONObject("response")?.optJSONArray("items")
        if (messages != null) return parseGenericJson(root, messages)
        error("Неизвестный JSON-формат. Поддерживаются экспорты Telegram Desktop, VK JSON и совместимые массивы messages/items.")
    }

    private fun parseTelegram(list: JSONArray): ParsedHistoryImport {
        val conversations = mutableListOf<ImportedHistoryConversation>()
        for (i in 0 until list.length()) {
            val chat = list.optJSONObject(i) ?: continue
            val rawMessages = chat.optJSONArray("messages") ?: JSONArray()
            val parsed = mutableListOf<ImportedHistoryMessage>()
            val members = linkedSetOf<String>()
            for (j in 0 until rawMessages.length()) {
                val row = rawMessages.optJSONObject(j) ?: continue
                if (row.optString("type") == "service") continue
                val fromObject = row.optJSONObject("from")
                val sender = (fromObject?.optString("name").orEmpty().ifBlank { row.optString("from") }
                    .ifBlank { row.optString("actor") }.ifBlank { "Участник" }).take(80)
                members += sender
                val text = flattenTelegramText(row.opt("text"))
                val mediaPath = listOf("photo", "file", "media", "thumbnail").firstNotNullOfOrNull { key ->
                    mediaReference(row.opt(key))
                }
                val mime = inferMime(mediaPath, row.optString("mime_type"))
                val messageType = when {
                    mime.startsWith("image/") -> "image"
                    mime.startsWith("video/") -> "video"
                    mime.startsWith("audio/") -> "audio"
                    mediaPath != null -> "file"
                    else -> "text"
                }
                val reactions = parseTelegramReactions(row.optJSONArray("reactions"))
                val date = row.optString("date_iso").ifBlank { row.optString("date") }
                parsed += ImportedHistoryMessage(
                    sourceId = row.optString("id").ifBlank { "telegram-$i-$j" },
                    sender = sender,
                    text = text,
                    type = messageType,
                    createdAt = parseDate(date, row.optString("date_unixtime")),
                    replyToSourceId = row.opt("reply_to_message_id")?.toString()?.takeIf { it != "null" },
                    reactions = reactions,
                    mediaPath = mediaPath,
                    mediaName = mediaPath?.substringAfterLast('/')?.take(160),
                    mediaMime = mime
                )
            }
            if (parsed.isNotEmpty()) {
                conversations += ImportedHistoryConversation(
                    sourceId = chat.optString("id").ifBlank { "telegram-chat-$i" },
                    title = chat.optString("name").ifBlank { "Telegram ${i + 1}" }.take(100),
                    messages = parsed.sortedBy { it.createdAt }, memberNames = members.toList()
                )
            }
        }
        require(conversations.isNotEmpty()) { "В Telegram-экспорте не найдены сообщения." }
        return ParsedHistoryImport("telegram", conversations)
    }

    private fun parseGenericJson(root: JSONObject, messages: JSONArray): ParsedHistoryImport {
        val title = root.optString("title").ifBlank { root.optString("name").ifBlank { "Импортированная переписка" } }.take(100)
        val parsed = mutableListOf<ImportedHistoryMessage>()
        val members = linkedSetOf<String>()
        val displayNames = linkedMapOf<String, String>()
        val profiles = root.optJSONArray("_import_profiles") ?: root.optJSONArray("profiles")
        for (i in 0 until (profiles?.length() ?: 0)) {
            val profile = profiles?.optJSONObject(i) ?: continue
            val id = profile.opt("id")?.toString()?.takeIf { it != "null" }
                ?: profile.opt("user_id")?.toString()?.takeIf { it != "null" }
            val name = listOf(profile.optString("first_name"), profile.optString("last_name"))
                .filter { it.isNotBlank() }.joinToString(" ").ifBlank { profile.optString("name") }
            if (!id.isNullOrBlank() && name.isNotBlank()) displayNames[id] = name.take(80)
        }
        val groups = root.optJSONArray("_import_groups") ?: root.optJSONArray("groups")
        for (i in 0 until (groups?.length() ?: 0)) {
            val group = groups?.optJSONObject(i) ?: continue
            val id = group.opt("id")?.toString()?.takeIf { it != "null" }
            val name = group.optString("name").ifBlank { group.optString("screen_name") }
            if (!id.isNullOrBlank() && name.isNotBlank()) {
                displayNames[id] = name.take(80)
                displayNames[id.removePrefix("-")] = name.take(80)
            }
        }
        for (i in 0 until messages.length()) {
            val row = messages.optJSONObject(i) ?: continue
            val rawSender = row.opt("from_id")?.toString()?.takeIf { it != "null" }.orEmpty()
            val sender = row.optString("sender_name").ifBlank {
                row.optJSONObject("from")?.optString("name").orEmpty().ifBlank {
                    row.optString("from").takeUnless { it.startsWith("{") }.orEmpty()
                }
            }.ifBlank { displayNames[rawSender] ?: displayNames[rawSender.removePrefix("-")] ?: rawSender }
                .ifBlank { "Участник" }.take(80)
            members += sender
            val text = row.optString("text").ifBlank { row.optString("body").ifBlank { row.optString("message") } }
            val media = row.optString("media_path").ifBlank {
                row.optString("attachment").ifBlank { row.optString("file").ifBlank { extractMediaReference(row.optJSONArray("attachments")) } }
            }.takeIf { it.isNotBlank() && it != "null" }
            val attachmentType = row.optString("attachment_type").ifBlank {
                row.optJSONArray("attachments")?.optJSONObject(0)?.optString("type").orEmpty()
            }.lowercase(Locale.ROOT)
            val mime = inferMime(media, row.optString("mime_type"))
            val type = when {
                row.optString("type").lowercase(Locale.ROOT) in setOf("image", "video", "audio", "voice", "file") -> row.optString("type").lowercase(Locale.ROOT)
                attachmentType in setOf("photo", "image") -> "image"
                attachmentType in setOf("video") -> "video"
                attachmentType in setOf("audio", "audio_message", "voice") -> if (attachmentType == "voice") "voice" else "audio"
                attachmentType in setOf("doc", "document", "file") -> "file"
                mime.startsWith("image/") -> "image"
                mime.startsWith("video/") -> "video"
                mime.startsWith("audio/") -> "audio"
                media != null -> "file"
                else -> "text"
            }
            val dateRaw = row.opt("created_at")?.toString()?.takeIf { it != "null" }
                ?: row.opt("date")?.toString()?.takeIf { it != "null" }.orEmpty()
            val unix = row.opt("date_unixtime").toString().takeUnless { it == "null" }.orEmpty()
            val replyObject = row.optJSONObject("reply_message") ?: row.optJSONObject("reply_to_message")
            val replyTo = row.opt("reply_to")?.toString()?.takeIf { it != "null" }
                ?: replyObject?.opt("id")?.toString()?.takeIf { it != "null" }
            parsed += ImportedHistoryMessage(
                sourceId = row.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: "json-$i",
                sender = sender,
                text = text.take(20_000),
                type = type,
                createdAt = parseDate(dateRaw, unix),
                replyToSourceId = replyTo,
                reactions = parseGenericReactions(row.optJSONArray("reactions")),
                mediaPath = media,
                mediaName = (row.optString("file_name").takeIf { it.isNotBlank() } ?: media?.substringAfterLast('/').orEmpty()).take(160),
                mediaMime = mime
            )
        }
        require(parsed.isNotEmpty()) { "В JSON-файле не найдены сообщения." }
        val explicitSource = root.optString("source").lowercase(Locale.ROOT)
        val source = when {
            explicitSource in setOf("telegram", "whatsapp", "vk") -> explicitSource
            root.has("vk") || root.optJSONObject("response")?.has("items") == true || root.optJSONObject("response")?.has("messages") == true || root.has("_import_profiles") -> "vk"
            else -> "json"
        }
        return ParsedHistoryImport(source, listOf(ImportedHistoryConversation("json-chat-0", title, parsed.sortedBy { it.createdAt }, members.toList())))
    }

    private fun mediaReference(value: Any?): String? = when (value) {
        is String -> value.takeIf { it.isNotBlank() && it != "null" }
        is JSONObject -> listOf("path", "file", "filename", "file_name", "local_path", "name")
            .firstNotNullOfOrNull { key -> value.optString(key).takeIf { it.isNotBlank() && it != "null" } }
        else -> null
    }

    /** Returns the archive-relative local file path from common VK attachment wrappers. */
    private fun extractMediaReference(attachments: JSONArray?): String {
        if (attachments == null) return ""
        for (i in 0 until attachments.length()) {
            val item = attachments.optJSONObject(i) ?: continue
            val candidates = listOf("path", "file", "filename", "file_name", "local_path")
            for (key in candidates) {
                val value = item.optString(key)
                if (value.isNotBlank() && value != "null") return value
            }
            val payload = item.optJSONObject(item.optString("type")) ?: item
            for (key in candidates) {
                val value = payload.optString(key)
                if (value.isNotBlank() && value != "null") return value
            }
            // Some VK exports nest the original file under sizes / doc / video.
            findNestedMediaPath(payload, 0)?.let { return it }
        }
        return ""
    }

    private fun findNestedMediaPath(value: Any?, depth: Int): String? {
        if (depth > 5) return null
        return when (value) {
            is JSONObject -> {
                for (key in listOf("path", "file", "filename", "file_name", "local_path")) {
                    val candidate = value.optString(key)
                    if (candidate.isNotBlank() && candidate != "null") return candidate
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    val nested = findNestedMediaPath(value.opt(keys.next()), depth + 1)
                    if (nested != null) return nested
                }
                null
            }
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    val nested = findNestedMediaPath(value.opt(i), depth + 1)
                    if (nested != null) return nested
                }
                null
            }
            else -> null
        }
    }

    /** WhatsApp TXT exports: Android/iOS, 12/24-hour clocks, slash/dot/ISO dates. */
    fun parseWhatsAppText(raw: String, dateOrder: WhatsAppDateOrder = WhatsAppDateOrder.LOCALE): ParsedHistoryImport {
        require(raw.isNotBlank() && raw.length <= 24 * 1024 * 1024) { "Файл переписки пустой или превышает 24 МБ." }
        val patterns = listOf(
            Regex("^\\u200e?(\\d{1,4}[/-]\\d{1,2}[/-]\\d{1,4}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[APap][Mm])?)\\s+-\\s+([^:]{1,100}):\\s?(.*)$"),
            Regex("^\\u200e?\\[(\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[APap][Mm])?)\\]\\s+([^:]{1,100}):\\s?(.*)$"),
            Regex("^\\u200e?\\[(\\d{1,2}\\.\\d{1,2}\\.\\d{2,4}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[APap][Mm])?)\\]\\s+([^:]{1,100}):\\s?(.*)$"),
            Regex("^(\\d{1,2}\\.\\d{1,2}\\.\\d{2,4}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s?[APap][Mm])?)\\s+-\\s+([^:]{1,100}):\\s?(.*)$"),
            Regex("^(\\d{4}-\\d{2}-\\d{2}),?\\s+(\\d{1,2}:\\d{2}(?::\\d{2})?)\\s+-\\s+([^:]{1,100}):\\s?(.*)$")
        )
        data class MutableMessage(val date: String, val sender: String, val lines: MutableList<String>, val id: String)
        val current = mutableListOf<MutableMessage>()
        raw.lineSequence().forEachIndexed { index, line ->
            val match = patterns.firstNotNullOfOrNull { it.matchEntire(line) }
            if (match != null) {
                val dateText = "${match.groupValues[1]} ${match.groupValues[2]}"
                current += MutableMessage(parseWhatsAppDate(dateText, dateOrder), match.groupValues[3].trim().take(80), mutableListOf(match.groupValues[4]), "wa-$index")
            } else if (current.isNotEmpty()) current.last().lines += line
        }
        val members = current.map { it.sender }.distinct()
        val parsed = current.map { row ->
            val text = row.lines.joinToString("\n").trim()
            val mediaMatch = Regex("<attached:\\s*([^>]+)>").find(text)
            val mediaName = mediaMatch?.groupValues?.getOrNull(1)?.trim()
            val mime = inferMime(mediaName, "")
            val cleaned = text.replace(Regex("<attached:\\s*[^>]+>"), "[Вложение: ${mediaName ?: "файл"}]")
            ImportedHistoryMessage(row.id, row.sender, cleaned.take(20_000), when {
                mime.startsWith("image/") -> "image"
                mime.startsWith("video/") -> "video"
                mime.startsWith("audio/") -> "audio"
                mediaName != null -> "file"
                else -> "text"
            }, row.date, mediaPath = mediaName, mediaName = mediaName?.take(160), mediaMime = mime)
        }
        require(parsed.isNotEmpty()) { "Не распознаны строки экспорта WhatsApp. Выберите текстовый экспорт с датой, временем и отправителем." }
        val ambiguousSlashDate = raw.lineSequence().any { line ->
            val match = Regex("^\\u200e?\\[?(\\d{1,2})/(\\d{1,2})/(\\d{2,4}),?").find(line)
            val first = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val second = match?.groupValues?.getOrNull(2)?.toIntOrNull()
            first != null && second != null && first in 1..12 && second in 1..12
        }
        return ParsedHistoryImport("whatsapp", listOf(ImportedHistoryConversation("whatsapp-chat-0", "WhatsApp", parsed, members)),
            if (dateOrder == WhatsAppDateOrder.LOCALE && ambiguousSlashDate) listOf("В экспорте есть неоднозначные даты вида 04/05/2026. Применён порядок дат системной локали устройства; проверьте хронологию в предпросмотре.") else emptyList())
    }

    private fun flattenTelegramText(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                when (val item = value.opt(i)) {
                    is String -> append(item)
                    is JSONObject -> append(item.optString("text"))
                    else -> if (item != null && item != JSONObject.NULL) append(item.toString())
                }
            }
        }
        is JSONObject -> value.optString("text")
        else -> value?.toString().orEmpty().takeUnless { it == "null" }.orEmpty()
    }.take(20_000)

    private fun parseTelegramReactions(rows: JSONArray?): List<Pair<String, Int>> {
        if (rows == null) return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val emoji = row.optString("emoji").ifBlank { row.optString("reaction") }
            if (emoji.isBlank()) null else emoji.take(16) to row.optInt("count", 1).coerceIn(1, 100_000)
        }.take(50)
    }

    private fun parseGenericReactions(rows: JSONArray?): List<Pair<String, Int>> {
        if (rows == null) return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.opt(i)
            val emoji = if (row is JSONObject) row.optString("emoji").ifBlank { row.optString("name") } else row?.toString().orEmpty()
            if (emoji.isBlank()) null else emoji.take(16) to 1
        }.take(50)
    }

    private fun parseDate(date: String, unix: String): String {
        unix.toLongOrNull()?.let { seconds ->
            if (seconds in 1..4_102_444_800L) return java.time.Instant.ofEpochSecond(seconds).toString()
        }
        val clean = date.trim()
        require(clean.isNotBlank()) { "В экспорте обнаружено сообщение без даты и времени. Импорт остановлен, чтобы не подставлять вымышленную дату." }
        clean.toLongOrNull()?.let { numeric ->
            val seconds = if (numeric > 4_102_444_800_000L) numeric / 1000 else numeric
            if (seconds in 1..4_102_444_800L) return java.time.Instant.ofEpochSecond(seconds).toString()
        }
        runCatching { java.time.Instant.parse(clean) }.getOrNull()?.let { return it.toString() }
        runCatching { java.time.OffsetDateTime.parse(clean).toInstant() }.getOrNull()?.let { return it.toString() }
        telegramDateFormats.forEach { pattern ->
            runCatching {
                val format = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false; timeZone = TimeZone.getDefault() }
                val position = ParsePosition(0)
                val parsed = format.parse(clean, position)
                if (parsed != null && position.index == clean.length && position.errorIndex < 0) return parsed.toInstant().toString()
            }
        }
        error("Не удалось разобрать дату сообщения: '$clean'. Проверьте формат исходного экспорта.")
    }

    private fun parseWhatsAppDate(value: String, order: WhatsAppDateOrder): String {
        val normalized = value.trim().replace(Regex("\\s+"), " ")
        val datePart = normalized.substringBefore(' ')
        val timePart = normalized.substringAfter(' ', "")
        val dayFirst = when (order) {
            WhatsAppDateOrder.DAY_MONTH -> true
            WhatsAppDateOrder.MONTH_DAY -> false
            WhatsAppDateOrder.LOCALE -> Locale.getDefault().country.uppercase(Locale.ROOT) !in setOf("US", "PH", "BZ", "FM", "PW", "MH")
        }
        val patterns = when {
            datePart.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) -> listOf(
                "yyyy-MM-dd H:mm", "yyyy-MM-dd HH:mm", "yyyy-MM-dd H:mm:ss", "yyyy-MM-dd HH:mm:ss"
            )
            datePart.contains('.') -> listOf(
                "d.M.yy H:mm", "d.M.yyyy H:mm", "d.M.yy HH:mm", "d.M.yyyy HH:mm",
                "d.M.yy H:mm:ss", "d.M.yyyy H:mm:ss", "d.M.yy HH:mm:ss", "d.M.yyyy HH:mm:ss",
                "d.M.yy h:mm a", "d.M.yyyy h:mm a", "d.M.yy h:mm:ss a", "d.M.yyyy h:mm:ss a"
            )
            datePart.contains('/') && dayFirst -> listOf(
                "d/M/yy H:mm", "d/M/yyyy H:mm", "d/M/yy HH:mm", "d/M/yyyy HH:mm",
                "d/M/yy H:mm:ss", "d/M/yyyy H:mm:ss", "d/M/yy HH:mm:ss", "d/M/yyyy HH:mm:ss",
                "d/M/yy h:mm a", "d/M/yyyy h:mm a", "d/M/yy h:mm:ss a", "d/M/yyyy h:mm:ss a"
            )
            datePart.contains('/') -> listOf(
                "M/d/yy H:mm", "M/d/yyyy H:mm", "M/d/yy HH:mm", "M/d/yyyy HH:mm",
                "M/d/yy H:mm:ss", "M/d/yyyy H:mm:ss", "M/d/yy HH:mm:ss", "M/d/yyyy HH:mm:ss",
                "M/d/yy h:mm a", "M/d/yyyy h:mm a", "M/d/yy h:mm:ss a", "M/d/yyyy h:mm:ss a"
            )
            else -> emptyList()
        }
        val fullValue = "$datePart $timePart"
        for (pattern in patterns) {
            runCatching {
                val format = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false; timeZone = TimeZone.getDefault() }
                val position = ParsePosition(0)
                val parsed = format.parse(fullValue, position)
                if (parsed != null && position.index == fullValue.length && position.errorIndex < 0) return parsed.toInstant().toString()
            }
        }
        error("Не удалось определить дату/время сообщения WhatsApp: '$value'. Проверьте региональный формат экспорта.")
    }

    private fun inferMime(path: String?, declared: String): String {
        if (declared.startsWith("image/") || declared.startsWith("video/") || declared.startsWith("audio/")) return declared.take(120)
        val ext = path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"
            "mp4", "mov", "webm" -> "video/mp4"; "mp3" -> "audio/mpeg"; "m4a", "aac" -> "audio/mp4"; "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"; "txt" -> "text/plain"; else -> "application/octet-stream"
        }
    }
}
