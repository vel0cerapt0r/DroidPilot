package app.droidpilot

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Base64
import java.util.UUID

sealed class ImageSource {
    data class Base64Data(val encoded: String) : ImageSource()
    data class Url(val url: String) : ImageSource()
}

object ImageGenerationClient {
    const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    private const val MAX_RESPONSE_BYTES = 32 * 1024 * 1024

    fun requireSupported(apiFormat: String) {
        require(ImageApiEndpoints.supportsImageApi(apiFormat)) {
            "Генерация и редактирование изображений доступны только через OpenAI-compatible API"
        }
    }

    fun parseImageSource(responseBody: String): ImageSource {
        val root = JsonParser.parseString(responseBody).asJsonObject
        val data = root.getAsJsonArray("data")
            ?: throw IllegalArgumentException("Провайдер не вернул изображение")
        val item = data.firstOrNull()?.asJsonObject
            ?: throw IllegalArgumentException("Провайдер не вернул изображение")
        val encoded = item.get("b64_json")?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
        if (encoded != null) return ImageSource.Base64Data(encoded)
        val url = item.get("url")?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Провайдер не вернул ни b64_json, ни url изображения")
        return ImageSource.Url(url)
    }

    fun decodeBase64Image(encoded: String): ByteArray {
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) { "Размер изображения превышает 20 МБ или файл пуст" }
        return bytes
    }

    /** Decodes an inline base64 response. URL responses are fetched by [downloadImageBytes]. */
    fun decodeImageBytes(responseBody: String): ByteArray = when (val source = parseImageSource(responseBody)) {
        is ImageSource.Base64Data -> decodeBase64Image(source.encoded)
        is ImageSource.Url -> throw IllegalArgumentException("Провайдер вернул URL изображения; прямая загрузка по ссылке недоступна в этом вызове")
    }

    /** Downloads an image returned as a public HTTPS URL. Blocking call. */
    fun downloadImageBytes(url: String): ByteArray {
        var current = url.trim()
        repeat(4) { redirects ->
            require(WebSearchClient.isSafePublicUrl(current)) { "Провайдер вернул недопустимый адрес изображения" }
            val host = URI(current).host ?: error("Некорректный адрес изображения")
            val addresses = InetAddress.getAllByName(host)
            require(addresses.isNotEmpty() && addresses.all { WebSearchClient.isPublicAddress(it) }) {
                "Адрес изображения ведёт в локальную или служебную сеть"
            }
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "image/*")
                }
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim().orEmpty()
                    require(location.isNotEmpty()) { "Сервер вернул пустое перенаправление" }
                    current = runCatching { URL(URL(current), location).toString() }.getOrElse { error("Некорректное перенаправление") }
                    return@repeat
                }
                require(status in 200..299) { "Не удалось скачать изображение (HTTP $status)" }
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_IMAGE_BYTES) { "Размер изображения превышает 20 МБ" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                require(bytes.isNotEmpty()) { "Сервер вернул пустой файл изображения" }
                return bytes
            } finally {
                connection?.disconnect()
            }
        }
        throw IllegalArgumentException("Слишком много перенаправлений при загрузке изображения")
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
            addProperty("output_format", "png")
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
        field("output_format", "png")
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
            when (val source = parseImageSource(text)) {
                is ImageSource.Base64Data -> decodeBase64Image(source.encoded)
                is ImageSource.Url -> downloadImageBytes(source.url)
            }
        } finally {
            connection?.disconnect()
        }
    }
}
