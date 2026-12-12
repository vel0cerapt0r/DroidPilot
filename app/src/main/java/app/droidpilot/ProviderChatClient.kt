package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL

data class ChatApiResult(
    val success: Boolean,
    val assistantText: String? = null,
    val message: String,
    val generatedFiles: List<GeneratedFileRef> = emptyList()
)

object ProviderChatClient {
    private const val MAX_TOOL_ROUNDS = 4

    /** Blocking call. Invoke from Dispatchers.IO, never from the main thread. */
    fun send(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        mcpProtocol: McpProtocol? = null,
        apiFormat: String = ProviderApiFormat.OPENAI
    ): ChatApiResult {
        if (apiKey.isBlank()) return ChatApiResult(false, message = "Не задан API-ключ")
        if (modelId.isBlank()) return ChatApiResult(false, message = "Не выбрана модель")

        val conversation = messages.toMutableList()
        val generatedFiles = mutableListOf<GeneratedFileRef>()
        var tools = mcpProtocol?.openAiToolDefinitions().orEmpty()
        var retriedWithoutTools = false
        repeat(MAX_TOOL_ROUNDS + 1) { round ->
            var response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat)
            if (!response.success && shouldRetryWithoutTools(response.status, tools.isNotEmpty(), retriedWithoutTools)) {
                // Routers such as am/free may select a model that does not support tool calling.
                // Retry the same user request once without tool definitions.
                tools = emptyList()
                retriedWithoutTools = true
                response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat)
            }
            if (!response.success) return ChatApiResult(false, message = response.message)
            val turn = runCatching {
                if (apiFormat == ProviderApiFormat.ANTHROPIC) AnthropicMessagesCodec.parseAssistantTurn(response.body.orEmpty())
                else ChatCompletionCodec.parseAssistantTurn(response.body.orEmpty())
            }
                .getOrElse { return ChatApiResult(false, message = "Провайдер вернул неподдерживаемый ответ") }

            if (turn.toolCalls.isEmpty()) {
                val answer = turn.content?.takeIf { it.isNotBlank() }
                    ?: return ChatApiResult(false, message = "Провайдер вернул пустой ответ")
                return ChatApiResult(true, assistantText = answer, message = "OK", generatedFiles = generatedFiles.toList())
            }
            if (mcpProtocol == null) {
                return ChatApiResult(false, message = "Модель запросила инструменты, но MCP не подключён")
            }
            if (round == MAX_TOOL_ROUNDS) {
                return ChatApiResult(false, message = "Превышен лимит последовательных вызовов MCP-инструментов")
            }

            conversation.add(ChatMessage("assistant", turn.content.orEmpty(), toolCalls = turn.toolCalls))
            turn.toolCalls.forEach { call ->
                val toolResult = runCatching {
                    val arguments = JsonParser.parseString(call.arguments).asJsonObject
                    val request = JsonObject().apply {
                        addProperty("jsonrpc", "2.0")
                        addProperty("id", call.id)
                        addProperty("method", "tools/call")
                        add("params", JsonObject().apply {
                            addProperty("name", call.name)
                            add("arguments", arguments)
                        })
                    }
                    val result = mcpProtocol.handle(Gson().toJson(request))
                        ?: error("MCP returned no response")
                    val root = JsonParser.parseString(result).asJsonObject
                    val content = root.getAsJsonObject("result")?.getAsJsonArray("content")
                    content?.firstOrNull()?.asJsonObject?.get("text")?.asString
                        ?: root.getAsJsonObject("error")?.get("message")?.asString
                        ?: "MCP tool returned no content"
                }.getOrElse { "MCP tool error: ${it.message ?: "invalid arguments"}" }
                if (call.name == GeneratedFileMcpTools.TOOL_NAME && toolResult.startsWith(GeneratedFileMcpTools.REF_PREFIX)) {
                    val encodedRef = toolResult.substringAfter(GeneratedFileMcpTools.REF_PREFIX).substringBefore('\n')
                    runCatching { Gson().fromJson(encodedRef, GeneratedFileRef::class.java) }
                        .getOrNull()?.let { generatedFiles.add(it) }
                }
                conversation.add(
                    ChatMessage(
                        role = "tool",
                        content = toolResult,
                        toolCallId = call.id,
                        name = call.name
                    )
                )
            }
        }
        return ChatApiResult(false, message = "Не удалось завершить вызовы инструментов")
    }

    private data class HttpResult(
        val success: Boolean,
        val body: String? = null,
        val message: String,
        val status: Int? = null
    )

    private fun post(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        tools: List<JsonObject>,
        apiFormat: String
    ): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val anthropic = apiFormat == ProviderApiFormat.ANTHROPIC
            val body = if (anthropic) AnthropicMessagesCodec.requestJson(modelId, messages, tools)
                else ChatCompletionCodec.requestJson(modelId, messages, tools)
            val endpoint = if (anthropic) "/messages" else "/chat/completions"
            connection = (URL(baseUrl.trimEnd('/') + endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 90_000
                doOutput = true
                if (anthropic) {
                    setRequestProperty("x-api-key", apiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                } else {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                HttpResult(false, message = providerHttpErrorMessage(status, responseBody, endpoint), status = status)
            } else {
                HttpResult(true, responseBody, "OK")
            }
        } catch (_: Exception) {
            HttpResult(false, message = "Не удалось выполнить запрос к модели. Проверьте соединение и настройки провайдера")
        } finally {
            connection?.disconnect()
        }
    }
}

internal fun providerHttpErrorMessage(status: Int, responseBody: String, endpoint: String? = null): String {
    val prefix = when (status) {
        401, 403 -> "Провайдер отклонил API-ключ или доступ (HTTP $status)"
        404 -> "Endpoint ${endpoint ?: "API"} не найден (HTTP 404)"
        429 -> "Превышен лимит запросов провайдера (HTTP 429)"
        else -> "Ошибка провайдера HTTP $status"
    }
    val detail = runCatching {
        val root = JsonParser.parseString(responseBody).asJsonObject
        root.getAsJsonObject("error")?.get("message")?.takeUnless { it.isJsonNull }?.asString
            ?: root.getAsJsonObject("error")?.get("type")?.takeUnless { it.isJsonNull }?.asString
    }.getOrNull()?.trim()?.take(500)
        ?: responseBody.trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }?.take(300)
    return if (detail.isNullOrBlank()) prefix else "$prefix: $detail"
}

internal fun shouldRetryWithoutTools(status: Int?, hasTools: Boolean, alreadyRetried: Boolean): Boolean =
    status == 400 && hasTools && !alreadyRetried
