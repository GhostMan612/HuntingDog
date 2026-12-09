// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import com.huntingdog.data.JdbcReferenceQuery
import com.huntingdog.data.repoRoot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Gaia 7F map presets (vault v7): Room entities + repository + document
 * shape. Pure-JVM tests — the DAO is faked in memory (Room itself is
 * CI-gated), while the migration SQL and the reference SQL are verified
 * against the real SQLite engine via JdbcReferenceQuery, following the
 * DeltaJournalTest pattern.
 */
class MapPresetTest {

    private fun layerDoc(id: String = "layer-1", sourceId: String = "GaiaTopoRasterFeet", opacity: Double = 1.0, order: Int = 0) =
        MapPresetLayerDoc(id, sourceId, opacity, order)

    private fun doc(id: String = "preset-1", name: String = "Hunt stand", layers: List<MapPresetLayerDoc> = listOf(layerDoc())) =
        MapPresetDocument(id, name, layers = layers)

    // --- Policy ---

    @Test fun validDocumentPassesPolicy() {
        assertEquals(doc(), MapPresetPolicy.forStorage(doc()))
    }

    @Test fun emptyLayerStackIsAValidPreset() {
        assertEquals(doc(layers = emptyList()), MapPresetPolicy.forStorage(doc(layers = emptyList())))
    }

