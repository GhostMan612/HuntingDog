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
import android.util.AtomicFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huntingdog.BuildConfig
import com.huntingdog.data.atlas.AndroidAtlas
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.atlas.ReferenceRegulation
import com.huntingdog.data.atlas.SurvivalGuide
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultDatabase
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.RoomRecordingSessionStore
import com.huntingdog.data.vault.VaultRepository
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.VaultKeyStore
import com.huntingdog.core.vault.TransferGeofence
import com.huntingdog.core.vault.TransferJournal
import com.huntingdog.core.vault.TransferPersona
import com.huntingdog.core.vault.TransferPin
import com.huntingdog.core.vault.TransferPoint
import com.huntingdog.core.vault.TransferTrack
import com.huntingdog.core.vault.VaultTransferCodec
import com.huntingdog.core.vault.VaultTransferException
import com.huntingdog.core.vault.VaultTransferPayload
import java.io.ByteArrayOutputStream
import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.data.vault.MeshPeerEntity
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.AppLock
import com.huntingdog.data.vault.AppLockMode
import com.huntingdog.data.vault.AppLockOutcome
import com.huntingdog.data.vault.AppLockStore
import com.huntingdog.data.vault.AppLockUiState
import com.huntingdog.core.HeavyTransferGuard
import com.huntingdog.core.mesh.AndroidMeshIdentityStore
import com.huntingdog.core.mesh.AndroidMeshTransport
import com.huntingdog.core.mesh.DiscoveredMeshPeer
import com.huntingdog.core.mesh.MantleMeshService
import com.huntingdog.core.mesh.MantlePacketCodec
import com.huntingdog.core.mesh.RadioRecipientBinding
import com.huntingdog.core.mesh.MantlePayload
import com.huntingdog.core.mesh.MantleTrustCardCodec
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshIdentity
import com.huntingdog.core.mesh.PeerTrust
import com.huntingdog.core.mesh.PinDeletePayload
import com.huntingdog.core.mesh.PinSharePayload
import com.huntingdog.core.mesh.PendingMeshPack
import com.huntingdog.core.mesh.QrPinPackCodec
import com.huntingdog.core.mesh.SosActivationComposer
import com.huntingdog.core.mesh.SosBeaconPayload
import com.huntingdog.core.mesh.SosBroadcastPack
import com.huntingdog.core.mesh.StandStatusPayload
import com.huntingdog.core.mesh.TextMessagePayload
import com.huntingdog.core.recon.AircraftTelemetry
import com.huntingdog.core.recon.DjiMobileSdkBridge
import com.huntingdog.core.recon.DjiWpmlCodec
import com.huntingdog.core.recon.ReconAircraftBridge
import com.huntingdog.core.recon.ReconComplianceGate
import com.huntingdog.core.recon.ReconMissionPlan
import com.huntingdog.core.entitlement.EditionEntitlementProvider
import com.huntingdog.core.entitlement.createEntitlementRepository
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.core.ai.*
import com.huntingdog.core.map.VoiceNavigationService
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.map.AndroidMapPackInspector
import com.huntingdog.core.map.OfflineMapPack
import com.huntingdog.core.map.OfflineMapPackManager
import com.huntingdog.core.map.readBytesBounded
import com.huntingdog.data.map.SpatialExchangeCodec
import com.huntingdog.core.sensors.FieldSensorRepository
import com.huntingdog.core.sensors.RecordingStoreProvider
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class FieldState(
    val referenceLoading: Boolean = true,
    val vaultLoading: Boolean = true,
    val referenceError: String? = null,
    val vaultError: String? = null,
    val busy: Boolean = false,
    val actionError: String? = null,
    val regulations: List<ReferenceRegulation> = emptyList(),
    val lands: List<PublicLand> = emptyList(),
    val guides: List<SurvivalGuide> = emptyList(),
    val pins: List<VaultPin> = emptyList(),
    val journal: List<JournalEntry> = emptyList(),
    val tracks: List<BreadcrumbTrack> = emptyList(),
    val mapPacks: List<OfflineMapPack> = emptyList(),
    val orphanedMapFiles: List<String> = emptyList(),
    // J1: corrupt .pack.json registrations, listed in Map Tools alongside the
    // orphaned data files so they can be removed instead of lingering.
    val corruptPackFiles: List<String> = emptyList(),
    val mapPacksError: String? = null,
    val selectedMapPackId: String? = null,
    val windText: String = "",
    val uiPreferencesError: String? = null,
    val droneMissions: List<ReconMissionPlan> = emptyList(),
    val activeReconMissionId: String? = null,
    val reconAccess: Boolean = false,
    val reconTelemetry: AircraftTelemetry = AircraftTelemetry(),
    val notice: String? = null
)

internal class SerialPacketProcessor(
    capacity: Int = 64,
    private val process: suspend (String) -> Unit
) {
    private val channel = Channel<String>(capacity, BufferOverflow.SUSPEND)
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            for (text in channel) {
                try {
                    process(text)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Unit
                }
            }
        }
    }

    suspend fun offer(text: String) {
        channel.send(text)
    }

    fun tryOffer(text: String): Boolean = channel.trySend(text).isSuccess

    fun stop() {
        // A-P3-14: stop() used to close the channel AND cancel the consumer
        // job, discarding any packets still queued (up to 64) without
        // processing. Closing a channel does not discard buffered elements —
        // the consumer loop drains them — so stop() now only closes the
        // channel and lets the job finish draining. The only caller is
        // onCleared() (VM teardown), where viewModelScope cancellation bounds
        // the drain, so packets still queued at teardown may still be lost;
        // that residual loss is documented here instead of silent.
        channel.close()
    }
}

// ---------------------------------------------------------------------------
// HD-25: encrypted-transfer coordinator
// ---------------------------------------------------------------------------

/** Which encrypted transfer a pending system-picker result belongs to. */
enum class VaultTransferKind { EXPORT, IMPORT }

/**
 * Where a pending transfer is: waiting for a picker, waiting for the
 * passphrase, running, or showing the decrypted import preview.
 */
enum class VaultTransferPhase { PICKING, AWAITING_PASSPHRASE, RUNNING, PREVIEW_READY }

/**
 * HD-25: the ephemeral state of one encrypted transfer.
 *
 * It deliberately holds ONLY what is needed to resume after a picker or a
 * rotation: the document URI as a string (the ViewModel, not the UI
 * composition, owns it), the kind, and whether the app was locked or
 * backgrounded in between. It never holds the passphrase or the decrypted
 * archive. A lock/backgrounding moves it back to
 * [VaultTransferPhase.AWAITING_PASSPHRASE] with [interrupted] set, so the
 * user must authenticate (when a lock is set) and type the passphrase again;
 * process death simply drops it and the user starts over. Nothing here is
 * persisted to disk.
 */
data class PendingVaultTransfer(
    val kind: VaultTransferKind,
    val uri: String? = null,
    val phase: VaultTransferPhase = VaultTransferPhase.PICKING,
    val interrupted: Boolean = false,
    val message: String? = null
)

/**
 * The pure state machine behind [PendingVaultTransfer]. Kept free of
 * Android types so the interruption rules (HD-25) are unit-testable:
 * - a picker that backgrounds the activity never loses the operation;
 * - a lock or backgrounding while a passphrase/preview is pending forces
 *   passphrase re-entry (the passphrase is never carried across);
 * - a running operation is left to finish or fail honestly.
 */
internal class VaultTransferCoordinator {
    private var pending: PendingVaultTransfer? = null

    fun state(): PendingVaultTransfer? = pending

    fun pickerOpened(kind: VaultTransferKind) {
        pending = PendingVaultTransfer(kind = kind, phase = VaultTransferPhase.PICKING)
    }

    fun pickerCancelled() {
        pending = null
    }

    /**
     * The picker result can outlive the coordinator after process death:
     * the activity result registry delivers it to the recreated activity.
     * Accept it as a fresh passphrase request instead of silently dropping
     * the user's pick. The document grant may already be gone, in which case
     * the read fails safely with a visible error and nothing is written.
     */
    fun pickerReturned(kind: VaultTransferKind, uri: String) {
        val current = pending
        pending = when {
            current == null -> PendingVaultTransfer(
                kind = kind, uri = uri, phase = VaultTransferPhase.AWAITING_PASSPHRASE
            )
            // A lock may have interrupted the picker; the result still
            // belongs to the operation, so attach it and keep interrupted set.
            current.kind != kind -> return
            else -> current.copy(uri = uri, phase = VaultTransferPhase.AWAITING_PASSPHRASE)
        }
    }

    fun onBackgrounded() {
        val current = pending ?: return
        // Nothing to lose before a document is chosen, and a running
        // operation is allowed to finish or fail on its own.
        if (current.phase == VaultTransferPhase.PICKING || current.phase == VaultTransferPhase.RUNNING) return
        pending = current.copy(
            phase = VaultTransferPhase.AWAITING_PASSPHRASE, interrupted = true, message = null
        )
    }

    fun onLocked() {
        val current = pending ?: return
        // A picker may be in flight: keep it resumable and only mark the
        // interruption; the result will attach the URI when it arrives.
        pending = if (current.phase == VaultTransferPhase.PICKING) {
            current.copy(interrupted = true)
        } else {
            current.copy(
                phase = VaultTransferPhase.AWAITING_PASSPHRASE, interrupted = true, message = null
            )
        }
    }

    fun started() {
        pending = pending?.copy(
            phase = VaultTransferPhase.RUNNING, interrupted = false, message = null
        )
    }

    fun previewReady() {
        pending = pending?.copy(phase = VaultTransferPhase.PREVIEW_READY)
    }

    fun awaitingPassphrase(message: String? = null) {
        pending = pending?.copy(phase = VaultTransferPhase.AWAITING_PASSPHRASE, message = message)
    }

    fun clear() {
        pending = null
    }
}

// ---------------------------------------------------------------------------
// HD-28: import preview planner
// ---------------------------------------------------------------------------

/**
 * What an archive record means for the local vault. Only [ADD] and
 * [ARCHIVE_NEWER] import by default; [CONFLICT] needs an explicit
 * [VaultImportResolution.PREFER_ARCHIVE]; everything else is kept or skipped.
 */
enum class VaultImportStatus {
    ADD,             // id not in the vault
    ARCHIVE_NEWER,   // same id, archive timestamp is newer
    LOCAL_NEWER,     // same id, local timestamp is newer -> local kept
    CONFLICT,        // same id and timestamp, different contents -> explicit choice
    IDENTICAL,       // same id and contents
    LOCAL_DELETED,   // vault tombstone: a deleted record is never resurrected
    OVER_PIN_LIMIT,  // new pin beyond the Free pin limit
    SECRET_RETYPE   // a secret fishing spot would be reclassified
}

data class VaultImportKindCounts(
    val added: Int = 0,
    val archiveNewer: Int = 0,
    val localNewer: Int = 0,
    val conflicts: Int = 0,
    val identical: Int = 0,
    val localDeleted: Int = 0,
    val overPinLimit: Int = 0,
    val secretRetypes: Int = 0,
    val duplicates: Int = 0,
    /** HD-28: conflicts the user explicitly chose to replace in the preview. */
    val conflictsReplaced: Int = 0
) {
    val importedByDefault: Int get() = added + archiveNewer + conflictsReplaced
    val keptLocal: Int get() = localNewer + identical + localDeleted
    val skipped: Int get() = identical + localDeleted + overPinLimit + secretRetypes + duplicates
}

/** Which vault record a preview row resolves. */
enum class VaultImportRecordKind { PIN, TRACK, JOURNAL }

/**
 * HD-28: one conflicting record offered in the preview. [id] is the archive
 * id and [label] is display text (the archive title/name), never vault data
 * that the dialog would not already show.
 */
data class VaultImportConflict(
    val kind: VaultImportRecordKind,
    val id: String,
    val label: String
)

/**
 * HD-28: the user's per-record resolution of conflicts, empty by default
 * (keep local). Only [VaultImportStatus.CONFLICT] records can be replaced
 * this way: a newer local record stays protected even when its id is listed.
 */
data class VaultImportReplaceChoices(
    val pins: Set<String> = emptySet(),
    val tracks: Set<String> = emptySet(),
    val journal: Set<String> = emptySet()
) {
    fun ids(kind: VaultImportRecordKind): Set<String> = when (kind) {
        VaultImportRecordKind.PIN -> pins
        VaultImportRecordKind.TRACK -> tracks
        VaultImportRecordKind.JOURNAL -> journal
    }

    fun isReplaced(kind: VaultImportRecordKind, id: String): Boolean = id in ids(kind)

    fun toggled(kind: VaultImportRecordKind, id: String): VaultImportReplaceChoices {
        val next = ids(kind).let { if (id in it) it - id else it + id }
        return when (kind) {
            VaultImportRecordKind.PIN -> copy(pins = next)
            VaultImportRecordKind.TRACK -> copy(tracks = next)
            VaultImportRecordKind.JOURNAL -> copy(journal = next)
        }
    }

    val total: Int get() = pins.size + tracks.size + journal.size
}

/** How the user resolves same-timestamp conflicts in the preview. */
enum class VaultImportResolution {
    /** Default: import new records and archive-newer updates, keep local on conflicts. */
    KEEP_NEWEST,

    /** Explicit choice: also replace same-timestamp conflicts with the archive copy. */
    PREFER_ARCHIVE
}

/**
 * HD-28: the comparison of one archive against the current vault. It is a
 * snapshot for the preview; the ViewModel re-derives it against the live vault
 * before applying, so a stale preview cannot bypass the pin limit or overwrite
 * records that changed in between.
 */
data class VaultImportPlan(
    val exportedAtUtc: Long,
    val sourceEdition: String,
    val pinStatus: Map<String, VaultImportStatus>,
    val trackStatus: Map<String, VaultImportStatus>,
    val journalStatus: Map<String, VaultImportStatus>,
    val pinCounts: VaultImportKindCounts,
    val trackCounts: VaultImportKindCounts,
    val journalCounts: VaultImportKindCounts,
    val localOnlyPins: Int,
    val localOnlyTracks: Int,
    val localOnlyJournal: Int,
    val pinLimit: Int,
    val localPinCount: Int,
    val archivePinCount: Int,
    val personaAvailable: Boolean,
    val conflictSamples: List<String>,
    /** HD-28: every conflicting record, so the preview can resolve them one by one. */
    val conflicts: List<VaultImportConflict> = emptyList()
) {
    val pinsAfterDefaultImport: Int get() = localPinCount + pinCounts.added
    val hasConflicts: Boolean
        get() = pinCounts.conflicts + trackCounts.conflicts + journalCounts.conflicts > 0
    val keptLocalTotal: Int get() = pinCounts.keptLocal + trackCounts.keptLocal + journalCounts.keptLocal
    val conflictTotal: Int get() = pinCounts.conflicts + trackCounts.conflicts + journalCounts.conflicts
    val overPinLimitTotal: Int get() = pinCounts.overPinLimit

    /** HD-28: pin slots after the default import plus the user's per-record choices. */
    fun pinsAfterImport(choices: VaultImportReplaceChoices = VaultImportReplaceChoices()): Int =
        // Only brand-new records take a slot: archiveNewer / conflictsReplaced
        // replace an existing id.
        localPinCount + countsWith(choices).pins.added

    /**
     * HD-28: the preview counts after per-record choices. A chosen conflict
     * moves from [VaultImportKindCounts.conflicts] to
     * [VaultImportKindCounts.conflictsReplaced] (and therefore into
     * [VaultImportKindCounts.importedByDefault]); nothing else changes, so
     * the Free pin-limit and keep-local figures stay honest.
     */
    fun countsWith(choices: VaultImportReplaceChoices): VaultImportChoiceCounts {
        fun adjusted(
            statuses: Map<String, VaultImportStatus>,
            counts: VaultImportKindCounts,
            chosen: Set<String>
        ): VaultImportKindCounts {
            val replaced = statuses.count { (id, status) ->
                status == VaultImportStatus.CONFLICT && id in chosen
            }
            return counts.copy(
                conflicts = counts.conflicts - replaced,
                conflictsReplaced = counts.conflictsReplaced + replaced
            )
        }
        return VaultImportChoiceCounts(
            pins = adjusted(pinStatus, pinCounts, choices.pins),
            tracks = adjusted(trackStatus, trackCounts, choices.tracks),
            journal = adjusted(journalStatus, journalCounts, choices.journal)
        )
    }
}

/** HD-28: counts for all three record kinds after per-record choices. */
data class VaultImportChoiceCounts(
    val pins: VaultImportKindCounts,
    val tracks: VaultImportKindCounts,
    val journal: VaultImportKindCounts
) {
    val conflictsReplaced: Int
        get() = pins.conflictsReplaced + tracks.conflictsReplaced + journal.conflictsReplaced
}

