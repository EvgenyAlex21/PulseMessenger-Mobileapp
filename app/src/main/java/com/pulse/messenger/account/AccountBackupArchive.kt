package com.pulse.messenger.account

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Builds a portable encrypted archive with the account snapshot and its binary Storage assets. */
object AccountBackupArchive {
    private const val MAX_MEDIA_ITEMS = 10_000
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
                zip.write(snapshot.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                for (i in 0 until manifest.length()) {
                    val item = manifest.optJSONObject(i) ?: continue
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
                    zip.putNextEntry(ZipEntry(entryName))
                    val copied = try {
                        copyObject(bucket, path, zip, MAX_SINGLE_MEDIA_BYTES)
                    } finally {
                        zip.closeEntry()
                    }
                    require(copied > 0) { "Медиафайл $fileName пуст или недоступен." }
                    totalBytes += copied
                    require(totalBytes <= MAX_TOTAL_MEDIA_BYTES) { "Общий размер медиафайлов превышает 2 ГБ." }
                    index.put(JSONObject()
                        .put("bucket", bucket)
                        .put("source_path", path)
                        .put("entry", entryName)
                        .put("file_name", fileName)
                        .put("mime_type", item.optString("mime_type").ifBlank { "application/octet-stream" })
                        .put("size_bytes", copied))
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
            val snapshot = zip.getInputStream(snapshotEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            val indexEntry = zip.getEntry("media/index.json") ?: return StagedMedia(JSONArray(), 0, 0)
            val index = zip.getInputStream(indexEntry).bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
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
                require(entryName.startsWith("media/") && !entryName.contains("..") && !entryName.startsWith("/"))
                val entry = zip.getEntry(entryName) ?: error("В архиве отсутствует $entryName.")
                val declaredSize = row.optLong("size_bytes", -1L)
                require(declaredSize in 1..MAX_SINGLE_MEDIA_BYTES && entry.size == declaredSize)
                val temp = File.createTempFile("pulse-restore-", ".part", tempDirectory)
                try {
                    var copied = 0L
                    zip.getInputStream(entry).use { input -> temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer); if (n < 0) break; if (n == 0) continue
                            copied += n
                            require(copied <= declaredSize && copied <= MAX_SINGLE_MEDIA_BYTES) { "Медиафайл превышает объявленный размер." }
                            output.write(buffer, 0, n)
                        }
                    } }
                    require(copied == declaredSize && temp.length() == declaredSize) { "Размер медиафайла не совпадает с индексом." }
                    val safeName = sanitizeFileName(row.optString("file_name").ifBlank { sourcePath.substringAfterLast('/') })
                    val stagingPath = "$userId/$restoreId/${i.toString().padStart(6, '0')}-$safeName"
                    uploadObject(stagingPath, temp, row.optString("mime_type").ifBlank { "application/octet-stream" })
                    rows.put(JSONObject().put("bucket", bucket).put("source_path", sourcePath)
                        .put("staging_path", stagingPath).put("file_name", safeName)
                        .put("mime_type", row.optString("mime_type").ifBlank { "application/octet-stream" })
                        .put("size_bytes", copied))
                    total += copied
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
            require(snapshotEntry.size in 1..(50L * 1024L * 1024L)) { "Размер данных аккаунта превышает лимит 50 МБ." }
            val snapshot = zip.getInputStream(snapshotEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            require(snapshot.optString("kind") == "pulse-account-backup" && snapshot.optInt("schema_version") == 1) {
                "Формат данных аккаунта не поддерживается."
            }
            val indexEntry = zip.getEntry("media/index.json")
            val index = if (indexEntry == null) JSONArray() else {
                require(indexEntry.size in 0..(8L * 1024L * 1024L)) { "Индекс медиафайлов повреждён." }
                zip.getInputStream(indexEntry).bufferedReader(Charsets.UTF_8).use { JSONArray(it.readText()) }
            }
            require(index.length() <= MAX_MEDIA_ITEMS) { "В резервной копии слишком много медиафайлов." }
            val zipEntries = zip.entries().asSequence().toList()
            require(zipEntries.size <= MAX_MEDIA_ITEMS + 2) { "В архиве слишком много записей." }
            val mediaEntryCount = zipEntries.count { it.name.startsWith("media/") && it.name != "media/index.json" }
            require(mediaEntryCount == index.length()) { "Количество файлов не совпадает с медиаиндексом." }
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
                val entry = zip.getEntry(name) ?: error("В архиве отсутствует файл $name.")
                val size = row.optLong("size_bytes", -1)
                require(size in 1..MAX_SINGLE_MEDIA_BYTES && entry.size == size) { "Размер $name не совпадает с индексом или превышает лимит." }
                var verifiedBytes = 0L
                zip.getInputStream(entry).use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        verifiedBytes += count
                        require(verifiedBytes <= size) { "Размер $name превышает значение в медиаиндексе." }
                    }
                }
                require(verifiedBytes == size) { "Файл $name обрезан или его размер не совпадает с медиаиндексом." }
                bytes += size
                require(bytes <= MAX_TOTAL_MEDIA_BYTES) { "Общий размер медиаархива превышает лимит 2 ГБ." }
            }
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

    private fun sanitizeFileName(value: String): String = value
        .substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
        .take(100).ifBlank { "media.bin" }
}
