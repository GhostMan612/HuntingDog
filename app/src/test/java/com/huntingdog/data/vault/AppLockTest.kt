// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// REA auto-copy wave 2, item 09 — app lock tests (CoMapeo pattern 4E, ideas-only).
// Pure JVM tests: the lock core takes no Android APIs, and AppLockStore is
// plain java.io, so the whole ladder / decoy / persistence contract runs here.
// Compose UI, BiometricPrompt, and the FieldViewModel vault gate are CI/device
// gated — see the PR body.

class AppLockTest {
    private var now = 1_000_000L
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("app-lock-test-").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun lock(initial: AppLockRecord = AppLockRecord()) =
        AppLock(initial, nowMs = { now })

    private fun lockedWithPasscode(code: String = "12345"): AppLock {
        val appLock = lock()
        assertTrue(appLock.setPasscode(code).isSuccess)
        return appLock
    }

    // --- PasscodeHasher ---

    @Test
    fun storedHashVerifiesWithTheRightCodeAndNotTheWrongOne() {
        val stored = PasscodeHasher.hashForStorage("12345")
        assertTrue(PasscodeHasher.verify("12345", stored))
        assertFalse(PasscodeHasher.verify("54321", stored))
        assertFalse(PasscodeHasher.verify("1234", stored))
    }

    @Test
    fun twoStoragesOfTheSameCodeDifferButBothVerify() {
        val first = PasscodeHasher.hashForStorage("12345")
        val second = PasscodeHasher.hashForStorage("12345")
        assertNotEquals(first, second)
        assertTrue(PasscodeHasher.verify("12345", first))
        assertTrue(PasscodeHasher.verify("12345", second))
    }

    @Test
    fun storedValueHasSaltHashShape() {
        val stored = PasscodeHasher.hashForStorage("12345")
        val parts = stored.split(':')
        assertEquals(2, parts.size)
        assertEquals(16, parts[0].length) // 8 salt bytes as hex
        assertEquals(64, parts[1].length) // SHA-256 as hex
    }

    @Test
    fun malformedStoredValuesNeverVerify() {
        assertFalse(PasscodeHasher.verify("12345", "no-colon-here"))
        assertFalse(PasscodeHasher.verify("12345", ":abcdef"))
        assertFalse(PasscodeHasher.verify("12345", "abcd:"))
        assertFalse(PasscodeHasher.verify("12345", "zz:gg"))
        assertFalse(PasscodeHasher.verify("12345", ""))
    }

    @Test
    fun isValidCodeRequiresExactlyFiveDigits() {
        assertTrue(PasscodeHasher.isValidCode("12345"))
        assertTrue(PasscodeHasher.isValidCode("00000"))
        assertFalse(PasscodeHasher.isValidCode("1234"))
        assertFalse(PasscodeHasher.isValidCode("123456"))
        assertFalse(PasscodeHasher.isValidCode("1234a"))
        assertFalse(PasscodeHasher.isValidCode(""))
    }

    // --- Lockout ladder ---

    @Test
    fun lockoutDurationsMatchTheObservedLadder() {
        assertEquals(0L, appLockLockoutDurationMs(0))
        assertEquals(0L, appLockLockoutDurationMs(4))
        assertEquals(60_000L, appLockLockoutDurationMs(5))
        assertEquals(60_000L, appLockLockoutDurationMs(6))
        assertEquals(180_000L, appLockLockoutDurationMs(7))
        assertEquals(300_000L, appLockLockoutDurationMs(8))
        assertEquals(300_000L, appLockLockoutDurationMs(20))
    }

