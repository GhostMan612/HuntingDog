// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshPermissionPolicy
import com.huntingdog.core.mesh.MeshPermissionState
import com.huntingdog.core.mesh.MeshRadioKind
import com.huntingdog.ui.FieldViewModel
import com.huntingdog.ui.MESH_LEDGER_PAGE_SIZE
import com.huntingdog.ui.SosSendState

/**
 * HD-48: one readiness row per mesh transport. The transport reports only
 * which bearers are running plus a free-text message, so the sheet maps that
 * (and the permission/location/radio checks it already performs) onto a
 * per-transport state. Discovery running is not a formed group and a radio
 * send is never a delivery acknowledgement, so no row ever says "connected".
 */
internal enum class MeshRadioReadiness {
    READY,
    NEEDS_PERMISSION,
    LOCATION_OFF,
    RADIO_OFF,
    UNAVAILABLE,
    ERROR,
    NOT_STARTED
}

internal data class MeshRadioStatus(
    val bearer: MeshBearer,
    val readiness: MeshRadioReadiness,
    val title: String,
    val detail: String,
    val retryable: Boolean
)

internal fun meshRadioName(bearer: MeshBearer): String = when (bearer) {
    MeshBearer.BLE -> "BLE"
    MeshBearer.WIFI_DIRECT -> "Wi-Fi Direct"
    MeshBearer.MESHTASTIC_LORA -> "Meshtastic LoRa"
    MeshBearer.QR_OFFLINE -> "QR"
}

// Hoisted out of the per-row derivation: these are compiled once, not on
// every recomposition of the mesh sheet.
private val BLE_BEARER_PATTERN = Regex("\\bBLE\\b|\\bBluetooth\\b", RegexOption.IGNORE_CASE)
private val WIFI_DIRECT_BEARER_PATTERN = Regex("\\bWi-?Fi(\\s+Direct)?\\b", RegexOption.IGNORE_CASE)
// Sentence/clause boundaries for attributing a failure to one transport.
private val BEARER_CLAUSE_SEPARATOR = Regex("[.;!?]\\s+|\\s+-\\s+|\\n+")
private val BEARER_FAILURE_WORDS = listOf(
    "failed", "could not", "unavailable", "is off", "denied", "in use", "not active",
    "not formed", "did not join", "not available", "turned off"
)

/**
 * The transport's own failure text for [bearer], or null when [message] is
 * not about that transport or does not describe a failure. This only labels
 * the row; the sheet always prints the transport message verbatim as well.
 */
internal fun meshRadioFailureMessage(bearer: MeshBearer, message: String): String? {
    val text = message.trim()
    if (text.isEmpty()) return null
    // Word boundaries: "available" must not count as a BLE message.
    val namePattern = when (bearer) {
        MeshBearer.BLE -> BLE_BEARER_PATTERN
        MeshBearer.WIFI_DIRECT -> WIFI_DIRECT_BEARER_PATTERN
        MeshBearer.MESHTASTIC_LORA, MeshBearer.QR_OFFLINE -> return null
    }
    // Clause-local matching is a heuristic, not attribution: the transport
    // reports one shared free-text message, so a failure that names no
    // transport, or a success clause repeating a failing transport's name,
    // cannot be told apart perfectly. Restricting the failure word to the
    // same clause at least keeps a transport that appears only in a success
    // clause ("Wi-Fi Direct failed; BLE discovery is active") out of error.
    val failure = text.split(BEARER_CLAUSE_SEPARATOR).any { clause ->
        namePattern.containsMatchIn(clause) &&
            BEARER_FAILURE_WORDS.any { clause.contains(it, ignoreCase = true) }
    }
    return text.takeIf { failure }
}

/**
 * HD-48: derives one transport's readiness from state the sheet already has.
 * Permission, Location and radio-power problems win over discovery state;
 * a running discovery reports readiness without claiming a connection, and
 * a stopped radio is labelled "group not formed" for Wi-Fi Direct because no
 * P2P group exists outside a send.
 */
