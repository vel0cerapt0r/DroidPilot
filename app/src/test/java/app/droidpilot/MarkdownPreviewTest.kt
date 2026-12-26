package app.droidpilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownPreviewTest {
    @Test
    fun rendersHeadingsListsCodeAndLinks() {
        val html = MarkdownPreview.toHtml(
            """
            # Заголовок

            Текст с **жирным** и `кодом` и [ссылкой](https://example.com).

            - один
            - два

            ```
            <b>raw</b>
            ```
            """.trimIndent()
        )
        assertTrue(html.contains("<h1>Заголовок</h1>"))
        assertTrue(html.contains("<strong>жирным</strong>"))
        assertTrue(html.contains("<code>кодом</code>"))
        assertTrue(html.contains("<a href=\"https://example.com\">ссылкой</a>"))
        assertTrue(html.contains("<li>один</li>"))
        assertTrue(html.contains("&lt;b&gt;raw&lt;/b&gt;"))
    }

    @Test
    fun escapesHtmlAndIgnoresUnsafeLinks() {
        val html = MarkdownPreview.toHtml("<script>alert(1)</script> [зло](javascript:alert(1))")
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertFalse(html.contains("href=\"javascript:"))
    }
}
