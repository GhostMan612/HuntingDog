# HD-48 rerun plan — two-device radio proof, Moto G (2025) ↔ BLU B160V

**Status: SPEC ONLY. No run has been executed under this plan; no device
proof is claimed.** This plan exists so the next bench session produces a
receipt that can replace the FAIL verdict in
`docs/receipts/MESH_INTEROP_MOTO_BLU_2026-12-15.md`.

## Why a rerun is owed (evidence, 2026-12-15 receipt)

- BLE failed both directions (advertised-key reassembly gate dropped
  acknowledged GATT writes). Fixed in #115 (`reassemblyKeyFor`
  connection-address fallback, signature verification unchanged) and
  re-verified in **one** direction only: Moto -> BLU. BLE BLU -> Moto on
  the fixed build is unproven.
- Wi-Fi Direct Moto -> BLU passed. Wi-Fi Direct BLU -> Moto failed at
  group formation ("Wi-Fi Direct group was not formed") and was not
  re-run. The failure reason was discarded by the code, so that run
  cannot be diagnosed after the fact; the transport now records the
  WifiP2pManager reason (ERROR/P2P_UNSUPPORTED/BUSY), timeout, and
  explicit-group outcome in the send error.
- The gate previously reported a bearer "verified" when **any one**
  direction passed, and overall PASS needed only one direction per
  bearer. It now requires both directions per bearer and all four
  directions plus QR for PASS.

## Devices and build

| | Device 1 | Device 2 |
| --- | --- | --- |
| Device | Moto G (2025), Android 16 / API 36 | BLU B160V, Android 14 / API 34 |
| Serial (2026-12-15 receipt) | `ZT4222BMWN` | `7040016025040287` |
| Package | Pro debug + androidTest APKs, installed `-r` (signer-preserved, app data untouched) | same |

- Build from the exact commit under test; record `git rev-parse HEAD`.
  The gate already refuses to run if the embedded `SOURCE_COMMIT` on
  either device differs from HEAD — keep that check.
- Always target devices explicitly: `adb devices -l`, then
  `adb -s <serial> ...` for every command (dual-device rule).
- Both phones: unlocked, screen on, Bluetooth on, Wi-Fi on, Location on,
  airplane mode off, HuntingDog in foreground during radio phases,
  battery above 30%, phones within ~1 m, no other Wi-Fi Direct group
  active. Note any deviation in the receipt instead of silently fixing
  it mid-run.
- Before the first direction and between directions, confirm no stale
  P2P group: on each device, Settings > Wi-Fi > Wi-Fi Direct (or
  `adb -s <serial> shell dumpsys wifip2p`) shows no connected group.
  If a group from a previous direction persists after the settle
  pause, record that fact verbatim — it is evidence for the
  stale-group hypothesis, not something to quietly clear and forget.
  Clearing it manually is allowed only after recording it, and the
  direction then counts as a retry (see Pass criteria).

## Operator role (new, required)

Wi-Fi Direct `connect()` can raise an invitation prompt on the
**receiver**. The 2026-12-15 gate had no operator step, so an
unanswered prompt is indistinguishable from a radio failure in that
receipt. For every Wi-Fi Direct direction:

1. Operator watches the receiver screen from the moment the sender
   phase starts.
2. If an invitation/accept prompt appears, tap Accept promptly and
   record "invitation prompt: appeared, accepted after ~N s".
3. If no prompt appears, record "invitation prompt: none".
4. Never tap Decline except in the refusal phase below.

## Run order

Automated part (existing gate, now with settle + operator prompts):

```
python3 tools/mesh_interop_gate.py \
  --moto-serial ZT4222BMWN --blu-serial 7040016025040287 \
  --settle-seconds 10 \
  --report docs/receipts/MESH_INTEROP_MOTO_BLU_<YYYY-MM-DD>.md
```

That runs, in order: trust-card exchange, rendered-QR decode+pairing
on both devices, then BLE Moto->BLU, BLE BLU->Moto, Wi-Fi Direct
Moto->BLU, Wi-Fi Direct BLU->Moto, with a settle pause between
directions. Sender fixtures per direction: one TRUSTED_MESH pin
(delivered), one SECRET_FISHING_SPOT pin, one PRIVATE_VAULT pin;
receiver must contain neither secret nor private titles in payload or
vault.

Capture logcat on both devices for the whole session and keep the
files with the receipt:

```
adb -s ZT4222BMWN logcat -c
adb -s 7040016025040287 logcat -c
adb -s ZT4222BMWN logcat -v time > moto-logcat.txt   # stop after run
adb -s 7040016025040287 logcat -v time > blu-logcat.txt
```

Manual phases the gate does not cover (HD-48 acceptance), each
recorded per device in the receipt:

1. **Live QR both directions.** Display each phone's trust-card QR and
   scan it with the other phone's camera (not the rendered-frame
   decoder path). Record pass/fail per direction, plus manual-paste
   fallback used or not.
2. **Readiness rows.** With radios stopped, open the mesh sheet on
   each phone: BLE and Wi-Fi Direct rows are separate, neither says
   "connected", each shows its verbatim transport message. Start each
   radio, confirm its row changes independently; stop radios, confirm
   both rows return to stopped.
