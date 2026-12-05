# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Push a locally supplied GGUF to the Moto G (2025), run the native
benchmark instrumentation test, and record verified measurements in
docs/AI_BENCHMARK_MOTO_G_2025.md. The model file is never committed."""

import argparse
import datetime as dt
import hashlib
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LLAMA_TAG = "b8999"
LLAMA_COMMIT = "b97ebdc98f6053604a19d861c08d8087601b96e0"
SECTION_START = "<!-- WO-010-BENCHMARK:START -->"
SECTION_END = "<!-- WO-010-BENCHMARK:END -->"
REQUIRED_KEYS = (
    "benchmarkColdLoadMs",
    "benchmarkPrefixTokens",
    "benchmarkColdPrefixMs",
    "benchmarkWarmPrefillMs",
    "benchmarkApplyReencodeMs",
    "benchmarkDecodeTokPerSec",
    "benchmarkPeakPssKb",
    "benchmarkPeakRssKb",
    "benchmarkPostUnloadPssKb",
    "benchmarkSourceCommit",
)


def parse_statuses(output):
    return {
        key: value.strip()
        for key, value in re.findall(r"^INSTRUMENTATION_STATUS: (benchmark\w+)=(.*)$", output, re.MULTILINE)
    }


def parse_total_pss_kb(meminfo_output):
    match = re.search(r"TOTAL PSS:\s*(\d+)", meminfo_output, re.IGNORECASE)
    return int(match.group(1)) if match else -1


def llama_pin_tag(cmake_text):
    match = re.search(r"GIT_TAG\s+(\S+)", cmake_text)
    return match.group(1) if match else None


def replace_benchmark_section(markdown_text, section):
    block = f"{SECTION_START}\n{section}{SECTION_END}"
    if SECTION_START in markdown_text and SECTION_END in markdown_text:
        before, rest = markdown_text.split(SECTION_START, 1)
        _, after = rest.split(SECTION_END, 1)
        return f"{before}{block}{after}"
    separator = "" if markdown_text.endswith("\n") else "\n"
    return f"{markdown_text}{separator}\n{block}\n"


def default_adb():
    candidates = []
    env_home = os.environ.get("ANDROID_HOME")
    if env_home:
        candidates.append(Path(env_home) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"))
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        candidates.append(
            Path(local_app_data) / "Android" / "Sdk" / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        )
    for candidate in candidates:
        if candidate.is_file():
            return str(candidate)
    return "adb"


def file_sha256(path):
    with Path(path).open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def run(command, timeout=300):
    result = subprocess.run(
        command, cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, encoding="utf-8", errors="replace", timeout=timeout,
    )
    if result.returncode:
        raise RuntimeError(f"command failed ({command[0]}): {result.stdout[-500:]}")
    return result.stdout


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--model-path", required=True, type=Path)
    parser.add_argument("--sha256", default=None)
    parser.add_argument("--adb", default=None)
    parser.add_argument("--apk-root", type=Path, default=ROOT / "app/build/outputs/apk")
    parser.add_argument("--report", type=Path, default=ROOT / "docs/AI_BENCHMARK_MOTO_G_2025.md")
    args = parser.parse_args(argv)

    model_path = args.model_path.resolve()
    if not model_path.is_file():
        raise RuntimeError(f"model file not found: {model_path}")
    digest = file_sha256(model_path)
    if args.sha256 and digest.lower() != args.sha256.lower():
        raise RuntimeError(f"model SHA-256 mismatch: computed {digest}, expected {args.sha256.lower()}")
    cmake_text = (ROOT / "app/src/main/cpp/CMakeLists.txt").read_text(encoding="utf-8")
    if llama_pin_tag(cmake_text) != LLAMA_TAG:
        raise RuntimeError(f"CMake llama.cpp pin drifted from expected tag {LLAMA_TAG}")
    if "-O3" not in cmake_text or "-DNDEBUG" not in cmake_text:
        raise RuntimeError("CMake native optimization flags missing")

    adb = args.adb or default_adb()

    def adb_run(*command, timeout=300):
        return run([adb, "-s", args.serial, *command], timeout=timeout)

    if adb_run("get-state").strip() != "device":
        raise RuntimeError("explicit device is not available")
    model_name = adb_run("shell", "getprop", "ro.product.model").strip()
    if "moto g" not in model_name.lower() or "2025" not in model_name:
        raise RuntimeError(f"explicit serial is not a Moto G (2025): {model_name}")
    device_api = adb_run("shell", "getprop", "ro.build.version.sdk").strip()
    device_abi = adb_run("shell", "getprop", "ro.product.cpu.abi").strip()
    source_commit = run(["git", "rev-parse", "HEAD"]).strip()

    app_apk = args.apk_root / "free" / "debug" / "app-free-debug.apk"
    test_apk = args.apk_root / "androidTest" / "free" / "debug" / "app-free-debug-androidTest.apk"
    for apk in (app_apk, test_apk):
        if not apk.is_file():
            raise RuntimeError(f"missing built APK (build first): {apk}")
        output = adb_run("install", "-r", str(apk.resolve()))
        if "Success" not in output:
            raise RuntimeError(f"install did not prove success: {apk.name}")

    remote_dir = "/sdcard/Android/data/com.huntingdog/files"
    adb_run("shell", "mkdir", "-p", remote_dir)
    remote_model = f"{remote_dir}/bench-model.gguf"
    push_output = run([adb, "-s", args.serial, "push", str(model_path), remote_model], timeout=1800)
    if "pushed" not in push_output and "bytes" not in push_output:
        raise RuntimeError(f"model push did not prove success: {push_output[-300:]}")
    remote_size = adb_run("shell", "stat", "-c", "%s", remote_model).strip().splitlines()[-1].strip()
    if int(remote_size) != model_path.stat().st_size:
        raise RuntimeError(f"pushed model size mismatch: remote {remote_size} vs local {model_path.stat().st_size}")

    adb_run("shell", "am", "start", "-W", "-n", "com.huntingdog/com.huntingdog.MainActivity", timeout=120)
    time.sleep(3)
    baseline_pss = parse_total_pss_kb(adb_run("shell", "dumpsys", "meminfo", "com.huntingdog", timeout=120))

    output = adb_run(
        "shell", "am", "instrument", "-w", "-r",
        "-e", "class", "com.huntingdog.LlamaBenchmarkDeviceTest",
        "com.huntingdog.test/androidx.test.runner.AndroidJUnitRunner",
        timeout=1200,
    )
    statuses = parse_statuses(output)
    missing = [key for key in REQUIRED_KEYS if key not in statuses]
    if missing:
        raise RuntimeError(f"benchmark statuses missing {missing}; output tail: {output[-800:]}")
    if statuses["benchmarkSourceCommit"] != source_commit:
        raise RuntimeError(
            f"benchmark APK source {statuses['benchmarkSourceCommit']} != HEAD {source_commit}; rebuild first"
        )
    warm_values = [int(value) for value in statuses["benchmarkWarmPrefillMs"].split(",") if value.strip()]
    if len(warm_values) < 3:
        raise RuntimeError(f"expected at least 3 warm prefills, got {warm_values}")
    warm_max = max(warm_values)
    target_met = warm_max <= 500
    after_pss = parse_total_pss_kb(adb_run("shell", "dumpsys", "meminfo", "com.huntingdog", timeout=120))

    section_lines = [
        "## WO-010 native llama.cpp benchmark (Moto G 2025)",
        "",
        f"- Capture timestamp (UTC): `{dt.datetime.now(dt.timezone.utc).isoformat()}`",
        f"- Tested source commit: `{source_commit}` (embedded APK source verified against instrumentation)",
        f"- Device: `{model_name}` · API {device_api} · {device_abi} · serial `{args.serial}`",
        f"- llama.cpp pin: tag `{LLAMA_TAG}` = commit `{LLAMA_COMMIT}` (CMake FetchContent, CPU-only, `-O3 -DNDEBUG` forced for all variants)",
        f"- Model file: `{model_path.name}` · {model_path.stat().st_size} bytes · SHA-256 `{digest}` (locally supplied, never committed)",
        f"- Context: 1024 tokens, batch 512, threads clamped 1..4 (device cores), greedy sampling, raw completion (no chat template)",
        f"- Cold load: {statuses['benchmarkColdLoadMs']} ms",
        f"- Cold static-prefix prefill: {statuses['benchmarkColdPrefixMs']} ms ({statuses['benchmarkPrefixTokens']} exact GGUF tokens)",
        f"- Warm follow-up prefills (prefix reused): {', '.join(str(v) + ' ms' for v in warm_values)}",
        f"- Warm prefill target <= 500 ms: **{'MET' if target_met else 'NOT MET'}** (max {warm_max} ms)",
        f"- Buffered persona Apply re-encode (no reload): {statuses['benchmarkApplyReencodeMs']} ms",
        f"- Decode throughput (timed completion): {statuses['benchmarkDecodeTokPerSec']} tok/s",
        f"- Peak PSS (in-test, loaded): {statuses['benchmarkPeakPssKb']} KiB · Peak RSS VmHWM: {statuses['benchmarkPeakRssKb']} KiB",
        f"- PSS after unload (in-test): {statuses['benchmarkPostUnloadPssKb']} KiB · dumpsys PSS baseline/after: {baseline_pss} / {after_pss} KiB (-1 = unparsable)",
        f"- Generated text across warm replies: {statuses.get('benchmarkGeneratedChars', '?')} chars",
        "- Timings are device CLOCK_MONOTONIC measurements from the native bridge and instrumentation wall clock; no fixture timings are substituted.",
        "",
    ]
    section = "\n".join(section_lines)
    report_text = args.report.read_text(encoding="utf-8") if args.report.is_file() else "# AI Benchmark — Moto G (2025)\n"
    args.report.write_text(replace_benchmark_section(report_text, section), encoding="utf-8")
    print(section)
    print(f"Benchmark record written to {args.report}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
