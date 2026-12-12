package app.droidpilot

import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTranscriptionClientTest {
    @Test
    fun buildsOpenAiCompatibleMultipartRequest() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1",
            fileName = "voice note.mp3",
            mimeType = "audio/mpeg",
            fileBytes = byteArrayOf(1, 2, 3),
            boundary = "test-boundary"
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"model\""))
        assertTrue(text.contains("whisper-1"))
        assertTrue(text.contains("filename=\"voice note.mp3\""))
        assertTrue(text.contains("Content-Type: audio/mpeg"))
        assertTrue(text.contains("--test-boundary--"))
        assertTrue(body.takeLast(5).toByteArray().contentEquals(byteArrayOf(13, 10, 45, 45, 45)))
    }

    @Test
    fun stripsHeaderInjectionFromUploadedFilename() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1",
            fileName = "voice\\r\\nX-Evil: yes.mp3",
            mimeType = "audio/mpeg",
            fileBytes = byteArrayOf(1),
            boundary = "safe-boundary"
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(!text.contains("X-Evil: yes"))
        assertTrue(text.contains("voiceX-Evil: yes.mp3"))
    }
}
