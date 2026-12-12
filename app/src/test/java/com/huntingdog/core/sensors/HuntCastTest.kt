// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.*
import org.junit.Test

class HuntCastTest {

    private fun input(
        species: HuntSpecies = HuntSpecies.WHITETAIL,
        wind: Double? = null,
        moon: Double? = null,
        pressure: Double? = null,
        rut: Double? = null,
        rutPhase: RutPhase? = null
    ) = HuntCastInput(species, wind, moon, pressure, rut, rutPhase)

    private fun windObs(windFromDeg: Double, speedMps: Double = 5.0) =
        WindObservation(45.0, -93.0, windFromDeg, speedMps, 1_767_000_000_000L)

    private fun solunar(illuminationPct: Double) = SolunarResult(
        sunriseUtc = null, sunsetUtc = null,
        legalShootingStartUtc = null, legalShootingEndUtc = null,
        moonPhaseName = "Full Moon", illuminationPct = illuminationPct,
        solarState = SolarEventState.NORMAL
    )

    private fun pressure(trend: PressureTrend, hPaPerHour: Double?) =
        PressureAnalysis(trend, hPaPerHour, 10, "test")

    // Fusion: weighted mean, weights WIND .25 / MOON .15 / PRESSURE .25 / RUT .35.

    @Test fun perfectDayScores100() {
        val result = HuntCast.score(input(wind = 1.0, moon = 1.0, pressure = 1.0, rut = 1.0))
        assertEquals(100, result.percent)
        assertEquals(HuntCastBand.EXCELLENT, result.band)
        assertTrue(result.missingInputs.isEmpty())
    }

    @Test fun worstDayScoresZero() {
        val result = HuntCast.score(input(wind = 0.0, moon = 0.0, pressure = 0.0, rut = 0.0))
        assertEquals(0, result.percent)
        assertEquals(HuntCastBand.POOR, result.band)
    }

    @Test fun weightsAreDocumented() {
        // Only wind at 1.0, everything else at 0.0: 0.25 * 1.0 = 25%.
        assertEquals(25, HuntCast.score(input(wind = 1.0, moon = 0.0, pressure = 0.0, rut = 0.0)).percent)
        // Only rut at 1.0: 0.35 * 1.0 = 35%.
        assertEquals(35, HuntCast.score(input(wind = 0.0, moon = 0.0, pressure = 0.0, rut = 1.0)).percent)
        // Only moon at 1.0: 0.15 * 1.0 = 15%.
        assertEquals(15, HuntCast.score(input(wind = 0.0, moon = 1.0, pressure = 0.0, rut = 0.0)).percent)
    }

    @Test fun rutPeakLiftsPoorDay() {
        // Poor wind, middling moon, falling-but-weak pressure, no rut: 31%.
        val withoutRut = HuntCast.score(input(wind = 0.2, moon = 0.5, pressure = 0.3))
        assertEquals(31, withoutRut.percent)
        // Same day at peak rut: 55% — breeding overrides almost everything.
        val withRut = HuntCast.score(input(wind = 0.2, moon = 0.5, pressure = 0.3, rut = 1.0))
        assertEquals(55, withRut.percent)
        assertTrue(withRut.percent!! > withoutRut.percent!!)
    }

    @Test fun missingInputsRenormalize() {
        // Only wind, at 1.0: the single present component carries full weight.
        val windOnly = HuntCast.score(input(wind = 1.0))
        assertEquals(100, windOnly.percent)
        assertEquals(listOf("Moon", "Pressure", "Rut"), windOnly.missingInputs)
        // Only pressure, at 0.0: still 0%.
        assertEquals(0, HuntCast.score(input(pressure = 0.0)).percent)
        // Wind 0.5 + moon 0.5, nothing else: (0.25*0.5 + 0.15*0.5) / 0.40 = 50%.
        assertEquals(50, HuntCast.score(input(wind = 0.5, moon = 0.5)).percent)
    }

    @Test fun noInputsIsUnknownNotZero() {
        val result = HuntCast.score(input())
        assertNull(result.percent)
        assertEquals(HuntCastBand.UNKNOWN, result.band)
        assertEquals(listOf("Wind", "Moon", "Pressure", "Rut"), result.missingInputs)
        assertTrue(result.coachMark.contains("Not enough data"))
    }