/** The archive subset the user asked to write, plus the persona opt-in. */
internal fun VaultImportPlan.importPayload(
    payload: VaultTransferPayload,
    resolution: VaultImportResolution,
    restorePersona: Boolean,
    replace: VaultImportReplaceChoices = VaultImportReplaceChoices()
): VaultTransferPayload = VaultTransferPayload(
    formatVersion = payload.formatVersion,
    exportedAtUtc = payload.exportedAtUtc,
    sourceEdition = payload.sourceEdition,
    itemCounts = payload.itemCounts,
    pins = payload.pins.distinctBy { it.id }
        .filter { accepts(VaultImportRecordKind.PIN, it.id, pinStatus[it.id], resolution, replace) },
    tracks = payload.tracks.distinctBy { it.id }
        .filter { accepts(VaultImportRecordKind.TRACK, it.id, trackStatus[it.id], resolution, replace) },
    journal = payload.journal.distinctBy { it.id }
        .filter { accepts(VaultImportRecordKind.JOURNAL, it.id, journalStatus[it.id], resolution, replace) },
    persona = if (restorePersona) payload.persona else null
)

private fun VaultImportPlan.accepts(
    kind: VaultImportRecordKind,
    id: String,
    status: VaultImportStatus?,
    resolution: VaultImportResolution,
    replace: VaultImportReplaceChoices
): Boolean = when (status) {
    VaultImportStatus.ADD, VaultImportStatus.ARCHIVE_NEWER -> true
    VaultImportStatus.CONFLICT ->
        resolution == VaultImportResolution.PREFER_ARCHIVE || replace.isReplaced(kind, id)
    else -> false
}

/**
 * What an applied import changed, so it can be undone per record (HD-28):
 * the local copies of every record the import overwrote ([replacedLocal]),
 * the ids it added, and the records as the import wrote them ([imported]).
 * Comparing the live vault against [imported] at undo time is what lets the
 * undo touch only what the import touched: a record edited since the import
 * no longer matches [imported], so it is kept as-is instead of being
 * overwritten or removed, and records the import never touched are never
 * part of the undo at all. [imported] is null only in undo records sealed
 * by an older app version; without it an interim edit cannot be told apart
 * from the imported copy, so undo keeps every touched record and says so.
 * The payload is vault content, so it is only ever held in memory or sealed
 * by [VaultImportUndoJournal] under the vault key - never written in clear.
 */
internal data class VaultImportRollback(
    val replacedLocal: VaultTransferPayload,
    val addedPinIds: List<String>,
    val addedTrackIds: List<String>,
    val addedJournalIds: List<String>,
    val imported: VaultTransferPayload? = null
) {
    val isEmpty: Boolean
        get() = replacedLocal.pins.isEmpty() && replacedLocal.tracks.isEmpty() &&
            replacedLocal.journal.isEmpty() && addedPinIds.isEmpty() &&
            addedTrackIds.isEmpty() && addedJournalIds.isEmpty()
}

internal fun VaultImportPlan.rollbackFor(
    payload: VaultTransferPayload,
    localPins: List<VaultPin>,
    localTracks: List<BreadcrumbTrack>,
    localJournal: List<JournalEntry>,
    resolution: VaultImportResolution,
    replace: VaultImportReplaceChoices = VaultImportReplaceChoices()
): VaultImportRollback {
    fun replaced(kind: VaultImportRecordKind, id: String, status: VaultImportStatus?): Boolean =
        status == VaultImportStatus.ARCHIVE_NEWER ||
            (status == VaultImportStatus.CONFLICT &&
                (resolution == VaultImportResolution.PREFER_ARCHIVE || replace.isReplaced(kind, id)))
    val pinsById = localPins.associateBy { it.id }
    val tracksById = localTracks.associateBy { it.id }
    val journalById = localJournal.associateBy { it.id }
    // HD-28: the records as the import will write them, so undo can tell an
    // untouched imported record from one edited since. Two repository rules
    // are baked in here so the comparison at undo time is exact: an archive
    // pin without a zone keeps the destination zone (HD-11) and a secret
    // spot is stored private; a journal pin reference is detached when the
    // pin is not reachable after the import.
    val selected = importPayload(payload, resolution, restorePersona = false, replace = replace)
    val reachablePinIds = localPins.filter { !it.deletedFlag }.mapTo(mutableSetOf()) { it.id }
    selected.pins.mapTo(reachablePinIds) { it.id }
    val imported = selected.copy(
        pins = selected.pins.map { pin ->
            pin.copy(
                geofence = pin.geofence ?: pinsById[pin.id]?.toTransferPin()?.geofence,
                visibility = if (pin.type == PinType.SECRET_FISHING_SPOT.name) {
                    PinVisibility.PRIVATE_VAULT.name
                } else {
                    pin.visibility
                }
            )
        },
        journal = selected.journal.map { entry ->
            if (entry.pinId != null && entry.pinId !in reachablePinIds) {
                entry.copy(pinId = null)
            } else {
                entry
            }
        },
        persona = null
    )
    return VaultImportRollback(
        replacedLocal = VaultTransferPayload(
            formatVersion = VaultTransferCodec.FORMAT_VERSION,
            exportedAtUtc = System.currentTimeMillis(),
            sourceEdition = "rollback",
            itemCounts = emptyMap(),
            pins = payload.pins.distinctBy { it.id }
                .filter { replaced(VaultImportRecordKind.PIN, it.id, pinStatus[it.id]) }
                .mapNotNull { pinsById[it.id]?.toTransferPin() },
            tracks = payload.tracks.distinctBy { it.id }
                .filter { replaced(VaultImportRecordKind.TRACK, it.id, trackStatus[it.id]) }
                .mapNotNull { tracksById[it.id]?.toTransferTrack() },
            journal = payload.journal.distinctBy { it.id }
                .filter { replaced(VaultImportRecordKind.JOURNAL, it.id, journalStatus[it.id]) }
                .mapNotNull { journalById[it.id]?.toTransferJournal() }
        ),
        addedPinIds = payload.pins.distinctBy { it.id }.filter { pinStatus[it.id] == VaultImportStatus.ADD }.map { it.id },
        addedTrackIds = payload.tracks.distinctBy { it.id }.filter { trackStatus[it.id] == VaultImportStatus.ADD }.map { it.id },
        addedJournalIds = payload.journal.distinctBy { it.id }.filter { journalStatus[it.id] == VaultImportStatus.ADD }.map { it.id },
        imported = imported
    )
}

/**
 * HD-28: what undoing the last import would do against the live vault, one
 * record at a time. [restore] holds the pre-import copies to write back and
 * the remove lists hold added records to delete; [keptEditedCount] counts
 * records the import touched that have changed since (edited, deleted, or
 * sealed without an imported snapshot by an older app) and are therefore
 * kept exactly as they are. Records the import never touched appear in none
 * of these lists, so interim edits to them always survive the undo.
 */
internal data class VaultImportUndoPlan(
    val restore: VaultTransferPayload,
    val removePinIds: List<String>,
    val removeTrackIds: List<String>,
    val removeJournalIds: List<String>,
    val keptEditedCount: Int
) {
    val restoredCount: Int
        get() = restore.pins.size + restore.tracks.size + restore.journal.size
    val removedCount: Int
        get() = removePinIds.size + removeTrackIds.size + removeJournalIds.size
}

/**
 * HD-28: plan a per-record undo. A replaced record is restored only while
 * the live copy still matches what the import wrote; an added record is
 * removed only on the same condition. Anything else - an interim edit, a
 * delete/tombstone since the import, a missing row, or a legacy undo record
 * with no imported snapshot - is kept and counted, never silently
 * overwritten. A record already back at its pre-import copy (or an added
 * record already gone) is a no-op, so retrying a partway-failed undo is
 * safe. Restoring a pin whose pre-import copy had no zone still keeps the
 * current zone: clearing a zone stays a local editor action (HD-11).
 */
internal fun VaultImportRollback.undoPlan(
    currentPins: List<VaultPin>,
    currentTracks: List<BreadcrumbTrack>,
    currentJournal: List<JournalEntry>
): VaultImportUndoPlan {
    var keptEdited = 0
    val currentPinsById = currentPins.associateBy { it.id }
    val currentTracksById = currentTracks.associateBy { it.id }
    val currentJournalById = currentJournal.associateBy { it.id }
    val importedPinsById = imported?.pins?.associateBy { it.id } ?: emptyMap()
    val importedTracksById = imported?.tracks?.associateBy { it.id } ?: emptyMap()
    val importedJournalById = imported?.journal?.associateBy { it.id } ?: emptyMap()

    val restorePins = replacedLocal.pins.filter { preImport ->
        val current = currentPinsById[preImport.id]
        when {
            current == null || current.deletedFlag -> { keptEdited++; false }
            current.toTransferPin() == preImport -> false
            current.toTransferPin() == importedPinsById[preImport.id] -> true
            else -> { keptEdited++; false }
        }
    }
    val restoreTracks = replacedLocal.tracks.filter { preImport ->
        val current = currentTracksById[preImport.id]
        when {
            current == null -> { keptEdited++; false }
            current.toTransferTrack() == preImport -> false
            current.toTransferTrack() == importedTracksById[preImport.id] -> true
            else -> { keptEdited++; false }
        }
    }
    val restoreJournal = replacedLocal.journal.filter { preImport ->
        val current = currentJournalById[preImport.id]
        when {
            current == null -> { keptEdited++; false }
            current.toTransferJournal() == preImport -> false
            current.toTransferJournal() == importedJournalById[preImport.id] -> true
            else -> { keptEdited++; false }
        }
    }
    val removePinIds = addedPinIds.filter { id ->
        val current = currentPinsById[id]
        when {
            current == null -> false
            !current.deletedFlag && current.toTransferPin() == importedPinsById[id] -> true
            else -> { keptEdited++; false }
        }
    }
    val removeTrackIds = addedTrackIds.filter { id ->
        val current = currentTracksById[id]
        when {
            current == null -> false
            current.toTransferTrack() == importedTracksById[id] -> true
            else -> { keptEdited++; false }
        }
    }
    val removeJournalIds = addedJournalIds.filter { id ->
        val current = currentJournalById[id]
        when {
            current == null -> false
            current.toTransferJournal() == importedJournalById[id] -> true
            else -> { keptEdited++; false }
        }
    }
    return VaultImportUndoPlan(
        restore = replacedLocal.copy(
            pins = restorePins,
            tracks = restoreTracks,
            journal = restoreJournal,
            persona = null
        ),
        removePinIds = removePinIds,
        removeTrackIds = removeTrackIds,
        removeJournalIds = removeJournalIds,
        keptEditedCount = keptEdited
    )
}

/**
 * HD-28: compare an archive against the vault. Pro archives are legitimate on
 * a Free install: they are never rejected, but new pins are admitted only up
 * to the Free pin limit, and the rest are reported as [VaultImportStatus.OVER_PIN_LIMIT]
 * (kept in the archive, never silently dropped, never allowed to bypass the
 * limit). Tracks and journal entries are not pin-limited.
 */
internal fun planVaultImport(
    payload: VaultTransferPayload,
    localPins: List<VaultPin>,
    localTracks: List<BreadcrumbTrack>,
    localJournal: List<JournalEntry>,
    pinLimit: Int
): VaultImportPlan {
    val pinsById = localPins.associateBy { it.id }
    val tracksById = localTracks.associateBy { it.id }
    val journalById = localJournal.associateBy { it.id }
    val localPinCount = localPins.count { !it.deletedFlag }
    var pinSlots = (pinLimit - localPinCount).coerceAtLeast(0)
    // A well-formed export never repeats an id; a corrupt archive is compared
    // once per id (first occurrence wins) and the repeats are reported, never
    // imported twice.
    val archivePins = payload.pins.distinctBy { it.id }
    val archiveTracks = payload.tracks.distinctBy { it.id }
    val archiveJournal = payload.journal.distinctBy { it.id }

    val pinStatus = LinkedHashMap<String, VaultImportStatus>()
    archivePins.forEach { archive ->
        val local = pinsById[archive.id]
        val status = when {
            local == null ->
                if (pinSlots > 0) {
                    pinSlots--
                    VaultImportStatus.ADD
                } else VaultImportStatus.OVER_PIN_LIMIT
            local.deletedFlag -> VaultImportStatus.LOCAL_DELETED
            local.type == PinType.SECRET_FISHING_SPOT &&
                archive.type != PinType.SECRET_FISHING_SPOT.name -> VaultImportStatus.SECRET_RETYPE
            else -> compareTransferVersions(
                archive.updatedAtUtc, local.updatedAtUtc, archive == local.toTransferPin()
            )
        }
        pinStatus[archive.id] = status
    }

    val trackStatus = LinkedHashMap<String, VaultImportStatus>()
    archiveTracks.forEach { archive ->
        val local = tracksById[archive.id]
        trackStatus[archive.id] = when {
            local == null -> VaultImportStatus.ADD
            else -> compareTransferVersions(
                archive.startedAtUtc, local.startedAtUtc, archive == local.toTransferTrack()
            )
        }
    }

    val journalStatus = LinkedHashMap<String, VaultImportStatus>()
    archiveJournal.forEach { archive ->
        val local = journalById[archive.id]
        journalStatus[archive.id] = when {
            local == null -> VaultImportStatus.ADD
            else -> compareTransferVersions(
                archive.createdAtUtc, local.createdAtUtc, archive == local.toTransferJournal()
            )
        }
    }

    val archivePinIds = archivePins.mapTo(mutableSetOf()) { it.id }
    val archiveTrackIds = archiveTracks.mapTo(mutableSetOf()) { it.id }
    val archiveJournalIds = archiveJournal.mapTo(mutableSetOf()) { it.id }
    val conflicts = buildList {
        archivePins.filter { pinStatus[it.id] == VaultImportStatus.CONFLICT }.forEach {
            add(VaultImportConflict(VaultImportRecordKind.PIN, it.id, "Pin \"${it.title}\""))
        }
        archiveTracks.filter { trackStatus[it.id] == VaultImportStatus.CONFLICT }.forEach {
            add(VaultImportConflict(VaultImportRecordKind.TRACK, it.id, "Track \"${it.name}\""))
        }
        archiveJournal.filter { journalStatus[it.id] == VaultImportStatus.CONFLICT }.forEach {
            add(VaultImportConflict(VaultImportRecordKind.JOURNAL, it.id, "Journal \"${it.title}\""))
        }
    }
    val conflictSamples = buildList {
        conflicts.take(3).forEach { add("${it.label}: same timestamp, different contents") }
        if (conflicts.size > 3) add("+ ${conflicts.size - 3} more conflict(s)")
    }

    return VaultImportPlan(
        exportedAtUtc = payload.exportedAtUtc,
        sourceEdition = payload.sourceEdition,
        pinStatus = pinStatus,
        trackStatus = trackStatus,
        journalStatus = journalStatus,
        pinCounts = countsOf(pinStatus.values, payload.pins.size - archivePins.size),
        trackCounts = countsOf(trackStatus.values, payload.tracks.size - archiveTracks.size),
        journalCounts = countsOf(journalStatus.values, payload.journal.size - archiveJournal.size),
        localOnlyPins = localPins.count { !it.deletedFlag && it.id !in archivePinIds },
        localOnlyTracks = localTracks.count { it.id !in archiveTrackIds },
        localOnlyJournal = localJournal.count { it.id !in archiveJournalIds },
        pinLimit = pinLimit,
        localPinCount = localPinCount,
        archivePinCount = payload.pins.size,
        personaAvailable = payload.persona != null,
        conflictSamples = conflictSamples,
        conflicts = conflicts
    )
}

private fun compareTransferVersions(
    archiveTimestamp: Long,
    localTimestamp: Long,
    sameContents: Boolean
): VaultImportStatus = when {
    archiveTimestamp > localTimestamp -> VaultImportStatus.ARCHIVE_NEWER
    archiveTimestamp < localTimestamp -> VaultImportStatus.LOCAL_NEWER
    sameContents -> VaultImportStatus.IDENTICAL
    else -> VaultImportStatus.CONFLICT
}

private fun countsOf(
    statuses: Collection<VaultImportStatus>,
    duplicates: Int = 0
) = VaultImportKindCounts(
    added = statuses.count { it == VaultImportStatus.ADD },
    archiveNewer = statuses.count { it == VaultImportStatus.ARCHIVE_NEWER },
    localNewer = statuses.count { it == VaultImportStatus.LOCAL_NEWER },
    conflicts = statuses.count { it == VaultImportStatus.CONFLICT },
    identical = statuses.count { it == VaultImportStatus.IDENTICAL },
    localDeleted = statuses.count { it == VaultImportStatus.LOCAL_DELETED },
    overPinLimit = statuses.count { it == VaultImportStatus.OVER_PIN_LIMIT },
    secretRetypes = statuses.count { it == VaultImportStatus.SECRET_RETYPE },
    duplicates = duplicates
)

/** One-line per-kind summary for the preview dialog and its tests. */
internal fun VaultImportKindCounts.summaryLine(): String {
    val parts = mutableListOf("new $added", "archive newer $archiveNewer", "local kept ${localNewer + identical}")
    if (conflicts > 0) parts += "conflicts $conflicts"
    if (conflictsReplaced > 0) parts += "conflicts replaced by you $conflictsReplaced"
    if (localDeleted > 0) parts += "locally deleted $localDeleted"
    if (overPinLimit > 0) parts += "over pin limit $overPinLimit"
    if (secretRetypes > 0) parts += "secret retype blocked $secretRetypes"
    if (duplicates > 0) parts += "duplicate ids $duplicates"
    return parts.joinToString(" • ")
}

/** HD-28: the decrypted preview held in memory while the dialog is open. */
data class VaultImportPreviewState(
    val plan: VaultImportPlan,
    val personaAvailable: Boolean
)

