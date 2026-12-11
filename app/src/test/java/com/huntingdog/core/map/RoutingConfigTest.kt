// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// REA auto-copy, Gaia GPS pattern 7D (ideas-only — see docs/rea/gaia-routing-packs.md).
// Tests the shipped routing-config contract: parsing, strict validation,
// and the fallback to code defaults.

package com.huntingdog.core.map

import java.io.File
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test

class RoutingConfigTest {
    /** Byte-identical in shape to the shipped app/src/main/assets/routing-config.json. */
    private val shippedJson = """
        {"engine":null,"isochrone":{"maxContours":4,"maxTimeMinutes":120},"mapMatching":{"beta":3,"breakageDistanceMeters":2000,"extendedSearchRadiusMeters":100,"gpsAccuracyMeters":4.07,"interpolationDistanceMeters":10,"searchRadiusMeters":40,"sigmaZ":4.07,"turnPenaltyFactor":{"auto":200,"bicycle":140,"multimodal":70,"pedestrian":100}},"schemaVersion":1,"serviceLimits":{"auto":{"maxAlternates":2,"maxDistanceMeters":5000000,"maxLocations":50},"bicycle":{"maxAlternates":2,"maxDistanceMeters":1000000,"maxLocations":30},"multimodal":{"maxAlternates":2,"maxDistanceMeters":2000000,"maxLocations":50},"pedestrian":{"maxAlternates":2,"maxDistanceMeters":500000,"maxLocations":20},"transit":{"maxAlternates":2,"maxDistanceMeters":2000000,"maxLocations":50},"truck":{"maxAlternates":2,"maxDistanceMeters":5000000,"maxLocations":20}},"snapping":{"nodeSnapToleranceMeters":5,"radiusMeters":50,"searchCutoffMeters":35000},"tileCacheBytes":1000000000}
    """.trimIndent()

    @Test fun shippedShapeParsesToContractValues() {
        val config = RoutingConfig.parse(shippedJson)
        assertEquals(1, config.schemaVersion)
        assertNull(config.engine)
        assertEquals(1_000_000_000L, config.tileCacheBytes)
        assertEquals(5.0, config.snapping.nodeSnapToleranceMeters, 0.0)
        assertEquals(50.0, config.snapping.radiusMeters, 0.0)
        assertEquals(35_000.0, config.snapping.searchCutoffMeters, 0.0)
        assertEquals(4.07, config.mapMatching.sigmaZ, 0.0)
        assertEquals(200, config.mapMatching.turnPenaltyFactor[RoutingMode.AUTO])
        assertEquals(100, config.mapMatching.turnPenaltyFactor[RoutingMode.PEDESTRIAN])
        assertEquals(140, config.mapMatching.turnPenaltyFactor[RoutingMode.BICYCLE])
        assertEquals(70, config.mapMatching.turnPenaltyFactor[RoutingMode.MULTIMODAL])
        assertEquals(6, config.serviceLimits.size)
        assertEquals(5_000_000L, config.limitFor(RoutingMode.AUTO)?.maxDistanceMeters)
        assertEquals(20, config.limitFor(RoutingMode.PEDESTRIAN)?.maxLocations)
        assertEquals(2, config.limitFor(RoutingMode.TRUCK)?.maxAlternates)
        assertEquals(4, config.isochrone.maxContours)
        assertEquals(120, config.isochrone.maxTimeMinutes)
    }

    @Test fun emptyJsonFallsBackToDefaults() {
        val config = RoutingConfig.parse("{}")
        assertEquals(RoutingConfig.DEFAULT, config)
        assertEquals(1_000_000_000L, config.tileCacheBytes)
        assertEquals(6, config.serviceLimits.size)
    }

    @Test fun shippedAssetFileParses() {
        // Gradle unit tests run with the module dir as working dir, so the
        // shipped asset resolves here. Skipped (not failed) if the layout differs.
        val shipped = File("src/main/assets/routing-config.json")
        Assume.assumeTrue(shipped.isFile)
        val config = RoutingConfig.parse(shipped.readText())
        assertNull(config.engine)
        assertEquals(1_000_000_000L, config.tileCacheBytes)
        assertEquals(RoutingConfig.parse(shippedJson), config)
    }

    @Test fun missingServiceLimitModeFailsValidation() {
        val partial = shippedJson.replace(
            "\"transit\":{\"maxAlternates\":2,\"maxDistanceMeters\":2000000,\"maxLocations\":50},",
            "",
        )
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(partial) }
    }

    @Test fun unknownModeKeyFailsParsing() {
        val unknown = shippedJson.replace("\"truck\":", "\"hovercraft\":")
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(unknown) }
    }

    @Test fun outOfRangeValuesFailValidation() {
        val badCache = shippedJson.replace("\"tileCacheBytes\":1000000000", "\"tileCacheBytes\":0")
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(badCache) }
        val badSigma = shippedJson.replace("\"sigmaZ\":4.07", "\"sigmaZ\":-1")
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(badSigma) }
        val badSearch = shippedJson.replace("\"searchRadiusMeters\":40", "\"searchRadiusMeters\":500")
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(badSearch) }
        val badSchema = shippedJson.replace("\"schemaVersion\":1", "\"schemaVersion\":2")
        assertThrows(IllegalArgumentException::class.java) { RoutingConfig.parse(badSchema) }
    }

    @Test fun loadOrDefaultFallsBackOnBadInput() {
        assertEquals(RoutingConfig.DEFAULT, RoutingConfig.loadOrDefault { "{ not json".byteInputStream() })
        assertEquals(RoutingConfig.DEFAULT, RoutingConfig.loadOrDefault { throw IllegalStateException("no asset") })
        assertEquals(
            RoutingConfig.parse(shippedJson),
            RoutingConfig.loadOrDefault { shippedJson.byteInputStream() },
        )
    }

    @Test fun defaultIsTheShippedContract() {
        assertEquals(RoutingConfig.parse(shippedJson), RoutingConfig.DEFAULT)
    }
}
