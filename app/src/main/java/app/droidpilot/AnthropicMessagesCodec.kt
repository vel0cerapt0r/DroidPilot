package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Translates the app's provider-neutral chat/tool representation to and from
 * Anthropic's Messages API format.
 */
object AnthropicMessagesCodec {
    fun requestJson(
        modelId: String,
        messages: List<ChatMessage>,
        openAiTools: List<JsonObject> = emptyList(),
        maxTokens: Int = 4096,
        reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
        stream: Boolean = false
    ): String {
        require(modelId.isNotBlank()) { "Model ID is required" }
        require(messages.isNotEmpty()) { "At least one message is required" }

        val systemText = messages.filter { it.role == "system" }
            .joinToString("\n\n") { it.content }
        val converted = JsonArray()
        messages.filter { it.role != "system" }.forEach { message ->
            when (message.role) {
                "tool" -> converted.add(JsonObject().apply {
                    addProperty("role", "user")
                    add("content", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("type", "tool_result")
                            addProperty("tool_use_id", message.toolCallId.orEmpty())
                            addProperty("content", message.content)
                        })
                    })
                })
                "assistant" -> {
                    val blocks = JsonArray()
                    if (message.content.isNotBlank()) {
                        blocks.add(JsonObject().apply {
                            addProperty("type", "text")
                            addProperty("text", message.content)
                        })
                    }
                    message.toolCalls.forEach { call ->
                        blocks.add(JsonObject().apply {
                            addProperty("type", "tool_use")
                            addProperty("id", call.id)
                            addProperty("name", call.name)
                            add("input", runCatching { JsonParser.parseString(call.arguments).asJsonObject }
                                .getOrDefault(JsonObject()))
                        })
                    }
                    converted.add(JsonObject().apply {
                        addProperty("role", "assistant")
                        add("content", blocks)
                    })
                }
                else -> converted.add(JsonObject().apply {
                    addProperty("role", "user")
                    add("content", JsonArray().apply {
                        val documentText = message.attachments.filter { !it.extractedText.isNullOrBlank() }
                            .joinToString("\n\n") { "[Файл: ${it.fileName}]\n${it.extractedText}" }
                        val text = listOf(message.content, documentText).filter { it.isNotBlank() }.joinToString("\n\n")
                        if (text.isNotBlank()) add(JsonObject().apply {
                            addProperty("type", "text")
                            addProperty("text", text)
                        })
                        message.attachments.filter { it.dataBase64 != null && it.mimeType.startsWith("image/") }.forEach { attachment ->
                            val mediaType = attachment.mimeType.takeIf { it in setOf("image/jpeg", "image/png", "image/webp", "image/gif") } ?: "image/jpeg"
                            add(JsonObject().apply {
                                addProperty("type", "image")
                                add("source", JsonObject().apply {
                                    addProperty("type", "base64")
                                    addProperty("media_type", mediaType)
                                    addProperty("data", attachment.dataBase64)
                                })
                            })
                        }
                    })
                })
            }
        }

        val root = JsonObject().apply {
            addProperty("model", modelId)
            if (stream) addProperty("stream", true)
            val thinkingBudget = reasoningLevel.anthropicBudgetTokens
            addProperty("max_tokens", if (thinkingBudget == null) maxTokens.coerceIn(1, 8192) else 8192)
            if (thinkingBudget != null) {
                add("thinking", JsonObject().apply {
                    addProperty("type", "enabled")
                    addProperty("budget_tokens", thinkingBudget)
                })
            }
            add("messages", converted)
            if (systemText.isNotBlank()) addProperty("system", systemText)
            if (openAiTools.isNotEmpty()) {
                add("tools", JsonArray().apply {
                    openAiTools.forEach { definition ->
                        val function = definition.getAsJsonObject("function") ?: return@forEach
                        add(JsonObject().apply {
                            addProperty("name", function.get("name")?.asString.orEmpty())
                            function.get("description")?.let { add("description", it) }
                            add("input_schema", function.get("parameters") ?: JsonObject().apply {
                                addProperty("type", "object")
                            })
                        })
                    }
                })
            }
        }
        return Gson().toJson(root)
    }

    fun parseAssistantTurn(responseBody: String): ChatAssistantTurn {
        val root = JsonParser.parseString(responseBody).asJsonObject
        val blocks = root.getAsJsonArray("content")
            ?: throw IllegalArgumentException("Anthropic response contains no content")
        val text = StringBuilder()
        val calls = mutableListOf<ChatToolCall>()
        blocks.forEach { element ->
            val block = element.asJsonObject
            when (block.get("type")?.asString) {
                "text" -> block.get("text")?.takeUnless { it.isJsonNull }?.asString?.let(text::append)
                "tool_use" -> calls += ChatToolCall(
                    id = block.get("id").asString,
                    name = block.get("name").asString,
                    arguments = Gson().toJson(block.getAsJsonObject("input") ?: JsonObject())
                )
            }
        }
        return ChatAssistantTurn(text.toString().takeIf { it.isNotBlank() }, calls)
    }
}