    @Test fun nonRutSpeciesExcludesRut() {
        // Turkey at peak rut: rut must not move the score. The exclusion
        // lives in rutScore/inputFrom, so build through inputFrom.
        assertNull(HuntCast.rutScore(RutPhase.RUT_PEAK, HuntSpecies.TURKEY))
        val built = HuntCast.inputFrom(
            species = HuntSpecies.TURKEY,
            windObservation = windObs(0.0),
            approachBearingDeg = 180.0,
            solunar = solunar(0.0),
            pressure = pressure(PressureTrend.STEADY, 0.0),
            rutPhase = RutPhase.RUT_PEAK
        )
        assertNull(built.rut)
        assertNull(built.rutPhase)
        // Wind 1.0, moon 0.5, pressure 0.5, rut absent:
        // (0.25*1.0 + 0.15*0.5 + 0.25*0.5) / 0.65 = 69%.
        val result = HuntCast.score(built)
        assertEquals(69, result.percent)
        assertEquals(listOf("Rut"), result.missingInputs)
    }

    @Test fun inputFromExcludesRutForNonRutSpecies() {
        val built = HuntCast.inputFrom(
            species = HuntSpecies.TURKEY,
            windObservation = windObs(0.0),
            approachBearingDeg = 180.0,
            solunar = solunar(1.0),
            pressure = pressure(PressureTrend.FALLING_FAST, -2.0),
            rutPhase = RutPhase.RUT_PEAK
        )
        assertNull(built.rut)
        assertNull(built.rutPhase)
        assertEquals(1.0, built.wind!!, 0.000001)
        assertEquals(1.0, built.moon!!, 0.000001)
        assertEquals(1.0, built.pressure!!, 0.000001)
        assertEquals(100, HuntCast.score(built).percent)
    }

    // Bands: >=80 EXCELLENT, >=60 GOOD, >=40 FAIR, else POOR.

    @Test fun bands() {
        assertEquals(HuntCastBand.EXCELLENT, HuntCast.score(input(wind = 0.8)).band)
        assertEquals(HuntCastBand.GOOD, HuntCast.score(input(wind = 0.6)).band)
        assertEquals(HuntCastBand.FAIR, HuntCast.score(input(wind = 0.4)).band)
        assertEquals(HuntCastBand.POOR, HuntCast.score(input(wind = 0.39)).band)
        assertEquals(HuntCastBand.UNKNOWN, HuntCast.bandFor(null))
    }

    // Components.

    @Test fun pressureScoreShape() {
        assertEquals(1.0, HuntCast.pressureScore(pressure(PressureTrend.FALLING_FAST, -2.0))!!, 0.000001)
        assertEquals(0.5, HuntCast.pressureScore(pressure(PressureTrend.STEADY, 0.0))!!, 0.000001)
        assertEquals(0.0, HuntCast.pressureScore(pressure(PressureTrend.RISING_FAST, 2.0))!!, 0.000001)
        // Saturates: a -4 hPa/h plunge cannot exceed 1.0.
        assertEquals(1.0, HuntCast.pressureScore(pressure(PressureTrend.FALLING_FAST, -4.0))!!, 0.000001)
        assertNull(HuntCast.pressureScore(pressure(PressureTrend.UNAVAILABLE, null)))
        assertNull(HuntCast.pressureScore(null))
        // Trend fallback when the slope is unknown.
        assertEquals(0.85, HuntCast.pressureScore(pressure(PressureTrend.FALLING_FAST, null))!!, 0.000001)
        assertEquals(0.5, HuntCast.pressureScore(pressure(PressureTrend.STEADY, null))!!, 0.000001)
        assertEquals(0.15, HuntCast.pressureScore(pressure(PressureTrend.RISING_FAST, null))!!, 0.000001)
    }

    @Test fun moonScoreShape() {
        assertEquals(1.0, HuntCast.moonScore(1.0), 0.000001)
        assertEquals(0.5, HuntCast.moonScore(0.0), 0.000001)
        assertEquals(0.75, HuntCast.moonScore(0.5), 0.000001)
        assertEquals(1.0, HuntCast.moonScore(solunar(1.0))!!, 0.000001)
        assertNull(HuntCast.moonScore(null as SolunarResult?))
    }

