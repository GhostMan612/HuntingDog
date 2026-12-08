// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Offline terrain repository (REA pass 2, pattern 1E — Meshtastic, GPL-3.0,
// ideas-only): Meshtastic's OfflineTerrainRepository owns the ONE downloaded
// offline-terrain region — its manifest and the tile store holding its tiles.
// "Single region, not a list." A new download replaces whatever was there,
// deleting the old tiles and manifest BEFORE fetching the first new one — "a
// known, deliberate tradeoff, not an oversight: there is nowhere to stage the
// new region side-by-side with the old one without doubling disk usage for
// the download's duration, so a download that later fails or is cancelled
// leaves nothing downloaded rather than restoring what was there."
//
// Fresh HuntingDog reimplementation from the described behavior only. No
// Meshtastic code was read or copied; the manifest, the tile format, and the
// storage layout are HuntingDog's own. HuntingDog stays MIT.
//
// Modeled on the offline map pack machinery where sane: the download queue,
// progress reporting, retry, and free-space gate are the wave-1
// [PackDownloadQueue] (C1, PR #48) over this region's directory; the manifest
// is written via staging file + atomic move, the same pattern
// [OfflineMapPackManager] uses for `.pack.json`. The repository owns no
// transport: the caller moves the bytes (a future downloader) and reports
// them through [downloadQueue], and writes decoded tiles through [tileStore].
// That keeps this class pure Kotlin and unit-testable with no Android APIs
// beyond [File.usableSpace].
//
// Not wired yet: no caller drives a download, nothing renders terrain on the
// map, and [FieldSensorRepository] does not consult [elevationAt] — the
// repository is the storage + lookup half, and wiring is follow-up.

package com.huntingdog.core.map

