package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentExecutionTimelineTest {
    @Test
    fun startedToolAppearsAsRunning() {
        val items = AgentExecutionTimeline.apply(emptyList(), AgentExecutionEvent.ToolStarted("call-1", "python.execute", "{code}"))

        assertEquals(1, items.size)
        assertEquals(ToolExecutionStatus.RUNNING, items.single().status)
        assertEquals("python.execute", items.single().toolName)
    }

    @Test
    fun finishedToolReplacesRunningEntryWithoutChangingItsPosition() {
        val started = AgentExecutionTimeline.apply(emptyList(), AgentExecutionEvent.ToolStarted("call-1", "file.create", "{path}"))
        val finished = AgentExecutionTimeline.apply(started, AgentExecutionEvent.ToolFinished("call-1", "created"))

        assertEquals(1, finished.size)
        assertEquals(ToolExecutionStatus.SUCCEEDED, finished.single().status)
        assertEquals("created", finished.single().result)
    }

    @Test
    fun failedToolIsShownAsFailed() {
        val started = AgentExecutionTimeline.apply(emptyList(), AgentExecutionEvent.ToolStarted("call-2", "web.search", "{}"))
        val failed = AgentExecutionTimeline.apply(started, AgentExecutionEvent.ToolFinished("call-2", "network error", failed = true))

        assertEquals(ToolExecutionStatus.FAILED, failed.single().status)
        assertEquals("network error", failed.single().result)
    }

    @Test
    fun processRecoveryMarksOnlyRunningToolsAsInterrupted() {
        val items = listOf(
            ToolExecutionItem("call-1", "python.execute", "{code}", ToolExecutionStatus.RUNNING),
            ToolExecutionItem("call-2", "web.search", "{query}", ToolExecutionStatus.SUCCEEDED, "found"),
            ToolExecutionItem("call-3", "file.create", "{path}", ToolExecutionStatus.FAILED, "denied")
        )

        val recovered = AgentExecutionTimeline.recoverAfterProcessDeath(items)

        assertEquals(ToolExecutionStatus.INTERRUPTED, recovered[0].status)
        assertEquals("Выполнение прервано при закрытии приложения", recovered[0].result)
        assertEquals(items[1], recovered[1])
        assertEquals(items[2], recovered[2])
    }
}
