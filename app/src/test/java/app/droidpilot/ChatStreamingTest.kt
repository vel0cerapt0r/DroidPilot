package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStreamingTest {
    @Test
    fun openAiStreamAccumulatesTextAndToolCallArguments() {
        val parser = ChatCompletionStreamParser()
        assertEquals("Привет", parser.feed("""{"choices":[{"delta":{"content":"Привет"}}]}"""))
        assertEquals(", мир", parser.feed("""{"choices":[{"delta":{"content":", мир"}}]}"""))
        assertNull(parser.feed("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","function":{"name":"web.search","arguments":"{\"query\":"}}]}}]}"""))
        assertNull(parser.feed("""{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"кот\"}"}}]}}]}"""))
        assertNull(parser.feed("[DONE]"))
        assertTrue(parser.isDone)
        val turn = parser.result()
        assertEquals("Привет, мир", turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("call-1", turn.toolCalls[0].id)
        assertEquals("web.search", turn.toolCalls[0].name)
        assertEquals("""{"query":"кот"}""", turn.toolCalls[0].arguments)
    }

    @Test
    fun openAiStreamIgnoresMalformedChunksAndEmptyDeltas() {
        val parser = ChatCompletionStreamParser()
        assertNull(parser.feed("not json"))
        assertNull(parser.feed("""{"choices":[{"delta":{}}]}"""))
        assertNull(parser.feed("""{"choices":[]}"""))
        assertNull(parser.result().content)
        assertTrue(parser.result().toolCalls.isEmpty())
    }

    @Test
    fun anthropicStreamAccumulatesTextAndToolUse() {
        val parser = AnthropicStreamParser()
        assertNull(parser.feed("content_block_start", """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""))
        assertEquals("Привет", parser.feed("content_block_delta", """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Привет"}}"""))
        assertNull(parser.feed("content_block_start", """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"web.search","input":{}}}"""))
        assertNull(parser.feed("content_block_delta", """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"query\":"}}"""))
        assertNull(parser.feed("content_block_delta", """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"кот\"}"}}"""))
        assertNull(parser.feed("message_stop", """{"type":"message_stop"}"""))
        assertTrue(parser.isDone)
        val turn = parser.result()
        assertEquals("Привет", turn.content)
        assertEquals(1, turn.toolCalls.size)
        assertEquals("toolu_1", turn.toolCalls[0].id)
        assertEquals("web.search", turn.toolCalls[0].name)
        assertEquals("""{"query":"кот"}""", turn.toolCalls[0].arguments)
    }

    @Test
    fun anthropicStreamSurfacesErrorEvent() {
        val parser = AnthropicStreamParser()
        val error = runCatching {
            parser.feed("error", """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")
        }.exceptionOrNull()
        assertEquals("Overloaded", error?.message)
    }

    @Test
    fun requestJsonEnablesStreamOnlyWhenAsked() {
        val messages = listOf(ChatMessage("user", "Привет"))
        val openAiOff = ChatCompletionCodec.requestJson("model", messages)
        val openAiOn = ChatCompletionCodec.requestJson("model", messages, stream = true)
        assertTrue(openAiOff.contains("\"stream\":false"))
        assertTrue(openAiOn.contains("\"stream\":true"))
        val anthropicOff = AnthropicMessagesCodec.requestJson("model", messages)
        val anthropicOn = AnthropicMessagesCodec.requestJson("model", messages, stream = true)
        assertTrue(anthropicOff.contains("\"stream\":false"))
        assertTrue(anthropicOn.contains("\"stream\":true"))
    }
}
