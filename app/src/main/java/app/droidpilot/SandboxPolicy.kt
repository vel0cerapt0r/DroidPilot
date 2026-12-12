package app.droidpilot

object SandboxPolicy {
    const val MAX_SOURCE_CHARS = 32_000
    const val MAX_OUTPUT_CHARS = 16_000
    const val DEFAULT_TIMEOUT_MS = 5_000L
    const val MIN_TIMEOUT_MS = 1_000L
    const val MAX_TIMEOUT_MS = 15_000L

    const val ERROR_EMPTY = "Код пустой"
    const val ERROR_TOO_LARGE = "Код превышает лимит 32 000 символов"

    fun validate(source: String): List<String> = buildList {
        if (source.isBlank()) add(ERROR_EMPTY)
        if (source.length > MAX_SOURCE_CHARS) add(ERROR_TOO_LARGE)
    }

    fun timeoutMillis(requested: Int): Long =
        requested.toLong().coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
}