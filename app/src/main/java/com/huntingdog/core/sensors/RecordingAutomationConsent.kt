// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * HD-27: recording automation is a deliberate user decision.
 *
 * The track-recording service is exported so outside apps (Tasker and other
 * automation) can start, pause, resume, stop, or partially save a recording
 * through the public `com.huntingdog.api.ACTION_TRACK_RECORD_*` intents.
 * That surface is consent-gated: automation is OFF until the user turns it
 * on in All settings, and every public action is refused while it is off.
 * The audit left the default open; consent-first (off) is the chosen
 * default, so existing installs also start opted out until the user opts in.
 *
 * In-app controls never depend on this consent. They use internal actions
 * carrying a per-process token only this app's own code can mint (see
 * [TrackRecordingService]); an outside app that guesses an internal action
 * string still cannot present the token. When consent is ON there is no
 * per-app approval: any installed app can send the public actions, which
 * the settings copy states plainly.
 *
 * Pure java.io on purpose, like UiPreferences: load()/save() and the gate
 * decision are JVM-testable without an Android service.
 */
object RecordingAutomationConsentStore {
    private const val FILE_NAME = "recording_automation_consent.txt"

    /** Consent-first default: anything but an explicit stored opt-in is off. */
    const val DEFAULT_GRANTED = false

    fun encode(granted: Boolean): String = "recordingAutomation=$granted\n"

    fun decode(text: String?): Boolean {
        if (text == null) return DEFAULT_GRANTED
        for (line in text.lineSequence()) {
            val parts = line.split('=', limit = 2)
            if (parts.size != 2) continue
            if (parts[0].trim() == "recordingAutomation") {
                // Fail closed: only an exact stored "true" grants consent;
                // a torn or corrupt value reads as opted out.
                return parts[1].trim() == "true"
            }
        }
        return DEFAULT_GRANTED
    }

    fun load(directory: File): Boolean = try {
        val file = File(directory, FILE_NAME)
        if (!file.isFile) DEFAULT_GRANTED else decode(file.readBytes().toString(Charsets.UTF_8))
    } catch (_: Exception) {
        DEFAULT_GRANTED
    }

    fun save(directory: File, granted: Boolean) {
        val base = File(directory, FILE_NAME)
        val temp = File.createTempFile("recording_automation_consent-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(encode(granted).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temp.delete()
            throw failure
        }
    }
}

/**
 * HD-27: the one decision behind the exported-service gate. Pure, so the
 * truth table is JVM-tested: public automation actions proceed only with
 * consent, internal actions proceed only with this process's token, and a
 * null or unknown action never starts a recording (the pre-HD-27 service
 * treated both as a start, which was itself an ungated entry point).
 */
object RecordingAutomationGate {
    enum class Decision {
        ALLOW,
        REFUSE_NOT_CONSENTED,
        REFUSE_UNAUTHENTICATED_INTERNAL,
        REFUSE_UNKNOWN_ACTION
    }

    fun decide(action: String?, consentGranted: Boolean, internalTokenMatches: Boolean): Decision =
        when (action) {
            TrackRecordingService.ACTION_TRACK_RECORD_START,
            TrackRecordingService.ACTION_TRACK_RECORD_PAUSE,
            TrackRecordingService.ACTION_TRACK_RECORD_RESUME,
            TrackRecordingService.ACTION_TRACK_RECORD_STOP,
            TrackRecordingService.ACTION_TRACK_RECORD_PARTIAL_SAVE ->
                if (consentGranted) Decision.ALLOW else Decision.REFUSE_NOT_CONSENTED
            TrackRecordingService.INTERNAL_TRACK_RECORD_START,
            TrackRecordingService.INTERNAL_TRACK_RECORD_PAUSE,
            TrackRecordingService.INTERNAL_TRACK_RECORD_RESUME,
            TrackRecordingService.INTERNAL_TRACK_RECORD_PARTIAL_SAVE,
            TrackRecordingService.STOP_TRACK_RECORDING,
            TrackRecordingService.DISCARD_TRACK_RECORDING ->
                if (internalTokenMatches) Decision.ALLOW else Decision.REFUSE_UNAUTHENTICATED_INTERNAL
            else -> Decision.REFUSE_UNKNOWN_ACTION
        }

    /** True when [action] is one of the public automation actions. */
    fun isPublicAutomationAction(action: String?): Boolean =
        action == TrackRecordingService.ACTION_TRACK_RECORD_START ||
            action == TrackRecordingService.ACTION_TRACK_RECORD_PAUSE ||
            action == TrackRecordingService.ACTION_TRACK_RECORD_RESUME ||
            action == TrackRecordingService.ACTION_TRACK_RECORD_STOP ||
            action == TrackRecordingService.ACTION_TRACK_RECORD_PARTIAL_SAVE
}
