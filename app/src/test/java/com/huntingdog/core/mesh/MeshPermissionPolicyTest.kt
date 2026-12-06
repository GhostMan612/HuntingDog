// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshPermissionPolicyTest {
    @Test fun bleBandsFollowSdkBoundaries() {
        val fine = listOf(MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION)
        val nearbyBluetooth = listOf(
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_SCAN,
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_CONNECT,
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_ADVERTISE
        )
        assertEquals(emptyList<String>(), MeshPermissionPolicy.requiredPermissions(22, MeshRadioKind.BLE))
        for (sdk in listOf(23, 27, 28, 29, 30)) {
            assertEquals(fine, MeshPermissionPolicy.requiredPermissions(sdk, MeshRadioKind.BLE))
        }
        for (sdk in listOf(31, 32, 33, 34, 36)) {
            assertEquals(nearbyBluetooth, MeshPermissionPolicy.requiredPermissions(sdk, MeshRadioKind.BLE))
        }
    }

    @Test fun wifiBandsFollowSdkBoundaries() {
        val fine = listOf(MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION)
        val nearbyWifi = listOf(MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES)
        assertEquals(emptyList<String>(), MeshPermissionPolicy.requiredPermissions(22, MeshRadioKind.WIFI_DIRECT))
        for (sdk in listOf(23, 27, 28, 29, 30, 31, 32)) {
            assertEquals(fine, MeshPermissionPolicy.requiredPermissions(sdk, MeshRadioKind.WIFI_DIRECT))
        }
        for (sdk in listOf(33, 34, 36)) {
            assertEquals(nearbyWifi, MeshPermissionPolicy.requiredPermissions(sdk, MeshRadioKind.WIFI_DIRECT))
        }
    }

    @Test fun locationToggleBandsFollowSdkBoundaries() {
        for (sdk in listOf(22, 23, 27, 28, 29, 30)) {
            assertTrue(MeshPermissionPolicy.requiresLocationToggle(sdk, MeshRadioKind.BLE))
        }
        for (sdk in listOf(31, 32, 33, 34, 36)) {
            assertFalse(MeshPermissionPolicy.requiresLocationToggle(sdk, MeshRadioKind.BLE))
        }
        for (sdk in listOf(22, 23, 27, 28, 29, 30, 31, 32)) {
            assertTrue(MeshPermissionPolicy.requiresLocationToggle(sdk, MeshRadioKind.WIFI_DIRECT))
        }
        for (sdk in listOf(33, 34, 36)) {
            assertFalse(MeshPermissionPolicy.requiresLocationToggle(sdk, MeshRadioKind.WIFI_DIRECT))
        }
    }

    @Test fun evaluationDistinguishesFailureStates() {
        val fine = MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION
        assertEquals(
            MeshPermissionState.MISSING_PERMISSION,
            MeshPermissionPolicy.evaluate(30, MeshRadioKind.BLE, emptySet(), false, false)
        )
        assertEquals(
            MeshPermissionState.LOCATION_TOGGLE_OFF,
            MeshPermissionPolicy.evaluate(30, MeshRadioKind.BLE, setOf(fine), false, false)
        )
        assertEquals(
            MeshPermissionState.RADIO_DISABLED,
            MeshPermissionPolicy.evaluate(30, MeshRadioKind.BLE, setOf(fine), true, false)
        )
        assertEquals(
            MeshPermissionState.READY,
            MeshPermissionPolicy.evaluate(30, MeshRadioKind.BLE, setOf(fine), true, true)
        )
    }

    @Test fun evaluationAppliesBandSpecificRulesAtBoundaries() {
        val fine = MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION
        val bluetoothGranted = setOf(
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_SCAN,
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_CONNECT,
            MeshPermissionPolicy.PERMISSION_BLUETOOTH_ADVERTISE
        )
        assertEquals(
            MeshPermissionState.READY,
            MeshPermissionPolicy.evaluate(31, MeshRadioKind.BLE, bluetoothGranted, false, true)
        )
        assertEquals(
            MeshPermissionState.MISSING_PERMISSION,
            MeshPermissionPolicy.evaluate(31, MeshRadioKind.BLE, setOf(fine), true, true)
        )
        assertEquals(
            MeshPermissionState.LOCATION_TOGGLE_OFF,
            MeshPermissionPolicy.evaluate(32, MeshRadioKind.WIFI_DIRECT, setOf(fine), false, true)
        )
        assertEquals(
            MeshPermissionState.READY,
            MeshPermissionPolicy.evaluate(
                33, MeshRadioKind.WIFI_DIRECT,
                setOf(MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES), false, true
            )
        )
        assertEquals(
            MeshPermissionState.READY,
            MeshPermissionPolicy.evaluate(36, MeshRadioKind.WIFI_DIRECT, setOf(MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES), false, true)
        )
        assertEquals(
            MeshPermissionState.RADIO_DISABLED,
            MeshPermissionPolicy.evaluate(34, MeshRadioKind.WIFI_DIRECT, setOf(MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES), false, false)
        )
        assertEquals(
            MeshPermissionState.READY,
            MeshPermissionPolicy.evaluate(22, MeshRadioKind.BLE, emptySet(), true, true)
        )
    }

    @Test fun missingPermissionsUnionDeduplicatesAcrossKinds() {
        assertEquals(
            listOf(MeshPermissionPolicy.PERMISSION_ACCESS_FINE_LOCATION),
            MeshPermissionPolicy.missingPermissions(
                30, setOf(MeshRadioKind.BLE, MeshRadioKind.WIFI_DIRECT), emptySet()
            )
        )
        assertEquals(
            listOf(
                MeshPermissionPolicy.PERMISSION_BLUETOOTH_SCAN,
                MeshPermissionPolicy.PERMISSION_BLUETOOTH_CONNECT,
                MeshPermissionPolicy.PERMISSION_BLUETOOTH_ADVERTISE,
                MeshPermissionPolicy.PERMISSION_NEARBY_WIFI_DEVICES
            ),
            MeshPermissionPolicy.missingPermissions(
                34, setOf(MeshRadioKind.BLE, MeshRadioKind.WIFI_DIRECT), emptySet()
            )
        )
        assertEquals(
            emptyList<String>(),
            MeshPermissionPolicy.missingPermissions(
                36,
                setOf(MeshRadioKind.BLE, MeshRadioKind.WIFI_DIRECT),
                MeshPermissionPolicy.allRuntimePermissions.toSet()
            )
        )
    }

    @Test fun userMessagesDistinguishEveryFailureState() {
        val messages = MeshPermissionState.entries
            .filter { it != MeshPermissionState.READY }
            .map { MeshPermissionPolicy.userMessage(it, MeshRadioKind.WIFI_DIRECT) }
        assertEquals(3, messages.distinct().size)
        assertTrue(messages.all { it.isNotBlank() })
        assertEquals("", MeshPermissionPolicy.userMessage(MeshPermissionState.READY, MeshRadioKind.BLE))
    }
}
