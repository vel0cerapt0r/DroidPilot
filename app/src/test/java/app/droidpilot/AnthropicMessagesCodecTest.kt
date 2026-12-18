package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicMessagesCodecTest {
    @Test
    fun includesThinkingBudgetOnlyWhenExplicitlySelected() {
        val messages = listOf(ChatMessage("user", "Сложная задача"))
        val automatic = AnthropicMessagesCodec.requestJson("claude-model", messages)
        val high = AnthropicMessagesCodec.requestJson("claude-model", messages, reasoningLevel = ReasoningLevel.HIGH)
        assertTrue(!automatic.contains("\"thinking\""))
        assertTrue(high.contains("\"type\":\"enabled\""))
        assertTrue(high.contains("\"budget_tokens\":6144"))
        assertTrue(high.contains("\"max_tokens\":8192"))
    }
    @Test
    fun enablesServerSentEventsWhenStreamingIsRequested() {
        val messages = listOf(ChatMessage("user", "Потоковый ответ"))
        val streaming = AnthropicMessagesCodec.requestJson("claude-model", messages, stream = true)
        val ordinary = AnthropicMessagesCodec.requestJson("claude-model", messages)

        assertTrue(streaming.contains("\"stream\":true"))
        assertTrue(!ordinary.contains("\"stream\""))
    }

}
