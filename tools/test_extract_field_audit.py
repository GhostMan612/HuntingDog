# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import unittest

from extract_field_audit import parse_audit, render_checklist

FIXTURE = """
<details class="issue" id="HD-01" data-pr="P0" data-area="Map" data-cover="02">
 <summary><span class="tag P0">P0</span><span><small>HD-01 / Map / Source / Patch 02</small>Drop pin can save the wrong place</span></summary>
 <div class="body"><p><b>What happens</b> It reuses a former point.</p><p><b>Change</b> Freeze the fix.</p></div>
</details>
<details class="issue" id="HD-04" data-pr="P0" data-area="Recording" data-cover="Open">
 <summary><span class="tag P0">P0</span><span><small>HD-04 / Recording / Source / No patch</small>A saved track can disappear</span></summary>
 <div class="body"><p><b>What happens</b> In memory only.</p></div>
</details>
"""


class ExtractFieldAuditTest(unittest.TestCase):
    def test_parses_every_finding_with_metadata(self):
        findings = parse_audit(FIXTURE)
        self.assertEqual(["HD-01", "HD-04"], [f["id"] for f in findings])
        self.assertEqual("P0", findings[0]["priority"])
        self.assertEqual("Map", findings[0]["area"])
        self.assertEqual("02", findings[0]["patch"])
        self.assertEqual("Open", findings[1]["patch"])

    def test_keeps_title_and_body_separate(self):
        findings = parse_audit(FIXTURE)
        self.assertIn("Drop pin can save the wrong place", findings[0]["title"])
        self.assertTrue(any("Freeze the fix" in p for p in findings[0]["body"]))

    def test_checklist_lines_are_unchecked_and_named(self):
        checklist = render_checklist(parse_audit(FIXTURE))
        lines = [l for l in checklist.splitlines() if l.startswith("- [ ]")]
        self.assertEqual(2, len(lines))
        self.assertIn("**HD-01** (P0, Map, patch: 02) - Drop pin can save the wrong place", lines[0])
        self.assertIn("**HD-04** (P0, Recording, patch: Open)", lines[1])

    def test_real_blueprint_yields_all_findings(self):
        from pathlib import Path
        blueprint = Path(__file__).resolve().parents[1] / "blueprints" / "HuntingDog_Audit.html"
        if not blueprint.is_file():
            self.skipTest("blueprint not present")
        findings = parse_audit(blueprint.read_text(encoding="utf-8"))
        self.assertEqual(48, len(findings))
        self.assertEqual(len({f["id"] for f in findings}), len(findings))


if __name__ == "__main__":
    unittest.main()
