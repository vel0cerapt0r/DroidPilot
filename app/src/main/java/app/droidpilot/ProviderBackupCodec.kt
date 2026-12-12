package app.droidpilot

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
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
    private const val MAX_PROVIDERS = 100

    fun encode(
        providers: List<ProviderBackupEntry>,
        defaultProviderId: String?,
        password: String
    ): String {
        require(password.length >= 8) { "Backup password must contain at least 8 characters" }
        validateEntries(providers, defaultProviderId)
        val payload = JSONObject().apply {
            put("providers", JSONArray().apply {
                providers.forEach { entry ->
                    val config = entry.config
                    put(JSONObject().apply {
                        put("id", config.id)
                        put("name", config.name)
                        put("baseUrl", config.baseUrl)
                        put("modelId", config.modelId)
                        put("enabled", config.enabled)
                        put("apiFormat", config.apiFormat)
                        put("transcriptionModelId", config.transcriptionModelId)
                        put("apiKey", entry.apiKey)
                    })
                }
            })
            put("defaultProviderId", defaultProviderId)
        }.toString().toByteArray(Charsets.UTF_8)

        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(payload)
        return JSONObject().apply {
            put("format", "DroidPilotProviderBackup")
            put("version", VERSION)
            put("kdf", KDF)
            put("iterations", KDF_ITERATIONS)
            put("salt", Base64.getEncoder().withoutPadding().encodeToString(salt))
            put("iv", Base64.getEncoder().withoutPadding().encodeToString(iv))
            put("ciphertext", Base64.getEncoder().withoutPadding().encodeToString(encrypted))
        }.toString().also {
            require(it.length <= MAX_BACKUP_CHARS) { "Backup is too large" }
        }
    }

    fun decode(encoded: String, password: String): ProviderBackup {
        require(password.length >= 8) { "Backup password must contain at least 8 characters" }
        require(encoded.length <= MAX_BACKUP_CHARS) { "Backup is too large" }
        val envelope = JSONObject(encoded)
        require(envelope.optString("format") == "DroidPilotProviderBackup") { "Unsupported backup format" }
        require(envelope.optInt("version", -1) == VERSION) { "Unsupported backup version" }
        require(envelope.optString("kdf") == KDF) { "Unsupported backup encryption" }
        val iterations = envelope.optInt("iterations", -1)
        require(iterations == KDF_ITERATIONS) { "Unsupported backup key derivation settings" }
        val salt = Base64.getDecoder().decode(envelope.getString("salt"))
        val iv = Base64.getDecoder().decode(envelope.getString("iv"))
        val ciphertext = Base64.getDecoder().decode(envelope.getString("ciphertext"))
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && ciphertext.size >= 16) {
            "Invalid backup data"
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        val payload = runCatching { cipher.doFinal(ciphertext) }
            .getOrElse { throw IllegalArgumentException("Wrong password or damaged backup", it) }
        val root = JSONObject(String(payload, Charsets.UTF_8))
        val array = root.getJSONArray("providers")
        require(array.length() <= MAX_PROVIDERS) { "Too many providers in backup" }
        val entries = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val apiFormat = item.optString("apiFormat", ProviderApiFormat.OPENAI)
            require(apiFormat == ProviderApiFormat.OPENAI || apiFormat == ProviderApiFormat.ANTHROPIC) {
                "Unsupported provider API format"
            }
            val config = ProviderConfig(
                id = item.getString("id"),
                name = item.getString("name"),
                baseUrl = item.getString("baseUrl"),
                modelId = item.getString("modelId"),
                enabled = item.optBoolean("enabled", true),
                apiFormat = apiFormat,
                transcriptionModelId = item.optString("transcriptionModelId").takeIf { it.isNotBlank() }
            )
            ProviderBackupEntry(config, item.optString("apiKey").takeIf { it.isNotBlank() })
        }
        val defaultId = root.optString("defaultProviderId").takeIf { it.isNotBlank() && it != "null" }
        validateEntries(entries, defaultId)
        return ProviderBackup(entries, defaultId)
    }

    private fun validateEntries(entries: List<ProviderBackupEntry>, defaultProviderId: String?) {
        require(entries.size <= MAX_PROVIDERS) { "Too many providers" }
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
}
