// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.Context
import android.os.Build
import java.io.File
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Legacy private-dir models folder name (spec §9).
 *
 * The legacy location is `File(noBackupFilesDir, "models")` — the directory
 * the production [GgufModelStore] is constructed with
 * (`ui/FieldViewModel.kt`, `GgufModelStore(File(application.noBackupFilesDir,
 * "models"), ...)`). This constant is the single reference to that path in
 * the migration module; [GgufModelStore] itself is never modified by the
 * migration and keeps working on the legacy dir until a model is moved.
 */
const val LEGACY_GGUF_MODELS_DIR_NAME = "models"

/** Per-model prompt choice (spec §9): move this model, or decline it. */
enum class MigrationChoice { MOVE, SKIP }

/**
 * The one-time migration prompt, as pure data (spec §9): every legacy model
 * found, with the header facts the index entry needs. [headers] is keyed by
 * legacy absolute path and holds only the headers that parsed — a model whose
 * header does not parse still migrates (its hash is the identity), with
 * name/quant/params falling back to the filename and "unknown".
 *
 * No UI lives here and none is implied: the finish step presents this plan
 * ("Move Qwen3.5-0.8B (0.6 GB) to the shared folder?", "Move all" /
 * per-model choice) and feeds the answers back through [decide].
 */
data class MigrationPlan(
    val candidates: List<LegacyMigrationCandidate>,
    val headers: Map<String, GgufHeader> = emptyMap()
)

/** Per-model outcome of running a decided plan (spec §9). */
sealed interface MigrationOutcome {
    /** Copied, verified, original deleted, marker recorded. */
    data class Moved(val candidate: LegacyMigrationCandidate, val sharedFile: String) : MigrationOutcome
    /** An identical sha256 was already in the shared folder: no copy, no
     * delete, but the moved marker was still recorded. */
    data class SkippedAlreadyShared(val candidate: LegacyMigrationCandidate) : MigrationOutcome
    /** The user declined: the legacy file is untouched and the decline (with
     * the app version) was recorded, so it re-prompts only after an update. */
    data class Declined(val candidate: LegacyMigrationCandidate) : MigrationOutcome
    /** The move did not happen; [reason] names why. The original is never
     * deleted on this path — including when the copy failed verification or
     * the original could not be deleted after a verified copy. */
    data class Failed(val candidate: LegacyMigrationCandidate, val reason: String) : MigrationOutcome
}

/**
 * Moved/declined markers, as pure data (spec §9). Keys are legacy absolute
 * paths; values are the app `versionCode` at the time of the move/decline.
 * A path is in at most one map: the latest recorded action wins.
 */
data class MigrationMarkers(
    val moved: Map<String, Long> = emptyMap(),
    val declined: Map<String, Long> = emptyMap()
)

/**
 * Marker persistence for the migration (spec §9).
 *
 * The app has no SharedPreferences/DataStore usage; its settings pattern is a
 * plain file under `noBackupFilesDir` ([com.huntingdog.ui.UiPreferences],
 * [SharedGgufGrantStore]). This store follows that pattern: one file holding
 * one marker per legacy path, written atomically (temp + rename, spec D7
 * style). One marker per legacy path means a moved model is never
 * re-prompted; a decline is recorded with the app version at decline time
 * and re-prompts only on the next app update, never on every launch.
 *
 * File format, one line per marker: `moved|<absolute path>|<versionCode>`
 * or `declined|<absolute path>|<versionCode>`. Lines that do not parse
 * (bad state token, non-numeric version, blank path) are ignored on read —
 * a corrupt marker file degrades to "no marker", i.e. re-prompt, which is
 * the safe direction. A `|` inside a legacy path would break that path's
 * line the same safe way; in practice it cannot occur — legacy filenames
 * are `<tier>-<sha256>.gguf` and the directory path is fixed.
 *
 * Pure JVM: no Android imports, so encode/decode/load/save are unit-testable
 * with a plain temp directory.
 */
