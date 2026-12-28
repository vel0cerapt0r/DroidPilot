package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

data class ChatApiResult(
    val success: Boolean,
    val assistantText: String? = null,
    val message: String,
    val generatedFiles: List<GeneratedFileRef> = emptyList(),
    val toolResults: List<String> = emptyList(),
    val pythonExecutions: List<PythonExecutionPreview> = emptyList(),
    val stopped: Boolean = false,
    val modelFailure: Boolean = false,
    val retryAfterMs: Long? = null
)

data class PythonExecutionPreview(
    val code: String,
    val output: String
)

object ProviderChatClient {
    const val PHONE_SCREENSHOT_TOOL = "phone.screenshot"
    private const val MAX_TOOL_ROUNDS = 4
    private const val MAX_ATTEMPTS = 3

    /**
     * Blocking call. Invoke from Dispatchers.IO, never from the main thread.
     * When [onTextDelta] is set, the request asks the provider for a streamed response and
     * reports every text fragment as it arrives. [streamControl] cancels the request.
     */
    fun send(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        mcpProtocol: McpProtocol? = null,
        apiFormat: String = ProviderApiFormat.OPENAI,
        reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
        onTextDelta: ((String) -> Unit)? = null,
        onTextReset: (() -> Unit)? = null,
        streamControl: ChatStreamControl? = null,
        keyless: Boolean = false
    ): ChatApiResult {
        if (apiKey.isBlank() && !keyless) return ChatApiResult(false, message = "Не задан API-ключ")
        if (modelId.isBlank()) return ChatApiResult(false, message = "Не выбрана модель")
        val streaming = onTextDelta != null

        val conversation = messages.toMutableList()
        val generatedFiles = mutableListOf<GeneratedFileRef>()
        val visibleToolResults = mutableListOf<String>()
        val pythonExecutions = mutableListOf<PythonExecutionPreview>()
        var activeReasoningLevel = reasoningLevel
        val pythonRequested = apiFormat != ProviderApiFormat.ANTHROPIC &&
            PythonExecutionIntent.requiresExecution(messages.lastOrNull { it.role == "user" }?.content.orEmpty()) &&
            mcpProtocol?.hasTool(SandboxMcpTools.TOOL_NAME) == true
        var tools = mcpProtocol?.openAiToolDefinitions().orEmpty()
        if (pythonRequested) {
            tools = tools.filter { it.getAsJsonObject("function")?.get("name")?.asString == SandboxMcpTools.TOOL_NAME }
        }
        var retriedWithoutTools = false
        var retriedWithAutomaticChoice = false
        repeat(MAX_TOOL_ROUNDS + 1) { round ->
            if (round > 0) onTextReset?.invoke()
            val toolChoice = if (pythonRequested && round == 0 && !retriedWithAutomaticChoice) "required" else "auto"
            fun request(choice: String): HttpResult = post(
                baseUrl, modelId, apiKey, conversation, tools, apiFormat, activeReasoningLevel, choice,
                streaming, onTextDelta, streamControl, keyless
            )
            var response = request(toolChoice)
            if (!response.success && shouldRetryWithoutReasoning(response.status, response.body, activeReasoningLevel)) {
                activeReasoningLevel = ReasoningLevel.AUTO
                response = request(toolChoice)
            }
            if (!response.success && pythonRequested && !retriedWithAutomaticChoice &&
                shouldRetryWithAutomaticToolChoice(response.status, response.body)) {
                retriedWithAutomaticChoice = true
                response = request("auto")
            }
            if (!response.success && shouldRetryWithoutTools(response.status, tools.isNotEmpty(), retriedWithoutTools)) {
                // Routers such as am/free may select a model that does not support tool calling.
                // Retry the same user request once without tool definitions.
                tools = emptyList()
                retriedWithoutTools = true
                response = request("auto")
            }
            if (response.cancelled) {
                return ChatApiResult(
                    true,
                    assistantText = response.turn?.content?.takeIf { it.isNotBlank() },
                    message = "Генерация остановлена",
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList(),
                    pythonExecutions = pythonExecutions.toList(),
                    stopped = true
                )
            }
            if (!response.success) return ChatApiResult(false, message = response.message, generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), pythonExecutions = pythonExecutions.toList(), modelFailure = response.modelFailure, retryAfterMs = response.retryAfterMs)
            val parsedTurn = response.turn ?: runCatching {
                if (apiFormat == ProviderApiFormat.ANTHROPIC) AnthropicMessagesCodec.parseAssistantTurn(response.body.orEmpty())
                else ChatCompletionCodec.parseAssistantTurn(response.body.orEmpty())
            }
                .getOrElse { return ChatApiResult(false, message = "Провайдер вернул неподдерживаемый ответ", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList()) }
            // Some models print a JSON envelope like {"tool":"web.search","arguments":{...}}
            // instead of structured tool_calls. Accept it only for registered tools.
            val plainTextJsonCall = if (parsedTurn.toolCalls.isEmpty() && mcpProtocol != null) {
                PlainTextJsonToolCallParser.parse(parsedTurn.content, mcpProtocol::hasTool)
            } else null
            // Some models print a tool-call envelope instead of returning structured tool_calls.
            // Normalize only the exact Python markup we support, and only if that tool is registered.
            val plainTextPythonCall = if (
                parsedTurn.toolCalls.isEmpty() && plainTextJsonCall == null &&
                mcpProtocol?.hasTool(SandboxMcpTools.TOOL_NAME) == true
            ) {
                PlainTextPythonToolCallParser.parse(parsedTurn.content)
            } else null
            // Keep the existing narrowly scoped PDF compatibility path.
            val plainTextPdfCall = if (
                parsedTurn.toolCalls.isEmpty() && plainTextJsonCall == null && plainTextPythonCall == null &&
                mcpProtocol?.hasTool(PdfDocumentMcpTools.TOOL_NAME) == true
            ) {
                PlainTextPdfToolCallParser.parse(parsedTurn.content)
            } else null
            if (
                parsedTurn.toolCalls.isEmpty() &&
                parsedTurn.content?.trim()?.startsWith("<tool_call>") == true &&
                plainTextPythonCall == null
            ) {
                return ChatApiResult(
                    false,
                    message = "Модель вернула текстовый вызов инструмента в неподдерживаемом формате или инструмент не зарегистрирован. Выполнение не запускалось.",
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList()
                )
            }
            if (pythonRequested && round == 0 && parsedTurn.toolCalls.isEmpty() && plainTextPythonCall == null && plainTextJsonCall == null) {
                return ChatApiResult(
                    false,
                    message = "Модель не вызвала python.execute. Код не запускался; попробуйте повторить запрос или выбрать модель с поддержкой инструментов.",
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList(),
                    pythonExecutions = pythonExecutions.toList()
                )
            }
            val normalizedCall = plainTextJsonCall ?: plainTextPythonCall ?: plainTextPdfCall
            val turn = if (normalizedCall != null) {
                parsedTurn.copy(content = null, toolCalls = listOf(normalizedCall))
            } else parsedTurn

            if (turn.toolCalls.isEmpty()) {
                val answer = turn.content?.takeIf { it.isNotBlank() }
                    ?: return ChatApiResult(false, message = "Провайдер вернул пустой ответ", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), modelFailure = true)
                return ChatApiResult(
                    true,
                    assistantText = answer,
                    message = "OK",
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList(),
                    pythonExecutions = pythonExecutions.toList()
                )
            }
            if (mcpProtocol == null) {
                return ChatApiResult(false, message = "Модель запросила инструменты, но MCP не подключён", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList())
            }
            if (round == MAX_TOOL_ROUNDS) {
                return ChatApiResult(false, message = "Превышен лимит последовательных вызовов MCP-инструментов", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList())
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
                if (call.name == SandboxMcpTools.TOOL_NAME) {
                    val code = runCatching { JsonParser.parseString(call.arguments).asJsonObject.get("code")?.asString.orEmpty() }.getOrDefault("")
                    pythonExecutions += PythonExecutionPreview(code, toolResult)
                }
                if (call.name in setOf(
                        GeneratedFileMcpTools.TOOL_NAME, PdfDocumentMcpTools.TOOL_NAME,
                        ImageGenerationMcpTools.TOOL_NAME, ImageGenerationMcpTools.EDIT_TOOL_NAME,
                        IntegrationTools.DOCUMENTS_CREATE_TOOL, PHONE_SCREENSHOT_TOOL
                    ) && toolResult.startsWith(GeneratedFileMcpTools.REF_PREFIX)) {
                    val encodedRef = toolResult.substringAfter(GeneratedFileMcpTools.REF_PREFIX).substringBefore('\n')
                    val fileRef = runCatching { Gson().fromJson(encodedRef, GeneratedFileRef::class.java) }.getOrNull()
                    if (fileRef != null) {
                        generatedFiles.add(fileRef)
                        val created = when (call.name) {
                            ImageGenerationMcpTools.TOOL_NAME, ImageGenerationMcpTools.EDIT_TOOL_NAME -> "Создано изображение"
                            PHONE_SCREENSHOT_TOOL -> "Сделан снимок экрана"
                            else -> "Создан файл"
                        }
                        visibleToolResults += "$created «${fileRef.fileName}» (${fileRef.sizeBytes / 1024} КБ). " +
                            toolResult.substringAfter('\n', "Файл готов к скачиванию из чата.")
                    }
                } else if (call.name != SandboxMcpTools.TOOL_NAME) {
                    visibleToolResults += "${call.name}: ${toolResult.take(4000)}"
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
        return ChatApiResult(false, message = "Не удалось завершить вызовы инструментов", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), pythonExecutions = pythonExecutions.toList())
    }

