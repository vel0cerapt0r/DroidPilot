package app.droidpilot

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File

object AgentExecutionHistoryCodec {
    private val gson = Gson()

    fun encode(items: List<ToolExecutionItem>): String {
        require(items.size <= 10_000) { "Too many execution events" }
        return gson.toJson(items)
    }

    fun decode(encoded: String): List<ToolExecutionItem> {
        require(encoded.length <= 16 * 1024 * 1024) { "Execution history is too large" }
        val root = JsonParser.parseString(encoded)
        require(root.isJsonArray) { "Execution history must be an array" }
        val items = runCatching {
            root.asJsonArray.map { gson.fromJson(it, ToolExecutionItem::class.java) }
        }.getOrElse { throw IllegalArgumentException("Invalid execution history", it) }
        require(items.size <= 10_000) { "Too many execution events" }
        return items
    }
}

class AgentExecutionHistoryStore(context: Context) {
    private val directory = File(context.filesDir, "agent_execution_history").apply { mkdirs() }

    fun load(conversationId: String): List<ToolExecutionItem> {
        val file = fileFor(conversationId)
        if (!file.isFile) return emptyList()
        return runCatching { AgentExecutionHistoryCodec.decode(file.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun recoverAfterProcessDeath(conversationId: String): List<ToolExecutionItem> {
        val loaded = load(conversationId)
        val recovered = AgentExecutionTimeline.recoverAfterProcessDeath(loaded)
        if (recovered != loaded) save(conversationId, recovered)
        return recovered
    }

    @Synchronized
    fun save(conversationId: String, items: List<ToolExecutionItem>) {
        val destination = fileFor(conversationId)
        val temporary = File(directory, "${destination.name}.tmp")
        temporary.writeText(AgentExecutionHistoryCodec.encode(items), Charsets.UTF_8)
        check(temporary.renameTo(destination)) { "Unable to save agent execution history" }
    }

    @Synchronized
    fun delete(conversationId: String) {
        fileFor(conversationId).delete()
    }

    private fun fileFor(conversationId: String): File {
        val safeId = conversationId.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == conversationId) { "Invalid conversation ID" }
        return File(directory, "$safeId.json")
    }
}