3. **Permission refusal.** Revoke Nearby Wi-Fi devices on the BLU
   (`adb -s 7040016025040287 shell pm revoke com.huntingdog.pro
   android.permission.NEARBY_WIFI_DEVICES`), start Wi-Fi Direct,
   record the row/message verbatim, use Retry after re-granting, and
   record recovery. Repeat once for Bluetooth (BLUETOOTH_SCAN) on the
   Moto if time permits; record which was done.
4. **Background and retry.** Start discovery on the Moto, background
   the app for 60 s, return: record whether discovery stopped or
   continued and what the row says. Then run one BLE send after a
   deliberate first failure (receiver radios stopped -> FAILED state),
   start receiver radios, retry the same pack, record the outcome.
5. **Invitation refusal (Wi-Fi Direct).** One extra Wi-Fi Direct
   attempt BLU -> Moto where the operator taps Decline on the Moto if
   prompted. Record the exact send error (it should now name the
   stage/reason, not just "group was not formed") and that the app
   remains usable with QR fallback offered. This phase is diagnostic;
   it is not part of pass/fail.

## SOS pack check (HD-05 over the HD-48 radios)

On the Moto, with the BLU paired:

1. Prepare SOS packs ("Prepare SOS packs"): exactly one pack for the
   BLU peer, state "Prepared - not sent.", nothing transmitted yet.
   Record whether the pack carries coordinates or NO GPS FIX wording,
   matching the fix state shown.
2. Send the pack by BLE: state goes SENDING -> SENT with copy "Handed
   to the radio - delivery is not acknowledged." / button "Sent (no
   ack)" disabled — a SENT pack cannot be double-sent. Confirm the
   SOS appears in the BLU mesh ledger with the same message text.
3. Prepare a second SOS pack and send by Wi-Fi Direct (accept the
   invitation on the BLU if prompted, record it): same state sequence
   and copy; confirm ledger receipt on the BLU. Complete the Wi-Fi
   recipient-confirm dialog when it appears and record that it did.
4. Failure honesty: stop radios on the BLU, prepare a third pack on
   the Moto, attempt send: state FAILED ("Last send failed..."),
   "Retry send" enabled, pack still sendable. Restart BLU radios,
   retry, record outcome. At no point may any surface claim delivery
   or acknowledgement.

## Pass criteria

PASS only if **all** of these hold on the same build in one session:

- Rendered-QR decode+pairing PASS on both devices, and live-camera QR
  PASS in both directions.
- All four over-the-air directions pass: send OK, received OK, packet
  IDs match, secret/private fixture absent. One direction per bearer
  is explicitly not a pass.
- SOS check: BLE and Wi-Fi Direct packs reach SENT with the no-ack
  copy and appear in the receiver ledger; FAILED pack remains
  retryable; SENT pack cannot be re-sent.
- Refusal/background/retry phases behave as recorded above with
  verbatim messages and recovery via Retry.

Anything else is FAIL, recorded verbatim. A direction that passes
only after manual intervention beyond accepting the invitation
(clearing a stale group, toggling radios, restarting the app) is
recorded as "PASS after retry/intervention: <what>" and does not
count toward PASS until a clean session reproduces it without the
intervention. Failures are never omitted or re-scored.

## Receipt format

Write `docs/receipts/MESH_INTEROP_MOTO_BLU_<YYYY-MM-DD>.md` in the
same shape as the 2026-12-15 receipt (the gate renders the core;
append the manual phases):

- Title, **Verdict: PASS/FAIL** with the pass-criteria line.
- Capture timestamp (UTC), tested source commit, package/install
  note, crypto-on-the-wire line.
- Device baselines table (manufacturer, model, android, api, abi,
  ram_kib, device_name, bluetooth_le, wifi_direct, camera,
  ble_multiple_advertisement, source_commit) and serials.
- QR pairing pipeline: rendered decode per device, live-camera scan
  per direction, manual fallback note.
- Over-the-air directions table: Mode | Sender -> Receiver |
  Discovered | Send | Received | Packet match | Secret absent, with
  failure errors verbatim (including the new reason detail).
- BLE verified / Wi-Fi Direct verified lines (both-directions
  semantics), fixture note, teardown note.
- Operator log: invitation prompt per Wi-Fi direction (appeared /
  none, accept latency), stale-group observations, interventions.
- Manual phases: readiness rows, permission refusal + recovery,
  background behavior, retry-after-failure, invitation refusal.
- SOS pack check: per-pack bearer, state sequence, copy observed,
  ledger confirmation, failure/retry outcome.
- Limitations: RF environment, range/interference not characterized,
  group-owner negotiation platform-decided, logcat file names.

## Open owner decision this plan does not make

The explicit-group fallback in `sendWifiDirect` cannot complete a
send on its own: receiver auto-join was removed in WO-012B
(`84ad6101`), so nothing makes the partner join the sender's explicit
group. The fallback now reports that honestly instead of claiming a
peer-negotiation fallback. Whether to remove the fallback, restore a
receiver join path (with its consent surface), or keep it as a
diagnostic is Glenn's call; the rerun above is valid under any of
those, and its reason-coded errors will show whether the fallback is
ever the stage that matters.
