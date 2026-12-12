package app.droidpilot

import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

object AudioTranscriptionClient {
    const val MAX_AUDIO_BYTES = 12 * 1024 * 1024

    /** Blocking call. Invoke from Dispatchers.IO. Requires an OpenAI-compatible transcription endpoint. */
    fun transcribe(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        fileName: String,
        mimeType: String,
        fileBytes: ByteArray
    ): String {
        require(apiKey.isNotBlank()) { "Не задан API-ключ провайдера" }
        require(modelId.isNotBlank()) { "Укажите модель транскрибации в настройках провайдера" }
        require(fileBytes.isNotEmpty() && fileBytes.size <= MAX_AUDIO_BYTES) { "Аудиофайл пуст или превышает 12 МБ" }
        val boundary = "DroidPilot-${UUID.randomUUID()}"
        val body = buildMultipartBody(modelId, fileName, mimeType, fileBytes, boundary)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(transcriptionEndpoint(baseUrl)).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 120_000
                doOutput = true
                setFixedLengthStreamingMode(body.size)
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) error(providerHttpErrorMessage(status, response, "/audio/transcriptions"))
            val transcript = runCatching {
                JsonParser.parseString(response).asJsonObject.get("text")?.asString
            }.getOrNull()?.trim()
            transcript?.takeIf { it.isNotBlank() } ?: error("Провайдер вернул пустую транскрипцию")
        } catch (error: Exception) {
            if (error is IllegalArgumentException) throw error
            throw IllegalStateException(error.message ?: "Не удалось выполнить транскрибацию аудио", error)
        } finally {
            connection?.disconnect()
        }
    }

    internal fun transcriptionEndpoint(baseUrl: String): String =
        baseUrl.trimEnd('/') + "/audio/transcriptions"

    internal fun buildMultipartBody(
        modelId: String,
        fileName: String,
        mimeType: String,
        fileBytes: ByteArray,
        boundary: String
    ): ByteArray {
        val output = ByteArrayOutputStream()
        fun writeText(value: String) = output.write(value.toByteArray(Charsets.UTF_8))
        writeText("--$boundary\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n$modelId\r\n")
        val safeName = fileName.filterNot { it.isISOControl() || it == '"' || it == '\\' }
        val safeMimeType = mimeType.takeIf {
            it.matches(Regex("[A-Za-z0-9!#        val safeName = fileName.replace("\r", "").replace("\n", "").replace("\"", "").replace("\\", "")
        writeText("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n")
        writeText("Content-Type: $mimeType\r\n\r\n")^_.+-]+/[A-Za-z0-9!#        val safeName = fileName.replace("\r", "").replace("\n", "").replace("\"", "").replace("\\", "")
        writeText("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n")
        writeText("Content-Type: $mimeType\r\n\r\n")^_.+-]+"))
        } ?: "application/octet-stream"
        writeText("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n")
        writeText("Content-Type: $safeMimeType\r\n\r\n")
        output.write(fileBytes)
        writeText("\r\n--$boundary--\r\n")
        return output.toByteArray()
    }
}
