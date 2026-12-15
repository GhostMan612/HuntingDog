// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.core.entitlement.*
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.JdbcReferenceQuery
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.vault.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PersonaAndToolRouterTest {
    private val root = Files.createTempDirectory("hound-persona-test").toFile()
    private val personas = PersonaStore(File(root, "persona"))
    private val atlas = AtlasRepository(JdbcReferenceQuery.seed())
    private val dao = MemoryVaultDao()
    private var entitlement = EntitlementSnapshot(EntitlementTier.LIFETIME_PRO)
    private val vault = VaultRepository(dao) { entitlement }
    private var context = HoundToolContext(GeoCoordinate(46.0, -94.5), 350.0)
    private val runtime = CountingRuntime()
    private val router: HoundToolRouter = HoundToolRouter({ atlas }, { vault }, { entitlement }, { context }, { text ->
        engine.rememberPreference(text).let { if (it.shortened) "shortened" else "saved" }
    }, { 1000L })
    private val engine: LocalHoundAiEngine = LocalHoundAiEngine(runtime, router, personas, {
        GgufModelSpec(HoundModelTier.LITE_1B_Q4, 64, "a".repeat(64))
    })
    @After fun clean() { atlas.close(); root.deleteRecursively() }

    @Test fun defaultsAreHuntingDogAndNoBackupStackRoundTrips() {
        assertEquals(PersonaStack.DEFAULT, personas.read())
        val stack = PersonaStack("soul", "intent", "memory")
        val saved = personas.apply(stack, OfflineByteTokenizer, 512)
        assertFalse(saved.shortened)
        assertEquals(stack, PersonaStore(File(root, "persona")).read())
        assertEquals(setOf("soul.md", "intent.md", "memory.md"), File(root, "persona").list()!!.toSet())
    }
    @Test fun exactTokenizerBudgetHandlesUnicodeAndReportsShortening() {
        val stack = PersonaStack("Hound", "Keep private", "🦮水 ".repeat(1000))
        val result = PersonaBudget.fit(stack, OfflineByteTokenizer, 128)
        assertTrue(result.shortened)
        assertTrue(result.tokens.size <= 128)
        assertArrayEquals(OfflineByteTokenizer.encode(result.stack.prefix()), result.tokens)
        assertEquals(result.stack.memory, String(result.stack.memory.toByteArray(), Charsets.UTF_8))
        assertEquals("Hound", result.stack.soul)
        assertEquals("Keep private", result.stack.intent)
    }
    @Test fun tokenizerNotWordsDeterminesTheBudget() {
        val tokenizer = HoundTokenizer { text -> IntArray(text.toByteArray().size * 3 + 7) }
        val result = PersonaBudget.fit(PersonaStack("a", "b", "word ".repeat(200)), tokenizer, 256)
        assertTrue(result.shortened)
        assertArrayEquals(tokenizer.encode(result.stack.prefix()), result.tokens)
        assertTrue(result.tokens.size <= 256)
    }
    @Test fun impossibleOrOversizedDraftNeverChangesSavedFiles() {
        personas.apply(PersonaStack.DEFAULT, OfflineByteTokenizer, 512)
        assertThrows(IllegalArgumentException::class.java) { personas.apply(PersonaStack("x", "", ""), OfflineByteTokenizer, 1) }
        assertThrows(IllegalArgumentException::class.java) { personas.apply(PersonaStack("x".repeat(65_537), "", ""), OfflineByteTokenizer, 512) }
        assertEquals(PersonaStack.DEFAULT, personas.read())
    }
    @Test fun draftKeystrokesDoNotWriteOrReloadAndApplyOnlyReplacesPrefix() = runTest {
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        val loads = runtime.loads
        val prefixes = runtime.prefixes
        var draft = PersonaStack.DEFAULT
        repeat(40) { draft = draft.copy(soul = "edited $it") }
        assertEquals(prefixes, runtime.prefixes)
        assertEquals(PersonaStack.DEFAULT, personas.read())
        engine.applyPersona(draft)
        assertEquals(loads, runtime.loads)
        assertEquals(prefixes + 1, runtime.prefixes)
        assertEquals(draft, personas.read())
        assertEquals(1, runtime.unloads)
    }
    @Test fun repeatedLoadOfSameModelDoesNotReloadAndFollowupReusesPrefix() = runTest {
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        assertEquals(1, runtime.loads)
        val first = engine.ask("hello").first()
        val second = engine.ask("hello again").first()
        assertTrue(first.nativePrefillMeasured)
        assertTrue(second.prefixReused)
        assertEquals(1, runtime.prefixes)
    }
    @Test fun rememberFastPathSavesAndRefreshesWithoutCompletionOrModelReload() = runTest {
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        val response = engine.ask("Remember I prefer morning walks").first()
        assertEquals("remember_preference", response.toolResults.single().tool)
        assertTrue(personas.read().memory.contains("morning walks"))
        assertEquals(1, runtime.loads)
        assertEquals(2, runtime.prefixes)
        assertEquals(0, runtime.completions)
        assertFalse(response.nativePrefillMeasured)
    }
    @Test fun dropPinUsesRealVaultPolicyAndNeverSharesSecret() = runTest {
        val result = router.execute(HoundToolCall.DropPin("SECRET_FISHING_SPOT", "quiet water", 90.0))
        assertEquals("drop_pin", result.tool)
        val pin = dao.pins().single()
        assertEquals(PinVisibility.PRIVATE_VAULT, pin.visibility)
        assertEquals(46.0, pin.lat, 0.0)
        assertTrue(vault.meshExport().isEmpty())
    }
    @Test fun vaultPinCapsRemainEnforcedAtRepositoryBoundary() = runTest {
        entitlement = EntitlementSnapshot(EntitlementTier.FREE)
        repeat(25) { vault.addPin(VaultPin("$it", PinType.CAMP, "camp", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1)) }
        val failure = runCatching { vault.addPin(VaultPin("overflow", PinType.CAMP, "camp", 46.0, -94.5, createdAtUtc = 1, updatedAtUtc = 1)) }
        assertTrue(failure.isFailure)
        assertEquals(25, dao.pinCount())
        assertTrue(runCatching { router.execute(HoundToolCall.DropPin("CAMP", "bypass", null)) }.isFailure)
    }
    @Test fun missingFixAndInvalidBearingCannotWriteAPin() = runTest {
        context = HoundToolContext()
        assertTrue(runCatching { router.execute(HoundToolCall.DropPin("CAMP", "missing", null)) }.isFailure)
        context = HoundToolContext(GeoCoordinate(46.0, -94.5))
        assertTrue(runCatching { router.execute(HoundToolCall.DropPin("CAMP", "bad", 360.0)) }.isFailure)
        assertEquals(0, dao.pinCount())
    }
    @Test fun dnrUsesSeedSourcesDatesAndAlwaysFailsClosedWithoutGps() = runTest {
        context = HoundToolContext()
        val result = router.execute(requireNotNull(router.parse("check_dnr deer")))
        assertEquals("check_dnr", result.tool)
        assertTrue(result.text.contains("Verify with MN DNR"))
        assertTrue(result.text.contains("https://www.dnr.state.mn.us/"))
        assertTrue(result.text.contains("Effective range (unverified)"))
        assertTrue(result.text.contains("NOT established"))
        assertFalse(result.text.contains("Open"))
    }
    @Test fun windIsActualMathFromExplicitManualInputNotWeather() = runTest {
        val result = router.execute(HoundToolCall.WindCheck())
        assertTrue(result.text.contains("downwind 170.0"))
        assertTrue(result.text.contains("19-point"))
        assertTrue(result.text.contains("not a forecast"))
        assertTrue(runCatching { router.execute(HoundToolCall.WindCheck(Double.NaN)) }.isFailure)
    }
    @Test fun survivalQueriesUseRealFtsAndCarryWarnings() = runTest {
        val result = router.execute(HoundToolCall.SurvivalLookup("tourniquet"))
        assertTrue(result.text.contains("Warning:"))
        assertTrue(result.text.contains("pressure", true))
        assertTrue(router.execute(HoundToolCall.SurvivalLookup("noSuchTerm")).text.contains("No matching"))
    }
    @Test fun journalWritesTextAndRejectsAllMediaClaims() = runTest {
        router.execute(HoundToolCall.LogJournal("field note"))
        assertEquals("field note", dao.journal().single().body)
        assertNull(dao.journal().single().mediaRelPath)
        assertFalse(dao.journal().single().exifStripped)
        for (call in listOf(HoundToolCall.LogJournal("bad", "media/a.jpg"), HoundToolCall.LogJournal("bad", exifStripped = true))) {
            assertTrue(runCatching { router.execute(call) }.isFailure)
        }
        assertEquals(1, dao.journal().size)
    }
    @Test fun expiredMissingExpiryAndFreeAreDeniedButActiveTrialWorks() = runTest {
        for (snapshot in listOf(EntitlementSnapshot(EntitlementTier.FREE), EntitlementSnapshot(EntitlementTier.PRO_TRIAL),
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 1))) {
            entitlement = snapshot
            assertTrue(runCatching { router.execute(HoundToolCall.LogJournal("no")) }.isFailure)
            assertTrue(engine.ask("Remember no").first().text.contains("rejected"))
        }
        entitlement = EntitlementSnapshot(EntitlementTier.PRO_TRIAL, Long.MAX_VALUE)
        router.execute(HoundToolCall.LogJournal("active"))
        assertEquals(1, dao.journal().size)
    }
    @Test fun unavailableNativeRuntimeStillOffersFtsButNeverFakePrefill() = runTest {
        val fallback = LocalHoundAiEngine(UnavailableLlamaRuntime(), router, personas, { error("must not verify") })
        assertTrue(fallback.loadModel("fixture.gguf", 1024).isFailure)
        val response = fallback.ask("tourniquet").first()
        assertEquals("survival_lookup", response.toolResults.single().tool)
        assertFalse(response.nativePrefillMeasured)
        assertEquals(0L, response.prefillMs)
    }
    @Test fun nativeOutputCannotExecuteToolsAndRegulationsBypassTheModel() = runTest {
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        engine.ask("hello").first()
        assertEquals(0, dao.pinCount())
        val response = engine.ask("is deer season open?").first()
        assertTrue(response.text.contains("Verify with MN DNR"))
        assertEquals(1, runtime.completions)
    }
    @Test fun contextOverflowFailsBeforeNativeCompletion() = runTest {
        engine.loadModel("fixture.gguf", 1024).getOrThrow()
        assertTrue(engine.ask("x".repeat(2000)).first().text.contains("rejected"))
        assertEquals(0, runtime.completions)
    }

    private class CountingRuntime : LlamaRuntimeBridge {
        override val available = true
        override var loaded = false
        var loads = 0
        var unloads = 0
        var prefixes = 0
        var completions = 0
        override fun encode(text: String) = text.codePoints().toArray()
        override suspend fun load(modelPath: String, contextTokens: Int) { loads++; loaded = true }
        override suspend fun replaceStaticPrefix(tokens: IntArray) { check(loaded); prefixes++ }
        override suspend fun complete(prompt: String, maxOutputTokens: Int): LlamaReply {
            completions++
            return LlamaReply("drop_pin CAMP | not executable", 17, completions > 1)
        }
        override suspend fun unload() { unloads++; loaded = false }
    }
}

