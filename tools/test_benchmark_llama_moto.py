# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import unittest

from benchmark_llama_moto import (
    SECTION_END,
    SECTION_START,
    llama_pin_tag,
    parse_statuses,
    parse_total_pss_kb,
    replace_benchmark_section,
)


class BenchmarkLlamaMotoTest(unittest.TestCase):
    def test_statuses_parse_benchmark_keys_only(self):
        output = (
            "INSTRUMENTATION_STATUS: benchmarkColdLoadMs=812\r\n"
            "INSTRUMENTATION_STATUS: benchmarkWarmPrefillMs=120,98,140\r\n"
            "INSTRUMENTATION_STATUS: hardwareSourceCommit=abc\r\n"
        )
        self.assertEqual(
            {"benchmarkColdLoadMs": "812", "benchmarkWarmPrefillMs": "120,98,140"},
            parse_statuses(output),
        )

    def test_total_pss_parsing(self):
        self.assertEqual(123456, parse_total_pss_kb("** MEMINFO **\nTOTAL PSS: 123456 TOTAL RSS: 234567\n"))
        self.assertEqual(-1, parse_total_pss_kb("no totals here"))

    def test_llama_pin_tag_extraction(self):
        self.assertEqual("b8999", llama_pin_tag("GIT_TAG b8999\n"))
        self.assertIsNone(llama_pin_tag("no pin here"))

    def test_section_append_then_replace_is_idempotent(self):
        once = replace_benchmark_section("# Doc\n", "## Bench\nfirst\n")
        self.assertIn(SECTION_START, once)
        self.assertIn("first", once)
        twice = replace_benchmark_section(once, "## Bench\nsecond\n")
        self.assertIn("second", twice)
        self.assertNotIn("first", twice)
        self.assertEqual(1, twice.count(SECTION_START))
        self.assertEqual(1, twice.count(SECTION_END))
        self.assertTrue(twice.startswith("# Doc\n"))


if __name__ == "__main__":
    unittest.main()
