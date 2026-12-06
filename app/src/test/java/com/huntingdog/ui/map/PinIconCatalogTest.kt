// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.R
import com.huntingdog.data.vault.PinType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinIconCatalogTest {
    @Test fun everyPinTypeHasABundledIcon() {
        PinType.entries.forEach { type ->
            assertTrue(type.name, PinIconCatalog.drawableFor(type) != 0)
        }
        assertEquals(8, PinType.entries.map(PinIconCatalog::drawableFor).toSet().size)
    }

    @Test fun catalogCoversTheBundledTacticalPinArt() {
        val expected = setOf(
            R.drawable.ic_pin_trail_cam,
            R.drawable.ic_pin_stand_blind,
            R.drawable.ic_pin_trap,
            R.drawable.ic_pin_secret_fishing,
            R.drawable.ic_pin_compass,
            R.drawable.ic_pin_camp,
            R.drawable.ic_pin_water,
            R.drawable.ic_pin_scout
        )
        assertEquals(expected, PinType.entries.map(PinIconCatalog::drawableFor).toSet())
    }

    @Test fun symbolIdsAreStableAndDistinct() {
        val ids = PinType.entries.map(PinIconCatalog::symbolImageId)
        assertEquals(PinType.entries.size, ids.distinct().size)
        assertEquals("pin-trail_cam", PinIconCatalog.symbolImageId(PinType.TRAIL_CAM))
        assertEquals("pin-secret_fishing_spot", PinIconCatalog.symbolImageId(PinType.SECRET_FISHING_SPOT))
    }
}