internal fun meshRadioStatus(
    bearer: MeshBearer,
    sdkInt: Int,
    grantedPermissions: Set<String>,
    locationEnabled: Boolean,
    radioAvailable: Boolean,
    radioEnabled: Boolean,
    discoveryActive: Boolean,
    discoveredPeerCount: Int,
    transportMessage: String
): MeshRadioStatus {
    val name = meshRadioName(bearer)
    val kind = when (bearer) {
        MeshBearer.BLE -> MeshRadioKind.BLE
        MeshBearer.WIFI_DIRECT -> MeshRadioKind.WIFI_DIRECT
        MeshBearer.MESHTASTIC_LORA, MeshBearer.QR_OFFLINE -> null
    }
    if (kind == null) {
        return MeshRadioStatus(
            bearer, MeshRadioReadiness.UNAVAILABLE, "$name: no radio",
            "This build attaches no radio for $name. QR packs are the offline path.",
            retryable = false
        )
    }
    if (MeshPermissionPolicy.requiredPermissions(sdkInt, kind).any { it !in grantedPermissions }) {
        return MeshRadioStatus(
            bearer, MeshRadioReadiness.NEEDS_PERMISSION, "$name: needs permission",
            MeshPermissionPolicy.userMessage(MeshPermissionState.MISSING_PERMISSION, kind),
            retryable = false
        )
    }
    if (MeshPermissionPolicy.requiresLocationToggle(sdkInt, kind) && !locationEnabled) {
        return MeshRadioStatus(
            bearer, MeshRadioReadiness.LOCATION_OFF, "$name: Location off",
            MeshPermissionPolicy.userMessage(MeshPermissionState.LOCATION_TOGGLE_OFF, kind),
            retryable = false
        )
    }
    if (!radioAvailable) {
        return MeshRadioStatus(
            bearer, MeshRadioReadiness.UNAVAILABLE, "$name: unavailable",
            "This device has no $name radio. QR packs remain available.",
            retryable = false
        )
    }
    if (!radioEnabled) {
        return MeshRadioStatus(
            bearer, MeshRadioReadiness.RADIO_OFF, "$name: radio off",
            MeshPermissionPolicy.userMessage(MeshPermissionState.RADIO_DISABLED, kind),
            retryable = true
        )
    }
    if (discoveryActive) {
        val peers = when (discoveredPeerCount) {
            0 -> "no partner discovered yet"
            1 -> "1 partner discovered"
            else -> "$discoveredPeerCount partners discovered"
        }
        val detail = when (bearer) {
            MeshBearer.BLE ->
                "Discovery is on in the foreground ($peers). A send still needs the recipient's advertised BLE key."
            else ->
                "Discovery is on in the foreground ($peers). A Wi-Fi Direct group is formed per send; delivery is not acknowledged."
        }
        return MeshRadioStatus(bearer, MeshRadioReadiness.READY, "$name: ready", detail, retryable = false)
    }
    val failure = meshRadioFailureMessage(bearer, transportMessage)
    if (failure != null) {
        return MeshRadioStatus(bearer, MeshRadioReadiness.ERROR, "$name: error", failure, retryable = true)
    }
    val title: String
    val detail: String
    if (bearer == MeshBearer.WIFI_DIRECT) {
        title = "Wi-Fi Direct: group not formed"
        detail = "Discovery is off, so no group exists. Start discovery, or use QR/manual fallback."
    } else {
        title = "$name: not started"
        detail = "Discovery is off. Start $name discovery, or use QR/manual fallback."
    }
    return MeshRadioStatus(bearer, MeshRadioReadiness.NOT_STARTED, title, detail, retryable = true)
}

