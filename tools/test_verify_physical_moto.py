# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Evidence-parser tests; no ADB calls or device-report files are produced."""

import contextlib
import io
import tempfile
from pathlib import Path
from unittest import TestCase, main as unittest_main
from unittest.mock import patch

from verify_physical_moto import main, markdown, require_instrumentation, statuses, validate_qa_paths


class PhysicalEvidenceTest(TestCase):
    def test_serial_is_mandatory_before_any_device_action(self):
        with patch("sys.argv", ["verify_physical_moto.py"]), contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as result:
                main()
        self.assertEqual(2, result.exception.code)

    def test_windows_bundle_output_is_normalized(self):
        self.assertEqual({"hardwareVaultSecurityLevel": "TRUSTED_ENVIRONMENT", "physicalGnssVerified": "true"},
                         statuses("INSTRUMENTATION_STATUS: hardwareVaultSecurityLevel=TRUSTED_ENVIRONMENT\r\n"
                                  "INSTRUMENTATION_STATUS: physicalGnssVerified=true\r\n"))

    def test_skipped_failed_and_empty_instrumentation_are_rejected(self):
        for output in ("OK (0 tests)", "OK (1 test)\nINSTRUMENTATION_STATUS_CODE: -3",
                       "OK (1 test)\nINSTRUMENTATION_STATUS_CODE: -4", "INSTRUMENTATION_FAILED",
                       "OK (1 test)\nProcess crashed", "FAILURES!!!"):
            with self.subTest(output=output), self.assertRaises(RuntimeError):
                require_instrumentation(output)

    def test_positive_test_output_is_required(self):
        require_instrumentation("INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1")

    def test_qa_paths_must_stay_inside_checkout(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            validate_qa_paths(root / "artifacts" / "qa", root / "docs" / "report.md", root)
            with self.assertRaises(RuntimeError):
                validate_qa_paths(root / "artifacts" / "qa", Path(temporary).parent / "outside.md", root)

    def test_report_never_turns_a_tee_observation_into_strongbox(self):
        report = markdown({"status": "PASSED", "source_commit": "a" * 40, "timestamp_utc": "fixture",
                           "serial": "unit-test-fixture", "checks": {"Fixture": "PASS"}, "device": {},
                           "editions": {"free": {"hardware": {"hardwareVaultSecurityLevel": "TRUSTED_ENVIRONMENT",
                                                               "hardwareStrongBoxProbe": "NOT_ADVERTISED"}}}})
        self.assertIn("`hardwareVaultSecurityLevel`: `TRUSTED_ENVIRONMENT`", report)
        self.assertIn("WO-005 remains on hold", report)
        self.assertIn("may be committed separately", report)
        self.assertNotIn("`hardwareVaultSecurityLevel`: `STRONGBOX`", report)


if __name__ == "__main__":
    unittest_main()
