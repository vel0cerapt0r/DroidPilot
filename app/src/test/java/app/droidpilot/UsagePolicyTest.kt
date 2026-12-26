package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsagePolicyTest {
    @Test
    fun estimatesTokensFromTextLength() {
        assertEquals(0L, UsagePolicy.estimateTokens(""))
        assertTrue(UsagePolicy.estimateTokens("Привет") >= 2L)
        assertTrue(UsagePolicy.estimateTokens("текст ".repeat(100)) > UsagePolicy.estimateTokens("текст"))
        assertEquals(
            UsagePolicy.estimateTokens("вопрос") + UsagePolicy.estimateTokens("ответ"),
            UsagePolicy.estimateReplyTokens("вопрос", "ответ")
        )
    }

    @Test
    fun dailyLimitWorksAndZeroMeansUnlimited() {
        assertFalse(UsagePolicy.isLimitReached(10_000, 0))
        assertNull(UsagePolicy.remaining(10_000, 0))
        assertFalse(UsagePolicy.isLimitReached(499, 500))
        assertTrue(UsagePolicy.isLimitReached(500, 500))
        assertTrue(UsagePolicy.isLimitReached(600, 500))
        assertEquals(1L, UsagePolicy.remaining(499, 500))
        assertEquals(0L, UsagePolicy.remaining(700, 500))
    }

    @Test
    fun estimatesCostFromTokenPricesPerMillion() {
        // 1000 input tokens at $1/M and 2000 output tokens at $2/M = $0.001 + $0.004.
        val cost = UsagePolicy.estimateCostUsd(1_000, 2_000, 1.0, 2.0)
        assertEquals(0.005, cost, 0.0000001)
        assertEquals(0.0, UsagePolicy.estimateCostUsd(1_000, 2_000, 0.0, 0.0), 0.0000001)
        assertEquals(0.0, UsagePolicy.estimateCostUsd(0, 0, 5.0, 5.0), 0.0000001)
        assertEquals("$0", UsagePolicy.formatUsd(0.0))
        assertEquals("$0.00100", UsagePolicy.formatUsd(0.001))
        assertEquals("$0.250", UsagePolicy.formatUsd(0.25))
        assertEquals("$1.50", UsagePolicy.formatUsd(1.5))
    }
}
