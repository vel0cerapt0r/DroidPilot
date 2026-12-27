package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderModelPolicyTest {
    @Test
    fun normalizesFetchedAndManuallyEnteredModelIdsWithoutDuplicates() {
        assertEquals(
            listOf("gpt-image-1", "gpt-4.1", "custom/model"),
            ProviderModelPolicy.normalizeModelIds(listOf(" gpt-image-1 ", "", "gpt-4.1", "gpt-image-1", "custom/model"))
        )
    }

    @Test
    fun keepsSelectedModelWhenItExistsAndFallsBackWhenItDoesNot() {
        val models = listOf("model-a", "model-b")
        assertEquals("model-b", ProviderModelPolicy.resolveSelection(models, "model-b"))
        assertEquals("model-a", ProviderModelPolicy.resolveSelection(models, "removed-model"))
        assertNull(ProviderModelPolicy.resolveSelection(emptyList(), "removed-model"))
    }

    @Test
    fun mergesDiscoveredModelsWithExistingManualModels() {
        assertEquals(
            listOf("manual-model", "provider-model", "another-model"),
            ProviderModelPolicy.mergeModelIds(
                existing = listOf("manual-model", "provider-model"),
                discovered = listOf("provider-model", "another-model")
            )
        )
    }

    @Test
    fun togglesModelSelectionWithoutDuplicates() {
        assertEquals(
            listOf("model-a", "model-c"),
            ProviderModelPolicy.toggleSelection(listOf("model-a", "model-b"), "model-b")
                .let { ProviderModelPolicy.toggleSelection(it, "model-c") }
        )
    }

    @Test
    fun selectAllAddsOnlyVisibleModelsAndKeepsExistingSelection() {
        assertEquals(
            listOf("manual-model", "model-a", "model-b"),
            ProviderModelPolicy.selectVisible(
                selected = listOf("manual-model", "model-a"),
                visible = listOf("model-a", "model-b")
            )
        )
    }

    @Test
    fun parsesOpenAiCompatibleModelList() {
        assertEquals(
            listOf("model-a", "model-b"),
            ProviderModelDiscovery.parseModelIds("""{"data":[{"id":"model-a"},{"id":"model-b"},{"object":"model"}]}""")
        )
    }

    @Test
    fun providerConfigKeepsSeveralModelsAndUsesLegacyModelAsDefault() {
        val config = ProviderConfig(
            name = "Test",
            baseUrl = "https://api.example.com/v1",
            modelId = "model-default",
            modelIds = listOf("model-default", "model-image", "model-fast")
        )
        assertEquals("model-default", config.modelId)
        assertEquals(listOf("model-default", "model-image", "model-fast"), config.modelIds)
    }

    @Test
    fun putsImageModelsBeforeOtherModels() {
        val (imageModels, otherModels) = ProviderModelPolicy.partitionImageModels(
            listOf("gpt-4.1", "gpt-image-1", "claude-3", "dall-e-3", "flux-pro", "imagen-3", "text-embedding-3")
        )
        assertEquals(listOf("gpt-image-1", "dall-e-3", "flux-pro", "imagen-3"), imageModels)
        assertEquals(listOf("gpt-4.1", "claude-3", "text-embedding-3"), otherModels)
    }

    @Test
    fun imageEndpointsAreDerivedFromProviderBaseUrl() {
        assertEquals(
            "https://api.example.com/v1/images/generations",
            ImageApiEndpoints.generation("https://api.example.com/v1")
        )
        assertEquals(
            "https://api.example.com/v1/images/edits",
            ImageApiEndpoints.edit("https://api.example.com/v1/")
        )
    }

    @Test
    fun imageGenerationIsNotOfferedForAnthropicMessagesApi() {
        assertEquals(false, ImageApiEndpoints.supportsImageApi(ProviderApiFormat.ANTHROPIC))
        assertEquals(true, ImageApiEndpoints.supportsImageApi(ProviderApiFormat.OPENAI))
    }
}
