// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Why a shared model was refused at the load gate. */
enum class SharedLoadRefusal {
    /** The file's GGUF header did not parse: listed, never loaded (spec §5). */
    UNRECOGNIZED,
    /** The stream hash did not match the catalog/index expected hash. */
    HASH_MISMATCH,
    /** The file could not be hashed at all (unreadable, I/O failure). */
    HASH_UNAVAILABLE,
    /** Hash unknown to any catalog/index and the user did not confirm it (spec §11). */
    UNKNOWN_HASH_NOT_CONFIRMED
}

/** Outcome of the pure load gate in [SharedGgufLoaderLogic.decide]. */
sealed interface SharedLoadGate {
    /** The file may load. [needsIndexUpdate] means the hash was verified by this
     * load and the index must record `verified_at` (spec §8). */
    data class Allow(val sha256: String, val needsIndexUpdate: Boolean) : SharedLoadGate
    data class Refuse(val reason: SharedLoadRefusal, val message: String) : SharedLoadGate
}

/**
 * Pure, JVM-testable decision core of the fd-path loader (spec §2 D4–D5, §8, §11).
 *
 * No Android imports: the Android shell ([SharedGgufLoader]) only supplies the
 * file bytes (via lambdas) and the runtime. The gate never loads anything
 * itself — it only answers allow/refuse — so a refusal can never reach
 * `nativeLoad` through this code: the shell calls the runtime only on [Allow].
 */
object SharedGgufLoaderLogic {

    /**
     * The expected SHA-256 for [info], if any is known: the index entry for
     * this filename first (it is the record of what was verified for the file
     * on disk), else the catalog entry for this filename (case-insensitive —
     * the catalog pins lowercase names, publishers ship mixed case). Null
     * when neither knows the file: it loads only after an explicit user
     * confirmation naming the file and its hash (spec §11).
     */
    fun expectedSha256(
        info: SharedModelInfo,
        index: SharedModelsIndex,
        catalog: List<SharedCatalogEntry>
    ): String? {
        with(SharedGgufIndex) {
            index.verifiedEntries()
                .firstOrNull { it.file.equals(info.file, ignoreCase = true) }
                ?.sha256?.let { return it }
        }
        return catalog.firstOrNull { it.file.equals(info.file, ignoreCase = true) }
            ?.expectedSha256
    }

