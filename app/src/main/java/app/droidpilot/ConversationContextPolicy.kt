package app.droidpilot

/**
 * Bounds provider context while retaining an explicitly-labelled extraction
 * of older turns. Binary attachment payloads are never copied into summaries.
 */
object ConversationContextPolicy {
    private const val DEFAULT_RECENT_MESSAGES = 20
    private const val DEFAULT_CONTEXT_CHARS = 32_000
    private const val MAX_SUMMARY_CHARS = 6_000

    fun compact(
        messages: List<ChatMessage>,
        maxRecentMessages: Int = DEFAULT_RECENT_MESSAGES,
        maxContextChars: Int = DEFAULT_CONTEXT_CHARS
    ): List<ChatMessage> {
        if (messages.isEmpty()) return emptyList()
        require(maxRecentMessages >= 2) { "At least two recent messages must be retained" }
        require(maxContextChars > 0) { "Context character limit must be positive" }

        var start = (messages.size - maxRecentMessages).coerceAtLeast(0)
        start = safeBoundary(messages, start)
        if (start == 0 && estimatedSize(messages) <= maxContextChars) return messages

        while (start < messages.size - 2 && estimatedSize(messages.drop(start)) > maxContextChars) {
            var next = safeBoundary(messages, start + 1)
            if (next <= start) next = safeBoundary(messages, start + 2)
            if (next <= start) break
            start = next
        }

        if (start == 0) return messages
        val recent = messages.drop(start)
        // Reserve the summary message's own overhead; never force a 512-char
        // minimum that can exceed a caller's remaining context budget.
        val summaryLimit = (maxContextChars - estimatedSize(recent) - 128)
            .coerceIn(0, MAX_SUMMARY_CHARS)
        val summary = summarize(messages.take(start), summaryLimit)
        return if (summary.isBlank()) recent
        else listOf(ChatMessage("user", summary)) + recent
    }

    private fun safeBoundary(messages: List<ChatMessage>, requested: Int): Int {
        var boundary = requested.coerceIn(0, messages.size)
        if (boundary == 0) return 0

        val crossingTool = messages.getOrNull(boundary - 1)
            ?.takeIf { it.role == "tool" && !it.toolCallId.isNullOrBlank() }
            ?: messages.getOrNull(boundary)
                ?.takeIf { it.role == "tool" && !it.toolCallId.isNullOrBlank() }

        if (crossingTool != null) {
            val callId = crossingTool.toolCallId
            val callIndex = (boundary - 1 downTo 0).firstOrNull { index ->
                val message = messages[index]
                message.role == "assistant" && message.toolCalls.any { it.id == callId }
            }
            if (callIndex != null) boundary = minOf(boundary, callIndex)
        }

        if (messages.getOrNull(boundary - 1)?.let { it.role == "assistant" && it.toolCalls.isNotEmpty() } == true &&
            messages.getOrNull(boundary)?.role == "tool"
        ) {
            boundary--
        }
        return boundary
    }

    private fun estimatedSize(messages: List<ChatMessage>): Int = messages.sumOf { message ->
        message.content.length +
            message.attachments.sumOf { (it.dataBase64?.length ?: 0) + (it.extractedText?.length ?: 0) } +
            message.toolCalls.sumOf { it.name.length + it.arguments.length } +
            128
    }

    private fun summarize(messages: List<ChatMessage>, limit: Int): String {
        val lines = mutableListOf<String>()
        messages.forEach { message ->
            val line = when (message.role) {
                "user" -> "Пользователь: ${message.content.compactText(420)}"
                "assistant" -> buildString {
                    if (message.content.isNotBlank()) append("Ассистент: ${message.content.compactText(520)}")
                    if (message.toolCalls.isNotEmpty()) {
                        if (isNotEmpty()) append(" ")
                        append("Вызовы инструментов: ")
                        append(message.toolCalls.joinToString("; ") { call ->
                            "${call.name} ${call.arguments.compactText(140)}"
                        })
                    }
                }
                "tool" -> "Результат ${message.name ?: "инструмента"}: ${message.content.compactText(240)}"
                else -> "${message.role}: ${message.content.compactText(320)}"
            }.trim()

            if (line.isNotBlank()) lines += line
            message.attachments.forEach { attachment ->
                val extracted = attachment.extractedText?.takeIf { it.isNotBlank() }?.compactText(220)
                lines += buildString {
                    append("Вложение: ${attachment.fileName}")
                    if (extracted != null) append(" — $extracted")
                }
            }
        }

        val header = "Сводка предыдущей части диалога (автоматическое извлечение; детали могут быть сокращены):\n"
        if (limit < header.length) return ""
        val output = StringBuilder(header)
        for (line in lines) {
            val addition = "\n- $line"
            if (output.length + addition.length > limit) {
                val remaining = limit - output.length
                if (remaining > 16) output.append(addition.take(remaining))
                break
            }
            output.append(addition)
        }
        return output.toString()
    }

    private fun String.compactText(maxLength: Int): String =
        replace(Regex("\\s+"), " ").trim().let { value ->
            if (value.length <= maxLength) value else value.take(maxLength - 1) + "…"
        }
}
