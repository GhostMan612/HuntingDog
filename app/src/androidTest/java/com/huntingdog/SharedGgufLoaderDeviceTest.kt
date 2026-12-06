// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.NativeLlamaRuntime
import com.huntingdog.core.ai.SharedGgufLoader
import com.huntingdog.core.ai.SharedGgufStore
import com.huntingdog.core.ai.SharedModelInfo
import com.huntingdog.core.ai.SharedModelSource
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device tests for Piece 2 of the shared GGUF store: the fd-path load
 * (spec §8/D5, acceptance in §13).
 *
 * The real fd load cannot run on the CI emulator: it needs a SAF grant to a
 * parent holding `.Sovereign_GGUFs` with a real ~1 GB `.gguf` inside, which
 * no emulator fixture can provide (and no test may silently download a
 * model). That test is therefore written out in full but `@Ignore`d, with
 * the manual device spec in its reason — it is a Moto G run, not a faked
 * pass. What *can* run here is the refusal path: with no grant the loader
 * must refuse before touching the runtime.
 */
@RunWith(AndroidJUnit4::class)
class SharedGgufLoaderDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun loaderRefusesSharedModelWithNoGrantAndNeverLoadsRuntime() = runBlocking {
        // Fresh test install: no SAF grant is stored, so the store is empty.
        val store = SharedGgufStore(context)
        assertFalse(store.hasGrant())
        val runtime = NativeLlamaRuntime()
        val loader = SharedGgufLoader.create(context, store, runtime)
        val info = SharedModelInfo(
            file = "lfm3-1.7b-q4_k_m.gguf", name = "LFM3-1.7B", arch = "lfm3",
            quant = "Q4_K_M", paramsB = 1.7, paramsSource = "catalog",
            bytes = 1_099_627_808, sha256 = "", verified = false,
            source = SharedModelSource.HEADER, recognized = true
        )
        val failure = runCatching {
            loader.loadSharedModel(info, 1024) { _, _ -> false }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains("lfm3-1.7b-q4_k_m.gguf"))
        assertFalse(runtime.loaded)
        assertFalse(loader.loaded)
        loader.unload()
        assertFalse(loader.loaded)
    }

    /**
     * MANUAL DEVICE SPEC (Moto G 2025, not CI): with Documents picked in the
     * Model screen and a verified LFM3-1.7B Q4_K_M in `.Sovereign_GGUFs`
     * (SHA-256 pinned in SharedModelCatalog), remove the @Ignore, run this
     * test, and restore the @Ignore afterwards. It loads via the fd path,
     * runs a short generation, and asserts no `.gguf` copy exists in
     * app-private storage afterwards.
     */
    @Ignore("Needs a real .gguf in the shared folder + SAF grant + Moto G; cannot run on the CI emulator. See the KDoc above for the manual device spec.")
    @Test fun sharedModelLoadsViaFdAndGeneratesWithNoPrivateCopy() = runBlocking {
        val store = SharedGgufStore(context)
        assertTrue("Shared folder grant required for this device test", store.hasGrant())
        val scanned = store.scan()
        val info = scanned.firstOrNull { it.verified && it.recognized }
            ?: error("No verified model in the shared folder; scan found: ${scanned.map { it.file }}")
        val runtime = NativeLlamaRuntime()
        assertTrue(runtime.available)
        val loader = SharedGgufLoader.create(context, store, runtime)
        val loaded = loader.loadSharedModel(info, 1024) { _, _ ->
            error("A verified model must not ask for unknown-hash confirmation")
        }
        assertTrue(loaded.fdPath.startsWith("/proc/self/fd/"))
        assertTrue(loader.loaded)
        try {
            val reply = runtime.complete("Say hello in one short sentence.", 32)
            assertTrue(reply.text.isNotBlank())
        } finally {
            loader.unload()
        }
        assertFalse(loader.loaded)
        assertFalse(runtime.loaded)
        // No copy of any .gguf may exist in app-private storage afterwards:
        // the fd path exists precisely so the model is never copied in.
        val privateGguf = context.noBackupFilesDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            .toList()
        assertTrue("Private .gguf copies found: $privateGguf", privateGguf.isEmpty())
        val legacyModelsDir = File(context.noBackupFilesDir, "models")
        assertTrue(
            "Legacy models dir must hold no .gguf after a shared load",
            legacyModelsDir.listFiles().orEmpty().none { it.name.endsWith(".gguf", ignoreCase = true) }
        )
    }
}
