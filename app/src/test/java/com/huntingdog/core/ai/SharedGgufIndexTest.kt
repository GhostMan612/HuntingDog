// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.*
import org.junit.Test

class SharedGgufIndexTest {
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val hashC = "c".repeat(64)

    private fun entry(file: String, sha256: String, name: String = "Model") =
        SharedModelEntry(
            file = file, name = name, sha256 = sha256, paramsB = 0.8,
            quant = "Q4_K_M", bytes = 596_000_000, addedBy = "com.huntingdog"
        )

    @Test fun parseEncodeRoundTripMatchesSpecSchema() {
        val index = SharedModelsIndex(
            version = 1,
            updatedAt = "2026-12-06T12:00:00Z",
            updatedBy = "com.huntingdog",
            models = listOf(
                SharedModelEntry(
                    file = "qwen3.5-0.8b-q4_k_m.gguf", name = "Qwen3.5-0.8B",
                    sourceUrl = "https://huggingface.co/example",
                    sha256 = hashA, paramsB = 0.8, quant = "Q4_K_M", bytes = 596_000_000,
                    addedBy = "com.huntingdog", addedAt = "2026-12-06T12:00:00Z",
                    verifiedAt = "2026-12-06T12:00:00Z"
                ),
                entry("lfm3-1.7b-q4_k_m.gguf", hashB, "LFM3-1.7B")
            )
        )
        assertEquals(index, SharedGgufIndex.parse(SharedGgufIndex.encode(index)))
    }

    @Test fun unknownFieldsAreIgnored() {
        val text = """
            {"version":1,"updated_at":"2026-12-06T12:00:00Z","updated_by":"com.huntingdog",
             "future_field":{"nested":true},
             "models":[{"file":"qwen3.5-0.8b-q4_k_m.gguf","name":"Qwen3.5-0.8B",
               "sha256":"$hashA","params_b":0.8,"quant":"Q4_K_M","bytes":596000000,
               "added_by":"com.huntingdog","added_at":"","verified_at":"",
               "source_url":"","future_entry_field":42}]}
        """.trimIndent()
        val parsed = SharedGgufIndex.parse(text)
        assertEquals(1, parsed.models.size)
        assertEquals("qwen3.5-0.8b-q4_k_m.gguf", parsed.models[0].file)
        assertEquals(hashA, parsed.models[0].sha256)
    }

    @Test fun malformedJsonYieldsEmptyVersion1Index() {
        for (text in listOf("", "{not json", "[1,2,3]", "\"just a string\"", "{\"version\":1}")) {
            val parsed = SharedGgufIndex.parse(text)
            if (text == "{\"version\":1}") {
                assertEquals(1, parsed.version)
                assertTrue(parsed.models.isEmpty())
            } else {
                assertEquals(SharedModelsIndex(), parsed)
            }
        }
    }

    @Test fun mergeIncomingWinsBySha256AndPreservesBaseOrder() {
        val base = SharedModelsIndex(
            models = listOf(entry("a.gguf", hashA, "A-old"), entry("b.gguf", hashB, "B-old"))
        )
        val incoming = SharedModelsIndex(
            updatedAt = "2026-12-06T13:00:00Z", updatedBy = "com.other",
            models = listOf(
                entry("b-new.gguf", hashB, "B-new"),
                entry("c.gguf", hashC, "C-new"),
                entry("no-hash.gguf", "", "NoHash"),
                entry("bad-hash.gguf", "not-a-hash", "BadHash")
            )
        )
        val merged = SharedGgufIndex.mergeOnRead(base, incoming)
        assertEquals(listOf("A-old", "B-new", "C-new"), merged.models.map { it.name })
        assertEquals("b-new.gguf", merged.models[1].file) // replacement in place, not appended
        assertEquals("2026-12-06T13:00:00Z", merged.updatedAt)
        assertEquals("com.other", merged.updatedBy)
    }

    @Test fun mergeDropsHashLessBaseEntries() {
        val base = SharedModelsIndex(models = listOf(entry("no-hash.gguf", "", "NoHash"), entry("a.gguf", hashA)))
        val merged = SharedGgufIndex.mergeOnRead(base, SharedModelsIndex())
        assertEquals(listOf(hashA), merged.models.map { it.sha256 })
    }

