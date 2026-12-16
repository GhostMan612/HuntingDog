# Supported-feature matrix

Field audit HD-44. A capability is **Shipped** only when its entry point, storage,
restore after process restart, error path and entitlement path have all been traced.
Anything less is **Partial** with the missing piece named, or **Unavailable** - an
unavailable feature must say so and explain, never sit in an endless pending state.

Last reconciled against `main` 2026-12-16 (after #115, #116, #117, #118). The
four engine/interface gaps this matrix names are specced, not silently dropped,
in [`docs/state/specs/hd44-engine-interface-gaps.md`](state/specs/hd44-engine-interface-gaps.md).

| Capability | Entry point | Storage / restore | Status | Known limit |
| --- | --- | --- | --- | --- |
| Map layers (live) | Map top bar layer menu | `MapLayerPreferences` (mode + pack id, per activity) | Partial | The visible selector exposes four fixed modes (`MapLayerMode`: Street/Topo/Satellite/Offline) while the bundled catalog has 12 layers / 3 basemaps (`AndroidLayerCatalog`, seed v1). Full-screen map and instrument de-duplication landed in #115 (HD-07); measured clear map height on both phones is still owed. Gap spec: HD44-1. |
| Map layers (offline packs) | Map tools -> Offline maps | `map_packs/` + `TilesetRefcountRegistry` | Shipped | One registered pack on Free; pack style failures fall back to local markers with a visible error. |
| Map presets | none yet (no UI) | `map_presets` / `map_preset_layers` / `map_overlays` (v9) | Partial | The Room model and repository exist (`MapPreset.kt`); there is no create/reorder/apply workflow and nothing applies a preset to the live map stack. Gap spec: HD44-2. |
| Location / GNSS | Map puck, pin entry | none (live) | Shipped | Coarse network fixes are accepted only without a fine grant; freshness is one rule (`FixFreshness`) across guidance, measurement and pin entry. |
| Pin capture | Drop pin / long-press | `tactical_pins` (SQLCipher) | Shipped | A precise fix is frozen at tap; with no fix the fields stay empty rather than reusing an old point. |
| Pin zones (geofence) | Pin editor | `geofence_json` column (v8) | Partial | Visual shape only: crossing logic exists but no active event consumer, so notification switches are hidden and stored flags deliver nothing (HD-18). |
| Ideal wind / per-pin wind rule | Pin editor / details | `@Ignore` fields (not persisted) | Partial | Normalized in memory and exchange formats; `windSettings` and `idealWindDirections` are lost on process restart. Persistence needs a migration — the next slot is `9->10` (the `6->7` note in `VaultModels.kt` is stale: 6->7 shipped recording tables, 7->8 geofence, 8->9 presets). Gap spec: HD44-3. |
| Pin groups | Settings (unavailable + explanation) | none (model only) | Unavailable | `PinGroup` has policy code but no Room table and `groupId` is `@Ignore`; sharing through a group cannot be completed and unresolved membership must not sit in Loading. Gap spec: HD44-4. |
| Track recording | Notification / in-app controls | `recording_sessions` / segments / fixes / waypoints (v7) | Partial | Fixes persist and stop commits the track into the vault (HD-04); `RecorderDurabilityDeviceTest` exists but its device execution is still owed, partial save is export-only, and while the vault is locked recording is memory-only (disclosed in UI). |
| Recording automation API | Exported service, `com.huntingdog.api.ACTION_TRACK_RECORD_*` | same as above + consent store | Shipped | Consent-gated since #116 (HD-27): automation is OFF by default, including on existing installs, until opted in at All settings > Recording automation; while off, all five public actions are refused. With consent on, any installed app can drive the recorder — no per-app approval (future decision). See `docs/rea/track-partial-save-public-api.md`. |
| Mesh transport | Mesh sheet | `mesh_peers` / `mesh_ledger` (v3) | Shipped | Two-device radio readiness is still unproven on the current build — the 2026-12-15 Moto/BLU run is receipted FAIL (HD-48). |
| SOS packs | Mesh sheet | pending packs in memory + ledger on send | Partial | Preparing is not sending; per-recipient states now say so (HD-05), but there is no delivery acknowledgement. |
| Vault transfer | Vault tab -> Encrypted transfer | `.hdvault` file + import preview + sealed undo journal | Shipped | Decrypt-to-preview with per-record keep/replace (HD-28, #115) and durable sealed undo re-offered after restart; since #117 undo is per-record — records edited or deleted since the import are kept as-is and counted, never overwritten wholesale. Known limits: persona restore is not part of undo; clearing a zone stays a local editor action (HD-11). |
| App lock | Settings drawer | `AppLockStore` (Keystore) | Shipped | Biometric is a UI gate; the vault is never opened while locked, which also stops recorder persistence while locked. |
| Billing / trial | Settings drawer (Free only) | `TrialClockStore` + Play Billing (Free) | Partial | Play Billing is unavailable on sideloaded builds; the local trial works offline; Pro has no billing SDK at all. Store-sandbox receipt verification still owed (HD-42). |
| Atlas reference | Atlas tab | bundled seed database (read-only) | Shipped | Seed content is small (4 seasons, 3 fishing records, 2 land centers, 14 guides); search/filter landed in #115 (HD-38, `AtlasReferenceSearchTest`). |
| DNR mini-browser | Atlas cards | none | Shipped | HTTPS-only, official-host allowlist, offline fallback with a distinct TLS-error state. |
| Survival guides | Survival tab | bundled catalog | Shipped | One-tap clear and stable session category list landed in #115 (HD-39); an empty result is no longer a trap. |
| Hound AI (GGUF) | Hound orb sheet | app-private models + Shared GGUF Store | Partial | Native inference works on the Moto; voice-session completion and single-owner mute/focus semantics landed in #115 (HD-22/HD-23) — headset/background device checks still owed. |
| Journal | Vault tab | `field_journal_entries` | Shipped | Deletion is a hard delete behind a confirmation; no undo. |

## Rules for promoting a row

1. Trace entry -> storage -> restore after process restart -> error -> entitlement.
2. Add a focused test for the capability (the JVM gate requires the capability suites).
3. Update this table in the same change; never promote a row on a build that merely compiles.
