// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

/**
 * What a shared-folder download of a catalog entry should do (Part D.1,
 * spec §7): dedupe is the whole point, so the decision is made from the
 * scan before any network opens.
 */
sealed interface SharedDownloadDecision {
    /** A file with this exact SHA-256 is already in the shared folder:
     * adopt it, do not download. */
    data class AlreadyPresent(val file: String, val sha256: String) : SharedDownloadDecision

    /** A file with the catalog filename exists but a different hash: never
     * silently overwrite — surface it and let the user delete or keep it. */
    data class FilenameCollision(
        val file: String,
        val existingSha256: String,
        val expectedSha256: String
    ) : SharedDownloadDecision

    /** Pinned URL + hash: download it (spec §7). */
    data class NeedsDownload(val entry: SharedCatalogEntry) : SharedDownloadDecision

    /** No pinned URL and/or hash (today: Qwen3.5-0.8B, spec D-2): the
     * download takes a user-supplied URL and hash through the shared-folder
     * download dialog — the caller supplies them on the entry and [decide]
     * runs against the supplied entry. No hash is ever invented. */
    data class Unpinned(val entry: SharedCatalogEntry) : SharedDownloadDecision
}

/**
 * Pure, JVM-testable decision core of the shared-folder downloader
 * (Part D, spec §7 + D6/D7), mirroring the
 * [SharedGgufLoader]/[SharedGgufLoaderLogic] shell/logic split. The
 * transport ([SharedGgufDownloader]) only runs for [NeedsDownload].
 */
object SharedGgufDownloaderLogic {

    /**
     * Decides a catalog download against the scanned present models, in
     * order: dedupe by SHA-256 (any filename — a model downloaded by
     * another Sovereign app under its publisher name counts), then
     * filename collision with a different hash, then the pinned/unpinned
     * check. A present file whose hash is unknown (unhashable) counts as
     * a collision, not as a green light to overwrite it.
     */
    fun decide(
        entry: SharedCatalogEntry,
        present: List<SharedModelInfo>
    ): SharedDownloadDecision {
        val expected = entry.expectedSha256?.lowercase()
            ?.takeIf { SharedGgufIndex.isValidSha256(it) }
        if (expected != null) {
            present.firstOrNull { it.sha256.equals(expected, ignoreCase = true) }?.let {
                return SharedDownloadDecision.AlreadyPresent(it.file, expected)
            }
            present.firstOrNull { it.file.equals(entry.file, ignoreCase = true) }?.let {
                return SharedDownloadDecision.FilenameCollision(it.file, it.sha256.lowercase(), expected)
            }
        }
        if (entry.sourceUrl.isBlank() || expected == null) {
            return SharedDownloadDecision.Unpinned(entry)
        }
        return SharedDownloadDecision.NeedsDownload(entry)
    }

    /** Index entry for a verified download (spec D7): `added_by` is this
     * app's package, `verified_at` is now — the file was hash-verified
     * before the copy-in, so the entry is verified from birth. */
    fun indexEntryForDownload(
        entry: SharedCatalogEntry,
        verifiedAt: String,
        addedBy: String
    ): SharedModelEntry = SharedModelEntry(
        file = entry.file,
        name = entry.name,
        sourceUrl = entry.sourceUrl,
        sha256 = requireNotNull(entry.expectedSha256).lowercase(),
        paramsB = entry.paramsB,
        quant = entry.quant,
        bytes = entry.approxBytes,
        addedBy = addedBy,
        addedAt = verifiedAt,
        verifiedAt = verifiedAt
    )

    /**
     * Returns [index] with the downloaded entry recorded (spec D7): a
     * stale same-file entry is replaced, not duplicated; other entries
     * are kept. Pure: the shell writes the result back to `models.json`.
     */
    fun withDownloadedEntry(
        index: SharedModelsIndex,
        entry: SharedModelEntry,
        updatedAt: String,
        updatedBy: String
    ): SharedModelsIndex {
        val rest = index.models.filterNot { it.file.equals(entry.file, ignoreCase = true) }
        return SharedModelsIndex(
            version = index.version,
            updatedAt = updatedAt,
            updatedBy = updatedBy,
            models = rest + entry
        )
    }
}