@Composable
private fun MeshRadioStatusRow(status: MeshRadioStatus, enabled: Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(status.title, style = MaterialTheme.typography.titleSmall)
        Text(status.detail, style = MaterialTheme.typography.bodySmall)
        if (status.retryable) {
            CyberdeckButton(
                style = CyberdeckButtonStyle.Ghost,
                enabled = enabled,
                onClick = onRetry
            ) { Text("Retry ${meshRadioName(status.bearer)}") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshSheet(model: FieldViewModel, onDismiss: () -> Unit) {
    val state by model.mesh.collectAsStateWithLifecycle()
    val telemetry by model.telemetry.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var peerCard by remember { mutableStateOf("") }
    // Plan A (A-P2-13): selection lives in the VM (MeshUiState.selectedPeerId),
    // initialised once and falling back to the first peer only when the selected
    // id disappears — a peers-list refresh no longer re-addresses packs.
    val selectedPeerId = state.selectedPeerId
    var message by remember { mutableStateOf("") }
    var incoming by remember { mutableStateOf("") }
    var standStatus by remember { mutableStateOf("OCCUPIED") }
    var standExpiry by remember { mutableStateOf("120") }
    var selectedRadioKey by remember { mutableStateOf("") }
    var confirmWifiRecipient by remember { mutableStateOf(false) }
    // REA 8I: SOS activation confirm + the fan-out pack awaiting a Wi-Fi
    // Direct recipient confirm (null = no SOS pack is being confirmed).
    var confirmSos by remember { mutableStateOf(false) }
    var confirmWifiSosPack by remember { mutableStateOf<String?>(null) }
    var permissionTick by remember { mutableIntStateOf(0) }
    val grantedRadioPermissions = MeshPermissionPolicy.allRuntimePermissions.filter {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }.toSet()
    val missingPermissions = MeshPermissionPolicy.missingPermissions(
        Build.VERSION.SDK_INT,
        setOf(MeshRadioKind.BLE, MeshRadioKind.WIFI_DIRECT),
        grantedRadioPermissions
    )
    val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val systemLocationEnabled = runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            locationManager?.isLocationEnabled == true
        } else {
            @Suppress("DEPRECATION")
            locationManager?.let {
                it.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    it.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            } == true
        }
    }.getOrDefault(false)
    val locationToggleBlocked =
        (MeshPermissionPolicy.requiresLocationToggle(Build.VERSION.SDK_INT, MeshRadioKind.BLE) ||
            MeshPermissionPolicy.requiresLocationToggle(Build.VERSION.SDK_INT, MeshRadioKind.WIFI_DIRECT)) &&
            !systemLocationEnabled
    // HD-48: radio power/capability for the per-transport readiness rows. The
    // recheck tick is a Compose key: Retry re-reads adapter state instead of
    // trusting a stale composition (there is no radio-state broadcast here).
    var radioRecheckTick by remember { mutableIntStateOf(0) }
    val bluetoothAdapter = remember(context) {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    val bluetoothAvailable = remember(context, bluetoothAdapter) {
        bluetoothAdapter != null &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    }
    val wifiDirectAvailable = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
    }
    val bluetoothEnabled = remember(radioRecheckTick, permissionTick, bluetoothAdapter) {
        runCatching { bluetoothAdapter?.isEnabled == true }.getOrDefault(false)
    }
    val wifiEnabled = remember(radioRecheckTick, permissionTick, context) {
        runCatching {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.isWifiEnabled == true
        }.getOrDefault(false)
    }
    // HD-48: the user can enable Bluetooth or Wi-Fi in system settings and
    // come back; no radio-state broadcast is registered here, so re-read the
    // adapters on ON_RESUME by bumping the same recheck tick Retry uses.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) radioRecheckTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionTick++
        // Plan A (A-P2-6): a grant while the sheet is open must take effect now,
        // not after a sheet/tab cycle. refreshPermissions() restarts sensor
        // collection, which re-captures fine/coarse permission state.
        model.sensors.refreshPermissions()
    }
    var scanMode by remember { mutableStateOf<String?>(null) }
    var pendingScanMode by remember { mutableStateOf<String?>(null) }
    var scanStatus by remember { mutableStateOf("") }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val mode = pendingScanMode
        pendingScanMode = null
        if (granted && mode != null) {
            scanMode = mode
        } else if (mode != null) {
            scanStatus = "Camera permission denied. Paste the QR text manually instead."
        }
    }
    fun requestScan(mode: String) {
        pendingScanMode = mode
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingScanMode = null
            scanMode = mode
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    val selectedRadio = state.discoveredPeers.firstOrNull { it.key == selectedRadioKey }
    // A-P3-11: stopping discovery on every composition disposal killed it on
    // rotation (a configuration change), forcing a manual restart. Stop only
    // on a genuine dismissal — during a configuration change the Activity is
    // being recreated, not torn down. The sheet's own dismiss path
    // (onDismissRequest / close button) still reaches this onDispose with
    // isChangingConfigurations false, so dismissal still stops discovery.
    val activity = context as? Activity
    DisposableEffect(model) {
        onDispose { if (activity?.isChangingConfigurations != true) model.stopMeshDiscovery() }
    }
    val activeScanMode = scanMode
    if (activeScanMode != null) {
        QrScannerScreen(
            maxChars = if (activeScanMode == "trust") 4096 else 90_000,
            onDecoded = { text ->
                if (activeScanMode == "trust") peerCard = text else incoming = text
                scanStatus = "QR code captured. Verify the contents, then continue below."
                scanMode = null
            },
            onClose = { scanMode = null },
            onManualEntry = {
                scanMode = null
                scanStatus = "Scanner closed. Paste the QR text into the field manually."
            }
        )
    } else {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Sovereign Mantle Mesh", style = MaterialTheme.typography.titleLarge)
            Text("Offline signed/encrypted partner packets. Secret fishing spots and private pins can never be encoded for mesh sharing.")
            Text(state.message)
            Text(state.transportMessage)
            if (!state.ready) {
                Text("Mesh identity or encrypted vault is still opening. Receive remains unavailable until both are ready.")
            } else {
                Text("Local peer: ${state.peerId}")
                Text("Fingerprint: ${state.fingerprint}")
                OutlinedTextField(
                    value = state.localTrustCard,
                    onValueChange = {},
                    label = { Text("My trust card") },
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!state.canSend) {
                    Text("Free receive-only: pairing and verifying/recording incoming packets are available. Sending, pin packs, SOS and stand broadcasts require Pro or an active eligible trial.")
                }
                Text("Local pairing (no radio)", style = MaterialTheme.typography.titleMedium)
                Text("Pairing exchanges trust cards in person. It starts no radio and proves no link.")
                OutlinedTextField(
                    value = peerCard,
                    onValueChange = { peerCard = it.take(4096) },
                    label = { Text("Partner trust card") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy
                )
                CyberdeckButton(
                    enabled = peerCard.isNotBlank() && !state.busy,
                    onClick = { model.pairMeshPeer(peerCard) }
                ) { Text("Pair peer") }
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { requestScan("trust") }) { Text("Scan trust card QR") }
                if (scanStatus.isNotBlank()) Text(scanStatus)
                if (state.peers.isEmpty()) {
                    Text("No partners paired yet. Exchange trust cards in person first.")
                } else {
                    Text("Paired partners", style = MaterialTheme.typography.titleMedium)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.peers.forEach { peer ->
                            FilterChip(
                                selected = selectedPeerId == peer.peerId,
                                onClick = { model.selectMeshPeer(peer.peerId) },
                                label = { Text(peer.displayName) }
                            )
                        }
                    }
                }
                Text("Radio discovery (foreground only)", style = MaterialTheme.typography.titleMedium)
                Text("Discovery finds nearby devices. It does not pair them, and a found device is not a delivery path until a send succeeds.")
                if (missingPermissions.isNotEmpty()) {
                    Text("Radio permissions are optional for QR packs. They are needed only for BLE/Wi-Fi Direct discovery.")
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { permissionLauncher.launch(missingPermissions.toTypedArray()) }) {
                        Text("Enable nearby radio permissions (${missingPermissions.size})")
                    }
                    Text("Permission state ${permissionTick + 1}.")
                }
                if (locationToggleBlocked) {
                    Text("Android Location is off. Bluetooth and Wi-Fi Direct partner discovery need Location turned on. QR packs work without it.")
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                )
                            }
                        }
                    ) {
                        Text("Open Location settings")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CyberdeckButton(enabled = !state.busy, onClick = { model.startMeshDiscovery(setOf(MeshBearer.BLE)) }) {
                        Text("Start BLE discovery")
                    }
                    CyberdeckButton(enabled = !state.busy, onClick = { model.startMeshDiscovery(setOf(MeshBearer.WIFI_DIRECT)) }) {
                        Text("Start Wi-Fi Direct discovery")
                    }
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { model.stopMeshDiscovery() }) {
                        Text("Stop radios")
                    }
                }
                // HD-48: one row per transport instead of a generic "connected"
                // indicator. Each row is derived from permission, Location,
                // radio power and discovery state; Retry restarts that radio.
                listOf(MeshBearer.BLE, MeshBearer.WIFI_DIRECT).forEach { bearer ->
                    val radioStatus = meshRadioStatus(
                        bearer = bearer,
                        sdkInt = Build.VERSION.SDK_INT,
                        grantedPermissions = grantedRadioPermissions,
                        locationEnabled = systemLocationEnabled,
                        radioAvailable = if (bearer == MeshBearer.BLE) bluetoothAvailable else wifiDirectAvailable,
                        radioEnabled = if (bearer == MeshBearer.BLE) bluetoothEnabled else wifiEnabled,
                        discoveryActive = bearer in state.activeBearers,
                        discoveredPeerCount = state.discoveredPeers.count { it.bearer == bearer },
                        transportMessage = state.transportMessage
                    )
                    MeshRadioStatusRow(radioStatus, enabled = !state.busy) {
                        radioRecheckTick++
                        model.startMeshDiscovery(setOf(bearer))
                    }
                }
                Text("One-device validation does not claim radio range. A radio send hands the pack to the transport; it is not a delivery acknowledgement.")
                Text("Manual fallback (no radio): local pairing and QR text still work. Pair a partner, create a pack, then show or paste its QR text; a radio is only one way to move it.")
                if (state.discoveredPeers.isEmpty()) {
                    Text("No radio partners discovered in this foreground session.")
                } else {
                    state.discoveredPeers.groupBy { it.bearer }.forEach { (bearer, peers) ->
                        Text("${meshRadioName(bearer)} partners (${peers.size})", style = MaterialTheme.typography.titleSmall)
                        peers.forEach { peer ->
                            val detail = if (bearer == MeshBearer.WIFI_DIRECT &&
                                peer.detail.equals("Connected", ignoreCase = true)
                            ) {
                                "P2P device reports a group (delivery still not acknowledged)"
                            } else {
                                peer.detail
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${peer.label} • $detail", Modifier.weight(1f))
                                FilterChip(
                                    selected = selectedRadioKey == peer.key,
                                    onClick = { selectedRadioKey = peer.key },
                                    label = { Text("Select") }
                                )
                            }
                        }
                    }
                    Text("Selecting a discovered device only addresses the next radio send; it does not pair the partner.")
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(8192) },
                    label = { Text("Field message") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.canSend && !state.busy
                )
                if (telemetry.gnssState == "FIX" && telemetry.latitude != null && telemetry.longitude != null) {
                    Text("GNSS fix ${telemetry.latitude}, ${telemetry.longitude} (age ${telemetry.fixAgeMs ?: 0} ms) — SOS will include coordinates.")
                } else if (telemetry.latitude != null && telemetry.longitude != null) {
                    // Plan A (P1#1): a last-known fix is shown labelled stale — it is
                    // never sent. The SOS result message says the same thing.
                    Text("Waiting for a fresh fix — last known fix ${telemetry.latitude}, ${telemetry.longitude} is stale (age ${telemetry.fixAgeMs ?: 0} ms) and will NOT be sent. An SOS created now would have no coordinates.")
                } else {
                    Text("NO GNSS FIX (${telemetry.gnssState.lowercase()}) — waiting for a fix. An SOS created now would have no coordinates.")
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CyberdeckButton(
                        enabled = state.canSend && selectedPeerId.isNotBlank() && message.isNotBlank() && !state.busy,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            model.createMeshText(selectedPeerId, message)
                        }
                    ) { Text("Create text pack") }
                    CyberdeckButton(
                        enabled = state.canSend && selectedPeerId.isNotBlank() && !state.busy,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            model.createMeshPinShare(selectedPeerId)
                        }
                    ) { Text("Share mesh pins") }
                    CyberdeckButton(
                        enabled = state.canSend && selectedPeerId.isNotBlank() && !state.busy,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            model.createMeshSos(selectedPeerId, message.ifBlank { "SOS" })
                        }
                    ) { Text("Create SOS pack") }
                }
                // REA 8I — SOS activation, reimagined as a mesh broadcast. One
                // button composes a pre-loaded SOS (mesh identity + current GPS
                // fix) and creates one encrypted pack per paired peer. Mesh
                // broadcast only: no SMS, no call center, no satellite service.
                Text("SOS broadcast (mesh only)", style = MaterialTheme.typography.titleMedium)
                Text("One button composes a pre-loaded SOS — your mesh identity plus your current GPS fix — and creates one encrypted pack per paired peer. This is a mesh broadcast only: no SMS is sent and no call center is contacted. A peer that receives it sees it in the mesh ledger.")
                if (state.peers.isEmpty()) {
                    Text("No paired peers yet — pair a partner first; SOS has nobody to broadcast to.")
                }
                Button(
                    enabled = state.canSend && state.peers.isNotEmpty() && !state.busy,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        confirmSos = true
                    }
                ) { Text("Prepare SOS packs") }
                if (state.sosPacks.isNotEmpty()) {
                    Text("SOS packs (${state.sosPacks.size}) - nothing sent yet. Send each by the selected radio, or show its QR pack text.", style = MaterialTheme.typography.titleMedium)
                    state.sosPacks.forEach { pack ->
                        val sendState = state.sosSendStates[pack.peerId] ?: SosSendState.PREPARED
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SOS -> ${pack.displayName}")
                            Button(
                                enabled = state.canSend && selectedRadio != null && !state.busy &&
                                    sendState != SosSendState.SENT && sendState != SosSendState.SENDING,
                                onClick = {
                                    val radio = selectedRadio
                                    if (radio?.bearer == MeshBearer.WIFI_DIRECT) {
                                        confirmWifiSosPack = pack.peerId
                                    } else {
                                        radio?.let { model.sendSosPackViaRadio(pack.peerId, it) }
                                    }
                                }
                            ) {
                                Text(
                                    when (sendState) {
                                        SosSendState.PREPARED -> "Send by radio"
                                        SosSendState.SENDING -> "Sending..."
                                        SosSendState.SENT -> "Sent (no ack)"
                                        SosSendState.FAILED -> "Retry send"
                                    }
                                )
                            }
                        }
                        Text(
                            when (sendState) {
                                SosSendState.PREPARED -> "Prepared - not sent."
                                SosSendState.SENDING -> "Sending..."
                                SosSendState.SENT -> "Handed to the radio - delivery is not acknowledged."
                                SosSendState.FAILED -> "Last send failed - see the message above."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = pack.packText,
                            onValueChange = {},
                            label = { Text("SOS QR pack for ${pack.displayName}") },
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("OCCUPIED", "VACANT", "EN_ROUTE", "LEFT_STAND").forEach { status ->
                        FilterChip(
                            selected = standStatus == status,
                            onClick = { standStatus = status },
                            label = { Text(status) },
                            enabled = state.canSend
                        )
                    }
                }
                OutlinedTextField(
                    value = standExpiry,
                    onValueChange = { standExpiry = it.take(4) },
                    label = { Text("Stand status minutes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.canSend && !state.busy
                )
                CyberdeckButton(
                    enabled = state.canSend && selectedPeerId.isNotBlank() && !state.busy,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        model.createMeshStandStatus(selectedPeerId, standStatus, standExpiry)
                    }
                ) { Text("Create stand-status pack") }
                if (state.generatedPack.isNotBlank()) {
                    OutlinedTextField(
                        value = state.generatedPack,
                        onValueChange = {},
                        label = { Text("QR pack text") },
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    // Plan D, A-P2-4: the send button is disabled until a pack
                    // exists. A successful send clears the pack (and this button
                    // with it), so the same signed bytes can never be re-sent
                    // and reported as a fresh success while the peer rejects the
                    // replayed packetId.
                    CyberdeckButton(
                        enabled = state.canSend && state.generatedPack.isNotBlank() && selectedRadio != null && !state.busy,
                    onClick = {
                        val radio = selectedRadio
                        if (radio?.bearer == MeshBearer.WIFI_DIRECT) {
                            confirmWifiRecipient = true
                        } else {
                            radio?.let { model.sendPendingMeshViaRadio(it) }
                        }
                    }
                ) { Text("Send generated pack by selected radio") }
                }
                if (state.generatedPack.isBlank()) {
                    Text("Create a text, pin-share, SOS, or stand-status pack first; sending enables once a pack exists. A sent pack is cleared and cannot be re-sent.")
                }
                Text("A radio send only hands the pack to the transport; delivery is not acknowledged. Confirm receipt on the partner device (its ledger shows the verified packet).")

                Text("Manual QR fallback (no radio)", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = incoming,
                    onValueChange = { incoming = it.take(90_000) },
                    label = { Text("Received QR pack") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.busy
                )
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { requestScan("pack") }) { Text("Scan pack QR") }
                if (scanStatus.isNotBlank()) Text(scanStatus)
                CyberdeckButton(
                    enabled = incoming.isNotBlank() && !state.busy,
                    onClick = { model.receiveMeshPacket(incoming) }
                ) { Text("Verify & record packet") }
                if (state.lastDecoded.isNotBlank()) Text(state.lastDecoded)
                Text("Mesh ledger", style = MaterialTheme.typography.titleMedium)
                // Plan D, A-P2-9: paginated ledger, newest first. The count
                // is explicit, undecodable rows say so, and nothing is
                // hidden behind a silent take(20).
                if (state.ledgerTotal == 0) {
                    Text("No verified packets recorded yet.")
                } else {
                    val totalPages = ledgerTotalPages(state.ledgerTotal, MESH_LEDGER_PAGE_SIZE)
                    Text(
                        "Showing ${state.ledger.size} of ${state.ledgerTotal} stored packets " +
                            "(page ${state.ledgerPage + 1} of $totalPages). " +
                            "Older packets are retained up to the ledger cap (newest 500 / last 90 days)."
                    )
                    state.ledger.forEach { entry ->
                        Text(
                            ledgerEntryLine(
                                entry,
                                state.decodedLedger[entry.packetId],
                                entry.packetId in state.undecodableLedgerIds
                            )
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = state.ledgerPage > 0 && !state.busy,
                            onClick = { model.ledgerPreviousPage() }
                        ) { Text("Newer") }
                        Button(
                            enabled = state.ledgerPage + 1 < totalPages && !state.busy,
                            onClick = { model.ledgerNextPage() }
                        ) { Text("Older") }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmWifiRecipient || confirmWifiSosPack != null) {
        val radio = selectedRadio
        // REA 8I: the same Wi-Fi Direct confirm covers a fan-out SOS pack;
        // the pack is encrypted for its own recipient peer, not the
        // single-pack generatedForPeerId.
        val sosPackId = confirmWifiSosPack
        AlertDialog(
            onDismissRequest = { confirmWifiRecipient = false; confirmWifiSosPack = null },
            title = { Text("Confirm Wi-Fi Direct recipient") },
            text = {
                Text(
                    "Send this encrypted pack via Wi-Fi Direct device ${radio?.label ?: "selected device"} (${radio?.key ?: ""})? " +
                        "The pack is encrypted for peer ${(sosPackId ?: state.generatedForPeerId).take(8)}, but Wi-Fi Direct cannot cryptographically verify the device identity before connecting."
                )
            },
            confirmButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, 
                    enabled = radio != null,
                    onClick = {
                        if (sosPackId != null) {
                            radio?.let { model.sendSosPackViaRadio(sosPackId, it, recipientConfirmed = true) }
                            confirmWifiSosPack = null
                        } else {
                            radio?.let { model.sendPendingMeshViaRadio(it, recipientConfirmed = true) }
                            confirmWifiRecipient = false
                        }
                    }
                ) { Text("Send") }
            },
            dismissButton = {
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    onClick = { confirmWifiRecipient = false; confirmWifiSosPack = null }
                ) { Text("Cancel") }
            }
        )
    }
    // REA 8I: SOS activation confirm. The dialog states the peer count and
    // the fix status; the composed message itself is built by
    // SosActivationComposer at activation time.
    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("Prepare SOS packs?") },
            text = {
                Text(
                    "This creates one encrypted SOS pack for each of your ${state.peers.size} paired peer(s), " +
                        "carrying your mesh identity and your current GPS fix" +
                        (if (telemetry.gnssState == "FIX" && telemetry.latitude != null && telemetry.longitude != null) "." else " — no fresh fix is available, so the SOS will carry NO coordinates.") +
                        " It is a mesh broadcast only — no SMS is sent and no call center is contacted. " +
                        "Send each pack by radio below, or show its QR pack text."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    model.activateMeshSos()
                    confirmSos = false
                }) { Text("Prepare packs") }
            },
            dismissButton = {
                CyberdeckButton(style = CyberdeckButtonStyle.Ghost, onClick = { confirmSos = false }) { Text("Cancel") }
            }
        )
    }
    }
}
