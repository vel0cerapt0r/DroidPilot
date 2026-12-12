package app.droidpilot

object OcrTextProcessor {
    fun clean(raw: String): String = raw
        .replace("\u0000", "")
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .trim()

    fun isUseful(text: String): Boolean {
        val normalized = clean(text)
        return normalized.count { it.isLetterOrDigit() } >= 8
    }
}
