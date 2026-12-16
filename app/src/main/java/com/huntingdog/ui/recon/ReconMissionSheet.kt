// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.recon

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.huntingdog.R
import com.huntingdog.core.recon.AircraftTelemetry
import com.huntingdog.core.recon.ReconComplianceGate
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.FieldState
import com.huntingdog.ui.FieldViewModel
import java.util.UUID

/**
 * HD-24: aircraft actions stay hidden unless the bridge reports a linked
 * control runtime. The shipped bridge always reports false, so a configured
 * SDK key alone never makes Connect or Abort look operational.
 */
internal fun aircraftActionsVisible(telemetry: AircraftTelemetry): Boolean =
    telemetry.deviceControlAvailable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReconMissionSheet(model: FieldViewModel, state: FieldState, telemetry: FieldTelemetry, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var homeLat by remember {
        mutableStateOf(if (telemetry.gnssState == "FIX") telemetry.latitude?.toString().orEmpty() else "")
    }
    var homeLon by remember {
        mutableStateOf(if (telemetry.gnssState == "FIX") telemetry.longitude?.toString().orEmpty() else "")
    }
    var rthAlt by remember { mutableStateOf("60") }
    var vlos by remember { mutableStateOf(false) }
    var lawful by remember { mutableStateOf(false) }
    val waypoints = remember { mutableStateListOf<ReconWaypoint>() }
    var waypointLat by remember { mutableStateOf("") }
    var waypointLon by remember { mutableStateOf("") }
    var waypointAlt by remember { mutableStateOf("60") }
    var waypointHover by remember { mutableStateOf("0") }
    var waypointCapture by remember { mutableStateOf(true) }
    var localError by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<ReconMissionPlan?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri ->
        val plan = pendingExport
        pendingExport = null
        if (uri != null && plan != null) model.exportReconMission(plan, uri)
    }

    fun buildPlan(): ReconMissionPlan? = try {
        localError = null
        ReconMissionPlan(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            homeLat = homeLat.toDouble(),
            homeLon = homeLon.toDouble(),
            waypoints = waypoints.toList(),
            rthAltitudeM = rthAlt.toDouble(),
            vlosConfirmed = vlos,
            lawfulNonHuntingConfirmed = lawful,
            createdAtUtc = System.currentTimeMillis()
        )
    } catch (failure: Exception) {
        localError = failure.message?.take(240) ?: "Check mission name, home coordinates, waypoints, and altitudes."
        null
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.bg_drone_recon),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(96.dp)
            )
            Text("Recon mission planner", style = MaterialTheme.typography.titleLarge)
            Text("Lawful non-hunting inspection only (property, trail, camp, storm damage). Aircraft flight is never simulated by this app.")
            if (!state.reconAccess) {
                Text("Aircraft recon planning requires Pro or an active eligible trial. Saved missions remain readable below; saving, exporting, and aircraft controls are unavailable.")
            } else {
                val activeSeasons = ReconComplianceGate.activeSeasonTitles(state.regulations)
                if (activeSeasons.isNotEmpty()) {
                    Text(
                        ReconComplianceGate.DNR_WARNING_TEXT + " Active seasons: " + activeSeasons.joinToString("; "),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedTextField(
                    name, { name = it.take(128) },
                    label = { Text("Mission name") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy
                )
                if (telemetry.gnssState == "FIX" && telemetry.latitude != null && telemetry.longitude != null) {
                    Text("GNSS fix ${telemetry.latitude}, ${telemetry.longitude} (age ${telemetry.fixAgeMs ?: 0} ms)")
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                        enabled = !state.busy,
                        onClick = {
                            homeLat = telemetry.latitude.toString()
                            homeLon = telemetry.longitude.toString()
                        }
                    ) { Text("Use current GNSS fix as home") }
                } else {
                    Text("NO GNSS FIX (${telemetry.gnssState.lowercase()}) — enter home coordinates explicitly; none are invented.")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        homeLat, { homeLat = it },
                        label = { Text("Home latitude") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                    OutlinedTextField(
                        homeLon, { homeLon = it },
                        label = { Text("Home longitude") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                }
                OutlinedTextField(
                    rthAlt, { rthAlt = it },
                    label = { Text("Return-to-home altitude m (15–120)") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy
                )
                Text("Waypoints (${waypoints.size}/20, within 500 m of home)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        waypointLat, { waypointLat = it },
                        label = { Text("Waypoint latitude") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                    OutlinedTextField(
                        waypointLon, { waypointLon = it },
                        label = { Text("Waypoint longitude") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        waypointAlt, { waypointAlt = it },
                        label = { Text("Altitude m (10–120)") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                    OutlinedTextField(
                        waypointHover, { waypointHover = it },
                        label = { Text("Hover s (0–30)") },
                        modifier = Modifier.weight(1f),
                        enabled = !state.busy
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(waypointCapture, { waypointCapture = it }, enabled = !state.busy)
                    Text("Capture photo at this waypoint")
                }
                CyberdeckButton(
                    enabled = !state.busy && waypoints.size < 20,
                    onClick = {
                        try {
                            waypoints += ReconWaypoint(
                                lat = waypointLat.toDouble(),
                                lon = waypointLon.toDouble(),
                                altitudeM = waypointAlt.toDouble(),
                                capturePhoto = waypointCapture,
                                hoverSeconds = waypointHover.toInt()
                            )
                            localError = null
                        } catch (failure: Exception) {
                            localError = failure.message?.take(240)
                                ?: "Check waypoint coordinates, altitude (10–120 m), and hover (0–30 s)."
                        }
                    }
                ) { Text("Add waypoint") }
                waypoints.forEachIndexed { index, waypoint ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "WP${index + 1}: ${waypoint.lat}, ${waypoint.lon} • ${waypoint.altitudeM} m" +
                                (if (waypoint.capturePhoto) " • photo" else "") +
                                (if (waypoint.hoverSeconds > 0) " • hover ${waypoint.hoverSeconds}s" else ""),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall
                        )
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { waypoints.removeAt(index) }) { Text("Remove") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(vlos, { vlos = it }, enabled = !state.busy)
                    Text("I will maintain visual line of sight (VLOS) at all times")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(lawful, { lawful = it }, enabled = !state.busy)
                    Text("This is a lawful non-hunting inspection; it will not locate, scout, or aid taking wild animals")
                }
                (localError ?: state.actionError)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    "DJI SDK configured: ${state.reconTelemetry.sdkConfigured} • ${state.reconTelemetry.status}" +
                        (state.reconTelemetry.batteryPercent?.let { " • Battery $it%" } ?: "")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CyberdeckButton(
                        enabled = !state.busy,
                        onClick = { buildPlan()?.let(model::saveReconMission) }
                    ) { Text("Save mission to encrypted vault") }
                    CyberdeckButton(
                        enabled = !state.busy,
                        onClick = {
                            buildPlan()?.let { plan ->
                                pendingExport = plan
                                exportLauncher.launch("recon-mission.kmz")
                            }
                        }
                    ) { Text("Export DJI WPML (.kmz)") }
                }
                // HD-24: device control renders only when a real aircraft
                // bridge runtime reports that it is available. The shipped
                // bridge always reports false, so this disconnected build has
                // no enabled Connect or Abort action; planning, constraint
                // review, saved missions and WPML export stay available.
                if (aircraftActionsVisible(state.reconTelemetry)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CyberdeckButton(enabled = !state.busy, onClick = { model.connectReconAircraft() }) {
                            Text("Connect aircraft")
                        }
                        CyberdeckButton(enabled = !state.busy, onClick = { model.abortRecon() }) {
                            Text("Abort / return to home")
                        }
                    }
                } else {
                    Text(
                        "Device control is unavailable in this build: no aircraft-control runtime is linked. " +
                            "Plan and review the mission here, save it to the encrypted vault, or export the " +
                            "WPML .kmz and import it in DJI Pilot 2 / RC to fly it."
                    )
                }
            }
            Text("Saved missions", style = MaterialTheme.typography.titleMedium)
            if (state.droneMissions.isEmpty()) {
                Text("No saved recon missions.")
            }
            state.droneMissions.forEach { plan ->
                Text("${plan.name} • ${plan.waypoints.size} waypoint(s) • RTH ${plan.rthAltitudeM} m")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                        enabled = !state.busy,
                        onClick = { model.setActiveReconMission(plan.id) }
                    ) { Text(if (state.activeReconMissionId == plan.id) "Showing on map" else "Show on map") }
                    if (state.reconAccess) {
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                            enabled = !state.busy,
                            onClick = {
                                pendingExport = plan
                                exportLauncher.launch("recon-mission.kmz")
                            }
                        ) { Text("Export .kmz") }
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                            enabled = !state.busy,
                            onClick = { model.deleteDroneMission(plan.id) }
                        ) { Text("Delete") }
                    }
                }
            }
            state.notice?.let { Text(it) }
            Text("", modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
