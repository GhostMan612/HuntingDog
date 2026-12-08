// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant

/** `models.json` filename inside the shared folder (spec §3/§4). */
const val SHARED_GGUF_INDEX_FILENAME = "models.json"

/**
 * Canonical folder URI for `DocumentsContract.EXTRA_INITIAL_URI` (spec D9):
 * `Documents/.Sovereign_GGUFs` as a document URI under the external-storage
 * provider. Display hint only — it grants nothing and does not force the
 * pick. Device leg T1 confirms the exact URI and the not-yet-created-folder
 * case; if T1 corrects this string, change it here and nowhere else.
 */
const val CANONICAL_GGUF_FOLDER_INITIAL_URI =
    "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F.Sovereign_GGUFs"

/** One `*.gguf` file enumerated under the shared folder. */
data class SharedGgufFile(
    val name: String, // bare filename, never a path
    val sizeBytes: Long,
    val uri: Uri,
    val documentFile: DocumentFile
)

/**
 * A folder node the pure store logic can walk, without touching Android.
 * [DocumentFileNode] adapts a real [DocumentFile]; unit tests supply fakes.
 * The SAF tree is the only source of nodes — never a `java.io.File` path into
 * shared storage (spec D3: SAF only).
 */
interface SharedGgufNode {
    val name: String?
    val isDirectory: Boolean
    val length: Long
    fun findChild(name: String): SharedGgufNode?
    fun createDirectory(name: String): SharedGgufNode?
    fun listChildren(): List<SharedGgufNode>
}

/** [SharedGgufNode] backed by a real [DocumentFile]. */
internal class DocumentFileNode(val file: DocumentFile) : SharedGgufNode {
    override val name: String? get() = file.name
    override val isDirectory: Boolean get() = file.isDirectory
    override val length: Long get() = file.length()
    override fun findChild(name: String): SharedGgufNode? =
        file.findFile(name)?.let { DocumentFileNode(it) }

    override fun createDirectory(name: String): SharedGgufNode? =
        file.createDirectory(name)?.let { DocumentFileNode(it) }

    override fun listChildren(): List<SharedGgufNode> =
        file.listFiles().map { DocumentFileNode(it) }
}

/** Outcome of resolving the shared folder under a picked parent (spec D2). */
data class AdoptOrCreateResult(
    val folder: SharedGgufNode?,
    /** True when an existing folder was adopted; false when one was created. */
    val adopted: Boolean
)

/**
 * Pure, JVM-testable core of the SAF store (spec §2 D1–D3, §5, §10).
 *
 * Everything here works on [SharedGgufNode], plain strings, and lambdas — no
 * Android imports — so unit tests exercise it with fake trees. The Android
 * shell is [SharedGgufStore]; it only adapts [DocumentFile]/[Context] into
 * this logic and back. No loader, migration, downloader, or UI code lives
 * here, and there is no app-private fallback anywhere in this module: every
 * path that needs the shared folder returns empty/null when the folder or the
 * grant is missing, so the caller re-prompts (spec §10).
 */
object SharedGgufStoreLogic {

    /**
     * SPEC D6 spec value: a download needs 2× the model size free (cache
     * temp + copy into the shared folder). Do NOT change this number in a
     * PR — it is Glenn's value. The 2× rule is decided by
     * [HardwareTierAdvisor.hasHeadroom]; [checkDownloadSpace] only adds
     * the needed/available numbers for the block message.
     */
    const val DOWNLOAD_SPACE_MULTIPLIER = 2L

    /** A stored tree URI must be a non-blank `content://` URI. */
    fun isTreeUriString(value: String?): Boolean =
        !value.isNullOrBlank() && value.trim().startsWith("content://")

    /** True when a stored grant is still held (the stored URI is persisted). */
    fun hasGrant(storedTreeUri: String?, persistedTreeUris: Collection<String>): Boolean =
        !storedTreeUri.isNullOrBlank() && storedTreeUri in persistedTreeUris

    /**
     * True when a tree URI is stored but the OS no longer holds the permission
     * for it (revoked by the user, or the permission died with app data).
     * False when nothing is stored — that is "never set up", not "lost".
     * A lost grant means re-prompt with the same picker flow (spec §10).
     */
    fun isGrantLost(storedTreeUri: String?, persistedTreeUris: Collection<String>): Boolean =
        !storedTreeUri.isNullOrBlank() && storedTreeUri !in persistedTreeUris

