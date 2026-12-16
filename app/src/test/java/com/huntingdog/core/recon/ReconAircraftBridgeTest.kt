// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-24: the shipped bridge never looks operational when no runtime is linked. */
class ReconAircraftBridgeTest {
    @Test fun shippedBridgeNeverOffersDeviceControl() = runTest {
        val bridge = DjiMobileSdkBridge()
        assertFalse(bridge.telemetry.value.deviceControlAvailable)
        assertFalse(bridge.telemetry.value.connected)
        assertTrue(bridge.connect().isFailure)
        assertFalse(bridge.telemetry.value.connected)
        assertTrue(bridge.abortAndReturnToHome().isFailure)
        bridge.disconnect()
        assertFalse(bridge.telemetry.value.deviceControlAvailable)
        assertFalse(bridge.telemetry.value.connected)
    }
}
