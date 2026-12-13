package app.droidpilot

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream

object PdfDocumentMcpTools {
    const val TOOL_NAME = "document.create_pdf"

    fun create(context: Context): McpTool = McpTool(
        name = TOOL_NAME,
        description = "Create a real downloadable PDF document. Pass the complete document text as 'text' or 'content'. 'title' is optional and defaults to 'Документ'. Example: { \"text\": \"Первое предложение. Второе предложение.\" }. The generated PDF appears in chat with preview and download actions.",
        inputSchema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("title", JsonObject().apply { addProperty("type", "string") })
                add("content", JsonObject().apply { addProperty("type", "string") })
                add("text", JsonObject().apply { addProperty("type", "string") })
                add("fileName", JsonObject().apply { addProperty("type", "string") })
            })
            add("anyOf", com.google.gson.JsonArray().apply {
                add(JsonObject().apply { add("required", com.google.gson.JsonArray().apply { add("text") }) })
                add(JsonObject().apply { add("required", com.google.gson.JsonArray().apply { add("content") }) })
            })
        }
    ) { args ->
        val input = PdfDocumentPolicy.normalize(
            title = args.get("title")?.takeUnless { it.isJsonNull }?.asString,
            content = args.get("content")?.takeUnless { it.isJsonNull }?.asString,
            text = args.get("text")?.takeUnless { it.isJsonNull }?.asString
        )
        val fileName = (args.get("fileName")?.takeUnless { it.isJsonNull }?.asString
            ?.takeIf { it.isNotBlank() } ?: "${safeFilePart(input.title)}.pdf")
            .let { if (it.endsWith(".pdf", ignoreCase = true)) it else "$it.pdf" }
        val bytes = render(input.title, input.content)
        val ref = GeneratedFileStore(context).create(fileName, "application/pdf", bytes)
        val workspaceResult = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
        val destination = workspaceResult.fold(
            onSuccess = { saved -> if (saved == null) "Рабочая папка не выбрана; файл доступен в чате." else "Копия сохранена в рабочую папку: $saved." },
            onFailure = { "Файл доступен в чате; копирование в рабочую папку не удалось: ${it.message}." }
        )
        GeneratedFileMcpTools.REF_PREFIX + com.google.gson.Gson().toJson(ref) +
            "\nPDF-документ создан. $destination Он показан пользователю с предпросмотром и скачиванием."
    }

    private fun render(title: String, content: String): ByteArray {
        val document = PdfDocument()
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = 11f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textSize = 18f
        }
        val pageWidth = 595
        val pageHeight = 842
        val left = 48f
        val right = 48f
        val bottom = 52f
        val maxWidth = pageWidth - left - right
        val lineHeight = 16f
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = 0f

        fun startPage() {
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            y = 58f
            if (pageNumber == 1) {
                page!!.canvas.drawText(title, left, y, titlePaint)
                y += 34f
            }
        }
        fun finishPage() {
            page?.let { document.finishPage(it) }
            page = null
        }
        fun ensureSpace() {
            if (page == null) startPage()
            if (y + lineHeight > pageHeight - bottom) {
                finishPage()
                startPage()
            }
        }
        fun drawLine(line: String) {
            ensureSpace()
            page!!.canvas.drawText(line, left, y, bodyPaint)
            y += lineHeight
        }
        fun wrapParagraph(paragraph: String) {
            if (paragraph.isEmpty()) {
                drawLine("")
                return
            }
            var line = StringBuilder()
            paragraph.split(Regex("\\s+")).forEach { word ->
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (bodyPaint.measureText(candidate) <= maxWidth) {
                    line = StringBuilder(candidate)
                } else {
                    if (line.isNotEmpty()) drawLine(line.toString())
                    line = StringBuilder()
                    var remaining = word
                    while (bodyPaint.measureText(remaining) > maxWidth && remaining.isNotEmpty()) {
                        var cut = remaining.length
                        while (cut > 1 && bodyPaint.measureText(remaining.substring(0, cut)) > maxWidth) cut--
                        drawLine(remaining.substring(0, cut))
                        remaining = remaining.substring(cut)
                    }
                    line.append(remaining)
                }
            }
            if (line.isNotEmpty()) drawLine(line.toString())
        }

        try {
            content.replace("\\r\\n", "\\n").replace('\\r', '\\n').split('\\n').forEach(::wrapParagraph)
            finishPage()
            val output = ByteArrayOutputStream()
            document.writeTo(output)
            return output.toByteArray()
        } finally {
            document.close()
        }
    }

    private fun safeFilePart(value: String): String =
        value.replace(Regex("[^A-Za-zА-Яа-яЁё0-9 _-]"), "").trim().take(80).ifBlank { "document" }
}
