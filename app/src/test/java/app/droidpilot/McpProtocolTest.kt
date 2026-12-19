package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {
    @Test
    fun initializeReturnsMcpProtocolAndToolCapability() {
        val response = McpProtocol().handle("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""")
        val root = JsonParser.parseString(response!!).asJsonObject
        assertEquals("2.0", root.get("jsonrpc").asString)
        assertEquals("2024-11-05", root.getAsJsonObject("result").get("protocolVersion").asString)
        assertTrue(root.getAsJsonObject("result").getAsJsonObject("capabilities").has("tools"))
    }

    @Test
    fun toolsListReturnsRegisteredToolDefinitions() {
        val protocol = McpProtocol(listOf(
            McpTool("phone.status", "Get phone status", JsonObject(), { "ready" })
        ))
        val response = protocol.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        val tools = JsonParser.parseString(response!!).asJsonObject
            .getAsJsonObject("result").getAsJsonArray("tools")
        assertEquals("phone.status", tools[0].asJsonObject.get("name").asString)
    }

    @Test
    fun toolsCallReturnsTextContentFromRegisteredHandler() {
        val protocol = McpProtocol(listOf(
            McpTool("phone.status", "Get phone status", JsonObject(), { "ready" })
        ))
        val response = protocol.handle("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone.status","arguments":{}}}""")
        val result = JsonParser.parseString(response!!).asJsonObject.getAsJsonObject("result")
        assertEquals("ready", result.getAsJsonArray("content")[0].asJsonObject.get("text").asString)
        assertFalse(result.get("isError").asBoolean)
    }

    @Test
    fun openAiDefinitionsExposeRegisteredMcpFunctions() {
        val protocol = McpProtocol(listOf(
            McpTool("phone.status", "Get status", JsonObject().apply { addProperty("type", "object") }, { "ready" })
        ))
        val function = protocol.openAiToolDefinitions().single().getAsJsonObject("function")
        assertEquals("phone.status", function.get("name").asString)
        assertTrue(function.has("parameters"))
    }

    @Test
    fun reportsWhetherToolIsActuallyRegistered() {
        val protocol = McpProtocol(listOf(
            McpTool("python.execute", "Run Python", JsonObject(), { "done" })
        ))

        assertTrue(protocol.hasTool("python.execute"))
        assertFalse(protocol.hasTool("shell.execute"))
    }

    @Test
    fun restrictedProtocolHidesAndRejectsToolsOutsideAllowlist() {
        var forbiddenExecuted = false
        val protocol = McpProtocol(
            tools = listOf(
                McpTool("web.search", "Search", JsonObject(), { "found" }),
                McpTool("file.create", "Create", JsonObject(), {
                    forbiddenExecuted = true
                    "created"
                })
            ),
            allowedToolNames = setOf("web.search")
        )

        assertTrue(protocol.hasTool("web.search"))
        assertFalse(protocol.hasTool("file.create"))
        val listed = JsonParser.parseString(
            protocol.handle("""{"jsonrpc":"2.0","id":20,"method":"tools/list"}""")!!
        ).asJsonObject.getAsJsonObject("result").getAsJsonArray("tools")
        assertEquals(1, listed.size())
        val response = protocol.handle(
            """{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"file.create","arguments":{}}}"""
        )
        assertTrue(JsonParser.parseString(response!!).asJsonObject.getAsJsonObject("result").get("isError").asBoolean)
        assertFalse(forbiddenExecuted)
    }

    @Test
    fun unknownToolReturnsToolError() {
        val protocol = McpProtocol()
        val response = protocol.handle("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"missing","arguments":{}}}""")
        assertTrue(JsonParser.parseString(response!!).asJsonObject.getAsJsonObject("result").get("isError").asBoolean)
    }

    @Test
    fun approvalGateRunsBeforeToolHandlerAndCanBlockExecution() {
        var executed = false
        var requestedTool = ""
        val protocol = McpProtocol(
            tools = listOf(McpTool("file.create", "Create file", JsonObject(), {
                executed = true
                "created"
            })),
            authorizeTool = { name, _ ->
                requestedTool = name
                "User denied this action"
            }
        )
        val response = protocol.handle("""{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"file.create","arguments":{}}}""")
        val result = JsonParser.parseString(response!!).asJsonObject.getAsJsonObject("result")
        assertEquals("file.create", requestedTool)
        assertFalse(executed)
        assertTrue(result.get("isError").asBoolean)
        assertEquals("User denied this action", result.getAsJsonArray("content")[0].asJsonObject.get("text").asString)
    }

    @Test
    fun approvedToolRunsOnlyAfterApprovalCallback() {
        var executed = false
        var approvedArguments = ""
        val protocol = McpProtocol(
            tools = listOf(McpTool("python.execute", "Run code", JsonObject(), { args ->
                executed = true
                "executed"
            })),
            authorizeTool = { name, args ->
                approvedArguments = "$name:${args.toString()}"
                null
            }
        )
        val response = protocol.handle("""{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"python.execute","arguments":{"code":"print(1)"}}}""")
        val result = JsonParser.parseString(response!!).asJsonObject.getAsJsonObject("result")
        assertTrue(executed)
        assertEquals("python.execute:{\"code\":\"print(1)\"}", approvedArguments)
        assertEquals("executed", result.getAsJsonArray("content")[0].asJsonObject.get("text").asString)
    }
}
