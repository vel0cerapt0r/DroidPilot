package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTextProcessorTest {
    @Test
    fun cleansNullCharactersAndExcessiveBlankLines() {
        assertEquals(
            "Счёт № 125\nИтого: 1 250 ₽",
            OcrTextProcessor.clean("\u0000Счёт № 125\n\n\nИтого: 1 250 ₽\u0000")
        )
    }

    @Test
    fun recognizesRussianAndEnglishTextAsUseful() {
        assertTrue(OcrTextProcessor.isUseful("Договор аренды квартиры от 12 декабря 2026 года"))
        assertTrue(OcrTextProcessor.isUseful("Invoice number 12345 total 900 EUR"))
    }

    @Test
    fun rejectsEmptyOrPunctuationOnlyRecognition() {
        assertFalse(OcrTextProcessor.isUseful("   \n\u0000"))
        assertFalse(OcrTextProcessor.isUseful("... --- !!!"))
    }
}
