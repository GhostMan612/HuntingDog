// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Offline terrain tile store (REA pass 2, pattern 1E — Meshtastic, GPL-3.0,
// ideas-only): the tile store behind the single offline-terrain region.
// Fresh HuntingDog reimplementation from the described behavior only — the
// tile format below is HuntingDog's own design, not Meshtastic's. No
// Meshtastic code was read or copied. HuntingDog stays MIT.

package com.huntingdog.core.map

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * One elevation tile: a [rows] x [cols] grid of elevations in whole meters,
 * row-major, row 0 on the north edge. [NODATA] marks a cell with no elevation
 * (ocean, void, unmeasured); sampling skips nodata cells instead of treating
 * them as sea level.
 *
 * The on-disk form is the `.hdt` grid: 4-byte magic `HDT1`, then five
 * big-endian int32 values (zoom, x, y, rows, cols), then rows*cols big-endian
 * int16 elevations. [encode]/[decode] are the whole format — a tile file is
 * exactly [HEADER_BYTES] + 2 * rows * cols bytes, and [decode] rejects
 * anything else, so a truncated or foreign file can never be mistaken for a
 * tile.
 */
data class TerrainTile(
    val zoom: Int,
    val x: Int,
    val y: Int,
    val rows: Int,
    val cols: Int,
    val elevations: ShortArray
) {
    init {
        require(zoom in 0..TileEstimate.MAX_ZOOM) { "zoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        val tilesPerSide = 1 shl zoom
        require(x in 0 until tilesPerSide) { "x must be in [0, $tilesPerSide) at zoom $zoom" }
        require(y in 0 until tilesPerSide) { "y must be in [0, $tilesPerSide) at zoom $zoom" }
        require(rows in 1..MAX_GRID && cols in 1..MAX_GRID) { "rows/cols must be in [1, $MAX_GRID]" }
        require(elevations.size == rows * cols) { "elevations must hold rows*cols values" }
    }

    /** Elevation in meters at ([row], [col]); row 0 is the north edge. */
    fun elevationAt(row: Int, col: Int): Short {
        require(row in 0 until rows && col in 0 until cols) { "Cell ($row, $col) is outside the ${rows}x$cols grid" }
        return elevations[row * cols + col]
    }

    // ShortArray is referential in a data class; compare by content.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TerrainTile) return false
        return zoom == other.zoom && x == other.x && y == other.y &&
            rows == other.rows && cols == other.cols && elevations.contentEquals(other.elevations)
    }

    override fun hashCode(): Int {
        var result = zoom
        result = 31 * result + x
        result = 31 * result + y
        result = 31 * result + rows
        result = 31 * result + cols
        result = 31 * result + elevations.contentHashCode()
        return result
    }

    override fun toString(): String = "TerrainTile(z=$zoom, x=$x, y=$y, ${rows}x$cols)"

    companion object {
        const val MAGIC = "HDT1"
        const val NODATA: Short = Short.MIN_VALUE
        const val MAX_GRID = 512
        const val HEADER_BYTES = 24

        /** Serializes [tile] to the `.hdt` grid format. */
        fun encode(tile: TerrainTile): ByteArray {
            val buffer = ByteBuffer.allocate(HEADER_BYTES + 2 * tile.rows * tile.cols)
                .order(ByteOrder.BIG_ENDIAN)
            buffer.put(MAGIC.toByteArray(Charsets.US_ASCII))
            buffer.putInt(tile.zoom)
            buffer.putInt(tile.x)
            buffer.putInt(tile.y)
            buffer.putInt(tile.rows)
            buffer.putInt(tile.cols)
            tile.elevations.forEach { buffer.putShort(it) }
            return buffer.array()
        }

        /** Parses `.hdt` bytes. Throws [IllegalArgumentException] on bad magic, bad header, or wrong length. */
        fun decode(bytes: ByteArray): TerrainTile {
            require(bytes.size >= HEADER_BYTES) { "Terrain tile is shorter than the $HEADER_BYTES-byte header" }
            require(bytes.copyOfRange(0, 4).contentEquals(MAGIC.toByteArray(Charsets.US_ASCII))) {
                "Terrain tile has the wrong magic (expected $MAGIC)"
            }
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            header.position(4)
            val zoom = header.int
            val x = header.int
            val y = header.int
            val rows = header.int
            val cols = header.int
            require(rows in 1..MAX_GRID && cols in 1..MAX_GRID) { "Terrain tile grid must be in [1, $MAX_GRID] per side" }
            require(bytes.size == HEADER_BYTES + 2 * rows * cols) {
                "Terrain tile length ${bytes.size} does not match its ${rows}x$cols grid"
            }
            val elevations = ShortArray(rows * cols) { header.short }
            return TerrainTile(zoom, x, y, rows, cols, elevations)
        }
    }
}

