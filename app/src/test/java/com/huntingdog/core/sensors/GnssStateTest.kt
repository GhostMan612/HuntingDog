// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Test

class GnssStateTest {
    @Test fun coarseOnlyIsDistinctFromPermissionRequired() {
        assertEquals(
            "COARSE_ONLY",
            deriveGnssState(fine = false, coarse = true, hasGps = true, gpsEnabled = true, hasLocation = false, fresh = false)
        )
        assertEquals(
            "PERMISSION_REQUIRED",
            deriveGnssState(fine = false, coarse = false, hasGps = true, gpsEnabled = true, hasLocation = false, fresh = false)
        )
    }

    @Test fun providerStateIsReportedBeforePermissionTier() {
        // A-P3-9: coarse-only + GPS disabled used to report COARSE_ONLY rather
        // than DISABLED/NO_GPS_PROVIDER.
        assertEquals(
            "DISABLED",
            deriveGnssState(fine = false, coarse = true, hasGps = true, gpsEnabled = false, hasLocation = false, fresh = false)
        )
        assertEquals(
            "NO_GPS_PROVIDER",
            deriveGnssState(fine = false, coarse = true, hasGps = false, gpsEnabled = false, hasLocation = false, fresh = false)
        )
        assertEquals(
            "NO_GPS_PROVIDER",
            deriveGnssState(fine = false, coarse = false, hasGps = false, gpsEnabled = false, hasLocation = false, fresh = false)
        )
    }

    @Test fun finePermissionKeepsExistingStates() {
        assertEquals(
            "NO_GPS_PROVIDER",
            deriveGnssState(fine = true, coarse = false, hasGps = false, gpsEnabled = false, hasLocation = false, fresh = false)
        )
        assertEquals(
            "DISABLED",
            deriveGnssState(fine = true, coarse = false, hasGps = true, gpsEnabled = false, hasLocation = false, fresh = false)
        )
        assertEquals(
            "SEARCHING",
            deriveGnssState(fine = true, coarse = false, hasGps = true, gpsEnabled = true, hasLocation = false, fresh = false)
        )
        assertEquals(
            "STALE",
            deriveGnssState(fine = true, coarse = false, hasGps = true, gpsEnabled = true, hasLocation = true, fresh = false)
        )
        assertEquals(
            "FIX",
            deriveGnssState(fine = true, coarse = false, hasGps = true, gpsEnabled = true, hasLocation = true, fresh = true)
        )
    }
}
