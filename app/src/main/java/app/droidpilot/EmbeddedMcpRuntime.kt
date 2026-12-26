package app.droidpilot

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream

class EmbeddedMcpRuntime(
    private val context: Context,
    private val pythonExecutor: ((String, String, Int) -> String)? = null,
    private val confirmPhoneAction: ((String) -> Boolean)? = null,
    private val imageGenerator: ((String, String) -> ByteArray)? = null,
    private val imageEditor: ((String) -> ByteArray)? = null,
    private val enabledPlugins: Set<String> = emptySet()
) {
    private val settingsStore = PhoneControlSettingsStore(context)

    fun protocol(): McpProtocol {
        val tools = WebSearchMcpTools.create().toMutableList()
        tools.add(GeneratedFileMcpTools.create(context))
        tools.add(PdfDocumentMcpTools.create(context))
        imageGenerator?.let { tools.add(ImageGenerationMcpTools.create(context, it)) }
        imageEditor?.let { tools.add(ImageGenerationMcpTools.createEditor(context, it)) }
        tools.addAll(IntegrationTools.create(context, enabledPlugins, confirmPhoneAction))
        registerLocalMcpTools(tools, pythonExecutor)
        // Phone-control settings must not disable independent local tools such as Python.
        if (!settingsStore.read().mcpEnabled) return McpProtocol(tools)
        tools.addAll(listOf(
        McpTool(
            "phone.status",
            "Read DroidPilot phone-control status and granted capabilities.",
            schema(),
        ) { _ ->
            val settings = settingsStore.read()
            "MCP=${if (settings.mcpEnabled) "enabled" else "disabled"}; accessibility=${if (PhoneAccessibilityService.isConnected()) "connected" else "not connected"}; gestures=${settings.allowGestures}; textInput=${settings.allowTextInput}; screenRead=${settings.allowScreenRead}; globalActions=${settings.allowGlobalActions}; openApp=${settings.allowOpenApp}"
        },
        McpTool(
            "phone.read_screen",
            "Read visible text and labels from the current Android window. Password fields are excluded and output is limited.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.READ_SCREEN)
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
            val x = args.get("x")?.asFloat ?: error("x is required")
            val y = args.get("y")?.asFloat ?: error("y is required")
            require(x >= 0 && y >= 0 && x < context.resources.displayMetrics.widthPixels && y < context.resources.displayMetrics.heightPixels) {
                "Coordinates are outside the screen"
            }
            requireAllowed(PhoneAction.TAP, "Нажать на экран в точке (${x.toInt()}, ${y.toInt()})?")
            check(PhoneAccessibilityService.instance?.tap(x, y) == true) { "Accessibility service is not enabled or gesture failed" }
            "Tap dispatched at ($x, $y)"
        },
        McpTool(
            "phone.swipe",
            "Swipe between two screen coordinates. Requires gesture control to be enabled.",
            objectSchema(
                listOf("fromX" to "number", "fromY" to "number", "toX" to "number", "toY" to "number", "durationMs" to "integer"),
                listOf("fromX", "fromY", "toX", "toY")
            )
        ) { args ->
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
            requireAllowed(
                PhoneAction.SWIPE,
                "Свайп из точки (${fromX.toInt()}, ${fromY.toInt()}) в точку (${toX.toInt()}, ${toY.toInt()})?"
            )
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
            val text = args.get("text")?.asString ?: error("text is required")
            require(text.length <= 2000) { "Text exceeds 2000 characters" }
            val preview = if (text.length > 80) text.take(80) + "…" else text
            requireAllowed(PhoneAction.TYPE_TEXT, "Ввести текст «$preview» в активное поле?")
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
            requireAllowed(PhoneAction.PRESS_BACK, "Выполнить системное действие «Назад»?")
            check(PhoneAccessibilityService.instance?.pressBack() == true) { "Accessibility service is not enabled" }
            "Back action dispatched"
        },
        McpTool(
            "phone.long_press",
            "Long-press a screen coordinate. Requires gesture control to be enabled in DroidPilot settings.",
            objectSchema("x" to "number", "y" to "number")
        ) { args ->
            val x = args.requiredFloat("x")
            val y = args.requiredFloat("y")
            require(x >= 0 && y >= 0 && x < context.resources.displayMetrics.widthPixels && y < context.resources.displayMetrics.heightPixels) {
                "Coordinates are outside the screen"
            }
            requireAllowed(PhoneAction.LONG_PRESS, "Долгое нажатие в точке (${x.toInt()}, ${y.toInt()})?")
            check(PhoneAccessibilityService.instance?.longPress(x, y) == true) { "Accessibility service is not enabled or gesture failed" }
            "Long press dispatched at ($x, $y)"
        },
        McpTool(
            "phone.scroll",
            "Scroll the current screen content. Direction is 'up' (show lower content) or 'down' (show upper content). Requires gesture control.",
            objectSchema("direction" to "string")
        ) { args ->
            val raw = args.get("direction")?.asString?.trim()?.lowercase().orEmpty()
            require(raw == "up" || raw == "down") { "direction must be 'up' or 'down'" }
            requireAllowed(PhoneAction.SCROLL, "Прокрутить экран " + (if (raw == "up") "вверх" else "вниз") + "?")
            check(PhoneAccessibilityService.instance?.scroll(raw) == true) { "Accessibility service is not enabled or gesture failed" }
            "Scroll dispatched"
        },
        McpTool(
            "phone.open_app",
            "Open an installed Android app by its visible name (part of the name is enough) or by package name. Requires app opening to be enabled.",
            objectSchema("app" to "string")
        ) { args ->
            val query = args.get("app")?.asString?.trim().orEmpty()
            require(query.isNotEmpty() && query.length <= 100) { "app is required" }
            requireAllowed(PhoneAction.OPEN_APP, "Открыть приложение «$query»?")
            val opened = PhoneAccessibilityService.instance?.openApp(query)
            check(opened != null) { "Приложение «$query» не найдено на устройстве или служба доступа не включена" }
            "Приложение открыто: $opened"
        },
        McpTool(
            "phone.home",
            "Go to the Android home screen. Requires global actions to be enabled.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.HOME, "Перейти на главный экран?")
            check(PhoneAccessibilityService.instance?.pressHome() == true) { "Accessibility service is not enabled" }
            "Home action dispatched"
        },
        McpTool(
            "phone.recents",
            "Open the recent apps screen. Requires global actions to be enabled.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.RECENTS, "Открыть экран недавних приложений?")
            check(PhoneAccessibilityService.instance?.pressRecents() == true) { "Accessibility service is not enabled" }
            "Recents action dispatched"
        },
        McpTool(
            "phone.screenshot",
            "Take a screenshot of the current screen and show it in the chat as an image. Requires screen read permission in DroidPilot and Android 11 or newer.",
            schema()
        ) { _ ->
            requireAllowed(PhoneAction.READ_SCREEN, "Сделать снимок экрана и отправить его модели?")
            val bitmap = PhoneAccessibilityService.instance?.captureScreen()
                ?: error("Не удалось сделать снимок экрана. Нужна Android 11 или новее и включённая служба доступности DroidPilot.")
            val bytes = ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            bitmap.recycle()
            val ref = GeneratedFileStore(context).create(
                "droidpilot-screenshot-${System.currentTimeMillis()}.png",
                "image/png",
                bytes
            )
            val saved = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
                .getOrNull()?.let { "; копия сохранена в рабочую папку: $it" }.orEmpty()
            GeneratedFileMcpTools.REF_PREFIX + Gson().toJson(ref) +
                "\nСнимок экрана показан пользователю в чате$saved."
        }
    ))
        return McpProtocol(tools)
    }

    private fun requireAllowed(action: PhoneAction, confirmMessage: String? = null) {
        val settings = settingsStore.read()
        check(PhoneControlPolicy.isAllowed(settings, action)) { "Action is disabled in Phone Control settings" }
        check(PhoneAccessibilityService.isConnected()) { "Enable DroidPilot Accessibility service first" }
        if (confirmMessage != null && settings.requireConfirmation) {
            val approve = confirmPhoneAction
            check(approve != null) {
                "This action requires user confirmation, but the confirmation dialog is not available."
            }
            check(approve.invoke(confirmMessage)) { "Пользователь отклонил действие" }
        }
    }

    private fun JsonObject.requiredFloat(key: String): Float =
        get(key)?.asFloat ?: error("$key is required")

    private fun schema() = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject())
    }

    private fun objectSchema(vararg fields: Pair<String, String>): JsonObject =
        objectSchema(fields.toList(), fields.map { it.first })

    private fun objectSchema(fields: List<Pair<String, String>>, required: List<String>) = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject().apply {
            fields.forEach { (name, type) ->
                add(name, JsonObject().apply { addProperty("type", type) })
            }
        })
        add("required", com.google.gson.JsonArray().apply {
            required.forEach { add(it) }
        })
    }
}

internal fun registerLocalMcpTools(
    tools: MutableList<McpTool>,
    pythonExecutor: ((String, String, Int) -> String)?
) {
    pythonExecutor?.let { tools.add(SandboxMcpTools.createWithInput(it)) }
}
