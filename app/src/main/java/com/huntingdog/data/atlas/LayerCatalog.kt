// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.atlas

import java.io.Closeable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

// Layer catalog as a versioned, shippable SQLite stylesheet database
// (REA pass 2, pattern 8B — onX Hunt, ideas-only, fresh reimplementation).
//
// The catalog is data, not code: one queryable file holds the stylesheet,
// its tile sources, its layers (draw order, zoom bands, layout/paint JSON),
// the basemap presets, and the filter/subscription tags. The app ships a
// seed copy (assets/db/layer_catalog_seed.db, built by
// etl/build_layer_catalog_seed.py) and updates it later with versioned
// increments through LayerCatalogSync; the sync service itself is
// follow-up work.
//
// Rules carried over from the reference design:
//   - basemap-vs-data-layer split: basemaps render underneath, data
//     layers toggle above them. A layer is one or the other, never both.
//   - elevation is a separate DEM source (kind raster-dem), never a
//     rendered layer by itself: hillshade/slope layers read a DEM source.
//   - per-layer zoom bands are the visibility rule: a layer renders only
//     while minZoom <= zoom <= maxZoom.
//   - `tier` is DATA ONLY. Nothing in this file, and no code in this repo,
//     reads tier to gate access. HuntingDog does not copy the reference
//     app's subscription paywall; tier records which catalog rows
//     originated as premium-tier rows so a future, separately decided
//     entitlement rule has honest metadata to read.

enum class SourceKind { VECTOR, RASTER, RASTER_DEM, GEOJSON }

enum class LayerKind { BASEMAP, DATA }

enum class LayerType { FILL, LINE, CIRCLE, RASTER, HILLSHADE, SYMBOL }

data class CatalogStylesheet(
    val name: String,
    val version: Int,
    val builtAtUtc: String
) {
    init {
        require(version >= 1) { "Stylesheet version must be >= 1" }
    }
}

data class CatalogSource(
    val id: String,
    val kind: SourceKind,
    /** Tile URL template in {z}/{x}/{y} form, or null when the source is served from an offline pack or unwired. */
    val urlTemplate: String?,
    val tileSize: Int?,
    val minZoom: Int,
    val maxZoom: Int,
    val attribution: String
) {
    init {
        require(id.matches(IDENTIFIER)) { "Invalid source id: $id" }
        require(minZoom in 0..22 && maxZoom in 0..22 && minZoom <= maxZoom) {
            "Source $id has an invalid zoom band $minZoom..$maxZoom"
        }
        require(urlTemplate == null || ("{z}" in urlTemplate && "{x}" in urlTemplate && "{y}" in urlTemplate)) {
            "Source $id urlTemplate must be a {z}/{x}/{y} template"
        }
    }
}

data class CatalogLayer(
    val id: String,
    val sourceId: String,
    val kind: LayerKind,
    val type: LayerType,
    val name: String,
    val drawOrder: Int,
    val minZoom: Int,
    val maxZoom: Int,
    val layoutJson: String,
    val paintJson: String,
    val defaultVisible: Boolean,
    /** Data only. No access enforcement reads this field. */
    val tier: String,
    val tags: List<String> = emptyList()
) {
    init {
        require(id.matches(IDENTIFIER)) { "Invalid layer id: $id" }
        require(drawOrder >= 0) { "Layer $id has a negative draw order" }
        require(minZoom in 0..22 && maxZoom in 0..22 && minZoom <= maxZoom) {
            "Layer $id has an invalid zoom band $minZoom..$maxZoom"
        }
        require(tier in setOf("free", "pro")) { "Layer $id has an unknown tier: $tier" }
    }

    /** The zoom-band visibility rule: this layer renders only at these zooms. */
    fun isVisibleAtZoom(zoom: Int): Boolean = zoom in minZoom..maxZoom

    fun layout(): JsonObject = Json.parseToJsonElement(layoutJson).jsonObject
    fun paint(): JsonObject = Json.parseToJsonElement(paintJson).jsonObject
}

