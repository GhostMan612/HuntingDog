// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.core.map.ActivityCategory
import com.huntingdog.core.map.ActivityDefinition
import com.huntingdog.core.map.ActivityTaxonomy
import com.huntingdog.data.repoRoot
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityMapDefaultsTest {
    private val taxonomy = ActivityTaxonomy(
        version = 1,
        categories = listOf(ActivityCategory("hunting", "Hunting")),
        activities = listOf(
            ActivityDefinition("hunting.deer-stand", "Deer stand", "hunting", emptyList(), true, true, "TOPO"),
            ActivityDefinition("hunting.waterfowl", "Waterfowl", "hunting", listOf("duck"), false, true, "SATELLITE"),
            ActivityDefinition("hunting.bogus-mode", "Bogus", "hunting", emptyList(), false, true, "NOPE")
        )
    )

    @Test fun activitySelectsItsDefaultMode() {
        assertEquals(MapLayerMode.TOPO, ActivityMapDefaults.defaultLayerMode(taxonomy, "hunting.deer-stand"))
        assertEquals(MapLayerMode.SATELLITE, ActivityMapDefaults.defaultLayerMode(taxonomy, "hunting.waterfowl"))
    }

    @Test fun oldIdMigratesToCurrentActivityDefault() {
        assertEquals(MapLayerMode.SATELLITE, ActivityMapDefaults.defaultLayerMode(taxonomy, "duck"))
    }

    @Test fun unknownOrMissingActivityFallsBackToStreet() {
        assertEquals(MapLayerMode.STREET, ActivityMapDefaults.defaultLayerMode(taxonomy, "hunting.nope"))
        assertEquals(MapLayerMode.STREET, ActivityMapDefaults.defaultLayerMode(taxonomy, null))
        assertEquals(MapLayerMode.STREET, ActivityMapDefaults.defaultLayerMode(taxonomy, ""))
    }

    @Test fun unknownModeNameFallsBackToStreet() {
        assertEquals(MapLayerMode.STREET, ActivityMapDefaults.defaultLayerMode(taxonomy, "hunting.bogus-mode"))
    }

    @Test fun everyShippedActivityDefaultIsARealLayerMode() {
        val file = File(repoRoot, "app/src/main/assets/map/activities.json")
        assertTrue("Missing shipped activities.json: $file", file.isFile)
        val shipped = ActivityTaxonomy.parse(file.readText())
        val modes = MapLayerMode.entries.map { it.name }.toSet()
        for (activity in shipped.activities) {
            assertTrue(
                "Shipped activity ${activity.id} names unknown default_layer_mode ${activity.defaultLayerMode}",
                activity.defaultLayerMode in modes
            )
        }
    }
}
