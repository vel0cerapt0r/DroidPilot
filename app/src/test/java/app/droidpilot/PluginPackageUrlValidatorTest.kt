package app.droidpilot

import org.junit.Assert.*
import org.junit.Test

class PluginPackageUrlValidatorTest {
    @Test
    fun acceptsHttpsPackageUrl() {
        assertTrue(PluginPackageUrlValidator.validate("https://example.com/plugins/reader.json"))
    }

    @Test
    fun rejectsPlainHttp() {
        assertFalse(PluginPackageUrlValidator.validate("http://example.com/plugin.json"))
    }

    @Test
    fun rejectsCredentialsInUrl() {
        assertFalse(PluginPackageUrlValidator.validate("https://user:pass@example.com/plugin.json"))
    }

    @Test
    fun rejectsMissingHostAndUnsupportedSchemes() {
        assertFalse(PluginPackageUrlValidator.validate("https:///plugin.json"))
        assertFalse(PluginPackageUrlValidator.validate("file:///sdcard/plugin.json"))
    }

    @Test
    fun rejectsFragments() {
        assertFalse(PluginPackageUrlValidator.validate("https://example.com/plugin.json#section"))
    }
}
