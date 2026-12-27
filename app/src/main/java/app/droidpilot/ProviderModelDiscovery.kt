package app.droidpilot

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL

object ProviderModelDiscovery {
    fun parseModelIds(responseBody: String): List<String> {
        val root = JsonParser.parseString(responseBody).asJsonObject
        val data = root.getAsJsonArray("data") ?: return emptyList()
        return ProviderModelPolicy.normalizeModelIds(data.mapNotNull { item ->
            runCatching {
                item.asJsonObject.get("id")?.takeUnless { it.isJsonNull }?.asString
            }.getOrNull()
        })
    }

    /** Blocking call. Run from Dispatchers.IO. */
    fun fetch(config: ProviderConfig, apiKey: String): List<String> {
        require(apiKey.isNotBlank() || config.keyless) { "Не указан API-ключ" }
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(config.baseUrl.trimEnd('/') + "/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 20_000
                if (config.apiFormat == ProviderApiFormat.ANTHROPIC) {
                    setRequestProperty("x-api-key", apiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                } else if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException(providerHttpErrorMessage(status, body, "/models"))
            }
            parseModelIds(body)
        } finally {
            connection?.disconnect()
        }
    }
}
