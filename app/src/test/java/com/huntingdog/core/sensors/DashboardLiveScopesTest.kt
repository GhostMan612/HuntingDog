// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-07: the dashboard ships live-only cells until the recorder feed exists,
 * and a track/lap scope is only offered once its data source is wired.
 */
class DashboardLiveScopesTest {

    private val track = DashboardTrackData(100.0, 1_000L, null, null, null, 0.0, 0.0, 1)
    private val lap = DashboardTrackData(10.0, 100L, null, null, null, 0.0, 0.0, 1)

    @Test
    fun defaultLayoutHasNoTrackScopes() {
        val layout = DashboardLayout.default()
        assertTrue(layout.validate().toString(), layout.isValid())
        assertFalse(layout.hasTrackScopes())
        assertTrue(layout.cells.all { !it.sourceId.supportsLap })
    }

    @Test
    fun liveOnlyIsValidAndCoversLiveSources() {
        val layout = DashboardLayout.liveOnly()
        assertTrue(layout.validate().toString(), layout.isValid())
        assertTrue(layout.cells.any { it.sourceId == DashboardSourceId.HEADING })
        assertTrue(layout.cells.any { it.sourceId == DashboardSourceId.PRESSURE })
        assertTrue(layout.cells.any { it.sourceId == DashboardSourceId.GNSS_STATE })
    }

    @Test
    fun trackScopesCanBeRestoredWhenTheFeedLands() {
        val layout = DashboardLayout.withTrackScopes()
        assertTrue(layout.validate().toString(), layout.isValid())
        assertTrue(layout.hasTrackScopes())
        assertTrue(layout.cells.any { it.sourceId == DashboardSourceId.DISTANCE })
        assertTrue(layout.cells.any { it.sourceId == DashboardSourceId.DURATION })
    }

    @Test
    fun scopesStayHiddenUntilTheFeedIsWired() {
        assertEquals(emptyList<DashboardScope>(), DashboardScopePolicy.wiredScopes(null, null))
        assertEquals(listOf(DashboardScope.WHOLE_TRACK), DashboardScopePolicy.wiredScopes(track, null))
        assertEquals(listOf(DashboardScope.LAP), DashboardScopePolicy.wiredScopes(null, lap))
        assertEquals(
            listOf(DashboardScope.WHOLE_TRACK, DashboardScope.LAP),
            DashboardScopePolicy.wiredScopes(track, lap)
        )
    }

    @Test
    fun isWiredMatchesTheAvailableScope() {
        assertFalse(DashboardScopePolicy.isWired(DashboardScope.WHOLE_TRACK, null, lap))
        assertTrue(DashboardScopePolicy.isWired(DashboardScope.WHOLE_TRACK, track, null))
        assertFalse(DashboardScopePolicy.isWired(DashboardScope.LAP, track, null))
        assertTrue(DashboardScopePolicy.isWired(DashboardScope.LAP, track, lap))
    }
}
