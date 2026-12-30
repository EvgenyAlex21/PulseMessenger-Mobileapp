package com.pulse.messenger.data

data class AttachmentUi(
    val id: String,
    val storagePath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

enum class DeliveryStatus { QUEUED, SENDING, SENT, DELIVERED, READ }

data class BotInlineButtonUi(val text: String, val callbackData: String? = null, val url: String? = null)

data class MessageUi(
    val id: Long,
    val text: String,
    val time: String,
    val isMine: Boolean,
    val read: Boolean = true,
    val deliveryStatus: DeliveryStatus = if (read) DeliveryStatus.READ else DeliveryStatus.SENT,
    val messageType: String = "text",
    val attachment: AttachmentUi? = null,
    /** Several media items attached to one album message. */
    val attachments: List<AttachmentUi> = emptyList(),
    val serverId: String? = null,
    val clientMessageId: String? = null,
    val topicId: String? = null,
    val threadRootId: String? = null,
    val replyToServerId: String? = null,
    val replyPreview: String? = null,
    val replyAuthorName: String? = null,
    val edited: Boolean = false,
    val deleted: Boolean = false,
    val pinned: Boolean = false,
    val reactions: List<MessageReaction> = emptyList(),
    val createdAt: String? = null,
    val locationLatitude: Double? = null,
    val locationLongitude: Double? = null,
    val locationAccuracyMeters: Double? = null,
    val locationLabel: String? = null,
    val stickerId: String? = null,
    val viewOnce: Boolean = false,
    val revision: Long = 0L,
    val archivedSenderName: String? = null,
    val botInlineKeyboard: List<List<BotInlineButtonUi>> = emptyList()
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
    val archived: Boolean = false,
    val favorite: Boolean = false,
    val folderName: String? = null,
    val kind: ChatKind = ChatKind.PERSONAL,
    val messages: List<MessageUi> = emptyList(),
    val otherUserId: String? = null,
    val isBackupArchive: Boolean = false,
    val syncRevision: Long = 0L,
    val hidden: Boolean = false,
    val hideNotificationContent: Boolean = false,
    /** True when the server says this chat is MLS/E2E protected but this client cannot decrypt it. */
    val isE2EProtected: Boolean = false,
    /** Cached inbox metadata is untrusted until the current server-side E2E state is rechecked. */
    val isSecurityStateVerified: Boolean = true
)


/** Pure inbox filtering used by the Compose screen and unit tests. */
fun organizeChats(chats: List<ChatUi>, filter: String, query: String): List<ChatUi> {
    val filtered = chats.filter { chat ->
        val matchesSearch = query.isBlank() || chat.title.contains(query, ignoreCase = true) || chat.lastMessage.contains(query, ignoreCase = true)
        val matchesFilter = when (filter) {
            "Скрытые" -> chat.hidden && !chat.archived
            "Личные" -> !chat.hidden && chat.kind == ChatKind.PERSONAL && !chat.archived
            "Группы" -> !chat.hidden && chat.kind == ChatKind.GROUP && !chat.archived
            "Каналы" -> !chat.hidden && chat.kind == ChatKind.CHANNEL && !chat.archived
            "Избранное" -> !chat.hidden && chat.favorite && !chat.archived
            "Архив" -> !chat.hidden && chat.archived
            "Все" -> !chat.hidden && !chat.archived
            else -> !chat.hidden && chat.folderName == filter && !chat.archived
        }
        matchesSearch && matchesFilter
    }
    return filtered.sortedWith(compareByDescending<ChatUi> { it.pinned }.thenByDescending { it.favorite })
}

data class ContactUi(
    val name: String,
    val initials: String,
    val subtitle: String,
    val online: Boolean = false
)

enum class MainTab(val label: String) {
    CHATS("Чаты"),
    FEED("Лента"),
    MUSIC("Музыка"),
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
