// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.atlas.ReferenceRegulation
import com.huntingdog.data.atlas.ReferenceSearch
import com.huntingdog.data.atlas.SurvivalCategories
import com.huntingdog.data.atlas.SurvivalGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-38 / HD-39: offline search finds a land name, a waterbody and nothing for
 * an unknown term; a retained category never vanishes from the menu.
 */
class AtlasReferenceSearchTest {
    private val regulation = ReferenceRegulation(
        id = "walleye-mille-lacs",
        title = "Walleye / Mille Lacs",
        scope = "Mille Lacs Lake",
        limits = "2 fish",
        notes = "Slot limit applies",
        sourceUrl = "https://www.dnr.state.mn.us/example",
        effectiveFrom = "2026-01-01",
        effectiveTo = "2026-12-31",
        verificationStatus = "UNVERIFIED"
    )
    private val land = PublicLand(
        "land-1", "Snake River State Forest", "MN DNR",
        "Access off County Road 9", 46.0, -93.0
    )
    private val guide = SurvivalGuide("g1", "Fire", "FIRECRAFT", "steps", "warning", 1)

    @Test
    fun emptyQueryKeepsEverything() {
        assertEquals(listOf(regulation), ReferenceSearch.regulations(listOf(regulation), "  "))
        assertEquals(listOf(land), ReferenceSearch.lands(listOf(land), ""))
    }

    @Test
    fun landNameAndWaterbodyAreFindable() {
        assertEquals(1, ReferenceSearch.lands(listOf(land), "snake river").size)
        assertEquals(1, ReferenceSearch.regulations(listOf(regulation), "mille lacs").size)
    }

    @Test
    fun unknownTermMatchesNothing() {
        assertTrue(ReferenceSearch.regulations(listOf(regulation), "zebra mussel unknown").isEmpty())
        assertTrue(ReferenceSearch.lands(listOf(land), "unknown").isEmpty())
    }

    @Test
    fun allTermsMustMatch() {
        assertEquals(1, ReferenceSearch.regulations(listOf(regulation), "walleye slot").size)
        assertTrue(ReferenceSearch.regulations(listOf(regulation), "walleye pheasant").isEmpty())
    }

    @Test
    fun retainedCategoryStaysInTheMenu() {
        assertEquals(listOf("All categories", "FIRECRAFT"), SurvivalCategories.options(listOf(guide)))
        assertEquals(
            listOf("All categories", "FIRECRAFT", "SHELTER_COLD"),
            SurvivalCategories.options(listOf(guide), retained = "SHELTER_COLD")
        )
        // A category that is still present is not duplicated.
        assertEquals(
            listOf("All categories", "FIRECRAFT"),
            SurvivalCategories.options(listOf(guide), retained = "FIRECRAFT")
        )
    }

    @Test
    fun accumulatedCategoriesKeepTheMenuStable() {
        assertEquals(
            listOf("All categories", "FIRECRAFT", "WATER_ICE"),
            SurvivalCategories.menu(listOf("WATER_ICE", "FIRECRAFT", "FIRECRAFT"))
        )
        assertEquals(
            listOf("All categories", "FIRECRAFT", "SHELTER_COLD"),
            SurvivalCategories.menu(listOf("FIRECRAFT"), retained = "SHELTER_COLD")
        )
    }
}
