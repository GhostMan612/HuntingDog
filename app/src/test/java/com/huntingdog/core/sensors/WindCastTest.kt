// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.*
import org.junit.Test

class WindCastTest {

    private val now = 1_767_000_000_000L // fixed "now" so staleness is deterministic

    private fun stand(
        id: String,
        approachBearingDeg: Double?,
        lat: Double = 45.0,
        lon: Double = -93.0
    ) = WindCastStand(id, "Stand $id", lat, lon, approachBearingDeg)

    private fun wind(
        windFromDeg: Double,
        speedMps: Double = 5.0,
        lat: Double = 45.0,
        lon: Double = -93.0,
        observedAtUtcMs: Long = now - 60_000L
    ) = WindObservation(lat, lon, windFromDeg, speedMps, observedAtUtcMs)

    // Direction: wind blowing from the stand toward the approach area is best.

    @Test fun perfectWindScoresOne() {
        // North wind blows south, straight toward an approach from the south (180).
        assertEquals(1.0, WindCast.directionScore(0.0, 180.0), 0.000001)
        assertEquals(1.0, WindCast.score(0.0, 180.0, 5.0), 0.000001)
    }

    @Test fun headwindScoresZero() {
        // South wind blows north, straight from the approach area onto the stand.
        assertEquals(0.0, WindCast.directionScore(180.0, 180.0), 0.000001)
        assertEquals(0.0, WindCast.score(180.0, 180.0, 5.0), 0.000001)
    }

    @Test fun crosswindScoresHalf() {
        // East wind blows west; approach from the south is 90 degrees off.
        assertEquals(0.5, WindCast.directionScore(90.0, 180.0), 0.000001)
    }

    @Test fun bearingsWrapAround() {
        assertEquals(WindCast.directionScore(0.0, 180.0), WindCast.directionScore(360.0, 180.0), 0.0)
        assertEquals(WindCast.directionScore(270.0, 0.0), WindCast.directionScore(-90.0, 0.0), 0.0)
        assertEquals(0.0, WindCast.normalizeDeg(360.0), 0.0)
        assertEquals(270.0, WindCast.normalizeDeg(-90.0), 0.0)
    }

    // Speed: calm and gale both kill the score; the ideal band scores 1.

    @Test fun speedFactorShape() {
        assertEquals(0.0, WindCast.speedFactor(0.0), 0.0)
        assertEquals(0.0, WindCast.speedFactor(0.4), 0.0)
        assertEquals(1.0 / 3.0, WindCast.speedFactor(1.0), 0.000001)
        assertEquals(1.0, WindCast.speedFactor(2.0), 0.0)
        assertEquals(1.0, WindCast.speedFactor(8.0), 0.0)
        assertEquals(0.5, WindCast.speedFactor(11.5), 0.000001)
        assertEquals(0.0, WindCast.speedFactor(15.0), 0.0)
        assertEquals(0.0, WindCast.speedFactor(25.0), 0.0)
    }

    @Test fun calmWindScoresZeroWhateverTheDirection() {
        assertEquals(0.0, WindCast.score(0.0, 180.0, 0.0), 0.0)
    }

    @Test fun galeWindScoresZeroWhateverTheDirection() {
        assertEquals(0.0, WindCast.score(0.0, 180.0, 20.0), 0.0)
    }

    // Ranking.

    @Test fun ranksBestWindFirst() {
        val stands = listOf(
            stand("c-unfavorable", 0.0),
            stand("a-favorable", 180.0),
            stand("b-marginal", 90.0)
        )
        val ranked = WindCast.rank(stands, listOf(wind(0.0)), now)
        assertEquals(listOf("a-favorable", "b-marginal", "c-unfavorable"), ranked.map { it.stand.id })
        assertEquals(1.0, ranked[0].score!!, 0.000001)
        assertEquals(WindCastReason.FAVORABLE, ranked[0].reason)
        assertEquals(0.5, ranked[1].score!!, 0.000001)
        assertEquals(WindCastReason.MARGINAL, ranked[1].reason)
        assertEquals(0.0, ranked[2].score!!, 0.000001)
        assertEquals(WindCastReason.UNFAVORABLE, ranked[2].reason)
    }

    @Test fun nearestObservationWinsEvenWhenWorse() {
        val stands = listOf(stand("s", 180.0))
        val observations = listOf(
            wind(180.0, lat = 45.0, lon = -93.0), // at the stand: headwind, score 0
            wind(0.0, lat = 45.1, lon = -93.0) // ~11 km away: perfect wind, must NOT win
        )
        val ranked = WindCast.rank(stands, observations, now)
        assertEquals(0.0, ranked.single().score!!, 0.000001)
        assertEquals(180.0, ranked.single().windFromDeg!!, 0.0)
        assertEquals(0.0, ranked.single().observationDistanceMeters!!, 0.001)
    }

