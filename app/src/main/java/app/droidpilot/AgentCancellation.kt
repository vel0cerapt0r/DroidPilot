package app.droidpilot

import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AgentCancelledException : RuntimeException("Agent execution was cancelled")

/**
 * Cooperative cancellation shared by the UI and the blocking agent loop.
 * Disconnecting the active HTTP connection interrupts network waits; a tool
 * handler already running is allowed to finish before the loop observes cancellation.
 */
class AgentCancellation {
    private val cancelled = AtomicBoolean(false)
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    val isCancelled: Boolean
        get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
        activeConnection.getAndSet(null)?.disconnect()
    }

    fun throwIfCancelled() {
        if (isCancelled) throw AgentCancelledException()
    }

    fun attach(connection: HttpURLConnection): Boolean {
        if (isCancelled) {
            connection.disconnect()
            return false
        }
        activeConnection.set(connection)
        if (isCancelled) {
            activeConnection.compareAndSet(connection, null)
            connection.disconnect()
            return false
        }
        return true
    }

    fun detach(connection: HttpURLConnection) {
        activeConnection.compareAndSet(connection, null)
    }
}
