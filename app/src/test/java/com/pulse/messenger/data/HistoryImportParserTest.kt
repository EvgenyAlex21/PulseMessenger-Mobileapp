package com.pulse.messenger.data

import org.junit.Assert.*
import org.junit.Test

class HistoryImportParserTest {
    @Test
    fun parsesTelegramDesktopExportAndPreservesRepliesReactionsAndMedia() {
        val json = """
            {
              "chats": {"list": [{
                "id": 71, "name": "Тестовый чат", "type": "personal_chat",
                "messages": [
                  {"id": 100, "type": "message", "date": "2026-12-01T10:00:00", "from": {"name":"Алиса"}, "text":["Привет ",{"type":"bold","text":"мир"}], "reactions":[{"emoji":"👍","count":2}]},
                  {"id": 101, "type": "message", "date": "2026-12-01T10:01:00", "from": {"name":"Боб"}, "text":"Ответ", "reply_to_message_id":100, "photo":"photos/photo_1.jpg"}
                ]
              }]}
            }
        """.trimIndent()

        val result = HistoryImportParser.parseJson(json)
        assertEquals("telegram", result.source)
        assertEquals(1, result.conversations.size)
        val conversation = result.conversations.single()
        assertEquals("Тестовый чат", conversation.title)
        assertEquals(listOf("Алиса", "Боб"), conversation.memberNames)
        assertEquals("Привет мир", conversation.messages[0].text)
        assertEquals("👍", conversation.messages[0].reactions.single().first)
        assertEquals("100", conversation.messages[1].replyToSourceId)
        assertEquals("image", conversation.messages[1].type)
        assertEquals("photos/photo_1.jpg", conversation.messages[1].mediaPath)
    }

    @Test
    fun parsesWhatsAppMultilineAndAttachedMedia() {
        val raw = listOf(
            "12/01/2026, 10:00 - Alice: Привет",
            "продолжение строки",
            "12/01/2026, 10:01 - Bob: <attached: IMG-0001.jpg>"
        ).joinToString("\n")

        val result = HistoryImportParser.parseWhatsAppText(raw)
        assertEquals("whatsapp", result.source)
        val messages = result.conversations.single().messages
        assertEquals(2, messages.size)
        assertEquals("Привет\nпродолжение строки", messages[0].text)
        assertEquals("Alice", messages[0].sender)
        assertEquals("image", messages[1].type)
        assertEquals("IMG-0001.jpg", messages[1].mediaPath)
        assertTrue(messages.all { it.createdAt != java.time.Instant.EPOCH.toString() })
    }

    @Test
    fun detectsVkExportAndPreservesMetadata() {
        val json = """
            {
              "source": "vk", "title": "VK диалог",
              "messages": [
                {"id": 1, "sender_name": "Ирина", "body": "Первое", "created_at": "2026-11-02T11:00:00Z"},
                {"id": 2, "sender_name": "Максим", "body": "Ответ", "created_at": "2026-11-02T11:01:00Z", "reply_to": 1, "reactions": [{"emoji":"❤️"}], "attachment":"photo.jpg"}
              ]
            }
        """.trimIndent()

        val result = HistoryImportParser.parseJson(json)
        assertEquals("vk", result.source)
        assertEquals("VK диалог", result.conversations.single().title)
        val reply = result.conversations.single().messages.last()
        assertEquals("1", reply.replyToSourceId)
        assertEquals("❤️", reply.reactions.single().first)
        assertEquals("image", reply.type)
        assertEquals("photo.jpg", reply.mediaPath)
    }

    @Test
    fun doesNotInventPulseIdentityForHistoricalSenders() {
        val json = """{"source":"vk","messages":[{"id":5,"sender_name":"Старый пользователь","text":"Исторический текст","created_at":"2026-12-01T10:00:00Z"}]}"""
        val message = HistoryImportParser.parseJson(json).conversations.single().messages.single()
        assertEquals("Старый пользователь", message.sender)
        assertNull(message.replyToSourceId)
    }


    @Test
    fun parsesVkProfileSidecarAttachmentsAndUnixTimestamps() {
        val json = """
            {"messages":[
              {"id":99,"from_id":42,"date":1796209200,"text":"Фото","attachments":[{"type":"photo","photo":{"path":"photo_99.jpg"}}],"reply_message":{"id":98}}
            ]}
        """.trimIndent()
        val profiles = """{"profiles":[{"id":42,"first_name":"Анна","last_name":"Петрова"}]}"""
        val result = HistoryImportParser.parseJson(json, profiles)
        val message = result.conversations.single().messages.single()
        assertEquals("vk", result.source)
        assertEquals("Анна Петрова", message.sender)
        assertEquals("image", message.type)
        assertEquals("photo_99.jpg", message.mediaPath)
        assertEquals("98", message.replyToSourceId)
        assertNotEquals(java.time.Instant.EPOCH.toString(), message.createdAt)
    }


    @Test
    fun parsesWhatsAppUsMonthFirstAndIosBracketedTimestamps() {
        val raw = "[12/27/26, 9:05:13 PM] Alex: evening\n12/27/26, 9:06 PM - Sam: reply"
        val result = HistoryImportParser.parseWhatsAppText(raw, WhatsAppDateOrder.MONTH_DAY)
        val messages = result.conversations.single().messages
        assertEquals(2, messages.size)
        assertEquals("Alex", messages[0].sender)
        assertNotEquals(java.time.Instant.EPOCH.toString(), messages[0].createdAt)
        assertTrue(messages[0].createdAt.contains("T"))
    }

    @Test
    fun parsesWhatsAppEuropeanDotTimestampAndWarnsForAmbiguousLocale() {
        val raw = "[27.12.2026, 21:05:13] Алекс: Привет"
        val parsed = HistoryImportParser.parseWhatsAppText(raw, WhatsAppDateOrder.DAY_MONTH)
        assertEquals("2026-12-27", parsed.conversations.single().messages.single().createdAt.take(10))
        val ambiguous = HistoryImportParser.parseWhatsAppText("04/05/2026, 10:00 - Alice: Hi", WhatsAppDateOrder.LOCALE)
        assertTrue(ambiguous.warnings.isNotEmpty())
    }


    @Test
    fun parsesWhatsAppTwelveHourClockWithSecondsAndRejectsTrailingGarbage() {
        val raw = "12/27/26, 9:05:13 PM - Alex: evening"
        val parsed = HistoryImportParser.parseWhatsAppText(raw, WhatsAppDateOrder.MONTH_DAY)
        val created = java.time.Instant.parse(parsed.conversations.single().messages.single().createdAt)
        assertEquals(21, created.atZone(java.time.ZoneId.systemDefault()).hour)
        assertEquals(5, created.atZone(java.time.ZoneId.systemDefault()).minute)
        assertEquals(13, created.atZone(java.time.ZoneId.systemDefault()).second)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidWhatsAppDateInsteadOfPartiallyParsingIt() {
        HistoryImportParser.parseWhatsAppText("12/27/26garbage, 9:05 PM - Alex: invalid", WhatsAppDateOrder.MONTH_DAY)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMessagesWithoutTimestampsInsteadOfInventingEpoch() {
        HistoryImportParser.parseJson("""{"source":"vk","messages":[{"id":1,"text":"No timestamp"}]}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedInputBeforeParsing() {
        HistoryImportParser.parseJson(" ".repeat(24 * 1024 * 1024 + 1))
    }

    @Test(expected = org.json.JSONException::class)
    fun rejectsMalformedJson() {
        HistoryImportParser.parseJson("{not-json")
    }
}
