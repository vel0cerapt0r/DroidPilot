package app.droidpilot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Why a keyless model did not answer. MODEL means the model itself is bad, not the network. */
enum class KeylessFailure { NONE, MODEL, TEMPORARY, NETWORK }

data class KeylessProbeResult(
    val provider: ProviderConfig,
    val modelId: String,
    val success: Boolean,
    val message: String,
    val durationMs: Long = 0L,
    val failure: KeylessFailure = if (success) KeylessFailure.NONE else KeylessFailure.TEMPORARY,
    val httpStatus: Int = 0
)

data class KeylessProbeVerdict(
    val success: Boolean,
    val message: String,
    val failure: KeylessFailure
)

/** Rules that tell a broken model apart from a network or provider problem. */
object KeylessFailureRules {
    fun fromHttpStatus(status: Int): KeylessFailure = when (status) {
        400, 404, 422 -> KeylessFailure.MODEL
        else -> KeylessFailure.TEMPORARY
    }

    fun isModelFailureStatus(status: Int): Boolean = fromHttpStatus(status) == KeylessFailure.MODEL

    private val ERROR_TEXT_MARKERS = listOf(
        "model not found", "no such model", "unknown model", "invalid model",
        "does not exist", "rate limit", "quota exceeded", "insufficient quota",
        "unauthorized", "invalid api key"
    )

    fun looksLikeErrorText(text: String): Boolean {
        val lower = text.lowercase()
        return lower == "error" || ERROR_TEXT_MARKERS.any { it in lower }
    }
}

/** Pure check of a probe response: HTTP status, error payload, finish_reason and answer text. */
object KeylessProbeRules {
    fun evaluate(status: Int, body: String): KeylessProbeVerdict {
        if (status !in 200..299) {
            return KeylessProbeVerdict(
                false,
                providerHttpErrorMessage(status, body, "/chat/completions"),
                KeylessFailureRules.fromHttpStatus(status)
            )
        }
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            ?: return KeylessProbeVerdict(false, "Провайдер вернул не JSON", KeylessFailure.TEMPORARY)
        val error = root.get("error")
        if (error != null && !error.isJsonNull) {
            return KeylessProbeVerdict(false, "Провайдер вернул ошибку: " + error.toString().take(200), KeylessFailure.TEMPORARY)
        }
        val choice = root.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject
        val finish = runCatching { choice?.get("finish_reason")?.takeUnless { it.isJsonNull }?.asString }.getOrNull()
        if (finish == "error" || finish == "content_filter") {
            return KeylessProbeVerdict(false, "Модель не дала ответ (finish_reason=$finish)", KeylessFailure.MODEL)
        }
        val turn = runCatching { ChatCompletionCodec.parseAssistantTurn(body) }.getOrNull()
        val hasTools = !turn?.toolCalls.isNullOrEmpty()
        val text = turn?.content?.trim().orEmpty()
        if (text.isEmpty() && !hasTools) {
            return KeylessProbeVerdict(false, "Модель вернула пустой ответ", KeylessFailure.MODEL)
        }
        if (!hasTools && KeylessFailureRules.looksLikeErrorText(text)) {
            return KeylessProbeVerdict(false, "Модель вернула текст ошибки: " + text.take(120), KeylessFailure.MODEL)
        }
        return KeylessProbeVerdict(true, "Модель ответила", KeylessFailure.NONE)
    }
}

enum class KeylessModelState { WORKING, DISABLED, UNKNOWN, PROVIDER_DOWN }

data class KeylessModelStatus(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val state: KeylessModelState,
    val latencyMs: Long? = null
)

/** Pure rules for the daily check and the model status shown in the chat. */
object KeylessModelReport {
    const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    const val METERED_RECHECK_INTERVAL_MS = 3 * 24 * 60 * 60 * 1000L

    /**
     * True when the last check is missing, older than a day, or in the future (clock change).
     * On a metered connection the check waits up to three days.
     */
    fun isDue(lastCheckAt: Long?, now: Long, unmetered: Boolean = true): Boolean {
        if (lastCheckAt == null || lastCheckAt <= 0L || now < lastCheckAt) return true
        val interval = if (unmetered) CHECK_INTERVAL_MS else METERED_RECHECK_INTERVAL_MS
        return now - lastCheckAt >= interval
    }

