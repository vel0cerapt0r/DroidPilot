package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelPolicyTest {
    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    private fun device(
        ramGb: Long = 8,
        freeGb: Long = 64,
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a")
    ) = DeviceProfile(
        totalRamBytes = ramGb * gib,
        availableRamBytes = ramGb * gib / 2,
        freeStorageBytes = freeGb * gib,
        cpuCores = 8,
        supportedAbis = abis
    )

    private fun file(sizeMb: Long, name: String = "model-q4_k_m.gguf") =
        ModelFileInfo("Qwen/Qwen2.5-0.5B-Instruct-GGUF", name, sizeMb * mib, LocalModelPolicy.detectQuant(name))

    @Test
    fun smallQuantizedModelFitsArm64Phone() {
        val result = LocalModelPolicy.compatibility(file(470), device())
        assertTrue(result.compatible)
        assertTrue(result.reason.contains("Подходит"))
    }

    @Test
    fun modelRejectedWhenItNeedsMoreRamThanDeviceBudget() {
        val result = LocalModelPolicy.compatibility(file(1500), device(ramGb = 2))
        assertFalse(result.compatible)
        assertTrue(result.reason.contains("ОЗУ"))
    }

    @Test
    fun modelRejectedOnNonArm64Device() {
        val result = LocalModelPolicy.compatibility(file(470), device(abis = listOf("x86_64")))
        assertFalse(result.compatible)
        assertTrue(result.reason.contains("arm64"))
    }

    @Test
    fun modelRejectedWhenStorageIsTooSmall() {
        val result = LocalModelPolicy.compatibility(file(2000), device(freeGb = 2))
        assertFalse(result.compatible)
        assertTrue(result.reason.contains("места"))
    }

    @Test
    fun estimatedRamAddsRuntimeOverhead() {
        val small = LocalModelPolicy.estimatedRamBytes(100 * mib)
        assertTrue(small >= 100 * mib + 256 * mib)
        val large = LocalModelPolicy.estimatedRamBytes(4000 * mib)
        assertTrue(large >= 5000 * mib)
    }

    @Test
    fun detectsQuantizationFromFileName() {
        assertEquals("Q4_K_M", LocalModelPolicy.detectQuant("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
        assertEquals("Q8_0", LocalModelPolicy.detectQuant("model-Q8_0.gguf"))
        assertEquals("FP16", LocalModelPolicy.detectQuant("model-fp16.gguf"))
        assertEquals("GGUF", LocalModelPolicy.detectQuant("model.gguf"))
    }

    @Test
    fun onlySingleFileGgufWeightsAreAccepted() {
        assertTrue(LocalModelPolicy.isGgufWeightsFile("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
        assertTrue(LocalModelPolicy.isGgufWeightsFile("sub dir/model.gguf"))
        assertFalse(LocalModelPolicy.isGgufWeightsFile("README.md"))
        assertFalse(LocalModelPolicy.isGgufWeightsFile("mmproj-model-f16.gguf"))
        assertFalse(LocalModelPolicy.isGgufWeightsFile("model-00001-of-00002.gguf"))
    }

    @Test
    fun parsesHuggingFaceSearchResults() {
        val json = """[{"id":"Qwen/Qwen2.5-0.5B-Instruct-GGUF","downloads":1000},{"name":"no-id"}]"""
        assertEquals(listOf("Qwen/Qwen2.5-0.5B-Instruct-GGUF" to 1000L), LocalModelPolicy.parseSearchResults(json))
        assertTrue(LocalModelPolicy.parseSearchResults("not json").isEmpty())
    }

    @Test
    fun parsesHuggingFaceModelFilesWithSizes() {
        val json = """{
            "siblings": [
                {"rfilename": "README.md", "size": 100},
                {"rfilename": "qwen-q4_k_m.gguf", "size": 123, "lfs": {"size": 491400032}},
                {"rfilename": "qwen-q8_0.gguf", "size": 675710816},
                {"rfilename": "mmproj-f16.gguf", "size": 1000}
            ]
        }"""
        val files = LocalModelPolicy.parseModelFiles(json, "Qwen/Qwen2.5-0.5B-Instruct-GGUF")
        assertEquals(2, files.size)
        assertEquals("qwen-q4_k_m.gguf", files[0].fileName)
        assertEquals(491400032L, files[0].sizeBytes)
        assertEquals("Q4_K_M", files[0].quant)
        assertEquals("Q8_0", files[1].quant)
    }
}
