// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TerrainTileStoreTest {
    private val directory = Files.createTempDirectory("terrain-store-test").toFile()
    private fun store() = TerrainTileStore(File(directory, "tiles"))

    @After fun clean() { directory.deleteRecursively() }

    private fun flatTile(zoom: Int, x: Int, y: Int, value: Short, rows: Int = 2, cols: Int = 2): TerrainTile =
        TerrainTile(zoom, x, y, rows, cols, ShortArray(rows * cols) { value })

    @Test fun encodeDecodeRoundTrip() {
        val tile = TerrainTile(10, 512, 340, 2, 3, shortArrayOf(100, 200, 300, 400, 500, 600))
        val decoded = TerrainTile.decode(TerrainTile.encode(tile))
        assertEquals(tile, decoded)
        assertEquals(100.toShort(), decoded.elevationAt(0, 0))
        assertEquals(600.toShort(), decoded.elevationAt(1, 2))
    }

    @Test fun decodeRejectsBadMagic() {
        val bytes = TerrainTile.encode(flatTile(0, 0, 0, 42))
        bytes[0] = 'X'.code.toByte()
        assertThrows(IllegalArgumentException::class.java) { TerrainTile.decode(bytes) }
    }

    @Test fun decodeRejectsTruncatedAndTrailingBytes() {
        val bytes = TerrainTile.encode(flatTile(0, 0, 0, 42))
        assertThrows(IllegalArgumentException::class.java) { TerrainTile.decode(bytes.copyOf(bytes.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { TerrainTile.decode(bytes + byteArrayOf(0)) }
        assertThrows(IllegalArgumentException::class.java) { TerrainTile.decode(ByteArray(10)) }
    }

    @Test fun decodeRejectsOversizedGrid() {
        val tile = TerrainTile(0, 0, 0, 1, 1, shortArrayOf(7))
        val bytes = TerrainTile.encode(tile)
        // Rewrite the rows field (offset 16) to 513: header claims a grid the format forbids.
        bytes[16] = 0
        bytes[17] = 0
        bytes[18] = 2
        bytes[19] = 1
        assertThrows(IllegalArgumentException::class.java) { TerrainTile.decode(bytes) }
    }

    @Test fun tileRejectsOutOfRangeCoordinates() {
        assertThrows(IllegalArgumentException::class.java) { TerrainTile(1, 2, 0, 1, 1, shortArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { TerrainTile(0, 0, 0, 0, 2, ShortArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { TerrainTile(0, 0, 0, 2, 2, shortArrayOf(1, 2, 3)) }
    }

    @Test fun writeReadRoundTripThroughFiles() {
        val s = store()
        val tile = TerrainTile(10, 512, 340, 2, 2, shortArrayOf(100, 200, 300, 400))
        s.writeTile(tile)
        assertEquals(tile, s.readTile(10, 512, 340))
        assertEquals(1, s.tileCount())
        assertTrue(s.totalBytes() > 0)
    }

    @Test fun readTileReturnsNullWhenMissingOrCorrupt() {
        val s = store()
        assertNull(s.readTile(0, 0, 0))
        val dir = File(directory, "tiles/0/0").apply { mkdirs() }
        File(dir, "0.hdt").writeBytes(byteArrayOf(1, 2, 3))
        assertNull(s.readTile(0, 0, 0))
        // tileCount counts files on disk; decodability is checked at read time, not by the count.
        assertEquals(1, s.tileCount())
    }

    @Test fun deleteAllTilesClearsTheStore() {
        val s = store()
        s.writeTile(flatTile(0, 0, 0, 10))
        s.writeTile(flatTile(1, 0, 0, 20))
        assertTrue(s.deleteAllTiles())
        assertEquals(0, s.tileCount())
        assertEquals(0L, s.totalBytes())
        assertFalse(s.deleteAllTiles())
    }

    @Test fun tilePositionAtOrigin() {
        // lon 0 / lat 0 sits exactly in the middle of the single zoom-0 tile.
        val pos = TerrainSampling.tilePosition(0.0, 0.0, 0)
        assertEquals(0, pos.x)
        assertEquals(0, pos.y)
        assertEquals(0.5, pos.fracX, 1e-9)
        assertEquals(0.5, pos.fracY, 1e-9)
    }

    @Test fun tilePositionClampsAtEdges() {
        val east = TerrainSampling.tilePosition(0.0, 180.0, 1)
        assertEquals(1, east.x)
        assertEquals(0.0, east.fracX, 1e-9)
        val west = TerrainSampling.tilePosition(0.0, -180.0, 1)
        assertEquals(0, west.x)
        assertEquals(0.0, west.fracX, 1e-9)
    }

    @Test fun sampleBilinearMidpointIsCornerAverage() {
        val tile = TerrainTile(0, 0, 0, 2, 2, shortArrayOf(100, 200, 300, 400))
        assertEquals(250.0, TerrainSampling.sample(tile, 0.5, 0.5)!!, 1e-9)
        assertEquals(100.0, TerrainSampling.sample(tile, 0.0, 0.0)!!, 1e-9)
        assertEquals(400.0, TerrainSampling.sample(tile, 1.0, 1.0)!!, 1e-9)
        assertEquals(150.0, TerrainSampling.sample(tile, 0.5, 0.0)!!, 1e-9)
    }

    @Test fun sampleSkipsNodataAndRenormalizes() {
        // Only the north-west corner is valid: any sample must return it.
        val tile = TerrainTile(0, 0, 0, 2, 2, shortArrayOf(
            100, TerrainTile.NODATA, TerrainTile.NODATA, TerrainTile.NODATA
        ))
        assertEquals(100.0, TerrainSampling.sample(tile, 0.5, 0.5)!!, 1e-9)
        assertEquals(100.0, TerrainSampling.sample(tile, 0.25, 0.25)!!, 1e-9)
        // At the exact south-east corner all four corners collapse to the
        // nodata south-east cell, so there is nothing to renormalize from.
        assertNull(TerrainSampling.sample(tile, 1.0, 1.0))
        val void = TerrainTile(0, 0, 0, 2, 2, ShortArray(4) { TerrainTile.NODATA })
        assertNull(TerrainSampling.sample(void, 0.5, 0.5))
    }

    @Test fun elevationAtSamplesStoredTile() {
        val s = store()
        val pos = TerrainSampling.tilePosition(46.0, -94.5, 0)
        s.writeTile(TerrainTile(0, pos.x, pos.y, 2, 2, shortArrayOf(100, 200, 300, 400)))
        // fracX/fracY at (46, -94.5) are not the centre; recompute the expectation from the sampler itself.
        val expected = TerrainSampling.sample(
            TerrainTile(0, pos.x, pos.y, 2, 2, shortArrayOf(100, 200, 300, 400)), pos.fracX, pos.fracY
        )
        assertEquals(expected!!, s.elevationAt(46.0, -94.5, 0, 0)!!, 1e-9)
    }

    @Test fun elevationAtReturnsNullWithNoCoverage() {
        val s = store()
        assertNull(s.elevationAt(46.0, -94.5, 0, 5))
        assertNull(s.elevationAt(Double.NaN, -94.5, 0, 5))
        assertNull(s.elevationAt(46.0, 200.0, 0, 5))
    }

    @Test fun elevationAtPrefersFinestZoomAndFallsBack() {
        val s = store()
        val coarse = TerrainSampling.tilePosition(46.0, -94.5, 0)
        val fine = TerrainSampling.tilePosition(46.0, -94.5, 1)
        s.writeTile(flatTile(0, coarse.x, coarse.y, 100))
        s.writeTile(flatTile(1, fine.x, fine.y, 200))
        assertEquals(200.0, s.elevationAt(46.0, -94.5, 0, 1)!!, 1e-9)
        // Without the fine tile, the coarse tile answers.
        val s2 = TerrainTileStore(File(directory, "tiles2"))
        s2.writeTile(flatTile(0, coarse.x, coarse.y, 100))
        assertEquals(100.0, s2.elevationAt(46.0, -94.5, 0, 1)!!, 1e-9)
    }

    @Test fun elevationAtFallsBackWhenFinestTileIsVoid() {
        val s = store()
        val coarse = TerrainSampling.tilePosition(46.0, -94.5, 0)
        val fine = TerrainSampling.tilePosition(46.0, -94.5, 1)
        s.writeTile(flatTile(0, coarse.x, coarse.y, 100))
        s.writeTile(TerrainTile(1, fine.x, fine.y, 2, 2, ShortArray(4) { TerrainTile.NODATA }))
        assertEquals(100.0, s.elevationAt(46.0, -94.5, 0, 1)!!, 1e-9)
    }
}
