// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.vault.*
import java.io.StringReader
import java.time.Instant
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

data class SpatialImport(val pins: List<VaultPin>, val tracks: List<BreadcrumbTrack>)

object SpatialExchangeCodec {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_ITEMS = 10_000
    private const val GPX_NS = "http://www.topografix.com/GPX/1/1"
    private const val HD_NS = "urn:huntingdog:spatial:1"

    fun exportGeoJson(pins: List<VaultPin>, includePrivateVault: Boolean = false, tracks: List<BreadcrumbTrack> = emptyList()): String {
        require(pins.size + tracks.size <= MAX_ITEMS)
        validateIds(pins, tracks)
        val permitted = permitted(pins, includePrivateVault)
        val result = buildJsonObject {
            put("type", "FeatureCollection")
            put("features", buildJsonArray {
                permitted.sortedBy { it.id }.forEach { pin ->
                    add(buildJsonObject {
                        put("type", "Feature")
                        put("properties", Json.encodeToJsonElement(pin))
                        put("geometry", buildJsonObject {
                            put("type", "Point")
                            put("coordinates", coordinate(pin.lon, pin.lat, pin.altitudeM))
                        })
                    })
                }
                tracks.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }.sortedBy { it.id }.forEach { track ->
                    validateTrack(track)
                    add(buildJsonObject {
                        put("type", "Feature")
                        put("properties", Json.encodeToJsonElement(track))
                        put("geometry", buildJsonObject {
                            put("type", "LineString")
                            put("coordinates", buildJsonArray { track.points.forEach { add(coordinate(it.lon, it.lat, it.altitudeM)) } })
                        })
                    })
                }
            })
        }.toString()
        checkSize(result)
        return result
    }

    fun importGeoJson(text: String): SpatialImport {
        val root = parseJson(text).jsonObject
        require(root["type"]?.jsonPrimitive?.content == "FeatureCollection")
        val features = requireNotNull(root["features"]).jsonArray
        require(features.size <= MAX_ITEMS)
        val pins = mutableListOf<VaultPin>()
        val tracks = mutableListOf<BreadcrumbTrack>()
        features.forEachIndexed { index, value ->
            val feature = value.jsonObject
            require(feature["type"]?.jsonPrimitive?.content == "Feature")
            val geometry = requireNotNull(feature["geometry"]).jsonObject
            val props = (feature["properties"] as? JsonObject) ?: JsonObject(emptyMap())
            val coordinates = requireNotNull(geometry["coordinates"]).jsonArray
            val id = props["id"]?.jsonPrimitive?.content ?: stableId("$index:$value")
            when (geometry["type"]?.jsonPrimitive?.content) {
                "Point" -> {
                    val point = point(coordinates)
                    val pin = if ("type" in props && "createdAtUtc" in props) {
                        Json.decodeFromJsonElement<VaultPin>(props)
                    } else VaultPin(id, PinType.TRAIL_MARKER, props["name"]?.jsonPrimitive?.content ?: "Imported waypoint",
                        point.lat, point.lon, createdAtUtc = 0, updatedAtUtc = 0)
                    pins += VaultPolicy.forStorage(pin.copy(lat = point.lat, lon = point.lon, altitudeM = point.altitudeM))
                }
                "LineString" -> {
                    require(coordinates.size in 2..MAX_ITEMS)
                    val points = coordinates.map { point(it.jsonArray) }
                    val track = if ("points" in props) Json.decodeFromJsonElement<BreadcrumbTrack>(props)
                        else BreadcrumbTrack(id, props["name"]?.jsonPrimitive?.content ?: "Imported track", points, 0)
                    require(track.points.size == points.size)
                    val merged = track.copy(points = points.mapIndexed { i, p -> p.copy(atUtc = track.points[i].atUtc) })
                    validateTrack(merged)
                    tracks += merged
                }
                else -> throw IllegalArgumentException("Only Point and LineString features are supported")
            }
        }
        validateIds(pins, tracks)
        return SpatialImport(pins, tracks)
    }

    fun exportGpx(pins: List<VaultPin>, includePrivateVault: Boolean = false, tracks: List<BreadcrumbTrack> = emptyList()): String {
        require(pins.size + tracks.size <= MAX_ITEMS)
        validateIds(pins, tracks)
        val result = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="HuntingDog" xmlns="$GPX_NS" xmlns:hd="$HD_NS">""")
            permitted(pins, includePrivateVault).sortedBy { it.id }.forEach { pin ->
                append("""<wpt lat="${pin.lat}" lon="${pin.lon}">""")
                pin.altitudeM?.let { append("<ele>$it</ele>") }
                append("<name>${xml(pin.title)}</name><desc>${xml(pin.notes)}</desc>")
                append("<extensions><hd:data>${xml(Json.encodeToString(pin))}</hd:data></extensions></wpt>")
            }
            tracks.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }.sortedBy { it.id }.forEach { track ->
                validateTrack(track)
                append("<trk><name>${xml(track.name)}</name><extensions><hd:data>${xml(Json.encodeToString(track))}</hd:data></extensions><trkseg>")
                track.points.forEach {
                    append("""<trkpt lat="${it.lat}" lon="${it.lon}">""")
                    it.altitudeM?.let { altitude -> append("<ele>$altitude</ele>") }
                    it.atUtc?.let { time -> append("<time>${Instant.ofEpochMilli(time)}</time>") }
                    append("</trkpt>")
                }
                append("</trkseg></trk>")
            }
            append("</gpx>")
        }
        checkSize(result)
        return result
    }

    fun importGpx(text: String): SpatialImport {
        checkSize(text)
        require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(text)) { "XML declarations are not allowed" }
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> throw SAXException("External XML references are not allowed") }
        reader.contentHandler = object : DefaultHandler() {
            private var depth = 0
            private var nodes = 0
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: org.xml.sax.Attributes?) {
                depth++; nodes++
                require(depth <= 32 && nodes <= MAX_ITEMS * 10) { "Spatial XML exceeds nesting or element limits" }
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) { depth-- }
        }
        reader.parse(InputSource(StringReader(text)))
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw SAXException("External XML references are not allowed") }
        val root = builder.parse(InputSource(StringReader(text))).documentElement
        require(root.localName == "gpx" && root.namespaceURI == GPX_NS && root.getAttribute("version") == "1.1")
        val waypoints = root.children("wpt")
        val segments = root.children("trk")
        val documentId = stableId(text)
        require(waypoints.size + segments.size <= MAX_ITEMS)
        val pins = waypoints.mapIndexed { index, element ->
            val p = xmlPoint(element)
            val encoded = element.extension()
            val pin = if (encoded != null) Json.decodeFromJsonElement<VaultPin>(parseJson(encoded)) else
                VaultPin(stableId("wpt:$index:$documentId"), PinType.TRAIL_MARKER, element.childText("name") ?: "Imported waypoint",
                    p.lat, p.lon, createdAtUtc = 0, updatedAtUtc = 0)
            VaultPolicy.forStorage(pin.copy(lat = p.lat, lon = p.lon, altitudeM = p.altitudeM,
                title = element.childText("name") ?: pin.title, notes = element.childText("desc") ?: pin.notes))
        }
        val tracks = segments.mapIndexed { index, element ->
            val trkSegments = element.children("trkseg")
            require(trkSegments.size == 1) { "Import one track segment per track" }
            val points = trkSegments.single().children("trkpt").map(::xmlPoint)
            val encoded = element.extension()
            val track = if (encoded != null) Json.decodeFromJsonElement<BreadcrumbTrack>(parseJson(encoded)) else
                BreadcrumbTrack(stableId("trk:$index:$documentId"), element.childText("name") ?: "Imported track", points, points.firstOrNull()?.atUtc ?: 0)
            track.copy(name = element.childText("name") ?: track.name, points = points).also(::validateTrack)
        }
        validateIds(pins, tracks)
        return SpatialImport(pins, tracks)
    }

    fun validateTrack(track: BreadcrumbTrack) {
        require(track.id.isNotBlank() && track.name.isNotBlank())
        require(track.points.size in 2..MAX_ITEMS)
        require(track.startedAtUtc >= 0 && (track.endedAtUtc == null || track.endedAtUtc >= track.startedAtUtc))
        track.points.forEach {
            GeoCoordinate(it.lat, it.lon)
            require(it.altitudeM == null || it.altitudeM.isFinite())
            require(it.atUtc == null || it.atUtc >= 0)
        }
    }

    private fun permitted(pins: List<VaultPin>, unlocked: Boolean): List<VaultPin> =
        (if (unlocked) pins else VaultPolicy.meshExport(pins)).map(VaultPolicy::forStorage)

    private fun coordinate(lon: Double, lat: Double, altitude: Double?) = buildJsonArray {
        add(lon); add(lat); altitude?.let { add(it) }
    }
    private fun point(values: JsonArray): TrackPoint {
        require(values.size in 2..3)
        val lon = values[0].jsonPrimitive.double
        val lat = values[1].jsonPrimitive.double
        GeoCoordinate(lat, lon)
        val altitude = values.getOrNull(2)?.jsonPrimitive?.double
        require(altitude == null || altitude.isFinite())
        return TrackPoint(lat, lon, altitude)
    }
    private fun xmlPoint(element: Element): TrackPoint {
        val lat = element.getAttribute("lat").toDouble()
        val lon = element.getAttribute("lon").toDouble()
        GeoCoordinate(lat, lon)
        val altitude = element.childText("ele")?.toDouble()
        require(altitude == null || altitude.isFinite())
        val time = element.childText("time")?.let { Instant.parse(it).toEpochMilli() }
        require(time == null || time >= 0)
        return TrackPoint(lat, lon, altitude, time)
    }
    private fun Element.children(name: String): List<Element> = (0 until childNodes.length).mapNotNull { index ->
        (childNodes.item(index) as? Element)?.takeIf { it.localName == name && it.namespaceURI == GPX_NS }
    }
    private fun Element.childText(name: String): String? = children(name).singleOrNull()?.textContent
    private fun Element.extension(): String? {
        val elements = children("extensions").singleOrNull()?.getElementsByTagNameNS(HD_NS, "data") ?: return null
        require(elements.length <= 1)
        return elements.item(0)?.textContent
    }
    private fun xml(value: String): String {
        require(value.all { it == '\t' || it == '\n' || it == '\r' || it >= ' ' && it != '\uFFFE' && it != '\uFFFF' })
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    }
    private fun stableId(value: String) = UUID.nameUUIDFromBytes(value.toByteArray(Charsets.UTF_8)).toString()
    private fun validateIds(pins: List<VaultPin>, tracks: List<BreadcrumbTrack>) {
        require(pins.map { it.id }.distinct().size == pins.size && tracks.map { it.id }.distinct().size == tracks.size)
        require(tracks.sumOf { it.points.size.toLong() } + pins.size <= MAX_ITEMS)
    }
    private fun checkSize(text: String) { require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Spatial file exceeds 2 MiB" } }
    private fun parseJson(text: String): JsonElement {
        checkSize(text)
        var depth = 0
        var quoted = false
        var escaped = false
        text.forEach { c ->
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '[', '{' -> { depth++; require(depth <= 32) { "Spatial JSON is too deeply nested" } }
                ']', '}' -> depth--
            }
        }
        return Json.parseToJsonElement(text)
    }
}