private class MemoryVaultDao : VaultDao {
    private val pinFlow = MutableStateFlow<List<VaultPin>>(emptyList())
    private val journalFlow = MutableStateFlow<List<JournalEntry>>(emptyList())
    private val trackFlow = MutableStateFlow<List<BreadcrumbTrack>>(emptyList())
    private val peerFlow = MutableStateFlow<List<MeshPeerEntity>>(emptyList())
    private val ledgerList = mutableListOf<MeshLedgerEntity>()
    // Plan D, A-P2-15: mirrors the production query — the UI flow sees live
    // pins only; pins() still returns every row, tombstones included.
    override fun observePins() = pinFlow.map { pins -> pins.filter { !it.deletedFlag } }
    override suspend fun pins() = pinFlow.value
    override suspend fun visiblePins() = pins().filter { !it.deletedFlag }
    override suspend fun meshCandidates() = VaultPolicy.meshExport(pins())
    override suspend fun insertPin(pin: VaultPin) {
        check(pins().none { it.id == pin.id })
        pinFlow.value += pin
    }
    override suspend fun updatePin(pin: VaultPin): Int {
        if (pins().none { it.id == pin.id }) return 0
        pinFlow.value = pins().map { if (it.id == pin.id) pin else it }
        return 1
    }
    override suspend fun pinCount() = pinFlow.value.count { !it.deletedFlag }
    override suspend fun deletePin(id: String, deletedAtUtc: Long) {
        pinFlow.value = pins().map { if (it.id == id) it.copy(deletedFlag = true, deletedAtUtc = deletedAtUtc) else it }
    }