    private data class HttpResult(
        val success: Boolean,
        val body: String? = null,
        val message: String,
        val status: Int? = null,
        val turn: ChatAssistantTurn? = null,
        val cancelled: Boolean = false,
        val retryable: Boolean = false,
        val modelFailure: Boolean = false,
        val retryAfterMs: Long? = null
    )

    private fun post(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        tools: List<JsonObject>,
        apiFormat: String,
        reasoningLevel: ReasoningLevel,
        toolChoice: String,
        streaming: Boolean,
        onTextDelta: ((String) -> Unit)?,
        streamControl: ChatStreamControl?,
        keyless: Boolean
    ): HttpResult {
        var attempt = 0
        while (true) {
            if (streamControl?.cancelled == true) return HttpResult(false, message = "Генерация остановлена", cancelled = true)
            val result = postOnce(
                baseUrl, modelId, apiKey, messages, tools, apiFormat, reasoningLevel, toolChoice,
                streaming, onTextDelta, streamControl, keyless
            )
            if (result.success || result.cancelled || !result.retryable || attempt >= MAX_ATTEMPTS - 1) return result
            attempt++
            val deadline = System.currentTimeMillis() + 700L * attempt
            while (System.currentTimeMillis() < deadline) {
                if (streamControl?.cancelled == true) return HttpResult(false, message = "Генерация остановлена", cancelled = true)
                runCatching { Thread.sleep(100) }
            }
        }
    }

