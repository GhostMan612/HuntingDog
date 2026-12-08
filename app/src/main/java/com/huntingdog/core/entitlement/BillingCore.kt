// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.entitlement

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class TrialKind {
    NEVER_STARTED,
    ACTIVE,
    EXPIRED,
    TAMPERED_OR_EXPIRED
}

enum class BillingStateKind {
    UNAVAILABLE,
    READY,
    PURCHASING,
    PENDING,
    ENTITLED,
    ERROR
}

data class GatewaySnapshot(
    val kind: BillingStateKind,
    val priceText: String? = null,
    val errorReason: String? = null
)

data class BillingUiSnapshot(
    val trialKind: TrialKind,
    val trialRemainingMs: Long? = null,
    val billingKind: BillingStateKind,
    val priceText: String? = null,
    val errorReason: String? = null,
    val entitled: Boolean = false
) {
    companion object {
        fun proPermanent(): BillingUiSnapshot = BillingUiSnapshot(
            trialKind = TrialKind.ACTIVE,
            trialRemainingMs = null,
            billingKind = BillingStateKind.ENTITLED,
            entitled = true
        )

        fun freeDefault(): BillingUiSnapshot = BillingUiSnapshot(
            trialKind = TrialKind.NEVER_STARTED,
            billingKind = BillingStateKind.UNAVAILABLE,
            entitled = false
        )
    }
}

interface BillingGateway {
    val snapshot: StateFlow<GatewaySnapshot>
    fun refresh()
    fun purchase(host: Any)
    fun restorePurchases()
}

