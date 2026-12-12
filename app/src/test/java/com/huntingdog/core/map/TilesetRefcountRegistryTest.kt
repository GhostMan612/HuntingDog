// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.core.entitlement.*
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TilesetRefcountRegistryTest {
    private val directory = Files.createTempDirectory("tileset-refcount-test").toFile()
    private var entitlement = EntitlementSnapshot(EntitlementTier.PRO_UNLOCKED)
    private fun manager() = OfflineMapPackManager(directory, { entitlement }) { _, _ -> MapPackDetails() }
    private fun registry() = TilesetRefcountRegistry(directory)

    // Distinct pack contents: the header magic is identical, so one payload
    // byte varies to give each pack its own SHA-256 id.
    private fun pm(seed: Int) = ByteArray(127).apply {
        "PMTiles".toByteArray().copyInto(this); this[7] = 3
        this[97] = 1; this[98] = 1; this[99] = 2; this[120] = seed.toByte()
    }
    private fun mb(seed: Int) = ByteArray(100).apply {
        "SQLite format 3\u0000".toByteArray().copyInto(this); this[50] = seed.toByte()
    }
    private val tilesetA = "a".repeat(64)
    private val tilesetB = "b".repeat(64)

    @After fun clean() { directory.deleteRecursively() }

    @Test fun acquireAddsReferenceAndPersistsAcrossInstances() {
        registry().acquire(tilesetA, "region-north")
        assertEquals(1, TilesetRefcountRegistry(directory).referenceCount(tilesetA))
        assertEquals(setOf("region-north"), registry().referrers(tilesetA))
        assertTrue(registry().isReferenced(tilesetA))
    }

    @Test fun acquireIsIdempotentForTheSamePair() {
        registry().acquire(tilesetA, "region-north")
        registry().acquire(tilesetA, "region-north")
        assertEquals(1, registry().referenceCount(tilesetA))
    }

    @Test fun multipleReferrersAreCountedSeparately() {
        registry().acquire(tilesetA, "region-north")
        registry().acquire(tilesetA, "region-south")
        registry().acquire(tilesetB, "region-north")
        assertEquals(2, registry().referenceCount(tilesetA))
        assertEquals(1, registry().referenceCount(tilesetB))
        assertEquals(setOf("region-north", "region-south"), registry().referrers(tilesetA))
    }

    @Test fun releaseRemovesOneReferenceAndDropsEmptyEntries() {
        registry().acquire(tilesetA, "region-north")
        registry().acquire(tilesetA, "region-south")
        assertTrue(registry().release(tilesetA, "region-north"))
        assertEquals(1, registry().referenceCount(tilesetA))
        assertTrue(registry().release(tilesetA, "region-south"))
        assertEquals(0, registry().referenceCount(tilesetA))
        assertFalse(registry().isReferenced(tilesetA))
        assertTrue(registry().snapshot().isEmpty())
    }

    @Test fun releaseOfAnAbsentPairReturnsFalse() {
        assertFalse(registry().release(tilesetA, "region-north"))
        registry().acquire(tilesetA, "region-north")
        assertFalse(registry().release(tilesetA, "region-south"))
        assertFalse(registry().release(tilesetB, "region-north"))
        assertEquals(1, registry().referenceCount(tilesetA))
    }

    @Test fun invalidIdsAreRejected() {
        for (bad in listOf("", "xyz", "A".repeat(64), "a".repeat(63), "a".repeat(65))) {
            assertThrows(IllegalArgumentException::class.java) { registry().acquire(bad, "region") }
            assertThrows(IllegalArgumentException::class.java) { registry().referenceCount(bad) }
        }
        for (bad in listOf("", "a/b", "a\\b", "x".repeat(161))) {
            assertThrows(IllegalArgumentException::class.java) { registry().acquire(tilesetA, bad) }
        }
    }

    @Test fun clearDropsAllReferencesForOneTileset() {
        registry().acquire(tilesetA, "region-north")
        registry().acquire(tilesetB, "region-north")
        assertTrue(registry().clear(tilesetA))
        assertEquals(0, registry().referenceCount(tilesetA))
        assertEquals(1, registry().referenceCount(tilesetB))
        assertFalse(registry().clear(tilesetA))
    }

    @Test fun prunableListsOnlyZeroReferenceTilesets() {
        registry().acquire(tilesetA, "region-north")
        assertEquals(listOf(tilesetB), registry().prunableTilesets(listOf(tilesetB, tilesetA)))
        // A tileset with no registry entry at all has zero references.
        assertEquals(listOf("c".repeat(64)), registry().prunableTilesets(listOf("c".repeat(64))))
        assertTrue(registry().prunableTilesets(emptyList()).isEmpty())
    }

    @Test fun corruptRegistryBlocksEveryReadAndMutation() {
        registry().acquire(tilesetA, "region-north")
        File(directory, TilesetRefcountRegistry.REGISTRY_FILE_NAME).writeText("{ not json")
        assertThrows(IllegalStateException::class.java) { registry().referenceCount(tilesetA) }
        assertThrows(IllegalStateException::class.java) { registry().referrers(tilesetA) }
        assertThrows(IllegalStateException::class.java) { registry().snapshot() }
        assertThrows(IllegalStateException::class.java) { registry().acquire(tilesetB, "region") }
        assertThrows(IllegalStateException::class.java) { registry().release(tilesetA, "region-north") }
        assertThrows(IllegalStateException::class.java) { registry().prunableTilesets(listOf(tilesetA)) }
    }

    @Test fun corruptRegistryShapeBlocksToo() {
        // Parses as JSON but fails shape validation (bad tileset id key).
        File(directory, TilesetRefcountRegistry.REGISTRY_FILE_NAME).writeText("""{"not-a-tileset": ["region"]}""")
        assertThrows(IllegalStateException::class.java) { registry().referenceCount(tilesetA) }
    }

    @Test fun clearAllDeletesTheRegistryFile() {
        registry().acquire(tilesetA, "region-north")
        assertTrue(registry().clearAll())
        assertFalse(File(directory, TilesetRefcountRegistry.REGISTRY_FILE_NAME).exists())
        assertEquals(0, registry().referenceCount(tilesetA))
        assertFalse(registry().clearAll())
    }

    // Manager integration: the registry fits the pack model — prune works on
    // registered packs and never deletes a referenced one.

    @Test fun pruneDeletesOnlyUnreferencedPacks() {
        val kept = manager().register("kept.pmtiles", pm(1).inputStream())
        val dropped = manager().register("dropped.mbtiles", mb(2).inputStream())
        manager().refcountRegistry.acquire(kept.id, "region-north")
        assertEquals(listOf(dropped), manager().pruneUnreferencedPacks())
        assertEquals(listOf(kept), manager().packs())
        assertFalse(File(directory, "${dropped.id}.mbtiles").exists())
        assertFalse(File(directory, "${dropped.id}.pack.json").exists())
        assertTrue(manager().file(kept).isFile)
    }

    @Test fun pruneWithNoReferencesDeletesAllPacks() {
        val first = manager().register("first.pmtiles", pm(1).inputStream())
        val second = manager().register("second.mbtiles", mb(2).inputStream())
        assertEquals(listOf(first, second).sortedBy { it.id }, manager().pruneUnreferencedPacks().sortedBy { it.id })
        assertTrue(manager().packs().isEmpty())
    }

    @Test fun pruneNeverDeletesAReferencedPack() {
        val pack = manager().register("only.pmtiles", pm(1).inputStream())
        manager().refcountRegistry.acquire(pack.id, "region-north")
        assertTrue(manager().pruneUnreferencedPacks().isEmpty())
        assertEquals(listOf(pack), manager().packs())
    }

    @Test fun pruneOnAnEmptyDirectoryReturnsEmpty() {
        assertTrue(manager().pruneUnreferencedPacks().isEmpty())
    }

    @Test fun pruneWithCorruptRegistryRefusesAndDeletesNothing() {
        val pack = manager().register("only.pmtiles", pm(1).inputStream())
        File(directory, TilesetRefcountRegistry.REGISTRY_FILE_NAME).writeText("{ not json")
        assertThrows(IllegalStateException::class.java) { manager().pruneUnreferencedPacks() }
        assertEquals(listOf(pack), manager().packs())
        assertTrue(manager().file(pack).isFile)
    }

    @Test fun removeClearsReferencesSoTheyDoNotDangle() {
        val pack = manager().register("only.pmtiles", pm(1).inputStream())
        manager().refcountRegistry.acquire(pack.id, "region-north")
        manager().remove(pack)
        assertEquals(0, manager().refcountRegistry.referenceCount(pack.id))
        assertTrue(manager().refcountRegistry.snapshot().isEmpty())
    }

    @Test fun releasedLastReferenceMakesPackPrunableAgain() {
        val pack = manager().register("only.pmtiles", pm(1).inputStream())
        manager().refcountRegistry.acquire(pack.id, "region-north")
        assertTrue(manager().pruneUnreferencedPacks().isEmpty())
        assertTrue(manager().refcountRegistry.release(pack.id, "region-north"))
        assertEquals(listOf(pack), manager().pruneUnreferencedPacks())
    }
}