    fun build(
        providers: List<ProviderConfig>,
        workingModelIds: Map<String, Set<String>>,
        failedModelIds: Map<String, Set<String>>,
        downProviderIds: Set<String> = emptySet(),
        latencies: Map<String, Map<String, Long>> = emptyMap()
    ): List<KeylessModelStatus> = providers.filter { it.keyless }.flatMap { provider ->
        val failed = failedModelIds[provider.id].orEmpty()
        val working = workingModelIds[provider.id].orEmpty()
        provider.modelIds.map { model ->
            val state = when {
                provider.id in downProviderIds -> KeylessModelState.PROVIDER_DOWN
                model in failed -> KeylessModelState.DISABLED
                model in working -> KeylessModelState.WORKING
                else -> KeylessModelState.UNKNOWN
            }
            KeylessModelStatus(provider.id, provider.name, model, state, latencies[provider.id]?.get(model))
        }
    }

    fun label(status: KeylessModelStatus): String =
        "${status.providerName.substringBefore(" (")} · ${status.modelId}"

    fun stateLabel(state: KeylessModelState): String = when (state) {
        KeylessModelState.WORKING -> "работает"
        KeylessModelState.DISABLED -> "отключена"
        KeylessModelState.PROVIDER_DOWN -> "провайдер не отвечает"
        KeylessModelState.UNKNOWN -> "не проверена"
    }

    fun formatSpeed(ms: Long?): String {
        if (ms == null || ms <= 0L) return ""
        val seconds = ms / 1000.0
        return if (seconds < 10.0) String.format(java.util.Locale.US, "%.1f с", seconds)
        else String.format(java.util.Locale.US, "%.0f с", seconds)
    }

    fun ago(lastCheckAt: Long?, now: Long): String {
        if (lastCheckAt == null || lastCheckAt <= 0L) return "ещё не проверялось"
        val diff = now - lastCheckAt
        if (diff < 60_000L) return "только что"
        val minutes = diff / 60_000L
        if (minutes < 60L) return "$minutes мин назад"
        val hours = minutes / 60L
        if (hours < 24L) return "$hours ч назад"
        return "${hours / 24L} дн назад"
    }

    /** Short status line for the chat. */
    fun summary(statuses: List<KeylessModelStatus>, lastCheckAt: Long? = null, now: Long = 0L): String {
        val working = statuses.filter { it.state == KeylessModelState.WORKING }
        val disabled = statuses.filter { it.state == KeylessModelState.DISABLED }
        val down = statuses
            .filter { it.state == KeylessModelState.PROVIDER_DOWN }
            .map { it.providerName.substringBefore(" (") }
            .distinct()
        val unknown = statuses.count { it.state == KeylessModelState.UNKNOWN }
        val best = working.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
        return buildList {
            add(
                if (working.isEmpty()) "рабочих бесплатных моделей сейчас нет"
                else {
                    val speed = formatSpeed(best?.latencyMs).let { if (it.isBlank()) "" else " ($it)" }
                    "работают: ${working.size} из ${statuses.size} · лучшая: ${best?.let { label(it) }.orEmpty()}$speed"
                }
            )
            if (down.isNotEmpty()) add("провайдер не отвечает: " + down.joinToString(", "))
            if (disabled.isNotEmpty()) add("отключены: ${disabled.size}")
            if (unknown > 0) add("не проверены: $unknown")
            if (lastCheckAt != null) add("проверено ${ago(lastCheckAt, now)}")
        }.joinToString(" · ")
    }

    /** Full detail text: every working, disabled, down and unknown model. */
    fun details(statuses: List<KeylessModelStatus>): String = buildList {
        val working = statuses.filter { it.state == KeylessModelState.WORKING }
        val disabled = statuses.filter { it.state == KeylessModelState.DISABLED }
        val down = statuses.filter { it.state == KeylessModelState.PROVIDER_DOWN }
        val unknown = statuses.filter { it.state == KeylessModelState.UNKNOWN }
        if (working.isNotEmpty()) add("Работают: " + working.joinToString("; ") { item ->
            val speed = formatSpeed(item.latencyMs)
            label(item) + if (speed.isBlank()) "" else " ($speed)"
        })
        if (disabled.isNotEmpty()) add("Отключены: " + disabled.joinToString("; ") { label(it) })
        if (down.isNotEmpty()) add("Не отвечают: " + down.map { it.providerName }.distinct().joinToString("; "))
        if (unknown.isNotEmpty()) add("Не проверены: " + unknown.joinToString("; ") { label(it) })
    }.joinToString("\n")

    /** Multi-line report after a manual check in the provider screen. */
    fun report(statuses: List<KeylessModelStatus>): String {
        val working = statuses.filter { it.state == KeylessModelState.WORKING }
        val body = details(statuses)
        return if (working.isEmpty()) {
            listOf("Ни одна бесплатная модель не ответила. Попробуйте позже.", body)
                .filter { it.isNotBlank() }
                .joinToString("\n")
        } else body
    }
}

/** Checks that a keyless model really answers a chat request. Blocking: run on Dispatchers.IO. */
object KeylessModelHealth {
    fun probe(provider: ProviderConfig, modelId: String): KeylessProbeResult {
        var connection: HttpURLConnection? = null
        val started = System.nanoTime()
        fun elapsed(): Long = (System.nanoTime() - started) / 1_000_000L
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
                connectTimeout = 8_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val verdict = KeylessProbeRules.evaluate(status, body)
            KeylessProbeResult(provider, modelId, verdict.success, verdict.message, elapsed(), verdict.failure, status)
        } catch (error: Exception) {
            KeylessProbeResult(provider, modelId, false, error.message ?: "Нет соединения", elapsed(), KeylessFailure.NETWORK)
        } finally {
            connection?.disconnect()
        }
    }
}

