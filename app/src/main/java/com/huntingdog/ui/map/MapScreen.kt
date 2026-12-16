// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import com.huntingdog.core.map.BearingGuidance
import com.huntingdog.core.map.BearingGuidanceCalculator
import com.huntingdog.core.map.CompassTapeMath
import com.huntingdog.core.map.DistanceUnit
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.map.OfflineMapPack
import com.huntingdog.core.map.RemoteMarker
import com.huntingdog.core.map.RemoteMarkerOrigin
import com.huntingdog.core.map.RemoteMarkerReading
import com.huntingdog.core.map.TrapCheckStatus
import com.huntingdog.core.map.computeRemoteMarker
import com.huntingdog.core.sensors.DashboardLayout
import com.huntingdog.core.sensors.DashboardResolver
import com.huntingdog.core.sensors.FixReading
import com.huntingdog.core.sensors.FixSource
import com.huntingdog.core.sensors.FixState
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.sensors.FieldStatusStrip
import com.huntingdog.data.vault.*
import com.huntingdog.ui.FieldState
import com.huntingdog.ui.FieldViewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Tune
import com.huntingdog.ui.ai.AnimatedHoundOrb
import com.huntingdog.ui.ai.HoundOrbMode
import com.huntingdog.ui.ai.HoundOrbSheet
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import com.huntingdog.ui.theme.cyberdeck.DialTape
import com.huntingdog.ui.recon.ReconMissionSheet
import java.util.UUID
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    state: FieldState,
    model: FieldViewModel,
    nightVisionMode: Boolean,
    telemetry: FieldTelemetry,
    modifier: Modifier = Modifier,
    activityId: String? = null,
    // HD-07: the map-side full-screen state. The app bars live in the shell
    // (HuntingDogApp), so the toggle is only rendered when the shell passes
    // a callback; MapScreen itself keeps the camera, controls and credit and
    // adds safe-drawing insets when the shell hides its bars.
    fullScreen: Boolean = false,
    onToggleFullScreen: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val vaultReady = !state.vaultLoading && state.vaultError == null
    val packId = state.selectedMapPackId
    val pack = state.mapPacks.firstOrNull { it.id == packId } ?: state.mapPacks.firstOrNull()
    // HD-06: the explicit layer choice is persisted instead of living only
    // in this composition. MapScreen is dropped whenever the tab changes and
    // recreated on rotation/relaunch, so a plain remember silently fell back
    // to the activity default (Street) and re-enabled live tiles. The stored
    // choice wins until the user picks another layer; with nothing stored,
    // the activity default (REA 7G) still applies. Keyed by activity so
    // changing the activity re-applies that activity's default stack.
    val layerPreferences = remember(context) { MapLayerPreferences.forContext(context) }
    var layerMode by remember(activityId, layerPreferences) {
        mutableStateOf(
            layerPreferences.layerMode(activityId)
                ?: ActivityMapDefaults.defaultLayerMode(context, activityId)
        )
    }
    // HD-06: the pack selection lives in the view model's memory only, so a
    // relaunch would forget which offline pack was chosen. Restore it once
    // the pack list is available, and never override an explicit in-session
    // pick (selectedMapPackId is already set then).
    val restoredPackId = remember(layerPreferences) { layerPreferences.packId() }
    LaunchedEffect(restoredPackId, state.mapPacks, state.selectedMapPackId) {
        if (state.selectedMapPackId == null && restoredPackId != null &&
            state.mapPacks.any { it.id == restoredPackId }
        ) {
            model.selectMapPack(restoredPackId)
        }
    }
    val (style, styleError) = remember(layerMode, pack, nightVisionMode) {
        if (layerMode == MapLayerMode.OFFLINE) {
            runCatching { LocalMapStyle.json(context, nightVisionMode, pack, model.mapPacks) }
                .fold(
                    onSuccess = { it to null },
                    onFailure = { failure ->
                        val fallback = runCatching { LocalMapStyle.json(context, nightVisionMode, null, model.mapPacks) }.getOrNull() ?: "{}"
                        fallback to "Tile pack style failed to load: ${failure.message?.take(160) ?: "unknown error"}. Showing local markers only."
                    }
                )
        } else {
            LiveMapStyle.json(layerMode, nightVisionMode) to null
        }
    }
    var centerSignal by remember { mutableLongStateOf(0L) }
    var northUpSignal by remember { mutableLongStateOf(0L) }
    var compassMessage by remember { mutableStateOf<String?>(null) }
    var layerMenuOpen by remember { mutableStateOf(false) }
    var showTileInfo by remember { mutableStateOf(false) }
    var lastKnownLoc by remember { mutableStateOf<GeoCoordinate?>(null) }
    var lastKnownAccuracy by remember { mutableStateOf<Float?>(null) }
    var lastKnownTimeMs by remember { mutableStateOf<Long?>(null) }
    fun queryLastKnown() {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        // Coarse-only access can read the network provider but not GPS, so
        // each provider is attempted separately instead of one exception
        // aborting both.
        val loc = runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            ?: runCatching { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        if (loc != null) {
            lastKnownLoc = GeoCoordinate(loc.latitude, loc.longitude)
            lastKnownAccuracy = if (loc.hasAccuracy()) loc.accuracy else null
            lastKnownTimeMs = loc.time
        }
    }
    fun locationServicesEnabled(): Boolean {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.isLocationEnabled
        } else {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }
    fun hasLocationPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    // HD-16: coarse and fine are requested together. Android 12+ downgrades a
    // fine-only request to approximate, and asking for both is what lets the
    // user choose precise access. The result is explained instead of dropped.
    val locationPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        queryLastKnown()
        model.sensors.refreshPermissions()
        compassMessage = locationAccessMessage(
            fine = fine,
            coarse = coarse,
            locationEnabled = locationServicesEnabled(),
            hasCoordinate = telemetry.latitude != null || lastKnownLoc != null
        )
    }
    LaunchedEffect(Unit) {
        if (hasLocationPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) queryLastKnown()
    }
    // HD-02: one freshness rule for guidance, measurement and pin entry.
    // A remembered or last-known point is labelled and expires; it never
    // silently drives a bearing.
    val gnssFix = FixReading(
        latitude = telemetry.latitude,
        longitude = telemetry.longitude,
        accuracyMeters = telemetry.accuracyMeters,
        ageMs = telemetry.fixAgeMs,
        source = FixSource.GNSS
    )
    val lastKnownFix = FixReading(
        latitude = lastKnownLoc?.lat,
        longitude = lastKnownLoc?.lon,
        accuracyMeters = lastKnownAccuracy,
        ageMs = lastKnownTimeMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0) },
        source = FixSource.LAST_KNOWN
    )
    val currentFix = if (gnssFix.state != FixState.ABSENT) gnssFix else lastKnownFix
    val guidanceFix = currentFix.takeIf { it.usableForGuidance }
    val guidanceLocation = guidanceFix?.let { GeoCoordinate(it.latitude!!, it.longitude!!) }
    // Display only: the puck still shows the last coordinate, but nothing
    // downstream treats it as current.
    val telemetryLocation = if (telemetry.latitude != null && telemetry.longitude != null) {
        GeoCoordinate(telemetry.latitude, telemetry.longitude)
    } else {
        lastKnownLoc
    }
    // HD-14: only a known TRUE heading may drive relative guidance or the
    // compass tape. A magnetic-only reading is not true north, so it is never
    // substituted here; it stays in the instruments explicitly labelled as
    // magnetic. The nullable smoothed value starts empty (never 0° = north)
    // and is cleared when the reading disappears, so nothing lingers.
    val trueHeading = usableTrueHeadingDeg(telemetry.trueHeadingDeg, telemetry.headingAccuracy)
    var smoothedHeading by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(trueHeading) {
        smoothedHeading = nextSmoothedHeadingDeg(smoothedHeading, trueHeading, 0.25)
    }
    // HD-37: sheet/editor/draft state lives in a process-memory holder, not
    // in saved-instance-state. It survives rotation (the composition is
    // recreated, the process is not) but private text never enters an
    // Android Bundle. It is purged on explicit discard, on save, and when
    // the app is locked or obscured.
    var sheet by rememberMemoryState("pin.sheet") { false }
    var houndSheet by remember { mutableStateOf(false) }
    var toolsSheet by remember { mutableStateOf(false) }
    var remoteMarkerSheet by remember { mutableStateOf(false) }
    var rangefinderSheet by remember { mutableStateOf(false) }
    var legendsSheet by remember { mutableStateOf(false) }
    var reconSheet by remember { mutableStateOf(false) }
    // HD-07: telemetry is one tap away instead of permanently over the map.
    var telemetrySheet by rememberMemoryState("map.telemetry") { false }
    // HD-17: measured height of the visible sheet's content, reported by
    // MeasuredSheetContent below. Cleared the moment no sheet is visible so
    // a stale measurement can never pad the camera after close.
    var measuredSheetHeightDp by remember { mutableStateOf<Int?>(null) }
    var editing by rememberMemoryState<VaultPin?>("pin.editing") { null }
    var viewing by rememberMemoryState<VaultPin?>("pin.viewing") { null }
    // HD-32: the short candidate list when several pins sit under one tap.
    var candidateIds by remember { mutableStateOf<List<String>?>(null) }
    // HD-32: "Show on map" from Details.
    var focusTarget by remember { mutableStateOf<GeoCoordinate?>(null) }
    var focusSignal by remember { mutableLongStateOf(0L) }
    // HD-41: visible confirmation only after a committed write.
    var mapConfirmation by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(mapConfirmation) {
        if (mapConfirmation != null) { delay(2_500); mapConfirmation = null }
    }
    // HD-13: deletes are confirmed first, naming the exact record.
    var pendingDelete by remember { mutableStateOf<VaultPin?>(null) }
    // HD-17: every pin-sheet exit goes through one path, so a dismissed,
    // saved or deleted edit never leaves an invisible sheet padding the
    // camera. The edit object is not itself a visible sheet. HD-37: closing
    // is an explicit discard, so the memory-only draft is purged here.
    fun closePinSheet() {
        sheet = false
        editing = null
        MapDraftMemory.purgeDrafts()
    }
    var dropLat by rememberMemoryState<Double?>("pin.dropLat") { null }
    var dropLon by rememberMemoryState<Double?>("pin.dropLon") { null }
    var dropSource by rememberMemoryState<FixSource?>("pin.dropSource") { null }
    var dropAccuracy by rememberMemoryState<Float?>("pin.dropAccuracy") { null }
    // HD-37: a lock (or a vault that is not open) drops private drafts.
    // MapScreen is not composed while the lock screen is shown, so the
    // vault readiness check covers the lock that happened while away.
    val lockState by model.appLockState.collectAsStateWithLifecycle()
    LaunchedEffect(lockState.mode, vaultReady) {
        val locked = lockState.mode == AppLockMode.LOCKED || lockState.mode == AppLockMode.OBSCURED
        if (locked) MapDraftMemory.purge()
        else if (!vaultReady) MapDraftMemory.purgeDrafts()
    }
    val wind = state.windText
    var activeStandId by remember { mutableStateOf<String?>(null) }
    var guidanceDismissedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeStandId) { guidanceDismissedFor = null }
    // Bearing-only guidance (no router exists): a selected pin is guided by
    // bearing + distance from the current fix. Additive — no navigation
    // behavior changes; dismissing only hides the card for this pin.
    val guidanceTargetPin = state.pins.firstOrNull { it.id == activeStandId }
    val guidance = remember(guidanceLocation, trueHeading, guidanceTargetPin) {
        val from = guidanceLocation
        val target = guidanceTargetPin
        if (from == null || target == null) null else runCatching {
            // HD-14: trueHeading, never a magnetic fallback - the bearing
            // math is true-north based. Null heading keeps the absolute
            // bearing card and drops the turn cue.
            BearingGuidanceCalculator.compute(
                from, trueHeading, GeoCoordinate(target.lat, target.lon), target.title
            )
        }.getOrNull()
    }
    // 8J voice navigation (opt-in per session): when enabled, the
    // maneuver-observation service speaks the guidance turns. Off by default;
    // dismissing the guidance card silences it too — the service is fed null
    // while the card is dismissed, which resets its per-target state.
    var voiceNavEnabled by remember { mutableStateOf(false) }
    // HD-23: a failed prompt is shown as text - never silently dropped.
    val voiceFailure by model.voiceNavigation.lastFailure.collectAsStateWithLifecycle()
    val spokenGuidance = if (guidanceDismissedFor == activeStandId) null else guidance
    LaunchedEffect(spokenGuidance, voiceNavEnabled) {
        if (voiceNavEnabled) model.voiceNavigation.onGuidance(spokenGuidance)
        else model.voiceNavigation.onGuidance(null)
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var exportGpx by remember { mutableStateOf<Boolean?>(null) }
    var includePrivate by rememberSaveable { mutableStateOf(false) }
    // HD-12: private plaintext export is a separate review step, never the
    // dismiss slot of the standard export dialog. Always starts closed, and
    // includePrivate always resets to false on cancel, so recreating either
    // dialog returns to the secure default.
    var exportPrivateReview by remember { mutableStateOf(false) }
    var removePack by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(60_000) } }
    val importPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importPack) }
    val importSpatial = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importSpatial) }
    val geoJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/geo+json")) {
        it?.let { uri -> model.exportSpatial(uri, false, includePrivate) }; includePrivate = false
    }
    val gpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) {
        it?.let { uri -> model.exportSpatial(uri, true, includePrivate) }; includePrivate = false
    }
    fun launchExport(privateLocations: Boolean) {
        includePrivate = privateLocations
        if (exportGpx == true) gpx.launch("huntingdog.gpx") else geoJson.launch("huntingdog.geojson")
        exportGpx = null
        exportPrivateReview = false
    }
    fun cancelExport() {
        exportGpx = null
        exportPrivateReview = false
        includePrivate = false
    }
    val activeRecon = state.droneMissions.firstOrNull { it.id == state.activeReconMissionId }
    // HD-17: only VISIBLE sheets push the camera focal point up. The edit
    // object is not a sheet, and marker Details and the rangefinder sheet
    // count too. HD-07: the telemetry sheet is a visible sheet as well.
    val anySheetVisible = mapSheetVisible(
        pinEditor = sheet,
        tools = toolsSheet,
        legends = legendsSheet,
        hound = houndSheet,
        recon = reconSheet,
        remoteMarker = remoteMarkerSheet,
        rangefinder = rangefinderSheet,
        markerDetails = viewing != null
    ) || telemetrySheet
    LaunchedEffect(anySheetVisible) {
        if (!anySheetVisible) measuredSheetHeightDp = null
    }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.actionError != null) Text(state.actionError, color = MaterialTheme.colorScheme.error)
        styleError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Box(Modifier.fillMaxWidth().weight(1f)) {
        NativeMapCanvas(style, state.pins, state.tracks, state.lands, nightVisionMode,
            wind.toDoubleOrNull(), activeStandId, now, if (layerMode == MapLayerMode.OFFLINE) pack else null,
            onDrop = { lat, lon ->
                if (!vaultReady) model.reportVaultNotReady()
                else {
                    editing = null; dropLat = lat; dropLon = lon
                    dropSource = FixSource.MAP_SELECTION; dropAccuracy = null
                    sheet = true
                }
            },
            onSelect = { id -> viewing = state.pins.firstOrNull { it.id == id }; activeStandId = id },
            modifier = Modifier.fillMaxSize(),
            reconWaypoints = activeRecon?.waypoints ?: emptyList(),
            reconHome = activeRecon?.let { GeoCoordinate(it.homeLat, it.homeLon) },
            userLocation = telemetryLocation,
            locationAccuracyM = telemetry.accuracyMeters ?: lastKnownAccuracy,
            // HD-14: the puck's heading line is drawn on a true-north map, so
            // it only gets a true heading - a magnetic one would be rotated
            // by the declination.
            headingDeg = trueHeading,
            guidanceTarget = guidanceTargetPin?.let { GeoCoordinate(it.lat, it.lon) },
            centerSignal = centerSignal,
            northUpSignal = northUpSignal,
            allowLiveTiles = layerMode != MapLayerMode.OFFLINE,
            // HD-17: visible-sheet state + its measured overlap (above).
            sheetOpen = anySheetVisible,
            sheetMeasuredHeightDp = measuredSheetHeightDp,
            // HD-32: several pins under one tap become a short list.
            onSelectMany = { ids -> candidateIds = ids },
            focusTarget = focusTarget,
            focusSignal = focusSignal
        )
        Column(
            Modifier.align(Alignment.TopStart).fillMaxWidth()
                .then(if (fullScreen) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)
        ) {
            // HD-07: the always-on chrome is one compact location state plus
            // the controls the field actually repeats. The tape, status strip
            // and dashboard moved into the telemetry sheet (one tap away), so
            // the map keeps its space. The measured bearing stays in the
            // location chip while a true heading is active.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // HD-16: separate 48 dp actions - no gesture has to be
                // discovered. North-up and center are independent controls.
                MapNorthButton(onClick = { northUpSignal++ })
                MapCenterButton(onClick = {
                    val fine = hasLocationPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    val coarse = hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    if (!fine && !coarse) {
                        locationPermissions.launch(arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ))
                    } else if (!locationServicesEnabled()) {
                        compassMessage = "Device location is off. Turn it on in system settings, or place pins manually (long-press the map or Drop pin)."
                    } else {
                        if (telemetryLocation == null) queryLastKnown()
                        model.sensors.refreshPermissions()
                        compassMessage = if (telemetryLocation == null && lastKnownLoc == null) {
                            "Waiting for a GPS fix. You can place pins manually meanwhile."
                        } else null
                        centerSignal++
                    }
                })
                Spacer(Modifier.weight(1f))
                LayersControl(
                    layerMode = layerMode,
                    expanded = layerMenuOpen,
                    onExpandedChange = { layerMenuOpen = it },
                    onSelect = { mode ->
                        layerMode = mode
                        // HD-06: an explicit choice survives tab changes,
                        // rotation and relaunch.
                        layerPreferences.saveLayerMode(activityId, mode)
                        layerMenuOpen = false
                    },
                    onOpenLegends = { layerMenuOpen = false; legendsSheet = true }
                )
                // HD-07: rendered only when the shell passes a callback - the
                // app bars live in HuntingDogApp, so MapScreen cannot hide
                // them itself.
                if (onToggleFullScreen != null) {
                    MapFullScreenButton(fullScreen = fullScreen, onClick = onToggleFullScreen)
                }
            }
            LocationStateChip(
                text = locationStateText(currentFix, smoothedHeading, trueHeading),
                hint = when {
                    // The chip may fall back to a remembered point even while
                    // the GNSS state itself reads FIX, so the source wins.
                    currentFix.source == FixSource.LAST_KNOWN -> "Last known · tap for telemetry"
                    currentFix.state == FixState.STALE -> "Stale · tap for telemetry"
                    else -> locationStateHint(telemetry.gnssState)
                },
                onClick = { telemetrySheet = true },
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            if (guidance != null && guidanceDismissedFor != activeStandId) {
                BearingGuidanceCard(
                    guidance = guidance,
                    onDismiss = { guidanceDismissedFor = activeStandId },
                    voiceEnabled = voiceNavEnabled,
                    onVoiceToggle = { voiceNavEnabled = !voiceNavEnabled },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            voiceFailure?.let { message ->
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }
            compassMessage?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall.merge(
                        TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(2f, 2f), blurRadius = 4f))
                    ),
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }
            // HD-41: a quiet, visible confirmation after a committed write -
            // never before it.
            mapConfirmation?.let { message ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)
                .then(if (fullScreen) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.pins.isEmpty()) {
                Text(
                    "Long-press the map or use Drop pin. New pins are private.",
                    style = MaterialTheme.typography.bodySmall.merge(
                        TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(2f, 2f), blurRadius = 4f))
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            // HD-08: provider credit is always visible - OSM raster policy
            // (and the other providers' terms) require it on the map itself,
            // not behind a toggle. Full source details stay one tap away on
            // the info control in the corner.
            Text(
                mapCreditLine(layerMode, pack?.details?.attribution, pack?.name),
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 10.sp,
                    shadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(1.5f, 1.5f), blurRadius = 3f)
                ),
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp)
                    .background(Color.Black.copy(alpha = 0.25f))
            )
            Box(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().align(Alignment.Center),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CyberdeckButton(enabled = vaultReady, onClick = {
                        editing = null
                        // HD-01: freeze the fix at tap. A stale, coarse or
                        // absent fix leaves the fields empty instead of
                        // reusing the previous point.
                        val frozen = currentFix
                        val precise = frozen.takeIf { it.usableForPrecisePin }
                        dropLat = precise?.latitude
                        dropLon = precise?.longitude
                        dropAccuracy = precise?.accuracyMeters
                        dropSource = if (precise != null) frozen.source else null
                        sheet = true
                    }) { Text("Drop pin") }
                    CyberdeckButton(onClick = { toolsSheet = true }) { Text("Map tools") }
                }
                Box(
                    Modifier.align(Alignment.Center)
                        .size(48.dp)
                        .semantics { contentDescription = "Open Hound Voice Orb" }
                        .clickable { houndSheet = true },
                    contentAlignment = Alignment.Center
                ) {
                    // HD-07: the Hound stays in standard mode, just at a dock
                    // size that leaves the map visible instead of 104 dp.
                    AnimatedHoundOrb(mode = HoundOrbMode.IDLE, orbSize = 44.dp, animated = false)
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd)
                .then(if (fullScreen) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier)
        ) {
                Column(horizontalAlignment = Alignment.End) {
                    if (showTileInfo) {
                        Text(
                            if (layerMode == MapLayerMode.OFFLINE) {
                                if (pack == null) "Offline layers: no tile pack installed. Local markers only."
                                // A-P3-26 + HD-08: the pack's own attribution
                                // is part of the always-visible credit line
                                // above; this expanded text keeps the full
                                // source details one tap away.
                                else "Offline: ${pack.name}" + pack.details.attribution.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
                            } else {
                                "Live: ${layerMode.label} tiles over HTTPS (${LiveMapStyle.attribution(layerMode)}). Switch to Offline for local packs."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 10.sp,
                                shadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(1.5f, 1.5f), blurRadius = 3f)
                            ),
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(220.dp).padding(bottom = 4.dp)
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        modifier = Modifier.size(48.dp)
                            .clickable { showTileInfo = !showTileInfo }
                            .semantics { contentDescription = "Map attribution and tile source details" }
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
        state.vaultError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (houndSheet) HoundOrbSheet(model) { houndSheet = false }
    if (toolsSheet) ModalBottomSheet(onDismissRequest = { toolsSheet = false }) {
      Box(Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }) {
        MapToolsSheet(
            pack = pack,
            packs = state.mapPacks,
            mapPacksError = state.mapPacksError,
            wind = wind,
            onWindChange = { model.setHoundWind(it) },
            pins = state.pins,
            now = now,
            night = nightVisionMode,
            vaultReady = vaultReady,
            onImportPack = { importPack.launch(arrayOf("*/*")) },
            onRemovePack = { toolsSheet = false; removePack = true },
            orphanedFiles = state.orphanedMapFiles,
            onRemoveOrphanedFile = model::removeOrphanedMapFile,
            corruptPackFiles = state.corruptPackFiles,
            onRemoveCorruptPackFile = model::removeCorruptPackFile,
            onSelectPack = {
                // HD-06: the view model keeps the pack in memory only, so
                // persist the choice here to restore it after relaunch.
                model.selectMapPack(it)
                layerPreferences.savePackId(it)
            },
            onImportSpatial = { importSpatial.launch(arrayOf("*/*")) },
            onExport = { gpxFlag -> toolsSheet = false; exportPrivateReview = false; exportGpx = gpxFlag },
            onOpenRemoteMarker = { toolsSheet = false; remoteMarkerSheet = true },
            onOpenRangefinder = { toolsSheet = false; rangefinderSheet = true },
            onOpenRecon = { toolsSheet = false; reconSheet = true },
            onSelectPin = { id ->
                toolsSheet = false
                viewing = state.pins.firstOrNull { it.id == id }
                activeStandId = id
            }
        )
      }
    }
    // HD-07: the full instruments are one tap away instead of stacked over
    // the map. Track/lap scopes are not offered: the recorder feed is not
    // wired in, so only live cells are shown.
    if (telemetrySheet) ModalBottomSheet(onDismissRequest = { telemetrySheet = false }) {
        Column(
            Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Telemetry", style = MaterialTheme.typography.titleLarge)
            val tapeHeading = smoothedHeading.takeIf { trueHeading != null }
            if (tapeHeading != null) {
                DialTape(
                    headingDeg = tapeHeading,
                    userLocation = telemetryLocation,
                    pins = state.pins,
                    reconWaypoints = activeRecon?.waypoints ?: emptyList(),
                    focusedPinId = activeStandId,
                    nightVisionMode = nightVisionMode,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                HeadingUnavailableStrip(
                    magneticHeadingDeg = telemetry.magneticHeadingDeg,
                    accuracy = telemetry.headingAccuracy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            FieldStatusStrip(telemetry, shadowed = false) { model.sensors.refreshPermissions() }
            Text("Live instruments", style = MaterialTheme.typography.titleMedium)
            LiveTelemetryGrid(telemetry)
            Text(
                "Track and lap scopes stay hidden until the recorder feed is wired in. No track value is invented here.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(24.dp))
        }
    }
    // HD-32: several pins inside the touch box - pick the intended record
    // instead of silently opening the first hit. The already-selected pin is
    // marked so the list has a distinct selection state.
    candidateIds?.let { ids ->
        val candidates = ids.mapNotNull { id -> state.pins.firstOrNull { it.id == id } }
        AlertDialog(
            onDismissRequest = { candidateIds = null },
            title = { Text("Several pins here") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Tap the pin you meant. The nearest to your tap is listed first.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (candidates.isEmpty()) {
                        Text("These pins are no longer available.", style = MaterialTheme.typography.bodySmall)
                    }
                    candidates.take(5).forEach { pin ->
                        val selected = pin.id == activeStandId
                        val nearest = pin.id == ids.firstOrNull()
                        Surface(
                            onClick = {
                                candidateIds = null
                                viewing = pin
                                activeStandId = pin.id
                                focusTarget = GeoCoordinate(pin.lat, pin.lon)
                                focusSignal++
                            },
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Image(
                                    painter = painterResource(PinIconCatalog.drawableFor(pin.type)),
                                    contentDescription = pin.type.name,
                                    colorFilter = if (nightVisionMode) ColorFilter.tint(MaterialTheme.colorScheme.onSurface) else null,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(pin.title, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (selected) Text("Selected", style = MaterialTheme.typography.labelSmall)
                                else if (nearest) Text("Nearest", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { candidateIds = null }) { Text("Cancel") } }
        )
    }
    if (legendsSheet) ModalBottomSheet(onDismissRequest = { legendsSheet = false }) {
        val legendsScroll = rememberScrollState(initial = MapDraftMemory.legendsScrollPosition)
        LaunchedEffect(legendsScroll.value) { MapDraftMemory.legendsScrollPosition = legendsScroll.value }
        Column(
            Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }.verticalScroll(legendsScroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Layer legends", style = MaterialTheme.typography.titleLarge)
            Text(
                "Basemap: ${layerMode.label}. Symbols match what the map draws${if (nightVisionMode) " (night palette)" else ""}.",
                style = MaterialTheme.typography.bodySmall
            )
            MapLayerLegendList(nightAwareLegends(MapLayerLegends.legendsFor(nightVisionMode), nightVisionMode))
            Spacer(Modifier.height(24.dp))
        }
    }
    if (reconSheet) ReconMissionSheet(model, state, telemetry) { reconSheet = false }
    if (rangefinderSheet) ModalBottomSheet(onDismissRequest = { rangefinderSheet = false }) {
      Box(Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }) {
        RangefinderSheet(
            observer = guidanceLocation,
            magneticHeadingDeg = telemetry.magneticHeadingDeg,
            trueHeadingDeg = trueHeading,
            declinationDeg = telemetry.declinationDeg,
            vaultReady = vaultReady,
            onSave = { pin -> model.savePin(pin, false) { rangefinderSheet = false } },
            error = state.actionError
        )
      }
    }
    if (remoteMarkerSheet) ModalBottomSheet(onDismissRequest = { remoteMarkerSheet = false }) {
      Box(Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }) {
        RemoteMarkerSheet(
            observer = guidanceLocation,
            magneticHeadingDeg = telemetry.magneticHeadingDeg,
            trueHeadingDeg = trueHeading,
            declinationDeg = telemetry.declinationDeg,
            vaultReady = vaultReady,
            onSave = { pin -> model.savePin(pin, false) { remoteMarkerSheet = false } },
            error = state.actionError
        )
      }
    }
    // REA pass 2, HuntWise 12H: the tabbed marker sheet is the pin view
    // path — both pin-tap routes (map tap, tools-sheet pin list) open it,
    // and Edit inside it hands off to PinDropSheet.
    val viewedPin = viewing
    if (viewedPin != null) ModalBottomSheet(onDismissRequest = { viewing = null }) {
      Column(Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End
        ) {
            // HD-32: a pin opened from a list or the map can be brought back
            // under the camera, so Details and the map never disagree about
            // which record is selected.
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = {
                viewing = null
                activeStandId = viewedPin.id
                focusTarget = GeoCoordinate(viewedPin.lat, viewedPin.lon)
                focusSignal++
            }) { Text("Show on map") }
        }
        PinMarkerSheet(
            pin = viewedPin,
            group = null,
            // No group source is wired to the map UI yet: a pin with no
            // group resolves immediately, a grouped pin stays Loading until
            // the persisted-group follow-up lands (see PinShareGate).
            groupKnown = viewedPin.groupId == null,
            guidance = guidance,
            onSharePin = { shared ->
                // Defense in depth: the sheet only offers Share while the
                // gate allows it; re-check here before launching the intent.
                if (PinShareGate.evaluate(shared, null, shared.groupId == null) == PinSharePermission.Allowed) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, PinShareGate.shareText(shared))
                    }
                    context.startActivity(Intent.createChooser(send, "Share pin"))
                }
            },
            onEditPin = { pin -> viewing = null; editing = pin; sheet = true },
            // PinMarkerSheet confirms the delete itself (naming the record),
            // so this path invokes only after that confirmation.
            onDeletePin = { pin -> model.deletePin(pin.id); viewing = null }
        )
      }
    }
    if (sheet) ModalBottomSheet(onDismissRequest = { closePinSheet() }) {
        val editingPin = editing
      Box(Modifier.fillMaxWidth().measuredSheetHeight { if (measuredSheetHeightDp != it) measuredSheetHeightDp = it }) {
        PinDropSheet(editingPin, dropLat, dropLon, dropSource, dropAccuracy,
            onSave = { pin ->
                val wasEditing = editingPin != null
                model.savePin(pin, wasEditing) {
                    // HD-41: success feedback only after the write committed.
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    mapConfirmation = if (wasEditing) "Pin updated" else "Pin saved"
                    closePinSheet()
                }
            },
            onDelete = editingPin?.let { pin -> { pendingDelete = pin; closePinSheet() } },
            error = state.actionError,
            night = nightVisionMode)
      }
    }
    // HD-13: the exact record title is named and Cancel is neutral; nothing
    // is deleted until the user confirms in this dialog.
    pendingDelete?.let { pin ->
        // Close only after the pin actually leaves the vault; a failed write
        // keeps the dialog and shows the error in it (HD-13).
        LaunchedEffect(state.pins) {
            if (state.pins.none { it.id == pin.id }) {
                pendingDelete = null
                mapConfirmation = "Pin deleted"
            }
        }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete pin?") },
            text = {
                Column {
                    Text("\"${pin.title}\" (${pin.type}) will be deleted from the encrypted vault. This cannot be undone.")
                    state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { model.deletePin(pin.id) }) { Text("Delete") }
            },
            dismissButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = {
                    pendingDelete = null
                    // Cancel returns to the editor it came from.
                    editing = pin
                    sheet = true
                }) { Text("Cancel") }
            }
        )
    }
    if (exportGpx != null && !exportPrivateReview) AlertDialog(onDismissRequest = { cancelExport() },
        title = { Text("Export locations") },
        text = {
            Column {
                Text("Standard export excludes all secret fishing spots and private vault locations.")
                TextButton(onClick = { exportPrivateReview = true }) {
                    Text("Review private plaintext export…")
                }
            }
        },
        confirmButton = { CyberdeckButton(onClick = { launchExport(false) }) { Text("Standard export") } },
        dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { cancelExport() }) { Text("Cancel") } })
    if (exportGpx != null && exportPrivateReview) AlertDialog(onDismissRequest = { cancelExport() },
        title = { Text("Export private locations?") },
        text = {
            Text(
                "This writes an UNENCRYPTED ${if (exportGpx == true) "GPX" else "GeoJSON"} file to your chosen destination containing " +
                    "secret fishing spots, private vault pins and breadcrumb tracks. Anyone who can read the file can see them. " +
                    "This never unlocks mesh sharing."
            )
        },
        confirmButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { launchExport(true) }) { Text("Export private plaintext") } },
        dismissButton = { CyberdeckButton(onClick = { cancelExport() }) { Text("Cancel") } })
    if (removePack && pack != null) AlertDialog(onDismissRequest = { removePack = false },
        title = { Text("Remove offline pack?") },
        text = { Text("Remove ${pack.name} from this app. Encrypted vault pins and tracks are not removed.") },
        confirmButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = {
            model.removeMapPack(pack)
            // HD-06: do not restore a pack that no longer exists.
            if (layerPreferences.packId() == pack.id) layerPreferences.savePackId(null)
            removePack = false
        }) { Text("Remove pack") } },
        dismissButton = { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { removePack = false }) { Text("Cancel") } })
}

