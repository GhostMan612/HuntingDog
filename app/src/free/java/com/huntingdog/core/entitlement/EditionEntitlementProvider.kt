// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.huntingdog.BuildConfig
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditionEntitlementProvider(
    context: Context?,
    private val gateway: BillingGateway
) : EntitlementRepository {
    constructor() : this(null, UnavailableBillingGateway())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _snapshot = MutableStateFlow(EntitlementSnapshot(EntitlementTier.FREE))
    override val snapshot: StateFlow<EntitlementSnapshot> = _snapshot.asStateFlow()

    private val coordinator: EntitlementCoordinator

    override val billingUi: StateFlow<BillingUiSnapshot>
        get() = coordinator.uiState

    init {
        val appContext = context?.applicationContext
        val directory = appContext?.let { File(it.noBackupFilesDir, "billing") }
            ?: java.nio.file.Files.createTempDirectory("huntingdog-trial-test").toFile()
        val signer: (ByteArray) -> ByteArray
        val verifier: (ByteArray, ByteArray) -> Boolean
        if (appContext != null) {
            val hmac = KeystoreHmac(appContext)
            signer = hmac::sign
            verifier = hmac::verify
        } else {
            val ephemeralKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
            signer = { data ->
                Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(ephemeralKey, "HmacSHA256"))
                }.doFinal(data)
            }
            verifier = { data, signature ->
                val expected = Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(ephemeralKey, "HmacSHA256"))
                }.doFinal(data)
                MessageDigest.isEqual(expected, signature)
            }
        }
        coordinator = EntitlementCoordinator(
            store = TrialClockStore(directory, signer, verifier),
            gateway = gateway,
            trialDurationMs = TimeUnit.DAYS.toMillis(
                BuildConfig.PRO_TRIAL_DAYS.toLong().coerceAtLeast(1L)
            ),
            clockUtcMs = { System.currentTimeMillis() },
            elapsedRealtimeMs = {
                runCatching { SystemClock.elapsedRealtime() }
                    .getOrDefault(System.nanoTime() / 1_000_000L)
            },
            bootCount = {
                appContext?.let { app ->
                    Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
                } ?: 0
            }
        )
        coordinator.start()
        scope.launch {
            coordinator.uiState.collect {
                _snapshot.value = coordinator.entitlementSnapshot()
            }
        }
        gateway.refresh()
    }

    override suspend fun startProTrialIfEligible(): Boolean {
        val started = withContext(Dispatchers.IO) { coordinator.activateTrial() }
        _snapshot.value = coordinator.entitlementSnapshot()
        return started
    }

    override suspend fun refreshEntitlements() {
        withContext(Dispatchers.IO) { coordinator.refresh() }
        _snapshot.value = coordinator.entitlementSnapshot()
    }

    override fun startTrial() {
        scope.launch {
            withContext(Dispatchers.IO) { coordinator.activateTrial() }
            _snapshot.value = coordinator.entitlementSnapshot()
        }
    }

    override fun purchase(host: Any) {
        gateway.purchase(host)
    }

    override fun restorePurchases() {
        gateway.restorePurchases()
    }
}

fun createEntitlementRepository(context: Context): EntitlementRepository =
    EditionEntitlementProvider(context, PlayBillingGateway(context))

private class UnavailableBillingGateway : BillingGateway {
    private val mutable = MutableStateFlow(
        GatewaySnapshot(
            BillingStateKind.UNAVAILABLE,
            errorReason = "Play Billing unavailable on this device/offline."
        )
    )
    override val snapshot: StateFlow<GatewaySnapshot> = mutable.asStateFlow()

    override fun refresh() = Unit

    override fun purchase(host: Any) = Unit

    override fun restorePurchases() = Unit
}

private class KeystoreHmac(context: Context) {
    private val appContext = context.applicationContext

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).build()
        )
        return generator.generateKey()
    }

    fun sign(data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(key()) }.doFinal(data)

    fun verify(data: ByteArray, signature: ByteArray): Boolean =
        MessageDigest.isEqual(sign(data), signature)

    private companion object {
        const val ALIAS = "huntingdog_trial_hmac"
    }
}