    /**
     * The canonical folder URI for `EXTRA_INITIAL_URI` (spec D9): the
     * `Documents/.Sovereign_GGUFs` document URI. A function, not a bare
     * constant read, so unit tests assert the value through the logic
     * surface and the picker contract never hard-codes the string.
     */
    fun canonicalFolderInitialUriString(): String = CANONICAL_GGUF_FOLDER_INITIAL_URI

    /**
     * The document ID of a SAF URI string — the last path segment after
     * `/document/` or `/tree/`, percent-decoded — mirroring
     * `DocumentsContract.getDocumentId`. Null when the URI has neither
     * marker or the segment is blank. Pure string work, so it is
     * unit-testable; the shell uses the real `DocumentsContract` at
     * runtime and this only for the decision logic around it.
     */
    fun documentIdOf(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        val marker = when {
            "/document/" in uriString -> "/document/"
            "/tree/" in uriString -> "/tree/"
            else -> return null
        }
        val segment = uriString.substringAfter(marker).substringBefore("/").substringBefore("?")
        if (segment.isBlank()) return null
        return percentDecode(segment)
    }

    /**
     * Builds the document URI for [documentId] under [treeUri] — mirroring
     * `DocumentsContract.buildDocumentUriUsingTree`. Null when the tree URI
     * carries no usable document ID or authority.
     */
    fun buildDocumentUriUsingTree(treeUri: String, documentId: String): String? {
        val treeId = documentIdOf(treeUri) ?: return null
        val authority = treeUri.substringAfter("://").substringBefore("/")
        if (authority.isBlank() || documentId.isBlank()) return null
        return "content://$authority/tree/${percentEncode(treeId)}/document/${percentEncode(documentId)}"
    }