// ---------------------------------------------------------------------------
// HD-28: durable undo journal
// ---------------------------------------------------------------------------

/**
 * Byte storage behind [VaultImportUndoJournal]. Production uses
 * [AtomicFileVaultImportUndoStorage] in noBackupFilesDir; the JVM tests use an
 * in-memory store with the same contract to simulate process death.
 */
internal interface VaultImportUndoStorage {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
    fun clear()
}

/** Crash-safe file storage: AtomicFile keeps the old copy until the new one is complete. */
internal class AtomicFileVaultImportUndoStorage(file: File) : VaultImportUndoStorage {
    private val base = file
    private val atomic = AtomicFile(file)

    override fun read(): ByteArray? {
        if (!base.exists() && !File(base.path + ".bak").exists()) return null
        return runCatching { atomic.openRead().use { it.readBytes() } }.getOrNull()
    }

    override fun write(bytes: ByteArray) {
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (failure: Exception) {
            atomic.failWrite(output)
            throw failure
        }
    }

    override fun clear() {
        atomic.delete()
    }
}

@Serializable
private data class VaultImportUndoRecord(
    val version: Int = VaultImportUndoJournal.RECORD_VERSION,
    val replacedLocal: VaultTransferPayload,
    val addedPinIds: List<String> = emptyList(),
    val addedTrackIds: List<String> = emptyList(),
    val addedJournalIds: List<String> = emptyList(),
    // HD-28 per-record undo: absent in records sealed before the imported
    // snapshot existed, which undo then treats as possibly-edited (kept).
    val imported: VaultTransferPayload? = null
)

/**
 * HD-28: the durable rollback payload. It survives process death, backgrounding
 * and lock/unlock (the file is sealed under the vault key and read again only
 * once the vault is unlocked); it is cleared when the undo is used or when a
 * later import supersedes it. What survives is exactly the pre-import copies of
 * the replaced pins/tracks/journal entries, the ids of the added records and
 * the records as the import wrote them - not the rest of the archive, the
 * preview or the passphrase. Undo is per record: it restores/removes only
 * records that still match what the import wrote, so edits made between the
 * import and the undo - to touched or untouched records alike - are kept and
 * counted in the result message instead of being overwritten.
 */
internal class VaultImportUndoJournal(
    private val storage: VaultImportUndoStorage,
    private val key: () -> ByteArray
) {
    fun save(rollback: VaultImportRollback) {
        val record = VaultImportUndoRecord(
            replacedLocal = rollback.replacedLocal,
            addedPinIds = rollback.addedPinIds,
            addedTrackIds = rollback.addedTrackIds,
            addedJournalIds = rollback.addedJournalIds,
            imported = rollback.imported
        )
        val plaintext = undoJson
            .encodeToString(VaultImportUndoRecord.serializer(), record)
            .toByteArray(Charsets.UTF_8)
        try {
            storage.write(seal(plaintext, key()))
        } finally {
            plaintext.fill(0)
        }
    }

    fun load(): VaultImportRollback? {
        val envelope = storage.read() ?: return null
        val plaintext = runCatching { open(envelope, key()) }.getOrNull() ?: return null
        try {
            val record = runCatching {
                undoJson.decodeFromString(
                    VaultImportUndoRecord.serializer(),
                    plaintext.toString(Charsets.UTF_8)
                )
            }.getOrNull() ?: return null
            if (record.version != RECORD_VERSION) return null
            return VaultImportRollback(
                replacedLocal = record.replacedLocal,
                addedPinIds = record.addedPinIds,
                addedTrackIds = record.addedTrackIds,
                addedJournalIds = record.addedJournalIds,
                imported = record.imported
            )
        } finally {
            plaintext.fill(0)
        }
    }

    fun clear() = storage.clear()

    companion object {
        const val RECORD_VERSION = 1
        private const val ENVELOPE_VERSION = 1
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private val AAD = "huntingdog.vault-import-undo.v1".toByteArray(Charsets.UTF_8)

        private val undoJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Domain-separated subkey: the vault key is never reused as an AES key directly. */
        fun deriveKey(vaultKey: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
            update(AAD)
            digest(vaultKey)
        }

        private fun seal(plaintext: ByteArray, keyBytes: ByteArray): ByteArray {
            val key = SecretKeySpec(keyBytes, "AES")
            keyBytes.fill(0)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key)
                updateAAD(AAD)
            }
            return byteArrayOf(ENVELOPE_VERSION.toByte()) + cipher.iv + cipher.doFinal(plaintext)
        }

        private fun open(envelope: ByteArray, keyBytes: ByteArray): ByteArray {
            require(
                envelope.size > 1 + IV_BYTES + TAG_BITS / 8 &&
                    envelope[0] == ENVELOPE_VERSION.toByte()
            ) { "Invalid import undo envelope" }
            val key = SecretKeySpec(keyBytes, "AES")
            keyBytes.fill(0)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(
                    Cipher.DECRYPT_MODE, key,
                    GCMParameterSpec(TAG_BITS, envelope.copyOfRange(1, 1 + IV_BYTES))
                )
                updateAAD(AAD)
            }
            return cipher.doFinal(envelope.copyOfRange(1 + IV_BYTES, envelope.size))
        }
    }
}

/**
 * HD-28: the durable half of the undo offer. An empty rollback clears the
 * previous import's record; otherwise the rollback is sealed to disk and a
 * failed save also clears the stale record (the import it described is
 * already superseded). Returns whether the undo survives a restart - the
 * in-memory rollback is offered by the caller either way.
 */
internal fun VaultImportUndoJournal.update(rollback: VaultImportRollback): Boolean =
    if (rollback.isEmpty) {
        runCatching { clear() }.isSuccess
    } else {
        val saved = runCatching { save(rollback) }.isSuccess
        if (!saved) runCatching { clear() }
        saved
    }

/**
 * HD-28: the in-memory undo offered while the app lives. Null when the import
 * replaced and added nothing, so there is nothing to undo.
 */
internal fun VaultImportRollback.inMemoryUndo(): VaultImportRollback? =
    takeUnless { it.isEmpty }

/** HD-28: the undo line in the import result; empty when no undo is offered. */
internal fun vaultImportUndoNote(undoOffered: Boolean, durable: Boolean): String = when {
    !undoOffered -> ""
    durable -> " Undo is available: it restores only what the import changed, keeps records " +
        "you edit since, and survives lock and restart until you use it or import again."
    else -> " Undo is available until this app closes: the durable undo record could not be saved."
}

