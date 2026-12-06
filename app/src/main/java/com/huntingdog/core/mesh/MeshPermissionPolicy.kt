// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

internal enum class MeshRadioKind {
    BLE,
    WIFI_DIRECT
}

internal enum class MeshPermissionState {
    READY,
    MISSING_PERMISSION,
    LOCATION_TOGGLE_OFF,
    RADIO_DISABLED
}

internal object MeshPermissionPolicy {
    const val PERMISSION_ACCESS_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val PERMISSION_BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    const val PERMISSION_BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val PERMISSION_BLUETOOTH_ADVERTISE = "android.permission.BLUETOOTH_ADVERTISE"
    const val PERMISSION_NEARBY_WIFI_DEVICES = "android.permission.NEARBY_WIFI_DEVICES"

    val allRuntimePermissions: List<String> = listOf(
        PERMISSION_ACCESS_FINE_LOCATION,
        PERMISSION_BLUETOOTH_SCAN,
        PERMISSION_BLUETOOTH_CONNECT,
        PERMISSION_BLUETOOTH_ADVERTISE,
        PERMISSION_NEARBY_WIFI_DEVICES
    )

    fun requiredPermissions(sdkInt: Int, kind: MeshRadioKind): List<String> = when (kind) {
        MeshRadioKind.BLE -> when {
            sdkInt < 23 -> emptyList()
            sdkInt <= 30 -> listOf(PERMISSION_ACCESS_FINE_LOCATION)
            else -> listOf(
                PERMISSION_BLUETOOTH_SCAN,
                PERMISSION_BLUETOOTH_CONNECT,
                PERMISSION_BLUETOOTH_ADVERTISE
            )
        }
        MeshRadioKind.WIFI_DIRECT -> when {
            sdkInt < 23 -> emptyList()
            sdkInt <= 32 -> listOf(PERMISSION_ACCESS_FINE_LOCATION)
            else -> listOf(PERMISSION_NEARBY_WIFI_DEVICES)
        }
    }

    fun requiresLocationToggle(sdkInt: Int, kind: MeshRadioKind): Boolean = when (kind) {
        MeshRadioKind.BLE -> sdkInt <= 30
        MeshRadioKind.WIFI_DIRECT -> sdkInt <= 32
    }

    fun evaluate(
        sdkInt: Int,
        kind: MeshRadioKind,
        grantedPermissions: Set<String>,
        locationToggleEnabled: Boolean,
        radioEnabled: Boolean
    ): MeshPermissionState {
        if (requiredPermissions(sdkInt, kind).any { it !in grantedPermissions }) {
            return MeshPermissionState.MISSING_PERMISSION
        }
        if (requiresLocationToggle(sdkInt, kind) && !locationToggleEnabled) {
            return MeshPermissionState.LOCATION_TOGGLE_OFF
        }
        if (!radioEnabled) return MeshPermissionState.RADIO_DISABLED
        return MeshPermissionState.READY
    }

    fun missingPermissions(
        sdkInt: Int,
        kinds: Set<MeshRadioKind>,
        grantedPermissions: Set<String>
    ): List<String> = kinds
        .flatMap { requiredPermissions(sdkInt, it) }
        .distinct()
        .filter { it !in grantedPermissions }

    fun userMessage(state: MeshPermissionState, kind: MeshRadioKind): String = when (state) {
        MeshPermissionState.READY -> ""
        MeshPermissionState.MISSING_PERMISSION -> when (kind) {
            MeshRadioKind.BLE ->
                "Bluetooth permission is required for BLE mesh discovery. Grant nearby Bluetooth permission or use QR packs."
            MeshRadioKind.WIFI_DIRECT ->
                "Nearby Wi-Fi permission is required for Wi-Fi Direct discovery. Grant Nearby Wi-Fi devices permission or use QR packs."
        }
        MeshPermissionState.LOCATION_TOGGLE_OFF -> when (kind) {
            MeshRadioKind.BLE ->
                "Android Location is off. Turn Location on in system settings for Bluetooth partner discovery, or use QR packs."
            MeshRadioKind.WIFI_DIRECT ->
                "Android Location is off. Turn Location on in system settings for Wi-Fi Direct partner discovery, or use QR packs."
        }
        MeshPermissionState.RADIO_DISABLED -> when (kind) {
            MeshRadioKind.BLE ->
                "Bluetooth is off. Turn it on to discover partners, or use QR packs."
            MeshRadioKind.WIFI_DIRECT ->
                "Wi-Fi is off. Turn it on to discover partners, or use QR packs."
        }
    }
}
