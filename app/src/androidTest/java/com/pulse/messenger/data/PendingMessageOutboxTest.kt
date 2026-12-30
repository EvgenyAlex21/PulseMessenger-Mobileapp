package com.pulse.messenger.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingMessageOutboxTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val outbox = PendingMessageOutbox(context)
    private val prefs = context.getSharedPreferences("pulse_secure_outbox", Context.MODE_PRIVATE)
    private val users = mutableListOf<String>()
    private val clientIds = mutableListOf<String>()

    @After
    fun cleanup() {
        users.forEach(outbox::clearUser)
        clientIds.forEach { id ->
            context.filesDir.listFiles()?.filter { it.name.contains(id) }?.forEach { it.delete() }
        }
    }

    @Test
    fun pendingEnvelopeIsBoundToAccountAndCannotBeOverwrittenAfterTampering() {
        val userA = newUser()
        val userB = newUser()
        val item = newMessage()
        outbox.enqueue(userA, item)
        val original = prefs.getString("pending_$userA", null)
        assertTrue(original?.startsWith("v2:") == true)

        // Simulate copied preferences after an account switch. AES-GCM AAD must reject it.
        assertTrue(prefs.edit().putString("pending_$userB", original).commit())
        assertTrue(outbox.pending(userB).isEmpty())
        assertTrue(outbox.hasCorruptStorage(userB))
        assertEquals(listOf(item), outbox.pending(userA))
        assertThrows(IllegalStateException::class.java) { outbox.enqueue(userB, newMessage()) }
        assertEquals(original, prefs.getString("pending_$userB", null))
    }

    @Test
    fun attachmentUsesAtomicAccountAndMessageBoundEncryption() {
        val userA = newUser()
        val userB = newUser()
        val item = newMessage().copy(attachmentName = "photo.jpg", attachmentSizeBytes = 0L)
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        outbox.enqueueAttachment(userA, item, bytes)
        assertArrayEquals(bytes, outbox.readAttachment(userA, item))

        // The helper's safe path is deterministic for the UUID-style test IDs.
        val stored = File(context.filesDir, "pulse_outbox_${userA}_${item.clientMessageId}.bin")
        assertTrue(stored.isFile)
        val copied = File(context.filesDir, "pulse_outbox_${userB}_${item.clientMessageId}.bin")
        stored.copyTo(copied, overwrite = true)
        assertNull(outbox.readAttachment(userB, item))
        assertTrue(outbox.hasCorruptStorage(userB))
    }

    @Test
    fun e2eBlockedOutboxItemsAreQuarantinedAndReleasedWithoutLosingPayload() {
        val user = newUser()
        val item = newMessage()
        outbox.enqueue(user, item)
        outbox.blockForE2E(user, item.clientMessageId)
        val blocked = outbox.pending(user).single()
        assertEquals(Long.MAX_VALUE, blocked.nextAttemptAtEpochMs)
        assertTrue(blocked.lastError?.startsWith("E2E_BLOCKED:") == true)
        assertEquals(item.text, blocked.text)

        outbox.releaseE2EBlock(user, item.clientMessageId)
        val released = outbox.pending(user).single()
        assertEquals(0L, released.nextAttemptAtEpochMs)
        assertNull(released.lastError)
        assertEquals(item.text, released.text)
    }

    @Test
    fun mutationE2eBlockCanBeReleased() {
        val user = newUser()
        val mutation = PendingChatMutation(
            operationId = UUID.randomUUID().toString(), kind = "edit", chatId = UUID.randomUUID().toString(),
            messageId = UUID.randomUUID().toString(), text = "updated"
        )
        outbox.enqueueMutation(user, mutation)
        outbox.blockMutationForE2E(user, mutation.operationId)
        assertEquals(Long.MAX_VALUE, outbox.pendingMutations(user).single().nextAttemptAtEpochMs)
        outbox.releaseMutationE2EBlock(user, mutation.operationId)
        val released = outbox.pendingMutations(user).single()
        assertEquals(0L, released.nextAttemptAtEpochMs)
        assertNull(released.lastError)
    }

    @Test
    fun accountClearRemovesEncryptedDraftsAndKeepsOtherAccountsIsolated() {
        val userA = newUser()
        val userB = newUser()
        val chatA = UUID.randomUUID().toString()
        val chatB = UUID.randomUUID().toString()
        outbox.saveDraft(userA, chatA, "private draft A")
        outbox.saveDraft(userB, chatB, "private draft B")
        assertEquals("private draft A", outbox.loadDraft(userA, chatA))
        assertEquals("private draft B", outbox.loadDraft(userB, chatB))
        outbox.clearUser(userA)
        assertNull(outbox.loadDraft(userA, chatA))
        assertEquals("private draft B", outbox.loadDraft(userB, chatB))
    }

    @Test
    fun mutationEnvelopeIsBoundToItsPurpose() {
        val user = newUser()
        outbox.enqueueMutation(user, PendingChatMutation(
            operationId = UUID.randomUUID().toString(), kind = "read_chat", chatId = "chat-1"
        ))
        val mutations = prefs.getString("mutations_$user", null)
        assertTrue(mutations?.startsWith("v2:") == true)
        // A mutation envelope cannot be replayed as a pending-message envelope, even under same account.
        assertTrue(prefs.edit().putString("pending_$user", mutations).commit())
        assertTrue(outbox.pending(user).isEmpty())
        assertTrue(outbox.hasCorruptStorage(user))
        assertEquals(1, outbox.pendingMutations(user).size)
    }

    private fun newUser(): String = UUID.randomUUID().toString().also(users::add)

    private fun newMessage(): PendingTextMessage {
        val id = UUID.randomUUID().toString().also(clientIds::add)
        return PendingTextMessage(
            clientMessageId = id,
            chatId = "chat-${UUID.randomUUID()}",
            text = "offline message",
            replyToServerId = null,
            createdAtEpochMs = System.currentTimeMillis()
        )
    }
}
