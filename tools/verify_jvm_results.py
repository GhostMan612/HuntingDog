# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Require real, non-skipped JVM coverage in both editions; preserve counts for audit."""

import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--results", type=Path, default=Path("app/build/test-results"))
    parser.add_argument("--report", type=Path, default=Path("artifacts/jvm-results.json"))
    args = parser.parse_args()
    summary = {}
    for edition in ("free", "pro"):
        task = f"test{edition.title()}DebugUnitTest"
        reports = sorted((args.results / task).glob("TEST-*.xml"))
        if not reports:
            raise RuntimeError(f"No JVM reports for {task}")
        suites = [ET.parse(path).getroot().attrib for path in reports]
        counts = {
            field: sum(int(suite.get(field, 0)) for suite in suites)
            for field in ("tests", "failures", "errors", "skipped")
        }
        counts["suites"] = [suite["name"] for suite in suites]
        summary[edition] = counts
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2))
    for edition, counts in summary.items():
        required = {
            "com.huntingdog.core.map.WindConeGeometryTest",
            "com.huntingdog.core.map.TrapCheckStatusTest",
            "com.huntingdog.core.map.OfflineMapPackManagerTest",
            "com.huntingdog.data.map.SpatialExchangeCodecTest",
            "com.huntingdog.core.sensors.SolunarCalculatorTest",
            "com.huntingdog.core.sensors.BarometerTrendAnalyzerTest",
        }
        if not required.issubset(counts["suites"]):
            raise RuntimeError(f"{edition}: missing WO-003 test suites")
        # T4-F7 (Plan G ratchet, 8 Dec 2026): the floor was 200 while the suite
        # ran 656 (free) / 655 (pro) tests — a tripwire at ~30% of the suite,
        # not a ratchet. The floor is now 600, below the current counts with
        # headroom for legitimate test removals. If the suite legitimately
        # shrinks below 600, lower the floor deliberately in the same PR —
        # do not silently let the gate go slack again.
        if counts["tests"] < 600 or any(counts[key] for key in ("failures", "errors", "skipped")):
            raise RuntimeError(f"{edition}: JVM gate requires >=600 tests with no failures/errors/skips")


if __name__ == "__main__":
    main()
