// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

/**
 * Grant persistence for the shared GGUF store (spec §10, D2/D3/D10/D11).
 *
 * The app has no SharedPreferences/DataStore usage; its settings pattern is a
 * plain file under `noBackupFilesDir` ([com.huntingdog.ui.UiPreferences]).
 * This store follows that pattern: one file holding the persisted SAF tree URI
 * string plus, since D10, the `.Sovereign_GGUFs` folder's document ID —
 * written atomically (temp + rename, spec D7 style).
 *
 * File format (two lines, both optional after the first):
 * - line 1: the persisted tree URI (`content://…/tree/…`)
 * - line 2: the shared folder's document ID (e.g.
 *   `primary:Documents/.Sovereign_GGUFs`), stored at setup so the folder
 *   resolves by ID and survives a rename (spec D10).
 *
 * Backward compatible: a one-line file written before D10 decodes with a
 * null folder document ID, and the folder is re-adopted by name on next
 * resolve. Only a `content://` tree URI is ever stored: [decode] rejects
 * blank text, non-`content://` strings, and anything after the first two
 * lines, so a corrupt or hand-edited file degrades to "no grant" instead of
 * a bogus URI. Losing the grant (revoked, or app data cleared) is reported by
 * [SharedGgufStoreLogic.isGrantLost] — or recovered by grant-recovery
 * (spec D11) — never silently worked around: there is no private-fallback
 * path anywhere in this module (spec §10).
 *
 * Pure JVM: no Android imports, so [encode]/[decode]/[load]/[save]/[clear]
 * are unit-testable with a plain temp directory.
 */
object SharedGgufGrantStore {
    const val FILE_NAME = "shared_gguf_grant.txt"

    /**
     * The persisted grant: the tree URI the OS holds, plus the shared
     * folder's document ID when it has been stored (null on pre-D10 files
     * and before the first folder resolve).
     */
    data class StoredGrant(val treeUri: String, val folderDocumentId: String? = null)

    /** Encodes a grant as one or two lines; a null grant encodes to empty. */
    fun encode(grant: StoredGrant?): String {
        if (grant == null) return ""
        val treeUri = grant.treeUri.trim()
        if (treeUri.isEmpty()) return ""
        val folderId = grant.folderDocumentId?.trim().orEmpty()
        return if (folderId.isEmpty()) treeUri else "$treeUri\n$folderId"
    }

    /**
     * Decodes a grant: the first non-blank line must be a `content://` tree
     * URI; the second non-blank line, when present, must be a valid folder
     * document ID. Anything else decodes to null — no grant. A one-line
     * file (pre-D10) decodes with a null folder document ID.
     */
    fun decode(text: String?): StoredGrant? {
        val lines = text?.lineSequence()?.map { it.trim() }?.filter { it.isNotBlank() }?.toList()
            ?: return null
        val treeUri = lines.firstOrNull() ?: return null
        if (!SharedGgufStoreLogic.isTreeUriString(treeUri)) return null
        val folderId = lines.getOrNull(1)?.takeIf { isValidFolderDocumentId(it) }
        return StoredGrant(treeUri = treeUri, folderDocumentId = folderId)
    }

    /**
     * A folder document ID is a single non-blank line with no whitespace:
     * `primary:Documents/.Sovereign_GGUFs`. Anything with a space, tab, or
     * control character is not a document ID the provider could have issued.
     */
    fun isValidFolderDocumentId(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return value.none { it.isWhitespace() || it < ' ' }
    }

    /** Reads the stored grant, or null when there is none / it is unreadable. */
    fun load(directory: java.io.File): StoredGrant? = try {
        val file = java.io.File(directory, FILE_NAME)
        if (!file.isFile) null else decode(file.readText(Charsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    /** Atomically persists the grant (temp file + rename). */
    fun save(directory: java.io.File, grant: StoredGrant) {
        val target = java.io.File(directory, FILE_NAME)
        val temp = java.io.File(directory, "$FILE_NAME.tmp")
        temp.writeText(encode(grant), Charsets.UTF_8)
        val moved = try {
            java.nio.file.Files.move(
                temp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: Exception) {
            temp.renameTo(target)
        }
        if (!moved) temp.delete()
    }

    /** Forgets the stored grant (does not revoke the OS permission itself). */
    fun clear(directory: java.io.File) {
        java.io.File(directory, FILE_NAME).delete()
        java.io.File(directory, "$FILE_NAME.tmp").delete()
    }
}
