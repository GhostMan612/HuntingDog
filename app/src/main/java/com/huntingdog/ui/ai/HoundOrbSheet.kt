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
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButton
import com.huntingdog.ui.theme.cyberdeck.CyberdeckButtonStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huntingdog.core.ai.HoundToolRouter
import com.huntingdog.ui.FieldViewModel

/**
 * HD-41: one visible audio-state precedence shared by the sheet and its JVM
 * test. Listening wins over playback, which wins over a held audio resource.
 */
fun houndAudioStateLabel(listening: Boolean, speaking: Boolean, resourcesActive: Boolean): String = when {
    listening -> "Listening"
    speaking -> "Speaking"
    resourcesActive -> "Audio active"
    else -> "Audio idle"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HoundOrbSheet(model: FieldViewModel, onDismiss: () -> Unit) {
    val state by model.mind.collectAsStateWithLifecycle()
    val voice by model.voice.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var prompt by remember { mutableStateOf("") }
    // HD-41: model paths and profiling are diagnostics, collapsed by default.
    var detailsOpen by remember { mutableStateOf(false) }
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
            // HD-41: the live audio state and Stop come first, before any
            // model list or diagnostics can push them off the sheet.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        houndAudioStateLabel(voice.listening, voice.speaking, voice.resourcesActive),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(voice.status)
                }
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    onClickLabel = "Stop audio and any playback",
                    onClick = { model.voice.stop() }
                ) { Text("Stop") }
            }
            if (!permission) {
                CyberdeckButton(
                    style = CyberdeckButtonStyle.Ghost,
                    onClickLabel = "Request microphone permission",
                    onClick = { request.launch(Manifest.permission.RECORD_AUDIO) }
                ) { Text("Enable microphone (optional)") }
            } else {
                PushToTalkControl(
                    listening = voice.listening,
                    onStart = { model.voice.startPushToTalk(true) },
                    onFinish = { model.voice.finishPushToTalk() }
                )
            }
            if (!state.access) {
                Text(HoundToolRouter.CAPABILITY_SUMMARY)
            } else {
                Text("Offline deterministic tools plus optional native GGUF inference when a model is loaded. Explicit commands can write private pins, journal notes or preferences.")
                Text(HoundToolRouter.HELP)
                OutlinedTextField(prompt, { prompt = it.take(16_384) }, label = { Text("Ask Hound / review transcript") }, modifier = Modifier.fillMaxWidth(), enabled = !state.busy)
                CyberdeckButton(
                    enabled = prompt.isNotBlank() && !state.busy,
                    onClickLabel = "Send request to Hound",
                    onClick = { model.askHound(prompt) }
                ) { Text("Send") }
                state.response?.let { response ->
                    Text(response.text)
                    response.toolResults.forEach { Text("Executed local tool: ${it.tool}") }
                    // HD-41: the playback control doubles as Stop while it is
                    // speaking, so Stop is always next to the active indicator.
                    CyberdeckButton(
                        style = CyberdeckButtonStyle.Ghost,
                        toggleState = if (voice.speaking) ToggleableState.On else ToggleableState.Off,
                        onClickLabel = if (voice.speaking) "Stop reading the response" else "Read the response aloud offline",
                        onClick = { if (voice.speaking) model.voice.stop() else model.voice.speak(response.text) }
                    ) { Text(if (voice.speaking) "Stop reading" else "Read aloud offline") }
                }
                Text(state.message)
            }
            CyberdeckButton(
                style = CyberdeckButtonStyle.Ghost,
                toggleState = if (detailsOpen) ToggleableState.On else ToggleableState.Off,
                onClickLabel = if (detailsOpen) "Hide model details" else "Show model details",
                onClick = { detailsOpen = !detailsOpen }
            ) { Text(if (detailsOpen) "Hide model & diagnostics" else "Model & diagnostics") }
            if (detailsOpen) {
                Text("Shared GGUF folder: ${state.sharedGgufDir.ifBlank { "not resolved yet" }}")
                if (state.sharedGgufFiles.isEmpty()) {
                    Text("No .gguf files discovered in the shared folder yet.")
                } else {
                    Text("${state.sharedGgufFiles.size} GGUF file(s) discovered in the shared folder.")
                    state.sharedGgufFiles.take(20).forEach { Text(it) }
                    if (state.sharedGgufFiles.size > 20) Text("Showing the first 20 of ${state.sharedGgufFiles.size}.")
                }
                state.response?.let { response ->
                    Text(if (response.nativePrefillMeasured) "Measured native prefill: ${response.prefillMs} ms • prefix reused: ${response.prefixReused}"
                        else "Native prefill: not measured (offline rule/tool response).")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * HD-35: the push-to-talk surface is an independent control, so it owns a
 * 48 dp-plus layout, an explicit button role, its on/off state and a named
 * action for TalkBack. The hold gesture is the touch shortcut; the semantics
 * action is the accessible path.
 */
@Composable
private fun PushToTalkControl(
    listening: Boolean,
    onStart: () -> Unit,
    onFinish: () -> Unit
) {
    val currentStart by rememberUpdatedState(onStart)
    val currentFinish by rememberUpdatedState(onFinish)
    val stateLabel = if (listening) "Listening; release to transcribe" else "Not listening; press and hold to talk"
    Surface(
        color = if (listening) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                toggleableState = if (listening) ToggleableState.On else ToggleableState.Off
                stateDescription = stateLabel
                onClick(label = if (listening) "Finish listening" else "Start listening") {
                    if (listening) currentFinish() else currentStart()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    currentStart()
                    try { tryAwaitRelease() } finally { currentFinish() }
                })
            }
    ) {
        Text(
            if (listening) "Listening • release to transcribe" else "Hold to talk • release to transcribe",
            Modifier.padding(16.dp)
        )
    }
}
