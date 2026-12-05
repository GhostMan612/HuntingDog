// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.app.Application
import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huntingdog.data.atlas.AndroidAtlas
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.atlas.ReferenceRegulation
import com.huntingdog.data.atlas.SurvivalGuide
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultRepository
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.core.entitlement.EditionEntitlementProvider
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.core.ai.*
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.map.AndroidMapPackInspector
import com.huntingdog.core.map.OfflineMapPack
import com.huntingdog.core.map.OfflineMapPackManager
import com.huntingdog.core.map.readBytesBounded
import com.huntingdog.data.map.SpatialExchangeCodec
import com.huntingdog.core.sensors.FieldSensorRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

data class FieldState(
    val referenceLoading: Boolean = true,
    val vaultLoading: Boolean = true,
    val referenceError: String? = null,
    val vaultError: String? = null,
    val actionError: String? = null,
    val regulations: List<ReferenceRegulation> = emptyList(),
    val lands: List<PublicLand> = emptyList(),
    val guides: List<SurvivalGuide> = emptyList(),
    val pins: List<VaultPin> = emptyList(),
    val journal: List<JournalEntry> = emptyList(),
    val tracks: List<BreadcrumbTrack> = emptyList(),
    val mapPacks: List<OfflineMapPack> = emptyList(),
    val notice: String? = null
)