    @Test
    fun correctCodeUnlocksAndResetsTheAttemptCounter() {
        val appLock = lockedWithPasscode()
        assertTrue(appLock.verify("11111") is AppLockOutcome.Wrong)
        assertTrue(appLock.verify("22222") is AppLockOutcome.Wrong)
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("12345"))
        assertEquals(0, appLock.record.failedAttempts)
        assertEquals(0L, appLock.record.lockedUntilUtcMs)
    }

    @Test
    fun firstFourWrongCodesCountDownToLockoutWithoutLocking() {
        val appLock = lockedWithPasscode()
        assertEquals(AppLockOutcome.Wrong(1, 4), appLock.verify("11111"))
        assertEquals(AppLockOutcome.Wrong(2, 3), appLock.verify("11111"))
        assertEquals(AppLockOutcome.Wrong(3, 2), appLock.verify("11111"))
        assertEquals(AppLockOutcome.Wrong(4, 1), appLock.verify("11111"))
        assertFalse(appLock.isLockedOut())
    }

    @Test
    fun fifthWrongCodeLocksOutForOneMinute() {
        val appLock = lockedWithPasscode()
        repeat(4) { appLock.verify("11111") }
        val outcome = appLock.verify("11111")
        assertEquals(AppLockOutcome.LockedOut(now + 60_000L), outcome)
        assertTrue(appLock.isLockedOut())
    }

    @Test
    fun correctCodeIsBlockedWhileLockedOut() {
        val appLock = lockedWithPasscode()
        repeat(5) { appLock.verify("11111") }
        assertEquals(AppLockOutcome.LockedOut(now + 60_000L), appLock.verify("12345"))
        assertEquals(5, appLock.record.failedAttempts)
    }

    @Test
    fun hammeringDuringLockoutNeitherCountsNorExtendsTheDeadline() {
        val appLock = lockedWithPasscode()
        repeat(5) { appLock.verify("11111") }
        val deadline = appLock.record.lockedUntilUtcMs
        now += 10_000
        assertEquals(AppLockOutcome.LockedOut(deadline), appLock.verify("11111"))
        assertEquals(AppLockOutcome.LockedOut(deadline), appLock.verify("12345"))
        assertEquals(5, appLock.record.failedAttempts)
        assertEquals(deadline, appLock.record.lockedUntilUtcMs)
    }

    @Test
    fun correctCodeWorksAgainAfterTheLockoutExpires() {
        val appLock = lockedWithPasscode()
        repeat(5) { appLock.verify("11111") }
        now += 60_001
        assertFalse(appLock.isLockedOut())
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("12345"))
    }

    @Test
    fun seventhAndEighthFailuresEscalateToThreeAndFiveMinutes() {
        val appLock = lockedWithPasscode()
        repeat(5) { appLock.verify("11111") }
        now += 60_001
        assertEquals(AppLockOutcome.LockedOut(now + 60_000L), appLock.verify("11111")) // 6th
        now += 60_001
        assertEquals(AppLockOutcome.LockedOut(now + 180_000L), appLock.verify("11111")) // 7th
        now += 180_001
        assertEquals(AppLockOutcome.LockedOut(now + 300_000L), appLock.verify("11111")) // 8th
    }

    @Test
    fun malformedInputIsNotCountedAsAFailedAttempt() {
        val appLock = lockedWithPasscode()
        assertEquals(AppLockOutcome.InvalidCode, appLock.verify("1234"))
        assertEquals(AppLockOutcome.InvalidCode, appLock.verify("abcde"))
        assertEquals(0, appLock.record.failedAttempts)
    }

    @Test
    fun verifyWithNoLockSetUnlocks() {
        assertEquals(AppLockOutcome.Unlocked, lock().verify("12345"))
    }

    // --- Decoy code ---

    @Test
    fun decoyCodeDefaultsTo00000AndOpensTheObscuredState() {
        val appLock = lockedWithPasscode()
        assertEquals(AppLockOutcome.Obscured, appLock.verify("00000"))
        assertFalse(vaultMayOpen(AppLockMode.OBSCURED))
    }

    @Test
    fun decoyEntryNeitherCountsAsFailureNorResetsTheCounter() {
        val appLock = lockedWithPasscode()
        repeat(4) { appLock.verify("11111") }
        assertEquals(AppLockOutcome.Obscured, appLock.verify("00000"))
        assertEquals(4, appLock.record.failedAttempts)
        assertFalse(appLock.isLockedOut())
        // The next wrong code still trips the lockout: the decoy did not help.
        assertTrue(appLock.verify("11111") is AppLockOutcome.LockedOut)
    }

    @Test
    fun decoyEntryDoesNotUnlockTheRealCodePath() {
        val appLock = lockedWithPasscode()
        assertEquals(AppLockOutcome.Obscured, appLock.verify("00000"))
        // Still locked: the real code is the only way to Unlocked.
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("12345"))
    }

    // --- Setup / change / disable / decoy management ---

    @Test
    fun setPasscodeRejectsReservedMalformedAndDuplicateSetup() {
        val appLock = lock()
        assertTrue(appLock.setPasscode("00000").isFailure)
        assertTrue(appLock.setPasscode("1234").isFailure)
        assertTrue(appLock.setPasscode("1234a").isFailure)
        assertTrue(appLock.setPasscode("12345").isSuccess)
        assertTrue(appLock.setPasscode("54321").isFailure)
        assertTrue(appLock.setPasscode("54321").exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun changePasscodeRequiresCurrentCodeAndRejectsDecoyCollisions() {
        val appLock = lockedWithPasscode()
        assertTrue(appLock.changePasscode("11111", "54321").isFailure)
        assertTrue(appLock.changePasscode("12345", "00000").isFailure)
        assertTrue(appLock.changePasscode("12345", "1234").isFailure)
        assertTrue(appLock.changePasscode("12345", "54321").isSuccess)
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("54321"))
        assertTrue(appLock.verify("12345") is AppLockOutcome.Wrong)
    }

    @Test
    fun changePasscodeRejectsANewCodeEqualToTheDecoy() {
        val appLock = lockedWithPasscode()
        assertTrue(appLock.setDecoyCode("12345", "99999").isSuccess)
        assertTrue(appLock.changePasscode("12345", "99999").isFailure)
    }

    @Test
    fun disableRequiresCurrentCodeAndClearsLockAndDecoy() {
        val appLock = lockedWithPasscode()
        assertTrue(appLock.disable("11111").isFailure)
        assertTrue(appLock.disable("12345").isSuccess)
        assertFalse(appLock.isSet)
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("12345"))
        assertEquals(AppLockOutcome.Unlocked, appLock.verify("00000"))
    }

    @Test
    fun setDecoyCodeRequiresCurrentCodeAndDiffersFromRealCode() {
        val appLock = lockedWithPasscode()
        assertTrue(appLock.setDecoyCode("11111", "99999").isFailure)
        assertTrue(appLock.setDecoyCode("12345", "12345").isFailure)
        assertTrue(appLock.setDecoyCode("12345", "9999").isFailure)
        assertTrue(appLock.setDecoyCode("12345", "99999").isSuccess)
        assertEquals(AppLockOutcome.Obscured, appLock.verify("99999"))
        assertTrue(appLock.verify("00000") is AppLockOutcome.Wrong)
    }

    @Test
    fun biometricUnlockNeedsASetLockEnabledBiometricsAndNoLockout() {
        val unset = lock()
        assertFalse(unset.unlockWithBiometric())
        val appLock = lockedWithPasscode()
        assertFalse(appLock.unlockWithBiometric()) // not enabled yet
        appLock.setBiometricEnabled(true)
        assertTrue(appLock.unlockWithBiometric())
        assertEquals(0, appLock.record.failedAttempts)
        repeat(5) { appLock.verify("11111") }
        assertFalse(appLock.unlockWithBiometric()) // locked out
    }

    // --- Store ---

    @Test
    fun storeRoundTripPreservesTheWholeRecord() {
        val record = AppLockRecord(
            passcodeHash = PasscodeHasher.hashForStorage("12345"),
            decoyHash = PasscodeHasher.hashForStorage("00000"),
            failedAttempts = 3,
            lockedUntilUtcMs = 9_999L,
            biometricEnabled = true,
            lockOnBackground = false
        )
        AppLockStore.save(tempDir, record)
        assertEquals(record, AppLockStore.load(tempDir))
    }

    @Test
    fun storeLoadFallsBackToBackupWhenTheBaseIsTorn() {
        val first = AppLockRecord(failedAttempts = 2)
        AppLockStore.save(tempDir, first)
        val second = AppLockRecord(failedAttempts = 4, biometricEnabled = true)
        AppLockStore.save(tempDir, second) // first is now the .bak
        File(tempDir, "app_lock.json").writeText("{torn json")
        assertEquals(first, AppLockStore.load(tempDir))
    }

    @Test
    fun storeLoadWithNoFilesReturnsAnUnsetRecord() {
        assertEquals(AppLockRecord(), AppLockStore.load(tempDir))
        assertEquals(AppLockRecord(), AppLockStore.decode(null))
        assertEquals(AppLockRecord(), AppLockStore.decode("{garbage"))
    }

    @Test
    fun storeDecodeIgnoresUnknownFields() {
        val decoded = AppLockStore.decode(
            """{"passcodeHash":"abc:def","failedAttempts":2,"futureField":"x"}"""
        )
        assertEquals("abc:def", decoded.passcodeHash)
        assertEquals(2, decoded.failedAttempts)
    }

    // --- Vault gate ---

    @Test
    fun vaultMayOpenOnlyWhenDisabledOrUnlocked() {
        assertTrue(vaultMayOpen(AppLockMode.DISABLED))
        assertTrue(vaultMayOpen(AppLockMode.UNLOCKED))
        assertFalse(vaultMayOpen(AppLockMode.LOCKED))
        assertFalse(vaultMayOpen(AppLockMode.OBSCURED))
    }
}