class TrialClockStore(
    private val directory: File,
    private val sign: (ByteArray) -> ByteArray,
    private val verify: (payload: ByteArray, signature: ByteArray) -> Boolean,
    private val fileName: String = FILE_NAME
) {
    data class TrialRecord(
        val startedUtcMs: Long,
        val lastSeenUtcMs: Long,
        val lastBootCount: Int,
        val lastElapsedRealtimeMs: Long
    )

    sealed interface LoadResult {
        data object Missing : LoadResult
        data class Ok(val record: TrialRecord) : LoadResult
        data object Corrupt : LoadResult
    }

    private val stateFile: File get() = File(directory, fileName)

    @Synchronized
    fun load(): LoadResult {
        val file = stateFile
        if (!file.isFile) return LoadResult.Missing
        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            val lines = text.lines().filter { it.isNotBlank() }
            val signatureLine = lines.lastOrNull { it.startsWith("sig=") }
                ?: return LoadResult.Corrupt
            val signature = decodeHex(signatureLine.removePrefix("sig="))
                ?: return LoadResult.Corrupt
            val payload = lines
                .filter { !it.startsWith("sig=") }
                .joinToString("\n", postfix = "\n")
            if (!verify(payload.toByteArray(Charsets.UTF_8), signature)) {
                return LoadResult.Corrupt
            }
            val values = lines
                .filter { !it.startsWith("sig=") }
                .mapNotNull { line ->
                    val separator = line.indexOf('=')
                    if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
                }
                .toMap()
            LoadResult.Ok(
                TrialRecord(
                    startedUtcMs = values["startedUtcMs"]?.toLongOrNull() ?: return LoadResult.Corrupt,
                    lastSeenUtcMs = values["lastSeenUtcMs"]?.toLongOrNull() ?: return LoadResult.Corrupt,
                    lastBootCount = values["lastBootCount"]?.toIntOrNull() ?: return LoadResult.Corrupt,
                    lastElapsedRealtimeMs = values["lastElapsedRealtimeMs"]?.toLongOrNull()
                        ?: return LoadResult.Corrupt
                )
            )
        }.getOrDefault(LoadResult.Corrupt)
    }

    @Synchronized
    fun save(record: TrialRecord) {
        directory.mkdirs()
        val payload = buildString {
            append("v1\n")
            append("startedUtcMs=").append(record.startedUtcMs).append('\n')
            append("lastSeenUtcMs=").append(record.lastSeenUtcMs).append('\n')
            append("lastBootCount=").append(record.lastBootCount).append('\n')
            append("lastElapsedRealtimeMs=").append(record.lastElapsedRealtimeMs).append('\n')
        }
        val signature = encodeHex(sign(payload.toByteArray(Charsets.UTF_8)))
        val content = payload + "sig=" + signature + "\n"
        val temporary = File(directory, "$fileName.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(content.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(), stateFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { if (temporary.exists()) temporary.delete() }
        }
    }

    private fun encodeHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun decodeHex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        return runCatching {
            ByteArray(text.length / 2) { index ->
                text.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    companion object {
        const val FILE_NAME = "trial_state.txt"
    }
}

class EntitlementCoordinator(
    private val store: TrialClockStore,
    private val gateway: BillingGateway,
    private val trialDurationMs: Long,
    private val clockUtcMs: () -> Long,
    private val elapsedRealtimeMs: () -> Long,
    private val bootCount: () -> Int
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val uiMutable = MutableStateFlow(BillingUiSnapshot.freeDefault())
    val uiState: StateFlow<BillingUiSnapshot> = uiMutable.asStateFlow()
    private var gatewayJob: Job? = null
    private val lock = Any()

    fun start() {
        if (gatewayJob == null) {
            gatewayJob = scope.launch {
                gateway.snapshot.collect {
                    kotlinx.coroutines.withContext(Dispatchers.IO) { refresh() }
                }
            }
        }
        scope.launch(Dispatchers.IO) { refresh() }
    }

    fun close() {
        gatewayJob?.cancel()
        gatewayJob = null
    }

    fun activateTrial(): Boolean = synchronized(lock) { activateTrialLocked() }

    private fun activateTrialLocked(): Boolean {
        if (entitlementSnapshot().tier == EntitlementTier.PRO_UNLOCKED) return false
        val loaded = store.load()
        if (loaded !is TrialClockStore.LoadResult.Missing) return false
        val nowUtc = clockUtcMs()
        store.save(
            TrialClockStore.TrialRecord(
                startedUtcMs = nowUtc,
                lastSeenUtcMs = nowUtc,
                lastBootCount = bootCount(),
                lastElapsedRealtimeMs = elapsedRealtimeMs()
            )
        )
        refreshLocked()
        return true
    }

    fun refresh(): BillingUiSnapshot = synchronized(lock) { refreshLocked() }

    private fun refreshLocked(): BillingUiSnapshot {
        val gatewaySnapshot = gateway.snapshot.value
        val billingEntitled = gatewaySnapshot.kind == BillingStateKind.ENTITLED
        val snapshot = when (val loaded = store.load()) {
            is TrialClockStore.LoadResult.Missing -> BillingUiSnapshot(
                trialKind = TrialKind.NEVER_STARTED,
                billingKind = gatewaySnapshot.kind,
                priceText = gatewaySnapshot.priceText,
                errorReason = gatewaySnapshot.errorReason,
                entitled = billingEntitled
            )
            is TrialClockStore.LoadResult.Corrupt -> BillingUiSnapshot(
                trialKind = TrialKind.TAMPERED_OR_EXPIRED,
                billingKind = gatewaySnapshot.kind,
                priceText = gatewaySnapshot.priceText,
                errorReason = gatewaySnapshot.errorReason ?: "Trial data could not be verified.",
                entitled = billingEntitled
            )
            is TrialClockStore.LoadResult.Ok -> refreshFromRecord(loaded.record, gatewaySnapshot, billingEntitled)
        }
        uiMutable.value = snapshot
        return snapshot
    }

    fun entitlementSnapshot(): EntitlementSnapshot {
        val current = uiMutable.value
        return when {
            current.entitled && current.billingKind == BillingStateKind.ENTITLED ->
                EntitlementSnapshot(EntitlementTier.PRO_UNLOCKED)
            current.trialKind == TrialKind.ACTIVE -> EntitlementSnapshot(
                tier = EntitlementTier.PRO_TRIAL,
                trialExpiresAtEpochMs = (store.load() as? TrialClockStore.LoadResult.Ok)
                    ?.record?.startedUtcMs?.plus(trialDurationMs)
                    ?: (clockUtcMs() + (current.trialRemainingMs ?: 0L))
            )
            else -> EntitlementSnapshot(EntitlementTier.FREE)
        }
    }

    private fun refreshFromRecord(
        record: TrialClockStore.TrialRecord,
        gatewaySnapshot: GatewaySnapshot,
        billingEntitled: Boolean
    ): BillingUiSnapshot {
        val nowUtc = clockUtcMs()
        val nowElapsed = elapsedRealtimeMs()
        val nowBoot = bootCount()
        val rolledBack = nowUtc < record.lastSeenUtcMs - ROLLBACK_TOLERANCE_MS ||
            (nowBoot == record.lastBootCount && nowElapsed < record.lastElapsedRealtimeMs)
        if (rolledBack) {
            return BillingUiSnapshot(
                trialKind = TrialKind.TAMPERED_OR_EXPIRED,
                billingKind = gatewaySnapshot.kind,
                priceText = gatewaySnapshot.priceText,
                errorReason = gatewaySnapshot.errorReason ?: "Device clock rollback detected.",
                entitled = billingEntitled
            )
        }
        store.save(
            record.copy(
                lastSeenUtcMs = nowUtc,
                lastBootCount = nowBoot,
                lastElapsedRealtimeMs = nowElapsed
            )
        )
        val remaining = record.startedUtcMs + trialDurationMs - nowUtc
        return if (remaining <= 0L) {
            BillingUiSnapshot(
                trialKind = TrialKind.EXPIRED,
                trialRemainingMs = 0L,
                billingKind = gatewaySnapshot.kind,
                priceText = gatewaySnapshot.priceText,
                errorReason = gatewaySnapshot.errorReason,
                entitled = billingEntitled
            )
        } else {
            BillingUiSnapshot(
                trialKind = TrialKind.ACTIVE,
                trialRemainingMs = remaining,
                billingKind = gatewaySnapshot.kind,
                priceText = gatewaySnapshot.priceText,
                errorReason = gatewaySnapshot.errorReason,
                entitled = billingEntitled
            )
        }
    }

    companion object {
        const val ROLLBACK_TOLERANCE_MS = 5 * 60 * 1000L
        const val DEFAULT_TRIAL_DAYS = 7
    }
}
