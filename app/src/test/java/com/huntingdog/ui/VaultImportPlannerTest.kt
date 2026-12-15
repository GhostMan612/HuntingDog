// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.vault.TransferJournal
import com.huntingdog.core.vault.TransferPersona
import com.huntingdog.core.vault.TransferPin
import com.huntingdog.core.vault.TransferTrack
import com.huntingdog.core.vault.VaultTransferCodec
import com.huntingdog.core.vault.VaultTransferPayload
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-28: an archive is compared against the vault before anything is
 * written. Acceptance cases from the field audit: an older archive must not
 * replace an edited local journal entry without an explicit choice, a second
 * identical import is a no-op, and a 26-pin Pro archive on Free stops at the
 * Free limit instead of bypassing it.
 */
class VaultImportPlannerTest {

    private fun payload(
        pins: List<TransferPin> = emptyList(),
        tracks: List<TransferTrack> = emptyList(),
        journal: List<TransferJournal> = emptyList(),
        persona: TransferPersona? = null
    ) = VaultTransferPayload(
        formatVersion = VaultTransferCodec.FORMAT_VERSION,
        exportedAtUtc = 1_000L,
        sourceEdition = "pro",
        itemCounts = emptyMap(),
        pins = pins,
        tracks = tracks,
        journal = journal,
        persona = persona
    )

    private fun archivePin(id: String, updatedAt: Long, title: String = id, type: String = "STAND_BLIND") =
        TransferPin(
            id = id, type = type, title = title, lat = 46.0, lon = -94.5,
            visibility = "PRIVATE_VAULT", createdAtUtc = 1, updatedAtUtc = updatedAt
        )

    private fun localPin(
        id: String,
        updatedAt: Long,
        title: String = id,
        type: PinType = PinType.STAND_BLIND,
        deleted: Boolean = false
    ) = VaultPin(
        id = id, type = type, title = title, lat = 46.0, lon = -94.5,
        visibility = PinVisibility.PRIVATE_VAULT, createdAtUtc = 1,
        updatedAtUtc = updatedAt, deletedFlag = deleted
    )

    private fun archiveJournal(id: String, body: String, createdAt: Long = 50) =
        TransferJournal(id = id, title = "Wind", body = body, createdAtUtc = createdAt)

    private fun localJournal(id: String, body: String, createdAt: Long = 50) =
        JournalEntry(id = id, title = "Wind", body = body, createdAtUtc = createdAt)

    private fun archiveTrack(id: String, startedAt: Long, name: String = id) =
        TransferTrack(id = id, name = name, points = emptyList(), startedAtUtc = startedAt, visibility = "PRIVATE_VAULT")

    private fun localTrack(id: String, startedAt: Long, name: String = id) =
        BreadcrumbTrack(id = id, name = name, points = emptyList(), startedAtUtc = startedAt, visibility = PinVisibility.PRIVATE_VAULT)

    // HD-28 acceptance: older archive + edited local journal entry. The local
    // text must not be replaced by the default import, only by an explicit
    // conflict resolution.
    @Test
    fun olderArchiveNeverReplacesEditedLocalJournalByDefault() {
        val archive = payload(journal = listOf(archiveJournal("j1", "old text")))
        val plan = planVaultImport(archive, emptyList(), emptyList(), listOf(localJournal("j1", "edited locally")), 25)

        assertEquals(VaultImportStatus.CONFLICT, plan.journalStatus["j1"])
        assertTrue(plan.hasConflicts)
        assertTrue(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).journal.isEmpty())

