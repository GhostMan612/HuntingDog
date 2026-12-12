// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import android.app.Activity
import android.content.DialogInterface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.huntingdog.data.vault.APP_LOCK_CODE_LENGTH
import com.huntingdog.data.vault.AppLockMode
import com.huntingdog.data.vault.AppLockUiState
import kotlinx.coroutines.delay

// REA auto-copy wave 2, item 09 — app lock UI (CoMapeo pattern 4E, ideas-only).
// The lock screen gates the vault; the decoy screen is the benign view shown
// for the decoy code. The decoy screen is deliberately static: it reads no
// FieldState, no vault repository, and no count of anything — every string
// is a fixed literal, identical whether the vault holds zero pins or a
// thousand, so it cannot leak vault contents.

// Biometric unlock uses the framework `android.hardware.biometrics`
// BiometricPrompt (API 28+, minSdk is 26 — the biometric button is simply
// hidden below API 28). Deliberately NOT androidx.biometric: that library's
// BiometricPrompt requires a FragmentActivity, and this app has no
// androidx.fragment dependency on its compile classpath. Its success
// callback is the only path into
// `FieldViewModel.unlockAppLockWithBiometric()`. The prompt itself is
// UI-gating only — see the note in AppLock.kt about the CryptoObject
// follow-up.

/** BIOMETRIC_STRONG enrollment present and usable, or false below API 28. */
private fun biometricAvailable(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    val manager = context.getSystemService(BiometricManager::class.java) ?: return false
    // A device/emulator without the USE_BIOMETRIC permission grant throws
    // SecurityException from canAuthenticate; treat that as "not available"
    // so the PIN path always remains usable.
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
    }.getOrDefault(false)
}

/**
 * Full-screen gate shown while [AppLockUiState.mode] is [AppLockMode.LOCKED].
 * The vault is closed underneath; nothing behind this screen is composed.
 */
@Composable
fun AppLockScreen(
    lockState: AppLockUiState,
    onSubmit: (String) -> Unit,
    onBiometric: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var entry by remember { mutableStateOf("") }
    // Lockout countdown: tick once a second while this screen is shown so the
    // remaining lockout time counts down without any user action.
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val lockedOut = lockState.lockedUntilUtcMs > nowMs
    val prompt = remember(activity) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) null
        else BiometricPrompt.Builder(activity)
            .setTitle("Unlock Hunting Dog")
            .setSubtitle("Use biometrics to open the vault")
            .setNegativeButton(
                "Use PIN",
                ContextCompat.getMainExecutor(activity),
                DialogInterface.OnClickListener { _, _ -> }
            )
            .build()
    }
    val biometricReady = lockState.biometricEnabled && biometricAvailable(context)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Hunting Dog", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("Enter your 5-digit code to open the vault.")
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (i in 0 until APP_LOCK_CODE_LENGTH) {
                    val filled = i < entry.length
                    Box(
                        Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (filled) "●" else "○",
                            style = MaterialTheme.typography.titleLarge,
                            color = if (filled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (lockedOut) {
                val seconds = ((lockState.lockedUntilUtcMs - nowMs) + 999) / 1_000
                Text(
                    "Locked out. Try again in ${seconds}s.",
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                lockState.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (lockState.failedAttempts > 0) {
                    Text("${lockState.failedAttempts} incorrect attempt(s). 5 locks the app.")
                }
            }
            Spacer(Modifier.height(24.dp))
            // Numeric pad. Digits are disabled while locked out; the entry
            // auto-submits on the 5th digit and clears, so a wrong code is
            // never left sitting in the field.
            val digits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
            for (row in 0 until 4) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (col in 0 until 3) {
                        val key = digits[row * 3 + col]
                        when {
                            key.isEmpty() -> Spacer(Modifier.size(72.dp, 56.dp))
                            key == "⌫" -> OutlinedButton(
                                onClick = { entry = entry.dropLast(1) },
                                enabled = !lockedOut && entry.isNotEmpty(),
                                modifier = Modifier.size(72.dp, 56.dp)
                            ) { Text("⌫") }
                            else -> OutlinedButton(
                                onClick = {
                                    val next = (entry + key).take(APP_LOCK_CODE_LENGTH)
                                    if (next.length == APP_LOCK_CODE_LENGTH) {
                                        onSubmit(next)
                                        entry = ""
                                    } else {
                                        entry = next
                                    }
                                },
                                enabled = !lockedOut,
                                modifier = Modifier.size(72.dp, 56.dp)
                            ) { Text(key, style = MaterialTheme.typography.titleLarge) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (biometricReady && prompt != null && activity != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        prompt.authenticate(
                            CancellationSignal(),
                            ContextCompat.getMainExecutor(activity),
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(
                                    result: BiometricPrompt.AuthenticationResult
                                ) {
                                    onBiometric()
                                }
                            }
                        )
                    },
                    enabled = !lockedOut
                ) { Text("Use biometrics") }
            }
        }
    }
}

/**
 * The decoy ("obscured") view. STATIC BY CONSTRUCTION: no parameters carry
 * vault data, no state is read, no counts are shown. It is the same screen
 * for an empty vault and a full one. The only action is re-locking.
 */
@Composable
fun DecoyScreen(onLock: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Hunting Dog", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("Field companion")
            Spacer(Modifier.height(24.dp))
            Text("No pins saved yet.")
            Text("No trips recorded.")
            Spacer(Modifier.height(32.dp))
            Button(onClick = onLock) { Text("Lock") }
        }
    }
}

