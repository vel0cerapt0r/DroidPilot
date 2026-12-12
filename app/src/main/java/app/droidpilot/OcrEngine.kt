package app.droidpilot

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * On-device Russian + English OCR. Language data is downloaded once and kept
 * in app-private storage; recognition itself runs locally without API keys.
 */
object OcrEngine {
    private const val DATA_COMMIT = "87416418657359cb625c412a48b6e1d6d41c29bd"
    private const val MAX_MODEL_BYTES = 20L * 1024L * 1024L
    private val languages = listOf("rus", "eng")
    private var engine: TessBaseAPI? = null
    private var initializedFor: String? = null

    @Synchronized
    fun recognize(context: Context, bitmap: Bitmap): String {
        val root = File(context.filesDir, "tesseract")
        val dataDir = File(root, "tessdata")
        if (!dataDir.exists() && !dataDir.mkdirs()) error("Не удалось создать каталог OCR")
        languages.forEach { language -> ensureModel(File(dataDir, "$language.traineddata"), language) }

        val api = engine ?: TessBaseAPI().also { created ->
            if (!created.init(root.absolutePath, "rus+eng")) {
                created.recycle()
                error("Не удалось инициализировать русский OCR")
            }
            created.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            engine = created
            initializedFor = root.absolutePath
        }
        if (initializedFor != root.absolutePath) {
            api.recycle()
            engine = null
            initializedFor = null
            return recognize(context, bitmap)
        }
        return try {
            api.setImage(bitmap)
            OcrTextProcessor.clean(api.getUTF8Text())
        } finally {
            runCatching { api.clear() }
        }
    }

    private fun ensureModel(target: File, language: String) {
        if (target.isFile && target.length() in 1_000_000L..MAX_MODEL_BYTES) return
        val temp = File(target.parentFile, target.name + ".part")
        val url = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$DATA_COMMIT/$language.traineddata")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 45_000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        try {
            connection.connect()
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "Не удалось загрузить OCR-модель $language (HTTP ${connection.responseCode})"
            }
            check(connection.url.host == "raw.githubusercontent.com") { "Недопустимый источник OCR-модели" }
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_MODEL_BYTES) { "OCR-модель $language превышает допустимый размер" }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            check(total >= 1_000_000L) { "Загружена неполная OCR-модель $language" }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Не удалось сохранить OCR-модель $language" }
        } finally {
            connection.disconnect()
            if (temp.exists()) temp.delete()
        }
    }
}
