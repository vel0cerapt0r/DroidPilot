package app.droidpilot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Html
import android.util.Base64
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

object ChatAttachmentReader {
    private const val MAX_FILE_BYTES = 12 * 1024 * 1024
    private const val MAX_TEXT_CHARS = 100_000
    private const val MAX_ARCHIVE_TEXT_BYTES = 4 * 1024 * 1024
    private const val MAX_ARCHIVE_ENTRY_BYTES = 512 * 1024
    private const val MAX_ARCHIVE_ENTRIES = 100

    fun read(context: Context, uri: Uri): ChatAttachment {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "attachment"
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = resolver.getType(uri) ?: mimeFromName(name)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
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
            mime.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp") -> {
                val normalized = normalizeImage(bytes, mime)
                ChatAttachment(name, normalized.first, dataBase64 = Base64.encodeToString(normalized.second, Base64.NO_WRAP))
            }
            mime == "application/pdf" || extension == "pdf" ->
                ChatAttachment(name, "application/pdf", extractedText = extractPdf(context, bytes))
            extension in setOf("docx", "pptx", "xlsx", "odt", "ods", "odp", "epub", "zip") ->
                ChatAttachment(name, mime, extractedText = extractZipText(bytes, extension))
            extension == "rtf" ->
                ChatAttachment(name, "text/rtf", extractedText = extractRtf(bytes.toString(Charsets.UTF_8)))
            mime.startsWith("text/") || extension in TEXT_EXTENSIONS ->
                ChatAttachment(name, mime, extractedText = bytes.toString(Charsets.UTF_8).take(MAX_TEXT_CHARS))
            else -> error("Формат $name не поддерживается. Поддерживаются JPEG/PNG/WebP, PDF, DOCX/XLSX/PPTX, ODT/ODS/ODP, EPUB, ZIP с текстовыми файлами, RTF, TXT, CSV, JSON, XML, HTML, YAML и SQL.")
        }
    }

    private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql")

    private fun normalizeImage(bytes: ByteArray, sourceMime: String): Pair<String, ByteArray> {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val width = info.size.width
                    val height = info.size.height
                    val scale = minOf(1f, 2048f / maxOf(width, height).toFloat())
                    if (scale < 1f) decoder.setTargetSize((width * scale).toInt(), (height * scale).toInt())
                }
            }.getOrNull()
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } ?: error("Не удалось прочитать изображение. Попробуйте сохранить его в JPEG или PNG.")
        val format = if (sourceMime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val outputMime = if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg"
        val output = ByteArrayOutputStream()
        val quality = if (format == Bitmap.CompressFormat.PNG) 100 else 88
        check(bitmap.compress(format, quality, output)) { "Не удалось подготовить изображение для модели" }
        bitmap.recycle()
        return outputMime to output.toByteArray()
    }

    private fun extractPdf(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context)
        PDDocument.load(ByteArrayInputStream(bytes)).use { document ->
            require(document.numberOfPages <= 200) { "PDF содержит более 200 страниц. Разделите документ на части." }
            return PDFTextStripper().getText(document).take(MAX_TEXT_CHARS)
                .ifBlank { "В PDF не найден текст. Вероятно, это скан: для него потребуется OCR." }
        }
    }

    private fun extractZipText(bytes: ByteArray, extension: String): String {
        val selected = linkedMapOf<String, String>()
        var totalBytes = 0
        var entriesSeen = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entriesSeen++
                require(entriesSeen <= MAX_ARCHIVE_ENTRIES) { "В архиве слишком много файлов" }
                if (!entry.isDirectory && isRelevantEntry(entry.name, extension)) {
                    val remaining = MAX_ARCHIVE_TEXT_BYTES - totalBytes
                    require(remaining > 0) { "Извлечённый текст архива превышает 4 МБ" }
                    val extracted = readLimited(zip, minOf(MAX_ARCHIVE_ENTRY_BYTES, remaining))
                    totalBytes += extracted.size
                    selected[entry.name] = extracted.toString(Charsets.UTF_8)
                }
                zip.closeEntry()
            }
        }
        val text = selected.toSortedMap().entries.joinToString("\n\n") { (entryName, raw) ->
            val plain = when {
                entryName.endsWith(".xml", true) || entryName.endsWith(".xhtml", true) ||
                    entryName.endsWith(".html", true) || entryName.endsWith(".htm", true) ->
                    Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString()
                else -> raw
            }
            "[Файл внутри архива: $entryName]\n$plain"
        }.trim()
        return text.take(MAX_TEXT_CHARS).ifBlank {
            if (extension == "zip") "Архив не содержит поддерживаемых текстовых файлов."
            else "Не удалось извлечь текст из документа."
        }
    }

    private fun isRelevantEntry(path: String, extension: String): Boolean {
        val lower = path.lowercase()
        return when (extension) {
            "docx" -> lower == "word/document.xml"
            "pptx" -> lower.startsWith("ppt/slides/slide") && lower.endsWith(".xml")
            "xlsx" -> lower == "xl/sharedstrings.xml" || (lower.startsWith("xl/worksheets/sheet") && lower.endsWith(".xml"))
            "odt", "ods", "odp" -> lower == "content.xml"
            "epub" -> lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")
            "zip" -> lower.substringAfterLast('.', "") in TEXT_EXTENSIONS
            else -> false
        }
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "Слишком большой текстовый файл внутри архива" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun extractRtf(source: String): String {
        val text = source
            .replace(Regex("""\\'([0-9a-fA-F]{2})""")) { match ->
                match.groupValues[1].toInt(16).toChar().toString()
            }
            .replace(Regex("""\\par[d]?\b"""), "\n")
            .replace(Regex("""\\tab\b"""), "\t")
            .replace(Regex("""\\u(-?\d+)\??""")) { match ->
                match.groupValues[1].toIntOrNull()?.let { it.toChar().toString() } ?: ""
            }
            .replace(Regex("""\\[a-zA-Z]+-?\d* ?"""), "")
            .replace(Regex("""\\([{}\\])"""), "$1")
            .replace(Regex("""\\[\r\n]+"""), "")
            .replace("{", "").replace("}", "")
        return text.replace(Regex("\n{3,}"), "\n\n").trim().take(MAX_TEXT_CHARS)
    }

    private fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "rtf" -> "text/rtf"
        "txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql" -> "text/plain"
        else -> "application/octet-stream"
    }
}
