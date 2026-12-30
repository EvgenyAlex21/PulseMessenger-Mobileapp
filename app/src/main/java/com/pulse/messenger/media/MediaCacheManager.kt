package com.pulse.messenger.media

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Account-scoped encrypted offline media cache. Persistent objects are AES-GCM encrypted with
 * a device-bound Android Keystore key; plaintext is materialized only into a short-lived cache
 * file while a viewer/OCR consumer is using it. The device key is never exported or reused on
 * another device.
 */
class MediaCacheManager(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "pulse_media_cache_encrypted").apply { mkdirs() }
    private val plaintextRoot = File(app.cacheDir, "pulse-media-open").apply { mkdirs() }
    private val prefs = app.getSharedPreferences("pulse_media_cache", Context.MODE_PRIVATE)
    private val alias = "pulse_media_cache_aes_gcm_v1"
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.MINUTES)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    var quotaBytes: Long
        get() = prefs.getLong(KEY_QUOTA, DEFAULT_QUOTA).coerceIn(MIN_QUOTA, MAX_QUOTA)
        set(value) { prefs.edit().putLong(KEY_QUOTA, value.coerceIn(MIN_QUOTA, MAX_QUOTA)).apply(); trim() }

    /** When disabled, explicitly opened media is streamed from its signed URL rather than retained. */
    var autoDownloadEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DOWNLOAD, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD, value).apply() }

    fun usageBytes(): Long = root.listFiles()?.filter { it.isFile && it.extension == "enc" }?.sumOf { it.length() } ?: 0L

    @Synchronized fun clear() {
        root.listFiles()?.forEach { it.delete() }
        cleanupPlaintextTemps()
    }

    /** Remove only cached objects belonging to newly protected chats. */
    @Synchronized fun clearStoragePaths(storagePaths: Set<String>) {
        storagePaths.filter { it.isNotBlank() }.forEach { path ->
            runCatching { encryptedFile(path).delete() }
        }
        // Viewer/OCR temp names are intentionally not mapped back to a chat, so remove all
        // outstanding plaintext temp files when an E2E state transition is detected.
        cleanupPlaintextTemps()
    }

    /** Delete plaintext viewer/OCR files left after a process crash or a force-stop. */
    @Synchronized fun cleanupPlaintextTemps() {
        plaintextRoot.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }

    @Synchronized fun deletePlaintextTemp(file: File?) {
        if (file != null && file.canonicalFile.parentFile == plaintextRoot.canonicalFile) file.delete()
    }

    @Synchronized fun trim() {
        val files = root.listFiles()?.filter { it.isFile && it.extension == "enc" }
            ?.sortedBy { it.lastModified() }.orEmpty()
        var total = usageBytes()
        for (file in files) {
            if (total <= quotaBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    /** Download and persist ciphertext only; suitable for background prefetch workers. */
    @Synchronized fun prefetchEncrypted(url: String, storagePath: String) {
        require(url.startsWith("https://")) { "Ожидается HTTPS-ссылка на вложение" }
        val target = encryptedFile(storagePath)
        if (target.isFile && target.length() > 29) {
            target.setLastModified(System.currentTimeMillis())
            return
        }
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Не удалось скачать вложение: HTTP ${response.code}")
            val body = response.body ?: error("Пустой ответ Storage")
            require(body.contentLength() <= MAX_ITEM_BYTES) { "Файл слишком большой для офлайн-кэша." }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(storagePath.toByteArray(Charsets.UTF_8))
            val nonce = cipher.iv.copyOf()
            val atomic = AtomicFile(target)
            var output: java.io.FileOutputStream? = null
            var total = 0L
            try {
                val out = atomic.startWrite()
                output = out
                out.write(FORMAT_VERSION)
                out.write(nonce)
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    try {
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            total += count
                            require(total <= MAX_ITEM_BYTES) { "Файл превышает лимит офлайн-кэша 50 МБ." }
                            val encryptedChunk = cipher.update(buffer, 0, count)
                            if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                                out.write(encryptedChunk)
                                encryptedChunk.fill(0)
                            }
                        }
                    } finally { buffer.fill(0) }
                }
                val finalChunk = cipher.doFinal()
                try { out.write(finalChunk) } finally { finalChunk.fill(0) }
                out.fd.sync()
                atomic.finishWrite(out)
                output = null
            } catch (error: Exception) {
                output?.let { atomic.failWrite(it) }
                throw error
            } finally { nonce.fill(0) }
        }
        if (!target.exists()) error("Не удалось сохранить зашифрованный медиакэш.")
        trim()
        if (usageBytes() > quotaBytes) {
            target.delete()
            error("Недостаточно места в квоте медиакэша.")
        }
    }

    /**
     * Returns a short-lived plaintext file for a viewer. The durable copy on disk remains
     * encrypted; callers must delete the returned file when the viewer/operation is finished.
     * Decryption streams to a private temp file and verifies the GCM tag before the file is returned.
     */
    @Synchronized fun getCachedOrDownload(url: String, storagePath: String): File {
        require(url.startsWith("https://")) { "Ожидается HTTPS-ссылка на вложение" }
        val encrypted = encryptedFile(storagePath)
        if (!encrypted.isFile || encrypted.length() <= 29) prefetchEncrypted(url, storagePath)
        encrypted.setLastModified(System.currentTimeMillis())
        val temp = File(plaintextRoot, "pulse-media-open-${digest("${storagePath}:${System.nanoTime()}")}.tmp")
        try {
            try {
                decryptCacheObjectToTemp(encrypted, storagePath, temp)
            } catch (_: Exception) {
                // Corrupt/old cache entries are discarded and fetched once from the authenticated URL.
                temp.delete()
                encrypted.delete()
                prefetchEncrypted(url, storagePath)
                decryptCacheObjectToTemp(encrypted, storagePath, temp)
            }
            return temp
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    private fun decryptCacheObjectToTemp(encrypted: File, storagePath: String, target: File) {
        val atomic = AtomicFile(encrypted)
        atomic.openRead().use { input ->
            val version = input.read()
            require(version == FORMAT_VERSION) { "Повреждён зашифрованный медиакэш." }
            val nonce = ByteArray(12)
            var offset = 0
            while (offset < nonce.size) {
                val count = input.read(nonce, offset, nonce.size - offset)
                if (count < 0) error("Обрезан заголовок зашифрованного медиакэша.")
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
            cipher.updateAAD(storagePath.toByteArray(Charsets.UTF_8))
            nonce.fill(0)
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                try {
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        val plainChunk = cipher.update(buffer, 0, count)
                        if (plainChunk != null && plainChunk.isNotEmpty()) {
                            output.write(plainChunk)
                            plainChunk.fill(0)
                        }
                    }
                    val finalChunk = cipher.doFinal() // authenticates the full GCM payload
                    try { output.write(finalChunk) } finally { finalChunk.fill(0) }
                    output.flush()
                } finally { buffer.fill(0) }
            }
        }
    }

    private fun encryptedFile(storagePath: String): File {
        require(storagePath.isNotBlank()) { "Путь вложения не задан." }
        return File(root, "${digest(storagePath)}.enc")
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    companion object {
        private const val KEY_QUOTA = "quota_bytes"
        private const val KEY_AUTO_DOWNLOAD = "auto_download_enabled"
        private const val FORMAT_VERSION = 1
        private const val MAX_ITEM_BYTES = 50L * 1024L * 1024L
        const val DEFAULT_QUOTA = 200L * 1024L * 1024L
        const val MIN_QUOTA = 50L * 1024L * 1024L
        const val MAX_QUOTA = 2L * 1024L * 1024L * 1024L
    }
}
