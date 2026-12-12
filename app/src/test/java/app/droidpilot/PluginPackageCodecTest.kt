package app.droidpilot

import org.junit.Assert.*
import org.junit.Test

class PluginPackageCodecTest {
    private val manifest = PluginManifest(
        id = "com.example.reading",
        name = "Чтение",
        version = "1.0.0",
        description = "Помощник по чтению",
        author = "Сергей",
        kind = PluginKind.INSTRUCTION
    )

    @Test
    fun roundTripsManifestAndInstruction() {
        val encoded = PluginPackageCodec.encode(manifest, "Анализируй текст по пунктам.")
        val decoded = PluginPackageCodec.decode(encoded)
        assertEquals(manifest, decoded.manifest)
        assertEquals("Анализируй текст по пунктам.", decoded.instruction)
    }

    @Test
    fun rejectsUnsupportedSchemaVersion() {
        val encoded = """{"schemaVersion":99,"manifest":{},"instruction":"test"}"""
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageCodec.decode(encoded)
        }
    }

    @Test
    fun rejectsPackageWithInvalidManifest() {
        val encoded = PluginPackageCodec.encode(manifest, "test").replace("com.example.reading", "../bad")
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageCodec.decode(encoded)
        }
    }

    @Test
    fun rejectsInstructionPackageWithoutInstruction() {
        val encoded = PluginPackageCodec.encode(manifest, "test").replace("test", "")
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageCodec.decode(encoded)
        }
    }

    @Test
    fun rejectsOversizedPackage() {
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageCodec.decode(" ".repeat(PluginPackageCodec.MAX_PACKAGE_CHARS + 1))
        }
    }

    @Test
    fun rejectsRemotePluginKindsUntilRuntimeExists() {
        val remote = manifest.copy(kind = PluginKind.REMOTE_API, endpoint = "https://example.com/api")
        assertThrows(IllegalArgumentException::class.java) {
            PluginPackageCodec.encode(remote)
        }
    }
}
