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

    private val IMAGE_MODEL_KEYWORDS = listOf(
        "image", "dall-e", "dalle", "flux", "imagen", "stable-diffusion", "sdxl",
        "ideogram", "recraft", "seedream", "midjourney", "kolors"
    )

    fun isImageModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        return IMAGE_MODEL_KEYWORDS.any { it in id }
    }

    /** Splits model IDs into image generation models first and all other models second. */
    fun partitionImageModels(values: List<String>): Pair<List<String>, List<String>> {
        val (imageModels, otherModels) = normalizeModelIds(values).partition(::isImageModel)
        return imageModels to otherModels
    }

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
