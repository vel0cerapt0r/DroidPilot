package app.droidpilot

import org.junit.Assert.assertThrows
import org.junit.Test

class GeneratedFilePolicyTest {
    @Test
    fun rejectsPathTraversalNames() {
        assertThrows(IllegalArgumentException::class.java) {
            GeneratedFilePolicy.validateName("../secret.txt")
        }
    }

    @Test
    fun rejectsEmptyAndOversizedNames() {
        assertThrows(IllegalArgumentException::class.java) { GeneratedFilePolicy.validateName(" ") }
        assertThrows(IllegalArgumentException::class.java) { GeneratedFilePolicy.validateName("x".repeat(129)) }
    }

    @Test
    fun enforcesTwentyMegabyteLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            GeneratedFilePolicy.validateSize(GeneratedFilePolicy.MAX_FILE_BYTES + 1)
        }
    }

    @Test
    fun rejectsMalformedMimeType() {
        assertThrows(IllegalArgumentException::class.java) {
            GeneratedFilePolicy.validateMimeType("not-a-mime")
        }
    }
}
