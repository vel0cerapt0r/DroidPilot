package app.droidpilot

/**
 * Displays PDF pages close to their 1:1 point-to-dp size instead of shrinking
 * an entire A4 page to the phone width. The preview container scrolls in both
 * directions so body text remains readable.
 */
object PdfPreviewLayoutPolicy {
    const val PAGE_WIDTH_DP = 595
}
