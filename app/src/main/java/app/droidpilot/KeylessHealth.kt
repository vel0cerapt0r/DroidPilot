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

enum class KeylessModelState { WORKING, DISABLED, UNKNOWN }

data class KeylessModelStatus(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val state: KeylessModelState
)

/** Pure rules for the daily check and the model status shown in the chat. */
object KeylessModelReport {
    const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /** True when the last check is missing, older than a day, or in the future (clock change). */
    fun isDue(lastCheckAt: Long?, now: Long): Boolean =
        lastCheckAt == null || lastCheckAt <= 0L || now < lastCheckAt || now - lastCheckAt >= CHECK_INTERVAL_MS

    fun build(
        providers: List<ProviderConfig>,
        workingModelIds: Map<String, Set<String>>,
        failedModelIds: Map<String, Set<String>>
    ): List<KeylessModelStatus> = providers.filter { it.keyless }.flatMap { provider ->
        val failed = failedModelIds[provider.id].orEmpty()
        val working = workingModelIds[provider.id].orEmpty()
        provider.modelIds.map { model ->
            val state = when {
                model in failed -> KeylessModelState.DISABLED
                model in working -> KeylessModelState.WORKING
                else -> KeylessModelState.UNKNOWN
            }
            KeylessModelStatus(provider.id, provider.name, model, state)
        }
    }

    fun label(status: KeylessModelStatus): String =
        "${status.providerName.substringBefore(" (")} · ${status.modelId}"

    fun summary(statuses: List<KeylessModelStatus>): String {
        val working = statuses.filter { it.state == KeylessModelState.WORKING }
        val disabled = statuses.filter { it.state == KeylessModelState.DISABLED }
        val unknown = statuses.count { it.state == KeylessModelState.UNKNOWN }
        return buildList {
            add(
                if (working.isEmpty()) "рабочих бесплатных моделей сейчас нет"
                else "работают: " + working.joinToString("; ") { label(it) }
            )
            add(
                if (disabled.isEmpty()) "отключённых нет"
                else "отключены: " + disabled.joinToString("; ") { label(it) }
            )
            if (unknown > 0) add("не проверены: $unknown")
        }.joinToString(" · ")
    }
}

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
        preferences.edit()
            .putString("working_$providerId", modelId)
            .putBoolean("ok_${providerId}_$modelId", true)
            .remove("failed_${providerId}_$modelId")
            .apply()
    }

    fun failedAt(providerId: String, modelId: String): Long? =
        preferences.getLong("failed_${providerId}_$modelId", 0L).takeIf { it > 0L }

    fun failedModels(providers: List<ProviderConfig>, now: Long = System.currentTimeMillis()): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> KeylessFailover.isInCooldown(failedAt(provider.id, model), now) }
                .toSet()
        }

    /** Models whose last check or reply failed (not limited by the short cooldown). */
    fun failedModelIds(providers: List<ProviderConfig>): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> preferences.contains("failed_${provider.id}_$modelId") }
                .toSet()
        }

    fun workingModelIds(providers: List<ProviderConfig>): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> preferences.getBoolean("ok_${provider.id}_$modelId", false) }
                .toSet()
        }

    fun statuses(providers: List<ProviderConfig>): List<KeylessModelStatus> =
        KeylessModelReport.build(providers, workingModelIds(providers), failedModelIds(providers))

    fun lastCheckAt(): Long? =
        preferences.getLong("last_check_at", 0L).takeIf { it > 0L }

    fun markChecked(now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong("last_check_at", now).apply()
    }

    fun markFailed(providerId: String, modelId: String, now: Long = System.currentTimeMillis()) {
        preferences.edit()
            .putLong("failed_${providerId}_$modelId", now)
            .putBoolean("ok_${providerId}_$modelId", false)
            .apply()
    }

    fun clearFailed(providerId: String, modelId: String) {
        preferences.edit().remove("failed_${providerId}_$modelId").apply()
    }

    /** Marks a model working without changing the provider's preferred model. */
    fun markHealthy(providerId: String, modelId: String) {
        preferences.edit()
            .putBoolean("ok_${providerId}_$modelId", true)
            .remove("failed_${providerId}_$modelId")
            .apply()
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
     * Checks every model of every keyless provider in the catalog order.
     * Each model is marked working or disabled, and the first working model of
     * each provider is kept as its preferred model. Blocking: run on Dispatchers.IO.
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
                    if (working == null) {
                        working = modelId
                        healthStore.markWorking(provider.id, modelId)
                    } else {
                        healthStore.markHealthy(provider.id, modelId)
                    }
                } else {
                    healthStore.markFailed(provider.id, modelId)
                }
            }
            if (working == null) healthStore.markWorking(provider.id, "")
        }
        healthStore.markChecked()
        return results
    }

    /** Runs checkAll when the last check was more than a day ago. Blocking: run on Dispatchers.IO. */
    fun dailyCheckIfDue(
        healthStore: KeylessHealthStore,
        providers: List<ProviderConfig>,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (!KeylessModelReport.isDue(healthStore.lastCheckAt(), now)) return false
        checkAll(healthStore, providers)
        return true
    }
}