    @Test fun mergeMatchesHashesCaseInsensitively() {
        val base = SharedModelsIndex(models = listOf(entry("a.gguf", hashA.uppercase())))
        val incoming = SharedModelsIndex(models = listOf(entry("a-new.gguf", hashA)))
        assertEquals(listOf("a-new.gguf"), SharedGgufIndex.mergeOnRead(base, incoming).models.map { it.file })
    }

    @Test fun verifiedEntriesDropsHashLessAndTraversalFilenames() {
        val index = SharedModelsIndex(
            models = listOf(
                entry("qwen3.5-0.8b-q4_k_m.gguf", hashA),
                entry("no-hash.gguf", ""),
                entry("bad-hash.gguf", "z".repeat(64)),
                entry("../evil.gguf", hashB),
                entry("sub/model.gguf", hashB),
                entry("..\\evil.gguf", hashB),
                entry(".", hashB),
                entry("..", hashB)
            )
        )
        with(SharedGgufIndex) {
            assertEquals(listOf("qwen3.5-0.8b-q4_k_m.gguf"), index.verifiedEntries().map { it.file })
        }
    }

    @Test fun isBareFilenameRules() {
        assertTrue(SharedGgufIndex.isBareFilename("qwen3.5-0.8b-q4_k_m.gguf"))
        for (bad in listOf("", " ", ".", "..", "a/b.gguf", "a\\b.gguf", "/abs.gguf")) {
            assertFalse("expected not bare: '$bad'", SharedGgufIndex.isBareFilename(bad))
        }
        assertTrue(SharedGgufIndex.isValidSha256(hashA))
        assertTrue(SharedGgufIndex.isValidSha256(hashA.uppercase()))
        assertFalse(SharedGgufIndex.isValidSha256("a".repeat(63)))
        assertFalse(SharedGgufIndex.isValidSha256("g".repeat(64)))
        assertFalse(SharedGgufIndex.isValidSha256(""))
    }

    // ---- deletion-guard leases (spec D13) ----

    private fun lease(pkg: String, file: String, lastOpen: String) =
        SharedModelLease(packageName = pkg, file = file, lastOpen = lastOpen)

    private val now = java.time.Instant.parse("2026-12-07T00:00:00Z")

    @Test fun leasesParseEncodeRoundTrip() {
        val index = SharedModelsIndex(
            models = listOf(entry("a.gguf", hashA)),
            leases = listOf(lease("com.huntingdog", "a.gguf", "2026-12-06T12:00:00Z"))
        )
        assertEquals(index, SharedGgufIndex.parse(SharedGgufIndex.encode(index)))
    }

    @Test fun corruptLeasesArrayMeansNoGuardNotLoadFailure() {
        // A non-array leases value: the models survive, the guard is off.
        val badArray = """{"version":1,"models":[{"file":"a.gguf","sha256":"$hashA"}],"leases":"junk"}"""
        val parsed = SharedGgufIndex.parse(badArray)
        assertEquals(listOf("a.gguf"), parsed.models.map { it.file })
        assertTrue(parsed.leases.isEmpty())
        // One corrupt element is skipped; the good lease survives.
        val badElement = """{"version":1,"models":[],"leases":[
            {"package":"com.huntingdog","file":"a.gguf","last_open":"2026-12-06T12:00:00Z"},
            {"package":"com.other","file":"a.gguf"}
        ]}"""
        val parsed2 = SharedGgufIndex.parse(badElement)
        assertEquals(listOf("com.huntingdog"), parsed2.leases.map { it.packageName })
    }

