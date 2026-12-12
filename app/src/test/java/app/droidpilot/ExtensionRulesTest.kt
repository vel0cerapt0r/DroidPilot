package app.droidpilot

import org.junit.Assert.*
import org.junit.Test

class ExtensionRulesTest {
    @Test
    fun acceptsSafeDeclarativePluginManifest() {
        val plugin = PluginManifest(
            id = "com.example.notes",
            name = "Заметки",
            version = "1.0.0",
            description = "Работа с заметками",
            author = "User",
            kind = PluginKind.INSTRUCTION,
            requestedPermissions = setOf(PluginPermission.NETWORK)
        )
        assertTrue(PluginManifestValidator.validate(plugin).isEmpty())
    }

    @Test
    fun rejectsInvalidPluginIdAndUnknownPermission() {
        val plugin = PluginManifest(
            id = "../unsafe",
            name = "Unsafe",
            version = "1",
            description = "Test",
            author = "Unknown",
            kind = PluginKind.INSTRUCTION,
            requestedPermissions = setOf(PluginPermission.entries.first())
        )
        assertTrue(PluginManifestValidator.validate(plugin).contains(PluginManifestValidator.ERROR_ID))
    }

    @Test
    fun remoteApiPluginRequiresHttpsEndpoint() {
        val plugin = PluginManifest(
            id = "com.example.remote",
            name = "Remote",
            version = "1.0.0",
            description = "Remote integration",
            author = "User",
            kind = PluginKind.REMOTE_API,
            endpoint = "http://example.com/api"
        )
        assertTrue(PluginManifestValidator.validate(plugin).contains(PluginManifestValidator.ERROR_ENDPOINT))
    }

    @Test
    fun instructionComposerIncludesEnabledInstructionsByPriority() {
        val instructions = listOf(
            UserInstruction("a", "Общее", "Первая инструкция", InstructionScope.GLOBAL, priority = 10),
            UserInstruction("b", "Отключено", "Не включать", InstructionScope.GLOBAL, priority = 1, enabled = false),
            UserInstruction("c", "Важное", "Важное правило", InstructionScope.GLOBAL, priority = 1)
        )
        val result = InstructionComposer.compose(instructions)
        assertTrue(result.indexOf("Важное правило") < result.indexOf("Первая инструкция"))
        assertFalse(result.contains("Не включать"))
    }

    @Test
    fun instructionComposerFiltersByPluginScope() {
        val instructions = listOf(
            UserInstruction("a", "Общее", "Всегда", InstructionScope.GLOBAL),
            UserInstruction("b", "Для плагина", "Только заметки", InstructionScope.PLUGIN, scopeId = "notes")
        )
        val result = InstructionComposer.compose(instructions, activePluginIds = setOf("notes"))
        assertTrue(result.contains("Всегда"))
        assertTrue(result.contains("Только заметки"))
        val withoutPlugin = InstructionComposer.compose(instructions)
        assertFalse(withoutPlugin.contains("Только заметки"))
    }

    @Test
    fun instructionComposerIncludesOnlyMatchingProjectInstructions() {
        val instructions = listOf(
            UserInstruction("global", "Общее", "Всегда", InstructionScope.GLOBAL),
            UserInstruction("p1", "Проект 1", "Только проект один", InstructionScope.PROJECT, scopeId = "project-1"),
            UserInstruction("p2", "Проект 2", "Только проект два", InstructionScope.PROJECT, scopeId = "project-2")
        )
        val result = InstructionComposer.compose(instructions, projectId = "project-1")
        assertTrue(result.contains("Всегда"))
        assertTrue(result.contains("Только проект один"))
        assertFalse(result.contains("Только проект два"))
    }
}
