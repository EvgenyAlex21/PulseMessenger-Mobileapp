package com.pulse.messenger.account

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class AccountBackupArchiveTest {
    private fun snapshot(bytes: ByteArray) = JSONObject()
        .put("kind", "pulse-account-backup")
        .put("schema_version", 1)
        .put("media_manifest", JSONArray().put(JSONObject()
            .put("bucket", "pulse-media")
            .put("path", "chat-id/attachment.bin")
            .put("file_name", "attachment.bin")
            .put("mime_type", "application/octet-stream")
            .put("size_bytes", bytes.size)))

    @Test fun buildInspectAndStageVerifyMediaHash() = runBlocking {
        val directory = createTempDir(prefix = "pulse-backup-test-")
        val media = ByteArray(128 * 1024) { (it % 239).toByte() }
        try {
            val built = AccountBackupArchive.build(snapshot(media), directory) { _, _, output, _ ->
                output.write(media)
                media.size.toLong()
            }
            val preview = AccountBackupArchive.inspect(built.file)
            assertEquals(1, preview.mediaCount)
            assertEquals(media.size.toLong(), preview.mediaBytes)

            var stagedBytes: ByteArray? = null
            val staged = AccountBackupArchive.stageMedia(
                built.file, "00000000-0000-4000-8000-000000000001",
                "00000000-0000-4000-8000-000000000002", directory
            ) { _, file, _ -> stagedBytes = file.readBytes() }
            assertEquals(1, staged.count)
            assertTrue(media.contentEquals(stagedBytes))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun inspectRejectsMediaTamperingEvenWhenZipIsStructurallyValid() = runBlocking {
        val directory = createTempDir(prefix = "pulse-backup-tamper-")
        val media = ByteArray(4096) { (it % 251).toByte() }
        try {
            val built = AccountBackupArchive.build(snapshot(media), directory) { _, _, output, _ ->
                output.write(media)
                media.size.toLong()
            }
            val tampered = File(directory, "tampered.zip")
            ZipFile(built.file).use { source ->
                ZipOutputStream(FileOutputStream(tampered)).use { target ->
                    val entries = source.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        target.putNextEntry(ZipEntry(entry.name))
                        val bytes = source.getInputStream(entry).use { it.readBytes() }
                        target.write(if (entry.name.startsWith("media/") && entry.name != "media/index.json") {
                            bytes.clone().also { it[0] = (it[0].toInt() xor 0x7f).toByte() }
                        } else bytes)
                        target.closeEntry()
                    }
                }
            }
            try {
                AccountBackupArchive.inspect(tampered)
                fail("Tampered media must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("Контрольная сумма"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun inspectRejectsUnindexedZipEntries() = runBlocking {
        val directory = createTempDir(prefix = "pulse-backup-extra-")
        val media = byteArrayOf(1, 2, 3)
        try {
            val built = AccountBackupArchive.build(snapshot(media), directory) { _, _, output, _ ->
                output.write(media)
                media.size.toLong()
            }
            val malformed = File(directory, "extra-entry.zip")
            ZipFile(built.file).use { source ->
                ZipOutputStream(FileOutputStream(malformed)).use { target ->
                    val entries = source.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        target.putNextEntry(ZipEntry(entry.name))
                        source.getInputStream(entry).use { it.copyTo(target) }
                        target.closeEntry()
                    }
                    target.putNextEntry(ZipEntry("media/evil.bin"))
                    target.write(byteArrayOf(9))
                    target.closeEntry()
                }
            }
            try {
                AccountBackupArchive.inspect(malformed)
                fail("Unindexed entries must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("Количество файлов"))
            }
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test fun buildRejectsSourceThatLiesAboutCopiedByteCount() = runBlocking {
        val directory = createTempDir(prefix = "pulse-backup-count-")
        try {
            try {
                AccountBackupArchive.build(snapshot(byteArrayOf(1, 2, 3)), directory) { _, _, output, _ ->
                    output.write(byteArrayOf(1, 2, 3))
                    2L
                }
                fail("A source byte-count mismatch must reject the backup")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("неверный размер"))
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun inspectAllowsOnlyAccountJsonInLegacySnapshotOnlyArchive() {
        val directory = createTempDir(prefix = "pulse-backup-legacy-")
        try {
            val file = File(directory, "legacy.zip")
            ZipOutputStream(FileOutputStream(file)).use { zip ->
                zip.putNextEntry(ZipEntry("account.json"))
                zip.write(JSONObject().put("kind", "pulse-account-backup").put("schema_version", 1)
                    .put("media_manifest", JSONArray()).toString().toByteArray())
                zip.closeEntry()
            }
            val preview = AccountBackupArchive.inspect(file)
            assertEquals(0, preview.mediaCount)
            val staged = runBlocking {
                AccountBackupArchive.stageMedia(file, "00000000-0000-4000-8000-000000000001",
                    "00000000-0000-4000-8000-000000000002", directory) { _, _, _ ->
                        fail("No file should be staged")
                    }
            }
            assertEquals(0, staged.count)
        } finally { directory.deleteRecursively() }
    }

}
