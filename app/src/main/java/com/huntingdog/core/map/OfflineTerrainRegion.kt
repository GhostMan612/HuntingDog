// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Offline terrain region (REA pass 2, pattern 1E — Meshtastic, GPL-3.0,
// ideas-only): Meshtastic's OfflineTerrainRepository owns the ONE downloaded
// offline-terrain region — a manifest plus a tile store — and a new download
// replaces whatever was there, deleting the old tiles and manifest BEFORE
// fetching the first new one. A download that later fails or is cancelled
// leaves nothing downloaded rather than restoring what was there.
//
// Fresh HuntingDog reimplementation from the described behavior only. No
// Meshtastic code was read or copied; the region model, the tile format, and
// the storage layout below are HuntingDog's own. HuntingDog stays MIT.

package com.huntingdog.core.map

import kotlinx.serialization.Serializable

/**
 * The one downloaded offline-terrain region. Single region, not a list:
 * [OfflineTerrainRepository] holds at most one of these at a time, and a
 * replacement deletes the old region before the new download starts.
 *
 * Bounds are stored as four doubles and exposed as a [GeoBounds] so the
 * manifest stays plain kotlinx-serialization (GeoBounds itself is not
 * serializable). [minLon] > [maxLon] describes a region crossing the
 * antimeridian, the same convention [GeoBounds] documents.
 *
 * [id] is the SHA-256 hex digest of the region source, the same rule map
 * packs use ([OfflineMapPack.id]) — content-addressed, so re-downloading the
 * same region is a no-op. [tileCount] is the number of tiles the download is
 * expected to deliver; [OfflineTerrainRepository.finishReplace] refuses to
 * install when the stored count disagrees, so a manifest never claims tiles
 * that are not on disk. [totalBytes] is the expected download size the
 * free-space gate checks before the old region is deleted.
 */
@Serializable
data class OfflineTerrainRegion(
    val id: String,
    val name: String,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val minZoom: Int,
    val maxZoom: Int,
    val tileCount: Long,
    val totalBytes: Long,
    val downloadedAtEpochMs: Long,
    val source: String = ""
) {
    init {
        require(id.matches(ID_REGEX)) { "Terrain region id must be a SHA-256 hex digest" }
        require(name.length in 1..MAX_NAME_LENGTH) { "Terrain region name must be 1..$MAX_NAME_LENGTH chars" }
        bounds() // Validates the latitude/longitude ranges and minLat <= maxLat.
        require(minZoom in 0..TileEstimate.MAX_ZOOM) { "minZoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        require(maxZoom in 0..TileEstimate.MAX_ZOOM) { "maxZoom must be in [0, ${TileEstimate.MAX_ZOOM}]" }
        require(minZoom <= maxZoom) { "minZoom must be <= maxZoom" }
        require(tileCount in 1..Int.MAX_VALUE) { "tileCount must be positive" }
        require(totalBytes > 0) { "totalBytes must be positive" }
        require(downloadedAtEpochMs >= 0) { "downloadedAtEpochMs must not be negative" }
        require(source.length <= MAX_SOURCE_LENGTH) { "source must be at most $MAX_SOURCE_LENGTH chars" }
    }

    /** The region bounds as a [GeoBounds]. */
    fun bounds(): GeoBounds = GeoBounds(minLat, maxLat, minLon, maxLon)

    /**
     * Whether ([lat], [lon]) lies inside this region, antimeridian crossing
     * included. Out-of-range or non-finite coordinates are never covered.
     */
    fun covers(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat !in minLat..maxLat) return false
        return if (minLon <= maxLon) lon in minLon..maxLon else lon >= minLon || lon <= maxLon
    }

    companion object {
        val ID_REGEX = Regex("[a-f0-9]{64}")
        const val MAX_NAME_LENGTH = 160
        const val MAX_SOURCE_LENGTH = 512
    }
}

/** What the single terrain slot holds right now. */
enum class TerrainRegionState {
    /** No region installed and no download queued or in flight. */
    NONE,

    /** A replacement download is queued or in flight; nothing is installed. */
    DOWNLOADING,

    /** A region is installed and its tiles are on disk. */
    READY
}