import com.huntingdog.core.HeavyTransferGuard
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class OfflineTerrainRepository(
    private val directory: File,
    private val freeSpaceBytes: () -> Long = { directory.usableSpace }
) {
    /**
     * Download queue for the terrain region (REA auto-copy C1 machinery,
     * [PackDownloadQueue]). Owns the queue, progress reporting, retry, and
     * free-space gate; the transport that moves bytes reports through it.
     * Dedicated to this region's directory — terrain has no catalogue, so
     * the queue never holds more than the one region's entry at a time.
     */
    val downloadQueue: PackDownloadQueue = PackDownloadQueue(directory, freeSpaceBytes)

    /** The tile store holding the installed region's tiles. */
    val tileStore: TerrainTileStore = TerrainTileStore(File(directory, TILES_DIR_NAME))

    /**
     * The installed region, or null when there is none: no manifest, a
     * manifest that fails to parse or validate, or a manifest whose tiles are
     * gone. A manifest that names tiles that are not on disk is not a region.
     */
    fun region(): OfflineTerrainRegion? = synchronized(lock) {
        val manifest = File(directory, MANIFEST_NAME)
        if (!manifest.isFile) return null
        val parsed = runCatching { Json.decodeFromString<OfflineTerrainRegion>(manifest.readText()) }.getOrNull()
            ?: return null
        if (tileStore.tileCount() == 0) return null
        parsed
    }

    /** What the single terrain slot holds right now. */
    fun state(): TerrainRegionState = synchronized(lock) {
        if (hasPendingDownloadLocked()) return TerrainRegionState.DOWNLOADING
        if (region() != null) return TerrainRegionState.READY
        TerrainRegionState.NONE
    }

    /**
     * Elevation in meters at ([lat], [lon]) from the installed region, or
     * null when there is no region, the point is outside it, or no tile
     * covers the point. This is the lookup API the map and the field sensors
     * call — the barometer gives pressure, this gives ground elevation.
     */
    fun elevationAt(lat: Double, lon: Double): Double? {
        val current = region() ?: return null
        if (!current.covers(lat, lon)) return null
        return tileStore.elevationAt(lat, lon, current.minZoom, current.maxZoom)
    }

    /**
     * Starts replacing the installed region with [region].
     *
     * Order matters, and it is the 1E tradeoff carried over explicitly:
     * 1. The free-space gate runs first — it refuses without moving anything,
     *    so a refused replace leaves the installed region untouched.
     * 2. The old region (manifest + tiles) is deleted BEFORE the new
     *    download fetches anything. There is nowhere to stage the new region
     *    side-by-side without doubling disk usage for the download's
     *    duration.
     * 3. The download is queued on [downloadQueue]; the caller then drives
     *    it with `beginDownload` / `reportProgress`, stores decoded tiles
     *    through [tileStore], and finishes with [finishReplace].
     *
     * A download that later fails or is cancelled leaves nothing downloaded
     * rather than restoring what was there — see [cancelReplace].
     *
     * Returns false (and keeps the installed region) when the space gate
     * refuses, when another replace is already queued or in flight, or when
     * [totalBytes] is not positive. Replacing with the already-installed
     * region id is a no-op that returns true.
     */
    fun beginReplace(region: OfflineTerrainRegion, totalBytes: Long): Boolean =
        HeavyTransferGuard.runExclusive("terrain region download") {
            synchronized(lock) {
                require(totalBytes > 0) { "totalBytes must be positive" }
                region()?.let { if (it.id == region.id) return@synchronized true }
                if (hasPendingDownloadLocked()) return@synchronized false
                if (!downloadQueue.startDownload(region.id, totalBytes)) return@synchronized false
                deleteInstalledLocked()
                true
            }
        }

    /**
     * Installs [region] after its download finished: verifies the stored tile
     * count matches the manifest (a manifest must never claim tiles that are
     * not on disk), writes the manifest atomically, and marks the download
     * DONE on [downloadQueue]. Throws when no download of this region is
     * queued or in flight, or when the stored tiles are incomplete — the
     * caller then cleans up with [cancelReplace].
     */
    fun finishReplace(region: OfflineTerrainRegion): OfflineTerrainRegion =
        HeavyTransferGuard.runExclusive("terrain region install") {
            synchronized(lock) {
                val status = downloadQueue.status(region.id)
                require(status == PackDownloadStatus.QUEUED || status == PackDownloadStatus.DOWNLOADING) {
                    "No terrain download in flight for ${region.id} (status=$status)"
                }
                require(tileStore.tileCount().toLong() == region.tileCount) {
                    "Terrain region ${region.id} is incomplete: " +
                        "${tileStore.tileCount()} of ${region.tileCount} tiles stored"
                }
                if (status == PackDownloadStatus.QUEUED) {
                    check(downloadQueue.beginDownload(region.id)) {
                        "Terrain download left the queue before install"
                    }
                }
                check(directory.isDirectory || directory.mkdirs())
                val manifest = File(directory, MANIFEST_NAME)
                val staging = File(directory, MANIFEST_STAGING_NAME)
                try {
                    staging.outputStream().use { out ->
                        out.write(Json.encodeToString(region).toByteArray(Charsets.UTF_8))
                        out.fd.sync()
                    }
                    Files.move(staging.toPath(), manifest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (failure: Exception) {
                    // The manifest never landed, so the stored tiles are an
                    // unusable partial region: remove them rather than leave
                    // them behind a missing manifest.
                    tileStore.deleteAllTiles()
                    downloadQueue.fail(region.id, PackDownloadError.IO)
                    throw failure
                } finally {
                    staging.delete()
                }
                check(downloadQueue.complete(region.id)) { "Terrain download could not be marked complete" }
                region
            }
        }

    /**
     * Cancels a queued or in-flight replace of [regionId]: partial tiles and
     * any manifest go, and the queue entry is marked FAILED with [error].
     * A failed or cancelled download leaves nothing downloaded rather than
     * restoring what was there. Returns false when no download of [regionId]
     * is queued or in flight (nothing to cancel — use [remove] for an
     * installed region).
     */
    fun cancelReplace(regionId: String, error: PackDownloadError = PackDownloadError.CANCELLED): Boolean =
        synchronized(lock) {
            require(regionId.matches(OfflineTerrainRegion.ID_REGEX)) { "Invalid terrain region id" }
            require(error != PackDownloadError.NONE) { "cancelReplace requires a non-NONE error" }
            val status = downloadQueue.status(regionId)
            if (status != PackDownloadStatus.QUEUED && status != PackDownloadStatus.DOWNLOADING) return false
            tileStore.deleteAllTiles()
            File(directory, MANIFEST_NAME).delete()
            downloadQueue.fail(regionId, error)
            true
        }

    /**
     * Removes the installed region (manifest + tiles). Returns false when
     * nothing was installed, or when a replace is in flight — cancel it
     * first with [cancelReplace]. Also clears a corrupt manifest: [region]
     * reports null for one, but [remove] deletes the file regardless.
     */
    fun remove(): Boolean = synchronized(lock) {
        if (hasPendingDownloadLocked()) return false
        val installed = region()
        val hadManifest = File(directory, MANIFEST_NAME).isFile
        val hadTiles = tileStore.tileCount() > 0
        if (installed != null) downloadQueue.cancel(installed.id)
        tileStore.deleteAllTiles()
        File(directory, MANIFEST_NAME).delete()
        installed != null || hadManifest || hadTiles
    }

    private fun hasPendingDownloadLocked(): Boolean =
        downloadQueue.queuedPackIds().any { id ->
            val status = downloadQueue.status(id)
            status == PackDownloadStatus.QUEUED || status == PackDownloadStatus.DOWNLOADING
        }

    private fun deleteInstalledLocked() {
        val installed = region()
        if (installed != null) downloadQueue.cancel(installed.id)
        tileStore.deleteAllTiles()
        File(directory, MANIFEST_NAME).delete()
    }

    companion object {
        private val lock = Any()
        const val MANIFEST_NAME = "region.json"
        const val MANIFEST_STAGING_NAME = "region.json.pending"
        const val TILES_DIR_NAME = "tiles"
    }
}
