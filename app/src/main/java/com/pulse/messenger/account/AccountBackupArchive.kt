package com.pulse.messenger.account

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Builds a portable encrypted archive with the account snapshot and its binary Storage assets. */
object AccountBackupArchive {
    private const val MAX_MEDIA_ITEMS = 10_000
    // Must stay aligned with account-management export/restore response and Storage limits.
    private const val MAX_SNAPSHOT_BYTES = 16L * 1024L * 1024L
    private const val MAX_INDEX_BYTES = 8L * 1024L * 1024L
    private const val MAX_SINGLE_MEDIA_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_MEDIA_BYTES = 2L * 1024L * 1024L * 1024L
    private val allowedBuckets = setOf("pulse-media", "pulse-social-media", "pulse-social-media-v2", "pulse-channel-media", "pulse-stories", "pulse-avatars", "pulse-stickers")

    data class BuildResult(val file: File, val mediaCount: Int, val mediaBytes: Long)
    data class RestorePreview(val accountSnapshot: JSONObject, val mediaCount: Int, val mediaBytes: Long)

    /**
     * `copyObject` must authenticate the user's access and stream exactly one Storage object to
     * the supplied output without closing it. A missing object aborts the backup; it is never
     * silently omitted from an archive advertised as complete.
     */
    suspend fun build(
        snapshot: JSONObject,
        tempDirectory: File,
        copyObject: suspend (bucket: String, path: String, output: OutputStream, maxBytes: Long) -> Long
    ): BuildResult {
        val snapshotBytes = snapshot.toString().toByteArray(Charsets.UTF_8)
        require(snapshotBytes.size.toLong() in 1L..MAX_SNAPSHOT_BYTES) { "Метаданные резервной копии превышают лимит 16 МиБ." }
        val manifest = snapshot.optJSONArray("media_manifest") ?: JSONArray()
        require(manifest.length() <= MAX_MEDIA_ITEMS) { "В резервной копии слишком много медиафайлов." }
        if (!tempDirectory.exists() && !tempDirectory.mkdirs()) error("Не удалось создать временную папку резервной копии.")
        val file = File(tempDirectory, "pulse-${System.nanoTime()}.zip")
        val archived = mutableSetOf<String>()
        val index = JSONArray()
        var totalBytes = 0L
        var mediaCount = 0

        try {
            ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
                zip.setLevel(1)
                zip.putNextEntry(ZipEntry("account.json"))
                zip.write(snapshotBytes)
                zip.closeEntry()

                for (i in 0 until manifest.length()) {
                    val item = manifest.optJSONObject(i) ?: error("Некорректная запись media_manifest.")
                    val bucket = item.optString("bucket")
                    val rawPath = item.optString("path")
                    require(bucket in allowedBuckets && rawPath.isNotBlank()) {
                        "Резервная копия содержит неподдерживаемый или пустой путь медиафайла ($bucket)."
                    }
                    val path = normalizePath(bucket, rawPath) ?: error("Некорректный путь медиафайла в экспорте: $bucket")
                    val key = "$bucket/$path"
                    if (!archived.add(key)) continue
                    val fileName = sanitizeFileName(item.optString("file_name").ifBlank { path.substringAfterLast('/') })
                    val entryName = "media/${mediaCount.toString().padStart(6, '0')}-$fileName"
                    val digest = MessageDigest.getInstance("SHA-256")
                    var actualCopied = 0L
                    zip.putNextEntry(ZipEntry(entryName))
                    val digestOutput = object : OutputStream() {
                        override fun write(value: Int) {
                            actualCopied = Math.addExact(actualCopied, 1L)
                            require(actualCopied <= MAX_SINGLE_MEDIA_BYTES) { "Медиафайл $fileName превышает лимит 32 МБ." }
                            digest.update(value.toByte())
                            zip.write(value)
                        }
                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                            require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
                            actualCopied = Math.addExact(actualCopied, length.toLong())
                            require(actualCopied <= MAX_SINGLE_MEDIA_BYTES) { "Медиафайл $fileName превышает лимит 32 МБ." }
                            digest.update(bytes, offset, length)
                            zip.write(bytes, offset, length)
                        }
                        override fun flush() = zip.flush()
                    }
                    val copied = try {
                        copyObject(bucket, path, digestOutput, MAX_SINGLE_MEDIA_BYTES)
                    } finally {
                        zip.closeEntry()
                    }
                    require(copied >= 1L && copied <= MAX_SINGLE_MEDIA_BYTES && copied == actualCopied) {
                        "Медиафайл $fileName пуст, превышает лимит 32 МБ или источник сообщил неверный размер."
                    }
                    val declaredSize = item.optLong("size_bytes", -1L)
                    require(declaredSize <= 0L || declaredSize == copied) { "Размер медиафайла $fileName не совпадает с метаданными Storage." }
                    totalBytes = Math.addExact(totalBytes, copied)
                    require(totalBytes <= MAX_TOTAL_MEDIA_BYTES) { "Общий размер медиафайлов превышает 2 ГБ." }
                    index.put(JSONObject()
                        .put("bucket", bucket)
                        .put("source_path", path)
                        .put("entry", entryName)
                        .put("file_name", fileName)
                        .put("mime_type", item.optString("mime_type").ifBlank { "application/octet-stream" })
                        .put("size_bytes", copied)
                        .put("sha256", digest.digest().toHex()))
                    mediaCount++
                }
                zip.putNextEntry(ZipEntry("media/index.json"))
                zip.write(index.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            return BuildResult(file, mediaCount, totalBytes)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }


    data class StagedMedia(val rows: JSONArray, val totalBytes: Long, val count: Int)

    /** Extracts verified archive media to a short-lived file and streams it to private Storage staging. */
    suspend fun stageMedia(
        zipFile: File,
        userId: String,
        restoreId: String,
        tempDirectory: File,
        uploadObject: suspend (stagingPath: String, file: File, mimeType: String) -> Unit
    ): StagedMedia {
        require(userId.matches(Regex("[0-9a-fA-F-]{36}")) && restoreId.matches(Regex("[0-9a-fA-F-]{36}")))
        if (!tempDirectory.exists() && !tempDirectory.mkdirs()) error("Не удалось создать временную папку восстановления.")
        ZipFile(zipFile).use { zip ->
            val snapshotEntry = zip.getEntry("account.json") ?: error("В резервной копии отсутствует account.json.")
            require(snapshotEntry.size in 1L..MAX_SNAPSHOT_BYTES) { "Размер метаданных резервной копии превышает лимит 16 МиБ." }
            val snapshot = zip.getInputStream(snapshotEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            require(snapshot.optString("kind") == "pulse-account-backup" && snapshot.optInt("schema_version") == 1) {
                "Формат данных аккаунта не поддерживается."
            }
            val indexEntry = zip.getEntry("media/index.json")
            if (indexEntry == null) {
                val onlySnapshot = zip.entries().asSequence().toList()
                require(onlySnapshot.size == 1 && onlySnapshot.single().name == "account.json") {
                    "В архиве есть неизвестные или неописанные файлы."
                }
                return StagedMedia(JSONArray(), 0L, 0)
            }
            require(indexEntry.size in 0L..MAX_INDEX_BYTES) { "Индекс медиафайлов повреждён." }
            val index = zip.getInputStream(indexEntry).bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
            val entries = zip.entries().asSequence().toList()
            require(entries.size <= MAX_MEDIA_ITEMS + 2 && entries.map { it.name }.toSet().size == entries.size) {
                "В архиве слишком много записей или есть дублирующиеся имена."
            }
            val indexedNames = (0 until index.length()).mapNotNull { index.optJSONObject(it)?.optString("entry") }.toSet()
            require(indexedNames.size == index.length() && entries.map { it.name }.toSet() == indexedNames + setOf("account.json", "media/index.json")) {
                "В архиве есть неизвестные или неописанные файлы."
            }
            require(index.length() <= MAX_MEDIA_ITEMS) { "В резервной копии слишком много медиафайлов." }
            val rows = JSONArray()
            var total = 0L
            for (i in 0 until index.length()) {
                val row = index.optJSONObject(i) ?: error("Некорректная запись медиаиндекса.")
                val bucket = row.optString("bucket")
                val sourcePath = normalizePath(bucket, row.optString("source_path"))
                    ?: error("Некорректный исходный путь медиафайла.")
                require(bucket in allowedBuckets) { "Неизвестный Storage bucket в резервной копии." }
                val entryName = row.optString("entry")
                require(entryName.startsWith("media/") && !entryName.contains("..") && !entryName.startsWith("/") &&
                    '\\' !in entryName && entryName.count { it == '/' } == 1)
                val entry = zip.getEntry(entryName) ?: error("В архиве отсутствует $entryName.")
                val declaredSize = row.optLong("size_bytes", -1L)
                require(declaredSize >= 1L && declaredSize <= MAX_SINGLE_MEDIA_BYTES && entry.size == declaredSize)
                val temp = File.createTempFile("pulse-restore-", ".part", tempDirectory)
                try {
                    var copied = 0L
                    val digest = MessageDigest.getInstance("SHA-256")
                    zip.getInputStream(entry).use { input -> temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer); if (n < 0) break; if (n == 0) continue
                            copied = Math.addExact(copied, n.toLong())
                            require(copied <= declaredSize && copied <= MAX_SINGLE_MEDIA_BYTES) { "Медиафайл превышает объявленный размер." }
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    } }
                    require(copied == declaredSize && temp.length() == declaredSize) { "Размер медиафайла не совпадает с индексом." }
                    val actualHash = digest.digest().toHex()
                    val expectedHash = row.optString("sha256")
                    require(expectedHash.isBlank() || expectedHash.equals(actualHash, ignoreCase = true)) {
                        "Контрольная сумма медиафайла не совпадает: ${row.optString("file_name")}."
                    }
                    val safeName = sanitizeFileName(row.optString("file_name").ifBlank { sourcePath.substringAfterLast('/') })
                    val stagingPath = "$userId/$restoreId/${i.toString().padStart(6, '0')}-$safeName"
                    uploadObject(stagingPath, temp, row.optString("mime_type").ifBlank { "application/octet-stream" })
                    rows.put(JSONObject().put("bucket", bucket).put("source_path", sourcePath)
                        .put("staging_path", stagingPath).put("file_name", safeName)
                        .put("mime_type", row.optString("mime_type").ifBlank { "application/octet-stream" })
                        .put("size_bytes", copied).put("sha256", actualHash))
                    total = Math.addExact(total, copied)
                    require(total <= MAX_TOTAL_MEDIA_BYTES) { "Общий размер медиаархива превышает 2 ГБ." }
                } finally { temp.delete() }
            }
            require(snapshot.optString("kind") == "pulse-account-backup")
            return StagedMedia(rows, total, rows.length())
        }
    }

