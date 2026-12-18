package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentExecutionHistoryCodecTest {
    @Test
    fun roundTripsToolProgressAndResults() {
        val expected = listOf(
            ToolExecutionItem(
                callId = "call-1",
                toolName = "python.execute",
                argumentsPreview = "{code}",
                status = ToolExecutionStatus.SUCCEEDED,
                result = "42"
            ),
            ToolExecutionItem(
                callId = "call-2",
                toolName = "web.search",
                argumentsPreview = "{query}",
                status = ToolExecutionStatus.FAILED,
                result = "network error"
            )
        )

        val decoded = AgentExecutionHistoryCodec.decode(AgentExecutionHistoryCodec.encode(expected))

        assertEquals(expected, decoded)
    }
}
