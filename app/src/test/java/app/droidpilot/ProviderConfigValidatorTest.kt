package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderConfigValidatorTest {
    @Test
    fun acceptsValidCloudflareAccountId() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(
                name = "Cloudflare",
                baseUrl = "https://api.cloudflare.com/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/v1",
                modelId = "@cf/meta/llama-3.2-11b-vision-instruct",
                cloudflareAccountId = "0123456789abcdef0123456789abcdef"
            )
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun rejectsMalformedCloudflareAccountId() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(
                name = "Cloudflare",
                baseUrl = "https://api.cloudflare.com/client/v4/accounts/not-an-id/ai/v1",
                modelId = "model",
                cloudflareAccountId = "not-an-id"
            )
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_INVALID_CLOUDFLARE_ACCOUNT_ID))
    }

    @Test
    fun buildsCloudflareWorkersAiEndpointFromAccountId() {
        assertEquals(
            "https://api.cloudflare.com/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/v1",
            CloudflareWorkersAi.endpoint("0123456789abcdef0123456789abcdef")
        )
    }

    @Test
    fun rejectsInvalidCloudflareAccountIdWhenBuildingEndpoint() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudflareWorkersAi.endpoint("bad-id")
        }
    }

    @Test
    fun rejectsBlankProviderName() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = " ", baseUrl = "https://api.example.com/v1", modelId = "model")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_NAME_REQUIRED))
    }

    @Test
    fun rejectsInvalidEndpoint() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Example", baseUrl = "not a url", modelId = "model")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_INVALID_URL))
    }

    @Test
    fun rejectsUnsupportedUrlScheme() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Example", baseUrl = "ftp://api.example.com", modelId = "model")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_INVALID_URL))
    }

    @Test
    fun rejectsBlankModelId() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Example", baseUrl = "https://api.example.com/v1", modelId = " ")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_MODEL_REQUIRED))
    }

    @Test
    fun acceptsHttpsProviderEndpoint() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Cloud API", baseUrl = "https://api.example.com/v1/", modelId = "chat-model")
        )
        assertTrue(errors.isEmpty())
    }

    @Test
    fun rejectsCredentialsEmbeddedInEndpoint() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Example", baseUrl = "https://user:secret@api.example.com/v1", modelId = "model")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_INVALID_URL))
    }

    @Test
    fun rejectsPublicHttpEndpoint() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Example", baseUrl = "http://api.example.com/v1", modelId = "model")
        )
        assertTrue(errors.contains(ProviderConfigValidator.ERROR_INVALID_URL))
    }

    @Test
    fun acceptsHttpLocalEndpointForDevelopment() {
        val errors = ProviderConfigValidator.validate(
            ProviderConfig(name = "Local test", baseUrl = "http://127.0.0.1:8080/v1", modelId = "test-model")
        )
        assertFalse(errors.contains(ProviderConfigValidator.ERROR_INVALID_URL))
    }
}
