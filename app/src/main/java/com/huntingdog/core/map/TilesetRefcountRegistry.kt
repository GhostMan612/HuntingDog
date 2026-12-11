// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Reference-counted pruning for offline map tilesets (REA auto-copy wave 2,
 * item 10/15 — BaseMap pattern 11B, ideas-only).
 *
 * Source: BaseMap 8.0.1 (proprietary, `com.mobile.basemap`), behavioral spec
 * only — REA pass 2 §11, pattern 11B, worker report
 * `huntingdog/rea/pass2-workers/basemap-decomp.md` §4.3. No BaseMap code was
 * read or copied; this is a fresh Kotlin reimplementation of the observed
 * behavior. BaseMap keeps per-layer SQLite MBTiles databases (standard
 * `images` / `map` / `metadata` tables plus an extra `cache` table recording
 * which offline cache references each tile) and prunes tiles whose
 * cache-reference count is zero, recomputing metadata on close.
 *
 * HuntingDog adaptation — tileset granularity, not tile granularity:
 * a HuntingDog pack is one opaque file (`<sha256>.mbtiles` /
 * `<sha256>.pmtiles`, registered by `<id>.pack.json` in
 * [OfflineMapPackManager]), so this registry tracks references at the
 * tileset (pack-file) level: each tileset id maps to the set of referrers
 * (region / pack ids — whatever owns a live use of the tileset, e.g. an
 * offline region, a downloaded area, or another pack that shares it).
 * Pruning deletes only tilesets with zero live references; a tileset that
 * is still referenced is never deleted. In-file tile pruning inside an
 * MBTiles database (BaseMap's `cache`-table pass) is a follow-up: it needs
 * on-device SQLite (`AndroidMapPackInspector` already opens MBTiles via
 * `SQLiteDatabase`) and is out of scope here — this registry is the gate
 * that decides whether a tileset file may be deleted at all.
 *
 * The server-mediated preparation, daily quota, and size tiers in the
 * BaseMap pattern are the anti-pattern for an offline-first app and were
 * NOT copied: HuntingDog packs are local files, references are local.
 *
 * Persistence: one JSON file, `tileset-refs.json`, in the pack directory:
 * `{ "<tilesetId>": ["<referrerId>", ...], ... }`. Writes go through a
 * staging file + atomic move + fsync, the same discipline
 * [OfflineMapPackManager.register] uses for `.pack.json`. A referrer is
 * counted once per tileset (set semantics — the same as one row per
 * (tile, cache) pair in BaseMap's `cache` table), so acquiring twice is
 * idempotent.
 *
 * Safety invariant: a registry file that exists but fails to parse is
 * treated as UNKNOWN, not as zero references. Every mutation and every
 * prune refuses with [IllegalStateException] in that state, because
 * treating unreadable references as "zero" would delete tilesets that
 * might still be referenced. Delete or repair `tileset-refs.json` by hand
 * (or via [clearAll] once the corruption is understood) to recover.
 */
class TilesetRefcountRegistry(private val directory: File) {

    companion object {
        const val REGISTRY_FILE_NAME = "tileset-refs.json"
        private val TILESET_ID_REGEX = Regex("[a-f0-9]{64}")

        fun requireTilesetId(tilesetId: String) {
            require(tilesetId.matches(TILESET_ID_REGEX)) { "Invalid tileset id" }
        }

        fun requireReferrerId(referrerId: String) {
            require(referrerId.length in 1..160 && '/' !in referrerId && '\\' !in referrerId) {
                "Invalid referrer id"
            }
        }
    }

    private val lock = Any()
    private val registryFile: File get() = File(directory, REGISTRY_FILE_NAME)

    /**
     * Loads the registry. Returns an empty map when the file does not exist
     * yet. Throws [IllegalStateException] when the file exists but cannot be
     * parsed — callers must not treat that as "no references".
     */
    private fun load(): Map<String, Set<String>> {
        val file = registryFile
        if (!file.isFile) return emptyMap()
        val parsed = runCatching {
            Json.decodeFromString<Map<String, Set<String>>>(file.readText())
        }.getOrElse {
            throw IllegalStateException("Tileset reference registry is unreadable: ${file.name}", it)
        }
        // Validate shape on read: a hand-edited or truncated file must not
        // silently become a pruning licence. Shape failure is the same
        // unreadable-registry state as a parse failure.
        try {
            for ((tilesetId, referrers) in parsed) {
                requireTilesetId(tilesetId)
                for (referrer in referrers) requireReferrerId(referrer)
            }
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("Tileset reference registry is unreadable: ${file.name}", e)
        }
        return parsed
    }

    private fun save(refs: Map<String, Set<String>>) {
        check(directory.isDirectory || directory.mkdirs()) { "Could not create pack directory" }
        val staging = File(directory, "$REGISTRY_FILE_NAME.pending")
        try {
            staging.outputStream().use { out ->
                out.write(Json.encodeToString(refs).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(staging.toPath(), registryFile.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            staging.delete()
        }
    }

    /** Records that [referrerId] uses [tilesetId]. Idempotent: acquiring the same pair twice counts once. */
    fun acquire(tilesetId: String, referrerId: String) = synchronized(lock) {
        requireTilesetId(tilesetId)
        requireReferrerId(referrerId)
        val refs = load().toMutableMap()
        refs[tilesetId] = (refs[tilesetId].orEmpty() + referrerId)
        save(refs)
    }

    /**
     * Drops [referrerId]'s use of [tilesetId]. Returns true when a reference
     * was actually removed, false when the pair was not recorded. The last
     * reference out removes the tileset's entry entirely — "no entry" and
     * "empty entry" both mean zero live references.
     */
    fun release(tilesetId: String, referrerId: String): Boolean = synchronized(lock) {
        requireTilesetId(tilesetId)
        requireReferrerId(referrerId)
        val refs = load().toMutableMap()
        val referrers = refs[tilesetId] ?: return@synchronized false
        if (referrerId !in referrers) return@synchronized false
        val remaining = referrers - referrerId
        if (remaining.isEmpty()) refs.remove(tilesetId) else refs[tilesetId] = remaining
        save(refs)
        true
    }

    /** Live reference count for [tilesetId]; 0 when it has no entry. */
    fun referenceCount(tilesetId: String): Int = synchronized(lock) {
        requireTilesetId(tilesetId)
        load()[tilesetId].orEmpty().size
    }

    /** The referrers currently holding [tilesetId] alive; empty when none. */
    fun referrers(tilesetId: String): Set<String> = synchronized(lock) {
        requireTilesetId(tilesetId)
        load()[tilesetId].orEmpty()
    }

    /** True when at least one live reference holds [tilesetId]. */
    fun isReferenced(tilesetId: String): Boolean = referenceCount(tilesetId) > 0

    /**
     * Drops every reference for [tilesetId] (used when the tileset itself is
     * deleted — the references would otherwise dangle). Returns true when an
     * entry existed.
     */
    fun clear(tilesetId: String): Boolean = synchronized(lock) {
        requireTilesetId(tilesetId)
        val refs = load().toMutableMap()
        if (refs.remove(tilesetId) == null) return@synchronized false
        save(refs)
        true
    }

    /** Full snapshot of tileset id → live referrers. */
    fun snapshot(): Map<String, Set<String>> = synchronized(lock) { load() }

    /**
     * The [knownTilesetIds] with zero live references — the only tilesets a
     * prune may delete. A tileset with no registry entry has zero references
     * and is prunable. Throws [IllegalStateException] when the registry file
     * is unreadable: unknown references must block pruning, never license it.
     */
    fun prunableTilesets(knownTilesetIds: Collection<String>): List<String> = synchronized(lock) {
        val refs = load()
        knownTilesetIds.filter { (refs[it].orEmpty()).isEmpty() }.sorted()
    }

    /**
     * Deletes the registry file entirely. Recovery tool for a corrupt
     * registry only — after this, every tileset reads as zero references,
     * so call it only once the corruption is understood and the references
     * are known to be rebuildable (or the packs are known unreferenced).
     */
    fun clearAll(): Boolean = synchronized(lock) {
        val file = registryFile
        file.isFile && file.delete()
    }
}
