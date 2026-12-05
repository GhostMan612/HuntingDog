// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.huntingdog.core.map.TrapCheckStatus
import com.huntingdog.core.sensors.FieldTelemetry
import com.huntingdog.ui.sensors.FieldStatusStrip
import com.huntingdog.data.vault.*
import com.huntingdog.ui.FieldState
import com.huntingdog.ui.FieldViewModel
import com.huntingdog.ui.ai.HoundOrbSheet
import com.huntingdog.R
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(state: FieldState, model: FieldViewModel, nightVisionMode: Boolean, telemetry: FieldTelemetry, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var packId by remember { mutableStateOf<String?>(null) }
    val pack = state.mapPacks.firstOrNull { it.id == packId } ?: state.mapPacks.firstOrNull()
    val style = remember(pack, nightVisionMode) {
        runCatching { LocalMapStyle.json(context, nightVisionMode, pack, model.mapPacks) }
            .getOrElse { LocalMapStyle.json(context, nightVisionMode, null, model.mapPacks) }
    }
    var sheet by remember { mutableStateOf(false) }
    var houndSheet by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VaultPin?>(null) }
    var dropLat by remember { mutableStateOf(46.0) }
    var dropLon by remember { mutableStateOf(-94.5) }
    var wind by remember { mutableStateOf("") }
    var activeStandId by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var exportGpx by remember { mutableStateOf<Boolean?>(null) }
    var includePrivate by remember { mutableStateOf(false) }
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
    }
    Column(modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Hunting Dog • Map", style = MaterialTheme.typography.headlineSmall)
        FieldStatusStrip(telemetry) { model.sensors.refreshPermissions() }
        if (state.actionError != null) Text(state.actionError, color = MaterialTheme.colorScheme.error)
        state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Box(Modifier.fillMaxWidth().weight(1f)) {
        NativeMapCanvas(style, state.pins, state.tracks, state.lands, nightVisionMode,
            wind.toDoubleOrNull(), activeStandId, now, pack,
            onDrop = { lat, lon -> editing = null; dropLat = lat; dropLon = lon; sheet = true },
            onSelect = { id -> editing = state.pins.firstOrNull { it.id == id }; activeStandId = id; sheet = true },
            modifier = Modifier.fillMaxSize())
        FloatingActionButton(onClick = { houndSheet = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
            Image(painterResource(if (nightVisionMode) R.drawable.ic_hound_voice_orb_night else R.drawable.ic_hound_voice_orb),
                contentDescription = "Open Hound Voice Orb", modifier = Modifier.size(56.dp))
        }
        }
        Text(if (pack == null) "No tile pack installed. Local markers only — import a pack for terrain."
            else "Offline: ${pack.name}", style = MaterialTheme.typography.bodySmall)
        Text("Green markers: MN public-land centers, not access boundaries. Verify closures.", style = MaterialTheme.typography.bodySmall)
        pack?.details?.attribution?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !state.vaultLoading && state.vaultError == null, onClick = { editing = null; sheet = true }) { Text("Drop pin") }
            TextButton(onClick = { importPack.launch(arrayOf("*/*")) }) { Text("Import offline pack") }
            if (pack != null) TextButton(onClick = { removePack = true }) { Text("Remove offline pack") }
            TextButton(enabled = !state.vaultLoading && state.vaultError == null,
                onClick = { importSpatial.launch(arrayOf("*/*")) }) { Text("Import GPX / GeoJSON") }
            TextButton(enabled = !state.vaultLoading && state.vaultError == null, onClick = { exportGpx = false }) { Text("Export GeoJSON") }
            TextButton(enabled = !state.vaultLoading && state.vaultError == null, onClick = { exportGpx = true }) { Text("Export GPX") }
        }
        if (state.mapPacks.size > 1) Row(Modifier.horizontalScroll(rememberScrollState())) {
            state.mapPacks.forEach { candidate ->
                FilterChip(selected = pack?.id == candidate.id, onClick = { packId = candidate.id }, label = { Text(candidate.name) })
            }
        }
        OutlinedTextField(wind, { wind = it; model.setHoundWind(it) }, label = { Text("Wind from ° (manual; select a stand for scent estimate)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        state.vaultError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.pins.isEmpty()) Text("Long-press the map or use Drop pin. New pins are private.")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 128.dp)) {
            items(state.pins, key = { it.id }) { pin ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { editing = pin; activeStandId = pin.id; sheet = true }) { Text("${pin.type} • ${pin.title}") }
                    if (pin.type == PinType.TRAP) {
                        val status = TrapCheckStatus.evaluate(pin, now)
                        Text("${status.state} • ${String.format(Locale.ROOT, "%.1f", status.remainingHours)}h")
                    }
                }
            }
        }
    }
    if (houndSheet) HoundOrbSheet(model) { houndSheet = false }
    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false }) {
        PinDropSheet(editing, dropLat, dropLon,
            onSave = { pin -> model.savePin(pin, editing != null) { sheet = false } },
            onDelete = editing?.let { pin -> { model.deletePin(pin.id); sheet = false } },
            error = state.actionError)
    }
    if (exportGpx != null) AlertDialog(onDismissRequest = { exportGpx = null },
        title = { Text("Export locations") },
        text = { Text("Standard export excludes all secret fishing spots and private vault locations. Including private locations writes an UNENCRYPTED file to your chosen destination, including secret spots and tracks. This never unlocks mesh sharing.") },
        confirmButton = { TextButton(onClick = { launchExport(false) }) { Text("Standard export") } },
        dismissButton = { TextButton(onClick = { launchExport(true) }) { Text("Confirm private plaintext export") } })
    if (removePack && pack != null) AlertDialog(onDismissRequest = { removePack = false },
        title = { Text("Remove offline pack?") },
        text = { Text("Remove ${pack.name} from this app. Encrypted vault pins and tracks are not removed.") },
        confirmButton = { TextButton(onClick = { model.removeMapPack(pack); removePack = false }) { Text("Remove pack") } },
        dismissButton = { TextButton(onClick = { removePack = false }) { Text("Cancel") } })
}

