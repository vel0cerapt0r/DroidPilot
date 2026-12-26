package app.droidpilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores access tokens for built-in integrations (GitHub, Gmail).
 * Tokens are encrypted with an AES/GCM key held by Android Keystore.
 */
class IntegrationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("droidpilot_integrations", Context.MODE_PRIVATE)

    fun readToken(pluginId: String): String? {
        val encrypted = prefs.getString(KEY_PREFIX + pluginId, null) ?: return null
        return runCatching { decrypt(encrypted) }.getOrNull()
    }

    fun saveToken(pluginId: String, token: String?) {
        val clean = token?.trim().orEmpty()
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_PREFIX + pluginId).apply()
        } else {
            prefs.edit().putString(KEY_PREFIX + pluginId, encrypt(clean)).apply()
        }
    }

    /** Exports saved tokens for the given plugin IDs (used by the encrypted full backup). */
    fun exportTokens(pluginIds: List<String>): JSONObject = JSONObject().apply {
        pluginIds.distinct().forEach { id ->
            readToken(id)?.takeIf { it.isNotBlank() }?.let { put(id, it) }
        }
    }

    /** Replaces all stored integration tokens with the given ones. */
    fun importTokens(tokens: JSONObject) {
        val editor = prefs.edit().clear()
        tokens.keys().forEach { id ->
            val value = tokens.optString(id).trim()
            if (value.isNotEmpty()) editor.putString(KEY_PREFIX + id, encrypt(value))
        }
        check(editor.commit()) { "Не удалось сохранить токены интеграций" }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > GCM_IV_BYTES) { "Invalid encrypted token" }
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
        const val KEY_PREFIX = "token_"
        const val KEY_ALIAS = "droidpilot_integration_tokens_v1"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
