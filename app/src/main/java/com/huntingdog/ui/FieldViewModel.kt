// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.app.Application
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
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val journal: List<JournalEntry> = emptyList()
)

class FieldViewModel(application: Application) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(FieldState())
    val state = mutable.asStateFlow()
    private var atlas: AtlasRepository? = null
    private var database: VaultDatabase? = null
    private var vault: VaultRepository? = null
    private var searchJob: Job? = null

    init {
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
                val repository = VaultRepository(opened.dao())
                vault = repository
                mutable.update { it.copy(vaultLoading = false) }
                launch { repository.pins.collect { pins -> mutable.update { it.copy(pins = pins) } } }
                launch { repository.journal.collect { journal -> mutable.update { it.copy(journal = journal) } } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(vaultLoading = false, vaultError = "Vault unavailable. No data or key has been reset. Keep this app installed and seek recovery support.") }
            }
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
        database?.close()
        atlas?.close()
    }
}
