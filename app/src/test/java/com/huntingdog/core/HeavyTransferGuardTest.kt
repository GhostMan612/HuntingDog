// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core

import com.huntingdog.core.ai.GgufModelSpec
import com.huntingdog.core.ai.GgufModelStore
import com.huntingdog.core.ai.HardwareTierAdvisor
import com.huntingdog.core.ai.HoundHardware
import com.huntingdog.core.ai.HoundModelTier
import com.huntingdog.core.entitlement.*
import com.huntingdog.core.map.MapPackDetails
import com.huntingdog.core.map.OfflineMapPackManager
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class HeavyTransferGuardTest {
    private val directory = Files.createTempDirectory("heavy-transfer-test").toFile()
    private val entitlement = EntitlementSnapshot(EntitlementTier.LIFETIME_PRO)
    @After fun clean() { directory.deleteRecursively() }

    @Test fun guardRejectsSecondTransferWhileFirstRuns() {
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            HeavyTransferGuard.runExclusive("holder") {
                acquired.countDown()
                release.await()
            }
        }
        holder.start()
        assertTrue(acquired.await(5, TimeUnit.SECONDS))
        try {
            assertThrows(IllegalStateException::class.java) {
                HeavyTransferGuard.runExclusive("second") { }
            }
        } finally {
            release.countDown()
            holder.join(5_000)
        }
    }

    @Test fun guardReleasesAfterSuccessAndAfterFailure() {
        assertEquals("done", HeavyTransferGuard.runExclusive("first") { "done" })
        assertEquals("again", HeavyTransferGuard.runExclusive("second") { "again" })
        assertThrows(IllegalArgumentException::class.java) {
            HeavyTransferGuard.runExclusive("failing") { throw IllegalArgumentException("boom") }
        }
        assertEquals("after-failure", HeavyTransferGuard.runExclusive("third") { "after-failure" })
    }

    @Test fun mapPackRegisterIsRejectedWhileGuardIsHeld() {
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            HeavyTransferGuard.runExclusive("holder") {
                acquired.countDown()
                release.await()
            }
        }
        holder.start()
        assertTrue(acquired.await(5, TimeUnit.SECONDS))
        try {
            val manager = OfflineMapPackManager(directory, { entitlement }) { _, _ -> MapPackDetails() }
            val failure = runCatching { manager.register("first.pmtiles", pm().inputStream()) }
            assertTrue(failure.isFailure)
            assertTrue(failure.exceptionOrNull() is IllegalStateException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            release.countDown()
            holder.join(5_000)
        }
    }

    @Test fun modelImportIsRejectedWhileGuardIsHeld() {
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            HeavyTransferGuard.runExclusive("holder") {
                acquired.countDown()
                release.await()
            }
        }
        holder.start()
        assertTrue(acquired.await(5, TimeUnit.SECONDS))
        try {
            val bytes = ByteArray(64).apply { "GGUF".toByteArray().copyInto(this); this[4] = 3 }
            val spec = GgufModelSpec(HoundModelTier.LITE_1B_Q4, bytes.size.toLong(),
                GgufModelStore.hex(MessageDigest.getInstance("SHA-256").digest(bytes)))
            val store = GgufModelStore(directory,
                { HoundHardware(3 * HardwareTierAdvisor.GIB, 128, listOf("arm64-v8a")) },
                { })
            val failure = runCatching { store.importLocal(spec, bytes.inputStream()) }
            assertTrue(failure.isFailure)
            assertTrue(failure.exceptionOrNull() is IllegalStateException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            release.countDown()
            holder.join(5_000)
        }
    }

    private fun pm() = ByteArray(127).apply {
        "PMTiles".toByteArray().copyInto(this); this[7] = 3
        this[97] = 1; this[98] = 1; this[99] = 2
    }
}