@Composable
private fun BearingGuidanceCard(guidance: BearingGuidance, onDismiss: () -> Unit, voiceEnabled: Boolean, onVoiceToggle: () -> Unit, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Compass-style indicator: needle points along the relative
            // bearing when a heading is known, else the absolute bearing
            // (north-up assumption).
            Canvas(Modifier.size(56.dp)) {
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val radius = size.minDimension / 2f - 2.dp.toPx()
                drawCircle(color = onSurface.copy(alpha = 0.35f), radius = radius, style = Stroke(1.dp.toPx()))
                listOf(0f, 90f, 180f, 270f).forEach { angle ->
                    val rad = Math.toRadians(angle.toDouble())
                    val inner = radius - 4.dp.toPx()
                    drawLine(
                        color = onSurface.copy(alpha = 0.6f),
                        start = Offset(centerX + (inner * kotlin.math.sin(rad)).toFloat(), centerY - (inner * kotlin.math.cos(rad)).toFloat()),
                        end = Offset(centerX + (radius * kotlin.math.sin(rad)).toFloat(), centerY - (radius * kotlin.math.cos(rad)).toFloat()),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
                val needleAngle = (guidance.relativeBearingDeg ?: guidance.targetBearingDeg).toFloat()
                rotate(needleAngle) {
                    val needle = Path().apply {
                        moveTo(centerX, centerY - radius + 2.dp.toPx())
                        lineTo(centerX - 5.dp.toPx(), centerY)
                        lineTo(centerX + 5.dp.toPx(), centerY)
                        close()
                    }
                    drawPath(needle, color = primary)
                    val tail = Path().apply {
                        moveTo(centerX, centerY + radius - 4.dp.toPx())
                        lineTo(centerX - 5.dp.toPx(), centerY)
                        lineTo(centerX + 5.dp.toPx(), centerY)
                        close()
                    }
                    drawPath(tail, color = onSurface.copy(alpha = 0.55f))
                }
                drawCircle(color = onSurface, radius = 2.5.dp.toPx(), center = Offset(centerX, centerY))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(BearingGuidanceCalculator.FALLBACK_MESSAGE, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${guidance.targetName} • ${guidance.bearingBadge} • ${guidance.distanceText}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    guidance.turnHint ?: "No heading yet — bearing is from true north",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Column {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onDismiss) { Text("Dismiss") }
                // 8J voice navigation toggle: speaks the guidance turns
                // through the offline TTS backend. Off by default.
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onVoiceToggle) {
                    Text(if (voiceEnabled) "Voice on" else "Voice off")
                }
            }
        }
    }
}

