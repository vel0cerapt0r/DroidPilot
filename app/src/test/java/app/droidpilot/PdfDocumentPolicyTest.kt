package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfDocumentPolicyTest {
    @Test fun acceptsRussianDocumentContent() {
        assertEquals("Отчёт", PdfDocumentPolicy.validate("Отчёт", "Содержимое документа"))
    }

    @Test fun acceptsTextArgumentWithoutTitle() {
        val input = PdfDocumentPolicy.normalize(title = null, content = null, text = "Первое предложение. Второе предложение.")
        assertEquals("Документ", input.title)
        assertEquals("Первое предложение. Второе предложение.", input.content)
    }

    @Test fun acceptsContentArgumentWithoutTitle() {
        val input = PdfDocumentPolicy.normalize(title = null, content = "Текст документа", text = null)
        assertEquals("Документ", input.title)
        assertEquals("Текст документа", input.content)
    }

    @Test fun prefersContentWhenBothTextFieldsArePresent() {
        val input = PdfDocumentPolicy.normalize(title = "Отчёт", content = "Основной текст", text = "Другой текст")
        assertEquals("Отчёт", input.title)
        assertEquals("Основной текст", input.content)
    }

    @Test fun rejectsMissingTextArguments() {
        assertThrows(IllegalArgumentException::class.java) {
            PdfDocumentPolicy.normalize(title = null, content = null, text = null)
        }
    }

    @Test fun rejectsBlankContent() {
        assertThrows(IllegalArgumentException::class.java) {
            PdfDocumentPolicy.validate("Отчёт", "   ")
        }
    }

    @Test fun rejectsOversizedContent() {
        assertThrows(IllegalArgumentException::class.java) {
            PdfDocumentPolicy.validate("Отчёт", "x".repeat(PdfDocumentPolicy.MAX_CONTENT_CHARS + 1))
        }
    }
}
