package app.droidpilot

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.net.HttpURLConnection
import java.net.URL

data class KeylessProbeResult(
    val provider: ProviderConfig,
    val modelId: String,
    val success: Boolean,
    val message: String
)

/** Checks that a keyless model really answers a chat request. Blocking: run on Dispatchers.IO. */
object KeylessModelHealth {
    fun probe(provider: ProviderConfig, modelId: String): KeylessProbeResult {
        var connection: HttpURLConnection? = null
        return try {
            val payload = JsonObject().apply {
                addProperty("model", modelId)
                addProperty("stream", false)
                addProperty("max_tokens", 64)
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", "Ответь одним словом: OK")
                    })
                })
            }.toString()
            connection = (URL(provider.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                KeylessProbeResult(provider, modelId, false, providerHttpErrorMessage(status, body, "/chat/completions"))
            } else {
                val turn = runCatching { ChatCompletionCodec.parseAssistantTurn(body) }.getOrNull()
                val hasAnswer = !turn?.content.isNullOrBlank() || !turn?.toolCalls.isNullOrEmpty()
                if (hasAnswer) KeylessProbeResult(provider, modelId, true, "Модель ответила")
                else KeylessProbeResult(provider, modelId, false, "Модель вернула пустой ответ")
            }
        } catch (error: Exception) {
            KeylessProbeResult(provider, modelId, false, error.message ?: "Нет соединения")
        } finally {
            connection?.disconnect()
        }
    }
}

/** Remembers the last working model of each keyless provider and recent model failures. */
class KeylessHealthStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("droidpilot_keyless_health", Context.MODE_PRIVATE)

    fun preferredModel(providerId: String): String? =
        preferences.getString("working_$providerId", null)?.takeIf { it.isNotBlank() }

    fun preferredModels(providers: List<ProviderConfig>): Map<String, String> =
        providers.mapNotNull { provider -> preferredModel(provider.id)?.let { provider.id to it } }.toMap()

    fun markWorking(providerId: String, modelId: String) {
        preferences.edit().putString("working_$providerId", modelId).apply()
    }

    fun failedAt(providerId: String, modelId: String): Long? =
        preferences.getLong("failed_${providerId}_$modelId", 0L).takeIf { it > 0L }

    fun failedModels(providers: List<ProviderConfig>, now: Long = System.currentTimeMillis()): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> KeylessFailover.isInCooldown(failedAt(provider.id, model), now) }
                .toSet()
        }

    fun markFailed(providerId: String, modelId: String, now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong("failed_${providerId}_$modelId", now).apply()
    }

    fun clearFailed(providerId: String, modelId: String) {
        preferences.edit().remove("failed_${providerId}_$modelId").apply()
    }
}

/** Store side of the built-in keyless providers. */
object KeylessProviders {
    /**
     * Adds missing keyless providers and refreshes their URLs and model lists.
     * The user's enabled flag and chosen model are kept when they still exist in the built-in list.
     */
    fun sync(store: ProviderStore) {
        val existing = store.listProviders().associateBy { it.id }
        KeylessProviderCatalog.configs().forEach { base ->
            val old = existing[base.id]
            val merged = if (old == null) base else base.copy(
                name = base.name,
                baseUrl = base.baseUrl,
                apiFormat = ProviderApiFormat.OPENAI,
                enabled = old.enabled,
                modelIds = ProviderModelPolicy.normalizeModelIds(base.modelIds + old.modelIds),
                modelId = old.modelId.takeIf { it.isNotBlank() } ?: base.modelId,
                imageModelId = old.imageModelId,
                inputPricePerMillion = 0.0,
                outputPricePerMillion = 0.0
            )
            if (old != merged) store.saveProvider(merged, null)
        }
    }

    /**
     * Checks every model of every keyless provider in the catalog order and keeps
     * the first working model of each provider. Blocking: run on Dispatchers.IO.
     */
    fun checkAll(healthStore: KeylessHealthStore, providers: List<ProviderConfig>): List<KeylessProbeResult> {
        val results = mutableListOf<KeylessProbeResult>()
        val catalogOrder = providers.filter { it.keyless }.sortedBy { KeylessProviderCatalog.order(it.id) }
        val fallback = KeylessProviderCatalog.configs().filter { base -> catalogOrder.none { it.id == base.id } }
        (catalogOrder + fallback).forEach { provider ->
            val models = ProviderModelPolicy.normalizeModelIds(
                listOfNotNull(healthStore.preferredModel(provider.id), provider.modelId) + provider.modelIds
            )
            var working: String? = null
            for (modelId in models) {
                val result = KeylessModelHealth.probe(provider, modelId)
                results += result
                if (result.success) {
                    working = modelId
                    healthStore.markWorking(provider.id, modelId)
                    healthStore.clearFailed(provider.id, modelId)
                    break
                }
                healthStore.markFailed(provider.id, modelId)
            }
            if (working == null) healthStore.markWorking(provider.id, "")
        }
        return results
    }
}
