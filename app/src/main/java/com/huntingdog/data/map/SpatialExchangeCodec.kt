// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.map

import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.mesh.SyncFlagCarrier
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

data class SpatialImport(
    val pins: List<VaultPin>,
    val tracks: List<BreadcrumbTrack>,
    val groups: List<PinGroup> = emptyList(),
    val areas: List<HuntArea> = emptyList(),
    val photos: List<PhotoAttachment> = emptyList()
)

object SpatialExchangeCodec {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_ITEMS = 10_000
    private const val GPX_NS = "http://www.topografix.com/GPX/1/1"
    private const val KML_NS = "http://www.opengis.net/kml/2.2"
    private const val HD_NS = "urn:huntingdog:spatial:1"

    // UCC sync position (REA pass 2, pattern 8H — onX Hunt UCC sync,
    // ideas-only) rides GeoJSON as a Feature-level "sync" member, NOT
    // inside "properties": properties decode as a whole VaultPin /
    // BreadcrumbTrack and the default Json rejects unknown keys, so a
    // "sync" key there would break import of our own exports. GPX/KML
    // do NOT carry sync position in this PR (their embedded JSON has the
    // same strict-decode constraint); imports from those formats start
    // ahead-of-mesh like any other import. Export never emits a pin or
    // track with a deletion staged by sync (see permitted() /
    // permittedTracks()): the staged deletion itself travels via the
    // delta journal, not file export.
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
                        put("sync", syncJson(pin))
                        put("geometry", buildJsonObject {
                            put("type", "Point")
                            put("coordinates", coordinate(pin.lon, pin.lat, pin.altitudeM))
                        })
                    })
                }
                permittedTracks(tracks, includePrivateVault).sortedBy { it.id }.forEach { track ->
                    validateTrack(track)
                    add(buildJsonObject {
                        put("type", "Feature")
                        put("properties", Json.encodeToJsonElement(track))
                        put("sync", syncJson(track))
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
                    val stored = VaultPolicy.forStorage(pin.copy(lat = point.lat, lon = point.lon, altitudeM = point.altitudeM))
                    applyImportedSync(stored, feature["sync"]?.jsonObject)
                    pins += stored
                }
                "LineString" -> {
                    require(coordinates.size in 2..MAX_ITEMS)
                    val points = coordinates.map { point(it.jsonArray) }
                    val track = if ("points" in props) Json.decodeFromJsonElement<BreadcrumbTrack>(props)
                        else BreadcrumbTrack(id, props["name"]?.jsonPrimitive?.content ?: "Imported track", points, 0)
                    require(track.points.size == points.size)
                    val merged = track.copy(points = points.mapIndexed { i, p -> p.copy(atUtc = track.points[i].atUtc) })
                    applyImportedSync(merged, feature["sync"]?.jsonObject)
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
            permittedTracks(tracks, includePrivateVault).sortedBy { it.id }.forEach { track ->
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

    // KML interchange + pin groups: design adapted from Organic Maps'
    // BookmarkManager (libs/map/bookmark_manager.hpp, head 389c466,
    // Apache License 2.0) — groups as KML Folders with name, description,
    // tags and access rules; bookmarks as Placemarks inside them; stable
    // ids throughout. New Kotlin code written for HuntingDog, not a copy
    // of the C++ source. The Apache-2.0 notice is recorded in
    // THIRD_PARTY_LICENSES.md by a follow-up consolidation PR.
    //
    // KML is the de-facto pin interchange Organic Maps and OsmAnd both
    // speak, so it is the group-aware format: GeoJSON/GPX carry a pin's
    // groupId in their embedded JSON but do not resolve group visibility.
    // Here a pin in a private group never exports while locked, whatever
    // its own visibility says (PinGroupPolicy.effectiveVisibility).
    //
    // Photos (REA pass 2, pattern 9G — Locus Map, proprietary,
    // ideas-only): a pin's photos export with it as <img> tags in the
    // Placemark description at the configurable photoWidthPx, plus one
    // <Data name="photo"> ExtendedData entry per photo carrying the full
    // PhotoAttachment JSON for HuntingDog re-import. A photo whose pin
    // does not export (private vault / private group, locked) never
    // exports either, and a photo pointing at no exported pin is dropped.
    // A photo flagged useAsIcon also becomes the Placemark's IconStyle,
    // Locus's "Set the new photo as the point icon?". The description
    // turns into CDATA only when photos are present, so existing
    // photo-less output is byte-identical. Only the file name is used as
    // the <img> src — the exporter places the photo files beside the
    // .kml; the full vault-relative path survives in the ExtendedData
    // JSON. GeoJSON/GPX do not carry photos.
    //
    // Hunt Areas ride the same Folder shape (REA 8F, onX Hunt pattern):
    // one Folder per area, the full HuntArea JSON in ExtendedData, parcels
    // listed as a human-readable Data element. A Folder is a hunt area
    // (not a pin group) when its ExtendedData carries
    // huntingdog-kind=hunt-area; folders without the marker stay pin
    // groups, so KML written before this PR still imports as groups.
    // The area's markups are NOT nested in its Folder — they export as
    // ordinary Placemarks elsewhere in the document and the area
    // references them by pin id (markupIds), so a pin is never exported
    // twice and never silently gains a groupId on import.
    fun exportKml(
        pins: List<VaultPin>,
        includePrivateVault: Boolean = false,
        tracks: List<BreadcrumbTrack> = emptyList(),
        groups: List<PinGroup> = emptyList(),
        areas: List<HuntArea> = emptyList(),
        photos: List<PhotoAttachment> = emptyList(),
        photoWidthPx: Int = PhotoKmlExport.DEFAULT_WIDTH_PX
    ): String {
        require(pins.size + tracks.size + groups.size + areas.size + photos.size <= MAX_ITEMS)
        validateIds(pins, tracks)
        require(areas.map { it.id }.distinct().size == areas.size) { "Duplicate hunt area IDs" }
        require(photos.map { it.id }.distinct().size == photos.size) { "Duplicate photo IDs" }
        val storedAreas = areas.map(HuntAreaPolicy::forStorage)
        val exportedAreas = storedAreas.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }
        val width = PhotoKmlExport.requireWidth(photoWidthPx)
        val storedGroups = groups.map(PinGroupPolicy::forStorage)
        require(storedGroups.map { it.id }.distinct().size == storedGroups.size) { "Duplicate pin group IDs" }
        val groupsById = storedGroups.associateBy { it.id }
        val exportedGroups = storedGroups.filter { includePrivateVault || it.visibility != PinVisibility.PRIVATE_VAULT }
        val exportedPins = permittedInGroups(pins, includePrivateVault, groupsById)
        val exportedPinIds = exportedPins.map { it.id }.toSet()
        val photosByPin = photos.filter { it.pinId in exportedPinIds }
            .map(PhotoPinPolicy::forStorage)
            .groupBy { it.pinId }
            .mapValues { (pinId, mine) ->
                require(mine.size <= PhotoPinPolicy.MAX_PHOTOS_PER_PIN) { "Pin $pinId exceeds ${PhotoPinPolicy.MAX_PHOTOS_PER_PIN} photos" }
                mine.sortedBy { it.id }
            }
        val result = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="$KML_NS" xmlns:hd="$HD_NS"><Document><name>HuntingDog</name>""")
            exportedGroups.sortedBy { it.id }.forEach { group ->
                append("<Folder><name>${xml(group.name)}</name>")
                if (group.description.isNotEmpty()) append("<description>${xml(group.description)}</description>")
                append("<visibility>${if (group.isVisible) 1 else 0}</visibility>")
                append("<ExtendedData>")
                if (group.tags.isNotEmpty()) append("""<Data name="tags"><value>${xml(group.tags.joinToString(","))}</value></Data>""")
                append("""<Data name="huntingdog"><value>${xml(Json.encodeToString(group))}</value></Data>""")
                append("</ExtendedData>")
                exportedPins.filter { it.groupId == group.id }.sortedBy { it.id }.forEach { pin ->
                    append(kmlPlacemark(pin, photosByPin[pin.id] ?: emptyList(), width))
                }
                append("</Folder>")
            }
            exportedPins.filter { it.groupId == null || it.groupId !in groupsById }.sortedBy { it.id }.forEach { pin ->
                append(kmlPlacemark(pin, photosByPin[pin.id] ?: emptyList(), width))
            }
            exportedAreas.sortedBy { it.id }.forEach { area ->
                append("<Folder><name>${xml(area.name)}</name>")
                if (area.description.isNotEmpty()) append("<description>${xml(area.description)}</description>")
                append("<ExtendedData>")
                append("""<Data name="parcels"><value>${xml(area.parcels.joinToString(",") { it.label.ifEmpty { it.parcelId } })}</value></Data>""")
                append("""<Data name="huntingdog-kind"><value>hunt-area</value></Data>""")
                append("""<Data name="huntingdog"><value>${xml(Json.encodeToString(area))}</value></Data>""")
                append("</ExtendedData></Folder>")
            }
            permittedTracks(tracks, includePrivateVault).sortedBy { it.id }.forEach { track ->
                validateTrack(track)
                append("<Placemark><name>${xml(track.name)}</name>")
                append("""<ExtendedData><Data name="huntingdog"><value>${xml(Json.encodeToString(track))}</value></Data></ExtendedData>""")
                append("<LineString><coordinates>")
                track.points.forEach { append("${it.lon},${it.lat}${it.altitudeM?.let { altitude -> ",$altitude" } ?: ""} ") }
                append("</coordinates></LineString></Placemark>")
            }
            append("</Document></kml>")
        }
        checkSize(result)
        return result
    }

    fun importKml(text: String): SpatialImport {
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
        require(root.localName == "kml" && root.namespaceURI == KML_NS)
        val document = root.kmlChildren("Document").singleOrNull() ?: root
        val documentId = stableId(text)
        val groups = mutableListOf<PinGroup>()
        val areas = mutableListOf<HuntArea>()
        val pins = mutableListOf<VaultPin>()
        val tracks = mutableListOf<BreadcrumbTrack>()
        val photos = mutableListOf<PhotoAttachment>()
        var folderCounter = 0
        fun parsePlacemark(element: Element, groupId: String?, index: Int) {
            val encoded = element.kmlData("huntingdog")
            val pointEl = element.kmlChildren("Point").singleOrNull()
            val lineEl = element.kmlChildren("LineString").singleOrNull()
            when {
                pointEl != null -> {
                    val p = kmlPoint(requireNotNull(pointEl.kmlChildText("coordinates")) { "KML Point without coordinates" })
                    val pin = if (encoded != null) Json.decodeFromJsonElement<VaultPin>(parseJson(encoded)) else
                        VaultPin(stableId("placemark:$groupId:$index:$documentId"), PinType.TRAIL_MARKER,
                            element.kmlChildText("name") ?: "Imported waypoint", p.lat, p.lon, createdAtUtc = 0, updatedAtUtc = 0)
                    // Photos ride on Point Placemarks only, as <Data
                    // name="photo"> ExtendedData entries carrying the
                    // full PhotoAttachment JSON. A photo whose pinId does
                    // not match this Placemark's pin is rejected, not
                    // silently re-homed. Bare <img> tags in a description
                    // (from other apps) are display hints only — no file
                    // bytes travel with the KML, so they import no photo.
                    val placemarkPhotos = element.kmlDataList("photo").map { photoJson ->
                        PhotoPinPolicy.forStorage(Json.decodeFromJsonElement<PhotoAttachment>(parseJson(photoJson)))
                    }
                    require(placemarkPhotos.size <= PhotoPinPolicy.MAX_PHOTOS_PER_PIN) {
                        "KML Placemark exceeds ${PhotoPinPolicy.MAX_PHOTOS_PER_PIN} photos"
                    }
                    val storedPin = VaultPolicy.forStorage(pin.copy(lat = p.lat, lon = p.lon, altitudeM = p.altitudeM,
                        title = element.kmlChildText("name") ?: pin.title,
                        // With photos the description is CDATA holding
                        // notes + <img> tags, so it is NOT the notes
                        // anymore — the embedded pin JSON is authoritative
                        // for notes. Without photos the description is
                        // the escaped notes, as before.
                        notes = if (placemarkPhotos.isNotEmpty()) pin.notes
                            else element.kmlChildText("description") ?: pin.notes)
                        .also { it.groupId = groupId ?: pin.groupId })
                    placemarkPhotos.forEach { photo ->
                        require(photo.pinId == storedPin.id) { "KML photo pin ID does not match its Placemark" }
                    }
                    pins += storedPin
                    photos += placemarkPhotos
                }
                lineEl != null -> {
                    val coords = requireNotNull(lineEl.kmlChildText("coordinates")) { "KML LineString without coordinates" }
                        .trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map(::kmlPoint)
                    val track = if (encoded != null) Json.decodeFromJsonElement<BreadcrumbTrack>(parseJson(encoded)) else
                        BreadcrumbTrack(stableId("track:$groupId:$index:$documentId"),
                            element.kmlChildText("name") ?: "Imported track", coords, coords.firstOrNull()?.atUtc ?: 0)
                    require(track.points.size == coords.size) { "KML track point count mismatch" }
                    val merged = track.copy(
                        name = element.kmlChildText("name") ?: track.name,
                        points = coords.mapIndexed { i, point -> point.copy(atUtc = track.points[i].atUtc) }
                    )
                    tracks += merged.also(::validateTrack)
                }
                else -> throw IllegalArgumentException("Only Point and LineString Placemarks are supported")
            }
        }
        fun parseFolder(folder: Element) {
            if (folder.kmlData("huntingdog-kind") == "hunt-area") {
                // A hunt-area Folder carries no parcels without its JSON —
                // the minimum-one-parcel rule means a bare folder is not
                // an area, so reject it rather than inventing one.
                val encoded = requireNotNull(folder.kmlData("huntingdog")) { "Hunt Area folder without HuntingDog data" }
                areas += HuntAreaPolicy.forStorage(Json.decodeFromJsonElement<HuntArea>(parseJson(encoded)))
                folder.kmlChildren("Placemark").forEachIndexed { index, placemark -> parsePlacemark(placemark, null, index) }
                folder.kmlChildren("Folder").forEach { sub -> parseFolder(sub) }
                return
            }
            val encoded = folder.kmlData("huntingdog")
            val group = if (encoded != null) Json.decodeFromJsonElement<PinGroup>(parseJson(encoded)) else
                PinGroup(stableId("folder:${folderCounter++}:$documentId"),
                    folder.kmlChildText("name") ?: "Imported group",
                    folder.kmlChildText("description") ?: "",
                    folder.kmlData("tags")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                    PinVisibility.PRIVATE_VAULT,
                    isVisible = folder.kmlChildText("visibility")?.trim() != "0",
                    createdAtUtc = 0, updatedAtUtc = 0)
            val stored = PinGroupPolicy.forStorage(group)
            groups += stored
            folder.kmlChildren("Placemark").forEachIndexed { index, placemark -> parsePlacemark(placemark, stored.id, index) }
            folder.kmlChildren("Folder").forEach { sub -> parseFolder(sub) }
        }
        document.kmlChildren("Folder").forEach { folder -> parseFolder(folder) }
        document.kmlChildren("Placemark").forEachIndexed { index, placemark -> parsePlacemark(placemark, null, index) }
        require(groups.size + pins.size + tracks.size + areas.size + photos.size <= MAX_ITEMS)
        require(groups.map { it.id }.distinct().size == groups.size) { "Duplicate pin group IDs" }
        require(areas.map { it.id }.distinct().size == areas.size) { "Duplicate hunt area IDs" }
        require(photos.map { it.id }.distinct().size == photos.size) { "Duplicate photo IDs" }
        validateIds(pins, tracks)
        return SpatialImport(pins, tracks, groups, areas, photos)
    }

    // REA pass 2, pattern 8G (onX Hunt 26.44.0, ideas-only fresh
    // reimplementation — proprietary, no source copied):
    // post-hoc track smoothing (`DefaultTrackRepository.replaceUnsmoothedPoints`
    // as a behavior). A recorded track keeps its raw fixes while recording;
    // smoothing runs once, at save/export time, so the live statistics and
    // the on-device track never diverge mid-session. A centered moving
    // average over lat/lon (altitude averaged over the fixes that carry one)
    // damps single-fix GPS wander without shortening the track: endpoints
    // are preserved, interior points are replaced by the mean of their
    // window, and each point keeps its own timestamp. Tracks shorter than
    // the window are returned unchanged.
    fun replaceUnsmoothedPoints(track: BreadcrumbTrack, windowSize: Int = 3): BreadcrumbTrack {
        require(windowSize >= 3 && windowSize % 2 == 1) { "Smoothing window must be odd and at least 3" }
        val points = track.points
        if (points.size < windowSize) return track
        val half = windowSize / 2
        val smoothed = points.mapIndexed { index, point ->
            if (index < half || index >= points.size - half) {
                point
            } else {
                val window = points.subList(index - half, index + half + 1)
                val altitudes = window.mapNotNull { it.altitudeM }
                point.copy(
                    lat = window.sumOf { it.lat } / window.size,
                    lon = window.sumOf { it.lon } / window.size,
                    altitudeM = if (altitudes.isEmpty()) null else altitudes.sum() / altitudes.size
                )
            }
        }
        return track.copy(points = smoothed)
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

    // UCC sync (REA pass 2, pattern 8H): a pin with a deletion staged by
    // sync stays in the vault but never leaves the device again — the
    // staged deletion itself travels via the delta journal, not file
    // export. Filtering here (not in VaultPolicy.meshExport) keeps the
    // rule on the exchange boundary, where leaving the device happens.
    private fun permitted(pins: List<VaultPin>, unlocked: Boolean): List<VaultPin> =
        (if (unlocked) pins else VaultPolicy.meshExport(pins)).map(VaultPolicy::forStorage).filter { !it.isDeleted }

    // Same staged-deletion rule for tracks (routes).
    private fun permittedTracks(tracks: List<BreadcrumbTrack>, unlocked: Boolean): List<BreadcrumbTrack> =
        tracks.filter { (unlocked || it.visibility != PinVisibility.PRIVATE_VAULT) && !it.isDeleted }

    // The Feature-level "sync" member for GeoJSON export (see the note on
    // exportGeoJson): the four sync-position flags, with
    // lastUpdatedOnServer omitted when no peer has confirmed the object.
    private fun syncJson(carrier: SyncFlagCarrier): JsonObject = buildJsonObject {
        put("isOnServer", carrier.isOnServer)
        put("isAheadOfServer", carrier.isAheadOfServer)
        put("isDeleted", carrier.isDeleted)
        carrier.lastUpdatedOnServer?.let { put("lastUpdatedOnServer", it) }
    }

    // Import never trusts foreign sync position: an imported pin or track
    // exists only on this device until a mesh peer confirms it, so it is
    // ahead-of-mesh and not on any peer — whatever the file claims. A
    // foreign isDeleted must never delete local content: staged deletions
    // travel via the delta journal, not file import. Only
    // lastUpdatedOnServer is carried over, as the last peer-confirmed
    // update timestamp the exporter knew.
    private fun applyImportedSync(carrier: SyncFlagCarrier, sync: JsonObject?) {
        carrier.isOnServer = false
        carrier.isAheadOfServer = true
        carrier.isDeleted = false
        carrier.lastUpdatedOnServer = sync?.get("lastUpdatedOnServer")?.jsonPrimitive?.longOrNull
    }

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
    private fun permittedInGroups(pins: List<VaultPin>, unlocked: Boolean, groupsById: Map<String, PinGroup>): List<VaultPin> =
        permitted(pins, unlocked).filter { pin ->
            unlocked || PinGroupPolicy.effectiveVisibility(pin, pin.groupId?.let(groupsById::get)) != PinVisibility.PRIVATE_VAULT
        }
    private fun kmlPlacemark(pin: VaultPin, photos: List<PhotoAttachment> = emptyList(), photoWidthPx: Int = PhotoKmlExport.DEFAULT_WIDTH_PX): String = buildString {
        append("<Placemark><name>${xml(pin.title)}</name>")
        // "Set the new photo as the point icon?": the first photo flagged
        // useAsIcon becomes this Placemark's inline IconStyle.
        photos.firstOrNull { it.useAsIcon }?.let { icon ->
            append("<Style><IconStyle><Icon><href>${xml(photoFileName(icon))}</href></Icon></IconStyle></Style>")
        }
        if (pin.notes.isNotEmpty() || photos.isNotEmpty()) {
            if (photos.isEmpty()) {
                append("<description>${xml(pin.notes)}</description>")
            } else {
                // CDATA so the <img> tags reach the viewer as markup,
                // not escaped text. Notes are HTML-escaped inside it.
                // Import skips the description override for photo pins,
                // so the notes round-trip from the embedded pin JSON.
                val cdata = buildString {
                    if (pin.notes.isNotEmpty()) append(xml(pin.notes)).append("<br/>")
                    photos.forEach { photo ->
                        append("""<img src="${xml(photoFileName(photo))}" width="$photoWidthPx"/>""")
                        if (photo.caption.isNotEmpty()) append(xml(photo.caption))
                        append("<br/>")
                    }
                }
                require(!cdata.contains("]]>")) { "KML photo description must not contain ]]>" }
                append("<description><![CDATA[$cdata]]></description>")
            }
        }
        append("<ExtendedData>")
        photos.forEach { photo ->
            append("""<Data name="photo"><value>${xml(Json.encodeToString(photo))}</value></Data>""")
        }
        append("""<Data name="huntingdog"><value>${xml(Json.encodeToString(pin))}</value></Data></ExtendedData>""")
        append("<Point><coordinates>${pin.lon},${pin.lat}${pin.altitudeM?.let { ",$it" } ?: ""}</coordinates></Point></Placemark>")
    }
    // The file name a photo is exported under, beside the .kml. The full
    // vault-relative path stays in the ExtendedData JSON.
    private fun photoFileName(photo: PhotoAttachment): String = photo.relPath.substringAfterLast("/")
    private fun kmlPoint(coordinates: String): TrackPoint {
        val parts = coordinates.trim().split(",")
        require(parts.size in 2..3) { "KML coordinates must be lon,lat[,alt]" }
        val lon = parts[0].trim().toDouble()
        val lat = parts[1].trim().toDouble()
        GeoCoordinate(lat, lon)
        val altitude = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }?.toDouble()
        require(altitude == null || altitude.isFinite())
        return TrackPoint(lat, lon, altitude)
    }
    private fun Element.kmlChildren(name: String): List<Element> = (0 until childNodes.length).mapNotNull { index ->
        (childNodes.item(index) as? Element)?.takeIf { it.localName == name && it.namespaceURI == KML_NS }
    }
    private fun Element.kmlChildText(name: String): String? = kmlChildren(name).singleOrNull()?.textContent
    private fun Element.kmlData(name: String): String? {
        val data = kmlChildren("ExtendedData").singleOrNull()?.kmlChildren("Data")
            ?.singleOrNull { it.getAttribute("name") == name } ?: return null
        return data.kmlChildText("value")
    }
    // All values for a repeatable ExtendedData name — photos: one <Data
    // name="photo"> entry per photo on the Placemark.
    private fun Element.kmlDataList(name: String): List<String> {
        val data = kmlChildren("ExtendedData").singleOrNull()?.kmlChildren("Data")
            ?.filter { it.getAttribute("name") == name } ?: return emptyList()
        return data.mapNotNull { it.kmlChildText("value") }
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
                // A-P3-3: floor the depth counter. Excess closing brackets drove
                // depth negative, after which genuinely deep nesting passed the
                // cap check before Json.parseToJsonElement ran.
                ']', '}' -> { depth--; require(depth >= 0) { "Spatial JSON has unbalanced closing brackets" } }
            }
        }
        return Json.parseToJsonElement(text)
    }
}
