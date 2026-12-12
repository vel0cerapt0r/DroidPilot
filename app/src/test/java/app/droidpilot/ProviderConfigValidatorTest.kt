package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderConfigValidatorTest {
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
