// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

/**
 * GeoJSON for the mesh traceroute overlay (REA pass 2, pattern 1D).
 *
 * Pure Kotlin string builder — no MapLibre, no serialization dependency —
 * so the overlay payload is unit-testable on the JVM. [NativeMapCanvas]
 * feeds the result straight into its `mesh-traceroute` GeoJsonSource.
 *
 * Output shape (one FeatureCollection):
 * - One LineString feature per leg with at least two placed hops, with
 *   properties `leg`, `hopsPlaced`, `hopsNamed`, `hasGap`, `color`. The
 *   line connects placed hops in trace order; when `hasGap` is true the
 *   line interpolates across unplaced hops and is drawn dashed by the map
 *   layer for that leg — the true path through the gap is unknown.
 * - One Point feature per placed hop, with properties `leg`, `hopIndex`,
 *   `nodeId`, `color`, `gapAfter` (unplaced hops between this hop and the
 *   next placed hop in the same leg), plus `snrDb` / `rssiDbm` when the
 *   trace reported them.
 * - Unplaced hops produce no feature at all: they are counted in the
 *   resolution summary, never drawn, and their node ids never appear in
 *   the payload.
 *
 * Coordinates are GeoJSON `[lon, lat]`.
 */
object TracerouteGeoJson {

    /** Forward-leg route colour (day). */
    const val FORWARD_COLOR_DAY: String = "#8E24AA"

    /** Return-leg route colour (day). */
    const val RETURN_COLOR_DAY: String = "#00897B"

    /** Route colour at night, matching the map's night palette. */
    const val NIGHT_COLOR: String = "#FF3B30"

    fun colorFor(leg: TracerouteLeg, night: Boolean): String = when {
        night -> NIGHT_COLOR
        leg == TracerouteLeg.FORWARD -> FORWARD_COLOR_DAY
        else -> RETURN_COLOR_DAY
    }

    /** Builds the FeatureCollection for a resolved traceroute. Empty when nothing is placeable. */
    fun build(resolution: TracerouteResolution, night: Boolean = false): String {
        val features = StringBuilder()
        var first = true
        fun addFeature(feature: String) {
            if (!first) features.append(',')
            first = false
            features.append(feature)
        }
        for (leg in TracerouteLeg.entries) {
            val placed = resolution.placedFor(leg)
            val color = colorFor(leg, night)
            if (placed.size >= 2) {
                val segments = resolution.segmentsFor(leg)
                val hasGap = segments.any { it.hasGap }
                val named = when (leg) {
                    TracerouteLeg.FORWARD -> resolution.traceroute.route.size
                    TracerouteLeg.RETURN -> resolution.traceroute.returnRoute.size
                }
                val coordinates = placed.joinToString(",") { hop ->
                    "[${formatNumber(hop.position.coordinate.lon)},${formatNumber(hop.position.coordinate.lat)}]"
                }
                addFeature(
                    "{\"type\":\"Feature\",\"geometry\":{\"type\":\"LineString\",\"coordinates\":[$coordinates]}," +
                        "\"properties\":{\"leg\":${jsonString(leg.geoJsonName)}," +
                        "\"hopsPlaced\":${placed.size},\"hopsNamed\":$named," +
                        "\"hasGap\":$hasGap,\"color\":${jsonString(color)}}}"
                )
            }
            val segmentsByFrom = resolution.segmentsFor(leg).associateBy { it.from.hopIndex }
            for (hop in placed) {
                val gapAfter = segmentsByFrom[hop.hopIndex]?.unplacedHopsBetween ?: 0
                val properties = StringBuilder()
                    .append("\"leg\":").append(jsonString(leg.geoJsonName))
                    .append(",\"hopIndex\":").append(hop.hopIndex)
                    .append(",\"nodeId\":").append(jsonString(hop.hop.nodeId))
                    .append(",\"color\":").append(jsonString(color))
                    .append(",\"gapAfter\":").append(gapAfter)
                hop.hop.snrDb?.let { properties.append(",\"snrDb\":").append(formatNumber(it)) }
                hop.hop.rssiDbm?.let { properties.append(",\"rssiDbm\":").append(it) }
                addFeature(
                    "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[" +
                        "${formatNumber(hop.position.coordinate.lon)},${formatNumber(hop.position.coordinate.lat)}]}," +
                        "\"properties\":{$properties}}"
                )
            }
        }
        return "{\"type\":\"FeatureCollection\",\"features\":[$features]}"
    }

    private fun jsonString(value: String): String {
        val escaped = StringBuilder(value.length + 2)
        for (ch in value) {
            when (ch) {
                '\\' -> escaped.append("\\\\")
                '"' -> escaped.append("\\\"")
                '\n' -> escaped.append("\\n")
                '\r' -> escaped.append("\\r")
                '\t' -> escaped.append("\\t")
                else -> if (ch.code < 0x20) escaped.append("\\u%04x".format(ch.code)) else escaped.append(ch)
            }
        }
        return "\"$escaped\""
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
