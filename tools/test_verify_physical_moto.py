# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Evidence-parser tests; no ADB calls or device-report files are produced."""

import contextlib
import io
import struct
import tempfile
import zlib
from pathlib import Path
from unittest import TestCase, main as unittest_main
from unittest.mock import patch

from verify_physical_moto import (
    main,
    markdown,
    node_center,
    parse_bounds,
    parse_nodes,
    parse_wm_size,
    png_evidence,
    require_instrumentation,
    require_png_evidence,
    require_screen,
    statuses,
    validate_qa_paths,
)


def png_chunk(kind: bytes, payload: bytes) -> bytes:
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload) & 0xFFFFFFFF)


def make_png(width: int, height: int, scanlines: bytes) -> bytes:
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", ihdr)
            + png_chunk(b"IDAT", zlib.compress(scanlines)) + png_chunk(b"IEND", b""))


def blank_png(width: int = 108, height: int = 240) -> bytes:
    return make_png(width, height, (b"\x00" + b"\x00" * (width * 4)) * height)


def rendered_png(width: int = 108, height: int = 240) -> bytes:
    rows = b"".join(
        b"\x00" + bytes((x * 7 + y) % 251 for x in range(width * 4)) for y in range(height)
    )
    return make_png(width, height, rows)


def ui_node(text: str = "", desc: str = "", package: str = "com.huntingdog",
            checked: str = "false", bounds: str = "[0,0][10,10]") -> str:
    return (f'<node text="{text}" content-desc="{desc}" package="{package}" '
            f'checked="{checked}" bounds="{bounds}" />')


def ui_xml(*nodes: str) -> str:
    return '<hierarchy rotation="0">' + "".join(nodes) + "</hierarchy>"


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

    def test_nodes_parse_from_the_dump(self):
        nodes = parse_nodes(ui_xml(ui_node(text="Hunting Dog • Map"), ui_node(desc="Open Settings")))
        self.assertEqual(2, len(nodes))
        self.assertEqual("Hunting Dog • Map", nodes[0]["text"])
        self.assertEqual("Open Settings", nodes[1]["content-desc"])
        with self.assertRaises(RuntimeError):
            parse_nodes("<hierarchy>")

    def test_blank_body_under_a_valid_banner_is_rejected(self):
        nodes = parse_nodes(ui_xml(
            ui_node(text="Hunting Dog • Map"),
            ui_node(desc="HuntingDog verify tab=map night=0"),
            ui_node(desc="Open Settings"),
        ))
        with self.assertRaises(RuntimeError):
            require_screen(nodes, "map", 0, "com.huntingdog")

    def test_screen_requires_its_own_controls(self):
        nodes = parse_nodes(ui_xml(
            ui_node(text="Hunting Dog • Map"),
            ui_node(desc="HuntingDog verify tab=map night=0"),
            ui_node(desc="Open Settings"),
            ui_node(text="Drop pin"),
            ui_node(text="Map tools"),
        ))
        require_screen(nodes, "map", 0, "com.huntingdog")
        with self.assertRaises(RuntimeError):
            require_screen(nodes, "map", 0, "com.huntingdog.pro")

    def test_settings_must_be_the_real_hierarchy_with_matching_night_state(self):
        def settings_nodes(night: int, checked: str) -> list[dict[str, str]]:
            return parse_nodes(ui_xml(
                ui_node(text="All settings"),
                ui_node(desc=f"HuntingDog verify tab=settings night={night}"),
                ui_node(text="Red-light mode", checked=checked),
                ui_node(text="Dark theme", checked="false"),
                ui_node(text="Diagnostics"),
                ui_node(desc="Back to app"),
            ))
        require_screen(settings_nodes(1, "true"), "settings", 1, "com.huntingdog")
        require_screen(settings_nodes(0, "false"), "settings", 0, "com.huntingdog")
        with self.assertRaises(RuntimeError):
            require_screen(settings_nodes(1, "false"), "settings", 1, "com.huntingdog")
        with self.assertRaises(RuntimeError):
            require_screen(settings_nodes(0, "true"), "settings", 0, "com.huntingdog")

    def test_blank_or_protected_png_is_not_proof(self):
        blank = blank_png()
        self.assertLess(png_evidence(blank)["non_zero_ratio"], 0.01)
        with self.assertRaises(RuntimeError):
            require_png_evidence(blank, (108, 240))

    def test_rendered_png_passes_and_dimensions_must_match(self):
        png = rendered_png()
        evidence = require_png_evidence(png, (240, 108))
        self.assertEqual(108, evidence["width"])
        self.assertEqual(240, evidence["height"])
        with self.assertRaises(RuntimeError):
            require_png_evidence(png, (100, 100))

    def test_incomplete_png_is_rejected(self):
        with self.assertRaises(RuntimeError):
            png_evidence(b"\x89PNG\r\n\x1a\n" + b"truncated")

    def test_screen_size_uses_the_last_reported_size(self):
        self.assertEqual((1080, 2400), parse_wm_size("Physical size: 1080x2400\n"))
        self.assertEqual((720, 1280), parse_wm_size("Physical size: 1080x2400\nOverride size: 720x1280\n"))
        with self.assertRaises(RuntimeError):
            parse_wm_size("no size here")

    def test_node_center_requires_tappable_bounds(self):
        self.assertEqual((5, 10), node_center({"bounds": "[0,0][10,20]"}))
        self.assertEqual((0, 0, 10, 20), parse_bounds("[0,0][10,20]"))
        with self.assertRaises(RuntimeError):
            parse_bounds("not-bounds")
        with self.assertRaises(RuntimeError):
            node_center({"bounds": "[5,5][5,5]"})


if __name__ == "__main__":
    unittest_main()
