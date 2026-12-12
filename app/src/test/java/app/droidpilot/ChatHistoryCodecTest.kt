package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatHistoryCodecTest {
    @Test
    fun conversationRoundTripsMessagesAndAttachments() {
        val conversation = ChatConversation(
            id = "chat-1",
            title = "Проверка истории",
            updatedAt = 123456L,
            messages = listOf(
                ChatMessage("user", "Посмотри файл", attachments = listOf(
                    ChatAttachment("note.txt", "text/plain", extractedText = "Содержимое")
                )),
                ChatMessage("assistant", "Файл прочитан")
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
    fun rejectsOversizedConversation() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatHistoryCodec.decode(" ".repeat(64 * 1024 * 1024 + 1))
        }
    }
}