        val explicit = plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false)
        assertEquals("old text", explicit.journal.single().body)
    }

    @Test
    fun localNewerPinIsKeptAndCounted() {
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 100)))
        val plan = planVaultImport(archive, listOf(localPin("p1", updatedAt = 200)), emptyList(), emptyList(), 25)

        assertEquals(VaultImportStatus.LOCAL_NEWER, plan.pinStatus["p1"])
        assertEquals(1, plan.keptLocalTotal)
        assertTrue(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).pins.isEmpty())
    }

    @Test
    fun archiveNewerPinIsImportedByDefault() {
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 300)))
        val plan = planVaultImport(archive, listOf(localPin("p1", updatedAt = 100)), emptyList(), emptyList(), 25)

        assertEquals(VaultImportStatus.ARCHIVE_NEWER, plan.pinStatus["p1"])
        assertEquals("p1", plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).pins.single().id)
    }

    // HD-28 acceptance: a second identical import changes nothing.
    @Test
    fun secondIdenticalImportIsANoOp() {
        val archive = payload(
            pins = listOf(archivePin("p1", updatedAt = 100)),
            tracks = listOf(archiveTrack("t1", startedAt = 10)),
            journal = listOf(archiveJournal("j1", "same"))
        )
        val plan = planVaultImport(
            archive,
            localPins = listOf(localPin("p1", updatedAt = 100)),
            localTracks = listOf(localTrack("t1", startedAt = 10)),
            localJournal = listOf(localJournal("j1", "same")),
            pinLimit = 25
        )

        assertEquals(VaultImportStatus.IDENTICAL, plan.pinStatus["p1"])
        assertEquals(VaultImportStatus.IDENTICAL, plan.trackStatus["t1"])
        assertEquals(VaultImportStatus.IDENTICAL, plan.journalStatus["j1"])
        val second = plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false)
        assertTrue(second.pins.isEmpty())
        assertTrue(second.tracks.isEmpty())
        assertTrue(second.journal.isEmpty())
    }

    // HD-28 acceptance: a 26-pin Pro archive on Free imports 25 pins, keeps
    // the 26th in the archive, and never bypasses the limit.
    @Test
    fun proArchiveOnFreeImportsUpToTheLimit() {
        val archive = payload(pins = (1..26).map { archivePin("p$it", updatedAt = 100) })
        val plan = planVaultImport(archive, emptyList(), emptyList(), emptyList(), pinLimit = 25)

        assertEquals(25, plan.pinCounts.added)
        assertEquals(1, plan.pinCounts.overPinLimit)
        assertEquals(25, plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).pins.size)
        assertEquals(25, plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).pins.size)
        assertTrue(plan.pinCounts.summaryLine().contains("over pin limit 1"))
    }

    @Test
    fun existingPinsConsumeFreeSlots() {
        val archive = payload(pins = listOf(archivePin("new-1", 100), archivePin("new-2", 100)))
        val locals = (1..24).map { localPin("local-$it", updatedAt = 1) }
        val plan = planVaultImport(archive, locals, emptyList(), emptyList(), pinLimit = 25)

        assertEquals(1, plan.pinCounts.added)
        assertEquals(1, plan.pinCounts.overPinLimit)
    }

    @Test
    fun proLimitAdmitsTheWholeArchive() {
        val archive = payload(pins = (1..26).map { archivePin("p$it", updatedAt = 100) })
        val plan = planVaultImport(archive, emptyList(), emptyList(), emptyList(), pinLimit = Int.MAX_VALUE)
        assertEquals(26, plan.pinCounts.added)
        assertEquals(0, plan.pinCounts.overPinLimit)
    }

    @Test
    fun tombstonedLocalPinIsNeverResurrected() {
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 500)))
        val plan = planVaultImport(
            archive, listOf(localPin("p1", updatedAt = 100, deleted = true)), emptyList(), emptyList(), 25
        )
        assertEquals(VaultImportStatus.LOCAL_DELETED, plan.pinStatus["p1"])
        assertTrue(plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).pins.isEmpty())
    }

    @Test
    fun secretSpotRetypeIsBlockedEvenWithPreferArchive() {
        val archive = payload(pins = listOf(archivePin("s1", updatedAt = 500, type = "TRAIL_MARKER")))
        val plan = planVaultImport(
            archive,
            listOf(localPin("s1", updatedAt = 100, type = PinType.SECRET_FISHING_SPOT)),
            emptyList(), emptyList(), 25
        )
        assertEquals(VaultImportStatus.SECRET_RETYPE, plan.pinStatus["s1"])
        assertTrue(plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).pins.isEmpty())
    }

    @Test
    fun duplicateIdsInsideTheArchiveAreSkipped() {
        val archive = payload(pins = listOf(archivePin("p1", 100, "first"), archivePin("p1", 100, "second")))
        val plan = planVaultImport(archive, emptyList(), emptyList(), emptyList(), 25)
        assertEquals(VaultImportStatus.ADD, plan.pinStatus["p1"])
        assertEquals(1, plan.pinCounts.duplicates)
        val selected = plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).pins
        assertEquals(1, selected.size)
        assertEquals("first", selected.single().title)
    }

    @Test
    fun localOnlyRecordsAreCountedAndNeverSelected() {
        val archive = payload(pins = listOf(archivePin("a1", 100)))
        val plan = planVaultImport(archive, listOf(localPin("l1", updatedAt = 1)), emptyList(), emptyList(), 25)
        assertEquals(1, plan.localOnlyPins)
        val selectedIds = plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).pins.map { it.id }
        assertEquals(listOf("a1"), selectedIds)
        assertFalse("l1" in selectedIds)
    }

    @Test
    fun personaIsRestoredOnlyWhenExplicitlyChosen() {
        val archive = payload(persona = TransferPersona("s", "i", "m"))
        val plan = planVaultImport(archive, emptyList(), emptyList(), emptyList(), 25)
        assertTrue(plan.personaAvailable)
        assertNull(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).persona)
        assertEquals("s", plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, true).persona?.soul)
    }

    @Test
    fun rollbackRestoresReplacedRecordsAndListsAddedOnes() {
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 300), archivePin("p2", updatedAt = 100)))
        val locals = listOf(localPin("p1", updatedAt = 100, title = "local title"))
        val plan = planVaultImport(archive, locals, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(archive, locals, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST)

        assertEquals(listOf("p1"), rollback.replacedLocal.pins.map { it.id })
        assertEquals("local title", rollback.replacedLocal.pins.single().title)
        assertEquals(100L, rollback.replacedLocal.pins.single().updatedAtUtc)
        assertEquals(listOf("p2"), rollback.addedPinIds)
        assertFalse(rollback.isEmpty)
    }

    @Test
    fun rollbackIncludesExplicitlyResolvedConflicts() {
        val archive = payload(journal = listOf(archiveJournal("j1", "archive text")))
        val locals = listOf(localJournal("j1", "local text"))
        val plan = planVaultImport(archive, emptyList(), emptyList(), locals, 25)

        val keepLocal = plan.rollbackFor(archive, emptyList(), emptyList(), locals, VaultImportResolution.KEEP_NEWEST)
        assertTrue(keepLocal.replacedLocal.journal.isEmpty())

        val preferArchive = plan.rollbackFor(archive, emptyList(), emptyList(), locals, VaultImportResolution.PREFER_ARCHIVE)
        assertEquals("local text", preferArchive.replacedLocal.journal.single().body)
    }
}