    override suspend fun hardDeletePin(id: String) {
        pinFlow.value = pins().filterNot { it.id == id }
    }
    override suspend fun deletedPinIds() = pins().filter { it.deletedFlag }.map { it.id }
    override fun observeTracks() = trackFlow
    override suspend fun trackById(id: String) = trackFlow.value.firstOrNull { it.id == id }
    override suspend fun insertTrack(track: BreadcrumbTrack) { trackFlow.value += track }
    override suspend fun updateTrack(track: BreadcrumbTrack): Int {
        if (trackFlow.value.none { it.id == track.id }) return 0
        trackFlow.value = trackFlow.value.map { if (it.id == track.id) track else it }
        return 1
    }
    override suspend fun deleteTrack(id: String) { trackFlow.value = trackFlow.value.filterNot { it.id == id } }
    override fun observeJournal() = journalFlow
    override suspend fun journal() = journalFlow.value
    override suspend fun insertJournal(entry: JournalEntry) { journalFlow.value += entry }
    override suspend fun upsertPin(pin: VaultPin) {
        pinFlow.value = pins().filterNot { it.id == pin.id } + pin
    }
    override suspend fun upsertTrack(track: BreadcrumbTrack) {
        trackFlow.value = trackFlow.value.filterNot { it.id == track.id } + track
    }
    override suspend fun upsertJournal(entry: JournalEntry) {
        journalFlow.value = journal().filterNot { it.id == entry.id } + entry
    }
    override suspend fun deleteJournal(id: String) { journalFlow.value = journal().filterNot { it.id == id } }
    override fun observePeers() = peerFlow
    override suspend fun peers() = peerFlow.value
    override suspend fun peerById(peerId: String) = peerFlow.value.firstOrNull { it.peerId == peerId }
    override suspend fun peerByEd25519PublicKey(publicKeyHex: String) =
        peerFlow.value.firstOrNull { it.ed25519PubkeyHex == publicKeyHex }
    override suspend fun insertPeer(peer: MeshPeerEntity) {
        check(peers().none { it.peerId == peer.peerId || it.ed25519PubkeyHex == peer.ed25519PubkeyHex })
        peerFlow.value += peer
    }
    override suspend fun updatePeerLastSeen(peerId: String, seenAtUtc: Long): Int {
        if (peers().none { it.peerId == peerId }) return 0
        peerFlow.value = peers().map { if (it.peerId == peerId) it.copy(lastSeenUtc = seenAtUtc) else it }
        return 1
    }
    override fun observeLedger() = MutableStateFlow(ledgerList.toList())
    override suspend fun ledger() = ledgerList.toList()
    override suspend fun ledgerPage(limit: Int, offset: Int) =
        ledgerList.sortedWith(compareByDescending<MeshLedgerEntity> { it.receivedAtUtc }.thenBy { it.packetId })
            .drop(offset).take(limit)
    override suspend fun ledgerTotalCount() = ledgerList.size
    override suspend fun ledgerCount(packetId: String) = ledgerList.count { it.packetId == packetId }
    override suspend fun insertLedger(entry: MeshLedgerEntity) {
        check(ledgerList.none { it.packetId == entry.packetId })
        ledgerList += entry
    }
    // Plan D, A-P2-1: mirrors PRUNE_LEDGER_SQL — retention window, newest
    // MESH_LEDGER_MAX_ENTRIES, and the per-sender cap.
    override suspend fun pruneLedger(senderPeerId: String, cutoffUtc: Long): Int {
        val before = ledgerList.size
        val newestFirst = ledgerList.sortedWith(
            compareByDescending<MeshLedgerEntity> { it.receivedAtUtc }.thenBy { it.packetId })
        val keepGlobal = newestFirst.take(MESH_LEDGER_MAX_ENTRIES).map { it.packetId }.toSet()
        val keepSender = newestFirst.filter { it.senderPeerId == senderPeerId }
            .take(MESH_LEDGER_MAX_PER_SENDER).map { it.packetId }.toSet()
        ledgerList.removeAll { entry ->
            entry.receivedAtUtc < cutoffUtc || entry.packetId !in keepGlobal ||
                (entry.senderPeerId == senderPeerId && entry.packetId !in keepSender)
        }
        return before - ledgerList.size
    }
    private val droneFlow = MutableStateFlow<List<DroneMissionEntity>>(emptyList())
    override fun observeDroneMissions() = droneFlow
    override suspend fun droneMissions() = droneFlow.value
    override suspend fun insertDroneMission(mission: DroneMissionEntity) {
        check(droneFlow.value.none { it.id == mission.id })
        droneFlow.value += mission
    }
    override suspend fun deleteDroneMission(id: String) {
        droneFlow.value = droneFlow.value.filterNot { it.id == id }
    }
}
