package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportTest {
    @Test
    fun markdownIncludesTitleRolesAndAttachments() {
        val messages = listOf(
            ChatMessage("system", "Служебная инструкция"),
            ChatMessage("user", "Привет", attachments = listOf(ChatAttachment("photo.png", "image/png"))),
            ChatMessage("assistant", "Ответ", codePreview = "print(1)")
        )
        val markdown = ChatExport.toMarkdown("Мой чат", messages)
        assertTrue(markdown.startsWith("# Мой чат\n\n"))
        assertTrue(markdown.contains("## Вы\n\nПривет"))
        assertTrue(markdown.contains("- Вложение: photo.png"))
        assertTrue(markdown.contains("## DroidPilot\n\nОтвет"))
        assertTrue(markdown.contains("```python\nprint(1)\n```"))
        assertFalse(markdown.contains("Служебная инструкция"))
    }

    @Test
    fun blankTitleFallsBackToDefault() {
        val markdown = ChatExport.toMarkdown("   ", listOf(ChatMessage("user", "Текст")))
        assertTrue(markdown.startsWith("# Чат DroidPilot"))
    }

    @Test
    fun largeConversationRoundTripsThroughHistoryCodec() {
        val messages = (0 until 400).map { index ->
            ChatMessage(
                role = if (index % 2 == 0) "user" else "assistant",
                content = "Сообщение номер $index. " + "текст ".repeat(40)
            )
        }
        val conversation = ChatConversation("large-chat", "Большой чат", 123L, messages)
        val decoded = ChatHistoryCodec.decode(ChatHistoryCodec.encode(conversation))
        assertEquals(conversation, decoded)
        assertEquals(400, decoded.messages.size)

        val exported = ChatExport.toMarkdown(conversation.title, decoded.messages)
        assertTrue(exported.contains("Сообщение номер 399"))
    }
}
