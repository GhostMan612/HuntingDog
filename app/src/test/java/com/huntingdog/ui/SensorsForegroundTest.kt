// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorsForegroundTest {
    @Test fun sensorsRunOnMapAndSettings() {
        assertTrue(sensorsActiveForTab("Map", meshSheetOpen = false))
        assertTrue(sensorsActiveForTab("Settings", meshSheetOpen = false))
    }

    @Test fun sensorsRunWhileMeshSheetIsOpenOnAnyTab() {
        assertTrue(sensorsActiveForTab("Vault", meshSheetOpen = true))
        assertTrue(sensorsActiveForTab("Atlas", meshSheetOpen = true))
        assertTrue(sensorsActiveForTab("Survival", meshSheetOpen = true))
    }

    @Test fun sensorsStayOffOnOtherTabsWithoutSheet() {
        assertFalse(sensorsActiveForTab("Vault", meshSheetOpen = false))
        assertFalse(sensorsActiveForTab("Atlas", meshSheetOpen = false))
        assertFalse(sensorsActiveForTab("Survival", meshSheetOpen = false))
    }
}
