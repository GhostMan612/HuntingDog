// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.LEGACY_GGUF_MODELS_DIR_NAME
import com.huntingdog.core.ai.MigrationOutcome
import com.huntingdog.core.ai.SharedGgufMigration
import com.huntingdog.core.ai.SharedGgufMigrationLogic
import com.huntingdog.core.ai.SharedGgufMigrationMarkers
import com.huntingdog.core.ai.SharedGgufStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device tests for Piece 3 of the shared GGUF store: the one-time legacy
 * migration (spec §9, D8).
 *
 * What can run on the CI emulator is the no-legacy-models case (a fresh
 * install has nothing to migrate) and the marker rules against a scratch
 * dir — neither needs a SAF grant. The real move needs a grant to a parent
 * holding `.Sovereign_GGUFs`, so it is written out in full but `@Ignore`d,
 * with the manual device spec in its reason — it is a Moto G run, not a
 * faked pass. It uses a tiny synthetic GGUF, never a real 1 GB model and
 * never a download.
 */
@RunWith(AndroidJUnit4::class)
class SharedGgufMigrationDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun pendingPlanIsEmptyWithNoLegacyModels() {
        // Fresh test install: no legacy models exist, so there is nothing to
        // prompt for — and no SAF grant is needed to answer that.
        val migration = SharedGgufMigration.create(context, SharedGgufStore(context))
        val pending = migration.pendingPlan()
        assertTrue(pending.candidates.isEmpty())
    }

    @Test fun markerRulesHoldOnDeviceAgainstAScratchDir() {
        // Hermetic: the scratch dir under cacheDir, never the real marker file.
        val scratch = File(context.cacheDir, "migration-marker-test").apply { mkdirs() }
        try {
            val path = "/legacy/lite-abc.gguf"
            SharedGgufMigrationMarkers.recordDeclined(scratch, path, 1L)
            val markers = SharedGgufMigrationMarkers.load(scratch)
            val candidate = com.huntingdog.core.ai.LegacyMigrationCandidate(
                file = File(path), name = "Model", bytes = 100,
                sha256 = "a1".repeat(32), alreadyInSharedFolder = false
            )
            assertFalse(
                "Same version must not re-prompt",
                SharedGgufMigrationLogic.needsPrompt(candidate, markers, 1L)
            )
            assertTrue(
                "Next app update must re-prompt",
                SharedGgufMigrationLogic.needsPrompt(candidate, markers, 2L)
            )
            SharedGgufMigrationMarkers.recordMoved(scratch, path, 2L)
            assertFalse(
                "A moved model must never re-prompt",
                SharedGgufMigrationLogic.needsPrompt(
                    candidate, SharedGgufMigrationMarkers.load(scratch), 3L
                )
            )
        } finally {
            scratch.deleteRecursively()
        }
    }

    /**
     * MANUAL DEVICE SPEC (Moto G 2025, or an emulator set up by hand — not
     * CI): with Documents picked in the Model screen (SAF grant held) and
     * `.Sovereign_GGUFs` adopted under it, remove the @Ignore, run this
     * test, and restore the @Ignore afterwards. It places a tiny synthetic
     * GGUF in the legacy dir, runs the migration with "Move all", and
     * asserts the copy is verified, the original is deleted, the index
     * entry carries `added_by` = this app and a `verified_at`, and the
     * marker prevents a second prompt. Cleanup removes the shared test file
     * and the marker, so the device is left as it was.
     */
    @Ignore("Needs a SAF grant + .Sovereign_GGUFs + a legacy dir write; cannot run on the CI emulator unattended. See the KDoc above for the manual device spec.")
    @Test fun legacyModelMovesOnceAndNeverReprompts() = runBlocking {
        val store = SharedGgufStore(context)
        assertTrue("Shared folder grant required for this device test", store.hasGrant())
        val legacyDir = File(context.noBackupFilesDir, LEGACY_GGUF_MODELS_DIR_NAME).apply { mkdirs() }
        val testName = "migration-device-test.gguf"
        val legacyFile = File(legacyDir, testName)
        val bytes = minimalGguf()
        val expectedHash = sha256(bytes)
        try {
            legacyFile.writeBytes(bytes)
            val migration = SharedGgufMigration.create(context, store)
            val plan = migration.pendingPlan()
            assertEquals(listOf(testName), plan.candidates.map { it.file.name })
            val candidate = plan.candidates.single()
            assertEquals(expectedHash, candidate.sha256)
            assertFalse(candidate.alreadyInSharedFolder)
            val outcomes = migration.execute(plan, migration.decide(plan, emptyMap(), moveAll = true))
            val moved = outcomes.single() as MigrationOutcome.Moved
            assertEquals(testName, moved.sharedFile)
            assertFalse("Original must be deleted after a verified copy", legacyFile.exists())
            val sharedFile = store.enumerate().firstOrNull { it.name == testName }
                ?: error("Migrated file not found in the shared folder")
            val copiedHash = context.contentResolver.openInputStream(sharedFile.uri)?.use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
                digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            }
            assertEquals("Copy must hash identically to the legacy file", expectedHash, copiedHash)
            val entry = store.readIndex().models.firstOrNull { it.file == testName }
                ?: error("No index entry for the migrated file")
            assertEquals(expectedHash, entry.sha256)
            assertEquals(context.packageName, entry.addedBy)
            assertTrue(entry.verifiedAt.isNotBlank())
            assertTrue(
                "Moved marker must be recorded",
                legacyFile.absolutePath in SharedGgufMigrationMarkers.load(context.noBackupFilesDir).moved
            )
            assertTrue(
                "Marker must prevent a second prompt",
                migration.pendingPlan().candidates.isEmpty()
            )
        } finally {
            // Leave the device as it was: remove the shared test file, the
            // marker, and any leftover legacy file.
            runCatching {
                store.enumerate().firstOrNull { it.name == testName }?.documentFile?.delete()
            }
            runCatching {
                SharedGgufMigrationMarkers.remove(context.noBackupFilesDir, legacyFile.absolutePath)
            }
            runCatching { legacyFile.delete() }
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Minimal valid GGUF header (name Qwen3.5-0.8B, 0.8B params) — same shape as the unit-test fixture. */
    private fun minimalGguf(): ByteArray = GgufBuilder().apply {
        bytes("GGUF".toByteArray(Charsets.US_ASCII))
        u32(3)
        u64(1) // one tensor
        u64(3)
        string("general.name"); u32(8); string("Qwen3.5-0.8B")
        string("general.architecture"); u32(8); string("qwen3")
        string("general.file_type"); u32(4); u32(11)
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
