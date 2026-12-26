package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderBackupCodecTest {
    private val entries = listOf(
        ProviderBackupEntry(
            config = ProviderConfig(
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                modelId = "deepseek/deepseek-chat",
                id = "provider-1",
                apiFormat = ProviderApiFormat.OPENAI,
                transcriptionModelId = "whisper-1",
                cloudflareAccountId = "0123456789abcdef0123456789abcdef",
                modelIds = listOf("deepseek/deepseek-chat", "openai/gpt-image-1"),
                imageModelId = "gpt-image-1",
                inputPricePerMillion = 0.15,
                outputPricePerMillion = 0.6
            ),
            apiKey = "secret-token"
        )
    )

    @Test
    fun encryptedBackupRoundTripsProviderSettingsAndApiKeys() {
        val encoded = ProviderBackupCodec.encode(entries, "provider-1", "strong-passphrase")
        val decoded = ProviderBackupCodec.decode(encoded, "strong-passphrase")
        assertEquals(entries, decoded.providers)
        assertEquals("provider-1", decoded.defaultProviderId)
        assertFalse(encoded.contains("secret-token"))
    }

    @Test
    fun wrongPasswordIsRejected() {
        val encoded = ProviderBackupCodec.encode(entries, "provider-1", "strong-passphrase")
        assertThrows(IllegalArgumentException::class.java) {
            ProviderBackupCodec.decode(encoded, "incorrect-password")
        }
    }

    @Test
    fun unsupportedBackupVersionIsRejected() {
        val encoded = ProviderBackupCodec.encode(entries, null, "strong-passphrase")
            .replace("\"version\":1", "\"version\":999")
        assertThrows(IllegalArgumentException::class.java) {
            ProviderBackupCodec.decode(encoded, "strong-passphrase")
        }
    }

    @Test
    fun duplicateProviderIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ProviderBackupCodec.encode(entries + entries, "provider-1", "strong-passphrase")
        }
    }
}
