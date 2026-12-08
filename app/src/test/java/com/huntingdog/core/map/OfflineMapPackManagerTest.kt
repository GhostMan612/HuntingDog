// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.core.entitlement.*
import java.io.File
import java.nio.file.Files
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
}
