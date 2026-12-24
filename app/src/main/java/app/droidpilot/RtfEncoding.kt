package app.droidpilot

import java.nio.charset.Charset

/** Selects the text encoding of an RTF document from its \ansicpg control word. */
object RtfEncoding {
    fun charsetFor(bytes: ByteArray): Charset {
        val header = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val codePage = Regex("""\\ansicpg(\d+)""").find(header)?.groupValues?.get(1)?.toIntOrNull()
        val name = when (codePage) {
            65001 -> "UTF-8"
            1250 -> "windows-1250"
            1251 -> "windows-1251"
            1252 -> "windows-1252"
            1253 -> "windows-1253"
            1254 -> "windows-1254"
            1255 -> "windows-1255"
            1256 -> "windows-1256"
            1257 -> "windows-1257"
            1258 -> "windows-1258"
            866 -> "IBM866"
            932 -> "Shift_JIS"
            936 -> "GBK"
            949 -> "EUC-KR"
            950 -> "Big5"
            else -> "windows-1252"
        }
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.ISO_8859_1)
    }

    /** Decodes an RTF \'hh byte using the document charset. */
    fun decodeHexByte(code: Int, charset: Charset): String =
        String(byteArrayOf(code.toByte()), charset)
}
