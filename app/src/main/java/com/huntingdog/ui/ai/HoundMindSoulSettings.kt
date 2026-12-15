// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.huntingdog.BuildConfig
import com.huntingdog.core.ai.HoundToolRouter
import com.huntingdog.core.ai.GgufModelSpec
import com.huntingdog.core.ai.MigrationChoice
import com.huntingdog.core.ai.MigrationOutcome
import com.huntingdog.core.ai.PersonaStack
import com.huntingdog.core.ai.SHARED_GGUF_FOLDER_NAME
import com.huntingdog.core.ai.SharedCatalogEntry
import com.huntingdog.core.ai.SharedDeletionCheck
import com.huntingdog.core.ai.SharedGgufIndex
import com.huntingdog.core.ai.SharedGgufVerificationStatus
import com.huntingdog.core.ai.SharedMissingReason
import com.huntingdog.core.ai.SharedModelCatalog
import com.huntingdog.core.ai.SharedVerificationState
import com.huntingdog.core.ai.SharedModelInfo
import com.huntingdog.ui.FieldViewModel
import com.huntingdog.ui.HoundMindState
import java.util.Locale

@Composable
fun HoundMindSoulSettings(model: FieldViewModel, state: HoundMindState) {
    var removal by remember { mutableStateOf<GgufModelSpec?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hound Mind & Soul", style = MaterialTheme.typography.titleLarge)
            Text(state.advice)
            Text(
                if (state.loadedModel != null || state.sharedLoadedModel != null) {
                    "Native llama.cpp model loaded • GGUF native tokenizer."
                } else {
                    "Native llama.cpp inference is bundled. No weights are bundled; load a verified GGUF explicitly."
                }
            )
            if (!state.access) {
                Text(HoundToolRouter.CAPABILITY_SUMMARY)
                if (state.models.isNotEmpty()) {
                    Text("Stored GGUF models (removal is always available)", style = MaterialTheme.typography.titleMedium)
                    state.models.forEach { spec ->
                        Text("${spec.tier} • ${spec.sizeBytes} bytes\nSHA-256: ${spec.sha256}")
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Remove ${spec.tier} model", onClick = { removal = spec }) { Text("Remove model") }
                    }
                }
            } else {
                var soul by remember(state.persona) { mutableStateOf(state.persona.soul) }
                var intent by remember(state.persona) { mutableStateOf(state.persona.intent) }
                var memory by remember(state.persona) { mutableStateOf(state.persona.memory) }
                Text("App-private no-backup Markdown, not SQLCipher-encrypted. Do not put secret locations here. Drafts remain unsaved until Apply.")
                OutlinedTextField(soul, { soul = it.take(65_536) }, label = { Text("soul.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                OutlinedTextField(intent, { intent = it.take(65_536) }, label = { Text("intent.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                OutlinedTextField(memory, { memory = it.take(65_536) }, label = { Text("memory.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                CyberdeckButton(enabled = state.ready && !state.busy, onClickLabel = "Apply persona drafts", onClick = {
                    model.applyHoundPersona(PersonaStack(soul, intent, memory))
                }) {
                    Text("Apply")
                }
                // HD-41: token accounting is a diagnostic, not a routine
                // control; it is collapsed until asked for.
                var tokenDetails by remember { mutableStateOf(false) }
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    toggleState = if (tokenDetails) ToggleableState.On else ToggleableState.Off,
                    onClickLabel = if (tokenDetails) "Hide token details" else "Show token details",
                    onClick = { tokenDetails = !tokenDetails }
                ) { Text(if (tokenDetails) "Hide token details" else "Token details") }
                if (tokenDetails) {
                    Text("Prefix: ${state.prefixTokens} tokens • ${if (state.shortened) "shortened" else "not shortened"}. " +
                        "Rules mode counts exact UTF-8 byte tokens; a loaded native model must supply its own exact tokenizer.")
                }
                SharedModelFolderSection(model, state)
                Text("Model import / download", style = MaterialTheme.typography.titleMedium)
                Text("Obtain compatible Q4 weights and the expected SHA-256 independently from their publisher. Available storage must be at least twice the expected model size.")
                // Plan E (A-P2-18): every download records the publisher's
                // weight licence. A named licence is required; the Pro
                // edition refuses licences that do not permit commercial use.
                // No model URL is shipped or suggested by the app — see
                // manifests/gguf_models.json, which lists no models.
                Text("Record the weight licence exactly as the publisher states it (for example Apache-2.0, MIT, CC-BY-4.0). Pro refuses downloads whose licence does not permit commercial use.")
                var sha by remember { mutableStateOf("") }
                var size by remember { mutableStateOf("") }
                var address by remember { mutableStateOf("") }
                var weightLicense by remember { mutableStateOf("") }
                var commercialOk by remember { mutableStateOf(false) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                    it?.let { uri -> model.importHoundModel(uri, sha, size) }
                }
                OutlinedTextField(sha, { sha = it }, label = { Text("Expected SHA-256") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                OutlinedTextField(size, { size = it }, label = { Text("Expected model bytes") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                val valid = sha.matches(Regex("[a-f0-9]{64}")) && (size.toLongOrNull() ?: 0) >= 8
                CyberdeckButton(enabled = valid && !state.busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import local GGUF") }
                OutlinedTextField(address, { address = it }, label = { Text("Publisher HTTPS URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                OutlinedTextField(weightLicense, { weightLicense = it }, label = { Text("Weight licence") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = commercialOk, onCheckedChange = { commercialOk = it }, enabled = !state.busy)
                    Text("This licence permits commercial use")
                }
                CyberdeckButton(enabled = valid && address.isNotBlank() && weightLicense.isNotBlank() && !state.busy,
                    onClick = { model.downloadHoundModel(address, sha, size, weightLicense.trim(), commercialOk) }) { Text("Download verified GGUF") }
                state.transfer?.let { Text("Received ${it.receivedBytes} / ${it.contentLength ?: "unknown Content-Length"} bytes") }
                state.models.forEach { spec ->
                    Text("${spec.tier} • ${spec.sizeBytes} bytes\nSHA-256: ${spec.sha256}")
                    if (state.loadedModel == spec.filename) {
                        Text("Loaded • GGUF native tokenizer")
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Unload model", onClick = { model.unloadHoundModel() }) { Text("Unload model") }
                    } else {
                        Text("Not loaded • Offline UTF-8 byte tokenizer")
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Load ${spec.tier} model", onClick = { model.loadHoundModel(spec) }) { Text("Load model") }
                    }
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Remove ${spec.tier} model", onClick = { removal = spec }) { Text("Remove model") }
                }
                Text(state.message)
            }
        }
    }
    removal?.let { spec ->
        AlertDialog(onDismissRequest = { removal = null },
            title = { Text("Remove verified model?") },
            text = { Text("Remove ${spec.tier} weights from this app. Persona and encrypted vault data are not removed.") },
            confirmButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.removeHoundModel(spec); removal = null }) { Text("Remove") } },
            dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { removal = null }) { Text("Cancel") } })
    }
}

/**
 * Shared model folder (spec §10/§11): the onboarding picker, the folder +
 * scan + suggestion display, the missing-model list with per-model
 * downloads (spec D14/D6 + Part D §7 downloader — Range resume, SHA-256
 * verify, cache staging + SAF copy-in, never app-private), the one-time
 * legacy migration prompt, and the unknown-hash confirmation. The
 * suggestion card and the missing-model rows download pinned models
 * into the shared folder through the licence dialog — verified, indexed,
 * once. An unpinned catalog model (today: Qwen3.5-0.8B, spec D-2)
 * downloads through the same dialog with a user-supplied publisher URL,
 * SHA-256, size, and weight licence. The legacy "Model import / download"
 * section below is untouched.
 */
@Composable
private fun SharedModelFolderSection(model: FieldViewModel, state: HoundMindState) {
    // First Model screen visit: refresh grant state, scan, suggestion, and
    // the migration prompt. Runs once per entry into this section.
    LaunchedEffect(Unit) { model.refreshSharedStore() }
    // Spec D9: the picker opens at the canonical Documents/.Sovereign_GGUFs
    // folder so every Sovereign app nudges the user to the same one.
    val folderPicker = rememberLauncherForActivityResult(OpenSharedGgufTree()) { uri ->
        uri?.let { model.adoptSharedStore(it) }
    }
    var confirmLoad by remember { mutableStateOf<SharedModelInfo?>(null) }
    // Spec D14: the licence dialog for a missing-model download — the
    // catalog pins the licence name, the user confirms commercial use.
    var downloadTarget by remember { mutableStateOf<SharedCatalogEntry?>(null) }
    var licenceCommercialOk by remember { mutableStateOf(false) }
    // B-minimum (spec D-2): user-supplied values for an unpinned catalog
    // download (today: Qwen3.5-0.8B) — reset whenever the dialog closes.
    var suppliedUrl by remember { mutableStateOf("") }
    var suppliedSha by remember { mutableStateOf("") }
    var suppliedSize by remember { mutableStateOf("") }
    var suppliedLicence by remember { mutableStateOf("") }
    // Part C: the failed-verification file's delete confirmation.
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    Text("Shared model folder", style = MaterialTheme.typography.titleMedium)
    when {
        state.sharedFolderName == null && !state.sharedGrantLost -> {
            Text("Your Sovereign apps share one model folder — Documents/$SHARED_GGUF_FOLDER_NAME — so you download each model once. In the picker, pick Documents and we'll create or adopt the hidden $SHARED_GGUF_FOLDER_NAME folder inside it.")
            CyberdeckButton(enabled = !state.busy, onClick = { folderPicker.launch(null) }) { Text("Choose shared folder") }
            Text("Without a shared folder there is nowhere to load a shared model from. Models are never downloaded into this app privately.")
        }
        state.sharedGrantLost -> {
            Text("Access to the shared model folder was revoked (or app data was cleared). Pick Documents again and we'll re-adopt the hidden $SHARED_GGUF_FOLDER_NAME folder inside it. Models are never downloaded into this app privately.")
            CyberdeckButton(enabled = !state.busy, onClick = { folderPicker.launch(null) }) { Text("Choose shared folder again") }
        }
        else -> {
            Text("Shared folder: ${state.sharedFolderName} / $SHARED_GGUF_FOLDER_NAME")
            Text("Models in this folder are shared with your other Sovereign apps; each model is downloaded once.")
            if (state.sharedModels.isEmpty()) {
                Text("No GGUF models in the shared folder yet.")
            } else {
                state.sharedModels.forEach { info ->
                    Text("${info.name} • ${formatSharedBytes(info.bytes)} • ${info.quant} • ${formatSharedParams(info.paramsB)}\n${info.file}")
                    // Per-model SHA-256 status (Part B.1): explicit and always —
                    // never show a model as verified when it is not. A verifier
                    // result (Part C) overrides the scan status: a file the
                    // verifier proved bad is FAILED even if the index once
                    // claimed it verified.
                    val status = state.sharedVerification[info.file]?.state
                        ?: SharedGgufVerificationStatus.statusFor(info)
                    val shortSha = SharedGgufVerificationStatus.shortSha256(info.sha256)
                    when {
                        status == SharedVerificationState.UNRECOGNIZED -> Text("Unrecognized file: listed only, never suggested or loaded.")
                        state.sharedLoadedModel == info.file -> {
                            Text("Loaded from the shared folder • GGUF native tokenizer")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Unload shared model ${info.name}", onClick = { model.unloadHoundModel() }) { Text("Unload model") }
                        }
                        status == SharedVerificationState.FAILED -> {
                            Text("Failed verification — will not load")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Delete failed file ${info.file}", onClick = { deleteTarget = info.file }) { Text("Delete file") }
                            if (SharedModelCatalog.entries.any { it.file.equals(info.file, ignoreCase = true) }) {
                                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy && state.sharedDownload == null, onClickLabel = "Re-download ${info.name}", onClick = { downloadTarget = SharedModelCatalog.entries.first { it.file.equals(info.file, ignoreCase = true) } }) { Text("Re-download") }
                            }
                        }
                        status == SharedVerificationState.INDEX_CATALOG_MISMATCH -> {
                            val result = state.sharedVerification[info.file]
                            Text("Index/catalog disagreement — index SHA-256 ${SharedGgufVerificationStatus.shortSha256(result?.indexSha256 ?: "")}…, catalog SHA-256 ${SharedGgufVerificationStatus.shortSha256(result?.catalogSha256 ?: "")}…. The loader trusts the index hash.")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { model.reverifySharedModelAgainstCatalog(info.file) }) { Text("Re-verify against catalog hash") }
                        }
                        status == SharedVerificationState.VERIFIED -> {
                            Text("Verified • SHA-256 $shortSha…")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Load verified model ${info.name}", onClick = { model.loadSharedModel(info) }) { Text("Load model") }
                        }
                        status == SharedVerificationState.UNVERIFIED && info.file !in state.sharedUnconfirmedFiles -> {
                            // Known to a catalog/index (the loader verifies
                            // against that hash): load directly.
                            Text("Unverified • SHA-256 $shortSha…")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Load unverified model ${info.name}", onClick = { model.loadSharedModel(info) }) { Text("Load model") }
                        }
                        status == SharedVerificationState.UNVERIFIED -> {
                            Text("Not verified • SHA-256 $shortSha…")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Confirm loading unverified model ${info.name}", onClick = { confirmLoad = info }) { Text("Load model") }
                        }
                        else -> {
                            Text("Load unavailable: this file could not be hashed, so it cannot be verified. Rescan to try again.")
                        }
                    }
                    // Deletion guard (spec D13): the check runs first and
                    // decides the prompt — a live lease or a sole copy is
                    // never deleted silently.
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClickLabel = "Delete shared model ${info.file}", onClick = { model.requestSharedDeletion(info) }) { Text("Delete") }
                }
            }
            state.sharedSuggestion?.let { suggestion ->
                Text("Suggestion", style = MaterialTheme.typography.titleMedium)
                // Device-profile line (Part B.2): the measured facts the
                // recommendation rests on, so it is auditable from the screen.
                state.sharedDeviceProfileLine?.let { Text(it) }
                if (suggestion.fits) {
                    val size = suggestion.info?.bytes ?: suggestion.catalog?.approxBytes ?: 0L
                    val name = suggestion.info?.name ?: suggestion.catalog?.name ?: "Unknown model"
                    Text("Suggested: $name • ${formatSharedBytes(size)} • expected RAM ${formatSharedBytes(suggestion.expectedRamBytes)}")
                    Text(suggestion.reason)
                    if (suggestion.info == null) {
                        Text("This model is not in the shared folder yet — download it from the missing-models list below, or here. A model placed here by another Sovereign app appears after Rescan.")
                        suggestion.catalog?.let { entry ->
                            CyberdeckButton(enabled = !state.busy && state.sharedDownload == null, onClick = { downloadTarget = entry }) { Text("Download ${entry.name}") }
                        }
                    }
                } else {
                    Text("No model fits this device.")
                    Text(suggestion.reason)
                }
            }
            // Missing-model scan (spec D14): catalog models absent from
            // the folder, or present with the wrong size/hash. Each row
            // shows fit info and a download button; the suggester's
            // recommendation is highlighted when it is missing.
            if (state.sharedMissingModels.isNotEmpty()) {
                Text("Missing models", style = MaterialTheme.typography.titleMedium)
                Text("Catalog models that are absent from the shared folder, or present with the wrong size or hash. Downloading replaces a wrong file with the verified publisher build; nothing downloads without your tap.")
                state.sharedMissingModels.forEach { missing ->
                    val entry = missing.entry
                    val recommended = state.sharedSuggestion?.catalog?.name == entry.name
                    Text(
                        (if (recommended) "★ Recommended: " else "") +
                            "${entry.name} • ${formatSharedBytes(entry.approxBytes)} • expected RAM ${formatSharedBytes(missing.expectedRamBytes)}" +
                            if (missing.fits) "" else " • does not fit this device"
                    )
                    Text(when (val reason = missing.reason) {
                        SharedMissingReason.Absent -> "Not in the shared folder."
                        is SharedMissingReason.WrongSize ->
                            "Present with the wrong size (${formatSharedBytes(reason.actualBytes)} on disk, ${formatSharedBytes(reason.expectedBytes)} expected) — counts as missing."
                        is SharedMissingReason.WrongHash ->
                            "Present with the wrong hash — counts as missing."
                    })
                    missing.presentFile?.let { Text("On disk as ${it.file}") }
                    val downloadable = entry.sourceUrl.isNotBlank() && entry.expectedSha256 != null
                    when {
                        !missing.fits -> Text("Download unavailable: this model does not fit this device.")
                        !downloadable -> {
                            Text("No verified publisher build is pinned for this model yet — download it into the shared folder with a publisher URL and SHA-256 you verified.")
                            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { downloadTarget = entry }) {
                                Text("Download into shared folder with your URL and hash")
                            }
                        }
                        else -> CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { downloadTarget = entry }) {
                            Text("Download into shared folder")
                        }
                    }
                }
            }
            // In-flight shared download (Part D): progress + cancel.
            state.sharedDownload?.let { download ->
                Text("Downloading ${download.file}: ${download.phase} • ${formatSharedBytes(download.receivedBytes)} / ${download.totalBytes?.let { formatSharedBytes(it) } ?: "unknown size"}")
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.cancelSharedDownload() }) { Text("Cancel download") }
            }
            Row {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy && !state.sharedVerifying, onClick = { folderPicker.launch(null) }) { Text("Change folder") }
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy && !state.sharedVerifying, onClick = { model.refreshSharedStore() }) { Text("Rescan") }
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy && !state.sharedVerifying, onClick = { model.verifySharedModels() }) { Text("Verify installed models") }
            }
            if (state.sharedVerifying) {
                state.sharedVerifyProgress?.let { Text(it) }
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.cancelSharedVerification() }) { Text("Cancel verification") }
            }
            Text("Picking a different parent creates a second $SHARED_GGUF_FOLDER_NAME folder; Documents keeps all Sovereign apps on the same one.")
        }
    }
    state.sharedMigrationPlan?.let { plan ->
        val choices = remember(plan) { mutableStateMapOf<String, MigrationChoice>() }
        Text("Move legacy models to the shared folder?", style = MaterialTheme.typography.titleMedium)
        Text("These models live in this app's private folder. Moving copies each one into the shared folder, verifies the copy, then deletes the original. A model you skip stays where it is.")
        plan.candidates.forEach { candidate ->
            val choice = choices[candidate.file.absolutePath]
            Text("${candidate.name} • ${formatSharedBytes(candidate.bytes)}${if (candidate.alreadyInSharedFolder) " • already in the shared folder" else ""}")
            Row {
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    enabled = !state.busy,
                    toggleState = if (choice == MigrationChoice.MOVE) ToggleableState.On else ToggleableState.Off,
                    onClickLabel = "Choose move for ${candidate.name}",
                    onClick = { choices[candidate.file.absolutePath] = MigrationChoice.MOVE }
                ) {
                    Text(if (choice == MigrationChoice.MOVE) "✓ Move" else "Move")
                }
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    enabled = !state.busy,
                    toggleState = if (choice == MigrationChoice.SKIP) ToggleableState.On else ToggleableState.Off,
                    onClickLabel = "Choose skip for ${candidate.name}",
                    onClick = { choices[candidate.file.absolutePath] = MigrationChoice.SKIP }
                ) {
                    Text(if (choice == MigrationChoice.SKIP) "✓ Skip" else "Skip")
                }
            }
        }
        Row {
            CyberdeckButton(enabled = !state.busy && choices.isNotEmpty(),
                onClick = { model.runSharedMigration(plan, choices.toMap(), moveAll = false) }) { Text("Apply choices") }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy,
                onClick = { model.runSharedMigration(plan, emptyMap(), moveAll = true) }) { Text("Move all") }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { model.dismissSharedMigration() }) { Text("Decide later") }
        }
    }
    if (state.sharedMigrationResults.isNotEmpty()) {
        Text("Migration results", style = MaterialTheme.typography.titleMedium)
        state.sharedMigrationResults.forEach { outcome ->
            Text(when (outcome) {
                is MigrationOutcome.Moved -> "Moved ${outcome.candidate.name} to the shared folder; original deleted."
                is MigrationOutcome.SkippedAlreadyShared -> "${outcome.candidate.name} was already in the shared folder; the private copy was left in place."
                is MigrationOutcome.Declined -> "Kept ${outcome.candidate.name} in the private folder."
                is MigrationOutcome.Failed -> "${outcome.candidate.name}: ${outcome.reason}"
            })
        }
        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.dismissSharedMigrationResults() }) { Text("Dismiss") }
    }
    confirmLoad?.let { info ->
        AlertDialog(onDismissRequest = { confirmLoad = null },
            title = { Text("Load an unverified model?") },
            text = { Text("${info.file} is not in any catalog or index. Its SHA-256 is ${info.sha256}. Load it only if you obtained this file from a source you trust.") },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.loadSharedModel(info, confirmedSha256 = info.sha256); confirmLoad = null }) { Text("Load anyway") }
            },
            dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { confirmLoad = null }) { Text("Cancel") } })
    }
    // Deletion guard (spec D13): the prompt wording comes from the check —
    // a live lease names the leasing app, a sole copy names the file.
    state.sharedDeletionPending?.let { pending ->
        val info = pending.info
        AlertDialog(onDismissRequest = { model.dismissSharedDeletion() },
            title = { Text("Delete shared model?") },
            text = {
                Text(when (val check = pending.check) {
                    is SharedDeletionCheck.BlockedByLease ->
                        "${info.file} was opened recently by ${check.leasePackages.joinToString(", ")} — another Sovereign app may still be using it. Delete it anyway? That app will have to download it again."
                    SharedDeletionCheck.ConfirmOnlyCopy ->
                        "${info.file} is the only copy of this model in the shared folder. Delete it? You will have to download it again."
                    SharedDeletionCheck.Allowed ->
                        "Delete ${info.file} from the shared folder? Another copy exists, so it can be downloaded again from the shared folder."
                })
            },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.deleteSharedModel(info) }) { Text("Delete") }
            },
            dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.dismissSharedDeletion() }) { Text("Cancel") } })
    }
    // Missing-model download (spec D14/D6): the catalog pins the
    // licence name; the user confirms commercial use, as in the manual
    // download below. The Pro edition requires the confirmation to start
    // the download (legacy licence gate); the free edition records the
    // answer and proceeds either way. The free-space gate runs in the
    // ViewModel before any network and names the numbers if it blocks.
    downloadTarget?.let { entry ->
        val unpinned = entry.sourceUrl.isBlank() || entry.expectedSha256 == null
        val suppliedValid = !unpinned ||
            (suppliedUrl.isNotBlank() &&
                suppliedSha.matches(Regex("[a-f0-9]{64}")) &&
                (suppliedSize.toLongOrNull() ?: 0) >= 8 &&
                suppliedLicence.isNotBlank())
        AlertDialog(onDismissRequest = { downloadTarget = null; licenceCommercialOk = false; suppliedUrl = ""; suppliedSha = ""; suppliedSize = ""; suppliedLicence = "" },
            title = { Text("Download ${entry.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (unpinned) "Downloads into the shared folder. Free space must be at least twice the model size." else "Downloads ${formatSharedBytes(entry.approxBytes)} into the shared folder. Free space must be at least twice the model size.")
                    if (unpinned) {
                        Text("No publisher build is pinned for ${entry.name}: supply the publisher HTTPS URL, the expected SHA-256, and the expected size — the download verifies the hash before copying into the shared folder, and a mismatch deletes the temporary file.")
                        OutlinedTextField(suppliedUrl, { suppliedUrl = it }, label = { Text("Publisher HTTPS URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                        OutlinedTextField(suppliedSha, { suppliedSha = it }, label = { Text("Expected SHA-256") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                        OutlinedTextField(suppliedSize, { suppliedSize = it }, label = { Text("Expected model bytes") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                        OutlinedTextField(suppliedLicence, { suppliedLicence = it }, label = { Text("Weight licence") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                    } else {
                        Text("Weight licence: ${entry.weightLicense.ifBlank { "not recorded" }}.")
                    }
                    entry.licenceNote.takeIf { it.isNotBlank() }?.let { Text(it) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = licenceCommercialOk, onCheckedChange = { licenceCommercialOk = it }, enabled = !state.busy)
                        Text("This licence permits commercial use")
                    }
                    if (BuildConfig.IS_PRO_EDITION) {
                        Text("The Pro edition requires this confirmation before downloading.")
                    }
                }
            },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost,
                    enabled = !state.busy && (!BuildConfig.IS_PRO_EDITION || licenceCommercialOk) && suppliedValid,
                    onClick = {
                        if (unpinned) {
                            model.downloadSharedModel(
                                entry, licenceCommercialOk, replaceExisting = true,
                                sourceUrl = suppliedUrl.trim(),
                                expectedSha256 = suppliedSha.trim().lowercase(),
                                expectedBytes = suppliedSize.toLongOrNull(),
                                weightLicense = suppliedLicence.trim()
                            )
                        } else {
                            model.downloadSharedModel(entry, licenceCommercialOk, replaceExisting = true)
                        }
                        downloadTarget = null
                        licenceCommercialOk = false
                        suppliedUrl = ""
                        suppliedSha = ""
                        suppliedSize = ""
                        suppliedLicence = ""
                    }
                ) { Text("Download") }
            },
            dismissButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { downloadTarget = null; licenceCommercialOk = false; suppliedUrl = ""; suppliedSha = ""; suppliedSize = ""; suppliedLicence = "" }) { Text("Cancel") }
            })
    }
    deleteTarget?.let { file ->
        AlertDialog(onDismissRequest = { deleteTarget = null },
            title = { Text("Delete failed model?") },
            text = { Text("$file failed verification and will not load. Delete it from the shared folder? Its index entry is removed too.") },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.deleteSharedModel(file); deleteTarget = null }) { Text("Delete") }
            },
            dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { deleteTarget = null }) { Text("Cancel") } })
    }
}

private fun formatSharedBytes(bytes: Long): String = when {
    bytes < 0 -> "unknown size"
    bytes < 1024L * 1024 -> "$bytes bytes"
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatSharedParams(paramsB: Double): String =
    if (paramsB > 0) String.format(Locale.US, "%.1fB params", paramsB) else "params unknown"
