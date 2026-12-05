// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.util.AtomicFile
import java.io.File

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

    fun load(directory: File): UiSettings {
        val file = AtomicFile(File(directory, FILE_NAME))
        val backup = file.baseFile.parentFile?.let { File(it, file.baseFile.name + ".bak") }
        if (!file.baseFile.exists() && backup?.exists() != true) return UiSettings()
        return try {
            decode(file.openRead().use { it.readBytes().toString(Charsets.UTF_8) })
        } catch (_: Exception) {
            UiSettings()
        }
    }

    fun save(directory: File, settings: UiSettings) {
        val file = AtomicFile(File(directory, FILE_NAME))
        val output = file.startWrite()
        try {
            output.write(encode(settings).toByteArray(Charsets.UTF_8))
            output.flush()
            file.finishWrite(output)
        } catch (failure: Exception) {
            runCatching { file.failWrite(output) }
            throw failure
        }
    }
}
