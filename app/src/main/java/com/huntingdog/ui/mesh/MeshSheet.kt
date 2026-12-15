// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.mesh.MeshBearer
import com.huntingdog.core.mesh.MeshPermissionPolicy
import com.huntingdog.core.mesh.MeshRadioKind
import com.huntingdog.ui.FieldViewModel
import com.huntingdog.ui.MESH_LEDGER_PAGE_SIZE
import com.huntingdog.ui.SosSendState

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
            onClose = { scanMode = null }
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
                        Text("Discover BLE")
                    }
                    CyberdeckButton(enabled = !state.busy, onClick = { model.startMeshDiscovery(setOf(MeshBearer.WIFI_DIRECT)) }) {
                        Text("Discover Wi-Fi")
                    }
                    CyberdeckButton(style = CyberdeckButtonStyle.Ghost, enabled = !state.busy, onClick = { model.stopMeshDiscovery() }) {
                        Text("Stop radios")
                    }
                }
                Text("Active bearers: ${state.activeBearers.joinToString { it.name }.ifBlank { "none" }}. One-device validation does not claim radio range.")
                if (state.discoveredPeers.isEmpty()) {
                    Text("No radio partners discovered in this foreground session.")
                } else {
                    state.discoveredPeers.forEach { peer ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${peer.bearer} • ${peer.label} • ${peer.detail}")
                            FilterChip(
                                selected = selectedRadioKey == peer.key,
                                onClick = { selectedRadioKey = peer.key },
                                label = { Text("Select") }
                            )
                        }
                    }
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
