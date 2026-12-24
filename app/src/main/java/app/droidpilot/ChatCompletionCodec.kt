package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class ChatToolCall(
    val id: String,
    val name: String,
    val arguments: String
)

data class ChatAssistantTurn(
    val content: String?,
    val toolCalls: List<ChatToolCall>
)

data class ChatMessage(
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val toolCalls: List<ChatToolCall> = emptyList(),
    val name: String? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val generatedFiles: List<GeneratedFileRef> = emptyList(),
    val codePreview: String? = null
)

data class ChatAttachment(
    val fileName: String,
    val mimeType: String,
    val dataBase64: String? = null,
    val extractedText: String? = null
) {
    fun payloadSizeBytes(): Long =
        (dataBase64?.length?.toLong()?.times(3L)?.div(4L) ?: 0L) +
            (extractedText?.length?.toLong()?.times(2L) ?: 0L)
}

object ChatCompletionCodec {
    fun requestJson(
        modelId: String,
        messages: List<ChatMessage>,
        tools: List<JsonObject> = emptyList(),
        reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
        toolChoice: String = "auto",
        stream: Boolean = false
    ): String {
        require(modelId.isNotBlank()) { "Model ID is required" }
        require(messages.isNotEmpty()) { "At least one message is required" }

        val root = JsonObject().apply {
            addProperty("model", modelId)
            addProperty("stream", stream)
            reasoningLevel.openAiValue?.let { addProperty("reasoning_effort", it) }
            add("messages", JsonArray().apply {
                messages.forEach { message ->
                    add(JsonObject().apply {
                        addProperty("role", message.role)
                        val imageAttachments = message.attachments.filter { it.dataBase64 != null && it.mimeType.startsWith("image/") }
                        val documentText = message.attachments.filter { !it.extractedText.isNullOrBlank() }
                            .joinToString("\n\n") { "[Файл: ${it.fileName}]\n${it.extractedText}" }
                        if (imageAttachments.isEmpty()) {
                            addProperty("content", listOf(message.content, documentText).filter { it.isNotBlank() }.joinToString("\n\n"))
                        } else {
                            add("content", JsonArray().apply {
                                val text = listOf(message.content, documentText).filter { it.isNotBlank() }.joinToString("\n\n")
                                if (text.isNotBlank()) add(JsonObject().apply {
                                    addProperty("type", "text")
                                    addProperty("text", text)
                                })
                                imageAttachments.forEach { attachment ->
                                    add(JsonObject().apply {
                                        addProperty("type", "image_url")
                                        add("image_url", JsonObject().apply {
                                            addProperty("url", "data:${attachment.mimeType};base64,${attachment.dataBase64}")
                                        })
                                    })
                                }
                            })
                        }
                        message.toolCallId?.let { addProperty("tool_call_id", it) }
                        message.name?.let { addProperty("name", it) }
                        if (message.toolCalls.isNotEmpty()) {
                            add("tool_calls", JsonArray().apply {
                                message.toolCalls.forEach { call ->
                                    add(JsonObject().apply {
                                        addProperty("id", call.id)
                                        addProperty("type", "function")
                                        add("function", JsonObject().apply {
                                            addProperty("name", call.name)
                                            addProperty("arguments", call.arguments)
                                        })
                                    })
                                }
                            })
                        }
                    })
                }
            })
            if (tools.isNotEmpty()) {
                add("tools", JsonArray().apply { tools.forEach { add(it) } })
                addProperty("tool_choice", toolChoice)
            }
        }
        return Gson().toJson(root)
    }

    fun parseAssistantTurn(responseBody: String): ChatAssistantTurn {
        val message = JsonParser.parseString(responseBody).asJsonObject
            .getAsJsonArray("choices")
            ?.firstOrNull()
            ?.asJsonObject
            ?.getAsJsonObject("message")
            ?: throw IllegalArgumentException("Provider response contains no assistant message")
        val content = message.get("content")?.takeUnless { it.isJsonNull }?.let { element ->
            when {
                element.isJsonPrimitive -> element.asString
                element.isJsonArray -> element.asJsonArray.mapNotNull { part ->
                    runCatching {
                        if (part.isJsonPrimitive) part.asString
                        else {
                            val partObject = part.asJsonObject
                            partObject.get("text")?.takeUnless { it.isJsonNull }?.asString
                                ?: partObject.get("content")?.takeUnless { it.isJsonNull }?.asString
                        }
                    }.getOrNull()
                }.joinToString("")
                else -> null
            }
        }
        val calls = message.getAsJsonArray("tool_calls")?.mapIndexedNotNull { index, item ->
            runCatching {
                val callObject = item.asJsonObject
                val function = callObject.getAsJsonObject("function")
                val arguments = function.get("arguments")?.takeUnless { it.isJsonNull }?.let { element ->
                    if (element.isJsonPrimitive) element.asString else element.toString()
                }.orEmpty()
                ChatToolCall(
                    id = callObject.get("id")?.takeUnless { it.isJsonNull }?.asString
                        ?.takeIf { it.isNotBlank() } ?: "call-$index",
                    name = function.get("name").asString,
                    arguments = arguments
                )
            }.getOrNull()
        }.orEmpty()
        return ChatAssistantTurn(content, calls)
    }

    fun parseAssistantText(responseBody: String): String =
        parseAssistantTextOrNull(responseBody)
            ?: throw IllegalArgumentException("Provider response contains no assistant message")

    fun parseAssistantTextOrNull(responseBody: String): String? = runCatching {
        parseAssistantTurn(responseBody).content?.takeIf { it.isNotBlank() }
    }.getOrNull()
}