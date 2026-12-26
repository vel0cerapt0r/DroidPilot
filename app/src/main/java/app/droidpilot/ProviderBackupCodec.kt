package app.droidpilot

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class ProviderBackupEntry(val config: ProviderConfig, val apiKey: String?)

data class ProviderBackup(val providers: List<ProviderBackupEntry>, val defaultProviderId: String?)

object ProviderBackupCodec {
    private const val VERSION = 1
    private const val KDF_ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val MAX_BACKUP_CHARS = 2_500_000

    fun encode(
        providers: List<ProviderBackupEntry>,
        defaultProviderId: String?,
        password: String
    ): String {
        require(password.length >= 8) { "Backup password must contain at least 8 characters" }
        validateEntries(providers, defaultProviderId)
        val payload = JsonObject().apply {
            add("providers", JsonArray().apply {
                providers.forEach { entry ->
                    val config = entry.config
                    add(JsonObject().apply {
                        addProperty("id", config.id)
                        addProperty("name", config.name)
                        addProperty("baseUrl", config.baseUrl)
                        addProperty("modelId", config.modelId)
                        add("modelIds", JsonArray().apply { ProviderModelPolicy.normalizeModelIds(config.modelIds + config.modelId).forEach { add(JsonPrimitive(it)) } })
                        addProperty("enabled", config.enabled)
                        addProperty("apiFormat", config.apiFormat)
                        addNullableProperty("transcriptionModelId", config.transcriptionModelId)
                        addNullableProperty("cloudflareAccountId", config.cloudflareAccountId)
                        addNullableProperty("imageModelId", config.imageModelId)
                        addProperty("inputPricePerMillion", config.inputPricePerMillion.coerceAtLeast(0.0))
                        addProperty("outputPricePerMillion", config.outputPricePerMillion.coerceAtLeast(0.0))
                        addNullableProperty("apiKey", entry.apiKey)
                    })
                }
            })
            addNullableProperty("defaultProviderId", defaultProviderId)
        }.toString().toByteArray(Charsets.UTF_8)

        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(payload)
        return JsonObject().apply {
            addProperty("format", "DroidPilotProviderBackup")
            addProperty("version", VERSION)
            addProperty("kdf", KDF)
            addProperty("iterations", KDF_ITERATIONS)
            addProperty("salt", Base64.getEncoder().withoutPadding().encodeToString(salt))
            addProperty("iv", Base64.getEncoder().withoutPadding().encodeToString(iv))
            addProperty("ciphertext", Base64.getEncoder().withoutPadding().encodeToString(encrypted))
        }.toString().also {
            require(it.length <= MAX_BACKUP_CHARS) { "Backup is too large" }
        }
    }

    fun decode(encoded: String, password: String): ProviderBackup {
        require(password.length >= 8) { "Backup password must contain at least 8 characters" }
        require(encoded.length <= MAX_BACKUP_CHARS) { "Backup is too large" }
        val envelope = JsonParser.parseString(encoded).asJsonObject
        require(envelope.string("format") == "DroidPilotProviderBackup") { "Unsupported backup format" }
        require(envelope.int("version", -1) == VERSION) { "Unsupported backup version" }
        require(envelope.string("kdf") == KDF) { "Unsupported backup encryption" }
        val iterations = envelope.int("iterations", -1)
        require(iterations == KDF_ITERATIONS) { "Unsupported backup key derivation settings" }
        val salt = Base64.getDecoder().decode(envelope.requiredString("salt"))
        val iv = Base64.getDecoder().decode(envelope.requiredString("iv"))
        val ciphertext = Base64.getDecoder().decode(envelope.requiredString("ciphertext"))
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && ciphertext.size >= 16) {
            "Invalid backup data"
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        val payload = runCatching { cipher.doFinal(ciphertext) }
            .getOrElse { throw IllegalArgumentException("Wrong password or damaged backup", it) }
        val root = JsonParser.parseString(String(payload, Charsets.UTF_8)).asJsonObject
        val array = root.getAsJsonArray("providers")
        val entries = array.map { element ->
            val item = element.asJsonObject
            val apiFormat = item.string("apiFormat", ProviderApiFormat.OPENAI)
            require(apiFormat == ProviderApiFormat.OPENAI || apiFormat == ProviderApiFormat.ANTHROPIC) {
                "Unsupported provider API format"
            }
            val config = ProviderConfig(
                id = item.requiredString("id"),
                name = item.requiredString("name"),
                baseUrl = item.requiredString("baseUrl"),
                modelId = item.requiredString("modelId"),
                enabled = item.boolean("enabled", true),
                apiFormat = apiFormat,
                transcriptionModelId = item.nullableString("transcriptionModelId")
                    ?.takeIf { it.isNotBlank() },
                cloudflareAccountId = item.nullableString("cloudflareAccountId")?.takeIf { it.isNotBlank() },
                imageModelId = item.nullableString("imageModelId")?.takeIf { it.isNotBlank() },
                inputPricePerMillion = item.double("inputPricePerMillion", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                outputPricePerMillion = item.double("outputPricePerMillion", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                modelIds = if (item.has("modelIds") && item.get("modelIds").isJsonArray) {
                    ProviderModelPolicy.normalizeModelIds(item.getAsJsonArray("modelIds").mapNotNull { element ->
                        element.takeUnless { it.isJsonNull }?.asString
                    } + item.requiredString("modelId"))
                } else listOf(item.requiredString("modelId"))
            )
            ProviderBackupEntry(config, item.nullableString("apiKey")?.takeIf { it.isNotBlank() })
        }
        val defaultId = root.nullableString("defaultProviderId")
            ?.takeIf { it.isNotBlank() }
        validateEntries(entries, defaultId)
        return ProviderBackup(entries, defaultId)
    }

    private fun validateEntries(entries: List<ProviderBackupEntry>, defaultProviderId: String?) {
        val ids = entries.map { it.config.id }
        require(ids.all { it.isNotBlank() } && ids.toSet().size == ids.size) {
            "Provider IDs must be unique and non-empty"
        }
        entries.forEach { entry ->
            require(ProviderConfigValidator.validate(entry.config).isEmpty()) { "Invalid provider configuration" }
            require(entry.config.apiFormat == ProviderApiFormat.OPENAI || entry.config.apiFormat == ProviderApiFormat.ANTHROPIC) {
                "Unsupported provider API format"
            }
            require(entry.apiKey == null || entry.apiKey.length <= 16_384) { "API key is too long" }
        }
        require(defaultProviderId == null || defaultProviderId in ids) { "Default provider does not exist" }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, KDF_ITERATIONS, KEY_BITS)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun JsonObject.addNullableProperty(name: String, value: String?) {
        add(name, value?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE)
    }

    private fun JsonObject.string(name: String, default: String = ""): String =
        if (has(name) && !get(name).isJsonNull) get(name).asString else default

    private fun JsonObject.requiredString(name: String): String {
        require(has(name) && !get(name).isJsonNull) { "Missing backup field: $name" }
        return get(name).asString
    }

    private fun JsonObject.nullableString(name: String): String? =
        if (has(name) && !get(name).isJsonNull) get(name).asString else null

    private fun JsonObject.int(name: String, default: Int): Int =
        if (has(name) && !get(name).isJsonNull) get(name).asInt else default

    private fun JsonObject.double(name: String, default: Double): Double =
        if (has(name) && !get(name).isJsonNull) runCatching { get(name).asDouble }.getOrDefault(default) else default

    private fun JsonObject.boolean(name: String, default: Boolean): Boolean =
        if (has(name) && !get(name).isJsonNull) get(name).asBoolean else default
}
