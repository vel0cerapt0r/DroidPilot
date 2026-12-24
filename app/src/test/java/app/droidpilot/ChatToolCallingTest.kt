package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatToolCallingTest {
    @Test
    fun requestIncludesMcpToolsAsOpenAiFunctionTools() {
        val tool = JsonObject().apply {
            addProperty("type", "function")
            add("function", JsonObject().apply {
                addProperty("name", "phone.status")
                addProperty("description", "Get status")
                add("parameters", JsonObject().apply { addProperty("type", "object") })
            })
        }
        val request = JsonParser.parseString(
            ChatCompletionCodec.requestJson("model", listOf(ChatMessage("user", "status")), listOf(tool))
        ).asJsonObject
        val function = request.getAsJsonArray("tools")[0].asJsonObject.getAsJsonObject("function")
        assertEquals("phone.status", function.get("name").asString)
        assertEquals("auto", request.get("tool_choice").asString)
    }

    @Test
    fun requestCanRequireToolChoiceForExplicitExecutionTasks() {
        val tool = JsonObject().apply {
            addProperty("type", "function")
            add("function", JsonObject().apply {
                addProperty("name", "python.execute")
                addProperty("description", "Run Python")
                add("parameters", JsonObject().apply { addProperty("type", "object") })
            })
        }
        val request = JsonParser.parseString(
            ChatCompletionCodec.requestJson(
                "model",
                listOf(ChatMessage("user", "Создай код и запусти его")),
                listOf(tool),
                toolChoice = "required"
            )
        ).asJsonObject
        assertEquals("required", request.get("tool_choice").asString)
    }

    @Test
    fun parsesAssistantToolCalls() {
        val response = """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call-1","type":"function","function":{"name":"phone.status","arguments":"{}"}}]}}]}"""
        val turn = ChatCompletionCodec.parseAssistantTurn(response)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("phone.status", turn.toolCalls[0].name)
        assertTrue(turn.content.isNullOrEmpty())
    }

    @Test
    fun parsesContentPartsAndObjectArgumentsFromCompatibleProviders() {
        val response = """{"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":"Готово "},{"type":"text","text":"к запуску"}],"tool_calls":[{"type":"function","function":{"name":"python.execute","arguments":{"code":"print(1)"}}}]}}]}"""
        val turn = ChatCompletionCodec.parseAssistantTurn(response)
        assertEquals("Готово к запуску", turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("call-0", turn.toolCalls[0].id)
        assertEquals(SandboxMcpTools.TOOL_NAME, turn.toolCalls[0].name)
        assertEquals("print(1)", JsonParser.parseString(turn.toolCalls[0].arguments).asJsonObject.get("code").asString)
    }
}