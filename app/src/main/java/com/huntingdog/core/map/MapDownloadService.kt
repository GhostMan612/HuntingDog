// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Map download as a managed service — fresh Kotlin reimplementation from the
// behavioral spec of Locus Map 4.37.1's map-download feature (Asamm Software,
// proprietary; ideas-only, no decompiled code — see
// ~/workspace/huntingdog/rea/pass2-workers/locus-map-decomp.md §9E and
// rea-pass-2-2026-12-07.md pattern 9E). Only the mechanics were taken:
// draw-the-area selection, the too-big-area refusal, per-provider daily
// limits with next-day resume, partial-coverage reduction instead of
// failure, resumable downloads, and explicit error returns. The provider
// quota shape itself (Locus Store quotas) was NOT copied: a HuntingDog
// provider carries its own optional daily tile limit, or none.
//
// Built ON TOP of the wave-1 pack download queue (PackDownloadQueue.kt, REA
// C1, Organic Maps Apache-2.0) and the tile-count estimate (TileEstimate.kt,
// REA C2): this service plans, validates, budgets, and checkpoints
// downloads; the queue still owns queueing, progress reporting, retry, and
// the free-space gate. It owns no transport: the caller moves the bytes (a
// future tile fetcher) and reports them through [reportTileProgress],
// exactly as the queue's transport reports through beginDownload /
// reportProgress / complete / fail.
//
// Personal offline maps land as .mbtiles (SQLite) — HuntingDog's analogue of
// Locus's .sqlitedb personal maps — in the same pack directory the
// OfflineMapPackManager registers from, so a completed download is one
// manager.register() away from an installed pack. That registration step,
// the tile fetcher, and the area-selection UI are follow-up wiring, not
// part of this service.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * An area selected for download. Locus defines the area by drawing a track
 * on the map; HuntingDog keeps the same two shapes: a rectangle, or the
 * drawn track itself (a polygon of [GeoCoordinate] points). The download
 * covers the polygon's bounding box — a conservative over-estimate for a
 * diagonal track; clipping the fetch to the polygon interior is follow-up.
 */
sealed interface MapDownloadArea {
    /** The bounding box the download actually covers. */
    fun boundingBox(): GeoBounds

    data class Bounds(val bounds: GeoBounds) : MapDownloadArea {
        override fun boundingBox(): GeoBounds = bounds
    }

    data class Polygon(val points: List<GeoCoordinate>) : MapDownloadArea {
        override fun boundingBox(): GeoBounds {
            require(points.size >= 3) { "A drawn area needs at least 3 points" }
            require(points.toSet().size >= 3) { "A drawn area needs at least 3 distinct points" }
            val minLat = points.minOf { it.lat }
            val maxLat = points.maxOf { it.lat }
            val minLon = points.minOf { it.lon }
            val maxLon = points.maxOf { it.lon }
            // A drawn track that crosses the antimeridian (e.g. 179° and
            // -179°) has a naive longitude span near 360°; the minimal box
            // is the wrapped one, which GeoBounds expresses as minLon > maxLon.
            return if (maxLon - minLon > 180.0) {
                GeoBounds(minLat, maxLat, maxLon, minLon)
            } else {
                GeoBounds(minLat, maxLat, minLon, maxLon)
            }
        }
    }
}

/**
 * A tile provider for managed downloads. [dailyTileLimit] is the provider's
 * own daily tile budget, or null for no daily cap. The limit number is the
 * provider's own policy — Locus Store quota values were not copied.
 */
data class MapDownloadProvider(
    val id: String,
    val displayName: String,
    val dailyTileLimit: Long? = null,
) {
    init {
        require(id.isNotBlank() && !id.contains("/") && !id.contains("\\") && !id.contains("|")) {
            "Invalid provider id"
        }
        require(dailyTileLimit == null || dailyTileLimit >= 0) { "dailyTileLimit must not be negative" }
    }
}

