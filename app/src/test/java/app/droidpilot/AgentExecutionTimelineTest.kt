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
}
