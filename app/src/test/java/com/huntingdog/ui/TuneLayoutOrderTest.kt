// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-20: the Tune drawer leads with the current screen's control (right after
 * the red-light toggle), offers a named path to all settings, and keeps the
 * heavy AI/diagnostics/lock editors after it.
 */
class TuneLayoutOrderTest {

    private val tabSections = mapOf(
        "Map" to TuneSectionId.MAP_DISPLAY,
        "Atlas" to TuneSectionId.ATLAS_SOURCE,
        "Survival" to TuneSectionId.SURVIVAL_GUIDES,
        "Vault" to TuneSectionId.VAULT_LOCK
    )

    @Test
    fun redLightIsFirstAndTheTabControlIsNext() {
        tabSections.forEach { (tab, section) ->
            val order = tuneSectionOrder(tab)
            assertEquals("red-light must stay at the top for $tab", TuneSectionId.RED_LIGHT, order.first())
            assertEquals("$tab must lead with its own control", section, order[1])
        }
    }

    @Test
    fun allSettingsComesBeforeTheHeavyEditors() {
        tabSections.keys.forEach { tab ->
            val order = tuneSectionOrder(tab)
            val allSettings = order.indexOf(TuneSectionId.ALL_SETTINGS)
            assertTrue(allSettings > 0)
            assertTrue(allSettings < order.indexOf(TuneSectionId.HOUND_AI))
            assertTrue(allSettings < order.indexOf(TuneSectionId.DIAGNOSTICS))
            assertTrue(allSettings < order.indexOf(TuneSectionId.APP_LOCK))
        }
    }

    @Test
    fun aiDiagnosticsAndLockAreAllPresentAfterTheTabControl() {
        tabSections.keys.forEach { tab ->
            val order = tuneSectionOrder(tab)
            val tabIndex = order.indexOf(tabSections.getValue(tab))
            assertTrue(tabIndex < order.indexOf(TuneSectionId.HOUND_AI))
            assertTrue(tabIndex < order.indexOf(TuneSectionId.DIAGNOSTICS))
            assertTrue(tabIndex < order.indexOf(TuneSectionId.APP_LOCK))
        }
    }

    @Test
    fun unknownTabStillGetsDisplayAllSettingsAndTheEditors() {
        val order = tuneSectionOrder("Unknown")
        assertEquals(TuneSectionId.RED_LIGHT, order.first())
        assertTrue(TuneSectionId.ALL_SETTINGS in order)
        assertTrue(TuneSectionId.HOUND_AI in order)
        assertTrue(TuneSectionId.DIAGNOSTICS in order)
        assertTrue(TuneSectionId.APP_LOCK in order)
        assertEquals(5, order.size)
    }
}
