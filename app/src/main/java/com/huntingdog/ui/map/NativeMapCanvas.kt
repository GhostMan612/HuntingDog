// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.opengl.EGL14
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.huntingdog.R
import com.huntingdog.core.map.*
import com.huntingdog.core.recon.ReconWaypoint
import com.huntingdog.data.atlas.PublicLand
import com.huntingdog.data.vault.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import java.util.Locale
import kotlin.math.roundToInt

// A-P3-22 / HD-17: bottom-sheet camera padding, in dp. 320 dp is the
// fallback before a sheet has been measured (or for sheets whose content
// this screen does not own); once the visible sheet reports its real
// height the padding follows that measured overlap instead.
private const val SHEET_PADDING_DP = 320

/**
 * HD-17: camera padding for a VISIBLE bottom sheet, clamped so a short
 * screen never gives the sheet more than half its height.
 */
internal fun sheetCameraPaddingDp(sheetVisible: Boolean, screenHeightDp: Int): Int =
    measuredSheetCameraPaddingDp(sheetVisible, measuredHeightDp = null, screenHeightDp)

/**
 * HD-17 measured overlap: padding follows the visible sheet's measured
 * height, clamped to half the screen so a tall sheet on a short
 * (landscape) window cannot push the focal point off the map. A missing
 * or non-positive measurement (sheet not laid out yet) falls back to the
 * documented default; no visible sheet always means zero, so padding can
 * never stick after a sheet closes.
 */
internal fun measuredSheetCameraPaddingDp(
    sheetVisible: Boolean,
    measuredHeightDp: Int?,
    screenHeightDp: Int
): Int {
    if (!sheetVisible) return 0
    val cap = screenHeightDp.coerceAtLeast(0) / 2
    val wanted = measuredHeightDp?.takeIf { it > 0 } ?: SHEET_PADDING_DP
    return wanted.coerceAtMost(cap)
}

/**
 * HD-31: metres covered by one screen pixel at [latitudeDeg] and [zoom] -
 * the Web-Mercator ground resolution MapLibre projects with, clamped to the
 * Mercator latitude limit so a polar coordinate stays finite.
 */
internal fun metersPerPixel(latitudeDeg: Double, zoom: Double): Double {
    if (!latitudeDeg.isFinite() || !zoom.isFinite()) return Double.NaN
    val clampedLat = latitudeDeg.coerceIn(-85.0, 85.0)
    val cosLat = kotlin.math.cos(Math.toRadians(clampedLat))
    return 156543.03392 * cosLat / Math.pow(2.0, zoom)
}

/**
 * HD-31: the drawn accuracy-halo radius plus whether the illustrative
 * clamp is active. A clamped circle is not an exact boundary - the scale
 * readout says so instead of implying precision it does not have.
 */
internal data class AccuracyHalo(val radiusPx: Float, val clamped: Boolean)

internal fun accuracyHaloPx(
    accuracyMeters: Float?,
    metersPerPixel: Double,
    minPx: Float = 10f,
    maxPx: Float = 220f
): AccuracyHalo {
    val accuracy = accuracyMeters?.takeIf { it.isFinite() && it >= 0f } ?: 25f
    if (!metersPerPixel.isFinite() || metersPerPixel <= 0.0) return AccuracyHalo(minPx, clamped = true)
    val raw = (accuracy / metersPerPixel).toFloat()
    return when {
        raw < minPx -> AccuracyHalo(minPx, clamped = true)
        raw > maxPx -> AccuracyHalo(maxPx, clamped = true)
        else -> AccuracyHalo(raw, clamped = false)
    }
}

/**
 * HD-31: a round scale distance (1/2/5 x 10^n) no larger than [rawMeters],
 * for the map's scale bar label.
 */
internal fun niceScaleDistance(rawMeters: Double): Double {
    if (!rawMeters.isFinite() || rawMeters <= 0.0) return 0.0
    val exponent = kotlin.math.floor(Math.log10(rawMeters))
    val base = Math.pow(10.0, exponent)
    val step = listOf(1.0, 2.0, 5.0, 10.0).lastOrNull { it * base <= rawMeters } ?: 1.0
    return step * base
}

/** HD-32: a screen-space point in pixels. Pure, so the ranking is JVM-testable. */
internal data class ScreenPoint(val x: Float, val y: Float) {
    fun distanceSquaredTo(other: ScreenPoint): Float {
        val dx = x - other.x
        val dy = y - other.y
        return dx * dx + dy * dy
    }
}