data class CatalogBasemap(
    val id: String,
    val name: String,
    val description: String,
    /** Layer ids in render order (basemap_layer.position). */
    val layerIds: List<String>
) {
    init {
        require(id.matches(IDENTIFIER)) { "Invalid basemap id: $id" }
        require(layerIds.isNotEmpty()) { "Basemap $id needs at least one layer" }
    }
}

/** A versioned stylesheet increment: layer upserts + layer deletes that move the catalog one version forward. */
data class CatalogIncrement(
    val version: Int,
    val upserts: List<CatalogLayer> = emptyList(),
    val deletes: List<String> = emptyList(),
    val appliedAtUtc: String
) {
    init {
        require(version >= 2) { "Increments start at version 2; version 1 is the shipped seed" }
        require(upserts.isNotEmpty() || deletes.isNotEmpty()) { "An increment must change at least one layer" }
    }

    val changeCount: Int get() = upserts.size + deletes.size
}

private val IDENTIFIER = Regex("[a-z0-9-]+")

class LayerCatalogRepository(private val query: ReferenceQuery) : Closeable {
    fun stylesheet(): CatalogStylesheet {
        val row = query.rows("SELECT stylesheet_name, version, built_at_utc FROM catalog_meta LIMIT 1").singleOrNull()
            ?: error("Layer catalog has no stylesheet row")
        return CatalogStylesheet(
            row.required("stylesheet_name"),
            row.required("version").toInt(),
            row.required("built_at_utc")
        )
    }

    fun sources(): List<CatalogSource> = query.rows(
        "SELECT source_id, kind, url_template, tile_size, min_zoom, max_zoom, attribution " +
            "FROM catalog_source ORDER BY source_id"
    ).map {
        CatalogSource(
            it.required("source_id"),
            SourceKind.valueOf(it.required("kind").uppercase().replace('-', '_')),
            it["url_template"],
            it["tile_size"]?.toInt(),
            it.required("min_zoom").toInt(),
            it.required("max_zoom").toInt(),
            it.required("attribution")
        )
    }

    fun layers(): List<CatalogLayer> = query.rows("$LAYERS_SQL GROUP BY l.layer_id ORDER BY l.draw_order").map(::toLayer)

    /** Layers visible at this zoom, in draw order — the zoom band is the visibility rule. */
    fun visibleLayers(zoom: Int): List<CatalogLayer> {
        require(zoom in 0..22) { "Zoom $zoom is outside 0..22" }
        return query.rows(
            "$LAYERS_SQL WHERE ? BETWEEN l.min_zoom AND l.max_zoom GROUP BY l.layer_id ORDER BY l.draw_order",
            listOf(zoom.toString())
        ).map(::toLayer)
    }

    fun basemapLayers(): List<CatalogLayer> = layers().filter { it.kind == LayerKind.BASEMAP }
    fun dataLayers(): List<CatalogLayer> = layers().filter { it.kind == LayerKind.DATA }

    fun basemaps(): List<CatalogBasemap> = query.rows(
        "SELECT basemap_id, name, description FROM catalog_basemap ORDER BY basemap_id"
    ).map {
        val id = it.required("basemap_id")
        val layerIds = query.rows(
            "SELECT layer_id FROM basemap_layer WHERE basemap_id = ? ORDER BY position", listOf(id)
        ).map { row -> row.required("layer_id") }
        CatalogBasemap(id, it.required("name"), it.required("description"), layerIds)
    }

    /** The layers composing one basemap preset, in render order. */
    fun layersForBasemap(basemapId: String): List<CatalogLayer> {
        require(basemapId.matches(IDENTIFIER)) { "Invalid basemap id: $basemapId" }
        return query.rows(
            "$LAYERS_SQL JOIN basemap_layer bl ON bl.layer_id = l.layer_id " +
                "WHERE bl.basemap_id = ? GROUP BY l.layer_id ORDER BY bl.position",
            listOf(basemapId)
        ).map(::toLayer)
    }

    override fun close() = query.close()

