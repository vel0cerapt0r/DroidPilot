package app.droidpilot

data class KeylessProviderSpec(
    val id: String,
    val name: String,
    val baseUrl: String,
    val models: List<String>
)

/**
 * Built-in OpenAI-compatible providers that work without an API key and without registration.
 * The order is the fallback order: the first working provider/model answers the chat.
 */
object KeylessProviderCatalog {
    const val ID_PREFIX = "keyless-"

    val specs: List<KeylessProviderSpec> = listOf(
        KeylessProviderSpec(
            id = "keyless-pollinations",
            name = "Pollinations (без ключа)",
            baseUrl = "https://text.pollinations.ai/openai",
            models = listOf("openai-fast")
        ),
        KeylessProviderSpec(
            id = "keyless-kilo",
            name = "Kilo Gateway (без ключа)",
            baseUrl = "https://ai-gateway.kilo.ai/api/v1",
            models = listOf("kilo-auto/free", "kilo-auto/small")
        ),
        KeylessProviderSpec(
            id = "keyless-freeai",
            name = "Free.ai (без ключа)",
            baseUrl = "https://api.free.ai/v1",
            models = listOf("auto", "auto-fast", "auto-coding", "auto-reasoning")
        ),
        KeylessProviderSpec(
            id = "keyless-flm",
            name = "FLM (без ключа)",
            baseUrl = "https://flm.stonech.at/v1",
            models = listOf("auto")
        ),
        KeylessProviderSpec(
            id = "keyless-apisfreellm",
            name = "APIsFreeLLM (без ключа)",
            baseUrl = "https://api.apisfreellm.com/v1",
            models = listOf("free-ai")
        ),
        KeylessProviderSpec(
            id = "keyless-vireonix",
            name = "Vireonix (без ключа)",
            baseUrl = "https://vireonix.ai/v1",
            models = listOf("auto")
        ),
        KeylessProviderSpec(
            id = "keyless-blockrun",
            name = "BlockRun (без ключа)",
            baseUrl = "https://blockrun.ai/api/v1",
            models = listOf(
                "nvidia/nemotron-3.5-lightning",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
                "nvidia/nemotron-3-super-120b"
            )
        )
    )

    private val ids: Set<String> = specs.map { it.id }.toSet()

    fun isKeyless(providerId: String): Boolean = providerId.startsWith(ID_PREFIX) || providerId in ids

    fun spec(providerId: String): KeylessProviderSpec? = specs.firstOrNull { it.id == providerId }

    fun idForBaseUrl(baseUrl: String): String? =
        specs.firstOrNull { it.baseUrl.equals(baseUrl.trim().trimEnd('/'), ignoreCase = true) }?.id

    fun order(providerId: String): Int = specs.indexOfFirst { it.id == providerId }.let { if (it < 0) Int.MAX_VALUE else it }

    fun configs(): List<ProviderConfig> = specs.map { spec ->
        ProviderConfig(
            id = spec.id,
            name = spec.name,
            baseUrl = spec.baseUrl,
            modelId = spec.models.first(),
            modelIds = spec.models,
            apiFormat = ProviderApiFormat.OPENAI,
            enabled = true
        )
    }
}

val ProviderConfig.keyless: Boolean
    get() = KeylessProviderCatalog.isKeyless(id)