/**
 * HD-32: ranks every feature inside the 48 dp touch box by projected
 * distance from the tap, so the nearest pin is first instead of whichever
 * feature the renderer happened to return first.
 */
internal fun rankPinCandidates(
    hits: List<Pair<String, ScreenPoint>>,
    tap: ScreenPoint
): List<Pair<String, Float>> = hits
    .map { (id, point) -> id to point.distanceSquaredTo(tap) }
    .sortedBy { it.second }
    .distinctBy { it.first }

/**
 * HD-32: more than one pin inside the box is ambiguous while the runner-up
 * is still within the slop radius. Then the caller shows a short list
 * instead of silently selecting the first hit.
 */
internal fun selectionIsAmbiguous(rankedDistancesSquared: List<Float>, slopPx: Float): Boolean =
    rankedDistancesSquared.size >= 2 && rankedDistancesSquared[1] <= slopPx * slopPx

/**
 * HD-33: per-source payload memo. Each map source keeps its own immutable
 * serialized geometry, so a wind edit (scent cone) never rebuilds the track
 * payload, and a minute tick (pin trap colors) never rebuilds public lands.
 * The map style effects are keyed on these strings instead of on every
 * input at once.
 */
internal class SourcePayloadCache {
    private val entries = mutableMapOf<String, Pair<Any?, String>>()

    // HD-33: preparation now runs on a background dispatcher, and a cancelled
    // preparation can overlap the next one. The memo is tiny and the lock is
    // held for one map read/write, so serializing access costs nothing next to
    // the JSON serialization it protects.
    @Synchronized
    fun <T> payload(source: String, input: T, build: (T) -> String): String {
        val cached = entries[source]
        if (cached != null && cached.first == input) return cached.second
        val built = build(input)
        entries[source] = input to built
        return built
    }

    @Synchronized
    fun cachedSources(): Set<String> = entries.keys.toSet()
}

/**
 * HD-33: everything the map sources are serialized from. A data class so
 * produceState restarts only when one of these inputs actually changes.
 */
internal data class MapPayloadInputs(
    val pins: List<VaultPin>,
    val lands: List<PublicLand>,
    val tracks: List<BreadcrumbTrack>,
    val activeStandId: String?,
    val wind: Double?,
    val night: Boolean,
    val now: Long
)

/** HD-33: the immutable serialized payload of each map source. */
internal data class MapPayloads(
    val pins: String,
    val lands: String,
    val tracks: String,
    val scent: String
)

/**
 * HD-33: pure payload preparation through the per-source memo. Dispatcher
 * free, so it can run off the composition thread; the cache guarantees a
 * source whose inputs did not change is not serialized again.
 */
internal fun prepareMapPayloads(cache: SourcePayloadCache, inputs: MapPayloadInputs): MapPayloads {
    val pinPayload = cache.payload("vault-pins", Triple(inputs.pins, inputs.night, inputs.now)) { (pinList, isNight, stamp) ->
        collection(pinList.map { pin ->
            val trapState = if (pin.type == PinType.TRAP) TrapCheckStatus.evaluate(pin, stamp).state else null
            val color = if (isNight) "#FF3B30" else when (trapState) {
                TrapState.OK -> "#66BB6A"
                TrapState.DUE_SOON -> "#FFB300"
                TrapState.OVERDUE -> "#EF5350"
                null -> "#90CAF9"
            }
            // HD-34: trap urgency is also encoded in the radius, so red-light
            // mode (where every pin is red) still distinguishes the states
            // without relying on hue alone.
            val radius = when (trapState) {
                TrapState.OK -> 7f
                TrapState.DUE_SOON -> 8.5f
                TrapState.OVERDUE -> 10f
                null -> 8f
            }
            feature(point(pin.lat, pin.lon), buildJsonObject {
                put("id", pin.id); put("color", color)
                put("glyph", MapGlyphRegistry.glyphForPin(pin)); put("radius", radius)
            })
        })
    }
    val landPayload = cache.payload("public-lands", inputs.lands) { landList ->
        collection(landList.map {
            feature(point(it.centerLat, it.centerLon), buildJsonObject { put("name", it.name) })
        })
    }
    val trackPayload = cache.payload("vault-tracks", inputs.tracks) { trackList ->
        collection(trackList.map { track ->
            feature(buildJsonObject {
                put("type", "LineString")
                put("coordinates", buildJsonArray { track.points.forEach { add(buildJsonArray { add(it.lon); add(it.lat) }) } })
            })
        })
    }
    val scentPayload = cache.payload("scent-cone", Triple(inputs.pins, inputs.activeStandId, inputs.wind)) { (pinList, standId, windDeg) ->
        val stand = pinList.firstOrNull { it.id == standId && it.type == PinType.STAND_BLIND }
        if (stand != null && windDeg != null && windDeg.isFinite()) {
            WindConeGeometry.geoJson(stand.lat, stand.lon, windDeg)
        } else {
            collection(emptyList())
        }
    }
    return MapPayloads(pinPayload, landPayload, trackPayload, scentPayload)
}

