# SOS activation UX — mesh broadcast (REA pass 2, pattern 8I)

- **Status:** Code slice, not spec-only. One new pure-Kotlin composer
  (`core/mesh/SosActivation.kt`) + JVM tests, one ViewModel activation entry
  point + per-peer radio send, one MeshSheet section, no new dependencies.
- **Base:** `main` `34a09cab8705f8daa23247408f679eb939d7f55f` (GhostMan612/HuntingDog)
- **Branch:** `rea/w3-8i-sos-activation`
- **Sources:** REA pass 2, pattern 8I, in
  `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md` and
  `~/workspace/huntingdog/rea/pass2-workers/onx-hunt-decomp.md`.
- **Provenance:** onX Hunt **26.44.0** (build 1125), package `onxmaps.hunt`,
  ideas-only (proprietary, no source copied).

## 0. Negative pattern — read before building on this

onX SOS is a paid add-on to **Overwatch x Rescue (OxR)**, "a professional
emergency response service operated by FocusPoint International… Their Crisis
Response Center runs 24/7, staffed by former military, medical professionals,
and first responders." Activation opens the phone's messaging app with a
pre-loaded **SMS containing GPS coordinates and account information** to the
Crisis Response Center; a coordinator replies, contacts response agencies,
and manages the response. It works over cellular and satellite SMS.

**Do not cite onX SOS as a mesh distress pattern.** HuntingDog has no call
center, no SMS flow, and no satellite-SMS flow, and this PR adds none of
them. The only stealable idea is the **activation UX**: one button composing
a pre-loaded message carrying GPS coordinates + account identity —
reimagined here as a mesh broadcast, not an SMS to a call center.

## 1. What existed at base

- `SosBeaconPayload` (`core/mesh/MantlePacketCodec.kt`): lat/lon/message/atUtc,
  CBOR `sos_beacon`, 512-char message cap, both-or-neither coordinates rule.
  Incoming beacons land in the encrypted mesh ledger and are summarised as
  text (`FieldViewModel.meshPayloadSummary`); there is no map pin for them.
- `FieldViewModel.createMeshSos(peerId, message)`: unicast to ONE selected
  peer, freeform message typed in the "Field message" box.
- MeshSheet "Create SOS pack" button: buried in the mesh sheet, requires a
  selected peer and typed text.

What was missing — the whole activation UX: no one-button activation, no
pre-loaded message (GPS + identity composed for the user), no broadcast to
all paired peers.

## 2. What this PR adds

| File | Change |
|---|---|
| `app/src/main/java/com/huntingdog/core/mesh/SosActivation.kt` (new) | `SosActivationComposer.compose(displayName, peerId, lat, lon, atUtc)` — deterministic pre-loaded message: `SOS <name> (<peerId first 8>) <lat>,<lon> @<ISO-8601 UTC>`, or `… NO GPS FIX @…` with no fix. Enforces the codec's both-or-neither coordinates rule, lat/lon ranges, and the 512-char cap (display name truncates; identity, location, time never drop). `SosActivation.toPayload()` is the wire form. `SosBroadcastPack(peerId, displayName, packText)` is one fan-out unit. Pure Kotlin, no Android imports. |
| `app/src/test/java/com/huntingdog/core/mesh/SosActivationTest.kt` (new) | 8 JVM tests: exact message text with/without fix, payload round-trip fields, lat-without-lon / out-of-range / negative-time rejection, blank-name fallback, 600-char name truncation keeping identity + location + time within 512 chars. |
| `app/src/main/java/com/huntingdog/ui/FieldViewModel.kt` | `activateMeshSos()`: one-button activation — composes via `SosActivationComposer` from the local mesh identity + current telemetry (same fresh-fix rule as `createMeshSos`: `FIX` and ≤ 120 s old, else no coordinates and the result says so), then creates one signed encrypted SOS pack per paired peer (`meshService.create`, so the Pro/trial send gate still applies) and stores them in `sosPacks` + `pendingSosPacks`. Requires ≥ 1 paired peer; errors surface as the mesh message. `sendSosPackViaRadio(packPeerId, peer, recipientConfirmed)` sends one fan-out pack by radio; the existing `sendPendingMeshViaRadio` body is shared via a private `sendMeshBytesViaRadio` (no behaviour change to the single-pack path). |
| `app/src/main/java/com/huntingdog/ui/MeshUiState.kt` | `sosPacks: List<SosBroadcastPack>` — the generated fan-out packs. |
| `app/src/main/java/com/huntingdog/ui/mesh/MeshSheet.kt` | "SOS activation" section: explainer (mesh broadcast only — no SMS, no call center, no satellite), "Activate SOS broadcast" button behind a confirm dialog (peer count + fix status, long-press haptic), then one row per generated pack with its QR pack text and a "Send by radio" button (BLE direct; Wi-Fi Direct reuses the existing recipient-confirm dialog). The old "Create SOS pack" unicast button is untouched. |

## 3. What is NOT wired in (open work)

- **No distress-pin map rendering.** A received SOS still surfaces only as
  ledger text (`SOS_BEACON: … at lat, lon`). Rendering it as a pin on
  `MapScreen` is the follow-up; it needs a pin type / ledger→map bridge and
  a decision on whether an SOS pin is ever shareable onward (it must never
  be — same rule as secret/private pins).
- **No automatic radio fan-out.** Activation creates the packs; the user
  sends each one by radio (or shows its QR). The transport is unicast per
  peer (`AndroidMeshTransport.sendEncrypted(peerId, …)`); there is no mesh
  broadcast primitive to fan out into, so auto-send would need a discovery
  + per-peer send loop and a decision on what "sent" means per peer.
- **No repeat / heartbeat / stand-down.** One activation is one set of packs.
  No re-broadcast timer, no "SOS cancelled / safe" message, no expiry.
- **No entitlement change.** Sending still requires Pro / eligible trial
  (`MantleAccessPolicy.canSend`); free stays receive-only, and the sheet
  already says so.
- **Compile is CI-gated.** No Android SDK on the authoring VM; no local
  Gradle build was run. The new code is pure Kotlin + existing ViewModel /
  Compose call shapes, but CI is the compile verdict.

## License verdict

Ideas-only (proprietary, understanding-only). No onX source was read into
this PR — the composer, the ViewModel entry point, and the sheet section are
HuntingDog's own Kotlin, written from the behavioural spec in the pass-2
report. No Overwatch x Rescue / FocusPoint naming, copy, or flow is reused;
the PR body and the file header state the negative pattern explicitly.
