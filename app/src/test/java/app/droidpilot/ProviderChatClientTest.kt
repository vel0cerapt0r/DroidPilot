package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderChatClientTest {
    @Test
    fun retriesBadRequestWithoutToolsOnlyOnceWhenToolsWereSent() {
        assertEquals(true, shouldRetryWithoutTools(400, true, false))
        assertEquals(false, shouldRetryWithoutTools(400, true, true))
        assertEquals(false, shouldRetryWithoutTools(400, false, false))
        assertEquals(false, shouldRetryWithoutTools(401, true, false))
    }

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
