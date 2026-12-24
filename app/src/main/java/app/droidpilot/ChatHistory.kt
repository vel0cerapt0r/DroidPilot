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
    val titleEdited: Boolean = false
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
    }.sortedByDescending { it.updatedAt }

    fun save(conversation: ChatConversation) {
        val safeId = conversation.id.replace(Regex("[^A-Za-z0-9_-]"), "")
        require(safeId.isNotBlank() && safeId == conversation.id) { "Invalid conversation ID" }
        val destination = File(directory, "$safeId.json")
        // Keep a title set by the user even when the chat is saved again after new messages.
        val stored = if (!conversation.titleEdited && destination.exists()) {
            runCatching { ChatHistoryCodec.decode(destination.readText(Charsets.UTF_8)) }.getOrNull()
        } else null
        val toWrite = if (stored?.titleEdited == true && !conversation.titleEdited) {
            conversation.copy(title = stored.title, titleEdited = true)
        } else conversation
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

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
        fun titleFor(messages: List<ChatMessage>): String =
            messages.firstOrNull { it.role == "user" }?.content
                ?.replace(Regex("\\s+"), " ")?.trim()?.take(60)
                ?.ifBlank { null } ?: "Новый чат"
    }
}
