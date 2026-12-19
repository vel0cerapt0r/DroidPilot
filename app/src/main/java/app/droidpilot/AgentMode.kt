package app.droidpilot

enum class AgentMode {
    BUILD,
    PLAN;

    fun label(): String = when (this) {
        BUILD -> "Выполнение"
        PLAN -> "Планирование"
    }
}

object AgentToolPolicy {
    private val planTools = setOf(
        "web.search",
        "web.open",
        "phone.status",
        "phone.read_screen"
    )

    fun availableTools(mode: AgentMode, registeredTools: Set<String>): Set<String> =
        when (mode) {
            AgentMode.BUILD -> registeredTools
            AgentMode.PLAN -> registeredTools intersect planTools
        }

    fun canExecute(mode: AgentMode, toolName: String, registeredTools: Set<String>): Boolean =
        toolName in availableTools(mode, registeredTools)
}
