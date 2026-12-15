// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.opengl.EGL14
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.huntingdog.R
import com.huntingdog.core.map.*
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.vault.*
import kotlinx.serialization.json.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.*
import org.maplibre.android.storage.FileSource
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.roundToInt

// A-P3-22 / HD-17: bottom-sheet camera padding, in dp. The sheet height is
// not measurable from the canvas; 320 dp is the documented default and is
// clamped to half the screen on short (landscape) windows. A measured
// overlap is a follow-up.
private const val SHEET_PADDING_DP = 320

/**
 * HD-17: camera padding for a VISIBLE bottom sheet, clamped so a short
 * screen never gives the sheet more than half its height.
 */
internal fun sheetCameraPaddingDp(sheetVisible: Boolean, screenHeightDp: Int): Int {
    if (!sheetVisible) return 0
    return SHEET_PADDING_DP.coerceAtMost(screenHeightDp.coerceAtLeast(0) / 2)
}

/**
 * HD-30: the camera fields that survive Map leaving composition.
 */
internal data class MapCameraSnapshot(
    val lat: Double,
    val lon: Double,
    val zoom: Double,
    val tilt: Double,
    val bearing: Double
)

/**
 * HD-30: in-process camera memory for the map renderer, which is recreated
 * every time the Map tab re-enters composition. It is deliberately a plain
 * process-memory object: private coordinates are never written to ordinary
 * UI preferences (layer mode and pack id stay in MapLayerPreferences, which
 * is coordinate-free). [userMoved] records an intentional gesture so a later
 * first fix cannot yank the view away, and [centeredOnFix] keeps a restored
 * view from auto-centering again. [lastAppliedPackId] keeps a recreated
 * renderer from re-applying the same pack's opening camera. Cleared only by
 * process death or [MapCameraMemory.clear].
 */
internal object MapCameraMemory {
    private var snapshot: MapCameraSnapshot? = null
    var userMoved: Boolean = false
    var centeredOnFix: Boolean = false
    var lastAppliedPackId: String? = null

    fun restore(): MapCameraSnapshot? = snapshot

    fun record(lat: Double, lon: Double, zoom: Double, tilt: Double, bearing: Double) {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        snapshot = MapCameraSnapshot(lat, lon, zoom, tilt, bearing)
    }

    fun clear() {
        snapshot = null
        userMoved = false
        centeredOnFix = false
        lastAppliedPackId = null
    }
}

object MapGlSupport {
    fun available(context: Context): Boolean {
        if ((context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).deviceConfigurationInfo.reqGlEsVersion < 0x20000) return false
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        return try {
            if (!EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)) false else {
                val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
                val count = IntArray(1)
                EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, configs, 0, 1, count, 0) &&
                    count[0] > 0
            }
        } finally { EGL14.eglTerminate(display) }
    }
}

