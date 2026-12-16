# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Two-device physical interop gate: Moto G (2025) <-> BLU.

Installs the Pro debug + androidTest APKs on both devices, exchanges
trust cards, verifies the in-device QR decode/pairing pipeline on both
devices, then runs real over-the-air BLE and Wi-Fi Direct encrypted
PIN_SHARE exchanges in both directions. A secret-spot fixture pin and a
private pin exist in the sender vault for every direction; the receiver
must never contain them. Results (including hardware-capability failures,
recorded verbatim) are written to docs/MESH_INTEROP_QA_MOTO_BLU.md.
"""

import argparse
import datetime as dt
import re
import secrets
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
PERMISSIONS = (
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_ADVERTISE",
    "android.permission.NEARBY_WIFI_DEVICES",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.CAMERA",
)


def parse_statuses(output):
    merged = []
    for line in output.splitlines():
        if (
            merged
            and re.match(r"^(interop|benchmark|hardware|physical)\w+=", line)
            and ("INSTRUMENTATION_STATUS:" in merged[-1] or merged[-1].startswith("INSTRUMENTATION_STATUS"))
        ):
            merged[-1] += line.strip()
        else:
            merged.append(line)
    text = "\n".join(merged)
    return {
        key: value.strip()
        for key, value in re.findall(r"^INSTRUMENTATION_STATUS: (interop\w+)=(.*)$", text, re.MULTILINE)
    }


def instrumentation_ok(output, minimum_tests=1):
    match = re.search(r"OK \((\d+) tests?\)", output)
    if not match or int(match.group(1)) < minimum_tests:
        return False
    if re.search(r"INSTRUMENTATION_STATUS_CODE: -[1-4]\b", output):
        return False
    return not any(marker in output for marker in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed"))


def peer_label_hint(device_info):
    model = (device_info.get("model") or "").lower()
    manufacturer = (device_info.get("manufacturer") or "").lower()
    if "moto" in model:
        return "Moto"
    if "blu" in manufacturer or "blu" in model or "b160v" in model:
        return "B160V"
    words = [w for w in re.findall(r"[A-Za-z0-9]+", device_info.get("device_name") or "") if len(w) >= 3]
    return max(words, key=len) if words else ""


def direction_passed(result):
    return bool(
        result.get("send_ok")
        and result.get("received")
        and result.get("packet_id_match")
        and result.get("secret_absent")
    )


def bearer_verified(directions, mode):
    """HD-48: a bearer is verified only when BOTH directions pass.

    The previous any-direction rule reported "Wi-Fi Direct verified: YES"
    on the 2026-12-15 receipt while BLU -> Moto had failed group
    formation, and overall PASS needed only one passing direction per
    bearer. HD-48 acceptance is per-direction, so require every recorded
    direction of the bearer (and at least the two expected) to pass.
    """
    rows = [r for r in directions if r.get("mode") == mode]
    return len(rows) >= 2 and all(direction_passed(r) for r in rows)


def overall_passed(directions, qr_results):
    """HD-48: PASS requires QR on both devices and all four directions."""
    return (
        len(directions) >= 4
        and all(direction_passed(r) for r in directions)
        and len(qr_results) >= 2
        and all(qr_results)
    )


def render_report(data):
    lines = [
        "# Sovereign Mantle Two-Device Radio Interop QA — Moto G (2025) ↔ BLU",
        "",
        f"**Verdict: {'PASS' if data['overall_pass'] else 'FAIL'}** (see per-direction rows; failures are recorded verbatim, never omitted).",
        "",
        f"- Capture timestamp (UTC): `{data['timestamp_utc']}`",
        f"- Tested source commit (git HEAD): `{data['source_commit']}`",
        "- Packages: Pro debug + androidTest APKs installed `-r` on both devices (signer-preserved, app data untouched).",
        "- Crypto on the wire: canonical CBOR, Ed25519 signatures, X25519 + AES-256-GCM, replay ledger — identical to the QR path.",
        "",
        "## Device baselines",
        "",
        "| Property | Device 1 | Device 2 |",
        "| --- | --- | --- |",
    ]
    first, second = data["devices"][0], data["devices"][1]
    for label in ("manufacturer", "model", "android", "api", "abi", "ram_kib", "device_name",
                  "bluetooth_le", "wifi_direct", "camera", "ble_multiple_advertisement", "source_commit"):
        lines.append(f"| {label} | {first.get(label, '?')} | {second.get(label, '?')} |")
    lines += [
        "",
        f"- Serials: `{first['serial']}` / `{second['serial']}`",
        "",
        "## QR pairing pipeline",
        "",
        f"- Moto QR decode+pairing (rendered trust-card QR through the production luminance decoder, then repository pairing): **{'PASS' if data['qr'][0] else 'FAIL'}**",
        f"- BLU QR decode+pairing: **{'PASS' if data['qr'][1] else 'FAIL'}**",
        "- Live camera-to-screen scan was not staged in this gate (no operator/display staging); the exact production decode path (`decodeQrLuminance` + `validateScannedQrText`) and the production pairing handler were verified in-device on both devices with rendered QR frames. Manual paste fallback remains intact in the UI.",
        "",
        "## Over-the-air directions",
        "",
        "| Mode | Sender → Receiver | Discovered | Send | Received | Packet match | Secret absent |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for result in data["directions"]:
        lines.append(
            "| {mode} | {sender} → {receiver} | {key} ({label}) | {send} | {recv} | {match} | {secret} |".format(
                mode=result["mode"],
                sender=result["sender_serial"],
                receiver=result["receiver_serial"],
                key=result.get("discovered_key", "?"),
                label=result.get("discovered_label", "?"),
                send="OK" if result.get("send_ok") else f"FAILED ({result.get('send_error', 'no status')})",
                recv="OK" if result.get("received") else "FAILED",
                match="OK" if result.get("packet_id_match") else "NO",
                secret="OK" if result.get("secret_absent") else "NO",
            )
        )
    lines += [
        "",
        f"- BLE verified: **{'YES' if data['ble_any'] else 'NO'}** (both directions must pass; failures recorded above verbatim)",
        f"- Wi-Fi Direct verified: **{'YES' if data['wifi_any'] else 'NO'}** (both directions must pass; failures recorded above verbatim)",
        "- Pass criteria (HD-48): QR on both devices and all four over-the-air directions (BLE and Wi-Fi Direct, each way) pass. One passing direction per bearer is not a pass.",
        "- Sender fixtures contained one TRUSTED_MESH pin (delivered), one SECRET_FISHING_SPOT pin, and one PRIVATE_VAULT pin; receivers asserted neither secret nor private titles in payload or vault.",
        "- Clean teardown: each phase stops discovery in `finally`; restart proofs for the shipping editions are recorded in the Moto vault gate, not this interop harness.",
        "",
        "## Limitations",
        "",
        "- Radio environment is whatever RF surrounds the bench at capture time; range/interference are not characterized.",
        "- BLE peripheral capability flags are recorded per device above; a direction that the chipset cannot support is reported as FAILED with the exact error, not retried into a pass.",
        "- Wi-Fi Direct group-owner negotiation is platform-decided; the sender resolves the group-owner path via ARP when it becomes group owner.",
        "",
    ]
    return "\n".join(lines)


def run(command, timeout=300, check=True):
    result = subprocess.run(
        command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, encoding="utf-8", errors="replace", timeout=timeout,
    )
    if check and result.returncode:
        raise RuntimeError(f"command failed ({command[0]}): {result.stdout[-500:]}")
    return result.stdout


def default_adb():
    import os

    candidates = []
    if os.environ.get("ANDROID_HOME"):
        candidates.append(Path(os.environ["ANDROID_HOME"]) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"))
    if os.environ.get("LOCALAPPDATA"):
        candidates.append(
            Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk" / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        )
    for candidate in candidates:
        if candidate.is_file():
            return str(candidate)
    return "adb"


class Gate:
    def __init__(self, adb, apk_root, log_dir):
        self.adb = adb
        self.apk_root = Path(apk_root)
        self.log_dir = Path(log_dir)
        self.log_dir.mkdir(parents=True, exist_ok=True)

    def adb_run(self, serial, *command, timeout=300, check=True):
        return run([self.adb, "-s", serial, *command], timeout=timeout, check=check)

    def device_info(self, serial):
        def prop(name):
            return self.adb_run(serial, "shell", "getprop", name).strip()

        meminfo = self.adb_run(serial, "shell", "cat", "/proc/meminfo")
        ram = re.search(r"MemTotal:\s+(\d+)", meminfo)
        features = self.adb_run(serial, "shell", "pm", "list", "features")
        return {
            "serial": serial,
            "manufacturer": prop("ro.product.manufacturer"),
            "model": prop("ro.product.model"),
            "android": prop("ro.build.version.release"),
            "api": prop("ro.build.version.sdk"),
            "abi": prop("ro.product.cpu.abi"),
            "ram_kib": ram.group(1) if ram else "?",
            "device_name": self.adb_run(serial, "shell", "settings", "get", "global", "device_name").strip(),
            "bluetooth_le": str("android.hardware.bluetooth_le" in features),
            "wifi_direct": str("android.hardware.wifi.direct" in features),
            "camera": str("android.hardware.camera.any" in features or "android.hardware.camera" in features),
        }

    def instrument(self, serial, app_id, *extra, timeout=600):
        return self.adb_run(
            serial, "shell", "am", "instrument", "-w", "-r", *extra,
            f"{app_id}.test/{RUNNER}", timeout=timeout, check=False,
        )

    def instrument_async(self, serial, app_id, phase, *extra):
        log_path = self.log_dir / f"{serial}-{phase}.log"
        process = subprocess.Popen(
            [self.adb, "-s", serial, "shell", "am", "instrument", "-w", "-r", *extra, f"{app_id}.test/{RUNNER}"],
            cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        chunks = []

        def drain():
            try:
                while True:
                    data = process.stdout.read1(65536)
                    if not data:
                        break
                    chunks.append(data)
            except Exception:
                pass

        import threading

        reader = threading.Thread(target=drain, daemon=True)
        reader.start()
        return process, (chunks, reader), log_path

    def install_and_grant(self, serial):
        for apk in (
            self.apk_root / "pro" / "debug" / "app-pro-debug.apk",
            self.apk_root / "androidTest" / "pro" / "debug" / "app-pro-debug-androidTest.apk",
        ):
            if not apk.is_file():
                raise RuntimeError(f"missing built APK (build first): {apk}")
            output = self.adb_run(serial, "install", "-r", str(apk.resolve()))
            if "Success" not in output:
                raise RuntimeError(f"install did not prove success: {apk.name}")
        self.adb_run(serial, "shell", "am", "force-stop", "com.huntingdog.pro", check=False)
        current_user = self.adb_run(serial, "shell", "am", "get-current-user").strip()
        for permission in PERMISSIONS:
            self.adb_run(
                serial, "shell", "pm", "grant", "--user", current_user,
                "com.huntingdog.pro", permission, check=False,
            )
        self.adb_run(serial, "shell", "input", "keyevent", "KEYCODE_WAKEUP", check=False)
        self.adb_run(serial, "shell", "wm", "dismiss-keyguard", check=False)

    def trust_phase(self, serial):
        output = self.instrument(serial, "com.huntingdog.pro", "-e", "class", "com.huntingdog.InteropTrustCardTest")
        statuses = parse_statuses(output)
        if not statuses.get("interopTrustCard") or not instrumentation_ok(output, 1):
            raise RuntimeError(f"trust phase failed on {serial}: {statuses} :: {output[-400:]}")
        return statuses

    def qr_phase(self, serial):
        output = self.instrument(serial, "com.huntingdog.pro", "-e", "class", "com.huntingdog.QrScannerDeviceTest")
        return instrumentation_ok(output, 2)

    def device_present(self, serial):
        output = self.adb_run(serial, "get-state", check=False)
        return output.strip() == "device"

    def direction(self, sender_serial, receiver_serial, mode, sender_card, receiver_card, receiver_info):
        if not (self.device_present(sender_serial) and self.device_present(receiver_serial)):
            return {
                "mode": mode,
                "sender_serial": sender_serial,
                "receiver_serial": receiver_serial,
                "receiver_ready_signalled": False,
                "discovered_key": "?",
                "discovered_label": "?",
                "send_ok": False,
                "send_error": "device unavailable before phase",
                "received": False,
                "packet_id_match": False,
                "secret_absent": False,
                "sender_packet_id": "",
                "receiver_packet_id": "",
            }
        token = secrets.token_hex(4)
        bearer_arg = "WIFI" if mode == "WIFI" else "BLE"
        process, (chunks, reader), log_path = self.instrument_async(
            receiver_serial, "com.huntingdog.pro", f"recv-{bearer_arg}",
            "-e", "class", "com.huntingdog.InteropReceiveTest",
            "-e", "mode", bearer_arg,
            "-e", "peerTrustCard", sender_card,
            "-e", "fixtureToken", token,
        )
        ready = False
        for _ in range(30):
            time.sleep(1)
            if "interopReceiverReady" in b"".join(chunks).decode("utf-8", errors="replace"):
                ready = True
                break
            if process.poll() is not None:
                break
        sender_output = self.instrument(
            sender_serial, "com.huntingdog.pro",
            "-e", "class", "com.huntingdog.InteropSendTest",
            "-e", "mode", bearer_arg,
            "-e", "peerTrustCard", receiver_card,
            "-e", "fixtureToken", token,
            "-e", "expectedLabel", peer_label_hint(receiver_info),
        )
        sender_log = self.log_dir / f"{sender_serial}-send-{bearer_arg}.log"
        sender_log.write_text(sender_output, encoding="utf-8", errors="replace")
        try:
            process.wait(timeout=240)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=30)
        reader.join(timeout=10)
        receiver_output = b"".join(chunks).decode("utf-8", errors="replace")
        log_path.write_text(receiver_output, encoding="utf-8", errors="replace")
        sender_statuses = parse_statuses(sender_output)
        receiver_statuses = parse_statuses(receiver_output)
        sender_packet = sender_statuses.get("interopPacketId", "")
        receiver_packet = receiver_statuses.get("interopPacketId", "")
        return {
            "mode": mode,
            "sender_serial": sender_serial,
            "receiver_serial": receiver_serial,
            "receiver_ready_signalled": ready,
            "discovered_key": sender_statuses.get("interopDiscoveredKey", "?"),
            "discovered_label": sender_statuses.get("interopDiscoveredLabel", "?"),
            "send_ok": sender_statuses.get("interopSendOk") == "true" and instrumentation_ok(sender_output, 1),
            "send_error": sender_statuses.get("interopSendError", "")
            or (f"no sender status; see {sender_log.name}" if not sender_statuses else ""),
            "received": receiver_statuses.get("interopReceived") == "true",
            "packet_id_match": bool(sender_packet) and sender_packet == receiver_packet,
            "secret_absent": receiver_statuses.get("interopSecretAbsent") == "true",
            "sender_packet_id": sender_packet,
            "receiver_packet_id": receiver_packet,
        }


def main(argv=None):
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    parser = argparse.ArgumentParser()
    parser.add_argument("--moto-serial", default="ZT4222BMWN")
    parser.add_argument("--blu-serial", default="7040016025040287")
    parser.add_argument("--adb", default=None)
    parser.add_argument("--apk-root", type=Path, default=ROOT / "app/build/outputs/apk")
    parser.add_argument("--report", type=Path, default=ROOT / "docs/MESH_INTEROP_QA_MOTO_BLU.md")
    parser.add_argument(
        "--settle-seconds", type=int, default=10,
        help="pause between directions so async Wi-Fi Direct group teardown "
             "(removeGroup is fire-and-forget in stopDiscovery) can finish "
             "before the reverse direction starts (HD-48)",
    )
    args = parser.parse_args(argv)

    adb = args.adb or default_adb()
    gate = Gate(adb, args.apk_root, ROOT / ".tmp" / "interop-logs")
    devices = []
    for serial in (args.moto_serial, args.blu_serial):
        if gate.adb_run(serial, "get-state").strip() != "device":
            raise RuntimeError(f"device {serial} is not available")
        devices.append(gate.device_info(serial))
        gate.install_and_grant(serial)

    source_commit = run(["git", "rev-parse", "HEAD"]).strip()
    trust = {}
    for info, serial in zip(devices, (args.moto_serial, args.blu_serial)):
        statuses = gate.trust_phase(serial)
        trust[serial] = statuses
        info["ble_multiple_advertisement"] = statuses.get("interopBleMultipleAdvertisement", "?")
        info["source_commit"] = statuses.get("interopSourceCommit", "?")
        if info["source_commit"] != source_commit:
            raise RuntimeError(
                f"embedded source mismatch on {serial}: {info['source_commit']} != HEAD {source_commit}; rebuild first"
            )

    qr_results = [gate.qr_phase(args.moto_serial), gate.qr_phase(args.blu_serial)]
    directions = []
    for mode in ("BLE", "WIFI"):
        for sender, receiver in ((args.moto_serial, args.blu_serial), (args.blu_serial, args.moto_serial)):
            if directions and args.settle_seconds > 0:
                print(f"settling {args.settle_seconds}s between directions "
                      "(group teardown / stale invitation expiry)")
                time.sleep(args.settle_seconds)
            if mode == "WIFI":
                print("OPERATOR: watch the receiver "
                      f"({receiver}) and accept the Wi-Fi Direct invitation "
                      "prompt if one appears; record whether it appeared.")
            receiver_info = devices[0] if receiver == args.moto_serial else devices[1]
            directions.append(
                gate.direction(
                    sender, receiver, mode,
                    trust[sender]["interopTrustCard"], trust[receiver]["interopTrustCard"], receiver_info,
                )
            )
    # Keys keep their historic names for report compatibility; the
    # semantics are now both-directions (see bearer_verified).
    ble_any = bearer_verified(directions, "BLE")
    wifi_any = bearer_verified(directions, "WIFI")
    overall = overall_passed(directions, qr_results)
    data = {
        "timestamp_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
        "source_commit": source_commit,
        "devices": devices,
        "qr": qr_results,
        "directions": directions,
        "ble_any": ble_any,
        "wifi_any": wifi_any,
        "overall_pass": overall,
    }
    args.report.write_text(render_report(data), encoding="utf-8")
    print(render_report(data))
    return 0 if overall else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
