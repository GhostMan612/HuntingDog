// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.NativeLlamaJni
import com.huntingdog.core.ai.NativeLlamaRuntime
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeLlamaDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun nativeLibraryLoadsOnDevice() {
        assertTrue(NativeLlamaJni.isLoaded)
        assertTrue(NativeLlamaRuntime().available)
    }

    @Test fun missingModelIsRejectedWithoutCrashing() = runBlocking {
        val runtime = NativeLlamaRuntime()
        val missing = File(context.noBackupFilesDir, "definitely-missing-hound.gguf")
        assertThrows(IllegalStateException::class.java) {
            runBlocking { runtime.load(missing.absolutePath, 1024) }
        }
        assertFalse(runtime.loaded)
        runtime.unload()
        runtime.unload()
        assertFalse(runtime.loaded)
    }

    @Test fun encodeRequiresLoadedModel() {
        val runtime = NativeLlamaRuntime()
        assertThrows(IllegalStateException::class.java) { runtime.encode("hello") }
    }
}
