// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import com.huntingdog.core.map.DistanceUnit
import com.huntingdog.core.map.GeoCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HD-19: a computed remote-marker point is only a preview. It is savable
 * only while every input and an eligible observer fix are unchanged since
 * the computation, and it never outlives the observer.
 */
class RemoteMarkerDraftTest {
    private val observer = GeoCoordinate(46.0, -94.5)
    private val base = RemoteMarkerDraft(
        hasObserver = true,
        distanceText = "500",
        unit = DistanceUnit.YARDS,
        azimuthText = "90",
        azimuthIsMagnetic = true,
        declinationDeg = 2.0
    )

    @Test fun validDraftComputesASavablePreview() {
        val reading = computeRemoteMarkerPreview(observer, base)
        assertNotNull(reading)
        val preview = remoteMarkerPreview(reading, base, base, observer)
        assertNotNull(preview)
        assertTrue(remoteMarkerSaveEnabled(true, preview))
    }

    @Test fun changingDistanceInvalidatesThePreview() {
        val reading = computeRemoteMarkerPreview(observer, base)
        val changed = base.copy(distanceText = "600")
        assertNull(remoteMarkerPreview(reading, base, changed, observer))
    }

    @Test fun changingUnitInvalidatesEvenWithTheSameNumber() {
        val reading = computeRemoteMarkerPreview(observer, base)
        val changed = base.copy(unit = DistanceUnit.METERS)
        assertNull(remoteMarkerPreview(reading, base, changed, observer))
    }

    @Test fun changingReferenceDirectionInvalidates() {
        val reading = computeRemoteMarkerPreview(observer, base)
        val changed = base.copy(azimuthIsMagnetic = false)
        assertNull(remoteMarkerPreview(reading, base, changed, observer))
    }

    @Test fun withdrawingTheObserverInvalidates() {
        val reading = computeRemoteMarkerPreview(observer, base)
        assertNull(remoteMarkerPreview(reading, base, base, null))
        val withdrawn = base.copy(hasObserver = false)
        assertNull(remoteMarkerPreview(reading, base, withdrawn, observer))
        assertNull(computeRemoteMarkerPreview(null, base))
    }

    @Test fun aMovedFixReanchorsTheSameInputs() {
        val reading = computeRemoteMarkerPreview(observer, base)!!
        val moved = GeoCoordinate(46.01, -94.5)
        val preview = remoteMarkerPreview(reading, base, base, moved)
        assertNotNull(preview)
        assertEquals(moved, preview!!.observer)
    }

    @Test fun saveAlsoRequiresVaultReadiness() {
        val reading = computeRemoteMarkerPreview(observer, base)
        val preview = remoteMarkerPreview(reading, base, base, observer)
        assertFalse(remoteMarkerSaveEnabled(false, preview))
    }

    @Test fun outOfRangeOrUnparseableDraftHasNoPreview() {
        assertNull(computeRemoteMarkerPreview(observer, base.copy(distanceText = "0")))
        assertNull(computeRemoteMarkerPreview(observer, base.copy(distanceText = "999999")))
        assertNull(computeRemoteMarkerPreview(observer, base.copy(azimuthText = "nope")))
    }
}
