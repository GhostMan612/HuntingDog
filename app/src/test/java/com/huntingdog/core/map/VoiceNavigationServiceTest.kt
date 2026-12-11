// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNavigationServiceTest {
    private val origin = GeoCoordinate(44.0, -93.0)
    private val northTarget = GeoCoordinate(44.001, -93.0)

    private inner class Fixture(var speakerResult: Boolean = true) {
        val spoken = mutableListOf<String>()
        var nowMs = 0L
        val service = VoiceNavigationService(
            speaker = { text -> spoken.add(text); speakerResult },
            clock = { nowMs }
        )

        fun guidance(heading: Double?, target: GeoCoordinate, name: String) =
            BearingGuidanceCalculator.compute(origin, heading, target, name)
    }

    @Test fun startPromptNamesTargetDistanceAndDirection() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, northTarget, "North Stand"))
        assertEquals(listOf("Guiding to North Stand, 111 meters north."), f.spoken)
        assertEquals(VoicePromptKind.START, f.service.lastPrompt.value?.kind)
        assertEquals(1, f.service.spokenCount.value)
    }

    @Test fun startPromptWithoutHeadingStillSpeaksAbsoluteBearing() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(null, northTarget, "North Stand"))
        assertEquals(listOf("Guiding to North Stand, 111 meters north."), f.spoken)
        // No heading, so no turn prompt follows the start.
        f.service.onGuidance(f.guidance(null, northTarget, "North Stand"))
        assertEquals(1, f.spoken.size)
    }

    @Test fun turnPromptSpokenWhenHintChanges() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        f.service.onGuidance(f.guidance(90.0, northTarget, "Stand"))
        assertEquals(2, f.spoken.size)
        assertEquals("Turn left toward Stand, 111 meters away.", f.spoken[1])
        assertEquals(VoicePromptKind.TURN, f.service.lastPrompt.value?.kind)
    }

    @Test fun sameHintIsNotRepeatedBeforeCooldownThenRepeatsAfter() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        f.service.onGuidance(f.guidance(90.0, northTarget, "Stand"))
        assertEquals(2, f.spoken.size)
        // Same hint, 1 s later: no repeat.
        f.nowMs = 1_000
        f.service.onGuidance(f.guidance(90.0, northTarget, "Stand"))
        assertEquals(2, f.spoken.size)
        // Same hint, past the 30 s cooldown: repeated once.
        f.nowMs = 31_000
        f.service.onGuidance(f.guidance(90.0, northTarget, "Stand"))
        assertEquals(3, f.spoken.size)
        assertEquals("Turn left toward Stand, 111 meters away.", f.spoken[2])
    }

    @Test fun arrivalSpokenOnceAndSupersedesTurns() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        f.service.onGuidance(f.guidance(0.0, origin, "Stand"))
        assertEquals(listOf(
            "Guiding to Stand, 111 meters north.",
            "Arrived at Stand."
        ), f.spoken)
        assertEquals(VoicePromptKind.ARRIVED, f.service.lastPrompt.value?.kind)
        // Still at the target: no repeat.
        f.service.onGuidance(f.guidance(90.0, origin, "Stand"))
        assertEquals(2, f.spoken.size)
    }

    @Test fun arrivalOnFirstSnapshotSkipsStart() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, origin, "Here"))
        assertEquals(listOf("Arrived at Here."), f.spoken)
    }

    @Test fun nullGuidanceResetsSoSameTargetStartsFresh() {
        val f = Fixture()
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        f.service.onGuidance(null)
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        assertEquals(2, f.spoken.size)
        assertEquals("Guiding to Stand, 111 meters north.", f.spoken[1])
    }

    @Test fun failedSpeakIsNotCountedAndRetriesAfterCooldown() {
        val f = Fixture(speakerResult = false)
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        assertEquals(1, f.spoken.size)
        assertEquals(0, f.service.spokenCount.value)
        assertNull(f.service.lastPrompt.value)
        // Retry before the cooldown: still failing, still not counted.
        f.nowMs = 1_000
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        assertEquals(0, f.service.spokenCount.value)
        // Past the cooldown with a healthy speaker: the start is spoken.
        f.nowMs = 31_000
        f.speakerResult = true
        f.service.onGuidance(f.guidance(0.0, northTarget, "Stand"))
        assertEquals(1, f.service.spokenCount.value)
        assertEquals(VoicePromptKind.START, f.service.lastPrompt.value?.kind)
    }

    @Test fun promptTextUsesSpeechFriendlyUnits() {
        assertEquals("340 meters", VoiceNavigationPrompts.speechDistance(340.0))
        assertEquals("1 kilometer", VoiceNavigationPrompts.speechDistance(1000.0))
        assertEquals("1.2 kilometers", VoiceNavigationPrompts.speechDistance(1234.0))
        assertEquals("northwest", VoiceNavigationPrompts.cardinalWord("NW"))
    }

    @Test fun observeSpeaksFromFlow() = runTest {
        val f = Fixture()
        val flow = MutableStateFlow<BearingGuidance?>(null)
        val job = f.service.observe(flow, this)
        flow.value = f.guidance(0.0, northTarget, "North Stand")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("Guiding to North Stand, 111 meters north."), f.spoken)
        job.cancel()
        assertTrue(job.isCancelled)
    }
}
