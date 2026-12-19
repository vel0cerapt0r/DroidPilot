package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProfilePermissionPolicyTest {
    @Test
    fun explicitProfileDenyOverridesPreviouslySavedGlobalAllow() {
        val profileRules = listOf(PermissionRule("file.write", "*", PermissionEffect.DENY))
        val saved = listOf(PermissionRule("file.write", "*", PermissionEffect.ALLOW))

        assertEquals(
            PermissionEffect.DENY,
            AgentProfilePermissionPolicy.evaluate("file.write", "notes.txt", profileRules, saved)
        )
    }

    @Test
    fun explicitProfileAllowOverridesGlobalAsk() {
        val profileRules = listOf(PermissionRule("web.search", "*", PermissionEffect.ALLOW))

        assertEquals(
            PermissionEffect.ALLOW,
            AgentProfilePermissionPolicy.evaluate("web.search", "query", profileRules)
        )
    }

    @Test
    fun explicitProfileAskOverridesSavedAllowAndGlobalDenyIsFinal() {
        assertEquals(
            PermissionEffect.ASK,
            AgentProfilePermissionPolicy.evaluate(
                "file.write", "a.txt",
                listOf(PermissionRule("file.write", "*", PermissionEffect.ASK)),
                listOf(PermissionRule("file.write", "*", PermissionEffect.ALLOW))
            )
        )
        assertEquals(
            PermissionEffect.DENY,
            AgentProfilePermissionPolicy.evaluate(
                "file.write", "a.txt",
                listOf(PermissionRule("file.write", "*", PermissionEffect.ALLOW)),
                listOf(PermissionRule("file.write", "*", PermissionEffect.DENY))
            )
        )
    }

    @Test
    fun unmatchedProfileRuleFallsBackToSavedApprovalThenAsk() {
        val profileRules = listOf(PermissionRule("file.read", "*", PermissionEffect.DENY))
        val saved = listOf(PermissionRule("web.search", "*", PermissionEffect.ALLOW))

        assertEquals(
            PermissionEffect.ALLOW,
            AgentProfilePermissionPolicy.evaluate("web.search", "query", profileRules, saved)
        )
        assertEquals(
            PermissionEffect.ASK,
            AgentProfilePermissionPolicy.evaluate("python.execute", "python/workspace", profileRules)
        )
    }

    @Test
    fun profileRuleCodecRoundTripsAndRejectsMalformedRules() {
        val rules = listOf(
            PermissionRule("file.read", "workspace/**", PermissionEffect.ALLOW),
            PermissionRule("file.write", "**", PermissionEffect.DENY)
        )
        val encoded = AgentProfilePermissionPolicy.encode(rules)

        assertEquals(rules, AgentProfilePermissionPolicy.decode(encoded))
        assertTrue(runCatching { AgentProfilePermissionPolicy.decode("file.write|*|MAYBE") }.isFailure)
        assertTrue(runCatching { AgentProfilePermissionPolicy.decode("bad-format") }.isFailure)
        assertFalse(AgentProfilePermissionPolicy.validate(rules).isNotEmpty())
    }

    @Test
    fun tooManyOrOversizedRulesAreRejected() {
        val tooMany = List(101) { PermissionRule("tool.$it", "*", PermissionEffect.ASK) }
        val tooLong = listOf(PermissionRule("x".repeat(300), "*", PermissionEffect.ASK))

        assertTrue(AgentProfilePermissionPolicy.validate(tooMany).contains("too_many_rules"))
        assertTrue(AgentProfilePermissionPolicy.validate(tooLong).contains("rule_too_long"))
    }
}
