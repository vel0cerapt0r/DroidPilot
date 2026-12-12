package app.droidpilot

import com.google.gson.JsonArray
import com.google.gson.JsonObject

object WebSearchMcpTools {
    fun create(): List<McpTool> = listOf(
        McpTool(
            name = "web.search",
            description = "Search the public web for current information. Use for recent events, current prices, changing facts, or whenever verification is needed. Return source URLs and snippets; open important sources with web.open.",
            inputSchema = objectSchema("query" to "string")
        ) { args ->
            WebSearchClient.search(args.get("query")?.asString ?: error("query is required"))
        },
        McpTool(
            name = "web.open",
            description = "Open a public HTTPS webpage returned by web.search and extract its readable text. Never use private, local, or arbitrary non-HTTPS addresses.",
            inputSchema = objectSchema("url" to "string")
        ) { args ->
            WebSearchClient.open(args.get("url")?.asString ?: error("url is required"))
        }
    )

    private fun objectSchema(vararg fields: Pair<String, String>) = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject().apply {
            fields.forEach { (name, type) ->
                add(name, JsonObject().apply { addProperty("type", type) })
            }
        })
        add("required", JsonArray().apply { fields.forEach { add(it.first) } })
    }
}
