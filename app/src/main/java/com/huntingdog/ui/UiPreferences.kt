// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class UiSettings(
    val darkTheme: Boolean = true,
    val redLight: Boolean = false,
    // G4: own mesh display name, shown to mesh peers. Defaults to the
    // previously hardcoded string so existing installs are unchanged.
    val meshDisplayName: String = UiPreferences.DEFAULT_MESH_DISPLAY_NAME,
    // REA 7G: the picked activity (dotted id from assets/map/activities.json),
    // or null when none is picked. It selects the map's default layer mode;
    // an unknown id falls back to STREET in ActivityMapDefaults, so a stale
    // stored id is harmless. Kept out of Room on purpose: the taxonomy is a
    // shipped asset and the selection is a plain preference.
    val activityId: String? = null
)

object UiPreferences {
    private const val FILE_NAME = "ui_preferences.txt"
    const val DEFAULT_MESH_DISPLAY_NAME = "Hunting Dog device"
    const val MAX_DISPLAY_NAME_LENGTH = 64
    const val MAX_ACTIVITY_ID_LENGTH = 64

    fun encode(settings: UiSettings): String =
        "dark=${settings.darkTheme}\nredLight=${settings.redLight}\nmeshDisplayName=${settings.meshDisplayName}\nactivity=${settings.activityId.orEmpty()}\n"

    fun decode(text: String?): UiSettings {
        if (text == null) return UiSettings()
        var dark = true
        var redLight = false
        var meshDisplayName = DEFAULT_MESH_DISPLAY_NAME
        var activityId: String? = null
        for (line in text.lineSequence()) {
            val parts = line.split('=', limit = 2)
            if (parts.size != 2) continue
            when (parts[0].trim()) {
                "dark" -> dark = parts[1].trim().toBooleanStrictOrNull() ?: dark
                "redLight" -> redLight = parts[1].trim().toBooleanStrictOrNull() ?: redLight
                // G4: blank or torn value falls back to the default so a
                // corrupt write never yields an empty display name.
                "meshDisplayName" -> meshDisplayName = parts[1].trim().takeIf { it.isNotBlank() }?.take(MAX_DISPLAY_NAME_LENGTH) ?: DEFAULT_MESH_DISPLAY_NAME
                // REA 7G: blank means no activity picked. An overlong value
                // is truncated like the display name; the resolver treats
                // any id it does not recognise as "no activity".
                "activity" -> activityId = parts[1].trim().takeIf { it.isNotBlank() }?.take(MAX_ACTIVITY_ID_LENGTH)
            }
        }
        return UiSettings(darkTheme = dark, redLight = redLight, meshDisplayName = meshDisplayName, activityId = activityId)
    }

    // Plain java.io on purpose: no android.util.AtomicFile, so load()/save() are
    // JVM-testable. The on-disk contract is the same as AtomicFile's — a base
    // file plus a ".bak" holding the previous committed version — and load()
    // falls back to the backup when the base file is missing, unreadable, or
    // contains no recognisable setting (a torn/corrupt write). decode() stays
    // lenient for partial content; only load() decides a file is unusable.
    fun load(directory: File): UiSettings {
        val base = File(directory, FILE_NAME)
        val backup = File(directory, "$FILE_NAME.bak")
        val baseText = readFileOrNull(base)
        if (baseText != null && hasKnownKey(baseText)) return decode(baseText)
        val backupText = readFileOrNull(backup)
        if (backupText != null && hasKnownKey(backupText)) return decode(backupText)
        return UiSettings()
    }

    private fun hasKnownKey(text: String): Boolean = text.lineSequence().any { line ->
        val key = line.substringBefore('=').trim()
        key == "dark" || key == "redLight" || key == "meshDisplayName" || key == "activity"
    }

    private fun readFileOrNull(file: File): String? = try {
        if (!file.isFile) null else file.readBytes().toString(Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    fun save(directory: File, settings: UiSettings) {
        val base = File(directory, FILE_NAME)
        val backup = File(directory, "$FILE_NAME.bak")
        val temp = File.createTempFile("ui_preferences-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(encode(settings).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (base.isFile) {
                Files.move(base.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            try {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temp.delete()
            throw failure
        }
    }
}