    @Test fun blankIdOrNameIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { MapPresetPolicy.forStorage(doc(id = "  ")) }
        assertThrows(IllegalArgumentException::class.java) { MapPresetPolicy.forStorage(doc(name = "")) }
    }

    @Test fun unsupportedSchemaVersionIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { MapPresetPolicy.forStorage(doc().copy(schemaVersion = 2)) }
    }

    @Test fun versionBelowOneIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { MapPresetPolicy.forStorage(doc().copy(version = 0)) }
    }

    @Test fun opacityOutsideZeroToOneIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(opacity = 1.01))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(opacity = -0.01))))
        }
        // The bounds themselves are valid: fully transparent and opaque.
        MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(opacity = 0.0), layerDoc("layer-2", order = 1, opacity = 1.0))))
    }

    @Test fun duplicateLayerOrderIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(), layerDoc("layer-2"))))
        }
    }

    @Test fun nonContiguousLayerOrderIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(), layerDoc("layer-2", order = 2))))
        }
    }

    @Test fun blankLayerSourceIdIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(doc(layers = listOf(layerDoc(sourceId = ""))))
        }
    }

    @Test fun moreThanMaxLayersIsRejected() {
        val layers = (0 until MapPresetPolicy.MAX_LAYERS + 1).map { layerDoc("layer-$it", order = it) }
        assertThrows(IllegalArgumentException::class.java) { MapPresetPolicy.forStorage(doc(layers = layers)) }
    }

    @Test fun overlayOpacityOutsideZeroToOneIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MapPresetPolicy.forStorage(MapOverlayEntity("GaiaTopoRasterFeet", 1.5, 1, 1))
        }
    }

    // --- Document JSON + entity round-trips ---

    @Test fun documentJsonRoundTripPreservesLayers() {
        val original = doc(layers = listOf(layerDoc(opacity = 0.4), layerDoc("layer-2", "snotel", 0.75, 1)))
        assertEquals(original, MapPresetDocumentJson.load(MapPresetDocumentJson.toJson(original)))
    }

    @Test fun documentJsonIgnoresUnknownKeys() {
        val parsed = MapPresetDocumentJson.load(
            """{"id":"p1","name":"N","schemaVersion":1,"version":1,"layers":[],"futureField":true}"""
        )
        assertEquals("p1", parsed.id)
    }

    @Test fun documentToEntitiesRoundTripIsStable() {
        val original = doc(layers = listOf(layerDoc(opacity = 0.4), layerDoc("layer-2", "snotel", 0.75, 1)))
        val (preset, layers) = original.toEntities(nowUtc = 10)
        assertEquals(original, preset.toDocument(layers))
        assertEquals(10L, preset.createdAtUtc)
        assertEquals(10L, preset.updatedAtUtc)
    }

    @Test fun fromCatalogStackSeedsDefaultOpacity() {
        val built = MapPresetDocument.fromCatalogStack(
            "preset-1", "Backcountry ski",
            listOf("GaiaTopoRasterFeet" to 1.0, "snotel" to 0.6, "avalanche-forecast" to null)
        )
        assertEquals(listOf(0, 1, 2), built.layers.map { it.order })
        assertEquals(listOf(1.0, 0.6, 1.0), built.layers.map { it.opacity })
        assertEquals(listOf("GaiaTopoRasterFeet", "snotel", "avalanche-forecast"), built.layers.map { it.sourceId })
    }

    // --- Seed precedence ---

    @Test fun seedPrefersSavedOverlayOverCatalogDefault() {
        assertEquals(0.2, resolveSeedOpacity(0.2, 0.8), 0.0)
    }

    @Test fun seedSavedZeroIsRealNotAbsent() {
        // A saved 0.0 (fully transparent) must win over a catalog default,
        // not fall through to it.
        assertEquals(0.0, resolveSeedOpacity(0.0, 0.5), 0.0)
    }

    @Test fun seedFallsBackToCatalogThenOpaque() {
        assertEquals(0.4, resolveSeedOpacity(null, 0.4), 0.0)
        assertEquals(1.0, resolveSeedOpacity(null, null), 0.0)
    }

    @Test fun seedRejectsOutOfRangeInputs() {
        assertThrows(IllegalArgumentException::class.java) { resolveSeedOpacity(1.2, null) }
        assertThrows(IllegalArgumentException::class.java) { resolveSeedOpacity(null, -0.1) }
    }

    // --- Reorder ---

    private fun layerEntity(id: String, order: Int, opacity: Double = 1.0) =
        MapPresetLayerEntity(id, "preset-1", "source-$id", opacity, order)

    @Test fun reorderMovesLayerAndRenumber() {
        val layers = listOf(layerEntity("a", 0), layerEntity("b", 1), layerEntity("c", 2))
        val moved = reorderLayers(layers, "c", 0)
        assertEquals(listOf("c", "a", "b"), moved.map { it.id })
        assertEquals(listOf(0, 1, 2), moved.map { it.order })
    }

    @Test fun reorderClampsPastTheEnd() {
        val layers = listOf(layerEntity("a", 0), layerEntity("b", 1))
        assertEquals(listOf("a", "b"), reorderLayers(layers, "a", 99).map { it.id })
    }

    @Test fun reorderUnknownLayerIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            reorderLayers(listOf(layerEntity("a", 0)), "nope", 0)
        }
    }

    // --- Repository over a fake DAO ---

    private class FakeMapPresetDao : MapPresetDao {
        val presets = linkedMapOf<String, MapPresetEntity>()
        val layers = linkedMapOf<String, MapPresetLayerEntity>()
        val overlays = linkedMapOf<String, MapOverlayEntity>()

        override fun observePresets(): Flow<List<MapPresetEntity>> =
            flowOf(presets.values.sortedWith(compareBy({ it.name }, { it.id })))

        override suspend fun presets(): List<MapPresetEntity> =
            presets.values.sortedWith(compareBy({ it.name }, { it.id }))

        override suspend fun presetById(presetId: String): MapPresetEntity? = presets[presetId]

        override suspend fun layersForPreset(presetId: String): List<MapPresetLayerEntity> =
            layers.values.filter { it.presetId == presetId }.sortedWith(compareBy({ it.order }, { it.id }))

        override suspend fun insertPreset(preset: MapPresetEntity) {
            check(preset.id !in presets) { "Preset already exists: ${preset.id}" }
            presets[preset.id] = preset
        }

        override suspend fun updatePreset(preset: MapPresetEntity): Int {
            if (preset.id !in presets) return 0
            presets[preset.id] = preset
            return 1
        }

        override suspend fun insertLayers(newLayers: List<MapPresetLayerEntity>) {
            newLayers.forEach { layers[it.id] = it }
        }

        override suspend fun deleteLayersForPreset(presetId: String) {
            layers.entries.removeIf { it.value.presetId == presetId }
        }

        override suspend fun deleteLayer(layerId: String) {
            layers.remove(layerId)
        }

        override suspend fun overlayById(sourceId: String): MapOverlayEntity? = overlays[sourceId]

        override suspend fun overlays(): List<MapOverlayEntity> =
            overlays.values.sortedBy { it.id }

        override suspend fun upsertOverlay(overlay: MapOverlayEntity) {
            overlays[overlay.id] = overlay
        }

        override suspend fun deleteOverlay(sourceId: String) {
            overlays.remove(sourceId)
        }

        override suspend fun presetCount(): Int = presets.size

        override suspend fun deletePresetRow(presetId: String) {
            presets.remove(presetId)
        }
    }

    @Test fun repositorySaveLoadRoundTripPreservesDocument() = runTest {
        val repo = MapPresetRepository(FakeMapPresetDao())
        val original = doc(layers = listOf(layerDoc(opacity = 0.4), layerDoc("layer-2", "snotel", 0.75, 1)))
        repo.savePreset(original, nowUtc = 10)
        assertEquals(original, repo.loadPreset("preset-1"))
        assertEquals(1, repo.presetCount())
    }

    @Test fun repositoryResaveKeepsCreatedAtAndBumpsUpdatedAt() = runTest {
        val dao = FakeMapPresetDao()
        val repo = MapPresetRepository(dao)
        repo.savePreset(doc(), nowUtc = 10)
        repo.savePreset(doc(name = "Renamed"), nowUtc = 20)
        assertEquals("Renamed", repo.loadPreset("preset-1")!!.name)
        // Timestamps live on the entity, not the document.
        assertEquals(10L, dao.presets.getValue("preset-1").createdAtUtc)
        assertEquals(20L, dao.presets.getValue("preset-1").updatedAtUtc)
    }

    @Test fun repositoryMoveLayerReordersStack() = runTest {
        val dao = FakeMapPresetDao()
        val repo = MapPresetRepository(dao)
        repo.savePreset(
            doc(layers = listOf(layerDoc("a", "topo", 1.0, 0), layerDoc("b", "snotel", 0.5, 1), layerDoc("c", "slope", 0.8, 2))),
            nowUtc = 10
        )
        repo.moveLayer("preset-1", "c", 0, nowUtc = 11)
        assertEquals(listOf("c", "a", "b"), repo.loadPreset("preset-1")!!.layers.map { it.id })
        assertEquals(11L, dao.presets.getValue("preset-1").updatedAtUtc)
    }

    @Test fun repositorySetLayerOpacityUpdatesOneLayer() = runTest {
        val repo = MapPresetRepository(FakeMapPresetDao())
        repo.savePreset(doc(layers = listOf(layerDoc(opacity = 1.0), layerDoc("layer-2", "snotel", 0.5, 1))), nowUtc = 10)
        repo.setLayerOpacity("preset-1", "layer-2", 0.25, nowUtc = 11)
        val layers = repo.loadPreset("preset-1")!!.layers
        assertEquals(listOf(1.0, 0.25), layers.map { it.opacity })
        // Suspend calls cannot go inside assertThrows (non-suspend lambda);
        // catch the validation failure directly.
        var thrown: Throwable? = null
        try {
            repo.setLayerOpacity("preset-1", "layer-2", 1.5, nowUtc = 12)
        } catch (e: IllegalArgumentException) {
            thrown = e
        }
        assertNotNull(thrown)
    }

    @Test fun repositoryDeleteRemovesPresetAndLayersButNotOverlays() = runTest {
        val dao = FakeMapPresetDao()
        val repo = MapPresetRepository(dao)
        repo.savePreset(doc(), nowUtc = 10)
        repo.saveOverlayOpacity("GaiaTopoRasterFeet", 0.3, nowUtc = 10)
        repo.deletePreset("preset-1")
        assertNull(repo.loadPreset("preset-1"))
        assertTrue(dao.layers.isEmpty())
        assertEquals(0.3, repo.overlayOpacity("GaiaTopoRasterFeet")!!, 0.0)
    }

    @Test fun repositorySeedOpacityPrefersSavedOverlay() = runTest {
        val repo = MapPresetRepository(FakeMapPresetDao())
        assertEquals(0.8, repo.seedOpacity("snotel", 0.8), 0.0)
        repo.saveOverlayOpacity("snotel", 0.2, nowUtc = 10)
        assertEquals(0.2, repo.seedOpacity("snotel", 0.8), 0.0)
        assertEquals(1.0, repo.seedOpacity("unseen-source", null), 0.0)
    }

    // --- Migration + schema artifacts (source text + reference SQL) ---

    @Test fun migrationSqlCreatesPresetTables() {
        val source = File(repoRoot, "app/src/main/java/com/huntingdog/data/vault/VaultDatabase.kt").readText()
        assertTrue(source.contains("version = 7"))
        assertTrue(source.contains("Migration(6, 7)"))
        assertTrue(source.contains("CREATE TABLE IF NOT EXISTS map_presets"))
        assertTrue(source.contains("CREATE TABLE IF NOT EXISTS map_preset_layers"))
        assertTrue(source.contains("CREATE TABLE IF NOT EXISTS map_overlays"))
        assertTrue(source.contains("idx_preset_layer_order"))
        assertTrue(source.contains("ON DELETE CASCADE"))
        assertTrue(source.contains("MapPresetEntity::class"))
        assertTrue(source.contains("MapPresetLayerEntity::class"))
        assertTrue(source.contains("MapOverlayEntity::class"))
        assertTrue(source.contains("abstract fun mapPresetDao(): MapPresetDao"))
    }

    private lateinit var query: JdbcReferenceQuery
    @Before fun openReference() { query = JdbcReferenceQuery.vault() }
    @After fun closeReference() = query.close()

    @Test fun referenceSqlHasPresetTables() {
        for (table in listOf("map_presets", "map_preset_layers", "map_overlays")) {
            val found = query.rows("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'")
            assertEquals(1, found.size)
        }
        val presetColumns = query.rows("PRAGMA table_info(map_presets)").map { it["name"] }
        assertTrue(presetColumns.containsAll(listOf("preset_id", "name", "version", "created_at_utc", "updated_at_utc")))
        val layerColumns = query.rows("PRAGMA table_info(map_preset_layers)").map { it["name"] }
        assertTrue(layerColumns.containsAll(listOf("layer_id", "preset_id", "source_id", "opacity", "layer_order")))
        val overlayColumns = query.rows("PRAGMA table_info(map_overlays)").map { it["name"] }
        assertTrue(overlayColumns.containsAll(listOf("overlay_id", "opacity", "created_at_utc", "updated_at_utc")))
    }

    @Test fun referenceSqlLayerFkCascadesOnPresetDelete() {
        val fk = query.rows("PRAGMA foreign_key_list(map_preset_layers)")
        assertEquals(1, fk.size)
        assertEquals("map_presets", fk.single()["table"])
        assertEquals("CASCADE", fk.single()["on_delete"])
        query.connection.createStatement().use {
            it.executeUpdate("INSERT INTO map_presets VALUES('p1','Hunt',1,1,1)")
            it.executeUpdate("INSERT INTO map_preset_layers VALUES('l1','p1','topo',0.5,0)")
            it.executeUpdate("DELETE FROM map_presets WHERE preset_id='p1'")
        }
        assertTrue(query.rows("SELECT * FROM map_preset_layers").isEmpty())
    }

    @Test fun referenceSqlRejectsDuplicateLayerOrder() {
        assertThrows(java.sql.SQLException::class.java) {
            query.connection.createStatement().use {
                it.executeUpdate("INSERT INTO map_presets VALUES('p1','Hunt',1,1,1)")
                it.executeUpdate("INSERT INTO map_preset_layers VALUES('l1','p1','topo',0.5,0)")
                it.executeUpdate("INSERT INTO map_preset_layers VALUES('l2','p1','snotel',0.5,0)")
            }
        }
    }

    @Test fun schemaJsonSevenExistsWithPresetTables() {
        val file = File(repoRoot, "app/schemas/com.huntingdog.data.vault.VaultDatabase/7.json")
        assertTrue("Missing Room schema JSON for version 7: $file", file.isFile)
        val json = file.readText()
        assertTrue(json.contains("\"version\": 7"))
        for (table in listOf("map_presets", "map_preset_layers", "map_overlays")) {
            assertTrue("7.json is missing table $table", json.contains("\"tableName\": \"$table\""))
        }
        // The identity hash is computed by the Room KSP processor at build
        // time and is intentionally NOT asserted here: this file was written
        // by hand on a VM with no Android SDK, so its committed hash is the
        // zero placeholder, and the Room build rewrites 7.json (including
        // the hash) before the unit tests run in the same Gradle
        // invocation — asserting the placeholder would fail CI. The PR body
        // records that the regenerated file must be committed.
    }
}
