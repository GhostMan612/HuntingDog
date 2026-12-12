// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.core.HeavyTransferGuard
import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class MapPackFormat { PMTILES, MBTILES }

@Serializable
data class MapPackDetails(
    val vector: Boolean = false, val layers: List<String> = emptyList(),
    val centerLat: Double = 46.0, val centerLon: Double = -94.5, val zoom: Double = 6.0,
    val attribution: String = ""
)

@Serializable
data class OfflineMapPack(val id: String, val name: String, val extension: String, val details: MapPackDetails)

/**
 * Offline map as a versioned polygon pack (REA pass 2, pattern 8A — onX Hunt
 * 26.44.0, package onxmaps.hunt, ideas-only fresh reimplementation; no onX
 * code, no onX data). A pack is a named region — a closed polygon ring, a
 * polyline, or both — at a detail level, made of per-tileset versioned
 * downloads. Updates are per-tileset, not whole-pack: only the stale tileset
 * re-downloads. Deliberately NOT copied from onX: the free-download cap and
 * the subscription-gated update. HuntingDog polygon packs have no download
 * cap and no subscription gate; entitlement is not consulted here.
 *
 * A pack whose deletion was staged by sync keeps its record (with
 * [deletionStagedBySync] set) until the sync peer confirms the deletion;
 * [OfflineMapPackManager.offlineMaps] hides staged-deleted packs by default.
 */
enum class OfflineMapDetailLevel { TOPO, LOW, MEDIUM, HIGH, HIGHEST }

/**
 * Download state machine for one polygon pack. UPDATE_AVAILABLE and
 * UPDATE_REQUIRED are distinct states: an available update can wait, a
 * required update means the pack is stale until it is applied.
 */
enum class OfflineMapDownloadState {
    AVAILABLE,
    QUEUED_FOR_DOWNLOAD,
    DOWNLOADING,
    PAUSED,
    FAILED,
    DOWNLOADED,
    UPDATE_AVAILABLE,
    UPDATE_REQUIRED
}

/** What kind of download a queued transition is: a first download, an automatic update, or a manual update. */
enum class OfflineMapDownloadType { FULL, AUTOMATIC_UPDATE, MANUAL_UPDATE }

/** A serializable lat/lon point. Validates like [GeoCoordinate]; converts to it at the boundary. */
@Serializable
data class OfflineMapPoint(val lat: Double, val lon: Double) {
    init {
        require(lat.isFinite() && lat in -90.0..90.0) { "Invalid latitude" }
        require(lon.isFinite() && lon in -180.0..180.0) { "Invalid longitude" }
    }

    fun toGeoCoordinate(): GeoCoordinate = GeoCoordinate(lat, lon)

    companion object {
        fun fromGeoCoordinate(coordinate: GeoCoordinate): OfflineMapPoint =
            OfflineMapPoint(coordinate.lat, coordinate.lon)
    }
}

/**
 * One tileset inside a polygon pack, with its own version. [updateVersion] is
 * set only when a newer version exists; [hasUpdate] is the per-tileset stale
 * check the pack-level UPDATE_AVAILABLE / UPDATE_REQUIRED states summarize.
 */
@Serializable
data class OfflineMapTileset(
    val name: String,
    val currentVersion: Long = 0,
    val updateVersion: Long? = null,
    val zMin: Int,
    val zMax: Int,
    val downloadedSizeBytes: Long = 0,
    val totalSizeBytes: Long = 0
) {
    init {
        require(name.isNotBlank()) { "Tileset name must not be blank" }
        require(currentVersion >= 0) { "currentVersion must not be negative" }
        require(updateVersion == null || updateVersion > currentVersion) {
            "updateVersion must be newer than currentVersion"
        }
        require(zMin in 0..22 && zMax in zMin..22) { "Invalid tileset zoom range" }
        require(downloadedSizeBytes >= 0 && totalSizeBytes >= 0) { "Tileset sizes must not be negative" }
        require(downloadedSizeBytes <= totalSizeBytes) { "downloadedSizeBytes exceeds totalSizeBytes" }
    }

    fun hasUpdate(): Boolean = updateVersion != null
}

