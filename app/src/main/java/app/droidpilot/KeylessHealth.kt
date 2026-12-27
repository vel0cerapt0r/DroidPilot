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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/** Why a keyless model did not answer. MODEL means the model itself is bad, not the network. */
enum class KeylessFailure { NONE, MODEL, TEMPORARY, NETWORK }

data class KeylessProbeResult(
    val provider: ProviderConfig,
    val modelId: String,
    val success: Boolean,
    val message: String,
    val durationMs: Long = 0L,
    val failure: KeylessFailure = if (success) KeylessFailure.NONE else KeylessFailure.TEMPORARY,
    val httpStatus: Int = 0,
    val toolCallSupported: Boolean = false,
    val retryAfterMs: Long? = null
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
    val latencyMs: Long? = null,
    val supportsTools: Boolean? = null,
    val reliability: Float? = null
)

/** Pure rules for the daily check and the model status shown in the chat. */
object KeylessModelReport {
    const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    const val METERED_RECHECK_INTERVAL_MS = 3 * 24 * 60 * 60 * 1000L
    const val DISCOVERED_TTL_MS = 30 * 24 * 60 * 60 * 1000L
    const val RELIABILITY_WINDOW = 7
    const val FAILED_TTL_MS = 7 * 24 * 60 * 60 * 1000L
    const val CIRCUIT_OPEN_MS = 30 * 60 * 1000L
    const val RATE_LIMIT_DEFAULT_MS = 60 * 1000L

    /** Composite score: higher is better. Used to pick the best model. */
    fun score(status: KeylessModelStatus): Double {
        val reliability = status.reliability ?: 0.5f
        val latencyPenalty = (status.latencyMs ?: 10_000L).toDouble() / 100.0
        val toolBonus = if (status.supportsTools == true) 20.0 else 0.0
        return reliability.toDouble() * 100.0 - latencyPenalty + toolBonus
    }

    fun bestStatus(statuses: List<KeylessModelStatus>): KeylessModelStatus? =
        statuses.filter { it.state == KeylessModelState.WORKING }.maxByOrNull(::score)

    /**
     * True when the last check is missing, older than a day, or in the future (clock change).
     * On a metered connection the check waits up to three days.
     * intervalMs overrides the daily interval (for configurable intervals).
     */
    fun isDue(lastCheckAt: Long?, now: Long, unmetered: Boolean = true, intervalMs: Long = CHECK_INTERVAL_MS): Boolean {
        if (lastCheckAt == null || lastCheckAt <= 0L || now < lastCheckAt) return true
        val interval = if (unmetered) intervalMs else METERED_RECHECK_INTERVAL_MS
        return now - lastCheckAt >= interval
    }

    fun build(
        providers: List<ProviderConfig>,
        workingModelIds: Map<String, Set<String>>,
        failedModelIds: Map<String, Set<String>>,
        downProviderIds: Set<String> = emptySet(),
        latencies: Map<String, Map<String, Long>> = emptyMap(),
        toolSupport: Map<String, Map<String, Boolean>> = emptyMap(),
        reliabilities: Map<String, Map<String, Float>> = emptyMap()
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
            KeylessModelStatus(
                provider.id, provider.name, model, state,
                latencies[provider.id]?.get(model),
                toolSupport[provider.id]?.get(model),
                reliabilities[provider.id]?.get(model)
            )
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

    fun median(values: List<Long>): Long {
        if (values.isEmpty()) return 0L
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
    }

    fun ago(lastCheckAt: Long?, now: Long): String { // rerun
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
        val best = KeylessModelReport.bestStatus(working) ?: working.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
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
            val tools = if (item.supportsTools == true) " (tools)" else ""
            label(item) + if (speed.isBlank()) tools else " ($speed)$tools"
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
    fun probe(provider: ProviderConfig, modelId: String, connectTimeoutMs: Int = 8_000, readTimeoutMs: Int = 20_000): KeylessProbeResult {
        var connection: HttpURLConnection? = null
        val started = System.nanoTime()
        fun elapsed(): Long = (System.nanoTime() - started) / 1_000_000L
        return try {
            val payload = JsonObject().apply {
                addProperty("model", modelId)
                addProperty("stream", false)
                addProperty("max_tokens", 128)
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", "Ответь одним словом: OK")
                    })
                })
            }.toString()
            connection = (URL(provider.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val retryAfter = parseRetryAfterMs(connection.getHeaderField("Retry-After"))
            val verdict = KeylessProbeRules.evaluate(status, body)
            KeylessProbeResult(provider, modelId, verdict.success, verdict.message, elapsed(), verdict.failure, status, retryAfterMs = retryAfter)
        } catch (error: Exception) {
            KeylessProbeResult(provider, modelId, false, error.message ?: "Нет соединения", elapsed(), KeylessFailure.NETWORK)
        } finally {
            connection?.disconnect()
        }
    }

