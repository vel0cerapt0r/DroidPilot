package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfDocumentPolicyTest {
    @Test fun acceptsRussianDocumentContent() {
        assertEquals("Отчёт", PdfDocumentPolicy.validate("Отчёт", "Содержимое документа"))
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