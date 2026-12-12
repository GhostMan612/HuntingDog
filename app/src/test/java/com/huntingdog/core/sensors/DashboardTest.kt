// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.*
import org.junit.Test

class DashboardTest {

    private fun trackData(
        distanceMeters: Double = 0.0,
        durationMs: Long = 0L,
        averageSpeedMps: Double? = null,
        maxSpeedMps: Double? = null,
        currentSpeedMps: Double? = null,
        elevationGainM: Double = 0.0,
        elevationLossM: Double = 0.0,
        pointCount: Int = 0
    ) = DashboardTrackData(
        distanceMeters, durationMs, averageSpeedMps, maxSpeedMps,
        currentSpeedMps, elevationGainM, elevationLossM, pointCount
    )

    private fun cell(
        kind: DashboardItemKind = DashboardItemKind.BASIC,
        source: DashboardSourceId,
        scope: DashboardScope = DashboardScope.WHOLE_TRACK,
        span: Int = 1,
        id: String = "cell-${source.name}"
    ) = DashboardCell(id = id, kind = kind, sourceId = source, scope = scope, columnSpan = span)

    // Layout validation

    @Test fun defaultLayoutIsValid() {
        val layout = DashboardLayout.default()
        assertTrue(layout.validate().toString(), layout.isValid())
        assertEquals(2, layout.columns)
        assertEquals(DashboardPlacement.TOP, layout.placement)
    }

    @Test fun validateRejectsDuplicateIds() {
        val layout = DashboardLayout(2, DashboardPlacement.TOP, listOf(
            cell(source = DashboardSourceId.HEADING, id = "same"),
            cell(source = DashboardSourceId.PRESSURE, id = "same")
        ))
        assertTrue(layout.validate().any { it.contains("duplicate cell id") })
    }

    @Test fun validateRejectsSpanOverflow() {
        val layout = DashboardLayout(2, DashboardPlacement.TOP, listOf(
            cell(source = DashboardSourceId.HEADING, span = 3)
        ))
        assertTrue(layout.validate().any { it.contains("spans 3 of 2") })
    }

    @Test fun validateRejectsChartWithoutSeries() {
        val layout = DashboardLayout(2, DashboardPlacement.TOP, listOf(
            cell(kind = DashboardItemKind.CHART, source = DashboardSourceId.HEADING)
        ))
        assertTrue(layout.validate().any { it.contains("no chart series") })
    }

    @Test fun validateAcceptsChartWithSeriesSource() {
        val layout = DashboardLayout(2, DashboardPlacement.TOP, listOf(
            cell(kind = DashboardItemKind.CHART, source = DashboardSourceId.PRESSURE)
        ))
        assertTrue(layout.isValid())
    }

    @Test fun validateRejectsEmptyLayoutAndBadColumns() {
        assertTrue(DashboardLayout(0, DashboardPlacement.TOP, listOf(cell(source = DashboardSourceId.HEADING))).validate().isNotEmpty())
        assertTrue(DashboardLayout(2, DashboardPlacement.TOP, emptyList()).validate().any { it.contains("no cells") })
    }

    // Lap tracker

    @Test fun lapTrackerAccumulatesSessionAndLap() {
        val tracker = LapTracker()
        tracker.onFix(distanceDeltaMeters = 100.0, altitudeM = 100.0, speedMps = 2.0, nowElapsedNanos = 0L)
        tracker.onFix(distanceDeltaMeters = 100.0, altitudeM = 110.0, speedMps = 3.0, nowElapsedNanos = 10_000_000_000L)
        val session = tracker.sessionStats(10_000_000_000L)
        assertEquals(200.0, session.distanceMeters, 0.001)
        assertEquals(10_000L, session.durationMs)
        assertEquals(20.0, session.averageSpeedMps!!, 0.001)
        assertEquals(3.0, session.maxSpeedMps!!, 0.001)
        assertEquals(3.0, session.currentSpeedMps!!, 0.001)
        assertEquals(10.0, session.elevationGainM, 0.001)
        assertEquals(0.0, session.elevationLossM, 0.001)
        assertEquals(2, session.pointCount)
        val lap = tracker.lapStats(10_000_000_000L)
        assertEquals(200.0, lap.distanceMeters, 0.001)
        assertEquals(10.0, lap.elevationGainM, 0.001)
    }

    @Test fun markLapResetsLapButKeepsSession() {
        val tracker = LapTracker()
        tracker.onFix(100.0, 100.0, 2.0, 0L)
        tracker.onFix(50.0, 95.0, 1.0, 5_000_000_000L)
        val lap = tracker.markLap(5_000_000_000L)
        assertEquals(1, lap.lapIndex)
        assertEquals(150.0, lap.stats.distanceMeters, 0.001)
        assertEquals(5.0, lap.stats.elevationLossM, 0.001)
        assertEquals(2, tracker.currentLapIndex)
        tracker.onFix(20.0, 95.0, 1.0, 6_000_000_000L)
        assertEquals(20.0, tracker.lapStats(6_000_000_000L).distanceMeters, 0.001)
        assertEquals(170.0, tracker.sessionStats(6_000_000_000L).distanceMeters, 0.001)
    }

    @Test fun lapTrackerIgnoresAltitudeSpike() {
        val tracker = LapTracker()
        tracker.onFix(10.0, 100.0, 1.0, 0L)
        // A 500 m jump in one fix is a spike, not a climb.
        tracker.onFix(10.0, 600.0, 1.0, 1_000_000_000L)
        val session = tracker.sessionStats(1_000_000_000L)
        assertEquals(0.0, session.elevationGainM, 0.001)
        assertEquals(0.0, session.elevationLossM, 0.001)
    }