/** Simple network checks for the automatic model check. */
object KeylessNetwork {
    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isUnmetered(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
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
        val editor = preferences.edit()
        if (modelId.isBlank()) {
            editor.remove("working_$providerId")
        } else {
            editor.putString("working_$providerId", modelId)
                .putBoolean("ok_${providerId}_$modelId", true)
                .remove("failed_${providerId}_$modelId")
                .remove("cooldown_${providerId}_$modelId")
        }
        editor.apply()
    }

    fun clearPreferred(providerId: String) {
        preferences.edit().remove("working_$providerId").apply()
    }

    fun failedAt(providerId: String, modelId: String): Long? =
        preferences.getLong("failed_${providerId}_$modelId", 0L).takeIf { it > 0L }

    private fun transientAt(providerId: String, modelId: String): Long? =
        preferences.getLong("cooldown_${providerId}_$modelId", 0L).takeIf { it > 0L }

    /**
     * Models to try last: models marked disabled by a check, models with a recent
     * cooldown after a chat failure, and models with a recent temporary failure.
     */
    fun failedModels(providers: List<ProviderConfig>, now: Long = System.currentTimeMillis()): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model ->
                    preferences.contains("failed_${provider.id}_$model") ||
                        KeylessFailover.isInCooldown(failedAt(provider.id, model), now) ||
                        KeylessFailover.isInCooldown(transientAt(provider.id, model), now)
                }
                .toSet()
        }

    /** Models whose last check failed for the model itself (shown as disabled). */
    fun failedModelIds(providers: List<ProviderConfig>): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> preferences.contains("failed_${provider.id}_$model") }
                .toSet()
        }

    fun workingModelIds(providers: List<ProviderConfig>): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model -> preferences.getBoolean("ok_${provider.id}_$model", false) }
                .toSet()
        }

    fun providerDownIds(providers: List<ProviderConfig>): Set<String> =
        providers.filter { it.keyless && preferences.getBoolean("down_${it.id}", false) }.map { it.id }.toSet()

    fun markProviderDown(providerId: String) {
        preferences.edit().putBoolean("down_$providerId", true).apply()
    }

    fun clearProviderDown(providerId: String) {
        preferences.edit().putBoolean("down_$providerId", false).apply()
    }

    fun latencies(providers: List<ProviderConfig>): Map<String, Map<String, Long>> =
        providers.filter { it.keyless }.associate { provider ->
            provider.id to provider.modelIds.mapNotNull { model ->
                val ms = preferences.getLong("latency_${provider.id}_$model", 0L)
                if (ms > 0L) model to ms else null
            }.toMap()
        }

    fun putLatency(providerId: String, modelId: String, ms: Long) {
        if (ms > 0L) preferences.edit().putLong("latency_${providerId}_$modelId", ms).apply()
    }

    fun statuses(providers: List<ProviderConfig>): List<KeylessModelStatus> =
        KeylessModelReport.build(
            providers,
            workingModelIds(providers),
            failedModelIds(providers),
            providerDownIds(providers),
            latencies(providers)
        )

    fun lastCheckAt(): Long? =
        preferences.getLong("last_check_at", 0L).takeIf { it > 0L }

    fun markChecked(now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong("last_check_at", now).apply()
    }

    fun markFailed(providerId: String, modelId: String, now: Long = System.currentTimeMillis()) {
        preferences.edit()
            .putLong("failed_${providerId}_$modelId", now)
            .putBoolean("ok_${providerId}_$modelId", false)
            .remove("cooldown_${providerId}_$modelId")
            .apply()
    }

    /** A temporary failure in chat: the model is skipped for a short time, not marked disabled. */
    fun markTransientFailure(providerId: String, modelId: String, now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong("cooldown_${providerId}_$modelId", now).apply()
    }

    fun clearFailed(providerId: String, modelId: String) {
        preferences.edit().remove("failed_${providerId}_$modelId").apply()
    }

    /** Marks a model working without changing the provider's preferred model. */
    fun markHealthy(providerId: String, modelId: String) {
        preferences.edit()
            .putBoolean("ok_${providerId}_$modelId", true)
            .remove("failed_${providerId}_$modelId")
            .remove("cooldown_${providerId}_$modelId")
            .apply()
    }

    fun readDiscovered(providerId: String): List<String> =
        preferences.getString("discovered_$providerId", "").orEmpty()
            .split(",").map(String::trim).filter(String::isNotEmpty)

    fun addDiscovered(providerId: String, models: List<String>) {
        val merged = ProviderModelPolicy.normalizeModelIds(readDiscovered(providerId) + models).takeLast(10)
        preferences.edit().putString("discovered_$providerId", merged.joinToString(",")).apply()
    }

    fun readCatalog(providerId: String): List<String> =
        preferences.getString("catalog_$providerId", "").orEmpty()
            .split(",").map(String::trim).filter(String::isNotEmpty)

    fun writeCatalog(providerId: String, models: List<String>) {
        preferences.edit()
            .putString("catalog_$providerId", ProviderModelPolicy.normalizeModelIds(models).joinToString(","))
            .apply()
    }
}

