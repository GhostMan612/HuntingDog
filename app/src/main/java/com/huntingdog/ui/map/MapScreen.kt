// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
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
import com.huntingdog.core.sensors.FixReading
import com.huntingdog.core.sensors.FixSource
import com.huntingdog.core.sensors.FixState
import com.huntingdog.core.sensors.DashboardScope
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.sensors.DashboardOverlay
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
fun MapScreen(state: FieldState, model: FieldViewModel, nightVisionMode: Boolean, telemetry: FieldTelemetry, modifier: Modifier = Modifier, activityId: String? = null) {
    val context = LocalContext.current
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
        runCatching {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val loc = manager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (loc != null) {
                lastKnownLoc = GeoCoordinate(loc.latitude, loc.longitude)
                lastKnownAccuracy = if (loc.hasAccuracy()) loc.accuracy else null
                 lastKnownTimeMs = loc.time
            }
        }
    }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            queryLastKnown()
            model.sensors.refreshPermissions()
        }
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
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
    var sheet by remember { mutableStateOf(false) }
    // 9C dashboard: configurable cell grid under the compass tape. The
    // layout is fixed at the default until the per-cell edit screen lands
    // (follow-up); track/lap data is null until the recorder feed is wired
    // in (follow-up), so track cells read "—" until then.
    val dashboardLayout by remember { mutableStateOf(DashboardLayout.default()) }
    var dashboardScope by remember { mutableStateOf(DashboardScope.WHOLE_TRACK) }
    var houndSheet by remember { mutableStateOf(false) }
    var toolsSheet by remember { mutableStateOf(false) }
    var remoteMarkerSheet by remember { mutableStateOf(false) }
    var rangefinderSheet by remember { mutableStateOf(false) }
    var legendsSheet by remember { mutableStateOf(false) }
    var reconSheet by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VaultPin?>(null) }
    var viewing by remember { mutableStateOf<VaultPin?>(null) }
    // HD-13: deletes are confirmed first, naming the exact record.
    var pendingDelete by remember { mutableStateOf<VaultPin?>(null) }
    // HD-17: every pin-sheet exit goes through one path, so a dismissed,
    // saved or deleted edit never leaves an invisible sheet padding the
    // camera. The edit object is not itself a visible sheet.
    fun closePinSheet() {
        sheet = false
        editing = null
    }
    var dropLat by remember { mutableStateOf<Double?>(null) }
    var dropLon by remember { mutableStateOf<Double?>(null) }
    var dropSource by remember { mutableStateOf<FixSource?>(null) }
    var dropAccuracy by remember { mutableStateOf<Float?>(null) }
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
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.actionError != null) Text(state.actionError, color = MaterialTheme.colorScheme.error)
        styleError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Box(Modifier.fillMaxWidth().weight(1f)) {
        val activeRecon = state.droneMissions.firstOrNull { it.id == state.activeReconMissionId }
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
            // HD-17 (A-P3-22): only VISIBLE sheets push the camera focal
            // point up. The edit object is not a sheet, and marker Details
            // and the rangefinder sheet count too.
            sheetOpen = mapSheetVisible(
                pinEditor = sheet,
                tools = toolsSheet,
                legends = legendsSheet,
                hound = houndSheet,
                recon = reconSheet,
                remoteMarker = remoteMarkerSheet,
                rangefinder = rangefinderSheet,
                markerDetails = viewing != null
            ))
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            // HD-14: the tape's badge always prints a numeric heading, so it
            // is only shown while a true heading exists. Without one, the
            // fallback names the gap and, if available, labels the magnetic
            // reading as magnetic - never as north. Gating on trueHeading
            // (not just the smoothed value) drops a stale reading in the same
            // frame it becomes unusable, before the clearing effect runs.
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
            FieldStatusStrip(telemetry, shadowed = true) { model.sensors.refreshPermissions() }
            DashboardOverlay(
                layout = dashboardLayout,
                scope = dashboardScope,
                telemetry = telemetry,
                track = null,
                lap = null,
                onScopeChange = { dashboardScope = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top
            ) {
                CompassRoseButton(
                    onNorthUp = { northUpSignal++ },
                    onCenter = {
                        if (ContextCompat.checkSelfPermission(
                                context, Manifest.permission.ACCESS_FINE_LOCATION
                            ) == PackageManager.PERMISSION_GRANTED
                        ) {
                            if (telemetryLocation == null) queryLastKnown()
                            model.sensors.refreshPermissions()
                            if (telemetryLocation == null && lastKnownLoc == null) {
                                compassMessage = "No GPS fix yet — showing last position when available."
                            } else {
                                compassMessage = null
                            }
                            centerSignal++
                        } else {
                            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                    }
                )
                Spacer(Modifier.weight(1f))
                Box {
                    Surface(
                        onClick = { layerMenuOpen = true },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(layerMode.label)
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                        }
                    }
                    DropdownMenu(
                        expanded = layerMenuOpen,
                        onDismissRequest = { layerMenuOpen = false }
                    ) {
                        MapLayerMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                onClick = {
                                    layerMode = mode
                                    // HD-06: an explicit choice survives tab
                                    // changes, rotation and relaunch.
                                    layerPreferences.saveLayerMode(activityId, mode)
                                    layerMenuOpen = false
                                }
                            )
                        }
                    }
                }
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { legendsSheet = true }) { Text("Legends") }
            }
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
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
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
                    color = Color.White,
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
                        .semantics { contentDescription = "Open Hound Voice Orb" }
                        .clickable { houndSheet = true }
                ) {
                    AnimatedHoundOrb(mode = HoundOrbMode.IDLE, orbSize = 104.dp, animated = false)
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd)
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
                                color = Color.White,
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
                        modifier = Modifier.size(36.dp)
                            .clickable { showTileInfo = !showTileInfo }
                            .semantics { contentDescription = "Map attribution and tile source details" }
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            modifier = Modifier.padding(7.dp)
                        )
                    }
                }
            }
        }
        state.vaultError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (houndSheet) HoundOrbSheet(model) { houndSheet = false }
    if (toolsSheet) ModalBottomSheet(onDismissRequest = { toolsSheet = false }) {
        MapToolsSheet(
            pack = pack,
            packs = state.mapPacks,
            mapPacksError = state.mapPacksError,
            wind = wind,
            onWindChange = { model.setHoundWind(it) },
            pins = state.pins,
            now = now,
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
    if (legendsSheet) ModalBottomSheet(onDismissRequest = { legendsSheet = false }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Layer legends", style = MaterialTheme.typography.titleLarge)
            Text(
                "Basemap: ${layerMode.label}. Symbols match what the map draws${if (nightVisionMode) " (night palette)" else ""}.",
                style = MaterialTheme.typography.bodySmall
            )
            MapLayerLegendList(MapLayerLegends.legendsFor(nightVisionMode))
            Spacer(Modifier.height(24.dp))
        }
    }
    if (reconSheet) ReconMissionSheet(model, state, telemetry) { reconSheet = false }
    if (rangefinderSheet) ModalBottomSheet(onDismissRequest = { rangefinderSheet = false }) {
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
    if (remoteMarkerSheet) ModalBottomSheet(onDismissRequest = { remoteMarkerSheet = false }) {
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
    // REA pass 2, HuntWise 12H: the tabbed marker sheet is the pin view
    // path — both pin-tap routes (map tap, tools-sheet pin list) open it,
    // and Edit inside it hands off to PinDropSheet.
    val viewedPin = viewing
    if (viewedPin != null) ModalBottomSheet(onDismissRequest = { viewing = null }) {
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
    if (sheet) ModalBottomSheet(onDismissRequest = { closePinSheet() }) {
        val editingPin = editing
        PinDropSheet(editingPin, dropLat, dropLon, dropSource, dropAccuracy,
            onSave = { pin -> model.savePin(pin, editingPin != null) { closePinSheet() } },
            onDelete = editingPin?.let { pin -> { pendingDelete = pin; closePinSheet() } },
            error = state.actionError)
    }
    // HD-13: the exact record title is named and Cancel is neutral; nothing
    // is deleted until the user confirms in this dialog.
    pendingDelete?.let { pin ->
        // Close only after the pin actually leaves the vault; a failed write
        // keeps the dialog and shows the error in it (HD-13).
        LaunchedEffect(state.pins) {
            if (state.pins.none { it.id == pin.id }) pendingDelete = null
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

@Composable
private fun CompassRoseButton(onNorthUp: () -> Unit, onCenter: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    Box(
        Modifier.size(48.dp)
            .background(surface.copy(alpha = 0.55f), CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { onCenter() },
                    onTap = { onNorthUp() }
                )
            }
            .semantics { contentDescription = "North-up. Double-tap to center on me" }
    ) {
        Canvas(Modifier.fillMaxSize().padding(9.dp)) {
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
private fun MapToolsSheet(
    pack: OfflineMapPack?,
    packs: List<OfflineMapPack>,
    mapPacksError: String?,
    wind: String,
    onWindChange: (String) -> Unit,
    pins: List<VaultPin>,
    now: Long,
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
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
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

        MapToolsGroup(title = "Inspection planning", subtitle = "Recon mission planner") {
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

@Composable
private fun PinDropSheet(
    existing: VaultPin?, lat: Double?, lon: Double?, source: FixSource?, accuracyMeters: Float?,
    onSave: (VaultPin) -> Unit, onDelete: (() -> Unit)?, error: String?
) {
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var latitude by remember { mutableStateOf((existing?.lat ?: lat)?.toString().orEmpty()) }
    var longitude by remember { mutableStateOf((existing?.lon ?: lon)?.toString().orEmpty()) }
    var type by remember { mutableStateOf(existing?.type ?: PinType.TRAIL_MARKER) }
    var visibility by remember { mutableStateOf(existing?.visibility ?: PinVisibility.PRIVATE_VAULT) }
    var bearing by remember { mutableStateOf(existing?.facingBearingDeg?.toString().orEmpty()) }
    var interval by remember { mutableStateOf((existing?.trapCheckIntervalHours ?: 24).toString()) }
    var checked by remember { mutableStateOf(existing?.lastCheckedUtc) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    // Visual zone (REA wave 2, item 02; spec docs/rea/specs/geofence-model.md):
    // circle radius in whole metres (blank = no circle) and WSEN box bounds
    // in decimal degrees (all four or none). Pre-filled from the pin being
    // edited; cleared on save when all shape fields are blank. Editing a zone
    // on a PRIVATE_VAULT pin is allowed — privacy governs sharing, not local
    // use. HD-18: no notification switch is offered until monitoring,
    // permission, delivery and failure states exist, but any stored enter/exit
    // flags are carried through unchanged so a saved zone keeps its data.
    var radius by remember { mutableStateOf(existing?.geofence?.circleRadiusM?.toString().orEmpty()) }
    var boxSouth by remember { mutableStateOf(existing?.geofence?.boxSouth?.toString().orEmpty()) }
    var boxWest by remember { mutableStateOf(existing?.geofence?.boxWest?.toString().orEmpty()) }
    var boxNorth by remember { mutableStateOf(existing?.geofence?.boxNorth?.toString().orEmpty()) }
    var boxEast by remember { mutableStateOf(existing?.geofence?.boxEast?.toString().orEmpty()) }
    var storedNotifyEnter by remember { mutableStateOf(existing?.geofence?.notifyEnter ?: false) }
    var storedNotifyExit by remember { mutableStateOf(existing?.geofence?.notifyExit ?: false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (existing == null) "Drop tactical pin" else "Edit tactical pin", style = MaterialTheme.typography.titleLarge)
        Image(
            painter = painterResource(PinIconCatalog.drawableFor(type)),
            contentDescription = type.name,
            modifier = Modifier.size(44.dp)
        )
        OutlinedTextField(title, { title = it.take(VaultPolicy.MAX_TITLE_CHARS) }, label = { Text("Pin title") })
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            PinType.entries.forEach { candidate ->
                FilterChip(selected = type == candidate, enabled = existing?.type != PinType.SECRET_FISHING_SPOT || candidate == type,
                    onClick = { type = candidate }, label = { Text(candidate.name) })
            }
        }
        OutlinedTextField(latitude, { latitude = it }, label = { Text("Latitude") })
        OutlinedTextField(longitude, { longitude = it }, label = { Text("Longitude") })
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
        OutlinedTextField(bearing, { bearing = it }, label = { Text("Facing bearing ° (optional)") })
        if (type == PinType.TRAP) {
            OutlinedTextField(interval, { interval = it }, label = { Text("Trap check interval hours") })
            CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { checked = System.currentTimeMillis() }) { Text(if (checked == null) "Mark checked now" else "Checked: ${java.time.Instant.ofEpochMilli(checked!!)} • check now") }
        }
        if (type == PinType.SECRET_FISHING_SPOT) Text("Secret fishing spot • PRIVATE_VAULT • never mesh-exportable")
        else Row(Modifier.horizontalScroll(rememberScrollState())) {
            PinVisibility.entries.forEach { candidate ->
                FilterChip(selected = visibility == candidate, onClick = { visibility = candidate }, label = { Text(candidate.name) })
            }
        }
        OutlinedTextField(notes, { notes = it.take(VaultPolicy.MAX_NOTES_CHARS) }, label = { Text("Pin notes") })
        Text("Visual zone (optional)", style = MaterialTheme.typography.titleMedium)
        Text(
            "A boundary drawn around this pin on the map. No entry/exit alerts are sent: zone monitoring and notification delivery are not available yet. Circle is centred on the pin; box bounds are decimal degrees. Leave all shape fields blank for no zone.",
            style = MaterialTheme.typography.bodySmall
        )
        if (storedNotifyEnter || storedNotifyExit) {
            Text(
                "This zone has stored alert flags. They are kept unchanged, but they do not send alerts.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        OutlinedTextField(radius, { radius = it }, label = { Text("Circle radius m (blank = none)") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(boxSouth, { boxSouth = it }, label = { Text("Box south °") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(boxNorth, { boxNorth = it }, label = { Text("Box north °") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(boxWest, { boxWest = it }, label = { Text("Box west °") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(boxEast, { boxEast = it }, label = { Text("Box east °") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        (localError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        CyberdeckButton(onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            try {
                val now = System.currentTimeMillis()
                require(latitude.isNotBlank() && longitude.isNotBlank()) {
                    "Enter coordinates: no current fix was available."
                }
                // Visual zone: a partial box (some bounds entered, others
                // blank) has no well-defined rectangle. The helper also keeps
                // any stored notify flags without offering them.
                val geofence = zoneGeofenceForSave(
                    radiusText = radius,
                    boxSouthText = boxSouth,
                    boxWestText = boxWest,
                    boxNorthText = boxNorth,
                    boxEastText = boxEast,
                    storedNotifyEnter = storedNotifyEnter,
                    storedNotifyExit = storedNotifyExit
                )
                val pin = VaultPolicy.forStorage(VaultPin(
                    id = existing?.id ?: UUID.randomUUID().toString(), type = type, title = title.trim(),
                    lat = latitude.toDouble(), lon = longitude.toDouble(), altitudeM = existing?.altitudeM,
                    facingBearingDeg = bearing.takeIf { it.isNotBlank() }?.toDouble(), visibility = visibility,
                    trapCheckIntervalHours = if (type == PinType.TRAP) interval.toInt() else null,
                    lastCheckedUtc = if (type == PinType.TRAP) checked else null, notes = notes,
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
