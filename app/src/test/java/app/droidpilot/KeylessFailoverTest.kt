package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeylessFailoverTest {
    private fun provider(id: String, baseUrl: String, models: List<String>) = ProviderConfig(
        id = id,
        name = id,
        baseUrl = baseUrl,
        modelId = models.first(),
        modelIds = models
    )

    @Test
    fun putsSelectedPreferredAndFailedModelsInOrder() {
        val p = provider("keyless-kilo", "https://ai-gateway.kilo.ai/api/v1", listOf("kilo-auto/free", "kilo-auto/small"))
        assertEquals(
            listOf("kilo-auto/free", "kilo-auto/small"),
            KeylessFailover.orderedModels(p, "kilo-auto/free", "kilo-auto/small", emptySet())
        )
        assertEquals(
            listOf("kilo-auto/small", "kilo-auto/free"),
            KeylessFailover.orderedModels(p, "kilo-auto/free", "kilo-auto/small", setOf("kilo-auto/free"))
        )
    }

    @Test
    fun keylessProviderFallsOverToOtherKeylessProviders() {
        val pollinations = provider("keyless-pollinations", "https://text.pollinations.ai/openai", listOf("openai-fast"))
        val flm = provider("keyless-flm", "https://flm.stonech.at/v1", listOf("auto"))
        val custom = provider("custom", "https://api.example.com/v1", listOf("model-a"))
        val candidates = KeylessFailover.candidates(
            selected = pollinations,
            selectedModelId = "openai-fast",
            allProviders = listOf(custom, flm, pollinations),
            preferredModelIds = emptyMap(),
            failedModelIds = emptyMap()
        )
        assertEquals(listOf("keyless-pollinations", "keyless-flm"), candidates.map { it.provider.id })
        assertEquals(listOf("openai-fast", "auto"), candidates.map { it.modelId })
    }

    @Test
    fun keyedProviderFallsOverOnlyToItsOwnModels() {
        val custom = provider("custom", "https://api.example.com/v1", listOf("model-a", "model-b"))
        val flm = provider("keyless-flm", "https://flm.stonech.at/v1", listOf("auto"))
        val candidates = KeylessFailover.candidates(
            selected = custom,
            selectedModelId = "model-a",
            allProviders = listOf(custom, flm),
            preferredModelIds = emptyMap(),
            failedModelIds = emptyMap()
        )
        assertEquals(listOf("model-a", "model-b"), candidates.map { it.modelId })
        assertTrue(candidates.all { it.provider.id == "custom" })
    }

    @Test
    fun candidatesAreCapped() {
        val models = (1..20).map { "m$it" }
        val p = provider("keyless-freeai", "https://api.free.ai/v1", models)
        val candidates = KeylessFailover.candidates(p, "m1", listOf(p), emptyMap(), emptyMap())
        assertEquals(KeylessFailover.MAX_CANDIDATES, candidates.size)
    }

    @Test
    fun disabledModelsGoLastAmongCandidates() {
        val kilo = provider("keyless-kilo", "https://ai-gateway.kilo.ai/api/v1", listOf("kilo-auto/free", "kilo-auto/small"))
        val candidates = KeylessFailover.candidates(
            selected = kilo,
            selectedModelId = "kilo-auto/free",
            allProviders = listOf(kilo),
            preferredModelIds = emptyMap(),
            failedModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free"))
        )
        assertEquals(listOf("kilo-auto/small", "kilo-auto/free"), candidates.map { it.modelId })
    }

    @Test
    fun downProviderGoesAfterWorkingProviders() {
        val pollinations = provider("keyless-pollinations", "https://text.pollinations.ai/openai", listOf("openai-fast"))
        val flm = provider("keyless-flm", "https://flm.stonech.at/v1", listOf("auto"))
        val candidates = KeylessFailover.candidates(
            selected = pollinations,
            selectedModelId = "openai-fast",
            allProviders = listOf(pollinations, flm),
            preferredModelIds = emptyMap(),
            failedModelIds = emptyMap(),
            downProviderIds = setOf("keyless-pollinations")
        )
        assertEquals(listOf("keyless-flm", "keyless-pollinations"), candidates.map { it.provider.id })
        val healthy = KeylessFailover.providers(
            selected = pollinations,
            allProviders = listOf(pollinations, flm),
            downProviderIds = setOf("keyless-pollinations")
        )
        assertEquals(listOf("keyless-flm", "keyless-pollinations"), healthy.map { it.id })
    }

    @Test
    fun cooldownExpires() {
        val now = 1_000_000L
        assertTrue(KeylessFailover.isInCooldown(now - 1000L, now))
        assertFalse(KeylessFailover.isInCooldown(now - KeylessFailover.FAILURE_COOLDOWN_MS, now))
        assertFalse(KeylessFailover.isInCooldown(null, now))
    }

    @Test
    fun catalogContainsOnlyUniqueKeylessProviders() {
        val specs = KeylessProviderCatalog.specs
        assertEquals(specs.size, specs.map { it.id }.toSet().size)
        assertTrue(specs.all { it.id.startsWith(KeylessProviderCatalog.ID_PREFIX) && it.models.isNotEmpty() })
        assertTrue(specs.all { ProviderConfigValidator.validate(KeylessProviderCatalog.configs().first { c -> c.id == it.id }).isEmpty() })
        assertTrue(ProviderConfig(name = "x", baseUrl = "https://x.test/v1", modelId = "m", id = "keyless-pollinations").keyless)
        assertFalse(ProviderConfig(name = "x", baseUrl = "https://x.test/v1", modelId = "m", id = "custom").keyless)
    }
}
