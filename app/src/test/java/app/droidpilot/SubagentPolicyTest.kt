package app.droidpilot

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentPolicyTest {
    @Test
    fun childAgentsReceiveOnlyReadOnlyToolsAndCannotDelegateAgain() {
        val allowed = SubagentPolicy.allowedTools("explore")
        assertEquals(setOf("web.search", "web.open", "phone.status", "phone.read_screen"), allowed)
        assertFalse("agent.delegate" in allowed)
        assertFalse("phone.tap" in allowed)
        assertFalse("file.create" in allowed)
        assertEquals(allowed, SubagentPolicy.allowedTools("reviewer"))
    }

    @Test
    fun rejectsUnknownAgentsAndEmptyOrOversizedTasks() {
        assertTrue(runCatching { SubagentKind.fromId("unknown") }.isFailure)
        assertTrue(runCatching { SubagentPolicy.validateTask("  ") }.isFailure)
        assertTrue(runCatching { SubagentPolicy.validateTask("x".repeat(SubagentPolicy.MAX_TASK_CHARS + 1)) }.isFailure)
    }

    @Test
    fun childContextExcludesToolMessagesAndCapsIncludedContent() {
        val messages = listOf(
            ChatMessage("system", "do not copy system"),
            ChatMessage("tool", "tool result should not be copied"),
            ChatMessage("user", "question"),
            ChatMessage("assistant", "answer")
        )
        val result = SubagentPolicy.buildMessages("explore", "Find supporting facts", messages)
        assertEquals(2, result.size)
        assertTrue(result[0].content.contains("Explore"))
        assertTrue(result[1].content.contains("[USER] question"))
        assertTrue(result[1].content.contains("[ASSISTANT] answer"))
        assertFalse(result[1].content.contains("tool result"))
        assertFalse(result[1].content.contains("do not copy system"))
    }

    @Test
    fun delegationToolValidatesArgumentsBeforeCallingExecutor() {
        var invoked = false
        val tool = SubagentMcpTools.create { agent, task ->
            invoked = true
            "$agent:$task"
        }
        val args = JsonObject().apply {
            addProperty("agent", "explore")
            addProperty("task", "Research API")
        }
        assertEquals("explore:Research API", tool.handler(args))
        assertTrue(invoked)

        invoked = false
        val invalid = JsonObject().apply {
            addProperty("agent", "build")
            addProperty("task", "Do anything")
        }
        assertTrue(runCatching { tool.handler(invalid) }.isFailure)
        assertFalse(invoked)
    }
}
