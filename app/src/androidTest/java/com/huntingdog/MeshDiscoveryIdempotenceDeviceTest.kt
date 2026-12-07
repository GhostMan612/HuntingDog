// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.huntingdog.core.mesh.DISCOVERY_ALREADY_ACTIVE_MESSAGE
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.ui.FieldViewModel
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Plan C (P1#5 / A-P2-7) device test: calling startDiscovery twice with the
 * same bearer set must not re-register anything and must not surface a
 * spurious failure message.
 *
 * The deterministic half of the guarantee lives in PlanCTransportTest
 * (pendingBearers: a second identical start has nothing left to start, so no
 * discoverPeers call is issued at all). This test exercises the real
 * transport: when the full requested set is active after the first start, the
 * second start must report "already active" and leave the bearer set
 * untouched. When the radios cannot all activate on the test device
 * (permission or radio off), the second start re-attempts only the missing
 * bearers; the test then asserts only that it does not throw and never
 * invents a bearer outside the requested set — a genuine framework failure
 * on the re-attempt is indistinguishable here from a spurious one, so the
 * no-failure assertion is deliberately confined to the fully-active branch.
 */
@RunWith(AndroidJUnit4::class)
class MeshDiscoveryIdempotenceDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun doubleStartDiscoveryIsIdempotent() {
        val reference = AtomicReference<FieldViewModel>()
        compose.activityRule.scenario.onActivity { activity ->
            reference.set(ViewModelProvider(activity)[FieldViewModel::class.java])
        }
        val transport = reference.get().meshTransport
        val requested = setOf(MeshBearer.BLE, MeshBearer.WIFI_DIRECT)
        val isEmulator = Build.FINGERPRINT.startsWith("generic") || Build.PRODUCT.startsWith("sdk")
        try {
            runBlocking {
                transport.setForeground(true)
                if (isEmulator) return@runBlocking
                transport.startDiscovery(requested)
                // Let the async advertise/discover callbacks settle.
                val fullyActive = withTimeoutOrNull(5_000) {
                    transport.activeBearers.first { it.containsAll(requested) }
                    true
                } ?: false
                transport.startDiscovery(requested)
                if (fullyActive) {
                    assertEquals(DISCOVERY_ALREADY_ACTIVE_MESSAGE, transport.capabilityMessage.value)
                    assertEquals(requested, transport.activeBearers.value)
                } else {
                    assertTrue(transport.activeBearers.value.all { it in requested })
                }
            }
        } finally {
            runBlocking { transport.stopDiscovery() }
        }
    }
}
