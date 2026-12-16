# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Require real, non-skipped JVM coverage in both editions; preserve counts for audit."""

import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET

# T4-F7 (Plan G ratchet): the floor must sit just under the real suite, never
# at a fraction of it. The suite runs ~1,500 cases per edition; 1,400 leaves
# headroom for legitimate removals. If the suite legitimately shrinks below
# this, lower it deliberately in the same PR - do not let the gate go slack.
MIN_TESTS_PER_EDITION = 1400

# Capability suites that must exist in every edition. Removing one of these
# scenarios fails the gate even when the raw total stays high (field audit
# HD-46): a build that compiles is not proof that the interaction is covered.
REQUIRED_SUITES = frozenset(
    {
        # WO-003 core
        "com.huntingdog.core.map.WindConeGeometryTest",
        "com.huntingdog.core.map.TrapCheckStatusTest",
        "com.huntingdog.core.map.OfflineMapPackManagerTest",
        "com.huntingdog.data.map.SpatialExchangeCodecTest",
        "com.huntingdog.core.sensors.SolunarCalculatorTest",
        "com.huntingdog.core.sensors.BarometerTrendAnalyzerTest",
        # Location loss / freshness
        "com.huntingdog.core.sensors.FixFreshnessTest",
        "com.huntingdog.core.sensors.FieldSensorObservationFreshnessTest",
        # Offline re-entry
        "com.huntingdog.ui.map.MapLayerPreferencesTest",
        # Encrypted transfer
        "com.huntingdog.data.VaultRepositoryTest",
        # Durable recording
        "com.huntingdog.core.sensors.RecorderSessionCoordinatorTest",
        # Recording automation consent gate (HD-27)
        "com.huntingdog.core.sensors.RecordingAutomationConsentTest",
        # Billing next-step precedence
        "com.huntingdog.ui.billing.BillingSectionTest",
    }
)


def check_edition(edition: str, counts: dict) -> None:
    """Raise when one edition misses a required suite or the coverage ratchet."""
    missing = REQUIRED_SUITES - set(counts["suites"])
    if missing:
        raise RuntimeError(f"{edition}: missing required test suites: {sorted(missing)}")
    if counts["tests"] < MIN_TESTS_PER_EDITION or any(
        counts[key] for key in ("failures", "errors", "skipped")
    ):
        raise RuntimeError(
            f"{edition}: JVM gate requires >={MIN_TESTS_PER_EDITION} tests with no "
            f"failures/errors/skips, got {counts}"
        )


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
        check_edition(edition, counts)


if __name__ == "__main__":
    main()
