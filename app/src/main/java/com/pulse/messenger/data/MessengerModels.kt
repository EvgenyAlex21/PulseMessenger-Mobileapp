package com.pulse.messenger.data

data class AttachmentUi(
    val id: String,
    val storagePath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

enum class DeliveryStatus { SENDING, SENT, DELIVERED, READ }

data class MessageUi(
    val id: Long,
    val text: String,
    val time: String,
    val isMine: Boolean,
    val read: Boolean = true,
    val deliveryStatus: DeliveryStatus = if (read) DeliveryStatus.READ else DeliveryStatus.SENT,
    val messageType: String = "text",
    val attachment: AttachmentUi? = null,
    val serverId: String? = null,
    val replyToServerId: String? = null,
    val replyPreview: String? = null,
    val replyAuthorName: String? = null,
    val edited: Boolean = false,
    val deleted: Boolean = false,
    val pinned: Boolean = false,
    val reactions: List<MessageReaction> = emptyList(),
    val createdAt: String? = null
)

data class MessageReaction(
    val emoji: String,
    val count: Int,
    val reactedByMe: Boolean
)

enum class ChatKind { PERSONAL, GROUP, CHANNEL }

data class ChatUi(
    val id: String,
    val title: String,
    val initials: String,
    val subtitle: String,
    val lastMessage: String,
    val time: String,
    val unread: Int = 0,
    val online: Boolean = false,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val kind: ChatKind = ChatKind.PERSONAL,
    val messages: List<MessageUi> = emptyList(),
    val otherUserId: String? = null
)

data class ContactUi(
    val name: String,
    val initials: String,
    val subtitle: String,
    val online: Boolean = false
)

enum class MainTab(val label: String) {
    CHATS("Чаты"),
    FEED("Лента"),
    CHANNELS("Каналы"),
    NOTIFICATIONS("Уведомления"),
    CONTACTS("Контакты"),
    CALLS("Звонки"),
    PROFILE("Профиль")
}


data class CallHistoryItem(
    val id: String,
    val peerUserId: String,
    val peerName: String,
    val isOutgoing: Boolean,
    val isVideo: Boolean,
    val status: String,
    val time: String
)
