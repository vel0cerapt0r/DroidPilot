package app.droidpilot

import android.content.Context
import android.util.Base64
import com.google.gson.JsonObject

object GeneratedFileMcpTools {
    const val TOOL_NAME = "file.create"
    const val REF_PREFIX = "DROIDPILOT_FILE_REF:"

    fun create(context: Context): McpTool = McpTool(
        name = TOOL_NAME,
        description = "Create a downloadable file for the user. Provide a safe fileName, MIME type, content as UTF-8 text or Base64, and encoding='text' or 'base64'. The file will appear in the chat with preview and download actions. Maximum size is 20 MB.",
        inputSchema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("fileName", JsonObject().apply { addProperty("type", "string") })
                add("mimeType", JsonObject().apply { addProperty("type", "string") })
                add("content", JsonObject().apply { addProperty("type", "string") })
                add("encoding", JsonObject().apply {
                    addProperty("type", "string")
                    add("enum", com.google.gson.JsonArray().apply { add("text"); add("base64") })
                })
            })
            add("required", com.google.gson.JsonArray().apply {
                add("fileName"); add("mimeType"); add("content")
            })
        }
    ) { args ->
        val fileName = args.get("fileName")?.asString ?: error("fileName is required")
        val mimeType = args.get("mimeType")?.asString ?: error("mimeType is required")
        val content = args.get("content")?.asString ?: error("content is required")
        val encoding = args.get("encoding")?.asString ?: "text"
        require(content.length <= (GeneratedFilePolicy.MAX_FILE_BYTES * 4L / 3L + 16L)) { "File content exceeds 20 MB" }
        val bytes = when (encoding) {
            "text" -> content.toByteArray(Charsets.UTF_8)
            "base64" -> Base64.decode(content, Base64.DEFAULT)
            else -> error("encoding must be text or base64")
        }
        val ref = GeneratedFileStore(context).create(fileName, mimeType, bytes)
        val workspaceResult = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
        val destinationMessage = workspaceResult.fold(
            onSuccess = { savedName ->
                if (savedName == null) "Рабочая папка не выбрана; файл доступен в чате для скачивания."
                else "Копия сохранена в рабочую папку: $savedName."
            },
            onFailure = { "Файл доступен в чате, но копирование в рабочую папку не удалось: ${it.message ?: "ошибка доступа"}." }
        )
        REF_PREFIX + com.google.gson.Gson().toJson(ref) +
            "\n$destinationMessage Он будет показан пользователю с действиями предпросмотра и скачивания."
    }
}