object SharedGgufMigrationMarkers {
    const val FILE_NAME = "shared_gguf_migration.txt"

    private const val MOVED_TOKEN = "moved"
    private const val DECLINED_TOKEN = "declined"

    /** Encodes the markers as lines, moved first, each group sorted by path. */
    fun encode(markers: MigrationMarkers): String {
        val lines = StringBuilder()
        for ((path, version) in markers.moved.toSortedMap()) {
            lines.append("$MOVED_TOKEN|$path|$version\n")
        }
        for ((path, version) in markers.declined.toSortedMap()) {
            lines.append("$DECLINED_TOKEN|$path|$version\n")
        }
        return lines.toString()
    }

    /**
     * Decodes marker text. The last valid line for a path wins; a path
     * recorded under one state is removed from the other.
     */
    fun decode(text: String?): MigrationMarkers {
        val moved = mutableMapOf<String, Long>()
        val declined = mutableMapOf<String, Long>()
        if (text == null) return MigrationMarkers()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|', limit = 3)
            if (parts.size != 3) continue
            val version = parts[2].trim().toLongOrNull() ?: continue
            val path = parts[1].trim()
            if (path.isBlank()) continue
            when (parts[0].trim()) {
                MOVED_TOKEN -> {
                    moved[path] = version
                    declined.remove(path)
                }
                DECLINED_TOKEN -> {
                    declined[path] = version
                    moved.remove(path)
                }
                else -> Unit // unknown state token: ignore the line
            }
        }
        return MigrationMarkers(moved = moved, declined = declined)
    }

    /** Reads the markers, or empty markers when there are none / unreadable. */
    fun load(directory: File): MigrationMarkers = try {
        val file = File(directory, FILE_NAME)
        if (!file.isFile) MigrationMarkers() else decode(file.readText(Charsets.UTF_8))
    } catch (_: Exception) {
        MigrationMarkers()
    }

    /** Atomically persists the markers (temp file + rename). */
    fun save(directory: File, markers: MigrationMarkers) {
        val target = File(directory, FILE_NAME)
        val temp = File(directory, "$FILE_NAME.tmp")
        temp.writeText(encode(markers), Charsets.UTF_8)
        val moved = try {
            java.nio.file.Files.move(
                temp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: Exception) {
            temp.renameTo(target)
        }
        if (!moved) temp.delete()
    }

    /** Records a move for [legacyPath] at [versionCode] (latest action wins). */
    fun recordMoved(directory: File, legacyPath: String, versionCode: Long) {
        val current = load(directory)
        save(
            directory,
            current.copy(
                moved = current.moved + (legacyPath to versionCode),
                declined = current.declined - legacyPath
            )
        )
    }

    /** Records a decline for [legacyPath] at [versionCode] (latest action wins). */
    fun recordDeclined(directory: File, legacyPath: String, versionCode: Long) {
        val current = load(directory)
        save(
            directory,
            current.copy(
                moved = current.moved - legacyPath,
                declined = current.declined + (legacyPath to versionCode)
            )
        )
    }

    /** Forgets any marker for [legacyPath] (manual-test cleanup; no file is touched). */
    fun remove(directory: File, legacyPath: String) {
        val current = load(directory)
        save(
            directory,
            current.copy(
                moved = current.moved - legacyPath,
                declined = current.declined - legacyPath
            )
        )
    }
}

/**
 * Pure, JVM-testable decision core of the one-time legacy migration
 * (spec §9, D8).
 *
 * No Android imports: the Android shell ([SharedGgufMigration]) only supplies
 * the file bytes (via lambdas) and the runtime. The move order is fixed and
 * is the whole point of this module — copy, verify the copy, *then* delete
 * the original, *then* write the index entry — so a failure at any step
 * leaves the original intact and never blocks the other models.
 */
object SharedGgufMigrationLogic {

