package app.droidpilot

import android.content.Context

enum class PhoneAction { READ_STATUS, READ_SCREEN, TAP, SWIPE, LONG_PRESS, SCROLL, TYPE_TEXT, PRESS_BACK, HOME, RECENTS, OPEN_APP }

data class PhoneControlSettings(
    val mcpEnabled: Boolean = true,
    val allowScreenRead: Boolean = false,
    val allowGestures: Boolean = false,
    val allowTextInput: Boolean = false,
    val allowGlobalActions: Boolean = false,
    val allowOpenApp: Boolean = false,
    val requireConfirmation: Boolean = true
)

object PhoneControlPolicy {
    fun isAllowed(settings: PhoneControlSettings, action: PhoneAction): Boolean {
        if (!settings.mcpEnabled) return false
        return when (action) {
            PhoneAction.READ_STATUS -> true
            PhoneAction.READ_SCREEN -> settings.allowScreenRead
            PhoneAction.TAP, PhoneAction.SWIPE, PhoneAction.LONG_PRESS, PhoneAction.SCROLL -> settings.allowGestures
            PhoneAction.TYPE_TEXT -> settings.allowTextInput
            PhoneAction.PRESS_BACK, PhoneAction.HOME, PhoneAction.RECENTS -> settings.allowGlobalActions
            PhoneAction.OPEN_APP -> settings.allowOpenApp
        }
    }
}

class PhoneControlSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("phone_control_settings", Context.MODE_PRIVATE)

    fun read() = PhoneControlSettings(
        mcpEnabled = prefs.getBoolean("mcp_enabled", true),
        allowScreenRead = prefs.getBoolean("allow_screen_read", false),
        allowGestures = prefs.getBoolean("allow_gestures", false),
        allowTextInput = prefs.getBoolean("allow_text_input", false),
        allowGlobalActions = prefs.getBoolean("allow_global_actions", false),
        allowOpenApp = prefs.getBoolean("allow_open_app", false),
        requireConfirmation = prefs.getBoolean("require_confirmation", true)
    )

    fun update(settings: PhoneControlSettings) {
        prefs.edit()
            .putBoolean("mcp_enabled", settings.mcpEnabled)
            .putBoolean("allow_screen_read", settings.allowScreenRead)
            .putBoolean("allow_gestures", settings.allowGestures)
            .putBoolean("allow_text_input", settings.allowTextInput)
            .putBoolean("allow_global_actions", settings.allowGlobalActions)
            .putBoolean("allow_open_app", settings.allowOpenApp)
            .putBoolean("require_confirmation", settings.requireConfirmation)
            .apply()
    }
}