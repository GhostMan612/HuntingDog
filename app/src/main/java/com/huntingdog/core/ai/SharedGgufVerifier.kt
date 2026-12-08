// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.time.Instant

/**
 * One file's "Verify installed models" outcome (Part C.2): the file's
 * stream hash compared three ways — file vs index entry (by filename),
 * file vs catalog entry (by filename, where one exists), and index hash
 * vs catalog hash (where both exist). The state is the single verdict
 * the picker row shows; the three hashes are kept so the row can name
 * both sides of a disagreement.
 */
data class SharedVerificationResult(
    val file: String,
    val state: SharedVerificationState,
    /** Stream hash just computed for the file on disk; null when unhashable. */
    val fileSha256: String?,
    /** Index entry hash for this filename, if any. */
    val indexSha256: String?,
    /** Catalog entry hash for this filename, if any. */
    val catalogSha256: String?
)

/** Outcome of a full "Verify installed models" run (Part C.3). */
data class SharedVerificationReport(
    val results: List<SharedVerificationResult>,
    /** True when the grant was lost mid-run: results so far are kept, the
     * remaining files were never touched, and success is never reported. */
    val stoppedEarly: Boolean,
    val grantLost: Boolean
)

/**
 * Pure, JVM-testable core of the "Verify installed models" action
 * (Part C). It never touches Android: the shell ([FieldViewModel] via
 * [SharedGgufStore]) supplies the per-file stream hash and the grant
 * check, and writes the index back. Hashing a 1–2 GB file is acceptable
 * here (spec §5) — the action runs only on demand, never at launch.
 *
 * This closes the gap in PR #30 (WO §4.2): the scanner trusts the index
 * hash on a filename match and never consults the catalog, so an
 * index/catalog disagreement was silently trusted everywhere. The
 * verifier hashes every file once and surfaces the disagreement instead.
 */
object SharedGgufVerifierLogic {

    /**
     * Verifies one scanned model against the index and catalog. [fileSha256]
     * is the stream hash just computed for the file on disk (null when the
     * file could not be read/hashed). Rules, in order:
     * - Unrecognized files are never verified: the hash is recorded but
     *   the state stays UNRECOGNIZED (the load gate refuses them anyway).
     * - Unhashable files (null/invalid hash) are UNHASHABLE.
     * - No index or catalog entry for the file: UNVERIFIED (§11 — the
     *   hash is recorded so the next scan shows it).
     * - Index and catalog disagree AND the file hash matches exactly one
     *   of them: INDEX_CATALOG_MISMATCH (never auto-resolved — see
     *   [reverifyAgainstCatalog]).
     * - The file hash matches every hash that exists for it: VERIFIED.
     * - Anything else (the file hash matches neither the index nor the
     *   catalog): FAILED.
     */
    fun verifyOne(
        info: SharedModelInfo,
        fileSha256: String?,
        index: SharedModelsIndex,
        catalog: List<SharedCatalogEntry>
    ): SharedVerificationResult {
        val indexSha = with(SharedGgufIndex) { index.verifiedEntries() }
            .firstOrNull { it.file.equals(info.file, ignoreCase = true) }
            ?.sha256?.lowercase()
        val catalogSha = catalog
            .firstOrNull { it.file.equals(info.file, ignoreCase = true) }
            ?.expectedSha256?.lowercase()
            ?.takeIf { SharedGgufIndex.isValidSha256(it) }
        val fileHash = fileSha256?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }
        val state = when {
            !info.recognized -> SharedVerificationState.UNRECOGNIZED
            fileHash == null -> SharedVerificationState.UNHASHABLE
            indexSha == null && catalogSha == null -> SharedVerificationState.UNVERIFIED
            indexSha != null && catalogSha != null && indexSha != catalogSha &&
                (fileHash == indexSha) != (fileHash == catalogSha) ->
                SharedVerificationState.INDEX_CATALOG_MISMATCH
            (indexSha == null || fileHash == indexSha) &&
                (catalogSha == null || fileHash == catalogSha) ->
                SharedVerificationState.VERIFIED
            else -> SharedVerificationState.FAILED
        }
        return SharedVerificationResult(info.file, state, fileHash, indexSha, catalogSha)
    }

    /**
     * Verifies every scanned model, in order, checking [isGrantLost]
     * before each file. A lost grant stops the run cleanly: results so
     * far are returned with [SharedVerificationReport.stoppedEarly] true
     * and the remaining files are never hashed or reported as verified.
     * An empty folder verifies nothing and stops nothing.
     */
    fun verifyAll(
        infos: List<SharedModelInfo>,
        index: SharedModelsIndex,
        catalog: List<SharedCatalogEntry>,
        hashFile: (SharedModelInfo) -> String?,
        isGrantLost: () -> Boolean
    ): SharedVerificationReport {
        val results = mutableListOf<SharedVerificationResult>()
        for (info in infos) {
            if (isGrantLost()) {
                return SharedVerificationReport(results, stoppedEarly = true, grantLost = true)
            }
            results += verifyOne(info, hashFile(info), index, catalog)
        }
        return SharedVerificationReport(results, stoppedEarly = false, grantLost = false)
    }

    /**
     * Resolves an INDEX_CATALOG_MISMATCH by hashing the file once more
     * against the catalog hash ([freshHash] is the re-hash). A match means
     * the catalog hash is the true one: the caller updates the index entry
     * to the catalog hash with `verified_at` = now (via
     * [SharedGgufLoaderLogic.withVerifiedEntry]) and the result becomes
     * VERIFIED. A non-match means the file itself is bad: FAILED. A null
     * [freshHash] (or a result with no catalog hash) cannot resolve the
     * disagreement — the result is returned unchanged, never silently
     * resolved in either direction.
     */
    fun reverifyAgainstCatalog(
        result: SharedVerificationResult,
        freshHash: String?
    ): SharedVerificationResult {
        val catalogSha = result.catalogSha256 ?: return result
        if (result.state != SharedVerificationState.INDEX_CATALOG_MISMATCH) return result
        val hash = freshHash?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }
            ?: return result.copy(state = SharedVerificationState.UNHASHABLE, fileSha256 = null)
        return if (hash == catalogSha) {
            result.copy(state = SharedVerificationState.VERIFIED, fileSha256 = hash)
        } else {
            result.copy(state = SharedVerificationState.FAILED, fileSha256 = hash)
        }
    }

    /**
     * Records a verifier-computed hash for a file with no index entry
     * (UNVERIFIED state): appends an entry carrying the hash with a blank
     * `verified_at`, so the next scan shows the hash without claiming the
     * file is verified. An existing same-file entry is left untouched —
     * the verifier never overwrites index evidence. Pure: the shell writes
     * the result back to `models.json`.
     */
    fun withRecordedHash(
        index: SharedModelsIndex,
        info: SharedModelInfo,
        sha256: String,
        recordedAt: String,
        updatedBy: String
    ): SharedModelsIndex {
        if (index.models.any { it.file.equals(info.file, ignoreCase = true) }) return index
        val entry = SharedModelEntry(
            file = info.file,
            name = info.name,
            sha256 = sha256.lowercase(),
            paramsB = info.paramsB,
            quant = info.quant,
            bytes = info.bytes,
            addedBy = "",
            addedAt = recordedAt,
            verifiedAt = ""
        )
        return SharedModelsIndex(
            version = index.version,
            updatedAt = recordedAt,
            updatedBy = updatedBy,
            models = index.models + entry
        )
    }

    /** Current UTC timestamp for `verified_at` / `added_at` write-backs. */
    fun nowIso(): String = Instant.now().toString()
}
