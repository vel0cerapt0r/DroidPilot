package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonObject

/**
 * Normalizes the narrowly supported tool-call markup emitted by some models
 * into a structured Python tool call. Execution still goes through MCP and
 * SandboxPolicy; arbitrary tool names or prose are never interpreted.
 */
internal object PlainTextPythonToolCallParser {
    private val invocation = Regex(
        """^<tool_call>\\s*python\\.execute\\s*<arg_key>\\s*code\\s*</arg_key>\\s*<arg_value>([\\s\\S]*?)</arg_value>(?:\\s*<arg_key>\\s*stdin\\s*</arg_key>\\s*<arg_value>([\\s\\S]*?)</arg_value>)?\\s*</tool_call>$"""
    )

    fun parse(text: String?): ChatToolCall? {
        val candidate = text?.trim() ?: return null
        val match = invocation.matchEntire(candidate) ?: return null
        val code = match.groupValues[1]
        if (code.isBlank()) return null
        val stdin = match.groupValues.getOrNull(2).orEmpty()
        val arguments = JsonObject().apply {
            addProperty("code", code)
            if (match.groups[2] != null) addProperty("stdin", stdin)
        }
        return ChatToolCall(
            id = "plain-text-python-call",
            name = SandboxMcpTools.TOOL_NAME,
            arguments = Gson().toJson(arguments)
        )
    }
}
