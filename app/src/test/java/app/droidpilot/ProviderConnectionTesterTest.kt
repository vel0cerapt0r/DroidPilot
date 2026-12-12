package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderConnectionTesterTest {
    @Test
    fun doesNotMakeRequestWithoutApiKey() {
        val result = ProviderConnectionTester.test("https://api.example.com/v1", " ")
        assertFalse(result.success)
        assertEquals(null, result.statusCode)
        assertEquals("Не указан API-ключ", result.message)
    }
}
