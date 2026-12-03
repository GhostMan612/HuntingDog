// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.drone

import kotlinx.coroutines.flow.StateFlow

data class GeoPoint(val lat: Double, val lon: Double, val altitudeM: Double)

data class ReconWaypoint(
    val point: GeoPoint,
    val capturePhoto: Boolean = true,
    val hoverSeconds: Int = 3
)

data class ReconMission(
    val missionId: String,
    val homePoint: GeoPoint,
    val waypoints: List<ReconWaypoint>,
    val rthAltitudeM: Double,
    val vlosConfirmed: Boolean,
    val dnrComplianceAcknowledged: Boolean
)

data class DroneTelemetry(
    val connected: Boolean = false,
    val modelName: String = "Disconnected",
    val batteryPercent: Int = 0,
    val position: GeoPoint? = null,
    val activeMissionState: String = "IDLE"
)

interface DroneController {
    val telemetry: StateFlow<DroneTelemetry>
    suspend fun connect(): Result<Unit>
    suspend fun executePhotoReconAndReturn(mission: ReconMission): Result<List<String>>
    suspend fun abortAndReturnToHome(): Result<Unit>
    suspend fun disconnect()
}
