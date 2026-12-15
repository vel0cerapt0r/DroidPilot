package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPreviewLayoutPolicyTest {
    @Test
    fun pdfPageUsesReadableNaturalWidthOnPhoneScreens() {
        assertTrue(PdfPreviewLayoutPolicy.PAGE_WIDTH_DP >= 595)
        assertTrue(PdfPreviewLayoutPolicy.PAGE_WIDTH_DP > 360)
    }
}
