// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-35: the size and role contract for custom Cyberdeck controls is pinned
 * here so a future restyle cannot quietly shrink the touch target or drop the
 * button role.
 */
class CyberdeckControlContractTest {

    @Test fun minimumLayoutSpaceMeetsThe48DpTouchTarget() {
        assertTrue(
            "Cyberdeck controls must reserve at least 48 dp, was $CYBERDECK_MIN_TOUCH_SIZE",
            CYBERDECK_MIN_TOUCH_SIZE >= 48.dp
        )
    }

    @Test fun iconGlyphIsIndependentOfTheTouchTarget() {
        assertTrue(
            "Icon glyph $CYBERDECK_ICON_SIZE must stay smaller than the $CYBERDECK_MIN_TOUCH_SIZE target",
            CYBERDECK_ICON_SIZE < CYBERDECK_MIN_TOUCH_SIZE
        )
    }

    @Test fun controlsDefaultToTheButtonRole() {
        assertEquals(Role.Button, CYBERDECK_BUTTON_ROLE)
    }
}
