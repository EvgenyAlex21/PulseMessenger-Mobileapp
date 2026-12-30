package com.pulse.messenger.music

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest

/** App-private offline cache for user-owned or explicitly permitted tracks. */
object OfflineMusicCache {
    private fun root(context: Context): File = File(context.noBackupFilesDir, "pulse-music/offline").apply { mkdirs() }
    private fun key(trackId: String): String = MessageDigest.getInstance("SHA-256")
        .digest(trackId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun file(context: Context, trackId: String): File = File(root(context), "${key(trackId)}.media")
    fun has(context: Context, trackId: String): Boolean = file(context, trackId).let { it.isFile && it.length() > 0L }
    fun uri(context: Context, trackId: String): Uri? = file(context, trackId).takeIf { it.isFile && it.length() > 0L }?.let { Uri.fromFile(it) }
    fun totalBytes(context: Context): Long = root(context).listFiles()?.filter { it.isFile && it.extension == "media" }?.sumOf { it.length() } ?: 0L

    fun delete(context: Context, trackId: String): Boolean {
        val target = file(context, trackId)
        val part = File(target.parentFile, target.name + ".part")
        part.delete()
        return !target.exists() || target.delete()
    }
}
