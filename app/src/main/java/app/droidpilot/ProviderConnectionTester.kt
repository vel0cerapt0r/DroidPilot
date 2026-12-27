package app.droidpilot

import java.net.HttpURLConnection
import java.net.URL

data class ProviderConnectionResult(
    val success: Boolean,
    val statusCode: Int?,
    val message: String
)

object ProviderConnectionTester {
    /**
     * Checks the provider model-list endpoint using the selected API authentication format.
     * The API key is sent only in the Authorization header and is never logged.
     */
    fun test(baseUrl: String, apiKey: String, apiFormat: String = ProviderApiFormat.OPENAI, keyless: Boolean = false): ProviderConnectionResult {
        if (apiKey.isBlank() && !keyless) return ProviderConnectionResult(false, null, "Не указан API-ключ")
        val endpoint = baseUrl.trimEnd('/') + "/models"
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
                if (apiFormat == ProviderApiFormat.ANTHROPIC) {
                    setRequestProperty("x-api-key", apiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                } else if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            when {
                status in 200..299 -> ProviderConnectionResult(true, status, "Соединение успешно")
                status == 401 || status == 403 -> ProviderConnectionResult(false, status, "Сервер отклонил API-ключ или доступ")
                status == 404 -> ProviderConnectionResult(false, status, "Адрес доступен, но endpoint /models не найден")
                else -> ProviderConnectionResult(false, status, "Сервер вернул HTTP $status")
            }
        } catch (_: Exception) {
            ProviderConnectionResult(false, null, "Не удалось подключиться. Проверьте адрес и интернет")
        } finally {
            connection?.disconnect()
        }
    }
}
