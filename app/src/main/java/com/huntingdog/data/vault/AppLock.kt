// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// REA auto-copy wave 2, item 09 — app lock (CoMapeo pattern 4E, ideas-only).
//
// Provenance: the observed design is CoMapeo's app lock (`digidem/comapeo-mobile`,
// `src/lib/security.ts` + `src/contexts/SecurityStoreContext.tsx` +
// `src/contexts/AuthContext.tsx`, GPL-3.0 shell — ideas-only for MIT HuntingDog).
// No CoMapeo code was pasted; this is a fresh Kotlin reimplementation of the
// *behavioral* spec: a 5-digit passcode, salted SHA-256 `salt:hash` storage, an
// escalating lockout ladder, a decoy ("obscure") code that opens a benign view,
// and re-lock on backgrounding. The CoMapeo core (`@comapeo/core`, MIT) does not
// contain this lock — it lives in the GPL shell — so the whole item is
// ideas-only and carries no MIT-core reuse.
//
// What this is — and is not:
// - This is an APP LOCK (a UI gate). It is NOT the vault's encryption. At-rest
//   encryption is SQLCipher, keyed by the Keystore-wrapped key in
//   `VaultKeyStore`. The salted passcode hash stored here cannot decrypt the
//   vault, and the vault database is never opened while the lock is engaged
//   (see `FieldViewModel.openVault` / `lockApp` and `vaultMayOpen` below).
// - The decoy ("obscured") state opens a static, empty view. It never opens
//   the vault, never reads a pin/journal/track/peer, and never reports a
//   count. Every string on the decoy screen is a fixed literal, identical
//   whether the vault is empty or full — that is what makes it non-revealing.
// - Biometric unlock is a UI gate (a `BiometricPrompt` success), not a
//   cryptographic unlock of the vault key. Binding biometric auth to the
//   Keystore key via a `CryptoObject` is follow-up hardening, not done here.

/** A passcode / decoy code is exactly 5 decimal digits. */
const val APP_LOCK_CODE_LENGTH = 5

/**
 * The decoy code's default value, and the one value a real passcode may never
 * take. Reserved in the observed design (`00000` opens the obscure state);
 * keeping the same reservation means a user who has read CoMapeo's docs is
 * not surprised, and it guarantees the real and decoy codes can never collide
 * by default.
 */
const val APP_LOCK_DECOY_DEFAULT = "00000"

/**
 * Lockout ladder, from the observed design: 1 minute at 5 failed attempts,
 * 3 minutes at 7, 5 minutes at 8 or more. Below 5 attempts there is no
 * lockout. The attempt counter is NOT reset by entering the decoy code (the
 * decoy is a deliberate act, not a failed guess) and is reset only by a
 * successful real-code or biometric unlock.
 */
fun appLockLockoutDurationMs(failedAttempts: Int): Long = when {
    failedAttempts >= 8 -> 5 * 60_000L
    failedAttempts == 7 -> 3 * 60_000L
    failedAttempts >= 5 -> 60_000L
    else -> 0L
}

/** Pure passcode hashing. No Android APIs, so this is JVM-testable. */
object PasscodeHasher {
    private const val SALT_BYTES = 8

