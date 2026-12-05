// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.R
import com.huntingdog.data.vault.PinType

object PinIconCatalog {
    fun drawableFor(type: PinType): Int = when (type) {
        PinType.TRAIL_CAM -> R.drawable.ic_pin_trail_cam
        PinType.STAND_BLIND -> R.drawable.ic_pin_stand_blind
        PinType.TRAP -> R.drawable.ic_pin_trap
        PinType.SECRET_FISHING_SPOT -> R.drawable.ic_pin_secret_fishing
        PinType.BLOOD_TRAIL -> R.drawable.ic_pin_scout
        PinType.TRAIL_MARKER -> R.drawable.ic_pin_compass
        PinType.CAMP -> R.drawable.ic_pin_camp
        PinType.WATER_SOURCE -> R.drawable.ic_pin_water
        PinType.HAZARD -> R.drawable.ic_pin_compass
    }

    fun symbolImageId(type: PinType): String = "pin-${type.name.lowercase()}"

    val referencedDrawables: Set<Int>
        get() = PinType.entries.map(::drawableFor).toSet()
}
