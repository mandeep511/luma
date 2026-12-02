package app.luma.core.common.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationRegistryTest {
    @Test
    fun nodesAreAddressableAndInvokeTheProductionAction() {
        var clicks = 0
        val node = AutomationRegistry.attach("dock.folders", label = "Folders", role = "tab")
        node.onClick = { clicks++ }
        node.place(10f, 20f, 110f, 80f)

        assertTrue(AutomationRegistry.click("dock.folders"))
        assertEquals(1, clicks)
        val snapshot = AutomationRegistry.snapshot()
        val found = snapshot.single { it.id == "dock.folders" }
        assertEquals("Folders", found.label)
        assertEquals("tab", found.role)
        assertEquals(4, found.boundsOrNull()!!.size)
        assertTrue(found.actionable)

        AutomationRegistry.detach(node)
        assertFalse(AutomationRegistry.click("dock.folders"))
    }

    @Test
    fun duplicateIdsPreferTheMostRecentlyPlacedVisibleInstance() {
        val cached = AutomationRegistry.attach("dock.all", label = "All")
        cached.onClick = {}
        cached.place(0f, 0f, 100f, 50f)
        val visible = AutomationRegistry.attach("dock.all", label = "All (visible)")
        visible.onClick = {}
        visible.place(10f, 500f, 110f, 550f)

        val preferred = AutomationRegistry.snapshot().single { it.id == "dock.all" }
        assertEquals("All (visible)", preferred.label)
        assertEquals(500f, preferred.boundsOrNull()!![1])

        AutomationRegistry.detach(visible)
        AutomationRegistry.detach(cached)
    }

    @Test
    fun disabledNodesAreNotInvoked() {
        var clicks = 0
        val node = AutomationRegistry.attach("viewer.edit")
        node.onClick = { clicks++ }
        node.enabled = false
        assertFalse(AutomationRegistry.click("viewer.edit"))
        assertEquals(0, clicks)
        AutomationRegistry.detach(node)
    }

    @Test
    fun eventLogIsAppendOnlyAndCanBeReadFromASequence() {
        AutomationEventLog.clear()
        AutomationEventLog.record("navigate", "viewer/42")
        AutomationEventLog.record("act", "viewer.details")
        val first = AutomationEventLog.since(0)
        assertEquals(2, first.size)
        assertEquals("navigate", first[0].type)
        assertEquals("viewer/42", first[0].message)
        val tail = AutomationEventLog.since(first[1].sequence)
        assertTrue(tail.isEmpty())
        assertNotNull(AutomationEventLog.latestSequence())
    }
}
