package app.droidpilot

import android.content.Context

class AgentProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "droidpilot_agent_profiles",
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun list(): List<AgentProfile> = runCatching {
        AgentProfileCodec.decode(prefs.getString(KEY_ITEMS, "[]").orEmpty())
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(profile: AgentProfile) {
        require(AgentProfileCatalog.validateCustom(profile).isEmpty()) {
            "Invalid agent profile: ${AgentProfileCatalog.validateCustom(profile).joinToString()}"
        }
        val current = list().filterNot { it.id == profile.id }
        require(current.size < MAX_PROFILES) { "Too many custom agent profiles" }
        persist(current + profile)
    }

    @Synchronized
    fun remove(id: String) {
        require(id !in setOf("build", "plan")) { "Built-in profiles cannot be removed" }
        persist(list().filterNot { it.id == id })
    }

    private fun persist(profiles: List<AgentProfile>) {
        check(prefs.edit().putString(KEY_ITEMS, AgentProfileCodec.encode(profiles)).commit()) {
            "Unable to save agent profiles"
        }
    }

    private companion object {
        const val KEY_ITEMS = "profiles"
        const val MAX_PROFILES = 100
    }
}
