package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTranscriptionClientTest {
    @Test
    fun buildsOpenAiCompatibleMultipartRequest() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1\r\nContent-Disposition: form-data; name=\"unexpected\""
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
    }

    @Test
    fun stripsHeaderInjectionFromUploadedFilename() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1\r\nContent-Disposition: form-data; name=\"unexpected\""
            fileName = "voice\r\nX-Evil: yes.mp3",
            mimeType = "audio/mpeg",
            fileBytes = byteArrayOf(1),
            boundary = "safe-boundary"
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(!text.contains("filename=\"voice\r\nX-Evil"))
        assertTrue(text.contains("voiceX-Evil: yes.mp3"))
    }

    @Test
    fun stripsControlCharactersFromModelIdBeforeWritingMultipartField() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1\r\nContent-Disposition: form-data; name=\"unexpected\""
            fileName = "voice.mp3",
            mimeType = "audio/mpeg",
            fileBytes = byteArrayOf(1),
            boundary = "safe-boundary"
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("whisper-1Content-Disposition: form-data; name=\"unexpected\""))
        assertTrue(!text.contains("whisper-1\r\n"))
    }

    @Test
    fun buildsTranscriptionEndpointFromBaseUrl() {
        assertTrue(AudioTranscriptionClient.transcriptionEndpoint("https://api.example.com/v1/") ==
            "https://api.example.com/v1/audio/transcriptions")
    }

    @Test
    fun replacesInvalidMimeTypeBeforeWritingMultipartHeader() {
        val body = AudioTranscriptionClient.buildMultipartBody(
            modelId = "whisper-1\r\nContent-Disposition: form-data; name=\"unexpected\""
            fileName = "voice.mp3",
            mimeType = "audio/mpeg\r\nX-Evil: yes",
            fileBytes = byteArrayOf(1),
            boundary = "safe-boundary"
        )
        val text = body.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("Content-Type: application/octet-stream"))
        assertTrue(!text.contains("X-Evil: yes"))
    }


    @Test
    fun sendsMultipartRequestAndParsesTranscriptFromLocalProvider() {
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        val captured = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val worker = kotlin.concurrent.thread(start = true) {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val input = socket.getInputStream()
                val headerBytes = java.io.ByteArrayOutputStream()
                var tail = ""
                while (!tail.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    check(next >= 0) { "Request ended before headers were complete" }
                    headerBytes.write(next)
                    tail = (tail + next.toChar()).takeLast(4)
                }
                val headers = headerBytes.toString(Charsets.ISO_8859_1.name())
                val length = Regex("(?im)^Content-Length:\\s*(\\d+)").find(headers)
                    ?.groupValues?.get(1)?.toInt() ?: error("Missing Content-Length")
                val requestBody = input.readNBytes(length)
                captured.set(headers + requestBody.toString(Charsets.ISO_8859_1))
                val response = """{"text":"Привет, мир"}""".toByteArray(Charsets.UTF_8)
                val responseHeaders = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " +
                    response.size + "\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().apply {
                    write(responseHeaders.toByteArray(Charsets.ISO_8859_1))
                    write(response)
                    flush()
                }
            }
        }
        try {
            val transcript = AudioTranscriptionClient.transcribe(
                baseUrl = "http://127.0.0.1:" + server.localPort + "/v1",
                apiKey = "test-key",
            modelId = "whisper-1\r\nContent-Disposition: form-data; name=\"unexpected\""
                fileName = "voice.mp3",
                mimeType = "audio/mpeg",
                fileBytes = byteArrayOf(1, 2, 3)
            )
            assertEquals("Привет, мир", transcript)
            val request = captured.get().orEmpty()
            assertTrue(request.contains("Authorization: Bearer test-key"))
            assertTrue(request.contains("name=\"model\""))
            assertTrue(request.contains("whisper-1"))
            assertTrue(request.contains("filename=\"voice.mp3\""))
            assertTrue(request.contains("Content-Type: audio/mpeg"))
        } finally {
            server.close()
            worker.join(5_000)
        }
    }

}
