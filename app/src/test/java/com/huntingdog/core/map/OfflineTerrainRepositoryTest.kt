// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class OfflineTerrainRepositoryTest {
    private val directory = Files.createTempDirectory("terrain-repo-test").toFile()
    private var freeSpace = 10_000_000L
    private fun repo() = OfflineTerrainRepository(directory) { freeSpace }

    private val idA = "a".repeat(64)
    private val idB = "b".repeat(64)

    /** One-tile world region at zoom 0: the single zoom-0 tile covers everything. */
    private fun region(id: String, tileCount: Long = 1) = OfflineTerrainRegion(
        id = id, name = "Test region", minLat = -85.05112878, maxLat = 85.05112878,
        minLon = -180.0, maxLon = 180.0, minZoom = 0, maxZoom = 0,
        tileCount = tileCount, totalBytes = 1_000, downloadedAtEpochMs = 1_700_000_000_000L,
        source = "test"
    )

    private fun worldTile(value: Short = 250) =
        TerrainTile(0, 0, 0, 2, 2, shortArrayOf(value, value, value, value))

    /** Drives a full happy-path install of [region] through the queue + tile store. */
    private fun install(r: OfflineTerrainRepository, manifest: OfflineTerrainRegion, tileValue: Short = 250) {
        assertTrue(r.beginReplace(manifest, manifest.totalBytes))
        assertTrue(r.downloadQueue.beginDownload(manifest.id))
        r.tileStore.writeTile(worldTile(tileValue))
        r.downloadQueue.reportProgress(manifest.id, manifest.totalBytes)
        assertEquals(manifest, r.finishReplace(manifest))
    }

    @After fun clean() { directory.deleteRecursively() }

    @Test fun emptyDirectoryHasNoRegion() {
        val r = repo()
        assertNull(r.region())
        assertEquals(TerrainRegionState.NONE, r.state())
        assertNull(r.elevationAt(46.0, -94.5))
    }

    @Test fun fullInstallFlowReportsReadyAndAnswersElevation() {
        val r = repo()
        install(r, region(idA))
        assertEquals(region(idA), r.region())
        assertEquals(TerrainRegionState.READY, r.state())
        assertEquals(PackDownloadStatus.DONE, r.downloadQueue.status(idA))
        assertEquals(250.0, r.elevationAt(46.0, -94.5)!!, 1e-9)
        assertEquals(250.0, r.elevationAt(0.0, 0.0)!!, 1e-9)
    }

    @Test fun elevationAtReturnsNullOutsideRegion() {
        val r = repo()
        val narrow = region(idA).copy(minLat = 40.0, maxLat = 50.0, minLon = -100.0, maxLon = -90.0)
        install(r, narrow)
        assertEquals(250.0, r.elevationAt(46.0, -94.5)!!, 1e-9)
        assertNull(r.elevationAt(30.0, -94.5))
        assertNull(r.elevationAt(46.0, -80.0))
        assertNull(r.elevationAt(Double.NaN, -94.5))
    }

    @Test fun beginReplaceDeletesOldRegionBeforeNewDownload() {
        val r = repo()
        install(r, region(idA))
        assertEquals(1, r.tileStore.tileCount())
        // The new download has not delivered any tile yet: nothing is installed.
        assertTrue(r.beginReplace(region(idB), 1_000))
        assertNull(r.region())
        assertEquals(0, r.tileStore.tileCount())
        assertEquals(TerrainRegionState.DOWNLOADING, r.state())
        assertEquals(PackDownloadStatus.QUEUED, r.downloadQueue.status(idB))
        assertFalse(File(directory, "region.json").isFile)
    }

    @Test fun beginReplaceWithSameIdIsNoop() {
        val r = repo()
        install(r, region(idA))
        assertTrue(r.beginReplace(region(idA), 1_000))
        assertEquals(region(idA), r.region())
        assertEquals(1, r.tileStore.tileCount())
    }

    @Test fun beginReplaceRejectsSecondReplaceWhileOneIsInFlight() {
        val r = repo()
        assertTrue(r.beginReplace(region(idA), 1_000))
        assertFalse(r.beginReplace(region(idB), 1_000))
        assertEquals(PackDownloadStatus.QUEUED, r.downloadQueue.status(idA))
        assertNull(r.downloadQueue.status(idB))
    }

    @Test fun spaceGateRefusalLeavesInstalledRegionUntouched() {
        val r = repo()
        install(r, region(idA))
        freeSpace = 999
        assertFalse(r.beginReplace(region(idB), 1_000))
        assertEquals(PackDownloadStatus.FAILED, r.downloadQueue.status(idB))
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, r.downloadQueue.error(idB))
        assertEquals(region(idA), r.region())
        assertEquals(1, r.tileStore.tileCount())
        assertEquals(TerrainRegionState.READY, r.state())
    }

    @Test fun cancelReplaceLeavesNothing() {
        val r = repo()
        install(r, region(idA))
        assertTrue(r.beginReplace(region(idB), 1_000))
        assertTrue(r.downloadQueue.beginDownload(idB))
        r.tileStore.writeTile(worldTile(100))
        assertEquals(1, r.tileStore.tileCount())
        assertTrue(r.cancelReplace(idB))
        assertNull(r.region())
        assertEquals(0, r.tileStore.tileCount())
        assertFalse(File(directory, "region.json").isFile)
        assertEquals(PackDownloadStatus.FAILED, r.downloadQueue.status(idB))
        assertEquals(PackDownloadError.CANCELLED, r.downloadQueue.error(idB))
        assertEquals(TerrainRegionState.NONE, r.state())
    }

    @Test fun cancelReplaceReturnsFalseWithNothingInFlight() {
        val r = repo()
        assertFalse(r.cancelReplace(idA))
        install(r, region(idA))
        assertFalse(r.cancelReplace(idA))
        assertEquals(region(idA), r.region())
    }

    @Test fun finishReplaceRefusesIncompleteTileCount() {
        val r = repo()
        val manifest = region(idA, tileCount = 2)
        assertTrue(r.beginReplace(manifest, manifest.totalBytes))
        assertTrue(r.downloadQueue.beginDownload(idA))
        r.tileStore.writeTile(worldTile())
        assertThrows(IllegalArgumentException::class.java) { r.finishReplace(manifest) }
        // The incomplete tiles are still on disk until the caller cancels.
        assertEquals(1, r.tileStore.tileCount())
        assertTrue(r.cancelReplace(idA, PackDownloadError.IO))
        assertEquals(0, r.tileStore.tileCount())
        assertEquals(TerrainRegionState.NONE, r.state())
    }

    @Test fun finishReplaceRequiresADownloadInFlight() {
        val r = repo()
        assertThrows(IllegalArgumentException::class.java) { r.finishReplace(region(idA)) }
    }

    @Test fun removeDeletesInstalledRegion() {
        val r = repo()
        install(r, region(idA))
        assertTrue(r.remove())
        assertNull(r.region())
        assertEquals(0, r.tileStore.tileCount())
        assertFalse(File(directory, "region.json").isFile)
        assertEquals(TerrainRegionState.NONE, r.state())
        assertFalse(r.remove())
    }

    @Test fun removeRefusesWhileDownloadInFlight() {
        val r = repo()
        install(r, region(idA))
        assertTrue(r.beginReplace(region(idB), 1_000))
        // beginReplace already deleted A; the B download is in flight and its partial tiles must survive remove().
        r.tileStore.writeTile(worldTile(100))
        assertFalse(r.remove())
        assertEquals(1, r.tileStore.tileCount())
    }

    @Test fun corruptManifestReadsAsNoRegionAndRemoveClearsIt() {
        val r = repo()
        install(r, region(idA))
        File(directory, "region.json").writeText("{not json")
        assertNull(r.region())
        assertEquals(TerrainRegionState.NONE, r.state())
        assertTrue(r.remove())
        assertFalse(File(directory, "region.json").isFile)
    }

    @Test fun manifestWithoutTilesReadsAsNoRegion() {
        val r = repo()
        install(r, region(idA))
        r.tileStore.deleteAllTiles()
        assertNull(r.region())
        assertNull(r.elevationAt(46.0, -94.5))
    }

    @Test fun regionValidationRejectsBadValues() {
        assertThrows(IllegalArgumentException::class.java) { region("xyz") }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(name = "") }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(minZoom = 5, maxZoom = 2) }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(minZoom = 23) }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(tileCount = 0) }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(totalBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { region(idA).copy(minLat = 50.0, maxLat = 40.0) }
    }

    @Test fun coversHandlesAntimeridian() {
        val crossing = region(idA).copy(minLon = 170.0, maxLon = -170.0)
        assertTrue(crossing.covers(0.0, 175.0))
        assertTrue(crossing.covers(0.0, -175.0))
        assertFalse(crossing.covers(0.0, 0.0))
        assertFalse(crossing.covers(0.0, 169.0))
        val normal = region(idA).copy(minLon = -100.0, maxLon = -90.0)
        assertTrue(normal.covers(0.0, -95.0))
        assertFalse(normal.covers(0.0, -85.0))
    }
}
