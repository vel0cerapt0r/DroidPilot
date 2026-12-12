package app.droidpilot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
