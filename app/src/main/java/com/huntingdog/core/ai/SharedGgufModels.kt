// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.builtins.ListSerializer

// Shared GGUF model store — contract types for the cross-repo spec (v1),
// ~/workspace/shared-gguf-store/SPEC.md. One shared folder `.Sovereign_GGUFs`
// inside a user-picked parent via SAF. SAF only; the folder is untrusted input:
// SHA-256 verification runs before first load, always; the index is advisory.

const val SHARED_GGUF_FOLDER_NAME = ".Sovereign_GGUFs"

enum class SharedModelSource { INDEX, HEADER, BOTH }

/**
 * One model found by the scanner. [sha256] is "" when unknown; [verified] is true
 * only when the hash is known and matches the index or catalog. [recognized] is
 * false for unparseable files: they are listed, never suggested, never loaded.
 */
data class SharedModelInfo(
    val file: String, // bare filename, never a path
    val name: String,
    val arch: String, // general.architecture, or "unknown"
    val quant: String, // e.g. "Q4_K_M", or "unknown"
    val paramsB: Double,
    val paramsSource: String, // "header" | "catalog"
    val bytes: Long,
    val sha256: String,
    val verified: Boolean,
    val source: SharedModelSource,
    val recognized: Boolean
)

/** `models.json` (spec §4, version 1). Unknown fields are ignored on read. */
@Serializable
data class SharedModelsIndex(
    val version: Int = 1,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("updated_by") val updatedBy: String = "",
    val models: List<SharedModelEntry> = emptyList(),
    /**
     * Deletion-guard leases (spec D13): one entry per (package, file),
     * written/refreshed on model open. Additive field — old clients ignore
     * it (`ignoreUnknownKeys = true`), and a missing or corrupt `leases`
     * array decodes to an empty list (see [LenientLeaseListSerializer]),
     * never a load failure.
     */
    @Serializable(with = LenientLeaseListSerializer::class)
    val leases: List<SharedModelLease> = emptyList()
)

/**
 * One deletion-guard lease (spec D13): [packageName] opened [file] most
 * recently at [lastOpen] (ISO-8601 UTC, e.g. `Instant.now().toString()`).
 * One lease per (package, file); refreshed on every open.
 */
@Serializable
data class SharedModelLease(
    @SerialName("package") val packageName: String,
    val file: String, // bare filename, never a path
    @SerialName("last_open") val lastOpen: String
)

/**
 * Lenient decoder for the `leases` array (spec D13): a missing array, a
 * non-array value, or a corrupt element decodes to "no leases" instead of
 * failing the whole `models.json` parse — a corrupt guard must never nuke
 * the model entries. Encoding is the plain list encoding.
 */
internal object LenientLeaseListSerializer : KSerializer<List<SharedModelLease>> {
    private val delegate = ListSerializer(SharedModelLease.serializer())
    override val descriptor: SerialDescriptor = SerialDescriptor("LenientLeaseList", delegate.descriptor)

    override fun serialize(encoder: Encoder, value: List<SharedModelLease>) =
        delegate.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<SharedModelLease> {
        val jsonDecoder = decoder as? JsonDecoder ?: return emptyList()
        val element = runCatching { jsonDecoder.decodeJsonElement() }.getOrNull() ?: return emptyList()
        val array = element as? JsonArray ?: return emptyList()
        val lenient = Json { ignoreUnknownKeys = true }
        return array.mapNotNull {
            runCatching { lenient.decodeFromJsonElement(SharedModelLease.serializer(), it) }.getOrNull()
        }
    }
}

/** Outcome of the deletion-guard check (spec D13) for one shared model file. */
sealed interface SharedDeletionCheck {
    /** No live lease and another copy exists in the folder: delete without prompting. */
    data object Allowed : SharedDeletionCheck
    /** A live lease exists: silent deletion is blocked — prompt, naming the file and [leasePackages]. */
    data class BlockedByLease(val leasePackages: List<String>) : SharedDeletionCheck
    /** No live lease, but this is the only copy in the folder: explicit confirmation naming the file. */
    data object ConfirmOnlyCopy : SharedDeletionCheck
}

/** A pending shared-model deletion prompt: the file plus the guard check that decided its wording. */
data class SharedDeletionPending(val info: SharedModelInfo, val check: SharedDeletionCheck)

@Serializable
data class SharedModelEntry(
    val file: String, // bare filename, never a path
    val name: String = "",
    @SerialName("source_url") val sourceUrl: String = "",
    val sha256: String, // required; entries without a hash are ignored by the loader
    @SerialName("params_b") val paramsB: Double = 0.0,
    val quant: String = "",
    val bytes: Long = 0,
    @SerialName("added_by") val addedBy: String = "",
    @SerialName("added_at") val addedAt: String = "",
    @SerialName("verified_at") val verifiedAt: String = ""
)

/**
 * A known-good model the app can recommend and download. [expectedSha256] is null
 * when no publisher hash has been verified for this build: a download then
 * requires a user-supplied expected SHA-256 (the existing verified-download flow)
 * and no hash is ever invented. [sourceUrl] is "" when no publisher URL has been
 * verified; same rule — the user supplies it at download time. [weightLicense]
 * is the verified licence name from the publisher ("" when unverified — the
 * download flow asks the user to confirm commercial use instead of inventing
 * one). [exactBytes] is true only when [approxBytes] is the exact publisher
 * byte count (not a round estimate): only then does a size mismatch prove
 * the on-disk file is wrong (spec D14).
 */