@Composable
fun NativeMapCanvas(
    styleJson: String, pins: List<VaultPin>, tracks: List<BreadcrumbTrack>, lands: List<PublicLand>,
    night: Boolean, wind: Double?, activeStandId: String?, now: Long,
    pack: OfflineMapPack?,
    onDrop: (Double, Double) -> Unit, onSelect: (String) -> Unit, modifier: Modifier = Modifier,
    reconWaypoints: List<ReconWaypoint> = emptyList(),
    reconHome: GeoCoordinate? = null,
    userLocation: GeoCoordinate? = null,
    locationAccuracyM: Float? = null,
    headingDeg: Double? = null,
    guidanceTarget: GeoCoordinate? = null,
    centerSignal: Long = 0L,
    northUpSignal: Long = 0L,
    allowLiveTiles: Boolean = true,
    // A-P3-22: true while any bottom sheet is open, so the camera focal point
    // moves up and a selected pin does not sit under the sheet.
    sheetOpen: Boolean = false
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var failure by remember { mutableStateOf<String?>(null) }
    val drop by rememberUpdatedState(onDrop)
    val select by rememberUpdatedState(onSelect)
    val allowLiveTilesRef = remember { java.util.concurrent.atomic.AtomicBoolean(allowLiveTiles) }
    SideEffect { allowLiveTilesRef.set(allowLiveTiles) }
    val view = remember {
        try {
            if (!MapGlSupport.available(context)) null else {
                MapLibre.getInstance(context)
                FileSource.getInstance(context).setResourceTransform { _, url ->
                    if (url.startsWith("asset://") || url.startsWith("file://") ||
                        (allowLiveTilesRef.get() && LiveMapStyle.isAllowedLiveTileUrl(url)) ||
                        url.startsWith("pmtiles://file://") || url.startsWith("mbtiles:///")) url
                    else "asset://map/blocked-resource"
                }
                MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).also { it.onCreate(null) }
            }
        } catch (_: LinkageError) { null }
        catch (_: RuntimeException) { null }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Style?>(null) }
    DisposableEffect(view, owner) {
        var started = false
        var resumed = false
        fun sync() {
            if (view == null) return
            val state = owner.lifecycle.currentState
            if (!state.isAtLeast(Lifecycle.State.RESUMED) && resumed) { view.onPause(); resumed = false }
            if (!state.isAtLeast(Lifecycle.State.STARTED) && started) { view.onStop(); started = false }
            if (state.isAtLeast(Lifecycle.State.STARTED) && !started) { view.onStart(); started = true }
            if (state.isAtLeast(Lifecycle.State.RESUMED) && !resumed) { view.onResume(); resumed = true }
        }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        val memory = object : android.content.ComponentCallbacks {
            override fun onConfigurationChanged(configuration: android.content.res.Configuration) = Unit
            override fun onLowMemory() { view?.onLowMemory() }
        }
        context.applicationContext.registerComponentCallbacks(memory)
        owner.lifecycle.addObserver(observer)
        sync()
        view?.addOnDidFailLoadingMapListener { failure = "Offline map could not be rendered. Pins remain available below." }
        view?.getMapAsync { ready ->
            map = ready
            // HD-30: restore the last in-process view (target, zoom, tilt,
            // rotation) instead of resetting to the opening camera. A
            // restored view counts as centered, so the first fix holds.
            val remembered = MapCameraMemory.restore()
            if (remembered != null) {
                ready.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(remembered.lat, remembered.lon))
                    .zoom(remembered.zoom)
                    .tilt(remembered.tilt)
                    .bearing(remembered.bearing)
                    .build()
                MapCameraMemory.centeredOnFix = true
            } else {
                ready.cameraPosition = CameraPosition.Builder().target(LatLng(46.0, -94.5)).zoom(6.0).build()
            }
            // HD-30: an intentional gesture outranks the first-fix follow;
            // every settled camera is remembered for the next composition.
            ready.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    MapCameraMemory.userMoved = true
                }
            }
            ready.addOnCameraIdleListener { rememberCamera(ready) }
            // HD-08: MapLibre's built-in attribution is an expandable control
            // (credit hidden behind a toggle), so it stays off here. The map
            // screen draws its own always-visible provider credit line, with
            // the full source details one tap away.
            ready.uiSettings.isAttributionEnabled = false
            ready.uiSettings.isLogoEnabled = false
            ready.addOnMapLongClickListener { point -> drop(point.latitude, point.longitude); true }
            ready.addOnMapClickListener { point ->
                // A-P3-21: 48 dp touch slop — query a box around the tap, not
                // the exact point. Glove/field taps on the 8 dp pin circles
                // missed with exact-point hit-testing.
                val screen = ready.projection.toScreenLocation(point)
                val slop = 24f * context.resources.displayMetrics.density
                val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
                val hit = ready.queryRenderedFeatures(box, "tactical-pins").firstOrNull()
                hit?.getStringProperty("id")?.let(select)
                hit != null
            }
        }
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.applicationContext.unregisterComponentCallbacks(memory)
            // HD-30: keep the view the user was looking at across the tab change.
            map?.let { rememberCamera(it) }
            if (resumed) view?.onPause()
            if (started) view?.onStop()
            view?.onDestroy()
        }
    }
    LaunchedEffect(map, styleJson) {
        loaded = null
        map?.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            // Glyph-per-layer pin symbols (REA 1C, Meshtastic ideas-only):
            // one SymbolLayer per distinct glyph, ids derived from the
            // glyph's code points so they stay id-safe. Built-in pin types
            // keep their bundled drawables — the drawable is registered
            // under the glyph's image id, so the rendered pin is unchanged;
            // arbitrary (mesh-supplied) glyphs are rasterized on demand in
            // the pins effect below.
            MapGlyphRegistry.defaultGlyphsByType().forEach { (type, glyph) ->
                val imageId = MapGlyphRegistry.imageIdForGlyph(glyph)
                if (style.getImage(imageId) == null) {
                    BitmapFactory.decodeResource(context.resources, PinIconCatalog.drawableFor(type))?.let {
                        style.addImage(imageId, it)
                    }
                }
            }
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_pin_drone)?.let {
                style.addImage("recon-drone", it)
            }
            style.addSource(GeoJsonSource("vault-pins"))
            style.addSource(GeoJsonSource("public-lands"))
            style.addSource(GeoJsonSource("scent-cone"))
            style.addSource(GeoJsonSource("geofence-zones"))
            style.addSource(GeoJsonSource("vault-tracks"))
            style.addSource(GeoJsonSource("recon-points"))
            style.addSource(GeoJsonSource("recon-path"))
            style.addSource(GeoJsonSource("user-location"))
            style.addSource(GeoJsonSource("user-heading"))
            style.addSource(GeoJsonSource("bearing-guidance"))
            style.addLayer(FillLayer("scent-overlay", "scent-cone").withProperties(
                fillColor(if (night) "#FF3B30" else "#FFB74D"), fillOpacity(0.25f)))
            // Geofence zones (REA wave 2, item 02): ground polygons drawn
            // underneath their pin's marker, so a marker is never hidden
            // behind its own boundary fill. Added before the pin layers,
            // so zones sit below markers. Rings come from the single decode
            // source (GeofenceModel.decode), never parsed here.
            style.addLayer(FillLayer("geofence-zone-fill", "geofence-zones").withProperties(
                fillColor(if (night) "#FF3B30" else "#FFB74D"), fillOpacity(0.18f)))
            style.addLayer(LineLayer("geofence-zone-outline", "geofence-zones").withProperties(
                lineColor(if (night) "#FF3B30" else "#FF9800"), lineWidth(2f)))
            style.addLayer(LineLayer("breadcrumb-lines", "vault-tracks").withProperties(
                lineColor(if (night) "#FF3B30" else "#81D4FA"), lineWidth(3f)))
            style.addLayer(CircleLayer("mn-public-lands", "public-lands").withProperties(
                circleColor(if (night) "#FF3B30" else "#5EC278"), circleRadius(5f)))
            style.addLayer(CircleLayer("tactical-pins", "vault-pins").withProperties(
                circleColor(Expression.get("color")), circleRadius(8f),
                circleStrokeColor(if (night) "#FF3B30" else "#FFFFFF"), circleStrokeWidth(1.5f)))
            style.addLayer(LineLayer("recon-path-line", "recon-path").withProperties(
                lineColor(if (night) "#FF3B30" else "#FF9800"), lineWidth(3f)))
            // One SymbolLayer per glyph, in deterministic code-point order,
            // each filtered to the features carrying that glyph. MapLibre
            // binds one image per layer, so the glyphs are grouped.
            GlyphLayerPlan.plan(MapGlyphLayer.TACTICAL_PINS, MapGlyphRegistry.defaultGlyphs()).forEach { spec ->
                style.addLayer(SymbolLayer(spec.layerId, spec.sourceId).withProperties(
                    iconImage(spec.imageId), iconSize(0.16f), iconAllowOverlap(true))
                    .withFilter(Expression.eq(Expression.get("glyph"), Expression.literal(spec.glyph))))
            }
            style.addLayer(SymbolLayer("recon-waypoint-symbols", "recon-points").withProperties(
                iconImage(Expression.get("icon")), iconSize(0.16f), iconAllowOverlap(true)))
            style.addLayer(CircleLayer("location-accuracy", "user-location").withProperties(
                circleColor("#448AFF"), circleOpacity(0.18f),
                circleRadius(Expression.get("radius"))))
            style.addLayer(LineLayer("location-heading", "user-heading").withProperties(
                lineColor("#1976D2"), lineWidth(3f)))
            style.addLayer(CircleLayer("location-puck", "user-location").withProperties(
                circleColor("#1976D2"), circleRadius(9f),
                circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
            style.addLayer(LineLayer("bearing-guidance-line", "bearing-guidance").withProperties(
                lineColor("#FFD54F"), lineWidth(2.5f), lineOpacity(0.85f)))
            loaded = style
            failure = null
        }
    }
    LaunchedEffect(map, pack?.id) {
        val readyMap = map ?: return@LaunchedEffect
        val local = pack
        if (local == null) {
            // Leaving the offline layer forgets the applied pack, so choosing
            // it again re-centers on its region.
            MapCameraMemory.lastAppliedPackId = null
            return@LaunchedEffect
        }
        // HD-30: only a pack CHANGE re-centers. Returning from another tab
        // recreates the renderer with the same pack, and the remembered view
        // must win over re-applying the pack's opening camera.
        if (MapCameraMemory.lastAppliedPackId == local.id) return@LaunchedEffect
        MapCameraMemory.lastAppliedPackId = local.id
        readyMap.cameraPosition = CameraPosition.Builder()
            .target(LatLng(local.details.centerLat.coerceIn(-85.0, 85.0), local.details.centerLon))
            .zoom(local.details.zoom).build()
        rememberCamera(readyMap)
    }
    LaunchedEffect(loaded, pins, lands, tracks, wind, activeStandId, now, night) {
        val style = loaded ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>("vault-pins")?.setGeoJson(collection(pins.map { pin ->
            val color = if (night) "#FF3B30" else if (pin.type == PinType.TRAP) when (TrapCheckStatus.evaluate(pin, now).state) {
                TrapState.OK -> "#66BB6A"; TrapState.DUE_SOON -> "#FFB300"; TrapState.OVERDUE -> "#EF5350"
            } else "#90CAF9"
            feature(point(pin.lat, pin.lon), buildJsonObject {
                put("id", pin.id); put("color", color); put("glyph", MapGlyphRegistry.glyphForPin(pin))
            })
        }))
        style.getSourceAs<GeoJsonSource>("public-lands")?.setGeoJson(collection(lands.map {
            feature(point(it.centerLat, it.centerLon), buildJsonObject { put("name", it.name) })
        }))
        style.getSourceAs<GeoJsonSource>("vault-tracks")?.setGeoJson(collection(tracks.map { track ->
            feature(buildJsonObject {
                put("type", "LineString")
                put("coordinates", buildJsonArray { track.points.forEach { add(buildJsonArray { add(it.lon); add(it.lat) }) } })
            })
        }))
        val stand = pins.firstOrNull { it.id == activeStandId && it.type == PinType.STAND_BLIND }
        style.getSourceAs<GeoJsonSource>("scent-cone")?.setGeoJson(
            if (stand != null && wind != null && wind.isFinite()) WindConeGeometry.geoJson(stand.lat, stand.lon, wind) else collection(emptyList()))
        // Arbitrary (mesh-supplied) glyphs: rasterize each new glyph into a
        // style image and add one SymbolLayer per glyph, the same shape as
        // the defaults above. Guarded by getImage/getLayer so re-runs are
        // no-ops; the style-load effect re-adds the defaults on style
        // change and this effect re-runs on `loaded`, so dynamic layers
        // come back with them.
        val dynamicGlyphs = pins.map { MapGlyphRegistry.glyphForPin(it) }.toSet() - MapGlyphRegistry.defaultGlyphs()
        dynamicGlyphs.forEach { glyph ->
            val imageId = MapGlyphRegistry.imageIdForGlyph(glyph)
            if (style.getImage(imageId) == null) {
                style.addImage(imageId, GlyphRasterizer.rasterize(glyph))
            }
            val spec = GlyphLayerPlan.specFor(MapGlyphLayer.TACTICAL_PINS, glyph)
            if (style.getLayer(spec.layerId) == null) {
                style.addLayer(SymbolLayer(spec.layerId, spec.sourceId).withProperties(
                    iconImage(spec.imageId), iconSize(0.16f), iconAllowOverlap(true))
                    .withFilter(Expression.eq(Expression.get("glyph"), Expression.literal(glyph))))
            }
        }
    }
    // Geofence zones (REA wave 2, item 02): one ground polygon per ring of
    // each geofenced pin, fed by the single decode source. Pins without a
    // geofence contribute nothing, so their rendering is unchanged.
    LaunchedEffect(loaded, pins) {
        val style = loaded ?: return@LaunchedEffect
        val zoneFeatures = pins.flatMap { pin ->
            val geofence = GeofenceModel.decode(pin) ?: return@flatMap emptyList()
            geofence.polygonRings(pin.lat, pin.lon).map { ring ->
                feature(polygon(ring), buildJsonObject { put("id", pin.id) })
            }
        }
        style.getSourceAs<GeoJsonSource>("geofence-zones")?.setGeoJson(collection(zoneFeatures))
    }
    LaunchedEffect(loaded, reconWaypoints, reconHome) {
        val style = loaded ?: return@LaunchedEffect
        val pointFeatures = mutableListOf<JsonObject>()
        reconHome?.let { home ->
            pointFeatures += feature(point(home.lat, home.lon), buildJsonObject { put("icon", "recon-drone") })
        }
        reconWaypoints.forEach { waypoint ->
            pointFeatures += feature(point(waypoint.lat, waypoint.lon), buildJsonObject { put("icon", "recon-drone") })
        }
        style.getSourceAs<GeoJsonSource>("recon-points")?.setGeoJson(collection(pointFeatures))
        val pathPoints = reconHome?.let { listOf(it) }.orEmpty() + reconWaypoints.map { GeoCoordinate(it.lat, it.lon) }
        val pathFeature = if (pathPoints.size >= 2) {
            listOf(
                feature(
                    buildJsonObject {
                        put("type", "LineString")
                        put("coordinates", buildJsonArray {
                            pathPoints.forEach { coordinate -> add(buildJsonArray { add(coordinate.lon); add(coordinate.lat) }) }
                        })
                    }
                )
            )
        } else {
            emptyList()
        }
        style.getSourceAs<GeoJsonSource>("recon-path")?.setGeoJson(collection(pathFeature))
    }
    LaunchedEffect(loaded, userLocation, locationAccuracyM, headingDeg) {
        val style = loaded ?: return@LaunchedEffect
        if (userLocation == null) {
            style.getSourceAs<GeoJsonSource>("user-location")?.setGeoJson(collection(emptyList()))
            style.getSourceAs<GeoJsonSource>("user-heading")?.setGeoJson(collection(emptyList()))
            return@LaunchedEffect
        }
        val zoom = map?.cameraPosition?.zoom ?: 15.0
        val latitudeCos = kotlin.math.cos(Math.toRadians(userLocation.lat)).coerceAtLeast(1e-6)
        val metersPerPixel = 156543.03392 * latitudeCos /
            Math.pow(2.0, zoom)
        val radiusPx = ((locationAccuracyM ?: 25f) / metersPerPixel.toFloat()).coerceIn(10f, 220f)
        style.getSourceAs<GeoJsonSource>("user-location")?.setGeoJson(collection(listOf(
            feature(point(userLocation.lat, userLocation.lon), buildJsonObject { put("radius", radiusPx) })
        )))
        val headingFeatures = if (headingDeg != null && headingDeg.isFinite()) {
            val bearingRad = Math.toRadians(headingDeg)
            val tipLat = userLocation.lat + (120.0 * kotlin.math.cos(bearingRad)) / 111320.0
            val tipLon = userLocation.lon + (120.0 * kotlin.math.sin(bearingRad)) /
                (111320.0 * latitudeCos)
            listOf(feature(buildJsonObject {
                put("type", "LineString")
                put("coordinates", buildJsonArray {
                    add(buildJsonArray { add(userLocation.lon); add(userLocation.lat) })
                    add(buildJsonArray { add(tipLon); add(tipLat) })
                })
            }))
        } else {
            emptyList()
        }
        style.getSourceAs<GeoJsonSource>("user-heading")?.setGeoJson(collection(headingFeatures))
    }
    // Bearing-guidance line: observer fix -> selected target pin. Drawn only
    // while a guidance target is active; empty otherwise.
    LaunchedEffect(loaded, userLocation, guidanceTarget) {
        val style = loaded ?: return@LaunchedEffect
        val lineFeatures = if (userLocation != null && guidanceTarget != null) {
            listOf(feature(buildJsonObject {
                put("type", "LineString")
                put("coordinates", buildJsonArray {
                    add(buildJsonArray { add(userLocation.lon); add(userLocation.lat) })
                    add(buildJsonArray { add(guidanceTarget.lon); add(guidanceTarget.lat) })
                })
            }))
        } else {
            emptyList()
        }
        style.getSourceAs<GeoJsonSource>("bearing-guidance")?.setGeoJson(collection(lineFeatures))
    }
    var lastNorthUpSignal by remember { mutableLongStateOf(0L) }
    // A-P3-22 / HD-17: camera padding for a VISIBLE bottom sheet. The fixed
    // 320 dp is clamped on short screens; when no sheet is open the padding
    // is 0 and behaviour is unchanged. A measured overlap is a follow-up.
    val sheetPaddingDp = sheetCameraPaddingDp(sheetOpen, context.resources.configuration.screenHeightDp)
    LaunchedEffect(map, sheetPaddingDp) {
        val readyMap = map ?: return@LaunchedEffect
        readyMap.setPadding(0, 0, 0, (sheetPaddingDp * context.resources.displayMetrics.density).roundToInt())
    }
    LaunchedEffect(map, northUpSignal) {
        val readyMap = map ?: return@LaunchedEffect
        if (northUpSignal > 0 && northUpSignal != lastNorthUpSignal) {
            lastNorthUpSignal = northUpSignal
            val northUp = CameraPosition.Builder(readyMap.cameraPosition).bearing(0.0).build()
            readyMap.animateCamera(CameraUpdateFactory.newCameraPosition(northUp), 400)
        }
    }
    var lastCenterSignal by remember { mutableLongStateOf(0L) }
    LaunchedEffect(map, userLocation, centerSignal) {
        val readyMap = map ?: return@LaunchedEffect
        val loc = userLocation ?: return@LaunchedEffect
        val requested = centerSignal != lastCenterSignal
        // HD-30: a remembered view or an intentional pan is held; only an
        // explicit recenter (or the very first fix with no interaction)
        // moves the camera.
        val mayFollowFix = !MapCameraMemory.userMoved && !MapCameraMemory.centeredOnFix
        if (requested || mayFollowFix) {
            val zoom = readyMap.cameraPosition.zoom.coerceAtLeast(15.0)
            readyMap.animateCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(loc.lat, loc.lon), zoom), 600
            )
            MapCameraMemory.centeredOnFix = true
            lastCenterSignal = centerSignal
        }
    }
    Box(modifier) {
        if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (view == null || failure != null) Text(failure ?: "OpenGL unavailable. Use coordinate pin entry and offline pack management below.")
    }
}

/** HD-30: copies a live camera into the in-process memory. */
private fun rememberCamera(map: MapLibreMap) {
    val position = map.cameraPosition
    val target = position.target ?: return
    MapCameraMemory.record(
        lat = target.latitude,
        lon = target.longitude,
        zoom = position.zoom,
        tilt = position.tilt,
        bearing = position.bearing
    )
}

private fun point(lat: Double, lon: Double) = buildJsonObject {
    put("type", "Point"); put("coordinates", buildJsonArray { add(lon); add(lat) })
}
private fun polygon(ring: List<GeoCoordinate>) = buildJsonObject {
    put("type", "Polygon")
    put("coordinates", buildJsonArray {
        add(buildJsonArray { ring.forEach { add(buildJsonArray { add(it.lon); add(it.lat) }) } })
    })
}
private fun feature(geometry: JsonObject, properties: JsonObject = JsonObject(emptyMap())) = buildJsonObject {
    put("type", "Feature"); put("geometry", geometry); put("properties", properties)
}
private fun collection(features: List<JsonObject>) = buildJsonObject {
    put("type", "FeatureCollection"); put("features", JsonArray(features))
}.toString()