    @Test fun withLeaseUpsertsOnePerPackageFileAndRefreshes() {
        val base = SharedModelsIndex(
            leases = listOf(lease("com.huntingdog", "a.gguf", "2026-12-01T00:00:00Z"))
        )
        val refreshed = SharedGgufIndex.withLease(base, "com.huntingdog", "a.gguf", now)
        assertEquals(1, refreshed.leases.size)
        assertEquals("2026-12-07T00:00:00Z", refreshed.leases[0].lastOpen)
        assertEquals("com.huntingdog", refreshed.updatedBy)
        val added = SharedGgufIndex.withLease(refreshed, "com.other", "a.gguf", now)
        assertEquals(2, added.leases.size)
        // A different file is a different lease, even for the same package.
        val otherFile = SharedGgufIndex.withLease(added, "com.huntingdog", "b.gguf", now)
        assertEquals(3, otherFile.leases.size)
        // Blank package or file writes nothing.
        assertEquals(otherFile, SharedGgufIndex.withLease(otherFile, "", "c.gguf", now))
        assertEquals(otherFile, SharedGgufIndex.withLease(otherFile, "com.huntingdog", "", now))
    }

    @Test fun leaseStaleAfterThirtyDays() {
        val fresh = lease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z")
        assertFalse(SharedGgufIndex.isLeaseStale(fresh, now))
        val exactlyThirty = lease("com.huntingdog", "a.gguf", "2026-11-07T00:00:00Z")
        assertFalse(SharedGgufIndex.isLeaseStale(exactlyThirty, now))
        val thirtyDaysPlusOneSecond = lease("com.huntingdog", "a.gguf", "2026-11-06T23:59:59Z")
        assertTrue(SharedGgufIndex.isLeaseStale(thirtyDaysPlusOneSecond, now))
        val old = lease("com.huntingdog", "a.gguf", "2026-10-01T00:00:00Z")
        assertTrue(SharedGgufIndex.isLeaseStale(old, now))
        // Future timestamp (clock skew) is live, never stale.
        val future = lease("com.huntingdog", "a.gguf", "2027-01-01T00:00:00Z")
        assertFalse(SharedGgufIndex.isLeaseStale(future, now))
        // Unparseable timestamp is live: a corrupt timestamp must not
        // quietly unblock a deletion.
        val corrupt = lease("com.huntingdog", "a.gguf", "not a timestamp")
        assertFalse(SharedGgufIndex.isLeaseStale(corrupt, now))
    }

    @Test fun liveLeasesForFiltersByFileAndStaleness() {
        val index = SharedModelsIndex(
            leases = listOf(
                lease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.other", "a.gguf", "2026-10-01T00:00:00Z"), // stale
                lease("com.huntingdog", "b.gguf", "2026-12-06T00:00:00Z")
            )
        )
        val live = SharedGgufIndex.liveLeasesFor(index, "a.gguf", now)
        assertEquals(listOf("com.huntingdog"), live.map { it.packageName })
        assertTrue(SharedGgufIndex.liveLeasesFor(index, "missing.gguf", now).isEmpty())
    }

