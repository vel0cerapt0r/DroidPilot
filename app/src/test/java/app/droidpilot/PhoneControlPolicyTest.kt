package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlPolicyTest {
    @Test
    fun phoneActionsAreDisabledByDefault() {
        val settings = PhoneControlSettings()
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.READ_SCREEN))
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.TAP))
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.TYPE_TEXT))
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.PRESS_BACK))
    }

    @Test
    fun readOnlyStatusIsAllowedWhenMcpIsEnabled() {
        val settings = PhoneControlSettings(mcpEnabled = true)
        assertTrue(PhoneControlPolicy.isAllowed(settings, PhoneAction.READ_STATUS))
    }

    @Test
    fun screenReadCanBeEnabledSeparatelyFromPhoneActions() {
        val settings = PhoneControlSettings(mcpEnabled = true, allowScreenRead = true)
        assertTrue(PhoneControlPolicy.isAllowed(settings, PhoneAction.READ_SCREEN))
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.TAP))
    }

    @Test
    fun actionRequiresItsOwnPermissionToggle() {
        val settings = PhoneControlSettings(mcpEnabled = true, allowGestures = true)
        assertTrue(PhoneControlPolicy.isAllowed(settings, PhoneAction.TAP))
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.TYPE_TEXT))
    }

    @Test
    fun globalActionsRemainDisabledUntilExplicitlyEnabled() {
        val settings = PhoneControlSettings(mcpEnabled = true, allowGestures = true)
        assertFalse(PhoneControlPolicy.isAllowed(settings, PhoneAction.PRESS_BACK))
    }
}