package app.droidpilot

import java.net.URI
import java.net.URISyntaxException
import java.util.UUID

data class ProviderConfig(
    val name: String,
    val baseUrl: String,
    val modelId: String,
    val id: String = UUID.randomUUID().toString(),
    val enabled: Boolean = true,
    val apiFormat: String = ProviderApiFormat.OPENAI,
    val transcriptionModelId: String? = null,
    val cloudflareAccountId: String? = null,
    val modelIds: List<String> = listOf(modelId),
    val imageModelId: String? = null,
    /** Price in US dollars per 1 million input tokens. 0 means unknown. */
    val inputPricePerMillion: Double = 0.0,
    /** Price in US dollars per 1 million output tokens. 0 means unknown. */
    val outputPricePerMillion: Double = 0.0
) {
    fun withFormValues(
        name: String,
        baseUrl: String,
        modelId: String,
        apiFormat: String,
        transcriptionModelId: String?,
        cloudflareAccountId: String? = this.cloudflareAccountId,
        modelIds: List<String> = this.modelIds,
        imageModelId: String? = this.imageModelId,
        inputPricePerMillion: Double = this.inputPricePerMillion,
        outputPricePerMillion: Double = this.outputPricePerMillion
    ): ProviderConfig = copy(
        name = name,
        baseUrl = baseUrl,
        modelId = modelId,
        apiFormat = apiFormat,
        transcriptionModelId = transcriptionModelId,
        cloudflareAccountId = cloudflareAccountId,
        modelIds = ProviderModelPolicy.normalizeModelIds(modelIds + modelId),
        imageModelId = imageModelId,
        inputPricePerMillion = inputPricePerMillion.coerceAtLeast(0.0),
        outputPricePerMillion = outputPricePerMillion.coerceAtLeast(0.0)
    )
}

object CloudflareWorkersAi {
    fun isValidAccountId(value: String): Boolean = value.trim().matches(Regex("[a-fA-F0-9]{32}"))

    fun endpoint(accountId: String): String {
        require(isValidAccountId(accountId)) { "Cloudflare Account ID must contain 32 hexadecimal characters" }
        return "https://api.cloudflare.com/client/v4/accounts/${accountId.trim().lowercase()}/ai/v1"
    }
}

object ProviderApiFormat {
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"

    fun label(value: String): String = when (value) {
        ANTHROPIC -> "Anthropic Messages"
        else -> "OpenAI-compatible"
    }
}

object ProviderConfigValidator {
    const val ERROR_NAME_REQUIRED = "name_required"
    const val ERROR_INVALID_URL = "invalid_url"
    const val ERROR_MODEL_REQUIRED = "model_required"
    const val ERROR_INVALID_CLOUDFLARE_ACCOUNT_ID = "invalid_cloudflare_account_id"

    fun validate(config: ProviderConfig): List<String> {
        val errors = mutableListOf<String>()
        if (config.name.isBlank()) errors += ERROR_NAME_REQUIRED
        if (config.modelId.isBlank()) errors += ERROR_MODEL_REQUIRED
        if (!isAllowedBaseUrl(config.baseUrl)) errors += ERROR_INVALID_URL
        if (!config.cloudflareAccountId.isNullOrBlank() && !CloudflareWorkersAi.isValidAccountId(config.cloudflareAccountId)) {
            errors += ERROR_INVALID_CLOUDFLARE_ACCOUNT_ID
        }
        return errors
    }

    private fun isAllowedBaseUrl(value: String): Boolean {
        if (value.isBlank()) return false
        return try {
            val uri = URI(value.trim())
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if (host.isNullOrBlank() || uri.userInfo != null || uri.query != null || uri.fragment != null) {
                return false
            }
            when (scheme) {
                "https" -> true
                "http" -> host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1"
                else -> false
            }
        } catch (_: URISyntaxException) {
            false
        }
    }
}
