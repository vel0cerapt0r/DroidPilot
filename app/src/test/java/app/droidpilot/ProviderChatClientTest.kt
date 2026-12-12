package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderChatClientTest {
    @Test
    fun includesProviderErrorMessageForBadRequest() {
        val message = providerHttpErrorMessage(
            400,
            """{"error":{"message":"messages: model does not support tools"}}"""
        )
        assertEquals("Ошибка провайдера HTTP 400: messages: model does not support tools", message)
    }

    @Test
    fun fallsBackToStatusWhenProviderBodyIsNotJson() {
        val message = providerHttpErrorMessage(400, " ")
        assertEquals("Ошибка провайдера HTTP 400", message)
    }
}
