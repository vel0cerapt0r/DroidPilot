package app.droidpilot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PluginStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("droidpilot_plugins", Context.MODE_PRIVATE)

    fun list(): List<PluginManifest> = runCatching {
        val array = JSONArray(prefs.getString("installed", "[]"))
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            PluginManifest(
                id = item.getString("id"),
                name = item.getString("name"),
                version = item.getString("version"),
                description = item.optString("description"),
                author = item.optString("author"),
                kind = PluginKind.valueOf(item.getString("kind")),
                endpoint = item.optString("endpoint").takeIf { it.isNotBlank() },
                requestedPermissions = item.optJSONArray("permissions").toStringSet().mapNotNull { value ->
                    runCatching { PluginPermission.valueOf(value) }.getOrNull()
                }.toSet(),
                enabled = item.optBoolean("enabled", true),
                integration = item.optString("integration").takeIf { it.isNotBlank() }?.let { runCatching { PluginIntegration.valueOf(it) }.getOrNull() }
            )
        }
    }.getOrDefault(emptyList())

    fun install(manifest: PluginManifest) {
        require(PluginManifestValidator.validate(manifest).isEmpty()) { "Invalid plugin manifest" }
        save(list().filterNot { it.id == manifest.id } + manifest)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        save(list().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun remove(id: String) = save(list().filterNot { it.id == id })

    /** Raw JSON list of installed plugins for the full app backup. */
    fun exportRaw(): String = prefs.getString("installed", "[]") ?: "[]"

    fun importRaw(raw: String) {
        val array = JSONArray(raw)
        check(prefs.edit().putString("installed", array.toString()).commit()) { "Не удалось сохранить плагины" }
    }

    private fun save(plugins: List<PluginManifest>) {
        val array = JSONArray()
        plugins.forEach { plugin ->
            array.put(JSONObject().apply {
                put("id", plugin.id)
                put("name", plugin.name)
                put("version", plugin.version)
                put("description", plugin.description)
                put("author", plugin.author)
                put("kind", plugin.kind.name)
                put("endpoint", plugin.endpoint)
                put("permissions", JSONArray(plugin.requestedPermissions.map { it.name }))
                put("enabled", plugin.enabled)
                put("integration", plugin.integration?.name)
            })
        }
        check(prefs.edit().putString("installed", array.toString()).commit())
    }

    private fun JSONArray?.toStringSet(): Set<String> =
        if (this == null) emptySet() else (0 until length()).map { optString(it) }.toSet()
}
