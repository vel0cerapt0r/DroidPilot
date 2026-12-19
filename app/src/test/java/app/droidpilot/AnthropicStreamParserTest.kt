package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class AnthropicStreamParserTest {
    @Test
    fun combinesTextDeltasAndPartialToolInput() {
        val parser = AnthropicStreamParser()
        parser.accept("event: message_start")
        parser.accept("""data: {"type":"message_start","message":{"id":"msg-1"}}""")
        parser.accept("event: content_block_start")
        parser.accept("""data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
        parser.accept("event: content_block_delta")
        parser.accept("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Привет "}}""")
        parser.accept("event: content_block_stop")
        parser.accept("""data: {"type":"content_block_stop","index":0}""")
        parser.accept("event: content_block_start")
        parser.accept("""data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"tool-1","name":"python.execute","input":{}}}""")
        parser.accept("event: content_block_delta")
        parser.accept("""data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"code\":"}}""")
        parser.accept("""data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"print(2+2)\"}"}}""")
        parser.accept("event: message_stop")
        parser.accept("""data: {"type":"message_stop"}""")

        val turn = parser.result()
        assertEquals("Привет ", turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("tool-1", turn.toolCalls.single().id)
        assertEquals("python.execute", turn.toolCalls.single().name)
        assertEquals("""{"code":"print(2+2)"}""", turn.toolCalls.single().arguments)
    }

    @Test
    fun forwardsTextDeltasAndIgnoresPingEvents() {
        val parser = AnthropicStreamParser()
        val deltas = mutableListOf<String>()
        parser.accept("event: ping")
        parser.accept("""data: {"type":"ping"}""")
        parser.accept("event: content_block_delta")
        parser.accept("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"A"}}""") { deltas += it }
        parser.accept("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"B"}}""") { deltas += it }

        assertEquals(listOf("A", "B"), deltas)
        assertEquals("AB", parser.result().content)
    }

    @Test
    fun rejectsMalformedToolInputInsteadOfExecutingIt() {
        val parser = AnthropicStreamParser()
        parser.accept("""data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tool-2","name":"python.execute","input":{}}}""")
        parser.accept("""data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"not-json"}}""")

        var rejected = false
        try {
            parser.result()
        } catch (_: Exception) {
            rejected = true
        }
        assertEquals(true, rejected)
    }
}
