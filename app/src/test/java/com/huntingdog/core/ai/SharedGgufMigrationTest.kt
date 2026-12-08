// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Piece 3 of the shared GGUF store: the one-time legacy
 * migration (spec §9, D8).
 *
 * Pure JVM only: the migration's Android seams (SAF copy, shared-folder
 * hash, index write) are constructor lambdas, so every test here drives
 * [SharedGgufMigration] with fakes — a temp legacy dir, a temp shared dir,
 * and a [FakeShared] that copies/hashes/deletes plain files. The real seams
 * live in [SharedGgufMigration.create] and are covered by the device test.
 * The ordering guarantee (copy → verify → delete original) is proved by the
 * failure tests: a failed verify or a failed copy always leaves the
 * original on disk with no moved marker.
 */
class SharedGgufMigrationTest {

    companion object {
        private const val HASH_A = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1"
        private const val VERSION_1 = 1L
        private const val VERSION_2 = 2L
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun tempDir(prefix: String): File =
        java.nio.file.Files.createTempDirectory(prefix).toFile()

    private fun legacyFile(dir: File, name: String, bytes: ByteArray): File {
        val file = File(dir, name)
        file.writeBytes(bytes)
        return file
    }

    /** A fake shared folder: plain files in a temp dir, with failure switches. */
    private class FakeShared(val dir: File) {
        val copies = mutableListOf<String>()
        var failCopyNames = emptySet<String>()
        var wrongHashOnVerify = false
        var failDeleteLegacy = false
        var failUpdateIndex = false
        val indexUpdates = mutableListOf<Pair<LegacyMigrationCandidate, GgufHeader?>>()
        val deletedShared = mutableListOf<String>()

        fun copy(candidate: LegacyMigrationCandidate): String? {
            if (candidate.file.name in failCopyNames) return null
            candidate.file.copyTo(File(dir, candidate.file.name), overwrite = true)
            copies.add(candidate.file.name)
            return candidate.file.name
        }

        fun hashShared(name: String): String? {
            val file = File(dir, name)
            if (!file.isFile) return null
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            return if (wrongHashOnVerify) "0".repeat(64) else hash
        }

        fun deleteShared(name: String) {
            deletedShared.add(name)
            File(dir, name).delete()
        }
    }

    private fun migration(
        legacyDir: File,
        markersDir: File,
        fake: FakeShared,
        sharedHashes: Set<String> = emptySet(),
        versionCode: Long = VERSION_1,
        hashFile: (File) -> String? = { file ->
            runCatching { sha256(file.readBytes()) }.getOrNull()
        }
    ): SharedGgufMigration = SharedGgufMigration(
        legacyDir = legacyDir,
        markersDir = markersDir,
        currentVersionCode = versionCode,
        sharedSha256s = { sharedHashes },
        hashFile = hashFile,
        parseHeader = { file ->
            runCatching { file.inputStream().use { GgufHeaderParser.parse(it) } }.getOrNull()
        },
        copyToShared = fake::copy,
        hashShared = fake::hashShared,
        deleteShared = fake::deleteShared,
        deleteLegacy = { file -> if (fake.failDeleteLegacy) false else file.delete() },
        updateIndex = { candidate, header ->
            if (fake.failUpdateIndex) error("index write failed")
            fake.indexUpdates.add(candidate to header)
        }
    )

    private fun twoModelFixture(): Triple<File, File, File> {
        val root = tempDir("migration-test")
        val legacy = File(root, "legacy").apply { mkdirs() }
        val shared = File(root, "shared").apply { mkdirs() }
        return Triple(root, legacy, shared)
    }

    // ---- plan building ----

    @Test fun buildPlanListsOnlyGgufFilesCaseInsensitive() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val bytes = minimalGguf()
            legacyFile(legacy, "a.gguf", bytes)
            legacyFile(legacy, "B.GGUF", bytes)
            legacyFile(legacy, "notes.txt", bytes)
            legacyFile(legacy, "partial.gguf.partial", bytes)
            File(legacy, "c.gguf").mkdir()
            val plan = migration(legacy, root, FakeShared(shared)).buildPlan()
            assertEquals(listOf("B.GGUF", "a.gguf"), plan.candidates.map { it.file.name }.sorted())
            assertEquals(2, plan.candidates.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun buildPlanFlagsAlreadySharedByHashCaseInsensitive() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val bytes = minimalGguf()
            val file = legacyFile(legacy, "lite-abc.gguf", bytes)
            val hash = sha256(bytes)
            val plan = migration(legacy, root, FakeShared(shared), sharedHashes = setOf(hash.uppercase())).buildPlan()
            val candidate = plan.candidates.single()
            assertEquals(file.absolutePath, candidate.file.absolutePath)
            assertEquals(hash, candidate.sha256)
            assertTrue(candidate.alreadyInSharedFolder)
            assertEquals("Qwen3.5-0.8B", candidate.name)
            assertEquals(bytes.size.toLong(), candidate.bytes)
            assertNotNull(plan.headers[file.absolutePath])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun buildPlanKeepsUnhashableFileWithEmptySha() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val plan = migration(legacy, root, FakeShared(shared), hashFile = { null }).buildPlan()
            val candidate = plan.candidates.single()
            assertEquals("", candidate.sha256)
            assertFalse(candidate.alreadyInSharedFolder)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun buildPlanUsesHeaderNameAndFallsBackToFilenameStem() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            legacyFile(legacy, "mystery-model.gguf", "not a gguf at all".toByteArray(Charsets.UTF_8))
            val plan = migration(legacy, root, FakeShared(shared)).buildPlan()
            val byName = plan.candidates.associateBy { it.file.name }
            assertEquals("Qwen3.5-0.8B", byName.getValue("lite-abc.gguf").name)
            assertEquals("mystery-model", byName.getValue("mystery-model.gguf").name)
            assertEquals(1, plan.headers.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun buildPlanOnMissingLegacyDirIsEmpty() {
        val root = tempDir("migration-test")
        try {
            val plan = migration(File(root, "no-such-dir"), root, FakeShared(File(root, "shared"))).buildPlan()
            assertTrue(plan.candidates.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- decide ----

    @Test fun decideMoveAllMovesEveryCandidate() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            legacyFile(legacy, "a.gguf", minimalGguf())
            legacyFile(legacy, "b.gguf", minimalGguf())
            val m = migration(legacy, root, FakeShared(shared))
            val plan = m.buildPlan()
            val decisions = m.decide(plan, choices = emptyMap(), moveAll = true)
            assertEquals(2, decisions.size)
            assertTrue(decisions.values.all { it == MigrationChoice.MOVE })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun decideHonoursPerModelChoices() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val a = legacyFile(legacy, "a.gguf", minimalGguf())
            val b = legacyFile(legacy, "b.gguf", minimalGguf())
            val m = migration(legacy, root, FakeShared(shared))
            val plan = m.buildPlan()
            val decisions = m.decide(
                plan,
                choices = mapOf(a.absolutePath to MigrationChoice.MOVE, b.absolutePath to MigrationChoice.SKIP),
                moveAll = false
            )
            assertEquals(MigrationChoice.MOVE, decisions[a.absolutePath])
            assertEquals(MigrationChoice.SKIP, decisions[b.absolutePath])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun decideIgnoresChoicesForPathsNotInPlan() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            legacyFile(legacy, "a.gguf", minimalGguf())
            val m = migration(legacy, root, FakeShared(shared))
            val plan = m.buildPlan()
            val decisions = m.decide(
                plan,
                choices = mapOf("/no/such/model.gguf" to MigrationChoice.MOVE),
                moveAll = false
            )
            assertTrue(decisions.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- markers / re-prompt rules ----

    private fun candidateFor(path: String) = LegacyMigrationCandidate(
        file = File(path), name = "Model", bytes = 100, sha256 = HASH_A, alreadyInSharedFolder = false
    )

    @Test fun needsPromptTrueWithNoMarkers() {
        assertTrue(
            SharedGgufMigrationLogic.needsPrompt(
                candidateFor("/legacy/a.gguf"), MigrationMarkers(), VERSION_1
            )
        )
    }

    @Test fun needsPromptFalseAfterMoved() {
        val markers = MigrationMarkers(moved = mapOf("/legacy/a.gguf" to VERSION_1))
        assertFalse(
            SharedGgufMigrationLogic.needsPrompt(candidateFor("/legacy/a.gguf"), markers, VERSION_2)
        )
    }

    @Test fun needsPromptFalseAfterDeclineAtSameVersion() {
        val markers = MigrationMarkers(declined = mapOf("/legacy/a.gguf" to VERSION_1))
        assertFalse(
            SharedGgufMigrationLogic.needsPrompt(candidateFor("/legacy/a.gguf"), markers, VERSION_1)
        )
    }

    @Test fun needsPromptTrueAfterDeclineAtOlderVersion() {
        val markers = MigrationMarkers(declined = mapOf("/legacy/a.gguf" to VERSION_1))
        assertTrue(
            SharedGgufMigrationLogic.needsPrompt(candidateFor("/legacy/a.gguf"), markers, VERSION_2)
        )
    }

    @Test fun needsPromptFalseAfterDeclineAtNewerVersion() {
        // Downgrade: the user declined at a newer build; nothing changed.
        val markers = MigrationMarkers(declined = mapOf("/legacy/a.gguf" to VERSION_2))
        assertFalse(
            SharedGgufMigrationLogic.needsPrompt(candidateFor("/legacy/a.gguf"), markers, VERSION_1)
        )
    }

    @Test fun markerStoreRoundTripIgnoresMalformedLinesAndLastWins() {
        val root = tempDir("migration-markers")
        try {
            SharedGgufMigrationMarkers.recordDeclined(root, "/legacy/a.gguf", VERSION_1)
            SharedGgufMigrationMarkers.recordMoved(root, "/legacy/b.gguf", VERSION_1)
            // Decline then move for the same path: the move wins.
            SharedGgufMigrationMarkers.recordDeclined(root, "/legacy/c.gguf", VERSION_1)
            SharedGgufMigrationMarkers.recordMoved(root, "/legacy/c.gguf", VERSION_2)
            // Garbage lines must not break the decode.
            File(root, SharedGgufMigrationMarkers.FILE_NAME).appendText(
                "garbage line\nmoved||not-a-version\ndeclined|/legacy/d.gguf|NaN\n"
            )
            val loaded = SharedGgufMigrationMarkers.load(root)
            assertEquals(mapOf("/legacy/b.gguf" to VERSION_1, "/legacy/c.gguf" to VERSION_2), loaded.moved)
            assertEquals(mapOf("/legacy/a.gguf" to VERSION_1), loaded.declined)
            // Removing a marker forgets it.
            SharedGgufMigrationMarkers.remove(root, "/legacy/b.gguf")
            assertFalse("/legacy/b.gguf" in SharedGgufMigrationMarkers.load(root).moved)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun pendingPlanFiltersMovedAndSameVersionDeclines() {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val a = legacyFile(legacy, "a.gguf", minimalGguf())
            val b = legacyFile(legacy, "b.gguf", minimalGguf())
            legacyFile(legacy, "c.gguf", minimalGguf())
            SharedGgufMigrationMarkers.recordMoved(root, a.absolutePath, VERSION_1)
            SharedGgufMigrationMarkers.recordDeclined(root, b.absolutePath, VERSION_1)
            val pending = migration(legacy, root, FakeShared(shared)).pendingPlan()
            assertEquals(listOf("c.gguf"), pending.candidates.map { it.file.name })
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- execute ----

    @Test fun executeMoveCopiesVerifiesDeletesOriginalRecordsMarkerAndIndex() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val bytes = minimalGguf()
            val file = legacyFile(legacy, "lite-abc.gguf", bytes)
            val fake = FakeShared(shared)
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val decisions = m.decide(plan, emptyMap(), moveAll = true)
            val outcomes = m.execute(plan, decisions)
            assertEquals(1, outcomes.size)
            val moved = outcomes.single() as MigrationOutcome.Moved
            assertEquals("lite-abc.gguf", moved.sharedFile)
            assertFalse("Original must be deleted after a verified copy", file.exists())
            val copied = File(shared, "lite-abc.gguf")
            assertTrue(copied.isFile)
            assertEquals(sha256(bytes), sha256(copied.readBytes()))
            assertEquals(mapOf(file.absolutePath to VERSION_1), m.markers().moved)
            assertEquals(1, fake.indexUpdates.size)
            assertEquals(file.absolutePath, fake.indexUpdates.single().first.file.absolutePath)
            assertNotNull(fake.indexUpdates.single().second)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveSkipsAlreadySharedWithoutCopyOrDelete() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val bytes = minimalGguf()
            val file = legacyFile(legacy, "lite-abc.gguf", bytes)
            val fake = FakeShared(shared)
            val m = migration(legacy, root, fake, sharedHashes = setOf(sha256(bytes)))
            val plan = m.buildPlan()
            assertTrue(plan.candidates.single().alreadyInSharedFolder)
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            assertEquals(MigrationOutcome.SkippedAlreadyShared(plan.candidates.single()), outcomes.single())
            assertTrue("Original stays: the model was already shared", file.exists())
            assertTrue("No duplicate copy is made", fake.copies.isEmpty())
            assertEquals(mapOf(file.absolutePath to VERSION_1), m.markers().moved)
            assertTrue("No index write for an already-shared file", fake.indexUpdates.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveWithFailedVerifyKeepsOriginalAndRemovesBadCopy() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared).apply { wrongHashOnVerify = true }
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            val failed = outcomes.single() as MigrationOutcome.Failed
            assertTrue(failed.reason.contains("failed verification"))
            assertTrue("Original survives a failed verify", file.exists())
            assertFalse("Bad copy is removed", File(shared, "lite-abc.gguf").exists())
            assertEquals(listOf("lite-abc.gguf"), fake.deletedShared)
            assertTrue("No moved marker on failure", m.markers().moved.isEmpty())
            assertTrue(fake.indexUpdates.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveWithFailedCopyKeepsOriginalAndMarksNothing() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared).apply { failCopyNames = setOf("lite-abc.gguf") }
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            val failed = outcomes.single() as MigrationOutcome.Failed
            assertTrue(failed.reason.contains("Copy to the shared folder failed"))
            assertTrue("Original survives a failed copy", file.exists())
            assertTrue(m.markers().moved.isEmpty())
            assertTrue(m.markers().declined.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveWithFailedDeleteKeepsBothAndMarksNothing() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared).apply { failDeleteLegacy = true }
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            val failed = outcomes.single() as MigrationOutcome.Failed
            assertTrue(failed.reason.contains("could not be deleted"))
            assertTrue("Original stays when its delete fails", file.exists())
            assertTrue("Verified copy stays", File(shared, "lite-abc.gguf").isFile)
            assertTrue("No moved marker: the next prompt resolves it as already-shared", m.markers().moved.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeSkipRecordsDeclineAndTouchesNothing() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared)
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val decisions = m.decide(
                plan, mapOf(file.absolutePath to MigrationChoice.SKIP), moveAll = false
            )
            val outcomes = m.execute(plan, decisions)
            assertEquals(MigrationOutcome.Declined(plan.candidates.single()), outcomes.single())
            assertTrue("A declined file keeps working from its legacy path", file.exists())
            assertTrue(fake.copies.isEmpty())
            assertTrue(fake.indexUpdates.isEmpty())
            assertEquals(mapOf(file.absolutePath to VERSION_1), m.markers().declined)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeContinuesAfterOneFailure() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val bad = legacyFile(legacy, "a.gguf", minimalGguf())
            val good = legacyFile(legacy, "b.gguf", minimalGguf())
            val fake = FakeShared(shared).apply { failCopyNames = setOf("a.gguf") }
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            assertEquals(2, outcomes.size)
            assertTrue(outcomes[0] is MigrationOutcome.Failed)
            assertTrue(outcomes[1] is MigrationOutcome.Moved)
            assertTrue("Failed model keeps its original", bad.exists())
            assertFalse("Good model moved", good.exists())
            assertEquals(mapOf(good.absolutePath to VERSION_1), m.markers().moved)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeSkipsUndecidedModels() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val a = legacyFile(legacy, "a.gguf", minimalGguf())
            val b = legacyFile(legacy, "b.gguf", minimalGguf())
            val fake = FakeShared(shared)
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val decisions = m.decide(
                plan, mapOf(a.absolutePath to MigrationChoice.MOVE), moveAll = false
            )
            val outcomes = m.execute(plan, decisions)
            assertEquals(1, outcomes.size)
            assertTrue(outcomes.single() is MigrationOutcome.Moved)
            assertTrue("Undecided model is untouched", b.exists())
            assertTrue(b.absolutePath !in m.markers().moved)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveWithUnhashableCandidateFailsWithoutTouchingFile() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared)
            val m = migration(legacy, root, fake, hashFile = { null })
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            val failed = outcomes.single() as MigrationOutcome.Failed
            assertTrue(failed.reason.contains("Could not compute SHA-256"))
            assertTrue(file.exists())
            assertTrue(fake.copies.isEmpty())
            assertTrue(m.markers().moved.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executeMoveWithFailingIndexWriteStillReportsMoved() = runBlocking {
        val (root, legacy, shared) = twoModelFixture()
        try {
            val file = legacyFile(legacy, "lite-abc.gguf", minimalGguf())
            val fake = FakeShared(shared).apply { failUpdateIndex = true }
            val m = migration(legacy, root, fake)
            val plan = m.buildPlan()
            val outcomes = m.execute(plan, m.decide(plan, emptyMap(), moveAll = true))
            assertTrue(outcomes.single() is MigrationOutcome.Moved)
            assertFalse("The move itself completed", file.exists())
            assertEquals(mapOf(file.absolutePath to VERSION_1), m.markers().moved)
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- Piece 2 addition used by the migration's index write ----

    @Test fun withVerifiedEntrySetsAddedByAndAddedAtForNewEntry() {
        val info = SharedModelInfo(
            file = "lite-abc.gguf", name = "Qwen3.5-0.8B", arch = "qwen3",
            quant = "Q4_K", paramsB = 0.8, paramsSource = "header",
            bytes = 596_000_000, sha256 = HASH_A, verified = true,
            source = SharedModelSource.BOTH, recognized = true
        )
        val updated = SharedGgufLoaderLogic.withVerifiedEntry(
            SharedModelsIndex(), info, HASH_A, "2026-12-06T19:00:00Z", "com.huntingdog",
            addedBy = "com.huntingdog"
        )
        val entry = updated.models.single()
        assertEquals("com.huntingdog", entry.addedBy)
        assertEquals("2026-12-06T19:00:00Z", entry.addedAt)
        assertEquals("2026-12-06T19:00:00Z", entry.verifiedAt)
    }

    @Test fun withVerifiedEntryKeepsOriginalAdderForExistingEntry() {
        val base = SharedModelsIndex(
            models = listOf(
                SharedModelEntry(
                    file = "lite-abc.gguf", name = "Qwen3.5-0.8B", sha256 = HASH_A,
                    addedBy = "com.lexiforge", addedAt = "2026-12-01T00:00:00Z"
                )
            )
        )
        val info = SharedModelInfo(
            file = "lite-abc.gguf", name = "Qwen3.5-0.8B", arch = "qwen3",
            quant = "Q4_K", paramsB = 0.8, paramsSource = "header",
            bytes = 596_000_000, sha256 = HASH_A, verified = true,
            source = SharedModelSource.BOTH, recognized = true
        )
        val updated = SharedGgufLoaderLogic.withVerifiedEntry(
            base, info, HASH_A, "2026-12-06T19:00:00Z", "com.huntingdog",
            addedBy = "com.huntingdog"
        )
        assertEquals("com.lexiforge", updated.models.single().addedBy)
        assertEquals("2026-12-01T00:00:00Z", updated.models.single().addedAt)
    }

    // ---- minimal GGUF fixture (same shape as GgufHeaderParserTest) ----

    private fun minimalGguf(): ByteArray = GgufBuilder().apply {
        bytes("GGUF".toByteArray(Charsets.US_ASCII))
        u32(3)
        u64(1) // one tensor
        u64(3)
        string("general.name"); u32(8); string("Qwen3.5-0.8B")
        string("general.architecture"); u32(8); string("qwen3")
        string("general.file_type"); u32(4); u32(11)
        // token_embd.weight: 1000 x 800_000 = 800,000,000 params = 0.8B
        string("token_embd.weight"); u32(2); u64(1000); u64(800_000); u32(0); u64(0)
    }.build()

    private class GgufBuilder {
        private val out = ByteArrayOutputStream()
        fun bytes(b: ByteArray) = out.write(b)
        fun u32(v: Long) { repeat(4) { out.write(((v shr (8 * it)) and 0xFF).toInt()) } }
        fun u64(v: Long) { repeat(8) { out.write(((v shr (8 * it)) and 0xFF).toInt()) } }
        fun string(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            u64(bytes.size.toLong())
            out.write(bytes)
        }

        fun build(): ByteArray = out.toByteArray()
    }
}
