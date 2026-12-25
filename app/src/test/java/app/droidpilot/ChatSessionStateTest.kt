package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSessionStateTest {
    private fun msg(role: String, content: String) = ChatMessage(role, content)

    @Test
    fun lateReplyAfterChatSwitchDoesNotLandInAnotherChat() {
        val state = ChatSessionState()
        val chatA = mutableListOf(msg("user", "Вопрос в чате A"))
        val chatB = mutableListOf(msg("user", "Вопрос в чате B"))
        var visibleChat = "chat-a"
        val reply = state.beginReply()

        // First fragments arrive while chat A is open and belong to it.
        if (state.owns(reply) && visibleChat == "chat-a") chatA += msg("assistant", "Частичный ")
        if (state.owns(reply) && visibleChat == "chat-a") chatA[chatA.lastIndex] = chatA.last().copy(content = "Частичный ответ")

        // User switches to chat B while the reply is still streaming.
        state.cancelReply()
        visibleChat = "chat-b"

        // Late fragments and the final result must not touch chat B.
        listOf(" ответ", " целиком").forEach { fragment ->
            if (state.owns(reply) && visibleChat == "chat-b") {
                chatB += msg("assistant", fragment)
            }
        }
        if (state.owns(reply)) chatB += msg("assistant", "Итоговый ответ")

        assertFalse(state.owns(reply))
        assertEquals("Частичный ответ", chatA.last().content)
        assertEquals(listOf(msg("user", "Вопрос в чате B")), chatB)

        // A new reply in chat B gets its own token and works normally.
        val nextReply = state.beginReply()
        assertTrue(state.owns(nextReply))
        assertFalse(state.owns(reply))
        chatB += msg("assistant", "Ответ в чате B")
        assertEquals(2, chatB.size)
        assertEquals("Ответ в чате B", chatB.last().content)
    }

    @Test
    fun historyIsSavedOnceAfterStreamingCompletes() {
        val state = ChatSessionState()
        val saves = mutableListOf<List<ChatMessage>>()
        val messages = mutableListOf(msg("user", "Привет"))
        val reply = state.beginReply()
        messages += msg("assistant", "")

        fun afterTick(chatId: String, isSending: Boolean) {
            val snapshot = state.historySnapshot(messages)
            if (state.shouldSaveHistory(historyReady = true, isSending = isSending, conversationId = chatId, messages = snapshot)) {
                saves += snapshot
                state.markHistorySaved(chatId, snapshot)
            }
        }

        // Many streamed fragments arrive while the reply is running: no writes.
        listOf("При", "вет", "!").forEach { fragment ->
            if (state.owns(reply)) {
                messages[messages.lastIndex] = messages.last().copy(content = messages.last().content + fragment)
            }
            afterTick("chat-a", isSending = true)
        }
        assertTrue("История не должна писаться во время потока", saves.isEmpty())

        // Reply finished: exactly one write with the full answer.
        afterTick("chat-a", isSending = false)
        afterTick("chat-a", isSending = false)
        // Extra recompositions with the same content do not write again.
        afterTick("chat-a", isSending = false)
        assertEquals(1, saves.size)
        assertEquals("Привет!", saves.single().last().content)
        assertEquals(2, saves.single().size)
    }

    @Test
    fun snapshotKeepsPartialAnswerAndDropsEmptyPlaceholder() {
        val state = ChatSessionState()
        val withPartial = listOf(
            msg("user", "Вопрос"),
            ChatMessage("assistant", "Начало ответа")
        )
        assertEquals(withPartial, state.historySnapshot(withPartial))

        val withPlaceholder = listOf(
            msg("user", "Вопрос"),
            ChatMessage("assistant", "")
        )
        assertEquals(listOf(msg("user", "Вопрос")), state.historySnapshot(withPlaceholder))
        assertTrue(state.isStreamingPlaceholder(ChatMessage("assistant", "")))
        assertFalse(state.isStreamingPlaceholder(ChatMessage("assistant", "Текст")))
        assertFalse(state.isStreamingPlaceholder(msg("user", "")))
    }

    @Test
    fun switchingChatSavesPartialReplyOnlyOnceAndNewChatIsSavedSeparately() {
        val state = ChatSessionState()
        val saves = mutableMapOf<String, MutableList<List<ChatMessage>>>()
        fun save(chatId: String, messages: List<ChatMessage>) {
            val snapshot = state.historySnapshot(messages)
            if (state.shouldSaveHistory(historyReady = true, isSending = false, conversationId = chatId, messages = snapshot)) {
                saves.getOrPut(chatId) { mutableListOf() } += snapshot
                state.markHistorySaved(chatId, snapshot)
            }
        }

        val chatA = mutableListOf(msg("user", "Вопрос A"), ChatMessage("assistant", "Частичный"))
        val reply = state.beginReply()
        // Switch away mid-stream: the partial answer of chat A is kept, then the reply is cancelled.
        save("chat-a", chatA)
        state.cancelReply()
        assertFalse(state.owns(reply))
        save("chat-a", chatA)
        assertEquals(1, saves["chat-a"]?.size)

        val chatB = mutableListOf(msg("user", "Вопрос B"))
        save("chat-b", chatB)
        save("chat-a", chatA)
        assertEquals(1, saves["chat-b"]?.size)
        assertEquals(1, saves["chat-a"]?.size)
    }
}
