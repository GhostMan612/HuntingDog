# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import unittest

from verify_jvm_results import MIN_TESTS_PER_EDITION, REQUIRED_SUITES, check_edition


def counts(tests=1500, failures=0, errors=0, skipped=0, suites=None):
    return {
        "tests": tests,
        "failures": failures,
        "errors": errors,
        "skipped": skipped,
        "suites": list(REQUIRED_SUITES if suites is None else suites),
    }


class VerifyJvmResultsTest(unittest.TestCase):
    def test_full_required_coverage_passes(self):
        check_edition("free", counts())

    def test_missing_capability_suite_fails_even_with_a_high_total(self):
        # HD-46: deleting a required scenario must fail the gate even when the
        # raw test total stays high.
        suites = REQUIRED_SUITES - {"com.huntingdog.ui.map.MapLayerPreferencesTest"}
        with self.assertRaises(RuntimeError):
            check_edition("free", counts(tests=5000, suites=suites))

    def test_total_below_the_ratchet_fails(self):
        with self.assertRaises(RuntimeError):
            check_edition("free", counts(tests=MIN_TESTS_PER_EDITION - 1))

    def test_failures_errors_and_skips_fail(self):
        for key in ("failures", "errors", "skipped"):
            with self.assertRaises(RuntimeError):
                check_edition("free", counts(**{key: 1}))


if __name__ == "__main__":
    unittest.main()
