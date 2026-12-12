// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import org.junit.Assert.*
import org.junit.Test

class IdealWindTest {

    private fun stand(id: String, ideal: List<Double>?) = IdealWindStand(id, "Stand $id", ideal)

    // matchPercent: piecewise-linear on distance to the nearest ideal direction.

    @Test fun exactMatchScoresOneHundred() {
        assertEquals(100, IdealWind.matchPercent(0.0, listOf(0.0)))
        assertEquals(100, IdealWind.matchPercent(90.0, listOf(90.0)))
        assertEquals(100, IdealWind.matchPercent(11.25, listOf(0.0)))
    }

    @Test fun bandEdgesScoreSixtySixThirtyThreeZero() {
        assertEquals(66, IdealWind.matchPercent(22.5, listOf(0.0)))
        assertEquals(33, IdealWind.matchPercent(45.0, listOf(0.0)))
        assertEquals(0, IdealWind.matchPercent(90.0, listOf(0.0)))
        assertEquals(0, IdealWind.matchPercent(180.0, listOf(0.0)))
    }

    @Test fun midpointsFallLinearlyBetweenBandEdges() {
        // Midway 11.25 -> 22.5: 100 -> 66, so 83.
        assertEquals(83, IdealWind.matchPercent(16.875, listOf(0.0)))
        // Midway 22.5 -> 45: 66 -> 33, so 49.5 rounds to 50.
        assertEquals(50, IdealWind.matchPercent(33.75, listOf(0.0)))
        // Midway 45 -> 90: 33 -> 0, so 16.5 rounds to 17.
        assertEquals(17, IdealWind.matchPercent(67.5, listOf(0.0)))
    }

    @Test fun bearingsWrapAround() {
        // 359 is 1 degree from ideal north.
        assertEquals(100, IdealWind.matchPercent(359.0, listOf(0.0)))
        // 350 is 20 degrees from ideal 10.
        assertEquals(74, IdealWind.matchPercent(350.0, listOf(10.0)))
        assertEquals(0.0, IdealWindSet.normalizeDeg(360.0), 0.0)
        assertEquals(270.0, IdealWindSet.normalizeDeg(-90.0), 0.0)
        assertEquals(1.0, IdealWindSet.angularDistance(359.0, 0.0), 0.0)
        assertEquals(180.0, IdealWindSet.angularDistance(0.0, 180.0), 0.0)
    }

    @Test fun nearestIdealDirectionWins() {
        // 80 is 10 from the 90 ideal, 80 from the 0 ideal: dead-on band.
        assertEquals(100, IdealWind.matchPercent(80.0, listOf(0.0, 90.0)))
        // 135 is 45 from either ideal: the 33 edge.
        assertEquals(33, IdealWind.matchPercent(135.0, listOf(0.0, 90.0)))
    }

    @Test fun noIdealSetScoresNull() {
        assertNull(IdealWind.matchPercent(0.0, null))
        assertNull(IdealWind.matchPercent(0.0, emptyList()))
    }

    @Test fun bandThresholds() {
        assertEquals(IdealWindBand.IDEAL, IdealWind.band(100))
        assertEquals(IdealWindBand.IDEAL, IdealWind.band(66))
        assertEquals(IdealWindBand.MARGINAL, IdealWind.band(65))
        assertEquals(IdealWindBand.MARGINAL, IdealWind.band(33))
        assertEquals(IdealWindBand.POOR, IdealWind.band(32))
        assertEquals(IdealWindBand.POOR, IdealWind.band(0))
    }

    // Top Stands ranking.

