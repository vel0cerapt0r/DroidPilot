package app.droidpilot

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Chat tool for image generation through the selected provider and its API key.
 * The generated PNG is saved as a regular generated file, so the chat shows it
 * with preview and download actions and copies it to the workspace folder.
 */
object ImageGenerationMcpTools {
    const val TOOL_NAME = "image.generate"
    const val EDIT_TOOL_NAME = "image.edit"
    val ALLOWED_SIZES = listOf("1024x1024", "1024x1536", "1536x1024")
    private const val MAX_PROMPT_CHARS = 4000

    fun create(context: Context, generate: (prompt: String, size: String) -> ByteArray): McpTool = McpTool(
        name = TOOL_NAME,
        description = "Generate a new image from a text prompt with the selected provider's image model. Use it when the user asks to draw, create or generate a picture. Provide a detailed prompt in English and an optional size. The image appears in the chat.",
        inputSchema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("prompt", JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", "Detailed description of the image to generate.")
                })
                add("size", JsonObject().apply {
                    addProperty("type", "string")
                    add("enum", JsonArray().apply { ALLOWED_SIZES.forEach { add(it) } })
                    addProperty("description", "Optional image size. Default is 1024x1024.")
                })
            })
            add("required", JsonArray().apply { add("prompt") })
        }
    ) { args ->
        val prompt = args.get("prompt")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            ?: error("prompt is required")
        require(prompt.isNotEmpty()) { "prompt is required" }
        require(prompt.length <= MAX_PROMPT_CHARS) { "prompt exceeds $MAX_PROMPT_CHARS characters" }
        val size = args.get("size")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            .ifEmpty { ALLOWED_SIZES.first() }
        require(size in ALLOWED_SIZES) { "size must be one of ${ALLOWED_SIZES.joinToString()}" }
        val bytes = generate(prompt, size)
        require(bytes.isNotEmpty()) { "Провайдер вернул пустое изображение" }
        val ref = GeneratedFileStore(context).create(
            "droidpilot-image-${System.currentTimeMillis()}.png",
            "image/png",
            bytes
        )
        val workspaceResult = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
        val destinationMessage = workspaceResult.fold(
            onSuccess = { savedName ->
                if (savedName == null) "Рабочая папка не выбрана; изображение доступно в чате."
                else "Копия сохранена в рабочую папку: $savedName."
            },
            onFailure = { "Изображение доступно в чате, но копирование в рабочую папку не удалось: ${it.message ?: "ошибка доступа"}." }
        )
        GeneratedFileMcpTools.REF_PREFIX + Gson().toJson(ref) +
            "\n$destinationMessage Изображение показано пользователю в чате."
    }

    /**
     * Chat tool for editing the image that the user attached to the current message.
     * Registered only when the message contains a supported image attachment.
     */
    fun createEditor(context: Context, edit: (prompt: String) -> ByteArray): McpTool = McpTool(
        name = EDIT_TOOL_NAME,
        description = "Edit the image attached by the user in the current message. Use it when the user asks to change, redraw, fix, extend or restyle the attached picture. Provide a detailed prompt in English that describes the requested change. The edited image appears in the chat.",
        inputSchema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("prompt", JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", "Detailed description of the change to apply to the attached image.")
                })
            })
            add("required", JsonArray().apply { add("prompt") })
        }
    ) { args ->
        val prompt = args.get("prompt")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            ?: error("prompt is required")
        require(prompt.isNotEmpty()) { "prompt is required" }
        require(prompt.length <= MAX_PROMPT_CHARS) { "prompt exceeds $MAX_PROMPT_CHARS characters" }
        val bytes = edit(prompt)
        require(bytes.isNotEmpty()) { "Провайдер вернул пустое изображение" }
        val ref = GeneratedFileStore(context).create(
            "droidpilot-edited-${System.currentTimeMillis()}.png",
            "image/png",
            bytes
        )
        val workspaceResult = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
        val destinationMessage = workspaceResult.fold(
            onSuccess = { savedName ->
                if (savedName == null) "Рабочая папка не выбрана; изображение доступно в чате."
                else "Копия сохранена в рабочую папку: $savedName."
            },
            onFailure = { "Изображение доступно в чате, но копирование в рабочую папку не удалось: ${it.message ?: "ошибка доступа"}." }
        )
        GeneratedFileMcpTools.REF_PREFIX + Gson().toJson(ref) +
            "\n$destinationMessage Изображение показано пользователю в чате."
    }
}
