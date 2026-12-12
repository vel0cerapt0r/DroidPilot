package app.droidpilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores non-secret provider metadata in private app preferences and API keys
 * encrypted with an AES/GCM key held by Android Keystore.
 */
class ProviderStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun listProviders(): List<ProviderConfig> {
        val raw = preferences.getString(PROVIDERS, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                ProviderConfig(
                    id = item.getString("id"),
                    name = item.getString("name"),
                    baseUrl = item.getString("baseUrl"),
                    modelId = item.getString("modelId"),
                    enabled = item.optBoolean("enabled", true),
                    apiFormat = item.optString("apiFormat", ProviderApiFormat.OPENAI),
                    transcriptionModelId = item.optString("transcriptionModelId").takeIf { it.isNotBlank() },
                    cloudflareAccountId = item.optString("cloudflareAccountId").takeIf { it.isNotBlank() }
                )
            }
        }.getOrDefault(emptyList())
    }

    /** A null or blank key preserves an existing key; use deleteProvider to remove it. */
    fun saveProvider(config: ProviderConfig, apiKey: String? = null) {
        val providers = listProviders().filterNot { it.id == config.id } + config
        val array = JSONArray()
        providers.forEach { provider ->
            array.put(JSONObject().apply {
                put("id", provider.id)
                put("name", provider.name)
                put("baseUrl", provider.baseUrl)
                put("modelId", provider.modelId)
                put("enabled", provider.enabled)
                put("apiFormat", provider.apiFormat)
                put("transcriptionModelId", provider.transcriptionModelId)
                put("cloudflareAccountId", provider.cloudflareAccountId)
                put("cloudflareAccountId", provider.cloudflareAccountId)
            })
        }
        val encryptedKey = apiKey?.takeIf { it.isNotBlank() }?.let(::encrypt)
        val editor = preferences.edit().putString(PROVIDERS, array.toString())
        if (encryptedKey != null) editor.putString(KEY_PREFIX + config.id, encryptedKey)
        check(editor.commit()) {
            "Unable to save provider settings and encrypted API key"
        }
    }

    fun readApiKey(providerId: String): String? {
        val encrypted = preferences.getString(KEY_PREFIX + providerId, null) ?: return null
        return decrypt(encrypted)
    }

    fun exportBackup(password: String): String {
        val entries = listProviders().map { provider ->
            ProviderBackupEntry(provider, readApiKey(provider.id))
        }
        return ProviderBackupCodec.encode(entries, defaultProviderId(), password)
    }

    /** Validates and encrypts the complete import before replacing the current store. */
    fun importBackup(encoded: String, password: String) {
        val backup = ProviderBackupCodec.decode(encoded, password)
        val encryptedKeys = backup.providers.mapNotNull { entry ->
            entry.apiKey?.let { (KEY_PREFIX + entry.config.id) to encrypt(it) }
        }
        val providersJson = JSONArray().apply {
            backup.providers.forEach { entry ->
                val provider = entry.config
                put(JSONObject().apply {
                    put("id", provider.id)
                    put("name", provider.name)
                    put("baseUrl", provider.baseUrl)
                    put("modelId", provider.modelId)
                    put("enabled", provider.enabled)
                    put("apiFormat", provider.apiFormat)
                    put("transcriptionModelId", provider.transcriptionModelId)
                put("cloudflareAccountId", provider.cloudflareAccountId)
                })
            }
        }
        val editor = preferences.edit().clear()
            .putString(PROVIDERS, providersJson.toString())
        backup.defaultProviderId?.let { editor.putString(DEFAULT_PROVIDER, it) }
        encryptedKeys.forEach { (key, value) -> editor.putString(key, value) }
        check(editor.commit()) { "Unable to import provider backup" }
    }

    fun defaultProviderId(): String? = preferences.getString(DEFAULT_PROVIDER, null)

    fun setDefaultProvider(providerId: String?) {
        preferences.edit().putString(DEFAULT_PROVIDER, providerId).apply()
    }

    fun defaultProvider(): ProviderConfig? {
        val providers = listProviders().filter { it.enabled }
        val preferredId = defaultProviderId()
        return providers.firstOrNull { it.id == preferredId } ?: providers.firstOrNull()
    }

    fun deleteProvider(providerId: String) {
        val providers = listProviders().filterNot { it.id == providerId }
        val array = JSONArray()
        providers.forEach { provider ->
            array.put(JSONObject().apply {
                put("id", provider.id)
                put("name", provider.name)
                put("baseUrl", provider.baseUrl)
                put("modelId", provider.modelId)
                put("enabled", provider.enabled)
                put("apiFormat", provider.apiFormat)
                put("transcriptionModelId", provider.transcriptionModelId)
                put("cloudflareAccountId", provider.cloudflareAccountId)
            })
        }
        preferences.edit()
            .putString(PROVIDERS, array.toString())
            .remove(KEY_PREFIX + providerId)
            .apply()
        if (defaultProviderId() == providerId) setDefaultProvider(null)
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > GCM_IV_BYTES) { "Invalid encrypted API key" }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES = "droidpilot_provider_store"
        const val PROVIDERS = "providers"
        const val DEFAULT_PROVIDER = "default_provider"
        const val KEY_PREFIX = "api_key_"
        const val KEY_ALIAS = "droidpilot_provider_api_keys_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
