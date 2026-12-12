// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.ColumnInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Attribution: the preset-as-Room-entities shape below adapts the
// persistence pattern of Gaia GPS 2025.5 (Outside, Inc., proprietary —
// ideas-only, understanding-only): MapPreset / MapPresetLayer / MapOverlay
// Room entities, where MapPresetLayer carries a per-layer opacity double
// and an order int and the catalog's `default_opacity` seeds it (REA pass 2,
// pattern 7F; decomp spec `huntingdog/rea/pass2-workers/gaia-gps-decomp.md`).
// This is a fresh Kotlin reimplementation from the behavioral spec — no
// decompiled code was read or pasted. The document shape follows the wave-2
// #81 PinPreset idiom (stable id, name, schemaVersion, version,
// @Serializable data document + `forStorage` policy) so the two preset
// kinds share one idiom; no code is taken from #81 (an unmerged draft) and
// no pin-preset fields are forced into map presets.
//
// What this does NOT do (follow-ups, not this PR): no UI (MapScreen /
// OfflineMapPackManager are untouched — nothing applies a preset to the
// live map stack yet), no sync transport (a preset document is the
// shareable shape, but there is no preset-over-mesh path yet), and no
// catalog import (layer `sourceId`s are plain strings resolved against the
// shipped catalog in `core/map/MapCatalog.kt`, wave-4 item 01 — that file is
// not on main, so the repository takes the catalog default as a plain
// `Double?` instead of importing it).

/**
 * One layer of a map preset, as data. A layer is a catalog source id plus
 * its opacity in this preset — the per-layer opacity is a property of the
 * saved stack, not of the source, so the same source can sit at 0.4 in one
 * preset and 1.0 in another.
 */
@Serializable
data class MapPresetLayerDoc(
    /** Stable layer id (UUID); survives reorders, unlike the order int. */
    val id: String,
    /** Map-catalog source id (e.g. `GaiaTopoRasterFeet`). */
    val sourceId: String,
    /** Per-layer opacity, 0.0 (fully transparent) .. 1.0 (opaque). */
    val opacity: Double,
    /** Stack position, 0-based, unique within the preset; 0 is the bottom layer. */
    val order: Int
)

/**
 * A map preset as a data document: a saved, named, reorderable stack of
 * map-catalog layers. This is the unit a user authors and shares; Room
 * persists it as [MapPresetEntity] + [MapPresetLayerEntity] rows. The
 * document carries no timestamps — those are local storage metadata on the
 * entities, not part of the shared shape.
 */
@Serializable
data class MapPresetDocument(
    /** Stable id, e.g. `huntingdog.hunt-stand`. Unique within the vault. */
    val id: String,
    /** Name shown in the preset picker. */
    val name: String,
    /** Preset-schema version this document follows. Currently always 1. */
    val schemaVersion: Int = 1,
    /** Document version, incremented when the preset is edited (sync). */
    val version: Long = 1,
    /** The layer stack, in display order (0 first). May be empty. */
    val layers: List<MapPresetLayerDoc> = emptyList()
) {
    companion object {
        /**
         * Build a preset from a catalog default stack: one layer per
         * (source id, catalog `default_opacity`) pair, in stack order. A
         * null catalog default seeds fully opaque (1.0). The catalog
         * default is validated by [MapPresetPolicy.forStorage] on save;
         * a bad catalog value fails there, not silently here.
         */
        fun fromCatalogStack(
            id: String,
            name: String,
            sources: List<Pair<String, Double?>>
        ): MapPresetDocument =
            MapPresetPolicy.forStorage(
                MapPresetDocument(
                    id = id,
                    name = name,
                    layers = sources.mapIndexed { index, (sourceId, defaultOpacity) ->
                        MapPresetLayerDoc(
                            id = java.util.UUID.randomUUID().toString(),
                            sourceId = sourceId,
                            opacity = defaultOpacity ?: 1.0,
                            order = index
                        )
                    }
                )
            )
    }
}

/** JSON load/save for [MapPresetDocument]; unknown keys are ignored (forward-compatible). */
object MapPresetDocumentJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(jsonText: String): MapPresetDocument = json.decodeFromString(jsonText)
    fun toJson(document: MapPresetDocument): String = json.encodeToString(document)
}

/**
 * A saved map preset: the named row. Layers live in [MapPresetLayerEntity]
 * and are deleted with the preset (ON DELETE CASCADE).
 */