/**
 * Slippy-map sampling math for terrain tiles: where a coordinate falls inside
 * its tile, and bilinear interpolation over the tile grid. Same Web Mercator
 * projection [TileEstimate] counts tiles with, so a sampled point agrees with
 * the tile the renderer would request.
 */
object TerrainSampling {

    /** A coordinate's tile plus its fractional position inside that tile (0..1 on each axis). */
    data class TilePosition(val x: Int, val y: Int, val fracX: Double, val fracY: Double)

    /** Tile and fractional position for ([lat], [lon]) at [zoom]. Fraction 0 is the tile's west/north edge. */
    fun tilePosition(lat: Double, lon: Double, zoom: Int): TilePosition {
        require(zoom in 0..TileEstimate.MAX_ZOOM) { "zoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        require(lat.isFinite() && lat in -90.0..90.0) { "Latitude must be in [-90, 90]" }
        require(lon.isFinite() && lon in -180.0..180.0) { "Longitude must be in [-180, 180]" }
        val tilesPerSide = 1L shl zoom
        val side = tilesPerSide.toDouble()
        val xFloat = (lon + 180.0) / 360.0 * side
        val x = floor(xFloat).toLong().coerceIn(0, tilesPerSide - 1).toInt()
        val fracX = (xFloat - floor(xFloat)).coerceIn(0.0, 1.0)
        val clampedLat = lat.coerceIn(-TileEstimate.MAX_MERCATOR_LATITUDE, TileEstimate.MAX_MERCATOR_LATITUDE)
        val latRad = clampedLat * PI / 180.0
        val mercator = ln(tan(latRad) + 1.0 / cos(latRad)) / PI
        val yFloat = (1.0 - mercator) / 2.0 * side
        val y = floor(yFloat).toLong().coerceIn(0, tilesPerSide - 1).toInt()
        val fracY = (yFloat - floor(yFloat)).coerceIn(0.0, 1.0)
        return TilePosition(x, y, fracX, fracY)
    }

    /**
     * Bilinear interpolation of [tile] at fractional position ([fracX],
     * [fracY]). Nodata corners are skipped and the remaining weights
     * renormalized, so a tile that is half void still answers from its valid
     * half. Returns null only when every corner is nodata.
     */
    fun sample(tile: TerrainTile, fracX: Double, fracY: Double): Double? {
        require(fracX.isFinite() && fracX in 0.0..1.0) { "fracX must be in [0, 1]" }
        require(fracY.isFinite() && fracY in 0.0..1.0) { "fracY must be in [0, 1]" }
        val gx = fracX * (tile.cols - 1)
        val gy = fracY * (tile.rows - 1)
        val x0 = floor(gx).toInt().coerceIn(0, tile.cols - 1)
        val x1 = (x0 + 1).coerceAtMost(tile.cols - 1)
        val y0 = floor(gy).toInt().coerceIn(0, tile.rows - 1)
        val y1 = (y0 + 1).coerceAtMost(tile.rows - 1)
        val fx = (gx - x0).coerceIn(0.0, 1.0)
        val fy = (gy - y0).coerceIn(0.0, 1.0)
        var weightedSum = 0.0
        var weightSum = 0.0
        // Corners: (x0,y0) (1-fx)(1-fy), (x1,y0) fx(1-fy), (x0,y1) (1-fx)fy, (x1,y1) fx*fy.
        listOf(
            Triple(x0, y0, (1 - fx) * (1 - fy)),
            Triple(x1, y0, fx * (1 - fy)),
            Triple(x0, y1, (1 - fx) * fy),
            Triple(x1, y1, fx * fy)
        ).forEach { (col, row, weight) ->
            val value = tile.elevationAt(row, col)
            if (value != TerrainTile.NODATA) {
                weightedSum += weight * value.toDouble()
                weightSum += weight
            }
        }
        return if (weightSum == 0.0) null else weightedSum / weightSum
    }
}

/**
 * File store for terrain tiles: `<tilesDirectory>/<zoom>/<x>/<y>.hdt`.
 * Pure Kotlin and unit-testable with no Android APIs. Tiles are written via a
 * staging file + atomic move (same pattern [OfflineMapPackManager] uses for
 * pack data), so a crash mid-write never leaves a half tile behind. A file
 * that fails to decode is treated as missing — [readTile] returns null
 * instead of throwing — so one corrupt tile cannot take out elevation lookup
 * for the whole region.
 */
class TerrainTileStore(private val tilesDirectory: File) {

