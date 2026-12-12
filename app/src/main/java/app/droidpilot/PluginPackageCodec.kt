package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonParser

data class PluginPackage(
    val schemaVersion: Int,
    val manifest: PluginManifest,
    val instruction: String? = null
)

object PluginPackageCodec {
    const val SCHEMA_VERSION = 1
    const val MAX_PACKAGE_CHARS = 262_144
    private val gson = Gson()

    fun encode(manifest: PluginManifest, instruction: String? = null): String {
        require(manifest.kind == PluginKind.INSTRUCTION) { "Only declarative instruction plugins are supported" }
        require(PluginManifestValidator.validate(manifest).isEmpty()) { "Invalid plugin manifest" }
        require(!instruction.isNullOrBlank()) { "Instruction plugin requires instruction text" }
        require((instruction?.length ?: 0) <= MAX_PACKAGE_CHARS) { "Instruction is too large" }
        val encoded = gson.toJson(PluginPackage(SCHEMA_VERSION, manifest, instruction))
        require(encoded.length <= MAX_PACKAGE_CHARS) { "Plugin package is too large" }
        return encoded
    }

    fun decode(source: String): PluginPackage {
        require(source.length <= MAX_PACKAGE_CHARS) { "Plugin package is too large" }
        val root = runCatching { JsonParser.parseString(source).asJsonObject }
            .getOrElse { throw IllegalArgumentException("Invalid plugin package JSON") }
        require(root.has("schemaVersion") && root.get("schemaVersion").asInt == SCHEMA_VERSION) {
            "Unsupported plugin package version"
        }
        require(root.has("manifest") && root.get("manifest").isJsonObject) {
            "Plugin manifest is missing"
        }
        val manifestObject = root.getAsJsonObject("manifest")
        listOf("id", "name", "version", "description", "author", "kind").forEach { field ->
            require(manifestObject.has(field) && !manifestObject.get(field).isJsonNull) {
                "Plugin manifest field is missing: $field"
            }
        }
        val manifest = runCatching { gson.fromJson(manifestObject, PluginManifest::class.java) }
            .getOrElse { throw IllegalArgumentException("Invalid plugin manifest") }
        require(manifest.kind == PluginKind.INSTRUCTION) { "Only declarative instruction plugins are supported" }
        require(manifestObject.has("requestedPermissions") && manifestObject.get("requestedPermissions").isJsonArray) {
            "Plugin permissions field is missing"
        }
        require(PluginManifestValidator.validate(manifest).isEmpty()) { "Plugin manifest failed validation" }
        val instruction = root.get("instruction")?.takeUnless { it.isJsonNull }?.asString
        require(!instruction.isNullOrBlank()) { "Instruction plugin has no instruction text" }
        require((instruction?.length ?: 0) <= MAX_PACKAGE_CHARS) { "Instruction is too large" }
        return PluginPackage(SCHEMA_VERSION, manifest, instruction)
    }
}
