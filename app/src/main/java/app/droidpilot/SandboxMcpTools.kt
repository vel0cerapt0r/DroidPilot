package app.droidpilot

import com.google.gson.JsonArray
import com.google.gson.JsonObject

object SandboxMcpTools {
    const val TOOL_NAME = "python.execute"

    fun create(executor: (String, Int) -> String): McpTool = McpTool(
        name = TOOL_NAME,
        description = "Execute Python code in DroidPilot's isolated on-device sandbox. Use this when calculations, data processing, file-independent scripts, or code execution will help solve the user's task. Return the execution output to the model, then explain the result to the user. Do not claim success if execution reports an error.",
        inputSchema = JsonObject().apply {
            addProperty("type", "object")
            add("properties", JsonObject().apply {
                add("code", JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", "Complete Python source code to execute.")
                })
                add("timeoutMs", JsonObject().apply {
                    addProperty("type", "integer")
                    addProperty("description", "Execution time limit in milliseconds; maximum 15000.")
                })
            })
            add("required", JsonArray().apply { add("code") })
        }
    ) { args ->
        val code = args.get("code")?.takeIf { it.isJsonPrimitive }?.asString
            ?: error("Python source code is required")
        val errors = SandboxPolicy.validate(code)
        require(errors.isEmpty()) { errors.joinToString() }
        val timeout = (args.get("timeoutMs")?.asInt ?: SandboxPolicy.DEFAULT_TIMEOUT_MS.toInt())
            .coerceIn(SandboxPolicy.MIN_TIMEOUT_MS.toInt(), SandboxPolicy.MAX_TIMEOUT_MS.toInt())
        executor(code, timeout)
    }
}
