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
}
