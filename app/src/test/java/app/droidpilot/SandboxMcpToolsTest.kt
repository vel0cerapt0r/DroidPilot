package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxMcpToolsTest {
    @Test
    fun exposesPythonExecutionToolAndReturnsSandboxOutput() {
        var receivedCode = ""
        var receivedTimeout = 0
        val tool = SandboxMcpTools.create { code, timeout ->
            receivedCode = code
            receivedTimeout = timeout
            "42"
        }
        assertEquals(SandboxMcpTools.TOOL_NAME, tool.name)
        assertTrue(tool.description.contains("isolated on-device sandbox"))
        val result = tool.handler(JsonObject().apply {
            addProperty("code", "print(6 * 7)")
            addProperty("timeoutMs", 30_000)
        })
        assertEquals("print(6 * 7)", receivedCode)
        assertEquals(SandboxPolicy.MAX_TIMEOUT_MS.toInt(), receivedTimeout)
        assertEquals("42", result)
    }

    @Test
    fun localPythonToolIsRegisteredBeforePhoneControlGating() {
        val tools = mutableListOf<McpTool>()

        registerLocalMcpTools(tools) { _, _, _ -> "sandbox ready" }

        assertEquals(listOf(SandboxMcpTools.TOOL_NAME), tools.map { it.name })
    }

    @Test
    fun forwardsOptionalStandardInputToSandbox() {
        var receivedStdin = ""
        val tool = SandboxMcpTools.createWithInput { _, stdin, _ ->
            receivedStdin = stdin
            "ok"
        }

        val result = tool.handler(JsonObject().apply {
            addProperty("code", "name = input()")
            addProperty("stdin", "Сергей\\n")
        })

        assertEquals("Сергей\\n", receivedStdin)
        assertEquals("ok", result)
    }

    @Test
    fun rejectsOversizedStandardInputBeforeExecution() {
        var invoked = false
        val tool = SandboxMcpTools.createWithInput { _, _, _ -> invoked = true; "unexpected" }

        val error = runCatching {
            tool.handler(JsonObject().apply {
                addProperty("code", "print('safe')")
                addProperty("stdin", "x".repeat(SandboxMcpTools.MAX_STDIN_CHARS + 1))
            })
        }.exceptionOrNull()

        assertTrue(error != null)
        assertTrue(!invoked)
    }

    @Test
    fun rejectsEmptyAndOversizedPythonBeforeExecution() {
        var invoked = false
        val tool = SandboxMcpTools.create { _, _ -> invoked = true; "unexpected" }
        val emptyError = runCatching { tool.handler(JsonObject().apply { addProperty("code", "  ") }) }.exceptionOrNull()
        assertTrue(emptyError != null)
        val largeError = runCatching {
            tool.handler(JsonObject().apply { addProperty("code", "x".repeat(SandboxPolicy.MAX_SOURCE_CHARS + 1)) })
        }.exceptionOrNull()
        assertTrue(largeError != null)
        assertTrue(!invoked)
    }

    @Test
    fun registersPythonToolInMcpAndExecutesIt() {
        val protocol = McpProtocol(listOf(SandboxMcpTools.create { _, _ -> "calculation complete" }))
        val listed = JsonParser.parseString(protocol.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).asJsonObject
        assertEquals(SandboxMcpTools.TOOL_NAME, listed.getAsJsonObject("result").getAsJsonArray("tools")[0].asJsonObject.get("name").asString)
        val response = protocol.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"python.execute","arguments":{"code":"print(1+1)"}}}""")!!
        val result = JsonParser.parseString(response).asJsonObject.getAsJsonObject("result")
        assertEquals("calculation complete", result.getAsJsonArray("content")[0].asJsonObject.get("text").asString)
        assertTrue(!result.get("isError").asBoolean)
    }
}