/**
 * HD-16: one 48 dp control per action, each with its own click semantics and
 * an explicit name - no gesture has to be discovered.
 */
@Composable
private fun MapControlSurface(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        modifier = modifier.size(48.dp).semantics { contentDescription = label }
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun MapNorthButton(onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    MapControlSurface(label = "North up", onClick = onClick) {
        Canvas(Modifier.size(24.dp)) {
            val centerX = size.width / 2f
            val centerY = size.height / 2f
            val north = Path().apply {
                moveTo(centerX, 0f)
                lineTo(centerX - 7.dp.toPx(), centerY)
                lineTo(centerX + 7.dp.toPx(), centerY)
                close()
            }
            drawPath(north, color = primary)
            val south = Path().apply {
                moveTo(centerX, size.height)
                lineTo(centerX - 7.dp.toPx(), centerY)
                lineTo(centerX + 7.dp.toPx(), centerY)
                close()
            }
            drawPath(south, color = onSurface.copy(alpha = 0.55f))
            drawCircle(color = onSurface, radius = 2.5.dp.toPx(), center = Offset(centerX, centerY))
        }
    }
}

@Composable
private fun MapCenterButton(onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    MapControlSurface(label = "Center on my location", onClick = onClick) {
        Canvas(Modifier.size(24.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f - 3.dp.toPx()
            drawCircle(
                color = onSurface.copy(alpha = 0.6f),
                radius = radius,
                center = center,
                style = Stroke(1.5.dp.toPx())
            )
            drawCircle(color = primary, radius = 3.dp.toPx(), center = center)
            listOf(0f, 90f, 180f, 270f).forEach { angle ->
                val rad = Math.toRadians(angle.toDouble())
                val inner = radius - 4.dp.toPx()
                drawLine(
                    color = primary,
                    start = Offset(
                        center.x + inner * kotlin.math.sin(rad).toFloat(),
                        center.y - inner * kotlin.math.cos(rad).toFloat()
                    ),
                    end = Offset(
                        center.x + radius * kotlin.math.sin(rad).toFloat(),
                        center.y - radius * kotlin.math.cos(rad).toFloat()
                    ),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}

@Composable
private fun LayersControl(
    layerMode: MapLayerMode,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (MapLayerMode) -> Unit,
    onOpenLegends: () -> Unit
) {
    Box {
        Surface(
            onClick = { onExpandedChange(true) },
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(layerMode.label)
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            MapLayerMode.entries.forEach { mode ->
                DropdownMenuItem(text = { Text(mode.label) }, onClick = { onSelect(mode) })
            }
            // HD-07: legends move into the Layers menu so the map row stays
            // to Layers, north, center and full screen.
            DropdownMenuItem(text = { Text("Layer legends…") }, onClick = onOpenLegends)
        }
    }
}

@Composable
private fun MapFullScreenButton(fullScreen: Boolean, onClick: () -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    MapControlSurface(
        label = if (fullScreen) "Exit full screen" else "Full screen map",
        onClick = onClick
    ) {
        Canvas(Modifier.size(24.dp)) {
            val inset = 3.dp.toPx()
            val arm = 7.dp.toPx()
            val stroke = 2.dp.toPx()
            fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                drawLine(onSurface, Offset(x, y), Offset(x + dx * arm, y), stroke)
                drawLine(onSurface, Offset(x, y), Offset(x, y + dy * arm), stroke)
            }
            corner(inset, inset, 1f, 1f)
            corner(size.width - inset, inset, -1f, 1f)
            corner(inset, size.height - inset, 1f, -1f)
            corner(size.width - inset, size.height - inset, -1f, -1f)
        }
    }
}

@Composable
private fun LocationStateChip(
    text: String,
    hint: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { contentDescription = "Location: $text. $hint. Opens telemetry." }
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun MapToolsSheet(
    pack: OfflineMapPack?,
    packs: List<OfflineMapPack>,
    mapPacksError: String?,
    wind: String,
    onWindChange: (String) -> Unit,
    pins: List<VaultPin>,
    now: Long,
    night: Boolean,
    vaultReady: Boolean,
    onImportPack: () -> Unit,
    onRemovePack: () -> Unit,
    orphanedFiles: List<String>,
    onRemoveOrphanedFile: (String) -> Unit,
    corruptPackFiles: List<String>,
    onRemoveCorruptPackFile: (String) -> Unit,
    onSelectPack: (String) -> Unit,
    onImportSpatial: () -> Unit,
    onExport: (Boolean) -> Unit,
    onOpenRemoteMarker: () -> Unit,
    onOpenRangefinder: () -> Unit,
    onOpenRecon: () -> Unit,
    onSelectPin: (String) -> Unit
) {
    // HD-37: the tools list's scroll position is not sensitive, so it is
    // kept across rotation and tab switches in process memory.
    val toolsScroll = rememberScrollState(initial = MapDraftMemory.toolsScrollPosition)
    LaunchedEffect(toolsScroll.value) { MapDraftMemory.toolsScrollPosition = toolsScroll.value }
    Column(
        Modifier.fillMaxWidth().verticalScroll(toolsScroll).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Map tools", style = MaterialTheme.typography.titleLarge)
        Text("Offline terrain, file exchange, measurement and saved pins.", style = MaterialTheme.typography.bodySmall)

        // HD-21: problem notices stay outside every fold, so an error or an
        // unreadable registration can never hide behind a collapsed group.
        mapPacksError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (orphanedFiles.isNotEmpty()) {
            Text("Orphaned pack files (not registered)", style = MaterialTheme.typography.titleMedium)
            orphanedFiles.forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { onRemoveOrphanedFile(name) }) { Text("Remove") }
                }
            }
        }
        // J1: corrupt .pack.json registrations were invisible and unremovable.
        if (corruptPackFiles.isNotEmpty()) {
            Text("Corrupt pack registrations (unreadable)", style = MaterialTheme.typography.titleMedium)
            corruptPackFiles.forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { onRemoveCorruptPackFile(name) }) { Text("Remove") }
                }
            }
        }

        // HD-21: offline management opens itself when a pack is missing or
        // invalid; everything else is a collapsed group the user opens.
        MapToolsGroup(
            title = "Offline maps",
            subtitle = if (pack == null) "No offline pack installed" else "Active: ${pack.name}",
            startsExpanded = offlineGroupStartsExpanded(pack, mapPacksError, corruptPackFiles)
        ) {
            if (pack == null) {
                Text(
                    "Live tiles load over HTTPS on the map. Import an offline pack for zero-network terrain.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                pack.details.attribution.takeIf { it.isNotBlank() }
                    ?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            // Vertical pack list: no selection depends on swiping an
            // unlabeled horizontal row, and a long pack name wraps instead
            // of being clipped by a fixed-height chip.
            packs.forEach { candidate ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { onSelectPack(candidate.id) }
                        .semantics { contentDescription = "Use offline pack ${candidate.name}" }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = pack?.id == candidate.id, onClick = null)
                    Text(candidate.name, modifier = Modifier.weight(1f))
                }
            }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onImportPack, modifier = Modifier.fillMaxWidth()) {
                Text("Import offline pack")
            }
            if (pack != null) {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onRemovePack, modifier = Modifier.fillMaxWidth()) {
                    Text("Remove offline pack")
                }
            }
        }

        MapToolsGroup(title = "File exchange", subtitle = "Import or export GPX / GeoJSON") {
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = vaultReady, onClick = onImportSpatial, modifier = Modifier.fillMaxWidth()) {
                Text("Import GPX / GeoJSON")
            }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = vaultReady, onClick = { onExport(false) }, modifier = Modifier.fillMaxWidth()) {
                Text("Export GeoJSON")
            }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = vaultReady, onClick = { onExport(true) }, modifier = Modifier.fillMaxWidth()) {
                Text("Export GPX")
            }
        }

        MapToolsGroup(title = "Measurement", subtitle = "Remote marker and rangefinder") {
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onOpenRemoteMarker, modifier = Modifier.fillMaxWidth()) {
                Text("Remote marker")
            }
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onOpenRangefinder, modifier = Modifier.fillMaxWidth()) {
                Text("Rangefinder drop")
            }
        }

        MapToolsGroup(title = "Wind", subtitle = wind.ifBlank { "Manual wind direction" }) {
            OutlinedTextField(
                wind, onWindChange,
                label = { Text("Wind from ° (manual; select a stand for scent estimate)") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }

        MapToolsGroup(title = "Inspection planning", subtitle = "Plan a lawful inspection route") {
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = onOpenRecon, modifier = Modifier.fillMaxWidth()) {
                Text("Recon mission planner")
            }
        }

        Text(savedPinsHeader(pins.size), style = MaterialTheme.typography.titleMedium)
        if (pins.isEmpty()) {
            Text("No pins yet. Long-press the map or use Drop pin. New pins are private.")
        } else {
            // A flat list inside the sheet's own scroll: no nested scrolling.
            pins.forEach { pin ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Image(
                        painter = painterResource(PinIconCatalog.drawableFor(pin.type)),
                        contentDescription = pin.type.name,
                        colorFilter = if (night) ColorFilter.tint(MaterialTheme.colorScheme.onSurface) else null,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { onSelectPin(pin.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text("${pin.type} • ${pin.title}")
                        }
                        if (pin.type == PinType.TRAP) {
                            Text(TrapCheckStatus.evaluate(pin, now).displayLabel(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        Text("Green markers: MN public-land centers, not access boundaries. Verify closures.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * HD-21: offline management opens itself whenever there is something to
 * fix - no pack, a pack error, or an unreadable registration.
 */
internal fun offlineGroupStartsExpanded(
    pack: OfflineMapPack?,
    mapPacksError: String?,
    corruptPackFiles: List<String>
): Boolean = pack == null || mapPacksError != null || corruptPackFiles.isNotEmpty()

/** HD-21: the saved-pin header always names how many pins are listed. */
internal fun savedPinsHeader(count: Int): String = "Saved pins ($count)"

/**
 * HD-21: one vertical, labelled group. Collapsed groups keep their actions
 * one tap away instead of clipped or hidden behind a horizontal swipe.
 */
@Composable
private fun MapToolsGroup(
    title: String,
    subtitle: String? = null,
    startsExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(startsExpanded) }
    LaunchedEffect(startsExpanded) { if (startsExpanded) expanded = true }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .clickable { expanded = !expanded }
                .semantics { contentDescription = if (expanded) "Collapse $title" else "Expand $title" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null
            )
        }
        if (expanded) content()
    }
}

/**
 * HD-37: the editable pin fields. It is held in [MapDraftMemory] while the
 * sheet is open - rotation-safe, never part of a saved-instance-state
 * Bundle - and rebuilt from the pin (or the frozen fix) when first opened.
 * Every field here is private by nature: coordinates, title, notes, zone.
 */
internal data class PinEditorDraft(
    val title: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val type: PinType = PinType.TRAIL_MARKER,
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    val bearing: String = "",
    val interval: String = "24",
    val checkedUtc: Long? = null,
    val notes: String = "",
    val radius: String = "",
    val boxSouth: String = "",
    val boxWest: String = "",
    val boxNorth: String = "",
    val boxEast: String = "",
    val notifyEnter: Boolean = false,
    val notifyExit: Boolean = false
) {
    companion object {
        fun from(existing: VaultPin?, lat: Double?, lon: Double?): PinEditorDraft = PinEditorDraft(
            title = existing?.title.orEmpty(),
            latitude = (existing?.lat ?: lat)?.toString().orEmpty(),
            longitude = (existing?.lon ?: lon)?.toString().orEmpty(),
            type = existing?.type ?: PinType.TRAIL_MARKER,
            visibility = existing?.visibility ?: PinVisibility.PRIVATE_VAULT,
            bearing = existing?.facingBearingDeg?.toString().orEmpty(),
            interval = (existing?.trapCheckIntervalHours ?: 24).toString(),
            checkedUtc = existing?.lastCheckedUtc,
            notes = existing?.notes.orEmpty(),
            radius = existing?.geofence?.circleRadiusM?.toString().orEmpty(),
            boxSouth = existing?.geofence?.boxSouth?.toString().orEmpty(),
            boxWest = existing?.geofence?.boxWest?.toString().orEmpty(),
            boxNorth = existing?.geofence?.boxNorth?.toString().orEmpty(),
            boxEast = existing?.geofence?.boxEast?.toString().orEmpty(),
            notifyEnter = existing?.geofence?.notifyEnter ?: false,
            notifyExit = existing?.geofence?.notifyExit ?: false
        )
    }
}

@Composable
private fun PinDropSheet(
    existing: VaultPin?, lat: Double?, lon: Double?, source: FixSource?, accuracyMeters: Float?,
    onSave: (VaultPin) -> Unit, onDelete: (() -> Unit)?, error: String?, night: Boolean = false
) {
    // HD-37: the draft lives in process memory instead of the composition,
    // so rotation keeps it. It never enters saved-instance-state and the
    // caller purges it on discard, save or lock.
    val draftKey = existing?.id?.let { "pinDraft.$it" } ?: "pinDraft.new"
    var draft by rememberMemoryState(draftKey) { PinEditorDraft.from(existing, lat, lon) }
    var localError by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (existing == null) "Drop tactical pin" else "Edit tactical pin", style = MaterialTheme.typography.titleLarge)
        Image(
            painter = painterResource(PinIconCatalog.drawableFor(draft.type)),
            contentDescription = draft.type.name,
            colorFilter = if (night) ColorFilter.tint(MaterialTheme.colorScheme.onSurface) else null,
            modifier = Modifier.size(44.dp)
        )
        OutlinedTextField(
            draft.title,
            { draft = draft.copy(title = it.take(VaultPolicy.MAX_TITLE_CHARS)) },
            label = { Text("Pin title") }
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            PinType.entries.forEach { candidate ->
                FilterChip(
                    selected = draft.type == candidate,
                    enabled = existing?.type != PinType.SECRET_FISHING_SPOT || candidate == draft.type,
                    onClick = { draft = draft.copy(type = candidate) },
                    label = { Text(candidate.name) }
                )
            }
        }
        OutlinedTextField(draft.latitude, { draft = draft.copy(latitude = it) }, label = { Text("Latitude") })
        OutlinedTextField(draft.longitude, { draft = draft.copy(longitude = it) }, label = { Text("Longitude") })
        if (existing == null) {
            val fixNote = when {
                source == FixSource.GNSS && lat != null ->
                    "Filled from the GPS fix at tap" + (accuracyMeters?.let { " (${it.toInt()} m)" } ?: "") + "."
                source == FixSource.LAST_KNOWN && lat != null ->
                    "Filled from the last known location" + (accuracyMeters?.let { " (${it.toInt()} m)" } ?: "") + " - not a live fix."
                source == FixSource.MAP_SELECTION -> "From a map long-press selection."
                else -> "No current location - enter coordinates manually, or long-press the map."
            }
            Text(fixNote, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(draft.bearing, { draft = draft.copy(bearing = it) }, label = { Text("Facing bearing ° (optional)") })
        if (draft.type == PinType.TRAP) {
            OutlinedTextField(draft.interval, { draft = draft.copy(interval = it) }, label = { Text("Trap check interval hours") })
            CyberdeckButton(
                style = CyberdeckButtonStyle.Ghost,
                onClick = { draft = draft.copy(checkedUtc = System.currentTimeMillis()) }
            ) {
                Text(draft.checkedUtc?.let { "Checked: ${java.time.Instant.ofEpochMilli(it)} • check now" } ?: "Mark checked now")
            }
        }
        if (draft.type == PinType.SECRET_FISHING_SPOT) {
            Text("Secret fishing spot • PRIVATE_VAULT • never mesh-exportable")
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PinVisibility.entries.forEach { candidate ->
                    FilterChip(
                        selected = draft.visibility == candidate,
                        onClick = { draft = draft.copy(visibility = candidate) },
                        label = { Text(candidate.name) }
                    )
                }
            }
        }
        OutlinedTextField(
            draft.notes,
            { draft = draft.copy(notes = it.take(VaultPolicy.MAX_NOTES_CHARS)) },
            label = { Text("Pin notes") }
        )
        Text("Visual zone (optional)", style = MaterialTheme.typography.titleMedium)
        Text(
            "A boundary drawn around this pin on the map. No entry/exit alerts are sent: zone monitoring and notification delivery are not available yet. Circle is centred on the pin; box bounds are decimal degrees. Leave all shape fields blank for no zone.",
            style = MaterialTheme.typography.bodySmall
        )
        if (draft.notifyEnter || draft.notifyExit) {
            Text(
                "This zone has stored alert flags. They are kept unchanged, but they do not send alerts.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        OutlinedTextField(draft.radius, { draft = draft.copy(radius = it) }, label = { Text("Circle radius m (blank = none)") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft.boxSouth, { draft = draft.copy(boxSouth = it) }, label = { Text("Box south °") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(draft.boxNorth, { draft = draft.copy(boxNorth = it) }, label = { Text("Box north °") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft.boxWest, { draft = draft.copy(boxWest = it) }, label = { Text("Box west °") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(draft.boxEast, { draft = draft.copy(boxEast = it) }, label = { Text("Box east °") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        (localError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        CyberdeckButton(onClick = {
            // HD-41: no feedback before validation - the caller confirms only
            // after the write commits.
            try {
                val now = System.currentTimeMillis()
                require(draft.latitude.isNotBlank() && draft.longitude.isNotBlank()) {
                    "Enter coordinates: no current fix was available."
                }
                // Visual zone: a partial box (some bounds entered, others
                // blank) has no well-defined rectangle. The helper also keeps
                // any stored notify flags without offering them.
                val geofence = zoneGeofenceForSave(
                    radiusText = draft.radius,
                    boxSouthText = draft.boxSouth,
                    boxWestText = draft.boxWest,
                    boxNorthText = draft.boxNorth,
                    boxEastText = draft.boxEast,
                    storedNotifyEnter = draft.notifyEnter,
                    storedNotifyExit = draft.notifyExit
                )
                val pin = VaultPolicy.forStorage(VaultPin(
                    id = existing?.id ?: UUID.randomUUID().toString(), type = draft.type, title = draft.title.trim(),
                    lat = draft.latitude.toDouble(), lon = draft.longitude.toDouble(), altitudeM = existing?.altitudeM,
                    facingBearingDeg = draft.bearing.takeIf { it.isNotBlank() }?.toDouble(), visibility = draft.visibility,
                    trapCheckIntervalHours = if (draft.type == PinType.TRAP) draft.interval.toInt() else null,
                    lastCheckedUtc = if (draft.type == PinType.TRAP) draft.checkedUtc else null, notes = draft.notes,
                    createdAtUtc = existing?.createdAtUtc ?: now, updatedAtUtc = now,
                    geofence = geofence))
                localError = null
                onSave(pin)
            } catch (failure: IllegalArgumentException) {
                // Geofence validation failures carry their own message
                // (partial box, out-of-range bounds); everything else keeps
                // the existing generic hint.
                localError = failure.message?.takeIf {
                    it.contains("box bounds") || it.contains("Geofence") || it.contains("coordinates")
                } ?: "Check title (max ${VaultPolicy.MAX_TITLE_CHARS} chars), notes (max ${VaultPolicy.MAX_NOTES_CHARS} chars), coordinates, bearing (0–359.99), and interval (1–720h)."
            }
        }) { Text("Save tactical pin") }
        onDelete?.let { CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = it) { Text("Delete pin") } }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * HD-17: reports this sheet content's laid-out height in dp so the camera
 * padding can follow the measured overlap instead of a fixed guess. The
 * hound and recon sheets own their content in other files and keep the
 * documented default until they report a measurement too.
 */
@Composable
private fun Modifier.measuredSheetHeight(onHeightDp: (Int) -> Unit): Modifier {
    val density = LocalDensity.current.density
    return this.onSizeChanged { size ->
        if (size.height > 0 && density > 0f) {
            onHeightDp(kotlin.math.round(size.height / density).toInt())
        }
    }
}

/**
 * HD-17: the camera is padded for VISIBLE sheets only. Editing is not a
 * sheet, so there is deliberately no editing parameter here.
 */
internal fun mapSheetVisible(
    pinEditor: Boolean,
    tools: Boolean,
    legends: Boolean,
    hound: Boolean,
    recon: Boolean,
    remoteMarker: Boolean,
    rangefinder: Boolean,
    markerDetails: Boolean
): Boolean = pinEditor || tools || legends || hound || recon ||
    remoteMarker || rangefinder || markerDetails

/**
 * HD-18: builds the stored visual zone from the editor fields. Stored notify
 * flags are preserved unchanged - no switch is offered until monitoring,
 * permission, delivery and failure states exist - and the whole zone (with
 * its flags) is dropped when every shape field is blank. A partial box is
 * rejected; out-of-range bounds throw from GeofenceModel, and the editor
 * shows the message inline.
 */
internal fun zoneGeofenceForSave(
    radiusText: String,
    boxSouthText: String,
    boxWestText: String,
    boxNorthText: String,
    boxEastText: String,
    storedNotifyEnter: Boolean,
    storedNotifyExit: Boolean
): PinGeofence? {
    val boxFields = listOf(boxSouthText, boxWestText, boxNorthText, boxEastText)
    require(boxFields.all { it.isBlank() } || boxFields.none { it.isBlank() }) {
        "Enter all four box bounds or leave them all blank."
    }
    return GeofenceModel.buildStored(
        circleRadiusM = radiusText.takeIf { it.isNotBlank() }?.toInt(),
        boxSouth = boxSouthText.takeIf { it.isNotBlank() }?.toDouble(),
        boxWest = boxWestText.takeIf { it.isNotBlank() }?.toDouble(),
        boxNorth = boxNorthText.takeIf { it.isNotBlank() }?.toDouble(),
        boxEast = boxEastText.takeIf { it.isNotBlank() }?.toDouble(),
        notifyEnter = storedNotifyEnter,
        notifyExit = storedNotifyExit
    )
}

/**
 * Remote Marker — manual fallback (REA pass 2, pattern 11A). Type the distance
 * in yards/meters and the azimuth (magnetic, corrected by the local
 * declination, or true); the target pin is computed by spherical offset from
 * the phone's current fix. Works with zero hardware: no rangefinder, no BLE.
 * Camera-crosshair azimuth capture and BLE rangefinder pairing are NOT in
 * scope for this PR (see the PR body).
 */
@Composable
private fun RemoteMarkerSheet(
    observer: GeoCoordinate?,
    magneticHeadingDeg: Double?,
    trueHeadingDeg: Double?,
    declinationDeg: Double?,
    vaultReady: Boolean,
    onSave: (VaultPin) -> Unit,
    error: String?
) {
    var title by remember { mutableStateOf("Remote marker") }
    var distance by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf(DistanceUnit.YARDS) }
    var azimuth by remember { mutableStateOf("") }
    var azimuthIsMagnetic by remember { mutableStateOf(true) }
    // HD-19: the computed point is a preview keyed to the exact inputs it
    // came from. Editing any input makes it stale, and losing the observer
    // removes it; a stale preview is labelled, cannot be saved, and must be
    // recomputed.
    var reading by remember { mutableStateOf<RemoteMarkerReading?>(null) }
    var readingDraft by remember { mutableStateOf<RemoteMarkerDraft?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    val draft = RemoteMarkerDraft(
        hasObserver = observer != null,
        distanceText = distance,
        unit = unit,
        azimuthText = azimuth,
        azimuthIsMagnetic = azimuthIsMagnetic,
        declinationDeg = declinationDeg
    )
    // HD-19: the preview only exists while the inputs are unchanged since
    // Compute and an eligible fix is present; it is re-anchored to the live
    // observer so a saved point always matches the fix shown above.
    val preview = remember(reading, readingDraft, draft, observer) {
        remoteMarkerPreview(reading, readingDraft, draft, observer)
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Remote marker", style = MaterialTheme.typography.titleLarge)
        Text(
            "Drop a pin at a distant observed target from your current fix: bearing + range, " +
                "no need to walk to it. Magnetic azimuths are corrected by the local declination.",
            style = MaterialTheme.typography.bodySmall
        )
        if (observer == null) {
            Text("No GPS fix yet — remote marker needs your current position.", color = MaterialTheme.colorScheme.error)
        } else {
            Text("Observer fix: %.6f, %.6f".format(observer.lat, observer.lon), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(title, { title = it.take(VaultPolicy.MAX_TITLE_CHARS) }, label = { Text("Pin title") })
        OutlinedTextField(distance, { distance = it }, label = { Text("Distance (${unit.label})") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DistanceUnit.entries.forEach { candidate ->
                FilterChip(selected = unit == candidate, onClick = { unit = candidate }, label = { Text(candidate.label) })
            }
        }
        OutlinedTextField(azimuth, { azimuth = it }, label = { Text("Azimuth ° (${if (azimuthIsMagnetic) "magnetic" else "true"})") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = azimuthIsMagnetic, onClick = { azimuthIsMagnetic = true }, label = { Text("Magnetic") })
            FilterChip(selected = !azimuthIsMagnetic, onClick = { azimuthIsMagnetic = false }, label = { Text("True") })
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost,
                enabled = magneticHeadingDeg != null || trueHeadingDeg != null,
                onClick = {
                    if (magneticHeadingDeg != null) {
                        azimuth = "%.1f".format(magneticHeadingDeg)
                        azimuthIsMagnetic = true
                    } else if (trueHeadingDeg != null) {
                        azimuth = "%.1f".format(trueHeadingDeg)
                        azimuthIsMagnetic = false
                    }
                }
            ) { Text("Use compass heading") }
        }
        declinationDeg?.let {
            Text("Local declination: %+.1f°".format(it), style = MaterialTheme.typography.bodySmall)
        }
        (localError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        CyberdeckButton(
            enabled = observer != null,
            onClick = {
                val computed = computeRemoteMarkerPreview(observer, draft)
                if (computed == null) {
                    localError = "Enter a valid distance (> 0, max ${RemoteMarker.MAX_RANGE_METERS.toInt()} m) and azimuth (0–359.99) as numbers."
                } else {
                    reading = computed
                    readingDraft = draft
                    localError = null
                }
            }
        ) { Text("Compute preview") }
        if (preview != null) {
            Text(
                "Preview target (not saved yet): %.6f, %.6f".format(preview.target.lat, preview.target.lon),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "True bearing %.1f° • range %.0f m (%.0f ${unit.label})".format(
                    preview.trueBearingDeg, preview.rangeMeters,
                    RemoteMarker.fromMeters(preview.rangeMeters, unit)
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Observer → target line: %.6f, %.6f → %.6f, %.6f".format(
                    preview.observer.lat, preview.observer.lon, preview.target.lat, preview.target.lon
                ),
                style = MaterialTheme.typography.bodySmall
            )
            CyberdeckButton(
                enabled = remoteMarkerSaveEnabled(vaultReady, preview),
                onClick = {
                    // Re-check at the tap: a preview never outlives its
                    // inputs or the observer fix.
                    if (remoteMarkerSaveEnabled(vaultReady, preview)) {
                        onSave(preview.toVaultPin(title, nowUtc = System.currentTimeMillis()))
                    }
                }
            ) { Text("Save preview as pin") }
        } else if (reading != null) {
            Text(
                "Preview is stale: distance, unit, direction or the observer fix changed. Compute again to update it.",
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * HD-19: the exact inputs a remote-marker preview was computed from. The
 * observer is keyed by presence, not by its coordinates: losing the fix
 * invalidates the preview, while ordinary GPS updates do not force a
 * recompute on every tick.
 */
internal data class RemoteMarkerDraft(
    val hasObserver: Boolean,
    val distanceText: String,
    val unit: DistanceUnit,
    val azimuthText: String,
    val azimuthIsMagnetic: Boolean,
    val declinationDeg: Double?
)

/**
 * HD-19: computes a preview for [draft] from the eligible [observer], or
 * null when any input is unusable (no fix, unparseable or out-of-range
 * distance/azimuth).
 */
internal fun computeRemoteMarkerPreview(observer: GeoCoordinate?, draft: RemoteMarkerDraft): RemoteMarkerReading? {
    if (observer == null || !draft.hasObserver) return null
    val rangeMeters = draft.distanceText.toDoubleOrNull()
        ?.let { runCatching { RemoteMarker.toMeters(it, draft.unit) }.getOrNull() }
        ?: return null
    val azimuthDeg = draft.azimuthText.toDoubleOrNull() ?: return null
    return runCatching {
        if (draft.azimuthIsMagnetic) {
            computeRemoteMarker(
                observer = observer, magneticAzimuthDeg = azimuthDeg,
                declinationDeg = draft.declinationDeg, rangeMeters = rangeMeters,
                origin = RemoteMarkerOrigin.MANUAL
            )
        } else {
            computeRemoteMarker(
                observer = observer, trueAzimuthDeg = azimuthDeg,
                rangeMeters = rangeMeters, origin = RemoteMarkerOrigin.MANUAL
            )
        }
    }.getOrNull()
}

/**
 * HD-19: the live preview. It exists only while the inputs are unchanged
 * since Compute AND an eligible observer fix is present. The observer is a
 * live input, so the point is re-anchored to the current fix - and vanishes
 * when the fix is lost - instead of outliving it.
 */
internal fun remoteMarkerPreview(
    computed: RemoteMarkerReading?,
    computedFrom: RemoteMarkerDraft?,
    current: RemoteMarkerDraft,
    observer: GeoCoordinate?
): RemoteMarkerReading? {
    if (computed == null || computedFrom != current) return null
    return computeRemoteMarkerPreview(observer, current)
}

/** HD-19: saving needs the vault ready plus a live preview of the current inputs. */
internal fun remoteMarkerSaveEnabled(vaultReady: Boolean, preview: RemoteMarkerReading?): Boolean =
    vaultReady && preview != null

/**
 * Rangefinder drop — Compass Mode (REA pass 2, pattern 8D, onX Hunt,
 * proprietary, ideas-only). Fresh HuntingDog reimplementation from the
 * behavioral spec only: enter rangefinder mode, take the bearing from the
 * live compass (or type an azimuth), set the ranged distance, adjust it by
 * drag (slider) or tap (step buttons / typed entry), and drop the pin at
 * bearing + distance from the current fix via spherical offset
 * ([computeRemoteMarker], origin RANGEFINDER). The observation is carried
 * as [RangefinderWaypointData] and stored on the pin by its toVaultPin.
 *
 * What this slice does NOT do: no BLE pairing, no vendor SDK, no deep
 * link — the partner vendor is recorded on the observation only, so a
 * future hardware link knows what supplied the reading. The compass
 * azimuth fallback (use the phone's live heading, or type one) ships
 * here and works with zero hardware.
 */
@Composable
private fun RangefinderSheet(
    observer: GeoCoordinate?,
    magneticHeadingDeg: Double?,
    trueHeadingDeg: Double?,
    declinationDeg: Double?,
    vaultReady: Boolean,
    onSave: (VaultPin) -> Unit,
    error: String?
) {
    var title by remember { mutableStateOf("Rangefinder waypoint") }
    var vendor by remember { mutableStateOf<RangefinderPartner?>(null) }
    var distance by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf(DistanceUnit.YARDS) }
    var azimuth by remember { mutableStateOf("") }
    var azimuthIsMagnetic by remember { mutableStateOf(true) }
    var headingAccuracy by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    // Slider range in the current unit: a hand-held rangefinder's useful
    // window. Typed entry still accepts up to RemoteMarker.MAX_RANGE_METERS.
    val sliderMax = 2000.0
    val distanceValue = distance.toDoubleOrNull()?.coerceIn(0.0, sliderMax) ?: 0.0
    fun setDistance(value: Double) {
        distance = "%.0f".format(value.coerceIn(1.0, sliderMax))
    }
    // Live preview: recomputed on every distance/azimuth change so the
    // drag/tap distance adjust moves the target before placing.
    val preview = remember(observer, distance, unit, azimuth, azimuthIsMagnetic, declinationDeg) {
        val obs = observer ?: return@remember null
        val rangeMeters = distance.toDoubleOrNull()
            ?.let { runCatching { RemoteMarker.toMeters(it, unit) }.getOrNull() }
            ?: return@remember null
        val azimuthDeg = azimuth.toDoubleOrNull() ?: return@remember null
        runCatching {
            if (azimuthIsMagnetic) {
                computeRemoteMarker(
                    observer = obs, magneticAzimuthDeg = azimuthDeg,
                    declinationDeg = declinationDeg, rangeMeters = rangeMeters,
                    origin = RemoteMarkerOrigin.RANGEFINDER
                )
            } else {
                computeRemoteMarker(
                    observer = obs, trueAzimuthDeg = azimuthDeg,
                    rangeMeters = rangeMeters, origin = RemoteMarkerOrigin.RANGEFINDER
                )
            }
        }.getOrNull()
    }
    // Bearing-only guidance (G1) to the previewed target, from the current
    // fix and live heading — the same readout a dropped pin gets once saved.
    val previewGuidance = remember(preview, observer, magneticHeadingDeg, trueHeadingDeg, title) {
        val target = preview ?: return@remember null
        val from = observer ?: return@remember null
        runCatching {
            // HD-14: relative guidance is true-north based - a magnetic
            // fallback would produce a false turn cue.
            BearingGuidanceCalculator.compute(
                from, trueHeadingDeg,
                target.target, title.trim().ifBlank { "Rangefinder waypoint" }
            )
        }.getOrNull()
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Rangefinder drop", style = MaterialTheme.typography.titleLarge)
        Text(
            "Compass Mode: aim with the live compass heading, set the ranged " +
                "distance, adjust it by drag or tap, and drop the pin at bearing + " +
                "distance — no need to walk to the target. No rangefinder is " +
                "paired in this slice: enter the distance from your rangefinder's " +
                "display, or type it manually.",
            style = MaterialTheme.typography.bodySmall
        )
        if (observer == null) {
            Text("No GPS fix yet — rangefinder drop needs your current position.", color = MaterialTheme.colorScheme.error)
        } else {
            Text("Observer fix: %.6f, %.6f".format(observer.lat, observer.lon), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(title, { title = it.take(VaultPolicy.MAX_TITLE_CHARS) }, label = { Text("Pin title") })
        Text("Rangefinder vendor (recorded on the observation; no pairing yet)", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = vendor == null, onClick = { vendor = null }, label = { Text("None / manual") })
            RangefinderPartner.entries.forEach { candidate ->
                FilterChip(selected = vendor == candidate, onClick = { vendor = candidate }, label = { Text(candidate.displayName) })
            }
        }
        OutlinedTextField(distance, { distance = it }, label = { Text("Distance (${unit.label})") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DistanceUnit.entries.forEach { candidate ->
                FilterChip(selected = unit == candidate, onClick = { unit = candidate }, label = { Text(candidate.label) })
            }
        }
        // Drag to adjust: the slider moves the previewed target live.
        // Tap to adjust: step buttons nudge the distance in the current unit.
        Slider(
            value = distanceValue.toFloat(),
            onValueChange = { setDistance(it.toDouble()) },
            valueRange = 0f..sliderMax.toFloat(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { setDistance(distanceValue - 50.0) }) { Text("−50") }
            TextButton(onClick = { setDistance(distanceValue - 10.0) }) { Text("−10") }
            TextButton(onClick = { setDistance(distanceValue + 10.0) }) { Text("+10") }
            TextButton(onClick = { setDistance(distanceValue + 50.0) }) { Text("+50") }
        }
        OutlinedTextField(azimuth, { azimuth = it }, label = { Text("Azimuth ° (${if (azimuthIsMagnetic) "magnetic" else "true"})") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = azimuthIsMagnetic, onClick = { azimuthIsMagnetic = true }, label = { Text("Magnetic") })
            FilterChip(selected = !azimuthIsMagnetic, onClick = { azimuthIsMagnetic = false }, label = { Text("True") })
            TextButton(
                enabled = magneticHeadingDeg != null || trueHeadingDeg != null,
                onClick = {
                    if (magneticHeadingDeg != null) {
                        azimuth = "%.1f".format(magneticHeadingDeg)
                        azimuthIsMagnetic = true
                    } else if (trueHeadingDeg != null) {
                        azimuth = "%.1f".format(trueHeadingDeg)
                        azimuthIsMagnetic = false
                    }
                }
            ) { Text("Use compass heading") }
        }
        declinationDeg?.let {
            Text("Local declination: %+.1f°".format(it), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            headingAccuracy, { headingAccuracy = it },
            label = { Text("Heading accuracy ° (optional)") }, singleLine = true
        )
        (localError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        preview?.let { computed ->
            Text("Target: %.6f, %.6f".format(computed.target.lat, computed.target.lon), style = MaterialTheme.typography.bodySmall)
            Text(
                "True bearing %.1f° • range %.0f m (%.0f ${unit.label})".format(
                    computed.trueBearingDeg, computed.rangeMeters,
                    RemoteMarker.fromMeters(computed.rangeMeters, unit)
                ),
                style = MaterialTheme.typography.bodySmall
            )
            previewGuidance?.let { guidance ->
                Text(
                    "Guidance: ${guidance.bearingBadge} • ${guidance.distanceText}" +
                        (guidance.turnHint?.let { " • $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Text(
                "Observer → target line: %.6f, %.6f → %.6f, %.6f".format(
                    computed.observer.lat, computed.observer.lon, computed.target.lat, computed.target.lon
                ),
                style = MaterialTheme.typography.bodySmall
            )
        } ?: run {
            if (observer != null) {
                Text("Enter a distance and an azimuth to preview the target.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(
            enabled = preview != null && vaultReady,
            onClick = {
                val reading = preview ?: return@Button
                try {
                    val accuracy = headingAccuracy.takeIf { it.isNotBlank() }?.let {
                        it.toDoubleOrNull() ?: throw NumberFormatException("heading accuracy")
                    }
                    val data = RangefinderWaypointData(
                        vendor = vendor,
                        distMeters = reading.rangeMeters,
                        headingDeg = reading.trueBearingDeg,
                        headingAccuracyDeg = accuracy,
                        sentPointLat = reading.target.lat,
                        sentPointLon = reading.target.lon,
                        usesMagneticNorth = azimuthIsMagnetic,
                        observerLat = reading.observer.lat,
                        observerLon = reading.observer.lon,
                        declinationDegApplied = reading.declinationDegApplied
                    )
                    localError = null
                    onSave(data.toVaultPin(title, nowUtc = System.currentTimeMillis()))
                } catch (_: NumberFormatException) {
                    localError = "Heading accuracy must be a number (0–180°)."
                } catch (_: IllegalArgumentException) {
                    localError = "Check the distance (> 0, max ${RemoteMarker.MAX_RANGE_METERS.toInt()} m), azimuth (0–359.99), and heading accuracy (0–180°)."
                }
            }
        ) { Text("Drop rangefinder pin") }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * HD-14: a usable TRUE heading needs a finite value and at least medium
 * sensor accuracy. Magnetic-only readings never pass here: they are not true
 * north and stay labelled as magnetic in the instruments instead.
 */
internal fun usableTrueHeadingDeg(trueHeadingDeg: Double?, accuracy: String): Double? =
    trueHeadingDeg?.takeIf { it.isFinite() && (accuracy == "HIGH" || accuracy == "MEDIUM") }

/**
 * HD-14: nullable circular smoothing. A null (or non-finite) target clears
 * the value so a previous heading never lingers; the first reading is used
 * as-is instead of easing from an arbitrary 0° that would look like north.
 */
internal fun nextSmoothedHeadingDeg(previousDeg: Double?, targetDeg: Double?, alpha: Double): Double? {
    if (targetDeg == null || !targetDeg.isFinite()) return null
    val previous = previousDeg?.takeIf { it.isFinite() }
        ?: return CompassTapeMath.normalizeDegrees(targetDeg)
    return CompassTapeMath.smoothHeadingDegrees(previous, targetDeg, alpha)
}

/**
 * HD-08: the short provider credit that stays visible on the map. Live modes
 * use their raster provider's required credit; Offline shows the installed
 * pack's own attribution (packs without one are identified by name).
 */
internal fun mapCreditLine(mode: MapLayerMode, packAttribution: String?, packName: String?): String =
    when (mode) {
        MapLayerMode.OFFLINE -> packAttribution?.takeIf { it.isNotBlank() }
            ?: packName?.takeIf { it.isNotBlank() }?.let { "Offline pack: $it" }
            ?: "Offline layers · no tile provider"
        else -> LiveMapStyle.attribution(mode)
    }

/**
 * HD-34: red-light mode reaches the legend too. Most layers already resolve
 * their own night palette in [MapLayerLegends], but the location overlay's
 * swatches are fixed day blue - they follow the puck into the red family
 * here so the legend and the map never disagree. Day legends pass through
 * unchanged.
 */
internal fun nightAwareLegends(legends: List<MapLayerLegend>, night: Boolean): List<MapLayerLegend> =
    if (!night) legends else legends.map { legend ->
        if (legend.layerId == "user-location") {
            legend.copy(swatches = legend.swatches.map { it.copy(colorHex = "#FF3B30") })
        } else {
            legend
        }
    }

/**
 * HD-14 fallback instrument: shown instead of the compass tape when no true
 * heading is known. It never prints a heading badge, and any magnetic reading
 * is explicitly labelled magnetic - never presented as north.
 */
@Composable
private fun HeadingUnavailableStrip(magneticHeadingDeg: Double?, accuracy: String, modifier: Modifier = Modifier) {
    val magnetic = magneticHeadingDeg?.takeIf { it.isFinite() }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("No true heading", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(
                if (magnetic != null) "Magnetic ${CompassTapeMath.formatHeadingBadge(magnetic)} · not true north · $accuracy"
                else "Compass $accuracy",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

/**
 * HD-16: one explanation for every location outcome - precise, approximate
 * only, denied, or device location off. Null means there is nothing to warn
 * about. Manual placement stays available in every case.
 */
internal fun locationAccessMessage(
    fine: Boolean,
    coarse: Boolean,
    locationEnabled: Boolean,
    hasCoordinate: Boolean
): String? = when {
    fine && locationEnabled && hasCoordinate -> null
    fine && locationEnabled -> "Location is on - waiting for a GPS fix. You can place pins manually meanwhile."
    coarse && locationEnabled -> "Approximate location only. Allow precise location for accurate pins, or place pins manually."
    fine || coarse -> "Device location is off. Turn it on in system settings, or place pins manually (long-press the map or Drop pin)."
    else -> "Location permission denied. Place pins manually with a long-press on the map or Drop pin."
}

/**
 * HD-07: the one small location state. It keeps the measured bearing when a
 * true heading is active, names a stale or approximate fix, and never prints
 * a heading it does not have.
 */
internal fun locationStateText(fix: FixReading?, headingDeg: Double?, trueHeadingDeg: Double?): String {
    if (fix == null) return "No location"
    val accuracy = fix.accuracyMeters?.takeIf { it.isFinite() }?.let { "±${it.toInt()} m" }
    val stateLabel = when (fix.state) {
        FixState.CURRENT -> null
        FixState.APPROXIMATE -> "approx"
        FixState.STALE -> "stale"
        FixState.ABSENT -> "no fix"
    }
    val heading = headingDeg?.takeIf { trueHeadingDeg != null }?.let { CompassTapeMath.formatHeadingBadge(it) }
    val parts = listOfNotNull(accuracy, stateLabel, heading)
    return when {
        parts.isNotEmpty() -> parts.joinToString(" · ")
        fix.state == FixState.CURRENT -> "Fix"
        else -> "No location"
    }
}

/** HD-16: the short reason behind the location state chip. */
internal fun locationStateHint(gnssState: String): String = when (gnssState) {
    "FIX" -> "Live fix"
    "COARSE_ONLY" -> "Approximate only"
    "PERMISSION_REQUIRED" -> "Permission needed"
    "DISABLED" -> "GPS off"
    "NO_GPS_PROVIDER" -> "No GPS"
    "SEARCHING" -> "Searching"
    "STALE" -> "Fix is stale"
    else -> "No fix"
}

/**
 * HD-07: live dashboard cells only. There is deliberately no scope row -
 * track and lap are not wired to a recorder feed, so offering the switch
 * would only produce values that never change.
 */
@Composable
private fun LiveTelemetryGrid(telemetry: FieldTelemetry) {
    val layout = remember { DashboardLayout.liveOnly() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        layout.cells.chunked(layout.columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { cell ->
                    val value = DashboardResolver.resolve(cell, telemetry, track = null, lap = null)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(
                                value.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                            Text(
                                value.valueText,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (value.available) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                            )
                            value.subText?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                }
                repeat(layout.columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * HD-37: process-memory holder for the map's transient, private UI state.
 *
 * It exists because the Map tree is recreated on rotation and when another
 * tab is shown. Values here survive that recreation but never enter Android
 * saved-instance-state, so private pin text cannot be serialized into a
 * Bundle. [purgeDrafts] runs on explicit discard, successful save and lock;
 * [purge] also drops the non-sensitive scroll positions.
 */
internal object MapDraftMemory {
    private val values = mutableMapOf<String, Any?>()

    var toolsScrollPosition: Int = 0
    var legendsScrollPosition: Int = 0

    fun get(key: String): Any? = values[key]

    fun put(key: String, value: Any?) {
        if (value == null) values.remove(key) else values[key] = value
    }

    /** Drops editor drafts and the fix they were seeded from. */
    fun purgeDrafts() {
        values.keys
            .filter { it.startsWith("pinDraft.") || it.startsWith("pin.drop") }
            .forEach { values.remove(it) }
    }

    fun purge() {
        values.clear()
        toolsScrollPosition = 0
        legendsScrollPosition = 0
    }
}

/**
 * HD-37: a `remember` whose value lives in [MapDraftMemory] instead of the
 * composition. It survives rotation and tab switches, and is never written
 * to a saved-instance-state Bundle.
 */
@Composable
internal fun <T> rememberMemoryState(key: String, initial: () -> T): MutableState<T> {
    val state = remember(key) {
        @Suppress("UNCHECKED_CAST")
        val stored = MapDraftMemory.get(key) as T?
        mutableStateOf(stored ?: initial())
    }
    SideEffect { MapDraftMemory.put(key, state.value) }
    return state
}