    @Test fun withoutLeasesForRemovesOnlyThatFile() {
        val index = SharedModelsIndex(
            leases = listOf(
                lease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.other", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.huntingdog", "b.gguf", "2026-12-06T00:00:00Z")
            )
        )
        val removed = SharedGgufIndex.withoutLeasesFor(index, "a.gguf")
        assertEquals(listOf("b.gguf"), removed.leases.map { it.file })
    }

    @Test fun mergeOnReadMergesLeasesNewestWins() {
        val base = SharedModelsIndex(
            leases = listOf(
                lease("com.huntingdog", "a.gguf", "2026-12-01T00:00:00Z"),
                lease("com.other", "a.gguf", "2026-12-02T00:00:00Z")
            )
        )
        val incoming = SharedModelsIndex(
            leases = listOf(
                lease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z"), // newer wins
                lease("com.third", "b.gguf", "2026-12-03T00:00:00Z") // genuinely new
            )
        )
        val merged = SharedGgufIndex.mergeOnRead(base, incoming).leases
        assertEquals(3, merged.size)
        assertEquals(
            "2026-12-06T00:00:00Z",
            merged.first { it.packageName == "com.huntingdog" }.lastOpen
        )
    }

    // ---- rescan-rebuild (spec D12) ----

    private fun scannedInfo(file: String, sha256: String, verified: Boolean = false) =
        SharedModelInfo(
            file = file, name = file, arch = "qwen3", quant = "Q4_K_M", paramsB = 0.8,
            paramsSource = "header", bytes = 596_000_000, sha256 = sha256,
            verified = verified, source = SharedModelSource.HEADER, recognized = true
        )

    @Test fun rebuildFromScanCreatesEntriesForNewFiles() {
        val rebuilt = SharedGgufIndex.rebuildFromScan(
            SharedModelsIndex(),
            listOf(scannedInfo("a.gguf", hashA), scannedInfo("b.gguf", hashB)),
            "com.huntingdog", now
        )
        assertEquals(listOf("a.gguf", "b.gguf"), rebuilt.models.map { it.file })
        assertEquals("com.huntingdog", rebuilt.updatedBy)
        assertEquals("2026-12-07T00:00:00Z", rebuilt.updatedAt)
        // New entries are unverified: the loader verifies on first load.
        assertTrue(rebuilt.models.all { it.verifiedAt.isEmpty() })
    }

    @Test fun rebuildFromScanPreservesMetadataAndFollowsRenames() {
        val existing = SharedModelsIndex(
            models = listOf(
                entry("old-name.gguf", hashA, "A").copy(
                    sourceUrl = "https://example.invalid/a", addedBy = "com.other",
                    addedAt = "2026-12-01T00:00:00Z", verifiedAt = "2026-12-02T00:00:00Z"
                )
            ),
            leases = listOf(lease("com.huntingdog", "old-name.gguf", "2026-12-06T00:00:00Z"))
        )
        val rebuilt = SharedGgufIndex.rebuildFromScan(
            existing,
            listOf(scannedInfo("new-name.gguf", hashA, verified = true)),
            "com.huntingdog", now
        )
        assertEquals(listOf("new-name.gguf"), rebuilt.models.map { it.file })
        val kept = rebuilt.models[0]
        assertEquals("https://example.invalid/a", kept.sourceUrl)
        assertEquals("com.other", kept.addedBy)
        assertEquals("2026-12-02T00:00:00Z", kept.verifiedAt)
        // The lease follows the rename: same file, new name.
        assertEquals(listOf("new-name.gguf"), rebuilt.leases.map { it.file })
    }

    @Test fun rebuildFromScanDropsMissingFilesAndTheirLeases() {
        val existing = SharedModelsIndex(
            models = listOf(entry("a.gguf", hashA), entry("gone.gguf", hashB)),
            leases = listOf(
                lease("com.huntingdog", "a.gguf", "2026-12-06T00:00:00Z"),
                lease("com.huntingdog", "gone.gguf", "2026-12-06T00:00:00Z")
            )
        )
        val rebuilt = SharedGgufIndex.rebuildFromScan(
            existing, listOf(scannedInfo("a.gguf", hashA)), "com.huntingdog", now
        )
        assertEquals(listOf("a.gguf"), rebuilt.models.map { it.file })
        assertEquals(listOf("a.gguf"), rebuilt.leases.map { it.file })
    }

    @Test fun rebuildFromScanKeepsEntryForUnhashableKnownFile() {
        val existing = SharedModelsIndex(
            models = listOf(entry("a.gguf", hashA, "A").copy(verifiedAt = "2026-12-02T00:00:00Z"))
        )
        // The file could not be hashed this scan (I/O failure): the verified
        // entry survives instead of being dropped as "unknown".
        val rebuilt = SharedGgufIndex.rebuildFromScan(
            existing, listOf(scannedInfo("a.gguf", "")), "com.huntingdog", now
        )
        assertEquals(listOf("a.gguf"), rebuilt.models.map { it.file })
        assertEquals("2026-12-02T00:00:00Z", rebuilt.models[0].verifiedAt)
        // An unhashable file with no prior entry gains no entry (nothing keys it).
        val fresh = SharedGgufIndex.rebuildFromScan(
            SharedModelsIndex(), listOf(scannedInfo("new.gguf", "")), "com.huntingdog", now
        )
        assertTrue(fresh.models.isEmpty())
    }
}
