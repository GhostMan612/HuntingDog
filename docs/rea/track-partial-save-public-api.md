# Track recording: partial save + public intent API (Locus 9A)

**Source:** Locus Map 4.37.1, REA pass-2 pattern 9A
(`rea-pass-2-2026-12-07.md` §9, worker report
`rea/pass2-workers/locus-map-decomp.md`). Locus Map is proprietary —
**ideas-only**: this is a fresh Kotlin reimplementation from the behavioral
spec. No decompiled code, no Locus strings, no Locus package names. What
Locus adds over the Organic Maps shape already in
`TrackRecordingService` (#44): partial save, waypoint-during-recording,
external API control, auto-export. This PR implements **partial save +
external API control**; waypoint-during-recording and auto-export are
follow-ups (see below).

## Partial save

A recording in progress can be saved/exported partway without stopping it.

- `TrackRecordingStateMachine.snapshot(nowUtcMs, name)` returns a detached
  copy of the track so far (own id, own point list) or null when idle / fewer
  than two points. The session keeps recording; fixes accepted afterwards
  never appear in an earlier snapshot. A snapshot while paused returns the
  points so far; the session stays paused.
- The service publishes each snapshot on `TrackRecordingService.lastPartialSave`
  (a `StateFlow<BreadcrumbTrack?>`) and counts them on `partialSaveCount`.
  Snapshots are named `Breadcrumb track (partial N)`.
- Save guard (Locus: "track save is currently in progress, another request
  canceled"): a second partial-save request arriving while one is in flight is
  canceled with a toast instead of queuing. A request with nothing to save yet
  reports that instead of publishing.
- A snapshot is a valid `BreadcrumbTrack` — it satisfies
  `SpatialExchangeCodec.validateTrack`, so it exports as GeoJSON / GPX without
  further shaping (covered by `TrackRecordingStateMachineTest`).

## Pause / resume

The public PAUSE action needs a pause, so the state machine gains one:

- `pause()` / `resume()` on `TrackRecordingStateMachine` (`IDLE / RECORDING /
  PAUSED`). While paused, fixes are dropped before the acceptFix gate, the
  duration clock freezes, and the points so far are kept. `stop()` from paused
  returns the finished track.
- A pause is a gap in time, not in space: the pre-pause fix stays the segment
  anchor, so the gap leg counts toward distance (the rendered polyline
  connects the fixes either way), while duration excludes paused time.
- `start()` while paused returns false and keeps the session — a plain start
  never silently wipes a paused session; only RESUME resumes it.
- The foreground notification retitles to "Track recording paused" while
  paused. The location listener stays subscribed during a pause, so resume is
  instant.
- `TrackRecordingService.isPaused` (`StateFlow<Boolean>`) lets the UI observe
  the paused state instead of assuming it.

## Public intent API

The service is exported with an intent-filter for five actions (the
`com.huntingdog.api` namespace is HuntingDog's own — Locus uses
`locus.api.android.ACTION_TRACK_RECORD_*`). Any app can send these, e.g.
from Tasker or another automation app, **but only after the user opts in**
to recording automation (off by default, HD-27 — see the consent gate
below); while opted out they are refused:

| Action | Effect |
| --- | --- |
| `com.huntingdog.api.ACTION_TRACK_RECORD_START` | Starts recording (same path as the in-app start; foreground service, location permission re-checked) |
| `com.huntingdog.api.ACTION_TRACK_RECORD_PAUSE` | Pauses the session; no-op when nothing is recording |
| `com.huntingdog.api.ACTION_TRACK_RECORD_RESUME` | Resumes a paused session; no-op unless paused |
| `com.huntingdog.api.ACTION_TRACK_RECORD_STOP` | Saves the finished track (published on `lastCompletedTrack`) and stops the service |
| `com.huntingdog.api.ACTION_TRACK_RECORD_PARTIAL_SAVE` | Partial save (published on `lastPartialSave`); recording continues |

```sh
adb shell am startservice -a com.huntingdog.api.ACTION_TRACK_RECORD_START \
  -n com.huntingdog/.core.sensors.TrackRecordingService
adb shell am startservice -a com.huntingdog.api.ACTION_TRACK_RECORD_PARTIAL_SAVE \
  -n com.huntingdog/.core.sensors.TrackRecordingService
adb shell am startservice -a com.huntingdog.api.ACTION_TRACK_RECORD_STOP \
  -n com.huntingdog/.core.sensors.TrackRecordingService
```

Notes:

- RESUME is a HuntingDog addition — Locus's published set has no resume
  action, and pause without resume is unusable from outside.
- A no-op action sent to a service with no live session does not leave the
  service lingering (`stopSelf()` on the idle path).
- The in-app companions `startRecording / pauseRecording / resumeRecording /
  stopRecording / partialSave` use internal actions carrying a per-process
  token only this app's code can mint; they never depend on automation
  consent, and an outside app guessing an internal action string cannot
  present the token. A null or unknown action is refused — it no longer
  falls through to a start.

## Consent gate (HD-27)

Exporting the service is deliberate — it mirrors Locus's published API — but
the public actions are now a deliberate user decision, per field audit
HD-27. **Recording automation is OFF by default** (the audit left the
default open; consent-first was chosen, so existing installs also start
opted out). While off, every public action above is refused with a toast
naming the settings path, and a refusal never disturbs a live in-app
recording. The opt-in/opt-out surface is All settings > Recording
automation, which states the scope plainly: with consent on, **any
installed app can start, pause, stop, or snapshot a location recording** —
there is no per-app approval and no caller authentication. Turning consent
off also stops a live recording an outside app started; an in-app recording
is left alone. The service still re-checks `ACCESS_FINE_LOCATION` on every
start command, and recording state plus Stop stay visible on every tab
(the HD-27 banner) even when notifications are denied.

Integration-permission review (HD-27): no custom permission
(`com.huntingdog.permission.TRACK_RECORD_CONTROL`, `signature` or `normal`)
guards the service. A `signature` permission would break third-party
automation outright, and a `normal` one is granted to any app that declares
it, so neither replaces consent; the consent gate is the control. If
per-app approval is ever wanted, that is a new decision for Glenn, not a
silent change.

## Follow-ups (not in this PR)

- UI: persist `lastPartialSave` to the vault / offer export (GeoJSON / GPX via
  `SpatialExchangeCodec` / `GpxLogger`) while the session continues; record
  button observing `isPaused`; a pause/resume action in the notification.
- Waypoint-during-recording (Locus 9A third item): add a waypoint / current
  location mid-track.
- Auto-export on finish (Locus 9A fourth item): a finished track exports
  itself per a preference, without user action.
- Widget start path (Organic Maps starts recording from the home-screen
  widget).
- Per-app automation approval, if Glenn ever wants it (see consent gate above).
