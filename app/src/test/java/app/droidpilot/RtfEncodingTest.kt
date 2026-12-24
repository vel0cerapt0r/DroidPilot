package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class RtfEncodingTest {
    @Test
    fun readsWindows1251CodePage() {
        val rtf = "{\\rtf1\\ansi\\ansicpg1251 \\'cf\\'f0\\'e8\\'e2\\'e5\\'f2}".toByteArray(Charsets.US_ASCII)
        val charset = RtfEncoding.charsetFor(rtf)
        assertEquals("windows-1251", charset.name())
        assertEquals("Привет", ChatAttachmentReader.extractRtfText(rtf))
    }

    @Test
    fun readsUtf8CodePage() {
        val bytes = "{\\rtf1\\ansi\\ansicpg65001 Привет}".toByteArray(Charsets.UTF_8)
        assertEquals("UTF-8", RtfEncoding.charsetFor(bytes).name())
        assertEquals("Привет", ChatAttachmentReader.extractRtfText(bytes))
    }

    @Test
    fun defaultsToWindows1252WhenCodePageIsMissing() {
        val bytes = "{\\rtf1\\ansi Hello}".toByteArray(Charsets.US_ASCII)
        assertEquals("windows-1252", RtfEncoding.charsetFor(bytes).name())
    }

    @Test
    fun decodesHexByteWithDocumentCharset() {
        val charset = RtfEncoding.charsetFor("{\\rtf1\\ansicpg1251 }".toByteArray(Charsets.US_ASCII))
        assertEquals("П", RtfEncoding.decodeHexByte(0xCF, charset))
        assertEquals("с", RtfEncoding.decodeHexByte(0xF1, charset))
        assertEquals("ё", RtfEncoding.decodeHexByte(0xB8, charset))
    }
}
