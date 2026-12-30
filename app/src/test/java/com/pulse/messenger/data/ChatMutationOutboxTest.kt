package com.pulse.messenger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMutationOutboxTest {
    private fun op(kind: String, id: String, emoji: String? = null, text: String? = null) =
        PendingChatMutation(id, kind, "chat-1", "message-1", text = text, emoji = emoji, desiredReactionState = true)

    @Test fun latestEditReplacesOlderPendingEdit() {
        val first = op("edit", "1", text = "old")
        val second = op("edit", "2", text = "new")
        val result = coalesceChatMutations(listOf(first), second)
        assertEquals(listOf(second), result)
    }

    @Test fun deleteSupersedesEveryPendingMutationForMessage() {
        val edits = listOf(op("edit", "1"), op("reaction", "2", emoji = "🔥"))
        val deleted = op("delete", "3")
        val result = coalesceChatMutations(edits, deleted)
        assertEquals(listOf(deleted), result)
    }

    @Test fun latestDesiredStateReplacesPendingReactionForSameEmoji() {
        val add = PendingChatMutation("1", "reaction", "chat-1", "message-1", emoji = "🔥", desiredReactionState = true)
        val remove = PendingChatMutation("2", "reaction", "chat-1", "message-1", emoji = "🔥", desiredReactionState = false)
        assertEquals(listOf(remove), coalesceChatMutations(listOf(add), remove))
    }

    @Test fun reactionKeepsIndependentEmojiIntents() {
        val fire = op("reaction", "1", emoji = "🔥")
        val heart = op("reaction", "2", emoji = "❤️")
        val result = coalesceChatMutations(listOf(fire), heart)
        assertEquals(2, result.size)
        assertTrue(result.contains(fire))
        assertTrue(result.contains(heart))
    }

    @Test fun latestPinIntentReplacesEarlierPinIntentForSameMessage() {
        val pin = PendingChatMutation("1", "pin", "chat-1", "message-1", pinned = true)
        val unpin = PendingChatMutation("2", "pin", "chat-1", "message-1", pinned = false)
        assertEquals(listOf(unpin), coalesceChatMutations(listOf(pin), unpin))
    }

    @Test fun chatSettingsKeepOnlyLatestSnapshotForChat() {
        val old = PendingChatMutation("1", "chat_settings", "chat-1", archived = true, favorite = false, folderName = "Работа", pinned = false)
        val latest = PendingChatMutation("2", "chat_settings", "chat-1", archived = false, favorite = true, folderName = "Избранное", pinned = true)
        assertEquals(listOf(latest), coalesceChatMutations(listOf(old), latest))
    }

    @Test fun chatSettingsForDifferentChatsRemainIndependent() {
        val first = PendingChatMutation("1", "chat_settings", "chat-1", favorite = true)
        val second = PendingChatMutation("2", "chat_settings", "chat-2", archived = true)
        assertEquals(listOf(first, second), coalesceChatMutations(listOf(first), second))
    }

    @Test fun noMutationCanBeAddedAfterPendingDelete() {
        val deleted = op("delete", "1")
        val laterEdit = op("edit", "2", text = "cannot restore deleted")
        assertEquals(listOf(deleted), coalesceChatMutations(listOf(deleted), laterEdit))
    }
    @Test fun readReceiptKeepsOnlyLatestPendingIntentPerChat() {
        val first = PendingChatMutation("r1", "read_chat", "chat-a", createdAtEpochMs = 10)
        val second = PendingChatMutation("r2", "read_chat", "chat-a", createdAtEpochMs = 20)
        val otherChat = PendingChatMutation("r3", "read_chat", "chat-b", createdAtEpochMs = 30)
        val result = coalesceChatMutations(listOf(first, otherChat), second)
        assertEquals(2, result.size)
        assertFalse(result.any { it.operationId == "r1" })
        assertTrue(result.any { it.operationId == "r2" })
        assertTrue(result.any { it.operationId == "r3" })
    }

    @Test fun deliveredReceiptKeepsOnlyLatestPendingIntentPerChat() {
        val first = PendingChatMutation("d1", "delivered_chat", "chat-a", createdAtEpochMs = 10)
        val second = PendingChatMutation("d2", "delivered_chat", "chat-a", createdAtEpochMs = 20)
        assertEquals(listOf(second), coalesceChatMutations(listOf(first), second))
    }

}