    private fun toLayer(row: Map<String, String?>): CatalogLayer = CatalogLayer(
        id = row.required("layer_id"),
        sourceId = row.required("source_id"),
        kind = LayerKind.valueOf(row.required("kind").uppercase()),
        type = LayerType.valueOf(row.required("type").uppercase()),
        name = row.required("name"),
        drawOrder = row.required("draw_order").toInt(),
        minZoom = row.required("min_zoom").toInt(),
        maxZoom = row.required("max_zoom").toInt(),
        layoutJson = row.required("layout_json"),
        paintJson = row.required("paint_json"),
        defaultVisible = row.required("default_visible") == "1",
        tier = row.required("tier"),
        tags = row["tags"].orEmpty().split(",").filter { it.isNotBlank() }.sorted()
    )

    companion object {
        private const val LAYERS_SQL =
            "SELECT l.layer_id, l.source_id, l.kind, l.type, l.name, l.draw_order, " +
                "l.min_zoom, l.max_zoom, l.layout_json, l.paint_json, l.default_visible, l.tier, " +
                "COALESCE(GROUP_CONCAT(t.tag, ','), '') AS tags " +
                "FROM catalog_layer l LEFT JOIN catalog_tag t ON t.layer_id = l.layer_id"
    }
}

private fun Map<String, String?>.required(key: String): String =
    requireNotNull(get(key)) { "Layer catalog is missing required metadata: $key" }

/**
 * Applies one stylesheet increment to a writable catalog, transactionally.
 * Increments are strictly sequential: an increment for version N applies
 * only on top of version N - 1. A gap, a replay, or an out-of-order
 * increment is rejected before anything is written, so a partial or
 * duplicated sync can never leave the catalog half-updated.
 *
 * The sync service that fetches increments is follow-up work; this is the
 * apply side it will call.
 */
object LayerCatalogSync {
    fun applyIncrement(writer: CatalogWriter, currentVersion: Int, increment: CatalogIncrement): Int {
        require(increment.version == currentVersion + 1) {
            "Increment version ${increment.version} does not follow current version $currentVersion"
        }
        writer.transaction {
            for (layer in increment.upserts) {
                writer.exec(
                    "INSERT OR REPLACE INTO catalog_layer " +
                        "(layer_id, source_id, kind, type, name, draw_order, min_zoom, max_zoom, " +
                        "layout_json, paint_json, default_visible, tier) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    listOf(
                        layer.id, layer.sourceId, layer.kind.name.lowercase(), layer.type.name.lowercase(),
                        layer.name, layer.drawOrder.toString(), layer.minZoom.toString(), layer.maxZoom.toString(),
                        layer.layoutJson, layer.paintJson, if (layer.defaultVisible) "1" else "0", layer.tier
                    )
                )
                writer.exec("DELETE FROM catalog_tag WHERE layer_id = ?", listOf(layer.id))
                for (tag in layer.tags) {
                    writer.exec("INSERT INTO catalog_tag VALUES (?, ?)", listOf(layer.id, tag))
                }
            }
            for (layerId in increment.deletes) {
                // FK order: basemap_layer and catalog_tag both reference
                // catalog_layer, so they must be deleted before it.
                writer.exec("DELETE FROM basemap_layer WHERE layer_id = ?", listOf(layerId))
                writer.exec("DELETE FROM catalog_tag WHERE layer_id = ?", listOf(layerId))
                writer.exec("DELETE FROM catalog_layer WHERE layer_id = ?", listOf(layerId))
            }
            writer.exec(
                "UPDATE catalog_meta SET version = ? WHERE stylesheet_name = " +
                    "(SELECT stylesheet_name FROM catalog_meta LIMIT 1)",
                listOf(increment.version.toString())
            )
            writer.exec(
                "INSERT INTO catalog_increment VALUES (?, ?, ?)",
                listOf(increment.version.toString(), increment.appliedAtUtc, increment.changeCount.toString())
            )
        }
        return increment.version
    }
}

/** Minimal write surface the sync apply side needs. Read path stays on [ReferenceQuery]. */
interface CatalogWriter {
    fun exec(sql: String, args: List<String> = emptyList())
    fun transaction(block: () -> Unit)
}
