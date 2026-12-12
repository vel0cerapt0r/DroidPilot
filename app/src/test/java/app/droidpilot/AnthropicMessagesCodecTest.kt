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
}
