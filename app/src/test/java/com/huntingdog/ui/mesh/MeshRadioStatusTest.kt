// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshPermissionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val BLE_PERMISSIONS = setOf(
    MeshPermissionPolicy.PERMISSION_BLUETOOTH_SCAN,
    MeshPermissionPolicy.PERMISSION_BLUETOOTH_CONNECT,
    MeshPermissionPolicy.PERMISSION_BLUETOOTH_ADVERTISE
)
private val WIFI_PERMISSION = setOf(MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES)

/** HD-48: per-transport readiness is derived and never a generic "connected" indicator. */
class MeshRadioStatusTest {
    private fun status(
        bearer: MeshBearer = MeshBearer.BLE,
        sdkInt: Int = 33,
        granted: Set<String> = BLE_PERMISSIONS,
        location: Boolean = true,
        available: Boolean = true,
        radioOn: Boolean = true,
        active: Boolean = false,
        peers: Int = 0,
        message: String = "Mesh radios are stopped."
    ) = meshRadioStatus(
        bearer = bearer,
        sdkInt = sdkInt,
        grantedPermissions = granted,
        locationEnabled = location,
        radioAvailable = available,
        radioEnabled = radioOn,
        discoveryActive = active,
        discoveredPeerCount = peers,
        transportMessage = message
    )

    @Test fun missingPermissionWinsOverRadioAndDiscovery() {
        val row = status(granted = emptySet(), radioOn = false, active = true)
        assertEquals(MeshRadioReadiness.NEEDS_PERMISSION, row.readiness)
        assertTrue(row.title.contains("needs permission"))
        assertFalse(row.retryable)
    }

    @Test fun locationToggleIsReportedOnlyOnBandsThatRequireIt() {
        val fine = setOf(MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION)
        assertEquals(
            MeshRadioReadiness.LOCATION_OFF,
            status(sdkInt = 30, granted = fine, location = false).readiness
        )
        assertEquals(
            MeshRadioReadiness.READY,
            status(sdkInt = 31, granted = BLE_PERMISSIONS, location = false, active = true).readiness
        )
    }

    @Test fun radioOffIsRetryableAndUnavailableIsNot() {
        val off = status(radioOn = false)
        assertEquals(MeshRadioReadiness.RADIO_OFF, off.readiness)
        assertTrue(off.retryable)

        val absent = status(available = false)
        assertEquals(MeshRadioReadiness.UNAVAILABLE, absent.readiness)
        assertFalse(absent.retryable)
    }

    @Test fun activeDiscoveryIsReadyWithoutClaimingAConnection() {
        val ble = status(active = true, peers = 2, message = "BLE discovery is active in the foreground.")
        assertEquals(MeshRadioReadiness.READY, ble.readiness)
        assertTrue(ble.detail.contains("2 partners discovered"))
        assertFalse(ble.title.contains("connected", ignoreCase = true))

        val wifi = status(
            bearer = MeshBearer.WIFI_DIRECT,
            granted = WIFI_PERMISSION,
            active = true,
            message = "Wi-Fi Direct discovery is active in the foreground."
        )
        assertEquals(MeshRadioReadiness.READY, wifi.readiness)
        assertTrue(wifi.detail.contains("formed per send"))
        assertTrue(wifi.detail.contains("not acknowledged"))
        assertFalse(wifi.detail.contains("connected", ignoreCase = true))
    }

    @Test fun stoppedWifiSaysGroupNotFormed() {
        val row = status(bearer = MeshBearer.WIFI_DIRECT, granted = WIFI_PERMISSION)
        assertEquals(MeshRadioReadiness.NOT_STARTED, row.readiness)
        assertTrue(row.title.contains("group not formed"))
        assertTrue(row.retryable)
    }

    @Test fun bearerFailuresAreReportedPerTransport() {
        val bleError = "BLE scan failed with code 3. Check Bluetooth permission and power."
        val wifiError = "Wi-Fi Direct discovery failed with code 2. QR packs remain available."
        assertEquals(MeshRadioReadiness.ERROR, status(message = bleError).readiness)
        assertEquals(
            MeshRadioReadiness.ERROR,
            status(bearer = MeshBearer.WIFI_DIRECT, granted = WIFI_PERMISSION, message = wifiError).readiness
        )
        assertNull(meshRadioFailureMessage(MeshBearer.BLE, wifiError))
        assertNull(meshRadioFailureMessage(MeshBearer.WIFI_DIRECT, bleError))
    }

    // HD-48: the bearer name matches whole words only - "available" is not BLE,
    // and a bare "available" is not a failure either.
    @Test fun bleNameRequiresAWholeWord() {
        assertNull(meshRadioFailureMessage(MeshBearer.BLE, "Mesh sharing is available."))
        assertNull(meshRadioFailureMessage(MeshBearer.WIFI_DIRECT, "Mesh sharing is available."))
        assertNull(meshRadioFailureMessage(MeshBearer.BLE, "Bluetooth is available."))
        assertEquals(
            "Bluetooth is not available.",
            meshRadioFailureMessage(MeshBearer.BLE, "Bluetooth is not available.")
        )
    }

    @Test fun bluetoothOffIsAnError() {
        val message = "Bluetooth is off. Turn it on in system settings."
        assertEquals(message, meshRadioFailureMessage(MeshBearer.BLE, message))
    }

    @Test fun wifiListenerPortInUseIsAWifiError() {
        val message = "Wi-Fi Direct listener could not start - port 1234 is in use"
        assertEquals(message, meshRadioFailureMessage(MeshBearer.WIFI_DIRECT, message))
        assertNull(meshRadioFailureMessage(MeshBearer.BLE, message))
    }

    // HD-48: one shared transport message can name both transports. A
    // transport that appears only in a success clause must not be marked as
    // an error because another transport failed in a different clause.
    @Test fun mixedMessageDoesNotBlameTheTransportInASuccessClause() {
        val wifiFailed = "Wi-Fi Direct discovery failed; BLE discovery is active."
        assertEquals(wifiFailed, meshRadioFailureMessage(MeshBearer.WIFI_DIRECT, wifiFailed))
        assertNull(meshRadioFailureMessage(MeshBearer.BLE, wifiFailed))

        val bleFailed = "BLE scan failed. Wi-Fi Direct discovery is active."
        assertEquals(bleFailed, meshRadioFailureMessage(MeshBearer.BLE, bleFailed))
        assertNull(meshRadioFailureMessage(MeshBearer.WIFI_DIRECT, bleFailed))
    }

    @Test fun unrelatedOrPositiveMessagesAreNotErrors() {
        assertNull(
            meshRadioFailureMessage(
                MeshBearer.BLE,
                "Incoming mesh packet dropped: receive queue is full."
            )
        )
        assertNull(
            meshRadioFailureMessage(
                MeshBearer.BLE,
                "BLE discovery is active in the foreground. Stop it when pairing is complete."
            )
        )
        assertEquals(MeshRadioReadiness.NOT_STARTED, status(message = "Mesh discovery stopped.").readiness)
    }
}
