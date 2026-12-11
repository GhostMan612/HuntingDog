# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Install ephemeral-signed minified release APKs and prove they run.

Expects a directory containing ``<edition>-release-signed.apk`` for both
editions. Launches each release app, navigates all four bottom tabs and
the Settings sidebar drawer through the real UI, and fails on
crash/linkage markers in the app-scoped logcat.
Instrumentation APKs cannot run against obfuscated release dex (their
class references use pre-R8 names), so this gate drives the shipped UI
instead: tab composition exercises the ViewModel init paths (Room
generated implementations, SQLCipher native load, atlas queries, persona
and map-pack storage) and MapLibre GL surface creation on the Map tab.
"""

import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

EDITIONS = {"free": "com.huntingdog", "pro": "com.huntingdog.pro"}
TABS = ("Map", "Atlas", "Survival", "Vault")
CRASH_MARKERS = (
    "FATAL EXCEPTION",
    "ClassNotFoundException",
    "NoSuchMethodError",
    "NoSuchFieldError",
    "UnsatisfiedLinkError",
    "VerifyError",
    "NoClassDefFoundError",
)


def find_crash_markers(lines):
    return [line for line in lines if any(marker in line for marker in CRASH_MARKERS)]


def release_apk_path(signed_dir, edition):
    path = Path(signed_dir) / f"{edition}-release-signed.apk"
    if not path.is_file():
        raise RuntimeError(f"Missing signed release APK: {path}")
    return path


def find_tap_point(xml_text, exact_text):
    tree = ET.fromstring(xml_text)
    for node in tree.iter("node"):
        if node.get("text") == exact_text:
            bounds = node.get("bounds") or ""
            match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
            if match:
                x1, y1, x2, y2 = (int(group) for group in match.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2
            return None
    return None


def find_desc_tap_point(xml_text, exact_desc):
    tree = ET.fromstring(xml_text)
    for node in tree.iter("node"):
        if node.get("content-desc") == exact_desc:
            bounds = node.get("bounds") or ""
            match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
            if match:
                x1, y1, x2, y2 = (int(group) for group in match.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2
            return None
    return None


def has_text(xml_text, exact_text):
    return any(node.get("text") == exact_text for node in ET.fromstring(xml_text).iter("node"))


def has_heading(xml_text, tab):
    heading = f"Hunting Dog • {tab}"
    return any(node.get("text") == heading for node in ET.fromstring(xml_text).iter("node"))


def run_adb(adb, serial, *command, timeout=300):
    result = subprocess.run(
        [adb, "-s", serial, *command],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )
    if result.returncode:
        raise RuntimeError(f"adb {' '.join(command[:2])} failed: {result.stdout[-500:]}")
    return result.stdout


def pid_of(adb, serial, package):
    output = run_adb(adb, serial, "shell", "pidof", package, timeout=60)
    return output.strip().split()[0] if output.strip() else ""


def dump_ui(adb, serial):
    remote = "/sdcard/huntingdog-release-smoke.xml"
    run_adb(adb, serial, "shell", "uiautomator", "dump", remote, timeout=120)
    xml_text = run_adb(adb, serial, "shell", "cat", remote, timeout=120)
    run_adb(adb, serial, "shell", "rm", remote, timeout=60)
    return xml_text


def describe_ui(xml_text):
    """Compact one-line summary of the visible texts + content-descs.

    Printed into the failure message so a failed drawer check shows what
    was actually on screen (drawer open but title missing? wrong screen?
    process dead?) instead of only the missing marker.
    """
    texts = []
    descs = []
    for node in ET.fromstring(xml_text).iter("node"):
        text = node.get("text") or ""
        desc = node.get("content-desc") or ""
        if text:
            texts.append(text)
        if desc:
            # Bounds included: the tap point is the node's center, so a
            # failed drawer check needs to show WHERE the logo is.
            descs.append(f"{desc}@{node.get('bounds') or '?'}")
    return f"texts={texts[:25]} descs={descs[:25]}"


def wait_for_text(adb, serial, text, timeout_s=15):
    """Poll the UI until `text` appears; returns (found, last_xml)."""
    deadline = time.monotonic() + timeout_s
    last_xml = ""
    while True:
        last_xml = dump_ui(adb, serial)
        if has_text(last_xml, text):
            return True, last_xml
        if time.monotonic() >= deadline:
            return False, last_xml
        time.sleep(1)


def wait_for_text_gone(adb, serial, text, timeout_s=10):
    """Poll the UI until `text` disappears; returns (gone, last_xml)."""
    deadline = time.monotonic() + timeout_s
    last_xml = ""
    while True:
        last_xml = dump_ui(adb, serial)
        if not has_text(last_xml, text):
            return True, last_xml
        if time.monotonic() >= deadline:
            return False, last_xml
        time.sleep(1)


def smoke_edition(adb, serial, signed_dir, edition, uninstall_first=False):
    package = EDITIONS[edition]
    apk = release_apk_path(signed_dir, edition)
    if uninstall_first:
        subprocess.run(
            [adb, "-s", serial, "uninstall", package],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=120,
        )
    output = run_adb(adb, serial, "install", "-r", str(apk.resolve()))
    if "Success" not in output:
        raise RuntimeError(f"{edition}: install did not prove success: {output[-200:]}")
    run_adb(adb, serial, "logcat", "-c", timeout=60)
    launch = run_adb(
        adb, serial, "shell", "am", "start", "-W", "-n", f"{package}/com.huntingdog.MainActivity", timeout=120
    )
    if "Error" in launch or "Status: ok" not in launch:
        raise RuntimeError(f"{edition}: release launch failed: {launch[-300:]}")
    time.sleep(3)
    pid = pid_of(adb, serial, package)
    if not pid:
        raise RuntimeError(f"{edition}: release process is not running after launch")
    for tab in TABS:
        point = find_tap_point(dump_ui(adb, serial), tab)
        if point is None:
            raise RuntimeError(f"{edition}: tab '{tab}' not found in UI hierarchy")
        run_adb(adb, serial, "shell", "input", "tap", str(point[0]), str(point[1]), timeout=60)
        time.sleep(2)
        if not has_heading(dump_ui(adb, serial), tab):
            raise RuntimeError(f"{edition}: tab '{tab}' heading not shown after navigation")
        if not pid_of(adb, serial, package):
            raise RuntimeError(f"{edition}: release process died on tab '{tab}'")
    point = find_desc_tap_point(dump_ui(adb, serial), "Open Settings")
    if point is None:
        raise RuntimeError(f"{edition}: settings drawer trigger not found in UI hierarchy")
    print(f"{edition}: tapping Open Settings at {point}")
    run_adb(adb, serial, "shell", "input", "tap", str(point[0]), str(point[1]), timeout=60)
    # Poll instead of a single sleep+dump: the drawer slides in over an
    # AnimatedVisibility transition and the emulator is slow, so one sample
    # can miss it. On failure the visible UI is printed, so the log shows
    # what was actually on screen.
    # WO-014 rebase (#35, 8 Dec 2026): the drawer is per-tab now, titled
    # "Settings • {tab}" — the bare "Settings" marker no longer matches.
    # The gate visits the tabs in order and opens the drawer from Vault,
    # so the marker is the Vault title, exact-matched. It appears only
    # while the drawer is open.
    found, drawer_xml = wait_for_text(adb, serial, "Settings • Vault", timeout_s=15)
    if not found:
        raise RuntimeError(
            f"{edition}: settings drawer content not shown after opening; "
            f"on screen: {describe_ui(drawer_xml)}"
        )
    point = find_desc_tap_point(drawer_xml, "Close Settings")
    if point is None:
        raise RuntimeError(
            f"{edition}: settings drawer close button not found in UI hierarchy; "
            f"on screen: {describe_ui(drawer_xml)}"
        )
    run_adb(adb, serial, "shell", "input", "tap", str(point[0]), str(point[1]), timeout=60)
    gone, after_xml = wait_for_text_gone(adb, serial, "Settings • Vault", timeout_s=10)
    if not gone:
        raise RuntimeError(
            f"{edition}: settings drawer did not close cleanly; "
            f"on screen: {describe_ui(after_xml)}"
        )
    if not pid_of(adb, serial, package):
        raise RuntimeError(f"{edition}: release process died on settings drawer")
    pid_after = pid_of(adb, serial, package)
    logcat = run_adb(adb, serial, "logcat", "-d", f"--pid={pid_after}", "-t", "3000", timeout=120)
    crashes = find_crash_markers(logcat.splitlines())
    if crashes:
        raise RuntimeError(f"{edition}: crash/linkage markers in release logcat: {crashes[:5]}")
    print(f"{edition}: minified release launch + all-tab smoke passed (pid {pid_after})")


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--signed-dir", required=True, type=Path)
    parser.add_argument("--uninstall-first", action="store_true")
    args = parser.parse_args(argv)
    for edition in EDITIONS:
        smoke_edition(args.adb, args.serial, args.signed_dir, edition, args.uninstall_first)
    print("Minified release runtime verification passed for both editions")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