data class SharedCatalogEntry(
    val name: String,
    val file: String, // expected filename in the shared folder
    val paramsB: Double,
    val quant: String,
    val approxBytes: Long,
    val sourceUrl: String,
    val expectedSha256: String?,
    val weightLicense: String = "",
    val exactBytes: Boolean = false,
    /** One-line commercial-use note from the licence, "" when none applies. */
    val licenceNote: String = ""
)

/** Recommended models (spec §1). Hashes/URLs are pinned only from a verified publisher source. */
object SharedModelCatalog {
    val entries: List<SharedCatalogEntry> = listOf(
        // Qwen3.5-0.8B: UNVERIFIED — empty on purpose, never invent a hash.
        // The publisher (Qwen) ships SafeTensors only: Qwen/Qwen3.5-0.8B
        // (checked 2026-12-06 via the HF tree API — no .gguf in the repo).
        // Every GGUF build is a community quant with its own bytes and hash
        // (axteam, bartowski, daniloreddy, ...), so no single publisher hash
        // exists to pin. Fill this in only once Glenn picks one publisher
        // build to pin, with its source URL and the date checked.
        SharedCatalogEntry("Qwen3.5-0.8B", "qwen3.5-0.8b-q4_k_m.gguf", 0.8, "Q4_K_M", 596_000_000, "", null),
        // LFM3-1.7B Q4_K_M — VERIFIED 2026-12-06 from the publisher repo
        // LiquidAI/LFM3-1.7B-GGUF (the official Liquid AI build), file
        // LFM3-1.7B-Q4_K_M.gguf, 1,099,627,808 bytes, HF LFS oid (SHA-256)
        // via https://huggingface.co/api/models/LiquidAI/LFM3-1.7B-GGUF/tree/main.
        // The publisher filename differs in case from the catalog filename;
        // the hash verifies bytes, not the local name. Size is the exact
        // publisher byte count (exactBytes = true). Licence verified
        // 2026-12-07 from the LICENSE file in the same repo: "LFM Open
        // License v1.0" (license_name "lfm1.0"); §5 licenses commercial use
        // for entities under $10M annual revenue. The download flow asks
        // the user to confirm commercial use rather than asserting it here.
        // The size is still current: the repo's lastModified (2026-11-03)
        // predates the 6 Dec verification (re-checked 7 Dec 2026).
        SharedCatalogEntry(
            "LFM3-1.7B", "lfm3-1.7b-q4_k_m.gguf", 1.7, "Q4_K_M", 1_099_627_808,
            "https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/resolve/main/LFM3-1.7B-Q4_K_M.gguf",
            "3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4",
            weightLicense = "LFM Open License v1.0",
            exactBytes = true,
            licenceNote = "Commercial use is licensed for entities under \$10M annual revenue (licence §5)."
        )
    )
}

/** Suggester outcome (spec §6). [fits] false means nothing fits: say so plainly. */
data class SharedSuggestion(
    val info: SharedModelInfo?, // verified model already present, if any
    val catalog: SharedCatalogEntry?, // model to download, if none present fits
    val expectedRamBytes: Long,
    val reason: String,
    val fits: Boolean
)

/**
 * Why a catalog model counts as missing (spec D14): absent from the folder,
 * or present with the wrong size or hash. A wrong file is missing — it is
 * re-downloaded (or verified), never loaded as the catalog model.
 */
sealed interface SharedMissingReason {
    /** No file with the catalog name (or hash) is in the folder. */
    data object Absent : SharedMissingReason
    /** A same-name file is on disk but its size differs from the catalog's exact byte count. */
    data class WrongSize(val actualBytes: Long, val expectedBytes: Long) : SharedMissingReason
    /** A same-name file is on disk but its hash differs from the catalog's pinned hash ("unknown" when it could not be hashed). */
    data class WrongHash(val actualSha256: String, val expectedSha256: String) : SharedMissingReason
}

/** Fit info for one missing model, computed by the caller from the device hardware (spec §6). */
data class SharedMissingFit(
    val expectedRamBytes: Long,
    /** True when the model fits this device (RAM + tier cap); disk space is the download gate's job, not fit. */
    val fits: Boolean
)

/**
 * One catalog model missing from the shared folder (spec D14): [entry] is
 * the catalog entry, [reason] why it counts as missing, [presentFile] the
 * same-name file on disk when one exists (null when absent). [expectedRamBytes]
 * and [fits] come from the suggester's fit math for this device.
 */
data class SharedMissingModel(
    val entry: SharedCatalogEntry,
    val reason: SharedMissingReason,
    val presentFile: SharedModelInfo?,
    val expectedRamBytes: Long,
    val fits: Boolean
)

/** One legacy private-dir model offered for the one-time migration (spec §9). */
data class LegacyMigrationCandidate(
    val file: java.io.File,
    val name: String,
    val bytes: Long,
    val sha256: String,
    val alreadyInSharedFolder: Boolean
)
