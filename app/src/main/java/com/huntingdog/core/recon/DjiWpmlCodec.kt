// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import com.huntingdog.core.map.readBytesBounded
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

object DjiWpmlCodec {
    const val MAX_ZIP_ENTRIES = 16
    const val MAX_UNCOMPRESSED_BYTES = 1024 * 1024
    private const val KML_NS = "http://www.opengis.net/kml/2.2"
    private const val WPML_NS = "http://www.dji.com/wpmz/1.0.2"
    private const val TEMPLATE_ENTRY = "wpmz/template.kml"
    private const val WAYLINES_ENTRY = "wpmz/waylines.wpml"

    fun encode(plan: ReconMissionPlan, activeHuntingSeasons: List<String>, batteryPercent: Int?): ByteArray {
        val gate = ReconComplianceGate.evaluate(plan, activeHuntingSeasons, batteryPercent)
        require(gate.allowed) {
            "Recon compliance gate rejected mission: " + gate.reasons.joinToString("; ")
        }
        plan.validate()
        val templateBytes = templateKml(plan).toByteArray(Charsets.UTF_8)
        val waylineBytes = waylinesWpml(plan).toByteArray(Charsets.UTF_8)
        require(templateBytes.size + waylineBytes.size <= MAX_UNCOMPRESSED_BYTES) {
            "WPML mission exceeds the 1 MiB uncompressed limit"
        }
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.setLevel(6)
            zip.putNextEntry(ZipEntry(TEMPLATE_ENTRY))
            zip.write(templateBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(WAYLINES_ENTRY))
            zip.write(waylineBytes)
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    fun decode(kmzBytes: ByteArray): ReconMissionPlan {
        val entries = readZipEntries(kmzBytes)
        val templateBytes = entries["template.kml"]
            ?: throw IllegalArgumentException("WPML archive is missing wpmz/template.kml")
        val waylineBytes = entries["waylines.wpml"]
            ?: throw IllegalArgumentException("WPML archive is missing wpmz/waylines.wpml")
        val template = parseXml(templateBytes)
        val waylines = parseXml(waylineBytes)
        val name = folderName(template).ifBlank { "Imported WPML mission" }
        val rthAltitudeM = template.wpmlText("takeOffSecurityHeight")?.toDoubleOrNull()
            ?: throw IllegalArgumentException("WPML template is missing takeOffSecurityHeight")
        val createdSeconds = template.wpmlText("createTime")?.toLongOrNull() ?: 0L
        val createdAtUtc = if (createdSeconds > 100_000_000_000L) createdSeconds else createdSeconds * 1000L
        val waypoints = parseWaypoints(waylines)
        require(waypoints.isNotEmpty()) { "WPML waylines contain no waypoints" }
        val first = waypoints.first()
        val stableId = UUID.nameUUIDFromBytes(
            MessageDigest.getInstance("SHA-256").digest(kmzBytes)
        ).toString()
        return ReconMissionPlan(
            id = stableId,
            name = name,
            homeLat = first.lat,
            homeLon = first.lon,
            waypoints = waypoints,
            rthAltitudeM = rthAltitudeM,
            vlosConfirmed = false,
            lawfulNonHuntingConfirmed = false,
            createdAtUtc = createdAtUtc
        )
    }

    private fun readZipEntries(kmzBytes: ByteArray): Map<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        var totalBytes = 0
        var count = 0
        ZipInputStream(ByteArrayInputStream(kmzBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                count++
                require(count <= MAX_ZIP_ENTRIES) { "WPML archive exceeds the entry limit" }
                val bytes = zip.readBytesBounded(MAX_UNCOMPRESSED_BYTES)
                totalBytes += bytes.size
                require(totalBytes <= MAX_UNCOMPRESSED_BYTES) {
                    "WPML archive exceeds the 1 MiB uncompressed limit"
                }
                val baseName = entry.name.substringAfterLast('/')
                if ((baseName == "template.kml" || baseName == "waylines.wpml") && baseName !in entries) {
                    entries[baseName] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun parseXml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
        isXIncludeAware = false
        isExpandEntityReferences = false
        isNamespaceAware = true
    }.newDocumentBuilder().apply {
        setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
    }.parse(ByteArrayInputStream(bytes))

    private fun Document.wpmlText(tag: String): String? =
        getElementsByTagNameNS(WPML_NS, tag).item(0)?.textContent?.trim()

    private fun folderName(document: Document): String {
        val folder = document.getElementsByTagNameNS(KML_NS, "Folder").item(0) as? Element ?: return ""
        return folder.childNodes.let { nodes ->
            (0 until nodes.length).mapNotNull { index -> nodes.item(index) as? Element }
                .firstOrNull { it.localName == "name" }
                ?.textContent?.trim().orEmpty()
        }
    }

    private fun parseWaypoints(document: Document): List<ReconWaypoint> {
        val placemarks = document.getElementsByTagNameNS(KML_NS, "Placemark")
        val parsed = mutableListOf<Pair<Int, ReconWaypoint>>()
        for (index in 0 until placemarks.length) {
            val placemark = placemarks.item(index) as? Element ?: continue
            val coordinates = placemark.getElementsByTagNameNS(KML_NS, "coordinates").item(0)?.textContent
                ?: throw IllegalArgumentException("WPML Placemark is missing coordinates")
            val parts = coordinates.trim().split(',')
            require(parts.size == 3) { "WPML coordinates must be lon,lat,altitude" }
            val lon = parts[0].trim().toDouble()
            val lat = parts[1].trim().toDouble()
            val altitude = parts[2].trim().toDouble()
            val wpmlIndex = placemark.getElementsByTagNameNS(WPML_NS, "index").item(0)?.textContent
                ?.trim()?.toIntOrNull() ?: parsed.size
            val functions = (0 until placemark.getElementsByTagNameNS(WPML_NS, "actionActuatorFunc").length)
                .mapNotNull { i ->
                    placemark.getElementsByTagNameNS(WPML_NS, "actionActuatorFunc").item(i)?.textContent?.trim()
                }
            val hoverSeconds = placemark.getElementsByTagNameNS(WPML_NS, "hoverTime").item(0)?.textContent
                ?.trim()?.toDoubleOrNull()?.toInt() ?: 0
            parsed += wpmlIndex to ReconWaypoint(
                lat = lat,
                lon = lon,
                altitudeM = altitude,
                capturePhoto = "takePhoto" in functions,
                hoverSeconds = hoverSeconds
            )
        }
        return parsed.sortedBy { it.first }.map { it.second }
    }

    private fun templateKml(plan: ReconMissionPlan): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<kml xmlns="$KML_NS" xmlns:wpml="$WPML_NS">""")
        append("<Folder>")
        append("<name>").append(xml(plan.name)).append("</name>")
        append("<wpml:templateId>0</wpml:templateId>")
        append("<wpml:createTime>").append(plan.createdAtUtc / 1000).append("</wpml:createTime>")
        append("<wpml:updateTime>").append(plan.createdAtUtc / 1000).append("</wpml:updateTime>")
        append("<wpml:missionConfig>")
        append("<wpml:coordinateMode>WGS84</wpml:coordinateMode>")
        append("<wpml:flyToWaylineMode>safely</wpml:flyToWaylineMode>")
        append("<wpml:finishAction>goHome</wpml:finishAction>")
        append("<wpml:exitOnRCLost>executeLostAction</wpml:exitOnRCLost>")
        append("<wpml:executeRCLostAction>goBack</wpml:executeRCLostAction>")
        append("<wpml:takeOffSecurityHeight>")
            .append(formatNumber(plan.rthAltitudeM))
            .append("</wpml:takeOffSecurityHeight>")
        append("<wpml:globalTransitionalSpeed>5.0</wpml:globalTransitionalSpeed>")
        append("</wpml:missionConfig>")
        plan.waypoints.forEachIndexed { index, waypoint ->
            append("<Placemark>")
            append("<Point><coordinates>")
                .append(formatNumber(waypoint.lon)).append(",")
                .append(formatNumber(waypoint.lat)).append(",")
                .append(formatNumber(waypoint.altitudeM))
                .append("</coordinates></Point>")
            append("<wpml:index>").append(index).append("</wpml:index>")
            append("<wpml:executeHeight>")
                .append(formatNumber(waypoint.altitudeM))
                .append("</wpml:executeHeight>")
            append("<wpml:waypointSpeed>5.0</wpml:waypointSpeed>")
            append("</Placemark>")
        }
        append("</Folder></kml>")
    }

    private fun waylinesWpml(plan: ReconMissionPlan): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append("""<kml xmlns="$KML_NS" xmlns:wpml="$WPML_NS">""")
        append("<Folder>")
        append("<wpml:templateId>0</wpml:templateId>")
        append("<wpml:executeHeight>")
            .append(formatNumber(plan.waypoints.first().altitudeM))
            .append("</wpml:executeHeight>")
        append("<wpml:waylineId>0</wpml:waylineId>")
        plan.waypoints.forEachIndexed { index, waypoint ->
            append("<Placemark>")
            append("<Point><coordinates>")
                .append(formatNumber(waypoint.lon)).append(",")
                .append(formatNumber(waypoint.lat)).append(",")
                .append(formatNumber(waypoint.altitudeM))
                .append("</coordinates></Point>")
            append("<wpml:index>").append(index).append("</wpml:index>")
            append("<wpml:executeHeight>")
                .append(formatNumber(waypoint.altitudeM))
                .append("</wpml:executeHeight>")
            append("<wpml:waypointSpeed>5.0</wpml:waypointSpeed>")
            append("<wpml:waypointHeadingParam>")
            append("<wpml:waypointHeadingMode>smoothTransition</wpml:waypointHeadingMode>")
            append("<wpml:waypointHeadingAngle>0.0</wpml:waypointHeadingAngle>")
            append("</wpml:waypointHeadingParam>")
            append("<wpml:waypointTurnParam>")
            append("<wpml:waypointTurnMode>toPointAndStopWithDiscontinuityContinuation</wpml:waypointTurnMode>")
            append("</wpml:waypointTurnParam>")
            if (waypoint.capturePhoto || waypoint.hoverSeconds > 0) {
                append("<wpml:actionGroup>")
                append("<wpml:actionGroupId>").append(index).append("</wpml:actionGroupId>")
                append("<wpml:actionGroupStartIndex>").append(index).append("</wpml:actionGroupStartIndex>")
                append("<wpml:actionGroupEndIndex>").append(index).append("</wpml:actionGroupEndIndex>")
                append("<wpml:actionGroupMode>sequence</wpml:actionGroupMode>")
                append("<wpml:actionTrigger><wpml:actionTriggerType>reachPoint</wpml:actionTriggerType></wpml:actionTrigger>")
                var actionId = 0
                if (waypoint.capturePhoto) {
                    append(actionXml(actionId++, "takePhoto", ""))
                }
                if (waypoint.hoverSeconds > 0) {
                    append(actionXml(actionId, "hover", "<wpml:hoverTime>${waypoint.hoverSeconds}</wpml:hoverTime>"))
                }
                append("</wpml:actionGroup>")
            }
            append("</Placemark>")
        }
        append("</Folder></kml>")
    }

    private fun actionXml(actionId: Int, function: String, paramXml: String): String =
        "<wpml:action>" +
            "<wpml:actionId>$actionId</wpml:actionId>" +
            "<wpml:actionActuatorFunc>$function</wpml:actionActuatorFunc>" +
            "<wpml:actionActuatorFuncParam>$paramXml</wpml:actionActuatorFuncParam>" +
            "</wpml:action>"

    private fun formatNumber(value: Double): String = String.format(Locale.ROOT, "%.6f", value)

    private fun xml(value: String): String {
        require(value.all { it == '\t' || it == '\n' || it == '\r' || it >= ' ' && it != '\uFFFE' && it != '\uFFFF' }) {
            "XML control characters are not allowed"
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")
    }
}
