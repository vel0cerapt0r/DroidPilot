package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedMcpRuntimeApprovalTest {
    @Test
    fun runtimeProtocolUsesApprovalGateBeforeCallingToolHandler() {
        var executed = false
        val protocol = createEmbeddedMcpProtocol(
            tools = listOf(McpTool("file.create", "Create file", JsonObject()) {
                executed = true
                "created"
            }),
            toolApproval = { _, _ -> "blocked by approval policy" }
        )

        val response = protocol.handle(
            """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"file.create","arguments":{}}}"""
        )!!
        val result = JsonParser.parseString(response).asJsonObject.getAsJsonObject("result")

        assertFalse(executed)
        assertTrue(result.get("isError").asBoolean)
    }
}
