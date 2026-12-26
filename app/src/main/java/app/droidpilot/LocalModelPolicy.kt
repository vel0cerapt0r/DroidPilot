package app.droidpilot

import com.google.gson.JsonParser
import java.util.Locale

data class DeviceProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val freeStorageBytes: Long,
    val cpuCores: Int,
    val supportedAbis: List<String>
) {
    val isArm64: Boolean get() = supportedAbis.any { it.equals("arm64-v8a", ignoreCase = true) }
}

data class ModelFileInfo(
    val repoId: String,
    val fileName: String,
    val sizeBytes: Long,
    val quant: String,
    val sha256: String? = null
)

data class ModelCompatibility(val compatible: Boolean, val reason: String)

/**
 * Pure rules that decide whether a GGUF file from Hugging Face can run on this device.
 * The bundled llama.cpp engine ships only arm64-v8a binaries, so other ABIs are rejected.
 */
object LocalModelPolicy {
    private const val GIB = 1024L * 1024L * 1024L
    private const val MIB = 1024L * 1024L

    fun isGgufWeightsFile(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        if (!lower.endsWith(".gguf")) return false
        if (lower.contains("mmproj")) return false
        // Multi-part models need every shard; the simple downloader handles single-file models only.
        if (Regex("-\\d{5}-of-\\d{5}\\.gguf$").containsMatchIn(lower)) return false
        return true
    }

    fun detectQuant(fileName: String): String {
        val lower = fileName.lowercase(Locale.US)
        val known = listOf(
            "iq1_s", "iq1_m", "iq2_xxs", "iq2_xs", "iq2_s", "iq2_m",
            "iq3_xxs", "iq3_xs", "iq3_s", "iq3_m", "iq4_nl", "iq4_xs",
            "q2_k", "q3_k_s", "q3_k_m", "q3_k_l", "q4_0", "q4_1", "q4_k_s", "q4_k_m",
            "q5_0", "q5_1", "q5_k_s", "q5_k_m", "q6_k", "q8_0",
            "f16", "fp16", "bf16", "f32", "fp32"
        )
        return known.firstOrNull { quant ->
            lower.contains("-$quant") || lower.contains("_$quant") || lower.contains(".$quant")
        }?.uppercase(Locale.US) ?: "GGUF"
    }

    /** Weights plus KV cache, compute buffers and runtime overhead. */
    fun estimatedRamBytes(fileSizeBytes: Long): Long =
        fileSizeBytes + maxOf(256L * MIB, fileSizeBytes / 4L)

    fun compatibility(file: ModelFileInfo, device: DeviceProfile): ModelCompatibility {
        if (!device.isArm64) {
            return ModelCompatibility(false, "Нужен процессор arm64: встроенный движок работает только на arm64-v8a")
        }
        if (file.sizeBytes <= 0) {
            return ModelCompatibility(false, "Не удалось определить размер файла")
        }
        val need = estimatedRamBytes(file.sizeBytes)
        val ramBudget = (device.totalRamBytes * 0.6).toLong()
        if (need > ramBudget) {
            return ModelCompatibility(false, "Нужно около ${formatGb(need)} ОЗУ, а безопасный лимит устройства ${formatGb(ramBudget)}")
        }
        val storageNeed = file.sizeBytes + 256L * MIB
        if (device.freeStorageBytes < storageNeed) {
            return ModelCompatibility(false, "Недостаточно свободного места: нужно ${formatGb(storageNeed)}")
        }
        return ModelCompatibility(true, "Подходит: нужно около ${formatGb(need)} ОЗУ")
    }

    fun formatGb(bytes: Long): String {
        val gb = bytes.toDouble() / GIB
        return if (gb >= 1.0) String.format(Locale.US, "%.1f ГБ", gb) else "${bytes / MIB} МБ"
    }

    /** Parses Hugging Face /api/models response into (repo id, downloads) pairs. */
    fun parseSearchResults(json: String): List<Pair<String, Long>> = runCatching {
        val array = JsonParser.parseString(json).asJsonArray
        array.mapNotNull { element ->
            val item = runCatching { element.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val id = item.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            val downloads = item.get("downloads")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
            id to downloads
        }
    }.getOrDefault(emptyList())

    /** Parses /api/models/{id}?blobs=true siblings into single-file GGUF weights. */
    fun parseModelFiles(json: String, repoId: String): List<ModelFileInfo> {
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return emptyList()
        val siblings = root.get("siblings")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return siblings.mapNotNull { element ->
            val item = runCatching { element.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val name = item.get("rfilename")?.takeUnless { it.isJsonNull }?.asString ?: return@mapNotNull null
            if (!isGgufWeightsFile(name)) return@mapNotNull null
            val lfs = item.get("lfs")?.takeIf { it.isJsonObject }?.asJsonObject
            val lfsSize = lfs?.get("size")?.takeIf { it.isJsonPrimitive }?.asLong
            val size = lfsSize
                ?: item.get("size")?.takeIf { it.isJsonPrimitive }?.asLong
                ?: 0L
            val sha256 = listOf("sha256", "oid")
                .firstNotNullOfOrNull { key ->
                    lfs?.get(key)?.takeIf { it.isJsonPrimitive }?.asString
                        ?.removePrefix("sha256:")
                        ?.lowercase()
                        ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                }
            ModelFileInfo(repoId, name, size, detectQuant(name), sha256)
        }.sortedBy { it.sizeBytes }
    }
}
