// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.huntingdog.core.map.BearingGuidance
import com.huntingdog.data.vault.PinGroup
import com.huntingdog.data.vault.PinShareGate
import com.huntingdog.data.vault.PinSharePermission
import com.huntingdog.data.vault.VaultPin

/**
 * Tabbed marker sheet (REA pass 2, HuntWise pattern 12H).
 *
 * Behavioral reimplementation, ideas-only: HuntWise's marker sheet is
 * tabbed and offers Share Pin behind a permission check, Copy coordinates,
 * and a bearing info view with coordinates. Fresh Compose written from that
 * behavioral spec; no HuntWise code was copied. HuntWise is proprietary;
 * this file is understanding-only.
 *
 * Tabs:
 * - Details: pin facts, Copy coordinates, and Share Pin, gated by
 *   [PinShareGate] — the button is enabled only while the permission is
 *   Allowed, and the HuntWise loading / denied message is shown otherwise.
 *   Sharing is via text (HuntWise shares pins via text); the caller
 *   receives [onSharePin] only for an allowed pin and re-checks the gate
 *   before sending.
 * - Bearing: straight-line initial bearing and great-circle distance from
 *   the current fix ([guidance]) to the pin, with coordinates. Null
 *   guidance means no GPS fix yet. HuntingDog has no router, so this tab
 *   labels the output straight-line and never implies a calculated route.
 *
 * HD-29: there is no Ideal Wind tab. The repository has wind helpers, but
 * the pin's ideal-wind inputs are not persisted and no source-aware report
 * is connected end-to-end, so a placeholder tab (or an invented forecast)
 * was removed rather than kept as development commentary.
 *
 * The caller wraps this content in a ModalBottomSheet, matching
 * PinDropSheet / RemoteMarkerSheet in MapScreen.kt. This sheet is the
 * view path: both pin-tap routes (map tap, tools-sheet pin list) open it,
 * and Edit hands off to PinDropSheet.
 */
enum class PinMarkerTab(val label: String) {
    DETAILS("Details"),
    BEARING("Bearing")
}

/**
 * Text for the Bearing tab. Pure so the straight-line wording is unit
 * tested: the readout never presents itself as a route.
 */
internal object PinBearingReadout {
    const val NO_FIX = "No GPS fix yet - a straight-line bearing needs your current position."
    const val STRAIGHT_LINE_ONLY =
        "Straight-line only: initial bearing and great-circle distance to the pin. No route is calculated."

    fun lines(guidance: BearingGuidance?): List<String> = if (guidance == null) {
        listOf(NO_FIX)
    } else {
        listOf(
            "Bearing: ${guidance.bearingBadge} (${guidance.cardinal})",
            "Distance: ${guidance.distanceText}"
        )
    }
}

@Composable
fun PinMarkerSheet(
    pin: VaultPin,
    group: PinGroup?,
    groupKnown: Boolean,
    guidance: BearingGuidance?,
    onSharePin: (VaultPin) -> Unit,
    onEditPin: (VaultPin) -> Unit,
    onDeletePin: ((VaultPin) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val permission = remember(pin, group, groupKnown) {
        PinShareGate.evaluate(pin, group, groupKnown)
    }
    var tab by remember(pin.id) { mutableStateOf(PinMarkerTab.DETAILS) }
    var copied by remember(pin.id) { mutableStateOf(false) }
    val context = LocalContext.current
    fun copyCoordinates() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(
            ClipData.newPlainText(PinShareGate.CLIPBOARD_LABEL, PinShareGate.coordinatesText(pin))
        )
        copied = true
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(pin.title, style = MaterialTheme.typography.titleLarge)
        TabRow(selectedTabIndex = tab.ordinal) {
            PinMarkerTab.entries.forEach { candidate ->
                Tab(
                    selected = tab == candidate,
                    onClick = { tab = candidate },
                    text = { Text(candidate.label) }
                )
            }
        }
        when (tab) {
            PinMarkerTab.DETAILS -> {
                Image(
                    painter = painterResource(PinIconCatalog.drawableFor(pin.type)),
                    contentDescription = pin.type.name,
                    modifier = Modifier.size(44.dp)
                )
                Text("Type: ${pin.type.name}", style = MaterialTheme.typography.bodyMedium)
                Text("Visibility: ${pin.visibility.name}", style = MaterialTheme.typography.bodyMedium)
                pin.groupId?.let { Text("Pin group: $it", style = MaterialTheme.typography.bodyMedium) }
                Text("Coordinates: ${PinShareGate.coordinatesText(pin)}", style = MaterialTheme.typography.bodyMedium)
                Text(if (pin.notes.isBlank()) "No notes" else pin.notes, style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { copyCoordinates() }) {
                    Text(if (copied) "Coordinates copied" else "Copy coordinates")
                }
                Button(
                    enabled = permission == PinSharePermission.Allowed,
                    onClick = {
                        if (PinShareGate.canShare(pin, group, groupKnown)) onSharePin(pin)
                    }
                ) { Text("Share pin") }
                if (permission != PinSharePermission.Allowed) {
                    Text(PinShareGate.userMessage(permission), color = MaterialTheme.colorScheme.error)
                }
                // HD-13: a single tap must not delete a pin. Confirm with the
                // exact record title; Cancel keeps the sheet context.
                var confirmDelete by remember { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onEditPin(pin) }) { Text("Edit pin") }
                    onDeletePin?.let {
                        TextButton(onClick = { confirmDelete = true }) { Text("Delete pin") }
                    }
                }
                if (confirmDelete) {
                    AlertDialog(
                        onDismissRequest = { confirmDelete = false },
                        title = { Text("Delete pin?") },
                        text = { Text("\"${pin.title}\" will be removed from the vault. A deletion record is kept for mesh merge.") },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmDelete = false
                                onDeletePin?.invoke(pin)
                            }) { Text("Delete") }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                        }
                    )
                }
            }
            PinMarkerTab.BEARING -> {
                Text("Straight-line bearing", style = MaterialTheme.typography.titleMedium)
                PinBearingReadout.lines(guidance).forEach { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (guidance == null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
                if (guidance != null) {
                    Text(PinBearingReadout.STRAIGHT_LINE_ONLY, style = MaterialTheme.typography.bodySmall)
                }
                Text("Coordinates: ${PinShareGate.coordinatesText(pin)}", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { copyCoordinates() }) {
                    Text(if (copied) "Coordinates copied" else "Copy coordinates")
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
