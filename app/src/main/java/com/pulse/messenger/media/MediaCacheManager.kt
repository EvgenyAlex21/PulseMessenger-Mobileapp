package com.pulse.messenger.media

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Account-scoped app-private download cache with an explicit size ceiling. */
class MediaCacheManager(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.cacheDir, "pulse-media-cache").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("pulse_media_cache", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(2, TimeUnit.MINUTES).build()

    var quotaBytes: Long
        get() = prefs.getLong(KEY_QUOTA, DEFAULT_QUOTA).coerceIn(MIN_QUOTA, MAX_QUOTA)
        set(value) { prefs.edit().putLong(KEY_QUOTA, value.coerceIn(MIN_QUOTA, MAX_QUOTA)).apply(); trim() }

    fun usageBytes(): Long = root.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }?.sumOf { it.length() } ?: 0L

    @Synchronized fun clear() { root.listFiles()?.forEach { it.delete() } }

    @Synchronized fun trim(protectedFile: File? = null) {
        val files = root.listFiles()?.filter { it.isFile && it != protectedFile && !it.name.endsWith(".tmp") }
            ?.sortedBy { it.lastModified() }.orEmpty()
        var total = usageBytes()
        for (file in files) {
            if (total <= quotaBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    fun getCachedOrDownload(url: String, storagePath: String): File {
        require(url.startsWith("https://")) { "Ожидается HTTPS-ссылка на вложение" }
        val digest = MessageDigest.getInstance("SHA-256").digest(storagePath.toByteArray()).joinToString("") { "%02x".format(it) }
        val target = File(root, digest)
        if (target.isFile && target.length() > 0) { target.setLastModified(System.currentTimeMillis()); return target }
        val temp = File(root, "$digest.tmp")
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Не удалось скачать вложение: HTTP ${response.code}")
            val body = response.body ?: error("Пустой ответ Storage")
            body.byteStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
        }
        if (temp.length() > quotaBytes) {
            temp.delete()
            error("Файл превышает установленную квоту медиакэша. Откройте его по временной облачной ссылке или увеличьте квоту.")
        }
        if (!temp.renameTo(target)) { temp.delete(); error("Не удалось сохранить медиакэш") }
        trim(protectedFile = target)
        return target
    }

    companion object {
        private const val KEY_QUOTA = "quota_bytes"
        const val DEFAULT_QUOTA = 200L * 1024L * 1024L
        const val MIN_QUOTA = 50L * 1024L * 1024L
        const val MAX_QUOTA = 2L * 1024L * 1024L * 1024L
    }
}