    /**
     * Scans [legacyDir] for `*.gguf` (case-insensitive, files only) and
     * builds the plan: each file is stream-hashed ([hashFile], null when the
     * file cannot be hashed — the candidate is still listed, with an empty
     * sha256, and a MOVE on it fails cleanly at execute time), its header is
     * parsed best-effort for the display name ([parseHeader], null when the
     * header does not parse), and it is flagged already-shared when its hash
     * is in [sharedSha256s] (case-insensitive). A missing legacy dir yields
     * an empty plan. Candidates are sorted by filename for a stable prompt.
     */
    fun buildPlan(
        legacyDir: File,
        sharedSha256s: Set<String>,
        hashFile: (File) -> String?,
        parseHeader: (File) -> GgufHeader?
    ): MigrationPlan {
        val shared = sharedSha256s
            .mapNotNull { it.lowercase().takeIf { hash -> SharedGgufIndex.isValidSha256(hash) } }
            .toSet()
        val files = legacyDir.listFiles().orEmpty()
            .filter { it.isFile && SharedGgufStoreLogic.isGgufFilename(it.name) }
            .sortedBy { it.name.lowercase() }
        val headers = mutableMapOf<String, GgufHeader>()
        val candidates = files.map { file ->
            val sha = runCatching { hashFile(file) }.getOrNull()
                ?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }.orEmpty()
            val header = runCatching { parseHeader(file) }.getOrNull()
            if (header != null) headers[file.absolutePath] = header
            val name = header?.name?.ifBlank { null }
                ?: file.name.substringBeforeLast('.', file.name).ifBlank { file.name }
            LegacyMigrationCandidate(
                file = file,
                name = name,
                bytes = file.length(),
                sha256 = sha,
                alreadyInSharedFolder = sha.isNotEmpty() && sha in shared
            )
        }
        return MigrationPlan(candidates, headers)
    }

    /**
     * Resolves the user's prompt answers to one decision per model, keyed by
     * legacy absolute path. [moveAll] moves every candidate in the plan
     * regardless of [choices]; otherwise each entry in [choices] is honoured
     * and entries for paths not in the plan are ignored. A candidate with no
     * decision is left undecided — [execute] skips it silently (no marker,
     * no outcome), so a dismissed prompt re-prompts on the next launch.
     */
    fun decide(
        plan: MigrationPlan,
        choices: Map<String, MigrationChoice>,
        moveAll: Boolean
    ): Map<String, MigrationChoice> {
        if (moveAll) return plan.candidates.associate { it.file.absolutePath to MigrationChoice.MOVE }
        val paths = plan.candidates.map { it.file.absolutePath }.toSet()
        return choices.filterKeys { it in paths }
    }

    /**
     * Whether [candidate] should be prompted for. Never after a move; after
     * a decline only when the app has been updated since the decline
     * ([currentVersionCode] greater than the version recorded at decline
     * time). A decline recorded at a *newer* version (downgrade) does not
     * re-prompt — the user declined at a newer build and nothing changed.
     */
    fun needsPrompt(
        candidate: LegacyMigrationCandidate,
        markers: MigrationMarkers,
        currentVersionCode: Long
    ): Boolean {
        val path = candidate.file.absolutePath
        if (path in markers.moved) return false
        val declinedAt = markers.declined[path] ?: return true
        return currentVersionCode > declinedAt
    }

    /**
     * Runs a decided plan, one model at a time, in plan order. A failure for
     * one model never blocks the others.
     *
     * Per MOVE, in order:
     * 1. An unhashable candidate fails without touching anything.
     * 2. An already-shared candidate skips the copy (no duplicate) but still
     *    records the moved marker.
     * 3. Copy into the shared folder ([copyToShared]); a null return fails
     *    with the original untouched.
     * 4. Verify the copy's hash ([hashShared]) against the legacy hash. On
     *    mismatch or an unhashable copy the bad copy is removed
     *    ([deleteShared], best effort) and the original is kept.
     * 5. Delete the original ([deleteLegacy]). If the delete fails the move
     *    fails — the copy stays (the model now exists in both places) and no
     *    moved marker is recorded, so the next prompt offers it again and
     *    the already-shared path resolves it.
     * 6. Record the moved marker, then refresh the index entry
     *    ([updateIndex], best effort — the index is advisory, spec D7, and
     *    a failed write must not turn a completed move into a failure).
     *
     * Per SKIP the legacy file is untouched and the decline is recorded with
     * [currentVersionCode]. A marker-write failure is swallowed on either
     * path: a move that happened stays moved (the next prompt resolves it
     * as already-shared) and a decline that was not recorded simply
     * re-prompts.
     */
    fun execute(
        plan: MigrationPlan,
        decisions: Map<String, MigrationChoice>,
        currentVersionCode: Long,
        recordMoved: (legacyPath: String) -> Unit,
        recordDeclined: (legacyPath: String, versionCode: Long) -> Unit,
        copyToShared: (LegacyMigrationCandidate) -> String?,
        hashShared: (sharedFile: String) -> String?,
        deleteShared: (sharedFile: String) -> Unit,
        deleteLegacy: (File) -> Boolean,
        updateIndex: (LegacyMigrationCandidate, GgufHeader?) -> Unit
    ): List<MigrationOutcome> {
        val outcomes = mutableListOf<MigrationOutcome>()
        for (candidate in plan.candidates) {
            val choice = decisions[candidate.file.absolutePath] ?: continue
            val path = candidate.file.absolutePath
            when (choice) {
                MigrationChoice.SKIP -> {
                    runCatching { recordDeclined(path, currentVersionCode) }
                    outcomes += MigrationOutcome.Declined(candidate)
                }
                MigrationChoice.MOVE -> {
                    if (!SharedGgufIndex.isValidSha256(candidate.sha256)) {
                        outcomes += MigrationOutcome.Failed(
                            candidate,
                            "Could not compute SHA-256 for the legacy file; the original was kept."
                        )
                        continue
                    }
                    if (candidate.alreadyInSharedFolder) {
                        runCatching { recordMoved(path) }
                        outcomes += MigrationOutcome.SkippedAlreadyShared(candidate)
                        continue
                    }
                    val sharedFile = runCatching { copyToShared(candidate) }.getOrNull()
                    if (sharedFile == null) {
                        outcomes += MigrationOutcome.Failed(
                            candidate,
                            "Copy to the shared folder failed; the original was kept."
                        )
                        continue
                    }
                    val copiedHash = runCatching { hashShared(sharedFile) }.getOrNull()
                        ?.lowercase()?.takeIf { SharedGgufIndex.isValidSha256(it) }
                    if (copiedHash != candidate.sha256.lowercase()) {
                        runCatching { deleteShared(sharedFile) }
                        outcomes += MigrationOutcome.Failed(
                            candidate,
                            "The copied file failed verification and was removed; the original was kept."
                        )
                        continue
                    }
                    val deleted = runCatching { deleteLegacy(candidate.file) }.getOrDefault(false)
                    if (!deleted) {
                        outcomes += MigrationOutcome.Failed(
                            candidate,
                            "The copy was verified but the original could not be deleted; " +
                                "the model now exists in both places and will be offered again."
                        )
                        continue
                    }
                    runCatching { recordMoved(path) }
                    runCatching { updateIndex(candidate, plan.headers[path]) }
                    outcomes += MigrationOutcome.Moved(candidate, sharedFile)
                }
            }
        }
        return outcomes
    }
}

