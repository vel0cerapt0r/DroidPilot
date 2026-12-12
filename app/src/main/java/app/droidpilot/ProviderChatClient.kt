package app.droidpilot

import java.net.HttpURLConnection
import java.net.URL

data class ChatApiResult(
    val success: Boolean,
    val assistantText: String? = null,
    val message: String
)

object ProviderChatClient {
    /** Blocking call. Invoke from Dispatchers.IO, never from the main thread. */
    fun send(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>
    ): ChatApiResult {
        if (apiKey.isBlank()) return ChatApiResult(false, message = "Не задан API-ключ")
        if (modelId.isBlank()) return ChatApiResult(false, message = "Не выбрана модель")

        var connection: HttpURLConnection? = null
        return try {
            val body = ChatCompletionCodec.requestJson(modelId, messages)
            connection = (URL(baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 90_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                val message = when (status) {
                    401, 403 -> "Провайдер отклонил API-ключ или доступ (HTTP $status)"
                    404 -> "Endpoint /chat/completions не найден (HTTP 404)"
                    429 -> "Превышен лимит запросов провайдера (HTTP 429)"
                    else -> "Ошибка провайдера HTTP $status"
                }
                ChatApiResult(false, message = message)
            } else {
                val answer = ChatCompletionCodec.parseAssistantTextOrNull(responseBody)
                if (answer == null) ChatApiResult(false, message = "Провайдер вернул пустой или неподдерживаемый ответ")
                else ChatApiResult(true, assistantText = answer, message = "OK")
            }
        } catch (_: Exception) {
            ChatApiResult(false, message = "Не удалось выполнить запрос к модели. Проверьте соединение и настройки провайдера")
        } finally {
            connection?.disconnect()
        }
    }
}
