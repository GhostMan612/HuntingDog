// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.time.Duration
import java.time.Instant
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

    /**
     * SPEC D13 spec value: a lease is stale after the model has not been
     * opened in 30 days. Do NOT change this number in a PR — it is Glenn's
     * value (30 days covers apps opened monthly; abandoned leases from a
     * crashed/uninstalled app must not block forever).
     */
    const val STALE_LEASE_DAYS = 30L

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
     * Leases merge by (package, file) with the newest `last_open` winning
     * (spec D13) — a merge must never drop another app's lease.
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
            models = merged,
            leases = mergeLeases(base.leases, incoming.leases)
        )
    }

    /**
     * Records a freshly downloaded model (spec §7/D12): replaces the entry
     * with the same file (case-insensitive) or the same sha256, else
     * appends it. Refreshes `updated_at`/`updated_by` — an entry write is
     * an index write. Pure; the caller re-reads the index immediately
     * before writing (D12 single-writer convention), so the window for
     * clobbering another app's entry is as small as SAF allows.
     */
    fun withModelEntry(
        index: SharedModelsIndex,
        entry: SharedModelEntry,
        updatedBy: String,
        now: Instant
    ): SharedModelsIndex {
        val kept = index.models.filterNot {
            it.file.equals(entry.file, ignoreCase = true) ||
                (isValidSha256(entry.sha256) && it.sha256.equals(entry.sha256, ignoreCase = true))
        }
        return index.copy(
            models = kept + entry,
            updatedAt = now.toString(),
            updatedBy = updatedBy
        )
    }

    // ---- deletion-guard leases (spec D13) ----

    /** Parses an ISO-8601 `last_open` timestamp, or null when it is not one. */
    fun parseLeaseInstant(text: String): Instant? =
        runCatching { Instant.parse(text) }.getOrNull()

    /**
     * True when [lease] is stale at [now]: its `last_open` parses and the
     * model has not been opened in more than [STALE_LEASE_DAYS] days. A
     * `last_open` that does not parse is treated as LIVE, never silently
     * stale — a corrupt timestamp must not quietly unblock a deletion.
     * A future timestamp (clock skew) is live.
     */
    fun isLeaseStale(lease: SharedModelLease, now: Instant): Boolean {
        val lastOpen = parseLeaseInstant(lease.lastOpen) ?: return false
        return Duration.between(lastOpen, now) > Duration.ofDays(STALE_LEASE_DAYS)
    }

    /** Live (non-stale) leases for [file] at [now], newest first. */
    fun liveLeasesFor(index: SharedModelsIndex, file: String, now: Instant): List<SharedModelLease> =
        index.leases
            .filter { it.file.equals(file, ignoreCase = true) && !isLeaseStale(it, now) }
            .sortedByDescending { parseLeaseInstant(it.lastOpen) ?: Instant.MIN }

    /**
     * Writes/refreshes the lease for ([packageName], [file]) at [now]:
     * one lease per (package, file), `last_open` = [now]. Blank package or
     * file names are ignored (no lease is written). Also refreshes
     * `updated_at`/`updated_by` — a lease write is an index write.
     */
    fun withLease(
        index: SharedModelsIndex,
        packageName: String,
        file: String,
        now: Instant
    ): SharedModelsIndex {
        if (packageName.isBlank() || file.isBlank()) return index
        val nowText = now.toString()
        val kept = index.leases.filterNot {
            it.packageName == packageName && it.file.equals(file, ignoreCase = true)
        }
        return index.copy(
            leases = kept + SharedModelLease(packageName = packageName, file = file, lastOpen = nowText),
            updatedAt = nowText,
            updatedBy = packageName
        )
    }

    /** Removes every lease for [file] (used when the file itself is deleted). */
    fun withoutLeasesFor(index: SharedModelsIndex, file: String): SharedModelsIndex =
        index.copy(leases = index.leases.filterNot { it.file.equals(file, ignoreCase = true) })

    /**
     * Union of two lease lists by (package, file): the newest parseable
     * `last_open` wins. A blank package or file name is dropped; when only
     * one side parses, the parseable one wins; when neither parses, the
     * base entry is kept. Order is base order, then genuinely new entries
     * in incoming order.
     */
    fun mergeLeases(base: List<SharedModelLease>, incoming: List<SharedModelLease>): List<SharedModelLease> {
        val merged = LinkedHashMap<Pair<String, String>, SharedModelLease>()
        fun key(lease: SharedModelLease) = lease.packageName to lease.file.lowercase()
        for (lease in base) {
            if (lease.packageName.isBlank() || lease.file.isBlank()) continue
            merged[key(lease)] = lease
        }
        for (lease in incoming) {
            if (lease.packageName.isBlank() || lease.file.isBlank()) continue
            val existing = merged[key(lease)]
            merged[key(lease)] = when {
                existing == null -> lease
                else -> {
                    val oldTime = parseLeaseInstant(existing.lastOpen)
                    val newTime = parseLeaseInstant(lease.lastOpen)
                    when {
                        newTime == null -> existing
                        oldTime == null -> lease
                        newTime > oldTime -> lease
                        else -> existing
                    }
                }
            }
        }
        return merged.values.toList()
    }

    /**
     * Rescan-rebuild (spec D12): rebuilds the index from a fresh [scanned]
     * list (disk truth). An existing entry survives when its hash matches a
     * scanned file (the file name follows a rename); a scanned file with no
     * matching entry gains a minimal entry (unverified — the loader verifies
     * on first load, spec §8). Entries for files no longer on disk drop out,
     * as do their leases. A scanned file that could not be hashed keeps its
     * prior entry matched by filename, so a transient hash failure never
     * nukes a verified entry; a scanned file that is both unhashable and
     * unknown gains no entry (nothing can key it). Nothing is written here
     * — the caller decides whether the rebuilt index differs and writes it.
     */
    fun rebuildFromScan(
        existing: SharedModelsIndex,
        scanned: List<SharedModelInfo>,
        updatedBy: String,
        now: Instant
    ): SharedModelsIndex {
        val nowText = now.toString()
        val byHash = existing.models
            .filter { isValidSha256(it.sha256) }
            .groupBy { it.sha256.lowercase() }
        val byFile = existing.models
            .filter { isValidSha256(it.sha256) }
            .associateBy { it.file.lowercase() }
        // Old filename (lowercase) -> new filename, for entries whose file
        // was renamed: leases filed under the old name follow the rename.
        val renamedFiles = mutableMapOf<String, String>()
        val rebuilt = scanned.mapNotNull { info ->
            // A valid hash matches by hash (the file name follows a rename).
            // An unhashable file matches by filename, so a transient hash
            // failure never nukes a verified entry. A valid hash with no
            // hash match is new bytes under an old name: the prior entry
            // (old hash) drops and a fresh entry is created below.
            val prior = if (isValidSha256(info.sha256)) {
                byHash[info.sha256.lowercase()]?.firstOrNull()
            } else {
                byFile[info.file.lowercase()]
            }
            when {
                prior != null -> {
                    if (!prior.file.equals(info.file, ignoreCase = true)) {
                        renamedFiles[prior.file.lowercase()] = info.file
                    }
                    prior.copy(file = info.file)
                }
                isValidSha256(info.sha256) -> SharedModelEntry(
                    file = info.file,
                    name = info.name,
                    sha256 = info.sha256.lowercase(),
                    paramsB = info.paramsB,
                    quant = info.quant,
                    bytes = info.bytes,
                    addedBy = updatedBy,
                    addedAt = nowText,
                    verifiedAt = ""
                )
                else -> null
            }
        }
        val survivingFiles = scanned.map { it.file.lowercase() }.toSet()
        val survivingLeases = existing.leases.mapNotNull { lease ->
            val current = renamedFiles[lease.file.lowercase()] ?: lease.file
            if (current.lowercase() in survivingFiles) lease.copy(file = current) else null
        }
        return SharedModelsIndex(
            version = existing.version,
            updatedAt = nowText,
            updatedBy = updatedBy,
            models = rebuilt,
            leases = survivingLeases
        )
    }

    /**
     * Single-writer convention (spec D12): the app that downloads a model
     * writes its index entry; other apps merge on read. Every index write
     * in this repo goes through [SharedGgufStore.writeIndex] (temp + rename,
     * atomic publish) and every writer re-reads the index immediately
     * before writing, so the last-writer-wins window is as small as SAF
     * allows — there is no cross-process lock in the SAF API, so do not
     * pretend otherwise. A lost entry is metadata, never a lost model:
     * [rebuildFromScan] restores it from disk truth.
     */


    /**
     * Entries the loader may trust: a valid sha256 AND a bare filename.
     * Hash-less entries and path-traversal filenames (`../x.gguf`,
     * `sub/x.gguf`, `..`) are dropped — they can never be verified or safely
     * resolved inside the shared folder.
     */
    fun SharedModelsIndex.verifiedEntries(): List<SharedModelEntry> =
        models.filter { isValidSha256(it.sha256) && isBareFilename(it.file) }
}
