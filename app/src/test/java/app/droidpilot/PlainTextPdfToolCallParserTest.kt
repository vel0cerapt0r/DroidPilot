package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainTextPdfToolCallParserTest {
    @Test
    fun convertsExactPdfInvocationIntoStructuredToolCall() {
        val call = PlainTextPdfToolCallParser.parse(
            """document.create_pdf({"text":"Первое предложение. Второе предложение."})"""
        )

        assertEquals(PdfDocumentMcpTools.TOOL_NAME, call?.name)
        assertEquals("""{"text":"Первое предложение. Второе предложение."}""", call?.arguments)
    }

    @Test
    fun acceptsContentArgumentAndWhitespace() {
        val call = PlainTextPdfToolCallParser.parse(
            """  document.create_pdf( {"content":"Текст"} )  """
        )

        assertEquals("""{"content":"Текст"}""", call?.arguments)
    }

    @Test
    fun doesNotExecuteProseOrOtherToolNames() {
        assertNull(PlainTextPdfToolCallParser.parse("Вот вызов: document.create_pdf({\"text\":\"Текст\"})"))
        assertNull(PlainTextPdfToolCallParser.parse("""file.create({"content":"x"})"""))
        assertNull(PlainTextPdfToolCallParser.parse("""document.create_pdf({"text":"x"}) и готово"""))
    }

    @Test
    fun rejectsMalformedOrIncompleteArguments() {
        assertNull(PlainTextPdfToolCallParser.parse("""document.create_pdf({"text":})"""))
        assertNull(PlainTextPdfToolCallParser.parse("""document.create_pdf({"title":"Без текста"})"""))
        assertNull(PlainTextPdfToolCallParser.parse("""document.create_pdf()"""))
    }
}
