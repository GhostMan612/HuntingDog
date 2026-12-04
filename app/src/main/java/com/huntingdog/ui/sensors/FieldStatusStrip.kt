// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.sensors

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.core.sensors.PressureTrend
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun FieldStatusStrip(telemetry: FieldTelemetry, modifier: Modifier = Modifier, onPermissionsChanged: () -> Unit) {
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermissionsChanged() }
    val heading = telemetry.trueHeadingDeg?.let { "${it.toInt()}° T" }
        ?: telemetry.magneticHeadingDeg?.let { "${it.toInt()}° M (${telemetry.headingAccuracy.lowercase()})" } ?: "unavailable"
    val pressure = telemetry.pressureHpa?.let { String.format(Locale.ROOT, "%.1f hPa", it) } ?: "unavailable"
    val trend = when (telemetry.pressure.trend) {
        PressureTrend.FALLING_FAST -> "falling fast; possible front"
        PressureTrend.RISING_FAST -> "rising fast"
        PressureTrend.STEADY -> "steady"
        PressureTrend.UNAVAILABLE -> telemetry.pressure.reason.lowercase()
    }
    val formatter = DateTimeFormatter.ofPattern("HH:mm z", Locale.ROOT).withZone(ZoneId.systemDefault())
    fun time(value: Long?) = value?.let { formatter.format(Instant.ofEpochMilli(it)) } ?: "unavailable"
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(6.dp)) {
            Text("Heading $heading • $pressure • $trend", style = MaterialTheme.typography.bodySmall)
            val solar = telemetry.solunar
            Text(if (solar == null) "GNSS ${telemetry.gnssState.lowercase()} • light estimate unavailable • Verify with MN DNR"
                else "Light estimate ${time(solar.legalShootingStartUtc)}–${time(solar.legalShootingEndUtc)} • Verify with MN DNR",
                style = MaterialTheme.typography.bodySmall)
            if (telemetry.gnssState == "PERMISSION_REQUIRED") TextButton(onClick = {
                permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) { Text("Enable foreground GNSS") }
        }
    }
}
