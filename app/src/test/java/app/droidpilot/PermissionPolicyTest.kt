package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionPolicyTest {
    @Test
    fun unmatchedActionRequiresApproval() {
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate("file.create", "notes/a.txt", emptyList()))
    }

    @Test
    fun lastMatchingRuleWins() {
        val rules = listOf(
            PermissionRule("*", "*", PermissionEffect.ASK),
            PermissionRule("file.read", "public/*", PermissionEffect.ALLOW),
            PermissionRule("file.read", "public/private/*", PermissionEffect.DENY)
        )
        assertEquals(PermissionEffect.ALLOW, PermissionPolicy.evaluate("file.read", "public/readme.txt", rules))
        assertEquals(PermissionEffect.DENY, PermissionPolicy.evaluate("file.read", "public/private/key.txt", rules))
    }

    @Test
    fun denyCannotBeOverriddenBySavedApproval() {
        val rules = listOf(PermissionRule("file.read", "*.env", PermissionEffect.DENY))
        val approvals = listOf(PermissionRule("file.read", "*.env", PermissionEffect.ALLOW))
        assertEquals(PermissionEffect.DENY, PermissionPolicy.evaluate("file.read", "secrets.env", rules, approvals))
    }

    @Test
    fun savedApprovalAppliesOnlyToMatchingActionAndResource() {
        val approvals = listOf(PermissionRule("file.read", "docs/*", PermissionEffect.ALLOW))
        assertEquals(PermissionEffect.ALLOW, PermissionPolicy.evaluate("file.read", "docs/guide.md", emptyList(), approvals))
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate("file.write", "docs/guide.md", emptyList(), approvals))
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate("file.read", "private/guide.md", emptyList(), approvals))
    }

    @Test
    fun wildcardMatchesWholeResourceCaseInsensitively() {
        assertEquals(PermissionEffect.ALLOW, PermissionPolicy.evaluate(
            "FILE.READ", "Docs/Guide.MD",
            listOf(PermissionRule("file.*", "docs/*.md", PermissionEffect.ALLOW))
        ))
        assertEquals(PermissionEffect.ASK, PermissionPolicy.evaluate(
            "file.read", "docs/guide.md.bak",
            listOf(PermissionRule("file.*", "docs/*.md", PermissionEffect.ALLOW))
        ))
    }

    @Test
    fun savedDenyIsHonoredAndConfiguredAllowRemainsExplicit() {
        val savedDeny = listOf(PermissionRule("file.create", "private/*", PermissionEffect.DENY))
        assertEquals(PermissionEffect.DENY, PermissionPolicy.evaluate("file.create", "private/a.txt", emptyList(), savedDeny))
        assertEquals(
            PermissionEffect.ALLOW,
            PermissionPolicy.evaluate(
                "file.create",
                "private/a.txt",
                listOf(PermissionRule("file.create", "private/*", PermissionEffect.ALLOW)),
                savedDeny
            )
        )
    }
}
