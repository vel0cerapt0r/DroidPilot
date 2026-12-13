package app.droidpilot

object PdfDocumentPolicy {
    const val MAX_CONTENT_CHARS = 100_000

    fun validate(title: String, content: String): String {
        require(title.isNotBlank() && title.length <= 160) { "Название PDF должно содержать от 1 до 160 символов" }
        require(content.isNotBlank()) { "Нельзя создать пустой PDF-документ" }
        require(content.length <= MAX_CONTENT_CHARS) { "Текст документа превышает лимит 100 000 символов" }
        return title.trim()
    }
}
