// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.*
import org.junit.Test

class AudioCoachTest {
    private fun progress(
        distanceMeters: Double = 0.0,
        elapsedMs: Long = 0L,
        heartRateBpm: Int? = null,
        cadenceRpm: Double? = null,
        powerWatts: Int? = null,
        speedMps: Double? = null,
    ) = CoachProgress(distanceMeters, elapsedMs, heartRateBpm, cadenceRpm, powerWatts, speedMps)

    @Test fun distanceTriggerFiresOncePerMultiple() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Distance(1000.0)))
        assertTrue(engine.onProgress(progress(distanceMeters = 999.0)).isEmpty())
        assertEquals(1, engine.onProgress(progress(distanceMeters = 1000.0)).size)
        assertTrue(engine.onProgress(progress(distanceMeters = 1500.0)).isEmpty())
        assertEquals(1, engine.onProgress(progress(distanceMeters = 2000.0)).size)
        assertTrue(engine.onProgress(progress(distanceMeters = 2000.0)).isEmpty())
    }

    @Test fun distanceJumpOverSeveralMultiplesFiresOnceForLatest() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Distance(1000.0)))
        val announcements = engine.onProgress(progress(distanceMeters = 3500.0))
        assertEquals(1, announcements.size)
        assertTrue(announcements[0].text.contains("3.5 kilometres"))
    }

    @Test fun timeTriggerFiresOncePerMultiple() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Time(300_000L)))
        assertTrue(engine.onProgress(progress(elapsedMs = 299_999L)).isEmpty())
        assertEquals(1, engine.onProgress(progress(elapsedMs = 300_000L)).size)
        assertTrue(engine.onProgress(progress(elapsedMs = 450_000L)).isEmpty())
        assertEquals(1, engine.onProgress(progress(elapsedMs = 600_000L)).size)
    }

    @Test fun valueTriggerArmsOnFirstObservationAndFiresOnBandChange() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Value(CoachMetric.HEART_RATE_BPM, 10.0)))
        assertTrue(engine.onProgress(progress(heartRateBpm = 142)).isEmpty())
        assertTrue(engine.onProgress(progress(heartRateBpm = 148)).isEmpty())
        assertEquals(1, engine.onProgress(progress(heartRateBpm = 151)).size)
        assertTrue(engine.onProgress(progress(heartRateBpm = 155)).isEmpty())
        assertEquals(1, engine.onProgress(progress(heartRateBpm = 149)).size)
    }

    @Test fun valueTriggerSkipsWhenMetricAbsent() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Value(CoachMetric.POWER_WATTS, 50.0)))
        assertTrue(engine.onProgress(progress(powerWatts = 200)).isEmpty())
        assertEquals(1, engine.onProgress(progress(powerWatts = 260)).size)
        assertTrue(engine.onProgress(progress(powerWatts = null)).isEmpty())
        assertTrue(engine.onProgress(progress(powerWatts = 260)).isEmpty())
    }

    @Test fun multipleTriggersFireTogetherInOrder() {
        val engine = AudioCoachEngine(listOf(
            CoachTrigger.Distance(1000.0),
            CoachTrigger.Time(60_000L),
        ))
        val announcements = engine.onProgress(progress(distanceMeters = 1000.0, elapsedMs = 60_000L))
        assertEquals(2, announcements.size)
        assertTrue(announcements[0].trigger is CoachTrigger.Distance)
        assertTrue(announcements[1].trigger is CoachTrigger.Time)
    }

    @Test fun resetRearmsEveryTrigger() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Distance(1000.0)))
        assertEquals(1, engine.onProgress(progress(distanceMeters = 1000.0)).size)
        engine.reset()
        assertEquals(1, engine.onProgress(progress(distanceMeters = 1000.0)).size)
    }

    @Test fun readoutIncludesOnlyAvailableMetrics() {
        val engine = AudioCoachEngine(emptyList())
        val full = engine.readout(progress(2500.0, 754_000L, heartRateBpm = 142, cadenceRpm = 88.0, powerWatts = 210, speedMps = 5.5))
        assertEquals("distance 2.5 kilometres, time 12 minutes 34 seconds, heart rate 142 beats per minute, cadence 88 revolutions per minute, power 210 watts, speed 5.5 metres per second.", full)
        val bare = engine.readout(progress(500.0, 45_000L))
        assertEquals("distance 500 metres, time 0 minutes 45 seconds.", bare)
        val hours = engine.readout(progress(0.0, 3_661_000L))
        assertTrue(hours.contains("time 1 hours 1 minutes"))
    }

    @Test fun announcementCarriesTriggerAndTimestamp() {
        val engine = AudioCoachEngine(listOf(CoachTrigger.Time(60_000L)))
        val announcement = engine.onProgress(progress(elapsedMs = 60_000L, heartRateBpm = 130)).single()
        assertTrue(announcement.trigger is CoachTrigger.Time)
        assertEquals(60_000L, announcement.atMs)
        assertTrue(announcement.text.contains("heart rate 130 beats per minute"))
    }

    @Test fun invalidTriggersAndProgressAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { CoachTrigger.Distance(0.0) }
        assertThrows(IllegalArgumentException::class.java) { CoachTrigger.Distance(-100.0) }
        assertThrows(IllegalArgumentException::class.java) { CoachTrigger.Time(0L) }
        assertThrows(IllegalArgumentException::class.java) { CoachTrigger.Value(CoachMetric.POWER_WATTS, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { CoachProgress(-1.0, 0L) }
        assertThrows(IllegalArgumentException::class.java) { CoachProgress(0.0, -1L) }
        assertThrows(IllegalArgumentException::class.java) { CoachProgress(0.0, 0L, heartRateBpm = 300) }
    }

    @Test fun emptyEngineNeverAnnounces() {
        val engine = AudioCoachEngine(emptyList())
        assertTrue(engine.onProgress(progress(10_000.0, 3_600_000L, heartRateBpm = 180)).isEmpty())
    }
}
