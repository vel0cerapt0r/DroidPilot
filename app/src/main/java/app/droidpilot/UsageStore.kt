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
}
