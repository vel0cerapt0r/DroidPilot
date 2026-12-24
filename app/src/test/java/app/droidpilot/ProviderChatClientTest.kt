package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderChatClientTest {
    @Test
    fun retriesRequiredToolChoiceWhenProviderRejectsIt() {
        assertEquals(true, shouldRetryWithAutomaticToolChoice(400, """{"error":{"message":"tool_choice required is not supported"}}"""))
        assertEquals(false, shouldRetryWithAutomaticToolChoice(400, """{"error":{"message":"invalid model"}}"""))
        assertEquals(false, shouldRetryWithAutomaticToolChoice(401, """{"error":{"message":"tool_choice"}}"""))
    }

    @Test
    fun retriesBadRequestWithoutToolsOnlyOnceWhenToolsWereSent() {
        assertEquals(true, shouldRetryWithoutTools(400, true, false))
        assertEquals(false, shouldRetryWithoutTools(400, true, true))
        assertEquals(false, shouldRetryWithoutTools(400, false, false))
        assertEquals(false, shouldRetryWithoutTools(401, true, false))
    }

    @Test
    fun retriesBadRequestWithoutUnsupportedReasoningParameter() {
        assertEquals(true, shouldRetryWithoutReasoning(400, """{"error":{"message":"Unknown parameter reasoning_effort"}}""", ReasoningLevel.HIGH))
        assertEquals(true, shouldRetryWithoutReasoning(400, """{"error":{"message":"unsupported thinking"}}""", ReasoningLevel.MEDIUM))
        assertEquals(false, shouldRetryWithoutReasoning(401, """{"error":{"message":"reasoning_effort"}}""", ReasoningLevel.HIGH))
        assertEquals(false, shouldRetryWithoutReasoning(400, """{"error":{"message":"invalid model"}}""", ReasoningLevel.HIGH))
        assertEquals(false, shouldRetryWithoutReasoning(400, """{"error":{"message":"Unknown parameter reasoning_effort"}}""", ReasoningLevel.AUTO))
    }

    @Test
    fun retriesOnlyTransientHttpStatuses() {
        assertEquals(true, shouldRetryHttpStatus(408))
        assertEquals(true, shouldRetryHttpStatus(429))
        assertEquals(true, shouldRetryHttpStatus(500))
        assertEquals(true, shouldRetryHttpStatus(503))
        assertEquals(false, shouldRetryHttpStatus(400))
        assertEquals(false, shouldRetryHttpStatus(401))
        assertEquals(false, shouldRetryHttpStatus(404))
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
