package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolPolicyTest {
    private val registered = setOf(
        "web.search", "web.open", "phone.status", "phone.read_screen",
        "phone.tap", "phone.type_text", "python.execute", "file.create", "document.create_pdf"
    )

    @Test
    fun planModeExposesOnlyReadOnlyTools() {
        assertEquals(
            setOf("web.search", "web.open", "phone.status", "phone.read_screen"),
            AgentToolPolicy.availableTools(AgentMode.PLAN, registered)
        )
    }

    @Test
    fun buildModeExposesAllRegisteredTools() {
        assertEquals(registered, AgentToolPolicy.availableTools(AgentMode.BUILD, registered))
    }

    @Test
    fun policyRejectsUnregisteredAndMutatingPlanCalls() {
        assertFalse(AgentToolPolicy.canExecute(AgentMode.PLAN, "phone.tap", registered))
        assertFalse(AgentToolPolicy.canExecute(AgentMode.PLAN, "unknown.tool", registered))
        assertTrue(AgentToolPolicy.canExecute(AgentMode.PLAN, "web.search", registered))
        assertTrue(AgentToolPolicy.canExecute(AgentMode.BUILD, "phone.tap", registered))
    }
}
