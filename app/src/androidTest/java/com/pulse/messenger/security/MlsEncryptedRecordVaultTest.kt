package com.pulse.messenger.security

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MlsEncryptedRecordVaultTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = mutableListOf<String>()

    @After
    fun cleanup() {
        databases.forEach { name ->
            val file = File(context.noBackupFilesDir, name)
            file.delete()
            File("${file.path}-journal").delete()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
    }

    @Test
    fun recordRoundTripsAcrossVaultReopenAndIsScopedToItsIdentity() {
        val name = newDatabaseName()
        val account = "account-one".toByteArray()
        val otherAccount = "account-two".toByteArray()
        val groupA = "group-A".toByteArray()
        val groupB = "group-B".toByteArray()
        val key = "epoch-17".toByteArray()
        val payload = "MLS private group state must not be stored as plaintext".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.put(account, groupA, "group_state", key, payload)
            assertArrayEquals(payload, vault.get(account, groupA, "group_state", key))
            assertNull(vault.get(account, groupB, "group_state", key))
            assertNull(vault.get(otherAccount, groupA, "group_state", key))
            assertNull(vault.get(account, groupA, "message_secrets", key))
        }

        val database = File(context.noBackupFilesDir, name)
        assertTrue(database.exists())
        val rawDatabase = database.readBytes()
        assertFalse(rawDatabase.containsBytes(payload))
        assertFalse(rawDatabase.containsBytes(account))
        assertFalse(rawDatabase.containsBytes(groupA))
        assertFalse(rawDatabase.containsBytes(key))
        assertFalse(rawDatabase.containsBytes("group_state".toByteArray()))

        MlsEncryptedRecordVault(context, name).use { reopened ->
            assertArrayEquals(payload, reopened.get(account, groupA, "group_state", key))
        }
    }

    @Test
    fun transactionRollsBackEveryWriteWhenBlockFails() {
        val name = newDatabaseName()
        val account = "account-atomic".toByteArray()
        val group = "atomic-group".toByteArray()
        val firstKey = "first".toByteArray()
        val secondKey = "second".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            assertThrows(IllegalStateException::class.java) {
                vault.transaction {
                    put(account, group, "group_state", firstKey, byteArrayOf(1, 2, 3))
                    put(account, group, "message_secrets", secondKey, byteArrayOf(4, 5, 6))
                    throw IllegalStateException("simulate interrupted native operation")
                }
            }
            assertNull(vault.get(account, group, "group_state", firstKey))
            assertNull(vault.get(account, group, "message_secrets", secondKey))
        }
    }

    @Test
    fun groupDeletionRemovesOnlyTheSelectedGroup() {
        val name = newDatabaseName()
        val account = "account-delete".toByteArray()
        val groupA = "delete-A".toByteArray()
        val groupB = "delete-B".toByteArray()
        val key = "same-key".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.put(account, groupA, "group_state", key, byteArrayOf(10))
            vault.put(account, groupA, "message_secrets", key, byteArrayOf(11))
            vault.put(account, groupB, "group_state", key, byteArrayOf(20))
            vault.delete(account, groupA, "group_state", key)
            assertNull(vault.get(account, groupA, "group_state", key))
            assertArrayEquals(byteArrayOf(11), vault.get(account, groupA, "message_secrets", key))

            vault.deleteGroup(account, groupA)
            assertNull(vault.get(account, groupA, "message_secrets", key))
            assertArrayEquals(byteArrayOf(20), vault.get(account, groupB, "group_state", key))
        }
    }

    @Test
    fun modifiedCiphertextFailsAuthenticationInsteadOfReturningData() {
        val name = newDatabaseName()
        val account = "account-tamper".toByteArray()
        val group = "tamper-group".toByteArray()
        val key = "state".toByteArray()
        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.put(account, group, "group_state", key, ByteArray(32) { it.toByte() })
        }

        val file = File(context.noBackupFilesDir, name)
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.execSQL(
                "UPDATE mls_records SET ciphertext = ?",
                arrayOf(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31))
            )
        } finally {
            db.close()
        }

        MlsEncryptedRecordVault(context, name).use { vault ->
            assertThrows(MlsVaultIntegrityException::class.java) {
                vault.get(account, group, "group_state", key)
            }
        }
    }

    private fun newDatabaseName(): String = "pulse_mls_test_${UUID.randomUUID()}.db".also(databases::add)

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > size) return false
        return (0..size - needle.size).any { start ->
            needle.indices.all { offset -> this[start + offset] == needle[offset] }
        }
    }
}
