# Supported-feature matrix

Field audit HD-44. A capability is **Shipped** only when its entry point, storage,
restore after process restart, error path and entitlement path have all been traced.
Anything less is **Partial** with the missing piece named, or **Unavailable** - an
unavailable feature must say so and explain, never sit in an endless pending state.

| Capability | Entry point | Storage / restore | Status | Known limit |
| --- | --- | --- | --- | --- |
| Map layers (live) | Map top bar layer menu | `MapLayerPreferences` (mode + pack id, per activity) | Partial | The visible selector exposes four fixed modes while the bundled catalog has 12 layers / 3 basemaps (`AndroidLayerCatalog`). Full-screen map toggle and instrument de-duplication are HD-07 work. |
| Map layers (offline packs) | Map tools -> Offline maps | `map_packs/` + `TilesetRefcountRegistry` | Shipped | One registered pack on Free; pack style failures fall back to local markers with a visible error. |
| Map presets | Map top bar (partial) | `map_presets` / `map_preset_layers` / `map_overlays` (v9) | Partial | The Room model exists; there is no complete create/reorder/apply workflow yet. |
| Location / GNSS | Map puck, pin entry | none (live) | Shipped | Coarse network fixes are accepted only without a fine grant; freshness is one rule (`FixFreshness`) across guidance, measurement and pin entry. |
| Pin capture | Drop pin / long-press | `tactical_pins` (SQLCipher) | Shipped | A precise fix is frozen at tap; with no fix the fields stay empty rather than reusing an old point. |
| Pin zones (geofence) | Pin editor | `geofence_json` column (v8) | Partial | Visual shape only: crossing logic exists but no active event consumer, so notification switches are hidden and stored flags deliver nothing. |
| Ideal wind / per-pin wind rule | Pin editor / details | `@Ignore` fields (not persisted) | Partial | Normalized in memory and exchange formats; persistence needs a migration that the `6->7` slot note in `VaultModels.kt` tracks. |
| Pin groups | Settings | none (model only) | Unavailable | `PinGroup` has policy code but no Room table; sharing through a group cannot be completed. |
| Track recording | Notification / public intent API | `recording_sessions` / segments / fixes / waypoints (v7) | Partial | Fixes persist and stop commits the track into the vault (HD-04), but partial save is export-only and there is no instrumentation acceptance test. |
| Recording automation API | Exported service, `com.huntingdog.api.ACTION_TRACK_RECORD_*` | same as above | Shipped | Any installed app can send the intents by design (`docs/rea/track-partial-save-public-api.md`); the user-facing consent surface is HD-27 work. |
| Mesh transport | Mesh sheet | `mesh_peers` / `mesh_ledger` (v3) | Shipped | Two-device radio readiness is still unproven on the current build (HD-48). |
| SOS packs | Mesh sheet | pending packs in memory + ledger on send | Partial | Preparing is not sending; per-recipient states now say so (HD-05), but there is no delivery acknowledgement. |
| Vault transfer | Vault tab -> Encrypted transfer | `.hdvault` file + import preview | Partial | Import previews conflicts and keeps local by default (HD-28); per-record resolution and durable undo remain. |
| App lock | Settings drawer | `AppLockStore` (Keystore) | Shipped | Biometric is a UI gate; the vault is never opened while locked, which also stops recorder persistence while locked. |
| Billing / trial | Settings drawer (Free only) | `TrialClockStore` + Play Billing (Free) | Partial | Play Billing is unavailable on sideloaded builds; the local trial works offline; Pro has no billing SDK at all. |
| Atlas reference | Atlas tab | bundled seed database (read-only) | Shipped | Seed content is small (4 seasons, 3 fishing records, 2 land centers, 14 guides); card filtering is HD-38 work. |
| DNR mini-browser | Atlas cards | none | Shipped | HTTPS-only, official-host allowlist, offline fallback with a distinct TLS-error state. |
| Survival guides | Survival tab | bundled catalog | Shipped | Search/category can trap an empty result (HD-39). |
| Hound AI (GGUF) | Hound orb sheet | app-private models + Shared GGUF Store | Partial | Native inference works on the Moto; voice playback ownership and mute semantics are HD-22/HD-23 work. |
| Journal | Vault tab | `field_journal_entries` | Shipped | Deletion is a hard delete behind a confirmation; no undo. |

## Rules for promoting a row

1. Trace entry -> storage -> restore after process restart -> error -> entitlement.
2. Add a focused test for the capability (the JVM gate requires the capability suites).
3. Update this table in the same change; never promote a row on a build that merely compiles.
