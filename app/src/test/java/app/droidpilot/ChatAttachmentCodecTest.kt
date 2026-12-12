package app.droidpilot

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAttachmentCodecTest {
    @Test
    fun estimatesAttachmentPayloadSize() {
        assertEquals(6L, ChatAttachment("image.jpg", "image/jpeg", dataBase64 = "aGVsbG8=").payloadSizeBytes())
        assertEquals(40L, ChatAttachment("notes.txt", "text/plain", extractedText = "Содержимое документа").payloadSizeBytes())
        assertEquals(32L, ChatAttachment("photo.jpg", "image/jpeg", dataBase64 = "aGVsbG8=", extractedText = "Текст на фото").payloadSizeBytes())
    }

    @Test
    fun encodesImageAsOpenAiVisionContentPart() {
        val json = JsonParser.parseString(
            ChatCompletionCodec.requestJson(
                "vision-model",
                listOf(ChatMessage("user", "Что на фото?", attachments = listOf(
                    ChatAttachment("photo.png", "image/png", dataBase64 = "aGVsbG8=")
                )))
            )
        ).asJsonObject
        val content = json.getAsJsonArray("messages")[0].asJsonObject.getAsJsonArray("content")
        assertEquals("text", content[0].asJsonObject.get("type").asString)
        assertEquals("image_url", content[1].asJsonObject.get("type").asString)
        assertTrue(content[1].asJsonObject.getAsJsonObject("image_url").get("url").asString.contains("data:image/png;base64,aGVsbG8="))
    }

    @Test
    fun addsExtractedDocumentTextToOpenAiMessage() {
        val json = JsonParser.parseString(
            ChatCompletionCodec.requestJson(
                "text-model",
                listOf(ChatMessage("user", "Суммируй", attachments = listOf(
                    ChatAttachment("notes.txt", "text/plain", extractedText = "Содержимое документа")
                )))
            )
        ).asJsonObject
        val content = json.getAsJsonArray("messages")[0].asJsonObject.get("content").asString
        assertTrue(content.contains("notes.txt"))
        assertTrue(content.contains("Содержимое документа"))
    }

    @Test
    fun encodesImageAsAnthropicBase64Block() {
        val json = JsonParser.parseString(
            AnthropicMessagesCodec.requestJson(
                "claude-vision",
                listOf(ChatMessage("user", "Опиши", attachments = listOf(
                    ChatAttachment("photo.jpg", "image/jpeg", dataBase64 = "aGVsbG8=")
                )))
            )
        ).asJsonObject
        val content = json.getAsJsonArray("messages")[0].asJsonObject.getAsJsonArray("content")
        assertEquals("image", content[1].asJsonObject.get("type").asString)
        assertEquals("base64", content[1].asJsonObject.getAsJsonObject("source").get("type").asString)
        assertEquals("aGVsbG8=", content[1].asJsonObject.getAsJsonObject("source").get("data").asString)
    }
}