    /**
     * Percent-encodes one URI path segment the way `Uri.encode` does for a
     * document ID: unreserved characters pass through, everything else is
     * `%XX` over its UTF-8 bytes.
     */
    fun percentEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                out.append(ch)
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[c shr 4])
                out.append("0123456789ABCDEF"[c and 0x0F])
            }
        }
        return out.toString()
    }

    /** Percent-decodes a URI path segment (`%XX` over UTF-8); `+` stays `+`. */
    fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hi = value[i + 1].digitToIntOrNull(16)
                val lo = value[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    bytes.add(((hi shl 4) or lo).toByte())
                    i += 3
                    continue
                }
            }
            bytes.addAll(c.toString().toByteArray(Charsets.UTF_8).toList())
            i++
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    /** Outcome of resolving the shared folder with the document-ID path tried first (spec D10). */
    data class IdResolveResult(
        val folder: SharedGgufNode?,
        /** True when an existing folder was adopted; false when one was created. */
        val adopted: Boolean,
        /** True when the folder was found by document ID (a rename survived). */
        val resolvedById: Boolean
    )

    /**
     * Rename-resilient folder resolution (spec D10): try [folderDocumentId]
     * first via [resolveById] — a stored document ID survives a rename of
     * the folder, so the models are found, not orphaned into a second empty
     * folder. A missing ID, an ID that resolves to nothing, or an ID that
     * resolves to a non-directory falls back to the name lookup +
     * adopt-or-create ([resolveStoreFolder]). A move out of the granted
     * tree changes the document ID, so it also falls back to name lookup
     * (and re-creates when absent) — the ID path covers renames, not moves.
     */
    fun resolveStoreFolderById(
        folderDocumentId: String?,
        resolveById: (String) -> SharedGgufNode?,
        parent: SharedGgufNode
    ): IdResolveResult {
        if (!folderDocumentId.isNullOrBlank()) {
            val byId = runCatching { resolveById(folderDocumentId) }.getOrNull()
            if (byId != null && byId.isDirectory) {
                return IdResolveResult(folder = byId, adopted = true, resolvedById = true)
            }
        }
        val byName = resolveStoreFolder(parent)
        return IdResolveResult(folder = byName.folder, adopted = byName.adopted, resolvedById = false)
    }

    /**
     * Grant-recovery candidate (spec D11): when the stored tree URI is gone
     * (app data cleared) but the OS still holds a persisted grant, the
     * single persisted tree URI is the grant to recover. Null when a URI is
     * still stored (nothing to recover), when no persisted tree URI exists
     * (re-prompt), or when more than one exists (ambiguous — never guess
     * which tree is the shared folder; re-prompt instead). Document URIs
     * (single-file grants) are ignored: only `/tree/` URIs count.
     */
    fun recoveryCandidate(storedTreeUri: String?, persistedTreeUris: Collection<String>): String? {
        if (!storedTreeUri.isNullOrBlank()) return null
        val trees = persistedTreeUris.filter { isTreeUriString(it) && "/tree/" in it }
        return trees.singleOrNull()
    }

    /**
     * Deletion-guard check (spec D13) for [file] against [scannedFiles]
     * (the current folder listing, disk truth):
     * - any live lease for the file → [SharedDeletionCheck.BlockedByLease]
     *   naming the leasing packages;
     * - no live lease but no other file on disk shares its sha256 →
     *   [SharedDeletionCheck.ConfirmOnlyCopy] (an unknown/empty hash cannot
     *   prove another copy exists, so it confirms too);
     * - otherwise → [SharedDeletionCheck.Allowed].
     */
    fun checkDeletion(
        index: SharedModelsIndex,
        file: String,
        sha256: String,
        scannedFiles: List<SharedModelInfo>,
        now: Instant
    ): SharedDeletionCheck {
        val live = SharedGgufIndex.liveLeasesFor(index, file, now)
        if (live.isNotEmpty()) {
            return SharedDeletionCheck.BlockedByLease(live.map { it.packageName }.distinct().sorted())
        }
        val hash = sha256.takeIf { SharedGgufIndex.isValidSha256(it) }?.lowercase()
        val otherCopy = hash != null && scannedFiles.any {
            !it.file.equals(file, ignoreCase = true) && it.sha256.equals(hash, ignoreCase = true)
        }
        return if (otherCopy) SharedDeletionCheck.Allowed else SharedDeletionCheck.ConfirmOnlyCopy
    }

    /**
     * Missing-model scan (spec D14): diffs [catalog] against the scanned
     * inventory ([scanned] is the folder listing merged with `models.json`
     * by [scan] — disk truth with index hashes). A catalog entry is
     * PRESENT when any scanned file's hash matches its pinned hash (the
     * hash verifies bytes, not the local name, so a renamed or
     * differently-cased file still counts), or when a same-name file
     * exists and nothing disproves it. Otherwise it is missing:
     * - no same-name file → [SharedMissingReason.Absent];
     * - same-name file with a different hash than the pinned one (or an
     *   unhashable file when a hash is pinned) → WrongHash;
     * - same-name file with a different size, when the catalog size is
     *   exact ([SharedCatalogEntry.exactBytes]) → WrongSize. An
     *   approximate catalog size never proves a file wrong.
     * [fit] supplies the per-entry fit info for display; it is called
     * only for entries that are actually missing.
     */
    fun missingModels(
        catalog: List<SharedCatalogEntry>,
        scanned: List<SharedModelInfo>,
        fit: (SharedCatalogEntry) -> SharedMissingFit
    ): List<SharedMissingModel> {
        fun missing(entry: SharedCatalogEntry, reason: SharedMissingReason, present: SharedModelInfo?): SharedMissingModel {
            val fitInfo = fit(entry)
            return SharedMissingModel(entry, reason, present, fitInfo.expectedRamBytes, fitInfo.fits)
        }
        return catalog.mapNotNull { entry ->
            val expectedHash = entry.expectedSha256
                ?.takeIf { SharedGgufIndex.isValidSha256(it) }?.lowercase()
            val hashMatch = expectedHash != null && scanned.any {
                SharedGgufIndex.isValidSha256(it.sha256) &&
                    it.sha256.equals(expectedHash, ignoreCase = true)
            }
            if (hashMatch) return@mapNotNull null
            val sameName = scanned.firstOrNull { it.file.equals(entry.file, ignoreCase = true) }
            if (sameName == null) return@mapNotNull missing(entry, SharedMissingReason.Absent, null)
            when {
                expectedHash != null -> missing(
                    entry,
                    SharedMissingReason.WrongHash(
                        actualSha256 = sameName.sha256.ifBlank { "unknown" },
                        expectedSha256 = expectedHash
                    ),
                    sameName
                )
                entry.exactBytes && sameName.bytes != entry.approxBytes -> missing(
                    entry,
                    SharedMissingReason.WrongSize(
                        actualBytes = sameName.bytes,
                        expectedBytes = entry.approxBytes
                    ),
                    sameName
                )
                else -> null // same name, nothing disproves it: present
            }
        }
    }

    /** Outcome of the download free-space gate (spec D6). */
    sealed interface SharedDownloadSpaceCheck {
        /** Free space is at least 2× the model size: the download may start. */
        data object Allowed : SharedDownloadSpaceCheck
        /** Free space is below 2× the model size: block, naming needed vs available. */
        data class Blocked(val neededBytes: Long, val availableBytes: Long) : SharedDownloadSpaceCheck
    }

    /**
     * Free-space gate (spec D6): the transient holds both the cache temp
     * and the copy into the shared folder, so free space must be at least
     * 2× the model size ([DOWNLOAD_SPACE_MULTIPLIER]). The decision is
     * [HardwareTierAdvisor.hasHeadroom] — the 2× rule lives there and
     * here in one place each and must move together; this only adds the
     * needed/available numbers for the block message. A non-positive
     * model size needs no space. Free space is measured on the volume
     * holding the staging temp and the shared folder (same userdata
     * partition on a normal device); the caller supplies the measurement.
     */
    fun checkDownloadSpace(freeBytes: Long, modelBytes: Long): SharedDownloadSpaceCheck {
        if (modelBytes <= 0) return SharedDownloadSpaceCheck.Allowed
        if (HardwareTierAdvisor.hasHeadroom(freeBytes, modelBytes)) {
            return SharedDownloadSpaceCheck.Allowed
        }
        val needed = if (modelBytes > Long.MAX_VALUE / DOWNLOAD_SPACE_MULTIPLIER) {
            Long.MAX_VALUE
        } else {
            modelBytes * DOWNLOAD_SPACE_MULTIPLIER
        }
        return SharedDownloadSpaceCheck.Blocked(
            neededBytes = needed,
            availableBytes = freeBytes.coerceAtLeast(0)
        )
    }

    /**
     * A `*.gguf` filename: a bare filename (no `/` or `\`) with a `.gguf`
     * extension (case-insensitive) and a non-empty stem. A file literally
     * named `.gguf` has no stem and is not a model.
     */
    fun isGgufFilename(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        if ('/' in name || '\\' in name) return false
        return name.length > ".gguf".length && name.endsWith(".gguf", ignoreCase = true)
    }

    /** The model files among a folder's children: files only, `*.gguf` only. */
    fun filterGgufFiles(children: List<SharedGgufNode>): List<SharedGgufNode> =
        children.filter { !it.isDirectory && isGgufFilename(it.name) }

    /**
     * Adopt-or-create (spec D2): the folder name is exact and case-sensitive
     * ([SHARED_GGUF_FOLDER_NAME]). An existing *directory* with that name is
     * adopted — never duplicated. A missing folder is created exactly once.
     * A same-named *file* is neither adopted nor overwritten: the result is
     * null, and the caller must surface the conflict instead of guessing.
     * A failed create also yields null.
     */
    fun resolveStoreFolder(parent: SharedGgufNode): AdoptOrCreateResult {
        val existing = parent.findChild(SHARED_GGUF_FOLDER_NAME)
        if (existing != null) {
            if (!existing.isDirectory) return AdoptOrCreateResult(folder = null, adopted = false)
            return AdoptOrCreateResult(folder = existing, adopted = true)
        }
        val created = parent.createDirectory(SHARED_GGUF_FOLDER_NAME)
        return AdoptOrCreateResult(folder = created, adopted = false)
    }

    /**
     * Scanner wiring (spec §5): turns enumerated nodes into [SharedModelInfo]
     * using the preserved header parser and index ([GgufHeaderParser],
     * [SharedGgufIndex]). [openStream] opens a node for header reading (null
     * when it cannot be opened); [hashFile] stream-hashes a node and returns
     * the lowercase hex SHA-256, or null when hashing is unavailable.
     *
     * Per file, in order:
     * - Parse the header. A file whose header does not parse is listed as
     *   unrecognized (`recognized = false`): never suggested, never loaded.
     * - Cross-check the index by filename first. On a filename match the
     *   index hash is used and the file counts as verified only when the
     *   index entry carries a `verified_at` timestamp (spec §8: the index
     *   marks what it has verified); the file is NOT re-hashed on this path.
     * - With no filename match, stream-hash the file ([hashFile]) and look
     *   the hash up in the index: a hash match is verified; no match leaves
     *   the hash recorded but `verified = false` — unknown to any index or
     *   catalog, it loads only after an explicit user confirmation (spec §11).
     * - Name/arch/params come from the header when it parsed, else from the
     *   index entry, else from the filename. Quant prefers the index value
     *   when the file is verified (the index keeps the precise `Q4_K_M`;
     *   the header carries only the coarse family, e.g. `Q4_K`); otherwise
     *   the header value wins as ground truth for the file on disk.
     */
    fun scan(
        children: List<SharedGgufNode>,
        index: SharedModelsIndex,
        openStream: (SharedGgufNode) -> InputStream?,
        hashFile: (SharedGgufNode) -> String?
    ): List<SharedModelInfo> {
        // Member extension: needs the SharedGgufIndex dispatch receiver in scope.
        val trusted = with(SharedGgufIndex) { index.verifiedEntries() }
        return filterGgufFiles(children).map { node ->
            val file = node.name ?: ""
            val header = runCatching {
                openStream(node)?.use { GgufHeaderParser.parse(it) }
            }.getOrNull()
            val filenameEntry = trusted.firstOrNull { it.file == file }
            var sha256 = ""
            var verified = false
            var entry: SharedModelEntry? = filenameEntry
            if (filenameEntry != null) {
                sha256 = filenameEntry.sha256
                verified = filenameEntry.verifiedAt.isNotBlank()
            } else {
                val hash = hashFile(node)?.lowercase()
                if (hash != null && SharedGgufIndex.isValidSha256(hash)) {
                    sha256 = hash
                    entry = trusted.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }
                    verified = entry != null
                }
            }
            val name = header?.name?.ifBlank { null }
                ?: entry?.name?.ifBlank { null }
                ?: file.substringBeforeLast('.', file).ifBlank { file }
            val indexQuant = entry?.quant?.ifBlank { null }
            val quant = when {
                verified && indexQuant != null -> indexQuant
                header != null && header.quant != "unknown" -> header.quant
                indexQuant != null -> indexQuant
                else -> "unknown"
            }
            val paramsB = if (header != null && header.paramsB > 0) header.paramsB else entry?.paramsB ?: 0.0
            SharedModelInfo(
                file = file,
                name = name,
                arch = header?.arch ?: "unknown",
                quant = quant,
                paramsB = paramsB,
                paramsSource = if (header != null && header.paramsB > 0) "header" else "catalog",
                bytes = node.length,
                sha256 = sha256,
                verified = verified,
                source = when {
                    header != null && entry != null -> SharedModelSource.BOTH
                    entry != null -> SharedModelSource.INDEX
                    // Neither header nor index entry: the header was the attempted
                    // source (unrecognized file); the listing itself is the rest.
                    else -> SharedModelSource.HEADER
                },
                recognized = header != null
            )
        }
    }
}

