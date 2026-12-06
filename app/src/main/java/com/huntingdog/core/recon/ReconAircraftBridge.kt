// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import com.huntingdog.BuildConfig
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AircraftTelemetry(
    val connected: Boolean = false,
    val sdkConfigured: Boolean = false,
    val batteryPercent: Int? = null,
    val status: String = "Not connected"
)

interface ReconAircraftBridge {
    val telemetry: StateFlow<AircraftTelemetry>
    val sdkConfigured: Boolean
    suspend fun connect(): Result<Unit>
    suspend fun uploadAndStartWpml(kmzFile: File, plan: ReconMissionPlan): Result<Unit>
    suspend fun abortAndReturnToHome(): Result<Unit>
    suspend fun disconnect()
}

class DjiMobileSdkBridge : ReconAircraftBridge {
    override val sdkConfigured: Boolean get() = BuildConfig.DJI_APP_KEY.isNotBlank()

    private val _telemetry = MutableStateFlow(
        AircraftTelemetry(
            connected = false,
            sdkConfigured = BuildConfig.DJI_APP_KEY.isNotBlank(),
            status = if (BuildConfig.DJI_APP_KEY.isNotBlank()) {
                "DJI App Key configured locally; no aircraft bridge runtime is linked in this build"
            } else {
                "DJI Mobile SDK is not configured (no local DJI_APP_KEY)"
            }
        )
    )
    override val telemetry: StateFlow<AircraftTelemetry> = _telemetry.asStateFlow()

    override suspend fun connect(): Result<Unit> {
        val reason = if (!sdkConfigured) {
            "DJI Mobile SDK is not configured: supply DJI_APP_KEY via gitignored local.properties"
        } else {
            "No DJI aircraft bridge runtime is linked in this build; export the WPML .kmz and import it in DJI Pilot 2 / RC instead"
        }
        _telemetry.value = _telemetry.value.copy(connected = false, status = reason)
        return Result.failure(IllegalStateException(reason))
    }

    override suspend fun uploadAndStartWpml(kmzFile: File, plan: ReconMissionPlan): Result<Unit> {
        if (!kmzFile.isFile) {
            return Result.failure(IllegalStateException("WPML mission file does not exist"))
        }
        plan.validate()
        return connect()
    }

    override suspend fun abortAndReturnToHome(): Result<Unit> {
        if (!_telemetry.value.connected) {
            return Result.failure(IllegalStateException("No DJI aircraft is connected; nothing to abort"))
        }
        return Result.failure(IllegalStateException("No DJI aircraft bridge runtime is linked in this build"))
    }

    override suspend fun disconnect() {
        _telemetry.value = AircraftTelemetry(
            connected = false,
            sdkConfigured = sdkConfigured,
            status = "Disconnected"
        )
    }
}
