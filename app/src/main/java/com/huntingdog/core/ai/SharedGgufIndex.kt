// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * `models.json` (spec §4) read/write and merge-on-read (spec D7).
 *
 * The index is advisory only (spec D4/D7): the scanner rebuilds the truth from
 * file headers and hashes, so a corrupt or stale index must never block a scan.
 * [parse] therefore returns an empty version-1 index for malformed JSON instead
 * of throwing.
 *
 * The [Json] config is `ignoreUnknownKeys = true` so a newer writer's fields
 * never break an older reader (spec §4: "Unknown fields are ignored"). Note:
 * the repo's other `Json` uses are plain defaults; this one differs on purpose.
 */
object SharedGgufIndex {
    val json: Json = Json { ignoreUnknownKeys = true }

    private val SHA256_REGEX = Regex("[0-9a-fA-F]{64}")

    /** Malformed JSON yields an empty version-1 index; the scanner rebuilds from headers. */
    fun parse(text: String): SharedModelsIndex =
        runCatching { json.decodeFromString<SharedModelsIndex>(text) }.getOrElse { SharedModelsIndex() }

    fun encode(index: SharedModelsIndex): String = json.encodeToString(index)

    /** A SHA-256 is valid only as 64 hex digits (either case; matching is case-insensitive). */
    fun isValidSha256(sha256: String): Boolean = SHA256_REGEX.matches(sha256)

    /** A bare filename: non-blank, no `/` or `\`, and not `.` or `..`. Never a path. */
    fun isBareFilename(file: String): Boolean =
        file.isNotBlank() && file != "." && file != ".." && '/' !in file && '\\' !in file

    /**
     * Merge-on-read (spec D7): entries are keyed by sha256 (case-insensitive).
     * The incoming entry wins on a hash collision; entries without a valid
     * 64-hex sha256 are ignored on either side — a hash-less entry cannot be
     * keyed, and §4 says the loader ignores it anyway. Base order is kept,
     * replacements happen in place, genuinely new entries are appended in
     * incoming order. Base duplicates collapse to the first occurrence.
     * Metadata comes from the incoming index when it supplies it, else the base.
     */
    fun mergeOnRead(base: SharedModelsIndex, incoming: SharedModelsIndex): SharedModelsIndex {
        val merged = mutableListOf<SharedModelEntry>()
        val positionByHash = mutableMapOf<String, Int>()
        for (entry in base.models) {
            if (!isValidSha256(entry.sha256)) continue
            val key = entry.sha256.lowercase()
            if (key !in positionByHash) {
                positionByHash[key] = merged.size
                merged.add(entry)
            }
        }
        for (entry in incoming.models) {
            if (!isValidSha256(entry.sha256)) continue
            val key = entry.sha256.lowercase()
            val position = positionByHash[key]
            if (position != null) {
                merged[position] = entry
            } else {
                positionByHash[key] = merged.size
                merged.add(entry)
            }
        }
        return SharedModelsIndex(
            version = base.version,
            updatedAt = incoming.updatedAt.ifBlank { base.updatedAt },
            updatedBy = incoming.updatedBy.ifBlank { base.updatedBy },
            models = merged
        )
    }

    /**
     * Entries the loader may trust: a valid sha256 AND a bare filename.
     * Hash-less entries and path-traversal filenames (`../x.gguf`,
     * `sub/x.gguf`, `..`) are dropped — they can never be verified or safely
     * resolved inside the shared folder.
     */
    fun SharedModelsIndex.verifiedEntries(): List<SharedModelEntry> =
        models.filter { isValidSha256(it.sha256) && isBareFilename(it.file) }
}
