package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatHistoryCodecTest {
    @Test
    fun conversationRoundTripsMessagesAttachmentsAndGeneratedFiles() {
        val conversation = ChatConversation(
            id = "chat-1",
            title = "Проверка истории",
            updatedAt = 123456L,
            messages = listOf(
                ChatMessage("user", "Посмотри файл", attachments = listOf(
                    ChatAttachment("note.txt", "text/plain", extractedText = "Содержимое")
                )),
                ChatMessage("assistant", "Файл прочитан", generatedFiles = listOf(GeneratedFileRef("12345678-1234-1234-1234-123456789012", "report.pdf", "application/pdf", 4096L)))
            )
        )

        assertEquals(conversation, ChatHistoryCodec.decode(ChatHistoryCodec.encode(conversation)))
    }

    @Test
    fun rejectsConversationWithoutId() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode("""{"title":"Без ID","updatedAt":1,"messages":[]}""")
        }
    }

    @Test
    fun rejectsMessageWithoutContent() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode("""{"id":"chat-1","title":"Битый чат","updatedAt":1,"messages":[{"role":"user"}]}""")
        }
    }

    @Test
    fun rejectsMessageWithNonStringRole() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode("""{"id":"chat-1","title":"Битый чат","updatedAt":1,"messages":[{"role":1,"content":"Привет"}]}""")
        }
    }

    @Test
    fun rejectsNullAttachmentList() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode("""{"id":"chat-1","title":"Битый чат","updatedAt":1,"messages":[{"role":"user","content":"Привет","attachments":null}]}""")
        }
    }

    @Test
    fun rejectsOversizedConversation() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode(" ".repeat(64 * 1024 * 1024 + 1))
        }
    }
}