    /** 8 random bytes, lowercase hex — the salt half of the stored value. */
    fun generateSalt(random: SecureRandom = SecureRandom()): String {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        return salt.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** `SHA-256("$saltHex:$passcode")`, lowercase hex. */
    fun hash(passcode: String, saltHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("$saltHex:$passcode".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Full stored form: `salt:hash`. */
    fun hashForStorage(passcode: String, random: SecureRandom = SecureRandom()): String {
        val salt = generateSalt(random)
        return "$salt:${hash(passcode, salt)}"
    }

    fun isValidCode(code: String): Boolean =
        code.length == APP_LOCK_CODE_LENGTH && code.all { it in '0'..'9' }

    /**
     * Constant-time comparison of a candidate code against a stored
     * `salt:hash` value. Malformed stored values never verify.
     */
    fun verify(passcode: String, stored: String): Boolean {
        val parts = stored.split(':', limit = 2)
        if (parts.size != 2) return false
        val (salt, expectedHex) = parts
        if (salt.isEmpty() || expectedHex.isEmpty()) return false
        val expected = try {
            expectedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: NumberFormatException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        }
        val actual = try {
            hash(passcode, salt).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: NumberFormatException) {
            return false
        }
        return MessageDigest.isEqual(expected, actual)
    }
}

/**
 * Persisted app-lock record. Only salted hashes are stored — never a
 * plaintext code. Written to `noBackupFilesDir` (never backed up) by
 * [AppLockStore], in the same base + `.bak` shape as [com.huntingdog.ui.UiPreferences].
 */
@Serializable
data class AppLockRecord(
    val passcodeHash: String? = null,
    val decoyHash: String? = null,
    val failedAttempts: Int = 0,
    val lockedUntilUtcMs: Long = 0L,
    val biometricEnabled: Boolean = false,
    val lockOnBackground: Boolean = true
)

/** Result of a single code entry. */
sealed interface AppLockOutcome {
    /** The real passcode: the vault may open. */
    data object Unlocked : AppLockOutcome

    /** The decoy code: show the benign view. The vault must stay closed. */
    data object Obscured : AppLockOutcome

    /** A wrong 5-digit code. No lockout yet; [attemptsBeforeLockout] counts down to 5. */
    data class Wrong(val failedAttempts: Int, val attemptsBeforeLockout: Int) : AppLockOutcome

    /** Locked out (or just locked out by this attempt) until [lockedUntilUtcMs]. */
    data class LockedOut(val lockedUntilUtcMs: Long) : AppLockOutcome

    /** Malformed input (not 5 digits). Not counted as a failed attempt. */
    data object InvalidCode : AppLockOutcome
}

/**
 * The app-lock state machine. Pure Kotlin apart from the injected clock, so
 * the ladder / decoy / lockout semantics are fully unit-testable.
 *
 * Mutation rule: every method that changes [record] returns a [Result]; the
 * caller persists the record (see `FieldViewModel.persistAppLock`) after any
 * success AND after any [verify] call, because verify mutates the attempt
 * counter / lockout deadline.
 */
class AppLock(
    initial: AppLockRecord = AppLockRecord(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val random: SecureRandom = SecureRandom()
) {
    var record: AppLockRecord = initial
        private set

    val isSet: Boolean get() = record.passcodeHash != null
    val biometricEnabled: Boolean get() = record.biometricEnabled
    val lockOnBackground: Boolean get() = record.lockOnBackground

    /** Lockout deadline in epoch ms, or 0 when not locked out. */
    fun lockedUntil(): Long = record.lockedUntilUtcMs

    fun isLockedOut(now: Long = nowMs()): Boolean = record.lockedUntilUtcMs > now

    /**
     * First-time setup. Only when no passcode is set yet; changing an existing
     * passcode goes through [changePasscode]. The decoy defaults to
     * [APP_LOCK_DECOY_DEFAULT] so the obscure state works out of the box.
     */
    fun setPasscode(code: String): Result<Unit> {
        if (isSet) return Result.failure(IllegalStateException("An app lock is already set. Change it instead."))
        if (!PasscodeHasher.isValidCode(code)) {
            return Result.failure(IllegalArgumentException("The code must be exactly $APP_LOCK_CODE_LENGTH digits."))
        }
        if (code == APP_LOCK_DECOY_DEFAULT) {
            return Result.failure(IllegalArgumentException("$APP_LOCK_DECOY_DEFAULT is reserved for the decoy code."))
        }
        record = record.copy(
            passcodeHash = PasscodeHasher.hashForStorage(code, random),
            decoyHash = PasscodeHasher.hashForStorage(APP_LOCK_DECOY_DEFAULT, random),
            failedAttempts = 0,
            lockedUntilUtcMs = 0L
        )
        return Result.success(Unit)
    }

    fun changePasscode(current: String, newCode: String): Result<Unit> {
        val stored = record.passcodeHash
            ?: return Result.failure(IllegalStateException("No app lock is set."))
        if (!PasscodeHasher.verify(current, stored)) {
            return Result.failure(IllegalArgumentException("The current code is incorrect."))
        }
        if (!PasscodeHasher.isValidCode(newCode)) {
            return Result.failure(IllegalArgumentException("The new code must be exactly $APP_LOCK_CODE_LENGTH digits."))
        }
        if (newCode == APP_LOCK_DECOY_DEFAULT) {
            return Result.failure(IllegalArgumentException("$APP_LOCK_DECOY_DEFAULT is reserved for the decoy code."))
        }
        val decoyHash = record.decoyHash
        if (decoyHash != null && PasscodeHasher.verify(newCode, decoyHash)) {
            return Result.failure(IllegalArgumentException("The new code must differ from the decoy code."))
        }
        record = record.copy(
            passcodeHash = PasscodeHasher.hashForStorage(newCode, random),
            failedAttempts = 0,
            lockedUntilUtcMs = 0L
        )
        return Result.success(Unit)
    }

    /** Removes the lock entirely. The decoy hash goes with it. */
    fun disable(current: String): Result<Unit> {
        val stored = record.passcodeHash
            ?: return Result.failure(IllegalStateException("No app lock is set."))
        if (!PasscodeHasher.verify(current, stored)) {
            return Result.failure(IllegalArgumentException("The current code is incorrect."))
        }
        record = AppLockRecord(
            biometricEnabled = record.biometricEnabled,
            lockOnBackground = record.lockOnBackground
        )
        return Result.success(Unit)
    }

    /** Replaces the decoy code. Must differ from the real passcode. */
    fun setDecoyCode(current: String, decoy: String): Result<Unit> {
        val stored = record.passcodeHash
            ?: return Result.failure(IllegalStateException("No app lock is set."))
        if (!PasscodeHasher.verify(current, stored)) {
            return Result.failure(IllegalArgumentException("The current code is incorrect."))
        }
        if (!PasscodeHasher.isValidCode(decoy)) {
            return Result.failure(IllegalArgumentException("The decoy code must be exactly $APP_LOCK_CODE_LENGTH digits."))
        }
        if (PasscodeHasher.verify(decoy, stored)) {
            return Result.failure(IllegalArgumentException("The decoy code must differ from the real code."))
        }
        record = record.copy(decoyHash = PasscodeHasher.hashForStorage(decoy, random))
        return Result.success(Unit)
    }

    fun setBiometricEnabled(enabled: Boolean) {
        record = record.copy(biometricEnabled = enabled)
    }

    fun setLockOnBackground(enabled: Boolean) {
        record = record.copy(lockOnBackground = enabled)
    }

    /**
     * One code entry. While locked out, further entries neither count nor
     * extend the lockout — hammering the pad cannot stretch the deadline.
     * A decoy entry returns [AppLockOutcome.Obscured] and neither counts as
     * a failure nor resets the counter.
     */
    fun verify(code: String): AppLockOutcome {
        val stored = record.passcodeHash ?: return AppLockOutcome.Unlocked
        val now = nowMs()
        if (isLockedOut(now)) return AppLockOutcome.LockedOut(record.lockedUntilUtcMs)
        if (!PasscodeHasher.isValidCode(code)) return AppLockOutcome.InvalidCode
        if (PasscodeHasher.verify(code, stored)) {
            record = record.copy(failedAttempts = 0, lockedUntilUtcMs = 0L)
            return AppLockOutcome.Unlocked
        }
        val decoyHash = record.decoyHash
        if (decoyHash != null && PasscodeHasher.verify(code, decoyHash)) {
            return AppLockOutcome.Obscured
        }
        val attempts = record.failedAttempts + 1
        val lockoutMs = appLockLockoutDurationMs(attempts)
        val lockedUntil = if (lockoutMs > 0) now + lockoutMs else 0L
        record = record.copy(failedAttempts = attempts, lockedUntilUtcMs = lockedUntil)
        return if (lockoutMs > 0) AppLockOutcome.LockedOut(lockedUntil)
        else AppLockOutcome.Wrong(attempts, 5 - attempts)
    }

    /**
     * Biometric unlock, called only after a `BiometricPrompt` success in the
     * UI layer. Allowed only when a passcode is set, biometrics are enabled,
     * and the lockout ladder is not currently engaged.
     */
    fun unlockWithBiometric(): Boolean {
        if (!isSet || !record.biometricEnabled || isLockedOut()) return false
        record = record.copy(failedAttempts = 0, lockedUntilUtcMs = 0L)
        return true
    }
}

/** UI-facing lock mode. The vault may open in exactly two of these. */
enum class AppLockMode { DISABLED, LOCKED, UNLOCKED, OBSCURED }

/**
 * The single rule the vault gate rests on: the vault database opens only
 * when the lock is absent ([AppLockMode.DISABLED]) or has been satisfied
 * ([AppLockMode.UNLOCKED]). In particular [AppLockMode.OBSCURED] — the decoy
 * — must never open it. Unit-tested in `AppLockTest`.
 */
fun vaultMayOpen(mode: AppLockMode): Boolean =
    mode == AppLockMode.DISABLED || mode == AppLockMode.UNLOCKED

/** UI state for the lock, held by `FieldViewModel.appLockState`. */
data class AppLockUiState(
    val mode: AppLockMode,
    val failedAttempts: Int = 0,
    val lockedUntilUtcMs: Long = 0L,
    val biometricEnabled: Boolean = false,
    val lockOnBackground: Boolean = true,
    val message: String? = null
)

/**
 * File store for [AppLockRecord]. Plain `java.io` on purpose, mirroring
 * `UiPreferences`: no Android APIs, so load/save are JVM-testable, and the
 * on-disk contract is the same base + `.bak` shape — load falls back to the
 * backup when the base is missing, unreadable, or unparsable, and a corrupt
 * write never yields a half-read record. Unknown JSON fields are ignored so
 * a newer record still loads after a downgrade.
 */
object AppLockStore {
    private const val FILE_NAME = "app_lock.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(record: AppLockRecord): String = json.encodeToString(record)

    fun decode(text: String?): AppLockRecord {
        if (text == null) return AppLockRecord()
        return try {
            json.decodeFromString<AppLockRecord>(text)
        } catch (_: Exception) {
            AppLockRecord()
        }
    }

    fun load(directory: File): AppLockRecord {
        val base = File(directory, FILE_NAME)
        val backup = File(directory, "$FILE_NAME.bak")
        val baseText = readFileOrNull(base)
        if (baseText != null) {
            val decoded = runCatching { json.decodeFromString<AppLockRecord>(baseText) }.getOrNull()
            if (decoded != null) return decoded
        }
        val backupText = readFileOrNull(backup)
        if (backupText != null) {
            val decoded = runCatching { json.decodeFromString<AppLockRecord>(backupText) }.getOrNull()
            if (decoded != null) return decoded
        }
        return AppLockRecord()
    }

    private fun readFileOrNull(file: File): String? = try {
        if (!file.isFile) null else file.readBytes().toString(Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    fun save(directory: File, record: AppLockRecord) {
        val base = File(directory, FILE_NAME)
        val backup = File(directory, "$FILE_NAME.bak")
        val temp = File.createTempFile("app_lock-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(encode(record).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (base.isFile) {
                Files.move(base.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            try {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), base.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temp.delete()
            throw failure
        }
    }
}
