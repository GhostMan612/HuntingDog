// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.core.entitlement.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class OfflineMapPackManagerTest {
    private val directory = Files.createTempDirectory("map-pack-test").toFile()
    private var entitlement = EntitlementSnapshot(EntitlementTier.FREE)
    private fun manager() = OfflineMapPackManager(directory, { entitlement }) { _, _ -> MapPackDetails() }
    private fun pm() = ByteArray(127).apply {
        "PMTiles".toByteArray().copyInto(this); this[7] = 3
        this[97] = 1; this[98] = 1; this[99] = 2
    }
    private fun mb() = ByteArray(100).apply { "SQLite format 3\u0000".toByteArray().copyInto(this) }
    @After fun clean() { directory.deleteRecursively() }
    @Test fun pmtilesMagicIsAccepted() { assertEquals(MapPackFormat.PMTILES, OfflineMapPackManager.validateHeader("pmtiles", pm())) }
    @Test fun mbtilesMagicIsAccepted() { assertEquals(MapPackFormat.MBTILES, OfflineMapPackManager.validateHeader("mbtiles", mb())) }
    @Test fun truncatedAndWrongHeadersFail() {
        for (ext in listOf("pmtiles", "mbtiles")) for (header in listOf(ByteArray(0), ByteArray(127), "PMTiles".toByteArray())) {
            assertThrows(IllegalArgumentException::class.java) { OfflineMapPackManager.validateHeader(ext, header) }
        }
    }
    @Test fun unknownVersionAndCompressionFail() {
        assertThrows(IllegalArgumentException::class.java) { OfflineMapPackManager.validateHeader("pmtiles", pm().apply { this[7] = 2 }) }
        assertThrows(IllegalArgumentException::class.java) { OfflineMapPackManager.validateHeader("pmtiles", pm().apply { this[97] = 4 }) }
    }
    @Test fun freeSupportsOnePack() {
        manager().register("first.pmtiles", pm().inputStream())
        assertThrows(IllegalArgumentException::class.java) { manager().register("second.mbtiles", mb().inputStream()) }
        assertEquals(1, manager().packs().size)
    }
    @Test fun identicalPackIsIdempotentAndSurvivesManagerRestart() {
        val pack = manager().register("first.pmtiles", pm().inputStream())
        assertEquals(pack, manager().register("duplicate.pmtiles", pm().inputStream()))
        assertEquals(listOf(pack), manager().packs())
    }
    @Test fun proAndActiveTrialSupportMultiplePacks() {
        for (tier in listOf(EntitlementTier.PRO_UNLOCKED, EntitlementTier.LIFETIME_PRO, EntitlementTier.PRO_TRIAL)) {
            entitlement = EntitlementSnapshot(tier, Long.MAX_VALUE)
            manager().register("first.pmtiles", pm().inputStream())
            manager().register("second.mbtiles", mb().inputStream())
            assertEquals(2, manager().availablePacks().size)
        }
    }
    @Test fun expiredTrialAndDowngradeLimitAvailability() {
        entitlement = EntitlementSnapshot(EntitlementTier.PRO_UNLOCKED)
        manager().register("first.pmtiles", pm().inputStream())
        manager().register("second.mbtiles", mb().inputStream())
        entitlement = EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 1)
        assertEquals(1, manager().availablePacks().size)
        assertEquals(2, manager().packs().size)
    }
    @Test fun pinLimitBoundaries() {
        assertEquals(25, OfflineMapPackManager.pinLimit(entitlement))
        assertEquals(Int.MAX_VALUE, OfflineMapPackManager.pinLimit(EntitlementSnapshot(EntitlementTier.LIFETIME_PRO)))
        assertEquals(
            Int.MAX_VALUE,
            OfflineMapPackManager.pinLimit(EntitlementSnapshot(EntitlementTier.PRO_TRIAL, Long.MAX_VALUE))
        )
        assertEquals(25, OfflineMapPackManager.pinLimit(EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 1)))
    }
    @Test fun orphanedPackFileIsListedAndRemovable() {
        val pack = manager().register("first.pmtiles", pm().inputStream())
        val data = File(directory, "${pack.id}.pmtiles")
        assertTrue(manager().orphanedPackFiles().isEmpty())
        assertTrue(File(directory, "${pack.id}.pack.json").delete())
        assertEquals(listOf(data.name), manager().orphanedPackFiles().map { it.name })
        assertThrows(IllegalArgumentException::class.java) { manager().removeOrphanedPackFile("../${pack.id}.pmtiles") }
        assertTrue(manager().removeOrphanedPackFile(data.name))
        assertFalse(data.exists())
        assertTrue(manager().orphanedPackFiles().isEmpty())
    }
    // J1: a corrupt .pack.json used to be silently dropped by packs() —
    // invisible and unremovable, lingering forever.
    @Test fun corruptPackRegistrationIsListedAndRemovable() {
        val pack = manager().register("first.pmtiles", pm().inputStream())
        File(directory, "${pack.id}.pack.json").writeText("{ not json")
        assertTrue(manager().packs().isEmpty())
        assertEquals(listOf("${pack.id}.pack.json"), manager().corruptPackRegistrations().map { it.name })
        assertThrows(IllegalArgumentException::class.java) { manager().removeCorruptPackRegistration("../${pack.id}.pack.json") }
        assertTrue(manager().removeCorruptPackRegistration("${pack.id}.pack.json"))
        assertFalse(File(directory, "${pack.id}.pack.json").exists())
        assertTrue(manager().corruptPackRegistrations().isEmpty())
    }
    // J2: a crash between the data move and the metadata write left the data
    // file in place with no registration; re-import of the same content used
    // to fail with FileAlreadyExistsException (ATOMIC_MOVE without
    // REPLACE_EXISTING). The content is identical (same SHA-256 id), so the
    // move now replaces it and the registration completes.
    @Test fun reImportAfterCrashBetweenDataMoveAndMetadataWriteSucceeds() {
        val pack = manager().register("first.pmtiles", pm().inputStream())
        assertTrue(File(directory, "${pack.id}.pack.json").delete())
        assertTrue(manager().packs().isEmpty())
        val again = manager().register("first.pmtiles", pm().inputStream())
        assertEquals(pack, again)
        assertEquals(listOf(pack), manager().packs())
    }
    @Test fun oversizedAndBadPacksLeaveNoRegistration() {
        assertThrows(IllegalArgumentException::class.java) { manager().register("bad.pmtiles", pm().inputStream(), 126) }
        assertThrows(IllegalArgumentException::class.java) { manager().register("bad.mbtiles", ByteArray(127).inputStream()) }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun unsupportedExtensionsCannotTraverseStorage() {
        assertThrows(IllegalArgumentException::class.java) { manager().register("../../key.txt", mb().inputStream()) }
        val pack = manager().register("../../safe.mbtiles", mb().inputStream())
        assertEquals(directory.canonicalFile, manager().file(pack).canonicalFile.parentFile)
    }
    @Test fun removingPackAllowsFreeReplacement() {
        val pack = manager().register("first.pmtiles", pm().inputStream())
        manager().remove(pack)
        assertTrue(manager().packs().isEmpty())
        manager().register("replacement.mbtiles", mb().inputStream())
        assertEquals(1, manager().packs().size)
    }
    @Test fun inspectorFailureNeverRegistersAnInvalidPack() {
        val failing = OfflineMapPackManager(directory, { entitlement }) { _, _ -> throw IllegalArgumentException("Invalid metadata") }
        assertThrows(IllegalArgumentException::class.java) { failing.register("bad.mbtiles", mb().inputStream()) }
        assertTrue(manager().packs().isEmpty())
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    // 8A: polygon packs (REA pass 2, onX Hunt pattern 8A, ideas-only).
    private fun ring(): List<GeoCoordinate> = listOf(
        GeoCoordinate(46.0, -94.5), GeoCoordinate(46.0, -94.0),
        GeoCoordinate(46.5, -94.0), GeoCoordinate(46.5, -94.5),
        GeoCoordinate(46.0, -94.5)
    )
    private fun tilesets() = listOf(
        OfflineMapTileset("topo", currentVersion = 3, zMin = 6, zMax = 15, downloadedSizeBytes = 40, totalSizeBytes = 100),
        OfflineMapTileset("aerial", currentVersion = 3, zMin = 12, zMax = 19, downloadedSizeBytes = 60, totalSizeBytes = 100)
    )
    private fun downloadedPack(): OfflineMap {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.HIGH, polygon = ring(), tilesets = tilesets())
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD)
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        return manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADED)!!
    }

    @Test fun polygonPackRoundTripsThroughDisk() {
        val created = manager().createOfflineMap("North Woods", notes = "deer camp", detailLevel = OfflineMapDetailLevel.HIGH, polygon = ring(), tilesets = tilesets())
        assertEquals(listOf(created), manager().offlineMaps())
        assertEquals(created, OfflineMapPackManager(directory, { entitlement }) { _, _ -> MapPackDetails() }.offlineMap(created.id))
        assertEquals(ring(), created.polygonCoordinates())
        assertTrue(created.polylineCoordinates().isEmpty())
        assertEquals(OfflineMapDownloadState.AVAILABLE, created.downloadState)
        assertEquals(OfflineMapDownloadType.FULL, created.downloadType)
        assertEquals(1, created.version)
    }

    @Test fun polygonPackValidationRejectsBadGeometryAndTilesets() {
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("open", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring().dropLast(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("line", detailLevel = OfflineMapDetailLevel.TOPO, polyline = listOf(GeoCoordinate(46.0, -94.5)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("none", detailLevel = OfflineMapDetailLevel.TOPO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("bad zoom", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring(),
                tilesets = listOf(OfflineMapTileset("t", zMin = 10, zMax = 5)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("bad size", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring(),
                tilesets = listOf(OfflineMapTileset("t", zMin = 0, zMax = 5, downloadedSizeBytes = 10, totalSizeBytes = 5)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().createOfflineMap("dup", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring(),
                tilesets = listOf(OfflineMapTileset("t", zMin = 0, zMax = 5), OfflineMapTileset("t", zMin = 0, zMax = 5)))
        }
        assertTrue(manager().offlineMaps().isEmpty())
    }

    @Test fun downloadStateMachineEnforcesLegalTransitions() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.MEDIUM, polygon = ring())
        assertEquals(OfflineMapDownloadState.AVAILABLE, map.downloadState)
        assertThrows(IllegalStateException::class.java) {
            manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        }
        assertThrows(IllegalStateException::class.java) {
            manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADED)
        }
        val queued = manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD)!!
        assertEquals(OfflineMapDownloadType.FULL, queued.downloadType)
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        val paused = manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.PAUSED)!!
        assertEquals(OfflineMapDownloadState.PAUSED, paused.downloadState)
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.FAILED)
        assertThrows(IllegalStateException::class.java) {
            manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        }
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD)
        manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADING)
        val downloaded = manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADED)!!
        assertEquals(OfflineMapDownloadState.DOWNLOADED, downloaded.downloadState)
        // Same-state transition is a no-op, not an error.
        assertEquals(OfflineMapDownloadState.DOWNLOADED,
            manager().transitionOfflineMapDownload(map.id, OfflineMapDownloadState.DOWNLOADED)!!.downloadState)
        assertNull(manager().transitionOfflineMapDownload("00000000-0000-0000-0000-000000000000", OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD))
        assertEquals(OfflineMapDownloadState.DOWNLOADED, manager().offlineMap(map.id)!!.downloadState)
    }

    @Test fun queueOfflineMapDownloadPicksTypeFromState() {
        val first = manager().createOfflineMap("First", detailLevel = OfflineMapDetailLevel.LOW, polygon = ring())
        val queuedFirst = manager().queueOfflineMapDownload(first.id, automatic = true)!!
        assertEquals(OfflineMapDownloadType.FULL, queuedFirst.downloadType)
        val map = downloadedPack()
        manager().applyTilesetUpdateVersions(map.id, mapOf("topo" to 4))
        val auto = manager().queueOfflineMapDownload(map.id, automatic = true)!!
        assertEquals(OfflineMapDownloadType.AUTOMATIC_UPDATE, auto.downloadType)
        assertEquals(OfflineMapDownloadState.QUEUED_FOR_DOWNLOAD, auto.downloadState)
        val second = downloadedPack()
        manager().applyTilesetUpdateVersions(second.id, mapOf("topo" to 4))
        val manual = manager().queueOfflineMapDownload(second.id, automatic = false)!!
        assertEquals(OfflineMapDownloadType.MANUAL_UPDATE, manual.downloadType)
    }

    @Test fun tilesetUpdateFlowMarksAvailableThenClearsOnComplete() {
        val map = downloadedPack()
        assertEquals(OfflineMapDownloadState.DOWNLOADED, map.downloadState)
        val withUpdate = manager().applyTilesetUpdateVersions(map.id, mapOf("aerial" to 4))!!
        assertEquals(OfflineMapDownloadState.UPDATE_AVAILABLE, withUpdate.downloadState)
        assertTrue(withUpdate.hasTilesetUpdate())
        assertEquals(listOf(withUpdate.id), manager().mapsNeedingUpdate().map { it.id })
        val completed = manager().completeTilesetDownload(map.id, "aerial")!!
        assertEquals(4, completed.tilesets.first { it.name == "aerial" }.currentVersion)
        assertNull(completed.tilesets.first { it.name == "aerial" }.updateVersion)
        assertEquals(OfflineMapDownloadState.DOWNLOADED, completed.downloadState)
        assertFalse(completed.hasTilesetUpdate())
        // A version that is not newer is ignored.
        val unchanged = manager().applyTilesetUpdateVersions(map.id, mapOf("topo" to 3))!!
        assertEquals(OfflineMapDownloadState.DOWNLOADED, unchanged.downloadState)
        // A required update escalates and never de-escalates.
        val required = manager().applyTilesetUpdateVersions(map.id, mapOf("topo" to 5), required = true)!!
        assertEquals(OfflineMapDownloadState.UPDATE_REQUIRED, required.downloadState)
        val stillRequired = manager().applyTilesetUpdateVersions(map.id, mapOf("aerial" to 6))!!
        assertEquals(OfflineMapDownloadState.UPDATE_REQUIRED, stillRequired.downloadState)
        val oneLeft = manager().completeTilesetDownload(map.id, "topo")!!
        assertEquals(OfflineMapDownloadState.UPDATE_REQUIRED, oneLeft.downloadState)
        val allDone = manager().completeTilesetDownload(map.id, "aerial")!!
        assertEquals(OfflineMapDownloadState.DOWNLOADED, allDone.downloadState)
        assertThrows(IllegalStateException::class.java) { manager().completeTilesetDownload(map.id, "topo") }
        assertThrows(IllegalArgumentException::class.java) { manager().completeTilesetDownload(map.id, "missing") }
    }

    @Test fun stagedDeletionHidesMapUntilHardRemoval() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring())
        val staged = manager().stageOfflineMapDeletion(map.id)!!
        assertTrue(staged.deletionStagedBySync)
        assertNotNull(staged.deletedAtEpochMs)
        assertTrue(manager().offlineMaps().isEmpty())
        assertEquals(listOf(map.id), manager().offlineMaps(includeDeleted = true).map { it.id })
        assertTrue(manager().removeOfflineMap(map.id))
        assertTrue(manager().offlineMaps(includeDeleted = true).isEmpty())
        assertFalse(manager().removeOfflineMap(map.id))
        assertNull(manager().stageOfflineMapDeletion(map.id))
    }

    @Test fun updateOfflineMapBumpsVersionAndPreservesCreatedAt() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring())
        val edited = manager().updateOfflineMap(map.copy(name = "North Woods II", notes = "renamed"))
        assertEquals(2, edited.version)
        assertEquals(map.createdAtEpochMs, edited.createdAtEpochMs)
        assertEquals("North Woods II", edited.name)
        assertEquals(map.id, edited.id)
        assertThrows(IllegalArgumentException::class.java) {
            manager().updateOfflineMap(map.copy(downloadState = OfflineMapDownloadState.DOWNLOADING))
        }
        assertThrows(IllegalArgumentException::class.java) {
            manager().updateOfflineMap(map.copy(id = UUID.randomUUID().toString()))
        }
    }

    @Test fun autoUpdatePrefsSplitByCellular() {
        val map = downloadedPack()
        manager().applyTilesetUpdateVersions(map.id, mapOf("topo" to 4))
        assertEquals(OfflineMapAutoUpdatePrefs(), manager().autoUpdatePrefs())
        assertFalse(manager().shouldAutoUpdate(manager().offlineMap(map.id)!!, onCellular = false))
        manager().setAutoUpdatePrefs(OfflineMapAutoUpdatePrefs(autoUpdateEnabled = true))
        val updated = manager().offlineMap(map.id)!!
        assertTrue(manager().shouldAutoUpdate(updated, onCellular = false))
        assertFalse(manager().shouldAutoUpdate(updated, onCellular = true))
        manager().setAutoUpdatePrefs(OfflineMapAutoUpdatePrefs(autoUpdateEnabled = true, autoUpdateOnCellularEnabled = true))
        assertTrue(manager().shouldAutoUpdate(updated, onCellular = true))
        // Required updates never auto-update.
        manager().applyTilesetUpdateVersions(map.id, mapOf("aerial" to 5), required = true)
        assertFalse(manager().shouldAutoUpdate(manager().offlineMap(map.id)!!, onCellular = false))
        // Prefs survive a manager restart.
        assertEquals(
            OfflineMapAutoUpdatePrefs(autoUpdateEnabled = true, autoUpdateOnCellularEnabled = true),
            OfflineMapPackManager(directory, { entitlement }) { _, _ -> MapPackDetails() }.autoUpdatePrefs()
        )
    }

    @Test fun styleResolutionPrefersNetworkThenFallsBackToCache() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring())
        val style = "cached-style".toByteArray(Charsets.UTF_8)
        val network = manager().resolveOfflineMapStyle(map.id) { style }
        assertEquals(MapStyleSource.NETWORK, network.source)
        assertTrue(network.bytes?.contentEquals(style) == true)
        val cached = manager().resolveOfflineMapStyle(map.id) { throw IllegalStateException("offline") }
        assertEquals(MapStyleSource.CACHED, cached.source)
        assertTrue(cached.bytes?.contentEquals(style) == true)
        val failed = manager().resolveOfflineMapStyle(UUID.randomUUID().toString()) { null }
        assertEquals(MapStyleSource.FAILED, failed.source)
        assertNull(failed.bytes)
    }

    @Test fun offlineMapProgressAggregatesTilesets() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring(), tilesets = tilesets())
        val progress = manager().offlineMapProgress(map)
        assertEquals(100, progress.downloadedBytes)
        assertEquals(200, progress.totalBytes)
        assertEquals(50, progress.percent())
        val empty = manager().createOfflineMap("Empty", detailLevel = OfflineMapDetailLevel.TOPO,
            polyline = listOf(GeoCoordinate(46.0, -94.5), GeoCoordinate(46.5, -94.5)))
        assertEquals(0, manager().offlineMapProgress(empty).percent())
    }

    @Test fun corruptOfflineMapRegistrationIsListedAndRemovable() {
        val map = manager().createOfflineMap("North Woods", detailLevel = OfflineMapDetailLevel.TOPO, polygon = ring())
        File(directory, "${map.id}.offline-map.json").writeText("{ not json")
        assertTrue(manager().offlineMaps().isEmpty())
        assertEquals(listOf("${map.id}.offline-map.json"), manager().corruptOfflineMapRegistrations().map { it.name })
        assertThrows(IllegalArgumentException::class.java) { manager().removeCorruptOfflineMapRegistration("../${map.id}.offline-map.json") }
        assertTrue(manager().removeCorruptOfflineMapRegistration("${map.id}.offline-map.json"))
        assertTrue(manager().corruptOfflineMapRegistrations().isEmpty())
    }
}
