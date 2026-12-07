// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorsForegroundTest {
    @Test fun sensorsRunOnMapSettingsAndVault() {
        assertTrue(sensorsActiveForTab("Map", meshSheetOpen = false))
        assertTrue(sensorsActiveForTab("Settings", meshSheetOpen = false))
        // Plan A (P1#1): sensors start when the Vault tab opens, not only when the
        // Mesh sheet opens, so a cold fix has time to arrive before an SOS is made.
        assertTrue(sensorsActiveForTab("Vault", meshSheetOpen = false))
    }

    @Test fun sensorsRunWhileMeshSheetIsOpenOnAnyTab() {
        assertTrue(sensorsActiveForTab("Vault", meshSheetOpen = true))
        assertTrue(sensorsActiveForTab("Atlas", meshSheetOpen = true))
        assertTrue(sensorsActiveForTab("Survival", meshSheetOpen = true))
    }

    @Test fun sensorsStayOffOnOtherTabsWithoutSheet() {
        assertFalse(sensorsActiveForTab("Atlas", meshSheetOpen = false))
        assertFalse(sensorsActiveForTab("Survival", meshSheetOpen = false))
    }
}
