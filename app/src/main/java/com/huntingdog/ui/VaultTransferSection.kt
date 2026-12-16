// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.vault.VaultTransferCodec
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Encrypted vault transfer (HD-25) with a previewed import (HD-28).
 *
 * The pending operation lives in [FieldViewModel], not in this composition:
 * a document picker can background (and re-lock) the activity, and rotation
 * disposes this composable. Only the passphrase is local, and it is never
 * saved: after a lock/backgrounding or rotation it is gone and must be typed
 * again. Nothing here disables the app lock or persists a passphrase. The
 * preview resolves conflicts per record (keep local by default) and the undo
 * it offers is sealed by the ViewModel, so it survives a restart.
 */
@Composable
fun VaultTransferSection(model: FieldViewModel) {
    val mind by model.mind.collectAsStateWithLifecycle()
    val pending by model.vaultTransfer.collectAsStateWithLifecycle()
    val preview by model.vaultImportPreview.collectAsStateWithLifecycle()
    val canUndo by model.canUndoVaultImport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) model.onVaultTransferPicked(VaultTransferKind.EXPORT, uri)
        else model.onVaultTransferPickerCancelled()
    }
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) model.onVaultTransferPicked(VaultTransferKind.IMPORT, uri)
        else model.onVaultTransferPickerCancelled()
    }

    Column(Modifier.fillMaxWidth()) {
        Text("Encrypted vault transfer (.hdvault)", style = MaterialTheme.typography.titleMedium)
        Text("Export a passphrase-encrypted copy of your pins (including secret fishing spots), tracks, journal, and persona. Importing it into Pro migrates your Free data; secret spots stay private inside the encrypted vault.")
        Button(onClick = {
            model.beginVaultTransferPicker(VaultTransferKind.EXPORT)
            createDocument.launch("huntingdog-vault-transfer.hdvault")
        }) {
            Text("Export encrypted vault")
        }
        OutlinedButton(onClick = {
            model.beginVaultTransferPicker(VaultTransferKind.IMPORT)
            openDocument.launch(arrayOf("*/*"))
        }) {
            Text("Import encrypted vault")
        }
        if (pending?.phase == VaultTransferPhase.RUNNING) {
            Text("Encrypted transfer in progress…")
        }
        if (mind.transferMessage.isNotBlank()) {
            Text(mind.transferMessage)
        }
        if (canUndo) {
            OutlinedButton(onClick = { model.rollbackLastVaultImport() }) {
                Text("Undo last import")
            }
        }
    }

    val transfer = pending
    val transferUri = transfer?.uri
    if (transfer != null && transferUri != null &&
        transfer.phase == VaultTransferPhase.AWAITING_PASSPHRASE
    ) {
        VaultPassphraseDialog(
            kind = transfer.kind,
            interrupted = transfer.interrupted,
            message = transfer.message,
            onDismiss = {
                model.discardVaultTransfer()
                // The CreateDocument picker may already have created an empty
                // document. Abandoning the export removes it instead of
                // leaving an empty file that looks like a successful export.
                if (transfer.kind == VaultTransferKind.EXPORT) {
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            DocumentsContract.deleteDocument(
                                context.contentResolver, Uri.parse(transferUri)
                            )
                        }
                    }
                }
            },
            onSubmit = { passphrase ->
                val uri = Uri.parse(transferUri)
                when (transfer.kind) {
                    VaultTransferKind.EXPORT -> model.exportVaultTransfer(passphrase, uri)
                    VaultTransferKind.IMPORT -> model.prepareVaultImport(passphrase)
                }
            }
        )
    }

    preview?.let { state ->
        VaultImportPreviewDialog(
            preview = state,
            busy = mind.busy,
            onApply = { resolution, restorePersona, replace ->
                model.applyVaultImport(resolution, restorePersona, replace)
            },
            onCancel = { model.discardVaultImportPreview() }
        )
    }
}