/**
 * Android shell around [SharedGgufStoreLogic]: SAF only (spec D3).
 *
 * Lifecycle (spec §10): the UI launches the system folder picker
 * (`ACTION_OPEN_DOCUMENT_TREE`, with `FLAG_GRANT_READ_URI_PERMISSION`,
 * `FLAG_GRANT_WRITE_URI_PERMISSION`, `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`
 * and `FLAG_GRANT_PREFIX_URI_PERMISSION`), then calls [adoptOrCreateStore]
 * with the picked parent tree URI. That persists the grant
 * (`takePersistableUriPermission`, read + write) and adopts or creates
 * `.Sovereign_GGUFs` inside it. Canonical parent is Documents, fallback
 * Download — that wording belongs in the onboarding copy, not here; any
 * picked parent is accepted.
 *
 * If [grantLost] is true the UI re-prompts with the same flow. Nothing here
 * ever falls back to an app-private download.
 *
 * This class needs a [Context]/[ContentResolver] and is therefore NOT
 * unit-testable on plain JVM; the decision logic it delegates to is, in
 * [SharedGgufStoreLogic]. Device tests cover this shell (fd load, grant loss).
 */
class SharedGgufStore(private val context: Context) {

    /** The stored grant (tree URI + folder document ID), or null when never set up. */
    val storedGrant: SharedGgufGrantStore.StoredGrant?
        get() = SharedGgufGrantStore.load(context.noBackupFilesDir)

