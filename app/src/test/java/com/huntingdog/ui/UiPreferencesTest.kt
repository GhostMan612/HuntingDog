// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPreferencesTest {
    @Test fun roundTripPreservesSettings() {
        val original = UiSettings(darkTheme = false, redLight = true)
        assertEquals(original, UiPreferences.decode(UiPreferences.encode(original)))
    }

    @Test fun defaultsApplyForMissingOrMalformedContent() {
        assertEquals(UiSettings(), UiPreferences.decode(null))
        assertEquals(UiSettings(), UiPreferences.decode(""))
        assertEquals(UiSettings(), UiPreferences.decode("dark=banana\nredLight=\nunknown=1\n"))
        assertTrue(UiPreferences.decode("dark=false").darkTheme.not())
        assertFalse(UiPreferences.decode("redLight=true").redLight.not())
    }

    @Test fun partialContentKeepsOtherDefaults() {
        val decoded = UiPreferences.decode("dark=false\n")
        assertFalse(decoded.darkTheme)
        assertFalse(decoded.redLight)
    }
}
