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

    fun toggleSelection(selected: List<String>, modelId: String): List<String> =
        if (modelId in selected) selected.filterNot { it == modelId }
        else normalizeModelIds(selected + modelId)

    fun selectVisible(selected: List<String>, visible: List<String>): List<String> =
        normalizeModelIds(selected + visible)

    /** Image model from provider settings, else the active chat model, else the provider's first model. */
    fun resolveImageModel(configuredImageModelId: String?, activeModelId: String?, fallbackModelId: String): String =
        configuredImageModelId?.trim()?.takeIf(String::isNotEmpty)
            ?: activeModelId?.trim()?.takeIf(String::isNotEmpty)
            ?: fallbackModelId.trim()
}

object ImageApiEndpoints {
    fun supportsImageApi(apiFormat: String): Boolean = apiFormat == ProviderApiFormat.OPENAI

    fun generation(baseUrl: String): String = baseUrl.trimEnd('/') + "/images/generations"

    fun edit(baseUrl: String): String = baseUrl.trimEnd('/') + "/images/edits"
}
