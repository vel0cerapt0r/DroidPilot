package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsPolicyTest {
    @Test
    fun reasoningLevelsMapToSupportedApiValues() {
        assertNull(ReasoningLevel.AUTO.openAiValue)
        assertEquals("minimal", ReasoningLevel.MINIMAL.openAiValue)
        assertEquals("low", ReasoningLevel.LOW.openAiValue)
        assertEquals("medium", ReasoningLevel.MEDIUM.openAiValue)
        assertEquals("high", ReasoningLevel.HIGH.openAiValue)
        assertEquals("xhigh", ReasoningLevel.MAXIMUM.openAiValue)
    }

    @Test
    fun reasoningLevelsMapToIncreasingAnthropicBudgets() {
        val budgets = listOf(
            ReasoningLevel.MINIMAL.anthropicBudgetTokens!!,
            ReasoningLevel.LOW.anthropicBudgetTokens!!,
            ReasoningLevel.MEDIUM.anthropicBudgetTokens!!,
            ReasoningLevel.HIGH.anthropicBudgetTokens!!,
            ReasoningLevel.MAXIMUM.anthropicBudgetTokens!!
        )
        assertTrue(budgets.zipWithNext().all { (a, b) -> b > a })
        assertTrue(budgets.last() < 8192)
        assertNull(ReasoningLevel.AUTO.anthropicBudgetTokens)
    }

    @Test
    fun acceptsOnlyPersistableSafTreeUris() {
        assertTrue(WorkspacePolicy.isValidTreeUri("content://com.android.externalstorage.documents/tree/primary%3ADocuments"))
        assertFalse(WorkspacePolicy.isValidTreeUri("file:///sdcard/Documents"))
        assertFalse(WorkspacePolicy.isValidTreeUri("https://example.com/folder"))
        assertFalse(WorkspacePolicy.isValidTreeUri(""))
    }
}