class FieldViewModel(application: Application) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(FieldState())
    val state = mutable.asStateFlow()
    val sensors = FieldSensorRepository(application, viewModelScope)
    val telemetry = sensors.telemetry
    private var atlas: AtlasRepository? = null
    private var database: VaultDatabase? = null
    private var vault: VaultRepository? = null
    private var searchJob: Job? = null
    private val entitlement = EditionEntitlementProvider()
    val mapPacks = OfflineMapPackManager(File(application.noBackupFilesDir, "map_packs"),
        { entitlement.snapshot.value }, AndroidMapPackInspector::inspect)
    private val mindMutable = MutableStateFlow(HoundMindState())
    val mind = mindMutable.asStateFlow()
    private val personas = PersonaStore(File(application.noBackupFilesDir, "persona"))
    private val modelStore = GgufModelStore(File(application.noBackupFilesDir, "models"), ::houndHardware, ::requireHoundAccess)
    private var manualWind: Double? = null
    private val tools = HoundToolRouter(
        { checkNotNull(atlas) { "Reference pack unavailable. Verify with MN DNR." } },
        { checkNotNull(vault) { "Encrypted vault unavailable" } },
        { entitlement.snapshot.value }, ::houndToolContext, ::rememberHoundPreference
    )
    private val hound = LocalHoundAiEngine(UnavailableLlamaRuntime(), tools, personas, { path ->
        val spec = modelStore.installed().single { File(path).name == it.filename }
        require(modelStore.verifiedFile(spec).canonicalPath == File(path).canonicalPath)
        require(HardwareTierAdvisor.advise(houndHardware(), spec.sizeBytes).tier == spec.tier)
        spec
    })
    val voice = HoundVoiceBridge(AndroidOfflineVoiceBackend(application), ::requireHoundAccess)

    init {
        viewModelScope.launch {
            entitlement.snapshot.collect { snapshot ->
                val access = snapshot.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB)
                if (!access) voice.stop()
                mindMutable.update { it.copy(access = access) }
            }
        }
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { personas.read() }
                val models = withContext(Dispatchers.IO) { modelStore.installed() }
                mindMutable.update { it.copy(ready = true, persona = saved, models = models,
                    advice = HardwareTierAdvisor.advise(houndHardware()).reason) }
            } catch (_: Exception) {
                mindMutable.update { it.copy(message = "Persona storage unavailable; no files were reset.") }
            }
        }
        viewModelScope.launch {
            val packs = withContext(Dispatchers.IO) { mapPacks.availablePacks() }
            mutable.update { it.copy(mapPacks = packs) }
        }
        viewModelScope.launch {
            try {
                val repository = withContext(Dispatchers.IO) { AndroidAtlas.open(application) }
                atlas = repository
                val regulations = withContext(Dispatchers.IO) { repository.regulations() }
                val lands = withContext(Dispatchers.IO) { repository.publicLands() }
                val guides = withContext(Dispatchers.IO) { repository.survivalGuides() }
                mutable.update { it.copy(referenceLoading = false, regulations = regulations, lands = lands, guides = guides) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(referenceLoading = false, referenceError = "Reference pack unavailable. Verify regulations directly with MN DNR.") }
            }
        }
        viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    VaultDatabase.open(application).also {
                        try {
                            it.openHelper.writableDatabase
                        } catch (failure: Exception) {
                            it.close()
                            throw failure
                        }
                    }
                }
                database = opened
                val repository = VaultRepository(opened.dao()) { entitlement.snapshot.value }
                vault = repository
                mutable.update { it.copy(vaultLoading = false) }
                launch { repository.pins.collect { pins -> mutable.update { it.copy(pins = pins) } } }
                launch { repository.journal.collect { journal -> mutable.update { it.copy(journal = journal) } } }
                launch { repository.tracks.collect { tracks -> mutable.update { it.copy(tracks = tracks) } } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(vaultLoading = false, vaultError = "Vault unavailable. No data or key has been reset. Keep this app installed and seek recovery support.") }
            }
        }
    }

    private fun requireHoundAccess() {
        check(entitlement.snapshot.value.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB)) { HoundToolRouter.CAPABILITY_SUMMARY }
    }

    private fun houndHardware(): HoundHardware {
        val application = getApplication<Application>()
        val memory = ActivityManager.MemoryInfo()
        (application.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        return HoundHardware(memory.totalMem, StatFs(application.noBackupFilesDir.absolutePath).availableBytes, Build.SUPPORTED_ABIS.toList())
    }

    private fun houndToolContext(): HoundToolContext {
        val current = telemetry.value
        val position = if (current.gnssState == "FIX" && (current.fixAgeMs ?: Long.MAX_VALUE) <= 120_000 &&
            current.latitude != null && current.longitude != null) GeoCoordinate(current.latitude, current.longitude) else null
        return HoundToolContext(position, manualWind)
    }

    fun setHoundWind(value: String) { manualWind = value.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..<360.0 } }

    fun setHoundForeground(active: Boolean) {
        voice.setForeground(active)
        if (active) viewModelScope.launch { entitlement.refreshEntitlements() }
        mindMutable.update { it.copy(access = entitlement.snapshot.value.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB)) }
    }

    private suspend fun rememberHoundPreference(text: String): String {
        val result = hound.rememberPreference(text)
        mindMutable.update { it.copy(persona = result.stack, shortened = result.shortened, prefixTokens = result.tokens.size) }
        return if (result.shortened) "Preference stack saved with token-budget shortening. Review memory.md in Hound Mind & Soul."
            else "Preference saved in app-private no-backup memory.md; static prefix refreshed without reloading a model."
    }

    fun applyHoundPersona(draft: PersonaStack) = houndAction {
        val result = hound.applyPersona(draft)
        mindMutable.update { it.copy(persona = result.stack, shortened = result.shortened, prefixTokens = result.tokens.size,
            message = if (result.shortened) "Applied • shortened to the exact tokenizer budget." else "Applied • static prefix refreshed. Model was not reloaded.") }
    }

    fun askHound(prompt: String) = houndAction {
        hound.ask(prompt).collect { response -> mindMutable.update { it.copy(response = response) } }
    }

    fun importHoundModel(uri: Uri, sha256: String, expectedSize: String) = houndAction {
        val spec = houndModelSpec(sha256, expectedSize)
        runInterruptible {
            modelStore.importLocal(spec, requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri))) { progress ->
                mindMutable.update { it.copy(transfer = progress) }
            }
        }
        refreshHoundModels()
    }

    fun downloadHoundModel(address: String, sha256: String, expectedSize: String) = houndAction {
        val spec = houndModelSpec(sha256, expectedSize)
        runInterruptible {
            modelStore.download(spec, address) { progress -> mindMutable.update { it.copy(transfer = progress) } }
        }
        refreshHoundModels()
    }

    private fun houndModelSpec(sha256: String, size: String): GgufModelSpec {
        val bytes = size.toLong()
        val advice = HardwareTierAdvisor.advise(houndHardware(), bytes)
        return GgufModelSpec(requireNotNull(advice.tier) { advice.reason }, bytes, sha256.trim())
    }

    private fun refreshHoundModels() {
        mindMutable.update { it.copy(models = modelStore.installed(), transfer = null,
            message = "GGUF magic and supplied SHA-256 verified; atomically installed in noBackupFilesDir/models. Native inference is not bundled.") }
    }

    fun loadHoundModel(spec: GgufModelSpec) = houndAction {
        val file = modelStore.verifiedFile(spec)
        hound.loadModel(file.absolutePath, spec.tier.contextTokens).getOrThrow()
        mindMutable.update { it.copy(message = "Native model loaded with context ${spec.tier.contextTokens}.") }
    }

    fun removeHoundModel(spec: GgufModelSpec) = houndAction {
        hound.unload()
        modelStore.remove(spec)
        mindMutable.update { it.copy(models = modelStore.installed(), message = "Model removed. Persona and encrypted vault were retained.") }
    }

    private fun houndAction(action: suspend () -> Unit) {
        if (mindMutable.value.busy) return
        mindMutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { requireHoundAccess(); action() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                mindMutable.update { it.copy(message = "Hound operation rejected: ${failure.message?.take(300) ?: "unavailable"}. No vault reset.") }
            } finally { mindMutable.update { it.copy(busy = false, transfer = null) } }
        }
    }

    fun searchSurvival(text: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            try {
                val repository = atlas ?: return@launch
                val results = withContext(Dispatchers.IO) { repository.survivalGuides(text) }
                mutable.update { it.copy(guides = results, actionError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(actionError = "Search failed. The reference pack was not changed.") }
            }
        }
    }

    fun addJournal(title: String, body: String, onSaved: () -> Unit) = operation(onSaved) { repository ->
        repository.addJournal(JournalEntry(UUID.randomUUID().toString(), title.trim(), body.trim(), System.currentTimeMillis()))
    }

    fun addPin(title: String, lat: String, lon: String, secret: Boolean, onSaved: () -> Unit) =
        operation(onSaved) { repository ->
            val now = System.currentTimeMillis()
            repository.addPin(VaultPin(
                id = UUID.randomUUID().toString(),
                type = if (secret) PinType.SECRET_FISHING_SPOT else PinType.TRAIL_MARKER,
                title = title.trim(), lat = lat.toDouble(), lon = lon.toDouble(),
                createdAtUtc = now, updatedAtUtc = now
            ))
        }

    fun deletePin(id: String) = operation { it.deletePin(id) }
    fun deleteJournal(id: String) = operation { it.deleteJournal(id) }

    fun savePin(pin: VaultPin, editing: Boolean, onSaved: () -> Unit) = operation(onSaved) {
        if (editing) it.editPin(pin) else it.addPin(pin)
    }

    fun importPack(uri: Uri) = fileOperation {
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: throw IllegalArgumentException("Map pack needs a filename")
        val pack = mapPacks.register(name, requireNotNull(resolver.openInputStream(uri)))
        mutable.update { it.copy(mapPacks = mapPacks.availablePacks(), notice = "Offline pack registered: ${pack.name}") }
    }

    fun importSpatial(uri: Uri) = fileOperation {
        val repository = checkNotNull(vault) { "Vault unavailable" }
        val bytes = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri)).use {
            it.readBytesBounded(SpatialExchangeCodec.MAX_BYTES)
        }
        val text = bytes.toString(Charsets.UTF_8)
        val decoded = if (text.trimStart().startsWith("<")) SpatialExchangeCodec.importGpx(text) else SpatialExchangeCodec.importGeoJson(text)
        val now = System.currentTimeMillis()
        repository.importSpatial(decoded.pins.map { it.copy(id = UUID.randomUUID().toString(),
            visibility = PinVisibility.PRIVATE_VAULT, createdAtUtc = now, updatedAtUtc = now) },
            decoded.tracks.map { it.copy(id = UUID.randomUUID().toString(), visibility = PinVisibility.PRIVATE_VAULT) })
        mutable.update { it.copy(notice = "Imported ${decoded.pins.size} pins and ${decoded.tracks.size} tracks into the encrypted private vault.") }
    }

    fun removeMapPack(pack: OfflineMapPack) = fileOperation {
        mapPacks.remove(pack)
        mutable.update { it.copy(mapPacks = mapPacks.availablePacks(), notice = "Offline pack removed. Vault locations were not changed.") }
    }

    fun exportSpatial(uri: Uri, gpx: Boolean, includePrivate: Boolean) = fileOperation {
        val snapshot = state.value
        check(!snapshot.vaultLoading && snapshot.vaultError == null)
        val text = if (gpx) SpatialExchangeCodec.exportGpx(snapshot.pins, includePrivate, snapshot.tracks)
            else SpatialExchangeCodec.exportGeoJson(snapshot.pins, includePrivate, snapshot.tracks)
        requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use {
            it.write(text.toByteArray(Charsets.UTF_8))
        }
        mutable.update { it.copy(notice = if (includePrivate) "Private plaintext export written to the chosen document."
            else "Standard export written. Secret and private locations were excluded.") }
    }

    private fun fileOperation(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                mutable.update { it.copy(actionError = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                mutable.update { it.copy(actionError = "File operation rejected: ${failure.message?.take(160) ?: "invalid file"}. Vault data was not reset.") }
            }
        }
    }

    private fun operation(onSaved: () -> Unit = {}, action: suspend (VaultRepository) -> Unit) {
        val repository = vault ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action(repository) }
                mutable.update { it.copy(actionError = null) }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(actionError = "Could not save the change. Check the fields; existing vault data has not been reset.") }
            }
        }
    }

    override fun onCleared() {
        voice.setForeground(false)
        database?.close()
        atlas?.close()
    }
}
