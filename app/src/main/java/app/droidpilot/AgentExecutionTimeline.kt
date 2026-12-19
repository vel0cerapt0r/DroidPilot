package app.droidpilot

enum class ToolExecutionStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    INTERRUPTED
}

data class ToolExecutionItem(
    val callId: String,
    val toolName: String,
    val argumentsPreview: String,
    val status: ToolExecutionStatus,
    val result: String? = null
)

sealed interface AgentExecutionEvent {
    data class ToolStarted(
        val callId: String,
        val toolName: String,
        val argumentsPreview: String
    ) : AgentExecutionEvent

    data class ToolFinished(
        val callId: String,
        val result: String,
        val failed: Boolean = false
    ) : AgentExecutionEvent
}

object AgentExecutionTimeline {
    fun recoverAfterProcessDeath(current: List<ToolExecutionItem>): List<ToolExecutionItem> =
        current.map { item ->
            if (item.status == ToolExecutionStatus.RUNNING) {
                item.copy(
                    status = ToolExecutionStatus.INTERRUPTED,
                    result = "Выполнение прервано при закрытии приложения"
                )
            } else item
        }

    fun apply(current: List<ToolExecutionItem>, event: AgentExecutionEvent): List<ToolExecutionItem> =
        when (event) {
            is AgentExecutionEvent.ToolStarted -> {
                val item = ToolExecutionItem(
                    event.callId,
                    event.toolName,
                    event.argumentsPreview,
                    ToolExecutionStatus.RUNNING
                )
                current.filterNot { it.callId == event.callId } + item
            }
            is AgentExecutionEvent.ToolFinished -> current.map { item ->
                if (item.callId == event.callId) {
                    item.copy(
                        status = if (event.failed) ToolExecutionStatus.FAILED else ToolExecutionStatus.SUCCEEDED,
                        result = event.result
                    )
                } else item
            }
        }
}
