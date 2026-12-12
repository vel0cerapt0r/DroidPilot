package app.droidpilot

import java.util.UUID

enum class PluginKind { INSTRUCTION, REMOTE_API }
enum class PluginPermission { NETWORK, FILES, SCREEN_READ, DEVICE_CONTROL }

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String,
    val kind: PluginKind,
    val endpoint: String? = null,
    val requestedPermissions: Set<PluginPermission> = emptySet(),
    val enabled: Boolean = true
)

object PluginManifestValidator {
    const val ERROR_ID = "invalid_id"
    const val ERROR_NAME = "name_required"
    const val ERROR_VERSION = "version_required"
    const val ERROR_ENDPOINT = "https_endpoint_required"
    const val ERROR_PERMISSION = "invalid_permission"

    fun validate(plugin: PluginManifest): List<String> = buildList {
        if (!plugin.id.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{2,127}"))) add(ERROR_ID)
        if (plugin.name.isBlank()) add(ERROR_NAME)
        if (plugin.version.isBlank()) add(ERROR_VERSION)
        if (plugin.requestedPermissions.any { it !in PluginPermission.entries }) add(ERROR_PERMISSION)
        if (plugin.kind == PluginKind.REMOTE_API && !isHttps(plugin.endpoint)) add(ERROR_ENDPOINT)
        if (plugin.kind == PluginKind.INSTRUCTION && plugin.endpoint != null) add(ERROR_ENDPOINT)
    }

    private fun isHttps(value: String?): Boolean = runCatching {
        val uri = java.net.URI(value ?: return false)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.query == null && uri.fragment == null
    }.getOrDefault(false)
}

enum class InstructionScope { GLOBAL, PROJECT, PLUGIN }

data class UserInstruction(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val scope: InstructionScope = InstructionScope.GLOBAL,
    val scopeId: String? = null,
    val priority: Int = 100,
    val enabled: Boolean = true
)

object InstructionComposer {
    fun compose(
        instructions: List<UserInstruction>,
        projectId: String? = null,
        activePluginIds: Set<String> = emptySet()
    ): String = instructions
        .filter { it.enabled }
        .filter {
            when (it.scope) {
                InstructionScope.GLOBAL -> true
                InstructionScope.PROJECT -> projectId != null && it.scopeId == projectId
                InstructionScope.PLUGIN -> it.scopeId != null && it.scopeId in activePluginIds
            }
        }
        .sortedWith(compareBy<UserInstruction> { it.priority }.thenBy { it.title.lowercase() })
        .joinToString("\\n\\n") { "[${it.title}]\\n${it.content}" }
}
