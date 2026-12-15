package app.droidpilot

/**
 * Detects requests that explicitly ask DroidPilot to create or run code.
 * Ordinary explanations and code examples must remain normal chat turns.
 */
internal object PythonExecutionIntent {
    private val explicitExecution = Regex(
        """(?iu)(созда(й|ть)|напиши|написать|сгенерируй|выполни|выполнить|запусти|запустить|проверь|проверить|вычисли|посчитай|рассчитай|\\b(run|execute|test|calculate|compute)\\b)"""
    )
    private val codeContext = Regex(
        """(?iu)(код|скрипт|python|программ|\\b(code|script)\\b|спис(ок|ка)|данн(ые|ых)|вычислен)"""
    )
    private val noExecution = Regex(
        """(?iu)(не\\s+(запускай|запускать|выполняй|выполнять)|без\\s+запуска|только\\s+покажи|не\\s+нужно\\s+запускать|don'?t\\s+(run|execute)|do\\s+not\\s+(run|execute)|without\\s+(running|executing))"""
    )

    fun requiresExecution(text: String): Boolean {
        if (noExecution.containsMatchIn(text)) return false
        return explicitExecution.containsMatchIn(text) && codeContext.containsMatchIn(text)
    }
}
