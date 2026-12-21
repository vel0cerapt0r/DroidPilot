package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProfileTest {
    @Test
    fun builtInProfilesProvideBuildAndReadOnlyPlanModes() {
        val profiles = AgentProfileCatalog.builtIns()

        assertEquals(setOf("build", "plan"), profiles.map { it.id }.toSet())
        assertEquals(AgentMode.BUILD, profiles.first { it.id == "build" }.mode)
        assertEquals(AgentMode.PLAN, profiles.first { it.id == "plan" }.mode)
        assertTrue(profiles.first { it.id == "plan" }.description.isNotBlank())
    }

    @Test
    fun customProfileCannotReplaceReservedBuiltInIds() {
        val custom = AgentProfile(
            id = "plan",
            name = "Unsafe Plan",
            description = "Custom profile",
            mode = AgentMode.BUILD
        )

        assertFalse(AgentProfileCatalog.validateCustom(custom).isEmpty())
    }

    @Test
    fun customProfileRequiresUsefulNameAndPromptLimits() {
        val blankName = AgentProfile(
            id = "reviewer",
            name = " ",
            description = "Review",
            mode = AgentMode.PLAN,
            systemPrompt = "Review only"
        )
        val oversizedPrompt = blankName.copy(name = "Reviewer", systemPrompt = "x".repeat(20_001))

        assertTrue(AgentProfileCatalog.validateCustom(blankName).contains("name_required"))
        assertTrue(AgentProfileCatalog.validateCustom(oversizedPrompt).contains("prompt_too_long"))
    }

    @Test
    fun catalogKeepsBuiltInsAndIgnoresInvalidOrDuplicateCustomProfiles() {
        val profiles = AgentProfileCatalog.merge(
            listOf(
                AgentProfile("reviewer", "Reviewer", "Review code", AgentMode.PLAN, "Read only"),
                AgentProfile("reviewer", "Duplicate", "Duplicate ID", AgentMode.BUILD),
                AgentProfile("build", "Spoofed", "Replace built-in", AgentMode.PLAN)
            )
        )

        assertEquals(listOf("build", "plan", "reviewer"), profiles.map { it.id })
        assertEquals("Build", profiles.first().name)
        assertEquals("Reviewer", profiles.last().name)
    }

    @Test
    fun profileCodecPreservesPerAgentPermissions() {
        val profile = AgentProfile(
            id = "reviewer",
            name = "Reviewer",
            description = "Read-only review",
            mode = AgentMode.PLAN,
            permissionRules = listOf(
                PermissionRule("file.read", "workspace/**", PermissionEffect.ALLOW),
                PermissionRule("file.write", "*", PermissionEffect.DENY)
            )
        )

        val decoded = AgentProfileCodec.decode(AgentProfileCodec.encode(listOf(profile)))

        assertEquals(profile, decoded.single())
    }

    @Test
    fun profileCodecMigratesProfilesWithoutPermissionRules() {
        val legacy = """[{"id":"reviewer","name":"Reviewer","description":"Review","mode":"PLAN","systemPrompt":"Read only"}]"""

        val decoded = AgentProfileCodec.decode(legacy)

        assertEquals(1, decoded.size)
        assertTrue(decoded.single().permissionRules.isEmpty())
    }

    @Test
    fun profileCodecRoundTripsAndRejectsOversizedOrMalformedInput() {
        val profile = AgentProfile("reviewer", "Reviewer", "Review code", AgentMode.PLAN, "Read only", "model-x")
        val encoded = AgentProfileCodec.encode(listOf(profile))

        assertEquals(listOf(profile), AgentProfileCodec.decode(encoded))
        assertTrue(runCatching { AgentProfileCodec.decode("not-json") }.isFailure)
        assertTrue(runCatching { AgentProfileCodec.decode(" ".repeat(1_000_001)) }.isFailure)
    }
}
