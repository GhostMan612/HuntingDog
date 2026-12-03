// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.drone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DjiDroneAdapter : DroneController {
    private val _telemetry = MutableStateFlow(DroneTelemetry(modelName = "DJI SDK Adapter"))
    override val telemetry: StateFlow<DroneTelemetry> = _telemetry.asStateFlow()

    override suspend fun connect(): Result<Unit> {
        return Result.failure(IllegalStateException("DJI aircraft bridge requires physical SDK registration."))
    }

    override suspend fun executePhotoReconAndReturn(mission: ReconMission): Result<List<String>> {
        if (!mission.vlosConfirmed || !mission.dnrComplianceAcknowledged) {
            return Result.failure(SecurityException("FAA VLOS and DNR compliance interlock not acknowledged."))
        }
        if (!_telemetry.value.connected) {
            return Result.failure(IllegalStateException("No DJI aircraft connected."))
        }
        return Result.success(emptyList())
    }

    override suspend fun abortAndReturnToHome(): Result<Unit> {
        _telemetry.value = _telemetry.value.copy(activeMissionState = "RTH_TRIGGERED")
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        _telemetry.value = DroneTelemetry(modelName = "DJI SDK Adapter")
    }
}
