package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeylessModelReportTest {
    private fun provider(id: String, name: String, models: List<String>) = ProviderConfig(
        id = id,
        name = name,
        baseUrl = "https://example.test/v1",
        modelId = models.first(),
        modelIds = models
    )

    @Test
    fun checkIsDueOnceADay() {
        val now = 10_000_000_000L
        val day = KeylessModelReport.CHECK_INTERVAL_MS
        assertTrue(KeylessModelReport.isDue(null, now))
        assertTrue(KeylessModelReport.isDue(0L, now))
        assertTrue(KeylessModelReport.isDue(now - day, now))
        assertFalse(KeylessModelReport.isDue(now - day + 1L, now))
        assertFalse(KeylessModelReport.isDue(now, now))
        assertTrue(KeylessModelReport.isDue(now + 1000L, now))
    }

    @Test
    fun marksWorkingDisabledAndUnknownModels() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small"))
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto", "auto-2"))
        val custom = provider("custom", "Мой провайдер", listOf("m"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo, flm, custom),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/small"), "keyless-flm" to setOf("auto"))
        )
        assertEquals(4, statuses.size)
        assertEquals(
            mapOf(
                "kilo-auto/free" to KeylessModelState.WORKING,
                "kilo-auto/small" to KeylessModelState.DISABLED,
                "auto" to KeylessModelState.DISABLED,
                "auto-2" to KeylessModelState.UNKNOWN
            ),
            statuses.associate { it.modelId to it.state }
        )
        assertTrue(statuses.none { it.providerId == "custom" })
    }

    @Test
    fun failureWinsOverWorkingFlag() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free"))
        )
        assertEquals(KeylessModelState.DISABLED, statuses.single().state)
    }

    @Test
    fun summaryListsWorkingAndDisabledModels() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small"))
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo, flm),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free", "kilo-auto/small")),
            failedModelIds = mapOf("keyless-flm" to setOf("auto"))
        )
        val text = KeylessModelReport.summary(statuses)
        assertTrue(text.contains("работают: Kilo Gateway · kilo-auto/free; Kilo Gateway · kilo-auto/small"))
        assertTrue(text.contains("отключены: FLM · auto"))
        assertFalse(text.contains("не проверены"))
    }

    @Test
    fun summaryMentionsUnknownModels() {
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto"))
        val statuses = KeylessModelReport.build(listOf(flm), emptyMap(), emptyMap())
        val text = KeylessModelReport.summary(statuses)
        assertTrue(text.contains("рабочих бесплатных моделей сейчас нет"))
        assertTrue(text.contains("отключённых нет"))
        assertTrue(text.contains("не проверены: 1"))
    }
}