    @Test fun scoreTiesBreakByNearerObservationThenId() {
        val stands = listOf(
            stand("b-stand", 180.0, lat = 45.01),
            stand("a-stand", 180.0, lat = 45.0)
        )
        // One shared observation at 45.0: a-stand is on top of it, b-stand 1.1 km off.
        val ranked = WindCast.rank(stands, listOf(wind(0.0)), now)
        assertEquals(listOf("a-stand", "b-stand"), ranked.map { it.stand.id })
        // Identical score AND distance: id order decides.
        val twins = listOf(stand("z-twin", 180.0), stand("a-twin", 180.0))
        assertEquals(
            listOf("a-twin", "z-twin"),
            WindCast.rank(twins, listOf(wind(0.0)), now).map { it.stand.id }
        )
    }

    @Test fun noObservationRanksLastWithReason() {
        // A stand with no observation in range ranks last, unscored.
        val stands = listOf(
            stand("far", 180.0, lat = 46.0, lon = -94.0),
            stand("scored", 180.0)
        )
        val ranked = WindCast.rank(stands, listOf(wind(0.0)), now)
        assertEquals("scored", ranked[0].stand.id)
        assertEquals(1.0, ranked[0].score!!, 0.000001)
        assertEquals("far", ranked[1].stand.id)
        assertNull(ranked[1].score)
        assertEquals(WindCastReason.NO_WIND_DATA, ranked[1].reason)
        assertNull(ranked[1].windFromDeg)
    }

    @Test fun staleObservationIsReportedNotUsed() {
        val stands = listOf(stand("s", 180.0))
        val stale = wind(0.0, observedAtUtcMs = now - 4 * 60 * 60 * 1000L)
        val ranked = WindCast.rank(stands, listOf(stale), now)
        assertNull(ranked.single().score)
        assertEquals(WindCastReason.STALE_WIND_DATA, ranked.single().reason)
        // Exactly at the 3-hour boundary is still fresh.
        val fresh = wind(0.0, observedAtUtcMs = now - 3 * 60 * 60 * 1000L)
        assertEquals(1.0, WindCast.rank(stands, listOf(fresh), now).single().score!!, 0.000001)
        // Future-dated observations are never usable.
        val future = wind(0.0, observedAtUtcMs = now + 60_000L)
        assertEquals(
            WindCastReason.STALE_WIND_DATA,
            WindCast.rank(stands, listOf(future), now).single().reason
        )
    }

    @Test fun outOfRangeObservationIsIgnored() {
        // Observation ~111 km north: beyond the 50 km default radius.
        val ranked = WindCast.rank(
            listOf(stand("s", 180.0)),
            listOf(wind(0.0, lat = 46.0, lon = -93.0)), now
        )
        assertNull(ranked.single().score)
        assertEquals(WindCastReason.NO_WIND_DATA, ranked.single().reason)
    }

    @Test fun standWithoutApproachBearingRanksLastInInputOrder() {
        val stands = listOf(
            stand("unknown-b", null),
            stand("scored", 180.0),
            stand("unknown-a", null)
        )
        val ranked = WindCast.rank(stands, listOf(wind(0.0)), now)
        assertEquals("scored", ranked[0].stand.id)
        assertEquals(listOf("unknown-b", "unknown-a"), ranked.drop(1).map { it.stand.id })
        assertTrue(ranked.drop(1).all { it.reason == WindCastReason.NO_APPROACH_BEARING && it.score == null })
    }

    @Test fun emptyInputsRankEmpty() {
        assertTrue(WindCast.rank(emptyList(), listOf(wind(0.0)), now).isEmpty())
        assertTrue(
            WindCast.rank(listOf(stand("s", 180.0)), emptyList(), now)
                .single().reason == WindCastReason.NO_WIND_DATA
        )
    }

    @Test fun invalidInputsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.rank(listOf(stand("s", 180.0, lat = 91.0)), listOf(wind(0.0)), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.rank(listOf(stand("s", Double.NaN)), listOf(wind(0.0)), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.rank(listOf(stand("s", 180.0)), listOf(wind(0.0, speedMps = -1.0)), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.rank(listOf(stand("s", 180.0)), listOf(wind(Double.NaN)), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.rank(listOf(WindCastStand("", "x", 45.0, -93.0, 180.0)), listOf(wind(0.0)), now)
        }
        assertThrows(IllegalArgumentException::class.java) { WindCast.normalizeDeg(Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { WindCast.speedFactor(-0.5) }
        assertThrows(IllegalArgumentException::class.java) {
            WindCast.speedFactor(5.0, WindCastConfig(calmSpeedMps = 2.0, idealMinSpeedMps = 1.0))
        }
    }
}
