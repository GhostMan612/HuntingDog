// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-32: pins inside the 48 dp touch box are ranked by projected distance,
 * and a runner-up inside the slop radius makes the tap ambiguous instead of
 * silently selecting the first hit.
 */
class MapSelectionRankingTest {

    private val tap = ScreenPoint(100f, 100f)

    @Test
    fun nearestCandidateIsFirst() {
        val ranked = rankPinCandidates(
            listOf(
                "far" to ScreenPoint(124f, 100f),
                "near" to ScreenPoint(102f, 100f),
                "middle" to ScreenPoint(110f, 100f)
            ),
            tap
        )
        assertEquals(listOf("near", "middle", "far"), ranked.map { it.first })
    }

    @Test
    fun duplicateIdsCollapseToTheirBestDistance() {
        val ranked = rankPinCandidates(
            listOf("a" to ScreenPoint(120f, 100f), "a" to ScreenPoint(101f, 100f)),
            tap
        )
        assertEquals(1, ranked.size)
        assertEquals(1f, ranked.first().second, 1e-4f)
    }

    @Test
    fun aSingleHitIsNeverAmbiguous() {
        assertFalse(selectionIsAmbiguous(listOf(4f), slopPx = 24f))
        assertFalse(selectionIsAmbiguous(emptyList(), slopPx = 24f))
    }

    @Test
    fun runnerUpInsideTheSlopRadiusIsAmbiguous() {
        // 20 px and 22 px away: both are plausible glove taps.
        assertTrue(selectionIsAmbiguous(listOf(400f, 484f), slopPx = 24f))
    }

    @Test
    fun aClearlyNearestPinIsNotAmbiguous() {
        // The runner-up is 30 px away, outside the 24 px slop.
        assertFalse(selectionIsAmbiguous(listOf(4f, 900f), slopPx = 24f))
    }
}
