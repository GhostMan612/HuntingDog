// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.NativeLlamaRuntime
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LlamaBenchmarkDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun benchmarkNativeInferenceOnPushedModel() = runBlocking {
        val modelFile = File(context.getExternalFilesDir(null), "bench-model.gguf")
        Assume.assumeTrue(
            "Benchmark model not pushed to device external files dir",
            modelFile.isFile && modelFile.length() > 0
        )
        val runtime = NativeLlamaRuntime()
        assertTrue(runtime.available)
        try {
            val coldStart = SystemClock.elapsedRealtime()
            runtime.load(modelFile.absolutePath, 1024)
            val coldLoadMs = SystemClock.elapsedRealtime() - coldStart
            assertTrue(runtime.loaded)

            val personaPrefix = "Hunting Dog\n[soul]\n" +
                "Offline field assistant. Never grant harvest clearance. Verify with MN DNR.\n" +
                "[intent]\nUse verified local tools. Keep private locations private.\n[memory]\n\n"
            val prefixTokens = runtime.encode(personaPrefix)
            runtime.replaceStaticPrefix(prefixTokens)
            val coldPrefixMs = runtime.lastStaticPrefixPrefillMs

            val prompts = listOf(
                "Name one offline safety rule.",
                "What should I verify before harvesting?",
                "Give a short navigation tip."
            )
            val warmPrefills = mutableListOf<Long>()
            val replyTexts = mutableListOf<String>()
            for (prompt in prompts) {
                val reply = runtime.complete(prompt, 48)
                warmPrefills += reply.prefillMs
                replyTexts += reply.text
                assertTrue("prefix must be reused for warm follow-ups", reply.prefixReused)
            }
            assertTrue("at least one reply must generate text", replyTexts.any { it.isNotBlank() })

            val applyStart = SystemClock.elapsedRealtime()
            val updatedPrefixTokens = runtime.encode(personaPrefix + "Prefer short answers.\n")
            runtime.replaceStaticPrefix(updatedPrefixTokens)
            val applyReencodeMs = SystemClock.elapsedRealtime() - applyStart
            assertTrue(runtime.loaded)
            val afterApply = runtime.complete(prompts[0], 32)
            assertTrue(afterApply.prefixReused)

            val decodeStart = SystemClock.elapsedRealtime()
            val timedReply = runtime.complete("Count from one to five.", 32)
            val decodeElapsedMs = (SystemClock.elapsedRealtime() - decodeStart).coerceAtLeast(1)
            val generatedTokens = runtime.encode(timedReply.text).size
            val tokensPerSecond = generatedTokens * 1000.0 / decodeElapsedMs

            val memoryInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memoryInfo)
            runtime.unload()
            val postUnloadInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(postUnloadInfo)
            val peakRssKb = File("/proc/self/status").readLines()
                .firstOrNull { it.startsWith("VmHWM:") }
                ?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: -1L

            instrumentation.sendStatus(0, Bundle().apply {
                putString("benchmarkModelFile", modelFile.name)
                putString("benchmarkModelBytes", modelFile.length().toString())
                putString("benchmarkColdLoadMs", coldLoadMs.toString())
                putString("benchmarkPrefixTokens", prefixTokens.size.toString())
                putString("benchmarkColdPrefixMs", coldPrefixMs.toString())
                putString("benchmarkWarmPrefillMs", warmPrefills.joinToString(","))
                putString("benchmarkApplyReencodeMs", applyReencodeMs.toString())
                putString("benchmarkDecodeTokPerSec", tokensPerSecond.toString())
                putString("benchmarkPeakPssKb", memoryInfo.totalPss.toString())
                putString("benchmarkPostUnloadPssKb", postUnloadInfo.totalPss.toString())
                putString("benchmarkPeakRssKb", peakRssKb.toString())
                putString("benchmarkSourceCommit", BuildConfig.SOURCE_COMMIT)
                putString("benchmarkGeneratedChars", replyTexts.sumOf { it.length }.toString())
            })
        } finally {
            runtime.unload()
        }
    }
}
