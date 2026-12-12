package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID

object ImageGenerationClient {
    const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    private const val MAX_RESPONSE_BYTES = 32 * 1024 * 1024

    fun requireSupported(apiFormat: String) {
        require(ImageApiEndpoints.supportsImageApi(apiFormat)) {
            "Генерация и редактирование изображений доступны только через OpenAI-compatible API"
        }
    }

    fun decodeImageBytes(responseBody: String): ByteArray {
        val root = JsonParser.parseString(responseBody).asJsonObject
        val data = root.getAsJsonArray("data")
            ?: throw IllegalArgumentException("Провайдер не вернул изображение")
        val encoded = data.firstOrNull()?.asJsonObject?.get("b64_json")
            ?.takeUnless { it.isJsonNull }?.asString
            ?: throw IllegalArgumentException("Провайдер не вернул b64_json. URL-ответы пока не поддерживаются.")
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) { "Размер изображения превышает 20 МБ или файл пуст" }
        return bytes
    }

    /** Blocking call. Run from Dispatchers.IO. */
    fun generate(
        config: ProviderConfig,
        apiKey: String,
        prompt: String,
        size: String = "1024x1024"
    ): ByteArray {
        requireSupported(config.apiFormat)
        require(config.modelId.isNotBlank() && prompt.isNotBlank())
        val payload = JsonObject().apply {
            addProperty("model", config.modelId)
            addProperty("prompt", prompt)
            addProperty("size", size)
            addProperty("response_format", "b64_json")
        }.toString().toByteArray(Charsets.UTF_8)
        return request(
            ImageApiEndpoints.generation(config.baseUrl),
            apiKey,
            "application/json; charset=utf-8",
            payload
        )
    }

    /** Blocking call. Run from Dispatchers.IO. */
    fun edit(
        config: ProviderConfig,
        apiKey: String,
        prompt: String,
        imageBytes: ByteArray,
        imageMimeType: String
    ): ByteArray {
        requireSupported(config.apiFormat)
        require(config.modelId.isNotBlank() && prompt.isNotBlank())
        require(imageBytes.isNotEmpty() && imageBytes.size <= MAX_IMAGE_BYTES) { "Исходное изображение должно быть не больше 20 МБ" }
        require(imageMimeType in setOf("image/png", "image/jpeg", "image/webp")) {
            "Для редактирования поддерживаются PNG, JPEG и WebP"
        }
        val boundary = "DroidPilot-${UUID.randomUUID()}"
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write("--$boundary\r\n".toByteArray())
            body.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
            body.write(value.toByteArray(Charsets.UTF_8))
            body.write("\r\n".toByteArray())
        }
        field("model", config.modelId)
        field("prompt", prompt)
        field("response_format", "b64_json")
        val extension = when (imageMimeType) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        body.write("--$boundary\r\n".toByteArray())
        body.write("Content-Disposition: form-data; name=\"image\"; filename=\"source.$extension\"\r\n".toByteArray())
        body.write("Content-Type: $imageMimeType\r\n\r\n".toByteArray())
        body.write(imageBytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        return request(
            ImageApiEndpoints.edit(config.baseUrl),
            apiKey,
            "multipart/form-data; boundary=$boundary",
            body.toByteArray()
        )
    }

    private fun request(url: String, apiKey: String, contentType: String, payload: ByteArray): ByteArray {
        require(apiKey.isNotBlank()) { "Не указан API-ключ" }
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 180_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", contentType)
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Ответ сервера слишком большой" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            val text = response.toString(Charsets.UTF_8)
            if (status !in 200..299) throw IllegalStateException(providerHttpErrorMessage(status, text, url.substringAfterLast('/')))
            decodeImageBytes(text)
        } finally {
            connection?.disconnect()
        }
    }
}
