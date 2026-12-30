package com.pulse.messenger.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local demo storage. Replace with a remote repository when the backend is connected. */
class LocalMessengerStore(context: Context) {
    private val preferences = context.getSharedPreferences("pulse_messenger", Context.MODE_PRIVATE)

    fun loadChats(): List<ChatUi> {
        val raw = preferences.getString(KEY_CHATS, null) ?: return sampleChats()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (i in 0 until json.length()) {
                    val item = json.getJSONObject(i)
                    val messageJson = item.optJSONArray("messages") ?: JSONArray()
                    val messages = buildList {
                        for (j in 0 until messageJson.length()) {
                            val m = messageJson.getJSONObject(j)
                            add(
                                MessageUi(
                                    id = m.optLong("id"),
                                    text = m.optString("text"),
                                    time = m.optString("time"),
                                    isMine = m.optBoolean("isMine"),
                                    read = m.optBoolean("read", true),
                                    messageType = m.optString("messageType", "text"),
                                    serverId = m.optString("serverId").takeIf { it.isNotBlank() },
                                    clientMessageId = m.optString("clientMessageId").takeIf { it.isNotBlank() },
                                    topicId = m.optString("topicId").takeIf { it.isNotBlank() },
                                    threadRootId = m.optString("threadRootId").takeIf { it.isNotBlank() },
                                    replyToServerId = m.optString("replyToServerId").takeIf { it.isNotBlank() },
                                    replyPreview = m.optString("replyPreview").takeIf { it.isNotBlank() },
                                    edited = m.optBoolean("edited"),
                                    deleted = m.optBoolean("deleted"),
                                    pinned = m.optBoolean("pinned"),
                                    reactions = run {
                                        val reactionArray = m.optJSONArray("reactions") ?: JSONArray()
                                        (0 until reactionArray.length()).mapNotNull { reactionIndex ->
                                            val reaction = reactionArray.optJSONObject(reactionIndex) ?: return@mapNotNull null
                                            MessageReaction(
                                                emoji = reaction.optString("emoji"),
                                                count = reaction.optInt("count"),
                                                reactedByMe = reaction.optBoolean("reactedByMe")
                                            )
                                        }
                                    }
                                )
                            )
                        }
                    }
                    add(
                        ChatUi(
                            id = item.optString("id"),
                            title = item.optString("title"),
                            initials = item.optString("initials"),
                            subtitle = item.optString("subtitle"),
                            lastMessage = item.optString("lastMessage"),
                            time = item.optString("time"),
                            unread = item.optInt("unread"),
                            online = item.optBoolean("online"),
                            pinned = item.optBoolean("pinned"),
                            muted = item.optBoolean("muted"),
                            archived = item.optBoolean("archived"),
                            favorite = item.optBoolean("favorite"),
                            folderName = item.optString("folderName").takeIf { it.isNotBlank() && it != "null" },
                            kind = runCatching { ChatKind.valueOf(item.optString("kind")) }.getOrDefault(ChatKind.PERSONAL),
                            messages = messages,
                            otherUserId = item.optString("otherUserId").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.getOrElse { sampleChats() }
    }

    fun saveChats(chats: List<ChatUi>) {
        val json = JSONArray()
        chats.forEach { chat ->
            val messages = JSONArray()
            chat.messages.forEach { message ->
                messages.put(
                    JSONObject().apply {
                        put("id", message.id)
                        put("text", message.text)
                        put("time", message.time)
                        put("isMine", message.isMine)
                        put("read", message.read)
                        put("messageType", message.messageType)
                        put("serverId", message.serverId)
                        put("clientMessageId", message.clientMessageId)
                        put("topicId", message.topicId)
                        put("threadRootId", message.threadRootId)
                        put("replyToServerId", message.replyToServerId)
                        put("replyPreview", message.replyPreview)
                        put("edited", message.edited)
                        put("deleted", message.deleted)
                        put("pinned", message.pinned)
                        put("reactions", JSONArray().apply {
                            message.reactions.forEach { reaction ->
                                put(JSONObject().put("emoji", reaction.emoji).put("count", reaction.count).put("reactedByMe", reaction.reactedByMe))
                            }
                        })
                    }
                )
            }
            json.put(
                JSONObject().apply {
                    put("id", chat.id)
                    put("title", chat.title)
                    put("initials", chat.initials)
                    put("subtitle", chat.subtitle)
                    put("lastMessage", chat.lastMessage)
                    put("time", chat.time)
                    put("unread", chat.unread)
                    put("online", chat.online)
                    put("pinned", chat.pinned)
                    put("muted", chat.muted)
                    put("archived", chat.archived)
                    put("favorite", chat.favorite)
                    put("folderName", chat.folderName)
                    put("kind", chat.kind.name)
                    put("otherUserId", chat.otherUserId)
                    put("messages", messages)
                }
            )
        }
        preferences.edit().putString(KEY_CHATS, json.toString()).apply()
    }

    companion object {
        private const val KEY_CHATS = "chats_json"

        fun currentTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        fun sampleChats(): List<ChatUi> = listOf(
            ChatUi(
                id = "chat_alex", title = "Александр", initials = "АС", subtitle = "был(а) недавно",
                lastMessage = "Тогда договорились!", time = "21:48", unread = 2, online = true, pinned = true,
                messages = listOf(
                    MessageUi(1, "Привет! Как у тебя дела?", "21:42", false),
                    MessageUi(2, "Всё отлично, спасибо 🙂", "21:44", true),
                    MessageUi(3, "Завтра увидимся?", "21:46", false),
                    MessageUi(4, "Конечно! Тогда договорились!", "21:48", false)
                )
            ),
            ChatUi(
                id = "chat_team", title = "Команда проекта", initials = "КП", subtitle = "12 участников",
                lastMessage = "Мария: отправила макеты", time = "21:12", unread = 5, kind = ChatKind.GROUP, pinned = true,
                messages = listOf(
                    MessageUi(11, "Коллеги, собрал основные задачи на неделю.", "20:58", false),
                    MessageUi(12, "Отлично, посмотрю сегодня вечером", "21:02", true),
                    MessageUi(13, "Мария: отправила макеты", "21:12", false)
                )
            ),
            ChatUi(
                id = "chat_maria", title = "Мария", initials = "М", subtitle = "в сети",
                lastMessage = "Фото", time = "20:36", online = true,
                messages = listOf(
                    MessageUi(21, "Посмотри, что получилось!", "20:31", false),
                    MessageUi(22, "Очень красиво!", "20:34", true),
                    MessageUi(23, "Фото", "20:36", false)
                )
            ),
            ChatUi(
                id = "chat_news", title = "Pulse Новости", initials = "P", subtitle = "Канал · 8,4 тыс. подписчиков",
                lastMessage = "Что нового в технологиях сегодня", time = "19:05", kind = ChatKind.CHANNEL,
                messages = listOf(MessageUi(31, "Что нового в технологиях сегодня", "19:05", false))
            ),
            ChatUi(
                id = "chat_ivan", title = "Иван Петров", initials = "ИП", subtitle = "был(а) 15 минут назад",
                lastMessage = "Созвонимся попозже", time = "18:54",
                messages = listOf(
                    MessageUi(41, "Есть минутка обсудить идею?", "18:49", false),
                    MessageUi(42, "Да, конечно", "18:50", true),
                    MessageUi(43, "Созвонимся попозже", "18:54", false)
                )
            ),
            ChatUi(
                id = "chat_family", title = "Семья ❤️", initials = "С", subtitle = "6 участников",
                lastMessage = "Мама: Не забудьте про выходные", time = "Вчера", unread = 1, kind = ChatKind.GROUP,
                messages = listOf(MessageUi(51, "Мама: Не забудьте про выходные", "Вчера", false))
            )
        )
    }
}
