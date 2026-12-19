package app.droidpilot

import com.google.gson.Gson
import com.google.gson.JsonParser

/**
 * A reusable primary-agent configuration. Tool permissions remain enforced by
 * AgentToolPolicy and PermissionPolicy at execution time; a profile prompt is
 * never treated as a security boundary.
 */
data class AgentProfile(
    val id: String,
    val name: String,
    val description: String,
    val mode: AgentMode,
    val systemPrompt: String = "",
    val modelId: String? = null,
    val enabled: Boolean = true,
    val permissionRules: List<PermissionRule> = emptyList()
)

object AgentProfileCatalog {
    private const val MAX_NAME_LENGTH = 60
    private const val MAX_DESCRIPTION_LENGTH = 240
    private const val MAX_PROMPT_LENGTH = 20_000
    private const val MAX_MODEL_ID_LENGTH = 200
    private val reservedIds = setOf("build", "plan")

    fun builtIns(): List<AgentProfile> = listOf(
        AgentProfile(
            id = "build",
            name = "Build",
            description = "Выполняет задачи с помощью разрешённых инструментов.",
            mode = AgentMode.BUILD,
            systemPrompt = "Выполняй задачу и проверяй результат инструментов."
        ),
        AgentProfile(
            id = "plan",
            name = "Plan",
            description = "Исследует задачу и составляет план без побочных действий.",
            mode = AgentMode.PLAN,
            systemPrompt = "Изучи задачу и составь пошаговый план. Не изменяй файлы и устройство."
        )
    )

    fun validateCustom(profile: AgentProfile): List<String> = buildList {
        if (!profile.id.matches(Regex("[a-z0-9][a-z0-9._-]{0,63}"))) add("invalid_id")
        if (profile.id in reservedIds) add("reserved_id")
        if (profile.name.isBlank()) add("name_required")
        if (profile.name.length > MAX_NAME_LENGTH) add("name_too_long")
        if (profile.description.length > MAX_DESCRIPTION_LENGTH) add("description_too_long")
        if (profile.systemPrompt.length > MAX_PROMPT_LENGTH) add("prompt_too_long")
        addAll(AgentProfilePermissionPolicy.validate(profile.permissionRules))
        if (profile.modelId != null && (profile.modelId.isBlank() || profile.modelId.length > MAX_MODEL_ID_LENGTH)) {
            add("invalid_model_id")
        }
    }

    fun merge(customProfiles: List<AgentProfile>): List<AgentProfile> {
        val builtIns = builtIns()
        val accepted = linkedMapOf<String, AgentProfile>()
        customProfiles.forEach { profile ->
            if (validateCustom(profile).isEmpty() && profile.enabled && profile.id !in accepted) {
                accepted[profile.id] = profile
            }
        }
        return builtIns + accepted.values
    }
}

object AgentProfileCodec {
    private const val MAX_ENCODED_CHARS = 1_000_000
    private const val MAX_PROFILES = 100
    private val gson = Gson()

    fun encode(profiles: List<AgentProfile>): String {
        require(profiles.size <= MAX_PROFILES) { "Too many agent profiles" }
        require(profiles.all { AgentProfileCatalog.validateCustom(it).isEmpty() }) {
            "Invalid custom agent profile"
        }
        return gson.toJson(profiles)
    }

    fun decode(encoded: String): List<AgentProfile> {
        require(encoded.length <= MAX_ENCODED_CHARS) { "Agent profile data is too large" }
        val root = JsonParser.parseString(encoded)
        require(root.isJsonArray) { "Agent profiles must be an array" }
        val profiles = runCatching {
            root.asJsonArray.map { element ->
                val profileJson = element.asJsonObject
                // Gson does not apply Kotlin constructor defaults to absent fields.
                if (!profileJson.has("permissionRules") || profileJson.get("permissionRules").isJsonNull) {
                    profileJson.add("permissionRules", com.google.gson.JsonArray())
                }
                gson.fromJson(profileJson, AgentProfile::class.java)
            }
        }.getOrElse { throw IllegalArgumentException("Invalid agent profile data", it) }
        require(profiles.size <= MAX_PROFILES) { "Too many agent profiles" }
        require(profiles.all { it != null && AgentProfileCatalog.validateCustom(it).isEmpty() }) {
            "Invalid custom agent profile"
        }
        return profiles
    }
}
