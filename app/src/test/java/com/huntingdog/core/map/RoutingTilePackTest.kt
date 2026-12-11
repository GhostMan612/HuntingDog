// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// REA auto-copy, Gaia GPS pattern 7D (ideas-only — see docs/rea/gaia-routing-packs.md).
// Tests the routing-tile pack registry and the snap-to-trail availability
// check. Mirrors OfflineMapPackManagerTest: temp directory, no Android APIs.

package com.huntingdog.core.map

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class RoutingTilePackTest {
    private val directory = Files.createTempDirectory("routing-pack-test").toFile()
    private fun manager() = RoutingTilePackManager(directory)
    private val bounds = RoutingBounds(46.0, -95.0, 47.0, -94.0)
    private fun bytes() = "routing-bytes-for-area".toByteArray()
    private fun otherBytes() = "different-routing-bytes".toByteArray()

    @After fun clean() { directory.deleteRecursively() }

    @Test fun registerAndList() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertEquals(listOf(pack), manager().packs())
        assertEquals(pack, manager().packForArea("area-north"))
        assertTrue(manager().hasPackForArea("area-north"))
        assertFalse(manager().hasPackForArea("area-south"))
        assertEquals(22, manager().file(pack).readBytes().size)
    }

    @Test fun identicalBytesAreIdempotentAndSurviveManagerRestart() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertEquals(pack, manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream()))
        assertEquals(listOf(pack), manager().packs())
    }

    @Test fun secondPackForSameAreaIsRejected() {
        manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertThrows(IllegalArgumentException::class.java) {
            manager().register("area-north", "North Woods v2", bounds, 13_000, otherBytes().inputStream())
        }
        assertEquals(1, manager().packs().size)
    }

    @Test fun differentAreasCanEachHoldAPack() {
        manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        manager().register("area-south", "South Woods", bounds, 9_000, otherBytes().inputStream())
        assertEquals(2, manager().packs().size)
    }

    @Test fun boundsValidationRejectsBadBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            RoutingBounds(91.0, -95.0, 47.0, -94.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RoutingBounds(47.0, -95.0, 46.0, -94.0)
        }
    }

    @Test fun invalidAreaIdsAreRejected() {
        for (bad in listOf("", "../area", "area/id", "area id", "a".repeat(129))) {
            assertThrows(IllegalArgumentException::class.java) {
                manager().register(bad, "Name", bounds, 1, bytes().inputStream())
            }
        }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun orphanedPackFileIsListedAndRemovable() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        val data = File(directory, "${pack.id}.routing")
        assertTrue(manager().orphanedPackFiles().isEmpty())
        assertTrue(File(directory, "${pack.id}.routing-pack.json").delete())
        assertEquals(listOf(data.name), manager().orphanedPackFiles().map { it.name })
        assertThrows(IllegalArgumentException::class.java) { manager().removeOrphanedPackFile("../${pack.id}.routing") }
        assertTrue(manager().removeOrphanedPackFile(data.name))
        assertFalse(data.exists())
        assertTrue(manager().orphanedPackFiles().isEmpty())
    }

    @Test fun corruptPackRegistrationIsListedAndRemovable() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        File(directory, "${pack.id}.routing-pack.json").writeText("{ not json")
        assertTrue(manager().packs().isEmpty())
        assertEquals(listOf("${pack.id}.routing-pack.json"), manager().corruptPackRegistrations().map { it.name })
        assertThrows(IllegalArgumentException::class.java) {
            manager().removeCorruptPackRegistration("../${pack.id}.routing-pack.json")
        }
        assertTrue(manager().removeCorruptPackRegistration("${pack.id}.routing-pack.json"))
        assertFalse(File(directory, "${pack.id}.routing-pack.json").exists())
        assertTrue(manager().corruptPackRegistrations().isEmpty())
    }

    @Test fun registrationWithMismatchedSizeIsCorrupt() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        val registration = File(directory, "${pack.id}.routing-pack.json")
        registration.writeText(registration.readText().replace("\"sizeBytes\":22", "\"sizeBytes\":23"))
        assertTrue(manager().packs().isEmpty())
        assertEquals(1, manager().corruptPackRegistrations().size)
    }

    @Test fun oversizedPackLeavesNoRegistration() {
        assertThrows(IllegalArgumentException::class.java) {
            manager().register("area-north", "North Woods", bounds, 1, bytes().inputStream(), 19)
        }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun removingPackFreesItsArea() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        manager().remove(pack)
        assertTrue(manager().packs().isEmpty())
        assertFalse(manager().hasPackForArea("area-north"))
        manager().register("area-north", "North Woods", bounds, 12_000, otherBytes().inputStream())
        assertEquals(1, manager().packs().size)
    }

    @Test fun reImportAfterCrashBetweenDataMoveAndMetadataWriteSucceeds() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertTrue(File(directory, "${pack.id}.routing-pack.json").delete())
        assertTrue(manager().packs().isEmpty())
        val again = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        // downloadedAtEpochMs is capture time, not pack identity: compare the
        // identity fields so a re-import is proven idempotent regardless of ms.
        assertEquals(pack.copy(downloadedAtEpochMs = 0), again.copy(downloadedAtEpochMs = 0))
        assertEquals(listOf(again), manager().packs())
    }

    @Test fun downloadQueueAcceptsRoutingPackIds() {
        // One manager for the whole flow: the queue is stateful, so a fresh
        // manager() per call would test nothing about the transition.
        val manager = manager()
        val pack = manager.register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertTrue(manager.downloadQueue.startDownload(pack.id, pack.sizeBytes))
        assertTrue(manager.downloadQueue.beginDownload(pack.id))
        assertEquals(PackDownloadStatus.DOWNLOADING, manager.downloadQueue.status(pack.id))
        assertTrue(manager.downloadQueue.complete(pack.id))
        assertEquals(PackDownloadStatus.DONE, manager.downloadQueue.status(pack.id))
    }

    @Test fun snappingCoveredWhenPackExists() {
        val pack = manager().register("area-north", "North Woods", bounds, 12_000, bytes().inputStream())
        assertEquals(SnappingAvailability.Covered(pack), RoutingAvailability.checkSnapping(manager(), "area-north", false))
        assertEquals(SnappingAvailability.Covered(pack), RoutingAvailability.checkSnapping(manager(), "area-north", true))
    }

    @Test fun offlineWithoutPackReportsHonestDegradation() {
        val result = RoutingAvailability.checkSnapping(manager(), "area-north", false)
        assertEquals(
            SnappingAvailability.UnavailableOffline(
                "Snapping is unavailable in this area while offline. Download this area " +
                    "when you have internet access to enable offline routing.",
            ),
            result,
        )
    }

    @Test fun onlineWithoutPackReportsMissingData() {
        assertEquals(
            SnappingAvailability.UnavailableNoPack(
                "Offline routing data is not downloaded for this area yet.",
            ),
            RoutingAvailability.checkSnapping(manager(), "area-north", true),
        )
    }
}
