package app.droidpilot

/**
 * Pure (non-Android) state for the active chat reply and history autosave.
 * It tracks which chat owns the running reply and suppresses repeated history writes.
 */
class ChatSessionState {
    private var generation = 0
    private var lastSavedId: String? = null
    private var lastSavedMessages: List<ChatMessage>? = null

    /** Starts a new reply and returns the token that identifies it. */
    fun beginReply(): Int {
        generation++
        return generation
    }

    /** Invalidates the active reply, for example after a chat switch or deletion. */
    fun cancelReply() {
        generation++
    }

    /** True while [token] still belongs to the visible chat. */
    fun owns(token: Int): Boolean = token == generation

    /** Empty assistant bubble that is shown while a streamed reply arrives. */
    fun isStreamingPlaceholder(message: ChatMessage): Boolean =
        message.role == "assistant" && message.content.isBlank() &&
            message.generatedFiles.isEmpty() && message.attachments.isEmpty() && message.codePreview == null

    /** History snapshot without empty streaming placeholders. */
    fun historySnapshot(messages: List<ChatMessage>): List<ChatMessage> =
        messages.filterNot(::isStreamingPlaceholder)

    /** True when the finished chat must be written to disk. */
    fun shouldSaveHistory(
        historyReady: Boolean,
        isSending: Boolean,
        conversationId: String,
        messages: List<ChatMessage>
    ): Boolean {
        if (!historyReady || isSending || messages.isEmpty()) return false
        return conversationId != lastSavedId || messages != lastSavedMessages
    }

    fun markHistorySaved(conversationId: String, messages: List<ChatMessage>) {
        lastSavedId = conversationId
        lastSavedMessages = messages
    }
}
