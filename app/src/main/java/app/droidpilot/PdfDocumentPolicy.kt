package app.droidpilot

data class PdfDocumentInput(
    val title: String,
    val content: String
)

object PdfDocumentPolicy {
    const val MAX_CONTENT_CHARS = 100_000

    fun normalize(title: String?, content: String?, text: String?): PdfDocumentInput {
        val documentText = content?.takeIf { it.isNotBlank() }
            ?: text?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Передай текст документа в поле text или content")
        val documentTitle = title?.takeIf { it.isNotBlank() } ?: "Документ"
        return PdfDocumentInput(validate(documentTitle, documentText), documentText)
    }

    fun validate(title: String, content: String): String {
        require(title.isNotBlank() && title.length <= 160) { "Название PDF должно содержать от 1 до 160 символов" }
        require(content.isNotBlank()) { "Нельзя создать пустой PDF-документ" }
        require(content.length <= MAX_CONTENT_CHARS) { "Текст документа превышает лимит 100 000 символов" }
        return title.trim()
    }
}
