package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Some OpenAI-compatible routers/models print a JSON envelope such as
 * `{"tool":"web.search","arguments":{...}}` instead of returning structured
 * tool_calls. Normalize it only when the named tool is registered; arbitrary
 * JSON in prose is never treated as a tool call.
 */
internal object PlainTextJsonToolCallParser {
    private val fence = Regex("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$")

    fun parse(text: String?, isKnownTool: (String) -> Boolean): ChatToolCall? {
        val raw = text?.trim() ?: return null
        val candidate = raw.replace(fence, "$1").trim()
        if (!candidate.startsWith("{")) return null
        val root = runCatching { JsonParser.parseString(candidate).asJsonObject }.getOrNull() ?: return null
        val name = root.get("tool")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        if (name.isBlank() || !isKnownTool(name)) return null
        val arguments = root.get("arguments")?.let { element ->
            when {
                element.isJsonNull -> JsonObject()
                element.isJsonObject -> element.asJsonObject
                element.isJsonPrimitive -> runCatching { JsonParser.parseString(element.asString).asJsonObject }.getOrNull()
                else -> null
            }
        } ?: return null
        return ChatToolCall(
            id = "plain-text-json-call",
            name = name,
            arguments = arguments.toString()
        )
    }
}
