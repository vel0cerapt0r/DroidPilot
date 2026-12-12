package app.droidpilot

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Gson

data class ChatMessage(
    val role: String,
    val content: String
)

object ChatCompletionCodec {
    fun requestJson(modelId: String, messages: List<ChatMessage>): String {
        require(modelId.isNotBlank()) { "Model ID is required" }
        require(messages.isNotEmpty()) { "At least one message is required" }

        val root = JsonObject().apply {
            addProperty("model", modelId)
            addProperty("stream", false)
            add("messages", JsonArray().apply {
                messages.forEach { message ->
                    add(JsonObject().apply {
                        addProperty("role", message.role)
                        addProperty("content", message.content)
                    })
                }
            })
        }
        return Gson().toJson(root)
    }

    fun parseAssistantText(responseBody: String): String =
        parseAssistantTextOrNull(responseBody)
            ?: throw IllegalArgumentException("Provider response contains no assistant message")

    fun parseAssistantTextOrNull(responseBody: String): String? = runCatching {
        val root = JsonParser.parseString(responseBody).asJsonObject
        val choices = root.getAsJsonArray("choices") ?: return null
        val message = choices.firstOrNull()?.asJsonObject?.getAsJsonObject("message") ?: return null
        message.get("content")?.takeUnless { it.isJsonNull }?.asString
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