@Serializable
data class OfflineMap(
    val id: String,
    val name: String,
    val notes: String = "",
    val polygon: List<OfflineMapPoint> = emptyList(),
    val polyline: List<OfflineMapPoint> = emptyList(),
    val detailLevel: OfflineMapDetailLevel,
    val version: Long = 1,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val syncedAtEpochMs: Long? = null,
    val deletedAtEpochMs: Long? = null,
    val deletionStagedBySync: Boolean = false,
    val downloadState: OfflineMapDownloadState = OfflineMapDownloadState.AVAILABLE,
    val downloadType: OfflineMapDownloadType = OfflineMapDownloadType.FULL,
    val tilesets: List<OfflineMapTileset> = emptyList()
) {
    init {
        require(runCatching { UUID.fromString(id) }.isSuccess) { "OfflineMap id must be a UUID" }
        require(name.length in 1..160) { "OfflineMap name must be 1..160 characters" }
        require(notes.length <= 4000) { "OfflineMap notes must be at most 4000 characters" }
        require(polygon.isNotEmpty() || polyline.isNotEmpty()) { "OfflineMap needs a polygon or a polyline" }
        require(polygon.isEmpty() || (polygon.size >= 4 && polygon.first() == polygon.last())) {
            "OfflineMap polygon must be a closed ring of at least 4 points"
        }
        require(polyline.isEmpty() || polyline.size >= 2) { "OfflineMap polyline needs at least 2 points" }
        require(version >= 1) { "OfflineMap version must be at least 1" }
        require(createdAtEpochMs > 0 && updatedAtEpochMs >= createdAtEpochMs) { "Invalid OfflineMap timestamps" }
        require(deletedAtEpochMs == null || deletedAtEpochMs > 0) { "Invalid OfflineMap deleted timestamp" }
        require(!deletionStagedBySync || deletedAtEpochMs != null) {
            "A sync-staged deletion needs a deleted timestamp"
        }
        require(tilesets.map { it.name }.toSet().size == tilesets.size) { "Duplicate tileset names" }
    }

    /** Ring as [GeoCoordinate]s; empty when this pack is polyline-only. */
    fun polygonCoordinates(): List<GeoCoordinate> = polygon.map { it.toGeoCoordinate() }

    /** Line as [GeoCoordinate]s; empty when this pack is polygon-only. */
    fun polylineCoordinates(): List<GeoCoordinate> = polyline.map { it.toGeoCoordinate() }

    /** True when any tileset has a newer version waiting. */
    fun hasTilesetUpdate(): Boolean = tilesets.any { it.hasUpdate() }
}

/**
 * Auto-update preferences for polygon packs (pattern 8A's preference triple,
 * split by cellular). Stored as `offline-map-auto-update-prefs.json` in the
 * pack directory; a missing or corrupt file reads as all-off.
 */
@Serializable
data class OfflineMapAutoUpdatePrefs(
    val autoUpdateEnabled: Boolean = false,
    val autoUpdateOnCellularEnabled: Boolean = false,
    val backgroundUpdateEnabled: Boolean = false
)

/** Where an offline-first style resolution got its bytes. */
enum class MapStyleSource { NETWORK, CACHED, FAILED }

/** Result of [OfflineMapPackManager.resolveOfflineMapStyle]: source plus the style bytes, if any. */
data class ResolvedMapStyle(val source: MapStyleSource, val bytes: ByteArray? = null) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ResolvedMapStyle) return false
        return source == other.source &&
            (bytes == null && other.bytes == null ||
                bytes != null && other.bytes != null && bytes.contentEquals(other.bytes))
    }

    override fun hashCode(): Int = 31 * source.hashCode() + (bytes?.contentHashCode() ?: 0)
}

