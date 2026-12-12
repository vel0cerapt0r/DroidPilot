package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxPolicyTest {
    @Test
    fun rejectsEmptySource() {
        assertTrue(SandboxPolicy.validate("").contains(SandboxPolicy.ERROR_EMPTY))
    }

    @Test
    fun rejectsSourceAboveLimit() {
        assertTrue(SandboxPolicy.validate("x".repeat(SandboxPolicy.MAX_SOURCE_CHARS + 1))
            .contains(SandboxPolicy.ERROR_TOO_LARGE))
    }

    @Test
    fun acceptsNormalPythonSource() {
        assertTrue(SandboxPolicy.validate("print('hello')").isEmpty())
    }

    @Test
    fun clampsExecutionTimeoutToSafeRange() {
        assertFalse(SandboxPolicy.timeoutMillis(1) < SandboxPolicy.MIN_TIMEOUT_MS)
        assertTrue(SandboxPolicy.timeoutMillis(Int.MAX_VALUE) <= SandboxPolicy.MAX_TIMEOUT_MS)
    }
}