    /** The stored tree URI string, or null when no grant was ever stored. */
    val storedTreeUri: String?
        get() = storedGrant?.treeUri

    /** The stored `.Sovereign_GGUFs` folder document ID (spec D10), or null when never stored. */
    val storedFolderDocumentId: String?
        get() = storedGrant?.folderDocumentId

    /** Tree URIs the OS still holds a persistable permission for. */
    fun persistedTreeUris(): List<String> =
        context.contentResolver.persistedUriPermissions.map { it.uri.toString() }

    /** True when a grant is stored and the OS still holds it. */
    fun hasGrant(): Boolean =
        SharedGgufStoreLogic.hasGrant(storedTreeUri, persistedTreeUris())

    /** True when a grant is stored but the OS no longer holds it: re-prompt. */
    fun grantLost(): Boolean =
        SharedGgufStoreLogic.isGrantLost(storedTreeUri, persistedTreeUris())

    /**
     * Grant-recovery on startup (spec D11): when the stored tree URI is
     * gone (app data cleared) but the OS still lists exactly one persisted
     * tree grant, adopt it instead of re-prompting. Returns true when a
     * grant was recovered (or is already held); false when there is nothing
     * to recover — the caller re-prompts. Never guesses among several
     * persisted grants; never falls back to an app-private download.
     */
    fun recoverGrant(): Boolean {
        if (storedTreeUri != null) return hasGrant()
        val candidate = SharedGgufStoreLogic.recoveryCandidate(storedTreeUri, persistedTreeUris())
            ?: return false
        val treeUri = Uri.parse(candidate)
        val exists = runCatching {
            DocumentFile.fromTreeUri(context, treeUri)?.exists() == true
        }.getOrDefault(false)
        if (!exists) return false
        runCatching { adoptGrant(treeUri) }.getOrElse { return false }
        return true
    }

