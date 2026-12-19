package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCompletionCodecTest {
    @Test
    fun buildsOpenAiCompatibleRequestWithModelAndMessages() {
        val json = ChatCompletionCodec.requestJson(
            "example-model",
            listOf(
                ChatMessage("system", "Отвечай по-русски"),
                ChatMessage("user", "Привет")
            )
        )
        assertTrue(json.contains("\"model\":\"example-model\""))
        assertTrue(json.contains("\"role\":\"system\""))
        assertTrue(json.contains("\"content\":\"Привет\""))
        assertTrue(json.contains("\"stream\":false"))
    }

    @Test
    fun enablesServerSentEventsWhenStreamingIsRequested() {
        val json = ChatCompletionCodec.requestJson(
            "model",
            listOf(ChatMessage("user", "Покажи ответ постепенно")),
            stream = true
        )
        assertTrue(json.contains("\"stream\":true"))
    }

    @Test
    fun includesReasoningEffortOnlyWhenExplicitlySelected() {
        val messages = listOf(ChatMessage("user", "Сложная задача"))
        val automatic = ChatCompletionCodec.requestJson("model", messages)
        val high = ChatCompletionCodec.requestJson("model", messages, reasoningLevel = ReasoningLevel.HIGH)
        assertTrue(!automatic.contains("reasoning_effort"))
        assertTrue(high.contains("\"reasoning_effort\":\"high\""))
    }

    @Test
    fun parsesAssistantMessageContent() {
        val response = """{"choices":[{"message":{"role":"assistant","content":"Здравствуйте!"}}]}"""
        assertEquals("Здравствуйте!", ChatCompletionCodec.parseAssistantText(response))
    }

    @Test
    fun rejectsResponseWithoutAssistantContent() {
        val response = """{"choices":[]}"""
        assertEquals(null, ChatCompletionCodec.parseAssistantTextOrNull(response))
    }
}
