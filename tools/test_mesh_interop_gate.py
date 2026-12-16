# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

import unittest

from mesh_interop_gate import (
    bearer_verified,
    direction_passed,
    instrumentation_ok,
    overall_passed,
    parse_statuses,
    peer_label_hint,
    render_report,
)


class MeshInteropGateTest(unittest.TestCase):
    def test_parse_statuses_filters_interop_keys(self):
        output = (
            "INSTRUMENTATION_STATUS: interopPeerId=abc123\r\n"
            "INSTRUMENTATION_STATUS: hardwareSourceCommit=def\r\n"
            "INSTRUMENTATION_STATUS: interopTrustCard=HDTRUST1.xyz\r\n"
        )
        self.assertEqual(
            {"interopPeerId": "abc123", "interopTrustCard": "HDTRUST1.xyz"},
            parse_statuses(output),
        )

    def test_instrumentation_ok_rejects_skips_and_crashes(self):
        self.assertTrue(instrumentation_ok("OK (2 tests)\nINSTRUMENTATION_CODE: -1", 2))
        self.assertFalse(instrumentation_ok("OK (2 tests)\nINSTRUMENTATION_STATUS_CODE: -3", 1))
        self.assertFalse(instrumentation_ok("OK (2 tests)\nProcess crashed", 1))
        self.assertFalse(instrumentation_ok("FAILURES!!!\nOK (2 tests)", 1))
        self.assertFalse(instrumentation_ok("OK (1 test)", 2))

    def test_peer_label_hints(self):
        self.assertEqual("Moto", peer_label_hint({"model": "moto g - 2025", "manufacturer": "motorola"}))
        self.assertEqual("B160V", peer_label_hint({"model": "B160V", "manufacturer": "BLU"}))
        self.assertEqual("Pixel", peer_label_hint({"model": "Pixel 8", "manufacturer": "Google", "device_name": "My Pixel"}))

    def test_direction_passed_requires_all_signals(self):
        base = {"send_ok": True, "received": True, "packet_id_match": True, "secret_absent": True}
        self.assertTrue(direction_passed(base))
        for key in base:
            broken = dict(base)
            broken[key] = False
            self.assertFalse(direction_passed(broken), key)

    def test_bearer_verified_requires_both_directions(self):
        ok = {"send_ok": True, "received": True, "packet_id_match": True, "secret_absent": True}
        bad = dict(ok, send_ok=False, received=False)
        one_way = [dict(ok, mode="WIFI"), dict(bad, mode="WIFI")]
        self.assertFalse(bearer_verified(one_way, "WIFI"))
        self.assertTrue(bearer_verified([dict(ok, mode="WIFI"), dict(ok, mode="WIFI")], "WIFI"))
        self.assertFalse(bearer_verified([dict(ok, mode="WIFI")], "WIFI"))
        self.assertFalse(bearer_verified([], "BLE"))

    def test_overall_requires_all_four_directions_and_qr(self):
        ok = {"send_ok": True, "received": True, "packet_id_match": True, "secret_absent": True}
        bad = dict(ok, send_ok=False)
        four = [dict(ok, mode=m) for m in ("BLE", "BLE", "WIFI", "WIFI")]
        self.assertTrue(overall_passed(four, [True, True]))
        # The 2026-12-15 shape: one Wi-Fi direction failed -> not a pass.
        self.assertFalse(overall_passed(four[:3] + [dict(bad, mode="WIFI")], [True, True]))
        self.assertFalse(overall_passed(four, [True, False]))
        self.assertFalse(overall_passed(four[:2], [True, True]))

    def test_report_records_failures_verbatim(self):
        data = {
            "timestamp_utc": "2026-12-06T00:00:00+00:00",
            "source_commit": "a" * 40,
            "devices": [
                {"serial": "M1", "manufacturer": "motorola", "model": "moto g - 2025", "android": "16",
                 "api": "36", "abi": "arm64-v8a", "ram_kib": "3730064", "device_name": "Moto",
                 "bluetooth_le": "True", "wifi_direct": "True", "camera": "True",
                 "ble_multiple_advertisement": "true", "source_commit": "a" * 40},
                {"serial": "B1", "manufacturer": "BLU", "model": "B160V", "android": "14",
                 "api": "34", "abi": "arm64-v8a", "ram_kib": "2883848", "device_name": "Blu",
                 "bluetooth_le": "True", "wifi_direct": "True", "camera": "True",
                 "ble_multiple_advertisement": "false", "source_commit": "a" * 40},
            ],
            "qr": [True, False],
            "directions": [
                {"mode": "BLE", "sender_serial": "M1", "receiver_serial": "B1",
                 "discovered_key": "aabb", "discovered_label": "Blu", "send_ok": False,
                 "send_error": "BLE partner has not been discovered", "received": False,
                 "packet_id_match": False, "secret_absent": False},
                {"mode": "WIFI", "sender_serial": "B1", "receiver_serial": "M1",
                 "discovered_key": "11:22", "discovered_label": "Moto", "send_ok": True,
                 "send_error": "", "received": True, "packet_id_match": True, "secret_absent": True},
            ],
            "ble_any": False,
            "wifi_any": True,
            "overall_pass": False,
        }
        report = render_report(data)
        self.assertIn("Verdict: FAIL", report)
        self.assertIn("BLE partner has not been discovered", report)
        self.assertIn("BLU QR decode+pairing: **FAIL**", report)
        self.assertIn("Wi-Fi Direct verified: **YES**", report)


if __name__ == "__main__":
    unittest.main()