/**
 * HD-33: prepares the payloads away from the caller's thread. The default is
 * Dispatchers.Default; the parameter exists so a test can prove the build is
 * actually dispatched instead of running inline.
 */
internal suspend fun prepareMapPayloadsOffMain(
    cache: SourcePayloadCache,
    inputs: MapPayloadInputs,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
): MapPayloads = withContext(dispatcher) { prepareMapPayloads(cache, inputs) }

/**
 * HD-33: a bounded LRU for decoded bitmaps. The style re-load path decodes
 * the same default glyph drawables every time; keeping at most [maxEntries]
 * of them bounds memory while avoiding the repeat decode.
 */
internal class BoundedLruCache<K, V>(private val maxEntries: Int) {
    init { require(maxEntries > 0) { "maxEntries must be positive" } }

    private val entries = object : LinkedHashMap<K, V>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxEntries
    }

    fun get(key: K): V? = entries[key]
    fun put(key: K, value: V): V? = entries.put(key, value)
    fun size(): Int = entries.size
    fun clear() = entries.clear()
}

/**
 * HD-34: the map's overlay colors for day and red-light mode. Red-light
 * mode never paints blue, white or yellow: the puck, heading, stroke and
 * guidance line all stay in the red family, and the guidance line is
 * dashed so it is still distinguishable from the heading spoke by shape.
 * Night values are also capped at green/blue <= 0.55 (the #122 dialog
 * leak class): pale salmon such as #FFB4AB is red-dominant on paper but
 * still puts real green/blue light into night-vision mode. #E87F72 is
 * the capped step, ~7.2:1 on the night basemap.
 */
internal data class MapOverlayColors(
    val puck: String,
    val puckStroke: String,
    val heading: String,
    val guidance: String,
    val accuracy: String,
    val guidanceDashed: Boolean
)

