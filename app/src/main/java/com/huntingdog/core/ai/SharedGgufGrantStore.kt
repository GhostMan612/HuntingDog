// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

/**
 * Grant persistence for the shared GGUF store (spec §10, D2/D3).
 *
 * The app has no SharedPreferences/DataStore usage; its settings pattern is a
 * plain file under `noBackupFilesDir` ([com.huntingdog.ui.UiPreferences]).
 * This store follows that pattern: one file holding the persisted SAF tree URI
 * string, written atomically (temp + rename, spec D7 style).
 *
 * Only a `content://` tree URI is ever stored: [decode] rejects blank text,
 * non-`content://` strings, and anything after the first line, so a corrupt or
 * hand-edited file degrades to "no grant" instead of a bogus URI. Losing the
 * grant (revoked, or app data cleared) is reported by
 * [SharedGgufStoreLogic.isGrantLost], never silently worked around — there is
 * no private-fallback path anywhere in this module (spec §10).
 *
 * Pure JVM: no Android imports, so [encode]/[decode]/[load]/[save]/[clear]
 * are unit-testable with a plain temp directory.
 */
object SharedGgufGrantStore {
    const val FILE_NAME = "shared_gguf_grant.txt"

    /** Encodes the stored tree URI as one line; null/blank encodes to empty. */
    fun encode(treeUri: String?): String = treeUri?.trim().orEmpty()

    /**
     * Decodes the stored tree URI: the first non-blank line, only when it is a
     * `content://` URI. Anything else (blank, garbage, a non-content scheme)
     * decodes to null — no grant.
     */
    fun decode(text: String?): String? {
        val line = text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        return line.takeIf { SharedGgufStoreLogic.isTreeUriString(it) }
    }

    /** Reads the stored tree URI, or null when there is none / it is unreadable. */
    fun load(directory: java.io.File): String? = try {
        val file = java.io.File(directory, FILE_NAME)
        if (!file.isFile) null else decode(file.readText(Charsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    /** Atomically persists the tree URI (temp file + rename). */
    fun save(directory: java.io.File, treeUri: String) {
        val target = java.io.File(directory, FILE_NAME)
        val temp = java.io.File(directory, "$FILE_NAME.tmp")
        temp.writeText(encode(treeUri), Charsets.UTF_8)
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

    /** Forgets the stored tree URI (does not revoke the OS permission itself). */
    fun clear(directory: java.io.File) {
        java.io.File(directory, FILE_NAME).delete()
        java.io.File(directory, "$FILE_NAME.tmp").delete()
    }
}
