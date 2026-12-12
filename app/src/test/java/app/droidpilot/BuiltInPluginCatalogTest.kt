package app.droidpilot

import org.junit.Assert.*
import org.junit.Test

class BuiltInPluginCatalogTest {
    @Test
    fun providesFiveDistinctBuiltInIntegrations() {
        val plugins = BuiltInPluginCatalog.all
        assertEquals(5, plugins.size)
        assertEquals(
            setOf(PluginIntegration.CALENDAR, PluginIntegration.CONTACTS, PluginIntegration.EMAIL,
                PluginIntegration.DOCUMENTS, PluginIntegration.GITHUB),
            plugins.mapNotNull { it.integration }.toSet()
        )
        assertTrue(plugins.all { it.kind == PluginKind.BUILTIN })
    }

    @Test
    fun eachBuiltInPluginDeclaresRequiredCapabilities() {
        val plugins = BuiltInPluginCatalog.all.associateBy { it.integration }
        assertTrue(PluginPermission.CALENDAR_READ in plugins[PluginIntegration.CALENDAR]!!.requestedPermissions)
        assertTrue(PluginPermission.CONTACTS_READ in plugins[PluginIntegration.CONTACTS]!!.requestedPermissions)
        assertTrue(PluginPermission.NETWORK in plugins[PluginIntegration.EMAIL]!!.requestedPermissions)
        assertTrue(PluginPermission.FILES in plugins[PluginIntegration.DOCUMENTS]!!.requestedPermissions)
        assertTrue(PluginPermission.NETWORK in plugins[PluginIntegration.GITHUB]!!.requestedPermissions)
    }
}
