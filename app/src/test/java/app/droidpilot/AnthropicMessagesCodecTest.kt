package app.droidpilot

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicMessagesCodecTest {
    @Test
    fun convertsSystemAndToolDefinitionsToAnthropicMessagesShape() {
        val tools = listOf(JsonParser.parseString("""{"type":"function","function":{"name":"python.execute","description":"Run Python","parameters":{"type":"object","properties":{"code":{"type":"string"}},"required":["code"]}}}""").asJsonObject)
        val json = JsonParser.parseString(
            AnthropicMessagesCodec.requestJson(
                "claude-test",
                listOf(ChatMessage("system", "Русский"), ChatMessage("user", "Посчитай")),
                tools
            )
        ).asJsonObject
        assertEquals("claude-test", json.get("model").asString)
        assertEquals("Русский", json.get("system").asString)
        assertEquals("Посчитай", json.getAsJsonArray("messages")[0].asJsonObject.getAsJsonArray("content")[0].asJsonObject.get("text").asString)
        assertEquals("python.execute", json.getAsJsonArray("tools")[0].asJsonObject.get("name").asString)
        assertTrue(json.has("max_tokens"))
    }

    @Test
    fun parsesTextAndToolUseBlocks() {
        val response = """{"content":[{"type":"text","text":"Считаю"},{"type":"tool_use","id":"tool-1","name":"python.execute","input":{"code":"print(2+2)"}}],"stop_reason":"tool_use"}"""
        val turn = AnthropicMessagesCodec.parseAssistantTurn(response)
        assertEquals("Считаю", turn.content)
        assertEquals("tool-1", turn.toolCalls.single().id)
        assertEquals("python.execute", turn.toolCalls.single().name)
        assertEquals("""{"code":"print(2+2)"}""", turn.toolCalls.single().arguments)
    }

    @Test
    fun convertsToolResultsBackIntoUserToolResultBlocks() {
        val json = JsonParser.parseString(
            AnthropicMessagesCodec.requestJson(
                "claude-test",
                listOf(
                    ChatMessage("user", "Посчитай"),
                    ChatMessage("assistant", "", toolCalls = listOf(ChatToolCall("tool-1", "python.execute", """{"code":"print(4)"}"""))),
                    ChatMessage("tool", "4", toolCallId = "tool-1")
                )
            )
        ).asJsonObject
        val messages = json.getAsJsonArray("messages")
        val result = messages.last().asJsonObject.getAsJsonArray("content")[0].asJsonObject
        assertEquals("tool_result", result.get("type").asString)
        assertEquals("tool-1", result.get("tool_use_id").asString)
        assertEquals("4", result.get("content").asString)
    }
}
