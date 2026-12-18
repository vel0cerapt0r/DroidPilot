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
    val generatedFiles: List<GeneratedFileRef> = emptyList(),
    val toolResults: List<String> = emptyList(),
    val pythonExecutions: List<PythonExecutionPreview> = emptyList()
)

data class PythonExecutionPreview(
    val code: String,
    val output: String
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
        apiFormat: String = ProviderApiFormat.OPENAI,
        reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
        agentMode: AgentMode = AgentMode.BUILD,
        cancellation: AgentCancellation = AgentCancellation(),
        onExecutionEvent: (AgentExecutionEvent) -> Unit = {},
        onTextDelta: (String) -> Unit = {}
    ): ChatApiResult {
        if (apiKey.isBlank()) return ChatApiResult(false, message = "Не задан API-ключ")
        if (modelId.isBlank()) return ChatApiResult(false, message = "Не выбрана модель")

        val conversation = messages.toMutableList()
        val generatedFiles = mutableListOf<GeneratedFileRef>()
        val visibleToolResults = mutableListOf<String>()
        val pythonExecutions = mutableListOf<PythonExecutionPreview>()
        var activeReasoningLevel = reasoningLevel
        val pythonRequested = agentMode == AgentMode.BUILD &&
            apiFormat != ProviderApiFormat.ANTHROPIC &&
            PythonExecutionIntent.requiresExecution(messages.lastOrNull { it.role == "user" }?.content.orEmpty()) &&
            mcpProtocol?.hasTool(SandboxMcpTools.TOOL_NAME) == true
        val allTools = mcpProtocol?.openAiToolDefinitions().orEmpty()
        val registeredToolNames = allTools.mapNotNull { it.getAsJsonObject("function")?.get("name")?.asString }.toSet()
        val allowedToolNames = AgentToolPolicy.availableTools(agentMode, registeredToolNames)
        var tools = when {
            pythonRequested -> allTools.filter { it.getAsJsonObject("function")?.get("name")?.asString == SandboxMcpTools.TOOL_NAME }
            else -> allTools.filter { it.getAsJsonObject("function")?.get("name")?.asString in allowedToolNames }
        }
        var retriedWithoutTools = false
        var retriedWithAutomaticChoice = false
        repeat(MAX_TOOL_ROUNDS + 1) { round ->
            if (cancellation.isCancelled) return ChatApiResult(false, message = "Выполнение остановлено пользователем", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), pythonExecutions = pythonExecutions.toList())
            val toolChoice = if (pythonRequested && round == 0 && !retriedWithAutomaticChoice) "required" else "auto"
            var response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat, activeReasoningLevel, toolChoice, onTextDelta, cancellation)
            if (!response.success && shouldRetryWithoutReasoning(response.status, response.body, activeReasoningLevel)) {
                activeReasoningLevel = ReasoningLevel.AUTO
                response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat, activeReasoningLevel, if (pythonRequested && round == 0 && !retriedWithAutomaticChoice) "required" else "auto", onTextDelta, cancellation)
            }
            if (!response.success && pythonRequested && !retriedWithAutomaticChoice &&
                shouldRetryWithAutomaticToolChoice(response.status, response.body)) {
                retriedWithAutomaticChoice = true
                response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat, activeReasoningLevel, "auto", onTextDelta, cancellation)
            }
            if (!response.success && shouldRetryWithoutTools(response.status, tools.isNotEmpty(), retriedWithoutTools)) {
                // Routers such as am/free may select a model that does not support tool calling.
                // Retry the same user request once without tool definitions.
                tools = emptyList()
                retriedWithoutTools = true
                response = post(baseUrl, modelId, apiKey, conversation, tools, apiFormat, activeReasoningLevel, "auto", onTextDelta, cancellation)
            }
            if (cancellation.isCancelled) return ChatApiResult(false, message = "Выполнение остановлено пользователем", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), pythonExecutions = pythonExecutions.toList())
            if (!response.success) return ChatApiResult(false, message = response.message, generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList())
            val parsedTurn = runCatching {
                response.assistantTurn ?: if (apiFormat == ProviderApiFormat.ANTHROPIC) AnthropicMessagesCodec.parseAssistantTurn(response.body.orEmpty())
                else ChatCompletionCodec.parseAssistantTurn(response.body.orEmpty())
            }
                .getOrElse { return ChatApiResult(false, message = "Провайдер вернул неподдерживаемый ответ", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList()) }
            // Some models print a tool-call envelope instead of returning structured tool_calls.
            // Normalize only the exact Python markup we support, and only if that tool is registered.
            val plainTextPythonCall = if (
                parsedTurn.toolCalls.isEmpty() && mcpProtocol?.hasTool(SandboxMcpTools.TOOL_NAME) == true
            ) {
                PlainTextPythonToolCallParser.parse(parsedTurn.content)
            } else null
            // Keep the existing narrowly scoped PDF compatibility path.
            val plainTextPdfCall = if (
                parsedTurn.toolCalls.isEmpty() && plainTextPythonCall == null &&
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
            if (pythonRequested && round == 0 && parsedTurn.toolCalls.isEmpty() && plainTextPythonCall == null) {
                return ChatApiResult(
                    false,
                    message = "Модель не вызвала python.execute. Код не запускался; попробуйте повторить запрос или выбрать модель с поддержкой инструментов.",
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList(),
                    pythonExecutions = pythonExecutions.toList()
                )
            }
            val normalizedCall = plainTextPythonCall ?: plainTextPdfCall
            val turn = if (normalizedCall != null) {
                parsedTurn.copy(content = null, toolCalls = listOf(normalizedCall))
            } else parsedTurn

            val forbiddenCall = turn.toolCalls.firstOrNull {
                !AgentToolPolicy.canExecute(agentMode, it.name, registeredToolNames)
            }
            if (forbiddenCall != null) {
                return ChatApiResult(
                    false,
                    message = if (agentMode == AgentMode.PLAN) {
                        "Режим планирования запрещает действие «${forbiddenCall.name}». Переключитесь в режим «Выполнение», если хотите выполнить это действие."
                    } else {
                        "Инструмент «${forbiddenCall.name}» не зарегистрирован и не может быть выполнен."
                    },
                    generatedFiles = generatedFiles.toList(),
                    toolResults = visibleToolResults.toList(),
                    pythonExecutions = pythonExecutions.toList()
                )
            }

            if (turn.toolCalls.isEmpty()) {
                val answer = turn.content?.takeIf { it.isNotBlank() }
                    ?: return ChatApiResult(false, message = "Провайдер вернул пустой ответ", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList())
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
                if (cancellation.isCancelled) return ChatApiResult(false, message = "Выполнение остановлено пользователем", generatedFiles = generatedFiles.toList(), toolResults = visibleToolResults.toList(), pythonExecutions = pythonExecutions.toList())
                val parsedArguments = runCatching { JsonParser.parseString(call.arguments).asJsonObject }
                onExecutionEvent(AgentExecutionEvent.ToolStarted(call.id, call.name, call.arguments.take(2400)))
                val outcome = runCatching {
                    val arguments = parsedArguments.getOrThrow()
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
                    val resultText = content?.firstOrNull()?.asJsonObject?.get("text")?.asString
                        ?: root.getAsJsonObject("error")?.get("message")?.asString
                        ?: "MCP tool returned no content"
                    resultText to (root.getAsJsonObject("result")?.get("isError")?.asBoolean == true)
                }.getOrElse { "MCP tool error: ${it.message ?: "invalid arguments"}" to true }
                val toolResult = outcome.first
                onExecutionEvent(AgentExecutionEvent.ToolFinished(call.id, toolResult.take(4000), outcome.second))
                if (call.name == SandboxMcpTools.TOOL_NAME) {
                    val code = runCatching { JsonParser.parseString(call.arguments).asJsonObject.get("code")?.asString.orEmpty() }.getOrDefault("")
                    pythonExecutions += PythonExecutionPreview(code, toolResult)
                }
                if (call.name in setOf(GeneratedFileMcpTools.TOOL_NAME, PdfDocumentMcpTools.TOOL_NAME) && toolResult.startsWith(GeneratedFileMcpTools.REF_PREFIX)) {
                    val encodedRef = toolResult.substringAfter(GeneratedFileMcpTools.REF_PREFIX).substringBefore('\n')
                    val fileRef = runCatching { Gson().fromJson(encodedRef, GeneratedFileRef::class.java) }.getOrNull()
                    if (fileRef != null) {
                        generatedFiles.add(fileRef)
                        visibleToolResults += "Создан файл «${fileRef.fileName}» (${fileRef.sizeBytes / 1024} КБ). " +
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
        val assistantTurn: ChatAssistantTurn? = null
    )

    private fun post(
        baseUrl: String,
        modelId: String,
        apiKey: String,
        messages: List<ChatMessage>,
        tools: List<JsonObject>,
        apiFormat: String,
        reasoningLevel: ReasoningLevel,
        toolChoice: String = "auto",
        onTextDelta: (String) -> Unit = {},
        cancellation: AgentCancellation
    ): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val anthropic = apiFormat == ProviderApiFormat.ANTHROPIC
            val body = if (anthropic) AnthropicMessagesCodec.requestJson(modelId, messages, tools, reasoningLevel = reasoningLevel, stream = true)
                else ChatCompletionCodec.requestJson(modelId, messages, tools, reasoningLevel, toolChoice, stream = true)
            val endpoint = if (anthropic) "/messages" else "/chat/completions"
            val activeConnection = (URL(baseUrl.trimEnd('/') + endpoint).openConnection() as HttpURLConnection).apply {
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
                setRequestProperty("Accept", "text/event-stream, application/json")
            }
            connection = activeConnection
            if (!cancellation.attach(activeConnection)) return HttpResult(false, message = "Выполнение остановлено пользователем")
            activeConnection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = activeConnection.responseCode
            val stream = if (status in 200..299) activeConnection.inputStream else activeConnection.errorStream
            if (status !in 200..299) {
                val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                HttpResult(false, body = responseBody, message = providerHttpErrorMessage(status, responseBody, endpoint), status = status)
            } else if (anthropic) {
                val parser = AnthropicStreamParser()
                val raw = StringBuilder()
                var firstLine: String? = null
                var eventStream = false
                stream?.bufferedReader(Charsets.UTF_8)?.use { input ->
                    while (true) {
                        val line = input.readLine() ?: break
                        if (firstLine == null && line.isNotBlank()) {
                            firstLine = line
                            eventStream = line.startsWith("event:") || line.startsWith("data:") || line.startsWith(":")
                        }
                        if (eventStream) parser.accept(line, onTextDelta)
                        else raw.append(line).append('\\n')
                    }
                }
                if (eventStream) HttpResult(true, message = "OK", assistantTurn = parser.result())
                else HttpResult(true, raw.toString(), "OK")
            } else if (!anthropic) {
                val parser = OpenAiStreamParser()
                val raw = StringBuilder()
                var firstLine: String? = null
                stream?.bufferedReader(Charsets.UTF_8)?.use { input ->
                    while (true) {
                        val line = input.readLine() ?: break
                        if (firstLine == null && line.isNotBlank()) firstLine = line
                        if (firstLine?.let { it.startsWith("data:") || it.startsWith(":") || it.startsWith("event:") || it.startsWith("id:") || it.startsWith("retry:") } == true) {
                            parser.accept(line)
                            if (line.startsWith("data:") && !line.contains("[DONE]")) {
                                runCatching {
                                    val delta = JsonParser.parseString(line.removePrefix("data:").trim()).asJsonObject
                                        .getAsJsonArray("choices")?.firstOrNull()?.asJsonObject?.getAsJsonObject("delta")
                                        ?.get("content")?.takeUnless { it.isJsonNull }?.asString
                                    if (!delta.isNullOrEmpty()) onTextDelta(delta)
                                }
                            }
                        } else raw.append(line).append('\n')
                    }
                }
                if (firstLine?.let { it.startsWith("data:") || it.startsWith(":") || it.startsWith("event:") } == true) HttpResult(true, message = "OK", assistantTurn = parser.result())
                else HttpResult(true, raw.toString(), "OK")
            } else {
                val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                HttpResult(true, responseBody, "OK")
            }
        } catch (_: Exception) {
            if (cancellation.isCancelled) HttpResult(false, message = "Выполнение остановлено пользователем")
            else HttpResult(false, message = "Не удалось выполнить запрос к модели. Проверьте соединение и настройки провайдера")
        } finally {
            connection?.let { cancellation.detach(it); it.disconnect() }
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

internal fun shouldRetryWithAutomaticToolChoice(status: Int?, responseBody: String?): Boolean {
    if (status != 400) return false
    val detail = responseBody.orEmpty().lowercase()
    return detail.contains("tool_choice") || detail.contains("tool choice") || detail.contains("required")
}

internal fun shouldRetryWithoutTools(status: Int?, hasTools: Boolean, alreadyRetried: Boolean): Boolean =
    status == 400 && hasTools && !alreadyRetried

internal fun shouldRetryWithoutReasoning(status: Int?, responseBody: String?, level: ReasoningLevel): Boolean {
    if (status != 400 || level == ReasoningLevel.AUTO) return false
    val detail = responseBody.orEmpty().lowercase()
    return detail.contains("reasoning_effort") || detail.contains("budget_tokens") ||
        detail.contains("thinking") || detail.contains("unsupported parameter") ||
        detail.contains("unknown parameter")
}