    private fun postOnce(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        tools: List<JsonObject>,
        apiFormat: String,
        reasoningLevel: ReasoningLevel,
        toolChoice: String,
        streaming: Boolean,
        onTextDelta: ((String) -> Unit)?,
        streamControl: ChatStreamControl?,
        keyless: Boolean
    ): HttpResult {
        val anthropic = apiFormat == ProviderApiFormat.ANTHROPIC
        val openAiParser = ChatCompletionStreamParser()
        val anthropicParser = AnthropicStreamParser()
        var connection: HttpURLConnection? = null
        var emitted = false
        try {
            val body = if (anthropic) AnthropicMessagesCodec.requestJson(modelId, messages, tools, reasoningLevel = reasoningLevel, stream = streaming)
                else ChatCompletionCodec.requestJson(modelId, messages, tools, reasoningLevel, toolChoice, stream = streaming)
            val endpoint = if (anthropic) "/messages" else "/chat/completions"
            connection = (URL(baseUrl.trimEnd('/') + endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = if (streaming) 30_000 else 90_000
                doOutput = true
                if (anthropic) {
                    setRequestProperty("x-api-key", apiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                } else if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", if (streaming) "text/event-stream" else "application/json")
            }
            streamControl?.attach(connection)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val responseBody = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val retryAfter = parseRetryAfterMs(connection.getHeaderField("Retry-After"))
                return HttpResult(
                    false,
                    body = responseBody,
                    message = providerHttpErrorMessage(status, responseBody, endpoint),
                    status = status,
                    retryable = shouldRetryHttpStatus(status),
                    modelFailure = KeylessFailureRules.isModelFailureStatus(status),
                    retryAfterMs = retryAfter
                )
            }
            if (!streaming) {
                val responseBody = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return HttpResult(true, responseBody, "OK")
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var event: String? = null
                val data = StringBuilder()
                fun flush() {
                    if (data.isEmpty()) {
                        event = null
                        return
                    }
                    val payload = data.toString()
                    data.setLength(0)
                    val delta = if (anthropic) anthropicParser.feed(event, payload) else openAiParser.feed(payload)
                    event = null
                    if (!delta.isNullOrEmpty()) {
                        emitted = true
                        connection?.readTimeout = 120_000
                        onTextDelta?.invoke(delta)
                    }
                }
                while (true) {
                    if (streamControl?.cancelled == true) {
                        val turn = if (anthropic) anthropicParser.result() else openAiParser.result()
                        return HttpResult(false, message = "Генерация остановлена", cancelled = true, turn = turn)
                    }
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            flush()
                            if (if (anthropic) anthropicParser.isDone else openAiParser.isDone) break
                        }
                        line.startsWith(":") -> Unit
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> data.append(line.removePrefix("data:").trim())
                    }
                }
                flush()
            }
            val turn = if (anthropic) anthropicParser.result() else openAiParser.result()
            return HttpResult(true, message = "OK", turn = turn)
        } catch (error: Exception) {
            if (streamControl?.cancelled == true) {
                val turn = if (anthropic) anthropicParser.result() else openAiParser.result()
                return HttpResult(false, message = "Генерация остановлена", cancelled = true, turn = turn)
            }
            val message = when (error) {
                is SocketTimeoutException -> "Превышено время ожидания ответа модели. Попробуйте ещё раз."
                is UnknownHostException -> "Не удалось найти сервер провайдера. Проверьте интернет и адрес."
                is ConnectException -> "Не удалось подключиться к провайдеру. Проверьте интернет и адрес."
                is IllegalStateException -> error.message ?: "Ошибка провайдера при потоковом ответе"
                else -> "Не удалось выполнить запрос к модели. Проверьте соединение и настройки провайдера"
            }
            val retryable = !emitted && error !is IllegalStateException
            val turn = if (streaming && !anthropic) openAiParser.result() else if (streaming) anthropicParser.result() else null
            return HttpResult(false, message = message, retryable = retryable, turn = turn)
        } finally {
            connection?.disconnect()
        }
    }
}

