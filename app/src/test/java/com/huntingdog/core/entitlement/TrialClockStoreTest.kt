// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TrialClockStoreTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private val key = ByteArray(32) { (it * 7 + 3).toByte() }

    private fun signer(data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(key, "HmacSHA256"))
        }.doFinal(data)

    private fun verifier(data: ByteArray, signature: ByteArray): Boolean =
        MessageDigest.isEqual(signer(data), signature)

    private fun newStore(dir: File = tempFolder.root) = TrialClockStore(dir, ::signer, ::verifier)

    @Test fun saveAndLoadRoundTrips() {
        val store = newStore()
        assertTrue(store.load() is TrialClockStore.LoadResult.Missing)
        val record = TrialClockStore.TrialRecord(1_000L, 2_000L, 3, 4_000L)
        store.save(record)
        val loaded = store.load()
        assertTrue(loaded is TrialClockStore.LoadResult.Ok)
        assertEquals(record, (loaded as TrialClockStore.LoadResult.Ok).record)
    }

    @Test fun tamperedFileIsCorrupt() {
        val store = newStore()
        store.save(TrialClockStore.TrialRecord(1_000L, 2_000L, 3, 4_000L))
        val file = File(tempFolder.root, TrialClockStore.FILE_NAME)
        val tampered = file.readText().replace("startedUtcMs=1000", "startedUtcMs=0")
        file.writeText(tampered)
        assertTrue(store.load() is TrialClockStore.LoadResult.Corrupt)
    }

    private class FakeGateway(initial: GatewaySnapshot) : BillingGateway {
        private val mutable = MutableStateFlow(initial)
        override val snapshot: StateFlow<GatewaySnapshot> = mutable.asStateFlow()

        fun set(snapshot: GatewaySnapshot) {
            mutable.value = snapshot
        }

        override fun refresh() = Unit

        override fun purchase(host: Any) = Unit

        override fun restorePurchases() = Unit
    }

    private fun coordinator(
        store: TrialClockStore,
        gateway: BillingGateway,
        nowUtc: () -> Long,
        elapsed: () -> Long = { 10_000L },
        boot: () -> Int = { 5 }
    ) = EntitlementCoordinator(
        store = store,
        gateway = gateway,
        trialDurationMs = 7L * 24 * 60 * 60 * 1000,
        clockUtcMs = nowUtc,
        elapsedRealtimeMs = elapsed,
        bootCount = boot
    )

    @Test fun activationAndExpiryLifecycle() {
        var now = 1_700_000_000_000L
        val store = newStore()
        val coordinator = coordinator(store, FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)), { now })
        assertEquals(TrialKind.NEVER_STARTED, coordinator.refresh().trialKind)
        assertFalse(coordinator.entitlementSnapshot().tier == EntitlementTier.PRO_TRIAL)
        assertTrue(coordinator.activateTrial())
        val active = coordinator.refresh()
        assertEquals(TrialKind.ACTIVE, active.trialKind)
        assertFalse(active.entitled)
        assertEquals(EntitlementTier.PRO_TRIAL, coordinator.entitlementSnapshot().tier)
        now += 8L * 24 * 60 * 60 * 1000
        val expired = coordinator.refresh()
        assertEquals(TrialKind.EXPIRED, expired.trialKind)
        assertEquals(EntitlementTier.FREE, coordinator.entitlementSnapshot().tier)
    }

    @Test fun clockRollbackBeyondToleranceIsTampered() {
        var now = 1_700_000_000_000L
        val store = newStore()
        val coordinator = coordinator(store, FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)), { now })
        assertTrue(coordinator.activateTrial())
        now -= 2L * 60 * 60 * 1000
        assertEquals(TrialKind.TAMPERED_OR_EXPIRED, coordinator.refresh().trialKind)
    }

    @Test fun smallClockSkewWithinToleranceStaysActive() {
        var now = 1_700_000_000_000L
        val store = newStore()
        val coordinator = coordinator(store, FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)), { now })
        assertTrue(coordinator.activateTrial())
        now -= 2L * 60 * 1000
        assertEquals(TrialKind.ACTIVE, coordinator.refresh().trialKind)
    }

    @Test fun elapsedRegressionWithinSameBootIsTampered() {
        var elapsed = 50_000L
        val store = newStore()
        val coordinator = coordinator(
            store,
            FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)),
            { 1_700_000_000_000L },
            elapsed = { elapsed }
        )
        assertTrue(coordinator.activateTrial())
        elapsed = 10_000L
        assertEquals(TrialKind.TAMPERED_OR_EXPIRED, coordinator.refresh().trialKind)
    }

    @Test fun corruptStateIsTamperedNotExtended() {
        val store = newStore()
        store.save(TrialClockStore.TrialRecord(1_700_000_000_000L, 1_700_000_000_000L, 5, 10_000L))
        val file = File(tempFolder.root, TrialClockStore.FILE_NAME)
        file.writeText(file.readText().replace("lastSeenUtcMs=1700000000000", "lastSeenUtcMs=1700000000001"))
        val coordinator = coordinator(store, FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)), { 1_700_000_100_000L })
        assertEquals(TrialKind.TAMPERED_OR_EXPIRED, coordinator.refresh().trialKind)
    }

    @Test fun entitledPurchaseOverridesExpiredTrial() {
        var now = 1_700_000_000_000L
        val store = newStore()
        val gateway = FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE))
        val coordinator = coordinator(store, gateway, { now })
        assertTrue(coordinator.activateTrial())
        now += 30L * 24 * 60 * 60 * 1000
        assertEquals(TrialKind.EXPIRED, coordinator.refresh().trialKind)
        gateway.set(GatewaySnapshot(BillingStateKind.ENTITLED, priceText = "$4.99"))
        val refreshed = coordinator.refresh()
        assertTrue(refreshed.entitled)
        assertEquals(EntitlementTier.PRO_UNLOCKED, coordinator.entitlementSnapshot().tier)
        coordinator.close()
    }

    @Test fun concurrentActivateAndRefreshLeaveValidStateWithoutTempFiles() {
        val store = newStore()
        val coordinator = coordinator(
            store,
            FakeGateway(GatewaySnapshot(BillingStateKind.UNAVAILABLE)),
            { 1_700_000_000_000L }
        )
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val latch = java.util.concurrent.CountDownLatch(1)
        repeat(16) { index ->
            pool.submit {
                latch.await()
                if (index % 2 == 0) coordinator.activateTrial() else coordinator.refresh()
            }
        }
        latch.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS))
        val loaded = store.load()
        assertTrue(loaded is TrialClockStore.LoadResult.Ok)
        assertFalse(File(tempFolder.root, TrialClockStore.FILE_NAME + ".tmp").exists())
        coordinator.close()
    }

    @Test fun pendingPurchaseDoesNotEntitle() {
        val store = newStore()
        val gateway = FakeGateway(GatewaySnapshot(BillingStateKind.PENDING))
        val coordinator = coordinator(store, gateway, { 1_700_000_000_000L })
        val refreshed = coordinator.refresh()
        assertFalse(refreshed.entitled)
        assertEquals(EntitlementTier.FREE, coordinator.entitlementSnapshot().tier)
        coordinator.close()
    }
}