data class MapDownloadConfig(
    /**
     * Refuse any download whose tile count exceeds this. Default 250,000:
     * roughly a multi-state region at zoom 14 across zooms 0..14, while a
     * whole-country download is refused. The count is computed up front by
     * [TileEstimate], so the refusal happens before any byte moves.
     */
    val maxTilesPerDownload: Long = 250_000L,
    /** Retries allowed after a timeout failure before the download stays FAILED. */
    val maxAttempts: Int = 3,
    /** Suffix of the per-download checkpoint sidecar files in the pack directory. */
    val checkpointFileSuffix: String = ".download.json",
) {
    init {
        require(maxTilesPerDownload > 0) { "maxTilesPerDownload must be positive" }
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(checkpointFileSuffix.isNotBlank() && !checkpointFileSuffix.contains("/")) {
            "Invalid checkpoint file suffix"
        }
    }
}

/**
 * What a provider covers. [coveredBounds] returns the part of [area] the
 * provider actually has tiles for, or null when nothing is covered. The
 * default covers everything; a real tile provider supplies its own.
 */
fun interface MapCoverage {
    fun coveredBounds(area: MapDownloadArea): GeoBounds?

    companion object {
        val FULL: MapCoverage = MapCoverage { it.boundingBox() }
    }
}

/**
 * Why a managed download failed or was refused. Codes mirror the Locus
 * explicit error returns (RETURN_ERROR_DOWNLOAD_LIMIT /
 * RETURN_ERROR_SAVING / RETURN_ERROR_DOWNLOAD) for the three cases Locus
 * names, extended with HuntingDog's own refusal reasons.
 */
enum class MapDownloadError(val code: Int) {
    NONE(0),
    DOWNLOAD_LIMIT(1),
    SAVING(2),
    DOWNLOAD(3),
    AREA_TOO_LARGE(4),
    OUT_OF_COVERAGE(5),
    AREA_INVALID(6),
    NOT_ENOUGH_SPACE(7),
    CANCELLED(8),
}

/** Service-level state of one managed download. */
enum class MapDownloadState {
    QUEUED,
    DOWNLOADING,
    /** User-paused with continue-later (Locus `allowContinueLater`). */
    PAUSED,
    /** Paused at the provider's daily limit; resumes next day. */
    PAUSED_LIMIT,
    COMPLETE,
    FAILED,
    CANCELLED,
}

/**
 * Durable resume record for one managed download, written as
 * `<packId>.download.json` next to the pack files. The queue is in-memory;
 * this file is what makes a download resumable across process death. The
 * download covers the effective bounding box only — the selection polygon
 * itself is a UI concern and is not persisted.
 */
@Serializable
data class MapDownloadCheckpoint(
    val packId: String,
    val providerId: String,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val minZoom: Int,
    val maxZoom: Int,
    val totalTiles: Long,
    val targetFileName: String,
    val downloadedTiles: Long = 0L,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val dailyTileLimit: Long? = null,
    val state: MapDownloadState = MapDownloadState.QUEUED,
    val attempts: Int = 0,
    /** Earliest epoch ms a limit-paused download may resume (next UTC midnight). */
    val resumeNotBeforeMs: Long = 0L,
    /** True when partial coverage reduced the requested area. */
    val reduced: Boolean = false,
) {
    fun bounds(): GeoBounds = GeoBounds(minLat, maxLat, minLon, maxLon)
}

/** Result of the area/zoom planning step, before anything is queued. */
data class AreaValidation(
    val requested: MapDownloadArea,
    val effectiveBounds: GeoBounds?,
    val tileCount: Long,
    val reduced: Boolean,
    val error: MapDownloadError,
    val refusalReason: String?,
)

/** Explicit return of [MapDownloadService.startDownload]. */
sealed interface MapDownloadOutcome {
    data class Accepted(val checkpoint: MapDownloadCheckpoint) : MapDownloadOutcome
    data class Refused(val error: MapDownloadError, val detail: String) : MapDownloadOutcome
}

