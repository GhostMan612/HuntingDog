// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPreferencesTest {
    private val directory = Files.createTempDirectory("ui-preferences-test").toFile()
    @After fun clean() { directory.deleteRecursively() }

    @Test fun roundTripPreservesSettings() {
        val original = UiSettings(darkTheme = false, redLight = true, meshDisplayName = "North Stand")
        assertEquals(original, UiPreferences.decode(UiPreferences.encode(original)))
    }

    @Test fun displayNameFallsBackForBlankOrOverlongValue() {
        assertEquals(UiPreferences.DEFAULT_MESH_DISPLAY_NAME, UiPreferences.decode("meshDisplayName=\n").meshDisplayName)
        assertEquals(UiPreferences.DEFAULT_MESH_DISPLAY_NAME, UiPreferences.decode("meshDisplayName=   \n").meshDisplayName)
        assertEquals("x".repeat(UiPreferences.MAX_DISPLAY_NAME_LENGTH), UiPreferences.decode("meshDisplayName=${"x".repeat(200)}\n").meshDisplayName)
        assertEquals("North Stand", UiPreferences.decode("meshDisplayName=North Stand\n").meshDisplayName)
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

    @Test fun activityRoundTripPreservesSelection() {
        val original = UiSettings(activityId = "hunting.deer-stand")
        assertEquals(original, UiPreferences.decode(UiPreferences.encode(original)))
        val saved = UiSettings(darkTheme = false, redLight = true, activityId = "fishing.ice")
        UiPreferences.save(directory, saved)
        assertEquals(saved, UiPreferences.load(directory))
    }

    @Test fun activityBlankOrMissingDecodesToNull() {
        assertEquals(null, UiPreferences.decode("activity=\n").activityId)
        assertEquals(null, UiPreferences.decode("activity=   \n").activityId)
        assertEquals(null, UiPreferences.decode("dark=false\n").activityId)
        assertEquals(null, UiPreferences.decode(null).activityId)
    }

    @Test fun activityOverlongValueIsTruncated() {
        assertEquals("x".repeat(UiPreferences.MAX_ACTIVITY_ID_LENGTH), UiPreferences.decode("activity=${"x".repeat(200)}\n").activityId)
    }

    @Test fun saveLoadRoundTripPreservesSettings() {
        val saved = UiSettings(darkTheme = false, redLight = true)
        UiPreferences.save(directory, saved)
        assertEquals(saved, UiPreferences.load(directory))
    }

    @Test fun missingDirectoryLoadsDefaults() {
        assertEquals(UiSettings(), UiPreferences.load(File(directory, "missing")))
    }

    @Test fun corruptBaseFileFallsBackToDefaults() {
        File(directory, "ui_preferences.txt").writeBytes(byteArrayOf(0, 1, 2, 3, 0x7f))
        assertEquals(UiSettings(), UiPreferences.load(directory))
    }

    @Test fun corruptBaseFileFallsBackToBackup() {
        val first = UiSettings(darkTheme = false, redLight = false)
        val second = UiSettings(darkTheme = true, redLight = true)
        UiPreferences.save(directory, first)
        UiPreferences.save(directory, second)
        assertEquals(second, UiPreferences.load(directory))
        File(directory, "ui_preferences.txt").writeBytes(byteArrayOf(0, 1, 2, 3, 0x7f))
        assertEquals(first, UiPreferences.load(directory))
    }

    @Test fun backupOnlyRecoveryLoadsPreviousSettings() {
        val first = UiSettings(darkTheme = false, redLight = true)
        val second = UiSettings(darkTheme = true, redLight = false)
        UiPreferences.save(directory, first)
        UiPreferences.save(directory, second)
        assertTrue(File(directory, "ui_preferences.txt").delete())
        assertEquals(first, UiPreferences.load(directory))
    }

    @Test fun saveFailureThrowsInsteadOfSilentlySwallowing() {
        val notADirectory = File(directory, "not-a-directory")
        assertTrue(notADirectory.createNewFile())
        assertThrows(Exception::class.java) { UiPreferences.save(notADirectory, UiSettings()) }
    }
}
