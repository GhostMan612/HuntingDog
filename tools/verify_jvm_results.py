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
        if counts["tests"] < 200 or any(counts[key] for key in ("failures", "errors", "skipped")):
            raise RuntimeError(f"{edition}: JVM gate requires >=200 tests with no failures/errors/skips")


if __name__ == "__main__":
    main()
