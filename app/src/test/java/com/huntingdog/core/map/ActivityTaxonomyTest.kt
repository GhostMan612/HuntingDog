// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.data.repoRoot
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityTaxonomyTest {
    private val fixture = """
        {
          "version": 1,
          "categories": [
            {"id": "hunting", "name": "Hunting"},
            {"id": "fishing", "name": "Fishing"}
          ],
          "activities": [
            {"id": "hunting.deer-stand", "name": "Deer stand", "category": "hunting",
             "old_ids": ["deerstand"], "onboarding": true, "track": true, "default_layer_mode": "TOPO"},
            {"id": "hunting.waterfowl", "name": "Waterfowl", "category": "hunting",
             "old_ids": [], "onboarding": false, "track": true, "default_layer_mode": "SATELLITE"},
            {"id": "fishing.ice", "name": "Ice fishing", "category": "fishing",
             "old_ids": [], "onboarding": false, "track": true, "default_layer_mode": "SATELLITE"}
          ]
        }
    """.trimIndent()

    private fun shippedAsset(): String {
        val file = File(repoRoot, "app/src/main/assets/map/activities.json")
        assertTrue("Missing shipped activities.json: $file", file.isFile)
        return file.readText()
    }

    @Test fun fixtureParses() {
        val taxonomy = ActivityTaxonomy.parse(fixture)
        assertEquals(1, taxonomy.version)
        assertEquals(2, taxonomy.categories.size)
        assertEquals(3, taxonomy.activities.size)
        assertEquals("TOPO", taxonomy.resolve("hunting.deer-stand")?.defaultLayerMode)
    }

    @Test fun resolveMigratesOldId() {
        val taxonomy = ActivityTaxonomy.parse(fixture)
        assertEquals("hunting.deer-stand", taxonomy.resolve("deerstand")?.id)
    }

    @Test fun resolveReturnsNullForUnknownId() {
        val taxonomy = ActivityTaxonomy.parse(fixture)
        assertNull(taxonomy.resolve("hunting.nope"))
        assertNull(taxonomy.resolve(""))
    }

    @Test fun onboardingActivitiesAreOnlyTheFlaggedOnes() {
        val taxonomy = ActivityTaxonomy.parse(fixture)
        assertEquals(listOf("hunting.deer-stand"), taxonomy.onboardingActivities().map { it.id })
    }

    @Test fun rejectsWrongVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("\"version\": 1", "\"version\": 2"))
        }
    }

    @Test fun rejectsDuplicateActivityId() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("\"fishing.ice\"", "\"hunting.deer-stand\""))
        }
    }

    @Test fun rejectsUnknownCategory() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("\"category\": \"fishing\"", "\"category\": \"boating\""))
        }
    }

    @Test fun rejectsNonDottedActivityId() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("\"hunting.deer-stand\"", "\"deer-stand\""))
        }
    }

    @Test fun rejectsOldIdCollidingWithCurrentId() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("[\"deerstand\"]", "[\"hunting.waterfowl\"]"))
        }
    }

    @Test fun rejectsOldIdClaimedTwice() {
        // trimIndent() leaves 4 spaces before each {"id": ...} line in the
        // fixture, so the pattern below uses exactly that spacing.
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(
                fixture.replace(
                    "\"old_ids\": [], \"onboarding\": false, \"track\": true, \"default_layer_mode\": \"SATELLITE\"},\n    {\"id\": \"fishing.ice\"",
                    "\"old_ids\": [\"deerstand\"], \"onboarding\": false, \"track\": true, \"default_layer_mode\": \"SATELLITE\"},\n    {\"id\": \"fishing.ice\""
                )
            )
        }
    }

    @Test fun rejectsBlankActivityName() {
        assertThrows(IllegalArgumentException::class.java) {
            ActivityTaxonomy.parse(fixture.replace("\"Ice fishing\"", "\"\""))
        }
    }

    @Test fun rejectsMissingDefaultLayerMode() {
        assertThrows(Exception::class.java) {
            ActivityTaxonomy.parse(fixture.replaceFirst(", \"default_layer_mode\": \"SATELLITE\"}", "}"))
        }
    }

    @Test fun shippedAssetParsesWithTwelveHuntingScopedActivities() {
        val taxonomy = ActivityTaxonomy.parse(shippedAsset())
        assertEquals(1, taxonomy.version)
        assertEquals(5, taxonomy.categories.size)
        assertEquals(12, taxonomy.activities.size)
        assertEquals(
            listOf("fishing", "hunting", "outdoors", "scouting", "trapping"),
            taxonomy.categories.map { it.id }.sorted()
        )
        assertEquals(5, taxonomy.onboardingActivities().size)
        assertTrue("Every shipped activity must be trackable", taxonomy.activities.all { it.track })
        assertTrue(
            "Every shipped activity id must be dotted",
            taxonomy.activities.all { it.id.contains('.') }
        )
        assertEquals(
            "No activity may default to STREET or OFFLINE in v1: STREET serves no " +
                "HuntingDog activity better than TOPO/SATELLITE, and OFFLINE needs an " +
                "installed pack, so it must never be a first-run default",
            emptySet<String>(),
            taxonomy.activities.map { it.defaultLayerMode }.filter { it !in setOf("TOPO", "SATELLITE") }.toSet()
        )
    }

    @Test fun shippedAssetOldIdsAreEmptyInV1() {
        val taxonomy = ActivityTaxonomy.parse(shippedAsset())
        assertTrue(
            "v1 is a fresh taxonomy with no renames yet; old_ids exists so a future " +
                "rename has somewhere to go",
            taxonomy.activities.all { it.oldIds.isEmpty() }
        )
    }
}
