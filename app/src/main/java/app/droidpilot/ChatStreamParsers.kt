package app.droidpilot

import com.google.gson.JsonParser
import java.net.HttpURLConnection

/** Lets the UI stop an active chat request and disconnect its HTTP connection. */
class ChatStreamControl {
    @Volatile
    var cancelled: Boolean = false
        private set

    @Volatile
    private var connection: HttpURLConnection? = null

    fun attach(value: HttpURLConnection?) {
        connection = value
        if (cancelled && value != null) runCatching { value.disconnect() }
    }

    fun cancel() {
        cancelled = true
        runCatching { connection?.disconnect() }
    }
}

/** Incrementally parses OpenAI-compatible SSE chunks into one assistant turn. */
internal class ChatCompletionStreamParser {
    private val content = StringBuilder()
    private val callIds = mutableMapOf<Int, String>()
    private val callNames = mutableMapOf<Int, StringBuilder>()
    private val callArguments = mutableMapOf<Int, StringBuilder>()
    private var done = false

    val isDone: Boolean get() = done

    fun feed(data: String): String? {
        val payload = data.trim()
        if (payload.isEmpty()) return null
        if (payload == "[DONE]") {
            done = true
            return null
        }
        val root = runCatching { JsonParser.parseString(payload).asJsonObject }.getOrNull() ?: return null
        val choices = root.getAsJsonArray("choices") ?: return null
        val choice = choices.firstOrNull()?.let { runCatching { it.asJsonObject }.getOrNull() } ?: return null
        val delta = choice.get("delta")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: choice.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
        delta?.get("content")?.let { element ->
            val text = when {
                element.isJsonNull -> ""
                element.isJsonPrimitive -> element.asString
                element.isJsonArray -> element.asJsonArray.mapNotNull { part ->
                    runCatching { part.asJsonObject.get("text")?.takeUnless { it.isJsonNull }?.asString }.getOrNull()
                }.joinToString("")
                else -> ""
            }
            if (text.isNotEmpty()) {
                content.append(text)
                return text
            }
        }
        delta?.get("tool_calls")?.takeIf { it.isJsonArray }?.asJsonArray?.forEachIndexed { position, element ->
            val item = runCatching { element.asJsonObject }.getOrNull() ?: return@forEachIndexed
            val index = item.get("index")?.takeIf { it.isJsonPrimitive }?.asInt ?: position
            item.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }?.let { callIds[index] = it }
            val function = item.get("function")?.takeIf { it.isJsonObject }?.asJsonObject
            function?.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }?.let { name ->
                callNames.getOrPut(index) { StringBuilder() }.append(name)
            }
            function?.get("arguments")?.let { args ->
                val text = if (args.isJsonPrimitive) args.asString else args.toString()
                callArguments.getOrPut(index) { StringBuilder() }.append(text)
            }
        }
        return null
    }

    fun result(): ChatAssistantTurn {
        val calls = callNames.keys.sorted().map { index ->
            ChatToolCall(
                id = callIds[index] ?: "call-$index",
                name = callNames[index]?.toString().orEmpty(),
                arguments = callArguments[index]?.toString().orEmpty().ifBlank { "{}" }
            )
        }.filter { it.name.isNotBlank() }
        return ChatAssistantTurn(content.toString().takeIf { it.isNotBlank() }, calls)
    }
}

/** Incrementally parses Anthropic Messages SSE events into one assistant turn. */
internal class AnthropicStreamParser {
    private class MutableCall(val id: String, val name: String) {
        val arguments = StringBuilder()
    }

    private val content = StringBuilder()
    private val calls = linkedMapOf<Int, MutableCall>()
    private var done = false

    val isDone: Boolean get() = done

    fun feed(event: String?, data: String): String? {
        val payload = data.trim()
        if (payload.isEmpty()) return null
        val root = runCatching { JsonParser.parseString(payload).asJsonObject }.getOrNull() ?: return null
        when (event ?: root.get("type")?.asString) {
            "message_stop" -> {
                done = true
                return null
            }
            "content_block_start" -> {
                val index = root.get("index")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                val block = root.get("content_block")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
                if (block.get("type")?.asString == "tool_use") {
                    calls[index] = MutableCall(
                        block.get("id")?.takeUnless { it.isJsonNull }?.asString ?: "call-$index",
                        block.get("name")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    )
                }
                val text = block.get("text")?.takeUnless { it.isJsonNull }?.asString
                if (!text.isNullOrEmpty()) {
                    content.append(text)
                    return text
                }
            }
            "content_block_delta" -> {
                val index = root.get("index")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                val delta = root.get("delta")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
                when (delta.get("type")?.asString) {
                    "text_delta" -> {
                        val text = delta.get("text")?.takeUnless { it.isJsonNull }?.asString
                        if (!text.isNullOrEmpty()) {
                            content.append(text)
                            return text
                        }
                    }
                    "input_json_delta" -> {
                        val partial = delta.get("partial_json")?.takeUnless { it.isJsonNull }?.asString
                        if (!partial.isNullOrEmpty()) {
                            calls.getOrPut(index) { MutableCall("call-$index", "") }.arguments.append(partial)
                        }
                    }
                }
            }
            "error" -> {
                val message = root.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("message")?.takeUnless { it.isJsonNull }?.asString
                if (!message.isNullOrBlank()) throw IllegalStateException(message)
            }
        }
        return null
    }

    fun result(): ChatAssistantTurn {
        val toolCalls = calls.toSortedMap().values.map { call ->
            ChatToolCall(call.id, call.name, call.arguments.toString().ifBlank { "{}" })
        }.filter { it.name.isNotBlank() }
        return ChatAssistantTurn(content.toString().takeIf { it.isNotBlank() }, toolCalls)
    }
}
