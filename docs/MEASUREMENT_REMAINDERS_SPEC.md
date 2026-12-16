# Measurement remainders — device/store/timing spec (HD-16/17/26/33/34/42/43)

Status: **spec, not executed.** Written 16 Dec 2026 with the
`fix/measurement-remainders` PR. Everything below needs hardware, a store
sandbox, or a human with TalkBack; none of it can be proven from CI.
Code-side remainders landed in that PR are listed first so this spec only
carries what is genuinely left. Record results as a dated receipt under
`docs/receipts/` (one JSON per run per QA D15 where a tool emits one);
do not edit verdicts in the audit review from memory.

## Already in code (verified against main `482712fb`, 16 Dec 2026)

- **HD-16** coarse+fine are requested together from both the map center
  button (`MapScreen.kt`, `RequestMultiplePermissions`) and the status
  strip (`FieldStatusStrip.kt`); approximate-only, denied, GPS-off and
  waiting-for-fix copy exists in `locationAccessMessage` with manual
  placement in every branch; `MapLocationAccessTest` covers each outcome.
  Separate 48 dp North-up / Center actions exist. **Left: TalkBack pass.**
- **HD-17** camera padding now follows the visible sheet's measured
  height (`measuredSheetCameraPaddingDp`, clamped to half the screen,
  320 dp fallback, zero when closed) for the tools, telemetry, legends,
  rangefinder, remote-marker, marker-details and pin-editor sheets.
  Hound and recon sheets own their content elsewhere and keep the
  fallback until they report a measurement. **Left: device check.**
- **HD-26** synthetic isolated renders exist as
  `SyntheticComponentRenderTest` (androidTest, compile-checked by CI in
  both editions): button + red-light dialog, own-semantics assertions,
  non-blank pixel guard. **Left: run on device/emulator.**
- **HD-33** bitmap caches are bounded: `BoundedLruCache(32)` for decoded
  pin/glyph bitmaps, `GlyphBitmapCache(32)` for rasterized glyphs, LRU
  eviction unit-tested (`MapPayloadCacheTest`). **Left: frame profiling.**
- **HD-34** API 31 splash is branded in both variants
  (`values-v31/themes.xml`: icon, icon background, branding image;
  red variant red-on-dark), every Material role incl. `scrim` is
  red-family in red-light mode, system bars are re-asserted on
  resume/focus, and the embedded DNR WebView now gets a near-black red
  background + platform force-dark (API 29+) in red-light mode.
  **Left: OEM scrim / full night-flow pass on hardware.**
- **HD-42 / HD-43** code states are in (billing precedence, splash
  completed-flag + reduced motion). **Left: sandbox receipts, timing.**

## 1. HD-16 — TalkBack / switch-access location recovery

Devices: one Android 12 (API 31/32) device or emulator image **and** the
Moto G 2025 (Android 16). Fresh install or cleared app data per case.

For each case — (a) first grant precise, (b) approximate only,
(c) deny, (d) deny permanently ("don't ask again" / second deny),
(e) device location off with permission granted:

1. Enable TalkBack. Traverse the map screen by swipe; North up and
   Center on my location must be reachable as separate actions with
   those names, no double-tap or long-press required.
2. Activate Center. The system dialog (a–d) must offer precise vs
   approximate choice on Android 12+ (coarse+fine requested together).
3. After the choice, the spoken/visible message must name the outcome
   (approximate only / denied / location off / waiting) **and** the
   manual-placement recovery (long-press or Drop pin).
4. Place a pin manually in cases b–e; it must save without location.

Pass: all five cases on both devices recover without guessing a gesture;
repeat the traversal once with Switch Access on the Moto G.
Fail evidence: screen recording or TalkBack speech log + case/device.

## 2. HD-17 — measured sheet overlap on device

Moto G 2025 + BLU B160V, portrait and landscape. Open each sheet
(tools, telemetry, legends, rangefinder, remote marker, marker details,
pin editor, hound, recon), then dismiss / save / delete out of it.