    /** Checks whether the model supports tool calling. Blocking: run on Dispatchers.IO. */
    fun probeTools(provider: ProviderConfig, modelId: String, connectTimeoutMs: Int = 8_000, readTimeoutMs: Int = 20_000): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val tool = JsonObject().apply {
                addProperty("type", "function")
                add("function", JsonObject().apply {
                    addProperty("name", "ping")
                    addProperty("description", "ping")
                    add("parameters", JsonObject().apply { addProperty("type", "object") })
                })
            }
            val payload = JsonObject().apply {
                addProperty("model", modelId)
                addProperty("stream", false)
                addProperty("max_tokens", 64)
                add("tools", JsonArray().apply { add(tool) })
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", "Call the ping tool.")
                    })
                })
            }.toString()
            connection = (URL(provider.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) return false
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return false
            val choice = root.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject
            val msg = choice?.getAsJsonObject("message")
            val toolCalls = msg?.getAsJsonArray("tool_calls")
            toolCalls != null && toolCalls.size() > 0
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    fun adaptiveTimeouts(healthStore: KeylessHealthStore, providerId: String, modelId: String, baseSeconds: Int = 20): Pair<Int, Int> {
        val baseMs = (baseSeconds.coerceIn(5, 120)) * 1000
        val samples = healthStore.latencySamples(providerId, modelId)
        val med = if (samples.isEmpty()) null else KeylessModelReport.median(samples)
        val ct = if (med == null) (baseMs / 2).coerceAtLeast(3_000) else (med * 1.5).toInt().coerceIn(3_000, baseMs)
        val rt = if (med == null) baseMs else (med * 3 + 5_000).toInt().coerceIn(10_000, (baseMs * 2).coerceAtMost(90_000))
        return ct to rt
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

    private fun isExpiredFailed(failedAt: Long?, now: Long): Boolean =
        failedAt != null && failedAt > 0L && now - failedAt >= KeylessModelReport.FAILED_TTL_MS

    private fun transientAt(providerId: String, modelId: String): Long? =
        preferences.getLong("cooldown_${providerId}_$modelId", 0L).takeIf { it > 0L }

    fun failedModels(providers: List<ProviderConfig>, now: Long = System.currentTimeMillis()): Map<String, Set<String>> =
        providers.associate { provider ->
            provider.id to provider.modelIds
                .filter { model ->
                    (preferences.contains("failed_${provider.id}_$model") &&
                        !isExpiredFailed(failedAt(provider.id, model), now)) ||
                        KeylessFailover.isInCooldown(failedAt(provider.id, model), now) ||
                        KeylessFailover.isInCooldown(transientAt(provider.id, model), now) ||
                        (rateLimitedUntil(provider.id, model)?.let { now < it } == true)
                }
                .toSet()
        }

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

    // Latency samples (median over recent runs)
    fun latencySamples(providerId: String, modelId: String): List<Long> {
        val raw = preferences.getString("latency_${providerId}_$modelId", null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toLongOrNull() }.filter { it > 0L }
    }

    fun latencies(providers: List<ProviderConfig>): Map<String, Map<String, Long>> =
        providers.filter { it.keyless }.associate { provider ->
            provider.id to provider.modelIds.mapNotNull { model ->
                val samples = latencySamples(provider.id, model)
                if (samples.isNotEmpty()) model to KeylessModelReport.median(samples) else null
            }.toMap()
        }

    fun putLatency(providerId: String, modelId: String, ms: Long) = putLatencySample(providerId, modelId, ms)

    fun putLatencySample(providerId: String, modelId: String, ms: Long) {
        if (ms <= 0L) return
        val updated = (latencySamples(providerId, modelId) + ms).takeLast(10)
        preferences.edit().putString("latency_${providerId}_$modelId", updated.joinToString(",")).apply()
    }

    fun statuses(providers: List<ProviderConfig>): List<KeylessModelStatus> =
        KeylessModelReport.build(
            providers,
            workingModelIds(providers),
            failedModelIds(providers),
            providerDownIds(providers),
            latencies(providers),
            toolSupport(providers),
            reliabilities(providers)
        )

    fun reliabilities(providers: List<ProviderConfig>): Map<String, Map<String, Float>> =
        providers.filter { it.keyless }.associate { provider ->
            provider.id to provider.modelIds.mapNotNull { model ->
                reliability(provider.id, model)?.let { model to it }
            }.toMap()
        }

    fun toolSupport(providers: List<ProviderConfig>): Map<String, Map<String, Boolean>> =
        providers.filter { it.keyless }.associate { provider ->
            provider.id to provider.modelIds.mapNotNull { model ->
                val v = preferences.getString("tools_${provider.id}_$model", null)
                if (v != null) model to (v == "1") else null
            }.toMap()
        }

    fun putToolSupport(providerId: String, modelId: String, supported: Boolean) {
        preferences.edit().putString("tools_${providerId}_$modelId", if (supported) "1" else "0").apply()
    }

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

    /** Rate limit: skip model until the given time. */
    fun markRateLimited(providerId: String, modelId: String, untilMs: Long) {
        preferences.edit().putLong("ratelimit_${providerId}_$modelId", untilMs.coerceAtLeast(0L)).apply()
    }

    fun rateLimitedUntil(providerId: String, modelId: String): Long? =
        preferences.getLong("ratelimit_${providerId}_$modelId", 0L).takeIf { it > 0L }

    /** Circuit breaker for a provider. */
    fun markCircuitOpen(providerId: String, untilMs: Long = System.currentTimeMillis() + KeylessModelReport.CIRCUIT_OPEN_MS) {
        preferences.edit().putLong("circuit_$providerId", untilMs).apply()
    }

    fun clearCircuitOpen(providerId: String) {
        preferences.edit().remove("circuit_$providerId").apply()
    }

    fun isCircuitOpen(providerId: String, now: Long = System.currentTimeMillis()): Boolean =
        preferences.getLong("circuit_$providerId", 0L).let { it > 0L && now < it }

    fun circuitOpenProviderIds(providers: List<ProviderConfig>): Set<String> =
        providers.filter { it.keyless && isCircuitOpen(it.id) }.map { it.id }.toSet()

    // User feedback
    fun recordFeedback(providerId: String, modelId: String, positive: Boolean) {
        val key = if (positive) "feedback_pos_${providerId}_$modelId" else "feedback_neg_${providerId}_$modelId"
        preferences.edit().putInt(key, preferences.getInt(key, 0) + 1).apply()
    }

    fun feedbackScore(providerId: String, modelId: String): Float {
        val pos = preferences.getInt("feedback_pos_${providerId}_$modelId", 0)
        val neg = preferences.getInt("feedback_neg_${providerId}_$modelId", 0)
        val total = pos + neg
        if (total == 0) return 0.5f
        return pos.toFloat() / total.toFloat()
    }

    fun exportJson(): com.google.gson.JsonObject {
        val obj = com.google.gson.JsonObject()
        preferences.all.forEach { (k, v) ->
            when (v) {
                is String -> obj.addProperty(k, v)
                is Int -> obj.addProperty(k, v)
                is Long -> obj.addProperty(k, v)
                is Float -> obj.addProperty(k, v)
                is Boolean -> obj.addProperty(k, v)
                is Double -> obj.addProperty(k, v)
            }
        }
        return obj
    }

    fun importJson(obj: com.google.gson.JsonObject) {
        val editor = preferences.edit().clear()
        obj.entrySet().forEach { (k, v) ->
            if (v.isJsonPrimitive) {
                val p = v.asJsonPrimitive
                when {
                    p.isBoolean -> editor.putBoolean(k, p.asBoolean)
                    p.isNumber -> {
                        val d = p.asDouble
                        if (d == d.toLong().toDouble() && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) {
                            editor.putInt(k, d.toInt())
                        } else {
                            editor.putFloat(k, d.toFloat())
                        }
                    }
                    else -> editor.putString(k, p.asString)
                }
            }
        }
        editor.apply()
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

    /** Manual override: force a model to working. */
    fun markWorkingManual(providerId: String, modelId: String) {
        markHealthy(providerId, modelId)
        preferences.edit().putString("working_$providerId", modelId).apply()
    }

    /** Manual override: force a model to disabled. */
    fun markDisabledManual(providerId: String, modelId: String) {
        markFailed(providerId, modelId)
    }

    // Discovered models with TTL
    fun readDiscovered(providerId: String): List<String> {
        val ts = preferences.getLong("discovered_ts_$providerId", 0L)
        if (ts > 0L && System.currentTimeMillis() - ts > KeylessModelReport.DISCOVERED_TTL_MS) {
            preferences.edit().remove("discovered_$providerId").remove("discovered_ts_$providerId").apply()
            return emptyList()
        }
        return preferences.getString("discovered_$providerId", "").orEmpty()
            .split(",").map(String::trim).filter(String::isNotEmpty)
    }

    fun addDiscovered(providerId: String, models: List<String>) {
        val merged = ProviderModelPolicy.normalizeModelIds(readDiscovered(providerId) + models).takeLast(10)
        preferences.edit()
            .putString("discovered_$providerId", merged.joinToString(","))
            .putLong("discovered_ts_$providerId", System.currentTimeMillis())
            .apply()
    }

    // Reliability history (last 7 checks)
    fun recordReliability(providerId: String, modelId: String, success: Boolean) {
        val key = "rel_${providerId}_$modelId"
        val prev = preferences.getString(key, "").orEmpty()
        val updated = (prev + if (success) "S" else "F").takeLast(KeylessModelReport.RELIABILITY_WINDOW)
        preferences.edit().putString(key, updated).apply()
    }

    fun reliability(providerId: String, modelId: String): Float? {
        val raw = preferences.getString("rel_${providerId}_$modelId", "").orEmpty()
        if (raw.isBlank()) return null
        val s = raw.count { it == 'S' }
        return s.toFloat() / raw.length.toFloat()
    }

    fun readCatalog(providerId: String): List<String> =
        preferences.getString("catalog_$providerId", "").orEmpty()
            .split(",").map(String::trim).filter(String::isNotEmpty)

    fun writeCatalog(providerId: String, models: List<String>) {
        preferences.edit()
            .putString("catalog_$providerId", ProviderModelPolicy.normalizeModelIds(models).joinToString(","))
            .apply()
    }

    /** Remove stale per-model keys for models no longer in the catalog. */
    fun cleanup(providerId: String, validModelIds: List<String>) {
        val valid = validModelIds.toSet()
        val prefixes = listOf("ok_", "failed_", "cooldown_", "latency_", "tools_", "rel_", "ratelimit_")
        val editor = preferences.edit()
        preferences.all.keys.forEach { key ->
            val model = extractModelFromKey(key, providerId) ?: return@forEach
            if (model !in valid && prefixes.any { key.startsWith(it + providerId + "_") }) {
                editor.remove(key)
            }
        }
        // discovered cleanup handled by TTL; leave as is
        editor.apply()
    }

    private fun extractModelFromKey(key: String, providerId: String): String? {
        for (prefix in listOf("ok_", "failed_", "cooldown_", "latency_", "tools_", "rel_", "ratelimit_")) {
            val p = prefix + providerId + "_"
            if (key.startsWith(p)) return key.removePrefix(p)
        }
        return null
    }
}

fun medianLong(values: List<Long>): Long = KeylessModelReport.median(values)

data class KeylessProviderPlan(
    val providerId: String,
    val workingModelIds: List<String>,
    val failedModelIds: List<String>,
    val down: Boolean,
    val latencies: Map<String, Long> = emptyMap(),
    val toolCallSupported: Map<String, Boolean> = emptyMap()
)

/** Pure rules that turn probe results into per-provider outcomes. */
object KeylessCheck {
    const val MAX_NEW_DISCOVERED_MODELS = 3
    const val RETRY_COUNT = 2
    const val MAX_CONCURRENCY_PER_PROVIDER = 2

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
            val working = ordered.filter { it.success }.sortedByDescending { result ->
                50.0 - (result.durationMs.toDouble() / 100.0) + if (result.toolCallSupported) 20.0 else 0.0
            }
            val failed = ordered.filter { !it.success && it.failure == KeylessFailure.MODEL }
            val down = ordered.all { !it.success && it.failure != KeylessFailure.MODEL }
            KeylessProviderPlan(
                providerId = provider.id,
                workingModelIds = working.map { it.modelId },
                failedModelIds = failed.map { it.modelId },
                down = down,
                latencies = working.associate { it.modelId to it.durationMs },
                toolCallSupported = working.associate { it.modelId to it.toolCallSupported }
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
    val plans: List<KeylessProviderPlan>,
    val newlyWorking: List<String> = emptyList()
)

/** Store side of the built-in keyless providers. */
object KeylessProviders {
    private const val PROBE_THREADS = 4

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
            catalogStore?.cleanup(base.id, mergedModels)
            if (old != merged) store.saveProvider(merged, null)
        }
    }

    fun checkAll(
        healthStore: KeylessHealthStore,
        providers: List<ProviderConfig>,
        probeBaseTimeoutSeconds: Int = 20,
        probe: (ProviderConfig, String) -> KeylessProbeResult = { p, m ->
            val (ct, rt) = KeylessModelHealth.adaptiveTimeouts(healthStore, p.id, m, probeBaseTimeoutSeconds)
            val r = KeylessModelHealth.probe(p, m, ct, rt)
            if (r.success) r.copy(toolCallSupported = KeylessModelHealth.probeTools(p, m, ct, rt)) else r
        },
        fetchModels: (ProviderConfig) -> List<String> = { provider -> ProviderModelDiscovery.fetch(provider, "") },
        now: Long = System.currentTimeMillis(),
        retries: Int = KeylessCheck.RETRY_COUNT,
        maxConcurrencyPerProvider: Int = KeylessCheck.MAX_CONCURRENCY_PER_PROVIDER,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
        onNewWorkingModels: (List<String>) -> Unit = {}
    ): KeylessCheckSummary {
        val checked = KeylessCheck.checkedProviders(providers)
        val semaphores = checked.associate { it.id to Semaphore(maxConcurrencyPerProvider) }
        val executor = Executors.newFixedThreadPool(PROBE_THREADS)
        val previousWorking = healthStore.workingModelIds(checked)
        var results = emptyList<KeylessProbeResult>()
        var plans = emptyList<KeylessProviderPlan>()
        var newlyWorking = emptyList<String>()
        try {
            // Ask each provider for its model list in parallel and keep new free models.
            val discoveryFutures = checked.map { provider ->
                executor.submit(Callable {
                    runCatching { fetchModels(provider) }.getOrDefault(emptyList<String>())
                })
            }
            val discoveredByProvider = checked.mapIndexed { index, provider ->
                if (isCancelled()) return@mapIndexed provider.id to emptyList<String>()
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
            // Probe every model in parallel with per-provider concurrency limit and retry.
            val pairs = targets.flatMap { provider -> provider.modelIds.map { modelId -> provider to modelId } }
            val total = pairs.size
            val completed = AtomicInteger(0)
            val futures = pairs.map { (provider, modelId) ->
                executor.submit(Callable {
                    if (isCancelled()) {
                        return@Callable KeylessProbeResult(provider, modelId, false, "Отменено", failure = KeylessFailure.TEMPORARY)
                    }
                    val sem = semaphores[provider.id]
                    if (sem != null) sem.acquire()
                    try {
                        var last = probe(provider, modelId)
                        var attempt = 0
                        while (!last.success && (last.failure == KeylessFailure.TEMPORARY || last.failure == KeylessFailure.NETWORK)
                            && attempt < retries && !isCancelled()) {
                            attempt++
                            try { Thread.sleep(500L * (attempt + 1)) } catch (_: InterruptedException) { }
                            last = probe(provider, modelId)
                        }
                        last
                    } finally {
                        if (sem != null) sem.release()
                    }
                })
            }
            val collected = mutableListOf<KeylessProbeResult>()
            for (future in futures) {
                if (isCancelled()) {
                    executor.shutdownNow()
                    break
                }
                val r = runCatching { future.get() }.getOrElse { error ->
                    val idx = futures.indexOf(future)
                    val (provider, modelId) = pairs[idx]
                    KeylessProbeResult(provider, modelId, false, error.message ?: "Ошибка проверки", failure = KeylessFailure.NETWORK)
                }
                collected.add(r)
                if (!r.success && r.retryAfterMs != null) healthStore.markRateLimited(r.provider.id, r.modelId, r.retryAfterMs)
                val c = completed.incrementAndGet()
                onProgress(c, total)
            }
            results = collected
            plans = KeylessCheck.plan(targets, results)
            // Record reliability + tool support
            results.forEach { r ->
                healthStore.recordReliability(r.provider.id, r.modelId, r.success)
                healthStore.putToolSupport(r.provider.id, r.modelId, r.toolCallSupported)
            }
            newlyWorking = plans.flatMap { plan ->
                plan.workingModelIds.filter { model -> model !in previousWorking.getOrDefault(plan.providerId, emptySet()) }
            }
            plans.forEach { applyPlan(healthStore, it) }
            if (newlyWorking.isNotEmpty()) onNewWorkingModels(newlyWorking)
        } finally {
            executor.shutdownNow()
        }
        healthStore.markChecked(now)
        return KeylessCheckSummary(results, plans, newlyWorking)
    }

    private fun applyPlan(healthStore: KeylessHealthStore, plan: KeylessProviderPlan) {
        if (plan.down) {
            healthStore.markProviderDown(plan.providerId)
            healthStore.markCircuitOpen(plan.providerId)
            return
        }
        healthStore.clearProviderDown(plan.providerId)
        healthStore.clearCircuitOpen(plan.providerId)
        val preferred = plan.workingModelIds.firstOrNull()
        if (preferred != null) healthStore.markWorking(plan.providerId, preferred)
        else healthStore.clearPreferred(plan.providerId)
        plan.workingModelIds.drop(1).forEach { healthStore.markHealthy(plan.providerId, it) }
        plan.latencies.forEach { (modelId, ms) -> healthStore.putLatencySample(plan.providerId, modelId, ms) }
        plan.failedModelIds.forEach { healthStore.markFailed(plan.providerId, it) }
        plan.toolCallSupported.forEach { (modelId, supported) -> healthStore.putToolSupport(plan.providerId, modelId, supported) }
    }

    /**
     * Runs checkAll when the last check is more than a day ago (up to three days on a
     * metered connection). Blocking: run on Dispatchers.IO.
     */
    fun dailyCheckIfDue(
        healthStore: KeylessHealthStore,
        providers: List<ProviderConfig>,
        now: Long = System.currentTimeMillis(),
        unmetered: Boolean = true,
        intervalMs: Long = KeylessModelReport.CHECK_INTERVAL_MS
    ): Boolean {
        if (!KeylessModelReport.isDue(healthStore.lastCheckAt(), now, unmetered, intervalMs)) return false
        checkAll(healthStore, providers, now = now)
        return true
    }
}