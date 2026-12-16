# Device acceptance sweep — HD-04 recorder + UI findings (Dec 2026)

**Status: NOT RUN. This is the checklist, not a receipt.** No device proof is
claimed by this document. Fill in §9 (one QA D15 JSON per run) during the
session and commit that JSON plus a short receipt under `docs/receipts/`;
only then does any row below become evidence.

- Baseline inspected: `main` `482712fb9cbcd6e917de6f9b1969c36b30701f12`
  (includes #115 audit remediation 1, #116 HD-27, #118 HD-45, #117 HD-28).
  If `main` has moved, record the actual HEAD in the receipt and re-check
  the class names / strings quoted here before running.
- Scope: HD-04 device execution plus the UI device sweep the #115 review
  left open — HD-01, 05, 07, 09, 13, 14, 16, 21, 22, 23, 30, 35, 37, 41,
  red-light/insets (HD-34 remainder), and the review's regression risks.
  HD-48 (two-device radio) is **not** in this sweep; it has its own receipt
  (`docs/receipts/MESH_INTEROP_MOTO_BLU_2026-12-15.md`, still FAIL overall)
  and its own rerun.
- Format follows `docs/DEVICE_QA_BLU_B160.md` /
  `docs/DEVICE_QA_MOTO_G_2025.md`: exact gate command, result, what it
  proves, what it does not prove.

## 0. What is already proven, and what is not (read first)

- `docs/DEVICE_QA_BLU_B160.md` records a 15 Dec 2026 pass of the full
  instrumentation gate on the BLU B160V (Free and Pro, 63 executed OK,
  2 ignored) on the `field-audit-remediation` head, explicitly including
  `RecorderDurabilityDeviceTest` and an actual process-restart PID proof.
  The 16 Dec review's "never run on a device" line is therefore stale for
  the BLU. What remains unproven: the same test on **current `main`**,
  on the **Moto G (2025)**, and every **manual, service-level** behavior
  below (the instrumentation test simulates process death with a fresh
  coordinator over the same open store — it does not kill the app process,
  lock the vault mid-recording, or drive the real foreground service).
- JVM tests cover the logic for the UI findings. Rendered contrast,
  TalkBack/switch order, 320 dp / 200% text, full-screen insets, measured
  map height, and audio-stop behavior have no hardware evidence yet.
- Locked-vault recording is memory-only by design today. §8 gives the
  verdict and options; the sweep records the behavior as a **known
  limitation**, not as a pass against the audit's ideal.

## 1. Devices, safety, restore list

| Role | Device | Known serial (verify live) | Android / API |
|---|---|---|---|
| Primary | Moto G (2025) | `ZT4222BMWN` | 16 / 36 |
| Budget / second | BLU B160V | `7040016025040287` | 14 / 34 |

Rules for the whole session:

- Synthetic data only: test pins/tracks/journal entries with obvious
  `QA-` names. No real secret spots, no real SOS recipients.
- Install with `adb install -r` (signer-preserved, app data untouched).
  Do **not** `pm clear`, uninstall, or reset vault keys on Glenn's phones.
- Always target a serial: `adb -s <serial> …` (both phones may be plugged
  in at once).
- Production `FLAG_SECURE` stays on. If screenshots come out black, that
  is the secure window working — record measurements by eye / layout dump
  and say so; do not lift the flag to get prettier evidence.
- Write down every setting you change and restore it at the end (§7):
  location on/off, location permission level, notification permission,
  font scale, display density, TalkBack / Switch Access, headset pairing,
  red-light / theme mode, layer mode, automation consent.

## 2. Preflight — build and install (exact commands)

From a clean checkout of the commit under test (PowerShell: use
`.\gradlew.bat` and `$env:ANDROID_SERIAL`; bash shown):

```bash
git rev-parse HEAD            # record; expect 482712fb… or newer, note it
git status --porcelain        # must be clean; a dirty tree stamps -dirty
adb devices -l                # both serials present, state "device"
adb -s ZT4222BMWN    shell getprop ro.build.version.sdk   # expect 36
adb -s 7040016025040287 shell getprop ro.build.version.sdk # expect 34

./gradlew --max-workers=1 assembleFreeDebug assembleProDebug \
  assembleFreeDebugAndroidTest assembleProDebugAndroidTest
```

APKs land in `app/build/outputs/apk/{free,pro}/debug/` and
`app/build/outputs/apk/androidTest/{free,pro}/debug/` (one APK each —
that is the layout `tools/verify_android_vault.py` expects).

Install on one device (repeat per device; Free = `com.huntingdog`,
Pro = `com.huntingdog.pro`):

```bash
S=ZT4222BMWN   # or 7040016025040287
adb -s $S install -r app/build/outputs/apk/free/debug/*.apk
adb -s $S install -r app/build/outputs/apk/androidTest/free/debug/*.apk
adb -s $S install -r app/build/outputs/apk/pro/debug/*.apk
adb -s $S install -r app/build/outputs/apk/androidTest/pro/debug/*.apk
adb -s $S logcat -c           # clear before the session; dump on failure
```

## 3. HD-04 — automated device tests (exact commands)

### 3.1 Recorder durability, explicitly, both editions, both devices

Do not rely on the full gate to have run it: the required-names list in
`tools/verify_android_vault.py` does **not** include
`sessionSurvivesProcessDeathAndCommitsOnce`, so a green gate alone does
not prove this test ran. Run it by class and grep the output:

```bash
S=ZT4222BMWN
adb -s $S shell am instrument -w -r \
  -e class com.huntingdog.RecorderDurabilityDeviceTest \
  com.huntingdog.test/androidx.test.runner.AndroidJUnitRunner \
  | tee artifacts/recorder-$S-free.txt
adb -s $S shell am instrument -w -r \
  -e class com.huntingdog.RecorderDurabilityDeviceTest \
  com.huntingdog.pro.test/androidx.test.runner.AndroidJUnitRunner \
  | tee artifacts/recorder-$S-pro.txt
grep -E "test=sessionSurvivesProcessDeathAndCommitsOnce|OK \(1 test\)" \
  artifacts/recorder-$S-free.txt artifacts/recorder-$S-pro.txt
```

Gradle equivalent for one edition (sets the target via `ANDROID_SERIAL`):

```bash
ANDROID_SERIAL=$S ./gradlew :app:connectedFreeDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.huntingdog.RecorderDurabilityDeviceTest
```

**Pass:** `OK (1 test)` on Moto-Free, Moto-Pro, BLU-Free, BLU-Pro at the
recorded HEAD. The test proves, against the real SQLCipher vault: session
+ fixes persist, a fresh coordinator resumes the same session id, finish
commits exactly one 3-point track, and a second finish replays without a
second commit or duplicate rows. It does **not** prove actual process
death, the foreground service, GPS intake, or locked-vault behavior —
that is §4.

### 3.2 Other device tests that ride along

```bash
for C in FieldStatusUiTest NavigationDrawerUiTest UxAssetsDeviceTest \
         HardwareSensorDeviceTest; do
  adb -s $S shell am instrument -w -r -e class com.huntingdog.$C \
    com.huntingdog.test/androidx.test.runner.AndroidJUnitRunner
done
```

(`statusStripUsesRedNightSurfaceAndText`,
`fourTabsReachableInOrderAndSettingsDrawerOpensAndCloses`,
`mapToolsSheetHoldsSecondaryControls`, sensor-teardown + key-security
tests.) Run on both devices, Free edition minimum; Pro where time allows.

### 3.3 Full instrumentation gate (the BLU-doc command, now both phones)

```bash
python tools/verify_android_vault.py --serial ZT4222BMWN \
  --edition both --instrument-timeout 900 \
  --report artifacts/android-vault-moto.json
python tools/verify_android_vault.py --serial 7040016025040287 \
  --edition both --instrument-timeout 900 \
  --report artifacts/android-vault-blu.json
```

This installs both editions, runs the suite (excluding process-restart,
physical-telemetry, llama-benchmark and interop classes), asserts the
required test names, then does the real force-stop restart proof
(write PID ≠ read PID, token matched). **Pass:** `"status": "passed"` in
both reports; record executed/ignored counts verbatim (ignored GGUF tests
on a phone without shared models are expected, not a failure).

Do **not** use bare `connectedFreeDebugAndroidTest` as the acceptance
gate: it also runs mesh, GGUF, llama and physical-probe tests that need
staging this sweep does not provide, and its failures would not mean the
sweep failed.


## 4. HD-04 — manual service-level checks (the part no test covers)

Use a short outdoor walk (or a window with a real fix) so GPS fixes are
genuine. Note the track name, start time, and fix count for each run.
Run 4.1–4.3 on the Moto; 4.1 and 4.4 also on the BLU (budget device).

### 4.1 Happy path + double stop
Vault unlocked → start recording → walk until ≥5 fixes → partial save
(recording continues; snapshot appears, later fixes not in it) → stop from
the notification → toast **"Track saved"** → stop again from the banner /
dashboard. **Pass:** exactly one finished track with the expected points,
no duplicate partials from the double stop, banner gone on every tab.

### 4.2 Actual process death mid-recording
Start (vault unlocked), collect ≥3 fixes, then kill the app process:

```bash
adb -s $S shell pidof com.huntingdog        # record PID
adb -s $S shell am force-stop com.huntingdog
adb -s $S shell pidof com.huntingdog        # must be empty
```

Relaunch, unlock the vault. **Pass:** there is a discoverable in-app path
to the open session (recovery offer, resume, or stop-to-save) without
starting a new recording first; earlier fixes are present; it finishes
into exactly one track; and the recovered track does not draw a straight
line across the death gap (segment split). If the session only
re-attaches silently on the next record/stop action, or is not reachable
at all, record that verbatim as a finding — the coordinator supports
recovery (`recoverable()` / start-or-resume), so a missing UI path is a
real gap, not expected behavior.
Record PIDs before/after. Repeat once with `adb shell am kill
com.huntingdog` while backgrounded if force-stop semantics hide anything.

### 4.3 Lock mid-recording (regression risk: silent downgrade)
Start unlocked, collect fixes, lock the vault (lock control / relock on
backgrounding), keep walking 1–2 minutes, unlock, keep walking, stop.
**Pass:** while locked, the banner shows a growing "N fix(es) not saved"
count (fixes are counted dropped, not silently swallowed); after unlock
the recorder re-attaches to the same session, the locked interval is a
segment gap (no straight line across it), final toast is "Track saved",
and the saved track's missing interval matches the dropped count roughly.
**Fail** if the downgrade is invisible, the session forks into two
tracks, or "saved" is claimed for the locked interval.

### 4.4 Start and stop entirely while locked (known limitation)
Vault locked → start recording → walk ≥3 fixes → stop while still locked.
**Expected today:** toast **"Track not saved - the vault is locked. It is
kept in memory only until the app closes."**, no "saved" claim anywhere,
and after unlocking, no such track exists. Also record: did anything warn
*at start* that this recording would be memory-only, or only the dropped
-fix counter / final toast? (Code inspection: the banner shows dropped
fixes; no start-time locked warning was found. Confirm on device.)
Verdict to record: **disclosed limitation** (see §8), not a pass.

### 4.5 Pause/resume, GPS off, notification denied
Pause (fixes stop accruing, segment closes), resume (new segment), turn
GPS/location off mid-recording (unknown-location notification state, no
crash, no invented fixes), turn it back on. Deny notification permission
and repeat a short recording: banner must still show real state + Stop.
**Pass:** no straight line across pause/GPS gaps, state always readable
in-app, restore permissions after.

### 4.6 Automation consent (HD-27, landed #116 — verify on hardware)
With Recording automation **off** (default), send the public start intent
from adb / a test automation app: recording must be refused with the
toast naming All settings > Recording automation, and a live in-app
recording must not be disturbed. Turn consent **on**, repeat start /
pause / resume / partial-save / stop externally: banner shows real state
across tab changes and after relaunch. Opt out mid-automation-recording:
that recording stops; an in-app recording does not. Restore consent to
Glenn's preferred state and record which.

## 5. UI sweep — per finding

One row per check. Record device, edition, theme, and evidence (measured
value / verbatim copy / traversal order) in the receipt JSON. "Both"
means Moto + BLU; otherwise Moto primary, BLU spot-check.

| ID | Check (audit acceptance, device form) | Pass criteria |
|---|---|---|
| HD-01 | Pan far away, long-press point A, cancel; GPS off; tap Drop pin. Then repeat with a fresh precise fix B. Also indoors with only an approximate fix. | No coordinate from A and no 46.0/−94.5 default ever appears; fields empty when fix is stale/coarse/absent; with fix B the frozen coordinates + source + accuracy shown are B's. Approximate-only ⇒ empty fields (intended; note the UX feel). |
| HD-05 | Two synthetic peers, radios off: prepare SOS packs; also cancel, no-fix, no-peers, denied-permission, and one forced-failure recipient. Then (regression) try to send an already-SENT pack again. | Copy says prepare / nothing sent yet / zero sent; per-recipient PREPARED/SENDING/SENT/FAILED distinct; SENT reads "Handed to the radio - delivery is not acknowledged."; never implies dispatch or ack; SENT pack cannot be double-sent (or the re-send is explicit and recorded as a finding). |
| HD-07 | §6 measurement, both phones, portrait + landscape, panned camera, sheet open. | Full-screen hides banner/tabs/Hound, keeps camera + controls + credit; Back closes sheet first, then restores bars; measured clear map height recorded for both modes/phones (no audit threshold — Glenn judges the numbers). |
| HD-09 | Light, dark, red themes on the same screens: raised buttons + icon buttons in normal, pressed, disabled, selected, transparent/ghost states; focus indicator. | No dark-on-dark anywhere; light raised labels/icons are the pale `#E8F0EA` on `#2E3238` (token ratio 11.10∶1 — device check is rendered legibility of every state, not a re-measurement; if a screenshot is black from `FLAG_SECURE`, say so). |
| HD-13 | Tap Delete in journal, Vault pins, marker Details, marker Edit; cancel each; rotate with the dialog open; confirm one synthetic record per surface. Check mission + damaged-file removal too (audit's "extend after review" — unverified in #115). | Dialog names the exact record, Cancel is neutral and keeps editing context (incl. after rotation); only the intended record disappears, only after confirm. Record mission/damaged-file behavior as-is. |
| HD-14 | Indoors / GPS+compass degraded, then outdoors: watch heading tape and bearing guidance as heading quality changes; cover/rotate the phone. | No 0°/north badge from missing input, no lingering previous heading, magnetic-only never printed as true bearing, guidance falls back to absolute bearing alone. |
| HD-16 | TalkBack **and** Switch Access: reach north and center as separate controls; permission matrix — first grant, approximate-only, deny, deny-permanently, GPS off — recovering each time. (Audit asked Android 12 + newer; we have 14 + 16 — record that.) | Separate 48 dp north/center actions, no hidden double-tap; coarse+fine requested together for precision; approximate/denied/GPS-off copy explains recovery; manual placement still available. Restore permissions. |
| HD-21 | §6 settings: 320 dp width + 200% text; open every tools-sheet destination; long offline-pack name; 25 synthetic pins. | Nothing clipped or undiscoverable; no action depends on swiping an unlabeled horizontal row; offline-maps section auto-expands on missing/invalid pack; problem notices visible outside folds; pin count shown. |
| HD-22 | Hound reads a short response to completion; start a second capture immediately after. | Orb/status returns to idle on completion without pressing Stop; Stop is ahead of diagnostics; no stale "speaking" state. |
| HD-23 | Long utterance, then separately: Mute, End, Back, Home, lock/relock, headset removal (wired and/or Bluetooth), audio-focus interruption (call/other app), unavailable offline voice. | Audio really stops in every case, failure/focus-loss surfaces as text ("Audio focus lost. Audio stopped; use text."), nothing auto-restarts unexpectedly, speech stays opt-in. |
| HD-30 | Pan/zoom/tilt/rotate map, leave to Vault, open settings, return; also pan before first fix arrives. | Camera restored as left; first fix does not yank a deliberately panned view; explicit recenter still works; check behavior across lock/unlock. |
| HD-35 | TalkBack traversal: whole map screen, change layers, open/close sheets, return; inspect custom controls at 320 dp + large text. | Logical traversal order, every control reachable with role + toggle state + meaningful name, ≥48 dp targets, no overlap traps, no hidden gesture required. Record the traversal order verbatim. |
| HD-37 | Rotate mid-edit (journal draft, pin draft, sheet open, list scrolled); switch tabs and back; lock and unlock. | Drafts survive rotation, scroll position preserved, lock purges private drafts (and the UI says drafts are memory-only), nothing private resurrected after lock. |
| HD-41 | Invalid save, valid save, cancel, focus loss; Hound with a long model list; silent mode / haptics off; missing voice. | No success haptic/confirmation before a committed write; failed save never feels like success; Stop sits with mic/playback state, model paths folded away. |
| HD-34 / insets | Full night flow in red-light mode on both phones: cold launch, splash, permission prompt return, dialogs, embedded web page, map puck/heading/guidance/pins, system bars, full-screen map insets (notch/gesture bar), landscape. | No bright flash at launch/style-change/permission-return; red-family map elements distinguishable by shape/text, not hue alone; credit + controls clear of insets in full-screen. Record OEM scrim / API 31 splash behavior on the BLU (API 34) and Moto (API 36) verbatim — known partial. |

## 6. Measurements (HD-07 height, HD-21 geometry)

Record raw numbers; do not round them into a verdict.

```bash
adb -s $S shell wm size            # physical px
adb -s $S shell wm density         # physical dpi
adb -s $S shell uiautomator dump /sdcard/window_dump.xml
adb -s $S pull /sdcard/window_dump.xml artifacts/dump-$S.xml
```

- **Clear map height (HD-07):** from the layout dump bounds (or a ruler on
  a `FLAG_SECURE`-free debug verification capture if already available),
  record for each phone, portrait and landscape, normal vs full-screen:
  screen height dp, header/banner/tab-bar heights, credit-line height,
  and clear map height dp (= px × 160 / densityDpi) plus clear % of
  screen. Audit reference size is 360×800 dp; record the phones' actual
  dp size alongside.
- **320 dp / 200% (HD-21, HD-35):**
  `adb -s $S shell settings put system font_scale 2.0`, and set density so
  width = 320 dp: `density = width_px × 160 / 320`
  (`adb -s $S shell wm density <value>`). Run HD-21/HD-35, then restore:
  `adb -s $S shell wm density reset` and
  `adb -s $S shell settings put system font_scale 1.0` (or Glenn's prior
  value — record it first with `settings get system font_scale`).

## 7. Restore + teardown

- [ ] Font scale / density restored; TalkBack / Switch Access off (or as found)
- [ ] Location permission + GPS, notification permission as found
- [ ] Theme/red-light, layer mode + pack, automation consent as found
- [ ] Synthetic `QA-` pins/tracks/journal entries deleted; test peers removed
- [ ] Logcat dumped if anything failed:
      `adb -s $S logcat -d -v time *:E > artifacts/logcat-$S.txt`
- [ ] Receipt JSON (§9) written, statuses honest, limitations listed


## 8. Locked-vault recording — verdict and options (HD-04 remainder)

**Plain verdict: a code fix is technically possible, but there is no
safe drop-in fix to implement speculatively. Until Glenn picks a threat
model, this stays a disclosed limitation** — recording while the vault is
locked is memory-only, fixes are counted as dropped in the banner, stop
says "Track not saved - the vault is locked…", and a process death (or
app close) in that state loses the track. The audit's acceptance ("offer
recovery or a clear failure if the vault is locked") is met on the
clear-failure side; recovery is the open choice.

Why it works this way today (code, `main` `482712fb`):
`RecordingStoreProvider` holds the durable store + track sink only while
the vault is open; lock clears it. `TrackRecordingService` never opens
the vault itself — that is the app-lock invariant ("the vault database is
never opened while the lock is engaged"). The vault key itself is a
random 32-byte password wrapped by an AndroidKeyStore AES-256-GCM key
(`VaultKeyStore`, no user-authentication binding), so the lock is an
app-level gate, not a cryptographic one — which is exactly why the
options below differ in honesty, not just effort.

| Option | What it does | Risks / costs |
|---|---|---|
| **A. Keep disclosed limitation (today)** | Memory-only while locked; dropped-fix count; honest stop toast. | Locked-vault process death still loses the track. Zero new attack surface. |
| **B. Non-crypto guardrails** | Warn at record-start while locked ("vault locked — this track will not be saved unless you unlock"), warn on lock transition mid-recording, optionally offer one-tap unlock. Banner already shows dropped count. | Still loses data if ignored/killed; small, safe change; no crypto. Best interim step if A feels too quiet (confirm start-warning absence in §4.4 first). |
| **C. Block / auto-stop** | Refuse to start while locked, or auto-stop-and-finalize on lock. | Breaks automation-started recording and the "record now, unlock later" field flow; a lock during a long track ends it. Honest but hostile. |
| **D. Encrypted spool, Keystore key** | Append fixes to an AES-256-GCM spool file keyed by a dedicated AndroidKeyStore key (same pattern as the vault wrapping key and the HD-28 undo journal: Keystore subkey + `AtomicFile`); import into the vault on next unlock, then delete the spool. | **The lock becomes cosmetic for spooled tracks:** the key has no user-auth binding, so any code in the app process can decrypt anytime; a seized unlocked phone / forensic image with keystore access exposes precise location history that the user believed was behind the lock. Plus: torn-append framing, sequence/replay/dedup on import, quota + expiry for never-unlocked spools, metadata leakage (file size/timing = track length), consent interplay (automation recording while locked), and a second sensitive-data store to audit forever. |
| **E. Sealed spool (public-key)** | Spool encrypted to a public key whose private half lives only inside the vault; service can write but never read; import on unlock. | Cryptographically the honest version of D, but it is **new crypto design**: key generation/rotation/revocation, sealed-box construction, vault-schema home for the private key, recovery if the vault is reset, and the same framing/quota/expiry work as D. Not a VM-speculative change; needs Glenn's explicit go + design review. |
| **F. Service opens the vault while locked** | Persist directly; lock only gates UI. | Defeats the app-lock invariant and the decoy/lock story. Rejected. |

Recommendation: **A + B now** (disclosed, with a start-time warning if
§4.4 confirms none exists — that warning is a small follow-up PR, not
part of this checklist), and **E only if** Glenn decides locked recording
must survive process death, as its own designed work order. D should not
ship without Glenn explicitly accepting that the lock no longer protects
spooled location history. Nothing in this section is implemented by this
document.

## 9. Receipt template — QA D15, one JSON per run

One JSON file per run at `docs/qa/runs/<date>_<sha>.json`
(status: `pass | fail | flaky | quarantined`). A "run" here is one
device + one edition + one session; a two-phone sweep therefore produces
up to four JSONs, plus a short human receipt in `docs/receipts/`
summarizing them (what it proves / does not prove, per the existing
device-QA docs). Raw logs, dumps and screenshots stay in gitignored
`artifacts/`; record their SHA-256 in the JSON. Template — replace every
`<…>`, delete rows not run, never pre-fill a pass. Include one `findings` object per finding checked (HD-01, 05, 07, 09, 13, 14, 16, 21, 22, 23, 30, 35, 37, 41, HD-34-insets, HD-27-automation):

```json
{
  "schema": "huntingdog.device-acceptance/1",
  "date": "<YYYY-MM-DD>",
  "sha": "<full HEAD under test>",
  "status": "<pass|fail|flaky|quarantined>",
  "device": {
    "model": "<moto g - 2025 | B160V>",
    "serial": "<adb serial>",
    "android": "<16 | 14>",
    "api": "<36 | 34>"
  },
  "edition": "<free|pro>",
  "commands": [
    "<exact gradle/adb/gate commands as run>"
  ],
  "automated": {
    "recorderDurabilityDeviceTest": "<OK (1 test) | verbatim failure>",
    "fullGateReport": "<artifacts path + status + executed/ignored counts>",
    "otherDeviceTests": "<classes run + result>"
  },
  "findings": [
    {
      "id": "HD-04",
      "status": "<pass|fail|flaky|quarantined|known-limitation>",
      "evidence": "<PIDs, fix counts, verbatim toasts, track id/points>",
      "measurements": {}
    },
    {
      "id": "HD-07",
      "status": "<…>",
      "evidence": "<…>",
      "measurements": {
        "screenDp": "<W×H>",
        "clearMapHeightDpNormal": "<n>",
        "clearMapHeightDpFullscreen": "<n>",
        "clearPercentFullscreen": "<n>"
      }
    }
  ],
  "artifacts": [
    { "path": "artifacts/<file>", "sha256": "<hash>" }
  ],
  "settingsRestored": true,
  "limitations": [
    "<e.g. locked-vault recording memory-only (known limitation, §8)>",
    "<e.g. screenshots black under FLAG_SECURE; contrast judged by eye>"
  ]
}
```

A finding with no row, or a row with no evidence, did not happen. A
`fail` recorded verbatim is a successful sweep; a `pass` without the
command output / measurement behind it is not.
