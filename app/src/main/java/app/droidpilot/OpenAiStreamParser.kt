package app.droidpilot

import com.google.gson.JsonParser

class OpenAiStreamParser {
    private data class ToolCallBuilder(
        var id: String = "",
        var name: String = "",
        val arguments: StringBuilder = StringBuilder()
    )

    private val text = StringBuilder()
    private val toolCalls = sortedMapOf<Int, ToolCallBuilder>()

    fun accept(line: String) {
        val payload = line.trim()
        if (!payload.startsWith("data:")) return
        val data = payload.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return
        runCatching {
            val choices = JsonParser.parseString(data).asJsonObject.getAsJsonArray("choices")
            val delta = choices?.firstOrNull()?.asJsonObject?.getAsJsonObject("delta") ?: return
            delta.get("content")?.takeUnless { it.isJsonNull }?.asString?.let(text::append)
            delta.getAsJsonArray("tool_calls")?.forEach { element ->
                val item = element.asJsonObject
                val index = item.get("index")?.asInt ?: return@forEach
                val builder = toolCalls.getOrPut(index) { ToolCallBuilder() }
                item.get("id")?.takeUnless { it.isJsonNull }?.asString?.let { builder.id += it }
                item.getAsJsonObject("function")?.let { function ->
                    function.get("name")?.takeUnless { it.isJsonNull }?.asString?.let { builder.name += it }
                    function.get("arguments")?.takeUnless { it.isJsonNull }?.asString?.let(builder.arguments::append)
                }
            }
        }
    }

    fun result(): ChatAssistantTurn = ChatAssistantTurn(
        content = text.toString().takeIf { it.isNotBlank() },
        toolCalls = toolCalls.values.map { call ->
            require(call.id.isNotBlank() && call.name.isNotBlank()) { "Stream contains incomplete tool call" }
            ChatToolCall(call.id, call.name, call.arguments.toString())
        }
    )
}
