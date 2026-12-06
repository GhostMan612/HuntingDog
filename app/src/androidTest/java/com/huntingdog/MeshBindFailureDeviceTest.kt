// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.mesh.AndroidMeshTransport
import com.huntingdog.core.mesh.MeshBearer
import java.net.ServerSocket
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Plan A (A-P1-3): when the Wi-Fi Direct listener cannot bind port 19006, the
 * failure must be surfaced in the transport message and Wi-Fi Direct must NOT
 * be reported as an active bearer — instead of silently advertising discovery
 * that can never receive. Needs a real device/emulator with Wi-Fi Direct;
 * skipped (not failed) where the feature or the radio permission is unavailable.
 */
@RunWith(AndroidJUnit4::class)
class MeshBindFailureDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun wifiBindFailureIsSurfacedAndBearerStaysInactive() = runBlocking {
        assumeTrue(
            "Wi-Fi Direct is unavailable on this device",
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) &&
                context.getSystemService(Context.WIFI_P2P_SERVICE) is WifiP2pManager
        )
        grantWifiPermission()
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
            else Manifest.permission.ACCESS_FINE_LOCATION
        assumeTrue(
            "Wi-Fi radio permission could not be granted on this device",
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        )
        // Occupy the listener port before discovery starts, so the transport's
        // bind fails exactly the way a stale socket or a second app would cause.
        // 19006 is AndroidMeshTransport.WIFI_PORT (private companion constant).
        val occupier = ServerSocket(19006)
        val transport = AndroidMeshTransport(context) { "plan-a-bind-test-peer" }
        try {
            transport.setForeground(true)
            transport.startDiscovery(setOf(MeshBearer.WIFI_DIRECT))
            // One retry after a short delay, then the failure message lands.
            val message = withTimeout(20_000) {
                transport.capabilityMessage
                    .filter { it.contains("could not start") }
                    .first()
            }
            assertFalse(
                "Wi-Fi Direct must not be reported active when its listener could not start: $message",
                transport.activeBearers.value.contains(MeshBearer.WIFI_DIRECT)
            )
        } finally {
            runCatching { transport.stopDiscovery() }
            runCatching { occupier.close() }
        }
    }

    private fun grantWifiPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
            else Manifest.permission.ACCESS_FINE_LOCATION
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Synchronous grant first. The previous fire-and-forget `pm grant`
        // shell command closed its output stream immediately, so the grant
        // could be killed before it ran and the permission check below still
        // saw DENIED (CI run #78: INSTRUMENTATION_STATUS_CODE -4 at line 48).
        // grantRuntimePermission is the purpose-built synchronous API for
        // this (what GrantPermissionRule uses); it throws where it cannot grant.
        runCatching {
            automation.grantRuntimePermission(context.packageName, permission)
        }.onFailure {
            // Fall back to the shell grant, draining its output to EOF so the
            // command is known to have finished before the permission check.
            runCatching {
                ParcelFileDescriptor.AutoCloseInputStream(
                    automation.executeShellCommand("pm grant ${context.packageName} $permission")
                ).use { it.readBytes() }
            }
        }
    }
}
