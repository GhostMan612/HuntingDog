// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.atlas.SurvivalCategories
import com.huntingdog.data.atlas.SurvivalGuide
import org.junit.Assert.assertEquals
import org.junit.Test

class SurvivalCategoriesTest {
    private fun guide(id: String, category: String) =
        SurvivalGuide(id, "Title $id", category, "1. Step", "Warning", 2)

    private val guides = listOf(
        guide("a", "FIRECRAFT"),
        guide("b", "SHELTER_COLD"),
        guide("c", "FIRECRAFT"),
        guide("d", "WATER_ICE")
    )

    @Test fun optionsListAllFirstThenSortedDistinctCategories() {
        assertEquals(
            listOf("All categories", "FIRECRAFT", "SHELTER_COLD", "WATER_ICE"),
            SurvivalCategories.options(guides)
        )
    }

    @Test fun filterReturnsAllOrCategorySubset() {
        assertEquals(guides, SurvivalCategories.filter(guides, SurvivalCategories.ALL))
        assertEquals(listOf("a", "c"), SurvivalCategories.filter(guides, "FIRECRAFT").map { it.id })
        assertEquals(emptyList<SurvivalGuide>(), SurvivalCategories.filter(guides, "CAMPCRAFT"))
    }
}
