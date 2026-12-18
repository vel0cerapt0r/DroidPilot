package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Parses Anthropic Messages API server-sent events. Tool input is assembled from
 * input_json_delta fragments and is not exposed to the agent until the stream ends.
 */
class AnthropicStreamParser {
    private data class Block(
        var type: String = "",
        var id: String = "",
        var name: String = "",
        val text: StringBuilder = StringBuilder(),
        val inputJson: StringBuilder = StringBuilder()
    )

    private val blocks = sortedMapOf<Int, Block>()
    private val text = StringBuilder()
    private var currentEvent: String? = null

    fun accept(line: String, onTextDelta: (String) -> Unit = {}) {
        if (line.startsWith(":")) return
        if (line.startsWith("event:")) {
            currentEvent = line.removePrefix("event:").trim()
            return
        }
        if (!line.startsWith("data:")) return
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return
        runCatching {
            val root = JsonParser.parseString(payload).asJsonObject
            val type = root.get("type")?.takeUnless { it.isJsonNull }?.asString ?: currentEvent.orEmpty()
            when (type) {
                "content_block_start" -> {
                    val index = root.get("index")?.asInt ?: return
                    val content = root.getAsJsonObject("content_block") ?: JsonObject()
                    val block = blocks.getOrPut(index) { Block() }
                    block.type = content.get("type")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    block.id = content.get("id")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    block.name = content.get("name")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    content.get("text")?.takeUnless { it.isJsonNull }?.asString?.let {
                        block.text.append(it)
                        text.append(it)
                        if (it.isNotEmpty()) onTextDelta(it)
                    }
                    content.getAsJsonObject("input")?.let { block.inputJson.append(it.toString()) }
                }
                "content_block_delta" -> {
                    val index = root.get("index")?.asInt ?: return
                    val delta = root.getAsJsonObject("delta") ?: return
                    val block = blocks.getOrPut(index) { Block() }
                    when (delta.get("type")?.takeUnless { it.isJsonNull }?.asString) {
                        "text_delta" -> {
                            val value = delta.get("text")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                            block.type = "text"
                            block.text.append(value)
                            text.append(value)
                            if (value.isNotEmpty()) onTextDelta(value)
                        }
                        "input_json_delta" -> {
                            block.type = "tool_use"
                            delta.get("partial_json")?.takeUnless { it.isJsonNull }?.asString?.let(block.inputJson::append)
                        }
                    }
                }
            }
        }
    }

    fun result(): ChatAssistantTurn {
        val calls = blocks.values.filter { it.type == "tool_use" }.map { block ->
            require(block.id.isNotBlank() && block.name.isNotBlank()) { "Anthropic stream contains incomplete tool call" }
            val arguments = block.inputJson.toString().ifBlank { "{}" }
            // Validate assembled JSON before passing it to the common tool executor.
            JsonParser.parseString(arguments).asJsonObject
            ChatToolCall(block.id, block.name, arguments)
        }
        return ChatAssistantTurn(text.toString().takeIf { it.isNotBlank() }, calls)
    }
}
