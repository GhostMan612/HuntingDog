// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TileEstimateTest {

    // Expected counts below were computed independently (Python reference
    // implementation of the same slippy-map projection), not copied from the
    // implementation under test.

    // ~1-degree square around Minneapolis (44..45 N, 94..93 W).
    private val small = GeoBounds(44.0, 45.0, -94.0, -93.0)

    // Minnesota-sized region (43..49 N, 97..89 W).
    private val large = GeoBounds(43.0, 49.0, -97.0, -89.0)

    private val world = GeoBounds(-85.05112878, 85.05112878, -180.0, 180.0)

    @Test fun wholeWorldZoomZeroIsOneTile() {
        assertEquals(1L, TileEstimate.tileCountAtZoom(world, 0))
    }

    @Test fun wholeWorldCountsArePowersOfFour() {
        assertEquals(4L, TileEstimate.tileCountAtZoom(world, 1))
        assertEquals(16L, TileEstimate.tileCountAtZoom(world, 2))
        assertEquals(1024L, TileEstimate.tileCountAtZoom(world, 5))
    }

    @Test fun wholeWorldMultiZoomSumsAcrossRange() {
        // 1 + 4 + 16
        assertEquals(21L, TileEstimate.tileCount(world, 0, 2))
    }

    @Test fun smallRegionSingleZoom() {
        assertEquals(20L, TileEstimate.tileCountAtZoom(small, 10))
        assertEquals(204L, TileEstimate.tileCountAtZoom(small, 12))
        assertEquals(3055L, TileEstimate.tileCountAtZoom(small, 14))
    }

    @Test fun smallRegionMultiZoomGrowsFast() {
        // 20 + 54 + 204 = 278; adding z13..z14 jumps to 4,125 — the honest-size
        // point of this estimate: a modest-looking region is thousands of tiles.
        assertEquals(278L, TileEstimate.tileCount(small, 10, 12))
        assertEquals(4125L, TileEstimate.tileCount(small, 10, 14))
    }

    @Test fun largeRegionCounts() {
        assertEquals(48L, TileEstimate.tileCountAtZoom(large, 8))
        assertEquals(598L, TileEstimate.tileCountAtZoom(large, 10))
        assertEquals(9200L, TileEstimate.tileCountAtZoom(large, 12))
        assertEquals(814L, TileEstimate.tileCount(large, 8, 10))
    }

    @Test fun singleZoomRangeEqualsSingleZoomCount() {
        assertEquals(
            TileEstimate.tileCountAtZoom(small, 12),
            TileEstimate.tileCount(small, 12, 12),
        )
    }

    @Test fun antimeridianCrossingWraps() {
        // 170 E .. 170 W at 60..70 N spans 20 degrees of longitude, not 340.
        val crossing = GeoBounds(60.0, 70.0, 170.0, -170.0)
        assertEquals(6L, TileEstimate.tileCountAtZoom(crossing, 5))
        assertEquals(20L, TileEstimate.tileCountAtZoom(crossing, 6))
    }

    @Test fun tinyBoxAtHighZoomIsStillAtLeastOneTile() {
        val tiny = GeoBounds(44.9, 45.0, -93.1, -93.0)
        assertEquals(48L, TileEstimate.tileCountAtZoom(tiny, 14))
    }

    @Test fun polarLatitudesClampToMercatorLimit() {
        // 90 N is undefined in the Mercator projection; clamping keeps the
        // count finite and equal to the limit-latitude box.
        val polar = GeoBounds(80.0, 90.0, -93.0, -92.0)
        val clamped = GeoBounds(80.0, 85.05112878, -93.0, -92.0)
        assertEquals(
            TileEstimate.tileCountAtZoom(clamped, 10),
            TileEstimate.tileCountAtZoom(polar, 10),
        )
    }

    @Test fun worldAtFullRangeFitsInLong() {
        // 2^0 + ... + 2^22 tiles per side squared, summed — far past Int range.
        assertEquals(23_456_248_059_221L, TileEstimate.tileCount(world, 0, 22))
    }

    @Test fun invalidZoomRangeRejected() {
        assertThrows(IllegalArgumentException::class.java) { TileEstimate.tileCount(small, 5, 4) }
        assertThrows(IllegalArgumentException::class.java) { TileEstimate.tileCount(small, -1, 5) }
        assertThrows(IllegalArgumentException::class.java) { TileEstimate.tileCount(small, 0, 23) }
        assertThrows(IllegalArgumentException::class.java) { TileEstimate.tileCountAtZoom(small, 23) }
    }

    @Test fun invalidBoundsRejected() {
        assertThrows(IllegalArgumentException::class.java) { GeoBounds(45.0, 44.0, -94.0, -93.0) }
        assertThrows(IllegalArgumentException::class.java) { GeoBounds(44.0, 45.0, -94.0, 181.0) }
    }
}
