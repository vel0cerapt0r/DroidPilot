package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCancellationTest {
    @Test
    fun cancellationIsIdempotentAndVisibleToTheAgentLoop() {
        val cancellation = AgentCancellation()

        assertFalse(cancellation.isCancelled)
        cancellation.cancel()
        cancellation.cancel()

        assertTrue(cancellation.isCancelled)
    }

    @Test
    fun cancelledExecutionFailsFastBeforeStartingAnotherStep() {
        val cancellation = AgentCancellation()
        cancellation.cancel()

        var reachedNextStep = false
        try {
            cancellation.throwIfCancelled()
            reachedNextStep = true
        } catch (_: AgentCancelledException) {
            // Expected: the agent loop must not start another request or tool.
        }

        assertFalse(reachedNextStep)
    }
}
