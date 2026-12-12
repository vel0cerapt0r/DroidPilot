package app.droidpilot

object ProviderModelPolicy {
    fun normalizeModelIds(values: List<String>): List<String> =
        values.map(String::trim).filter(String::isNotEmpty).distinct()

    fun resolveSelection(modelIds: List<String>, selectedModelId: String?): String? {
        val models = normalizeModelIds(modelIds)
        return selectedModelId?.trim()?.takeIf { it in models } ?: models.firstOrNull()
    }

    fun mergeModelIds(existing: List<String>, discovered: List<String>): List<String> =
        normalizeModelIds(existing + discovered)
}

object ImageApiEndpoints {
    fun supportsImageApi(apiFormat: String): Boolean = apiFormat == ProviderApiFormat.OPENAI

    fun generation(baseUrl: String): String = baseUrl.trimEnd('/') + "/images/generations"

    fun edit(baseUrl: String): String = baseUrl.trimEnd('/') + "/images/edits"
}
