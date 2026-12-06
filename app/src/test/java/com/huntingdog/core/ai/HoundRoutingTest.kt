// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.core.entitlement.*
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.JdbcReferenceQuery
import com.huntingdog.data.atlas.AtlasRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class HoundRoutingTest {
    private val root = Files.createTempDirectory("hound-routing-test").toFile()
    private val personas = PersonaStore(File(root, "persona"))
    private val atlas = AtlasRepository(JdbcReferenceQuery.seed())
    private val entitlement = EntitlementSnapshot(EntitlementTier.LIFETIME_PRO)
    private var context = HoundToolContext(GeoCoordinate(46.0, -94.5), 350.0)
    private val runtime = RoutingRuntime()
    private val router: HoundToolRouter = HoundToolRouter({ atlas }, { error("vault unused in routing test") },
        { entitlement }, { context }, { it }, { 1000L })
    private val engine: LocalHoundAiEngine = LocalHoundAiEngine(runtime, router, personas, {
        GgufModelSpec(HoundModelTier.LITE_1B_Q4, 64, "a".repeat(64))
    })
    @After fun clean() { atlas.close(); root.deleteRecursively() }

    private suspend fun loadModel() { engine.loadModel("fixture.gguf", 1024).getOrThrow() }

    @Test fun dnrIntentRequiresAGenuineKeyword() {
        for (prompt in listOf("take notes", "recover my pack", "drone footage", "kill the lights", "take a break")) {
            assertFalse(prompt, LocalHoundAiEngine.isDnrShaped(prompt))
        }
        for (prompt in listOf("is deer season open?", "check the dnr rules", "walleye harvest limit", "is this legal?", "fishing regulations")) {
            assertTrue(prompt, LocalHoundAiEngine.isDnrShaped(prompt))
        }
    }

    @Test fun speciesMatchOnWordBoundaries() {
        assertEquals("deer", LocalHoundAiEngine.dnrSpecies("deer season"))
        assertEquals("", LocalHoundAiEngine.dnrSpecies("reindeer season"))
        assertEquals("walleye", LocalHoundAiEngine.dnrSpecies("walleye limits?"))
        assertEquals("", LocalHoundAiEngine.dnrSpecies("reindeer migration"))
        assertEquals("pike", LocalHoundAiEngine.dnrSpecies("northern pike"))
    }

    @Test fun takeNotesReachesTheModelWhenLoaded() = runTest {
        loadModel()
        val response = engine.ask("take notes").first()
        assertTrue(response.nativePrefillMeasured)
        assertEquals(1, runtime.completions)
        assertTrue(response.text.contains("Unverified local model output"))
    }

    @Test fun takeNotesDoesNotHitDnrWithoutAModel() = runTest {
        val response = engine.ask("take notes").first()
        assertEquals("survival_lookup", response.toolResults.single().tool)
        assertFalse(response.text.contains("Verify with MN DNR"))
    }

    @Test fun killAndDronePromptsReachTheModelWhenLoaded() = runTest {
        loadModel()
        assertTrue(engine.ask("kill the lights").first().nativePrefillMeasured)
        assertTrue(engine.ask("which drone should I buy").first().nativePrefillMeasured)
        assertEquals(2, runtime.completions)
    }

    @Test fun deerSeasonStillUsesDnrEvenWhenLoaded() = runTest {
        loadModel()
        val before = runtime.completions
        val response = engine.ask("is deer season open?").first()
        assertTrue(response.text.contains("Verify with MN DNR"))
        assertEquals("check_dnr", response.toolResults.single().tool)
        assertEquals(before, runtime.completions)
    }

    @Test fun reindeerDoesNotRouteToDnr() = runTest {
        val response = engine.ask("reindeer").first()
        assertEquals("survival_lookup", response.toolResults.single().tool)
        assertFalse(response.text.contains("Verify with MN DNR"))
    }

    @Test fun checkDnrCoordinatesReachTheDnrText() = runTest {
        val result = router.execute(HoundToolCall.CheckDnr("deer", 46.0, -94.5))
        assertEquals("check_dnr", result.tool)
        assertTrue(result.text.contains("46.0"))
        assertTrue(result.text.contains("-94.5"))
        assertTrue(runCatching { router.execute(HoundToolCall.CheckDnr("deer", 46.0, null)) }.isFailure)
    }

    @Test fun nativeProcessingFailureSurfacesInsteadOfAnEmptyReply() = runTest {
        loadModel()
        runtime.completeFailure = IllegalStateException("model could not process this prompt")
        val response = engine.ask("hello").first()
        assertEquals("Model could not process this prompt. Shorten it or reload the model.", response.text)
        assertTrue(response.toolResults.isEmpty())
        assertFalse(response.nativePrefillMeasured)
    }

    @Test fun cancellingAskRequestsANativeAbort() = runTest {
        loadModel()
        runtime.completeDelayMs = 10_000
        val deferred = async { engine.ask("hello").first() }
        runCurrent()
        deferred.cancel()
        advanceUntilIdle()
        assertTrue(runtime.abortRequests >= 1)
    }

    private class RoutingRuntime : LlamaRuntimeBridge {
        override val available = true
        override var loaded = false
        var completions = 0
        var abortRequests = 0
        var completeDelayMs: Long = 0
        var completeFailure: Exception? = null
        override fun encode(text: String) = text.codePoints().toArray()
        override suspend fun load(modelPath: String, contextTokens: Int) { loaded = true }
        override suspend fun replaceStaticPrefix(tokens: IntArray) { check(loaded) }
        override suspend fun complete(prompt: String, maxOutputTokens: Int): LlamaReply {
            if (completeDelayMs > 0) delay(completeDelayMs)
            completeFailure?.let { throw it }
            completions++
            return LlamaReply("model reply to: $prompt", 17, completions > 1)
        }
        override suspend fun unload() { loaded = false }
        override fun requestAbort() { abortRequests++ }
    }
}
