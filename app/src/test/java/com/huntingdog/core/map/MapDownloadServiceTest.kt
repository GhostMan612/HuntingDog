// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MapDownloadServiceTest {
    // 2026-12-08T00:00:00Z — exactly UTC midnight, so next-day math is exact.
    private var nowMs = 1_765_152_000_000L
    private val directory = Files.createTempDirectory("map-download-test").toFile()
    private var freeSpace = Long.MAX_VALUE

    private val bounds = GeoBounds(46.0, 47.0, -95.0, -94.0)
    private val minZoom = 0
    private val maxZoom = 14
    private val totalTiles = TileEstimate.tileCount(bounds, minZoom, maxZoom)

    private fun service(
        config: MapDownloadConfig = MapDownloadConfig(),
        coverage: MapCoverage = MapCoverage.FULL,
        queue: PackDownloadQueue = PackDownloadQueue(directory) { freeSpace },
    ): Pair<MapDownloadService, PackDownloadQueue> {
        val svc = MapDownloadService(queue, directory, config, { nowMs }, coverage)
        return svc to queue
    }

    private fun provider(limit: Long? = null) = MapDownloadProvider("test-tiles", "Test Tiles", limit)

    private fun startOk(svc: MapDownloadService, packId: String = "pack-1", prov: MapDownloadProvider = provider()): MapDownloadCheckpoint {
        val outcome = svc.startDownload(packId, MapDownloadArea.Bounds(bounds), minZoom, maxZoom, prov, totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Accepted)
        return (outcome as MapDownloadOutcome.Accepted).checkpoint
    }

    @After fun clean() { directory.deleteRecursively() }

    @Test fun boundsAreaValidatedWithTileCount() {
        val (svc) = service()
        val validation = svc.validateArea(MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.NONE, validation.error)
        assertEquals(totalTiles, validation.tileCount)
        assertEquals(bounds, validation.effectiveBounds)
        assertFalse(validation.reduced)
        assertNull(validation.refusalReason)
    }

    @Test fun polygonAreaUsesBoundingBox() {
        val (svc) = service()
        val polygon = MapDownloadArea.Polygon(
            listOf(GeoCoordinate(46.0, -95.0), GeoCoordinate(47.0, -95.0), GeoCoordinate(46.5, -94.0))
        )
        val validation = svc.validateArea(polygon, minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.NONE, validation.error)
        assertEquals(bounds, validation.effectiveBounds)
        assertEquals(totalTiles, validation.tileCount)
    }

    @Test fun polygonNeedsThreeDistinctPoints() {
        val (svc) = service()
        val twoPoints = MapDownloadArea.Polygon(listOf(GeoCoordinate(46.0, -95.0), GeoCoordinate(47.0, -94.0)))
        assertEquals(MapDownloadError.AREA_INVALID, svc.validateArea(twoPoints, minZoom, maxZoom, provider()).error)
        val duplicate = MapDownloadArea.Polygon(
            listOf(GeoCoordinate(46.0, -95.0), GeoCoordinate(47.0, -95.0), GeoCoordinate(46.0, -95.0))
        )
        assertEquals(MapDownloadError.AREA_INVALID, svc.validateArea(duplicate, minZoom, maxZoom, provider()).error)
    }

    @Test fun antimeridianPolygonBoundingBox() {
        val (svc) = service()
        val polygon = MapDownloadArea.Polygon(
            listOf(GeoCoordinate(0.0, 179.0), GeoCoordinate(0.0, -179.0), GeoCoordinate(1.0, 180.0))
        )
        val validation = svc.validateArea(polygon, minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.NONE, validation.error)
        assertEquals(GeoBounds(0.0, 1.0, 180.0, -179.0), validation.effectiveBounds)
    }

    @Test fun tooBigAreaRefusedAtBoundary() {
        val (refusing) = service(MapDownloadConfig(maxTilesPerDownload = totalTiles - 1))
        val refused = refusing.validateArea(MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.AREA_TOO_LARGE, refused.error)
        assertEquals(totalTiles, refused.tileCount)
        assertTrue(refused.refusalReason!!.contains("too large"))
        val (accepting) = service(MapDownloadConfig(maxTilesPerDownload = totalTiles))
        assertEquals(MapDownloadError.NONE, accepting.validateArea(MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider()).error)
    }

    @Test fun invalidZoomRangeRefused() {
        val (svc) = service()
        assertEquals(MapDownloadError.AREA_INVALID, svc.validateArea(MapDownloadArea.Bounds(bounds), 5, 3, provider()).error)
        assertEquals(MapDownloadError.AREA_INVALID, svc.validateArea(MapDownloadArea.Bounds(bounds), 0, 23, provider()).error)
    }

    @Test fun startDownloadAcceptsAndWritesCheckpoint() {
        val (svc, queue) = service()
        val checkpoint = startOk(svc)
        assertEquals("pack-1", checkpoint.packId)
        assertEquals("test-tiles", checkpoint.providerId)
        assertEquals(totalTiles, checkpoint.totalTiles)
        assertEquals("pack-1.mbtiles", checkpoint.targetFileName)
        assertEquals(MapDownloadState.QUEUED, checkpoint.state)
        assertEquals(PackDownloadStatus.QUEUED, queue.status("pack-1"))
        assertTrue(File(directory, "pack-1.download.json").isFile)
        assertEquals(checkpoint, svc.checkpoint("pack-1"))
    }

    @Test fun startDownloadRefusedWhenBudgetExhausted() {
        val (svc, queue) = service()
        val outcome = svc.startDownload("pack-1", MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider(0L), totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Refused)
        assertEquals(MapDownloadError.DOWNLOAD_LIMIT, (outcome as MapDownloadOutcome.Refused).error)
        assertNull(queue.status("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
    }

    @Test fun dailyLimitPausesAndResumesNextDay() {
        val limit = totalTiles / 2
        assertTrue(limit >= 2 && limit < totalTiles)
        val (svc, queue) = service()
        val prov = provider(limit)
        startOk(svc, prov = prov)
        assertTrue(svc.beginDownload("pack-1"))
        val paused = svc.reportTileProgress("pack-1", limit, limit * 100L)
        assertTrue(paused is ProgressReport.PausedForLimit)
        val pausedCheckpoint = (paused as ProgressReport.PausedForLimit).checkpoint
        assertEquals(MapDownloadState.PAUSED_LIMIT, pausedCheckpoint.state)
        assertEquals(nowMs + MapDownloadService.DAY_MS, pausedCheckpoint.resumeNotBeforeMs)
        assertEquals(nowMs + MapDownloadService.DAY_MS, svc.nextResumeMs())
        assertNull(svc.resume("pack-1"))
        val gated = svc.resumeAfterLimit("pack-1")!!
        assertFalse(gated.allowed)
        assertEquals(nowMs + MapDownloadService.DAY_MS, gated.resumeNotBeforeMs)
        nowMs += MapDownloadService.DAY_MS
        assertTrue(svc.resumeAfterLimit("pack-1")!!.allowed)
        val resumed = svc.resume("pack-1")!!
        assertEquals(MapDownloadState.DOWNLOADING, resumed.state)
        assertEquals(0L, resumed.resumeNotBeforeMs)
        val continuing = svc.reportTileProgress("pack-1", totalTiles, totalTiles * 100L)
        assertTrue(continuing is ProgressReport.Continuing)
        assertEquals(100, (continuing as ProgressReport.Continuing).progress.percent())
        assertTrue(svc.complete("pack-1"))
        assertEquals(PackDownloadStatus.DONE, queue.status("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
        assertFalse(File(directory, "pack-1.download.json").exists())
    }

    @Test fun secondDownloadRefusedWhileBudgetExhausted() {
        val limit = totalTiles / 2
        val (svc) = service()
        val prov = provider(limit)
        startOk(svc, prov = prov)
        svc.reportTileProgress("pack-1", limit, limit * 100L)
        assertEquals(0L, svc.remainingToday(prov))
        val outcome = svc.startDownload("pack-2", MapDownloadArea.Bounds(bounds), minZoom, maxZoom, prov, totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Refused)
        assertEquals(MapDownloadError.DOWNLOAD_LIMIT, (outcome as MapDownloadOutcome.Refused).error)
    }

    @Test fun unlimitedProviderNeverPauses() {
        val (svc) = service()
        startOk(svc)
        assertTrue(svc.beginDownload("pack-1"))
        val report = svc.reportTileProgress("pack-1", totalTiles, totalTiles * 100L)
        assertTrue(report is ProgressReport.Continuing)
        assertEquals(MapDownloadState.DOWNLOADING, svc.checkpoint("pack-1")!!.state)
    }

    @Test fun partialCoverageReducesArea() {
        val covered = GeoBounds(46.0, 46.5, -95.0, -94.5)
        val (svc) = service(coverage = MapCoverage { covered })
        val validation = svc.validateArea(MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.NONE, validation.error)
        assertTrue(validation.reduced)
        assertEquals(covered, validation.effectiveBounds)
        assertEquals(TileEstimate.tileCount(covered, minZoom, maxZoom), validation.tileCount)
        val checkpoint = startOk(svc)
        assertTrue(checkpoint.reduced)
        assertEquals(covered, checkpoint.bounds())
    }

    @Test fun outOfCoverageRejected() {
        val (svc, queue) = service(coverage = MapCoverage { null })
        val validation = svc.validateArea(MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider())
        assertEquals(MapDownloadError.OUT_OF_COVERAGE, validation.error)
        val outcome = svc.startDownload("pack-1", MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider(), totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Refused)
        assertEquals(MapDownloadError.OUT_OF_COVERAGE, (outcome as MapDownloadOutcome.Refused).error)
        assertNull(queue.status("pack-1"))
    }

    @Test fun spaceGateRefused() {
        freeSpace = 100L
        val (svc, queue) = service()
        val outcome = svc.startDownload("pack-1", MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider(), totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Refused)
        assertEquals(MapDownloadError.NOT_ENOUGH_SPACE, (outcome as MapDownloadOutcome.Refused).error)
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, queue.error("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
    }

    @Test fun resumeLoadsCheckpointFromDisk() {
        val (svc) = service()
        startOk(svc)
        assertTrue(svc.pause("pack-1"))
        val queue2 = PackDownloadQueue(directory) { Long.MAX_VALUE }
        val svc2 = MapDownloadService(queue2, directory, MapDownloadConfig(), { nowMs }, MapCoverage.FULL)
        val loaded = svc2.checkpoint("pack-1")
        assertNotNull(loaded)
        assertEquals(MapDownloadState.PAUSED, loaded!!.state)
        assertEquals(totalTiles, loaded.totalTiles)
        val resumed = svc2.resume("pack-1")!!
        assertEquals(MapDownloadState.DOWNLOADING, resumed.state)
        assertEquals(PackDownloadStatus.DOWNLOADING, queue2.status("pack-1"))
        assertEquals(0L, resumed.downloadedTiles)
    }

    @Test fun pauseAndResume() {
        val (svc) = service()
        startOk(svc)
        assertTrue(svc.beginDownload("pack-1"))
        assertTrue(svc.pause("pack-1"))
        assertEquals(MapDownloadState.PAUSED, svc.checkpoint("pack-1")!!.state)
        assertNull(svc.reportTileProgress("pack-1", 10L, 1_000L))
        val resumed = svc.resume("pack-1")!!
        assertEquals(MapDownloadState.DOWNLOADING, resumed.state)
        assertTrue(svc.reportTileProgress("pack-1", 10L, 1_000L) is ProgressReport.Continuing)
    }

    @Test fun timeoutRetryAndExhaustion() {
        val (svc, queue) = service(MapDownloadConfig(maxAttempts = 2))
        startOk(svc)
        assertTrue(svc.beginDownload("pack-1"))
        assertFalse(svc.retryAfterTimeout("pack-1"))
        assertTrue(svc.fail("pack-1", MapDownloadError.DOWNLOAD))
        assertEquals(PackDownloadStatus.FAILED, queue.status("pack-1"))
        assertEquals(PackDownloadError.NETWORK, queue.error("pack-1"))
        assertEquals(MapDownloadState.FAILED, svc.checkpoint("pack-1")!!.state)
        assertTrue(svc.retryAfterTimeout("pack-1"))
        assertEquals(1, svc.checkpoint("pack-1")!!.attempts)
        assertEquals(PackDownloadStatus.QUEUED, queue.status("pack-1"))
        assertTrue(svc.beginDownload("pack-1"))
        assertTrue(svc.fail("pack-1", MapDownloadError.DOWNLOAD))
        assertTrue(svc.retryAfterTimeout("pack-1"))
        assertEquals(2, svc.checkpoint("pack-1")!!.attempts)
        assertTrue(svc.beginDownload("pack-1"))
        assertTrue(svc.fail("pack-1", MapDownloadError.DOWNLOAD))
        assertFalse(svc.retryAfterTimeout("pack-1"))
        assertEquals(MapDownloadState.FAILED, svc.checkpoint("pack-1")!!.state)
    }

    @Test fun cancelDeletesCheckpoint() {
        val (svc, queue) = service()
        startOk(svc)
        assertTrue(svc.cancel("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
        assertFalse(File(directory, "pack-1.download.json").exists())
        assertNull(queue.status("pack-1"))
        assertFalse(svc.cancel("pack-1"))
    }

    @Test fun completeDeletesCheckpoint() {
        val (svc, queue) = service()
        startOk(svc)
        assertTrue(svc.beginDownload("pack-1"))
        assertTrue(svc.reportTileProgress("pack-1", totalTiles, totalTiles * 100L) is ProgressReport.Continuing)
        assertTrue(svc.complete("pack-1"))
        assertEquals(PackDownloadStatus.DONE, queue.status("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
        assertFalse(File(directory, "pack-1.download.json").exists())
    }

    @Test fun usagePersistsAcrossInstances() {
        val prov = provider(1_000L)
        val (svc) = service()
        startOk(svc, prov = prov)
        svc.reportTileProgress("pack-1", 60L, 6_000L)
        assertEquals(60L, svc.usedToday("test-tiles"))
        assertEquals(940L, svc.remainingToday(prov))
        assertTrue(File(directory, MapDownloadService.USAGE_FILE_NAME).isFile)
        val queue2 = PackDownloadQueue(directory) { Long.MAX_VALUE }
        val svc2 = MapDownloadService(queue2, directory, MapDownloadConfig(), { nowMs }, MapCoverage.FULL)
        assertEquals(60L, svc2.usedToday("test-tiles"))
        assertEquals(940L, svc2.remainingToday(prov))
    }

    @Test fun listenerSeesLimitPause() {
        val limit = totalTiles / 2
        val (svc) = service()
        val seen = mutableListOf<MapDownloadCheckpoint>()
        svc.subscribe(MapDownloadListener { seen += it })
        startOk(svc, prov = provider(limit))
        svc.beginDownload("pack-1")
        svc.reportTileProgress("pack-1", limit, limit * 100L)
        assertEquals(
            listOf(MapDownloadState.QUEUED, MapDownloadState.DOWNLOADING, MapDownloadState.PAUSED_LIMIT),
            seen.map { it.state },
        )
    }

    @Test fun startDownloadRefusedTooBigLeavesNoQueueEntry() {
        val (svc, queue) = service(MapDownloadConfig(maxTilesPerDownload = totalTiles - 1))
        val outcome = svc.startDownload("pack-1", MapDownloadArea.Bounds(bounds), minZoom, maxZoom, provider(), totalTiles * 100L)
        assertTrue(outcome is MapDownloadOutcome.Refused)
        assertEquals(MapDownloadError.AREA_TOO_LARGE, (outcome as MapDownloadOutcome.Refused).error)
        assertNull(queue.status("pack-1"))
        assertNull(svc.checkpoint("pack-1"))
        assertFalse(File(directory, "pack-1.download.json").exists())
    }
}
