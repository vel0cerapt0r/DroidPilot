package app.droidpilot

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.File
import java.util.UUID

data class ChatConversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ChatMessage>,
    val titleEdited: Boolean = false,
    val pinned: Boolean = false
)

object ChatHistoryCodec {
    private val gson = Gson()

    fun encode(conversation: ChatConversation): String {
        require(conversation.id.isNotBlank()) { "Conversation ID is required" }
        require(conversation.messages.size <= 10_000) { "Too many messages in conversation" }
        return gson.toJson(conversation)
    }

    fun decode(encoded: String): ChatConversation {
        require(encoded.length <= 64 * 1024 * 1024) { "Conversation file is too large" }
        val root = try { JsonParser.parseString(encoded).asJsonObject }
            catch (error: Exception) { throw IllegalArgumentException("Invalid conversation data", error) }
        require(root.has("id") && !root.get("id").isJsonNull && root.get("id").asString.isNotBlank()) {
            "Conversation ID is missing"
        }
        require(root.has("messages") && root.get("messages").isJsonArray) { "Conversation messages are missing" }
        root.getAsJsonArray("messages").forEach { element ->
            require(element.isJsonObject) { "Conversation message must be an object" }
            val message = element.asJsonObject
            require(message.get("role")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.isString == true) {
                "Conversation message role is missing"
            }
            require(message.get("content")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.isString == true) {
                "Conversation message content is missing"
            }
            listOf("attachments", "generatedFiles", "toolCalls").forEach { field ->
                require(!message.has(field) || message.get(field).isJsonArray) { "Conversation message field $field is invalid" }
            }
        }
        val conversation = try {
            gson.fromJson(encoded, ChatConversation::class.java)
        } catch (error: JsonParseException) {
            throw IllegalArgumentException("Invalid conversation data", error)
        } ?: throw IllegalArgumentException("Conversation data is empty")
        require(conversation.id.isNotBlank()) { "Conversation ID is missing" }
        require(conversation.messages.size <= 10_000) { "Too many messages in conversation" }
        return conversation
    }
}

class ChatHistoryStore(context: Context) {
    private val directory = File(context.filesDir, "chat_history").apply { mkdirs() }

    fun list(): List<ChatConversation> = directory.listFiles { file ->
        file.isFile && file.extension == "json"
    }.orEmpty().mapNotNull { file ->
        runCatching { ChatHistoryCodec.decode(file.readText(Charsets.UTF_8)) }.getOrNull()
    }.sortedWith(compareByDescending<ChatConversation> { it.pinned }.thenByDescending { it.updatedAt })

    fun save(conversation: ChatConversation) {
        val safeId = conversation.id.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == conversation.id) { "Invalid conversation ID" }
        val destination = File(directory, "$safeId.json")
        // Keep a title set by the user even when the chat is saved again after new messages.
        val stored = if (!conversation.titleEdited && destination.exists()) {
            runCatching { ChatHistoryCodec.decode(destination.readText(Charsets.UTF_8)) }.getOrNull()
        } else null
        val keepStoredTitle = stored?.titleEdited == true && !conversation.titleEdited
        val toWrite = conversation.copy(
            title = if (keepStoredTitle) stored!!.title else conversation.title,
            titleEdited = if (keepStoredTitle) true else conversation.titleEdited,
            pinned = conversation.pinned || stored?.pinned == true
        )
        val temporary = File(directory, "$safeId.json.tmp")
        temporary.writeText(ChatHistoryCodec.encode(toWrite), Charsets.UTF_8)
        check(temporary.renameTo(destination)) { "Unable to save conversation" }
    }

    fun rename(id: String, newTitle: String) {
        val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == id) { "Invalid conversation ID" }
        val existing = list().firstOrNull { it.id == id } ?: return
        val title = newTitle.replace(Regex("\\s+"), " ").trim().take(80)
            .ifBlank { ChatHistoryStore.titleFor(existing.messages) }
        save(existing.copy(title = title, titleEdited = true, updatedAt = System.currentTimeMillis()))
    }

    fun delete(id: String) {
        val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == id) { "Invalid conversation ID" }
        File(directory, "$safeId.json").delete()
    }

    fun setPinned(id: String, pinned: Boolean) {
        val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == id) { "Invalid conversation ID" }
        val existing = list().firstOrNull { it.id == id } ?: return
        // Write directly: save() keeps the stored pin so chat autosave does not lose it,
        // which would make unpinning impossible.
        val temporary = File(directory, "$safeId.json.tmp")
        temporary.writeText(ChatHistoryCodec.encode(existing.copy(pinned = pinned)), Charsets.UTF_8)
        check(temporary.renameTo(File(directory, "$safeId.json"))) { "Unable to save conversation" }
    }

    /** Exports all chats as one JSON array; each element is a full conversation object. */
    fun exportAll(): String {
        val array = org.json.JSONArray()
        list().forEach { conversation ->
            runCatching { org.json.JSONObject(ChatHistoryCodec.encode(conversation)) }.getOrNull()?.let(array::put)
        }
        return array.toString()
    }

    /** Imports conversations from [exportAll] output. Existing chats with the same ID are replaced. */
    fun importConversations(rawList: List<String>): Int {
        require(rawList.size <= 1_000) { "Слишком много чатов в резервной копии" }
        val decoded = rawList.map { ChatHistoryCodec.decode(it) }
        decoded.forEach { save(it) }
        return decoded.size
    }

    fun importAll(raw: String): Int {
        require(raw.length <= 20_000_000) { "Файл истории чатов слишком большой" }
        val array = org.json.JSONArray(raw)
        require(array.length() <= 1_000) { "Слишком много чатов в файле" }
        val rawList = (0 until array.length()).map { index ->
            val item = array.opt(index)
            when (item) {
                is org.json.JSONObject -> item.toString()
                is String -> item
                else -> error("Неверный формат чата в файле")
            }
        }
        return runCatching { importConversations(rawList) }
            .getOrElse { throw IllegalArgumentException("Не удалось прочитать историю чатов: ${it.message}", it) }
    }

    /** Deletes chats whose last update is older than [days] days and returns how many were removed. */
    fun clearOlderThan(days: Int): Int {
        val cutoff = System.currentTimeMillis() - days.coerceAtLeast(1) * 24L * 60L * 60L * 1000L
        val stale = list().filter { it.updatedAt < cutoff }
        stale.forEach { delete(it.id) }
        return stale.size
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
        fun titleFor(messages: List<ChatMessage>): String =
            messages.firstOrNull { it.role == "user" }?.content
                ?.replace(Regex("\\s+"), " ")?.trim()?.take(60)
                ?.ifBlank { null } ?: "Новый чат"
    }
}