    @Test fun rutScoreShape() {
        val whitetail = HuntSpecies.WHITETAIL
        assertEquals(1.0, HuntCast.rutScore(RutPhase.RUT_PEAK, whitetail)!!, 0.000001)
        assertEquals(0.7, HuntCast.rutScore(RutPhase.PRE_RUT, whitetail)!!, 0.000001)
        assertEquals(0.5, HuntCast.rutScore(RutPhase.POST_RUT, whitetail)!!, 0.000001)
        assertNull(HuntCast.rutScore(RutPhase.OUT_OF_SEASON, whitetail))
        assertNull(HuntCast.rutScore(RutPhase.NOT_APPLICABLE, whitetail))
        assertNull(HuntCast.rutScore(null, whitetail))
    }

    @Test fun windScoreDelegatesToWindCast() {
        // North wind blows south, toward an approach from the south: 1.0.
        assertEquals(1.0, HuntCast.windScore(windObs(0.0, 5.0), 180.0)!!, 0.000001)
        // No bearing: direction means nothing, speed alone (5 m/s is ideal).
        assertEquals(1.0, HuntCast.windScore(windObs(0.0, 5.0), null)!!, 0.000001)
        // No bearing, calm air: 0.0.
        assertEquals(0.0, HuntCast.windScore(windObs(0.0, 0.0), null)!!, 0.000001)
        assertNull(HuntCast.windScore(null, 180.0))
    }

    // Coach mark + explainer shape.

    @Test fun coachMarkFormat() {
        assertEquals(
            "73% is the chance whitetail deer are moving right now",
            HuntCast.coachMark(73, HuntSpecies.WHITETAIL)
        )
        val result = HuntCast.score(input(wind = 0.8))
        assertEquals("80% is the chance whitetail deer are moving right now", result.coachMark)
        assertTrue(result.explainerLines.any { it.startsWith("Wind: 80%") })
        assertTrue(result.explainerLines.any { it.startsWith("Moon: no data") })
    }

    @Test fun explainerListsMissingInputs() {
        val result = HuntCast.score(input(pressure = 0.5))
        assertEquals(listOf("Wind", "Moon", "Rut"), result.missingInputs)
        assertTrue(result.explainerLines.any { it.startsWith("Pressure: 50%") })
        assertEquals(3, result.explainerLines.count { it.contains("no data") })
    }

    // Repository wiring: FieldTelemetry -> HuntCastInput.

    @Test fun telemetryAdapter() {
        val telemetry = FieldTelemetry(
            pressureHpa = 1005.0,
            pressure = pressure(PressureTrend.FALLING_FAST, -2.0),
            solunar = solunar(1.0)
        )
        val built = telemetry.toHuntCastInput(HuntSpecies.WHITETAIL, wind = 0.9, rutPhase = RutPhase.PRE_RUT)
        assertEquals(0.9, built.wind!!, 0.000001)
        assertEquals(1.0, built.moon!!, 0.000001)
        assertEquals(1.0, built.pressure!!, 0.000001)
        assertEquals(0.7, built.rut!!, 0.000001)
        assertEquals(RutPhase.PRE_RUT, built.rutPhase)
        // 0.25*0.9 + 0.15*1.0 + 0.25*1.0 + 0.35*0.7 = 0.87 -> 87%.
        assertEquals(87, HuntCast.score(built).percent)
    }

    @Test fun telemetryAdapterWithNoSensors() {
        val built = FieldTelemetry().toHuntCastInput(HuntSpecies.WHITETAIL, wind = null, rutPhase = null)
        assertNull(built.wind)
        assertNull(built.moon)
        assertNull(built.pressure)
        assertNull(built.rut)
        assertNull(HuntCast.score(built).percent)
    }

    // Validation.

    @Test fun componentOutOfRangeIsRejected() {
        try {
            HuntCast.score(input(wind = 1.5))
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Wind"))
        }
        try {
            HuntCast.moonScore(1.5)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("illuminationPct"))
        }
    }
}
