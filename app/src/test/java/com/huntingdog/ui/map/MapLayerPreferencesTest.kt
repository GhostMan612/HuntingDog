// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * HD-06: the explicit layer choice must survive MapScreen leaving
 * composition, so it is stored outside the composition. These tests exercise
 * the store with an in-memory key/value map (SharedPreferences is only the
 * Android-backed implementation of the same read/write lambdas).
 */
class MapLayerPreferencesTest {
    private val store = mutableMapOf<String, String>()
    private val preferences = MapLayerPreferences(
        read = { key -> store[key] },
        write = { key, value -> if (value == null) store.remove(key) else store[key] = value }
    )

    @Test fun explicitOfflineChoiceRoundTrips() {
        preferences.saveLayerMode("hunting.deer-stand", MapLayerMode.OFFLINE)
        assertEquals(MapLayerMode.OFFLINE, preferences.layerMode("hunting.deer-stand"))
    }

    @Test fun choiceIsScopedToItsActivity() {
        preferences.saveLayerMode("hunting.deer-stand", MapLayerMode.OFFLINE)
        assertNull(preferences.layerMode("hunting.waterfowl"))
        assertNull(preferences.layerMode(null))
    }

    @Test fun missingOrCorruptChoiceFallsBackToActivityDefault() {
        assertNull(preferences.layerMode(null))
        store[MapLayerPreferences.layerModeKey(null)] = "NOT_A_LAYER"
        assertNull(preferences.layerMode(null))
    }

    @Test fun everyLayerModeRoundTrips() {
        for (mode in MapLayerMode.entries) {
            preferences.saveLayerMode(null, mode)
            assertEquals(mode, preferences.layerMode(null))
        }
    }

    @Test fun packSelectionRoundTripsAndClears() {
        assertNull(preferences.packId())
        preferences.savePackId("pack-a")
        assertEquals("pack-a", preferences.packId())
        preferences.savePackId(null)
        assertNull(preferences.packId())
        preferences.savePackId("   ")
        assertNull(preferences.packId())
    }

    @Test fun activityKeysDoNotCollide() {
        assertNotEquals(
            MapLayerPreferences.layerModeKey(null),
            MapLayerPreferences.layerModeKey("hunting.deer-stand")
        )
    }
}