internal fun shouldRetryHttpStatus(status: Int): Boolean =
    status == 408 || status == 429 || status in 500..599

internal fun providerHttpErrorMessage(status: Int, responseBody: String, endpoint: String? = null): String {
    val prefix = when (status) {
        401, 403 -> "Провайдер отклонил API-ключ или доступ (HTTP $status)"
        404 -> "Endpoint ${endpoint ?: "API"} не найден (HTTP 404)"
        429 -> "Превышен лимит запросов провайдера (HTTP 429). Повторите позже."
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

internal fun shouldRetryWithAutomaticToolChoice(status: Int?, responseBody: String?): Boolean {
    if (status != 400) return false
    val detail = responseBody.orEmpty().lowercase()
    return detail.contains("tool_choice") || detail.contains("tool choice") || detail.contains("required")
}

internal fun shouldRetryWithoutTools(status: Int?, hasTools: Boolean, alreadyRetried: Boolean): Boolean =
    status == 400 && hasTools && !alreadyRetried

internal fun parseRetryAfterMs(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    val seconds = value.trim().toLongOrNull()
    if (seconds != null) return seconds * 1000L
    return runCatching {
        val date = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(value.trim())
        val diff = (date?.time ?: 0L) - System.currentTimeMillis()
        if (diff > 0) diff else null
    }.getOrNull()
}

internal fun shouldRetryWithoutReasoning(status: Int?, responseBody: String?, level: ReasoningLevel): Boolean {
    if (status != 400 || level == ReasoningLevel.AUTO) return false
    val detail = responseBody.orEmpty().lowercase()
    return detail.contains("reasoning_effort") || detail.contains("budget_tokens") ||
        detail.contains("thinking") || detail.contains("unsupported parameter") ||
        detail.contains("unknown parameter")
}
