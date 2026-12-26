package app.droidpilot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String
)

class InstructionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("droidpilot_instructions", Context.MODE_PRIVATE)

    fun list(): List<UserInstruction> = runCatching {
        val array = JSONArray(prefs.getString("items", "[]"))
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            UserInstruction(
                id = item.getString("id"),
                title = item.getString("title"),
                content = item.getString("content"),
                scope = InstructionScope.valueOf(item.optString("scope", "GLOBAL")),
                scopeId = item.optString("scopeId").takeIf { it.isNotBlank() },
                priority = item.optInt("priority", 100),
                enabled = item.optBoolean("enabled", true)
            )
        }
    }.getOrDefault(emptyList())

    fun save(instruction: UserInstruction) {
        persist(list().filterNot { it.id == instruction.id } + instruction)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(list().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun remove(id: String) = persist(list().filterNot { it.id == id })

    fun listProjects(): List<Project> = runCatching {
        val array = JSONArray(prefs.getString("projects", "[]"))
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Project(id = item.getString("id"), name = item.getString("name"))
        }
    }.getOrDefault(emptyList())

    fun addProject(name: String): Project? {
        val clean = name.replace(Regex("\\s+"), " ").trim().take(60)
        if (clean.isBlank()) return null
        val existing = listProjects().firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (existing != null) return existing
        val project = Project(name = clean)
        persistProjects(listProjects() + project)
        return project
    }

    /** Removes the project and its project-scoped instructions. */
    fun removeProject(id: String) {
        persistProjects(listProjects().filterNot { it.id == id })
        persist(list().filterNot { it.scope == InstructionScope.PROJECT && it.scopeId == id })
    }

    /** Raw JSON for the full app backup. */
    fun exportRaw(): String = JSONObject().apply {
        put("items", JSONArray(prefs.getString("items", "[]")))
        put("projects", JSONArray(prefs.getString("projects", "[]")))
    }.toString()

    fun importRaw(raw: String) {
        val root = JSONObject(raw)
        val items = root.optJSONArray("items") ?: JSONArray()
        val projects = root.optJSONArray("projects") ?: JSONArray()
        check(
            prefs.edit()
                .putString("items", items.toString())
                .putString("projects", projects.toString())
                .commit()
        ) { "Не удалось сохранить инструкции" }
    }

    private fun persistProjects(items: List<Project>) {
        val array = JSONArray()
        items.forEach { project ->
            array.put(JSONObject().apply {
                put("id", project.id)
                put("name", project.name)
            })
        }
        check(prefs.edit().putString("projects", array.toString()).commit())
    }

    private fun persist(items: List<UserInstruction>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("content", item.content)
                put("scope", item.scope.name)
                put("scopeId", item.scopeId)
                put("priority", item.priority)
                put("enabled", item.enabled)
            })
        }
        check(prefs.edit().putString("items", array.toString()).commit())
    }
}
