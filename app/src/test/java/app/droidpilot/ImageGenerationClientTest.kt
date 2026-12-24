package app.droidpilot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class ImageGenerationClientTest {
    @Test
    fun decodesBase64ImageFromOpenAiCompatibleResponse() {
        val expected = byteArrayOf(1, 2, 3, 4)
        val encoded = Base64.getEncoder().encodeToString(expected)
        val response = """{"data":[{"b64_json":"$encoded"}]}"""
        assertArrayEquals(expected, ImageGenerationClient.decodeImageBytes(response))
    }

    @Test
    fun rejectsResponseWithoutImagePayload() {
        assertThrows(IllegalArgumentException::class.java) {
            ImageGenerationClient.decodeImageBytes("""{"data":[{"url":"https://example.com/image.png"}]}""")
        }
    }

    @Test
    fun parsesUrlImageSource() {
        val source = ImageGenerationClient.parseImageSource("""{"data":[{"url":"https://example.com/image.png"}]}""")
        assertEquals(ImageSource.Url("https://example.com/image.png"), source)
    }

    @Test
    fun rejectsResponseWithoutAnyImageField() {
        assertThrows(IllegalArgumentException::class.java) {
            ImageGenerationClient.parseImageSource("""{"data":[{}]}""")
        }
    }

    @Test
    fun rejectsUnsupportedApiFormat() {
        assertThrows(IllegalArgumentException::class.java) {
            ImageGenerationClient.requireSupported(ProviderApiFormat.ANTHROPIC)
        }
    }
}
