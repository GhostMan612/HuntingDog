// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class UiSettings(val darkTheme: Boolean = true, val redLight: Boolean = false)

object UiPreferences {
    private const val FILE_NAME = "ui_preferences.txt"

    fun encode(settings: UiSettings): String =
        "dark=${settings.darkTheme}\nredLight=${settings.redLight}\n"

    fun decode(text: String?): UiSettings {
        if (text == null) return UiSettings()
        var dark = true
        var redLight = false
        for (line in text.lineSequence()) {
            val parts = line.split('=', limit = 2)
            if (parts.size != 2) continue
            when (parts[0].trim()) {
                "dark" -> dark = parts[1].trim().toBooleanStrictOrNull() ?: dark
                "redLight" -> redLight = parts[1].trim().toBooleanStrictOrNull() ?: redLight
            }
        }
        return UiSettings(darkTheme = dark, redLight = redLight)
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
        key == "dark" || key == "redLight"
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
