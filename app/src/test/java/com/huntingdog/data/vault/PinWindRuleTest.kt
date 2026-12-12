// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import org.junit.Assert.*
import org.junit.Test

class PinWindRuleTest {

    private val now = 1_767_000_000_000L // fixed "now" so timestamps are deterministic
    private val hourMs = 3_600_000L

    private fun optimal(vararg dirs: Double) =
        PinWindSettings(type = WindDisplayType.OPTIMAL, optimal = dirs.toList())

    private fun conditions(
        windFromDeg: Double,
        speedMps: Double = 5.0,
        observedAtUtcMs: Long = now
    ) = PinWindConditions(windFromDeg, speedMps, observedAtUtcMs)

    private fun pin(
        type: PinType = PinType.STAND_BLIND,
        windSettings: PinWindSettings? = null
    ) = VaultPin(
        id = "pin-1",
        type = type,
        title = "Stand",
        lat = 45.0,
        lon = -93.0,
        createdAtUtc = now,
        updatedAtUtc = now
    ).also { it.windSettings = windSettings }

    // Rating bands: GOOD within one compass step, OK within two, else BAD.

    @Test fun exactPreferredDirectionIsGood() {
        assertEquals(WindRating.GOOD, PinWindRule.rate(optimal(315.0), conditions(315.0)))
    }

    @Test fun goodBandBoundary() {
        assertEquals(WindRating.GOOD, PinWindRule.rate(optimal(0.0), conditions(22.5)))
        assertEquals(WindRating.OK, PinWindRule.rate(optimal(0.0), conditions(22.6)))
    }

    @Test fun okBandBoundary() {
        assertEquals(WindRating.OK, PinWindRule.rate(optimal(0.0), conditions(45.0)))
        assertEquals(WindRating.BAD, PinWindRule.rate(optimal(0.0), conditions(45.1)))
    }

    @Test fun oppositeDirectionIsBad() {
        assertEquals(WindRating.BAD, PinWindRule.rate(optimal(0.0), conditions(180.0)))
    }

    @Test fun nearestPreferredDirectionWins() {
        // 350 is 10 degrees from 0 and 20 from 330: the nearer one rates it.
        assertEquals(WindRating.GOOD, PinWindRule.rate(optimal(330.0, 0.0), conditions(350.0)))
    }

    @Test fun bearingsWrapAround() {
        assertEquals(WindRating.GOOD, PinWindRule.rate(optimal(350.0), conditions(10.0)))
        assertEquals(0.0, PinWindRule.normalizeDeg(360.0), 0.0)
        assertEquals(350.0, PinWindRule.normalizeDeg(-10.0), 0.0)
        assertEquals(20.0, PinWindRule.smallestAngleDeg(350.0, 10.0), 0.0)
        assertEquals(180.0, PinWindRule.smallestAngleDeg(0.0, 180.0), 0.0)
    }

    // Calm air carries no scent, so it rates BAD whatever the direction.

    @Test fun calmAirIsBad() {
        assertEquals(WindRating.BAD, PinWindRule.rate(optimal(0.0), conditions(0.0, speedMps = 0.0)))
        assertEquals(WindRating.BAD, PinWindRule.rate(optimal(0.0), conditions(0.0, speedMps = 0.4)))
        assertEquals(WindRating.GOOD, PinWindRule.rate(optimal(0.0), conditions(0.0, speedMps = 0.5)))
    }

    // No rating without something to rate against.

    @Test fun noDataCases() {
        assertEquals(WindRating.NO_DATA, PinWindRule.rate(optimal(0.0), null))
        assertEquals(
            WindRating.NO_DATA,
            PinWindRule.rate(PinWindSettings(type = WindDisplayType.CURRENT, optimal = listOf(0.0)), conditions(0.0))
        )
        assertEquals(WindRating.NO_DATA, PinWindRule.rate(optimal(), conditions(0.0)))
    }

    @Test fun visibilityDoesNotGateRating() {
        val hidden = optimal(0.0).copy(isVisible = false)
        assertEquals(WindRating.GOOD, PinWindRule.rate(hidden, conditions(0.0)))
    }

    // Storage normalization: directions to [0, 360), deduplicated, sorted.

