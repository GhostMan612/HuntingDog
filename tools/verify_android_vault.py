# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Host-driven gate: only fixture DBs; never clears app/user data. Explicit serial required.

Instrumentation process crashes (the emulator dies mid-run, no test failure)
are retried exactly once and a bounded logcat is dumped into the step log,
because the same tests pass on some branches and crash on others — the crash
is emulator instability, not a test result. A second crash, any test failure,
and any incomplete run still fail the gate. Two exceptions: a -4 assumption
violation is tolerated (Plan A #24; see classify_instrumentation_output),
because the runner counts a designed skip in "OK (N tests)"; and an ignored
(@Ignore'd) test is not a failure — AndroidJUnitRunner reports it with
status code -3 (AOSP IInstrumentationResultParser.StatusCodes.IGNORED) and
it never runs, so a run whose only negative codes are -3 still proves
success (run #117 on PR #30 failed the gate on exactly two -3 lines, both
@Ignore'd device tests, while 51 tests passed).
"""

import argparse
import json
from pathlib import Path
import re
import secrets
import subprocess

# Instrumentation outcome labels from classify_instrumentation_output().
OUTCOME_SUCCESS = "success"
OUTCOME_TEST_FAILURE = "test_failure"
OUTCOME_ASSUMPTION_VIOLATION = "assumption_violation"
OUTCOME_PROCESS_CRASH = "process_crash"
OUTCOME_INCOMPLETE = "incomplete"

# Substrings that mark a logcat line as crash-relevant. The app id is added
# by select_crash_logcat_lines().
_LOGCAT_CRASH_PATTERNS = (
    "AndroidRuntime",
    "FATAL EXCEPTION",
    "Fatal signal",
    "tombstone",
    "Process crashed",
    "libc",
    "DEBUG",
)


def classify_instrumentation_output(output: str, minimum_tests: int = 1) -> str:
    """Classify one instrumentation run's output.

    A run proves success only with an OK line of at least minimum_tests and
    no failure marker or negative per-test status code — except -3
    (IGNORED): AndroidJUnitRunner emits -3 for @Ignore'd tests, which never
    run, so it is not a failure. A -4 assumption violation is likewise
    tolerated (Plan A #24): a designed skip the runner still counts in
    "OK (N tests)". Those are the two deliberate divergences from the
    historical gate, which failed any -[1-4] and so failed run #117 on
    PR #30 for exactly two @Ignore'd tests (51 passed). The only other new
    behaviour is distinguishing *why* a run failed, so a process crash can
    be retried while test failures and incomplete runs still fail outright.
    """
    if "Process crashed" in output:
        return OUTCOME_PROCESS_CRASH
    if "FAILURES!!!" in output or "INSTRUMENTATION_FAILED" in output:
        return OUTCOME_TEST_FAILURE
    # -3 is IGNORED (AOSP IInstrumentationResultParser.StatusCodes.IGNORED):
    # an @Ignore'd test never runs, so it has no stack trace and no stream.
    # Only -1 (error) and -2 (failure) are test failures here.
    if re.search(r"INSTRUMENTATION_STATUS_CODE: -[12]\b", output):
        return OUTCOME_TEST_FAILURE
    match = re.search(r"OK \((\d+) tests?\)", output)
    if not match or int(match.group(1)) < minimum_tests:
        # A bare final code 0 with no OK line means the runner died before
        # printing a summary — a crash, not merely an incomplete run.
        if re.search(r"^INSTRUMENTATION_CODE: 0\s*$", output, re.M):
            return OUTCOME_PROCESS_CRASH
        return OUTCOME_INCOMPLETE
    # Plan A (#24): -4 is a JUnit assumption failure — a designed skip,
    # which the runner still counts in "OK (N tests)" (e.g.
    # MeshBindFailureDeviceTest, where the Wi-Fi radio permission cannot
    # be granted on the emulator; rejecting -4 failed the whole vault gate
    # on a skipped test, CI run #78). -4 is tolerated: the run passes.
    # -1/-2 stay test failures and crashes retry once; -3 is IGNORED
    # (see above), not a failure.
    if re.search(r"INSTRUMENTATION_STATUS_CODE: -4\b", output):
        return OUTCOME_SUCCESS
    return OUTCOME_SUCCESS


def should_retry_instrumentation(outcome: str) -> bool:
    """Retry policy, as a named rule: only a crashed process is retried.

    A second crash still fails the gate (the retry is capped at one inside
    instrumentation()). Test failures, assumption violations, and incomplete
    runs are never retried — a retry there would hide a real result.
    """
    return outcome == OUTCOME_PROCESS_CRASH


def select_crash_logcat_lines(logcat_text: str, app_id: str, max_lines: int = 200) -> list[str]:
    """Keep the crash-relevant lines of a logcat dump, newest last, capped."""
    patterns = (app_id, *_LOGCAT_CRASH_PATTERNS)
    kept = [line.rstrip() for line in logcat_text.splitlines() if line.strip() and any(p in line for p in patterns)]
    return kept[-max_lines:]


def dump_crash_logcat(adb: str, serial: str, app_id: str, max_lines: int = 200) -> None:
    """Best-effort bounded logcat dump after an instrumentation crash.

    Printed into the step log so the next crash is diagnosable from CI.
    Never raises: a failed dump logs one line and the gate continues.
    """
    try:
        result = subprocess.run(
            [adb, "-s", serial, "logcat", "-d", "-t", "1000"],
            text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            timeout=60, encoding="utf-8", errors="replace",
        )
    except Exception as error:  # noqa: BLE001 - logcat must never fail the gate
        print(f"ANDROID_VAULT_GATE: logcat unavailable ({error}); continuing without crash diagnostics")
        return
    if result.returncode:
        print(f"ANDROID_VAULT_GATE: logcat exited {result.returncode}; continuing without crash diagnostics")
        return
    lines = select_crash_logcat_lines(result.stdout, app_id, max_lines)
    if not lines:
        print(f"ANDROID_VAULT_GATE: crash logcat for {app_id} had no matching lines")
        return
    print(f"ANDROID_VAULT_GATE: --- crash logcat for {app_id} ({len(lines)} lines, newest last) ---")
    print("\n".join(lines))
    print("ANDROID_VAULT_GATE: --- end crash logcat ---")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--edition", choices=("free", "pro", "both"), default="both")
    parser.add_argument("--apk-root", type=Path, default=Path("app/build/outputs/apk"))
    parser.add_argument("--report", type=Path, default=Path("artifacts/android-vault-results.json"))
    parser.add_argument(
        "--instrument-timeout", type=int, default=300,
        help="Seconds allowed per am instrument run; slow devices need more than the default."
    )
    args = parser.parse_args()
    results = {"serial": args.serial, "editions": [], "status": "running"}
    args.report.parent.mkdir(parents=True, exist_ok=True)

    def adb(*command: str, allow_absent_pid: bool = False, timeout: int = 300) -> str:
        result = subprocess.run(
            [args.adb, "-s", args.serial, *command], text=True, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, timeout=timeout, encoding="utf-8", errors="replace",
        )
        # pidof legitimately returns 1 when force-stop has removed the process.
        if result.returncode and not (allow_absent_pid and result.returncode == 1 and not result.stdout.strip()):
            raise RuntimeError(f"adb {command[0]} failed: {result.stdout}")
        return result.stdout

    def instrumentation(app_id: str, *extra: str, minimum_tests: int = 1) -> tuple[str, int]:
        def run_once() -> str:
            output = adb("shell", "am", "instrument", "-w", "-r", *extra,
                         f"{app_id}.test/androidx.test.runner.AndroidJUnitRunner",
                         timeout=args.instrument_timeout)
            print(output)
            return output

        output = run_once()
        outcome = classify_instrumentation_output(output, minimum_tests)
        attempts = 1
        if should_retry_instrumentation(outcome):
            print(
                "ANDROID_VAULT_GATE: instrumentation process crashed on attempt 1/2; "
                "dumping bounded logcat and retrying once — the retry covers a crashed "
                "process only, never a test failure"
            )
            dump_crash_logcat(args.adb, args.serial, app_id)
            output = run_once()
            attempts = 2
            outcome = classify_instrumentation_output(output, minimum_tests)
            print(f"ANDROID_VAULT_GATE: retry finished with outcome {outcome}")
            if outcome == OUTCOME_PROCESS_CRASH:
                dump_crash_logcat(args.adb, args.serial, app_id)
        if outcome != OUTCOME_SUCCESS:
            raise RuntimeError("Instrumentation did not prove success")
        return output, attempts

    try:
        if adb("get-state").strip() != "device":
            raise RuntimeError("Explicit target is not ready")
        for name, prop in (("api", "ro.build.version.sdk"), ("abi", "ro.product.cpu.abi"), ("model", "ro.product.model")):
            results[name] = adb("shell", "getprop", prop).strip()
        editions = ("free", "pro") if args.edition == "both" else (args.edition,)
        for edition in editions:
            app_id = "com.huntingdog" + (".pro" if edition == "pro" else "")
            for folder in (args.apk_root / edition / "debug", args.apk_root / "androidTest" / edition / "debug"):
                apks = list(folder.glob("*.apk"))
                if len(apks) != 1:
                    raise RuntimeError(f"Expected one APK in {folder}, got {len(apks)}")
                if "Success" not in adb("install", "-r", str(apks[0].resolve())):
                    raise RuntimeError(f"APK installation failed: {folder}")
            record = {"edition": edition, "application_id": app_id, "status": "running"}
            results["editions"].append(record)
            record["device_tests"], record["device_tests_attempts"] = instrumentation(
                app_id, "-e", "notClass", "com.huntingdog.VaultProcessRestartTest,com.huntingdog.PhysicalTelemetryProbeTest,com.huntingdog.LlamaBenchmarkDeviceTest,com.huntingdog.InteropTrustCardTest,com.huntingdog.InteropSendTest,com.huntingdog.InteropReceiveTest", minimum_tests=35
            )
            for required in (
                "localMbtilesActuallyRendersRasterPixelsWithoutNetwork",
                "localPmtilesActuallyRendersRasterPixelsWithoutNetwork",
                "encryptedPinEditsAndTrackIoSurviveReopen",
                "genuineVersionOneMigrationRetainsPinsJournalAndInstallsSecretGuards",
                "fourTabsReachableInOrderAndSettingsDrawerOpensAndCloses",
                "keySecurityReportsActualLevelWithoutAssumingStrongBox",
                "activityStopReleasesSensorAndLocationListeners",
                "unsubscribeAlsoReleasesAllListeners",
                "verificationUrisOnlyNavigateAndToggleNight",
                "statusStripUsesRedNightSurfaceAndText",
                "houndOrbIsReachableAndFreeIsReadOnly",
                "houndSettingsDraftsNeverPersistOnKeystrokes",
                "houndToolsWriteEncryptedVaultAndKeepSecretsPrivate",
                "houndPersonaAndGgufUseAtomicNoBackupStorage",
                "houndNativeBoundaryNeverClaimsMeasuredInference",
                "houndActivityStopReleasesAllVoiceResources",
                "genuineVersionTwoMigrationRetainsTracksAndCreatesMeshTables",
                "meshSecretOutboundRejectedAndReceivedPinsStayEncrypted",
                "meshSheetReachableAndFreeIsReceiveOnly",
                "meshDiscoveryCleanupOnActivityStop",
                "mapToolsSheetHoldsSecondaryControls",
                "genuineVersionThreeMigrationPreservesPinsJournalLedgerAndSecretGuards",
                "populatedVersionSixMigrationRetainsDataThroughCurrentSchema",
                "populatedVersionSevenMigrationRetainsDataAndSessionsThroughCurrentSchema",
                "populatedVersionEightMigrationRetainsGeofenceAndDataThroughCurrentSchema",
                "droneMissionPersistsAcrossReopen",
                "reconSheetReachableAndFreeIsReadOnly",
                "djiBridgeFailsHonestlyWhenUnconfigured",
                "qrScannerDecodesRenderedTrustCardAndPairs",
                "qrScannerDecodesRenderedPackAndRejectsTampering",
            ):
                if f"test={required}" not in record["device_tests"]:
                    raise RuntimeError(f"Required spatial gate did not run: {required}")
            token = secrets.token_hex(16)
            for phase in ("write", "read"):
                if phase == "read":
                    adb("shell", "am", "force-stop", app_id)
                    if adb("shell", "pidof", app_id, allow_absent_pid=True).strip():
                        raise RuntimeError("Target process did not stop")
                output, attempts = instrumentation(
                    app_id, "-e", "class", "com.huntingdog.VaultProcessRestartTest",
                    "-e", "gatePhase", phase, "-e", "gateToken", token,
                )
                record[f"restart_{phase}"] = output
                record[f"restart_{phase}_attempts"] = attempts
                pid = re.search(r"vaultGatePid=(\d+)", output)
                if f"vaultGatePhase={phase}" not in output or f"vaultGateToken={token}" not in output or not pid:
                    raise RuntimeError("Missing positive restart-phase proof (a skipped test is insufficient)")
                record[f"{phase}_pid"] = int(pid.group(1))
            if record["write_pid"] == record["read_pid"]:
                raise RuntimeError("Restart phases ran in the same process")
            record["status"] = "passed"
        results["status"] = "passed"
    except Exception as failure:
        results["status"] = "failed"
        results["error"] = str(failure)
        raise
    finally:
        args.report.write_text(json.dumps(results, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
