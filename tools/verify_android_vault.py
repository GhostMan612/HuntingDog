# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Host-driven gate: only fixture DBs; never clears app/user data. Explicit serial required."""

import argparse
import json
from pathlib import Path
import re
import secrets
import subprocess


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--edition", choices=("free", "pro", "both"), default="both")
    parser.add_argument("--apk-root", type=Path, default=Path("app/build/outputs/apk"))
    parser.add_argument("--report", type=Path, default=Path("artifacts/android-vault-results.json"))
    args = parser.parse_args()
    results = {"serial": args.serial, "editions": [], "status": "running"}
    args.report.parent.mkdir(parents=True, exist_ok=True)

    def adb(*command: str, allow_absent_pid: bool = False) -> str:
        result = subprocess.run(
            [args.adb, "-s", args.serial, *command], text=True, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, timeout=300, encoding="utf-8", errors="replace",
        )
        # pidof legitimately returns 1 when force-stop has removed the process.
        if result.returncode and not (allow_absent_pid and result.returncode == 1 and not result.stdout.strip()):
            raise RuntimeError(f"adb {command[0]} failed: {result.stdout}")
        return result.stdout

    def instrumentation(app_id: str, *extra: str, minimum_tests: int = 1) -> str:
        output = adb("shell", "am", "instrument", "-w", "-r", *extra,
                     f"{app_id}.test/androidx.test.runner.AndroidJUnitRunner")
        print(output)
        match = re.search(r"OK \((\d+) tests?\)", output)
        # -1 (error), -2 (failure) and -3 (ignored) stay rejected. -4 is a
        # JUnit assumption failure: a designed skip, which the runner still
        # counts in "OK (N tests)" — e.g. MeshBindFailureDeviceTest where the
        # Wi-Fi radio permission cannot be granted on the emulator. Rejecting
        # -4 made the whole vault gate fail on a skipped test (CI run #78).
        if not match or int(match.group(1)) < minimum_tests or re.search(r"INSTRUMENTATION_STATUS_CODE: -[1-3]\b", output) or any(
            marker in output for marker in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed")
        ):
            raise RuntimeError("Instrumentation did not prove success")
        return output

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
            record["device_tests"] = instrumentation(
                app_id, "-e", "notClass", "com.huntingdog.VaultProcessRestartTest,com.huntingdog.PhysicalTelemetryProbeTest,com.huntingdog.LlamaBenchmarkDeviceTest,com.huntingdog.InteropTrustCardTest,com.huntingdog.InteropSendTest,com.huntingdog.InteropReceiveTest", minimum_tests=35
            )
            for required in (
                "localMbtilesActuallyRendersRasterPixelsWithoutNetwork",
                "localPmtilesActuallyRendersRasterPixelsWithoutNetwork",
                "encryptedPinEditsAndTrackIoSurviveReopen",
                "versionOneMigrationRetainsPinsJournalAndSecretGuards",
                "allFiveOfflineTabsAreReachable",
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
                "versionTwoMigrationToThreePreservesDataAndPersistsMesh",
                "meshSecretOutboundRejectedAndReceivedPinsStayEncrypted",
                "meshSheetReachableAndFreeIsReceiveOnly",
                "meshDiscoveryCleanupOnActivityStop",
                "mapToolsSheetHoldsSecondaryControls",
                "versionThreeToFourMigrationPreservesPinsJournalLedgerAndSecretGuards",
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
                output = instrumentation(
                    app_id, "-e", "class", "com.huntingdog.VaultProcessRestartTest",
                    "-e", "gatePhase", phase, "-e", "gateToken", token,
                )
                record[f"restart_{phase}"] = output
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
