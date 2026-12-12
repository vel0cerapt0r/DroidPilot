package app.droidpilot

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Html
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import android.util.Base64

object ChatAttachmentReader {
    private const val MAX_FILE_BYTES = 12 * 1024 * 1024
    private const val MAX_TEXT_CHARS = 100_000

    fun read(context: Context, uri: Uri): ChatAttachment {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "attachment"
        val mime = resolver.getType(uri) ?: mimeFromName(name)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_FILE_BYTES) { "Файл $name больше 12 МБ" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Не удалось открыть файл $name")
        require(bytes.isNotEmpty()) { "Файл $name пуст" }

        return when {
            mime.startsWith("image/") -> {
                require(mime in setOf("image/jpeg", "image/png", "image/webp")) {
                    "Формат изображения $mime пока не поддерживается"
                }
                ChatAttachment(name, mime, dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            mime == "application/pdf" || name.endsWith(".pdf", true) ->
                ChatAttachment(name, "application/pdf", extractedText = extractPdf(context, bytes))
            name.endsWith(".docx", true) || name.endsWith(".pptx", true) || name.endsWith(".xlsx", true) ->
                ChatAttachment(name, mime, extractedText = extractOfficeText(bytes, name))
            mime.startsWith("text/") || name.substringAfterLast('.', "").lowercase() in
                setOf("txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql") ->
                ChatAttachment(name, mime, extractedText = bytes.toString(Charsets.UTF_8).take(MAX_TEXT_CHARS))
            else -> error("Формат $name пока не поддерживается. Поддерживаются изображения, PDF, DOCX, XLSX, PPTX и текстовые файлы.")
        }
    }

    private fun extractPdf(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context)
        PDDocument.load(ByteArrayInputStream(bytes)).use { document ->
            return PDFTextStripper().getText(document).take(MAX_TEXT_CHARS)
                .ifBlank { "В PDF не найден текст. Возможно, это скан или документ из изображений." }
        }
    }

    private fun extractOfficeText(bytes: ByteArray, fileName: String): String {
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.name.endsWith(".xml")) {
                    val relevant = when {
                        fileName.endsWith(".docx", true) -> entry.name == "word/document.xml"
                        fileName.endsWith(".pptx", true) -> entry.name.startsWith("ppt/slides/slide")
                        else -> entry.name == "xl/sharedStrings.xml" || entry.name.startsWith("xl/worksheets/sheet")
                    }
                    if (relevant) entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
                zip.closeEntry()
            }
        }
        val text = entries.toSortedMap().values.joinToString("\n") { xml ->
            Regex("<(?:[A-Za-z0-9_]+:)?t[^>]*>(.*?)</(?:[A-Za-z0-9_]+:)?t>", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml).joinToString(" ") { Html.fromHtml(it.groupValues[1], Html.FROM_HTML_MODE_LEGACY).toString() }
                .ifBlank {
                    Regex("<(?:[A-Za-z0-9_]+:)?v[^>]*>(.*?)</(?:[A-Za-z0-9_]+:)?v>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(xml).joinToString(" ") { it.groupValues[1] }
                }
        }.trim()
        return text.take(MAX_TEXT_CHARS).ifBlank { "Не удалось извлечь текст из документа." }
    }

    private fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql" -> "text/plain"
        else -> "application/octet-stream"
    }
}