@Entity(tableName = "map_presets")
data class MapPresetEntity(
    @PrimaryKey @ColumnInfo(name = "preset_id") val id: String,
    val name: String,
    /** Document version, incremented when the preset is edited (sync). */
    val version: Long = 1,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc") val updatedAtUtc: Long
)

/**
 * One layer of a saved preset: which catalog source, at what opacity, in
 * what stack position. `sourceId` is a plain string, not a foreign key —
 * the catalog is a shipped JSON file, not a Room table. The unique
 * (preset_id, layer_order) index makes the stack order well-defined;
 * idx_preset_layer_preset keeps the FK child column indexed (the
 * field_journal_entries precedent).
 */
@Entity(
    tableName = "map_preset_layers",
    foreignKeys = [ForeignKey(
        entity = MapPresetEntity::class, parentColumns = ["preset_id"], childColumns = ["preset_id"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [
        Index(value = ["preset_id"], name = "idx_preset_layer_preset"),
        Index(value = ["preset_id", "layer_order"], name = "idx_preset_layer_order", unique = true)
    ]
)
data class MapPresetLayerEntity(
    @PrimaryKey @ColumnInfo(name = "layer_id") val id: String,
    @ColumnInfo(name = "preset_id") val presetId: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    /** Per-layer opacity, 0.0 (fully transparent) .. 1.0 (opaque). */
    val opacity: Double,
    /** Stack position, 0-based, unique within the preset; 0 is the bottom layer. */
    @ColumnInfo(name = "layer_order") val order: Int
)

/**
 * Saved per-overlay opacity state, keyed by catalog source id — Gaia's
 * MapOverlay (opacity + two timestamps). This is the memory a new layer's
 * opacity seeds from: a source the user already tuned keeps its opacity
 * when it is added to a preset (see [MapPresetRepository.seedOpacity]).
 * It is not a preset member; it survives preset deletion.
 */
@Entity(tableName = "map_overlays")
data class MapOverlayEntity(
    /** Map-catalog source id; the overlay's saved state is keyed by its source. */
    @PrimaryKey @ColumnInfo(name = "overlay_id") val id: String,
    /** Saved opacity, 0.0 (fully transparent) .. 1.0 (opaque). */
    val opacity: Double,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc") val updatedAtUtc: Long
)

@Dao
interface MapPresetDao {
    @Query("SELECT * FROM map_presets ORDER BY name, preset_id")
    fun observePresets(): Flow<List<MapPresetEntity>>

    @Query("SELECT * FROM map_presets ORDER BY name, preset_id")
    suspend fun presets(): List<MapPresetEntity>

    @Query("SELECT * FROM map_presets WHERE preset_id = :presetId")
    suspend fun presetById(presetId: String): MapPresetEntity?

    @Query("SELECT * FROM map_preset_layers WHERE preset_id = :presetId ORDER BY layer_order, layer_id")
    suspend fun layersForPreset(presetId: String): List<MapPresetLayerEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPreset(preset: MapPresetEntity)

    @Update
    suspend fun updatePreset(preset: MapPresetEntity): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLayers(layers: List<MapPresetLayerEntity>)

    @Query("DELETE FROM map_preset_layers WHERE preset_id = :presetId")
    suspend fun deleteLayersForPreset(presetId: String)

    @Query("DELETE FROM map_preset_layers WHERE layer_id = :layerId")
    suspend fun deleteLayer(layerId: String)

    @Query("SELECT * FROM map_overlays WHERE overlay_id = :sourceId")
    suspend fun overlayById(sourceId: String): MapOverlayEntity?

    @Query("SELECT * FROM map_overlays ORDER BY overlay_id")
    suspend fun overlays(): List<MapOverlayEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOverlay(overlay: MapOverlayEntity)

    @Query("DELETE FROM map_overlays WHERE overlay_id = :sourceId")
    suspend fun deleteOverlay(sourceId: String)

    @Query("SELECT COUNT(*) FROM map_presets")
    suspend fun presetCount(): Int

    @Query("DELETE FROM map_presets WHERE preset_id = :presetId")
    suspend fun deletePresetRow(presetId: String)

    /**
     * Replace a preset's rows wholesale: insert or update the preset row,
     * then replace its layer rows. The layer delete is explicit even
     * though the FK is ON DELETE CASCADE, so the two stay in step even
     * where foreign-key enforcement is off.
     */
    @Transaction
    suspend fun savePreset(preset: MapPresetEntity, layers: List<MapPresetLayerEntity>) {
        if (presetById(preset.id) == null) insertPreset(preset) else updatePreset(preset)
        deleteLayersForPreset(preset.id)
        if (layers.isNotEmpty()) insertLayers(layers)
    }

    /** Delete a preset and its layers. Saved overlay opacities are untouched. */
    @Transaction
    suspend fun deletePreset(presetId: String) {
        deleteLayersForPreset(presetId)
        deletePresetRow(presetId)
    }
}

object MapPresetPolicy {
    const val CURRENT_SCHEMA_VERSION = 1
    const val MAX_NAME_CHARS = 256
    const val MAX_LAYERS = 64

    fun forStorage(layer: MapPresetLayerDoc): MapPresetLayerDoc {
        require(layer.id.isNotBlank() && layer.sourceId.isNotBlank()) {
            "Preset layer ID and source ID are required"
        }
        require(layer.opacity in 0.0..1.0) {
            "Preset layer opacity must be 0.0..1.0, got ${layer.opacity}"
        }
        require(layer.order >= 0) { "Preset layer order must be >= 0" }
        return layer
    }

    fun forStorage(document: MapPresetDocument): MapPresetDocument {
        require(document.id.isNotBlank() && document.name.isNotBlank()) {
            "Preset ID and name are required"
        }
        require(document.name.length <= MAX_NAME_CHARS) {
            "Preset name exceeds $MAX_NAME_CHARS characters"
        }
        require(document.schemaVersion == CURRENT_SCHEMA_VERSION) {
            "Unsupported preset schema version ${document.schemaVersion}"
        }
        require(document.version >= 1) { "Preset version must be >= 1" }
        require(document.layers.size <= MAX_LAYERS) {
            "Preset exceeds $MAX_LAYERS layers"
        }
        val orders = document.layers.map { it.order }
        require(orders.size == orders.toSet().size) { "Preset layer orders must be unique" }
        require(orders.sorted() == (0 until document.layers.size).toList()) {
            "Preset layer orders must be 0-based and contiguous"
        }
        document.layers.forEach { forStorage(it) }
        return document
    }

    fun forStorage(overlay: MapOverlayEntity): MapOverlayEntity {
        require(overlay.id.isNotBlank()) { "Overlay source ID is required" }
        require(overlay.opacity in 0.0..1.0) {
            "Overlay opacity must be 0.0..1.0, got ${overlay.opacity}"
        }
        require(overlay.createdAtUtc >= 0 && overlay.updatedAtUtc >= overlay.createdAtUtc) {
            "Overlay timestamps must be non-negative and ordered"
        }
        return overlay
    }
}

/**
 * Opacity seed precedence for a new layer: a saved overlay opacity wins,
 * then the catalog source's `default_opacity`, then fully opaque. A saved
 * 0.0 is a real value, not "absent" — it wins over any catalog default.
 */
fun resolveSeedOpacity(savedOverlayOpacity: Double?, catalogDefaultOpacity: Double?): Double {
    require(savedOverlayOpacity == null || savedOverlayOpacity in 0.0..1.0) {
        "Saved overlay opacity must be 0.0..1.0, got $savedOverlayOpacity"
    }
    require(catalogDefaultOpacity == null || catalogDefaultOpacity in 0.0..1.0) {
        "Catalog default opacity must be 0.0..1.0, got $catalogDefaultOpacity"
    }
    return savedOverlayOpacity ?: catalogDefaultOpacity ?: 1.0
}

/**
 * Move [layerId] to [newOrder] in an order-sorted layer list, renumbering
 * 0..n-1. Pure; the repository loads, reorders, and saves. The target is
 * clamped into range, so moving past the end lands last.
 */
fun reorderLayers(
    layers: List<MapPresetLayerEntity>,
    layerId: String,
    newOrder: Int
): List<MapPresetLayerEntity> {
    val sorted = layers.sortedBy { it.order }
    val index = sorted.indexOfFirst { it.id == layerId }
    require(index >= 0) { "Unknown preset layer: $layerId" }
    val moved = sorted.toMutableList()
    val layer = moved.removeAt(index)
    moved.add(newOrder.coerceIn(0, moved.size), layer)
    return moved.mapIndexed { i, l -> l.copy(order = i) }
}

/** Rows for a validated document. Layer ids come from the document, so a round-trip is stable. */
fun MapPresetDocument.toEntities(nowUtc: Long): Pair<MapPresetEntity, List<MapPresetLayerEntity>> =
    MapPresetEntity(id, name, version, nowUtc, nowUtc) to layers.map {
        MapPresetLayerEntity(it.id, id, it.sourceId, it.opacity, it.order)
    }

/** Rebuild a document from its stored rows; layers come back in stack order. */
fun MapPresetEntity.toDocument(layers: List<MapPresetLayerEntity>): MapPresetDocument =
    MapPresetDocument(
        id = id,
        name = name,
        schemaVersion = MapPresetPolicy.CURRENT_SCHEMA_VERSION,
        version = version,
        layers = layers.sortedBy { it.order }.map {
            MapPresetLayerDoc(it.id, it.sourceId, it.opacity, it.order)
        }
    )

/**
 * Room persistence for map presets. The DAO is raw; this class owns
 * validation, document mapping, and the seed/reorder rules. No UI or sync
 * caller exists yet — the repository is the wireable seam for both.
 */
class MapPresetRepository(private val dao: MapPresetDao) {
    val presets = dao.observePresets()

    suspend fun loadPreset(presetId: String): MapPresetDocument? {
        val preset = dao.presetById(presetId) ?: return null
        return preset.toDocument(dao.layersForPreset(presetId))
    }

    suspend fun presetCount(): Int = dao.presetCount()

    /**
     * Save a preset document. A re-save keeps the stored `createdAtUtc`
     * and bumps `updatedAtUtc`; the document version is stored as given
     * (the caller / sync layer owns versioning).
     */
    suspend fun savePreset(document: MapPresetDocument, nowUtc: Long) {
        val stored = MapPresetPolicy.forStorage(document)
        val existing = dao.presetById(stored.id)
        val (preset, layers) = stored.toEntities(nowUtc)
        val stamped = if (existing == null) preset else preset.copy(createdAtUtc = existing.createdAtUtc)
        dao.savePreset(stamped, layers)
    }

    suspend fun deletePreset(presetId: String) = dao.deletePreset(presetId)

    suspend fun moveLayer(presetId: String, layerId: String, newOrder: Int, nowUtc: Long) {
        val preset = checkNotNull(dao.presetById(presetId)) { "Unknown map preset: $presetId" }
        val reordered = reorderLayers(dao.layersForPreset(presetId), layerId, newOrder)
        dao.savePreset(preset.copy(updatedAtUtc = nowUtc), reordered)
    }

    suspend fun setLayerOpacity(presetId: String, layerId: String, opacity: Double, nowUtc: Long) {
        require(opacity in 0.0..1.0) { "Preset layer opacity must be 0.0..1.0, got $opacity" }
        val preset = checkNotNull(dao.presetById(presetId)) { "Unknown map preset: $presetId" }
        val layers = dao.layersForPreset(presetId)
        require(layers.any { it.id == layerId }) { "Unknown preset layer: $layerId" }
        dao.savePreset(
            preset.copy(updatedAtUtc = nowUtc),
            layers.map { if (it.id == layerId) it.copy(opacity = opacity) else it }
        )
    }

    /** Saved per-overlay opacity for [sourceId], or null when the overlay was never saved. */
    suspend fun overlayOpacity(sourceId: String): Double? = dao.overlayById(sourceId)?.opacity

    suspend fun saveOverlayOpacity(sourceId: String, opacity: Double, nowUtc: Long) {
        val existing = dao.overlayById(sourceId)
        val overlay = MapPresetPolicy.forStorage(
            MapOverlayEntity(sourceId, opacity, existing?.createdAtUtc ?: nowUtc, nowUtc)
        )
        dao.upsertOverlay(overlay)
    }

    /**
     * Opacity to seed a new layer for [sourceId]: the saved overlay
     * opacity wins, then the catalog source's `default_opacity`, then 1.0.
     * Pass the catalog default as `MapCatalog.source(id)?.defaultOpacity`
     * — the catalog lives in `core/map/MapCatalog.kt` (wave-4 item 01) and
     * is not imported here, so the caller supplies the value.
     */
    suspend fun seedOpacity(sourceId: String, catalogDefaultOpacity: Double?): Double =
        resolveSeedOpacity(dao.overlayById(sourceId)?.opacity, catalogDefaultOpacity)
}
