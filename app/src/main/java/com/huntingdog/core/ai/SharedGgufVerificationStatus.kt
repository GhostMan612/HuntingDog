// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

/**
 * Per-model SHA-256 verification state shown on each picker row (Part B.1,
 * Part C.2). Never show a model as verified when it is not: VERIFIED means
 * the file hash matches the index and (where a catalog entry exists) the
 * catalog; every other state names what is wrong instead of showing a
 * bare name.
 *
 * - VERIFIED: file hash matches the index and, where a catalog entry
 *   exists, the catalog.
 * - UNVERIFIED: the hash is known but matches no index or catalog entry
 *   (spec §11 — loads only after the user confirmation naming file + hash).
 * - FAILED: the file hash matches neither the index nor the catalog
 *   (Part C verifier: "Failed verification — will not load").
 * - INDEX_CATALOG_MISMATCH: the file hash matches one of the index /
 *   catalog hashes, but the two disagree with each other (Part C verifier).
 * - UNRECOGNIZED: the GGUF header did not parse — listed, never suggested
 *   or loaded.
 * - UNHASHABLE: the file could not be read or hashed, so it cannot be
 *   verified at all.
 */
enum class SharedVerificationState {
    VERIFIED,
    UNVERIFIED,
    FAILED,
    INDEX_CATALOG_MISMATCH,
    UNRECOGNIZED,
    UNHASHABLE
}

object SharedGgufVerificationStatus {
    /**
     * Display status for a scanned model with no verifier result yet:
     * unrecognized files stay unrecognized, verified files stay verified,
     * a known hash with no index/catalog match is unverified, and a file
     * with no usable hash is unhashable. FAILED and INDEX_CATALOG_MISMATCH
     * only ever come from the Part C verifier, never from this mapping —
     * a scan alone must not claim a file failed verification.
     */
    fun statusFor(info: SharedModelInfo): SharedVerificationState = when {
        !info.recognized -> SharedVerificationState.UNRECOGNIZED
        info.verified -> SharedVerificationState.VERIFIED
        SharedGgufIndex.isValidSha256(info.sha256) -> SharedVerificationState.UNVERIFIED
        else -> SharedVerificationState.UNHASHABLE
    }

    /** Short form of a SHA-256 for row display (first 12 hex digits). */
    fun shortSha256(sha256: String): String = sha256.take(12)
}
