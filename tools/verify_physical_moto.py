# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Explicit-serial, non-destructive physical Moto QA with UID-scoped evidence."""

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zlib

ROOT = Path(__file__).resolve().parent.parent
PERMISSIONS = ("android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION")
APPS = {"free": "com.huntingdog", "pro": "com.huntingdog.pro"}

# HD-26: a screenshot is only proof when the requested screen actually shows
# its own controls. The banner alone (or a blank body under a valid banner)
# must fail. Settings is the real global-settings hierarchy, not a tab string.
TAB_SCREENS = {
    "map": {
        "title": "Hunting Dog • Map",
        "texts": ("Drop pin", "Map tools"),
        "descs": ("Open Settings",),
    },
    "atlas": {
        "title": "Hunting Dog • Atlas",
        "texts": ("Search regulations and public lands", "Regulations ("),
        "descs": (),
    },
    "survival": {
        "title": "Hunting Dog • Survival",
        "texts": ("Search survival guides", "Category"),
        "descs": (),
    },
    "vault": {
        "title": "Hunting Dog • Vault",
        "texts": ("Private encrypted vault", "Sovereign Mantle Mesh"),
        "descs": (),
    },
    "settings": {
        "title": "All settings",
        "texts": ("Red-light mode", "Dark theme", "Diagnostics"),
        "descs": ("Back to app",),
    },
}


def validate_qa_paths(artifact_dir: Path, report: Path, root: Path = ROOT) -> None:
    for path in (Path(artifact_dir).resolve(), Path(report).resolve()):
        if not path.is_relative_to(root):
            raise RuntimeError("QA outputs must stay inside the repository checkout")


