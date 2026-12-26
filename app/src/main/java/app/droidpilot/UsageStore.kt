package app.droidpilot

import android.content.Context
import java.time.LocalDate

/** Estimates token use and checks the optional daily token limit. */
object UsagePolicy {
    /** Rough estimate: about three characters per token for mixed Russian/English text. */
    fun estimateTokens(text: String): Long {
        if (text.isEmpty()) return 0L
        return (text.length / 3 + 1).toLong()
    }

    fun estimateReplyTokens(userText: String, answer: String): Long =
        estimateTokens(userText) + estimateTokens(answer)

    fun isLimitReached(todayTokens: Long, dailyLimit: Int): Boolean =
        dailyLimit > 0 && todayTokens >= dailyLimit

    fun remaining(todayTokens: Long, dailyLimit: Int): Long? =
        if (dailyLimit > 0) (dailyLimit - todayTokens).coerceAtLeast(0L) else null

    /** Estimated answer price in US dollars for the provider's per-million token prices. */
    fun estimateCostUsd(
        inputTokens: Long,
        outputTokens: Long,
        inputPricePerMillion: Double,
        outputPricePerMillion: Double
    ): Double {
        val input = inputPricePerMillion.coerceAtLeast(0.0)
        val output = outputPricePerMillion.coerceAtLeast(0.0)
        if (inputTokens <= 0L && outputTokens <= 0L) return 0.0
        return (inputTokens.coerceAtLeast(0L) * input + outputTokens.coerceAtLeast(0L) * output) / 1_000_000.0
    }

    /** Formats a dollar amount with enough digits to keep small prices visible. */
    fun formatUsd(value: Double): String {
        if (value <= 0.0) return "\$0"
        val pattern = when {
            value >= 1.0 -> "\$%.2f"
            value >= 0.01 -> "\$%.3f"
            else -> "\$%.5f"
        }
        return String.format(java.util.Locale.US, pattern, value)
    }
}

/** Stores estimated token use per day in private preferences. */
class UsageStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("droidpilot_usage", Context.MODE_PRIVATE)

    fun todayKey(): String = LocalDate.now().toString()

    fun todayTokens(): Long = prefs.getLong("tokens_" + todayKey(), 0L)

    fun addTokens(tokens: Long) {
        if (tokens <= 0L) return
        val key = "tokens_" + todayKey()
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + tokens).apply()
    }

    fun todayCostUsd(): Double = prefs.getFloat("cost_" + todayKey(), 0f).toDouble()

    fun addCost(usd: Double) {
        if (usd <= 0.0) return
        val key = "cost_" + todayKey()
        prefs.edit().putFloat(key, prefs.getFloat(key, 0f) + usd.toFloat()).apply()
    }
}
