// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.huntingdog.core.ai.HoundToolRouter
import com.huntingdog.core.ai.GgufModelSpec
import com.huntingdog.core.ai.PersonaStack
import com.huntingdog.ui.FieldViewModel
import com.huntingdog.ui.HoundMindState

@Composable
fun HoundMindSoulSettings(model: FieldViewModel, state: HoundMindState) {
    var removal by remember { mutableStateOf<GgufModelSpec?>(null) }
    val haptics = LocalHapticFeedback.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hound Mind & Soul", style = MaterialTheme.typography.titleLarge)
            Text(state.advice)
            Text(
                if (state.loadedModel != null) {
                    "Native llama.cpp model loaded • GGUF native tokenizer."
                } else {
                    "Native llama.cpp inference is bundled. No weights are bundled; load a verified GGUF explicitly."
                }
            )
            if (!state.access) {
                Text(HoundToolRouter.CAPABILITY_SUMMARY)
                if (state.models.isNotEmpty()) {
                    Text("Stored GGUF models (removal is always available)", style = MaterialTheme.typography.titleMedium)
                    state.models.forEach { spec ->
                        Text("${spec.tier} • ${spec.sizeBytes} bytes\nSHA-256: ${spec.sha256}")
                        TextButton(enabled = !state.busy, onClick = { removal = spec }) { Text("Remove model") }
                    }
                }
            } else {
                var soul by remember(state.persona) { mutableStateOf(state.persona.soul) }
                var intent by remember(state.persona) { mutableStateOf(state.persona.intent) }
                var memory by remember(state.persona) { mutableStateOf(state.persona.memory) }
                Text("App-private no-backup Markdown, not SQLCipher-encrypted. Do not put secret locations here. Drafts remain unsaved until Apply.")
                OutlinedTextField(soul, { soul = it.take(65_536) }, label = { Text("soul.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                OutlinedTextField(intent, { intent = it.take(65_536) }, label = { Text("intent.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                OutlinedTextField(memory, { memory = it.take(65_536) }, label = { Text("memory.md") }, modifier = Modifier.fillMaxWidth(), enabled = state.ready && !state.busy)
                Button(enabled = state.ready && !state.busy, onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    model.applyHoundPersona(PersonaStack(soul, intent, memory))
                }) {
                    Text("Apply")
                }
                Text("Prefix: ${state.prefixTokens} tokens • ${if (state.shortened) "shortened" else "not shortened"}. " +
                    "Rules mode counts exact UTF-8 byte tokens; a loaded native model must supply its own exact tokenizer.")
                Text("Model import / download", style = MaterialTheme.typography.titleMedium)
                Text("Obtain compatible Q4 weights and the expected SHA-256 independently from their publisher. Available storage must be at least twice the expected model size.")
                // Plan E (A-P2-18): every download records the publisher's
                // weight licence. A named licence is required; the Pro
                // edition refuses licences that do not permit commercial use.
                // No model URL is shipped or suggested by the app — see
                // manifests/gguf_models.json, which lists no models.
                Text("Record the weight licence exactly as the publisher states it (for example Apache-2.0, MIT, CC-BY-4.0). Pro refuses downloads whose licence does not permit commercial use.")
                var sha by remember { mutableStateOf("") }
                var size by remember { mutableStateOf("") }
                var address by remember { mutableStateOf("") }
                var weightLicense by remember { mutableStateOf("") }
                var commercialOk by remember { mutableStateOf(false) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                    it?.let { uri -> model.importHoundModel(uri, sha, size) }
                }
                OutlinedTextField(sha, { sha = it }, label = { Text("Expected SHA-256") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                OutlinedTextField(size, { size = it }, label = { Text("Expected model bytes") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                val valid = sha.matches(Regex("[a-f0-9]{64}")) && (size.toLongOrNull() ?: 0) >= 8
                Button(enabled = valid && !state.busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import local GGUF") }
                OutlinedTextField(address, { address = it }, label = { Text("Publisher HTTPS URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                OutlinedTextField(weightLicense, { weightLicense = it }, label = { Text("Weight licence") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = commercialOk, onCheckedChange = { commercialOk = it }, enabled = !state.busy)
                    Text("This licence permits commercial use")
                }
                Button(enabled = valid && address.isNotBlank() && weightLicense.isNotBlank() && !state.busy,
                    onClick = { model.downloadHoundModel(address, sha, size, weightLicense.trim(), commercialOk) }) { Text("Download verified GGUF") }
                state.transfer?.let { Text("Received ${it.receivedBytes} / ${it.contentLength ?: "unknown Content-Length"} bytes") }
                state.models.forEach { spec ->
                    Text("${spec.tier} • ${spec.sizeBytes} bytes\nSHA-256: ${spec.sha256}")
                    if (state.loadedModel == spec.filename) {
                        Text("Loaded • GGUF native tokenizer")
                        TextButton(enabled = !state.busy, onClick = { model.unloadHoundModel() }) { Text("Unload model") }
                    } else {
                        Text("Not loaded • Offline UTF-8 byte tokenizer")
                        TextButton(enabled = !state.busy, onClick = { model.loadHoundModel(spec) }) { Text("Load model") }
                    }
                    TextButton(enabled = !state.busy, onClick = { removal = spec }) { Text("Remove model") }
                }
                Text(state.message)
            }
        }
    }
    removal?.let { spec ->
        AlertDialog(onDismissRequest = { removal = null },
            title = { Text("Remove verified model?") },
            text = { Text("Remove ${spec.tier} weights from this app. Persona and encrypted vault data are not removed.") },
            confirmButton = { TextButton(onClick = { model.removeHoundModel(spec); removal = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("Cancel") } })
    }
}
