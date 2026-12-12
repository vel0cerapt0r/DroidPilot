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
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.rendering.ImageType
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

    fun read(context: Context, uri: Uri): ChatAttachment = readAll(context, uri).first()

    fun readAll(context: Context, uri: Uri): List<ChatAttachment> {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "attachment"
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = resolver.getType(uri) ?: mimeFromName(name)
        if (mime.startsWith("video/") || extension in VIDEO_EXTENSIONS) {
            return extractVideoAttachments(context, uri, name)
        }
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
            mime.startsWith("audio/") || extension in AUDIO_EXTENSIONS -> {
                val audioMime = mime.takeIf { it.startsWith("audio/") } ?: mimeFromName(name)
                listOf(ChatAttachment(name, audioMime, dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)))
            }
            mime.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp") -> {
                val normalized = normalizeImage(context, bytes, mime)
                listOf(ChatAttachment(name, normalized.mimeType, dataBase64 = Base64.encodeToString(normalized.bytes, Base64.NO_WRAP), extractedText = normalized.ocrText))
            }
            mime == "application/pdf" || extension == "pdf" -> extractPdfAttachments(context, bytes, name)
            extension in setOf("docx", "pptx", "xlsx", "odt", "ods", "odp", "epub", "zip") ->
                listOf(ChatAttachment(name, mime, extractedText = extractZipText(bytes, extension)))
            extension == "rtf" ->
                listOf(ChatAttachment(name, "text/rtf", extractedText = extractRtf(bytes.toString(Charsets.UTF_8))))
            mime.startsWith("text/") || extension in TEXT_EXTENSIONS ->
                listOf(ChatAttachment(name, mime, extractedText = bytes.toString(Charsets.UTF_8).take(MAX_TEXT_CHARS)))
            else -> error("Формат $name не поддерживается. Поддерживаются JPEG/PNG/WebP/GIF/HEIC/HEIF/BMP, PDF, DOCX/XLSX/PPTX, ODT/ODS/ODP, EPUB, ZIP с текстовыми файлами, RTF, TXT, CSV, JSON, XML, HTML, YAML и SQL.")
        }
    }

    private data class VideoAudioExtraction(val attachment: ChatAttachment?, val note: String?)

    private fun extractVideoAudioAttachment(context: Context, uri: Uri, fileName: String): VideoAudioExtraction {
        val extractor = android.media.MediaExtractor()
        val tempFile = java.io.File.createTempFile("droidpilot-video-audio-", ".m4a", context.cacheDir)
        var muxer: android.media.MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return VideoAudioExtraction(null, "Видеофайл не содержит отдельной аудиодорожки.")
            val format = extractor.getTrackFormat(audioTrack)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME)
            if (!VideoAudioPolicy.supports(mime)) {
                return VideoAudioExtraction(null, "Аудиодорожка обнаружена, но кодек " + (mime ?: "неизвестен") + " пока не поддерживается для транскрибации. Поддерживается AAC.")
            }
            val declaredBufferSize = runCatching {
                format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)
            }.getOrDefault(1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(
                declaredBufferSize.coerceIn(64 * 1024, AudioTranscriptionClient.MAX_AUDIO_BYTES)
            )
            muxer = android.media.MediaMuxer(
                tempFile.absolutePath,
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val outputTrack = muxer.addTrack(format)
            extractor.selectTrack(audioTrack)
            muxer.start()
            muxerStarted = true
            val info = android.media.MediaCodec.BufferInfo()
            var totalSampleBytes = 0L
            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                totalSampleBytes += sampleSize
                if (!VideoAudioPolicy.withinTranscriptionLimit(totalSampleBytes)) {
                    return VideoAudioExtraction(null, "Аудиодорожка слишком большая для одного запроса (лимит 12 МБ); видеокадры всё равно приложены.")
                }
                info.set(0, sampleSize, extractor.sampleTime, extractor.sampleFlags)
                muxer.writeSampleData(outputTrack, buffer, info)
                if (!extractor.advance()) break
            }
            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null
            if (!VideoAudioPolicy.withinTranscriptionLimit(tempFile.length())) {
                return VideoAudioExtraction(null, "Не удалось подготовить аудиодорожку в пределах лимита 12 МБ.")
            }
            val audioBytes = tempFile.readBytes()
            return VideoAudioExtraction(
                ChatAttachment(fileName + ".audio.m4a", "audio/mp4",
                    dataBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)),
                null
            )
        } catch (error: Exception) {
            return VideoAudioExtraction(null, "Не удалось извлечь аудиодорожку из видео: " + (error.message ?: "формат не поддерживается"))
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            tempFile.delete()
        }
    }

    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi")
    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "ogg", "oga", "flac", "aac", "opus", "amr")

    private fun extractVideoAttachments(context: Context, uri: Uri, fileName: String): List<ChatAttachment> {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: error("Не удалось определить длительность видео")
            val timestamps = VideoFramePolicy.timestamps(durationMs)
            require(timestamps.isNotEmpty()) { "Видео пустое или не поддерживается" }
            val audio = runCatching { extractVideoAudioAttachment(context, uri, fileName) }
                .getOrElse { VideoAudioExtraction(null, "Не удалось подготовить аудиодорожку: " + (it.message ?: "ошибка обработки")) }
            val result = mutableListOf(
                ChatAttachment(
                    "$fileName — информация",
                    "text/plain",
                    extractedText = buildString {
                        append("Видео: " + fileName + "\nДлительность: " + formatVideoTimestamp(durationMs) + "\nИзвлечено ключевых кадров: " + timestamps.size + ". Видеоряд представлен кадрами с временными отметками.")
                        audio.note?.let { append("\n" + it) }
                        if (audio.attachment != null) append("\nАудиодорожка AAC подготовлена для распознавания речи.")
                    }
                )
            )
            audio.attachment?.let { result += it }
            timestamps.forEachIndexed { index, timestampMs ->
                val original = retriever.getFrameAtTime(timestampMs * 1_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return@forEachIndexed
                val scale = minOf(1f, 1280f / maxOf(original.width, original.height).toFloat())
                val frame = if (scale < 1f) {
                    Bitmap.createScaledBitmap(original, (original.width * scale).toInt().coerceAtLeast(1), (original.height * scale).toInt().coerceAtLeast(1), true)
                        .also { if (it !== original) original.recycle() }
                } else original
                try {
                    val output = ByteArrayOutputStream()
                    check(frame.compress(Bitmap.CompressFormat.JPEG, 82, output)) { "Не удалось подготовить кадр видео" }
                    result += ChatAttachment(
                        "$fileName — кадр ${index + 1}",
                        "image/jpeg",
                        dataBase64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP),
                        extractedText = "Кадр ${index + 1}, время ${formatVideoTimestamp(timestampMs)}."
                    )
                } finally {
                    frame.recycle()
                }
            }
            require(result.size > 1) { "Не удалось извлечь кадры из видео" }
            return result
        } finally {
            retriever.release()
        }
    }

    private fun formatVideoTimestamp(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1_000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
        else "%02d:%02d".format(minutes, seconds)
    }

    private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql")

    private data class NormalizedImage(val mimeType: String, val bytes: ByteArray, val ocrText: String?)

    private fun normalizeImage(context: Context, bytes: ByteArray, sourceMime: String): NormalizedImage {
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
        val ocrText = runCatching { OcrEngine.recognize(context, bitmap) }
            .getOrNull()?.take(MAX_TEXT_CHARS)?.takeIf { OcrTextProcessor.isUseful(it) }
        val format = if (sourceMime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val outputMime = if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg"
        val output = ByteArrayOutputStream()
        val quality = if (format == Bitmap.CompressFormat.PNG) 100 else 88
        check(bitmap.compress(format, quality, output)) { "Не удалось подготовить изображение для модели" }
        bitmap.recycle()
        return NormalizedImage(outputMime, output.toByteArray(), ocrText)
    }

    private fun extractPdfAttachments(context: Context, bytes: ByteArray, fileName: String): List<ChatAttachment> {
        PDFBoxResourceLoader.init(context)
        PDDocument.load(ByteArrayInputStream(bytes)).use { document ->
            require(document.numberOfPages <= 200) { "PDF содержит более 200 страниц. Разделите документ на части." }
            val text = PDFTextStripper().getText(document).take(MAX_TEXT_CHARS)
            if (OcrTextProcessor.isUseful(text)) {
                return listOf(ChatAttachment(fileName, "application/pdf", extractedText = text))
            }
            val pageCount = minOf(document.numberOfPages, 5)
            val attachments = mutableListOf(
                ChatAttachment(
                    "$fileName — скан",
                    "text/plain",
                    extractedText = "В PDF нет текстового слоя. Первые $pageCount страниц будут распознаны локальным OCR; исходные страницы также приложены как изображения для Vision-моделей."
                )
            )
            val renderer = PDFRenderer(document)
            var recognizedPages = 0
            for (page in 0 until pageCount) {
                val bitmap = renderer.renderImage(page, 1.5f, ImageType.RGB)
                val pageText = runCatching { OcrEngine.recognize(context, bitmap) }
                    .getOrNull()?.takeIf { OcrTextProcessor.isUseful(it) }
                if (pageText != null) recognizedPages++
                val output = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)
                bitmap.recycle()
                attachments += ChatAttachment(
                    "$fileName — страница ${page + 1}",
                    "image/jpeg",
                    dataBase64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP),
                    extractedText = pageText?.let { "Распознанный текст страницы ${page + 1}:\n$it" }
                )
            }
            if (recognizedPages == 0) {
                attachments.add(0, ChatAttachment(
                    "$fileName — OCR",
                    "text/plain",
                    extractedText = "Автоматическое распознавание текста не удалось. Страницы переданы изображениями; для их чтения нужна Vision-модель. Если это первый запуск OCR, проверьте доступ к загрузке языковых моделей."
                ))
            }
            return attachments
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
                if (!entry.isDirectory) {
                    val remaining = MAX_ARCHIVE_TEXT_BYTES - totalBytes
                    require(remaining > 0) { "Распакованный архив превышает безопасный лимит 4 МБ" }
                    val relevant = isRelevantEntry(entry.name, extension)
                    val entryLimit = if (relevant) minOf(MAX_ARCHIVE_ENTRY_BYTES, remaining) else remaining
                    val extracted = readLimited(zip, entryLimit)
                    totalBytes += extracted.size
                    if (relevant) selected[entry.name] = extracted.toString(Charsets.UTF_8)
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
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        "aac" -> "audio/aac"
        "opus" -> "audio/opus"
        "amr" -> "audio/amr"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "rtf" -> "text/rtf"
        "txt", "md", "csv", "json", "xml", "html", "htm", "log", "yaml", "yml", "sql" -> "text/plain"
        else -> "application/octet-stream"
    }
}