    /** Reads only the account snapshot and index; media bytes remain streaming ZIP entries. */
    fun inspect(zipFile: File): RestorePreview {
        ZipFile(zipFile).use { zip ->
            val snapshotEntry = zip.getEntry("account.json") ?: error("В резервной копии отсутствует account.json.")
            require(snapshotEntry.size in 1L..MAX_SNAPSHOT_BYTES) { "Размер метаданных резервной копии превышает лимит 16 МиБ." }
            val snapshot = zip.getInputStream(snapshotEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            require(snapshot.optString("kind") == "pulse-account-backup" && snapshot.optInt("schema_version") == 1) {
                "Формат данных аккаунта не поддерживается."
            }
            val indexEntry = zip.getEntry("media/index.json")
            val index = if (indexEntry == null) JSONArray() else {
                require(indexEntry.size in 0L..MAX_INDEX_BYTES) { "Индекс медиафайлов повреждён." }
                zip.getInputStream(indexEntry).bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
            }
            require(index.length() <= MAX_MEDIA_ITEMS) { "В резервной копии слишком много медиафайлов." }
            val zipEntries = zip.entries().asSequence().toList()
            require(zipEntries.size <= MAX_MEDIA_ITEMS + 2) { "В архиве слишком много записей." }
            val mediaEntryCount = zipEntries.count { it.name.startsWith("media/") && it.name != "media/index.json" }
            require(mediaEntryCount == index.length()) { "Количество файлов не совпадает с медиаиндексом." }
            require(zipEntries.map { it.name }.toSet().size == zipEntries.size) { "В архиве есть повторяющиеся имена файлов." }
            val expectedNames = mutableSetOf("account.json").apply { if (indexEntry != null) add("media/index.json") }
            var bytes = 0L
            val seenEntries = mutableSetOf<String>()
            val seenSources = mutableSetOf<String>()
            for (i in 0 until index.length()) {
                val row = index.optJSONObject(i) ?: error("Некорректная запись медиаиндекса.")
                val name = row.optString("entry")
                require(name.startsWith("media/") && !name.contains("..") && !name.startsWith("/") && '\\' !in name && name.count { it == '/' } == 1) { "Недопустимый путь записи в архиве." }
                require(seenEntries.add(name)) { "Повторяющаяся запись медиаархива: $name." }
                val bucket = row.optString("bucket")
                require(bucket in allowedBuckets) { "Неизвестный Storage bucket в медиаархиве." }
                val sourcePath = normalizePath(bucket, row.optString("source_path"))
                    ?: error("Некорректный исходный путь медиафайла.")
                require(seenSources.add("$bucket/$sourcePath")) { "Повторяющийся исходный медиафайл." }
                require(expectedNames.add(name)) { "Повторяющаяся запись медиаархива: $name." }
                val entry = zip.getEntry(name) ?: error("В архиве отсутствует файл $name.")
                val size = row.optLong("size_bytes", -1)
                require(size in 1..MAX_SINGLE_MEDIA_BYTES && entry.size == size) { "Размер $name не совпадает с индексом или превышает лимит." }
                var verifiedBytes = 0L
                val digest = MessageDigest.getInstance("SHA-256")
                zip.getInputStream(entry).use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        verifiedBytes = Math.addExact(verifiedBytes, count.toLong())
                        require(verifiedBytes <= size) { "Размер $name превышает значение в медиаиндексе." }
                        digest.update(buffer, 0, count)
                    }
                }
                require(verifiedBytes == size) { "Файл $name обрезан или его размер не совпадает с медиаиндексом." }
                val expectedHash = row.optString("sha256")
                require(expectedHash.isBlank() || expectedHash.equals(digest.digest().toHex(), ignoreCase = true)) {
                    "Контрольная сумма $name не совпадает. Архив повреждён."
                }
                bytes = Math.addExact(bytes, size)
                require(bytes <= MAX_TOTAL_MEDIA_BYTES) { "Общий размер медиаархива превышает лимит 2 ГБ." }
            }
            require(expectedNames == zipEntries.map { it.name }.toSet()) { "В архиве есть неизвестные или неописанные файлы." }
            return RestorePreview(snapshot, index.length(), bytes)
        }
    }

    private fun normalizePath(bucket: String, raw: String): String? {
        val withoutQuery = raw.substringBefore('?').substringBefore('#')
        val isUrl = withoutQuery.startsWith("https://", ignoreCase = true) || withoutQuery.startsWith("http://", ignoreCase = true)
        val rawPath = if (isUrl) {
            val marker = "/$bucket/"
            val position = withoutQuery.indexOf(marker, ignoreCase = true)
            if (position < 0) return null else withoutQuery.substring(position + marker.length)
        } else {
            if (withoutQuery.startsWith('/')) return null
            withoutQuery
        }
        if (rawPath.isBlank() || rawPath == "null" || rawPath.contains('\\')) return null
        val parts = rawPath.split('/')
        val decoded = if (isUrl) parts.map { segment ->
            runCatching { URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8.name()) }.getOrNull() ?: return null
        } else parts
        if (decoded.any { it.isBlank() || it == "." || it == ".." || '/' in it || '\\' in it }) return null
        return decoded.joinToString("/")
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

    private fun sanitizeFileName(value: String): String = value
        .substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        .take(100).ifBlank { "media.bin" }
}
