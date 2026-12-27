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

enum class AppTheme(val label: String) {
    DARK("Тёмная"),
    LIGHT("Светлая"),
    SYSTEM("Как в системе");

    companion object {
        fun fromStored(value: String?): AppTheme =
            values().firstOrNull { it.name == value } ?: DARK
    }
}

data class AppSettings(
    val workspaceTreeUri: String? = null,
    val reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    val dailyTokenLimit: Int = 0,
    val dailyCostLimitUsd: Double = 0.0,
    val theme: AppTheme = AppTheme.DARK,
    val activeProjectId: String? = null,
    val keylessCheckIntervalHours: Int = 24,
    val keylessProbeTimeoutSeconds: Int = 20
)

object WorkspacePolicy {
    fun isValidTreeUri(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
            uri.path.orEmpty().split('/').contains("tree")
    }
}

class AppSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    fun read(): AppSettings {
        val treeUri = prefs.getString("workspace_tree_uri", null)
            ?.takeIf(WorkspacePolicy::isValidTreeUri)
        return AppSettings(
            workspaceTreeUri = treeUri,
            reasoningLevel = ReasoningLevel.fromStored(prefs.getString("reasoning_level", null)),
            dailyTokenLimit = prefs.getInt("daily_token_limit", 0).coerceAtLeast(0),
            dailyCostLimitUsd = prefs.getFloat("daily_cost_limit_usd", 0f).toDouble().takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            theme = AppTheme.fromStored(prefs.getString("theme", null)),
            activeProjectId = prefs.getString("active_project_id", null)?.takeIf { it.isNotBlank() },
            keylessCheckIntervalHours = prefs.getInt("keyless_check_interval_hours", 24).coerceIn(1, 168),
            keylessProbeTimeoutSeconds = prefs.getInt("keyless_probe_timeout_seconds", 20).coerceIn(5, 120)
        )
    }

    fun setWorkspaceTreeUri(uri: String?) {
        require(uri == null || WorkspacePolicy.isValidTreeUri(uri)) { "Invalid Android folder URI" }
        prefs.edit().putString("workspace_tree_uri", uri).apply()
    }

    fun setReasoningLevel(level: ReasoningLevel) {
        prefs.edit().putString("reasoning_level", level.name).apply()
    }

    fun setDailyTokenLimit(limit: Int) {
        prefs.edit().putInt("daily_token_limit", limit.coerceAtLeast(0)).apply()
    }

    fun setDailyCostLimitUsd(limit: Double) {
        prefs.edit().putFloat("daily_cost_limit_usd", limit.coerceAtLeast(0.0).toFloat()).apply()
    }

    fun setTheme(theme: AppTheme) {
        prefs.edit().putString("theme", theme.name).apply()
    }

    fun setActiveProjectId(projectId: String?) {
        prefs.edit().putString("active_project_id", projectId?.takeIf { it.isNotBlank() }).apply()
    }

    fun setKeylessCheckIntervalHours(hours: Int) {
        prefs.edit().putInt("keyless_check_interval_hours", hours.coerceIn(1, 168)).apply()
    }

    fun setKeylessProbeTimeoutSeconds(seconds: Int) {
        prefs.edit().putInt("keyless_probe_timeout_seconds", seconds.coerceIn(5, 120)).apply()
    }
}
