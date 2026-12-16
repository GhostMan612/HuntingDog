// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HD-23: mute/dismiss/stop release owned playback and failures become text. */
class VoiceNavigationPlaybackTest {
    private val origin = GeoCoordinate(44.0, -93.0)
    private val target = GeoCoordinate(44.001, -93.0)

    private inner class Fixture(var speakerResult: Boolean = true, var throwOnSpeak: Boolean = false) {
        val spoken = mutableListOf<String>()
        val failures = mutableListOf<String>()
        var stopCalls = 0
        var nowMs = 0L
        val service = VoiceNavigationService(
            speaker = { text ->
                spoken.add(text)
                if (throwOnSpeak) error("engine offline") else speakerResult
            },
            clock = { nowMs },
            stopSpeaker = { stopCalls++ },
            onFailure = { failures.add(it) }
        )

        fun guidance() = BearingGuidanceCalculator.compute(origin, 0.0, target, "North Stand")
    }

    @Test fun muteStopsPlaybackThisServiceStarted() {
        val f = Fixture()
        f.service.onGuidance(f.guidance())
        assertEquals(1, f.spoken.size)
        f.service.onGuidance(null)
        assertEquals(1, f.stopCalls)
        // Repeated null snapshots (fed while voice is off) must not keep stopping.
        f.service.onGuidance(null)
        assertEquals(1, f.stopCalls)
    }

    @Test fun muteBeforeAnySpeechDoesNotStop() {
        val f = Fixture()
        f.service.onGuidance(null)
        assertEquals(0, f.stopCalls)
    }

    @Test fun stopReleasesPlaybackOnce() {
        val f = Fixture()
        f.service.onGuidance(f.guidance())
        f.service.stop()
        assertEquals(1, f.stopCalls)
        f.service.stop()
        assertEquals(1, f.stopCalls)
    }

    @Test fun freshGuidanceAfterMuteSpeaksAgain() {
        val f = Fixture()
        f.service.onGuidance(f.guidance())
        f.service.onGuidance(null)
        f.service.onGuidance(f.guidance())
        assertEquals(2, f.spoken.size)
        assertEquals(2, f.service.spokenCount.value)
        assertEquals(1, f.stopCalls)
    }

    @Test fun failedSpeakIsReportedAsTextAndOwnsNoPlayback() {
        val f = Fixture(speakerResult = false)
        f.service.onGuidance(f.guidance())
        assertNull(f.service.lastPrompt.value)
        assertEquals(0, f.service.spokenCount.value)
        assertNotNull(f.service.lastFailure.value)
        assertTrue(f.failures.single().contains("Text guidance remains available"))
        f.service.onGuidance(null)
        assertEquals(0, f.stopCalls)
    }

    @Test fun throwingSpeakerIsReportedWithItsReason() {
        val f = Fixture(throwOnSpeak = true)
        f.service.onGuidance(f.guidance())
        assertTrue(f.failures.single().contains("engine offline"))
        assertEquals(0, f.service.spokenCount.value)
    }

    @Test fun successClearsThePreviousFailure() {
        val f = Fixture(speakerResult = false)
        f.service.onGuidance(f.guidance())
        assertNotNull(f.service.lastFailure.value)
        f.nowMs = 31_000
        f.speakerResult = true
        f.service.onGuidance(f.guidance())
        assertNull(f.service.lastFailure.value)
        assertEquals(1, f.service.spokenCount.value)
    }
}
