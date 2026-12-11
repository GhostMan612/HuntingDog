// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class HuntCastAlertsTest {

    private val now = 1_767_000_000_000L // fixed "now" so timestamps are deterministic

    // 2026-11-08 .. 2026-11-15 as epoch days: a one-week alert window.
    private val startDay = LocalDate.of(2026, 11, 8).toEpochDay()
    private val endDay = LocalDate.of(2026, 11, 15).toEpochDay()
    private val midDay = LocalDate.of(2026, 11, 11).toEpochDay()

    private fun draft(
        threshold: Int? = 70,
        species: HuntSpecies? = HuntSpecies.WHITETAIL,
        areaId: String? = "area-north-40",
        areaName: String? = "North 40",
        start: Long? = startDay,
        end: Long? = endDay
    ) = HuntCastAlertDraft(threshold, species, areaId, areaName, start, end)

    private fun rating(
        pct: Int,
        species: HuntSpecies = HuntSpecies.WHITETAIL,
        areaId: String = "area-north-40",
        day: Long = midDay
    ) = HuntCastRating(species, areaId, day, pct)

    private fun alert(
        id: String = "alert-1",
        threshold: Int = 70,
        species: HuntSpecies = HuntSpecies.WHITETAIL,
        areaId: String = "area-north-40",
        areaName: String = "North 40",
        start: Long = startDay,
        end: Long = endDay,
        enabled: Boolean = true
    ) = HuntCastAlert(id, threshold, species, areaId, areaName, start, end, enabled, now, now)

    // Validation: every HuntWise rule from the 12I spec.

    @Test fun validDraftHasNoErrors() {
        assertTrue(draft().validate().isEmpty())
        assertTrue(draft().isValid())
    }

    @Test fun endMustBeAfterStart() {
        assertEquals(
            listOf(HuntCastAlertError.END_NOT_AFTER_START),
            draft(end = startDay).validate()
        )
        assertEquals(
            listOf(HuntCastAlertError.END_NOT_AFTER_START),
            draft(start = endDay, end = startDay).validate()
        )
        assertEquals(HuntCastAlertError.END_NOT_AFTER_START.message, "End date must be after the start date")
    }

    @Test fun areaAndSpeciesAreRequired() {
        assertEquals(listOf(HuntCastAlertError.HUNT_AREA_REQUIRED), draft(areaId = "").validate())
        assertEquals(listOf(HuntCastAlertError.HUNT_AREA_REQUIRED), draft(areaId = null).validate())
        assertEquals(listOf(HuntCastAlertError.HUNT_AREA_REQUIRED), draft(areaName = "  ").validate())
        assertEquals(listOf(HuntCastAlertError.SPECIES_REQUIRED), draft(species = null).validate())
        assertEquals(HuntCastAlertError.SPECIES_REQUIRED.message, "Select a species before saving")
        assertEquals(HuntCastAlertError.HUNT_AREA_REQUIRED.message, "Pick a hunt area first")
    }

    @Test fun thresholdMustBeInRange() {
        assertEquals(listOf(HuntCastAlertError.THRESHOLD_OUT_OF_RANGE), draft(threshold = null).validate())
        assertEquals(listOf(HuntCastAlertError.THRESHOLD_OUT_OF_RANGE), draft(threshold = 0).validate())
        assertEquals(listOf(HuntCastAlertError.THRESHOLD_OUT_OF_RANGE), draft(threshold = 101).validate())
        assertTrue(draft(threshold = 1).isValid())
        assertTrue(draft(threshold = 100).isValid())
    }

    @Test fun missingDatesAreReported() {
        assertEquals(listOf(HuntCastAlertError.START_DATE_REQUIRED), draft(start = null).validate())
        assertEquals(listOf(HuntCastAlertError.END_DATE_REQUIRED), draft(end = null).validate())
    }

    @Test fun validationReportsEveryProblemAtOnce() {
        val errors = draft(threshold = 0, species = null, areaId = "", start = null, end = null).validate()
        assertEquals(
            listOf(
                HuntCastAlertError.THRESHOLD_OUT_OF_RANGE,
                HuntCastAlertError.SPECIES_REQUIRED,
                HuntCastAlertError.HUNT_AREA_REQUIRED,
                HuntCastAlertError.START_DATE_REQUIRED,
                HuntCastAlertError.END_DATE_REQUIRED
            ),
            errors
        )
    }

    @Test fun invalidDraftThrowsOnToAlert() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            draft(threshold = 0).toAlert(nowUtcMs = now)
        }
        assertEquals("Rating threshold must be between 1% and 100%", failure.message)
    }

    @Test fun draftRoundTripsThroughAlert() {
        val created = draft().toAlert(id = "alert-1", nowUtcMs = now)
        assertEquals("alert-1", created.id)
        assertEquals(70, created.ratingThresholdPct)
        assertEquals(HuntSpecies.WHITETAIL, created.species)
        assertEquals("area-north-40", created.huntAreaId)
        assertEquals(startDay, created.startEpochDay)
        assertEquals(endDay, created.endEpochDay)
        assertTrue(created.enabled)
        assertEquals(now, created.createdAtUtcMs)
        assertEquals(now, created.updatedAtUtcMs)
        assertEquals(draft(), created.toDraft())
    }

    @Test fun alertInitRejectsBadFields() {
        assertThrows(IllegalArgumentException::class.java) { alert(threshold = 0) }
        assertThrows(IllegalArgumentException::class.java) { alert(end = startDay) }
        assertThrows(IllegalArgumentException::class.java) { alert(areaId = "") }
        assertThrows(IllegalArgumentException::class.java) { alert(id = " ") }
    }

    @Test fun withEditsKeepsIdAndCreatedAt() {
        val edited = alert().withEdits(draft(threshold = 80, end = endDay + 7), nowUtcMs = now + 1_000L)
        assertEquals("alert-1", edited.id)
        assertEquals(80, edited.ratingThresholdPct)
        assertEquals(endDay + 7, edited.endEpochDay)
        assertEquals(now, edited.createdAtUtcMs)
        assertEquals(now + 1_000L, edited.updatedAtUtcMs)
        assertTrue(edited.enabled)
    }

    @Test fun withEditsRejectsInvalidDraft() {
        assertThrows(IllegalArgumentException::class.java) {
            alert().withEdits(draft(end = startDay), nowUtcMs = now)
        }
    }

    // Copy strings from the 12I spec, verbatim.

    @Test fun stringsMatchSpec() {
        assertEquals("When rating is above 70%", HuntCastAlertStrings.thresholdLabel(70))
        assertEquals("This action cannot be undone", HuntCastAlertStrings.DELETE_CONFIRMATION)
        assertEquals(
            "Setup your first alert and never miss the perfect opportunity again.",
            HuntCastAlertStrings.EMPTY_STATE
        )
    }

    @Test fun isActiveOnRespectsRangeAndEnabled() {
        val live = alert()
        assertFalse(live.isActiveOn(startDay - 1))
        assertTrue(live.isActiveOn(startDay))
        assertTrue(live.isActiveOn(endDay))
        assertFalse(live.isActiveOn(endDay + 1))
        assertFalse(alert(enabled = false).isActiveOn(midDay))
    }

    // Evaluator: strict "above", species + area + date scoping.

    @Test fun firesOnlyStrictlyAboveThreshold() {
        val live = alert(threshold = 70)
        assertTrue(HuntCastAlertEvaluator.fires(live, rating(71)))
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(70)))
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(69)))
    }

    @Test fun evaluatorScopesBySpeciesAreaAndDate() {
        val live = alert(threshold = 70)
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(90, species = HuntSpecies.TURKEY)))
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(90, areaId = "area-south-80")))
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(90, day = startDay - 1)))
        assertFalse(HuntCastAlertEvaluator.fires(live, rating(90, day = endDay + 1)))
        assertTrue(HuntCastAlertEvaluator.fires(live, rating(90, day = startDay)))
        assertTrue(HuntCastAlertEvaluator.fires(live, rating(90, day = endDay)))
        assertFalse(HuntCastAlertEvaluator.fires(alert(enabled = false), rating(90)))
    }

    @Test fun evaluateReportsEarliestFiringDay() {
        val live = alert(threshold = 70)
        val fired = HuntCastAlertEvaluator.evaluate(
            listOf(live),
            listOf(rating(71, day = midDay), rating(95, day = startDay), rating(50, day = startDay + 1)),
            nowUtcMs = now
        )
        assertEquals(1, fired.size)
        assertEquals(startDay, fired[0].rating.epochDay)
        assertEquals(95, fired[0].rating.ratingPct)
        assertEquals(now, fired[0].firedAtUtcMs)
    }

    @Test fun evaluateSkipsAlertsWithNoFiringRating() {
        val fired = HuntCastAlertEvaluator.evaluate(
            listOf(alert(id = "a1"), alert(id = "a2", threshold = 90)),
            listOf(rating(80)),
            nowUtcMs = now
        )
        assertEquals(listOf("a1"), fired.map { it.alert.id })
    }

    @Test fun ratingRejectsOutOfRange() {
        assertThrows(IllegalArgumentException::class.java) { rating(-1) }
        assertThrows(IllegalArgumentException::class.java) { rating(101) }
    }

    // Repository: create / edit / delete with validation.

    @Test fun createListAndDelete() = runTest {
        val repo = InMemoryHuntCastAlertRepository()
        assertEquals(emptyList<HuntCastAlert>(), repo.alerts())
        assertEquals(emptyList<HuntCastAlert>(), repo.observeAlerts().first())

        val created = repo.create(draft(), nowUtcMs = now)
        assertEquals(1, repo.alerts().size)
        assertEquals(created, repo.alertById(created.id))
        assertEquals(listOf(created), repo.observeAlerts().first())

        assertTrue(repo.delete(created.id))
        assertEquals(emptyList<HuntCastAlert>(), repo.alerts())
        assertNull(repo.alertById(created.id))
    }

    @Test fun createRejectsInvalidDraft() = runTest {
        val repo = InMemoryHuntCastAlertRepository()
        try {
            repo.create(draft(end = startDay), nowUtcMs = now)
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("End date must be after the start date", e.message)
        }
        assertEquals(emptyList<HuntCastAlert>(), repo.alerts())
    }

    @Test fun updateEditsAndRejectsMissing() = runTest {
        val repo = InMemoryHuntCastAlertRepository()
        val created = repo.create(draft(), nowUtcMs = now)
        val edited = created.withEdits(draft(threshold = 85), nowUtcMs = now + 60_000L)
        assertEquals(edited, repo.update(edited))
        assertEquals(85, repo.alertById(created.id)?.ratingThresholdPct)

        try {
            repo.update(alert(id = "no-such-alert"))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("Alert no longer exists", e.message)
        }
    }

    @Test fun deleteMissingReturnsFalse() = runTest {
        val repo = InMemoryHuntCastAlertRepository()
        assertFalse(repo.delete("no-such-alert"))
    }

    @Test fun listIsSortedByStartDayThenId() = runTest {
        val repo = InMemoryHuntCastAlertRepository()
        repo.create(draft(start = endDay, end = endDay + 7), nowUtcMs = now)
        val first = repo.create(draft(start = startDay, end = endDay), nowUtcMs = now)
        assertEquals(first.id, repo.alerts().first().id)
    }
}