    @Test fun ranksBestPercentFirstWithRankLabels() {
        val stands = listOf(
            stand("c-poor", listOf(180.0)),
            stand("a-ideal", listOf(0.0)),
            stand("b-marginal", listOf(45.0))
        )
        // North wind: a-ideal 100, b-marginal 33 (45 off), c-poor 0 (180 off).
        val sheet = IdealWind.rankTopStands(
            stands, mapOf("a-ideal" to 0.0, "b-marginal" to 0.0, "c-poor" to 0.0), "07:00"
        )
        assertEquals("07:00", sheet.hourLabel)
        assertEquals(listOf("a-ideal", "b-marginal", "c-poor"), sheet.rows.map { it.stand.id })
        assertEquals(listOf(100, 33, 0), sheet.rows.map { it.percent })
        assertEquals(listOf("#1", "#2", "#3"), sheet.rows.map { it.rankLabel })
        assertEquals(IdealWindReason.IDEAL, sheet.rows[0].reason)
        assertEquals(IdealWindReason.MARGINAL, sheet.rows[1].reason)
        assertEquals(IdealWindReason.POOR, sheet.rows[2].reason)
    }

    @Test fun percentTiesBreakByStandId() {
        val stands = listOf(stand("z-twin", listOf(0.0)), stand("a-twin", listOf(0.0)))
        val sheet = IdealWind.rankTopStands(
            stands, mapOf("z-twin" to 0.0, "a-twin" to 0.0), "07:00"
        )
        assertEquals(listOf("a-twin", "z-twin"), sheet.rows.map { it.stand.id })
        assertEquals(listOf("#1", "#2"), sheet.rows.map { it.rankLabel })
    }

    @Test fun unscoredStandsRankLastInInputOrderWithoutLabels() {
        val stands = listOf(
            stand("unknown-b", null),
            stand("scored", listOf(0.0)),
            stand("no-forecast", listOf(0.0)),
            stand("unknown-a", emptyList())
        )
        val sheet = IdealWind.rankTopStands(
            stands, mapOf("scored" to 0.0), "07:00"
        )
        assertEquals("scored", sheet.rows[0].stand.id)
        assertEquals("#1", sheet.rows[0].rankLabel)
        assertEquals(
            listOf("unknown-b", "no-forecast", "unknown-a"),
            sheet.rows.drop(1).map { it.stand.id }
        )
        assertTrue(sheet.rows.drop(1).all { it.percent == null && it.rankLabel == null })
        assertEquals(IdealWindReason.NO_IDEAL_WIND_SET, sheet.rows[1].reason)
        assertEquals(IdealWindReason.NO_FORECAST, sheet.rows[2].reason)
        assertEquals(IdealWindReason.NO_IDEAL_WIND_SET, sheet.rows[3].reason)
    }

    @Test fun emptyStandsRankEmpty() {
        assertTrue(IdealWind.rankTopStands(emptyList(), emptyMap(), "07:00").rows.isEmpty())
    }

    // Monthly Ideal Wind Report.

    @Test fun monthlyReportCountsIdealDaysAndLevels() {
        // January: 4 days, 2 ideal (both north winds within the 22.5 band) -> share 0.5 -> HIGH.
        val january = IdealWind.monthlyReport(
            "January", listOf(0.0, 10.0, 90.0, 180.0), listOf(0.0)
        )
        assertEquals(2, january.idealDays)
        assertEquals(4, january.daysCounted)
        assertEquals(IdealDayLevel.HIGH, january.idealDayLevel)
        // 1 of 4 ideal -> share 0.25 -> MODERATE.
        val february = IdealWind.monthlyReport(
            "February", listOf(0.0, 90.0, 180.0, 270.0), listOf(0.0)
        )
        assertEquals(1, february.idealDays)
        assertEquals(IdealDayLevel.MODERATE, february.idealDayLevel)
        // 1 of 5 ideal -> share 0.2 -> LOW.
        val march = IdealWind.monthlyReport(
            "March", listOf(0.0, 90.0, 180.0, 270.0, 135.0), listOf(0.0)
        )
        assertEquals(1, march.idealDays)
        assertEquals(IdealDayLevel.LOW, march.idealDayLevel)
    }

    @Test fun monthlyReportBandEdgeIsIdeal() {
        // Exactly 22.5 off counts as an ideal day; 22.6 does not.
        assertEquals(
            1, IdealWind.monthlyReport("April", listOf(22.5), listOf(0.0)).idealDays
        )
        assertEquals(
            0, IdealWind.monthlyReport("April", listOf(22.6), listOf(0.0)).idealDays
        )
    }