class FieldViewModel(application: Application) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(FieldState())
    val state = mutable.asStateFlow()
    val sensors = FieldSensorRepository(application, viewModelScope)
    val telemetry = sensors.telemetry
    private var atlas: AtlasRepository? = null
    private var database: VaultDatabase? = null
    private var vault: VaultRepository? = null
    // REA auto-copy wave 2, item 09 — app lock (CoMapeo 4E, ideas-only).
    // The lock gates vault access: the vault database opens only after the
    // lock is satisfied (or when no lock is set). See AppLock.kt.
    private val appLock = AppLock(AppLockStore.load(application.noBackupFilesDir))
    private val appLockMutable = MutableStateFlow(
        AppLockUiState(if (appLock.isSet) AppLockMode.LOCKED else AppLockMode.DISABLED)
    )
    val appLockState = appLockMutable.asStateFlow()
    private var vaultJob: Job? = null
    private var searchJob: Job? = null
    // HD-25: the pending encrypted transfer lives in the ViewModel, not in
    // UI composition, so a system picker that backgrounds (and relocks) the
    // activity cannot lose it. The passphrase and the decrypted archive are
    // never part of this state.
    private val transferCoordinator = VaultTransferCoordinator()
    private val vaultTransferMutable = MutableStateFlow<PendingVaultTransfer?>(null)
    val vaultTransfer = vaultTransferMutable.asStateFlow()
    // HD-28: the decrypted archive and its comparison exist in memory only,
    // for the lifetime of the preview. A lock or backgrounding discards them
    // and the passphrase must be entered again.
    private val importPreviewMutable = MutableStateFlow<VaultImportPreviewState?>(null)
    val vaultImportPreview = importPreviewMutable.asStateFlow()
    private var pendingImportPayload: VaultTransferPayload? = null
    private var lastImportRollback: VaultImportRollback? = null
    // HD-28: the rollback payload is also sealed to disk under the vault key, so
    // it survives process death and is offered again after the vault reopens.
    private var importUndoJournal: VaultImportUndoJournal? = null
    private val undoImportMutable = MutableStateFlow(false)
    val canUndoVaultImport = undoImportMutable.asStateFlow()
    private val entitlement = createEntitlementRepository(application)
    val mapPacks = OfflineMapPackManager(File(application.noBackupFilesDir, "map_packs"),
        { entitlement.snapshot.value }, AndroidMapPackInspector::inspect)
    private val mindMutable = MutableStateFlow(HoundMindState())
    val mind = mindMutable.asStateFlow()
    private val personas = PersonaStore(File(application.noBackupFilesDir, "persona"))
    // Plan E (A-P2-18): the model store knows the edition so the Pro flavour
    // can refuse non-commercial weight licences at download time.
    private val modelStore = GgufModelStore(File(application.noBackupFilesDir, "models"), ::houndHardware, ::requireHoundAccess,
        isProEdition = { BuildConfig.IS_PRO_EDITION })
    // Shared GGUF store (spec §2 D1–D3, §10): one SAF folder `.Sovereign_GGUFs`
    // inside a user-picked parent, shared with the other Sovereign apps. The
    // loader is wired into the engine with the SAME runtime instance the
    // legacy path uses, so switching between a private-dir model and a shared
    // model never loads two runtimes and never leaks an fd. No app-private
    // download path exists anywhere in this module (spec §10).
    private val llamaRuntime = NativeLlamaRuntime()
    private val sharedStore = SharedGgufStore(application)
    private val sharedLoader = SharedGgufLoader.create(application, sharedStore, llamaRuntime)
    private val sharedMigration = SharedGgufMigration.create(application, sharedStore)
    /** Running "Verify installed models" job (Part C): cancellable; a
     * cancelled run leaves prior per-file results untouched. */
    private var verifyJob: Job? = null
    /** Running shared-folder download job (Part D): cancellable; a
     * cancelled download leaves no partial file in the shared folder. */
    private var sharedDownloadJob: Job? = null
    private val sharedDownloader = SharedGgufDownloader.create(application, sharedStore)
    private var manualWind: Double? = null
    private val tools = HoundToolRouter(
        { checkNotNull(atlas) { "Reference pack unavailable. Verify with MN DNR." } },
        { checkNotNull(vault) { "Encrypted vault unavailable" } },
        { entitlement.snapshot.value }, ::houndToolContext, ::rememberHoundPreference
    )
    private val hound = LocalHoundAiEngine(llamaRuntime, tools, personas, { path ->
        val spec = modelStore.installed().single { File(path).name == it.filename }
        require(modelStore.verifiedFile(spec).canonicalPath == File(path).canonicalPath)
        require(HardwareTierAdvisor.advise(houndHardware(), spec.sizeBytes).tier == spec.tier)
        spec
    }, sharedLoader = sharedLoader)
    // 8J voice navigation shares the offline TTS backend with the Hound voice
    // bridge: navigation prompts are a map feature, not an AI feature, so they
    // must not go through the Hound entitlement gate (HoundVoiceBridge.speak
    // requires Hound access). The backend creates a fresh TextToSpeech engine
    // per speak() call, so sharing it is safe; HoundVoiceBridge.stop() closing
    // it only drops the current engine handle.
    private val offlineVoiceBackend = AndroidOfflineVoiceBackend(application)
    val voice = HoundVoiceBridge(offlineVoiceBackend, ::requireHoundAccess)
    /** 8J: voice navigation — a maneuver-observation service that speaks
     * bearing-guidance turns (start / turn-hint change / arrival) through the
     * shared offline TTS backend. Fed guidance snapshots by MapScreen; the
     * service dedupes and cooldown-gates every prompt itself. */
    val voiceNavigation = VoiceNavigationService(
        speaker = { text -> offlineVoiceBackend.speak(text) {} },
        // HD-23: mute / dismiss / target exit must release playback this
        // service started, or speech keeps running after the card is gone.
        stopSpeaker = { offlineVoiceBackend.stopSpeaking() }
    )
    private val meshMutable = MutableStateFlow(MeshUiState())
    val mesh = meshMutable.asStateFlow()
    private var meshIdentity: MeshIdentity? = null
    val meshTransport = AndroidMeshTransport(application) { meshIdentity?.peerId.orEmpty() }
    private val reconBridge: ReconAircraftBridge = DjiMobileSdkBridge()
    // Plan D, A-P2-4: the single pack awaiting radio send. Cleared after a
    // successful send so the same signed bytes can never be re-sent (the
    // peer would reject the replayed packetId while the UI reported success).
    private val pendingPack = PendingMeshPack()
    // REA 8I: one generated SOS pack per paired peer, keyed by recipient peer
    // id. Created by activateMeshSos(), sent by sendSosPackViaRadio().
    private var pendingSosPacks: Map<String, ByteArray> = emptyMap()
    private val nativeUnloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val incomingQueue = SerialPacketProcessor { text ->
        try {
            withContext(Dispatchers.IO) { processIncomingPacket(text) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            meshMutable.update {
                it.copy(message = "Incoming mesh packet rejected: ${failure.message?.take(300) ?: "unavailable"}. Vault data was not reset.")
            }
        }
    }
    private val meshService = MantleMeshService(
        { checkNotNull(meshIdentity) { "Mesh identity unavailable" } },
        { entitlement.snapshot.value },
        { checkNotNull(vault) { "Encrypted vault unavailable" }.meshPeers.first().map { it.toTrust() } },
        { packetId -> checkNotNull(vault) { "Encrypted vault unavailable" }.meshLedgerContains(packetId) },
        { decoded, bytes, signatureHex ->
            val repository = checkNotNull(vault) { "Encrypted vault unavailable" }
            val pins = (decoded.payload as? PinSharePayload)?.pins.orEmpty()
            repository.recordReceivedMeshPacket(
                MeshLedgerEntity(
                    packetId = decoded.header.packetId,
                    senderPeerId = decoded.header.senderPeerId,
                    packetType = decoded.header.packetType.name,
                    cborPayload = bytes.copyOf(),
                    signatureHex = signatureHex,
                    receivedAtUtc = System.currentTimeMillis()
                ),
                pins
            )
        }
    )

    init {
        viewModelScope.launch {
            entitlement.billingUi.collect { billing ->
                mindMutable.update { it.copy(billingUi = billing) }
            }
        }
        viewModelScope.launch {
            entitlement.snapshot.collect { snapshot ->
                val access = snapshot.hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB)
                if (!access) voice.stop()
                mindMutable.update { it.copy(access = access) }
                meshMutable.update {
                    it.copy(canSend = snapshot.hasAccess(ProFeature.SOVEREIGN_MANTLE_MESH_SYNC))
                }
                mutable.update {
                    it.copy(reconAccess = snapshot.hasAccess(ProFeature.AIRCRAFT_RECON))
                }
            }
        }
        viewModelScope.launch {
            try {
                meshIdentity = withContext(Dispatchers.IO) {
                    // G4: the mesh display name was hardcoded. It now comes
                    // from UiPreferences (settings UI); it applies at identity
                    // creation — an existing identity keeps its stored name
                    // (loadOrCreate returns the stored identity as-is).
                    val displayName = UiPreferences.load(application.noBackupFilesDir).meshDisplayName
                    AndroidMeshIdentityStore(application).loadOrCreate(displayName)
                }
                refreshMeshIdentityState()
                meshMutable.update {
                    it.copy(message = if (vault == null) "Mesh identity ready. Encrypted vault is still opening." else it.message)
                }
            } catch (_: Exception) {
                meshMutable.update {
                    it.copy(message = "Mesh identity unavailable. QR receive and vault data were not reset; check Keystore/no-backup storage.")
                }
            }
        }
        viewModelScope.launch {
            meshTransport.discoveredPeers.collect { peers ->
                meshMutable.update { it.copy(discoveredPeers = peers) }
            }
        }
        viewModelScope.launch {
            meshTransport.activeBearers.collect { bearers ->
                meshMutable.update { it.copy(activeBearers = bearers) }
            }
        }
        viewModelScope.launch {
            meshTransport.capabilityMessage.collect { message ->
                meshMutable.update { it.copy(transportMessage = message) }
            }
        }
        // A-P3-10: collect the receive-queue drop count alongside the message.
        viewModelScope.launch {
            meshTransport.droppedPackets.collect { count ->
                meshMutable.update { it.copy(droppedPackets = count) }
            }
        }
        viewModelScope.launch {
            reconBridge.telemetry.collect { telemetry -> mutable.update { it.copy(reconTelemetry = telemetry) } }
        }
        incomingQueue.start(viewModelScope)
        viewModelScope.launch {
            meshTransport.incomingPackets.collect { packet ->
                val encoded = runCatching { QrPinPackCodec.encodeText(packet.cborPayload) }
                if (encoded.isFailure) {
                    meshMutable.update {
                        it.copy(message = "Incoming mesh packet could not be decoded for processing and was dropped.")
                    }
                } else {
                    incomingQueue.offer(encoded.getOrThrow())
                }
            }
        }
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { personas.read() }
                val models = withContext(Dispatchers.IO) { modelStore.installed() }
                val sharedStatus = withContext(Dispatchers.IO) { sharedGgufStatus() }
                mindMutable.update { it.copy(ready = true, persona = saved, models = models,
                    sharedGgufDir = sharedStatus.first, sharedGgufFiles = sharedStatus.second,
                    advice = HardwareTierAdvisor.advise(houndHardware()).reason) }
            } catch (_: Exception) {
                mindMutable.update { it.copy(message = "Persona storage unavailable; no files were reset.") }
            }
        }
        viewModelScope.launch {
            try {
                val packState = withContext(Dispatchers.IO) {
                    Triple(
                        mapPacks.availablePacks(),
                        mapPacks.orphanedPackFiles().map { it.name },
                        mapPacks.corruptPackRegistrations().map { it.name }
                    )
                }
                mutable.update { it.copy(mapPacks = packState.first, orphanedMapFiles = packState.second, corruptPackFiles = packState.third, mapPacksError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                mutable.update {
                    it.copy(mapPacksError = "Offline pack list unavailable: ${failure.message?.take(160) ?: "unknown error"}. Vault pins were not changed.")
                }
            }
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
        if (appLock.isSet) {
            // Locked: the vault stays closed until submitAppLockCode or
            // unlockAppLockWithBiometric succeeds. vaultLoading stays true so
            // any surface rendering before the lock screen knows the vault is
            // not ready; the lock screen itself replaces the UI.
            appLockMutable.update {
                it.copy(mode = AppLockMode.LOCKED, lockedUntilUtcMs = appLock.lockedUntil())
            }
        } else {
            openVault()
        }
    }

    /**
     * Opens the vault and starts the vault-derived collectors. Called only
     * from init (no lock set) and from a successful unlock — never from the
     * decoy path. The job is tracked in [vaultJob] so [lockApp] can cancel
     * the collectors before closing the database.
     */
    private fun openVault() {
        if (vaultJob?.isActive == true) return
        vaultJob = viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    VaultDatabase.open(getApplication<Application>()).also {
                        try {
                            it.openHelper.writableDatabase
                        } catch (failure: Exception) {
                            it.close()
                            throw failure
                        }
                    }
                }
                database = opened
                // Field audit HD-04: the recorder service persists through this
                // store only while the vault is open; it never opens the vault
                // itself, so the app-lock invariant holds.
                RecordingStoreProvider.install(
                    RoomRecordingSessionStore(opened.recordingSessionDao())
                ) { track -> opened.dao().upsertTrack(track) }
                val repository = VaultRepository(opened.dao()) { entitlement.snapshot.value }
                vault = repository
                mutable.update { it.copy(vaultLoading = false) }
                // HD-28: a rollback payload saved by an earlier process is
                // offered again now that the vault key is available. A failed
                // read never blocks the vault: the undo is just not offered.
                val undoJournal = VaultImportUndoJournal(
                    AtomicFileVaultImportUndoStorage(
                        File(getApplication<Application>().noBackupFilesDir, IMPORT_UNDO_FILE_NAME)
                    )
                ) { vaultImportUndoKey() }
                importUndoJournal = undoJournal
                val restoredUndo = withContext(Dispatchers.IO) {
                    runCatching { undoJournal.load() }.getOrNull()
                }
                lastImportRollback = restoredUndo
                undoImportMutable.value = restoredUndo != null
                refreshMeshIdentityState()
                launch { repository.pins.collect { pins -> mutable.update { it.copy(pins = pins) } } }
                launch { repository.journal.collect { journal -> mutable.update { it.copy(journal = journal) } } }
                launch { repository.tracks.collect { tracks -> mutable.update { it.copy(tracks = tracks) } } }
                launch {
                    repository.meshPeers.collect { peers ->
                        meshMutable.update { state ->
                            // Plan A (A-P2-13): peer selection lives here, not in a
                            // remember(state.peers) in the sheet. Initialise once to
                            // the first peer; fall back to the first peer only when
                            // the selected id disappears from the list.
                            val selected = when {
                                peers.isEmpty() -> ""
                                state.selectedPeerId.isBlank() -> peers.first().peerId
                                peers.none { it.peerId == state.selectedPeerId } -> peers.first().peerId
                                else -> state.selectedPeerId
                            }
                            state.copy(peers = peers, selectedPeerId = selected)
                        }
                    }
                }
                launch {
                    repository.droneMissions.collect { missions ->
                        mutable.update { current ->
                            val active = current.activeReconMissionId
                                ?.takeIf { id -> missions.any { it.id == id } }
                                ?: missions.firstOrNull()?.id
                            current.copy(droneMissions = missions, activeReconMissionId = active)
                        }
                    }
                }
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

    fun setHoundWind(value: String) {
        manualWind = value.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..<360.0 }
        mutable.update { it.copy(windText = value) }
    }

    fun selectMapPack(id: String?) {
        mutable.update { it.copy(selectedMapPackId = id) }
    }

    fun reportVaultNotReady() {
        mutable.update { it.copy(actionError = VAULT_OPENING_MESSAGE) }
    }

    fun reportUiPreferencesSaveFailure(message: String) {
        mutable.update { it.copy(uiPreferencesError = "Interface preferences could not be saved: $message. Theme choices apply until the app restarts.") }
    }

    // --- App lock (REA wave 2, item 09; CoMapeo 4E, ideas-only) ---

    private fun persistAppLock() {
        runCatching {
            AppLockStore.save(getApplication<Application>().noBackupFilesDir, appLock.record)
        }.onFailure { failure ->
            appLockMutable.update {
                it.copy(message = "App lock could not be saved: ${failure.message?.take(160) ?: "unknown error"}")
            }
        }
    }

    private fun syncAppLockState(message: String? = null) {
        appLockMutable.update {
            it.copy(
                failedAttempts = appLock.record.failedAttempts,
                lockedUntilUtcMs = appLock.lockedUntil(),
                biometricEnabled = appLock.biometricEnabled,
                lockOnBackground = appLock.lockOnBackground,
                message = message
            )
        }
    }

    fun submitAppLockCode(code: String) {
        when (val outcome = appLock.verify(code)) {
            AppLockOutcome.Unlocked -> {
                persistAppLock()
                appLockMutable.update {
                    it.copy(mode = AppLockMode.UNLOCKED, failedAttempts = 0, lockedUntilUtcMs = 0L, message = null)
                }
                openVault()
            }
            AppLockOutcome.Obscured -> {
                // Decoy code: the benign view. The vault stays closed —
                // openVault() is deliberately NOT called here.
                appLockMutable.update { it.copy(mode = AppLockMode.OBSCURED, message = null) }
            }
            is AppLockOutcome.Wrong -> {
                persistAppLock()
                syncAppLockState("Incorrect code. ${outcome.attemptsBeforeLockout} attempt(s) left before lockout.")
            }
            is AppLockOutcome.LockedOut -> {
                persistAppLock()
                syncAppLockState("Too many incorrect attempts. Locked out.")
            }
            AppLockOutcome.InvalidCode -> {
                syncAppLockState("Enter a 5-digit code.")
            }
        }
    }

    fun unlockAppLockWithBiometric() {
        if (!appLock.unlockWithBiometric()) {
            syncAppLockState("Biometric unlock is not available.")
            return
        }
        persistAppLock()
        appLockMutable.update {
            it.copy(mode = AppLockMode.UNLOCKED, failedAttempts = 0, lockedUntilUtcMs = 0L, message = null)
        }
        openVault()
    }

    /**
     * Re-locks: cancels the vault collectors, closes the database, and drops
     * every vault-derived list from state so nothing vault-shaped survives
     * in memory for the lock/decoy screens to render. No data is reset —
     * the SQLCipher key stays wrapped in the Keystore. The close runs after
     * the collectors have finished cancelling (join), so an in-flight Room
     * flow cannot throw out of a cancelled job; the state lists are cleared
     * immediately, before the close completes. Race note: an unlock in the
     * milliseconds before that close lands opens a second database instance
     * while the first is closing; the worst case is a transient open failure
     * on the existing safe vaultError path, never a data reset.
     */
    fun lockApp() {
        if (!appLock.isSet) return
        // HD-25: a relock interrupts a pending encrypted transfer. The picked
        // document URI survives (ephemeral, in the ViewModel), but the
        // passphrase and the decrypted archive do not: the user unlocks, then
        // re-enters the passphrase. Locking is never disabled for a transfer.
        transferCoordinator.onLocked()
        clearImportPreview()
        // The in-memory rollback snapshot is vault content too: a lock drops
        // it. Its durable sealed copy stays on disk and is offered again after
        // the next successful unlock (see VaultImportUndoJournal).
        lastImportRollback = null
        undoImportMutable.value = false
        publishVaultTransfer()
        RecordingStoreProvider.clear()
        val jobToCancel = vaultJob
        vaultJob = null
        vault = null
        val dbToClose = database
        database = null
        viewModelScope.launch {
            jobToCancel?.cancel()
            jobToCancel?.join()
            dbToClose?.close()
        }
        mutable.update {
            it.copy(
                vaultLoading = true, vaultError = null,
                pins = emptyList(), journal = emptyList(), tracks = emptyList(),
                droneMissions = emptyList(), activeReconMissionId = null
            )
        }
        meshMutable.update { it.copy(peers = emptyList(), ledger = emptyList(), selectedPeerId = "") }
        appLockMutable.update {
            it.copy(
                mode = AppLockMode.LOCKED,
                failedAttempts = appLock.record.failedAttempts,
                lockedUntilUtcMs = appLock.lockedUntil(),
                message = null
            )
        }
    }

    /**
     * Background re-lock (CoMapeo re-locks on background/inactive). Called
     * from the app lifecycle observer on ON_STOP.
     *
     * HD-25: a pending encrypted transfer is interrupted even when no app
     * lock is configured. The document URI is kept so the operation can be
     * resumed, but the passphrase/preview are dropped and must be re-entered:
     * a system picker or a home press never resumes a half-typed passphrase.
     * When a lock is set and the transfer was interrupted, the app re-locks
     * even if background re-lock was turned off - locking is never disabled
     * for a transfer.
     */
    fun onAppBackgrounded() {
        transferCoordinator.onBackgrounded()
        val interrupted = transferCoordinator.state()?.interrupted == true
        if (interrupted) clearImportPreview()
        publishVaultTransfer()
        // A configured lock normally re-locks here. An interrupted encrypted
        // transfer re-locks even when the user disabled background re-lock:
        // the passphrase/preview window is exactly what must not resume
        // without authentication. Locking is never disabled for a transfer.
        val shouldLock = appLock.isSet && appLockMutable.value.mode == AppLockMode.UNLOCKED &&
            (appLock.lockOnBackground || interrupted)
        if (shouldLock) lockApp()
    }

    /** Decoy screen's Lock button: obscured -> locked. */
    fun relockFromDecoy() {
        if (appLockMutable.value.mode == AppLockMode.OBSCURED) lockApp()
    }

    fun setAppLockPasscode(newCode: String, confirmCode: String): Result<Unit> {
        if (newCode != confirmCode) return Result.failure(IllegalArgumentException("Codes do not match."))
        val result = appLock.setPasscode(newCode)
        if (result.isSuccess) {
            persistAppLock()
            // A fresh lock locks immediately: the open vault closes now.
            lockApp()
        }
        return result
    }

    fun changeAppLockPasscode(current: String, newCode: String, confirmCode: String): Result<Unit> {
        if (newCode != confirmCode) return Result.failure(IllegalArgumentException("Codes do not match."))
        val result = appLock.changePasscode(current, newCode)
        if (result.isSuccess) persistAppLock()
        return result
    }

    fun disableAppLock(current: String): Result<Unit> {
        val result = appLock.disable(current)
        if (result.isSuccess) {
            persistAppLock()
            appLockMutable.update {
                it.copy(mode = AppLockMode.DISABLED, failedAttempts = 0, lockedUntilUtcMs = 0L, message = null)
            }
        }
        return result
    }

    fun setAppLockDecoyCode(current: String, decoy: String): Result<Unit> {
        val result = appLock.setDecoyCode(current, decoy)
        if (result.isSuccess) persistAppLock()
        return result
    }

    fun setAppLockBiometricEnabled(enabled: Boolean) {
        appLock.setBiometricEnabled(enabled)
        persistAppLock()
        syncAppLockState()
    }

    fun setAppLockLockOnBackground(enabled: Boolean) {
        appLock.setLockOnBackground(enabled)
        persistAppLock()
        syncAppLockState()
    }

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

    // Plan E (A-P2-18): downloads carry the publisher's weight licence. The
    // UI requires a named licence; the store refuses a non-commercial licence
    // in the Pro flavour before any connection is opened. Local import keeps
    // the UNKNOWN default: it is a user-supplied file, not a download, and
    // carries no licence claim.
    fun downloadHoundModel(address: String, sha256: String, expectedSize: String, weightLicense: String, commercialOk: Boolean) = houndAction {
        val spec = houndModelSpec(sha256, expectedSize, weightLicense, commercialOk)
        runInterruptible {
            modelStore.download(spec, address) { progress -> mindMutable.update { it.copy(transfer = progress) } }
        }
        refreshHoundModels()
    }

    private fun houndModelSpec(sha256: String, size: String, weightLicense: String = "UNKNOWN", commercialOk: Boolean = false): GgufModelSpec {
        val bytes = size.toLong()
        val advice = HardwareTierAdvisor.advise(houndHardware(), bytes)
        return GgufModelSpec(requireNotNull(advice.tier) { advice.reason }, bytes, sha256.trim(), weightLicense.trim(), commercialOk)
    }

    // DRIFT-1 fix: the shared-folder display comes from the shared store's
    // SAF scan, never from a java.io.File path. The old root-path folder
    // reference is gone: the folder is resolved by document ID (spec D10) and the file list is the SAF enumeration
    // (names + sizes, no hashing at launch — the hashing scan stays behind
    // refreshSharedStore on the Model screen). The display name is
    // "<parent>/.Sovereign_GGUFs" (e.g. "Documents/.Sovereign_GGUFs").
    private fun sharedGgufStatus(): Pair<String, List<String>> {
        val folder = runCatching { sharedStore.storeFolder() }.getOrNull()
        val parentName = runCatching { sharedStore.parentFolder()?.name }.getOrNull()
        val dir = when {
            folder == null -> ""
            parentName.isNullOrBlank() -> folder.name ?: ""
            else -> "$parentName/${folder.name ?: SHARED_GGUF_FOLDER_NAME}"
        }
        val files = runCatching { sharedStore.enumerate() }.getOrDefault(emptyList())
            .sortedBy { it.name.lowercase() }
            .map { "${it.name} (${it.sizeBytes} bytes)" }
        return dir to files
    }

    fun startFreeTrial() {
        entitlement.startTrial()
    }

    fun purchasePro(host: Any) {
        entitlement.purchase(host)
    }

    fun restorePurchases() {
        entitlement.restorePurchases()
    }

    private fun refreshHoundModels() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { sharedGgufStatus() }
            val models = withContext(Dispatchers.IO) { modelStore.installed() }
            mindMutable.update { it.copy(models = models, transfer = null,
                sharedGgufDir = status.first, sharedGgufFiles = status.second,
                message = "GGUF magic and supplied SHA-256 verified; atomically installed in noBackupFilesDir/models. Load it explicitly to start native inference.") }
        }
    }

    // ------------------------------------------------------------------
    // HD-25 / HD-28: encrypted transfer
    // ------------------------------------------------------------------

    private fun publishVaultTransfer() {
        vaultTransferMutable.value = transferCoordinator.state()
    }

    /**
     * Drops the decrypted archive and its preview. Called on lock,
     * backgrounding, cancellation and after an import: the plaintext archive
     * exists only while the preview dialog is actually in use.
     */
    private fun clearImportPreview() {
        pendingImportPayload = null
        importPreviewMutable.value = null
    }

    fun beginVaultTransferPicker(kind: VaultTransferKind) {
        transferCoordinator.pickerOpened(kind)
        publishVaultTransfer()
    }

    fun onVaultTransferPickerCancelled() {
        transferCoordinator.pickerCancelled()
        publishVaultTransfer()
    }

    fun onVaultTransferPicked(kind: VaultTransferKind, uri: Uri) {
        transferCoordinator.pickerReturned(kind, uri.toString())
        publishVaultTransfer()
    }

    /** Explicit cancel: forget the pending operation and any decrypted preview. */
    fun discardVaultTransfer() {
        transferCoordinator.clear()
        clearImportPreview()
        publishVaultTransfer()
    }

    fun exportVaultTransfer(passphrase: CharArray, uri: Uri) {
        if (mindMutable.value.busy) {
            passphrase.fill('\u0000')
            return
        }
        // Never open the destination with an unusable passphrase: a failed
        // export must not leave an empty document behind as a false success.
        if (!VaultTransferCodec.validatePassphrase(passphrase)) {
            passphrase.fill('\u0000')
            transferCoordinator.awaitingPassphrase("Passphrase must be at least 12 characters and not blank.")
            publishVaultTransfer()
            return
        }
        viewModelScope.launch {
            mindMutable.update { it.copy(busy = true) }
            transferCoordinator.started()
            publishVaultTransfer()
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val dao = checkNotNull(database) { "Encrypted vault is still opening." }.dao()
                    // Live pins only: tombstones are merge history, not user
                    // data, and must never leave the device in a transfer
                    // (field audit HD-03).
                    val pins = dao.visiblePins()
                    val tracks = dao.observeTracks().first()
                    val journal = dao.journal()
                    val persona = personas.read()
                    val payload = VaultTransferPayload(
                        formatVersion = VaultTransferCodec.FORMAT_VERSION,
                        exportedAtUtc = System.currentTimeMillis(),
                        sourceEdition = if (BuildConfig.IS_PRO_EDITION) "pro" else "free",
                        itemCounts = mapOf(
                            "pins" to pins.size,
                            "tracks" to tracks.size,
                            "journal" to journal.size
                        ),
                        pins = pins.map { it.toTransferPin() },
                        tracks = tracks.map { it.toTransferTrack() },
                        journal = journal.map { it.toTransferJournal() },
                        persona = TransferPersona(persona.soul, persona.intent, persona.memory)
                    )
                    VaultTransferCodec.encrypt(passphrase, VaultTransferCodec.encodePayload(payload))
                }
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(bytes)
                    } ?: throw IllegalStateException("Could not open the export destination.")
                }
                transferCoordinator.clear()
                publishVaultTransfer()
                mindMutable.update {
                    it.copy(
                        transferMessage = "Encrypted vault exported (${bytes.size} bytes). Keep the passphrase safe — it cannot be recovered."
                    )
                }
            } catch (failure: VaultTransferException) {
                transferCoordinator.awaitingPassphrase(failure.message ?: "Vault export failed.")
                publishVaultTransfer()
                mindMutable.update {
                    it.copy(transferMessage = failure.message ?: "Vault export failed.")
                }
            } catch (_: Exception) {
                transferCoordinator.awaitingPassphrase("Vault export failed. The destination may hold a partial file; delete it and retry.")
                publishVaultTransfer()
                mindMutable.update {
                    it.copy(transferMessage = "Vault export failed. The destination may hold a partial file; delete it and retry.")
                }
            } finally {
                passphrase.fill('\u0000')
                mindMutable.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * HD-28: decrypt the picked archive into an in-memory PREVIEW. Nothing is
     * written here; the user sees added/conflicting/kept/skipped counts and
     * must choose before [applyVaultImport] runs.
     */
    fun prepareVaultImport(passphrase: CharArray) {
        val pending = transferCoordinator.state()
        if (pending == null || pending.kind != VaultTransferKind.IMPORT) {
            passphrase.fill('\u0000')
            return
        }
        val uriString = pending.uri
        if (uriString == null) {
            passphrase.fill('\u0000')
            return
        }
        if (mindMutable.value.busy) {
            passphrase.fill('\u0000')
            return
        }
        val uri = Uri.parse(uriString)
        viewModelScope.launch {
            mindMutable.update { it.copy(busy = true) }
            transferCoordinator.started()
            publishVaultTransfer()
            try {
                val payload = withContext(Dispatchers.IO) {
                    VaultTransferCodec.decrypt(passphrase, readTransferBytesCapped(uri)).getOrThrow()
                }
                val plan = withContext(Dispatchers.IO) { planCurrentImport(payload) }
                pendingImportPayload = payload
                importPreviewMutable.value = VaultImportPreviewState(plan, personaAvailable = payload.persona != null)
                transferCoordinator.previewReady()
                publishVaultTransfer()
            } catch (failure: VaultTransferException) {
                transferCoordinator.awaitingPassphrase(failure.message)
                publishVaultTransfer()
                mindMutable.update {
                    it.copy(transferMessage = "Import preview failed: ${failure.message} Nothing was changed.")
                }
            } catch (_: Exception) {
                transferCoordinator.awaitingPassphrase("The archive could not be read.")
                publishVaultTransfer()
                mindMutable.update {
                    it.copy(transferMessage = "Import preview failed: the file could not be read. Nothing was changed.")
                }
            } finally {
                passphrase.fill('\u0000')
                mindMutable.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun planCurrentImport(payload: VaultTransferPayload): VaultImportPlan {
        val dao = checkNotNull(database) { "Encrypted vault is still opening." }.dao()
        return planVaultImport(
            payload = payload,
            localPins = dao.pins(),
            localTracks = dao.observeTracks().first(),
            localJournal = dao.journal(),
            pinLimit = OfflineMapPackManager.pinLimit(entitlement.snapshot.value)
        )
    }

    /**
     * HD-28: the subkey that seals the durable undo file. It is derived from the
     * Keystore-wrapped vault key (the same secret SQLCipher uses), and the vault
     * key itself is zeroed immediately - it is never reused as an AES key.
     */
    private fun vaultImportUndoKey(): ByteArray {
        val vaultKey = VaultKeyStore(getApplication<Application>(), VaultDatabase.NAME).loadOrCreate()
        return try {
            VaultImportUndoJournal.deriveKey(vaultKey)
        } finally {
            vaultKey.fill(0)
        }
    }

    /**
     * HD-28: write only the archive records the user approved, one conflict at
     * a time if [replace] names them. The plan is re-derived from the live
     * vault first, so the pin limit and newer local records are honoured even
     * if the preview is stale.
     */
    fun applyVaultImport(
        resolution: VaultImportResolution,
        restorePersona: Boolean,
        replace: VaultImportReplaceChoices = VaultImportReplaceChoices()
    ) {
        val payload = pendingImportPayload ?: return
        if (mindMutable.value.busy) return
        viewModelScope.launch {
            mindMutable.update { it.copy(busy = true) }
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val dao = checkNotNull(database) { "Encrypted vault is still opening." }.dao()
                    val localPins = dao.pins()
                    val localTracks = dao.observeTracks().first()
                    val localJournal = dao.journal()
                    val plan = planVaultImport(
                        payload, localPins, localTracks, localJournal,
                        OfflineMapPackManager.pinLimit(entitlement.snapshot.value)
                    )
                    val selected = plan.importPayload(payload, resolution, restorePersona, replace)
                    val rollback = plan.rollbackFor(
                        payload, localPins, localTracks, localJournal, resolution, replace
                    )
                    // HD-28: this import supersedes any earlier undo, so the
                    // new rollback is sealed to disk BEFORE the vault changes.
                    // A crash can therefore never leave the previous import's
                    // undo behind to clobber this one; an empty rollback
                    // clears the old record.
                    val durableUndo = importUndoJournal?.update(rollback) ?: false
                    val counts = checkNotNull(vault) { "Encrypted vault is still opening." }
                        .importVaultTransfer(selected)
                    Triple(plan, counts, rollback to durableUndo)
                }
                val (plan, counts, undo) = outcome
                val (rollback, durableUndo) = undo
                lastImportRollback = rollback.inMemoryUndo()
                undoImportMutable.value = lastImportRollback != null
                var personaNote = "Persona unchanged."
                val transferPersona = payload.persona
                if (restorePersona && transferPersona != null) {
                    try {
                        val applied = withContext(Dispatchers.IO) {
                            hound.applyPersona(
                                PersonaStack(
                                    transferPersona.soul,
                                    transferPersona.intent,
                                    transferPersona.memory
                                )
                            )
                        }
                        mindMutable.update {
                            it.copy(persona = applied.stack, shortened = applied.shortened)
                        }
                        personaNote = "Persona applied."
                    } catch (_: Exception) {
                        personaNote = "Persona not applied (Hound access required)."
                    }
                }
                clearImportPreview()
                transferCoordinator.clear()
                publishVaultTransfer()
                val overLimitNote = if (plan.overPinLimitTotal > 0) {
                    " ${plan.overPinLimitTotal} new pin(s) stayed in the archive: the ${if (plan.pinLimit == Int.MAX_VALUE) "pin" else "Free ($plan.pinLimit-pin)"} limit is full. Upgrade, or delete pins, then import again."
                } else ""
                val replacedConflicts = if (resolution == VaultImportResolution.PREFER_ARCHIVE) {
                    plan.conflictTotal
                } else {
                    plan.countsWith(replace).conflictsReplaced
                }
                val undoNote = vaultImportUndoNote(lastImportRollback != null, durableUndo)
                mindMutable.update {
                    it.copy(
                        transferMessage = "Imported ${counts.pins} pins, ${counts.tracks} tracks, " +
                            "${counts.journal} journal entries. Kept local: ${plan.keptLocalTotal} " +
                            "(conflicts kept local: ${plan.conflictTotal - replacedConflicts} of ${plan.conflictTotal}, " +
                            "$replacedConflicts replaced by you). " +
                            "Skipped ${counts.skippedRetypes} secret-pin reclassification(s), " +
                            "${counts.skippedTombstones} locally deleted pin(s).$overLimitNote $personaNote$undoNote"
                    )
                }
            } catch (failure: VaultTransferException) {
                mindMutable.update {
                    it.copy(transferMessage = "Import failed: ${failure.message} No vault data was changed.")
                }
            } catch (_: Exception) {
                mindMutable.update {
                    it.copy(transferMessage = "Import failed. No vault data was changed.")
                }
            } finally {
                mindMutable.update { it.copy(busy = false) }
            }
        }
    }

    fun discardVaultImportPreview() {
        clearImportPreview()
        transferCoordinator.clear()
        publishVaultTransfer()
    }

    /**
     * HD-28 rollback, per record: restores the local copies the last import
     * overwrote and removes the records it added (added pins are hard-deleted
     * so the same archive can be imported again) - but only while each record
     * still matches what the import wrote. A record edited or deleted since
     * the import is kept as-is and counted in the result; records the import
     * never touched are not part of the undo. The durable undo record is
     * cleared only after the vault writes succeed; a failed undo keeps it so
     * it can be retried, even after a restart.
     */
    fun rollbackLastVaultImport() {
        val rollback = lastImportRollback ?: return
        if (mindMutable.value.busy) return
        viewModelScope.launch {
            mindMutable.update { it.copy(busy = true) }
            try {
                val plan = withContext(Dispatchers.IO) {
                    val dao = checkNotNull(database) { "Encrypted vault is still opening." }.dao()
                    val repository = checkNotNull(vault) { "Encrypted vault is still opening." }
                    val undoPlan = rollback.undoPlan(
                        currentPins = dao.pins(),
                        currentTracks = dao.observeTracks().first(),
                        currentJournal = dao.journal()
                    )
                    // Restore first (journal references resolve against the
                    // restored pins), then remove what the import added.
                    repository.importVaultTransfer(undoPlan.restore)
                    undoPlan.removeJournalIds.forEach { dao.deleteJournal(it) }
                    undoPlan.removeTrackIds.forEach { dao.deleteTrack(it) }
                    undoPlan.removePinIds.forEach { dao.hardDeletePin(it) }
                    undoPlan
                }
                lastImportRollback = null
                undoImportMutable.value = false
                val undoJournal = importUndoJournal
                val cleared = undoJournal == null ||
                    withContext(Dispatchers.IO) { runCatching { undoJournal.clear() }.isSuccess }
                val keptNote = if (plan.keptEditedCount > 0) {
                    " ${plan.keptEditedCount} record(s) changed since the import were kept " +
                        "as-is, not overwritten or removed."
                } else {
                    ""
                }
                mindMutable.update {
                    it.copy(
                        transferMessage = "Last import undone: ${plan.restoredCount} overwritten " +
                            "record(s) restored, ${plan.removedCount} added record(s) removed." +
                            keptNote +
                            if (cleared) " The saved undo record was cleared."
                            else " The saved undo record could not be removed and may be offered again after a restart."
                    )
                }
            } catch (_: Exception) {
                mindMutable.update {
                    it.copy(
                        transferMessage = "Undo failed partway. The saved undo record was kept: " +
                            "retry the undo (records already restored or removed are recognised " +
                            "and left alone on the retry)."
                    )
                }
            } finally {
                mindMutable.update { it.copy(busy = false) }
            }
        }
    }

    private fun readTransferBytesCapped(uri: Uri): ByteArray {
        val input = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: throw VaultTransferException.CorruptEnvelope("Transfer file could not be opened.")
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                if (output.size() > VaultTransferCodec.MAX_ENVELOPE_BYTES) {
                    throw VaultTransferException.Oversized()
                }
            }
            return output.toByteArray()
        }
    }

    fun loadHoundModel(spec: GgufModelSpec) = houndAction {
        val file = modelStore.verifiedFile(spec)
        hound.loadModel(file.absolutePath, spec.tier.contextTokens).getOrThrow()
        mindMutable.update {
            it.copy(
                loadedModel = spec.filename,
                sharedLoadedModel = null,
                nativeTokenizer = true,
                message = "Native model loaded with context ${spec.tier.contextTokens}."
            )
        }
    }

    fun unloadHoundModel() = houndAction {
        hound.unload()
        mindMutable.update {
            it.copy(
                loadedModel = null,
                sharedLoadedModel = null,
                nativeTokenizer = false,
                message = "Native model unloaded. Persona and encrypted vault were retained."
            )
        }
    }

    fun removeHoundModel(spec: GgufModelSpec) {
        if (mindMutable.value.busy) return
        mindMutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val models = withContext(Dispatchers.IO) {
                    hound.unload()
                    modelStore.remove(spec)
                    modelStore.installed()
                }
                mindMutable.update {
                    it.copy(
                        models = models,
                        loadedModel = null,
                        sharedLoadedModel = null,
                        nativeTokenizer = false,
                        message = "Model removed. Persona and encrypted vault were retained."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mindMutable.update {
                    it.copy(message = "Model removal rejected: ${failure.message?.take(300) ?: "unavailable"}. No vault reset.")
                }
            } finally {
                mindMutable.update { it.copy(busy = false, transfer = null) }
            }
        }
    }

    // ---- Shared GGUF store (spec §10/§11, finish step) ----

    /**
     * Refreshes the shared-store section: grant state, parent display name,
     * scan, suggestion, and the one-time migration prompt. Called on first
     * Model screen visit, on Rescan, and after adopting a folder. The scan
     * stream-hashes unindexed files (spec §5), so it runs on IO and is never
     * run at app launch — only when the Model screen is actually visited.
     * The migration prompt is surfaced only while a grant is held: without
     * a shared folder there is nowhere to move a legacy model to, and
     * [SharedGgufMigration.execute] would fail every move with the original
     * kept. Only the shared fields are replaced, so a message set by another
     * action is never clobbered by a late scan.
     *
     * Grant-recovery (spec D11) runs first: when app data was cleared but
     * the OS still holds the persisted grant, it is recovered silently here
     * instead of re-prompting. The rescan-rebuild (spec D12) runs when the
     * scan found files the index has no entry for, or entries for files no
     * longer on disk: the index is rebuilt from disk truth so a lost entry
     * stays metadata, never a lost model.
     */
    fun refreshSharedStore() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching { sharedStore.recoverGrant() }
                val hasGrant = sharedStore.hasGrant()
                val grantLost = sharedStore.grantLost()
                val folderName = if (hasGrant) {
                    runCatching { sharedStore.parentFolder()?.name }.getOrNull()
                } else {
                    null
                }
                val models = if (hasGrant) {
                    runCatching { sharedStore.scan() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val hardware = houndHardware()
                // Device-profile line for the recommendation card (Part B.2):
                // the measured facts the suggestion rests on.
                val profileLine = runCatching { SharedModelSuggester.deviceProfileLine(hardware) }.getOrNull()
                val suggestion = if (hasGrant) {
                    runCatching { SharedModelSuggester.suggest(hardware, models) }.getOrNull()
                } else {
                    null
                }
                // Missing-model scan (spec D14): the catalog diffed against
                // the scan, with fit info per model from the suggester.
                val missing = if (hasGrant) {
                    SharedGgufStoreLogic.missingModels(SharedModelCatalog.entries, models) { entry ->
                        SharedMissingFit(
                            expectedRamBytes = SharedModelSuggester.estimatedRamBytes(entry.paramsB),
                            fits = SharedModelSuggester.fitsDevice(hardware, entry.paramsB)
                        )
                    }
                } else {
                    emptyList()
                }
                // Unverified models unknown to any catalog/index: loading one
                // needs an explicit user confirmation naming the file and its
                // hash (spec §11). Computed here so the UI never has to guess
                // whether the loader will ask — it shows the dialog exactly
                // for these files, and loads the rest directly.
                val storedIndex = if (hasGrant) {
                    runCatching { sharedStore.readIndex() }.getOrDefault(SharedModelsIndex())
                } else {
                    SharedModelsIndex()
                }
                val index = if (hasGrant && models.isNotEmpty()) {
                    val indexMissesDisk = models.any { info ->
                        SharedGgufIndex.isValidSha256(info.sha256) &&
                            storedIndex.models.none { it.sha256.equals(info.sha256, ignoreCase = true) }
                    } || storedIndex.models.any { entry ->
                        models.none { it.file.equals(entry.file, ignoreCase = true) }
                    }
                    if (indexMissesDisk) {
                        runCatching { sharedStore.rebuildIndex(models) }.getOrNull() ?: storedIndex
                    } else {
                        storedIndex
                    }
                } else {
                    storedIndex
                }
                val unconfirmed = models
                    .filter { info ->
                        !info.verified &&
                            SharedGgufLoaderLogic.expectedSha256(info, index, SharedModelCatalog.entries) == null &&
                            SharedGgufIndex.isValidSha256(info.sha256)
                    }
                    .map { it.file }
                    .toSet()
                val plan = if (hasGrant) {
                    runCatching { sharedMigration.pendingPlan() }.getOrNull()
                        ?.takeIf { it.candidates.isNotEmpty() }
                } else {
                    null
                }
                SharedStoreSnapshot(grantLost, folderName, models, suggestion, missing, unconfirmed, plan, profileLine)
            }
            mindMutable.update {
                it.copy(
                    sharedFolderName = snapshot.folderName,
                    sharedGrantLost = snapshot.grantLost,
                    sharedModels = snapshot.models,
                    sharedSuggestion = snapshot.suggestion,
                    sharedMissingModels = snapshot.missingModels,
                    sharedDeviceProfileLine = snapshot.profileLine,
                    sharedUnconfirmedFiles = snapshot.unconfirmedFiles,
                    sharedMigrationPlan = snapshot.plan
                )
            }
        }
    }

    /**
     * Adopts (or creates) `.Sovereign_GGUFs` under the picked parent tree
     * (spec D2/§10): persists the grant and stores the tree URI. A null
     * result means a same-named file blocks the folder or creation failed —
     * surfaced as a message, never guessed around. The previous grant is
     * left held: the stored URI is overwritten, and releasing the old
     * permission could surprise a user who switches back.
     */
    fun adoptSharedStore(treeUri: Uri) = houndAction {
        val adopted = withContext(Dispatchers.IO) {
            runCatching { sharedStore.adoptOrCreateStore(treeUri) }.getOrNull()
        }
        if (adopted == null) {
            mindMutable.update {
                it.copy(message = "Could not create $SHARED_GGUF_FOLDER_NAME under the picked folder — a file with that name may already exist there. Pick a different parent.")
            }
            return@houndAction
        }
        refreshSharedStore()
        mindMutable.update {
            it.copy(message = "Shared model folder ready. Models in it are shared with your other Sovereign apps.")
        }
    }

    /**
     * Loads a shared model via the fd path (spec §8/D5). [confirmedSha256]
     * is the hash the user already confirmed in the unknown-hash dialog, or
     * null when no confirmation was needed (verified or catalog-known file):
     * the confirmation lambda answers true only for that exact hash, so a
     * file that changed between the scan and the load is never confirmed by
     * accident. The dialog itself lives in the UI and is resolved BEFORE
     * this call — never mid-call (Piece 2 KDoc). Context tokens come from
     * the tier advised for this device and this file size, mirroring the
     * legacy [houndModelSpec] path; a null tier refuses with its reason.
     * After a successful load the scan is refreshed so the index write-back
     * (verified_at) shows up as a verified model.
     */
    fun loadSharedModel(info: SharedModelInfo, confirmedSha256: String? = null) = houndAction {
        val advice = HardwareTierAdvisor.advise(houndHardware(), info.bytes)
        val tokens = requireNotNull(advice.tier) { advice.reason }.contextTokens
        hound.loadSharedModel(info, tokens) { _, hash ->
            confirmedSha256 != null && hash.equals(confirmedSha256, ignoreCase = true)
        }.getOrThrow()
        mindMutable.update {
            it.copy(
                loadedModel = null,
                sharedLoadedModel = info.file,
                nativeTokenizer = true,
                message = "Shared model ${info.name} loaded from the shared folder (fd path, no private copy). Context $tokens tokens."
            )
        }
        refreshSharedStore()
    }

    // ---- "Verify installed models" (Part C) ----

    /**
     * Verifies every installed model on demand (Part C.3): stream-hashes
     * each `.gguf` once and compares file vs index, file vs catalog, and
     * index vs catalog. Runs on IO, only from this action — never at app
     * launch, mirroring [refreshSharedStore]'s constraint — with per-file
     * progress and cancellation: cancelling leaves prior results untouched
     * and no partial state behind. A lost grant stops the run cleanly and
     * re-prompts (never silently skips files and reports success).
     * Verified results write `verified_at` = now into the index (one
     * atomic write at the end); unknown-hash results record the hash with
     * a blank `verified_at`, so the next scan shows it without claiming
     * the file is verified.
     */
    fun verifySharedModels() {
        if (mindMutable.value.sharedVerifying) return
        verifyJob = viewModelScope.launch {
            mindMutable.update { it.copy(sharedVerifying = true, sharedVerifyProgress = "Verifying installed models…") }
            try {
                withContext(Dispatchers.IO) { runSharedVerification() }
            } catch (cancelled: CancellationException) {
                mindMutable.update {
                    it.copy(message = "Verification cancelled — results so far are kept. Run \"Verify installed models\" again to finish.")
                }
                throw cancelled
            } catch (failure: Exception) {
                mindMutable.update {
                    it.copy(message = "Verification failed: ${failure.message?.take(300) ?: "unavailable"}. Results so far are kept.")
                }
            } finally {
                mindMutable.update { it.copy(sharedVerifying = false, sharedVerifyProgress = null) }
            }
        }
    }

    /** Cancels a running verification; prior per-file results are kept. */
    fun cancelSharedVerification() {
        verifyJob?.cancel()
    }

    private fun publishVerification(results: List<SharedVerificationResult>) {
        mindMutable.update {
            it.copy(sharedVerification = results.associateBy { result -> result.file })
        }
    }

    private suspend fun runSharedVerification() {
        // Called on Dispatchers.IO from verifySharedModels. StateFlow
        // updates are thread-safe, so progress is published from here.
        if (!sharedStore.hasGrant() || sharedStore.grantLost()) {
            refreshSharedStore()
            mindMutable.update {
                it.copy(message = "Verification stopped: access to the shared model folder was lost. Pick the folder again to restore it.")
            }
            return
        }
        val models = runCatching { sharedStore.scan() }.getOrDefault(emptyList())
        val index = runCatching { sharedStore.readIndex() }.getOrDefault(SharedModelsIndex())
        val filesByName = runCatching { sharedStore.enumerate() }.getOrDefault(emptyList())
            .associateBy { it.name }
        val results = mutableListOf<SharedVerificationResult>()
        for ((position, info) in models.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (sharedStore.grantLost()) {
                refreshSharedStore()
                mindMutable.update {
                    it.copy(message = "Verification stopped: access to the shared model folder was lost part-way through. Results so far are kept; pick the folder again to restore it.")
                }
                publishVerification(results)
                return
            }
            mindMutable.update {
                it.copy(sharedVerifyProgress = "Verifying ${position + 1} of ${models.size}: ${info.file}")
            }
            val hash = try {
                filesByName[info.file]?.let { sharedStore.hashSharedFile(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            results += SharedGgufVerifierLogic.verifyOne(info, hash, index, SharedModelCatalog.entries)
            publishVerification(results)
        }
        val now = Instant.now().toString()
        var updatedIndex = index
        for (result in results) {
            val info = models.firstOrNull { it.file == result.file } ?: continue
            when (result.state) {
                SharedVerificationState.VERIFIED -> {
                    val sha = result.fileSha256 ?: continue
                    updatedIndex = SharedGgufLoaderLogic.withVerifiedEntry(
                        updatedIndex, info, sha, now, getApplication<Application>().packageName
                    )
                }
                SharedVerificationState.UNVERIFIED -> {
                    val sha = result.fileSha256 ?: continue
                    updatedIndex = SharedGgufVerifierLogic.withRecordedHash(
                        updatedIndex, info, sha, now, getApplication<Application>().packageName
                    )
                }
                else -> Unit
            }
        }
        runCatching { sharedStore.writeIndex(updatedIndex) }
        val verified = results.count { it.state == SharedVerificationState.VERIFIED }
        val failed = results.count { it.state == SharedVerificationState.FAILED }
        val mismatched = results.count { it.state == SharedVerificationState.INDEX_CATALOG_MISMATCH }
        mindMutable.update {
            it.copy(
                message = "Verification complete: $verified verified" +
                    (if (failed > 0) ", $failed failed verification" else "") +
                    (if (mismatched > 0) ", $mismatched index/catalog disagreement${if (mismatched > 1) "s" else ""}" else "") +
                    " of ${results.size} model${if (results.size == 1) "" else "s"}."
            )
        }
    }

    /**
     * Re-verifies one index/catalog disagreement against the catalog hash
     * (Part C.3.2): hashes the file once more; on a match the index entry
     * is updated to the catalog hash with `verified_at` = now, on a
     * non-match the file is bad and falls through to the file-differs
     * state. Never auto-resolves the disagreement silently.
     */
    fun reverifySharedModelAgainstCatalog(file: String) = houndAction {
        val info = withContext(Dispatchers.IO) {
            runCatching { sharedStore.scan() }.getOrNull()?.firstOrNull { it.file == file }
        } ?: return@houndAction
        val index = withContext(Dispatchers.IO) { sharedStore.readIndex() }
        val current = SharedGgufVerifierLogic.verifyOne(
            info,
            withContext(Dispatchers.IO) {
                runCatching {
                    sharedStore.enumerate().firstOrNull { it.name == file }
                        ?.let { sharedStore.hashSharedFile(it) }
                }.getOrNull()
            },
            index,
            SharedModelCatalog.entries
        )
        val catalogSha = current.catalogSha256
        if (current.state != SharedVerificationState.INDEX_CATALOG_MISMATCH || catalogSha == null) {
            mindMutable.update {
                it.copy(message = "$file has no index/catalog disagreement to re-verify.")
            }
            return@houndAction
        }
        // Hash once more against the catalog hash, as the action promises.
        val freshHash = withContext(Dispatchers.IO) {
            runCatching {
                sharedStore.enumerate().firstOrNull { it.name == file }
                    ?.let { sharedStore.hashSharedFile(it) }
            }.getOrNull()
        }
        val resolved = SharedGgufVerifierLogic.reverifyAgainstCatalog(current, freshHash)
        if (resolved.state == SharedVerificationState.VERIFIED) {
            withContext(Dispatchers.IO) {
                val updated = SharedGgufLoaderLogic.withVerifiedEntry(
                    sharedStore.readIndex(), info, catalogSha,
                    Instant.now().toString(), getApplication<Application>().packageName
                )
                runCatching { sharedStore.writeIndex(updated) }
            }
        }
        mindMutable.update {
            it.copy(
                sharedVerification = it.sharedVerification + (file to resolved),
                message = when (resolved.state) {
                    SharedVerificationState.VERIFIED ->
                        "$file matches the catalog hash — the index entry was updated to it and verified."
                    SharedVerificationState.FAILED ->
                        "$file does not match the catalog hash — the file is bad and will not load. Delete it or re-download it."
                    else ->
                        "$file could not be hashed again — try Rescan, then re-verify."
                }
            )
        }
        refreshSharedStore()
    }

    /**
     * Deletes one shared model file (Part C.3.2), with its index entry.
     * Routes through the D13 lease guard like every other deletion: a
     * live lease blocks with the leasing app named. The Part C dialog
     * already asked once, so a non-blocked delete proceeds directly
     * instead of raising the guard dialog a second time.
     */
    fun deleteSharedModel(file: String) = houndAction {
        val scanned = mindMutable.value.sharedModels
        val info = scanned.firstOrNull { it.file.equals(file, ignoreCase = true) }
        if (info != null) {
            when (val check = sharedStore.checkSharedDeletion(info, scanned)) {
                is SharedDeletionCheck.BlockedByLease -> {
                    mindMutable.update {
                        it.copy(message = "$file was opened recently by ${check.leasePackages.joinToString(", ")} — another Sovereign app may still be using it. Delete is blocked until the lease goes stale (30 days without an open).")
                    }
                    return@houndAction
                }
                else -> Unit
            }
        }
        val deleted = withContext(Dispatchers.IO) { sharedStore.deleteSharedFile(file) }
        mindMutable.update {
            it.copy(
                sharedVerification = it.sharedVerification - file,
                message = if (deleted) "Deleted $file from the shared folder."
                else "Could not delete $file — it may already be gone."
            )
        }
        refreshSharedStore()
    }

    // ---- Shared-folder download (Part D, spec §7) ----

    /**
     * Downloads a catalog model into the shared folder — the Part D §7
     * transport behind the spec D14/D6 guards. Order: licence gate
     * ([commercialOk] from the dialog; the Pro edition refuses without
     * it, and a confirmed answer needs a recorded weight licence),
     * tier/headroom check, D6 free-space gate (2× — the block message
     * names the space needed and the space available), then the
     * dedupe/collision decision (SHA-256: already present → adopt, no
     * download; same-name different hash → surfaced, never silently
     * overwritten), then the Part D downloader (Range resume onto a
     * cache `.partial`, SHA-256 + GGUF magic verify, SAF copy-in, index
     * upsert with `added_by`/`verified_at`). [replaceExisting] is the
     * missing-model / re-download path, where the user already confirmed
     * replacing the wrong file: the D13 lease check decides first, and
     * a live lease still blocks the download. The [HeavyTransferGuard]
     * single-flight applies; cancel leaves no partial file in the
     * shared folder. Never auto-downloads: only the Model screen calls
     * this, after the user's tap (and the licence dialog).
     */
    // B-minimum (DRIFT-2 / spec D-2): a user-supplied publisher URL +
    // expected SHA-256 (+ size + licence) for an unpinned catalog entry
    // (today: Qwen3.5-0.8B). The supplied values build the effective entry
    // the licence gates, the tier/headroom + 2x free-space gates, the dedupe
    // decision, and the downloader all run against — the hash is verified
    // before copy-in (spec §7/D4) and a mismatch deletes the temp with no
    // file landing in the folder. Nothing is ever invented: with no supplied
    // values an unpinned entry still refuses (SharedDownloadDecision.Unpinned).
    fun downloadSharedModel(
        entry: SharedCatalogEntry,
        commercialOk: Boolean = false,
        replaceExisting: Boolean = false,
        sourceUrl: String? = null,
        expectedSha256: String? = null,
        expectedBytes: Long? = null,
        weightLicense: String? = null
    ) {
        if (mindMutable.value.sharedDownload != null) return
        // User-supplied values (B-minimum): validate before any gate or
        // network — a bad hash or non-HTTPS URL refuses here, never after
        // bytes have moved. A blank supplied value falls back to the
        // catalog entry, so the pinned path is unchanged.
        val suppliedSha = expectedSha256?.trim()?.lowercase().orEmpty()
        val suppliedUrl = sourceUrl?.trim().orEmpty()
        val suppliedLicence = weightLicense?.trim().orEmpty()
        if (expectedSha256 != null && !SharedGgufIndex.isValidSha256(suppliedSha)) {
            mindMutable.update {
                it.copy(message = "The expected SHA-256 for ${entry.name} must be 64 lowercase hex digits — the download was not started.")
            }
            return
        }
        if (sourceUrl != null && runCatching { GgufModelStore.requireHttps(suppliedUrl) }.isFailure) {
            mindMutable.update {
                it.copy(message = "The publisher URL for ${entry.name} must be a credential-free HTTPS URL — the download was not started.")
            }
            return
        }
        if (expectedBytes != null && expectedBytes < 8) {
            mindMutable.update {
                it.copy(message = "The expected size for ${entry.name} must be at least 8 bytes — the download was not started.")
            }
            return
        }
        val effectiveEntry = entry.copy(
            sourceUrl = suppliedUrl.ifBlank { entry.sourceUrl },
            expectedSha256 = suppliedSha.ifBlank { entry.expectedSha256 },
            approxBytes = expectedBytes ?: entry.approxBytes,
            weightLicense = suppliedLicence.ifBlank { entry.weightLicense }
        )
        // Licence gate (spec D14 — was the legacy core's require): the Pro
        // edition refuses a download without the dialog's confirmation,
        // and a confirmed answer needs a recorded weight licence.
        if (BuildConfig.IS_PRO_EDITION && !commercialOk) {
            mindMutable.update {
                it.copy(message = "The Pro edition requires confirming the licence permits commercial use before downloading ${effectiveEntry.name}.")
            }
            return
        }
        if (commercialOk && (effectiveEntry.weightLicense.isBlank() || effectiveEntry.weightLicense == "UNKNOWN")) {
            mindMutable.update {
                it.copy(message = "Cannot confirm commercial use for ${effectiveEntry.name}: no weight licence is recorded for this model.")
            }
            return
        }
        try {
            requireHoundAccess()
        } catch (failure: Exception) {
            mindMutable.update {
                it.copy(message = "Hound operation rejected: ${failure.message?.take(300) ?: "unavailable"}. No vault reset.")
            }
            return
        }
        if (!HeavyTransferGuard.semaphore.tryAcquire()) {
            mindMutable.update {
                it.copy(message = "Another large transfer is already running; the shared download was rejected. Finish or cancel it first.")
            }
            return
        }
        sharedDownloadJob = viewModelScope.launch {
            mindMutable.update {
                it.copy(sharedDownload = SharedDownloadProgress(effectiveEntry.file, 0, effectiveEntry.approxBytes, "Queued"))
            }
            try {
                val decision = withContext(Dispatchers.IO) {
                    val hardware = houndHardware()
                    // Tier/headroom check (Part D, mirroring loadSharedModel):
                    // a model that cannot run on this device is refused
                    // before any network opens.
                    val advice = HardwareTierAdvisor.advise(hardware, effectiveEntry.approxBytes)
                    if (advice.tier == null) {
                        mindMutable.update { it.copy(message = "Download refused: ${advice.reason}") }
                        return@withContext null
                    }
                    // Free-space gate (spec D6, 2×): temp + copy-in need
                    // twice the model size free; the block names the numbers.
                    when (val gate = SharedGgufStoreLogic.checkDownloadSpace(hardware.freeDataBytes, effectiveEntry.approxBytes)) {
                        is SharedGgufStoreLogic.SharedDownloadSpaceCheck.Blocked -> {
                            mindMutable.update {
                                it.copy(message = "Not enough free space to download ${effectiveEntry.name}: needs ${formatSharedDownloadBytes(gate.neededBytes)} free (2× the ${formatSharedDownloadBytes(effectiveEntry.approxBytes)} model) but only ${formatSharedDownloadBytes(gate.availableBytes)} is available. Free space and try again.")
                            }
                            return@withContext null
                        }
                        SharedGgufStoreLogic.SharedDownloadSpaceCheck.Allowed -> Unit
                    }
                    val present = runCatching { sharedStore.scan() }.getOrDefault(emptyList())
                    var decided = SharedGgufDownloaderLogic.decide(effectiveEntry, present)
                    if (decided is SharedDownloadDecision.FilenameCollision && replaceExisting) {
                        // Replace path (missing-model / re-download): the
                        // user confirmed replacing the wrong file. The D13
                        // lease check still decides — a live lease blocks.
                        val existing = present.firstOrNull { it.file.equals(entry.file, ignoreCase = true) }
                        if (existing != null) {
                            when (val check = sharedStore.checkSharedDeletion(existing, present)) {
                                is SharedDeletionCheck.BlockedByLease -> {
                                    mindMutable.update {
                                        it.copy(message = "${existing.file} was opened recently by ${check.leasePackages.joinToString(", ")} — another Sovereign app may still be using it. The download is blocked until the lease goes stale (30 days without an open).")
                                    }
                                    return@withContext null
                                }
                                else -> Unit
                            }
                            // Clear the wrong file first: the copy-in
                            // refuses when a same-name file exists.
                            sharedStore.deleteSharedFile(existing.file)
                        }
                        decided = SharedDownloadDecision.NeedsDownload(effectiveEntry)
                    }
                    decided
                } ?: return@launch
                when (decision) {
                    is SharedDownloadDecision.AlreadyPresent -> {
                        mindMutable.update {
                            it.copy(message = "${entry.name} is already in the shared folder (${decision.file}) — no download needed.")
                        }
                        refreshSharedStore()
                    }
                    is SharedDownloadDecision.FilenameCollision -> {
                        mindMutable.update {
                            it.copy(
                                message = "A different file named ${decision.file} is already in the shared folder " +
                                    "(SHA-256 ${decision.existingSha256.take(12)}…, expected ${decision.expectedSha256.take(12)}…). " +
                                    "It was not overwritten — delete it first, then download again."
                            )
                        }
                    }
                    is SharedDownloadDecision.Unpinned -> {
                        mindMutable.update {
                            it.copy(message = "${effectiveEntry.name} has no verified publisher build pinned yet — no publisher URL or SHA-256 to download from. Download it into the shared folder from the missing-models list with a URL and SHA-256 you verified.")
                        }
                    }
                    is SharedDownloadDecision.NeedsDownload -> {
                        downloadVerified(effectiveEntry)
                    }
                }
            } catch (cancelled: CancellationException) {
                mindMutable.update {
                    it.copy(message = "Download of ${effectiveEntry.name} cancelled — no partial file was left in the shared folder.")
                }
                throw cancelled
            } catch (failure: Exception) {
                mindMutable.update {
                    it.copy(message = "Download of ${effectiveEntry.name} failed: ${failure.message?.take(300) ?: "unavailable"}")
                }
            } finally {
                HeavyTransferGuard.semaphore.release()
                mindMutable.update { it.copy(sharedDownload = null) }
            }
        }
    }

    /** Runs the Part D transport for a decided download, then refreshes. */
    private suspend fun downloadVerified(entry: SharedCatalogEntry) {
        withContext(Dispatchers.IO) {
            sharedDownloader.download(
                entry,
                progress = { progress ->
                    mindMutable.update {
                        it.copy(
                            sharedDownload = SharedDownloadProgress(
                                entry.file, progress.receivedBytes, progress.contentLength, "Downloading"
                            )
                        )
                    }
                },
                onPhase = { phase ->
                    mindMutable.update {
                        it.copy(
                            sharedDownload = it.sharedDownload?.copy(phase = phase)
                                ?: SharedDownloadProgress(entry.file, 0, entry.approxBytes, phase)
                        )
                    }
                }
            )
        }
        mindMutable.update {
            it.copy(message = "Downloaded ${entry.name} into the shared folder and verified its SHA-256.")
        }
        refreshSharedStore()
    }

    private fun formatSharedDownloadBytes(bytes: Long): String = when {
        bytes < 0 -> "unknown size"
        bytes < 1024L * 1024 -> "$bytes bytes"
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    /** Cancels a running shared-folder download; no partial file is left behind. */
    fun cancelSharedDownload() {
        sharedDownloadJob?.cancel()
    }

    /**
     * Runs a decided migration plan (spec §9): [SharedGgufMigration.decide]
     * then [execute]. A declined model is left alone and re-prompts only
     * after an app update; a dismissed prompt records nothing and re-prompts
     * on the next visit. Only the scan is refreshed afterwards — not the
     * plan — so models left undecided do not pop the prompt back up
     * immediately after Apply; they reappear on the next visit or Rescan.
     */
    fun runSharedMigration(plan: MigrationPlan, choices: Map<String, MigrationChoice>, moveAll: Boolean) = houndAction {
        val decisions = sharedMigration.decide(plan, choices, moveAll)
        val outcomes = sharedMigration.execute(plan, decisions)
        mindMutable.update { it.copy(sharedMigrationResults = outcomes, sharedMigrationPlan = null) }
        refreshSharedScanOnly()
    }

    /** Dismisses the migration prompt without recording any choice. */
    fun dismissSharedMigration() {
        mindMutable.update { it.copy(sharedMigrationPlan = null) }
    }

    /** Dismisses the migration results list. */
    fun dismissSharedMigrationResults() {
        mindMutable.update { it.copy(sharedMigrationResults = emptyList()) }
    }

    /**
     * Starts the guarded shared-model delete (spec D13): runs the guard
     * check against the current scan and raises the prompt it requires —
     * a live lease names the leasing app, a sole copy names the file.
     * Nothing is deleted here; the dialog's confirm calls [deleteSharedModel].
     */
    fun requestSharedDeletion(info: SharedModelInfo) = houndAction {
        val scanned = mind.value.sharedModels
        val check = withContext(Dispatchers.IO) {
            runCatching { sharedStore.checkSharedDeletion(info, scanned) }.getOrNull()
        } ?: return@houndAction
        mindMutable.update { it.copy(sharedDeletionPending = SharedDeletionPending(info, check)) }
    }

    /**
     * Deletes the shared model after the user confirmed the D13 prompt.
     * The file, its index entry, and its leases are removed; the scan is
     * refreshed afterwards so the deletion shows up immediately.
     */
    fun deleteSharedModel(info: SharedModelInfo) = houndAction {
        val deleted = withContext(Dispatchers.IO) {
            runCatching { sharedStore.deleteSharedFile(info.file) }.getOrDefault(false)
        }
        mindMutable.update {
            it.copy(
                sharedDeletionPending = null,
                message = if (deleted) {
                    "Deleted ${info.file} from the shared folder."
                } else {
                    "Could not delete ${info.file} — it may already be gone."
                }
            )
        }
        refreshSharedStore()
    }

    /** Dismisses the shared-model deletion prompt without deleting. */
    fun dismissSharedDeletion() {
        mindMutable.update { it.copy(sharedDeletionPending = null) }
    }

    /** Scan + suggestion + missing list + device-profile line only, without touching the migration prompt. */
    private fun refreshSharedScanOnly() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val hasGrant = sharedStore.hasGrant()
                val models = if (hasGrant) {
                    runCatching { sharedStore.scan() }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val hardware = houndHardware()
                val suggestion = if (hasGrant) {
                    runCatching { SharedModelSuggester.suggest(hardware, models) }.getOrNull()
                } else {
                    null
                }
                // Missing-model scan (spec D14): kept in step with the scan
                // here too, so a migrated model stops showing as missing.
                val missing = if (hasGrant) {
                    SharedGgufStoreLogic.missingModels(SharedModelCatalog.entries, models) { entry ->
                        SharedMissingFit(
                            expectedRamBytes = SharedModelSuggester.estimatedRamBytes(entry.paramsB),
                            fits = SharedModelSuggester.fitsDevice(hardware, entry.paramsB)
                        )
                    }
                } else {
                    emptyList()
                }
                // Device-profile line (Part B.2), same facts as the
                // recommendation card in refreshSharedStore.
                val profileLine = runCatching { SharedModelSuggester.deviceProfileLine(hardware) }.getOrNull()
                ScanOnlySnapshot(models, suggestion, missing, profileLine)
            }
            mindMutable.update {
                it.copy(
                    sharedModels = snapshot.models,
                    sharedSuggestion = snapshot.suggestion,
                    sharedMissingModels = snapshot.missingModels,
                    sharedDeviceProfileLine = snapshot.profileLine
                )
            }
        }
    }

    private data class SharedStoreSnapshot(
        val grantLost: Boolean,
        val folderName: String?,
        val models: List<SharedModelInfo>,
        val suggestion: SharedSuggestion?,
        val missingModels: List<SharedMissingModel>,
        val unconfirmedFiles: Set<String>,
        val plan: MigrationPlan?,
        val profileLine: String? = null
    )

    private data class ScanOnlySnapshot(
        val models: List<SharedModelInfo>,
        val suggestion: SharedSuggestion?,
        val missingModels: List<SharedMissingModel>,
        val profileLine: String?
    )

    fun setMeshForeground(active: Boolean) {
        meshTransport.setForeground(active)
        if (active) {
            viewModelScope.launch { entitlement.refreshEntitlements() }
            meshMutable.update {
                it.copy(canSend = entitlement.snapshot.value.hasAccess(ProFeature.SOVEREIGN_MANTLE_MESH_SYNC))
            }
        }
    }

    private fun refreshMeshIdentityState() {
        val identity = meshIdentity
        meshMutable.update { state ->
            if (identity == null) {
                state.copy(ready = false)
            } else {
                state.copy(
                    ready = vault != null,
                    peerId = identity.peerId,
                    fingerprint = identity.fingerprint,
                    localTrustCard = MantleTrustCardCodec.encode(identity.trust),
                    message = if (vault == null) "Mesh identity ready. Encrypted vault is still opening." else state.message
                )
            }
        }
        if (identity != null && vault != null) refreshLedgerPage()
    }

    /**
     * Plan D, A-P2-1/A-P2-9: the ledger decode path loads one bounded page,
     * never the whole table. The VM no longer subscribes to the ledger Flow
     * (which re-emitted up to the retention cap on every receive); pages are
     * reloaded explicitly after a receive and on page navigation. Entries
     * whose payload fails to decode are recorded in [MeshUiState.undecodableLedgerIds]
     * and rendered as "stored but undecodable" instead of being silently
     * swallowed.
     */
    private fun refreshLedgerPage(page: Int = meshMutable.value.ledgerPage) {
        val identity = meshIdentity ?: return
        val repository = vault ?: return
        viewModelScope.launch {
            try {
                val total = withContext(Dispatchers.IO) { repository.ledgerTotalCount() }
                val maxPage = if (total <= 0) 0 else (total - 1) / MESH_LEDGER_PAGE_SIZE
                val clampedPage = page.coerceIn(0, maxPage)
                val entries = withContext(Dispatchers.IO) {
                    repository.ledgerPage(MESH_LEDGER_PAGE_SIZE, clampedPage * MESH_LEDGER_PAGE_SIZE)
                }
                val peers = withContext(Dispatchers.IO) { repository.meshPeers.first() }
                    .associateBy({ it.peerId }, { it.toTrust() })
                val decoded = mutableMapOf<String, String>()
                val undecodable = mutableSetOf<String>()
                for (entry in entries) {
                    try {
                        val payload = MantlePacketCodec.decode(entry.cborPayload, identity, peers) { false }.payload
                        decoded[entry.packetId] = meshPayloadSummary(payload)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        undecodable += entry.packetId
                    }
                }
                meshMutable.update {
                    it.copy(
                        ledger = entries,
                        ledgerTotal = total,
                        ledgerPage = clampedPage,
                        decodedLedger = decoded,
                        undecodableLedgerIds = undecodable
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                meshMutable.update { it.copy(message = "Mesh history is unavailable; the encrypted ledger was not changed.") }
            }
        }
    }

    /** Plan D, A-P2-9: move the ledger UI one page newer (towards page 0). */
    fun ledgerPreviousPage() {
        if (meshMutable.value.ledgerPage > 0) refreshLedgerPage(meshMutable.value.ledgerPage - 1)
    }

    /** Plan D, A-P2-9: move the ledger UI one page older. */
    fun ledgerNextPage() {
        if ((meshMutable.value.ledgerPage + 1) * MESH_LEDGER_PAGE_SIZE < meshMutable.value.ledgerTotal) {
            refreshLedgerPage(meshMutable.value.ledgerPage + 1)
        }
    }

    private suspend fun processIncomingPacket(text: String) {
        val bytes = QrPinPackCodec.decodeText(text)
        val decoded = meshService.receive(bytes)
        meshMutable.update {
            it.copy(
                lastDecoded = meshPayloadSummary(decoded.payload),
                message = "Verified packet recorded in encrypted mesh ledger. Replay is rejected."
            )
        }
        refreshLedgerPage(0)
    }

    fun pairMeshPeer(card: String) = meshAction {
        val peer = MantleTrustCardCodec.decode(card)
        require(peer.peerId != meshIdentity?.peerId) { "Cannot pair this device with itself" }
        val repository = checkNotNull(vault) { "Encrypted vault unavailable" }
        repository.pairMeshPeer(peer.toEntity())
        meshMutable.update { it.copy(message = "Paired ${peer.displayName}. Fingerprint ${peer.fingerprint}.") }
    }

    // Plan A (A-P2-13): the sheet calls this instead of keeping its own selection.
    fun selectMeshPeer(peerId: String) {
        if (meshMutable.value.peers.none { it.peerId == peerId }) return
        meshMutable.update { it.copy(selectedPeerId = peerId) }
    }

    fun createMeshText(peerId: String, text: String) = meshAction {
        val peer = meshPeer(peerId)
        createMeshBytes(meshService.create(TextMessagePayload(text.trim()), peer), peerId)
    }

    fun createMeshPinShare(peerId: String) = meshAction {
        val peer = meshPeer(peerId)
        val repository = checkNotNull(vault) { "Encrypted vault unavailable" }
        val pins = repository.meshExport()
        require(pins.isNotEmpty()) { "No TRUSTED_MESH or EXPORTABLE pins are available to share" }
        createMeshBytes(meshService.createPinShare(pins, peer), peerId)
    }

    fun createMeshSos(peerId: String, message: String) = meshAction {
        val peer = meshPeer(peerId)
        val current = telemetry.value
        val hasFix = current.gnssState == "FIX" &&
            (current.fixAgeMs ?: Long.MAX_VALUE) <= 120_000 &&
            current.latitude != null && current.longitude != null
        createMeshBytes(
            meshService.create(
                SosBeaconPayload(
                    latitude = if (hasFix) current.latitude else null,
                    longitude = if (hasFix) current.longitude else null,
                    message = message.trim().ifBlank { "SOS" },
                    atUtc = System.currentTimeMillis()
                ),
                peer
            ),
            peerId,
            // Plan A (P1#1): the operation itself must say so when the SOS carries
            // no coordinates — the adjacent sheet label alone was not enough.
            note = if (hasFix) null else "This SOS pack carries no GPS coordinates — no fresh fix was available when it was created."
        )
    }

    // REA 8I — SOS activation, reimagined as a mesh broadcast. One button,
    // one pre-loaded message (GPS coordinates + account identity, composed by
    // SosActivationComposer), one signed encrypted pack per paired peer.
    // This is a mesh broadcast ONLY: no SMS, no call center, no satellite
    // service — the onX SOS flow is a negative pattern here, not a model.
    // The transport is unicast per peer, so "broadcast" is a fan-out: the
    // same beacon payload encrypted separately for each recipient. Packs are
    // created, not sent — send each by radio (sendSosPackViaRadio) or show
    // its QR pack text. The old unicast createMeshSos() is untouched.
    fun activateMeshSos() = meshAction {
        val identity = checkNotNull(meshIdentity) { "Mesh identity unavailable" }
        val peers = meshMutable.value.peers
        require(peers.isNotEmpty()) {
            "No paired peers — pair a partner first. SOS broadcasts to paired peers only; there is no call center to send to."
        }
        val current = telemetry.value
        val hasFix = current.gnssState == "FIX" &&
            (current.fixAgeMs ?: Long.MAX_VALUE) <= 120_000 &&
            current.latitude != null && current.longitude != null
        val activation = SosActivationComposer.compose(
            displayName = identity.displayName,
            peerId = identity.peerId,
            latitude = if (hasFix) current.latitude else null,
            longitude = if (hasFix) current.longitude else null,
            atUtc = System.currentTimeMillis()
        )
        val payload = activation.toPayload()
        val packs = mutableMapOf<String, ByteArray>()
        val summaries = peers.map { peer ->
            val bytes = meshService.create(payload, peer.toTrust())
            packs[peer.peerId] = bytes.copyOf()
            SosBroadcastPack(peer.peerId, peer.displayName, QrPinPackCodec.encodeText(bytes))
        }
        pendingSosPacks = packs
        meshMutable.update {
            it.copy(
                sosPacks = summaries,
                sosSendStates = summaries.associate { it.peerId to SosSendState.PREPARED },
                message = "Prepared ${summaries.size} encrypted SOS pack(s) - nothing sent yet. " +
                    "Send each by radio below or show its QR pack text." +
                    if (hasFix) "" else " This SOS carries no GPS coordinates — no fresh fix was available when it was created."
            )
        }
    }

    fun createMeshStandStatus(peerId: String, status: String, expiryMinutes: String) = meshAction {
        val peer = meshPeer(peerId)
        val minutes = expiryMinutes.toInt()
        require(minutes in 1..1440) { "Stand status expiry must be 1..1440 minutes" }
        createMeshBytes(
            meshService.create(
                StandStatusPayload(status, System.currentTimeMillis() + minutes * 60_000L),
                peer
            ),
            peerId
        )
    }

    private fun createMeshBytes(bytes: ByteArray, peerId: String, note: String? = null) {
        pendingPack.create(bytes, peerId)
        meshMutable.update {
            it.copy(
                generatedPack = QrPinPackCodec.encodeText(bytes),
                generatedForPeerId = peerId,
                message = "Encrypted signed packet created. Show/copy the QR pack text or send it by a discovered radio." +
                    (note?.let { " $it" } ?: "")
            )
        }
    }

    // Plan A (A-P1-2): manual/QR receive goes through the same serial
    // incomingQueue as the radio path, instead of the meshAction busy-drop that
    // silently discarded a pack scanned while any mesh operation was in flight.
    // A full queue (64 deep) is the only drop left, and it says so.
    fun receiveMeshPacket(text: String) {
        if (!incomingQueue.tryOffer(text)) {
            meshMutable.update {
                it.copy(message = "Mesh receive is busy — try again. The packet was not recorded; nothing was reset.")
            }
            return
        }
        meshMutable.update {
            it.copy(message = "Packet queued for verification. It will be recorded in the encrypted mesh ledger once verified.")
        }
    }

    fun startMeshDiscovery(bearers: Set<MeshBearer>) {
        if (meshMutable.value.busy) return
        viewModelScope.launch {
            try {
                meshTransport.setForeground(true)
                meshTransport.startDiscovery(bearers)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                meshMutable.update {
                    it.copy(message = "Mesh discovery rejected: ${failure.message?.take(240) ?: "radio unavailable"}")
                }
            }
        }
    }

    fun stopMeshDiscovery() {
        viewModelScope.launch { meshTransport.stopDiscovery() }
    }

    fun sendPendingMeshViaRadio(peer: DiscoveredMeshPeer, recipientConfirmed: Boolean = false) = meshAction {
        val bytes = pendingPack.bytesOrThrow()
        sendMeshBytesViaRadio(bytes, peer, recipientConfirmed, consumePending = true)
    }

    // REA 8I: send one fan-out SOS pack by radio. The pack bytes were created
    // by activateMeshSos() and are keyed by recipient peer id. The shared
    // pending pack is NOT consumed: SOS sends do not own it.
    fun sendSosPackViaRadio(packPeerId: String, peer: DiscoveredMeshPeer, recipientConfirmed: Boolean = false) {
        setSosSendState(packPeerId, SosSendState.SENDING)
        meshAction {
            try {
                val bytes = pendingSosPacks[packPeerId]
                    ?: throw IllegalStateException("Prepare SOS packs first - no SOS pack exists for that peer")
                sendMeshBytesViaRadio(bytes, peer, recipientConfirmed, consumePending = false)
                setSosSendState(packPeerId, SosSendState.SENT)
            } catch (cancelled: CancellationException) {
                setSosSendState(packPeerId, SosSendState.FAILED)
                throw cancelled
            } catch (failure: Exception) {
                setSosSendState(packPeerId, SosSendState.FAILED)
                throw failure
            }
        }
    }

    private fun setSosSendState(peerId: String, state: SosSendState) {
        meshMutable.update { it.copy(sosSendStates = it.sosSendStates + (peerId to state)) }
    }

    private suspend fun sendMeshBytesViaRadio(
        bytes: ByteArray,
        peer: DiscoveredMeshPeer,
        recipientConfirmed: Boolean,
        consumePending: Boolean
    ) {
        val header = MantlePacketCodec.decodeHeader(bytes).header
        require(RadioRecipientBinding.canSendViaRadio(peer.bearer, peer.key, header.recipientPeerId, recipientConfirmed)) {
            if (peer.bearer == MeshBearer.WIFI_DIRECT) {
                "Confirm the Wi-Fi Direct recipient before sending"
            } else {
                "Selected Bluetooth peer does not match the packet recipient"
            }
        }
        val packet = QrPinPackCodec.encode(bytes, peer.bearer)
        val target = if (peer.bearer == MeshBearer.WIFI_DIRECT) peer.key else header.recipientPeerId
        require(target.isNotBlank()) { "No recipient is selected for radio sending" }
        meshTransport.sendEncrypted(target, packet).getOrThrow()
        // Plan D, A-P2-4: clear the sent pack so it can never be re-sent.
        // The peer rejects a replayed packetId; without this the UI reported
        // success for a packet the peer dropped. The send button stays
        // disabled until a new pack is created.
        if (consumePending) pendingPack.clearAfterSend()
        meshMutable.update {
            it.copy(
                generatedPack = "",
                generatedForPeerId = "",
                message = "Packet handed to ${peer.bearer} for ${peer.label}."
            )
        }
        // G5: lastSeenUtc was only updated on receive. A successful send is
        // contact too — record it best-effort so a failure here cannot rewrite
        // the success message above.
        try {
            vault?.notePeerContact(header.recipientPeerId, System.currentTimeMillis())
        } catch (_: Exception) {
            Unit
        }
    }

    private fun meshPeer(peerId: String): PeerTrust {
        val entity = meshMutable.value.peers.firstOrNull { it.peerId == peerId }
            ?: throw IllegalArgumentException("Select a paired peer first")
        return entity.toTrust()
    }

    private fun meshPayloadSummary(payload: MantlePayload): String = when (payload) {
        is PinSharePayload -> "PIN_SHARE: ${payload.pins.size} verified pin(s) imported under vault caps"
        is TextMessagePayload -> "TEXT_MSG: ${payload.text}"
        is SosBeaconPayload -> "SOS_BEACON: ${payload.message}" +
            if (payload.latitude != null && payload.longitude != null) " at ${payload.latitude}, ${payload.longitude}" else " (no GPS coordinates)"
        is StandStatusPayload -> "STAND_STATUS: ${payload.status} until ${payload.expiresAtUtc}"
        is PinDeletePayload -> "PIN_DELETE: ${payload.pinId} (local marker; not propagated)"
    }

    private fun MeshPeerEntity.toTrust(): PeerTrust = PeerTrust(
        peerId = peerId,
        displayName = displayName,
        ed25519PublicKey = com.huntingdog.core.mesh.MeshKeyMaterial.unhex(ed25519PubkeyHex),
        x25519PublicKey = com.huntingdog.core.mesh.MeshKeyMaterial.unhex(x25519PubkeyHex)
    )

    private fun PeerTrust.toEntity(): MeshPeerEntity = MeshPeerEntity(
        peerId = peerId,
        displayName = displayName,
        ed25519PubkeyHex = ed25519PublicKeyHex,
        x25519PubkeyHex = x25519PublicKeyHex,
        lastSeenUtc = null,
        trustLevel = "VERIFIED"
    )

    private fun meshAction(action: suspend () -> Unit) {
        if (meshMutable.value.busy) return
        meshMutable.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                meshMutable.update {
                    it.copy(message = "Mesh operation rejected: ${failure.message?.take(300) ?: "unavailable"}. Vault data was not reset.")
                }
            } finally {
                meshMutable.update { it.copy(busy = false) }
            }
        }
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
                // K2: the atlas-null early return was silent — a search with
                // no loaded atlas looked like zero results. Say so.
                val repository = atlas ?: run {
                    mutable.update { it.copy(actionError = "Offline reference is unavailable — the atlas has not loaded. Survival guides were not searched.") }
                    return@launch
                }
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
        // G1: journal telemetry/media columns were never populated — every
        // entry was created bare. Fill the columns the VM can know: the last
        // fix (only when fresh — a stale fix would mislabel the entry),
        // barometer, manual wind direction, and moon phase. Wind speed and
        // temperature have no source here and stay null; media import is not
        // implemented (the repository rejects media claims).
        val current = telemetry.value
        val freshFix = current.fixAgeMs != null && current.fixAgeMs <= 120_000
        repository.addJournal(
            JournalEntry(
                UUID.randomUUID().toString(), title.trim(), body.trim(), System.currentTimeMillis(),
                lat = if (freshFix) current.latitude else null,
                lon = if (freshFix) current.longitude else null,
                barometerHpa = current.pressureHpa,
                windDirDeg = mutable.value.windText.toDoubleOrNull(),
                moonPhase = current.solunar?.moonPhaseName
            )
        )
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
        mutable.update {
            it.copy(
                mapPacks = mapPacks.availablePacks(),
                orphanedMapFiles = mapPacks.orphanedPackFiles().map { file -> file.name },
                notice = "Offline pack registered: ${pack.name}"
            )
        }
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
        mutable.update {
            it.copy(
                mapPacks = mapPacks.availablePacks(),
                orphanedMapFiles = mapPacks.orphanedPackFiles().map { file -> file.name },
                notice = "Offline pack removed. Vault locations were not changed."
            )
        }
    }

    fun removeOrphanedMapFile(name: String) = fileOperation {
        check(mapPacks.removeOrphanedPackFile(name)) { "Orphaned pack file could not be removed" }
        mutable.update {
            it.copy(
                mapPacks = mapPacks.availablePacks(),
                orphanedMapFiles = mapPacks.orphanedPackFiles().map { file -> file.name },
                notice = "Orphaned offline pack file removed."
            )
        }
    }

    // J1: remove a corrupt .pack.json registration (listed in Map Tools).
    fun removeCorruptPackFile(name: String) = fileOperation {
        check(mapPacks.removeCorruptPackRegistration(name)) { "Corrupt pack registration could not be removed" }
        mutable.update {
            it.copy(
                mapPacks = mapPacks.availablePacks(),
                corruptPackFiles = mapPacks.corruptPackRegistrations().map { file -> file.name },
                notice = "Corrupt pack registration removed."
            )
        }
    }

    fun setActiveReconMission(id: String) {
        mutable.update { it.copy(activeReconMissionId = id) }
    }

    fun saveReconMission(plan: ReconMissionPlan) = fileOperation {
        val repository = checkNotNull(vault) { "Encrypted vault unavailable" }
        check(entitlement.snapshot.value.hasAccess(ProFeature.AIRCRAFT_RECON)) {
            "Aircraft recon planning requires Pro or an active eligible trial"
        }
        val gate = ReconComplianceGate.evaluate(
            plan, ReconComplianceGate.activeSeasonTitles(state.value.regulations),
            reconBridge.telemetry.value.batteryPercent
        )
        check(gate.allowed) { gate.reasons.joinToString("; ") }
        repository.saveDroneMission(plan)
        mutable.update {
            it.copy(
                activeReconMissionId = plan.id,
                notice = gate.dnrWarning?.let { warning -> "$warning Mission saved to the encrypted vault." }
                    ?: "Mission saved to the encrypted vault."
            )
        }
    }

    fun exportReconMission(plan: ReconMissionPlan, uri: Uri) = fileOperation {
        check(entitlement.snapshot.value.hasAccess(ProFeature.AIRCRAFT_RECON)) {
            "Aircraft recon planning requires Pro or an active eligible trial"
        }
        val gate = ReconComplianceGate.evaluate(
            plan, ReconComplianceGate.activeSeasonTitles(state.value.regulations),
            reconBridge.telemetry.value.batteryPercent
        )
        check(gate.allowed) { gate.reasons.joinToString("; ") }
        val bytes = DjiWpmlCodec.encode(
            plan, ReconComplianceGate.activeSeasonTitles(state.value.regulations),
            reconBridge.telemetry.value.batteryPercent
        )
        requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use {
            it.write(bytes)
        }
        mutable.update {
            it.copy(
                notice = gate.dnrWarning?.let { warning ->
                    "$warning WPML mission exported. Import it into DJI Pilot 2 / RC; no aircraft was connected and nothing was flown."
                } ?: "WPML mission exported. Import it into DJI Pilot 2 / RC; no aircraft was connected and nothing was flown."
            )
        }
    }

    fun deleteDroneMission(id: String) = fileOperation {
        val repository = checkNotNull(vault) { "Encrypted vault unavailable" }
        repository.deleteDroneMission(id)
        mutable.update { current ->
            current.copy(
                activeReconMissionId = if (current.activeReconMissionId == id) null else current.activeReconMissionId,
                notice = "Recon mission deleted from the encrypted vault."
            )
        }
    }

    fun connectReconAircraft() = fileOperation {
        reconBridge.connect().getOrThrow()
        mutable.update { it.copy(notice = "DJI aircraft connected.") }
    }

    fun abortRecon() = fileOperation {
        reconBridge.abortAndReturnToHome().getOrThrow()
        mutable.update { it.copy(notice = "Return-to-home commanded.") }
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
            mutable.update { it.copy(busy = true) }
            try {
                withContext(Dispatchers.IO) { action() }
                mutable.update { it.copy(actionError = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                mutable.update { it.copy(actionError = "File operation rejected: ${failure.message?.take(160) ?: "invalid file"}. Vault data was not reset.") }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    private fun operation(onSaved: () -> Unit = {}, action: suspend (VaultRepository) -> Unit) {
        val repository = vault ?: run {
            mutable.update { it.copy(actionError = VAULT_OPENING_MESSAGE) }
            return
        }
        viewModelScope.launch {
            mutable.update { it.copy(busy = true) }
            try {
                withContext(Dispatchers.IO) { action(repository) }
                mutable.update { it.copy(actionError = null) }
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(actionError = "Could not save the change. Check the fields; existing vault data has not been reset.") }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        const val VAULT_OPENING_MESSAGE = "Encrypted vault is still opening; try again in a moment"
        /** Sealed HD-28 rollback payload in noBackupFilesDir; see [VaultImportUndoJournal]. */
        const val IMPORT_UNDO_FILE_NAME = "vault_import_undo.bin"
    }

    override fun onCleared() {
        voice.setForeground(false)
        voiceNavigation.stop()
        meshTransport.setForeground(false)
        // Plan C (A-P3-6): cancel the transport coroutine scope so no transport
        // work outlives the ViewModel. close() also runs the synchronous radio
        // teardown (the suspending stopDiscovery() cannot be awaited here).
        meshTransport.close()
        incomingQueue.stop()
        nativeUnloadScope.launch { runCatching { hound.unload() } }
        // HD-25/HD-28: the pending transfer URI and decrypted archive are
        // ephemeral. The rollback exists in memory only for this instance; its
        // sealed durable copy is intentionally left for the next process.
        pendingImportPayload = null
        lastImportRollback = null
        transferCoordinator.clear()
        RecordingStoreProvider.clear()
        database?.close()
        atlas?.close()
    }
}

private fun VaultPin.toTransferPin(): TransferPin = TransferPin(
    id = id,
    type = type.name,
    title = title,
    lat = lat,
    lon = lon,
    altitudeM = altitudeM,
    facingBearingDeg = facingBearingDeg,
    visibility = visibility.name,
    trapCheckIntervalHours = trapCheckIntervalHours,
    lastCheckedUtc = lastCheckedUtc,
    notes = notes,
    createdAtUtc = createdAtUtc,
    updatedAtUtc = updatedAtUtc,
    geofence = geofence?.let {
        TransferGeofence(
            circleRadiusM = it.circleRadiusM,
            boxSouth = it.boxSouth,
            boxWest = it.boxWest,
            boxNorth = it.boxNorth,
            boxEast = it.boxEast,
            notifyEnter = it.notifyEnter,
            notifyExit = it.notifyExit
        )
    }
)

private fun BreadcrumbTrack.toTransferTrack(): TransferTrack = TransferTrack(
    id = id,
    name = name,
    points = points.map { TransferPoint(it.lat, it.lon, it.altitudeM, it.atUtc) },
    startedAtUtc = startedAtUtc,
    endedAtUtc = endedAtUtc,
    visibility = visibility.name
)

private fun JournalEntry.toTransferJournal(): TransferJournal = TransferJournal(
    id = id,
    title = title,
    body = body,
    createdAtUtc = createdAtUtc,
    pinId = pinId,
    voiceTranscript = voiceTranscript,
    lat = lat,
    lon = lon,
    barometerHpa = barometerHpa,
    windDirDeg = windDirDeg,
    windSpeedMps = windSpeedMps,
    tempC = tempC,
    moonPhase = moonPhase,
    mediaRelPath = mediaRelPath,
    exifStripped = exifStripped
)
