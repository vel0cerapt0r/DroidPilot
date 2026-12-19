package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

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
    @Test
    fun cancellingDisconnectsTheActiveProviderRequest() {
        val cancellation = AgentCancellation()
        val connection = FakeHttpURLConnection()

        assertTrue(cancellation.attach(connection))
        cancellation.cancel()

        assertTrue(connection.disconnected)
        assertTrue(cancellation.isCancelled)
    }

    private class FakeHttpURLConnection : HttpURLConnection(URL("http://localhost")) {
        var disconnected = false

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy(): Boolean = false

        override fun connect() = Unit
    }

}