/** Result of [MapDownloadService.reportTileProgress]. */
sealed interface ProgressReport {
    data class Continuing(val progress: Progress) : ProgressReport
    data class PausedForLimit(val checkpoint: MapDownloadCheckpoint) : ProgressReport
}

/** Whether a limit-paused download may resume now, and if not, when. */
data class LimitResume(val allowed: Boolean, val resumeNotBeforeMs: Long)

/** Fires synchronously on the mutating thread, like [StorageCallback]. */
fun interface MapDownloadListener {
    fun onDownloadChanged(checkpoint: MapDownloadCheckpoint)
}

/**
 * Managed map downloads, built on [PackDownloadQueue].
 *
 * Flow: [validateArea] (draw-the-area + too-big refusal + coverage
 * reduction) → [startDownload] (daily-budget check, queue entry, checkpoint)
 * → [beginDownload] → [reportTileProgress] (budget pause, checkpoint
 * updates) → [complete] / [fail] / [pause] / [cancel]. A failed download
 * retries with [retryAfterTimeout] up to [MapDownloadConfig.maxAttempts]
 * times; a limit-paused download resumes with [resume] once the clock
 * passes its [MapDownloadCheckpoint.resumeNotBeforeMs].
 *
 * The daily budget is keyed by UTC day, so "continue downloading next day"
 * means the next UTC midnight (see [nextResumeMs]). Day boundaries in
 * local time are follow-up. The usage ledger is persisted as
 * `download-usage.json` in the pack directory; entries for past days are
 * pruned on load.
 *
 * Pure Kotlin except for [File] I/O against the pack directory — no Android
 * APIs — so the whole service is unit-testable with an injectable [clock].
 */
