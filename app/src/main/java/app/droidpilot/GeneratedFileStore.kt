package app.droidpilot

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

data class GeneratedFileRef(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

object GeneratedFilePolicy {
    const val MAX_FILE_BYTES = 20 * 1024 * 1024

    fun validateName(fileName: String) {
        require(fileName.isNotBlank() && fileName.length <= 128) { "File name must contain 1–128 characters" }
        require(fileName == fileName.trim() && !fileName.contains('/') && !fileName.contains('\\')) {
            "File name must not contain a path"
        }
        require(fileName != "." && fileName != ".." && !fileName.contains("..")) { "Invalid file name" }
        require(fileName.none { it.code < 32 || it in "<>:\\\"|?*" }) { "File name contains unsupported characters" }
    }

    fun validateMimeType(mimeType: String) {
        require(mimeType.length in 3..128 && '/' in mimeType && mimeType.none { it.isWhitespace() }) {
            "Invalid MIME type"
        }
    }

    fun validateSize(size: Int) {
        require(size in 1..MAX_FILE_BYTES) { "File must be between 1 byte and 20 MB" }
    }
}

class GeneratedFileStore(context: Context) {
    private val directory = File(context.filesDir, "generated_files").apply { mkdirs() }

    fun create(fileName: String, mimeType: String, content: ByteArray): GeneratedFileRef {
        GeneratedFilePolicy.validateName(fileName)
        GeneratedFilePolicy.validateMimeType(mimeType)
        GeneratedFilePolicy.validateSize(content.size)
        val id = UUID.randomUUID().toString()
        val destination = File(directory, "$id.bin")
        val temporary = File(directory, "$id.tmp")
        temporary.writeBytes(content)
        check(temporary.renameTo(destination)) { "Unable to save generated file" }
        return GeneratedFileRef(id, fileName, mimeType, content.size.toLong())
    }

    fun readBytes(file: GeneratedFileRef): ByteArray {
        validateRef(file)
        val source = File(directory, "${file.id}.bin")
        check(source.isFile) { "Generated file is no longer available" }
        check(source.length() == file.sizeBytes && source.length() <= GeneratedFilePolicy.MAX_FILE_BYTES) {
            "Generated file size does not match"
        }
        return source.readBytes()
    }

    fun readTextPreview(file: GeneratedFileRef): String? {
        val textual = file.mimeType.startsWith("text/") ||
            file.mimeType.contains("json") || file.mimeType.contains("xml") ||
            file.mimeType.contains("javascript") || file.mimeType.contains("yaml")
        if (!textual) return null
        val bytes = readBytes(file)
        return bytes.toString(Charsets.UTF_8).take(200_000)
    }

    fun previewBitmap(file: GeneratedFileRef): Bitmap? {
        val bytes = readBytes(file)
        if (file.mimeType.startsWith("image/")) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (file.mimeType != "application/pdf") return null
        val temp = File.createTempFile("droidpilot-preview-", ".pdf", directory)
        return try {
            temp.writeBytes(bytes)
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return null
                    renderer.openPage(0).use { page ->
                        // Render at print-like resolution so text remains sharp when fitted to the screen.
                        val scale = minOf(2.5f, 1800f / page.width.toFloat())
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888
                        )
                        // PdfRenderer may leave untouched pixels transparent. Paint the page white first
                        // so the preview never inherits the dialog's gray surface behind the document.
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } finally {
            temp.delete()
        }
    }

    fun copyTo(context: Context, file: GeneratedFileRef, destination: Uri) {
        val bytes = readBytes(file)
        context.contentResolver.openOutputStream(destination, "w")?.use { it.write(bytes) }
            ?: error("Unable to open destination file")
    }

    fun openWithViewer(context: Context, file: GeneratedFileRef) {
        val previewDirectory = File(context.cacheDir, "generated_preview").apply { mkdirs() }
        val cached = File(previewDirectory, file.fileName)
        cached.writeBytes(readBytes(file))
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cached
        )
        val viewIntent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(
            Intent.createChooser(viewIntent, "Открыть файл")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Opens Android's share sheet with this generated file attached. */
    fun shareFile(context: Context, file: GeneratedFileRef) {
        val previewDirectory = File(context.cacheDir, "generated_preview").apply { mkdirs() }
        val cached = File(previewDirectory, file.fileName)
        cached.writeBytes(readBytes(file))
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cached
        )
        val send = Intent(Intent.ACTION_SEND).setType(file.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(
            Intent.createChooser(send, "Поделиться файлом")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Number of stored generated files and their total size in bytes. */
    fun stats(): Pair<Int, Long> {
        val files = directory.listFiles { file -> file.isFile && file.extension == "bin" }.orEmpty()
        return files.size to files.sumOf { it.length() }
    }

    /** Removes all generated files and temporary preview files. Returns how many files were removed. */
    fun clearAll(): Int {
        val files = directory.listFiles { file -> file.isFile && (file.extension == "bin" || file.extension == "tmp") }.orEmpty()
        var removed = 0
        files.forEach { if (it.delete()) removed++ }
        return removed
    }

    private fun validateRef(file: GeneratedFileRef) {
        require(file.id.matches(Regex("[A-Za-z0-9-]{36}"))) { "Invalid generated file ID" }
        GeneratedFilePolicy.validateName(file.fileName)
        GeneratedFilePolicy.validateMimeType(file.mimeType)
        require(file.sizeBytes in 1..GeneratedFilePolicy.MAX_FILE_BYTES.toLong()) { "Invalid generated file size" }
    }
}
