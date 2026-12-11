# Gaia 7G — Activity taxonomy as shipped JSON (REA wave 4, item 07)

Source: REA pass-2 report §7 pattern 7G + `~/workspace/huntingdog/rea/pass2-workers/gaia-gps-decomp.md`.
Gaia GPS 2025.5 (`com.trailbehind.android.gaiagps.pro`) ships `assets/activities.json`
(v4): 63 activities in 9 categories, each with a dotted id, display name, an
`old_ids` migration list, and `category` / `onboarding` / `track` flags; the
activity selects the default map stack from `defaults_activity` in the map
catalog. The taxonomy is data, not code.

Verdict: **ideas-only (proprietary, understanding-only)**. No Gaia code, no
Gaia list: the 63-activity list was NOT copied. HuntingDog's taxonomy is
hunting/outdoors-scoped and authored fresh. Only the shape transfers.

## What landed

| File | Contents |
| --- | --- |
| `app/src/main/assets/map/activities.json` | Taxonomy v1: 5 categories (`hunting`, `fishing`, `scouting`, `trapping`, `outdoors`), 12 activities, one onboarding pick per category, all `track: true`, all `old_ids: []` (fresh v1 — no renames yet). |
| `app/src/main/java/com/huntingdog/core/map/ActivityTaxonomy.kt` | Pure-Kotlin loader + model (`ActivityTaxonomy`, `ActivityCategory`, `ActivityDefinition`). Strict validation at parse: version 1, dotted ids, unique ids, known categories, `old_ids` never colliding with a current id, never claimed twice. `resolve()` migrates an old id to its current activity. No Android dependency, so the JVM tests parse the shipped asset directly. |
| `app/src/main/java/com/huntingdog/ui/map/ActivityMapDefaults.kt` | Activity → default map stack. `defaultLayerMode(taxonomy, activityId)` maps the activity's `default_layer_mode` to a `MapLayerMode`; unknown id, unknown mode, or unparsable asset all fall back to `STREET` (today's default), never a crash. |
| `app/src/main/java/com/huntingdog/ui/UiPreferences.kt` | `UiSettings.activityId: String?` persisted as `activity=<dotted id>` in `ui_preferences.txt` (blank = none). Deliberately NOT Room: the taxonomy is a shipped asset and the selection is a plain preference. Room stays at v6 (Migration 5→6, Plan D tombstones — verified on main `bd647a38`; no migration needed or added). |
| `app/src/main/java/com/huntingdog/ui/HuntingDogApp.kt` | Holds the `activityId` state, persists it with the other UI settings, passes it to `MapScreen`, and adds an Activity picker (the 5 onboarding picks + None) to User settings, showing the default layers the pick selects. The picker hides itself if the taxonomy fails to load. |
| `app/src/main/java/com/huntingdog/ui/map/MapScreen.kt` | New `activityId` param. The initial layer mode comes from the activity's default, keyed on `activityId` so changing the activity re-applies its default; a manual layer switch afterwards is kept until the activity changes. |
| `app/src/test/java/com/huntingdog/core/map/ActivityTaxonomyTest.kt` | Fixture parse, `old_ids` migration, unknown-id null, onboarding filter, and rejection of wrong version / duplicate id / unknown category / non-dotted id / old-id collisions / blank name / missing default. Plus shipped-asset checks: 12 activities, 5 categories, 5 onboarding picks, all trackable, defaults restricted to TOPO/SATELLITE (see below). |
| `app/src/test/java/com/huntingdog/ui/map/ActivityMapDefaultsTest.kt` | Activity → its mode, old-id migration, unknown/null/blank → STREET, unknown mode name → STREET, every shipped activity's default is a real `MapLayerMode`. |
| `app/src/test/java/com/huntingdog/ui/UiPreferencesTest.kt` | Activity round-trip (encode/decode and save/load), blank/missing → null, overlong truncation. |

## The defaults, and why no activity defaults to STREET or OFFLINE

- TOPO (terrain/contours matter): deer stand, upland, turkey, small game,
  stream fishing, trap line, hike, camp.
- SATELLITE (seeing actual water/cover matters): waterfowl, open-water and
  ice fishing, scouting.
- STREET: no HuntingDog activity is better served by street tiles than by
  TOPO/SATELLITE, so v1 uses it only as the no-activity fallback.
- OFFLINE: needs an installed pack; defaulting a fresh install to it would
  show an empty map. It must never be a first-run default. (Follow-up below.)

## Wired, and what is deliberately not wired

Wired: pick an activity in User settings → the map opens on that activity's
default layers; the pick persists across restarts; changing the activity
re-applies its default.

Not wired (follow-up, not in this PR):

- **No first-run onboarding screen.** There is no onboarding flow on main;
  the picker lives in User settings. A first-run screen offering the 5
  category picks is the natural home for the "single onboarding decision"
  once one exists.
- **Non-onboarding activities are not pickable in the UI.** All 12 are in
  the JSON and resolve; the settings picker shows only the 5 onboarding
  picks. A full activity list (e.g. per-category in the picker) is follow-up.
- **Defaults live inline, not in a catalog.** Gaia puts per-activity stacks
  in the catalog's `defaults_activity`. There is no catalog on main yet
  (wave-4 item 01 is unplaced); when it lands, the defaults should move
  there and `default_layer_mode` becomes the fallback.
- **OFFLINE default when a pack is installed.** Once a pack is selected
  (`FieldState.selectedMapPackId`), an activity could default to OFFLINE
  instead of its live mode. Needs the pack check at resolve time; not done
  here because it would change first-run behaviour for existing pack users.
- **Per-activity overlays.** Gaia's stacks are multi-layer (e.g.
  backcountry-ski → snotel + snow depth + avalanche). HuntingDog has no
  overlay model on main yet; the v1 default is a single `MapLayerMode`.
  When overlays exist (item 01 catalog / item 06 presets), extend the
  activity entry with a `default_overlays` list.
- **Track-type defaults.** All 12 activities are `track: true`, but nothing
  yet consumes the flag to pre-configure `TrackRecordingService` (e.g.
  per-activity recording defaults). Follow-up with the recording work.
- **Preset wiring (item 06).** Gaia presets are the saved named stacks; the
  activity default could one day select a preset instead of a bare mode.
  Item 06 (Room presets) is the other half of that; not merged yet.
