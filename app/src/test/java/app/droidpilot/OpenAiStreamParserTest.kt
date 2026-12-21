package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenAiStreamParserTest {
    @Test
    fun combinesTextDeltasAndPartialToolArguments() {
        val parser = OpenAiStreamParser()
        parser.accept("""data: {"choices":[{"delta":{"content":"Привет "}}]}""")
        parser.accept("""data: {"choices":[{"delta":{"content":"мир","tool_calls":[{"index":0,"id":"call-1","function":{"name":"python.execute","arguments":"{\"code\":"}}]}}]}""")
        parser.accept("""data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"print(1+1)\"}"}}]},"finish_reason":"tool_calls"}]}""")
        parser.accept("data: [DONE]")

        val turn = parser.result()
        assertEquals("Привет мир", turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("call-1", turn.toolCalls.single().id)
        assertEquals("python.execute", turn.toolCalls.single().name)
        assertEquals("""{"code":"print(1+1)"}""", turn.toolCalls.single().arguments)
    }

    @Test
    fun ignoresKeepAliveAndMalformedEvents() {
        val parser = OpenAiStreamParser()
        parser.accept(": keep-alive")
        parser.accept("event: ping")
        parser.accept("data: not-json")
        parser.accept("""data: {"choices":[{"delta":{"content":"ok"}}]}""")

        assertEquals("ok", parser.result().content)
    }
}
