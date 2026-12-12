package app.droidpilot

import android.content.Context
import java.net.URI

enum class ReasoningLevel(
    val label: String,
    val openAiValue: String?,
    val anthropicBudgetTokens: Int?
) {
    AUTO("Авто", null, null),
    MINIMAL("Минимальный", "minimal", 1024),
    LOW("Низкий", "low", 2048),
    MEDIUM("Средний", "medium", 4096),
    HIGH("Высокий", "high", 6144),
    MAXIMUM("Максимальный", "xhigh", 7168);

    companion object {
        fun fromStored(value: String?): ReasoningLevel =
            values().firstOrNull { it.name == value } ?: AUTO
    }
}

data class AppSettings(
    val workspaceTreeUri: String? = null,
    val reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO
)

object WorkspacePolicy {
    fun isValidTreeUri(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
            uri.path.orEmpty().split('/').contains("tree")
    }
}

class AppSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    fun read(): AppSettings {
        val treeUri = prefs.getString("workspace_tree_uri", null)
            ?.takeIf(WorkspacePolicy::isValidTreeUri)
        return AppSettings(
            workspaceTreeUri = treeUri,
            reasoningLevel = ReasoningLevel.fromStored(prefs.getString("reasoning_level", null))
        )
    }

    fun setWorkspaceTreeUri(uri: String?) {
        require(uri == null || WorkspacePolicy.isValidTreeUri(uri)) { "Invalid Android folder URI" }
        prefs.edit().putString("workspace_tree_uri", uri).apply()
    }

    fun setReasoningLevel(level: ReasoningLevel) {
        prefs.edit().putString("reasoning_level", level.name).apply()
    }
}
