# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Tests for the android-vault gate: crash classification, retry policy, logcat capture.

The sample outputs are shaped on real CI logs (runs #78, #84, #87, #89):
a passing run, a test failure, an assumption violation, and a process crash.
"""

import contextlib
import io
import os
import re
import stat
import tempfile
import unittest
from pathlib import Path

from verify_android_vault import (
    OUTCOME_ASSUMPTION_VIOLATION,
    OUTCOME_INCOMPLETE,
    OUTCOME_PROCESS_CRASH,
    OUTCOME_SUCCESS,
    OUTCOME_TEST_FAILURE,
    classify_instrumentation_output,
    dump_crash_logcat,
    select_crash_logcat_lines,
    should_retry_instrumentation,
)

PASS_OUTPUT = """INSTRUMENTATION_STATUS: test=meshSecretOutboundRejectedAndReceivedPinsStayEncrypted
INSTRUMENTATION_STATUS_CODE: 0
INSTRUMENTATION_STATUS: test=meshDiscoveryCleanupOnActivityStop
INSTRUMENTATION_STATUS_CODE: 0
OK (47 tests)
INSTRUMENTATION_CODE: -1
"""

# Run #89 shape: one test failure, run otherwise completes.
FAILURE_OUTPUT = """INSTRUMENTATION_STATUS: test=qrScannerDecodesRenderedTrustCardAndPairs
INSTRUMENTATION_STATUS_CODE: -2
INSTRUMENTATION_STATUS: stack=org.junit.ComparisonFailure: expected:<HDTRUST1.pmF2...> but was:<01777079>
FAILURES!!!
Tests run: 47,  Failures: 1,  Errors: 0,  Skipped: 0
INSTRUMENTATION_CODE: -1
"""

# Run #78 shape: every test passes, but one test reports an assumption
# violation (-4) mid-run.
ASSUMPTION_OUTPUT = """INSTRUMENTATION_STATUS: test=wifiBindFailureIsSurfacedAndBearerStaysInactive
INSTRUMENTATION_STATUS_CODE: -4
INSTRUMENTATION_STATUS: test=meshSecretOutboundRejectedAndReceivedPinsStayEncrypted
INSTRUMENTATION_STATUS_CODE: 0
OK (48 tests)
INSTRUMENTATION_CODE: -1
"""

# Run #87 shape: the process dies mid-run, no summary line.
CRASH_OUTPUT = """INSTRUMENTATION_STATUS: test=meshSecretOutboundRejectedAndReceivedPinsStayEncrypted
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_RESULT: shortMsg=Process crashed.
INSTRUMENTATION_CODE: 0
"""

# A crash with no "Process crashed" marker: the runner died before printing
# a summary, leaving only the bare final code.
CRASH_CODE_ONLY_OUTPUT = """INSTRUMENTATION_STATUS: test=meshDiscoveryCleanupOnActivityStop
INSTRUMENTATION_STATUS_CODE: 1
INSTRUMENTATION_CODE: 0
"""


def old_gate_fails(output, minimum_tests=1):
    """The pre-retry gate condition, copied verbatim, for equivalence checks."""
    match = re.search(r"OK \((\d+) tests?\)", output)
    return (
        not match
        or int(match.group(1)) < minimum_tests
        or re.search(r"INSTRUMENTATION_STATUS_CODE: -[1-4]\b", output) is not None
        or any(marker in output for marker in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed"))
    )


class ClassifyInstrumentationOutputTest(unittest.TestCase):
    def test_passing_run_is_success(self):
        self.assertEqual(OUTCOME_SUCCESS, classify_instrumentation_output(PASS_OUTPUT, 35))

    def test_minimum_tests_boundary(self):
        self.assertEqual(OUTCOME_SUCCESS, classify_instrumentation_output("OK (35 tests)\n", 35))
        self.assertEqual(OUTCOME_INCOMPLETE, classify_instrumentation_output("OK (34 tests)\n", 35))

    def test_empty_output_is_incomplete(self):
        self.assertEqual(OUTCOME_INCOMPLETE, classify_instrumentation_output(""))

    def test_failure_summary_is_test_failure(self):
        self.assertEqual(OUTCOME_TEST_FAILURE, classify_instrumentation_output(FAILURE_OUTPUT))

    def test_instrumentation_failed_marker_is_test_failure(self):
        self.assertEqual(OUTCOME_TEST_FAILURE, classify_instrumentation_output("INSTRUMENTATION_FAILED: boom\n"))

    def test_negative_status_codes_1_2_3_are_test_failures(self):
        for code in ("-1", "-2", "-3"):
            output = f"INSTRUMENTATION_STATUS_CODE: {code}\nOK (47 tests)\n"
            self.assertEqual(OUTCOME_TEST_FAILURE, classify_instrumentation_output(output), code)

    # Plan A (#24) reconciliation, this branch only: a -4 assumption
    # violation is tolerated — the run passes (see classify_instrumentation_output).
    # Main's (#29) behaviour is OUTCOME_ASSUMPTION_VIOLATION here; this test
    # pins the branch deviation, not main.
    def test_assumption_violation_with_ok_is_tolerated_on_plan_a(self):
        self.assertEqual(OUTCOME_SUCCESS, classify_instrumentation_output(ASSUMPTION_OUTPUT))

    def test_process_crash_marker_is_crash(self):
        self.assertEqual(OUTCOME_PROCESS_CRASH, classify_instrumentation_output(CRASH_OUTPUT))

    def test_bare_code_zero_without_ok_is_crash(self):
        self.assertEqual(OUTCOME_PROCESS_CRASH, classify_instrumentation_output(CRASH_CODE_ONLY_OUTPUT))

    def test_ok_with_bare_code_zero_is_success(self):
        # A final code 0 only counts as a crash when there is no OK line;
        # a run that printed OK proved its tests.
        output = PASS_OUTPUT + "INSTRUMENTATION_CODE: 0\n"
        self.assertEqual(OUTCOME_SUCCESS, classify_instrumentation_output(output))

    def test_crash_marker_dominates_ok(self):
        # If the process died, the run is a crash even if an OK line is present.
        output = PASS_OUTPUT + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n"
        self.assertEqual(OUTCOME_PROCESS_CRASH, classify_instrumentation_output(output))

    def test_pass_fail_matches_old_gate_for_every_sample(self):
        # The retry change must not alter pass/fail for any non-crash shape:
        # success exactly when the old gate would have passed.
        # ASSUMPTION_OUTPUT is deliberately excluded: Plan A (#24) tolerates
        # -4 on this branch, so the new gate passes where the old gate failed.
        # That deviation is pinned by
        # test_assumption_violation_with_ok_is_tolerated_on_plan_a above.
        samples = [
            PASS_OUTPUT,
            "OK (35 tests)\n",
            "OK (34 tests)\n",
            "",
            FAILURE_OUTPUT,
            "INSTRUMENTATION_FAILED: boom\n",
            "INSTRUMENTATION_STATUS_CODE: -2\nOK (47 tests)\n",
            CRASH_OUTPUT,
            CRASH_CODE_ONLY_OUTPUT,
            PASS_OUTPUT + "INSTRUMENTATION_CODE: 0\n",
        ]
        for output in samples:
            with self.subTest(output=output[:60]):
                old_passes = not old_gate_fails(output, 35)
                new_passes = classify_instrumentation_output(output, 35) == OUTCOME_SUCCESS
                self.assertEqual(old_passes, new_passes)


class ShouldRetryInstrumentationTest(unittest.TestCase):
    def test_only_process_crash_retries(self):
        self.assertTrue(should_retry_instrumentation(OUTCOME_PROCESS_CRASH))

    def test_nothing_else_retries(self):
        for outcome in (
            OUTCOME_SUCCESS,
            OUTCOME_TEST_FAILURE,
            OUTCOME_ASSUMPTION_VIOLATION,
            OUTCOME_INCOMPLETE,
        ):
            self.assertFalse(should_retry_instrumentation(outcome), outcome)


class SelectCrashLogcatLinesTest(unittest.TestCase):
    LOGCAT = """01-01 00:00:00.000  1234  1234 I chatty: noise
01-01 00:00:01.000  1234  1234 E AndroidRuntime: FATAL EXCEPTION: main
01-01 00:00:01.001  1234  1234 E AndroidRuntime: Process: com.huntingdog, PID: 1234
01-01 00:00:02.000  1234  1234 I System: unrelated system line
01-01 00:00:03.000  1234  1234 E libc: Fatal signal 11 (SIGSEGV)
01-01 00:00:04.000  1234  1234 D com.huntingdog: app line after the crash
"""

    def test_keeps_crash_lines_and_drops_noise(self):
        lines = select_crash_logcat_lines(self.LOGCAT, "com.huntingdog")
        self.assertEqual(4, len(lines))
        self.assertTrue(any("FATAL EXCEPTION" in line for line in lines))
        self.assertTrue(any("Fatal signal" in line for line in lines))
        self.assertTrue(any("com.huntingdog" in line for line in lines))
        self.assertFalse(any("chatty" in line or "unrelated system" in line for line in lines))

    def test_caps_to_most_recent_lines(self):
        text = "\n".join(f"line {i} com.huntingdog" for i in range(250))
        lines = select_crash_logcat_lines(text, "com.huntingdog", max_lines=200)
        self.assertEqual(200, len(lines))
        self.assertIn("line 50", lines[0])
        self.assertIn("line 249", lines[-1])

    def test_empty_and_unmatched_inputs(self):
        self.assertEqual([], select_crash_logcat_lines("", "com.huntingdog"))
        self.assertEqual([], select_crash_logcat_lines("nothing relevant here\n", "com.huntingdog"))


class DumpCrashLogcatTest(unittest.TestCase):
    def test_missing_adb_binary_never_raises(self):
        with contextlib.redirect_stdout(io.StringIO()):
            dump_crash_logcat("/nonexistent/adb", "emulator-5554", "com.huntingdog")

    def test_failing_adb_never_raises(self):
        with contextlib.redirect_stdout(io.StringIO()):
            dump_crash_logcat("/bin/false", "emulator-5554", "com.huntingdog")

    @unittest.skipUnless(os.name == "posix", "shell-script fake adb requires a POSIX host")
    def test_fake_adb_prints_filtered_lines(self):
        with tempfile.TemporaryDirectory() as temporary:
            fake_adb = Path(temporary) / "adb"
            fake_adb.write_text(
                "#!/bin/sh\n"
                "echo '01-01 00:00:00.000  1  1 I chatty: noise'\n"
                "echo '01-01 00:00:01.000  1  1 E AndroidRuntime: FATAL EXCEPTION: main'\n"
                "echo '01-01 00:00:02.000  1  1 D com.huntingdog: app line'\n",
                encoding="utf-8",
            )
            fake_adb.chmod(fake_adb.stat().st_mode | stat.S_IEXEC)
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                dump_crash_logcat(str(fake_adb), "emulator-5554", "com.huntingdog")
            printed = captured.getvalue()
            self.assertIn("FATAL EXCEPTION", printed)
            self.assertIn("com.huntingdog", printed)
            self.assertNotIn("chatty", printed)


if __name__ == "__main__":
    unittest.main()
