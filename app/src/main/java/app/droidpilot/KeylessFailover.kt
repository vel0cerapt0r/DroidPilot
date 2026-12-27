package app.droidpilot

data class ProviderCandidate(val provider: ProviderConfig, val modelId: String)

/**
 * Pure rules for choosing a model when the current provider or model fails.
 * A keyless provider can fall over to the other keyless providers;
 * any provider can fall over to its other configured models.
 */
object KeylessFailover {
    const val FAILURE_COOLDOWN_MS = 3 * 60 * 1000L
    const val MAX_CANDIDATES = 6

    fun isInCooldown(failedAt: Long?, now: Long): Boolean =
        failedAt != null && failedAt > 0L && now - failedAt < FAILURE_COOLDOWN_MS

    /**
     * Model order for one provider: selected model, then the last working model,
     * then the remaining models. Models with a recent failure or a disabled status go last.
     */
    fun orderedModels(
        provider: ProviderConfig,
        selectedModelId: String?,
        preferredModelId: String?,
        failedModelIds: Set<String>
    ): List<String> {
        val ordered = ProviderModelPolicy.normalizeModelIds(
            listOfNotNull(selectedModelId?.trim(), preferredModelId?.trim(), provider.modelId) + provider.modelIds
        )
        val (healthy, failed) = ordered.partition { it !in failedModelIds }
        return healthy + failed
    }

    /**
     * Selected provider first; keyless providers can use the other enabled keyless providers.
     * Providers that do not answer go after the working ones.
     */
    fun providers(
        selected: ProviderConfig?,
        allProviders: List<ProviderConfig>,
        downProviderIds: Set<String> = emptySet(),
        circuitOpenProviderIds: Set<String> = emptySet()
    ): List<ProviderConfig> {
        if (selected == null) return emptyList()
        if (!selected.keyless) return listOf(selected)
        val combinedDown = downProviderIds + circuitOpenProviderIds
        val enabledKeyless = allProviders
            .filter { it.enabled && it.keyless }
            .sortedWith(
                compareBy<ProviderConfig> { it.id in combinedDown }
                    .thenBy { it.inputPricePerMillion + it.outputPricePerMillion }
                    .thenBy { KeylessProviderCatalog.order(it.id) }
            )
        if (selected.id in combinedDown) return enabledKeyless
        return listOf(selected) + enabledKeyless.filterNot { it.id == selected.id }
    }

    fun candidates(
        selected: ProviderConfig?,
        selectedModelId: String,
        allProviders: List<ProviderConfig>,
        preferredModelIds: Map<String, String>,
        failedModelIds: Map<String, Set<String>>,
        downProviderIds: Set<String> = emptySet(),
        circuitOpenProviderIds: Set<String> = emptySet()
    ): List<ProviderCandidate> {
        val result = mutableListOf<ProviderCandidate>()
        for (provider in providers(selected, allProviders, downProviderIds, circuitOpenProviderIds)) {
            val models = orderedModels(
                provider,
                if (provider.id == selected?.id) selectedModelId else null,
                preferredModelIds[provider.id],
                failedModelIds[provider.id].orEmpty()
            )
            for (model in models) {
                if (result.size >= MAX_CANDIDATES) return result
                result += ProviderCandidate(provider, model)
            }
        }
        return result
    }
}
