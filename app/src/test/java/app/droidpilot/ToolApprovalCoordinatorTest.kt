package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolApprovalCoordinatorTest {
    @Test
    fun approvalIsRequiredBeforeExecutionByDefault() {
        val decision = ToolApprovalDecision.from(PermissionPolicy.evaluate(
            action = "python.execute",
            resource = "workspace/script.py",
            rules = emptyList()
        ))
        assertEquals(ToolApprovalDecision.ASK, decision)
    }

    @Test
    fun configuredDenyCannotBeOverriddenBySavedApproval() {
        val configured = listOf(PermissionRule("phone.tap", "*", PermissionEffect.DENY))
        val saved = listOf(PermissionRule("phone.tap", "*", PermissionEffect.ALLOW))
        assertEquals(
            PermissionEffect.DENY,
            PermissionPolicy.evaluate("phone.tap", "screen", configured, saved)
        )
    }

    @Test
    fun savedApprovalOnlyAppliesToMatchingToolAndResource() {
        val saved = listOf(PermissionRule("file.create", "reports/*", PermissionEffect.ALLOW))
        assertEquals(PermissionEffect.ALLOW, PermissionPolicy.evaluate("file.create", "reports/a.pdf", emptyList(), saved))
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate("file.create", "private/a.pdf", emptyList(), saved))
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate("file.delete", "reports/a.pdf", emptyList(), saved))
    }

    @Test
    fun permissionDecisionMapsAllowAskAndDeny() {
        assertTrue(ToolApprovalDecision.from(PermissionEffect.ALLOW).isAllowed)
        assertFalse(ToolApprovalDecision.from(PermissionEffect.ASK).isAllowed)
        assertFalse(ToolApprovalDecision.from(PermissionEffect.DENY).isAllowed)
    }
}

private enum class ToolApprovalDecision(val isAllowed: Boolean) {
    ALLOW(true), ASK(false), DENY(false);

    companion object {
        fun from(effect: PermissionEffect): ToolApprovalDecision = when (effect) {
            PermissionEffect.ALLOW -> ALLOW
            PermissionEffect.ASK -> ASK
            PermissionEffect.DENY -> DENY
        }
    }
}
