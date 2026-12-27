package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeylessCheckTest {
    private fun provider(id: String, name: String, models: List<String>) = ProviderConfig(
        id = id,
        name = name,
        baseUrl = "https://example.test/v1",
        modelId = models.first(),
        modelIds = models
    )

    private fun result(
        provider: ProviderConfig,
        modelId: String,
        success: Boolean,
        failure: KeylessFailure = if (success) KeylessFailure.NONE else KeylessFailure.MODEL,
        durationMs: Long = 0L
    ) = KeylessProbeResult(provider, modelId, success, if (success) "Модель ответила" else "Ошибка", durationMs, failure)

    @Test
    fun fastestWorkingModelGoesFirstAndModelFailuresAreMarked() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small", "kilo-auto/tiny"))
        val results = listOf(
            result(kilo, "kilo-auto/free", true, durationMs = 3000L),
            result(kilo, "kilo-auto/small", true, durationMs = 900L),
            result(kilo, "kilo-auto/tiny", false, KeylessFailure.MODEL)
        )
        val plan = KeylessCheck.plan(listOf(kilo), results).single()
        assertEquals(listOf("kilo-auto/small", "kilo-auto/free"), plan.workingModelIds)
        assertEquals(listOf("kilo-auto/tiny"), plan.failedModelIds)
        assertFalse(plan.down)
        assertEquals(900L, plan.latencies["kilo-auto/small"])
    }

    @Test
    fun networkOrTemporaryFailuresMarkProviderDown() {
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto", "auto-2"))
        val results = listOf(
            result(flm, "auto", false, KeylessFailure.NETWORK),
            result(flm, "auto-2", false, KeylessFailure.TEMPORARY)
        )
        val plan = KeylessCheck.plan(listOf(flm), results).single()
        assertTrue(plan.down)
        assertTrue(plan.failedModelIds.isEmpty())
        assertTrue(plan.workingModelIds.isEmpty())
    }

    @Test
    fun mixedFailuresDoNotMarkProviderDown() {
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto", "auto-2"))
        val results = listOf(
            result(flm, "auto", false, KeylessFailure.MODEL),
            result(flm, "auto-2", false, KeylessFailure.NETWORK)
        )
        val plan = KeylessCheck.plan(listOf(flm), results).single()
        assertFalse(plan.down)
        assertEquals(listOf("auto"), plan.failedModelIds)
    }

    @Test
    fun providerWithoutResultsIsSkipped() {
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto"))
        assertTrue(KeylessCheck.plan(listOf(flm), emptyList()).isEmpty())
    }

    @Test
    fun discoveredModelsKeepOnlyNewFreeLookingOnes() {
        val discovered = listOf("auto-fast", "openai/gpt-5", "free-model", "auto-fast", "kilo-auto/free", "free-2", "free-3")
        val fresh = KeylessCheck.newDiscoveredModels(discovered, known = listOf("kilo-auto/free"))
        assertEquals(KeylessCheck.MAX_NEW_DISCOVERED_MODELS, fresh.size)
        assertEquals(listOf("auto-fast", "free-model", "free-2"), fresh)
        assertTrue(KeylessCheck.looksFree("auto"))
        assertFalse(KeylessCheck.looksFree("GPT-5"))
    }

    @Test
    fun mergeDropsModelsRemovedFromCatalogButKeepsDiscoveredAndUserModels() {
        val merged = KeylessCatalogMerge.merge(
            baseModels = listOf("a", "b"),
            oldModels = listOf("a", "old-catalog", "user-model"),
            discoveredModels = listOf("free-new"),
            previousBaseModels = listOf("a", "b", "old-catalog")
        )
        assertEquals(listOf("a", "b", "user-model", "free-new"), merged)
    }

    @Test
    fun firstSyncKeepsOldModels() {
        val merged = KeylessCatalogMerge.merge(
            baseModels = listOf("a"),
            oldModels = listOf("a", "my-model"),
            discoveredModels = emptyList(),
            previousBaseModels = emptyList()
        )
        assertEquals(listOf("a", "my-model"), merged)
    }

    @Test
    fun probeRulesAcceptARealAnswer() {
        val body = """{"choices":[{"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}"""
        val verdict = KeylessProbeRules.evaluate(200, body)
        assertTrue(verdict.success)
        assertEquals(KeylessFailure.NONE, verdict.failure)
    }

    @Test
    fun probeRulesRejectEmptyAnswerAndErrorFinish() {
        val empty = """{"choices":[{"message":{"role":"assistant","content":"   "},"finish_reason":"stop"}]}"""
        val emptyVerdict = KeylessProbeRules.evaluate(200, empty)
        assertFalse(emptyVerdict.success)
        assertEquals(KeylessFailure.MODEL, emptyVerdict.failure)

        val errorFinish = """{"choices":[{"message":{"role":"assistant","content":"partial"},"finish_reason":"error"}]}"""
        val errorVerdict = KeylessProbeRules.evaluate(200, errorFinish)
        assertFalse(errorVerdict.success)
        assertEquals(KeylessFailure.MODEL, errorVerdict.failure)
    }

    @Test
    fun probeRulesRejectErrorPayloadAndErrorText() {
        val payload = """{"error":{"message":"model not found"}}"""
        val payloadVerdict = KeylessProbeRules.evaluate(200, payload)
        assertFalse(payloadVerdict.success)
        assertEquals(KeylessFailure.TEMPORARY, payloadVerdict.failure)

        val text = """{"choices":[{"message":{"role":"assistant","content":"Model not found"},"finish_reason":"stop"}]}"""
        val textVerdict = KeylessProbeRules.evaluate(200, text)
        assertFalse(textVerdict.success)
        assertEquals(KeylessFailure.MODEL, textVerdict.failure)
    }

    @Test
    fun probeRulesClassifyHttpStatus() {
        val notFound = KeylessProbeRules.evaluate(404, """{"error":{"message":"no such model"}}""")
        assertFalse(notFound.success)
        assertEquals(KeylessFailure.MODEL, notFound.failure)

        val server = KeylessProbeRules.evaluate(503, "<html>down</html>")
        assertFalse(server.success)
        assertEquals(KeylessFailure.TEMPORARY, server.failure)

        val notJson = KeylessProbeRules.evaluate(200, "<html>proxy error</html>")
        assertFalse(notJson.success)
        assertEquals(KeylessFailure.TEMPORARY, notJson.failure)
    }
}
