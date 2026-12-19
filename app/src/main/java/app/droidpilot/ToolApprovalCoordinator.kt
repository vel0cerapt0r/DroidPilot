package app.droidpilot

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class ToolApprovalRequest(
    val id: String,
    val toolName: String,
    val resource: String,
    val argumentsPreview: String
)

enum class ToolApprovalChoice {
    ALLOW_ONCE,
    ALWAYS_ALLOW,
    DENY_ONCE,
    ALWAYS_DENY
}

interface PermissionRuleStore {
    fun read(): List<PermissionRule>
    fun save(rule: PermissionRule)
    fun remove(rule: PermissionRule)
}

/** Persistent allow/deny decisions are scoped to an exact tool and resource pattern. */
class PermissionApprovalStore(context: Context) : PermissionRuleStore {
    private val prefs = context.getSharedPreferences("tool_permissions", Context.MODE_PRIVATE)
    private val gson = Gson()

    @Synchronized
    override fun read(): List<PermissionRule> {
        val raw = prefs.getString("rules", null) ?: return emptyList()
        val type = object : TypeToken<List<StoredRule>>() {}.type
        return runCatching { gson.fromJson<List<StoredRule>>(raw, type).orEmpty() }
            .getOrDefault(emptyList())
            .mapNotNull { stored ->
                runCatching {
                    PermissionRule(stored.action, stored.resource, PermissionEffect.valueOf(stored.effect))
                }.getOrNull()
            }
    }

    @Synchronized
    override fun save(rule: PermissionRule) {
        val updated = read().filterNot { it.action == rule.action && it.resource == rule.resource } + rule
        write(updated)
    }

    @Synchronized
    override fun remove(rule: PermissionRule) {
        write(read().filterNot { it.action == rule.action && it.resource == rule.resource })
    }

    private fun write(rules: List<PermissionRule>) {
        prefs.edit().putString("rules", gson.toJson(rules.map {
            StoredRule(it.action, it.resource, it.effect.name)
        })).apply()
    }

    private data class StoredRule(val action: String, val resource: String, val effect: String)
}

/**
 * Synchronous bridge between the IO-bound model/tool loop and the Compose approval dialog.
 * The tool handler is not entered until this gate returns null.
 */
class ToolApprovalCoordinator(
    private val store: PermissionRuleStore,
    private val onApprovalRequested: (ToolApprovalRequest) -> Unit
) {
    private data class Pending(val request: ToolApprovalRequest, val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var choice: ToolApprovalChoice? = null
    }

    private val lock = Any()
    private val pending = mutableMapOf<String, Pending>()

    fun authorize(
        toolName: String,
        arguments: JsonObject,
        profileRules: List<PermissionRule> = emptyList()
    ): String? {
        val resource = resourceFor(toolName, arguments)
        val saved = store.read()
        when (AgentProfilePermissionPolicy.evaluate(toolName, resource, profileRules, saved)) {
            PermissionEffect.ALLOW -> return null
            PermissionEffect.DENY -> return "Действие заблокировано сохранённым правилом разрешений."
            PermissionEffect.ASK -> Unit
        }

        val request = ToolApprovalRequest(
            id = UUID.randomUUID().toString(),
            toolName = toolName,
            resource = resource,
            argumentsPreview = arguments.toString().take(2400)
        )
        val waiting = Pending(request)
        synchronized(lock) { pending[request.id] = waiting }
        onApprovalRequested(request)
        val completed = try {
            waiting.latch.await(2, TimeUnit.MINUTES)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } finally {
            synchronized(lock) { pending.remove(request.id) }
        }
        if (!completed) return "Подтверждение не получено вовремя; инструмент не запускался."

        return when (waiting.choice) {
            ToolApprovalChoice.ALLOW_ONCE -> null
            ToolApprovalChoice.ALWAYS_ALLOW -> {
                store.save(PermissionRule(toolName, resource, PermissionEffect.ALLOW))
                null
            }
            ToolApprovalChoice.ALWAYS_DENY -> {
                store.save(PermissionRule(toolName, resource, PermissionEffect.DENY))
                "Пользователь запретил это действие и сохранил правило."
            }
            ToolApprovalChoice.DENY_ONCE, null -> "Пользователь отклонил действие."
        }
    }

    /** Rejects all pending prompts so a stopped agent cannot remain blocked on approval. */
    fun cancelPending() {
        synchronized(lock) {
            pending.values.forEach {
                it.choice = ToolApprovalChoice.DENY_ONCE
                it.latch.countDown()
            }
        }
    }

    fun resolve(requestId: String, choice: ToolApprovalChoice): Boolean = synchronized(lock) {
        val waiting = pending[requestId] ?: return@synchronized false
        if (waiting.latch.count == 0L) return@synchronized false
        waiting.choice = choice
        waiting.latch.countDown()
        true
    }

    private fun resourceFor(toolName: String, arguments: JsonObject): String {
        val resourceKey = listOf("path", "fileName", "uri", "packageName", "package", "appId")
            .firstOrNull { arguments.has(it) && !arguments.get(it).isJsonNull }
        return resourceKey?.let { arguments.get(it).asString.take(240) }
            ?: when (toolName) {
                "python.execute" -> "python/workspace"
                "phone.tap", "phone.swipe", "phone.press_back", "phone.type_text" -> "active-device"
                else -> "*"
            }
    }
}
