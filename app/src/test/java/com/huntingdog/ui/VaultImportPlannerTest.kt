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
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-28: an archive is compared against the vault before anything is
 * written. Acceptance cases from the field audit: an older archive must not
 * replace an edited local journal entry without an explicit choice, a second
 * identical import is a no-op, and a 26-pin Pro archive on Free stops at the
 * Free limit instead of bypassing it. Follow-up cases: conflicts resolve one
 * record at a time (default keep local), a newer local record is never
 * replaced, and the rollback payload survives a simulated process death.
 * Per-record undo cases: interim edits to untouched records survive, records
 * edited since the import are kept instead of overwritten/removed, and the
 * sealed undo still plans correctly after a simulated restart.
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

    // HD-28 acceptance: per-record resolution. Each conflict is kept or
    // replaced on its own, the default is keep local, and the preview counts
    // follow the toggles.
    @Test
    fun perRecordChoicesKeepOrReplaceEachConflict() {
        val archive = payload(
            pins = listOf(
                archivePin("p1", 100, "archive one"),
                archivePin("p2", 100, "archive two"),
                archivePin("p3", 100, "new")
            ),
            tracks = listOf(archiveTrack("t1", 10, "archive track")),
            journal = listOf(archiveJournal("j1", "archive text"))
        )
        val localPins = listOf(localPin("p1", 100, "local one"), localPin("p2", 100, "local two"))
        val localTracks = listOf(localTrack("t1", 10, "local track"))
        val localJournal = listOf(localJournal("j1", "local text"))
        val plan = planVaultImport(archive, localPins, localTracks, localJournal, 25)

        assertEquals(4, plan.conflicts.size)
        assertEquals(4, plan.conflictTotal)
        assertEquals(
            setOf("p1", "p2", "t1", "j1"),
            plan.conflicts.map { it.id }.toSet()
        )
        val untouched = plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false)
        assertEquals(listOf("p3"), untouched.pins.map { it.id })
        assertTrue(untouched.tracks.isEmpty())
        assertTrue(untouched.journal.isEmpty())

        val chosen = VaultImportReplaceChoices(pins = setOf("p1"), tracks = setOf("t1"))
        val selected = plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false, chosen)
        assertEquals(listOf("p1", "p3"), selected.pins.map { it.id })
        assertEquals(listOf("t1"), selected.tracks.map { it.id })
        assertTrue(selected.journal.isEmpty())

        val counts = plan.countsWith(chosen)
        assertEquals(2, counts.conflictsReplaced)
        assertEquals(1, counts.pins.conflicts)
        assertEquals(1, counts.pins.conflictsReplaced)
        assertEquals(0, counts.tracks.conflicts)
        assertEquals(1, counts.tracks.conflictsReplaced)
        assertEquals(1, counts.journal.conflicts)
        // Two local pins + one added pin; replacing an existing id takes no slot.
        assertEquals(3, plan.pinsAfterImport(chosen))

        val toggledBack = chosen.toggled(VaultImportRecordKind.PIN, "p1")
        assertFalse(toggledBack.isReplaced(VaultImportRecordKind.PIN, "p1"))
        assertTrue(toggledBack.isReplaced(VaultImportRecordKind.TRACK, "t1"))

        val rollback = plan.rollbackFor(
            archive, localPins, localTracks, localJournal, VaultImportResolution.KEEP_NEWEST, chosen
        )
        assertEquals(listOf("p1"), rollback.replacedLocal.pins.map { it.id })
        assertEquals("local one", rollback.replacedLocal.pins.single().title)
        assertEquals(listOf("t1"), rollback.replacedLocal.tracks.map { it.id })
        assertTrue(rollback.replacedLocal.journal.isEmpty())
        assertEquals(listOf("p3"), rollback.addedPinIds)
        assertTrue(rollback.addedTrackIds.isEmpty())
    }

    // HD-28 acceptance: a newer local record is never replaced - not by the
    // default, not by the global replace, and not by a per-record id (choices
    // only resolve conflicts).
    @Test
    fun newerLocalRecordIsNeverReplacedWithoutAnExplicitConflictChoice() {
        val archive = payload(
            pins = listOf(archivePin("p1", 100)),
            journal = listOf(archiveJournal("j1", "archive text", createdAt = 100))
        )
        val localPins = listOf(localPin("p1", 200, "edited local"))
        val localJournal = listOf(localJournal("j1", "edited local", createdAt = 200))
        val plan = planVaultImport(archive, localPins, emptyList(), localJournal, 25)

        assertEquals(VaultImportStatus.LOCAL_NEWER, plan.pinStatus["p1"])
        assertEquals(VaultImportStatus.LOCAL_NEWER, plan.journalStatus["j1"])
        assertTrue(plan.conflicts.isEmpty())
        assertTrue(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false).pins.isEmpty())
        assertTrue(plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).pins.isEmpty())
        assertTrue(plan.importPayload(archive, VaultImportResolution.PREFER_ARCHIVE, false).journal.isEmpty())

        val forced = VaultImportReplaceChoices(pins = setOf("p1"), journal = setOf("j1"))
        assertTrue(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false, forced).pins.isEmpty())
        assertTrue(plan.importPayload(archive, VaultImportResolution.KEEP_NEWEST, false, forced).journal.isEmpty())
        val rollback = plan.rollbackFor(
            archive, localPins, emptyList(), localJournal, VaultImportResolution.PREFER_ARCHIVE, forced
        )
        assertTrue(rollback.isEmpty)
    }

    // HD-28 acceptance: the rollback payload is sealed to a store, survives a
    // simulated process death (only the stored bytes are re-used), and is
    // cleared after use or when a later import supersedes it.
    @Test
    fun rollbackPayloadSurvivesSimulatedProcessDeath() {
        val storage = MemoryUndoStorage()
        val key = ByteArray(32) { (it + 1).toByte() }
        val archive = payload(pins = listOf(archivePin("p1", 300, "archive p1"), archivePin("p2", 100)))
        val beforeImport = listOf(localPin("p1", 100, "local p1"))
        val plan = planVaultImport(archive, beforeImport, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(
            archive, beforeImport, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST
        )
        assertEquals(listOf("p1"), rollback.replacedLocal.pins.map { it.id })
        assertEquals(listOf("p2"), rollback.addedPinIds)

        // Process 1 saves the rollback; the vault now holds the imported state.
        VaultImportUndoJournal(storage) { key.copyOf() }.save(rollback)
        val afterImport = listOf(localPin("p1", 300, "archive p1"), localPin("p2", 100))
        assertFalse(String(storage.bytes!!, Charsets.UTF_8).contains("local p1"))

        // Process death: every object except the store is gone, then a new
        // journal is created over the same store.
        val restored = requireNotNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())
        assertEquals(listOf("p1"), restored.replacedLocal.pins.map { it.id })
        assertEquals("local p1", restored.replacedLocal.pins.single().title)
        assertEquals(100L, restored.replacedLocal.pins.single().updatedAtUtc)
        assertEquals(listOf("p2"), restored.addedPinIds)

        // Applying the restored undo returns the vault to its pre-import state.
        val pinsAfterUndo = afterImport
            .filterNot { it.id in restored.addedPinIds }
            .map { pin ->
                val localCopy = restored.replacedLocal.pins.firstOrNull { it.id == pin.id }
                if (localCopy == null) pin
                else pin.copy(title = localCopy.title, updatedAtUtc = localCopy.updatedAtUtc)
            }
        assertEquals(listOf("p1"), pinsAfterUndo.map { it.id })
        assertEquals("local p1", pinsAfterUndo.single().title)
        assertEquals(100L, pinsAfterUndo.single().updatedAtUtc)

        // A later import supersedes the record; using the undo clears it.
        VaultImportUndoJournal(storage) { key.copyOf() }.save(rollback.copy(addedPinIds = listOf("p9")))
        assertEquals(
            listOf("p9"),
            requireNotNull(VaultImportUndoJournal(storage) { key.copyOf() }.load()).addedPinIds
        )
        VaultImportUndoJournal(storage) { key.copyOf() }.clear()
        assertNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())
    }

    @Test
    fun undoJournalRejectsAWrongKeyAndTamperedBytes() {
        val storage = MemoryUndoStorage()
        val key = ByteArray(32) { 7 }
        val archive = payload(pins = listOf(archivePin("p1", 300, "archive p1")))
        val locals = listOf(localPin("p1", 100, "local p1"))
        val plan = planVaultImport(archive, locals, emptyList(), emptyList(), 25)
        VaultImportUndoJournal(storage) { key.copyOf() }.save(
            plan.rollbackFor(archive, locals, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST)
        )

        assertNull(VaultImportUndoJournal(storage) { ByteArray(32) { 8 } }.load())
        storage.bytes = storage.bytes!!.copyOf().also {
            it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte()
        }
        assertNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())
    }

    // HD-28: a failed durable save must not hide the undo. The rollback stays
    // in memory and is still offered, and the message says it dies with the
    // app instead of claiming restart safety.
    @Test
    fun failedUndoSaveKeepsTheInMemoryUndoAndSaysItIsNotDurable() {
        val storage = MemoryUndoStorage(failWrites = true)
        val key = ByteArray(32) { 3 }
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 300)))
        val locals = listOf(localPin("p1", updatedAt = 100, title = "local p1"))
        val plan = planVaultImport(archive, locals, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(
            archive, locals, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST
        )
        assertFalse(rollback.isEmpty)

        val journal = VaultImportUndoJournal(storage) { key.copyOf() }
        assertFalse("the failed save must be reported as not durable", journal.update(rollback))
        assertNull("a failed save must not leave a stale record", journal.load())
        // The rollback object itself is intact, so the caller still offers it.
        assertNotNull(rollback.inMemoryUndo())
        assertEquals(
            " Undo is available until this app closes: the durable undo record could not be saved.",
            vaultImportUndoNote(undoOffered = true, durable = false)
        )
        assertEquals(
            " Undo is available: it restores only what the import changed, keeps records " +
                "you edit since, and survives lock and restart until you use it or import again.",
            vaultImportUndoNote(undoOffered = true, durable = true)
        )
        assertEquals("", vaultImportUndoNote(undoOffered = false, durable = false))
    }

    // HD-28: an import that replaced nothing clears the previous import's
    // durable undo instead of leaving it behind to clobber this one.
    @Test
    fun emptyRollbackClearsThePreviousUndoRecord() {
        val storage = MemoryUndoStorage()
        val key = ByteArray(32) { 5 }
        val archive = payload(pins = listOf(archivePin("p1", updatedAt = 300)))
        val locals = listOf(localPin("p1", updatedAt = 100, title = "local p1"))
        val plan = planVaultImport(archive, locals, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(
            archive, locals, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST
        )
        VaultImportUndoJournal(storage) { key.copyOf() }.save(rollback)
        assertNotNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())

        val empty = VaultImportRollback(payload(), emptyList(), emptyList(), emptyList())
        assertTrue(empty.isEmpty)
        assertTrue(VaultImportUndoJournal(storage) { key.copyOf() }.update(empty))
        assertNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())
    }

    // HD-28 per-record undo: edits made between the import and the undo to
    // records the import never touched survive; only the replaced record is
    // restored and only the added records are removed.
    @Test
    fun undoPreservesInterimEditsToUntouchedRecords() {
        val archive = payload(
            pins = listOf(archivePin("p1", 300, "archive p1"), archivePin("p2", 100, "archive p2")),
            journal = listOf(archiveJournal("j2", "archive journal"))
        )
        val beforeImport = listOf(localPin("p1", 100, "local p1"), localPin("p9", 100, "untouched"))
        val beforeJournal = listOf(localJournal("j9", "untouched journal"))
        val plan = planVaultImport(archive, beforeImport, emptyList(), beforeJournal, 25)
        val rollback = plan.rollbackFor(
            archive, beforeImport, emptyList(), beforeJournal, VaultImportResolution.KEEP_NEWEST
        )

        // After the import the user edits p9 and j9, which it never touched.
        val currentPins = listOf(
            localPin("p1", 300, "archive p1"),
            localPin("p2", 100, "archive p2"),
            localPin("p9", 400, "edited after import")
        )
        val currentJournal = listOf(
            localJournal("j2", "archive journal"),
            localJournal("j9", "journal edited after import")
        )
        val undo = rollback.undoPlan(currentPins, emptyList(), currentJournal)

        assertEquals(listOf("p1"), undo.restore.pins.map { it.id })
        assertEquals("local p1", undo.restore.pins.single().title)
        assertEquals(listOf("p2"), undo.removePinIds)
        assertEquals(listOf("j2"), undo.removeJournalIds)
        assertEquals(0, undo.keptEditedCount)

        // Applying the plan leaves the interim edits exactly as they are.
        val pinsAfterUndo = currentPins
            .filterNot { it.id in undo.removePinIds }
            .map { pin ->
                val restored = undo.restore.pins.firstOrNull { it.id == pin.id }
                if (restored == null) pin
                else pin.copy(title = restored.title, updatedAtUtc = restored.updatedAtUtc)
            }
        assertEquals(listOf("p1", "p9"), pinsAfterUndo.map { it.id })
        assertEquals("local p1", pinsAfterUndo[0].title)
        assertEquals("edited after import", pinsAfterUndo[1].title)
        assertEquals(400L, pinsAfterUndo[1].updatedAtUtc)
        val journalAfterUndo = currentJournal.filterNot { it.id in undo.removeJournalIds }
        assertEquals(listOf("j9"), journalAfterUndo.map { it.id })
        assertEquals("journal edited after import", journalAfterUndo.single().body)
    }

    // HD-28 per-record undo, same-record semantics: a record the import
    // touched but the user then edited (or deleted) is kept as-is and
    // counted, never silently overwritten or removed. Untouched imported
    // records are still restored/removed in the same undo.
    @Test
    fun undoKeepsRecordsEditedOrDeletedSinceImport() {
        val archive = payload(
            pins = listOf(
                archivePin("p1", 300, "archive p1"),
                archivePin("p2", 100, "archive p2"),
                archivePin("p3", 100, "archive p3")
            ),
            tracks = listOf(archiveTrack("t1", 300, "archive track")),
            journal = listOf(archiveJournal("j1", "archive journal", createdAt = 300))
        )
        val beforePins = listOf(localPin("p1", 100, "local p1"))
        val beforeTracks = listOf(localTrack("t1", 100, "local track"))
        val beforeJournal = listOf(localJournal("j1", "local journal", createdAt = 100))
        val plan = planVaultImport(archive, beforePins, beforeTracks, beforeJournal, 25)
        val rollback = plan.rollbackFor(
            archive, beforePins, beforeTracks, beforeJournal, VaultImportResolution.KEEP_NEWEST
        )

        val currentPins = listOf(
            // Replaced by the import, then edited: must not be overwritten.
            localPin("p1", 400, "edited after import"),
            // Added by the import, then edited: must not be removed.
            localPin("p2", 200, "added then edited"),
            // Added by the import, then deleted: the tombstone is kept.
            localPin("p3", 100, "archive p3", deleted = true)
        )
        val currentTracks = listOf(localTrack("t1", 300, "archive track"))
        val currentJournal = listOf(localJournal("j1", "archive journal", createdAt = 300))
        val undo = rollback.undoPlan(currentPins, currentTracks, currentJournal)

        assertTrue(undo.restore.pins.isEmpty())
        assertTrue(undo.removePinIds.isEmpty())
        // The unedited replaced track and journal are still restored.
        assertEquals(listOf("t1"), undo.restore.tracks.map { it.id })
        assertEquals("local track", undo.restore.tracks.single().name)
        assertEquals(listOf("j1"), undo.restore.journal.map { it.id })
        assertEquals("local journal", undo.restore.journal.single().body)
        assertEquals(2, undo.restoredCount)
        assertEquals(0, undo.removedCount)
        assertEquals(3, undo.keptEditedCount)
    }

    // HD-28 per-record undo: with no interim edits, added records of every
    // kind are removed and replaced records of every kind are restored.
    @Test
    fun undoRemovesAddedAndRestoresReplacedRecords() {
        val archive = payload(
            pins = listOf(archivePin("p1", 300, "archive p1"), archivePin("p2", 100)),
            tracks = listOf(
                archiveTrack("t1", 300, "archive track"),
                archiveTrack("t2", 100, "added track")
            ),
            journal = listOf(
                archiveJournal("j1", "archive journal", createdAt = 300),
                archiveJournal("j2", "added journal", createdAt = 100)
            )
        )
        val beforePins = listOf(localPin("p1", 100, "local p1"))
        val beforeTracks = listOf(localTrack("t1", 100, "local track"))
        val beforeJournal = listOf(localJournal("j1", "local journal", createdAt = 100))
        val plan = planVaultImport(archive, beforePins, beforeTracks, beforeJournal, 25)
        val rollback = plan.rollbackFor(
            archive, beforePins, beforeTracks, beforeJournal, VaultImportResolution.KEEP_NEWEST
        )

        val undo = rollback.undoPlan(
            currentPins = listOf(localPin("p1", 300, "archive p1"), localPin("p2", 100)),
            currentTracks = listOf(
                localTrack("t1", 300, "archive track"),
                localTrack("t2", 100, "added track")
            ),
            currentJournal = listOf(
                localJournal("j1", "archive journal", createdAt = 300),
                localJournal("j2", "added journal", createdAt = 100)
            )
        )

        assertEquals(listOf("p1"), undo.restore.pins.map { it.id })
        assertEquals(listOf("t1"), undo.restore.tracks.map { it.id })
        assertEquals(listOf("j1"), undo.restore.journal.map { it.id })
        assertEquals(listOf("p2"), undo.removePinIds)
        assertEquals(listOf("t2"), undo.removeTrackIds)
        assertEquals(listOf("j2"), undo.removeJournalIds)
        assertEquals(3, undo.restoredCount)
        assertEquals(3, undo.removedCount)
        assertEquals(0, undo.keptEditedCount)
    }

    // HD-28: the imported snapshot is sealed with the rollback, so the undo
    // re-offered after a restart still plans per record - interim edits made
    // before the restart are kept, untouched imported records still undo.
    @Test
    fun undoPlanSurvivesSimulatedProcessDeath() {
        val storage = MemoryUndoStorage()
        val key = ByteArray(32) { (it + 3).toByte() }
        val archive = payload(
            pins = listOf(
                archivePin("p1", 300, "archive p1"),
                archivePin("p2", 100, "archive p2"),
                archivePin("p3", 100, "archive p3")
            )
        )
        val beforeImport = listOf(localPin("p1", 100, "local p1"))
        val plan = planVaultImport(archive, beforeImport, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(
            archive, beforeImport, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST
        )
        VaultImportUndoJournal(storage) { key.copyOf() }.save(rollback)

        // Process death: only the sealed bytes survive. Meanwhile p2 was
        // edited after the import; p1 and p3 still match what it wrote.
        val restored = requireNotNull(VaultImportUndoJournal(storage) { key.copyOf() }.load())
        assertNotNull(restored.imported)
        val undo = restored.undoPlan(
            currentPins = listOf(
                localPin("p1", 300, "archive p1"),
                localPin("p2", 200, "edited after import"),
                localPin("p3", 100, "archive p3")
            ),
            currentTracks = emptyList(),
            currentJournal = emptyList()
        )
        assertEquals(listOf("p1"), undo.restore.pins.map { it.id })
        assertEquals(listOf("p3"), undo.removePinIds)
        assertEquals(1, undo.keptEditedCount)
    }

    // HD-28: an undo record sealed by an older app has no imported snapshot,
    // so no touched record can be proven unedited - all are kept and counted
    // rather than overwritten wholesale. Retrying an undo that already
    // restored/removed its records is a no-op, not a second change.
    @Test
    fun undoWithoutImportedSnapshotKeepsTouchedRecordsAndRetryIsNoOp() {
        val archive = payload(pins = listOf(archivePin("p1", 300, "archive p1"), archivePin("p2", 100)))
        val beforeImport = listOf(localPin("p1", 100, "local p1"))
        val plan = planVaultImport(archive, beforeImport, emptyList(), emptyList(), 25)
        val rollback = plan.rollbackFor(
            archive, beforeImport, emptyList(), emptyList(), VaultImportResolution.KEEP_NEWEST
        )
        val afterImport = listOf(localPin("p1", 300, "archive p1"), localPin("p2", 100))

        val legacy = rollback.copy(imported = null)
        val legacyUndo = legacy.undoPlan(afterImport, emptyList(), emptyList())
        assertTrue(legacyUndo.restore.pins.isEmpty())
        assertTrue(legacyUndo.removePinIds.isEmpty())
        assertEquals(2, legacyUndo.keptEditedCount)

        // Already undone: p1 is back at its pre-import copy and p2 is gone.
        val retry = rollback.undoPlan(
            listOf(localPin("p1", 100, "local p1")), emptyList(), emptyList()
        )
        assertEquals(0, retry.restoredCount)
        assertEquals(0, retry.removedCount)
        assertEquals(0, retry.keptEditedCount)
    }

    /**
     * In-memory [VaultImportUndoStorage]: only its bytes outlive a "process".
     * [failWrites] simulates a full disk so the non-durable undo path runs.
     */
    private class MemoryUndoStorage(private val failWrites: Boolean = false) : VaultImportUndoStorage {
        var bytes: ByteArray? = null
        override fun read(): ByteArray? = bytes?.copyOf()
        override fun write(bytes: ByteArray) {
            if (failWrites) throw IOException("no space left on device")
            this.bytes = bytes.copyOf()
        }
        override fun clear() { bytes = null }
    }
}