def default_adb() -> Path | None:
    candidates: list[Path] = []
    env_home = os.environ.get("ANDROID_HOME")
    if env_home:
        candidates.append(Path(env_home) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"))
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        candidates.append(Path(local_app_data) / "Android" / "Sdk" / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"))
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    return None


def pin_environment() -> None:
    for key, folder in (("GRADLE_USER_HOME", ".gradle-home"), ("ANDROID_USER_HOME", ".android-home"),
                        ("TEMP", ".tmp"), ("TMP", ".tmp")):
        directory = ROOT / folder
        directory.mkdir(exist_ok=True)
        os.environ[key] = str(directory.resolve())
    os.environ["ANDROID_EMULATOR_HOME"] = os.environ["ANDROID_USER_HOME"]
    os.environ["ANDROID_AVD_HOME"] = str(ROOT / ".android-home" / "avd")


def sha256(path: Path) -> str:
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def statuses(output: str) -> dict[str, str]:
    return {key: value.strip() for key, value in re.findall(
        r"^INSTRUMENTATION_STATUS: ((?:hardware|physical)\w+)=(.*)$", output, re.MULTILINE)}


def require_instrumentation(output: str) -> None:
    match = re.search(r"OK \((\d+) tests?\)", output)
    if not match or int(match.group(1)) < 1 or re.search(r"INSTRUMENTATION_STATUS_CODE: -[1-4]\b", output) or any(
        text in output for text in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed")
    ):
        raise RuntimeError("Instrumentation did not prove success; inspect the retained output")


def parse_nodes(xml: str) -> list[dict[str, str]]:
    """Flatten a uiautomator dump into node attributes."""
    try:
        tree = ET.fromstring(xml)
    except ET.ParseError as error:
        raise RuntimeError(f"uiautomator dump was not valid XML: {error}")
    return [dict(node.attrib) for node in tree.iter("node")]


def require_switch_state(nodes: list[dict[str, str]], label: str, checked: bool) -> None:
    matching = [node for node in nodes if label in node.get("text", "")]
    if not matching:
        raise RuntimeError(f"The {label!r} switch row is missing")
    expected = "true" if checked else "false"
    if not any(node.get("checked") == expected for node in matching):
        raise RuntimeError(f"{label!r} was not {'on' if checked else 'off'}; the requested mode did not apply")


def require_screen(nodes: list[dict[str, str]], tab: str, night: int, app: str) -> None:
    """HD-26: assert the requested screen by its own controls, not a banner."""
    expectation = TAB_SCREENS[tab]
    state = f"HuntingDog verify tab={tab} night={night}"
    if not any(node.get("content-desc") == state for node in nodes):
        raise RuntimeError(f"Requested app state was not observed: {state}")
    title = expectation["title"]
    titles = [node for node in nodes if node.get("text") == title]
    if not titles:
        raise RuntimeError(f"{tab}: expected visible title {title!r}")
    if not any(node.get("package") == app for node in titles):
        raise RuntimeError(f"{tab}: title {title!r} did not come from {app}")
    texts = [node.get("text", "") for node in nodes]
    for required in expectation["texts"]:
        if not any(required in text for text in texts):
            raise RuntimeError(f"{tab}: required control {required!r} is missing; the body may be blank")
    descs = [node.get("content-desc", "") for node in nodes]
    for required in expectation["descs"]:
        if required not in descs:
            raise RuntimeError(f"{tab}: required accessibility action {required!r} is missing")
    if tab == "settings":
        require_switch_state(nodes, "Red-light mode", checked=night == 1)


def parse_wm_size(output: str) -> tuple[int, int]:
    matches = re.findall(r"(\d+)x(\d+)", output)
    if not matches:
        raise RuntimeError("Device screen size could not be read")
    return int(matches[-1][0]), int(matches[-1][1])


def parse_bounds(bounds: str) -> tuple[int, int, int, int]:
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds or "")
    if not match:
        raise RuntimeError(f"Node bounds are malformed: {bounds!r}")
    left, top, right, bottom = (int(value) for value in match.groups())
    return left, top, right, bottom


def node_center(node: dict[str, str]) -> tuple[int, int]:
    left, top, right, bottom = parse_bounds(node.get("bounds", ""))
    if right <= left or bottom <= top:
        raise RuntimeError("Node has no tappable area")
    return (left + right) // 2, (top + bottom) // 2


def png_payload(png: bytes) -> tuple[int, int, bytes]:
    if not png.startswith(b"\x89PNG\r\n\x1a\n") or not png.endswith(b"IEND\xaeB`\x82"):
        raise RuntimeError("Screenshot was not a complete PNG")
    width, height = struct.unpack(">II", png[16:24])
    position, compressed = 8, bytearray()
    while position + 12 <= len(png):
        length = struct.unpack(">I", png[position:position + 4])[0]
        kind = png[position + 4:position + 8]
        if kind == b"IDAT":
            compressed += png[position + 8:position + 8 + length]
        position += 12 + length
        if kind == b"IEND":
            break
    if not compressed:
        raise RuntimeError("Screenshot PNG has no image data")
    return width, height, zlib.decompress(bytes(compressed))


def png_evidence(png: bytes) -> dict[str, float | int]:
    """Cheap visual evidence without trusting dimensions alone.

    The decompressed scanlines of a blank or FLAG_SECURE (uniform) capture are
    almost entirely zero filter bytes; a rendered UI has text and chrome. This
    does not replace a rendered visual review, and a non-blank body under a
    banner is caught by the screen-control assertions instead.
    """
    width, height, raw = png_payload(png)
    non_zero = len(raw) - raw.count(0)
    return {"width": width, "height": height,
            "non_zero_ratio": non_zero / len(raw) if raw else 0.0}


def require_png_evidence(
    png: bytes,
    expected_size: tuple[int, int] | None,
    min_non_zero_ratio: float = 0.01,
) -> dict[str, float | int]:
    evidence = png_evidence(png)
    if expected_size and {evidence["width"], evidence["height"]} != {expected_size[0], expected_size[1]}:
        raise RuntimeError(
            f"Screenshot is {evidence['width']}x{evidence['height']}, expected {expected_size[0]}x{expected_size[1]}"
        )
    if evidence["non_zero_ratio"] < min_non_zero_ratio:
        raise RuntimeError("Screenshot is blank or protected (uniform pixels)")
    return evidence


def markdown(data: dict) -> str:
    def safe(value) -> str:
        return str(value).replace("|", "\\|").replace("\n", " ")

    lines = [
        "# Moto G (2025) — Physical Device QA",
        "",
        f"**Result: {data['status']}**. WO-005 remains on hold pending user audit.",
        "",
        f"- Tested source commit: `{data['source_commit']}`",
        f"- Capture timestamp (UTC): `{data['timestamp_utc']}`",
        f"- Explicit ADB serial: `{safe(data['serial'])}`",
        f"- Local evidence directory: `{safe(data.get('artifact_directory', 'not created'))}`",
        "- The tested source commit is embedded in both APKs and checked against instrumentation output.",
        "  This generated report may be committed separately; it does not claim a later documentation commit was in those APKs.",
        "- No app data was cleared, no apps uninstalled, no mock GNSS/provider injected, and no vault keys reset.",
        "- Temporary QA location grants are restored to their original state. Exact GNSS coordinates are not recorded in this report.",
        "",
        "## Device",
        "",
        "| Property | Observed value |",
        "|---|---|",
    ]
    lines += [f"| {safe(key)} | {safe(value)} |" for key, value in data.get("device", {}).items()]
    lines += ["", "## Local cache/temp paths", ""]
    lines += [f"- `{safe(key)}`: `{safe(value)}`" for key, value in data.get("build_environment", {}).items()]
    if "vault_evidence_sha256" in data:
        lines += ["", f"- Full physical Android/restart JSON SHA-256: `{data['vault_evidence_sha256']}`"]
    lines += ["", "## Machine-verified checks", "", "| Check | Result |", "|---|---|"]
    lines += [f"| {safe(key)} | {safe(value)} |" for key, value in data["checks"].items()]
    for edition, record in data.get("editions", {}).items():
        lines += ["", f"## {edition.title()} edition", ""]
        for key, value in record.get("hardware", {}).items():
            lines.append(f"- `{key}`: `{safe(value)}`")
        for key, value in record.get("physical", {}).items():
            if key != "physicalProbeToken":
                lines.append(f"- `{key}`: `{safe(value)}`")
        if "write_pid" in record:
            lines.append(f"- Vault force-stop/restart PID proof: `{record['write_pid']} → {record['read_pid']}` (distinct; sentinel token matched).")
        lines.append(f"- General Android tests: `{record.get('device_test_count', 'not verified')}`.")
        if "logs" in record:
            logs = record["logs"]
            lines += [
                f"- Fatal/native-link errors in complete UID-filtered QA capture: `{logs['fatal_count']}`.",
                f"- SQL error lines during instrumentation (includes deliberate wrong-key/constraint tests): `{logs['test_sql_error_lines']}`.",
                f"- Unexpected SQL error lines during normal deep-link UI use: `{logs['ui_sql_error_lines']}`.",
                f"- Captured UID log SHA-256: `{logs['sha256']}`.",
            ]
    lines += ["", "## APK provenance", "", "| Edition | SHA-256 |", "|---|---|"]
    lines += [f"| {edition} | `{digest}` |" for edition, digest in data.get("apk_sha256", {}).items()]
    lines += ["", "## Deep-link screenshots", "",
              "Each capture requires the requested visible screen controls and the app's actual tab/night semantics, plus a complete PNG whose body is not blank or protected.",
              "Raw PNG/XML/log files remain gitignored under `artifacts/device_qa/moto_g_2025/`.",
              "", "| Edition | Tab | Night | Dimensions | PNG SHA-256 |", "|---|---|---:|---|---|"]
    lines += [f"| {shot['edition']} | {shot['tab']} | {shot['night']} | {shot['width']}×{shot['height']} | `{shot['sha256']}` |"
              for shot in data.get("screenshots", [])]
    lines += ["", "## Coverage and limitations", "",
              "- Both editions run every WO-002/WO-003 vault, spatial, raster-pixel, navigation and process-restart gate, plus sensor teardown and key-security tests.",
              "- A separate physical-only probe requires a new non-mocked GPS fix, at least four satellites, age ≤30 s and accuracy ≤100 m. It is not replaced by an emulator or a cached position.",
              "- Compass/pressure samples are checked only for sensors the device actually exposes. True heading requires a fresh location for magnetic declination and medium/high sensor accuracy.",
              "- Pressure trend needs 30 minutes of readings; `UNAVAILABLE`/warm-up is reported honestly. A short hardware probe is not a weather/feeding prediction validation.",
              "- Sunrise/sunset use an offline NOAA-style estimate; moon illumination is a mean synodic approximation. The ±30-minute light window is not legal harvest clearance: Verify with MN DNR.",
              "- The vault wrapping-key KeyInfo level and the separate disposable StrongBox probe are reported separately. StrongBox advertising or a successful disposable probe never implies that the vault key uses StrongBox.",
              "- Logs are scoped to the two app UIDs across process restarts. Deliberate authentication/constraint test errors are counted separately from the normal UI zero-SQL-error window; fatal/native-link errors are never exempted."]
    if data.get("errors"):
        lines += ["", "## Failures / blockers", ""] + [f"- {safe(error)}" for error in data["errors"]]
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default=None)
    parser.add_argument("--apk-root", type=Path, default=ROOT / "app/build/outputs/apk")
    parser.add_argument("--artifact-dir", type=Path, default=ROOT / "artifacts/device_qa/moto_g_2025")
    parser.add_argument("--report", type=Path, default=ROOT / "docs/DEVICE_QA_MOTO_G_2025.md")
    args = parser.parse_args()
    pin_environment()
    sdk_adb = default_adb()
    args.adb = args.adb or (str(sdk_adb) if sdk_adb is not None else shutil.which("adb"))
    if not args.adb:
        raise RuntimeError("Supply --adb or ANDROID_HOME")
    validate_qa_paths(args.artifact_dir, args.report)
    args.artifact_dir.mkdir(parents=True, exist_ok=True)
    args.artifact_dir = args.artifact_dir / (dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + secrets.token_hex(4))
    args.artifact_dir.mkdir()

    def run(command: list[str], timeout: int = 300) -> str:
        result = subprocess.run(command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
        output = result.stdout.decode("utf-8", errors="replace").replace("\r\n", "\n")
        if result.returncode:
            raise RuntimeError(f"Command failed ({command[0]}): {output[-500:]}")
        return output

    def adb(*command: str) -> str:
        return run([args.adb, "-s", args.serial, *command])

    data = {"status": "FAILED", "source_commit": run(["git", "rev-parse", "HEAD"]).strip(),
            "timestamp_utc": dt.datetime.now(dt.timezone.utc).isoformat(), "serial": args.serial,
            "checks": {}, "device": {}, "editions": {}, "screenshots": [], "apk_sha256": {}, "errors": []}
    data["artifact_directory"] = str(args.artifact_dir.relative_to(ROOT)) if args.artifact_dir.is_relative_to(ROOT) else str(args.artifact_dir)
    data["build_environment"] = {key: os.environ[key] for key in ("GRADLE_USER_HOME", "ANDROID_USER_HOME", "TEMP", "TMP")}
    captures = {}
    previous_permissions = {}
    ui_start = None

    def step(name: str, action):
        try:
            value = action()
            data["checks"][name] = "PASS"
            return value
        except Exception as failure:
            data["checks"][name] = "FAIL"
            data["errors"].append(f"{name}: {failure}")
            return None

    def device_stamp() -> str:
        value = adb("shell", "date", "+%m-%d_%H:%M:%S").strip().replace("_", " ")
        if not re.fullmatch(r"\d\d-\d\d \d\d:\d\d:\d\d", value):
            raise RuntimeError("Device clock could not be read")
        return value + ".000"

    def permission_state(app: str, permission: str) -> bool:
        output = adb("shell", "dumpsys", "package", app)
        return bool(re.search(re.escape(permission) + r": granted=true", output))

    try:
        dirty = run(["git", "status", "--porcelain", "--untracked-files=all"]).splitlines()
        report_relative = args.report.resolve().relative_to(ROOT).as_posix()
        if any(line[3:].replace("\\", "/") != report_relative for line in dirty):
            raise RuntimeError("Commit source changes and rebuild before creating physical evidence")
        if adb("get-state").strip() != "device":
            raise RuntimeError("Explicit device is not available")
        properties = {
            "Manufacturer": "ro.product.manufacturer", "Model": "ro.product.model", "Android": "ro.build.version.release",
            "API": "ro.build.version.sdk", "ABI": "ro.product.cpu.abi", "Build fingerprint": "ro.build.fingerprint",
            "Security patch": "ro.build.version.security_patch",
        }
        data["device"] = {name: adb("shell", "getprop", prop).strip() for name, prop in properties.items()}
        if (data["device"]["Manufacturer"].lower() != "motorola" or "moto g" not in data["device"]["Model"].lower()
                or "2025" not in data["device"]["Model"] or adb("shell", "getprop", "ro.kernel.qemu").strip() == "1"):
            raise RuntimeError("Explicit serial is not a physical Moto G (2025)")
        if adb("shell", "am", "get-current-user").strip() != "0":
            raise RuntimeError("This gate requires the primary Android user; no profile is guessed")
        memory = adb("shell", "cat", "/proc/meminfo")
        data["device"]["RAM (KiB)"] = int(re.search(r"MemTotal:\s+(\d+)", memory).group(1))
        storage = adb("shell", "df", "-k", "/data").strip().splitlines()[-1].split()
        data["device"]["Free /data storage (KiB)"] = int(storage[-3])
        data["device"]["Location enabled"] = adb("shell", "cmd", "location", "is-location-enabled").strip()
        if data["device"]["Location enabled"] != "true":
            raise RuntimeError("Enable Location on the unlocked Moto before running live GNSS QA")
        data["checks"]["Explicit physical target / metadata"] = "PASS"
        start = device_stamp()
        for edition, app in APPS.items():
            previous_permissions[app] = {permission: permission_state(app, permission) for permission in PERMISSIONS}
            apks = list((args.apk_root / edition / "debug").glob("*.apk"))
            if len(apks) != 1:
                raise RuntimeError(f"Expected one app APK for {edition}")
            data["apk_sha256"][edition] = sha256(apks[0])
            if "Success" not in adb("install", "-r", str(apks[0].resolve())):
                raise RuntimeError(f"{edition} installation did not prove success")
            listing = adb("shell", "pm", "list", "packages", "--user", "0", "-U", app)
            uid = re.search(rf"^package:{re.escape(app)} uid:(\d+)$", listing, re.MULTILINE)
            if not uid:
                raise RuntimeError(f"Could not bind log capture to {app}'s UID")
            log = args.artifact_dir / f"{edition}-logcat.txt"
            handle = log.open("wb", buffering=0)
            adb("logcat", "-d", f"--uid={uid.group(1)}", "-t", "1")
            process = subprocess.Popen([args.adb, "-s", args.serial, "logcat", "-v", "threadtime",
                                        f"--uid={uid.group(1)}", "-T", start], stdout=handle, stderr=subprocess.STDOUT)
            captures[edition] = (process, handle, log, uid.group(1))
            for permission in PERMISSIONS:
                adb("shell", "pm", "grant", app, permission)

        vault_report = args.artifact_dir / "android-vault-results.json"

        def vault_gate() -> None:
            output = run([sys.executable, str(ROOT / "tools/verify_android_vault.py"), "--serial", args.serial,
                          "--adb", args.adb, "--apk-root", str(args.apk_root), "--report", str(vault_report)], timeout=1200)
            (args.artifact_dir / "android-vault-output.txt").write_text(output, encoding="utf-8")
            gate = json.loads(vault_report.read_text(encoding="utf-8"))
            data["vault_evidence_sha256"] = sha256(vault_report)
            if gate["status"] != "passed":
                raise RuntimeError("Vault gate did not pass")
            for record in gate["editions"]:
                hardware = statuses(record["device_tests"])
                if hardware.get("hardwareSourceCommit") != data["source_commit"]:
                    raise RuntimeError("APK source commit does not match the checked-out source")
                data["editions"][record["edition"]] = {
                    "hardware": hardware, "write_pid": record["write_pid"], "read_pid": record["read_pid"],
                    "device_test_count": int(re.search(r"OK \((\d+) tests\)", record["device_tests"]).group(1))}

        step("Both-edition Android vault/spatial/sensor/restart gate and APK commit", vault_gate)
        for edition, app in APPS.items():
            data["editions"].setdefault(edition, {})
            record = data["editions"][edition]

            def live_probe(edition=edition, app=app, record=record) -> None:
                token = secrets.token_hex(16)
                adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
                output = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", "com.huntingdog.PhysicalTelemetryProbeTest",
                             "-e", "probeToken", token, f"{app}.test/androidx.test.runner.AndroidJUnitRunner")
                (args.artifact_dir / f"{edition}-physical-probe.txt").write_text(output, encoding="utf-8")
                record["physical"] = statuses(output)
                require_instrumentation(output)
                observed = record["physical"]
                if observed.get("physicalProbeToken") != token or observed.get("physicalSourceCommit") != data["source_commit"]:
                    raise RuntimeError("Missing positive live-probe token/source proof")
                if observed.get("physicalGnssVerified") != "true" or observed.get("physicalSensorsObserved") != "true":
                    raise RuntimeError("Live sensors/GNSS were not verified")
                if any(observed.get(key) != expected for key, expected in (
                    ("physicalAfterStopSensorCount", "0"), ("physicalAfterStopGpsActive", "false"), ("physicalAfterStopGnssActive", "false"))):
                    raise RuntimeError("Hardware listeners remained active after onStop")

            step(f"{edition}: fresh physical GNSS / live sensors / onStop", live_probe)
            hardware = record.get("hardware", {})
            data["checks"][f"{edition}: observed hardware-backed vault wrapping key"] = (
                "PASS" if hardware.get("hardwareVaultSecurityLevel") in ("TRUSTED_ENVIRONMENT", "STRONGBOX") else "FAIL")
            if data["checks"][f"{edition}: observed hardware-backed vault wrapping key"] == "FAIL":
                data["errors"].append(f"{edition}: actual wrapping-key security was not verified as TEE/StrongBox")

        screen_size = parse_wm_size(adb("shell", "wm", "size"))
        data["device"]["Screen size"] = f"{screen_size[0]}x{screen_size[1]}"
        ui_start = device_stamp()

        def dump_ui() -> tuple[str, list[dict[str, str]]]:
            remote = f"/sdcard/huntingdog-qa-{secrets.token_hex(8)}.xml"
            adb("shell", "uiautomator", "dump", remote)
            xml = adb("shell", "cat", remote)
            adb("shell", "rm", remote)
            return xml, parse_nodes(xml)

        for edition, app in APPS.items():
            for tab in ("map", "atlas", "survival", "vault", "settings"):
                for night in (0, 1):
                    def screenshot(edition=edition, app=app, tab=tab, night=night) -> None:
                        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
                        uri = f"huntingdog://verify/{tab}?night={night}"
                        launch = adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", uri, "-p", app)
                        if "Error:" in launch:
                            raise RuntimeError("Deep link could not launch the requested edition")
                        # HD-26: wait for the requested screen, then assert its
                        # own controls. Unlock the Moto if keyguard is showing.
                        deadline, last_error, xml, nodes = time.monotonic() + 20, None, "", []
                        while time.monotonic() < deadline:
                            try:
                                xml, nodes = dump_ui()
                                require_screen(nodes, tab, night, app)
                                break
                            except RuntimeError as failure:
                                last_error = failure
                                time.sleep(0.5)
                        else:
                            raise RuntimeError(
                                f"Requested screen never became verifiable: {last_error}. "
                                "Unlock the Moto and the app if either keyguard is showing."
                            )
                        png = subprocess.run([args.adb, "-s", args.serial, "exec-out", "screencap", "-p"],
                                             stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=60, check=True).stdout
                        evidence = require_png_evidence(png, screen_size)
                        name = f"{edition}-{tab}-night{night}"
                        (args.artifact_dir / f"{name}.png").write_bytes(png)
                        (args.artifact_dir / f"{name}.xml").write_text(xml, encoding="utf-8")
                        data["screenshots"].append({
                            "edition": edition, "tab": tab, "night": night,
                            "width": evidence["width"], "height": evidence["height"],
                            "sha256": hashlib.sha256(png).hexdigest()
                        })
                        if tab == "settings":
                            # HD-26: prove the screen can be left again through
                            # its own Back to app action.
                            trigger = [node for node in nodes if node.get("content-desc") == "Back to app"]
                            if not trigger:
                                raise RuntimeError("Back to app was not found in the Settings hierarchy")
                            x, y = node_center(trigger[0])
                            adb("shell", "input", "tap", str(x), str(y))
                            deadline = time.monotonic() + 10
                            while time.monotonic() < deadline:
                                _, after = dump_ui()
                                if not any(node.get("text") == "All settings" for node in after) and any(
                                        node.get("text", "").startswith("Hunting Dog • ") for node in after):
                                    return
                                time.sleep(0.5)
                            raise RuntimeError("Back to app did not return to the tab screen")
                    step(f"{edition}: {tab} night={night} deep link / controls / PNG", screenshot)
    except Exception as failure:
        data["errors"].append(str(failure))
        data["checks"]["Gate prerequisites"] = "FAIL"
    finally:
        for edition, (process, handle, log, uid) in captures.items():
            try:
                snapshot = adb("logcat", "-d", "-v", "threadtime", f"--uid={uid}", "-T", ui_start or "1")
                (args.artifact_dir / f"{edition}-logcat-final.txt").write_text(snapshot, encoding="utf-8")
            except Exception as failure:
                data["errors"].append(f"{edition}: final logcat read failed: {failure}")
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=10)
            handle.close()
            text = log.read_text(encoding="utf-8", errors="replace")
            lines = text.splitlines()
            fatal = [line for line in lines if re.search(r"FATAL EXCEPTION|UnsatisfiedLinkError|Fatal signal \d+", line)]
            sql = [line for line in lines if re.search(r"\s[EF]\s+.*(?:sqlcipher|sqlite)", line, re.IGNORECASE)]
            ui_sql = [line for line in sql if ui_start and line[:18] >= ui_start]
            record = data["editions"].setdefault(edition, {})
            record["logs"] = {"fatal_count": len(fatal), "test_sql_error_lines": len(sql) - len(ui_sql),
                              "ui_sql_error_lines": len(ui_sql), "sha256": sha256(log)}
            good = not fatal and not ui_sql and "TestRunner" in text
            data["checks"][f"{edition}: UID-scoped fatal/native and normal-UI SQL log scan"] = "PASS" if good else "FAIL"
            if not good:
                data["errors"].append(f"{edition}: log scan failed or instrumentation log coverage was missing")
        for app, original in previous_permissions.items():
            try:
                adb("shell", "am", "force-stop", app)
                for permission in reversed(PERMISSIONS):
                    if not original[permission] and permission_state(app, permission):
                        adb("shell", "pm", "revoke", app, permission)
            except Exception as failure:
                data["errors"].append(f"Permission cleanup for {app}: {failure}")
        if not data["errors"] and data["checks"] and all(value == "PASS" for value in data["checks"].values()) and len(data["screenshots"]) == 20:
            data["status"] = "PASSED"
        (args.artifact_dir / "physical-results.json").write_text(json.dumps(data, indent=2), encoding="utf-8")
        args.report.parent.mkdir(parents=True, exist_ok=True)
        if args.report.is_file():
            shutil.copy2(args.report, args.artifact_dir / "previous-device-report.md")
        args.report.write_text(markdown(data), encoding="utf-8")
    print(json.dumps({"status": data["status"], "source_commit": data["source_commit"],
                      "screenshots": len(data["screenshots"]), "errors": data["errors"]}, indent=2))
    if data["status"] != "PASSED":
        raise SystemExit(1)


if __name__ == "__main__":
    main()
