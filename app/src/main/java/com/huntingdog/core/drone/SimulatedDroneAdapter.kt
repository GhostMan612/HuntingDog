// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.drone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SimulatedDroneAdapter : DroneController {
    private val _telemetry = MutableStateFlow(DroneTelemetry(modelName = "Simulated Recon Drone"))
    override val telemetry: StateFlow<DroneTelemetry> = _telemetry.asStateFlow()

    override suspend fun connect(): Result<Unit> {
        _telemetry.value = DroneTelemetry(
            connected = true,
            modelName = "Simulated Recon Drone",
            batteryPercent = 96,
            activeMissionState = "READY"
        )
        return Result.success(Unit)
    }

    override suspend fun executePhotoReconAndReturn(mission: ReconMission): Result<List<String>> {
        if (!mission.vlosConfirmed || !mission.dnrComplianceAcknowledged) {
            return Result.failure(SecurityException("FAA VLOS and DNR compliance interlock not acknowledged."))
        }
        val captured = mission.waypoints.mapIndexedNotNull { idx, wp ->
            if (wp.capturePhoto) "sim_${mission.missionId}_wp$idx.jpg" else null
        }
        _telemetry.value = _telemetry.value.copy(
            position = mission.homePoint,
            activeMissionState = "RETURNED_HOME"
        )
        return Result.success(captured)
    }

    override suspend fun abortAndReturnToHome(): Result<Unit> {
        _telemetry.value = _telemetry.value.copy(activeMissionState = "ABORTED_RTH")
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        _telemetry.value = DroneTelemetry(modelName = "Simulated Recon Drone")
    }
}
