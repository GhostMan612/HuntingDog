// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.data.atlas.ReferenceRegulation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconComplianceAndWpmlTest {
    private fun waypoint(
        lat: Double = 46.0,
        lon: Double = -94.5,
        altitudeM: Double = 60.0,
        capturePhoto: Boolean = true,
        hoverSeconds: Int = 0
    ) = ReconWaypoint(lat, lon, altitudeM, capturePhoto, hoverSeconds)

    private fun plan(
        name: String = "Trail inspection",
        homeLat: Double = 46.0,
        homeLon: Double = -94.5,
        waypoints: List<ReconWaypoint> = listOf(waypoint()),
        rthAltitudeM: Double = 60.0,
        vlosConfirmed: Boolean = true,
        lawfulNonHuntingConfirmed: Boolean = true,
        createdAtUtc: Long = 1_700_000_000_000L
    ) = ReconMissionPlan(
        id = "mission-1",
        name = name,
        homeLat = homeLat,
        homeLon = homeLon,
        waypoints = waypoints,
        rthAltitudeM = rthAltitudeM,
        vlosConfirmed = vlosConfirmed,
        lawfulNonHuntingConfirmed = lawfulNonHuntingConfirmed,
        createdAtUtc = createdAtUtc
    )

    private fun kmzWith(entries: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun entryTexts(kmz: ByteArray): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(kmz)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                result[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return result
    }

    @Test fun waypointAndMissionBoundsAreEnforced() {
        assertThrows(IllegalArgumentException::class.java) { waypoint(altitudeM = 9.9) }
        assertThrows(IllegalArgumentException::class.java) { waypoint(altitudeM = 120.1) }
        assertThrows(IllegalArgumentException::class.java) { waypoint(hoverSeconds = 31) }
        assertThrows(IllegalArgumentException::class.java) { waypoint(hoverSeconds = -1) }
        assertThrows(IllegalArgumentException::class.java) { waypoint(lat = 91.0) }
        assertThrows(IllegalArgumentException::class.java) { waypoint(lon = Double.NaN) }
        waypoint(altitudeM = 10.0)
        waypoint(altitudeM = 120.0, hoverSeconds = 30)
        assertThrows(IllegalArgumentException::class.java) { plan(rthAltitudeM = 14.9) }
        assertThrows(IllegalArgumentException::class.java) { plan(rthAltitudeM = 120.1) }
        assertThrows(IllegalArgumentException::class.java) { plan(waypoints = emptyList()) }
        assertThrows(IllegalArgumentException::class.java) {
            plan(waypoints = List(21) { waypoint() })
        }
        assertThrows(IllegalArgumentException::class.java) {
            plan(waypoints = listOf(waypoint(lat = 46.01)))
        }
        plan(waypoints = listOf(waypoint(lat = 46.004)))
    }

    @Test fun complianceGateFailsClosed() {
        val deniedVlos = ReconComplianceGate.evaluate(plan(vlosConfirmed = false), emptyList(), 100)
        assertFalse(deniedVlos.allowed)
        assertTrue(deniedVlos.reasons.any { it.contains("VLOS") })

        val deniedLawful = ReconComplianceGate.evaluate(plan(lawfulNonHuntingConfirmed = false), emptyList(), 100)
        assertFalse(deniedLawful.allowed)
        assertTrue(deniedLawful.reasons.any { it.contains("non-hunting") })

        val deniedBattery = ReconComplianceGate.evaluate(plan(), emptyList(), 29)
        assertFalse(deniedBattery.allowed)
        assertTrue(deniedBattery.reasons.any { it.contains("29%") })

        assertTrue(ReconComplianceGate.evaluate(plan(), emptyList(), 30).allowed)
        assertTrue(ReconComplianceGate.evaluate(plan(), emptyList(), null).allowed)
    }

    @Test fun activeSeasonEmitsNonDismissibleWarning() {
        val result = ReconComplianceGate.evaluate(plan(), listOf("Deer archery"), 100)
        assertTrue(result.allowed)
        assertNotNull(result.dnrWarning)
        assertTrue(result.dnrWarning!!.contains("User confirmation is not legal clearance"))
        assertTrue(result.dnrWarning.contains("MN law prohibits using drones to locate, scout, or aid in taking wild animals"))
        assertTrue(result.dnrWarning.contains("Deer archery"))
        assertNull(ReconComplianceGate.evaluate(plan(), emptyList(), 100).dnrWarning)
    }

    @Test fun activeSeasonTitlesUseEffectiveRangesFailClosed() {
        fun regulation(from: String, to: String) = ReferenceRegulation(
            id = "r1", title = "Deer", scope = "MN", limits = "1", notes = "",
            sourceUrl = "https://www.dnr.state.mn.us/", effectiveFrom = from, effectiveTo = to,
            verificationStatus = "UNVERIFIED"
        )
        val today = LocalDate.of(2026, 12, 5)
        assertEquals(
            listOf("Deer"),
            ReconComplianceGate.activeSeasonTitles(listOf(regulation("2026-09-01", "2026-12-31")), today)
        )
        assertTrue(
            ReconComplianceGate.activeSeasonTitles(listOf(regulation("2026-01-01", "2026-06-30")), today).isEmpty()
        )
        assertEquals(
            listOf("Deer"),
            ReconComplianceGate.activeSeasonTitles(listOf(regulation("not-a-date", "2026-12-31")), today)
        )
    }

    @Test fun kmzRoundTripsWaypointsAndMetadata() {
        val original = plan(
            waypoints = listOf(
                waypoint(lat = 46.0, altitudeM = 60.0, capturePhoto = true, hoverSeconds = 5),
                waypoint(lat = 46.001, altitudeM = 80.0, capturePhoto = false, hoverSeconds = 0),
                waypoint(lat = 46.002, altitudeM = 100.0, capturePhoto = true, hoverSeconds = 0)
            )
        )
        val kmz = DjiWpmlCodec.encode(original, emptyList(), 100)
        val entries = entryTexts(kmz)
        assertEquals(setOf("wpmz/template.kml", "wpmz/waylines.wpml"), entries.keys)
        assertTrue(entries.getValue("wpmz/template.kml").contains("<wpml:finishAction>goHome</wpml:finishAction>"))
        assertTrue(entries.getValue("wpmz/template.kml").contains("<wpml:executeRCLostAction>goBack</wpml:executeRCLostAction>"))
        assertTrue(entries.getValue("wpmz/waylines.wpml").contains("takePhoto"))
        assertTrue(entries.getValue("wpmz/waylines.wpml").contains("<wpml:hoverTime>5</wpml:hoverTime>"))

        val decoded = DjiWpmlCodec.decode(kmz)
        assertEquals(original.name, decoded.name)
        assertEquals(original.waypoints, decoded.waypoints)
        assertEquals(original.rthAltitudeM, decoded.rthAltitudeM, 0.000001)
        assertEquals(original.homeLat, decoded.homeLat, 0.000001)
        assertEquals(original.homeLon, decoded.homeLon, 0.000001)
        assertEquals(original.createdAtUtc, decoded.createdAtUtc)
        assertFalse(decoded.vlosConfirmed)
        assertFalse(decoded.lawfulNonHuntingConfirmed)
    }

    @Test fun encodeEnforcesComplianceGateBeforeWritingBytes() {
        assertThrows(IllegalArgumentException::class.java) {
            DjiWpmlCodec.encode(plan(vlosConfirmed = false), emptyList(), 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DjiWpmlCodec.encode(plan(), emptyList(), 12)
        }
    }

    @Test fun missionNameXmlEscapingRoundTrips() {
        val original = plan(name = "Trail & Camp <North> \"A\"")
        val decoded = DjiWpmlCodec.decode(DjiWpmlCodec.encode(original, emptyList(), 100))
        assertEquals(original.name, decoded.name)
    }

    @Test fun doctypeAndZipBombsAreRejected() {
        val valid = DjiWpmlCodec.encode(plan(), emptyList(), 100)
        val validEntries = entryTexts(valid).mapValues { it.value.toByteArray(Charsets.UTF_8) }
        val xxeTemplate = ("<?xml version=\"1.0\"?><!DOCTYPE kml [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>" +
            validEntries.getValue("wpmz/template.kml").toString(Charsets.UTF_8).substringAfter("?>"))
            .toByteArray(Charsets.UTF_8)
        val xxeKmz = kmzWith(
            listOf(
                "wpmz/template.kml" to xxeTemplate,
                "wpmz/waylines.wpml" to validEntries.getValue("wpmz/waylines.wpml")
            )
        )
        assertThrows(Exception::class.java) { DjiWpmlCodec.decode(xxeKmz) }

        val manyEntries = (1..17).map { index -> "wpmz/extra$index.txt" to byteArrayOf(65) } +
            validEntries.toList()
        assertThrows(IllegalArgumentException::class.java) { DjiWpmlCodec.decode(kmzWith(manyEntries)) }

        val oversized = kmzWith(listOf("wpmz/template.kml" to ByteArray(1024 * 1024 + 1)))
        assertThrows(IllegalArgumentException::class.java) { DjiWpmlCodec.decode(oversized) }
    }

    @Test fun aircraftReconEntitlementGating() {
        assertFalse(EntitlementSnapshot(EntitlementTier.FREE).hasAccess(ProFeature.AIRCRAFT_RECON))
        assertTrue(EntitlementSnapshot(EntitlementTier.LIFETIME_PRO).hasAccess(ProFeature.AIRCRAFT_RECON))
        assertTrue(
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 2_000L)
                .hasAccess(ProFeature.AIRCRAFT_RECON, nowEpochMs = 1_000L)
        )
        assertFalse(
            EntitlementSnapshot(EntitlementTier.PRO_TRIAL, 1_000L)
                .hasAccess(ProFeature.AIRCRAFT_RECON, nowEpochMs = 2_000L)
        )
    }
}