class MapDownloadService(
    private val queue: PackDownloadQueue,
    private val directory: File,
    private val config: MapDownloadConfig = MapDownloadConfig(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val coverage: MapCoverage = MapCoverage.FULL,
) {
    private val lock = Any()
    private val checkpoints = LinkedHashMap<String, MapDownloadCheckpoint>()
    private val usage = LinkedHashMap<String, Long>()
    private val listeners = LinkedHashMap<Int, MapDownloadListener>()
    private var nextSlot = 1
    private val json = Json { ignoreUnknownKeys = true }

    init {
        check(directory.isDirectory || directory.mkdirs()) { "Could not create pack directory" }
        loadUsage()
        loadCheckpoints()
    }

    /** Registers [listener]; returns a slot id for [unsubscribe]. */
    fun subscribe(listener: MapDownloadListener): Int = synchronized(lock) {
        val slot = nextSlot++
        listeners[slot] = listener
        slot
    }

    /** Unregisters the listener installed by [subscribe]. */
    fun unsubscribe(slot: Int) {
        synchronized(lock) { listeners.remove(slot) }
    }

    private fun emit(checkpoint: MapDownloadCheckpoint) {
        val snapshot = synchronized(lock) { listeners.values.toList() }
        snapshot.forEach { it.onDownloadChanged(checkpoint) }
    }

    /**
     * The planning step: validates the drawn area, reduces it to the covered
     * part, and counts the tiles. Refuses (never throws for a bad area) with
     * [MapDownloadError.AREA_INVALID] for a malformed area or zoom range,
     * [MapDownloadError.OUT_OF_COVERAGE] when nothing is covered, and
     * [MapDownloadError.AREA_TOO_LARGE] when the tile count exceeds
     * [MapDownloadConfig.maxTilesPerDownload] — "select a smaller area or
     * zoom in".
     */
    fun validateArea(
        area: MapDownloadArea,
        minZoom: Int,
        maxZoom: Int,
        provider: MapDownloadProvider,
    ): AreaValidation {
        val bounds = try {
            area.boundingBox()
        } catch (e: IllegalArgumentException) {
            return AreaValidation(area, null, 0, false, MapDownloadError.AREA_INVALID, "Invalid download area: ${e.message}")
        }
        val covered = coverage.coveredBounds(area)
            ?: return AreaValidation(area, null, 0, false, MapDownloadError.OUT_OF_COVERAGE,
                "Selected area is outside ${provider.displayName} coverage")
        val reduced = covered != bounds
        val tiles = try {
            TileEstimate.tileCount(covered, minZoom, maxZoom)
        } catch (e: IllegalArgumentException) {
            return AreaValidation(area, null, 0, false, MapDownloadError.AREA_INVALID, "Invalid zoom range: ${e.message}")
        }
        if (tiles > config.maxTilesPerDownload) {
            return AreaValidation(area, covered, tiles, reduced, MapDownloadError.AREA_TOO_LARGE,
                "Area too large: $tiles tiles exceeds the ${config.maxTilesPerDownload}-tile limit — select a smaller area or zoom in")
        }
        return AreaValidation(area, covered, tiles, reduced, MapDownloadError.NONE, null)
    }

    /**
     * Starts a managed download. Validates the area first, then refuses with
     * [MapDownloadError.DOWNLOAD_LIMIT] only when today's budget for the
     * provider is already exhausted — a download that outruns the remaining
     * budget starts anyway and pauses at the boundary in
     * [reportTileProgress], Locus-style, instead of failing. The queue's
     * free-space gate still applies ([MapDownloadError.NOT_ENOUGH_SPACE]).
     * A checkpoint-write failure refuses with [MapDownloadError.SAVING] and
     * leaves no queue entry behind.
     */
    fun startDownload(
        packId: String,
        area: MapDownloadArea,
        minZoom: Int,
        maxZoom: Int,
        provider: MapDownloadProvider,
        totalBytes: Long,
        format: MapPackFormat = MapPackFormat.MBTILES,
    ): MapDownloadOutcome {
        require(packId.isNotBlank() && !packId.contains("/") && !packId.contains("\\")) { "Invalid pack id" }
        require(totalBytes >= 0) { "totalBytes must not be negative" }
        val validation = validateArea(area, minZoom, maxZoom, provider)
        if (validation.error != MapDownloadError.NONE) {
            return MapDownloadOutcome.Refused(validation.error, validation.refusalReason ?: validation.error.name)
        }
        val bounds = validation.effectiveBounds
            ?: return MapDownloadOutcome.Refused(MapDownloadError.AREA_INVALID, "No effective bounds")
        val remaining = remainingToday(provider)
        if (remaining != null && remaining <= 0L) {
            return MapDownloadOutcome.Refused(MapDownloadError.DOWNLOAD_LIMIT,
                "Daily download limit for ${provider.displayName} reached — continue downloading next day")
        }
        val checkpoint = MapDownloadCheckpoint(
            packId = packId,
            providerId = provider.id,
            minLat = bounds.minLat, maxLat = bounds.maxLat,
            minLon = bounds.minLon, maxLon = bounds.maxLon,
            minZoom = minZoom, maxZoom = maxZoom,
            totalTiles = validation.tileCount,
            targetFileName = "$packId.${format.name.lowercase()}",
            totalBytes = totalBytes,
            dailyTileLimit = provider.dailyTileLimit,
            reduced = validation.reduced,
        )
        if (!queue.startDownload(packId, totalBytes)) {
            return MapDownloadOutcome.Refused(MapDownloadError.NOT_ENOUGH_SPACE, "Not enough free space for this download")
        }
        val saved = synchronized(lock) {
            checkpoints[packId] = checkpoint
            writeCheckpoint(checkpoint)
        }
        if (!saved) {
            queue.cancel(packId)
            synchronized(lock) { checkpoints.remove(packId) }
            return MapDownloadOutcome.Refused(MapDownloadError.SAVING, "Could not save the download checkpoint")
        }
        emit(checkpoint)
        return MapDownloadOutcome.Accepted(checkpoint)
    }

    /** Marks a QUEUED download as actively downloading. Returns false when not queued. */
    fun beginDownload(packId: String): Boolean {
        if (!queue.beginDownload(packId)) return false
        return updateCheckpoint(packId) { it.copy(state = MapDownloadState.DOWNLOADING) } != null
    }

    /**
     * Reports downloaded tiles/bytes from the transport. Counts only newly
     * downloaded tiles against today's provider budget, updates the
     * checkpoint and the queue progress, and — when the day's budget is
     * consumed before the download finishes — pauses the download with
     * [ProgressReport.PausedForLimit] and a [MapDownloadCheckpoint.resumeNotBeforeMs]
     * of next UTC midnight. Returns null when the download is unknown or not
     * in a state that accepts progress (paused, failed, complete).
     */
    fun reportTileProgress(packId: String, downloadedTiles: Long, downloadedBytes: Long): ProgressReport? {
        require(downloadedTiles >= 0) { "downloadedTiles must not be negative" }
        require(downloadedBytes >= 0) { "downloadedBytes must not be negative" }
        val now = clock()
        val result: ProgressReport? = synchronized(lock) {
            val current = checkpoints[packId] ?: return null
            if (current.state != MapDownloadState.DOWNLOADING && current.state != MapDownloadState.QUEUED) return null
            val newTiles = (downloadedTiles - current.downloadedTiles).coerceAtLeast(0L)
            if (newTiles > 0) addUsage(current.providerId, newTiles, now)
            val limit = current.dailyTileLimit
            val paused = limit != null &&
                usedToday(current.providerId, now) >= limit &&
                downloadedTiles < current.totalTiles
            val next = current.copy(
                downloadedTiles = downloadedTiles.coerceAtMost(current.totalTiles),
                downloadedBytes = downloadedBytes.coerceAtMost(current.totalBytes),
                state = if (paused) MapDownloadState.PAUSED_LIMIT else current.state,
                resumeNotBeforeMs = if (paused) nextDayStartMs(now) else current.resumeNotBeforeMs,
            )
            checkpoints[packId] = next
            writeCheckpoint(next)
            queue.reportProgress(packId, next.downloadedBytes)
            if (paused) ProgressReport.PausedForLimit(next) else ProgressReport.Continuing(Progress(next.downloadedBytes, next.totalBytes))
        }
        if (result is ProgressReport.PausedForLimit) emit(result.checkpoint)
        return result
    }

    /**
     * User pause with continue-later. The queue has no pause state, so this
     * is service-level only: the queue entry stays as-is and the transport
     * stops moving bytes; [resume] restarts it. Returns false when the
     * download is not downloading or queued.
     */
    fun pause(packId: String): Boolean {
        val current = synchronized(lock) { checkpoints[packId] } ?: return false
        if (current.state != MapDownloadState.DOWNLOADING && current.state != MapDownloadState.QUEUED) return false
        return updateCheckpoint(packId) { it.copy(state = MapDownloadState.PAUSED) } != null
    }

    /**
     * Resumes a paused download from its checkpoint — the transport restarts
     * from [MapDownloadCheckpoint.downloadedTiles], not from zero. A
     * limit-paused download resumes only once the clock passes its
     * [MapDownloadCheckpoint.resumeNotBeforeMs] (next day). When the queue
     * lost the entry (process restart — the queue is in-memory, the
     * checkpoint is the durable record) the download is re-queued first,
     * subject to the queue's free-space gate. Returns null when the download
     * is unknown, not paused, still limit-gated, or cannot be re-queued.
     */
    fun resume(packId: String): MapDownloadCheckpoint? {
        val now = clock()
        val current = synchronized(lock) { checkpoints[packId] } ?: return null
        when (current.state) {
            MapDownloadState.PAUSED_LIMIT -> if (now < current.resumeNotBeforeMs) return null
            MapDownloadState.PAUSED -> Unit
            else -> return null
        }
        var queueStatus = queue.status(packId)
        if (queueStatus == null) {
            if (!queue.startDownload(packId, current.totalBytes)) return null
            queueStatus = queue.status(packId)
        }
        if (queueStatus == PackDownloadStatus.FAILED || queueStatus == PackDownloadStatus.CANCELLED ||
            queueStatus == PackDownloadStatus.DONE
        ) return null
        if (queueStatus == PackDownloadStatus.QUEUED) queue.beginDownload(packId)
        return updateCheckpoint(packId) { it.copy(state = MapDownloadState.DOWNLOADING, resumeNotBeforeMs = 0L) }
    }

    /** Whether a limit-paused download may resume now, and if not, when. Null when unknown. */
    fun resumeAfterLimit(packId: String): LimitResume? {
        val current = synchronized(lock) { checkpoints[packId] } ?: return null
        if (current.state != MapDownloadState.PAUSED_LIMIT) {
            return LimitResume(allowed = true, resumeNotBeforeMs = current.resumeNotBeforeMs)
        }
        val now = clock()
        return LimitResume(allowed = now >= current.resumeNotBeforeMs, resumeNotBeforeMs = current.resumeNotBeforeMs)
    }

    /**
     * Marks a download FAILED with an explicit error, mirroring the queue's
     * [PackDownloadQueue.fail]. Returns false when the download is not
     * queued or downloading.
     */
    fun fail(packId: String, error: MapDownloadError): Boolean {
        require(error != MapDownloadError.NONE) { "fail requires a non-NONE error" }
        val queueError = when (error) {
            MapDownloadError.DOWNLOAD -> PackDownloadError.NETWORK
            MapDownloadError.SAVING -> PackDownloadError.IO
            MapDownloadError.AREA_TOO_LARGE, MapDownloadError.OUT_OF_COVERAGE,
            MapDownloadError.AREA_INVALID -> PackDownloadError.INVALID_PACK
            else -> PackDownloadError.IO
        }
        if (!queue.fail(packId, queueError)) return false
        return updateCheckpoint(packId) { it.copy(state = MapDownloadState.FAILED) } != null
    }

    /**
     * Timeout-retry: re-queues a FAILED download from its checkpoint, up to
     * [MapDownloadConfig.maxAttempts] retries. The queue's retry resets its
     * own byte progress to zero; the checkpoint keeps the downloaded tile
     * offset, and the next [reportTileProgress] re-reports it. Returns false
     * when the download is not FAILED or the retries are exhausted.
     */
    fun retryAfterTimeout(packId: String): Boolean {
        val current = synchronized(lock) { checkpoints[packId] } ?: return false
        if (current.state != MapDownloadState.FAILED) return false
        if (current.attempts >= config.maxAttempts) return false
        if (!queue.retryDownload(packId)) return false
        return updateCheckpoint(packId) { it.copy(state = MapDownloadState.QUEUED, attempts = it.attempts + 1) } != null
    }

    /**
     * Marks a download complete. The checkpoint is deleted — the pack file
     * is now the manager's concern (register it with
     * [OfflineMapPackManager.register]). Returns false when the download is
     * not downloading.
     */
    fun complete(packId: String): Boolean {
        if (!queue.complete(packId)) return false
        synchronized(lock) { checkpoints.remove(packId) }
        deleteCheckpointFile(packId)
        return true
    }

    /** Cancels a download and deletes its checkpoint. True when anything was cancelled. */
    fun cancel(packId: String): Boolean {
        val removedQueue = queue.cancel(packId)
        val hadCheckpoint = synchronized(lock) { checkpoints.remove(packId) != null }
        deleteCheckpointFile(packId)
        return removedQueue || hadCheckpoint
    }

    /**
     * Drops a checkpoint without touching the queue. For
     * [OfflineMapPackManager.remove] follow-up: removing an installed pack
     * should also drop a stale checkpoint for the same id.
     */
    fun discardCheckpoint(packId: String): Boolean {
        val removed = synchronized(lock) { checkpoints.remove(packId) != null }
        deleteCheckpointFile(packId)
        return removed
    }

    fun checkpoint(packId: String): MapDownloadCheckpoint? = synchronized(lock) { checkpoints[packId] }
    fun checkpoints(): List<MapDownloadCheckpoint> = synchronized(lock) { checkpoints.values.toList() }

    /** Tiles the provider has used today (UTC day). */
    fun usedToday(providerId: String): Long = synchronized(lock) { usedToday(providerId, clock()) }

    /** Tiles left in the provider's daily budget today, or null when uncapped. */
    fun remainingToday(provider: MapDownloadProvider): Long? {
        val limit = provider.dailyTileLimit ?: return null
        return (limit - usedToday(provider.id)).coerceAtLeast(0L)
    }

    /** Start of the next UTC day — when a limit-paused download may resume. */
    fun nextResumeMs(): Long = nextDayStartMs(clock())

    private fun updateCheckpoint(
        packId: String,
        transform: (MapDownloadCheckpoint) -> MapDownloadCheckpoint,
    ): MapDownloadCheckpoint? {
        // Checkpoint writes after creation are best-effort: a failed write
        // leaves the in-memory state live and the on-disk record stale-but-
        // safe — a resume restarts from the last saved offset, never past it.
        val updated: MapDownloadCheckpoint? = synchronized(lock) {
            val current = checkpoints[packId] ?: return null
            val next = transform(current)
            checkpoints[packId] = next
            writeCheckpoint(next)
            next
        }
        if (updated != null) emit(updated)
        return updated
    }

    private fun checkpointFileName(packId: String): String = "$packId${config.checkpointFileSuffix}"

    private fun writeCheckpoint(checkpoint: MapDownloadCheckpoint): Boolean = runCatching {
        val file = File(directory, checkpointFileName(checkpoint.packId))
        val staging = File(directory, "${checkpointFileName(checkpoint.packId)}.pending")
        try {
            staging.outputStream().use { out ->
                out.write(json.encodeToString(checkpoint).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
        true
    }.getOrDefault(false)

    private fun deleteCheckpointFile(packId: String) {
        runCatching { File(directory, checkpointFileName(packId)).delete() }
    }

    private fun loadCheckpoints() {
        directory.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(config.checkpointFileSuffix) }
            .sortedBy { it.name }
            .forEach { file ->
                runCatching { json.decodeFromString<MapDownloadCheckpoint>(file.readText()) }.getOrNull()
                    ?.takeIf { it.packId.isNotBlank() }
                    ?.let { checkpoints[it.packId] = it }
            }
    }

    private fun usageKey(providerId: String, nowMs: Long): String = "$providerId|${dayIndex(nowMs)}"

    private fun usedToday(providerId: String, nowMs: Long): Long = usage[usageKey(providerId, nowMs)] ?: 0L

    private fun addUsage(providerId: String, tiles: Long, nowMs: Long) {
        val key = usageKey(providerId, nowMs)
        usage[key] = (usage[key] ?: 0L) + tiles
        saveUsage()
    }

    private fun loadUsage() {
        val file = File(directory, USAGE_FILE_NAME)
        if (!file.isFile) return
        runCatching { json.decodeFromString<Map<String, Long>>(file.readText()) }.getOrNull()?.let { loaded ->
            usage.putAll(loaded)
            // Past days never matter again — the limit is daily. Prune so
            // the ledger stays one key per provider.
            val todayIndex = dayIndex(clock()).toString()
            usage.keys.removeAll { it.substringAfterLast("|", "") != todayIndex }
        }
    }

    private fun saveUsage() {
        runCatching {
            val file = File(directory, USAGE_FILE_NAME)
            val staging = File(directory, "$USAGE_FILE_NAME.pending")
            try {
                staging.outputStream().use { out ->
                    out.write(json.encodeToString(usage).toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                staging.delete()
            }
        }
    }

    companion object {
        const val DAY_MS = 86_400_000L
        const val USAGE_FILE_NAME = "download-usage.json"

        /** UTC day index for [nowMs]. */
        fun dayIndex(nowMs: Long): Long = Math.floorDiv(nowMs, DAY_MS)

        /** Start of the next UTC day after [nowMs]. */
        fun nextDayStartMs(nowMs: Long): Long = (dayIndex(nowMs) + 1) * DAY_MS
    }
}
