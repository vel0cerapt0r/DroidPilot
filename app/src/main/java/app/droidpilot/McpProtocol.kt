package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class McpTool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val handler: (JsonObject) -> String
)

class McpProtocol(
    tools: List<McpTool> = emptyList(),
    private val serverName: String = "droidpilot",
    private val serverVersion: String = "0.1.0",
    private val authorizeTool: ((String, JsonObject) -> String?)? = null,
    allowedToolNames: Set<String>? = null
) {
    private val registeredTools = tools
        .filter { allowedToolNames == null || it.name in allowedToolNames }
        .associateBy { it.name }

    fun hasTool(name: String): Boolean = registeredTools.containsKey(name)

    fun restrictedTo(allowedNames: Set<String>): McpProtocol = McpProtocol(
        tools = registeredTools.values.toList(),
        serverName = serverName,
        serverVersion = serverVersion,
        authorizeTool = authorizeTool,
        allowedToolNames = allowedNames
    )

    fun openAiToolDefinitions(): List<JsonObject> = registeredTools.values.map { tool ->
        JsonObject().apply {
            addProperty("type", "function")
            add("function", JsonObject().apply {
                addProperty("name", tool.name)
                addProperty("description", tool.description)
                add("parameters", tool.inputSchema)
            })
        }
    }

    fun handle(rawRequest: String): String? {
        val request = runCatching { JsonParser.parseString(rawRequest).asJsonObject }
            .getOrElse { return errorResponse(JsonNull.INSTANCE, -32700, "Parse error") }
        val id = request.get("id") ?: JsonNull.INSTANCE
        val method = request.get("method")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return errorResponse(id, -32600, "Invalid Request")
        if (request.get("jsonrpc")?.asString != "2.0") {
            return errorResponse(id, -32600, "Invalid Request")
        }
        val isNotification = !request.has("id")
        val params = request.getAsJsonObject("params") ?: JsonObject()
        val response = when (method) {
            "initialize" -> success(id, JsonObject().apply {
                addProperty("protocolVersion", "2024-11-05")
                add("capabilities", JsonObject().apply { add("tools", JsonObject()) })
                add("serverInfo", JsonObject().apply {
                    addProperty("name", serverName)
                    addProperty("version", serverVersion)
                })
            })
            "ping" -> success(id, JsonObject())
            "tools/list" -> success(id, JsonObject().apply {
                add("tools", JsonArray().apply {
                    registeredTools.values.forEach { tool ->
                        add(JsonObject().apply {
                            addProperty("name", tool.name)
                            addProperty("description", tool.description)
                            add("inputSchema", tool.inputSchema)
                        })
                    }
                })
            })
            "tools/call" -> callTool(id, params)
            "notifications/initialized", "notifications/cancelled" -> null
            else -> if (isNotification) null else errorResponse(id, -32601, "Method not found")
        }
        return if (isNotification) null else response
    }

    private fun callTool(id: JsonElement, params: JsonObject): String {
        val name = params.get("name")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return errorResponse(id, -32602, "Missing tool name")
        val tool = registeredTools[name]
            ?: return success(id, toolResult("Unknown tool: $name", true))
        val args = params.getAsJsonObject("arguments") ?: JsonObject()
        val denied = runCatching { authorizeTool?.invoke(name, args) }
            .getOrElse { "Не удалось получить подтверждение: ${it.message ?: "ошибка"}" }
        if (denied != null) return success(id, toolResult(denied, true))
        val result = runCatching { tool.handler(args) }
        return success(id, result.fold(
            onSuccess = { toolResult(it, false) },
            onFailure = { toolResult(it.message ?: "Tool execution failed", true) }
        ))
    }

    private fun toolResult(text: String, isError: Boolean) = JsonObject().apply {
        add("content", JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", text)
            })
        })
        addProperty("isError", isError)
    }

    private fun success(id: JsonElement, result: JsonObject): String =
        Gson().toJson(JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", id)
            add("result", result)
        })

    private fun errorResponse(id: JsonElement, code: Int, message: String): String =
        Gson().toJson(JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            add("id", id)
            add("error", JsonObject().apply {
                addProperty("code", code)
                addProperty("message", message)
            })
        })
}