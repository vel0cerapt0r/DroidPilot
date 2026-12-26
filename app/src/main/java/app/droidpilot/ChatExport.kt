package app.droidpilot

/** Converts a conversation to a plain Markdown document for sharing or archiving. */
object ChatExport {
    fun toMarkdown(title: String, messages: List<ChatMessage>): String = buildString {
        append("# ").append(title.ifBlank { "Чат DroidPilot" }).append("\n\n")
        messages.filterNot { it.role == "system" }.forEach { message ->
            val who = when (message.role) {
                "user" -> "Вы"
                "assistant" -> "DroidPilot"
                else -> message.role
            }
            append("## ").append(who).append("\n\n")
            if (message.content.isNotBlank()) append(message.content.trim()).append("\n\n")
            message.codePreview?.takeIf { it.isNotBlank() }?.let { code ->
                append("```python\n").append(code.trim()).append("\n```\n\n")
            }
            message.attachments.forEach { append("- Вложение: ").append(it.fileName).append("\n") }
            message.generatedFiles.forEach { append("- Файл: ").append(it.fileName).append("\n") }
            if (message.attachments.isNotEmpty() || message.generatedFiles.isNotEmpty()) append("\n")
        }
    }
}
