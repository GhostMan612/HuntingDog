// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * A geographic bounding box in decimal degrees.
 *
 * Latitude is clamped to the Web Mercator limit (+/-85.05112878) because the
 * slippy-map projection is undefined at the poles. Longitude is in [-180, 180];
 * a box with [minLon] > [maxLon] describes a region that crosses the
 * antimeridian (e.g. minLon = 170, maxLon = -170).
 */
data class GeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    init {
        require(minLat in -90.0..90.0 && maxLat in -90.0..90.0) { "Latitude must be in [-90, 90]" }
        require(minLon in -180.0..180.0 && maxLon in -180.0..180.0) { "Longitude must be in [-180, 180]" }
        require(minLat <= maxLat) { "minLat must be <= maxLat" }
    }
}

/**
 * Honest-size estimate for an offline map pack: how many slippy-map tiles cover
 * a region across a zoom range, counted up front so the pack manager can show
 * the true download size before a download starts.
 *
 * A region that looks modest on screen can be thousands of tiles once a few
 * zoom levels are included. This is plain slippy-map arithmetic (the same
 * projection the renderer requests tiles with), so the count matches what a
 * download would actually fetch.
 *
 * Pure functions, no I/O: [OfflineMapPackManager] is the intended caller —
 * it calls [tileCount] for a pack's bounds and zoom range and shows the result
 * before the download queue starts. (Wiring is follow-up, after the queue PR
 * merges; this file deliberately has no dependency on the pack manager.)
 *
 * Reimplemented from scratch for HuntingDog (MIT). The pattern was inspired
 * by Meshtastic's TileEstimate (GPL-3.0); none of its code was used.
 */
object TileEstimate {

    /** Highest zoom level counted. Raster tile sets rarely go past 22. */
    const val MAX_ZOOM = 22

    /** Web Mercator latitude limit; the projection is undefined at the poles. */
    const val MAX_MERCATOR_LATITUDE = 85.05112878

    /**
     * Total tile count for [bounds] across [minZoom]..[maxZoom] inclusive.
     *
     * Returns a [Long]: a whole-world box at zooms 0..22 is ~2^45 tiles, far
     * past [Int.MAX_VALUE]. Callers should sanity-cap the result against
     * available storage before starting a download.
     */
    fun tileCount(bounds: GeoBounds, minZoom: Int, maxZoom: Int): Long {
        require(minZoom in 0..MAX_ZOOM) { "minZoom must be in [0, $MAX_ZOOM]" }
        require(maxZoom in 0..MAX_ZOOM) { "maxZoom must be in [0, $MAX_ZOOM]" }
        require(minZoom <= maxZoom) { "minZoom must be <= maxZoom" }
        return (minZoom..maxZoom).sumOf { zoom -> tileCountAtZoom(bounds, zoom) }
    }

    /** Tile count for [bounds] at a single zoom level. */
    fun tileCountAtZoom(bounds: GeoBounds, zoom: Int): Long {
        require(zoom in 0..MAX_ZOOM) { "zoom must be in [0, $MAX_ZOOM]" }
        val tilesPerSide = 1L shl zoom
        val xTiles = tileSpanX(bounds.minLon, bounds.maxLon, tilesPerSide)
        val yMin = tileY(bounds.maxLat, tilesPerSide)
        val yMax = tileY(bounds.minLat, tilesPerSide)
        val yTiles = (yMax - yMin + 1).coerceAtLeast(1)
        return xTiles * yTiles
    }

    /**
     * How many tile columns [minLon]..[maxLon] spans at a zoom with
     * [tilesPerSide] tiles per side. Wraps when the box crosses the antimeridian.
     */
    private fun tileSpanX(minLon: Double, maxLon: Double, tilesPerSide: Long): Long {
        val xMin = tileX(minLon, tilesPerSide)
        val xMax = tileX(maxLon, tilesPerSide)
        return if (minLon <= maxLon) {
            (xMax - xMin + 1).coerceAtLeast(1)
        } else {
            // Antimeridian crossing: columns from xMin to the edge, plus from
            // the edge to xMax.
            (tilesPerSide - xMin) + (xMax + 1)
        }
    }

    /** Tile column for a longitude, clamped to the last valid column. */
    private fun tileX(lon: Double, tilesPerSide: Long): Long =
        floor((lon + 180.0) / 360.0 * tilesPerSide).toLong()
            .coerceIn(0, tilesPerSide - 1)

    /** Tile row for a latitude, clamped to the last valid row. */
    private fun tileY(lat: Double, tilesPerSide: Long): Long {
        val clamped = lat.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
        val latRad = clamped * PI / 180.0
        val mercator = ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / PI
        return floor((1.0 - mercator) / 2.0 * tilesPerSide).toLong()
            .coerceIn(0, tilesPerSide - 1)
    }
}
