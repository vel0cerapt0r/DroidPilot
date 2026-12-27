package app.droidpilot

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts the non-provider part of the app data (instructions, plugins, tokens, settings,
 * phone-control permissions, chat history and usage history) with a password.
 */
object FullBackupCodec {
    private const val FORMAT = "DroidPilotAppBackup"
    private const val VERSION = 1
    private const val KDF_ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val MAX_BACKUP_CHARS = 16_000_000

    fun encode(extra: JsonObject, providerBackup: String, password: String): String {
        require(password.length >= 8) { "Пароль резервной копии должен содержать не менее 8 символов" }
        val payload = extra.toString().toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(payload)
        val encoder = Base64.getEncoder().withoutPadding()
        return JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            addProperty("providers", providerBackup)
            addProperty("salt", encoder.encodeToString(salt))
            addProperty("iv", encoder.encodeToString(iv))
            addProperty("ciphertext", encoder.encodeToString(encrypted))
        }.toString().also {
            require(it.length <= MAX_BACKUP_CHARS) { "Резервная копия слишком большая" }
        }
    }

    fun decode(encoded: String, password: String): Pair<JsonObject, String> {
        require(password.length >= 8) { "Пароль резервной копии должен содержать не менее 8 символов" }
        require(encoded.length <= MAX_BACKUP_CHARS) { "Файл резервной копии слишком большой" }
        val envelope = runCatching { JsonParser.parseString(encoded).asJsonObject }
            .getOrElse { throw IllegalArgumentException("Файл не является резервной копией DroidPilot", it) }
        require(envelope.get("format")?.takeIf { it.isJsonPrimitive }?.asString == FORMAT) { "Неподдерживаемый формат резервной копии" }
        require(envelope.get("version")?.takeIf { it.isJsonPrimitive }?.asInt == VERSION) { "Неподдерживаемая версия резервной копии" }
        val providers = envelope.get("providers")?.takeIf { it.isJsonPrimitive }?.asString
            ?: error("В резервной копии нет данных провайдеров")
        val salt = runCatching { Base64.getDecoder().decode(envelope.get("salt").asString) }
            .getOrElse { throw IllegalArgumentException("Повреждённая резервная копия", it) }
        val iv = Base64.getDecoder().decode(envelope.get("iv").asString)
        val ciphertext = Base64.getDecoder().decode(envelope.get("ciphertext").asString)
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && ciphertext.size >= 16) { "Повреждённая резервная копия" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        val payload = runCatching { cipher.doFinal(ciphertext) }
            .getOrElse { throw IllegalArgumentException("Неверный пароль или повреждённая резервная копия", it) }
        val extra = runCatching { JsonParser.parseString(String(payload, Charsets.UTF_8)).asJsonObject }
            .getOrElse { throw IllegalArgumentException("Повреждённые данные резервной копии", it) }
        return extra to providers
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, KDF_ITERATIONS, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

object FullBackupManager {
    /** Creates one encrypted JSON document with providers, keys and all remaining app data. */
    fun export(context: Context, password: String): String {
        val appSettings = AppSettingsStore(context).read()
        val phone = PhoneControlSettingsStore(context).read()
        val plugins = PluginStore(context).list()
        val tokenIds = (plugins.map { it.id } + listOf(
            IntegrationTools.CALENDAR_PLUGIN,
            IntegrationTools.CONTACTS_PLUGIN,
            IntegrationTools.GMAIL_PLUGIN,
            IntegrationTools.DOCUMENTS_PLUGIN,
            IntegrationTools.GITHUB_PLUGIN
        )).distinct()
        val extra = JsonObject().apply {
            addProperty("instructions", InstructionStore(context).exportRaw())
            addProperty("plugins", PluginStore(context).exportRaw())
            addProperty("tokens", IntegrationStore(context).exportTokens(tokenIds).toString())
            add("appSettings", JsonObject().apply {
                addProperty("reasoningLevel", appSettings.reasoningLevel.name)
                addProperty("dailyTokenLimit", appSettings.dailyTokenLimit)
                addProperty("dailyCostLimitUsd", appSettings.dailyCostLimitUsd)
                addProperty("theme", appSettings.theme.name)
                addProperty("activeProjectId", appSettings.activeProjectId)
            })
            add("phoneControl", JsonObject().apply {
                addProperty("mcpEnabled", phone.mcpEnabled)
                addProperty("allowScreenRead", phone.allowScreenRead)
                addProperty("allowGestures", phone.allowGestures)
                addProperty("allowTextInput", phone.allowTextInput)
                addProperty("allowGlobalActions", phone.allowGlobalActions)
                addProperty("allowOpenApp", phone.allowOpenApp)
                addProperty("requireConfirmation", phone.requireConfirmation)
            })
            add("conversations", JsonArray().apply {
                ChatHistoryStore(context).list().forEach { add(ChatHistoryCodec.encode(it)) }
            })
            addProperty("usage", UsageStore(context).exportRaw())
            add("keylessHealth", KeylessHealthStore(context).exportJson())
        }
        val providerBackup = ProviderStore(context).exportBackup(password)
        return FullBackupCodec.encode(extra, providerBackup, password)
    }

    /** Restores providers, then the remaining app data. Returns a short summary for the UI. */
    fun import(context: Context, encoded: String, password: String): String {
        val (extra, providerBackup) = FullBackupCodec.decode(encoded, password)
        // Validate the extra data keys before changing anything on the device.
        val instructions = extra.get("instructions")?.asString
        val plugins = extra.get("plugins")?.asString
        val tokens = extra.get("tokens")?.takeIf { it.isJsonPrimitive }?.asString
        val conversations = extra.get("conversations")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString }
        val appSettings = extra.get("appSettings")?.takeIf { it.isJsonObject }?.asJsonObject
        val phoneControl = extra.get("phoneControl")?.takeIf { it.isJsonObject }?.asJsonObject
        val usage = extra.get("usage")?.asString
        val keylessHealth = extra.get("keylessHealth")?.takeIf { it.isJsonObject }?.asJsonObject
        // Decode the chats too, so a damaged backup fails before anything on the device changes.
        require((conversations?.size ?: 0) <= 1_000) { "Слишком много чатов в резервной копии" }
        conversations?.forEach { ChatHistoryCodec.decode(it) }
        ProviderStore(context).importBackup(providerBackup, password)
        instructions?.let { InstructionStore(context).importRaw(it) }
        plugins?.let { PluginStore(context).importRaw(it) }
        tokens?.let { IntegrationStore(context).importTokens(org.json.JSONObject(it)) }
        conversations?.let { ChatHistoryStore(context).importConversations(it) }
        appSettings?.let { applyAppSettings(context, it) }
        phoneControl?.let { applyPhoneControl(context, it) }
        usage?.let { UsageStore(context).importRaw(it) }
        keylessHealth?.let { KeylessHealthStore(context).importJson(it) }
        return "Восстановлено: провайдеры, инструкции, плагины, настройки, чаты (${conversations?.size ?: 0}) и история расходов."
    }

    private fun applyAppSettings(context: Context, json: JsonObject) {
        val store = AppSettingsStore(context)
        json.get("reasoningLevel")?.takeIf { it.isJsonPrimitive }?.asString?.let { value ->
            runCatching { ReasoningLevel.valueOf(value) }.getOrNull()?.let(store::setReasoningLevel)
        }
        json.get("theme")?.takeIf { it.isJsonPrimitive }?.asString?.let { value ->
            runCatching { AppTheme.valueOf(value) }.getOrNull()?.let(store::setTheme)
        }
        json.get("dailyTokenLimit")?.takeIf { it.isJsonPrimitive }?.let { store.setDailyTokenLimit(it.asInt.coerceAtLeast(0)) }
        json.get("dailyCostLimitUsd")?.takeIf { it.isJsonPrimitive }?.let { store.setDailyCostLimitUsd(it.asDouble.coerceAtLeast(0.0)) }
        val activeProject = json.get("activeProjectId")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
        store.setActiveProjectId(activeProject)
    }

    private fun applyPhoneControl(context: Context, json: JsonObject) {
        fun bool(name: String, default: Boolean): Boolean =
            json.get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: default
        val current = PhoneControlSettingsStore(context).read()
        PhoneControlSettingsStore(context).update(
            current.copy(
                mcpEnabled = bool("mcpEnabled", current.mcpEnabled),
                allowScreenRead = bool("allowScreenRead", current.allowScreenRead),
                allowGestures = bool("allowGestures", current.allowGestures),
                allowTextInput = bool("allowTextInput", current.allowTextInput),
                allowGlobalActions = bool("allowGlobalActions", current.allowGlobalActions),
                allowOpenApp = bool("allowOpenApp", current.allowOpenApp),
                requireConfirmation = bool("requireConfirmation", current.requireConfirmation)
            )
        )
    }
}