    @Test fun lapTrackerIgnoresBadFixes() {
        val tracker = LapTracker()
        tracker.onFix(-5.0, 100.0, 1.0, 0L)
        tracker.onFix(Double.NaN, 100.0, 1.0, 0L)
        assertFalse(tracker.isRunning)
        assertEquals(0.0, tracker.sessionStats(0L).distanceMeters, 0.001)
    }

    // Series

    @Test fun seriesCapsAtMaxSamplesAndIgnoresNonFinite() {
        val series = DashboardSeries(maxSamples = 3)
        series.append(Double.NaN, 0L)
        series.append(1.0, 1L)
        series.append(2.0, 2L)
        series.append(3.0, 3L)
        series.append(4.0, 4L)
        assertEquals(3, series.size)
        assertEquals(listOf(2.0, 3.0, 4.0), series.samples.map { it.second })
        assertEquals(4.0, series.latest!!, 0.001)
    }

    // Resolver

    @Test fun resolverHeadingBadgeAndUnavailable() {
        val noHeading = DashboardResolver.resolve(
            cell(source = DashboardSourceId.HEADING), FieldTelemetry(), null, null
        )
        assertFalse(noHeading.available)
        assertEquals("—", noHeading.valueText)
        val withHeading = DashboardResolver.resolve(
            cell(source = DashboardSourceId.HEADING),
            FieldTelemetry(magneticHeadingDeg = 45.0), null, null
        )
        assertEquals("045° NE", withHeading.valueText)
        assertEquals("magnetic · unavailable", withHeading.subText)
    }

    @Test fun resolverTrackCellsNeedRecording() {
        val distance = DashboardResolver.resolve(
            cell(source = DashboardSourceId.DISTANCE), FieldTelemetry(), null, null
        )
        assertFalse(distance.available)
        assertEquals("not recording", distance.subText)
        val withTrack = DashboardResolver.resolve(
            cell(source = DashboardSourceId.DISTANCE),
            FieldTelemetry(), trackData(distanceMeters = 1500.0, pointCount = 12), null
        )
        assertEquals("1.5km", withTrack.valueText)
        assertEquals("12 points", withTrack.subText)
    }

    @Test fun resolverLapScopeUsesLapData() {
        val lapCell = cell(source = DashboardSourceId.DISTANCE, scope = DashboardScope.LAP)
        val noLap = DashboardResolver.resolve(lapCell, FieldTelemetry(), trackData(distanceMeters = 5000.0), null)
        assertFalse(noLap.available)
        assertEquals("no lap yet", noLap.subText)
        val withLap = DashboardResolver.resolve(
            lapCell, FieldTelemetry(), trackData(distanceMeters = 5000.0),
            trackData(distanceMeters = 250.0)
        )
        assertEquals("250m", withLap.valueText)
    }

    @Test fun resolverPressureAndTrend() {
        val noBarometer = DashboardResolver.resolve(
            cell(source = DashboardSourceId.PRESSURE), FieldTelemetry(), null, null
        )
        assertFalse(noBarometer.available)
        val withPressure = DashboardResolver.resolve(
            cell(source = DashboardSourceId.PRESSURE),
            FieldTelemetry(pressureHpa = 1013.25, pressure = PressureAnalysis(PressureTrend.STEADY, null, 5, "Steady")),
            null, null
        )
        assertEquals("1013.3 hPa", withPressure.valueText)
        assertEquals("steady", withPressure.subText)
    }

    @Test fun resolverCurrentSpeedIsLiveNotScoped() {
        val lapSpeed = DashboardResolver.resolve(
            cell(source = DashboardSourceId.CURRENT_SPEED, scope = DashboardScope.LAP),
            FieldTelemetry(), trackData(currentSpeedMps = 2.5), null
        )
        assertEquals("2.5 m/s", lapSpeed.valueText)
        val noRecording = DashboardResolver.resolve(
            cell(source = DashboardSourceId.CURRENT_SPEED), FieldTelemetry(), null, null
        )
        assertFalse(noRecording.available)
    }

    @Test fun resolverLightWindowNeedsFix() {
        val noFix = DashboardResolver.resolve(
            cell(source = DashboardSourceId.LIGHT_WINDOW), FieldTelemetry(), null, null
        )
        assertFalse(noFix.available)
    }

    @Test fun resolverSeriesOnlyForChartableCells() {
        val series = DashboardSeries().apply { append(1010.0, 1L) }
        val chart = DashboardResolver.resolveSeries(
            cell(kind = DashboardItemKind.CHART, source = DashboardSourceId.PRESSURE), series
        )
        assertSame(series, chart)
        assertNull(DashboardResolver.resolveSeries(
            cell(kind = DashboardItemKind.BASIC, source = DashboardSourceId.PRESSURE), series
        ))
        assertNull(DashboardResolver.resolveSeries(
            cell(kind = DashboardItemKind.CHART, source = DashboardSourceId.HEADING), series
        ))
    }

    // Formatting

    @Test fun formatDashboardDuration() {
        assertEquals("0:00", formatDashboardDuration(0L))
        assertEquals("1:05", formatDashboardDuration(65_000L))
        assertEquals("1:01:01", formatDashboardDuration(3_661_000L))
        assertEquals("—", formatDashboardDuration(-1L))
    }

    @Test fun formatDashboardSpeed() {
        assertEquals("—", formatDashboardSpeed(null))
        assertEquals("—", formatDashboardSpeed(Double.NaN))
        assertEquals("2.5 m/s", formatDashboardSpeed(2.5))
    }
}
