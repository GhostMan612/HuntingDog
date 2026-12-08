// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.ai.GgufModelSpec
import com.huntingdog.core.entitlement.BillingUiSnapshot
import com.huntingdog.core.ai.HoundResponse
import com.huntingdog.core.ai.MigrationOutcome
import com.huntingdog.core.ai.MigrationPlan
import com.huntingdog.core.ai.ModelTransferProgress
import com.huntingdog.core.ai.PersonaStack
import com.huntingdog.core.ai.SharedDeletionPending
import com.huntingdog.core.ai.SharedMissingModel
import com.huntingdog.core.ai.SharedModelInfo
import com.huntingdog.core.ai.SharedDownloadProgress
import com.huntingdog.core.ai.SharedSuggestion
import com.huntingdog.core.ai.SharedVerificationResult

data class HoundMindState(
    val access: Boolean = false,
    val ready: Boolean = false,
    val busy: Boolean = false,
    val advice: String = "",
    val persona: PersonaStack = PersonaStack.DEFAULT,
    val shortened: Boolean = false,
    val prefixTokens: Int = 0,
    val models: List<GgufModelSpec> = emptyList(),
    val billingUi: BillingUiSnapshot = BillingUiSnapshot.freeDefault(),
    val transferMessage: String = "",
    val sharedGgufDir: String = "",
    val sharedGgufFiles: List<String> = emptyList(),
    val linkedGgufTree: Boolean = false,
    val loadedModel: String? = null,
    val nativeTokenizer: Boolean = false,
    // Shared GGUF store (spec §10): the folder the picker adopted, the scan,
    // the suggester outcome, and the one-time migration prompt. All null/empty
    // until the Model screen is first visited (FieldViewModel.refreshSharedStore).
    /** Parent display name (e.g. "Documents") when a grant is held; null when never set up. */
    val sharedFolderName: String? = null,
    /** A grant is stored but the OS no longer holds it: the UI re-prompts (spec §10). */
    val sharedGrantLost: Boolean = false,
    val sharedModels: List<SharedModelInfo> = emptyList(),
    /** Catalog models missing from the shared folder (spec D14): absent, or present with the wrong size/hash — each with fit info and a download button. Empty until the first refresh. */
    val sharedMissingModels: List<SharedMissingModel> = emptyList(),
    val sharedSuggestion: SharedSuggestion? = null,
    /** Device-profile line for the recommendation card (Part B.2: total RAM,
     * tier + param cap + context tokens, free /data); null before the first
     * refresh. Computed by [com.huntingdog.core.ai.SharedModelSuggester]. */
    val sharedDeviceProfileLine: String? = null,
    /** Per-file results of "Verify installed models" (Part C), keyed by
     * filename. Empty until the action runs; a Rescan does not clear it
     * (the results describe the files on disk, not the scan). */
    val sharedVerification: Map<String, SharedVerificationResult> = emptyMap(),
    /** True while "Verify installed models" is running. */
    val sharedVerifying: Boolean = false,
    /** Per-file progress text while verifying ("Verifying 2 of 5: …"). */
    val sharedVerifyProgress: String? = null,
    /** In-progress shared-folder download (Part D), or null when none is
     * running. Progress survives the download job's finally — the job
     * clears it when it ends. */
    val sharedDownload: SharedDownloadProgress? = null,
    /** Filenames of unverified models unknown to any catalog/index: loading one
     * needs an explicit user confirmation naming the file and its hash (spec §11). */
    val sharedUnconfirmedFiles: Set<String> = emptySet(),
    /** Filename of the loaded shared model, if any (legacy load uses [loadedModel]). */
    val sharedLoadedModel: String? = null,
    /** Pending one-time migration prompt, or null when there is nothing to ask about. */
    val sharedMigrationPlan: MigrationPlan? = null,
    val sharedMigrationResults: List<MigrationOutcome> = emptyList(),
    /** Pending shared-model deletion prompt (spec D13), or null when nothing is asked. */
    val sharedDeletionPending: SharedDeletionPending? = null,
    val transfer: ModelTransferProgress? = null,
    val response: HoundResponse? = null,
    val message: String = "Offline deterministic tools are available to entitled users. Load a verified GGUF model for native inference."
)
