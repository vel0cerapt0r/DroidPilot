package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderConfigEditingTest {
    @Test
    fun updatingFormValuesPreservesProviderIdentityAndEnabledState() {
        val existing = ProviderConfig(
            name = "Current",
            baseUrl = "https://api.example.com/v1",
            modelId = "chat-model",
            id = "provider-123",
            enabled = false,
            apiFormat = ProviderApiFormat.ANTHROPIC,
            transcriptionModelId = "old-transcriber",
            cloudflareAccountId = "0123456789abcdef0123456789abcdef",
            imageModelId = "old-image"
        )

        val updated = existing.withFormValues(
            name = "Updated",
            baseUrl = "https://router.example.com/v1",
            modelId = "new-model",
            apiFormat = ProviderApiFormat.OPENAI,
            transcriptionModelId = "whisper-1",
            imageModelId = "gpt-image-1"
        )

        assertEquals("provider-123", updated.id)
        assertEquals(false, updated.enabled)
        assertEquals("Updated", updated.name)
        assertEquals("https://router.example.com/v1", updated.baseUrl)
        assertEquals("new-model", updated.modelId)
        assertEquals(ProviderApiFormat.OPENAI, updated.apiFormat)
        assertEquals("whisper-1", updated.transcriptionModelId)
        assertEquals("0123456789abcdef0123456789abcdef", updated.cloudflareAccountId)
        assertEquals("gpt-image-1", updated.imageModelId)
    }

    @Test
    fun imageModelFallsBackToActiveModelThenProviderModel() {
        assertEquals("gpt-image-1", ProviderModelPolicy.resolveImageModel("gpt-image-1", "chat-model", "fallback"))
        assertEquals("chat-model", ProviderModelPolicy.resolveImageModel(null, "chat-model", "fallback"))
        assertEquals("fallback", ProviderModelPolicy.resolveImageModel("  ", "  ", "fallback"))
    }
}
