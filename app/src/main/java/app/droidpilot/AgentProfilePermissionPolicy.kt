package app.droidpilot

/**
 * Per-profile permission overrides. Profile DENY/ALLOW rules are evaluated
 * before global saved approvals; unmatched actions retain the normal ASK flow.
 */
object AgentProfilePermissionPolicy {
    private const val MAX_RULES = 100
    private const val MAX_FIELD_LENGTH = 256
    private const val MAX_ENCODED_LENGTH = 32_000

    fun validate(rules: List<PermissionRule>): List<String> = buildList {
        if (rules.size > MAX_RULES) add("too_many_rules")
        rules.forEach { rule ->
            if (rule.action.isBlank() || rule.resource.isBlank() ||
                rule.action.length > MAX_FIELD_LENGTH || rule.resource.length > MAX_FIELD_LENGTH ||
                rule.action.contains('|') || rule.resource.contains('|') ||
                rule.action.any { Character.isISOControl(it) } || rule.resource.any { Character.isISOControl(it) }
            ) add("rule_too_long")
        }
    }

    fun evaluate(
        action: String,
        resource: String,
        profileRules: List<PermissionRule>,
        savedApprovals: List<PermissionRule> = emptyList()
    ): PermissionEffect {
        val profileDecision = PermissionPolicy.matchingEffect(action, resource, profileRules)
        val globalDecision = PermissionPolicy.matchingEffect(action, resource, savedApprovals)
        // A deny is final regardless of whether it came from the profile or global settings.
        if (profileDecision == PermissionEffect.DENY || globalDecision == PermissionEffect.DENY) {
            return PermissionEffect.DENY
        }
        // An explicit profile rule, including ASK, overrides saved global approvals.
        if (profileDecision != null) return profileDecision
        return globalDecision ?: PermissionEffect.ASK
    }

    /** One rule per line: action|resource-pattern|ALLOW, ASK, or DENY. */
    fun encode(rules: List<PermissionRule>): String {
        require(validate(rules).isEmpty()) { "Invalid agent permission rules" }
        return rules.joinToString("\n") { "${it.action}|${it.resource}|${it.effect.name}" }
    }

    fun decode(encoded: String): List<PermissionRule> {
        require(encoded.length <= MAX_ENCODED_LENGTH) { "Permission rules are too large" }
        if (encoded.isBlank()) return emptyList()
        val rules = encoded.lineSequence().filter { it.isNotBlank() }.map { line ->
            val fields = line.split('|')
            require(fields.size == 3) { "Each rule must contain action|resource|effect" }
            val effect = runCatching { PermissionEffect.valueOf(fields[2].trim().uppercase()) }
                .getOrElse { throw IllegalArgumentException("Unknown permission effect: ${fields[2]}") }
            PermissionRule(fields[0].trim(), fields[1].trim(), effect)
        }.toList()
        require(validate(rules).isEmpty()) { "Invalid agent permission rules" }
        return rules
    }
}