data class KeylessProviderPlan(
    val providerId: String,
    val workingModelIds: List<String>,
    val failedModelIds: List<String>,
    val down: Boolean,
    val latencies: Map<String, Long> = emptyMap()
)

/** Pure rules that turn probe results into per-provider outcomes. */
object KeylessCheck {
    const val MAX_NEW_DISCOVERED_MODELS = 3

    /** Built-in keyless providers in catalog order, plus catalog providers that are not in the store yet. */
    fun checkedProviders(providers: List<ProviderConfig>): List<ProviderConfig> {
        val catalogOrder = providers.filter { it.keyless }.sortedBy { KeylessProviderCatalog.order(it.id) }
        val fallback = KeylessProviderCatalog.configs().filter { base -> catalogOrder.none { it.id == base.id } }
        return catalogOrder + fallback
    }

    fun modelsFor(provider: ProviderConfig, preferredModelId: String? = null): List<String> =
        ProviderModelPolicy.normalizeModelIds(
            listOfNotNull(preferredModelId, provider.modelId) + provider.modelIds
        )

    /**
     * The fastest working model goes first (preferred). A model fails only when the
     * provider refuses it. When every model fails because of the network or provider,
     * the provider is marked down and model statuses stay as they are.
     */
    fun plan(providers: List<ProviderConfig>, results: List<KeylessProbeResult>): List<KeylessProviderPlan> {
        val byProvider = results.groupBy { it.provider.id }
        return providers.mapNotNull { provider ->
            val providerResults = byProvider[provider.id].orEmpty()
            if (providerResults.isEmpty()) return@mapNotNull null
            val order = modelsFor(providerResults.first().provider)
            val ordered = providerResults.sortedBy { result ->
                order.indexOf(result.modelId).let { if (it < 0) Int.MAX_VALUE else it }
            }
            val working = ordered.filter { it.success }.sortedBy { it.durationMs }
            val failed = ordered.filter { !it.success && it.failure == KeylessFailure.MODEL }
            val down = ordered.all { !it.success && it.failure != KeylessFailure.MODEL }
            KeylessProviderPlan(
                providerId = provider.id,
                workingModelIds = working.map { it.modelId },
                failedModelIds = failed.map { it.modelId },
                down = down,
                latencies = working.associate { it.modelId to it.durationMs }
            )
        }
    }

