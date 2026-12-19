package app.droidpilot

import java.util.Locale

enum class PermissionEffect {
    ALLOW,
    ASK,
    DENY
}

data class PermissionRule(
    val action: String,
    val resource: String,
    val effect: PermissionEffect
)

object PermissionPolicy {
    /**
     * Evaluates a single action/resource pair.
     *
     * Configured rules are ordered; the last matching rule wins. A configured
     * deny is final and cannot be bypassed by a saved approval. Any explicit
     * configured rule, including ASK, takes precedence over saved approvals.
     * Saved approvals apply only when no configured rule matches. The safe
     * default is ASK.
     */
    fun evaluate(
        action: String,
        resource: String,
        rules: List<PermissionRule>,
        savedApprovals: List<PermissionRule> = emptyList()
    ): PermissionEffect {
        val configured = matchingEffect(action, resource, rules)
        if (configured != null) return configured
        return matchingEffect(action, resource, savedApprovals) ?: PermissionEffect.ASK
    }

    fun matchingEffect(action: String, resource: String, rules: List<PermissionRule>): PermissionEffect? =
        rules.lastOrNull { it.matches(action, resource) }?.effect

    private fun PermissionRule.matches(actionValue: String, resourceValue: String): Boolean =
        wildcardMatches(action, actionValue) && wildcardMatches(resource, resourceValue)

    private fun wildcardMatches(patternValue: String, valueValue: String): Boolean {
        val pattern = patternValue.lowercase(Locale.ROOT)
        val value = valueValue.replace('\\', '/').lowercase(Locale.ROOT)
        var p = 0
        var v = 0
        var star = -1
        var retry = -1

        while (v < value.length) {
            when {
                p < pattern.length && (pattern[p] == '?' || pattern[p] == value[v]) -> {
                    p++
                    v++
                }
                p < pattern.length && pattern[p] == '*' -> {
                    star = p
                    retry = v
                    p++
                }
                star >= 0 -> {
                    p = star + 1
                    retry++
                    v = retry
                }
                else -> return false
            }
        }

        while (p < pattern.length && pattern[p] == '*') p++
        return p == pattern.length
    }
}