internal fun mapOverlayColors(night: Boolean): MapOverlayColors = if (night) {
    MapOverlayColors(
        puck = "#FF3B30",
        puckStroke = "#2A0000",
        heading = "#FF8A80",
        guidance = "#E87F72",
        accuracy = "#FF3B30",
        guidanceDashed = true
    )
} else {
    MapOverlayColors(
        puck = "#1976D2",
        puckStroke = "#FFFFFF",
        heading = "#1976D2",
        guidance = "#FFD54F",
        accuracy = "#448AFF",
        guidanceDashed = false
    )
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
    sheetOpen: Boolean = false,
    // HD-17: measured height of the visible sheet, when the caller owns its
    // content and can measure it. Null keeps the documented default.
    sheetMeasuredHeightDp: Int? = null,
    // HD-32: several pins inside the 48 dp touch box - the caller shows a
    // short selectable list instead of guessing.
    onSelectMany: (List<String>) -> Unit = {},
    // HD-32: "Show on map" from Details - center on the pin when the signal
    // changes. The target is only read when the signal fires.
    focusTarget: GeoCoordinate? = null,
    focusSignal: Long = 0L
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var failure by remember { mutableStateOf<String?>(null) }
    val drop by rememberUpdatedState(onDrop)
    val select by rememberUpdatedState(onSelect)
    val selectMany by rememberUpdatedState(onSelectMany)
    val pinsRef by rememberUpdatedState(pins)
    val allowLiveTilesRef = remember { java.util.concurrent.atomic.AtomicBoolean(allowLiveTiles) }
    SideEffect { allowLiveTilesRef.set(allowLiveTiles) }
    // HD-33: bounded bitmap caches shared across style re-loads. The default
    // glyph drawables decode once per process composition instead of on
    // every style load, and arbitrary mesh glyphs reuse the existing
    // bounded raster cache.
    val resourceBitmaps = remember { BoundedLruCache<String, Bitmap>(maxEntries = 32) }
    val glyphBitmaps = remember { GlyphBitmapCache(maxEntries = 32) }
    // HD-31: the halo is drawn in screen pixels, so a pure zoom change must
    // refresh it. Camera idle is the one event that reports the settled zoom.
    var cameraZoom by remember { mutableFloatStateOf(15f) }
    var cameraIdleTick by remember { mutableLongStateOf(0L) }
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
            // HD-31: seed the halo's zoom before the first camera-idle event.
            cameraZoom = ready.cameraPosition.zoom.toFloat()
            // HD-30: an intentional gesture outranks the first-fix follow;
            // every settled camera is remembered for the next composition.
            ready.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    MapCameraMemory.userMoved = true
                }
            }
            ready.addOnCameraIdleListener {
                rememberCamera(ready)
                // HD-31: the accuracy halo is a screen-space circle; a pure
                // zoom change produces no sensor update, so the settled zoom
                // is what refreshes it.
                cameraZoom = ready.cameraPosition.zoom.toFloat()
                cameraIdleTick++
            }
            // HD-08: MapLibre's built-in attribution is an expandable control
            // (credit hidden behind a toggle), so it stays off here. The map
            // screen draws its own always-visible provider credit line, with
            // the full source details one tap away.
            ready.uiSettings.isAttributionEnabled = false
            ready.uiSettings.isLogoEnabled = false
            ready.addOnMapLongClickListener { point -> drop(point.latitude, point.longitude); true }
            ready.addOnMapClickListener { point ->
                // A-P3-21: 48 dp touch slop - query a box around the tap, not
                // the exact point. Glove/field taps on the 8 dp pin circles
                // missed with exact-point hit-testing.
                val screen = ready.projection.toScreenLocation(point)
                val slop = 24f * context.resources.displayMetrics.density
                val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
                // HD-32: every pin in the box is ranked by projected distance
                // from the tap. One plausible pin selects directly; several
                // are handed to the caller as a short list instead of the
                // first feature the renderer returned.
                val hits = ready.queryRenderedFeatures(box, "tactical-pins")
                    .mapNotNull { feature -> feature.getStringProperty("id") }
                    .distinct()
                    .mapNotNull { id ->
                        pinsRef.firstOrNull { it.id == id }?.let { pin ->
                            val pinScreen = ready.projection.toScreenLocation(LatLng(pin.lat, pin.lon))
                            id to ScreenPoint(pinScreen.x, pinScreen.y)
                        }
                    }
                val ranked = rankPinCandidates(hits, ScreenPoint(screen.x, screen.y))
                if (ranked.isNotEmpty()) {
                    if (selectionIsAmbiguous(ranked.map { it.second }, slop)) {
                        selectMany(ranked.take(5).map { it.first })
                    } else {
                        select(ranked.first().first)
                    }
                }
                ranked.isNotEmpty()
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
            // HD-34: in red-light mode the bundled pin bitmaps are tinted
            // into the red family instead of staying their bright day
            // colours. The tinted copy is cached in the same bounded LRU.
            fun pinBitmap(imageId: String, decode: () -> Bitmap?): Bitmap? {
                val cacheKey = if (night) "$imageId@red" else imageId
                resourceBitmaps.get(cacheKey)?.let { return it }
                val decoded = decode() ?: return null
                val result = if (night) redTinted(decoded) else decoded
                resourceBitmaps.put(cacheKey, result)
                return result
            }
            MapGlyphRegistry.defaultGlyphsByType().forEach { (type, glyph) ->
                val imageId = MapGlyphRegistry.imageIdForGlyph(glyph)
                if (style.getImage(imageId) == null) {
                    pinBitmap(imageId) { BitmapFactory.decodeResource(context.resources, PinIconCatalog.drawableFor(type)) }
                        ?.let { style.addImage(imageId, it) }
                }
            }
            val droneBitmap = pinBitmap("recon-drone") {
                BitmapFactory.decodeResource(context.resources, R.drawable.ic_pin_drone)
            }
            if (droneBitmap != null && style.getImage("recon-drone") == null) {
                style.addImage("recon-drone", droneBitmap)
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
                circleColor(Expression.get("color")), circleRadius(Expression.get("radius")),
                circleStrokeColor(if (night) "#E87F72" else "#FFFFFF"), circleStrokeWidth(1.5f)))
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
            val overlay = mapOverlayColors(night)
            style.addLayer(CircleLayer("location-accuracy", "user-location").withProperties(
                circleColor(overlay.accuracy), circleOpacity(if (night) 0.22f else 0.18f),
                circleRadius(Expression.get("radius"))))
            style.addLayer(LineLayer("location-heading", "user-heading").withProperties(
                lineColor(overlay.heading), lineWidth(3f)))
            style.addLayer(CircleLayer("location-puck", "user-location").withProperties(
                circleColor(overlay.puck), circleRadius(9f),
                circleStrokeColor(overlay.puckStroke), circleStrokeWidth(2f)))
            val guidanceLayer = LineLayer("bearing-guidance-line", "bearing-guidance").withProperties(
                lineColor(overlay.guidance), lineWidth(2.5f), lineOpacity(0.85f))
            // HD-34: red-light mode pairs the guidance color with a dashed
            // shape so it is not confused with the solid heading spoke.
            if (overlay.guidanceDashed) guidanceLayer.withProperties(lineDasharray(arrayOf(2f, 2f)))
            style.addLayer(guidanceLayer)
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
    // HD-33: one memoized payload per map source, keyed on exactly that
    // source's inputs. A wind edit only changes the scent payload; a minute
    // tick only changes the pin payload; the track payload is untouched by
    // both, so its effect never re-runs for them.
    val payloads = remember { SourcePayloadCache() }
    val payloadInputs = MapPayloadInputs(pins, lands, tracks, activeStandId, wind, night, now)
    // HD-33 (remaining gap): serializing the payloads is preparation, not
    // composition. produceState runs it on Dispatchers.Default; only the
    // finished immutable strings come back to the composition thread, and the
    // style effects below stay on the main thread.
    val prepared by produceState<MapPayloads?>(null, payloadInputs) {
        value = prepareMapPayloadsOffMain(payloads, payloadInputs)
    }
    val dynamicGlyphs = remember(pins) {
        pins.map { MapGlyphRegistry.glyphForPin(it) }.toSet() - MapGlyphRegistry.defaultGlyphs()
    }
    LaunchedEffect(loaded, prepared?.pins) {
        val payload = prepared ?: return@LaunchedEffect
        loaded?.getSourceAs<GeoJsonSource>("vault-pins")?.setGeoJson(payload.pins)
    }
    LaunchedEffect(loaded, prepared?.lands) {
        val payload = prepared ?: return@LaunchedEffect
        loaded?.getSourceAs<GeoJsonSource>("public-lands")?.setGeoJson(payload.lands)
    }
    LaunchedEffect(loaded, prepared?.tracks) {
        val payload = prepared ?: return@LaunchedEffect
        loaded?.getSourceAs<GeoJsonSource>("vault-tracks")?.setGeoJson(payload.tracks)
    }
    LaunchedEffect(loaded, prepared?.scent) {
        val payload = prepared ?: return@LaunchedEffect
        loaded?.getSourceAs<GeoJsonSource>("scent-cone")?.setGeoJson(payload.scent)
    }
    // Arbitrary (mesh-supplied) glyphs: rasterize each new glyph into a
    // style image and add one SymbolLayer per glyph, the same shape as the
    // defaults above. Guarded by getImage/getLayer so re-runs are no-ops;
    // the style-load effect re-adds the defaults on style change and this
    // effect re-runs on `loaded`, so dynamic layers come back with them.
    // The glyph bitmaps come from the bounded cache (HD-33).
    LaunchedEffect(loaded, dynamicGlyphs) {
        val style = loaded ?: return@LaunchedEffect
        dynamicGlyphs.forEach { glyph ->
            val imageId = MapGlyphRegistry.imageIdForGlyph(glyph)
            if (style.getImage(imageId) == null) {
                val rasterized = glyphBitmaps.getOrRasterize(glyph)
                // HD-34: night glyphs are red-tinted too, cached in the
                // same bounded LRU.
                val bitmap = if (night) {
                    resourceBitmaps.get("$imageId@red")
                        ?: redTinted(rasterized).also { resourceBitmaps.put("$imageId@red", it) }
                } else {
                    rasterized
                }
                style.addImage(imageId, bitmap)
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
    LaunchedEffect(loaded, userLocation, locationAccuracyM, headingDeg, cameraIdleTick) {
        val style = loaded ?: return@LaunchedEffect
        if (userLocation == null) {
            style.getSourceAs<GeoJsonSource>("user-location")?.setGeoJson(collection(emptyList()))
            style.getSourceAs<GeoJsonSource>("user-heading")?.setGeoJson(collection(emptyList()))
            return@LaunchedEffect
        }
        // HD-31: refreshed on camera idle too, so a pure zoom change updates
        // the screen-space halo instead of leaving the old radius behind.
        val mpp = metersPerPixel(userLocation.lat, cameraZoom.toDouble())
        val latitudeCos = kotlin.math.cos(Math.toRadians(userLocation.lat)).coerceAtLeast(1e-6)
        val halo = accuracyHaloPx(locationAccuracyM, mpp)
        style.getSourceAs<GeoJsonSource>("user-location")?.setGeoJson(collection(listOf(
            feature(point(userLocation.lat, userLocation.lon), buildJsonObject { put("radius", halo.radiusPx) })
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
    // A-P3-22 / HD-17: camera padding follows the visible sheet's measured
    // overlap (clamped on short screens); when no sheet is open the padding
    // is 0 and behaviour is unchanged.
    val sheetPaddingDp = measuredSheetCameraPaddingDp(
        sheetOpen, sheetMeasuredHeightDp, context.resources.configuration.screenHeightDp
    )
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
    var lastFocusSignal by remember { mutableLongStateOf(0L) }
    // HD-32: "Show on map" from Details re-centers on the pin at a readable
    // zoom. The signal, not the target alone, decides when to move, so an
    // ordinary recomposition never yanks the camera.
    LaunchedEffect(map, focusSignal) {
        val readyMap = map ?: return@LaunchedEffect
        val target = focusTarget ?: return@LaunchedEffect
        if (focusSignal <= 0L || focusSignal == lastFocusSignal) return@LaunchedEffect
        lastFocusSignal = focusSignal
        val zoom = readyMap.cameraPosition.zoom.coerceAtLeast(16.0)
        readyMap.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(target.lat, target.lon), zoom), 500
        )
        MapCameraMemory.centeredOnFix = true
    }
    Box(modifier) {
        if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (view == null || failure != null) Text(failure ?: "OpenGL unavailable. Use coordinate pin entry and offline pack management below.")
        // HD-31: numeric accuracy plus a scale-aware legend. The halo is a
        // screen-space illustration and is explicitly labelled when capped -
        // it is never presented as an exact accuracy boundary.
        userLocation?.let { location ->
            MapAccuracyReadout(
                accuracyMeters = locationAccuracyM,
                mpp = metersPerPixel(location.lat, cameraZoom.toDouble()),
                modifier = Modifier.align(Alignment.CenterStart)
            )
        }
    }
}

/**
 * HD-31: the numeric accuracy, a rounded scale bar, and an explicit
 * "halo capped" note when the drawn circle is clamped.
 */
@Composable
private fun MapAccuracyReadout(accuracyMeters: Float?, mpp: Double, modifier: Modifier = Modifier) {
    if (!mpp.isFinite() || mpp <= 0.0) return
    val halo = accuracyHaloPx(accuracyMeters, mpp)
    val density = LocalDensity.current
    val barWidthPx = with(density) { 56.dp.toPx() }
    val barMeters = niceScaleDistance(mpp * barWidthPx)
    if (barMeters <= 0.0) return
    val barWidth = with(density) { (barMeters / mpp).toFloat().toDp() }
    val color = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.padding(4.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            accuracyMeters?.takeIf { it.isFinite() }?.let { "±%.0f m".format(Locale.ROOT, it) } ?: "±? m",
            color = color,
            style = MaterialTheme.typography.labelSmall
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(barWidth).height(3.dp).background(color))
            Spacer(Modifier.width(4.dp))
            Text(
                CompassTapeMath.formatDistanceMeters(barMeters),
                color = color,
                style = MaterialTheme.typography.labelSmall
            )
        }
        if (halo.clamped) {
            Text("halo capped", color = color, style = MaterialTheme.typography.labelSmall)
        }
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

/**
 * HD-34: recolors a decoded pin bitmap into the red-light family while
 * keeping its alpha shape (SRC_IN). Only used in night mode; the result is
 * cached in the bounded LRU by the caller.
 */
private fun redTinted(source: Bitmap, colorHex: String = "#FF6B63"): Bitmap {
    val tinted = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(tinted)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = android.graphics.PorterDuffColorFilter(
            android.graphics.Color.parseColor(colorHex),
            android.graphics.PorterDuff.Mode.SRC_IN
        )
    }
    canvas.drawBitmap(source, 0f, 0f, paint)
    return tinted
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