    /**
     * Persists the grant for [treeUri] (read + write) and stores the URI
     * string. A new tree URI clears any stored folder document ID — it
     * belonged to the old tree and is re-derived on the next folder
     * resolve. Throws [SecurityException] when the URI was not granted with
     * the persistable flag — that is a caller bug in the picker intent.
     */
    fun adoptGrant(treeUri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        SharedGgufGrantStore.save(
            context.noBackupFilesDir,
            SharedGgufGrantStore.StoredGrant(treeUri.toString(), folderDocumentId = null)
        )
    }

    /** Remembers the resolved folder's document ID for rename-resilient lookup (spec D10). */
    private fun saveFolderDocumentId(documentId: String) {
        val grant = storedGrant ?: return
        if (!SharedGgufGrantStore.isValidFolderDocumentId(documentId)) return
        SharedGgufGrantStore.save(
            context.noBackupFilesDir,
            grant.copy(folderDocumentId = documentId)
        )
    }

    /** Forgets the stored grant and releases the OS permission (best effort). */
    fun clearGrant() {
        val stored = storedTreeUri
        SharedGgufGrantStore.clear(context.noBackupFilesDir)
        if (stored != null) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(stored),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
    }

    /** The picked parent folder, or null when there is no grant / it is gone. */
    fun parentFolder(): DocumentFile? {
        val uri = storedTreeUri?.let { Uri.parse(it) } ?: return null
        return DocumentFile.fromTreeUri(context, uri)?.takeIf { it.exists() }
    }