class OfflineMapPackManager(
    private val directory: File,
    private val entitlement: () -> EntitlementSnapshot,
    private val inspect: (File, MapPackFormat) -> MapPackDetails
) {
    /**
     * Download queue for offline packs (REA auto-copy C1, adapted from Organic
     * Maps MapManager.java, Apache-2.0 — see PackDownloadQueue.kt). Owns the
     * queue, progress reporting, retry, and free-space gate; the transport
     * that moves bytes reports through it. Kept out of the constructor so
     * existing call sites (trailing-lambda `inspect`) keep compiling.
     */
    val downloadQueue: PackDownloadQueue = PackDownloadQueue(directory)

    /**
     * Managed map-download service (REA auto-copy Locus 9E, ideas-only)
     * built on [downloadQueue]: draw-the-area selection, the too-big-area
     * refusal, per-provider daily limits with next-day resume,
     * partial-coverage reduction, and resumable checkpoints. Defaults (no
     * daily limit, full coverage) — the app configures a provider limit /
     * coverage source when it wires a tile provider. Kept out of the
     * constructor so existing call sites keep compiling.
     */
    val downloadService: MapDownloadService = MapDownloadService(downloadQueue, directory)

    /**
     * Reference-count registry for offline tilesets (REA auto-copy wave 2,
     * item 10/15 — BaseMap pattern 11B, ideas-only; see
     * TilesetRefcountRegistry.kt). Each tileset tracks which packs/regions
     * reference it; pruning deletes only tilesets with zero live references.
     * Kept out of the constructor so existing call sites keep compiling, the
     * same as [downloadQueue].
     */
    val refcountRegistry: TilesetRefcountRegistry = TilesetRefcountRegistry(directory)

    /**
     * Deletes every registered pack with zero live references in
     * [refcountRegistry] and returns the deleted packs. A pack with at least
     * one live reference is never deleted. Refuses (throws
     * [IllegalStateException]) when the registry file is unreadable — unknown
     * references must block pruning, never license it.
     */
    fun pruneUnreferencedPacks(): List<OfflineMapPack> = synchronized(lock) {
        val prunable = refcountRegistry.prunableTilesets(packs().map { it.id }).toSet()
        packs().filter { it.id in prunable }.onEach { remove(it) }
    }

    fun packs(): List<OfflineMapPack> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { it.name.endsWith(".pack.json") }.sortedBy { it.name }.mapNotNull {
            runCatching { Json.decodeFromString<OfflineMapPack>(it.readText()) }.getOrNull()?.takeIf { pack ->
                pack.id.matches(Regex("[a-f0-9]{64}")) && pack.extension in listOf("pmtiles", "mbtiles") &&
                    File(directory, "${pack.id}.${pack.extension}").isFile
            }
        }
    }

    fun availablePacks(): List<OfflineMapPack> = packs().take(if (unlimited(entitlement())) Int.MAX_VALUE else 1)
    fun file(pack: OfflineMapPack): File {
        require(packs().any { it == pack }) { "Pack is not registered" }
        return File(directory, "${pack.id}.${pack.extension}")
    }

    fun remove(pack: OfflineMapPack) = synchronized(lock) {
        val target = file(pack)
        check(File(directory, "${pack.id}.pack.json").delete()) { "Could not remove pack registration" }
        check(target.delete()) { "Could not remove pack file" }
        // The tileset is gone, so its references would dangle — drop them.
        // A later re-import of the same content starts with zero references.
        refcountRegistry.clear(pack.id)
    }

    fun orphanedPackFiles(): List<File> = synchronized(lock) {
        val registered = packs().map { it.id }.toSet()
        directory.listFiles().orEmpty().filter { file ->
            file.isFile &&
                (file.name.endsWith(".pmtiles") || file.name.endsWith(".mbtiles")) &&
                file.name.substringBeforeLast('.') !in registered
        }.sortedBy { it.name }
    }

    fun removeOrphanedPackFile(name: String): Boolean = synchronized(lock) {
        require(name.matches(Regex("[a-f0-9]{64}\\.(pmtiles|mbtiles)"))) { "Invalid pack file name" }
        val file = File(directory, name)
        name in orphanedPackFiles().map { it.name } && file.delete()
    }

    /**
     * `.pack.json` registrations that fail to parse or fail validation (J1).
     * packs() silently dropped them, so a corrupt registration lingered
     * forever — invisible and unremovable. Listed in Map Tools alongside the
     * orphaned data files.
     */
    fun corruptPackRegistrations(): List<File> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.endsWith(".pack.json") &&
                runCatching { Json.decodeFromString<OfflineMapPack>(file.readText()) }.getOrNull()?.let { pack ->
                    pack.id.matches(Regex("[a-f0-9]{64}")) && pack.extension in listOf("pmtiles", "mbtiles") &&
                        File(directory, "${pack.id}.${pack.extension}").isFile
                } != true
        }.sortedBy { it.name }
    }

    fun removeCorruptPackRegistration(name: String): Boolean = synchronized(lock) {
        require(name.endsWith(".pack.json") && !name.contains("/") && !name.contains("\\")) { "Invalid pack registration name" }
        val file = File(directory, name)
        name in corruptPackRegistrations().map { it.name } && file.delete()
    }

    fun register(name: String, input: InputStream, maxBytes: Long = 4L * 1024 * 1024 * 1024): OfflineMapPack =
        HeavyTransferGuard.runExclusive("map pack import") {
            input.use { source -> synchronized(lock) {
                require(name.length in 1..160 && maxBytes > 0)
                val extension = name.substringAfterLast('.').lowercase()
                require(extension in listOf("pmtiles", "mbtiles")) { "Choose a .pmtiles or .mbtiles file" }
                check(directory.isDirectory || directory.mkdirs())
                val pending = File.createTempFile("import-", ".pending", directory)
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    var total = 0L
                    pending.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= maxBytes) { "Map pack exceeds the import limit" }
                            digest.update(buffer, 0, count)
                            out.write(buffer, 0, count)
                        }
                        out.fd.sync()
                    }
                    val format = validateHeader(extension, pending.inputStream().use { stream ->
                        val buffer = ByteArray(127)
                        var count = 0
                        while (count < buffer.size) {
                            val n = stream.read(buffer, count, buffer.size - count)
                            if (n < 0) break
                            count += n
                        }
                        buffer.copyOf(count)
                    })
                    val id = digest.digest().joinToString("") { "%02x".format(it) }
                    packs().firstOrNull { it.id == id }?.let { return@synchronized it }
                    require(unlimited(entitlement()) || packs().isEmpty()) { "Free edition supports one offline pack" }
                    val details = inspect(pending, format)
                    GeoCoordinate(details.centerLat, details.centerLon)
                    require(details.zoom.isFinite() && details.zoom in 0.0..22.0)
                    require(!details.vector || details.layers.isNotEmpty()) { "Vector pack has no declared source layers" }
                    require(details.layers.size <= 100 && details.layers.all { it.length in 1..128 })
                    val pack = OfflineMapPack(id, name, extension, details)
                    val target = File(directory, "$id.$extension")
                    // J2: REPLACE_EXISTING — a crash between the data move and
                    // the metadata write below left the data file in place
                    // with no registration; re-import of the same content
                    // then failed with FileAlreadyExistsException. The content
                    // is identical (same SHA-256 id), so replacing it is safe.
                    Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    val metadata = File(directory, "$id.pack.json")
                    val staging = File(directory, "$id.pack.json.pending")
                    try {
                        staging.outputStream().use { out ->
                            out.write(Json.encodeToString(pack).toByteArray(Charsets.UTF_8))
                            out.fd.sync()
                        }
                        Files.move(staging.toPath(), metadata.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    } catch (failure: Exception) {
                        target.delete()
                        throw failure
                    } finally { staging.delete() }
                    pack
                } finally { pending.delete() }
            } }
        }

    // ---- Polygon packs (REA pass 2, pattern 8A) ---------------------------------
    //
    // A polygon pack is a versioned offline-map region stored beside the
    // file-based packs above, one `<uuid>.offline-map.json` per pack. The
    // download machine, per-tileset versions, auto-update prefs, and
    // offline-first style resolution live here. No UI reads this yet —
    // MapScreen / Map Tools wiring is follow-up.

    /** Active polygon packs; staged-deleted packs are hidden unless [includeDeleted] is set. */
    fun offlineMaps(includeDeleted: Boolean = false): List<OfflineMap> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { it.name.endsWith(".offline-map.json") }.sortedBy { it.name }.mapNotNull {
            runCatching { Json.decodeFromString<OfflineMap>(it.readText()) }.getOrNull()
        }.filter { includeDeleted || it.deletedAtEpochMs == null }
    }

    fun offlineMap(id: String): OfflineMap? = synchronized(lock) {
        offlineMaps(includeDeleted = true).firstOrNull { it.id == id }
    }

    /**
     * `.offline-map.json` registrations that fail to parse or fail validation.
     * offlineMaps() silently drops them, so they are listed here (same J1
     * shape as [corruptPackRegistrations]) instead of lingering invisibly.
     */
    fun corruptOfflineMapRegistrations(): List<File> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.endsWith(".offline-map.json") &&
                runCatching { Json.decodeFromString<OfflineMap>(file.readText()) }.getOrNull() == null
        }.sortedBy { it.name }
    }

    fun removeCorruptOfflineMapRegistration(name: String): Boolean = synchronized(lock) {
        require(name.endsWith(".offline-map.json") && !name.contains("/") && !name.contains("\\")) {
            "Invalid offline-map registration name"
        }
        val file = File(directory, name)
        name in corruptOfflineMapRegistrations().map { it.name } && file.delete()
    }

    /** Creates a polygon pack: fresh UUID, version 1, state AVAILABLE, type FULL. */
    fun createOfflineMap(
        name: String,
        notes: String = "",
        polygon: List<GeoCoordinate> = emptyList(),
        polyline: List<GeoCoordinate> = emptyList(),
        detailLevel: OfflineMapDetailLevel,
        tilesets: List<OfflineMapTileset> = emptyList()
    ): OfflineMap = synchronized(lock) {
        check(directory.isDirectory || directory.mkdirs())
        val now = System.currentTimeMillis()
        val map = OfflineMap(
            id = UUID.randomUUID().toString(),
            name = name,
            notes = notes,
            polygon = polygon.map { OfflineMapPoint.fromGeoCoordinate(it) },
            polyline = polyline.map { OfflineMapPoint.fromGeoCoordinate(it) },
            detailLevel = detailLevel,
            version = 1,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            tilesets = tilesets
        )
        writeOfflineMapFile(map)
        map
    }

    /**
     * Stores an edited pack. Bumps [OfflineMap.version] and the updated
     * timestamp, keeps the id and created timestamp. The download state can
     * only move through [transitionOfflineMapDownload] — passing a different
     * state here is rejected so the machine cannot be bypassed.
     */
    fun updateOfflineMap(map: OfflineMap): OfflineMap = synchronized(lock) {
        val existing = offlineMap(map.id) ?: throw IllegalArgumentException("Unknown offline map: ${map.id}")
        require(map.downloadState == existing.downloadState) {
            "Use transitionOfflineMapDownload to change download state"
        }
        val updated = map.copy(
            version = existing.version + 1,
            createdAtEpochMs = existing.createdAtEpochMs,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        writeOfflineMapFile(updated)
        updated
    }

    /** Marks a pack's deletion as staged by sync (pattern 8H): the record stays until the sync peer confirms it. */
    fun stageOfflineMapDeletion(id: String): OfflineMap? = synchronized(lock) {
        val existing = offlineMap(id) ?: return@synchronized null
        val staged = existing.copy(
            deletedAtEpochMs = System.currentTimeMillis(),
            deletionStagedBySync = true,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        writeOfflineMapFile(staged)
        staged
    }

    /** Hard-removes a pack registration and its cached style. */
    fun removeOfflineMap(id: String): Boolean = synchronized(lock) {
        val existing = offlineMap(id) ?: return@synchronized false
        File(directory, "${existing.id}.style.cache").delete()
        File(directory, "${existing.id}.offline-map.json").delete()
    }

    /**
     * Moves a pack through the download machine. Same-state is a no-op;
     * anything outside [legalDownloadTransitions] fails with
     * IllegalStateException. Returns null for an unknown id.
     */
    fun transitionOfflineMapDownload(
        id: String,
        newState: OfflineMapDownloadState,
        newType: OfflineMapDownloadType? = null
    ): OfflineMap? = synchronized(lock) {
        val existing = offlineMap(id) ?: return@synchronized null
        if (newState != existing.downloadState) {
            val allowed = legalDownloadTransitions[existing.downloadState].orEmpty()
            check(newState in allowed) {
                "Illegal offline-map download transition: ${existing.downloadState} -> $newState"
            }
        }
        val updated = existing.copy(
            downloadState = newState,
            downloadType = newType ?: existing.downloadType,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        writeOfflineMapFile(updated)
        updated
    }

    /**
     * Queues a pack for download or update. A first download (from AVAILABLE)
     * is always FULL; an update is AUTOMATIC_UPDATE when the auto-update
     * prefs drove it, MANUAL_UPDATE otherwise.
     */
    fun queueOfflineMapDownload(id: String, automatic: Boolean): OfflineMap? {
        val existing = offlineMap(id) ?: return null
        val type = when {
            existing.downloadState == OfflineMapDownloadState.AVAILABLE -> OfflineMapDownloadType.FULL
            automatic -> OfflineMapDownloadType.AUTOMATIC_UPDATE
            else -> OfflineMapDownloadType.MANUAL_UPDATE
        }
        return transitionOfflineMapDownload(id, OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD, type)
    }

    /**
     * Records newer versions for the named tilesets. A DOWNLOADED pack moves
     * to UPDATE_AVAILABLE — or UPDATE_REQUIRED when the caller says the update
     * is required (stale data the pack must not keep serving). A pack already
     * in an update state escalates to UPDATE_REQUIRED but never de-escalates.
     * Versions that are not newer than current are ignored.
     */
    fun applyTilesetUpdateVersions(
        id: String,
        updateVersions: Map<String, Long>,
        required: Boolean = false
    ): OfflineMap? = synchronized(lock) {
        val existing = offlineMap(id) ?: return@synchronized null
        val updatedTilesets = existing.tilesets.map { tileset ->
            val update = updateVersions[tileset.name]
            if (update != null && update > tileset.currentVersion) tileset.copy(updateVersion = update) else tileset
        }
        val hasUpdate = updatedTilesets.any { it.hasUpdate() }
        val newState = when {
            !hasUpdate -> existing.downloadState
            existing.downloadState == OfflineMapDownloadState.UPDATE_REQUIRED -> OfflineMapDownloadState.UPDATE_REQUIRED
            required -> OfflineMapDownloadState.UPDATE_REQUIRED
            existing.downloadState == OfflineMapDownloadState.UPDATE_AVAILABLE -> OfflineMapDownloadState.UPDATE_AVAILABLE
            existing.downloadState == OfflineMapDownloadState.DOWNLOADED -> OfflineMapDownloadState.UPDATE_AVAILABLE
            else -> existing.downloadState
        }
        val updated = existing.copy(
            tilesets = updatedTilesets,
            downloadState = newState,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        writeOfflineMapFile(updated)
        updated
    }

    /**
     * Marks one tileset's pending update as downloaded: its current version
     * becomes the update version. When no tileset has an update left, the
     * pack returns to DOWNLOADED.
     */
    fun completeTilesetDownload(id: String, tilesetName: String): OfflineMap? = synchronized(lock) {
        val existing = offlineMap(id) ?: return@synchronized null
        val tileset = existing.tilesets.firstOrNull { it.name == tilesetName }
            ?: throw IllegalArgumentException("Unknown tileset: $tilesetName")
        val updateVersion = tileset.updateVersion
            ?: throw IllegalStateException("Tileset $tilesetName has no pending update")
        val updatedTilesets = existing.tilesets.map {
            if (it.name == tilesetName) it.copy(currentVersion = updateVersion, updateVersion = null) else it
        }
        val newState = if (updatedTilesets.none { it.hasUpdate() } &&
            existing.downloadState in setOf(
                OfflineMapDownloadState.DOWNLOADING,
                OfflineMapDownloadState.UPDATE_AVAILABLE,
                OfflineMapDownloadState.UPDATE_REQUIRED,
                OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD
            )
        ) OfflineMapDownloadState.DOWNLOADED else existing.downloadState
        val updated = existing.copy(
            tilesets = updatedTilesets,
            downloadState = newState,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        writeOfflineMapFile(updated)
        updated
    }

    /** Aggregate download progress across the pack's tilesets. */
    fun offlineMapProgress(map: OfflineMap): Progress =
        Progress(
            downloadedBytes = map.tilesets.sumOf { it.downloadedSizeBytes },
            totalBytes = map.tilesets.sumOf { it.totalSizeBytes }
        )

    /** Packs with an update waiting — available or required — or a stale tileset. */
    fun mapsNeedingUpdate(): List<OfflineMap> = offlineMaps().filter {
        it.downloadState == OfflineMapDownloadState.UPDATE_AVAILABLE ||
            it.downloadState == OfflineMapDownloadState.UPDATE_REQUIRED || it.hasTilesetUpdate()
    }

    fun autoUpdatePrefs(): OfflineMapAutoUpdatePrefs = synchronized(lock) {
        val file = File(directory, AUTO_UPDATE_PREFS_FILE)
        if (!file.isFile) return@synchronized OfflineMapAutoUpdatePrefs()
        runCatching { Json.decodeFromString<OfflineMapAutoUpdatePrefs>(file.readText()) }
            .getOrElse { OfflineMapAutoUpdatePrefs() }
    }

    fun setAutoUpdatePrefs(prefs: OfflineMapAutoUpdatePrefs): OfflineMapAutoUpdatePrefs = synchronized(lock) {
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, AUTO_UPDATE_PREFS_FILE)
        val staging = File(directory, "$AUTO_UPDATE_PREFS_FILE.pending")
        try {
            staging.outputStream().use { out ->
                out.write(Json.encodeToString(prefs).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { staging.delete() }
        prefs
    }

    /**
     * Whether this pack may auto-update right now. Only UPDATE_AVAILABLE
     * packs auto-update: UPDATE_REQUIRED packs need an explicit user update,
     * and cellular updates need the cellular pref on.
     */
    fun shouldAutoUpdate(map: OfflineMap, onCellular: Boolean): Boolean {
        val prefs = autoUpdatePrefs()
        return prefs.autoUpdateEnabled &&
            map.downloadState == OfflineMapDownloadState.UPDATE_AVAILABLE &&
            (!onCellular || prefs.autoUpdateOnCellularEnabled)
    }

    /**
     * Resolves a pack's map style offline-first (pattern 8A's
     * MapStyleInterceptor): attempt the network fetch, fall back to the
     * cached style on failure, report FAILED when neither has bytes. A
     * successful network fetch refreshes the cache. The caller owns the
     * network call; this function only decides and caches.
     */
    fun resolveOfflineMapStyle(id: String, networkFetch: () -> ByteArray?): ResolvedMapStyle = synchronized(lock) {
        val networkBytes = runCatching { networkFetch() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (networkBytes != null) {
            cacheOfflineMapStyle(id, networkBytes)
            return@synchronized ResolvedMapStyle(MapStyleSource.NETWORK, networkBytes)
        }
        val cached = readCachedOfflineMapStyle(id)
        if (cached != null) return@synchronized ResolvedMapStyle(MapStyleSource.CACHED, cached)
        ResolvedMapStyle(MapStyleSource.FAILED, null)
    }

    fun cacheOfflineMapStyle(id: String, bytes: ByteArray) = synchronized(lock) {
        require(runCatching { UUID.fromString(id) }.isSuccess) { "OfflineMap id must be a UUID" }
        require(bytes.isNotEmpty()) { "Cannot cache an empty style" }
        check(directory.isDirectory || directory.mkdirs())
        File(directory, "$id.style.cache").writeBytes(bytes)
    }

    private fun readCachedOfflineMapStyle(id: String): ByteArray? {
        val file = File(directory, "$id.style.cache")
        return if (file.isFile) runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } else null
    }

    private fun writeOfflineMapFile(map: OfflineMap) {
        check(directory.isDirectory || directory.mkdirs())
        val metadata = File(directory, "${map.id}.offline-map.json")
        val staging = File(directory, "${map.id}.offline-map.json.pending")
        try {
            staging.outputStream().use { out ->
                out.write(Json.encodeToString(map).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(staging.toPath(), metadata.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { staging.delete() }
    }

    companion object {
        private val lock = Any()
        private const val AUTO_UPDATE_PREFS_FILE = "offline-map-auto-update-prefs.json"

        /** Legal edges of the polygon-pack download machine; same-state is always a no-op. */
        private val legalDownloadTransitions: Map<OfflineMapDownloadState, Set<OfflineMapDownloadState>> = mapOf(
            OfflineMapDownloadState.AVAILABLE to setOf(OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD),
            OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD to setOf(
                OfflineMapDownloadState.DOWNLOADING,
                OfflineMapDownloadState.AVAILABLE,
                OfflineMapDownloadState.FAILED
            ),
            OfflineMapDownloadState.DOWNLOADING to setOf(
                OfflineMapDownloadState.PAUSED,
                OfflineMapDownloadState.FAILED,
                OfflineMapDownloadState.DOWNLOADED
            ),
            OfflineMapDownloadState.PAUSED to setOf(
                OfflineMapDownloadState.DOWNLOADING,
                OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD,
                OfflineMapDownloadState.AVAILABLE
            ),
            OfflineMapDownloadState.FAILED to setOf(
                OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD,
                OfflineMapDownloadState.AVAILABLE
            ),
            OfflineMapDownloadState.DOWNLOADED to setOf(
                OfflineMapDownloadState.UPDATE_AVAILABLE,
                OfflineMapDownloadState.UPDATE_REQUIRED
            ),
            OfflineMapDownloadState.UPDATE_AVAILABLE to setOf(
                OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD,
                OfflineMapDownloadState.UPDATE_REQUIRED,
                OfflineMapDownloadState.DOWNLOADED
            ),
            OfflineMapDownloadState.UPDATE_REQUIRED to setOf(OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD)
        )
        fun unlimited(snapshot: EntitlementSnapshot): Boolean = when (snapshot.tier) {
            EntitlementTier.FREE -> false
            EntitlementTier.PRO_TRIAL -> (snapshot.trialExpiresAtEpochMs ?: 0) > System.currentTimeMillis()
            else -> true
        }
        fun pinLimit(snapshot: EntitlementSnapshot): Int = if (unlimited(snapshot)) Int.MAX_VALUE else 25
        fun validateHeader(extension: String, header: ByteArray): MapPackFormat = when (extension.lowercase()) {
            "mbtiles" -> {
                require(header.size >= 100 && header.copyOfRange(0, 16).contentEquals("SQLite format 3\u0000".toByteArray()))
                MapPackFormat.MBTILES
            }
            "pmtiles" -> {
                require(header.size >= 127 && header.copyOfRange(0, 7).contentEquals("PMTiles".toByteArray()) && header[7] == 3.toByte())
                require(header[97].toInt() in 1..2 && header[98].toInt() in 1..2) { "Unsupported PMTiles compression" }
                require(header[99].toInt() in 1..4) { "Unsupported PMTiles tile type" }
                MapPackFormat.PMTILES
            }
            else -> throw IllegalArgumentException("Unsupported map pack")
        }
    }
}
