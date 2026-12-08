// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.sensors.FieldSensorRepository
import com.huntingdog.core.sensors.KeySecurityProbe
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultKeyStore
import com.huntingdog.ui.FieldViewModel
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HardwareSensorDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun keySecurityReportsActualLevelWithoutAssumingStrongBox() {
        VaultDatabase.open(context).useVault { it.openHelper.writableDatabase }
        val info = VaultKeyStore(context, VaultDatabase.NAME).securityInfo()
        assertNotEquals("UNAVAILABLE", info.level)
        // T4-F9 (#69): SOURCE_COMMIT carries a "-dirty" suffix on uncommitted
        // trees, so the bare-SHA assertion no longer holds by design.
        assertTrue(BuildConfig.SOURCE_COMMIT.matches(Regex("[a-f0-9]{40}(-dirty)?")))
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val locations = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        instrumentation.sendStatus(0, Bundle().apply {
            putString("hardwareSourceCommit", BuildConfig.SOURCE_COMMIT)
            putString("hardwareVaultSecurityLevel", info.level)
            putString("hardwareVaultSecurityRaw", info.rawSecurityLevel?.toString() ?: "UNAVAILABLE")
            putString("hardwareStrongBoxAdvertised", info.strongBoxAdvertised.toString())
            putString("hardwareStrongBoxProbe", KeySecurityProbe.strongBoxProbe(context))
            putString("hardwarePressureSensorPresent", (sensors.getDefaultSensor(Sensor.TYPE_PRESSURE) != null).toString())
            putString("hardwareCompassPresent", (sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null ||
                sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null).toString())
            putString("hardwareGpsProviderPresent", locations.allProviders.contains(LocationManager.GPS_PROVIDER).toString())
        })
    }

    @Test fun activityStopReleasesSensorAndLocationListeners() = runBlocking {
        val reference = AtomicReference<FieldViewModel>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { reference.set(ViewModelProvider(it)[FieldViewModel::class.java]) }
            val sensors = reference.get().sensors
            withTimeout(15_000) { sensors.registrations.filter { it.activeSession }.first() }
            scenario.moveToState(Lifecycle.State.CREATED)
            val stopped = withTimeout(5_000) { sensors.registrations.filter { !it.activeSession }.first() }
            assertEquals(0, stopped.sensors)
            assertFalse(stopped.location)
            assertFalse(stopped.gnss)
            instrumentation.sendStatus(0, Bundle().apply { putString("hardwareLifecycleStopped", "true") })
        }
    }

    @Test fun unsubscribeAlsoReleasesAllListeners() = runBlocking {
        ActivityScenario.launch(MainActivity::class.java).use {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val repository = FieldSensorRepository(context, scope)
            try {
                val collector = scope.launch { repository.telemetry.collect() }
                repository.setForeground(true)
                withTimeout(15_000) { repository.registrations.filter { it.activeSession }.first() }
                collector.cancelAndJoin()
                val stopped = withTimeout(5_000) { repository.registrations.filter { !it.activeSession }.first() }
                assertEquals(0, stopped.sensors)
                assertFalse(stopped.location)
                assertFalse(stopped.gnss)
            } finally { scope.cancel() }
        }
    }

    @Test fun verificationUrisOnlyNavigateAndToggleNight() {
        for (tab in listOf("map", "atlas", "survival", "vault", "settings")) {
            assertEquals(tab.replaceFirstChar(Char::uppercase), VerificationRequest.parse(Uri.parse("huntingdog://verify/$tab"), 1)?.tab)
            assertEquals(true, VerificationRequest.parse(Uri.parse("huntingdog://verify/$tab?night=1"), 2)?.night)
            assertEquals(false, VerificationRequest.parse(Uri.parse("huntingdog://verify/$tab?night=0"), 3)?.night)
        }
        for (uri in listOf("huntingdog://verify/reset", "huntingdog://verify/map?delete=all",
            "huntingdog://verify/vault?night=1&night=0", "huntingdog://verify/map?night=true",
            "huntingdog://verify/%6dap", "https://verify/map", "huntingdog://verify/map#reset")) {
            assertNull(VerificationRequest.parse(Uri.parse(uri), 1))
        }
    }
}