Pass: focal point rises by roughly the sheet's real height (short
sheets move it less than tall ones — not a fixed jump), never more than
half the screen in landscape, and padding returns to zero after every
close (map recenters; no stuck offset). Hound/recon may use the 320 dp
fallback — record that as known, not a fail.

## 3. HD-26 — synthetic renders + verifier honesty

Run `./gradlew connectedFreeDebugAndroidTest` filtered to
`SyntheticComponentRenderTest` on the Moto G (or the CI emulator job if
wired). Then run `tools/verify_physical_moto.py` for all five tabs
incl. Settings, day and night.

Pass: synthetic tests green; verifier passes only with the real
Settings hierarchy ("All settings", "Back to app") visible; deliberately
blanking a body (banner only) makes the verifier fail — prove it once
by pointing it at a blank activity or a stale build and record the
failure. Production build keeps `FLAG_SECURE` (recents thumbnail blank).

## 4. HD-33 — frame profiling on the budget device

Budget device = BLU B160V (the low end), release (R8) build — never
profile a debuggable APK. Seed 25 pins, then 500 synthetic pins + one
long track (≥5,000 points). Capture Perfetto / `dumpsys gfxinfo`
framestats for: idle 30 s, wind edit, minute tick, pan/zoom 10 s,
layer/style switch, red-light toggle.

Pass criteria (60 Hz panel ⇒ 16.6 ms budget):
- wind edit and minute tick produce **zero** track-payload rebuilds
  (payload-cache counters / trace shows no track serialization);
- p95 frame time ≤ 16.6 ms while panning at 500 pins; janky frames
  (<1% over 32 ms) recorded, not averaged away;
- heap after 20 style switches returns to within 10% of the first
  switch (bitmap LRU bound holds; no growth trend).

Record the trace filenames + numbers in the receipt; a hypothesis is
not a result.

## 5. HD-34 — OEM scrims, splash, full night flow

Moto G 2025 + BLU B160V, red-light on, dark room. Cold start (watch
API 31+ system splash: branded icon + title, red variant, no white
frame), then walk: map → permission dialog → deny/grant return →
every sheet → delete-confirm dialog → DNR mini-browser (page must
render dark, no white flash on load) → settings drawer → lock/unlock
→ recents. Repeat with the OEM's own dark-mode/eye-comfort setting on
and off (scrim behaviour differs by OEM).

Pass: no bright flash or bright neutral surface at any step; due vs
overdue trap states distinguishable by radius/text, not hue alone;
dialogs and scrims stay red-family. Note any OEM surface the app
cannot control by name instead of claiming it fixed.

## 6. HD-42 — store-sandbox receipt verification

Needs Play Console: internal-testing track build signed with the upload
key, product `huntingdog_pro_lifetime`, license-tester accounts.
Matrix, each on a clean install: purchase success; pending (deferred
payment) then completion; pending then cancel; already-owned restore
on a second device/account; offline at purchase time; trial
never-started / active / expired **with** and **without** a purchase.

Pass: exactly one valid next step per state; purchased shows no trial
invite and no upgrade prompt anywhere; pending grants nothing until
completion; acknowledgement happens before entitlement; receipts
(order id, state transitions, timestamps) filed in the receipt doc.
No store claim ships in README/listing until this matrix passes.

## 7. HD-43 — median time-to-first-action

Both devices, release build, animations on and off (reduced motion).
Ten cold starts each (force-stop between; device rebooted once before
the set): time from tap on launcher icon to first **successful real
action** (e.g. Drop pin sheet opens on tap), stopwatch or
`adb shell am start -W` + screen recording timestamps. Also: rotate
twice mid-launch and return from system Settings — branded delay must
not repeat.

Pass: median recorded per device/condition in the receipt (report the
number; the audit sets no threshold — Glenn sets the bar from the
first measurement); zero repeats of the branded hold after recreation;
reduced-motion median ≤ animations-on median.

## Receipt template

`docs/receipts/MEASUREMENT_REMAINDERS_<YYYY-MM-DD>.md`: build head,
device + Android version per section, procedure deviations, raw numbers
or trace paths, pass/fail per numbered section, and what remains open.
A section with no receipt is still open, whatever anyone remembers.