    /**
     * The load gate (spec §8/§11), in order:
     * - Unrecognized files refuse without hashing or loading.
     * - A file the index already marks verified (`verified = true` with a
     *   valid hash) loads without re-hashing — the index is the record of a
     *   verification that already happened (downloader/migration always
     *   verify before writing `verified_at`).
     * - Otherwise the file is stream-hashed ([hashFile] is called at most
     *   once, and never for a verified entry). On a match against the
     *   expected hash it loads and the index gains `verified_at`.
     * - On a mismatch it refuses with "model failed verification" naming the
     *   file — never a fallback load.
     * - With no expected hash anywhere, [confirmUnknownHash] is invoked with
     *   the file name and the computed hash; the file loads only when it
     *   returns true. The confirmation is a required parameter of the load
     *   call, never an automatic bypass.
     */
    fun decide(
        info: SharedModelInfo,
        expectedSha256: String?,
        hashFile: () -> String?,
        confirmUnknownHash: (file: String, sha256: String) -> Boolean
    ): SharedLoadGate {
        if (!info.recognized) {
            return SharedLoadGate.Refuse(
                SharedLoadRefusal.UNRECOGNIZED,
                "Model ${info.file} is not recognized as a GGUF model and cannot be loaded."
            )
        }
        val known = info.sha256.takeIf { SharedGgufIndex.isValidSha256(it) }?.lowercase()
        if (info.verified && known != null) {
            return SharedLoadGate.Allow(known, needsIndexUpdate = false)
        }
        val hash = hashFile()?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }
            ?: return SharedLoadGate.Refuse(
                SharedLoadRefusal.HASH_UNAVAILABLE,
                "Model ${info.file} could not be verified: its SHA-256 could not be computed."
            )
        val expected = expectedSha256?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }
        if (expected != null) {
            if (hash == expected) return SharedLoadGate.Allow(hash, needsIndexUpdate = true)
            return SharedLoadGate.Refuse(
                SharedLoadRefusal.HASH_MISMATCH,
                "model failed verification: ${info.file}"
            )
        }
        if (confirmUnknownHash(info.file, hash)) {
            return SharedLoadGate.Allow(hash, needsIndexUpdate = true)
        }
        return SharedLoadGate.Refuse(
            SharedLoadRefusal.UNKNOWN_HASH_NOT_CONFIRMED,
            "Model ${info.file} (SHA-256 $hash) is unknown to any catalog and was not confirmed; refusing to load."
        )
    }

    /**
     * Returns [index] with [info]'s entry carrying [sha256] and
     * `verified_at` = [verifiedAt]. A same-file entry keeps its other
     * metadata (name, source URL, added_by/at); a stale same-file entry
     * with a different hash is replaced, not duplicated. Pure: the shell
     * writes the result back to `models.json`. [addedBy] is honoured only
     * for a genuinely new entry (the migration, spec §9, records itself as
     * the adder with `added_at` = [verifiedAt]); existing entries keep
     * their original adder.
     */
    fun withVerifiedEntry(
        index: SharedModelsIndex,
        info: SharedModelInfo,
        sha256: String,
        verifiedAt: String,
        updatedBy: String,
        addedBy: String = ""
    ): SharedModelsIndex {
        val existing = index.models.firstOrNull { it.file.equals(info.file, ignoreCase = true) }
        val entry = existing?.copy(
            sha256 = sha256.lowercase(),
            verifiedAt = verifiedAt
        ) ?: SharedModelEntry(
            file = info.file,
            name = info.name,
            sha256 = sha256.lowercase(),
            paramsB = info.paramsB,
            quant = info.quant,
            bytes = info.bytes,
            addedBy = addedBy,
            addedAt = if (addedBy.isNotBlank()) verifiedAt else "",
            verifiedAt = verifiedAt
        )
        val rest = index.models.filterNot { it.file.equals(info.file, ignoreCase = true) }
        return SharedModelsIndex(
            version = index.version,
            updatedAt = verifiedAt,
            updatedBy = updatedBy,
            models = rest + entry,
            // Leases ride along untouched: a verification write-back must
            // never drop another app's lease (spec D13).
            leases = index.leases
        )
    }
}

/**
 * A held file descriptor for a shared model: the `/proc/self/fd/<n>` path
 * passed to `nativeLoad`, kept open for the model's lifetime and closed on
 * unload (spec D5). The Android implementation wraps a
 * [ParcelFileDescriptor]; unit tests supply a fake.
 */
interface SharedModelFd {
    val fdPath: String
    fun close()
}

/**
 * The fd-path loader (spec §2 D5, §8): resolves a scanned [SharedModelInfo]
 * to its SAF file, verifies the SHA-256 through [SharedGgufLoaderLogic],
 * opens it with `ContentResolver.openFileDescriptor(uri, "r")`, and passes
 * `/proc/self/fd/<n>` to the existing `nativeLoad` — no C++ change
 * (`hound_llama_jni.cpp` passes the path straight to
 * `llama_model_load_from_file`). The model is never copied to app cache.
 *
 * The Android-dependent seams are constructor lambdas so the orchestration —
 * refuse-before-load, fd held across the load, fd closed on unload — is
 * unit-testable on plain JVM with fakes. Production code uses [create],
 * which wires the real [SharedGgufStore] / `ContentResolver` seams.
 * [LlamaRuntimeBridge] is the only runtime dependency: a refusal returns
 * before it is ever called, so a mismatched model never reaches nativeLoad.
 */
