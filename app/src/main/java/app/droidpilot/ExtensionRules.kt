package app.droidpilot

import java.util.UUID

enum class PluginKind { INSTRUCTION, REMOTE_API, BUILTIN }
enum class PluginIntegration { CALENDAR, CONTACTS, GMAIL, DOCUMENTS, GITHUB, CODE_EXECUTION }
enum class PluginPermission {
    NETWORK, FILES, SCREEN_READ, DEVICE_CONTROL,
    CALENDAR_READ, CALENDAR_WRITE, CONTACTS_READ, CONTACTS_WRITE, CODE_EXECUTION
}

object BuiltInPluginCatalog {
    val all = listOf(
        PluginManifest("droidpilot.calendar", "Календарь", "1.0.0", "Просмотр и управление событиями календаря Android.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.CALENDAR_READ, PluginPermission.CALENDAR_WRITE), enabled = false, integration = PluginIntegration.CALENDAR),
        PluginManifest("droidpilot.contacts", "Контакты", "1.0.0", "Поиск, просмотр и управление контактами устройства.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.CONTACTS_READ, PluginPermission.CONTACTS_WRITE), enabled = false, integration = PluginIntegration.CONTACTS),
        PluginManifest("droidpilot.gmail", "Gmail", "1.0.0", "Подключение Google Gmail: поиск, чтение, создание и отправка писем.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.NETWORK), enabled = false, integration = PluginIntegration.GMAIL),
        PluginManifest("droidpilot.documents", "Документы", "1.0.0", "Чтение, создание и преобразование документов разных форматов.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.FILES), enabled = false, integration = PluginIntegration.DOCUMENTS),
        PluginManifest("droidpilot.github", "GitHub", "1.0.0", "Работа с репозиториями, файлами, Issues и Pull Requests через GitHub API.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.NETWORK), enabled = false, integration = PluginIntegration.GITHUB),
        PluginManifest("droidpilot.code", "Работа с кодом", "1.0.0", "Создание, редактирование и локальный запуск программ и скриптов.", "DroidPilot", PluginKind.BUILTIN, requestedPermissions = setOf(PluginPermission.CODE_EXECUTION, PluginPermission.FILES), enabled = false, integration = PluginIntegration.CODE_EXECUTION)
    )
}

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String,
    val kind: PluginKind,
    val endpoint: String? = null,
    val requestedPermissions: Set<PluginPermission> = emptySet(),
    val enabled: Boolean = true,
    val integration: PluginIntegration? = null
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
        if (plugin.kind != PluginKind.REMOTE_API && plugin.endpoint != null) add(ERROR_ENDPOINT)
        if (plugin.kind == PluginKind.BUILTIN && plugin.integration == null) add("integration_required")
        if (plugin.kind != PluginKind.BUILTIN && plugin.integration != null) add("unexpected_integration")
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
        .joinToString("\n\n") { "[${it.title}]\n${it.content}" }
}
