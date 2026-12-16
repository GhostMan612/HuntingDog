// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-27: recording automation consent. The exported
 * `com.huntingdog.api.ACTION_TRACK_RECORD_*` entry points refuse while
 * consent is off (the default), proceed when the user opts in, and in-app
 * internal actions proceed only with this process's token. Pure JVM: the
 * gate decision and the consent store need no Android service.
 */
class RecordingAutomationConsentTest {
    private val publicActions = listOf(
        TrackRecordingService.ACTION_TRACK_RECORD_START,
        TrackRecordingService.ACTION_TRACK_RECORD_PAUSE,
        TrackRecordingService.ACTION_TRACK_RECORD_RESUME,
        TrackRecordingService.ACTION_TRACK_RECORD_STOP,
        TrackRecordingService.ACTION_TRACK_RECORD_PARTIAL_SAVE
    )
    private val internalActions = listOf(
        TrackRecordingService.INTERNAL_TRACK_RECORD_START,
        TrackRecordingService.INTERNAL_TRACK_RECORD_PAUSE,
        TrackRecordingService.INTERNAL_TRACK_RECORD_RESUME,
        TrackRecordingService.INTERNAL_TRACK_RECORD_PARTIAL_SAVE,
        TrackRecordingService.STOP_TRACK_RECORDING,
        TrackRecordingService.DISCARD_TRACK_RECORDING
    )

    @Test fun defaultStateIsOptedOut() {
        assertFalse(RecordingAutomationConsentStore.DEFAULT_GRANTED)
        assertFalse(RecordingAutomationConsentStore.decode(null))
        assertFalse(RecordingAutomationConsentStore.decode(""))
        assertFalse(RecordingAutomationConsentStore.decode("unrelated=true\n"))
        // Fail closed on torn/corrupt values: only an exact opt-in grants.
        assertFalse(RecordingAutomationConsentStore.decode("recordingAutomation=yes\n"))
        assertFalse(RecordingAutomationConsentStore.decode("recordingAutomation=TRUE\n"))
        assertFalse(RecordingAutomationConsentStore.decode("recordingAutomation=\n"))
    }

    @Test fun consentRoundTripsThroughEncodeDecodeAndDisk() {
        assertTrue(RecordingAutomationConsentStore.decode(RecordingAutomationConsentStore.encode(true)))
        assertFalse(RecordingAutomationConsentStore.decode(RecordingAutomationConsentStore.encode(false)))
        val dir = Files.createTempDirectory("hd27-consent").toFile()
        try {
            // No stored decision yet: an existing install starts opted out.
            assertFalse(RecordingAutomationConsentStore.load(dir))
            RecordingAutomationConsentStore.save(dir, true)
            assertTrue(RecordingAutomationConsentStore.load(dir))
            RecordingAutomationConsentStore.save(dir, false)
            assertFalse(RecordingAutomationConsentStore.load(dir))
            // A corrupt file reads as opted out, never as consent.
            File(dir, "recording_automation_consent.txt").writeText("recordingAutomation=maybe\n")
            assertFalse(RecordingAutomationConsentStore.load(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun publicActionsRefuseWhenConsentOff() {
        for (action in publicActions) {
            assertEquals(
                action,
                RecordingAutomationGate.Decision.REFUSE_NOT_CONSENTED,
                RecordingAutomationGate.decide(action, consentGranted = false, internalTokenMatches = false)
            )
            // Presenting an internal token does not turn a public action
            // into an internal one.
            assertEquals(
                action,
                RecordingAutomationGate.Decision.REFUSE_NOT_CONSENTED,
                RecordingAutomationGate.decide(action, consentGranted = false, internalTokenMatches = true)
            )
        }
    }

    @Test fun publicActionsProceedWhenConsentOn() {
        for (action in publicActions) {
            assertEquals(
                action,
                RecordingAutomationGate.Decision.ALLOW,
                RecordingAutomationGate.decide(action, consentGranted = true, internalTokenMatches = false)
            )
        }
    }

    @Test fun internalActionsNeedTheProcessTokenNotConsent() {
        for (action in internalActions) {
            // In-app controls work with automation off, token present.
            assertEquals(
                action,
                RecordingAutomationGate.Decision.ALLOW,
                RecordingAutomationGate.decide(action, consentGranted = false, internalTokenMatches = true)
            )
            // Guessing an internal action string is not enough, even with
            // automation consent on.
            assertEquals(
                action,
                RecordingAutomationGate.Decision.REFUSE_UNAUTHENTICATED_INTERNAL,
                RecordingAutomationGate.decide(action, consentGranted = true, internalTokenMatches = false)
            )
            assertEquals(
                action,
                RecordingAutomationGate.Decision.REFUSE_UNAUTHENTICATED_INTERNAL,
                RecordingAutomationGate.decide(action, consentGranted = false, internalTokenMatches = false)
            )
        }
    }

    @Test fun nullAndUnknownActionsNeverStartRecording() {
        for (action in listOf(null, "", "com.example.ACTION_TRACK_RECORD_START")) {
            assertEquals(
                RecordingAutomationGate.Decision.REFUSE_UNKNOWN_ACTION,
                RecordingAutomationGate.decide(action, consentGranted = true, internalTokenMatches = true)
            )
            assertEquals(
                RecordingAutomationGate.Decision.REFUSE_UNKNOWN_ACTION,
                RecordingAutomationGate.decide(action, consentGranted = false, internalTokenMatches = false)
            )
        }
    }

    @Test fun publicActionClassificationMatchesTheExportedSet() {
        for (action in publicActions) assertTrue(RecordingAutomationGate.isPublicAutomationAction(action))
        for (action in internalActions) assertFalse(RecordingAutomationGate.isPublicAutomationAction(action))
        assertFalse(RecordingAutomationGate.isPublicAutomationAction(null))
    }
}
