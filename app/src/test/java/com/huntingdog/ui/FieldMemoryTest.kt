// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.data.atlas.SurvivalGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-37 / HD-43: drafts survive configuration changes in memory, never enter
 * saved state, and are purged by lock or an explicit discard. The launch hold
 * runs once and honors reduced motion.
 */
class FieldMemoryTest {

    @Test
    fun draftsStayInMemoryUntilSavedDiscardedOrLocked() {
        val memory = FieldMemory()
        memory.journalTitle = "Mille Lacs"
        memory.journalBody = "Walleye at dusk"
        memory.pinTitle = "Secret spot"
        memory.pinLat = "46.1"
        memory.pinLon = "-93.7"
        assertTrue(memory.journalHasDraft)
        assertTrue(memory.pinHasDraft)
        assertTrue(memory.hasDraft)
    }

    @Test
    fun lockPurgesPrivateTextAndSaysWhatWasLost() {
        val memory = FieldMemory()
        memory.journalTitle = "private"
        memory.pinTitle = "private pin"
        memory.purgeOnLock()
        assertFalse(memory.hasDraft)
        assertEquals("", memory.journalTitle)
        assertEquals("", memory.pinTitle)
        assertTrue(memory.draftNotice!!.contains("discarded"))
    }

    @Test
    fun lockWithoutDraftDoesNotRaiseANotice() {
        val memory = FieldMemory()
        memory.purgeOnLock()
        assertNull(memory.draftNotice)
    }

    @Test
    fun explicitDiscardClearsOnlyThatDraft() {
        val memory = FieldMemory()
        memory.journalTitle = "journal"
        memory.pinTitle = "pin"
        memory.discardJournal()
        assertEquals("", memory.journalTitle)
        assertEquals("pin", memory.pinTitle)
        assertTrue(memory.draftNotice!!.contains("Journal"))
    }

    @Test
    fun savedDraftIsClearedWithoutANotice() {
        val memory = FieldMemory()
        memory.pinTitle = "saved"
        memory.clearPin()
        assertEquals("", memory.pinTitle)
        assertNull(memory.draftNotice)
    }

    @Test
    fun perTabScrollStateIsStableAndIndependent() {
        val memory = FieldMemory()
        val vault = memory.scrollState("Vault")
        val atlas = memory.scrollState("Atlas")
        assertSame(vault, memory.scrollState("Vault"))
        assertNotSame(vault, atlas)
    }

    @Test
    fun survivalCategoriesAccumulateAcrossFilteredLists() {
        val memory = FieldMemory()
        memory.noteSurvivalCategories(listOf(SurvivalGuide("a", "A", "FIRECRAFT", "", "", 1)))
        memory.noteSurvivalCategories(listOf(SurvivalGuide("b", "B", "WATER_ICE", "", "", 1)))
        assertEquals(listOf("FIRECRAFT", "WATER_ICE"), memory.survivalCategories)
    }

    @Test
    fun launchWaitHonorsCompletionAndReducedMotion() {
        assertTrue(shouldHoldLaunch(completed = false, reduceMotion = false))
        assertFalse(shouldHoldLaunch(completed = true, reduceMotion = false))
        assertFalse(shouldHoldLaunch(completed = false, reduceMotion = true))
        assertEquals(1400L, launchHoldMillis(reduceMotion = false))
        assertEquals(0L, launchHoldMillis(reduceMotion = true))
        assertEquals(400, launchFadeMillis(reduceMotion = false))
        assertEquals(0, launchFadeMillis(reduceMotion = true))
    }
}