    /**
     * The adopted `.Sovereign_GGUFs` folder, or null when absent / no grant.
     * Resolves by the stored folder document ID first (spec D10): a rename
     * of the folder does not orphan the models. Falls back to name lookup
     * and adopts the found folder's document ID for next time; a move out
     * of the granted tree falls back the same way and re-creates when the
     * folder is absent under this parent.
     */
    fun storeFolder(): DocumentFile? {
        val treeUri = storedTreeUri?.let { Uri.parse(it) } ?: return null
        val parent = DocumentFile.fromTreeUri(context, treeUri)?.takeIf { it.exists() } ?: return null
        val folderId = storedFolderDocumentId
        if (folderId != null) {
            val byId = runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, folderId)
                DocumentFile.fromSingleUri(context, docUri)?.takeIf { it.exists() && it.isDirectory }
            }.getOrNull()
            if (byId != null) return byId
        }
        val byName = parent.findFile(SHARED_GGUF_FOLDER_NAME)
            ?.takeIf { it.isDirectory && it.exists() } ?: return null
        runCatching { DocumentsContract.getDocumentId(byName.uri) }.getOrNull()
            ?.let { saveFolderDocumentId(it) }
        return byName
    }

    /**
     * Persists the grant for [parentTreeUri] and adopts or creates
     * `.Sovereign_GGUFs` inside it (spec D2). Returns the folder, or null
     * when a same-named file blocks the folder or creation fails. The
     * resolved folder's document ID is stored for rename-resilient lookup
     * (spec D10).
     */
    fun adoptOrCreateStore(parentTreeUri: Uri): DocumentFile? {
        adoptGrant(parentTreeUri)
        val parent = DocumentFile.fromTreeUri(context, parentTreeUri) ?: return null
        val result = SharedGgufStoreLogic.resolveStoreFolder(DocumentFileNode(parent))
        val folder = (result.folder as? DocumentFileNode)?.file ?: return null
        runCatching { DocumentsContract.getDocumentId(folder.uri) }.getOrNull()
            ?.let { saveFolderDocumentId(it) }
        return folder
    }

    /** Every `*.gguf` file in the shared folder (empty when no folder/grant). */
    fun enumerate(): List<SharedGgufFile> {
        val folder = storeFolder() ?: return emptyList()
        return SharedGgufStoreLogic.filterGgufFiles(DocumentFileNode(folder).listChildren())
            .mapNotNull { node ->
                val documentFile = (node as? DocumentFileNode)?.file ?: return@mapNotNull null
                val name = documentFile.name ?: return@mapNotNull null
                SharedGgufFile(
                    name = name,
                    sizeBytes = documentFile.length(),
                    uri = documentFile.uri,
                    documentFile = documentFile
                )
            }
    }

    /**
     * Stream SHA-256 of one enumerated shared file (Part C: the verifier
     * re-hashes every file, including index-trusted ones — the scanner's
     * filename-match path does not). Null when the file cannot be read.
     */
    fun hashSharedFile(file: SharedGgufFile): String? = sha256Of(file.uri)

    /**
     * Copies a verified cache file into the shared folder (Part D, spec
     * D6 copy-in). The copy happens only after the hash verified, so the
     * shared folder never receives an unverified file. Returns false when
     * the folder/grant is missing, the temp file is missing, a file with
     * that name already exists (the downloader's dedupe/collision
     * decision must have run first — this is the last guard, never a
     * silent overwrite), or the copy fails; a failed copy deletes any
     * partial shared file it created.
     */
    fun copyIntoSharedFolder(tempFile: File, filename: String): Boolean {
        val folder = storeFolder() ?: return false
        if (!tempFile.isFile) return false
        if (folder.findFile(filename) != null) return false
        val created = runCatching {
            folder.createFile("application/octet-stream", filename)
        }.getOrNull() ?: return false
        val copied = runCatching {
            context.contentResolver.openOutputStream(created.uri, "wt")?.use { out ->
                tempFile.inputStream().use { it.copyTo(out) }
            } != null
        }.getOrDefault(false)
        if (!copied) {
            runCatching { created.delete() }
            return false
        }
        return true
    }

    /** The shared folder's `models.json`, or an empty index when absent/unreadable. */
    fun readIndex(): SharedModelsIndex {
        val folder = storeFolder()?.let { DocumentFileNode(it) } ?: return SharedModelsIndex()
        val indexNode = folder.findChild(SHARED_GGUF_INDEX_FILENAME) ?: return SharedModelsIndex()
        if (indexNode.isDirectory) return SharedModelsIndex()
        val documentFile = (indexNode as? DocumentFileNode)?.file ?: return SharedModelsIndex()
        val text = runCatching {
            context.contentResolver.openInputStream(documentFile.uri)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return SharedModelsIndex()
        return SharedGgufIndex.parse(text)
    }

    /**
     * Atomically replaces the shared folder's `models.json` with [index]
     * (temp file + rename, spec D7). Best effort: failures are swallowed —
     * the index is advisory (spec D7) and must never block a verified load
     * or a completed move. No-op when there is no folder or grant. The
     * loader's verification write-back and the migration's entry write share
     * this one implementation instead of duplicating the SAF write.
     *
     * Single-writer convention (spec D12): this is the ONLY index-write
     * funnel in the app. The app that downloads a model writes its entry;
     * other apps merge on read. Every writer re-reads the index immediately
     * before writing, so the last-writer-wins window is as small as SAF
     * allows — there is no cross-process lock in the SAF API. A lost entry
     * is metadata, never a lost model: [rebuildIndex] restores it from
     * disk truth.
     */
    fun writeIndex(index: SharedModelsIndex) {
        val folder = storeFolder() ?: return
        runCatching {
            val tmp = folder.createFile("application/json", "$SHARED_GGUF_INDEX_FILENAME.tmp")
                ?: return
            context.contentResolver.openOutputStream(tmp.uri, "wt")?.use {
                it.write(SharedGgufIndex.encode(index).toByteArray(Charsets.UTF_8))
            } ?: run {
                tmp.delete()
                return
            }
            folder.findFile(SHARED_GGUF_INDEX_FILENAME)?.delete()
            if (!tmp.renameTo(SHARED_GGUF_INDEX_FILENAME)) tmp.delete()
        }
    }

    /**
     * Rescan-rebuild (spec D12): rebuilds `models.json` from [scanned]
     * (disk truth) via [SharedGgufIndex.rebuildFromScan] and writes it back
     * only when the models or leases actually changed — a no-op rebuild
     * never touches the file, so a routine rescan creates no cross-app
     * write traffic. Returns the rebuilt index (or the stored one when
     * there is no folder/grant). Callers pass the scan they already have;
     * this never re-scans (hashing multi-GB files twice would be wasteful).
     */
    fun rebuildIndex(scanned: List<SharedModelInfo>): SharedModelsIndex {
        val existing = readIndex()
        val rebuilt = SharedGgufIndex.rebuildFromScan(
            existing, scanned, context.packageName, Instant.now()
        )
        if (rebuilt.models != existing.models || rebuilt.leases != existing.leases) {
            runCatching { writeIndex(rebuilt) }
        }
        return rebuilt
    }

    /**
     * Deletion-guard check (spec D13) for [info] against [scanned] (the
     * current folder listing): live leases block silent deletion, a sole
     * copy needs explicit confirmation, anything else is free to delete.
     * Pure decision — it deletes nothing; the UI shows the prompt the
     * returned check requires and only then calls [deleteSharedFile].
     */
    fun checkSharedDeletion(info: SharedModelInfo, scanned: List<SharedModelInfo>): SharedDeletionCheck =
        SharedGgufStoreLogic.checkDeletion(readIndex(), info.file, info.sha256, scanned, Instant.now())

    /**
     * Deletes a shared model file (spec D13): removes the file, its index
     * entry, and its leases (live or stale — the file is gone, so a lease
     * for it is moot and must not haunt a later same-name download).
     * Also the Part C verifier's [Delete file] action.
     * Callers MUST honour [checkSharedDeletion] first and show the prompt
     * it requires — this deletes unconditionally once called. Returns true
     * when the file itself was deleted. The index write is best effort
     * (advisory, spec D7) and never turns a successful delete into a
     * failure.
     */
    fun deleteSharedFile(name: String): Boolean {
        val folder = storeFolder() ?: return false
        val target = folder.findFile(name)?.takeIf { it.isFile } ?: return false
        val deleted = target.delete()
        if (deleted) {
            val index = readIndex()
            val keptModels = index.models.filterNot { it.file.equals(name, ignoreCase = true) }
            val keptLeases = SharedGgufIndex.withoutLeasesFor(index, name).leases
            if (keptModels.size != index.models.size || keptLeases.size != index.leases.size) {
                val updated = index.copy(
                    models = keptModels,
                    leases = keptLeases,
                    updatedAt = Instant.now().toString(),
                    updatedBy = context.packageName
                )
                runCatching { writeIndex(updated) }
            }
        }
        return deleted
    }

    /**
     * Full scan (spec §5): enumerate, parse headers, cross-check the index.
     * Files whose index entry is missing are stream-hashed; hashing a 1–2 GB
     * file on first scan is acceptable (spec §5) and happens at most once per
     * file per scan. Empty when there is no folder or no grant. No loader
     * code: files are only read, never opened for native load.
     */
    fun scan(): List<SharedModelInfo> {
        val folderNode = storeFolder()?.let { DocumentFileNode(it) } ?: return emptyList()
        return SharedGgufStoreLogic.scan(
            children = folderNode.listChildren(),
            index = readIndex(),
            openStream = { node ->
                (node as? DocumentFileNode)?.let {
                    runCatching { context.contentResolver.openInputStream(it.file.uri) }.getOrNull()
                }
            },
            hashFile = { node ->
                (node as? DocumentFileNode)?.let { sha256Of(it.file.uri) }
            }
        )
    }

    private fun sha256Of(uri: Uri): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        } ?: return@runCatching null
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }.getOrNull()
}