class SharedGgufLoader internal constructor(
    private val resolveUri: (SharedModelInfo) -> String?,
    private val openFd: (String) -> SharedModelFd?,
    private val hashUri: (String) -> String?,
    private val readIndex: () -> SharedModelsIndex,
    private val markVerified: (SharedModelInfo, String) -> Unit,
    private val catalog: List<SharedCatalogEntry>,
    private val runtime: LlamaRuntimeBridge,
    /**
     * Deletion-guard lease refresh (spec D13): invoked once per successful
     * open, after the native load succeeds. Defaults to a no-op so existing
     * unit-test harnesses keep compiling; production wires the index
     * write-back in [create].
     */
    private val refreshLease: (SharedModelInfo) -> Unit = {}
) {
    /** A shared model loaded via the fd path. [fdPath] is `/proc/self/fd/<n>`. */
    data class LoadedSharedModel(val info: SharedModelInfo, val sha256: String, val fdPath: String)

    private var open: SharedModelFd? = null
    private var loadedModelInfo: SharedModelInfo? = null

    /** True while a shared model is loaded (fd held open). */
    val loaded: Boolean get() = open != null

    /** The info of the loaded shared model, or null when none is loaded. */
    val loadedInfo: SharedModelInfo? get() = loadedModelInfo

    /** The fd path of the loaded model, or null when none is loaded. */
    val loadedFdPath: String? get() = open?.fdPath

    /**
     * Verifies [info] through the load gate and, on allow, loads it via the
     * fd path. Throws [IllegalStateException] on any refusal — including
     * "model failed verification: <file>" on a hash mismatch — and on an
     * unreadable file or a failed native load; in every failure case the
     * runtime is left unloaded and no fd is left open. The caller supplies
     * [confirmUnknownHash]: it is invoked with the file name and computed
     * hash only for a file unknown to any catalog/index, and the file loads
     * only when it returns true — the UI turns this into a dialog naming
     * the file and its hash (spec §11). A verified or catalog-known file
     * never invokes it. The parameter is synchronous by design (so the gate
     * stays unit-testable without a UI): a UI that needs a dialog must
     * resolve the confirmation *before* calling — show the dialog from the
     * scan result, then pass a lambda returning the user's answer.
     */
    suspend fun loadSharedModel(
        info: SharedModelInfo,
        contextTokens: Int,
        confirmUnknownHash: (file: String, sha256: String) -> Boolean
    ): LoadedSharedModel {
        require(contextTokens > 0) { "Context tokens must be positive" }
        val uri = resolveUri(info)
            ?: throw IllegalStateException("Shared model ${info.file} was not found in the shared folder.")
        val expected = SharedGgufLoaderLogic.expectedSha256(info, readIndex(), catalog)
        val gate = withContext(Dispatchers.IO) {
            SharedGgufLoaderLogic.decide(
                info,
                expected,
                hashFile = { hashUri(uri) },
                confirmUnknownHash = confirmUnknownHash
            )
        }
        val allowed = when (gate) {
            is SharedLoadGate.Allow -> gate
            is SharedLoadGate.Refuse -> throw IllegalStateException(gate.message)
        }
        // The hash matched (or was confirmed): record it in the index before
        // loading. Best effort — the index is advisory (spec D7); a failed
        // write must not block a verified load.
        if (allowed.needsIndexUpdate) runCatching { markVerified(info, allowed.sha256) }
        unload()
        val fd = withContext(Dispatchers.IO) { openFd(uri) }
            ?: throw IllegalStateException("Could not open shared model ${info.file} for reading.")
        try {
            runtime.load(fd.fdPath, contextTokens)
        } catch (failure: Exception) {
            runCatching { fd.close() }
            throw failure
        }
        open = fd
        loadedModelInfo = info
        // The model is open: refresh this app's deletion-guard lease for
        // it (spec D13 — on open only, never on scan or download). Best
        // effort, like the verification write-back: a failed lease write
        // must not fail a successful load.
        runCatching { refreshLease(info) }
        return LoadedSharedModel(info, allowed.sha256, fd.fdPath)
    }

    /** Unloads the runtime model (if any) and closes the held fd. Idempotent. */
    suspend fun unload() {
        // No model held: a no-op. Without this guard every load issued a
        // spurious runtime unload first (loadSharedModel calls unload()
        // before loading), and a second unload() issued another — so the
        // runtime saw two unloads for one load/unload pair. The native
        // runtime's own unload is already a guarded no-op when unloaded,
        // and a failed native load can never leave a handle behind
        // (NativeLlamaRuntime.load assigns handle only after success), so
        // skipping the call here cannot leak a model.
        if (open == null) return
        try {
            runtime.unload()
        } finally {
            runCatching { open?.close() }
            open = null
            loadedModelInfo = null
        }
    }

    companion object {
        /**
         * Production wiring: resolves files through [store], hashes and opens
         them through the [Context]'s `ContentResolver`, and records
         verifications back into the shared folder's `models.json`.
         */
        fun create(context: Context, store: SharedGgufStore, runtime: LlamaRuntimeBridge): SharedGgufLoader {
            val appContext = context.applicationContext
            return SharedGgufLoader(
                resolveUri = { info ->
                    store.enumerate().firstOrNull { it.name == info.file }?.uri?.toString()
                },
                openFd = { uriString ->
                    val pfd = appContext.contentResolver.openFileDescriptor(Uri.parse(uriString), "r")
                    if (pfd == null) {
                        null
                    } else {
                        object : SharedModelFd {
                            override val fdPath: String = "/proc/self/fd/${pfd.fd}"
                            override fun close() {
                                runCatching { pfd.close() }
                            }
                        }
                    }
                },
                hashUri = { uriString -> sha256OfUri(appContext, Uri.parse(uriString)) },
                readIndex = { store.readIndex() },
                markVerified = { info, sha256 ->
                    markVerifiedInIndex(appContext, store, info, sha256)
                },
                refreshLease = { info ->
                    refreshLeaseInIndex(appContext, store, info)
                },
                catalog = SharedModelCatalog.entries,
                runtime = runtime
            )
        }

        internal fun sha256OfUri(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.openInputStream(uri)?.use { sha256OfStream(it) }
        }.getOrNull()

        /**
         * Stream SHA-256 over [input] (lowercase hex). Shared with the
         * migration, which hashes plain legacy files the same way instead of
         * a third copy of the digest loop. Throws on I/O failure; callers
         * that must not fail wrap it in `runCatching`.
         */
        internal fun sha256OfStream(input: java.io.InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        /**
         * Records a verified hash in `models.json` (spec §8/D7) via
         * [SharedGgufStore.writeIndex]: temp file + rename, best effort. A
         * failure is swallowed — the index is advisory and must never block
         * a verified load.
         */
        private fun markVerifiedInIndex(
            context: Context,
            store: SharedGgufStore,
            info: SharedModelInfo,
            sha256: String
        ) {
            val now = Instant.now().toString()
            val updated = SharedGgufLoaderLogic.withVerifiedEntry(
                store.readIndex(), info, sha256, now, context.packageName
            )
            runCatching { store.writeIndex(updated) }
        }

        /**
         * Refreshes this app's deletion-guard lease for [info] (spec D13):
         * one lease per (package, file), `last_open` = now. Runs on model
         * open only — never on scan or download. Best effort, like the
         * verification write-back: a failed lease write must not fail a
         * successful load.
         */
        private fun refreshLeaseInIndex(
            context: Context,
            store: SharedGgufStore,
            info: SharedModelInfo
        ) {
            val updated = SharedGgufIndex.withLease(
                store.readIndex(), context.packageName, info.file, Instant.now()
            )
            runCatching { store.writeIndex(updated) }
        }
    }
}
