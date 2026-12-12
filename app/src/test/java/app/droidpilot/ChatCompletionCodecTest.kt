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
