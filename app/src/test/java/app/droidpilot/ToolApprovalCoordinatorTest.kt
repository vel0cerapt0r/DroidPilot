package app.droidpilot

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolApprovalCoordinatorTest {
    private class MemoryRuleStore : PermissionRuleStore {
        private val rules = mutableListOf<PermissionRule>()
        override fun read(): List<PermissionRule> = rules.toList()
        override fun save(rule: PermissionRule) {
            rules.removeAll { it.action == rule.action && it.resource == rule.resource }
            rules += rule
        }
        override fun remove(rule: PermissionRule) {
            rules.removeAll { it.action == rule.action && it.resource == rule.resource }
        }
    }

    @Test
    fun removingSavedRuleRevokesOnlyThatToolAndResourcePermission() {
        val store = MemoryRuleStore()
        val first = PermissionRule("file.create", "reports/*", PermissionEffect.ALLOW)
        val second = PermissionRule("python.execute", "python/workspace", PermissionEffect.DENY)
        store.save(first)
        store.save(second)

        store.remove(first)

        assertEquals(listOf(second), store.read())
    }

    @Test
    fun approvalIsRequestedBeforeFirstExecution() {
        val store = MemoryRuleStore()
        lateinit var coordinator: ToolApprovalCoordinator
        var shown: ToolApprovalRequest? = null
        coordinator = ToolApprovalCoordinator(store) { request ->
            shown = request
            coordinator.resolve(request.id, ToolApprovalChoice.ALLOW_ONCE)
        }

        assertNull(coordinator.authorize("python.execute", JsonObject()))
        assertEquals("python.execute", shown?.toolName)
        assertEquals("python/workspace", shown?.resource)
        assertTrue(store.read().isEmpty())
    }

    @Test
    fun cancellingPendingApprovalRejectsTheToolWithoutWaitingForTimeout() {
        lateinit var coordinator: ToolApprovalCoordinator
        var requestId: String? = null
        val store = MemoryRuleStore()
        coordinator = ToolApprovalCoordinator(store) { request ->
            requestId = request.id
            coordinator.cancelPending()
        }

        val result = coordinator.authorize("phone.tap", JsonObject())

        assertTrue(result.orEmpty().contains("отклонил"))
        assertTrue(requestId != null)
        assertTrue(!coordinator.resolve(requestId!!, ToolApprovalChoice.ALWAYS_ALLOW))
        assertTrue(store.read().isEmpty())
    }

    @Test
    fun alwaysAllowPersistsAndSkipsTheNextPrompt() {
        val store = MemoryRuleStore()
        lateinit var coordinator: ToolApprovalCoordinator
        var prompts = 0
        coordinator = ToolApprovalCoordinator(store) { request ->
            prompts++
            coordinator.resolve(request.id, ToolApprovalChoice.ALWAYS_ALLOW)
        }

        assertNull(coordinator.authorize("file.create", JsonObject().apply { addProperty("path", "reports/a.pdf") }))
        assertNull(coordinator.authorize("file.create", JsonObject().apply { addProperty("path", "reports/a.pdf") }))
        assertEquals(1, prompts)
        assertEquals(PermissionEffect.ALLOW, store.read().single().effect)
    }

    @Test
    fun alwaysDenyPersistsAndBlocksTheNextCall() {
        val store = MemoryRuleStore()
        lateinit var coordinator: ToolApprovalCoordinator
        var prompts = 0
        coordinator = ToolApprovalCoordinator(store) { request ->
            prompts++
            coordinator.resolve(request.id, ToolApprovalChoice.ALWAYS_DENY)
        }

        assertTrue(coordinator.authorize("phone.tap", JsonObject()).orEmpty().contains("запретил"))
        assertTrue(coordinator.authorize("phone.tap", JsonObject()).orEmpty().contains("заблокировано"))
        assertEquals(1, prompts)
        assertEquals(PermissionEffect.DENY, store.read().single().effect)
    }
}