/**
 * The migration shell (spec §9): binds [SharedGgufMigrationLogic] to the
 * real legacy dir, the SAF shared folder, and the marker file.
 *
 * The Android-dependent seams are constructor lambdas so the orchestration —
 * copy → verify → delete → index, per-model isolation, marker rules — is
 * unit-testable on plain JVM with fakes. Production code uses [create],
 * which wires the real [SharedGgufStore] / `ContentResolver` seams.
 * No Compose or Activity code lives here: the UI presents the plan from
 * [pendingPlan] and feeds the answers back through [decide]/[execute].
 */
class SharedGgufMigration internal constructor(
    private val legacyDir: File,
    private val markersDir: File,
    private val currentVersionCode: Long,
    private val sharedSha256s: () -> Set<String>,
    private val hashFile: (File) -> String?,
    private val parseHeader: (File) -> GgufHeader?,
    private val copyToShared: (LegacyMigrationCandidate) -> String?,
    private val hashShared: (String) -> String?,
    private val deleteShared: (String) -> Unit,
    private val deleteLegacy: (File) -> Boolean,
    private val updateIndex: (LegacyMigrationCandidate, GgufHeader?) -> Unit
) {
    /** Every legacy model, whether or not it still needs a prompt. */
    fun buildPlan(): MigrationPlan =
        SharedGgufMigrationLogic.buildPlan(legacyDir, sharedSha256s(), hashFile, parseHeader)

    /** The recorded moved/declined markers (empty when none). */
    fun markers(): MigrationMarkers = SharedGgufMigrationMarkers.load(markersDir)

    /**
     * The plan the UI should prompt for: legacy models that still need a
     * prompt — moved models never, declined models only after an app update
     * ([SharedGgufMigrationLogic.needsPrompt]). Empty when there is nothing
     * to migrate or nothing left to ask about.
     */
    fun pendingPlan(): MigrationPlan {
        val markers = markers()
        val plan = buildPlan()
        return plan.copy(
            candidates = plan.candidates.filter {
                SharedGgufMigrationLogic.needsPrompt(it, markers, currentVersionCode)
            }
        )
    }

    /** Resolves prompt answers to one decision per model (see [SharedGgufMigrationLogic.decide]). */
    fun decide(
        plan: MigrationPlan,
        choices: Map<String, MigrationChoice>,
        moveAll: Boolean
    ): Map<String, MigrationChoice> = SharedGgufMigrationLogic.decide(plan, choices, moveAll)

    /**
     * Runs a decided plan on [Dispatchers.IO] (copies are 0.6–1.9 GB).
     * Returns one outcome per decided model, in plan order; undecided
     * models are untouched. A declined model keeps working from its legacy
     * file — no code path here deletes or moves it.
     */
    suspend fun execute(
        plan: MigrationPlan,
        decisions: Map<String, MigrationChoice>
    ): List<MigrationOutcome> = withContext(Dispatchers.IO) {
        SharedGgufMigrationLogic.execute(
            plan = plan,
            decisions = decisions,
            currentVersionCode = currentVersionCode,
            recordMoved = { path ->
                runCatching {
                    SharedGgufMigrationMarkers.recordMoved(markersDir, path, currentVersionCode)
                }
            },
            recordDeclined = { path, version ->
                runCatching {
                    SharedGgufMigrationMarkers.recordDeclined(markersDir, path, version)
                }
            },
            copyToShared = copyToShared,
            hashShared = hashShared,
            deleteShared = deleteShared,
            deleteLegacy = deleteLegacy,
            updateIndex = updateIndex
        )
    }

    companion object {
        /**
         * Production wiring: the legacy dir is `noBackupFilesDir/models`
         * (the [GgufModelStore] location), markers live in
         * `noBackupFilesDir`, the shared hashes come from the Piece 1 scan,
         * and the index entry is written through the Piece 2 write-back
         * ([SharedGgufLoaderLogic.withVerifiedEntry], `added_by` = this
         * app's package, `verified_at` = now) via [SharedGgufStore.writeIndex].
         */
        fun create(context: Context, store: SharedGgufStore): SharedGgufMigration {
            val appContext = context.applicationContext
            val packageInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }
            return SharedGgufMigration(
                legacyDir = File(appContext.noBackupFilesDir, LEGACY_GGUF_MODELS_DIR_NAME),
                markersDir = appContext.noBackupFilesDir,
                currentVersionCode = versionCode,
                sharedSha256s = {
                    store.scan()
                        .mapNotNull { info ->
                            info.sha256.lowercase()
                                .takeIf { SharedGgufIndex.isValidSha256(it) }
                        }
                        .toSet()
                },
                hashFile = { file ->
                    runCatching { file.inputStream().use { SharedGgufLoader.sha256OfStream(it) } }
                        .getOrNull()
                },
                parseHeader = { file ->
                    runCatching { file.inputStream().use { GgufHeaderParser.parse(it) } }.getOrNull()
                },
                copyToShared = { candidate -> copyLegacyToShared(appContext, store, candidate) },
                hashShared = { sharedName ->
                    store.enumerate().firstOrNull { it.name == sharedName }?.let { file ->
                        SharedGgufLoader.sha256OfUri(appContext, file.uri)
                    }
                },
                deleteShared = { sharedName ->
                    runCatching {
                        store.enumerate().firstOrNull { it.name == sharedName }
                            ?.documentFile?.delete()
                    }
                },
                deleteLegacy = { file -> file.delete() },
                updateIndex = { candidate, header ->
                    updateIndexForMigrated(appContext, store, candidate, header)
                }
            )
        }

        /**
         * Copies a legacy file into the shared folder (SAF only, spec D3).
         * Returns the shared filename, or null when the folder is missing,
         * the file cannot be created, or the copy fails (a partial target is
         * deleted). A same-named file already in the folder is never
         * overwritten blindly: the same hash returns the existing name (the
         * plan's already-shared path should have caught it first); a
         * different hash refuses the copy.
         */
        private fun copyLegacyToShared(
            context: Context,
            store: SharedGgufStore,
            candidate: LegacyMigrationCandidate
        ): String? {
            val folder = store.storeFolder() ?: return null
            val existing = folder.findFile(candidate.file.name)
            if (existing != null && existing.isFile) {
                val existingHash = SharedGgufLoader.sha256OfUri(context, existing.uri)?.lowercase()
                return if (existingHash == candidate.sha256.lowercase()) candidate.file.name else null
            }
            val target = runCatching {
                folder.createFile("application/octet-stream", candidate.file.name)
            }.getOrNull() ?: return null
            val copied = runCatching {
                context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                    candidate.file.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
                } ?: return@runCatching false
                true
            }.getOrDefault(false)
            if (!copied) {
                runCatching { target.delete() }
                return null
            }
            return target.name ?: candidate.file.name
        }

        /**
         * Adds/refreshes the migrated model's index entry (spec §9/§7):
         * `added_by` = this app's package, `verified_at` = now (the copy was
         * hash-verified before the original was deleted). Best effort — the
         * index is advisory (spec D7); a failed write never un-moves a model.
         */
        private fun updateIndexForMigrated(
            context: Context,
            store: SharedGgufStore,
            candidate: LegacyMigrationCandidate,
            header: GgufHeader?
        ) {
            val info = SharedModelInfo(
                file = candidate.file.name,
                name = header?.name?.ifBlank { null } ?: candidate.name,
                arch = header?.arch ?: "unknown",
                quant = header?.quant?.takeIf { it != "unknown" } ?: "unknown",
                paramsB = header?.paramsB ?: 0.0,
                paramsSource = if (header != null) "header" else "catalog",
                bytes = candidate.bytes,
                sha256 = candidate.sha256,
                verified = true,
                source = if (header != null) SharedModelSource.BOTH else SharedModelSource.INDEX,
                recognized = header != null
            )
            val now = Instant.now().toString()
            val updated = SharedGgufLoaderLogic.withVerifiedEntry(
                store.readIndex(), info, candidate.sha256, now, context.packageName,
                addedBy = context.packageName
            )
            runCatching { store.writeIndex(updated) }
        }
    }
}
