package app.droidpilot

import com.google.gson.JsonParser

/**
 * Some OpenAI-compatible routers/models print a function invocation instead of
 * returning a structured tool_calls field. Only normalize the one safe,
 * explicitly supported PDF command; never interpret arbitrary assistant text
 * as executable code.
 */
internal object PlainTextPdfToolCallParser {
    private const val PREFIX = "document.create_pdf"

    fun parse(text: String?): ChatToolCall? {
        val candidate = text?.trim() ?: return null
        if (!candidate.startsWith(PREFIX)) return null
        val remainder = candidate.substring(PREFIX.length).trim()
        if (!remainder.startsWith("(") || !remainder.endsWith(")")) return null

        val json = remainder.substring(1, remainder.length - 1).trim()
        if (json.isEmpty()) return null
        val arguments = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null
        if (!arguments.has("text") && !arguments.has("content")) return null

        return ChatToolCall(
            id = "plain-text-pdf-call",
            name = PdfDocumentMcpTools.TOOL_NAME,
            arguments = arguments.toString()
        )
    }
}
