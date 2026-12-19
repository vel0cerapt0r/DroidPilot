package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationContextPolicyTest {
    @Test
    fun keepsShortConversationUnchanged() {
        val messages = listOf(
            ChatMessage("user", "Привет"),
            ChatMessage("assistant", "Здравствуйте")
        )

        assertEquals(messages, ConversationContextPolicy.compact(messages))
    }

    @Test
    fun summarizesOlderTurnsAndKeepsRecentMessages() {
        val messages = buildList {
            repeat(15) { index ->
                add(ChatMessage("user", "Вопрос $index"))
                add(ChatMessage("assistant", "Ответ $index"))
            }
        }

        val compacted = ConversationContextPolicy.compact(messages, maxRecentMessages = 6)

        assertEquals("user", compacted.first().role)
        assertTrue(compacted.first().content.contains("Вопрос 0"))
        assertTrue(compacted.first().content.contains("Ответ 0"))
        assertEquals(messages.takeLast(6), compacted.drop(1))
    }

    @Test
    fun summarizesAttachmentTextWithoutCopyingEncodedBinary() {
        val messages = listOf(
            ChatMessage(
                "user",
                "Изучи файл",
                attachments = listOf(
                    ChatAttachment(
                        fileName = "report.pdf",
                        mimeType = "application/pdf",
                        dataBase64 = "PRIVATE_BINARY_PAYLOAD",
                        extractedText = "Содержание старого отчёта"
                    )
                )
            ),
            ChatMessage("assistant", "В отчёте указаны важные условия."),
            ChatMessage("user", "Продолжим"),
            ChatMessage("assistant", "Готов продолжить.")
        )

        val compacted = ConversationContextPolicy.compact(messages, maxRecentMessages = 2)
        val summary = compacted.first().content

        assertTrue(summary.contains("report.pdf"))
        assertTrue(summary.contains("Содержание старого отчёта"))
        assertFalse(summary.contains("PRIVATE_BINARY_PAYLOAD"))
    }

    @Test
    fun doesNotSplitToolCallFromItsResultAtRecentHistoryBoundary() {
        val toolCall = ChatToolCall("call-1", "web.search", """{"query":"пример"}""")
        val messages = listOf(
            ChatMessage("user", "Старый вопрос"),
            ChatMessage("assistant", "Старый ответ"),
            ChatMessage("assistant", "Ищу.", toolCalls = listOf(toolCall)),
            ChatMessage("tool", "Результат поиска", toolCallId = "call-1", name = "web.search"),
            ChatMessage("user", "Что дальше?"),
            ChatMessage("assistant", "Вот вывод.")
        )

        val compacted = ConversationContextPolicy.compact(messages, maxRecentMessages = 2)
        val recent = compacted.drop(1)

        assertTrue(recent.any { it.toolCalls.any { call -> call.id == "call-1" } })
        assertTrue(recent.any { it.role == "tool" && it.toolCallId == "call-1" })
        assertEquals(messages.takeLast(4), recent)
    }

    @Test
    fun keepsCompactedContextWithinCharacterBudgetWhenSummaryIsRequired() {
        val messages = listOf(
            ChatMessage("user", "Старый вопрос. ".repeat(80)),
            ChatMessage("assistant", "Старый ответ. ".repeat(80)),
            ChatMessage("user", "Новый вопрос"),
            ChatMessage("assistant", "Новый ответ")
        )

        val compacted = ConversationContextPolicy.compact(
            messages,
            maxRecentMessages = 2,
            maxContextChars = 800
        )
        val estimatedSize = compacted.sumOf { message ->
            message.content.length +
                message.attachments.sumOf { (it.dataBase64?.length ?: 0) + (it.extractedText?.length ?: 0) } +
                message.toolCalls.sumOf { it.name.length + it.arguments.length } +
                128
        }

        assertTrue("Expected compacted context to fit 800 characters, got $estimatedSize", estimatedSize <= 800)
        assertEquals(messages.takeLast(2), compacted.drop(1))
    }

}
