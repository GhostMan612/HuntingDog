// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PackDownloadQueueTest {
    private val directory = Files.createTempDirectory("pack-queue-test").toFile()
    private var freeSpace = 10_000L
    private fun queue() = PackDownloadQueue(directory) { freeSpace }

    private class RecordingCallback : StorageCallback {
        val statuses = mutableListOf<StorageCallbackData>()
        val progresses = mutableListOf<Pair<String, Progress>>()
        override fun onStatusChanged(data: List<StorageCallbackData>) { statuses += data }
        override fun onProgress(packId: String, progress: Progress) { progresses += packId to progress }
    }

    @After fun clean() { directory.deleteRecursively() }

    @Test fun startDownloadQueuesAndReportsStatus() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        assertTrue(q.startDownload("pack-a", 1_000))
        assertEquals(PackDownloadStatus.QUEUED, q.status("pack-a"))
        assertEquals(listOf(StorageCallbackData("pack-a", PackDownloadStatus.QUEUED, PackDownloadError.NONE)), cb.statuses)
    }

    @Test fun spaceGateRejectsOversizedDownload() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        freeSpace = 999
        assertFalse(q.startDownload("pack-a", 1_000))
        assertEquals(PackDownloadStatus.FAILED, q.status("pack-a"))
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, q.error("pack-a"))
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, cb.statuses.single().errorCode)
    }

    @Test fun spaceGateAcceptsExactFit() {
        val q = queue()
        freeSpace = 1_000
        assertTrue(q.startDownload("pack-a", 1_000))
        assertEquals(PackDownloadStatus.QUEUED, q.status("pack-a"))
    }

    @Test fun hasSpaceHelpersMirrorNativeChecks() {
        val q = queue()
        freeSpace = 500
        assertTrue(q.hasSpaceToDownloadAmount(500))
        assertFalse(q.hasSpaceToDownloadAmount(501))
        assertTrue(q.hasSpaceToDownloadPack(500))
        assertFalse(q.hasSpaceToUpdate(501))
    }

    @Test fun progressPercentMath() {
        assertEquals(0, Progress(0, 1_000).percent())
        assertEquals(50, Progress(500, 1_000).percent())
        assertEquals(100, Progress(1_000, 1_000).percent())
        assertEquals(0, Progress(0, 0).percent())
        assertEquals(100, Progress(1_500, 1_000).percent())
        assertEquals(33, Progress(1, 3).percent())
    }

    @Test fun reportProgressClampsAndEmits() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        q.startDownload("pack-a", 1_000)
        assertTrue(q.beginDownload("pack-a"))
        assertEquals(Progress(250, 1_000), q.reportProgress("pack-a", 250))
        assertEquals(25, q.progress("pack-a")!!.percent())
        assertEquals(Progress(1_000, 1_000), q.reportProgress("pack-a", 9_999))
        assertEquals(listOf("pack-a" to Progress(250, 1_000), "pack-a" to Progress(1_000, 1_000)), cb.progresses)
    }

    @Test fun reportProgressOnUnknownPackIsNull() {
        assertNull(queue().reportProgress("nope", 10))
    }

    @Test fun overallProgressAcrossPacks() {
        val q = queue()
        q.startDownload("a", 1_000)
        q.startDownload("b", 3_000)
        q.beginDownload("a")
        q.beginDownload("b")
        q.reportProgress("a", 1_000)
        q.reportProgress("b", 1_000)
        assertEquals(2_000L to 4_000L, q.getOverallProgressBytes(listOf("a", "b")))
        assertEquals(50, q.getOverallProgress(listOf("a", "b")))
        assertEquals(0, q.getOverallProgress(emptyList()))
        assertEquals(0, q.getOverallProgress(listOf("unknown")))
    }

    @Test fun downloadAndRemainingSize() {
        val q = queue()
        val sizes = mapOf("a" to 1_000L, "b" to 3_000L)
        assertEquals(4_000, q.getDownloadSize(sizes))
        assertEquals(4_000, q.getRemainingDownloadSize(sizes))
        q.startDownload("a", 1_000)
        assertEquals(3_000, q.getDownloadSize(sizes))
        assertEquals(4_000, q.getRemainingDownloadSize(sizes))
        q.beginDownload("a")
        q.reportProgress("a", 400)
        assertEquals(3_600, q.getRemainingDownloadSize(sizes))
    }

    @Test fun completeFinishesAtFullSize() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        q.startDownload("a", 1_000)
        assertFalse(q.complete("a"))
        q.beginDownload("a")
        q.reportProgress("a", 400)
        assertTrue(q.complete("a"))
        assertEquals(PackDownloadStatus.DONE, q.status("a"))
        assertEquals(Progress(1_000, 1_000), q.progress("a"))
        assertEquals(PackDownloadStatus.DONE, cb.statuses.last().newStatus)
        assertEquals(Progress(1_000, 1_000), cb.progresses.last().second)
    }

    @Test fun failAndRetryResetsProgress() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        q.startDownload("a", 1_000)
        q.beginDownload("a")
        q.reportProgress("a", 700)
        assertTrue(q.fail("a", PackDownloadError.NETWORK))
        assertEquals(PackDownloadStatus.FAILED, q.status("a"))
        assertEquals(PackDownloadError.NETWORK, q.error("a"))
        assertTrue(q.retryDownload("a"))
        assertEquals(PackDownloadStatus.QUEUED, q.status("a"))
        assertEquals(Progress(0, 1_000), q.progress("a"))
        assertEquals(PackDownloadError.NONE, q.error("a"))
    }

    @Test fun retryOnlyAppliesToFailedPacks() {
        val q = queue()
        assertFalse(q.retryDownload("unknown"))
        q.startDownload("a", 1_000)
        assertFalse(q.retryDownload("a"))
    }

    @Test fun retryRefusesWhenSpaceGone() {
        val q = queue()
        q.startDownload("a", 1_000)
        q.beginDownload("a")
        q.fail("a", PackDownloadError.NETWORK)
        freeSpace = 10
        assertFalse(q.retryDownload("a"))
        assertEquals(PackDownloadStatus.FAILED, q.status("a"))
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, q.error("a"))
    }

    @Test fun startUpdateRequeuesDonePack() {
        val q = queue()
        q.startDownload("a", 1_000)
        q.beginDownload("a")
        q.complete("a")
        assertTrue(q.startUpdate("a", 1_200))
        assertEquals(PackDownloadStatus.QUEUED, q.status("a"))
        assertEquals(Progress(0, 1_200), q.progress("a"))
    }

    @Test fun startUpdateRefusesWhenSpaceGone() {
        val q = queue()
        q.startDownload("a", 1_000)
        q.beginDownload("a")
        q.complete("a")
        freeSpace = 100
        assertFalse(q.startUpdate("a", 1_200))
        assertEquals(PackDownloadStatus.FAILED, q.status("a"))
    }

    @Test fun startUpdateOnUnknownPackBehavesLikeDownload() {
        val q = queue()
        assertTrue(q.startUpdate("a", 1_000))
        assertEquals(PackDownloadStatus.QUEUED, q.status("a"))
    }

    @Test fun startDownloadOnDonePackIsIdempotent() {
        val q = queue()
        q.startDownload("a", 1_000)
        q.beginDownload("a")
        q.complete("a")
        assertTrue(q.startDownload("a", 1_000))
        assertEquals(PackDownloadStatus.DONE, q.status("a"))
        assertEquals(Progress(1_000, 1_000), q.progress("a"))
    }

    @Test fun cancelRemovesAndReports() {
        val q = queue()
        val cb = RecordingCallback()
        q.subscribe(cb)
        q.startDownload("a", 1_000)
        assertTrue(q.cancel("a"))
        assertNull(q.status("a"))
        assertFalse(q.cancel("a"))
        assertEquals(PackDownloadStatus.CANCELLED, cb.statuses.last().newStatus)
    }

    @Test fun isDownloadingReflectsActiveDownloads() {
        val q = queue()
        q.startDownload("a", 1_000)
        assertFalse(q.isDownloading())
        q.beginDownload("a")
        assertTrue(q.isDownloading())
        q.complete("a")
        assertFalse(q.isDownloading())
    }

    @Test fun batchStartDownloadAcceptsOnlyWhatFits() {
        val q = queue()
        freeSpace = 1_500
        val accepted = q.startDownload(listOf("a" to 1_000L, "b" to 2_000L))
        assertEquals(listOf("a"), accepted)
        assertEquals(PackDownloadStatus.QUEUED, q.status("a"))
        assertEquals(PackDownloadStatus.FAILED, q.status("b"))
        assertEquals(PackDownloadError.NOT_ENOUGH_SPACE, q.error("b"))
    }

    @Test fun unsubscribeStopsCallbacks() {
        val q = queue()
        val cb = RecordingCallback()
        val slot = q.subscribe(cb)
        q.startDownload("a", 1_000)
        assertEquals(1, cb.statuses.size)
        q.unsubscribe(slot)
        q.startDownload("b", 1_000)
        assertEquals(1, cb.statuses.size)
    }

    @Test fun managerExposesQueueOverItsDirectory() {
        val manager = OfflineMapPackManager(
            directory,
            { com.huntingdog.core.entitlement.EntitlementSnapshot(com.huntingdog.core.entitlement.EntitlementTier.FREE) },
            { _, _ -> MapPackDetails() }
        )
        assertNotNull(manager.downloadQueue)
        assertTrue(manager.downloadQueue.startDownload("a", 1_000))
        assertEquals(PackDownloadStatus.QUEUED, manager.downloadQueue.status("a"))
    }

    @Test fun negativeSizesAreRejected() {
        val q = queue()
        assertThrows(IllegalArgumentException::class.java) { q.startDownload("a", -1) }
        assertThrows(IllegalArgumentException::class.java) { q.hasSpaceToDownloadAmount(-1) }
        assertThrows(IllegalArgumentException::class.java) { Progress(-1, 100) }
        assertThrows(IllegalArgumentException::class.java) { Progress(0, -1) }
    }

    @Test fun failRequiresNonNoneError() {
        val q = queue()
        q.startDownload("a", 1_000)
        assertThrows(IllegalArgumentException::class.java) { q.fail("a", PackDownloadError.NONE) }
    }
}