    @Test fun forStorageNormalizes() {
        val stored = PinWindRule.forStorage(optimal(360.0, -10.0, 90.0, 90.0))
        assertEquals(listOf(0.0, 90.0, 350.0), stored.optimal)
    }

    @Test fun forStorageRejectsTooManyDirections() {
        val tooMany = PinWindSettings(
            type = WindDisplayType.OPTIMAL,
            optimal = (0 until 17).map { it * 10.0 }
        )
        assertThrows(IllegalArgumentException::class.java) { PinWindRule.forStorage(tooMany) }
    }

    @Test fun forStorageRejectsNonFiniteDirection() {
        assertThrows(IllegalArgumentException::class.java) {
            PinWindRule.forStorage(optimal(Double.NaN))
        }
    }

    // Wind Calendar: consecutive favorable steps merge; BAD breaks a window.

    @Test fun calendarMergesConsecutiveFavorableSteps() {
        val forecast = listOf(
            conditions(0.0, observedAtUtcMs = now),
            conditions(10.0, observedAtUtcMs = now + hourMs),
            conditions(180.0, observedAtUtcMs = now + 2 * hourMs),
            conditions(0.0, observedAtUtcMs = now + 3 * hourMs)
        )
        val windows = PinWindRule.buildCalendar(optimal(0.0), forecast)
        assertEquals(2, windows.size)
        assertEquals(now, windows[0].startsAtUtcMs)
        assertEquals(now + 2 * hourMs, windows[0].endsAtUtcMs)
        assertEquals(WindRating.GOOD, windows[0].rating)
        assertEquals(now + 3 * hourMs, windows[1].startsAtUtcMs)
        assertEquals(now + 3 * hourMs, windows[1].endsAtUtcMs)
    }

    @Test fun calendarSplitsOnRatingChange() {
        val forecast = listOf(
            conditions(0.0, observedAtUtcMs = now),
            conditions(40.0, observedAtUtcMs = now + hourMs)
        )
        val windows = PinWindRule.buildCalendar(optimal(0.0), forecast)
        assertEquals(2, windows.size)
        assertEquals(WindRating.GOOD, windows[0].rating)
        assertEquals(WindRating.OK, windows[1].rating)
    }

    @Test fun calendarEmptyWithoutFavorableSteps() {
        val forecast = listOf(conditions(180.0, observedAtUtcMs = now))
        assertTrue(PinWindRule.buildCalendar(optimal(0.0), forecast).isEmpty())
        assertTrue(PinWindRule.buildCalendar(optimal(), listOf(conditions(0.0))).isEmpty())
        assertTrue(PinWindRule.buildCalendar(optimal(0.0), emptyList()).isEmpty())
    }

    @Test fun calendarRejectsUnorderedForecast() {
        val forecast = listOf(
            conditions(0.0, observedAtUtcMs = now + hourMs),
            conditions(0.0, observedAtUtcMs = now)
        )
        assertThrows(IllegalArgumentException::class.java) {
            PinWindRule.buildCalendar(optimal(0.0), forecast)
        }
    }

    // Combined wind: the detail screen reads one object.

    @Test fun combinedWindRating() {
        val combined = PinCombinedWind(optimal(0.0), conditions(10.0))
        assertTrue(combined.hasConditions)
        assertEquals(WindRating.GOOD, combined.rating)
        assertEquals(WindRating.NO_DATA, PinCombinedWind(optimal(0.0)).rating)
    }

    // VaultPolicy: the rule survives forStorage, including the copy() path.

    @Test fun vaultPolicyPreservesWindSettings() {
        val stored = VaultPolicy.forStorage(pin(windSettings = optimal(360.0, 90.0)))
        assertEquals(listOf(0.0, 90.0), stored.windSettings?.optimal)
        assertEquals(WindDisplayType.OPTIMAL, stored.windSettings?.type)
    }

    @Test fun vaultPolicyPreservesWindSettingsOnSecretSpot() {
        val stored = VaultPolicy.forStorage(
            pin(type = PinType.SECRET_FISHING_SPOT, windSettings = optimal(45.0))
        )
        assertEquals(PinVisibility.PRIVATE_VAULT, stored.visibility)
        assertEquals(listOf(45.0), stored.windSettings?.optimal)
    }

    @Test fun vaultPolicyRejectsInvalidWindRule() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultPolicy.forStorage(pin(windSettings = optimal(Double.NaN)))
        }
    }
}
