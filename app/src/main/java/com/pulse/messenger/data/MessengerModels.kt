package com.pulse.messenger.data

data class MessageUi(
    val id: Long,
    val text: String,
    val time: String,
    val isMine: Boolean,
    val read: Boolean = true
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
    val messages: List<MessageUi> = emptyList()
)

data class ContactUi(
    val name: String,
    val initials: String,
    val subtitle: String,
    val online: Boolean = false
)

enum class MainTab(val label: String) {
    CHATS("Чаты"),
    CONTACTS("Контакты"),
    CALLS("Звонки"),
    PROFILE("Профиль")
}
