// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.vault.VaultTransferCodec

@Composable
fun VaultTransferSection(model: FieldViewModel) {
    val mind by model.mind.collectAsStateWithLifecycle()
    var showExport by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportConfirmation by remember { mutableStateOf("") }
    var importPassphrase by remember { mutableStateOf("") }

    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            model.exportVaultTransfer(exportPassphrase.toCharArray(), uri)
        }
        exportPassphrase = ""
        exportConfirmation = ""
    }
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            showImport = true
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("Encrypted vault transfer (.hdvault)", style = MaterialTheme.typography.titleMedium)
        Text("Export a passphrase-encrypted copy of your pins (including secret fishing spots), tracks, journal, and persona. Importing it into Pro migrates your Free data; secret spots stay private inside the encrypted vault.")
        Button(onClick = { showExport = true }) {
            Text("Export encrypted vault")
        }
        OutlinedButton(onClick = { openDocument.launch(arrayOf("application/octet-stream")) }) {
            Text("Import encrypted vault")
        }
        if (mind.transferMessage.isNotBlank()) {
            Text(mind.transferMessage)
        }
    }

    if (showExport) {
        val validLength = exportPassphrase.length >= VaultTransferCodec.MIN_PASSPHRASE_LENGTH &&
            exportPassphrase.any { !it.isWhitespace() }
        val matches = exportPassphrase == exportConfirmation
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("Export encrypted vault") },
            text = {
                Column {
                    Text("Choose a passphrase of at least 12 characters. You will need it to import. It cannot be recovered.")
                    OutlinedTextField(
                        value = exportPassphrase,
                        onValueChange = { exportPassphrase = it },
                        label = { Text("Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = exportConfirmation,
                        onValueChange = { exportConfirmation = it },
                        label = { Text("Confirm passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!validLength && exportPassphrase.isNotEmpty()) {
                        Text(
                            "Passphrase must be at least 12 characters and not blank.",
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (!matches && exportConfirmation.isNotEmpty()) {
                        Text(
                            "Passphrases do not match.",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = validLength && matches,
                    onClick = {
                        showExport = false
                        createDocument.launch("huntingdog-vault-transfer.hdvault")
                    }
                ) { Text("Export") }
            },
            dismissButton = {
                TextButton(onClick = { showExport = false }) { Text("Cancel") }
            }
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = {
                showImport = false
                pendingImportUri = null
                importPassphrase = ""
            },
            title = { Text("Import encrypted vault") },
            text = {
                Column {
                    Text("Enter the passphrase used when this vault was exported.")
                    OutlinedTextField(
                        value = importPassphrase,
                        onValueChange = { importPassphrase = it },
                        label = { Text("Passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val uri = pendingImportUri
                        showImport = false
                        if (uri != null) {
                            model.importVaultTransfer(uri, importPassphrase.toCharArray())
                        }
                        pendingImportUri = null
                        importPassphrase = ""
                    }
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImport = false
                    pendingImportUri = null
                    importPassphrase = ""
                }) { Text("Cancel") }
            }
        )
    }
}
