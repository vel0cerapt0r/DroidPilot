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
    fun meteredConnectionWaitsUpToThreeDays() {
        val now = 10_000_000_000L
        val day = KeylessModelReport.CHECK_INTERVAL_MS
        assertFalse(KeylessModelReport.isDue(now - 2 * day, now, unmetered = false))
        assertTrue(KeylessModelReport.isDue(now - 3 * day, now, unmetered = false))
        assertTrue(KeylessModelReport.isDue(now - 2 * day, now, unmetered = true))
        assertTrue(KeylessModelReport.isDue(null, now, unmetered = false))
    }

    @Test
    fun marksWorkingDisabledDownAndUnknownModels() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small"))
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto", "auto-2"))
        val blockrun = provider("keyless-blockrun", "BlockRun (без ключа)", listOf("nvidia/nemotron"))
        val custom = provider("custom", "Мой провайдер", listOf("m"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo, flm, blockrun, custom),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/small"), "keyless-flm" to setOf("auto")),
            downProviderIds = setOf("keyless-blockrun"),
            latencies = mapOf("keyless-kilo" to mapOf("kilo-auto/free" to 1500L))
        )
        assertEquals(5, statuses.size)
        assertEquals(
            mapOf(
                "kilo-auto/free" to KeylessModelState.WORKING,
                "kilo-auto/small" to KeylessModelState.DISABLED,
                "auto" to KeylessModelState.DISABLED,
                "auto-2" to KeylessModelState.UNKNOWN,
                "nvidia/nemotron" to KeylessModelState.PROVIDER_DOWN
            ),
            statuses.associate { it.modelId to it.state }
        )
        assertEquals(1500L, statuses.first { it.modelId == "kilo-auto/free" }.latencyMs)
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
    fun providerDownWinsOverModelFlags() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = emptyMap(),
            downProviderIds = setOf("keyless-kilo")
        )
        assertEquals(KeylessModelState.PROVIDER_DOWN, statuses.single().state)
    }

    @Test
    fun summaryIsCompactAndShowsBestModelAndCheckTime() {
        val now = 10_000_000_000L
        val hour = 60 * 60 * 1000L
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small"))
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto"))
        val vireonix = provider("keyless-vireonix", "Vireonix (без ключа)", listOf("auto"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo, flm, vireonix),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free", "kilo-auto/small")),
            failedModelIds = mapOf("keyless-flm" to setOf("auto")),
            downProviderIds = setOf("keyless-vireonix"),
            latencies = mapOf("keyless-kilo" to mapOf("kilo-auto/free" to 3200L, "kilo-auto/small" to 1200L))
        )
        val text = KeylessModelReport.summary(statuses, now - 2 * hour, now)
        assertTrue(text.contains("работают: 2 из 4"))
        assertTrue(text.contains("лучшая: Kilo Gateway · kilo-auto/small (1.2 с)"))
        assertTrue(text.contains("провайдер не отвечает: Vireonix"))
        assertTrue(text.contains("отключены: 1"))
        assertTrue(text.contains("проверено 2 ч назад"))
        assertFalse(text.contains("не проверены"))
    }

    @Test
    fun detailsListEveryModel() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free", "kilo-auto/small"))
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto", "auto-2"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo, flm),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = mapOf("keyless-flm" to setOf("auto"))
        )
        val text = KeylessModelReport.details(statuses)
        assertTrue(text.contains("Работают: Kilo Gateway · kilo-auto/free"))
        assertTrue(text.contains("Отключены: FLM · auto"))
        assertTrue(text.contains("Не проверены: Kilo Gateway · kilo-auto/small; FLM · auto-2"))
    }

    @Test
    fun summaryMentionsUnknownModelsAndReportWhenNothingWorks() {
        val flm = provider("keyless-flm", "FLM (без ключа)", listOf("auto"))
        val statuses = KeylessModelReport.build(listOf(flm), emptyMap(), emptyMap())
        val text = KeylessModelReport.summary(statuses)
        assertTrue(text.contains("рабочих бесплатных моделей сейчас нет"))
        assertTrue(text.contains("не проверены: 1"))
        assertFalse(text.contains("проверено"))
        val report = KeylessModelReport.report(statuses)
        assertTrue(report.startsWith("Ни одна бесплатная модель не ответила."))
        assertTrue(report.contains("Не проверены: FLM · auto"))
    }

    @Test
    fun reportListsWorkingModels() {
        val kilo = provider("keyless-kilo", "Kilo Gateway (без ключа)", listOf("kilo-auto/free"))
        val statuses = KeylessModelReport.build(
            providers = listOf(kilo),
            workingModelIds = mapOf("keyless-kilo" to setOf("kilo-auto/free")),
            failedModelIds = emptyMap()
        )
        val report = KeylessModelReport.report(statuses)
        assertFalse(report.startsWith("Ни одна"))
        assertTrue(report.contains("Работают: Kilo Gateway · kilo-auto/free"))
    }

    @Test
    fun agoText() {
        val now = 10_000_000_000L
        assertEquals("ещё не проверялось", KeylessModelReport.ago(null, now))
        assertEquals("только что", KeylessModelReport.ago(now - 30_000L, now))
        assertEquals("5 мин назад", KeylessModelReport.ago(now - 5 * 60_000L, now))
        assertEquals("3 ч назад", KeylessModelReport.ago(now - 3 * 3_600_000L, now))
        assertEquals("2 дн назад", KeylessModelReport.ago(now - 2 * 86_400_000L, now))
        assertEquals("только что", KeylessModelReport.ago(now + 1000L, now))
    }
}
