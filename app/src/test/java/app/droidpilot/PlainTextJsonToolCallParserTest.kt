package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainTextJsonToolCallParserTest {
    private val known = setOf("web.search", "web.open", "python.execute")

    @Test
    fun convertsJsonEnvelopeIntoStructuredToolCall() {
        val call = PlainTextJsonToolCallParser.parse(
            """
            {
              "tool": "web.search",
              "arguments": {
                "query": "anymodel free image generation model"
              }
            }
            """.trimIndent(),
            known::contains
        )

        assertEquals("web.search", call?.name)
        assertEquals(
            "anymodel free image generation model",
            com.google.gson.JsonParser.parseString(call!!.arguments).asJsonObject.get("query").asString
        )
    }

    @Test
    fun acceptsFencedJsonAndStringArguments() {
        val fenced = "```json\n{\"tool\":\"web.open\",\"arguments\":{\"url\":\"https://example.com\"}}\n```"
        val call = PlainTextJsonToolCallParser.parse(fenced, known::contains)
        assertEquals("web.open", call?.name)

        val stringArgs = PlainTextJsonToolCallParser.parse(
            """{"tool":"python.execute","arguments":"{\"code\":\"print(1)\"}"}""",
            known::contains
        )
        assertEquals("python.execute", stringArgs?.name)
        assertEquals(
            "print(1)",
            com.google.gson.JsonParser.parseString(stringArgs!!.arguments).asJsonObject.get("code").asString
        )
    }

    @Test
    fun rejectsUnknownToolsProseAndMalformedJson() {
        assertNull(PlainTextJsonToolCallParser.parse("""{"tool":"shell.execute","arguments":{}}""", known::contains))
        assertNull(PlainTextJsonToolCallParser.parse("""Вот вызов: {"tool":"web.search","arguments":{}}""", known::contains))
        assertNull(PlainTextJsonToolCallParser.parse("""{"tool":"web.search","arguments":"not json"}""", known::contains))
        assertNull(PlainTextJsonToolCallParser.parse("""{"tool":"web.search"}""", known::contains))
        assertNull(PlainTextJsonToolCallParser.parse("""{"result":"ok"}""", known::contains))
    }
}
