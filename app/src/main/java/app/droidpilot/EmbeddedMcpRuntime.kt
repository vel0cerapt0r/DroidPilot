package app.droidpilot

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.google.gson.JsonObject

class EmbeddedMcpRuntime(
    private val context: Context,
    private val pythonExecutor: ((String, String, Int) -> String)? = null,
    private val toolApproval: ((String, JsonObject) -> String?)? = null,
    private val subagentExecutor: ((String, String) -> String)? = null
) {
    private val settingsStore = PhoneControlSettingsStore(context)

    fun protocol(): McpProtocol {
        val tools = WebSearchMcpTools.create().toMutableList()
        tools.add(GeneratedFileMcpTools.create(context))
        tools.add(PdfDocumentMcpTools.create(context))
        registerLocalMcpTools(tools, pythonExecutor)
        subagentExecutor?.let { tools.add(SubagentMcpTools.create(it)) }
        // Phone-control settings must not disable independent local tools such as Python.
        if (!settingsStore.read().mcpEnabled) return createEmbeddedMcpProtocol(tools, toolApproval)
        tools.addAll(listOf(
        McpTool(
            "phone.status",
            "Read DroidPilot phone-control status and granted capabilities.",
            schema(),
        ) { _ ->
            val settings = settingsStore.read()
            "MCP=${if (settings.mcpEnabled) "enabled" else "disabled"}; accessibility=${if (PhoneAccessibilityService.isConnected()) "connected" else "not connected"}; gestures=${settings.allowGestures}; textInput=${settings.allowTextInput}; screenRead=${settings.allowScreenRead}; globalActions=${settings.allowGlobalActions}"
        },
        McpTool(
            "phone.read_screen",
            "Read visible text and labels from the current Android window. Password fields are excluded and output is limited.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.READ_SCREEN, requireConfirmation = false)
            PhoneAccessibilityService.instance?.readScreenText()
                ?: error("No readable active window or Accessibility service is unavailable")
        },
        McpTool(
            "phone.open_accessibility_settings",
            "Open Android Accessibility settings so the user can enable DroidPilot control.",
            schema()
        ) { _ ->
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened Android Accessibility settings. The user must enable DroidPilot manually."
        },
        McpTool(
            "phone.tap",
            "Tap a screen coordinate. Requires gesture control to be enabled in DroidPilot settings.",
            objectSchema("x" to "number", "y" to "number")
        ) { args ->
            requireAllowed(PhoneAction.TAP)
            val x = args.get("x")?.asFloat ?: error("x is required")
            val y = args.get("y")?.asFloat ?: error("y is required")
            require(x >= 0 && y >= 0 && x < context.resources.displayMetrics.widthPixels && y < context.resources.displayMetrics.heightPixels) {
                "Coordinates are outside the screen"
            }
            check(PhoneAccessibilityService.instance?.tap(x, y) == true) { "Accessibility service is not enabled or gesture failed" }
            "Tap dispatched at ($x, $y)"
        },
        McpTool(
            "phone.swipe",
            "Swipe between two screen coordinates. Requires gesture control to be enabled.",
            objectSchema("fromX" to "number", "fromY" to "number", "toX" to "number", "toY" to "number", "durationMs" to "integer")
        ) { args ->
            requireAllowed(PhoneAction.SWIPE)
            val fromX = args.requiredFloat("fromX")
            val fromY = args.requiredFloat("fromY")
            val toX = args.requiredFloat("toX")
            val toY = args.requiredFloat("toY")
            val duration = (args.get("durationMs")?.asLong ?: 350L).coerceIn(80L, 1500L)
            val width = context.resources.displayMetrics.widthPixels
            val height = context.resources.displayMetrics.heightPixels
            require(listOf(fromX, toX).all { it in 0f..width.toFloat() } && listOf(fromY, toY).all { it in 0f..height.toFloat() }) {
                "Swipe coordinates are outside the screen"
            }
            check(PhoneAccessibilityService.instance?.swipe(fromX, fromY, toX, toY, duration) == true) {
                "Accessibility service is not enabled or gesture failed"
            }
            "Swipe dispatched"
        },
        McpTool(
            "phone.type_text",
            "Type text into the currently focused field. Requires text input to be enabled.",
            objectSchema("text" to "string")
        ) { args ->
            requireAllowed(PhoneAction.TYPE_TEXT)
            val text = args.get("text")?.asString ?: error("text is required")
            require(text.length <= 2000) { "Text exceeds 2000 characters" }
            check(PhoneAccessibilityService.instance?.typeText(text) == true) {
                "No focused editable field or Accessibility service is unavailable"
            }
            "Text entered"
        },
        McpTool(
            "phone.press_back",
            "Perform Android Back action. Requires global actions to be enabled.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.PRESS_BACK)
            check(PhoneAccessibilityService.instance?.pressBack() == true) { "Accessibility service is not enabled" }
            "Back action dispatched"
        }
    ))
        return createEmbeddedMcpProtocol(tools, toolApproval)
    }

    private fun requireAllowed(action: PhoneAction, requireConfirmation: Boolean = true) {
        val settings = settingsStore.read()
        check(PhoneControlPolicy.isAllowed(settings, action)) { "Action is disabled in Phone Control settings" }
        check(PhoneAccessibilityService.isConnected()) { "Enable DroidPilot Accessibility service first" }
        // User confirmation is enforced centrally by McpProtocol's approval gate
        // before this handler is entered; do not block an already-approved action here.
    }

    private fun JsonObject.requiredFloat(key: String): Float =
        get(key)?.asFloat ?: error("$key is required")

    private fun schema() = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject())
    }

    private fun objectSchema(vararg fields: Pair<String, String>) = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject().apply {
            fields.forEach { (name, type) ->
                add(name, JsonObject().apply { addProperty("type", type) })
            }
        })
        add("required", com.google.gson.JsonArray().apply {
            fields.forEach { add(it.first) }
        })
    }
}

internal fun registerLocalMcpTools(
    tools: MutableList<McpTool>,
    pythonExecutor: ((String, String, Int) -> String)?
) {
    pythonExecutor?.let { tools.add(SandboxMcpTools.createWithInput(it)) }
}


internal fun createEmbeddedMcpProtocol(
    tools: List<McpTool>,
    toolApproval: ((String, JsonObject) -> String?)?
): McpProtocol = McpProtocol(tools, authorizeTool = toolApproval)
