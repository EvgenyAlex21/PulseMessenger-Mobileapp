package com.pulse.messenger.security

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
    fun transactionHandleCannotEscapeItsBlockOrTouchSqliteAfterCommit() {
        val name = newDatabaseName()
        val account = "account-escaped-transaction".toByteArray()
        val group = "escaped-transaction-group".toByteArray()
        val key = "late-write".toByteArray()
        lateinit var escaped: MlsEncryptedRecordVault.Transaction

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.transaction {
                escaped = this
            }

            assertThrows(IllegalStateException::class.java) {
                escaped.put(account, group, "group_state", key, byteArrayOf(1, 2, 3))
            }
            assertNull(vault.get(account, group, "group_state", key))
        }
    }

    @Test
    fun transactionHandleRejectsCrossThreadAccessWhileBlockIsActive() {
        val name = newDatabaseName()
        val account = "account-cross-thread".toByteArray()
        val group = "cross-thread-group".toByteArray()
        val key = "foreign-thread-write".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.transaction {
                val escaped = this
                val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
                val thread = Thread {
                    try {
                        escaped.put(account, group, "group_state", key, byteArrayOf(9))
                    } catch (error: Throwable) {
                        failure.set(error)
                    }
                }
                thread.start()
                thread.join(5_000)
                assertFalse("Cross-thread probe did not finish", thread.isAlive)
                assertTrue(failure.get() is IllegalStateException)
            }
            assertNull(vault.get(account, group, "group_state", key))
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


    @Test
    fun indexedEnumerationReturnsOnlyAuthenticatedKeysForRequestedAccountGroupAndType() {
        val name = newDatabaseName()
        val account = "account-enumeration".toByteArray()
        val otherAccount = "account-enumeration-other".toByteArray()
        val group = "enumeration-group".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.transaction {
                put(account, group, "queued_proposal", "proposal-a".toByteArray(), byteArrayOf(1, 2))
                put(account, group, "queued_proposal", "proposal-b".toByteArray(), byteArrayOf(3, 4))
                put(account, group, "group_state", "state".toByteArray(), byteArrayOf(5))
                put(otherAccount, group, "queued_proposal", "foreign".toByteArray(), byteArrayOf(6))
            }

            val records = vault.listRecords(account, group, "queued_proposal")
                .associate { it.recordKey.decodeToString() to it.value.toList() }
            assertEquals(mapOf("proposal-a" to listOf<Byte>(1, 2), "proposal-b" to listOf<Byte>(3, 4)), records)
        }
    }

    @Test
    fun accountKeyDestructionInvalidatesOnlyThatAccountsScopedState() {
        val name = newDatabaseName()
        val accountA = "account-crypto-shred-A".toByteArray()
        val accountB = "account-crypto-shred-B".toByteArray()
        val group = "crypto-shred-group".toByteArray()
        val key = "state".toByteArray()

        MlsEncryptedRecordVault(context, name).use { vault ->
            vault.put(accountA, group, "group_state", key, byteArrayOf(10, 11))
            vault.put(accountB, group, "group_state", key, byteArrayOf(20, 21))
            assertEquals(1, vault.destroyAccountScopedState(accountA))
            assertNull(vault.get(accountA, group, "group_state", key))
            assertArrayEquals(byteArrayOf(20, 21), vault.get(accountB, group, "group_state", key))

            // A new account key may be created only after the previous account-scoped rows
            // have been removed; the new key cannot decrypt the former ciphertext.
            vault.put(accountA, group, "group_state", key, byteArrayOf(30, 31))
            assertArrayEquals(byteArrayOf(30, 31), vault.get(accountA, group, "group_state", key))
            assertArrayEquals(byteArrayOf(20, 21), vault.get(accountB, group, "group_state", key))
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