@Composable
private fun PinDropSheet(
    existing: VaultPin?, lat: Double, lon: Double, onSave: (VaultPin) -> Unit, onDelete: (() -> Unit)?, error: String?
) {
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var latitude by remember { mutableStateOf((existing?.lat ?: lat).toString()) }
    var longitude by remember { mutableStateOf((existing?.lon ?: lon).toString()) }
    var type by remember { mutableStateOf(existing?.type ?: PinType.TRAIL_MARKER) }
    var visibility by remember { mutableStateOf(existing?.visibility ?: PinVisibility.PRIVATE_VAULT) }
    var bearing by remember { mutableStateOf(existing?.facingBearingDeg?.toString().orEmpty()) }
    var interval by remember { mutableStateOf((existing?.trapCheckIntervalHours ?: 24).toString()) }
    var checked by remember { mutableStateOf(existing?.lastCheckedUtc) }
    var notes by remember { mutableStateOf(existing?.notes.orEmpty()) }
    var localError by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (existing == null) "Drop tactical pin" else "Edit tactical pin", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(title, { title = it }, label = { Text("Pin title") })
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            PinType.entries.forEach { candidate ->
                FilterChip(selected = type == candidate, enabled = existing?.type != PinType.SECRET_FISHING_SPOT || candidate == type,
                    onClick = { type = candidate }, label = { Text(candidate.name) })
            }
        }
        OutlinedTextField(latitude, { latitude = it }, label = { Text("Latitude") })
        OutlinedTextField(longitude, { longitude = it }, label = { Text("Longitude") })
        OutlinedTextField(bearing, { bearing = it }, label = { Text("Facing bearing ° (optional)") })
        if (type == PinType.TRAP) {
            OutlinedTextField(interval, { interval = it }, label = { Text("Trap check interval hours") })
            TextButton(onClick = { checked = System.currentTimeMillis() }) { Text(if (checked == null) "Mark checked now" else "Checked: ${java.time.Instant.ofEpochMilli(checked!!)} • check now") }
        }
        if (type == PinType.SECRET_FISHING_SPOT) Text("Secret fishing spot • PRIVATE_VAULT • never mesh-exportable")
        else Row(Modifier.horizontalScroll(rememberScrollState())) {
            PinVisibility.entries.forEach { candidate ->
                FilterChip(selected = visibility == candidate, onClick = { visibility = candidate }, label = { Text(candidate.name) })
            }
        }
        OutlinedTextField(notes, { notes = it }, label = { Text("Pin notes") })
        (localError ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            try {
                val now = System.currentTimeMillis()
                val pin = VaultPolicy.forStorage(VaultPin(
                    id = existing?.id ?: UUID.randomUUID().toString(), type = type, title = title.trim(),
                    lat = latitude.toDouble(), lon = longitude.toDouble(), altitudeM = existing?.altitudeM,
                    facingBearingDeg = bearing.takeIf { it.isNotBlank() }?.toDouble(), visibility = visibility,
                    trapCheckIntervalHours = if (type == PinType.TRAP) interval.toInt() else null,
                    lastCheckedUtc = if (type == PinType.TRAP) checked else null, notes = notes,
                    createdAtUtc = existing?.createdAtUtc ?: now, updatedAtUtc = now))
                localError = null
                onSave(pin)
            } catch (_: IllegalArgumentException) { localError = "Check title, coordinates, bearing (0–359.99), and interval (1–720h)." }
        }) { Text("Save tactical pin") }
        onDelete?.let { TextButton(onClick = it) { Text("Delete pin") } }
        Spacer(Modifier.height(24.dp))
    }
}