@Composable
private fun VaultPassphraseDialog(
    kind: VaultTransferKind,
    interrupted: Boolean,
    message: String?,
    onDismiss: () -> Unit,
    onSubmit: (CharArray) -> Unit
) {
    // Keyed on the interruption flag: a lock/backgrounding resets both fields,
    // because the passphrase itself is intentionally not kept anywhere.
    var passphrase by remember(kind, interrupted) { mutableStateOf("") }
    var confirmation by remember(kind, interrupted) { mutableStateOf("") }
    val isExport = kind == VaultTransferKind.EXPORT
    val validLength = passphrase.length >= VaultTransferCodec.MIN_PASSPHRASE_LENGTH &&
        passphrase.any { !it.isWhitespace() }
    val matches = !isExport || passphrase == confirmation
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isExport) "Export encrypted vault" else "Import encrypted vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (interrupted) {
                    Text(
                        "The app was locked or backgrounded. Enter the passphrase again to continue; it was not kept.",
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    if (isExport) "Choose a passphrase of at least 12 characters. You will need it to import. It cannot be recovered."
                    else "Enter the passphrase used when this vault was exported. The archive is decrypted into a preview; nothing is written until you confirm it."
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isExport) {
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it },
                        label = { Text("Confirm passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (!validLength && passphrase.isNotEmpty()) {
                    Text(
                        "Passphrase must be at least 12 characters and not blank.",
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (isExport && !matches && confirmation.isNotEmpty()) {
                    Text("Passphrases do not match.", color = MaterialTheme.colorScheme.error)
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = validLength && matches,
                onClick = {
                    val chars = passphrase.toCharArray()
                    passphrase = ""
                    confirmation = ""
                    onSubmit(chars)
                }
            ) { Text(if (isExport) "Export" else "Preview import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun VaultImportPreviewDialog(
    preview: VaultImportPreviewState,
    busy: Boolean,
    onApply: (VaultImportResolution, Boolean, VaultImportReplaceChoices) -> Unit,
    onCancel: () -> Unit
) {
    val plan = preview.plan
    var restorePersona by remember { mutableStateOf(false) }
    // HD-28: per-record choices reset with the plan; the default is keep local.
    var replace by remember(plan) { mutableStateOf(VaultImportReplaceChoices()) }
    val counts = plan.countsWith(replace)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Import preview") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Archive exported ${formatUtc(plan.exportedAtUtc)} from the ${plan.sourceEdition.ifBlank { "unknown" }} edition. Nothing is written until you choose Import.")
                Text("Pins (${plan.archivePinCount})", style = MaterialTheme.typography.titleSmall)
                Text(counts.pins.summaryLine())
                Text("After import: ${plan.pinsAfterImport(replace)} of ${if (plan.pinLimit == Int.MAX_VALUE) "unlimited" else plan.pinLimit.toString()} pin slots used.")
                Text("Tracks", style = MaterialTheme.typography.titleSmall)
                Text(counts.tracks.summaryLine())
                Text("Journal", style = MaterialTheme.typography.titleSmall)
                Text(counts.journal.summaryLine())
                if (counts.pins.overPinLimit > 0) {
                    Text(
                        "Free pin limit ${plan.pinLimit}: ${counts.pins.overPinLimit} new pin(s) stay in the archive and are not imported. A Pro archive is not rejected: delete pins or upgrade, then import again.",
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    "Local-only records are never deleted by an import: ${plan.localOnlyPins} pin(s), " +
                        "${plan.localOnlyTracks} track(s), ${plan.localOnlyJournal} journal entr(ies) exist only on this device.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (plan.conflicts.isNotEmpty()) {
                    Text("Conflicts: decide per record (kept local by default)", style = MaterialTheme.typography.titleSmall)
                    plan.conflicts.forEach { conflict ->
                        val replaced = replace.isReplaced(conflict.kind, conflict.id)
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = replaced,
                                role = Role.Switch
                            ) { replace = replace.toggled(conflict.kind, conflict.id) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "• ${conflict.label}: " + if (replaced) "replace with archive" else "keep local",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Switch(checked = replaced, onCheckedChange = null)
                        }
                    }
                    Text(
                        "${replace.total} conflict(s) will be replaced by the archive copy.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (preview.personaAvailable) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = restorePersona,
                            role = Role.Switch
                        ) { restorePersona = it },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Also restore the Hound persona", Modifier.weight(1f))
                        Switch(checked = restorePersona, onCheckedChange = null)
                    }
                }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    enabled = !busy,
                    onClick = { onApply(VaultImportResolution.KEEP_NEWEST, restorePersona, replace) }
                ) {
                    Text("Import, keep local unless chosen")
                }
                if (plan.hasConflicts) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { onApply(VaultImportResolution.PREFER_ARCHIVE, restorePersona, replace) }
                    ) {
                        Text("Import, replace all conflicts with archive")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onCancel) { Text("Cancel") }
        }
    )
}

private fun formatUtc(epochMs: Long): String =
    runCatching { Instant.ofEpochMilli(epochMs).toString() }.getOrDefault("$epochMs ms")
