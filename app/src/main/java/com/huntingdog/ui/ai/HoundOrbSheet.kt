// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.ai.HoundToolRouter
import com.huntingdog.ui.FieldViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HoundOrbSheet(model: FieldViewModel, onDismiss: () -> Unit) {
    val state by model.mind.collectAsStateWithLifecycle()
    val voice by model.voice.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var permission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var prompt by remember { mutableStateOf("") }
    LaunchedEffect(voice.transcript) { if (voice.transcript.isNotBlank()) prompt = voice.transcript }
    DisposableEffect(model) { onDispose { model.voice.stop() } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hound Voice Orb", style = MaterialTheme.typography.titleLarge)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AnimatedHoundOrb(
                    mode = houndOrbMode(state.busy, voice.listening, voice.speaking)
                )
            }
            if (!state.access) {
                Text(HoundToolRouter.CAPABILITY_SUMMARY)
            } else {
                Text("Offline deterministic tools plus optional native GGUF inference when a model is loaded. Explicit commands can write private pins, journal notes or preferences.")
                Text(HoundToolRouter.HELP)
                OutlinedTextField(prompt, { prompt = it.take(16_384) }, label = { Text("Ask Hound / review transcript") }, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                Button(enabled = prompt.isNotBlank() && !state.busy, onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    model.askHound(prompt)
                }) { Text("Send") }
                if (!permission) {
                    TextButton(onClick = { request.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Enable microphone (optional)") }
                } else {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .semantics {
                                onClick("Start or finish offline push-to-talk") {
                                    if (voice.listening) model.voice.finishPushToTalk() else model.voice.startPushToTalk(true)
                                    true
                                }
                            }
                            .pointerInput(model) {
                                detectTapGestures(onPress = {
                                    model.voice.startPushToTalk(true)
                                    try { tryAwaitRelease() } finally { model.voice.finishPushToTalk() }
                                })
                            }) {
                        Text("Hold to talk • release to transcribe", Modifier.padding(16.dp))
                    }
                }
                Text("Shared GGUF folder: ${state.sharedGgufDir.ifBlank { "not resolved yet" }}")
                if (state.sharedGgufFiles.isEmpty()) {
                    Text("No .gguf files discovered in the shared folder or app-private models yet.")
                } else {
                    state.sharedGgufFiles.take(20).forEach { Text(it) }
                }
                val linkTree = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocumentTree()
                ) { treeUri -> treeUri?.let(model::linkSovereignGgufTree) }
                TextButton(onClick = { linkTree.launch(null) }) {
                    Text("Link .Sovereign_GGUFs folder")
                }
                if (state.linkedGgufTree) {
                    Text("Shared folder linked with persistent read access. Copied models live in app-private storage for offline loading.")
                }
                Text(voice.status)
                state.response?.let { response ->
                    Text(response.text)
                    response.toolResults.forEach { Text("Executed local tool: ${it.tool}") }
                    Text(if (response.nativePrefillMeasured) "Measured native prefill: ${response.prefillMs} ms • prefix reused: ${response.prefixReused}"
                        else "Native prefill: not measured (offline rule/tool response).")
                    TextButton(onClick = { model.voice.speak(response.text) }) { Text("Read aloud offline") }
                }
                Text(state.message)
                TextButton(onClick = { model.voice.stop() }) { Text("Stop audio") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
