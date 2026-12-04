// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.FieldViewModel
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhysicalTelemetryProbeTest {
    @Test fun freshPhysicalGnssCompassPressureAndStopProof() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val token = InstrumentationRegistry.getArguments().getString("probeToken").orEmpty()
        require(token.matches(Regex("[a-f0-9]{32}"))) { "Explicit physical-probe token required" }
        val manager = instrumentation.targetContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val compassPresent = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null ||
            manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null
        val pressurePresent = manager.getDefaultSensor(Sensor.TYPE_PRESSURE) != null
        val reference = AtomicReference<FieldViewModel>()
        var latest = FieldTelemetry()
        var receivedSensors = false
        var receivedFix = false
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { reference.set(ViewModelProvider(it)[FieldViewModel::class.java]) }
            val model = reference.get()
            try {
                latest = withTimeout(20_000) { model.telemetry.filter {
                    (!compassPresent || it.magneticHeadingDeg != null) && (!pressurePresent || it.pressureHpa != null)
                }.first() }
                receivedSensors = true
                latest = withTimeout(90_000) { model.telemetry.filter {
                    it.gnssState == "FIX" && (it.fixAgeMs ?: Long.MAX_VALUE) <= 30_000 &&
                        (it.accuracyMeters ?: Float.MAX_VALUE) in 0.01f..100f && it.satellitesUsed >= 4 && it.solunar != null
                }.first() }
                receivedFix = true
            } catch (_: TimeoutCancellationException) {
                latest = model.telemetry.value
            } finally {
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                val stopped = withTimeout(5_000) { model.sensors.registrations.filter { !it.activeSession }.first() }
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("physicalProbeToken", token)
                    putString("physicalSourceCommit", BuildConfig.SOURCE_COMMIT)
                    putString("physicalSensorsObserved", receivedSensors.toString())
                    putString("physicalGnssVerified", receivedFix.toString())
                    putString("physicalGnssState", latest.gnssState)
                    putString("physicalGnssAccuracyMeters", latest.accuracyMeters?.toString() ?: "UNAVAILABLE")
                    putString("physicalGnssSatellitesUsed", latest.satellitesUsed.toString())
                    putString("physicalGnssFixAgeMs", latest.fixAgeMs?.toString() ?: "UNAVAILABLE")
                    putString("physicalCompassObserved", (latest.magneticHeadingDeg != null).toString())
                    putString("physicalCompassAccuracy", latest.headingAccuracy)
                    putString("physicalTrueHeadingObserved", (latest.trueHeadingDeg != null).toString())
                    putString("physicalDeclinationObserved", (latest.declinationDeg != null).toString())
                    putString("physicalPressurePresent", pressurePresent.toString())
                    putString("physicalPressureObserved", (latest.pressureHpa != null).toString())
                    putString("physicalPressureHpa", latest.pressureHpa?.toString() ?: "UNAVAILABLE")
                    putString("physicalPressureTrend", latest.pressure.trend.name)
                    putString("physicalAfterStopSensorCount", stopped.sensors.toString())
                    putString("physicalAfterStopGpsActive", stopped.location.toString())
                    putString("physicalAfterStopGnssActive", stopped.gnss.toString())
                })
            }
            assertTrue("No live samples from available sensors", receivedSensors)
            assertTrue("No fresh non-mocked GPS fix with >=4 satellites and <=100m accuracy; move the Moto into open sky", receivedFix)
        }
    }
}