/**
 * App-lock management, shown in the global settings screen. All mutations go
 * through `FieldViewModel` and return a [Result]; failures surface their
 * message here and nothing is persisted on failure.
 */
@Composable
fun AppLockSettingsSection(model: FieldViewModel, lockState: AppLockUiState) {
    val context = LocalContext.current
    val biometricReady = biometricAvailable(context)
    var error by remember { mutableStateOf<String?>(null) }
    var newCode by remember { mutableStateOf("") }
    var confirmCode by remember { mutableStateOf("") }
    var currentCode by remember { mutableStateOf("") }
    var decoyCode by remember { mutableStateOf("") }

    fun run(action: () -> Result<Unit>) {
        val result = action()
        error = result.exceptionOrNull()?.message
        if (result.isSuccess) {
            newCode = ""
            confirmCode = ""
            currentCode = ""
            decoyCode = ""
        }
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("App lock", style = MaterialTheme.typography.titleMedium)
        Text(
            "A 5-digit code locks the vault when the app opens or returns from " +
                "the background. The decoy code opens an empty view instead of " +
                "the vault. This is an app lock, not encryption — the vault " +
                "itself is encrypted with SQLCipher."
        )
        if (lockState.mode == AppLockMode.DISABLED) {
            OutlinedTextField(
                value = newCode,
                onValueChange = { newCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("New 5-digit code") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = confirmCode,
                onValueChange = { confirmCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("Confirm code") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            Text("00000 is reserved for the decoy code and cannot be the real code.")
            Button(
                onClick = { run { model.setAppLockPasscode(newCode, confirmCode) } },
                enabled = newCode.length == APP_LOCK_CODE_LENGTH &&
                    confirmCode.length == APP_LOCK_CODE_LENGTH
            ) { Text("Set app lock") }
        } else {
            Text("App lock is on.")
            OutlinedTextField(
                value = currentCode,
                onValueChange = { currentCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("Current code") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = newCode,
                onValueChange = { newCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("New code") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = confirmCode,
                onValueChange = { confirmCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("Confirm new code") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { run { model.changeAppLockPasscode(currentCode, newCode, confirmCode) } },
                    enabled = currentCode.length == APP_LOCK_CODE_LENGTH &&
                        newCode.length == APP_LOCK_CODE_LENGTH &&
                        confirmCode.length == APP_LOCK_CODE_LENGTH
                ) { Text("Change code") }
                OutlinedButton(
                    onClick = { run { model.disableAppLock(currentCode) } },
                    enabled = currentCode.length == APP_LOCK_CODE_LENGTH
                ) { Text("Remove lock") }
            }
            OutlinedTextField(
                value = decoyCode,
                onValueChange = { decoyCode = it.filter(Char::isDigit).take(APP_LOCK_CODE_LENGTH) },
                label = { Text("Decoy code (opens an empty view)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { run { model.setAppLockDecoyCode(currentCode, decoyCode) } },
                enabled = currentCode.length == APP_LOCK_CODE_LENGTH &&
                    decoyCode.length == APP_LOCK_CODE_LENGTH
            ) { Text("Set decoy code") }
            Row(
                Modifier.toggleable(
                    value = lockState.biometricEnabled,
                    role = Role.Switch,
                    enabled = biometricReady
                ) { model.setAppLockBiometricEnabled(it) }
            ) {
                Text(if (biometricReady) "Unlock with biometrics" else "Biometrics unavailable on this device (needs Android 9+)")
                Spacer(Modifier.weight(1f))
                Switch(checked = lockState.biometricEnabled, onCheckedChange = null)
            }
            Row(
                Modifier.toggleable(value = lockState.lockOnBackground, role = Role.Switch) {
                    model.setAppLockLockOnBackground(it)
                }
            ) {
                Text("Re-lock when the app goes to the background")
                Spacer(Modifier.weight(1f))
                Switch(checked = lockState.lockOnBackground, onCheckedChange = null)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        lockState.message?.let { Text(it) }
    }
}
