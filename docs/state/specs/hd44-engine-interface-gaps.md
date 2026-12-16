# HD-44 follow-up specs: engine/interface gaps named by the feature matrix

Field audit HD-44 ("Feature engines are ahead of the interface"). #115 published
`docs/FEATURE_MATRIX.md`; the 2026-12-16 reconciliation corrected its stale rows
against `main` after #115/#116/#117/#118 and verified the four gaps below are
**still real on main** (none is already shipped). Each is specced here so it is
not silently dropped. Do not implement them as one PR — finish one end-to-end
capability at a time (audit acceptance), updating the matrix row in the same
change. A row is promoted only when entry -> storage -> restore after process
restart -> error -> entitlement all trace, with a focused test.

Verified state at spec time (main `482712fb`):

- Selector: `MapLayerMode` has exactly 4 entries (`LiveMapStyle.kt`); catalog
  seed v1 has 12 layers / 10 sources / 3 basemaps (`docs/LAYER_CATALOG.md`),
  every `url_template` NULL.
- Presets: `MapPreset.kt` header states no UI, nothing applies a preset;
  `MapScreen.kt` contains no preset reference. Tables exist at schema v9.
- Wind: `windSettings` and `idealWindDirections` are `@Ignore` body vars in
  `VaultModels.kt`; schema is v9, so the next migration slot is `9->10`. The
  `6->7` coordination note in `VaultModels.kt` is stale and must be corrected
  by whichever PR takes the `9->10` slot.
- Pin groups: `PinGroup`/`PinGroupPolicy` exist, no Room entity in
  `VaultDatabase` (entities list, v9), `groupId` is `@Ignore`.

## HD44-1 — Layer selector vs 12-layer catalog

**Scope.** Replace/augment the 4-mode selector so the catalog's basemaps
(topo/aerial/hybrid) and toggleable data layers are reachable from the map,
with per-layer visibility persisted and restored after process restart
(extend `MapLayerPreferences`, which today stores mode + pack id per
activity). Offline packs remain a separate mode with pack-id restore (HD-06).
Layers whose source has no endpoint must render as unavailable + explanation,
never a pending spinner.

**Acceptance.**
- Every catalog layer/basemap is either selectable/toggleable or shown
  unavailable with the reason (no endpoint, zoom band, pack missing).
- Selection + data-layer toggles survive process restart and activity switch;
  offline re-entry never silently returns to live tiles (HD-06 regression).
- Always-visible provider credit (HD-08) stays correct for every newly
  reachable source; `mapCreditLine` tests extended per source.
- JVM tests for preference round-trip + unavailable-layer states; device
  check of rendered stack on Moto + BLU.

**Dependencies / decisions.**
- Tile endpoints: seed `url_template`s are NULL by design (no URL invented).
  Wiring live endpoints needs the HD-08 per-provider terms/URL/cache/client-ID
  review first — Glenn/distribution decision, blocks live data layers.
- Catalog sync service (fetch side) is separate follow-up; selector must work
  against the shipped seed alone.
- Entitlement: catalog `tier` is data only today; any Free/Pro gating of
  layers is a new Glenn decision, not assumed here.

## HD44-2 — Map presets workflow

**Scope.** Create / rename / reorder layers (opacity per layer) / apply /
delete for `MapPresetDocument`, persisted in the existing v9 tables
(`map_presets`, `map_preset_layers`, `map_overlays`). Applying a preset sets
the live map stack (basemap + data layers + opacities) through the HD44-1
selector state. Preset picker entry point on the map top bar / layer menu.

**Acceptance.**
- Full loop on device: create from current stack -> restart -> apply ->
  stack matches (order + opacity); edit/reorder/delete round-trip.
- A preset referencing a catalog `sourceId` that no longer resolves (or has
  no endpoint) applies the rest and names the skipped layer — no crash, no
  silent drop.
- Repository + apply-state JVM tests; matrix row promoted only with the
  restart trace above.

**Dependencies.** HD44-1 (a preset can only apply what the selector can
represent; until then presets would be authorable but not applicable — do
not ship that half). No schema change expected (v9 tables already landed,
migration-fixture covered by #118). Preset-over-mesh sharing is out of scope.

## HD44-3 — Wind persistence migration

**Scope.** Persist per-pin wind data across process restart: one column (or
JSON column) on `tactical_pins` carrying both `windSettings` and
`idealWindDirections` — they are the same user-entered data and must share
one representation (per the `VaultModels.kt` note). Migration `9->10`,
regenerated `10.json` schema export, `@Ignore` removed, `copy()` re-apply
hacks retired for these fields. Exchange formats (KML/GPX/codec) keep working
unchanged. Correct the stale `6->7` comment in the same PR.

**Acceptance.**
- Populated v9 fixture upgrades to v10 with pins/journal/tracks intact
  (extend the #118 fixture pattern; add to required-instrumentation list).
- Wind rule set in editor -> process restart -> still set, details/readout
  and Top Stands ranking use the persisted value.
- Import/export round-trip preserves wind data; legacy archives without it
  import with wind unset.
- Migration + codec JVM/device tests green in both editions.

**Dependencies.** Shares the `9->10` slot decision with HD44-4 (and the
`@Ignore` mesh `glyph` field): coordinate so one migration carries all
agreed columns/tables, or explicitly sequence `9->10` then `10->11`. Needs
the Android toolchain for schema export (identity hash cannot be
hand-written). Coordinate with HD-45 fixture suite ownership.

## HD44-4 — Pin-group table + sharing completion

**Scope.** Room entity/table for `PinGroup` (id, name, description, tags,
parentId, visibility/access, timestamps), persisted `groupId` on pins,
group CRUD UI (create/rename/nest/delete, assign pins), and completion of
group-dependent sharing: effective visibility = most restrictive of pin and
ancestor chain (`PinGroupPolicy`), unresolved membership resolves to a
definite state (allowed / blocked + reason), never endless Loading.
Deleting a group detaches pins (never deletes pins) and journals the
deletion per the existing FavoriteGroupTree design.

**Acceptance.**
- Group + membership survive process restart; nested-group visibility chain
  enforced in export/share paths (`PinShareGate` groupKnown path covered).
- Sharing a pin in a private group is blocked with explanation; sharing
  after group deletion/rename behaves per policy; no Loading state can
  persist unresolved.
- Populated-fixture migration test (as HD44-3) + policy/share JVM tests;
  matrix row moves Unavailable -> Partial/Shipped only on the full trace.

**Dependencies.** Migration slot coordination with HD44-3 (above). Group
sync over mesh / delta journal is a separate decision — local persistence
first. Entitlement (Free pin/group limits) needs a Glenn decision before
any limit is enforced.

## Sequencing recommendation

1. HD44-3 + HD44-4 migration coordination first (one `9->10` decision),
   since both are storage-only and unblock honest matrix rows.
2. HD44-1 selector (gated on HD-08 provider-terms decision for live
   endpoints; offline/catalog-only layers can land before it).
3. HD44-2 presets last — it applies through HD44-1.