    /** Stores [tile], replacing any tile already at its coordinates. */
    fun writeTile(tile: TerrainTile) {
        val dir = File(tilesDirectory, "${tile.zoom}/${tile.x}")
        check(dir.isDirectory || dir.mkdirs()) { "Could not create terrain tile directory $dir" }
        val target = File(dir, "${tile.y}.hdt")
        val staging = File(dir, "${tile.y}.hdt.pending")
        try {
            staging.outputStream().use { out ->
                out.write(TerrainTile.encode(tile))
                out.fd.sync()
            }
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
    }

    /** The tile at ([zoom], [x], [y]), or null when it is missing or undecodable. */
    fun readTile(zoom: Int, x: Int, y: Int): TerrainTile? {
        val file = File(tilesDirectory, "$zoom/$x/$y.hdt")
        if (!file.isFile) return null
        return runCatching { TerrainTile.decode(file.readBytes()) }.getOrNull()
    }

    /** The tile covering ([lat], [lon]) at [zoom], or null when there is none. */
    fun readTileAt(lat: Double, lon: Double, zoom: Int): TerrainTile? {
        val pos = TerrainSampling.tilePosition(lat, lon, zoom)
        return readTile(zoom, pos.x, pos.y)
    }

    /** Deletes every stored tile. Returns true when any tile was present. */
    fun deleteAllTiles(): Boolean {
        val hadTiles = tileCount() > 0
        tilesDirectory.deleteRecursively()
        return hadTiles
    }

    /** How many `.hdt` tiles are stored. */
    fun tileCount(): Int =
        if (!tilesDirectory.isDirectory) 0
        else tilesDirectory.walkTopDown().count { it.isFile && it.name.endsWith(".hdt") }

    /** Total bytes of stored `.hdt` tiles. */
    fun totalBytes(): Long =
        if (!tilesDirectory.isDirectory) 0L
        else tilesDirectory.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".hdt") }.sumOf { it.length() }

    /**
     * Elevation in meters at ([lat], [lon]), or null when no tile covers the
     * point. Tries the finest zoom first ([maxZoom] down to [minZoom]) and
     * falls back to coarser tiles when the finer tile is missing or entirely
     * nodata at that point.
     */
    fun elevationAt(lat: Double, lon: Double, minZoom: Int, maxZoom: Int): Double? {
        require(minZoom in 0..TileEstimate.MAX_ZOOM) { "minZoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        require(maxZoom in 0..TileEstimate.MAX_ZOOM) { "maxZoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        require(minZoom <= maxZoom) { "minZoom must be <= maxZoom" }
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        for (zoom in maxZoom downTo minZoom) {
            val pos = TerrainSampling.tilePosition(lat, lon, zoom)
            val tile = readTile(zoom, pos.x, pos.y) ?: continue
            TerrainSampling.sample(tile, pos.fracX, pos.fracY)?.let { return it }
        }
        return null
    }
}
