// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.data.JdbcReferenceQuery
import com.huntingdog.data.repoRoot
import java.io.File
import java.sql.SQLException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DeltaJournalTest {
    private fun pin(id: String = "pin-1", title: String = "Camp", lat: Double = 45.0) =
        VaultPin(id, PinType.CAMP, title, lat, -93.0, createdAtUtc = 1, updatedAtUtc = 1)

    private fun track(id: String = "track-1") =
        BreadcrumbTrack(id, "Trail", listOf(TrackPoint(45.0, -93.0, 100.0, 1), TrackPoint(45.1, -93.1, 110.0, 2)), 1, 2)

    private class FakeStore : DeltaFeatureStore {
        val pins = linkedMapOf<String, VaultPin>()
        val tracks = linkedMapOf<String, BreadcrumbTrack>()

        override suspend fun insert(feature: DeltaFeature) = when (feature) {
            is DeltaFeature.Pin -> {
                check(feature.pin.id !in pins) { "Pin already exists: ${feature.pin.id}" }
                pins[feature.pin.id] = feature.pin
            }
            is DeltaFeature.Track -> {
                check(feature.track.id !in tracks) { "Track already exists: ${feature.track.id}" }
                tracks[feature.track.id] = feature.track
            }
        }

        override suspend fun update(feature: DeltaFeature) {
            when (feature) {
                is DeltaFeature.Pin -> pins[feature.pin.id] = feature.pin
                is DeltaFeature.Track -> tracks[feature.track.id] = feature.track
            }
        }

        override suspend fun delete(layerId: String, localPk: String) {
            when (layerId) {
                LAYER_PINS -> pins.remove(localPk)
                LAYER_TRACKS -> tracks.remove(localPk)
                else -> throw IllegalArgumentException("Unknown delta layer: $layerId")
            }
        }

        override suspend fun find(layerId: String, localPk: String): DeltaFeature? = when (layerId) {
            LAYER_PINS -> pins[localPk]?.let { DeltaFeature.Pin(it) }
            LAYER_TRACKS -> tracks[localPk]?.let { DeltaFeature.Track(it) }
            else -> throw IllegalArgumentException("Unknown delta layer: $layerId")
        }
    }

    @Test fun journalJsonRoundTripPreservesVersionIdProjectAndDeltas() {
        val journal = DeltaJournal(id = "journal-1", projectId = "project-1")
        journal.addCreatePin(pin())
        journal.addPatchPin(pin("pin-2", "Old"), pin("pin-2", "New"))
        journal.addDeletePin(pin("pin-3"))
        val json = journal.toJson()
        assertEquals("1.0", Json.parseToJsonElement(json).jsonObject["version"]?.jsonPrimitive?.content)
        val parsed = DeltaJournal.fromJson(json)
        assertEquals("journal-1", parsed.id)
        assertEquals("project-1", parsed.projectId)
        assertEquals(journal.deltas, parsed.deltas)
        assertEquals(listOf(DeltaMethod.CREATE, DeltaMethod.PATCH, DeltaMethod.DELETE), parsed.deltas.map { it.method })
    }

    @Test fun unknownFormatVersionIsRejected() {
        val json = """{"version":"2.0","id":"j1","project":"p1","deltas":[]}"""
        val failure = runCatching { DeltaJournal.fromJson(json) }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertTrue(failure.exceptionOrNull()!!.message!!.contains("Incompatible delta format version: 2.0"))
    }

    @Test fun unknownMethodIsRejected() {
        val json = """{"version":"1.0","id":"j1","project":"p1","deltas":[{"uuid":"u1","method":"upsert","localLayerId":"tactical_pins","sourceLayerId":"tactical_pins","localPk":"x","sourcePk":"x","createdAtUtc":1}]}"""
        assertThrows(IllegalArgumentException::class.java) { DeltaJournal.fromJson(json) }
    }

    @Test fun countsTrackCreatePatchDelete() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin())
        journal.addPatchPin(pin("pin-2", "Old"), pin("pin-2", "New"))
        journal.addDeletePin(pin("pin-3"))
        assertEquals(3, journal.count)
        assertEquals(1, journal.addedCount)
        assertEquals(1, journal.editedCount)
        assertEquals(1, journal.deletedCount)
        assertEquals(listOf(LAYER_PINS), journal.deltaLayerIds())
    }

    @Test fun deleteAfterCreateCancelsTheCreate() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin())
        assertEquals(1, journal.count)
        assertNull(journal.addDeletePin(pin()))
        assertEquals(0, journal.count)
        assertFalse(journal.isCreatedFeature(LAYER_PINS, "pin-1"))
    }

    @Test fun createAfterDeleteCancelsTheDelete() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addDeletePin(pin())
        assertEquals(1, journal.count)
        assertNull(journal.addCreatePin(pin()))
        assertEquals(0, journal.count)
    }

    @Test fun deleteAfterPatchKeepsPatchAndAppendsDelete() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))
        journal.addDeletePin(pin("pin-1", "Two"))
        assertEquals(2, journal.count)
        assertEquals(listOf(DeltaMethod.PATCH, DeltaMethod.DELETE), journal.deltas.map { it.method })
        val delete = journal.deltas[1]
        assertEquals("Two", delete.old!!.materialize(LAYER_PINS).let { (it as DeltaFeature.Pin).pin.title })
    }

    @Test fun patchAfterCreateFoldsIntoCreate() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin("pin-1", "One"))
        val merged = journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))
        assertEquals(1, journal.count)
        assertEquals(1, journal.addedCount)
        assertEquals(0, journal.editedCount)
        assertEquals(DeltaMethod.CREATE, journal.deltas.single().method)
        val feature = journal.deltas.single().new!!.materialize(LAYER_PINS) as DeltaFeature.Pin
        assertEquals("Two", feature.pin.title)
        assertEquals(merged!!.uuid, journal.deltas.single().uuid)
    }

    @Test fun patchAfterPatchMergesOldAndNew() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addPatchPin(pin("pin-1", "One", lat = 45.0), pin("pin-1", "Two", lat = 46.0))
        journal.addPatchPin(
            pin("pin-1", "Two", lat = 46.0),
            pin("pin-1", "Two", lat = 46.0).copy(notes = "n3")
        )
        assertEquals(1, journal.count)
        val merged = journal.deltas.single()
        val old = merged.old!!.materialize(LAYER_PINS) as DeltaFeature.Pin
        val new = merged.new!!.materialize(LAYER_PINS) as DeltaFeature.Pin
        assertEquals("One", old.pin.title)
        assertEquals(45.0, old.pin.lat, 0.0)
        assertEquals("Two", new.pin.title)
        assertEquals("n3", new.pin.notes)
        assertEquals(46.0, new.pin.lat, 0.0)
        assertEquals(
            FeatureSnapshot.fromPin(pin("pin-1", "One", lat = 45.0)).geometry,
            merged.old!!.geometry
        )
        assertEquals(
            FeatureSnapshot.fromPin(pin("pin-1", "Two", lat = 46.0)).geometry,
            merged.new!!.geometry
        )
    }

    @Test fun patchWithNoActualChangeIsDropped() {
        val journal = DeltaJournal(projectId = "p1")
        assertNull(journal.addPatchPin(pin(), pin()))
        assertEquals(0, journal.count)
        journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))
        assertEquals(1, journal.count)
        assertNull(journal.addPatchPin(pin("pin-1", "Two"), pin("pin-1", "One")))
        assertEquals(0, journal.count)
    }

    @Test fun applyCreatesUpdatesAndDeletesPins() = runTest {
        val store = FakeStore()
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin("pin-1", "One"))
        journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))
        journal.addCreateTrack(track())
        journal.addCreatePin(pin("pin-2", "Gone"))
        journal.addDeletePin(pin("pin-2", "Gone"))
        assertEquals(2, journal.count)
        val result = journal.apply(store)
        assertEquals(DeltaApplyResult.Success(2), result)
        assertEquals(listOf("Two"), store.pins.values.map { it.title })
        assertEquals(listOf("track-1"), store.tracks.keys.toList())
    }

    @Test fun applyReversedDiscardsLocalChanges() = runTest {
        val store = FakeStore()
        store.pins["pin-1"] = pin("pin-1", "One")
        store.pins["pin-9"] = pin("pin-9", "Doomed")
        val journal = DeltaJournal(projectId = "p1")
        journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))
        journal.addCreatePin(pin("pin-2", "Fresh"))
        journal.addDeletePin(pin("pin-9", "Doomed"))
        assertEquals(DeltaApplyResult.Success(3), journal.apply(store))
        assertEquals("Two", store.pins["pin-1"]!!.title)
        assertTrue("pin-2" in store.pins)
        assertFalse("pin-9" in store.pins)
        assertEquals(DeltaApplyResult.Success(3), journal.applyReversed(store))
        assertEquals("One", store.pins["pin-1"]!!.title)
        assertFalse("pin-2" in store.pins)
        assertEquals("Doomed", store.pins["pin-9"]!!.title)
    }

    @Test fun revertDeltaByUuidRevertsTargetAndLaterDeltasOfSameFeature() = runTest {
        val store = FakeStore()
        store.pins["pin-1"] = pin("pin-1", "One")
        val journal = DeltaJournal(projectId = "p1")
        val first = journal.addPatchPin(pin("pin-1", "One"), pin("pin-1", "Two"))!!
        // Second patch folds into the first (patch+patch merges, same uuid).
        journal.addPatchPin(pin("pin-1", "Two"), pin("pin-1", "Three"))
        // A delete after a patch is appended, not folded: the patch stays as
        // the delete's undo history. This is the "later delta" of pin-1.
        journal.addDeletePin(pin("pin-1", "Three"))
        journal.addCreatePin(pin("pin-2", "Untouched"))
        assertEquals(DeltaApplyResult.Success(3), journal.apply(store))
        assertFalse("pin-1" in store.pins)
        assertTrue(journal.revertDelta(first.uuid, store))
        assertEquals("One", store.pins["pin-1"]!!.title)
        assertEquals(listOf("pin-2"), journal.deltas.map { it.localPk })
        assertEquals(DeltaMethod.CREATE, journal.deltas.single().method)
        assertFalse(journal.revertDelta(first.uuid, store))
        assertFalse(journal.revertDelta("no-such-uuid", store))
    }

    @Test fun applyFailsOnUnknownLayer() = runTest {
        val store = FakeStore()
        val entry = DeltaEntry(
            uuid = "u1", method = DeltaMethod.CREATE,
            localLayerId = "nope", sourceLayerId = "nope",
            localPk = "x", sourcePk = "x",
            new = FeatureSnapshot.fromPin(pin("x")), createdAtUtc = 1
        )
        val journal = DeltaJournal(projectId = "p1", deltas = listOf(entry))
        val result = journal.apply(store)
        assertTrue(result is DeltaApplyResult.Failure)
        result as DeltaApplyResult.Failure
        assertEquals(0, result.appliedCount)
        assertEquals("u1", result.failedUuid)
        assertTrue(store.pins.isEmpty())
        assertEquals(1, journal.count)
    }

    @Test fun attachmentFileNamesCollectFilenameChecksumPairs() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin("pin-1"), attachments = mapOf("photo.jpg" to "sha-a"))
        journal.addPatchPin(
            pin("pin-1"), pin("pin-1", "Two"),
            attachments = mapOf("photo.jpg" to "sha-b", "note.txt" to "sha-c")
        )
        journal.addPatchPin(
            pin("pin-2", "Old"), pin("pin-2", "New"),
            oldAttachments = mapOf("r-old.jpg" to "sha-r1"),
            attachments = mapOf("r-new.jpg" to "sha-r2")
        )
        journal.addDeletePin(pin("pin-2", "New"), attachments = mapOf("r-del.jpg" to "sha-r3"))
        assertEquals(
            mapOf(
                "photo.jpg" to "sha-b",
                "note.txt" to "sha-c",
                "r-old.jpg" to "sha-r1",
                "r-new.jpg" to "sha-r2",
                "r-del.jpg" to "sha-r3"
            ),
            journal.attachmentFileNames()
        )
    }

    @Test fun toJsonForPushSubstitutesSourceLayerIds() {
        val journal = DeltaJournal(projectId = "p1")
        journal.addCreatePin(pin(), sourceLayerId = "peer_pins", sourcePk = "peer-9")
        val pushed = DeltaJournal.fromJson(journal.toJsonForPush())
        assertEquals("peer_pins", pushed.deltas.single().localLayerId)
        assertEquals("peer_pins", pushed.deltas.single().sourceLayerId)
        assertEquals("pin-1", pushed.deltas.single().localPk)
        assertEquals("peer-9", pushed.deltas.single().sourcePk)
        assertEquals(LAYER_PINS, journal.deltas.single().localLayerId)
    }

    @Test fun entityRoundTripPreservesEntry() {
        val journal = DeltaJournal(id = "journal-1", projectId = "project-1")
        val entry = journal.addCreatePin(pin(), sourceLayerId = "peer_pins", sourcePk = "peer-9")!!
        val entity = entry.toEntity("journal-1", "project-1", 1)
        assertEquals("create", entity.method)
        assertEquals(LAYER_PINS, entity.localLayerId)
        assertEquals("peer_pins", entity.sourceLayerId)
        assertEquals(1L, entity.sequence)
        assertEquals(entry, entity.toEntry())
        val rebuilt = journal.toEntities().toJournal("journal-1", "project-1")
        assertEquals(journal.deltas, rebuilt.deltas)
        assertEquals("journal-1", rebuilt.id)
    }

    @Test fun isCreatedFeatureReflectsPendingCreates() {
        val journal = DeltaJournal(projectId = "p1")
        assertFalse(journal.isCreatedFeature(LAYER_PINS, "pin-1"))
        journal.addCreatePin(pin())
        assertTrue(journal.isCreatedFeature(LAYER_PINS, "pin-1"))
        assertFalse(journal.isCreatedFeature(LAYER_PINS, "pin-2"))
        assertFalse(journal.isCreatedFeature(LAYER_TRACKS, "pin-1"))
    }

    @Test fun migrationSqlCreatesDeltaJournalTable() {
        val source = File(repoRoot, "app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt").readText()
        assertTrue(source.contains("Migration(4, 5)"))
        assertTrue(source.contains("CREATE TABLE IF NOT EXISTS delta_journal"))
        assertTrue(source.contains("idx_delta_journal_feature"))
        assertTrue(source.contains("version = 7"))
        assertTrue(source.contains("Migration(5, 6)"))
        assertTrue(source.contains("Migration(6, 7)"))
        assertTrue(source.contains("DeltaJournalEntity::class"))
        assertTrue(source.contains("abstract fun deltaJournalDao(): DeltaJournalDao"))
    }

    private lateinit var query: JdbcReferenceQuery
    @Before fun open() { query = JdbcReferenceQuery.vault() }
    @After fun close() = query.close()

    @Test fun referenceSqlHasDeltaJournalTable() {
        val tables = query.rows("SELECT name FROM sqlite_master WHERE type='table' AND name='delta_journal'")
        assertEquals(1, tables.size)
        val columns = query.rows("PRAGMA table_info(delta_journal)").map { it["name"] }
        assertTrue(columns.containsAll(listOf(
            "delta_uuid", "journal_id", "project_id", "method", "local_layer_id",
            "source_layer_id", "local_pk", "source_pk", "delta_json", "sequence", "created_at_utc"
        )))
        val valid = query.connection.prepareStatement(
            "INSERT INTO delta_journal(delta_uuid,journal_id,project_id,method,local_layer_id,source_layer_id,local_pk,source_pk,delta_json,sequence,created_at_utc) " +
                "VALUES('u1','j1','p1','create','tactical_pins','tactical_pins','x','x','{}',1,1)"
        ).use { it.executeUpdate() }
        assertEquals(1, valid)
        assertEquals(1, query.rows("SELECT * FROM delta_journal").size)
        assertThrows(SQLException::class.java) {
            query.connection.prepareStatement(
                "INSERT INTO delta_journal(delta_uuid,journal_id,project_id,method,local_layer_id,source_layer_id,local_pk,source_pk,delta_json,sequence,created_at_utc) " +
                    "VALUES('u2','j1','p1','upsert','tactical_pins','tactical_pins','y','y','{}',2,1)"
            ).use { it.executeUpdate() }
        }
    }
}
