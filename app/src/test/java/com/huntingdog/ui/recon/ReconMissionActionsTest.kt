// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.recon

import com.huntingdog.core.recon.AircraftTelemetry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-24: no aircraft action is offered without a linked control runtime. */
class ReconMissionActionsTest {
    @Test fun disconnectedBuildHidesAircraftActions() {
        assertFalse(aircraftActionsVisible(AircraftTelemetry()))
        assertFalse(aircraftActionsVisible(AircraftTelemetry(sdkConfigured = true)))
        assertFalse(aircraftActionsVisible(AircraftTelemetry(connected = true)))
        assertTrue(aircraftActionsVisible(AircraftTelemetry(deviceControlAvailable = true)))
    }
}
