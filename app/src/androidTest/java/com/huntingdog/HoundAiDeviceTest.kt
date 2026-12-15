// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.ai.*
import com.huntingdog.core.entitlement.*
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.atlas.AndroidAtlas
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultRepository
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.ui.FieldViewModel
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HoundAiDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture() = File(context.noBackupFilesDir, "hound-test-${UUID.randomUUID()}").apply { mkdirs() }

    @Test fun houndOrbIsReachableAndFreeIsReadOnly() {
        compose.waitForAppContent()
        compose.onNodeWithContentDescription("Open Hound Voice Orb").performClick()
        compose.onNodeWithText("Hound Voice Orb").assertIsDisplayed()
        if (BuildConfig.IS_PRO_EDITION) {
            compose.onNodeWithText("Send").assertExists()
            compose.onNodeWithText("Ask Hound / review transcript").assertExists()
        } else {
            // Presence, not position: the summary can sit below the fold on a
            // small emulator screen; the read-only claim is what matters.
            compose.onNodeWithText(HoundToolRouter.CAPABILITY_SUMMARY).assertExists()
            compose.onNodeWithText("Send").assertDoesNotExist()
            compose.onNodeWithText("Ask Hound / review transcript").assertDoesNotExist()
        }
    }

    @Test fun houndSettingsDraftsNeverPersistOnKeystrokes() {
        compose.waitForAppContent()
        val store = PersonaStore(File(context.noBackupFilesDir, "persona"))
        val before = store.read()
        compose.onNodeWithContentDescription("Open Settings").performClick()
        // HD-20: AI configuration is a collapsed fold in the Tune drawer.
        compose.onNodeWithText("Hound AI configuration").performScrollTo().performClick()
        compose.onNodeWithText("Hound Mind & Soul").performScrollTo().assertIsDisplayed()
        if (BuildConfig.IS_PRO_EDITION) {
            compose.onNodeWithText("soul.md").performScrollTo()
            compose.waitUntil(timeoutMillis = 15_000) {
                val node = compose.onNodeWithText("soul.md").fetchSemanticsNode()
                    ?: return@waitUntil false
                node.config.none { it.key == androidx.compose.ui.semantics.SemanticsProperties.Disabled }
            }
            compose.onNodeWithText("soul.md").performTextReplacement("unsaved device test draft")
            compose.waitForIdle()
            assertEquals(before, store.read())
            compose.onNodeWithText("Apply").assertExists()
        } else {
            compose.onNodeWithText("soul.md").assertDoesNotExist()
            compose.onNodeWithText("Apply").assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("Close Settings").performClick()
        compose.onNodeWithText("Map").performClick()
        assertEquals(before, store.read())
    }

    @Test fun houndToolsWriteEncryptedVaultAndKeepSecretsPrivate() = runBlocking {
        val name = "hound_fixture_${UUID.randomUUID()}.db"
        val entitled = EntitlementSnapshot(EntitlementTier.LIFETIME_PRO)
        AndroidAtlas.open(context).use { atlas ->
            VaultDatabase.open(context, name).useVault { database ->
                val repository = VaultRepository(database.dao()) { entitled }
                val router = HoundToolRouter({ atlas }, { repository }, { entitled },
                    { HoundToolContext(GeoCoordinate(46.0, -94.5), 20.0) }, { "unused" })
                router.execute(HoundToolCall.DropPin("SECRET_FISHING_SPOT", "Hound fixture secret", null))
                router.execute(HoundToolCall.LogJournal("hound-encrypted-device-sentinel"))
                assertTrue(repository.meshExport().isEmpty())
                assertEquals(PinVisibility.PRIVATE_VAULT, database.dao().pins().single().visibility)
                assertTrue(router.execute(HoundToolCall.CheckDnr("deer")).text.contains("Effective range (unverified)"))
                assertTrue(router.execute(HoundToolCall.SurvivalLookup("tourniquet")).text.contains("Warning:"))
                assertTrue(router.execute(HoundToolCall.WindCheck()).text.contains("not a forecast"))
                assertTrue(runCatching { router.execute(HoundToolCall.LogJournal("no", exifStripped = true)) }.isFailure)
            }
        }
        val bytes = context.getDatabasePath(name).readBytes()
        assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("hound-encrypted-device-sentinel"))
        VaultDatabase.open(context, name).useVault { database ->
            assertEquals("hound-encrypted-device-sentinel", database.dao().journal().single().body)
            assertEquals(1, database.dao().pins().size)
        }
    }

    @Test fun houndPersonaAndGgufUseAtomicNoBackupStorage() {
        val root = fixture()
        try {
            val store = PersonaStore(File(root, "persona"))
            val saved = store.apply(PersonaStack("Hound", "Private", "水🦮 ".repeat(1000)), OfflineByteTokenizer, 512)
            assertTrue(saved.shortened)
            assertTrue(saved.tokens.size <= 512)
            assertEquals(saved.stack, PersonaStore(File(root, "persona")).read())
            val bytes = ByteArray(64).apply { "GGUF".toByteArray().copyInto(this); this[4] = 3 }
            val spec = GgufModelSpec(HoundModelTier.LITE_1B_Q4, bytes.size.toLong(),
                GgufModelStore.hex(MessageDigest.getInstance("SHA-256").digest(bytes)))
            val models = GgufModelStore(File(root, "models"),
                { HoundHardware(3 * HardwareTierAdvisor.GIB, root.usableSpace, listOf("arm64-v8a")) }, {})
            val file = models.importLocal(spec, bytes.inputStream())
            assertEquals(file, models.verifiedFile(spec))
            assertTrue(file.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
            assertTrue(root.walkTopDown().none { it.name.endsWith(".partial") })
        } finally { root.deleteRecursively() }
    }

    @Test fun houndNativeBoundaryNeverClaimsMeasuredInference() = runBlocking {
        val root = fixture()
        try {
            AndroidAtlas.open(context).use { atlas ->
                val router = HoundToolRouter({ atlas }, { error("No write expected") },
                    { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) }, { HoundToolContext() }, { "unused" })
                val engine = LocalHoundAiEngine(UnavailableLlamaRuntime(), router, PersonaStore(File(root, "persona")), { error("No native model") })
                assertTrue(engine.loadModel("not-a-real-model.gguf", 1024).isFailure)
                val response = engine.ask("tourniquet").first()
                assertFalse(response.nativePrefillMeasured)
                assertEquals(0L, response.prefillMs)
                assertEquals("survival_lookup", response.toolResults.single().tool)
                engine.unload()
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun houndActivityStopReleasesAllVoiceResources() {
        lateinit var model: FieldViewModel
        compose.activityRule.scenario.onActivity { activity ->
            model = ViewModelProvider(activity)[FieldViewModel::class.java]
            if (BuildConfig.IS_PRO_EDITION) model.voice.speak("Hunting Dog offline audio cleanup test.")
            else model.voice.startPushToTalk(false)
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil(5000) { !model.voice.state.value.resourcesActive }
        assertFalse(model.voice.state.value.listening)
        compose.activityRule.scenario.onActivity { assertFalse(model.voice.audioResourcesHeld) }
    }
}