    @Test fun monthlyReportWithNoData() {
        val noDays = IdealWind.monthlyReport("May", emptyList(), listOf(0.0))
        assertEquals(0, noDays.idealDays)
        assertEquals(IdealDayLevel.NO_DATA, noDays.idealDayLevel)
        val noSet = IdealWind.monthlyReport("May", listOf(0.0, 90.0), null)
        assertEquals(0, noSet.idealDays)
        assertEquals(IdealDayLevel.NO_DATA, noSet.idealDayLevel)
    }

    // Storage normalization.

    @Test fun forStorageNormalizesDedupesSorts() {
        assertEquals(listOf(10.0, 350.0), IdealWindSet.forStorage(listOf(370.0, 10.0, 10.0, -10.0)))
        assertEquals(listOf(0.0), IdealWindSet.forStorage(listOf(360.0)))
    }

    @Test fun forStorageEmptyIsUnset() {
        assertNull(IdealWindSet.forStorage(emptyList()))
    }

    @Test fun forStorageRejectsTooManyAndNonFinite() {
        assertThrows(IllegalArgumentException::class.java) {
            IdealWindSet.forStorage((0 until 17).map { it * 20.0 })
        }
        assertThrows(IllegalArgumentException::class.java) {
            IdealWindSet.forStorage(listOf(Double.NaN))
        }
    }

    @Test fun isIdealDayUsesGoodBand() {
        assertTrue(IdealWindSet.isIdealDay(22.5, listOf(0.0)))
        assertFalse(IdealWindSet.isIdealDay(22.6, listOf(0.0)))
        assertFalse(IdealWindSet.isIdealDay(0.0, null))
        assertFalse(IdealWindSet.isIdealDay(0.0, emptyList()))
    }

    // VaultPin carriage: copy() drops @Ignore fields; VaultPolicy re-applies.

    @Test fun vaultPolicyPreservesIdealSetAcrossSecretSpotCopy() {
        val pin = VaultPin(
            "pin", PinType.SECRET_FISHING_SPOT, "Secret", 45.0, -93.0,
            createdAtUtc = 1, updatedAtUtc = 1
        ).also {
            it.groupId = "g"
            it.idealWindDirections = listOf(0.0, 90.0)
        }
        val stored = VaultPolicy.forStorage(pin)
        assertEquals(PinVisibility.PRIVATE_VAULT, stored.visibility)
        assertEquals("g", stored.groupId)
        assertEquals(listOf(0.0, 90.0), stored.idealWindDirections)
    }

    @Test fun vaultPolicyNormalizesIdealSetOnStorage() {
        val pin = VaultPin(
            "pin", PinType.CAMP, "Camp", 45.0, -93.0,
            createdAtUtc = 1, updatedAtUtc = 1
        ).also { it.idealWindDirections = listOf(370.0, 10.0, 10.0) }
        assertEquals(listOf(10.0), VaultPolicy.forStorage(pin).idealWindDirections)
    }

    @Test fun vaultPolicyEmptyIdealSetBecomesUnset() {
        val pin = VaultPin(
            "pin", PinType.CAMP, "Camp", 45.0, -93.0,
            createdAtUtc = 1, updatedAtUtc = 1
        ).also { it.idealWindDirections = emptyList() }
        assertNull(VaultPolicy.forStorage(pin).idealWindDirections)
    }

    @Test fun invalidInputsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            IdealWind.matchPercent(Double.NaN, listOf(0.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            IdealWind.matchPercent(0.0, listOf(Double.NaN))
        }
        assertThrows(IllegalArgumentException::class.java) { IdealWind.band(101) }
        assertThrows(IllegalArgumentException::class.java) { IdealWind.band(-1) }
        assertThrows(IllegalArgumentException::class.java) {
            IdealWind.rankTopStands(
                listOf(IdealWindStand("", "x", listOf(0.0))), mapOf("" to 0.0), "07:00"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            IdealWind.monthlyReport("", listOf(0.0), listOf(0.0))
        }
    }
}