    /** New model IDs from /models that look free and are not known yet. */
    fun newDiscoveredModels(discovered: List<String>, known: List<String>): List<String> {
        val knownSet = known.toSet()
        return ProviderModelPolicy.normalizeModelIds(discovered)
            .filter { it !in knownSet && looksFree(it) }
            .take(MAX_NEW_DISCOVERED_MODELS)
    }

    fun looksFree(modelId: String): Boolean {
        val id = modelId.lowercase()
        return "free" in id || "auto" in id
    }
}

/** Pure rules for merging built-in model lists with old, discovered and user-added models. */
object KeylessCatalogMerge {
    /**
     * Models removed from the built-in catalog are dropped. Discovered models and
     * models the user added stay.
     */
    fun merge(
        baseModels: List<String>,
        oldModels: List<String>,
        discoveredModels: List<String>,
        previousBaseModels: List<String>
    ): List<String> {
        val base = ProviderModelPolicy.normalizeModelIds(baseModels)
        val old = ProviderModelPolicy.normalizeModelIds(oldModels)
        val discovered = ProviderModelPolicy.normalizeModelIds(discoveredModels)
        val previous = ProviderModelPolicy.normalizeModelIds(previousBaseModels)
        val removed = previous.filterNot { it in base }
        val keptOld = old.filterNot { it in removed }
        return ProviderModelPolicy.normalizeModelIds(base + keptOld + discovered)
    }
}

data class KeylessCheckSummary(
    val results: List<KeylessProbeResult>,
    val plans: List<KeylessProviderPlan>
)

/** Store side of the built-in keyless providers. */
object KeylessProviders {
    private const val PROBE_THREADS = 4

    /**
     * Adds missing keyless providers and refreshes their URLs and model lists.
     * The user's enabled flag and chosen model are kept when they still exist in the built-in list.
     */
    fun sync(store: ProviderStore, catalogStore: KeylessHealthStore? = null) {
        val existing = store.listProviders().associateBy { it.id }
        KeylessProviderCatalog.configs().forEach { base ->
            val old = existing[base.id]
            val previousCatalog = catalogStore?.readCatalog(base.id).orEmpty()
            val discovered = catalogStore?.readDiscovered(base.id).orEmpty()
            val mergedModels = KeylessCatalogMerge.merge(base.modelIds, old?.modelIds.orEmpty(), discovered, previousCatalog)
            val mergedModelId = old?.modelId?.takeIf { it.isNotBlank() && it in mergedModels }
                ?: base.modelId.takeIf { it in mergedModels }
                ?: mergedModels.firstOrNull()
                ?: base.modelId
            val merged = if (old == null) {
                base.copy(modelId = mergedModelId, modelIds = mergedModels)
            } else {
                base.copy(
                    name = base.name,
                    baseUrl = base.baseUrl,
                    apiFormat = ProviderApiFormat.OPENAI,
                    enabled = old.enabled,
                    modelIds = mergedModels,
                    modelId = mergedModelId,
                    imageModelId = old.imageModelId,
                    inputPricePerMillion = 0.0,
                    outputPricePerMillion = 0.0
                )
            }
            catalogStore?.writeCatalog(base.id, base.modelIds)
            if (old != merged) store.saveProvider(merged, null)
        }
    }

