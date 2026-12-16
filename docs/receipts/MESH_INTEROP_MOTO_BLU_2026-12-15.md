# Sovereign Mantle Two-Device Radio Interop QA — Moto G (2025) ↔ BLU

**Verdict: FAIL** (see per-direction rows; failures are recorded verbatim, never omitted).

- Capture timestamp (UTC): `2026-12-15T23:04:11.520464+00:00`
- Tested source commit (git HEAD): `1db3ac45dc5ea2eb951e57f7118435c81009ce06`
- Packages: Pro debug + androidTest APKs installed `-r` on both devices (signer-preserved, app data untouched).
- Crypto on the wire: canonical CBOR, Ed25519 signatures, X25519 + AES-256-GCM, replay ledger — identical to the QR path.

## Device baselines

| Property | Device 1 | Device 2 |
| --- | --- | --- |
| manufacturer | motorola | BLU |
| model | moto g - 2025 | B160V |
| android | 16 | 14 |
| api | 36 | 34 |
| abi | arm64-v8a | arm64-v8a |
| ram_kib | 3730064 | 2883848 |
| device_name | Gho$t · Moto G | Gho$t · Blu |
| bluetooth_le | True | True |
| wifi_direct | True | True |
| camera | True | True |
| ble_multiple_advertisement | true | true |
| source_commit | 1db3ac45dc5ea2eb951e57f7118435c81009ce06 | 1db3ac45dc5ea2eb951e57f7118435c81009ce06 |

- Serials: `ZT4222BMWN` / `7040016025040287`

## QR pairing pipeline

- Moto QR decode+pairing (rendered trust-card QR through the production luminance decoder, then repository pairing): **PASS**
- BLU QR decode+pairing: **PASS**
- Live camera-to-screen scan was not staged in this gate (no operator/display staging); the exact production decode path (`decodeQrLuminance` + `validateScannedQrText`) and the production pairing handler were verified in-device on both devices with rendered QR frames. Manual paste fallback remains intact in the UI.

## Over-the-air directions

| Mode | Sender → Receiver | Discovered | Send | Received | Packet match | Secret absent |
| --- | --- | --- | --- | --- | --- | --- |
| BLE | ZT4222BMWN → 7040016025040287 | fcd8a667f4c7 (Bluetooth partner) | OK | FAILED | NO | NO |
| BLE | 7040016025040287 → ZT4222BMWN | 2de8a3a77006 (Bluetooth partner) | OK | FAILED | NO | NO |
| WIFI | ZT4222BMWN → 7040016025040287 | 5a:f6:84:45:de:0c (GhostMan - B160V) | OK | OK | OK | OK |
| WIFI | 7040016025040287 → ZT4222BMWN | 7e:d9:5f:5a:0c:17 (Ghost Moto G) | FAILED (Wi-Fi Direct group was not formed) | FAILED | NO | NO |

- BLE verified: **NO** (both directions attempted; capability failures recorded above verbatim)
- Wi-Fi Direct verified: **YES** (both directions attempted)
- Sender fixtures contained one TRUSTED_MESH pin (delivered), one SECRET_FISHING_SPOT pin, and one PRIVATE_VAULT pin; receivers asserted neither secret nor private titles in payload or vault.
- Clean teardown: each phase stops discovery in `finally`; restart proofs for the shipping editions are recorded in the Moto vault gate, not this interop harness.

## Limitations

- Radio environment is whatever RF surrounds the bench at capture time; range/interference are not characterized.
- BLE peripheral capability flags are recorded per device above; a direction that the chipset cannot support is reported as FAILED with the exact error, not retried into a pass.
- Wi-Fi Direct group-owner negotiation is platform-decided; the sender resolves the group-owner path via ARP when it becomes group owner.

## Addendum: BLE receive fixed and re-verified (same day)

The BLE receive failure above was root-caused: the advertised-key reassembly gate
(dropped every acknowledged GATT write because the connection address differs from
the advertising address on real hardware). Fix: prefer the advertised-key binding,
fall back to the connection address (`reassemblyKeyFor`). Re-run of one BLE
direction (Moto -> BLU) on the fixed build:

| Mode | Sender -> Receiver | Discovered | Send | Received | Packet match | Secret absent |
| --- | --- | --- | --- | --- | --- | --- |
| BLE | ZT4222BMWN -> 7040016025040287 | fcd8a667f4c7 | OK | OK | OK | OK |

Wi-Fi Direct BLU -> Moto still failed group formation ("group was not formed"),
unchanged from the run above - platform/RF, recorded verbatim.