    /**
     * Checks every model of every keyless provider in parallel. Each model is marked
     * working or disabled, the fastest working model becomes preferred, and providers
     * that do not answer at all are marked down. Blocking: run on Dispatchers.IO.
     */
    fun checkAll(
        healthStore: KeylessHealthStore,
        providers: List<ProviderConfig>,
        probe: (ProviderConfig, String) -> KeylessProbeResult = KeylessModelHealth::probe,
        fetchModels: (ProviderConfig) -> List<String> = { provider -> ProviderModelDiscovery.fetch(provider, "") },
        now: Long = System.currentTimeMillis()
    ): KeylessCheckSummary {
        val checked = KeylessCheck.checkedProviders(providers)
        val executor = Executors.newFixedThreadPool(PROBE_THREADS)
        var results = emptyList<KeylessProbeResult>()
        var plans = emptyList<KeylessProviderPlan>()
        try {
            // Ask each provider for its model list in parallel and keep new free models.
            val discoveryFutures = checked.map { provider ->
                executor.submit(Callable { runCatching { fetchModels(provider) }.getOrDefault(emptyList<String>()) })
            }
            val discoveredByProvider = checked.mapIndexed { index, provider ->
                val fetched = runCatching { discoveryFutures[index].get() }.getOrDefault(emptyList<String>())
                val fresh = KeylessCheck.newDiscoveredModels(fetched, provider.modelIds)
                if (fresh.isNotEmpty()) healthStore.addDiscovered(provider.id, fresh)
                provider.id to fresh
            }.toMap()
            val targets = checked.map { provider ->
                provider.copy(
                    modelIds = ProviderModelPolicy.normalizeModelIds(
                        listOfNotNull(healthStore.preferredModel(provider.id)) +
                            provider.modelIds +
                            discoveredByProvider[provider.id].orEmpty()
                    )
                )
            }
            // Probe every model in parallel; keep the original order for the report.
            val pairs = targets.flatMap { provider -> provider.modelIds.map { modelId -> provider to modelId } }
            val probeFutures = pairs.map { (provider, modelId) -> executor.submit(Callable { probe(provider, modelId) }) }
            results = probeFutures.mapIndexed { index, future ->
                runCatching { future.get() }.getOrElse { error ->
                    val (provider, modelId) = pairs[index]
                    KeylessProbeResult(provider, modelId, false, error.message ?: "Ошибка проверки", failure = KeylessFailure.NETWORK)
                }
            }
            plans = KeylessCheck.plan(targets, results)
            plans.forEach { applyPlan(healthStore, it) }
        } finally {
            executor.shutdownNow()
        }
        healthStore.markChecked(now)
        return KeylessCheckSummary(results, plans)
    }

    private fun applyPlan(healthStore: KeylessHealthStore, plan: KeylessProviderPlan) {
        if (plan.down) {
            healthStore.markProviderDown(plan.providerId)
            return
        }
        healthStore.clearProviderDown(plan.providerId)
        val preferred = plan.workingModelIds.firstOrNull()
        if (preferred != null) healthStore.markWorking(plan.providerId, preferred)
        else healthStore.clearPreferred(plan.providerId)
        plan.workingModelIds.drop(1).forEach { healthStore.markHealthy(plan.providerId, it) }
        plan.latencies.forEach { (modelId, ms) -> healthStore.putLatency(plan.providerId, modelId, ms) }
        plan.failedModelIds.forEach { healthStore.markFailed(plan.providerId, it) }
    }

    /**
     * Runs checkAll when the last check is more than a day ago (up to three days on a
     * metered connection). Blocking: run on Dispatchers.IO.
     */
    fun dailyCheckIfDue(
        healthStore: KeylessHealthStore,
        providers: List<ProviderConfig>,
        now: Long = System.currentTimeMillis(),
        unmetered: Boolean = true
    ): Boolean {
        if (!KeylessModelReport.isDue(healthStore.lastCheckAt(), now, unmetered)) return false
        checkAll(healthStore, providers, now = now)
        return true
    }
}
