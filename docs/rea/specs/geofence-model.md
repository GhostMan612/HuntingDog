# Geofence Model — Design Spec (REA auto-copy, Meshtastic pattern 1B)

**Status:** SPEC ONLY — no code in this PR. Build-ready design for a future implementation PR.
**Source pattern:** Meshtastic waypoint geofences, REA pass 1 pattern 1B
(`~/workspace/huntingdog/rea/rea-pass-1-2026-12-07.md`).
**Base:** `main` `5789185a01217e956a053bdd0175a1fc16a999c1`.
**Date:** 2026-12-07.

## 0. License and provenance — read first

- **Meshtastic is GPL-3.0. HuntingDog is MIT.** This spec is **ideas-only**.
- **No Meshtastic code was pasted or quoted** in this spec beyond short
  behavioral descriptions of what the observed design does. Any future
  implementation must be written from scratch in HuntingDog's own code.
- If HuntingDog is ever relicensed to GPL-3.0, this verdict changes; until
  then the Meshtastic source remains reference only.
- This spec describes observable behavior only: a circle region, a box
  region, OR semantics, one shared decode function, a (0,0) coordinate
  guard, icon code-point validation with fallback, and box-corner
  normalization. Nothing here is copied text from the Meshtastic source.

## 1. Problem

HuntingDog has **no geofence concept today**. Verified against `main`
`5789185a`:

- `VaultPin` (`app/src/main/java/com/huntingdog/data/vault/VaultModels.kt`)
  carries a pin type (9 values), title, latitude/longitude, altitude,
  facing bearing, visibility (`PRIVATE_VAULT` / `TRUSTED_MESH` /
  `EXPORTABLE`), trap-check fields, notes, and timestamps. It has **no
  geofence field and no icon field**.
- `PinSharePayload` (`core/mesh/MantlePacketCodec.kt`) shares pins over the
  mesh as a plain list of `VaultPin` — so a geofence attached to a pin today
  would have nowhere to travel.
- `QrPinPackCodec` (`core/mesh/QrPinPackCodec.kt`) packs a signed mesh
  envelope as Base64URL text under the `HDM1.` prefix (90,000-character
  cap) — the QR path carries whatever the envelope carries, nothing more.
- `MapScreen.kt` (`ui/map/MapScreen.kt`) renders pins through
  `NativeMapCanvas` and edits them in `PinDropSheet`; icons come from the
  fixed per-type drawable lookup `PinIconCatalog.drawableFor(pin.type)`.
  There is no ground-polygon overlay of any kind.

The gap this spec fills: **tactical-pin alert / exclusion zones** — a
stand, trap, camp, or hazard pin that defines a region around itself, so
the app can raise a crossing alert when the device enters or leaves that
region, and so the region is visible on the map and editable in the pin
sheet. The design below is the smallest model that serves all three
consumers (alert engine, map overlays, editor) without letting them drift
apart.

## 2. Model

### 2.1 Shapes

A geofence is a region attached to one pin, made of **a circle and/or a
box**. Either shape may be present; at least one must be present for a
geofence to exist at all. A pin with neither shape has no geofence
(`null`, not an empty region).

**Circle.** A centre (latitude/longitude in decimal degrees) and a radius
in whole metres. A point is inside the circle when its **great-circle
distance** to the centre is less than or equal to the radius. Radius must
be strictly positive; a radius of zero or less means "no circle".

**Box.** An axis-aligned bounding box in decimal degrees, described by
four inclusive bounds: south, west, north, east (WSEN). A point is inside
the box when its latitude lies in the inclusive south–north range **and**
its longitude lies in the inclusive west–east range. Bounds are inclusive
on all four edges — a point exactly on an edge counts as inside.

**OR semantics.** A point is inside the geofence when it is inside the
circle **or** inside the box. When only one shape is set, that shape alone
decides. When both are set, either one matching is enough. There is no AND
mode and no subtraction mode in this version.

**Antimeridian.** Boxes that cross the antimeridian (west bound greater
than east bound after normalization, i.e. a box spanning ±180°) are a
documented **non-goal** for v1. Such a box is still stored and normalized
as below, but its contains-test behavior across the antimeridian is
undefined and must not be relied on. A later version may add explicit
antimeridian handling; it must not silently reinterpret the bounds.

### 2.2 Crossing alerts

A geofence may ask receivers to raise a crossing notification. This is
two independent boolean flags on the geofence, not on the pin:

- **Notify on enter** — raise an alert when the device moves from outside
  the region to inside it.
- **Notify on exit** — raise an alert when the device moves from inside
  the region to outside it.

Both flags default to **off**. A geofence with both flags off still
renders on the map and still answers contains-tests; it simply never
alerts. The alert engine is a consumer of this model (see §4), not part of
it: this spec defines the region and the flags, and the engine decides
debounce, hysteresis, and notification delivery in its own spec.

## 3. The single decode source (the rule that matters most)

**There must be exactly one function that turns a pin's stored geofence
data into the in-memory geofence model, and the alert engine, the map
overlays, and the pin editor must all call it.** No consumer may decode
geofence coordinates on its own, and no consumer may keep a second copy
of the conversion. The observed Meshtastic design earns its keep here:
three consumers sharing one decode cannot drift; three consumers each
decoding independently will, the first time a corner case changes.

In HuntingDog terms, the decode source sits next to the pin model (a new
small model file under `core/mesh/` or `data/vault/` — implementer's
choice, but exactly one place) and exposes, at minimum:

- Decode a pin's stored geofence into the in-memory model, or `null` when
  the pin defines neither a circle nor a box.
- The contains-test for a latitude/longitude pair (circle great-circle
  metres, box inclusive WSEN, OR semantics).
- The crossing-notification flags (enter / exit) as read from the pin.

Differences from the observed Meshtastic decode, which the implementer
must account for rather than copy:

- Meshtastic decodes from fixed-point integers (degrees × 1e-7) because
  its wire format is fixed-point. **HuntingDog stores decimal degrees
  directly** in `VaultPin.lat` / `VaultPin.lon`, and the geofence fields
  specified in §5 are decimal degrees too. There is no ×1e-7 step in
  HuntingDog's decode; the single-source rule still applies to everything
  else (shape presence, normalization, guards, validation).
- Meshtastic's decode takes its circle centre from the waypoint's own
  coordinates. HuntingDog's design does the same: **the circle is centred
  on the pin itself** (`VaultPin.lat` / `VaultPin.lon`). The circle stores
  only a radius. This keeps the pin and its circle from ever disagreeing
  about where the centre is, and it keeps the stored form minimal. The box
  stores its own four bounds independently of the pin position — a box
  need not contain its pin.

## 4. Guards and normalization (all enforced in the single decode source)

These are not optional polish; each one exists because the observed
behavior shows what goes wrong without it. All of them run inside the
single decode function, so every consumer gets them for free.

### 4.1 The (0,0) coordinate guard — drop (0,0) outright

**A pin at latitude 0, longitude 0 is dropped on every decode path.**
Null Island (0,0, in the Gulf of Guinea) is never a real hunting location
for this app, and a confident pin in the wrong place is worse than no pin:
a marker rendered with certainty at a wrong location misleads more than a
missing marker, which at least invites the user to re-check.

Concretely:

- **Mesh decode** (`MantlePacketCodec` decode path): any received pin
  whose latitude and longitude are both exactly 0.0 is discarded before
  it reaches the vault. It is not stored, not rendered, not re-shared.
- **QR decode** (`QrPinPackCodec` decode path): same rule — a (0,0) pin
  inside a scanned pack is dropped; the rest of the pack still decodes.
- **Import paths** (GeoJSON/GPX import in `SpatialExchangeCodec`, if they
  adopt this model later): same rule.
- **Circle centre:** because the circle is centred on the pin (§3), a
  (0,0) pin can never carry a valid circle — the pin is dropped first, so
  the question does not arise. A circle must never be synthesized around
  a (0,0) centre as a fallback.
- **Box corners:** a box whose four bounds are all exactly 0.0 describes
  no real region and is treated as "no box". A box with some bounds at 0.0
  and others not is kept as written — only the all-zero box is dropped,
  since a real box can legitimately touch the equator or the prime
  meridian on one edge.

Note the guard is an **equality** check on both coordinates being exactly
0.0, not a range check. A pin at (0.0, −93.1) or (45.0, 0.0) is a real
place on the equator / prime meridian and must be kept. Only the exact
(0,0) pair is discarded.

### 4.2 Icon code-point validation with fallback

Today HuntingDog pins render a fixed drawable per pin type
(`PinIconCatalog.drawableFor`), so arbitrary mesh-supplied icons are a
future concern, not a current one. The day a pin can carry an icon from
another device — over the mesh or in a QR pack — the decode path must
validate it, because the field arrives as a raw integer from an
untrusted peer and a bad value renders as a broken or unpaired character
(tofu) on the map.

The validation rule, as observed behavior:

- The icon is a Unicode code point; **0 means "no icon chosen"** and
  falls back to the default pin glyph.
- A code point is valid only if it is a **Unicode scalar value**: in the
  range 1..0x10FFFF **excluding the surrogate range 0xD800..0xDFFF**.
  Negative values, zero (handled above), values above 0x10FFFF, and
  surrogates are all invalid.
- Any invalid code point falls back to the **default pin glyph** (the
  same glyph used when no icon is chosen). The pin itself is still kept
  and rendered — only the icon is replaced. A bad icon must never drop a
  good pin.
- Code points above 0xFFFF (astral-plane glyphs, including most emoji)
  must be emitted as a surrogate pair when rendered as text; the
  implementation must not truncate them to a single 16-bit unit.

This rule belongs in the same single decode source as the geofence
(§3), or in a sibling icon-decode function next to it — not duplicated
in the map layer and the editor separately. The map layer's glyph
rendering (one symbol layer per distinct glyph, glyph rasterized to a
style image) is a separate pattern (REA pass 1, pattern 1C) and is out of
scope for this spec.

### 4.3 Box-corner normalization

A box arriving from another client may have its corners transposed
(south greater than north, or west greater than east) — a client that
records "first corner, second corner" instead of "southwest, northeast"
produces exactly this. The decode normalizes every box:

- south = the smaller of the two latitude bounds; north = the larger.
- west = the smaller of the two longitude bounds; east = the larger.

After normalization, south ≤ north and west ≤ east always hold, and the
box describes the intended rectangle regardless of which corner the
sender wrote first. Normalization runs on decode, so stored data keeps
its original form and every consumer sees the same normalized box.

### 4.4 Shape-presence rules

- Circle present **iff** radius is strictly greater than 0. Radius ≤ 0
  means no circle (not a zero-radius circle).
- Box present **iff** the box field is set **and** it is not the all-zero
  box (§4.1). A set-but-all-zero box is treated as absent.
- Geofence present **iff** at least one shape is present. A pin with a
  radius ≤ 0 and no box has no geofence (`null`).
- A geofence whose shapes are both absent must serialize as absent
  (field omitted), never as an empty geofence object — so that old
  clients reading new data, and new clients reading old data, both see
  "no geofence" rather than a malformed one.

## 5. HuntingDog files this touches (exact)

No other files are in scope for the implementation PR. If the implementer
finds a fifth file is needed, that is a spec change to raise first, not a
drive-by addition.

### 5.1 `app/src/main/java/com/huntingdog/data/vault/VaultModels.kt` — geofence field on `VaultPin`

- Add an **optional, nullable geofence field** to `VaultPin`, defaulting
  to `null` (no geofence). The field carries: optional circle radius in
  whole metres (integer, metres — centre is the pin itself, §3), optional
  box bounds (south/west/north/east as decimal-degree doubles), and the
  two optional notify flags (enter, exit), both defaulting to off.
- The field must be `@Serializable` like the rest of `VaultPin`, so it
  survives the existing JSON/CBOR round-trips unchanged in shape.
- **Room migration required.** `VaultPin` is the `tactical_pins` Room
  entity (SQLCipher). Adding a field means a schema version bump and a
  migration that adds the new column(s) with a `NULL` default, so every
  existing pin reads back as "no geofence". The migration must be
  covered by a migration test (see §8). The exact column layout (one
  JSON column vs. one column per bound) is the implementer's choice, but
  it must be a single migration, and it must not rewrite or re-encrypt
  existing rows beyond adding the column(s).
- The (0,0) guard (§4.1) does **not** belong in the entity itself — the
  entity is storage. The guard lives in the decode paths (§5.2, §5.3)
  and in the single decode source (§3).

### 5.2 `app/src/main/java/com/huntingdog/core/mesh/MantlePacketCodec.kt` — `PinSharePayload`

- `PinSharePayload` today is a plain list of `VaultPin`. Once the
  geofence field exists on `VaultPin`, it **rides along automatically**
  in the existing payload — no new packet type is needed, and no new
  envelope field is needed.
- What the implementation PR must still do here:
  - **Apply the (0,0) guard on decode:** drop (0,0) pins from a received
    `PIN_SHARE` before they reach the vault (§4.1). Also drop/ignore a
    geofence whose shapes are both absent after normalization, per §4.4.
  - **Respect the existing export gate:** `encodePinShare` already
    rejects any pin that is not `TRUSTED_MESH` or `EXPORTABLE`
    (`VaultPolicy.meshExport`). A geofence on a `PRIVATE_VAULT` pin must
    never leave the device — the gate already guarantees this for the
    pin as a whole, and the geofence inherits it. The implementation must
    add a test proving a geofenced private pin is still rejected (§8).
  - **Wire-version decision:** `MantlePacketCodec.VERSION` is currently
    1. Adding an optional field to `VaultPin` is backward-compatible
    only if old decoders tolerate the unknown field. The implementation
    PR must state, with a test, whether VERSION stays 1 (old clients
    ignore the new field) or bumps to 2 (old clients reject the packet).
    The recommended default is: stay on VERSION 1 if the serialization
    tolerates unknown/extra fields, and document the choice in the PR
    body. Do not bump the version silently.

### 5.3 `app/src/main/java/com/huntingdog/core/mesh/QrPinPackCodec.kt` — QR pin packs

- QR packs are Base64URL of the signed mesh envelope under the `HDM1.`
  prefix, so a geofenced pin shared by QR also rides along automatically
  once it is on `VaultPin`. No new prefix and no new QR format version
  are needed for v1.
- What the implementation PR must still do here:
  - **Apply the (0,0) guard on decode** (§4.1): a (0,0) pin inside a
    scanned pack is dropped; the rest of the pack still decodes.
  - **Mind the size budget:** `MAX_TEXT_CHARS` is 90,000. A geofence
    adds only a handful of fields per pin, but a pack of many geofenced
    pins is larger than the same pack without geofences. The
    implementation must add a test that encodes a pack at a realistic
    pin count with geofences and asserts it stays under the cap, and
    must document the approximate per-pin overhead in the PR body.
  - The QR path shares the same single decode source (§3) as the mesh
    path — it must not grow its own geofence parsing.

### 5.4 `app/src/main/java/com/huntingdog/ui/map/MapScreen.kt` — geofence overlays as ground polygons

- Geofence zones render as **real ground polygons** on the map, drawn
  underneath their pin's marker so a marker is never hidden behind its
  own boundary fill. Circles are tessellated into a polygon ring;
  boxes render as a five-point closed ring (southwest → northwest →
  northeast → southeast → southwest).
- **The overlay polygon and the contains-test must agree about where
  the boundary is.** The circle tessellation used for the overlay must
  be the same tessellation the alert engine's contains-test is checked
  against: a point the overlay shows as inside must test as inside,
  and vice versa, within a stated tolerance. The implementation must
  pick a vertex count (or an adaptive count by radius) such that the
  maximum chord deviation — the gap between the straight polygon edge
  and the true great-circle arc — is small relative to the radius, and
  must state the chosen count and the resulting worst-case deviation in
  the PR body. Do not draw a 4- or 8-sided "circle".
- The overlays are fed by the single decode source (§3): `MapScreen`
  (via `NativeMapCanvas`) calls the shared decode for each pin and
  renders whatever it returns. It must not parse geofence fields itself.
- **Editor:** `PinDropSheet` (the pin editor in this file) gains
  geofence editing: a radius input for the circle (whole metres, with a
  "no circle" state) and a box editor (four bounds, or a
  drag-on-map affordance — implementer's choice, but one of the two),
  plus the two notify toggles (enter/exit, default off). The editor
  writes through the same model the decode source reads, so a saved
  geofence round-trips exactly. Editing a geofence on a `PRIVATE_VAULT`
  pin is allowed — privacy governs sharing, not local use.
- **No geofence, no overlay.** Pins without a geofence render exactly as
  they do today; this change must not alter the rendering of
  ungeofenced pins.

### 5.5 Explicitly out of scope

- The alert engine itself (enter/exit detection loop, debounce,
  hysteresis, notification text and delivery). This spec defines the
  region and the flags; the engine is a separate spec and a separate PR.
  The engine must consume the single decode source (§3) when it is built.
- The map layer's per-glyph symbol rendering (REA pass 1, pattern 1C).
  Relevant only when pins gain arbitrary mesh-supplied icons; the icon
  validation rule in §4.2 is specified here so the decode path is ready,
  but the rendering change is not part of this work.
- Antimeridian-crossing boxes (§2.1).
- KML import/export of geofences, and GeoJSON/GPX export of geofences.
  (`SpatialExchangeCodec` is GeoJSON + GPX 1.1 only today; geofence
  export is a follow-up.)
- Any change to `PinIconCatalog`, `NativeMapCanvas` internals beyond
  accepting polygon overlays, or the vault's encryption scheme.

## 6. Data shape (summary, no code)

One geofence per pin, optional, absent by default:

| Field | Type | Required | Default / absent meaning |
|---|---|---|---|
| Circle radius | Whole metres, integer | No | Absent or ≤ 0 → no circle |
| Box south | Decimal degrees, double | No (with box) | Box absent unless all four bounds set |
| Box west | Decimal degrees, double | No (with box) | See above |
| Box north | Decimal degrees, double | No (with box) | See above |
| Box east | Decimal degrees, double | No (with box) | See above |
| Notify on enter | Boolean | No | `false` (off) |
| Notify on exit | Boolean | No | `false` (off) |

Invariants (enforced in the single decode source, §3–§4):

1. Circle centre is always the pin's own coordinates — never stored
   separately.
2. At least one shape present, or the geofence is `null`.
3. Radius ≤ 0 → no circle; all-zero box → no box.
4. Box corners normalized on decode (south ≤ north, west ≤ east).
5. (0,0) pin dropped on every decode path; all-zero box treated as
   absent.
6. Invalid icon code point → default glyph; pin kept.
7. Both notify flags default off.

## 7. Acceptance criteria

The implementation PR closes this spec only when every item below is
true. Each criterion names the file it is checked against.

1. **Model exists, spec-only debt paid.** A geofence can be attached to
   a `VaultPin` (`VaultModels.kt`): circle radius and/or WSEN box, plus
   enter/exit notify flags defaulting off. A pin with neither shape
   stores no geofence (`null`).
2. **Single decode source.** Exactly one decode function produces the
   in-memory geofence from a pin, and the alert-engine stub (or its
   test), the map overlay code, and the pin editor all call it. A grep
   for geofence coordinate parsing outside that function returns nothing.
3. **OR semantics.** A point inside the circle only, the box only, or
   both, tests inside; a point inside neither tests outside. Covered by
   unit tests (§8).
4. **Great-circle circle, inclusive box.** Circle containment uses
   great-circle distance in metres against the radius (not planar /
   equirectangular approximation). Box containment is inclusive on all
   four edges — a point exactly on an edge is inside.
5. **(0,0) guard.** A (0,0) pin is dropped on mesh decode
   (`MantlePacketCodec.kt` path), on QR decode (`QrPinPackCodec.kt`
   path), and on import. A (0,0)-only box is treated as absent. Pins on
   the equator or prime meridian with exactly one zero coordinate are
   kept.
6. **Icon validation.** An icon code point of 0, negative, above
   0x10FFFF, or inside the surrogate range 0xD800–0xDFFF falls back to
   the default pin glyph; the pin is still kept and rendered. Valid
   astral-plane code points (above 0xFFFF) render correctly.
7. **Box normalization.** A transposed box (south > north and/or west >
   east) decodes to the intended rectangle; every consumer sees the
   normalized form.
8. **Mesh sharing.** A geofenced `TRUSTED_MESH` / `EXPORTABLE` pin
   round-trips over `PIN_SHARE` with its geofence intact. A geofenced
   `PRIVATE_VAULT` pin is still rejected by `encodePinShare`.
9. **QR sharing.** A geofenced pin round-trips through a QR pack
   (`HDM1.`), stays under `MAX_TEXT_CHARS` at a realistic pin count,
   and the per-pin overhead is documented in the PR body.
10. **Map overlays.** A geofenced pin renders its zone as a ground
    polygon under its marker (`MapScreen.kt` / `NativeMapCanvas`); the
    overlay and the contains-test agree within the stated tessellation
    tolerance; ungeofenced pins render unchanged.
11. **Editor.** `PinDropSheet` can create, edit, and clear a geofence
    (circle radius, box bounds, notify toggles); a saved geofence
    round-trips exactly through save → reload.
12. **Migration.** Existing vaults migrate with a single Room migration;
    every pre-existing pin reads back with no geofence; the migration is
    covered by a migration test.
13. **Wire version stated.** The implementation PR body states whether
    `MantlePacketCodec.VERSION` stayed at 1 or bumped, with the
    backward-compatibility reasoning and a test.
14. **No GPL contamination.** The implementation contains no Meshtastic
    code and no Meshtastic text beyond short behavioral descriptions.
    A reviewer can verify this by reading the diff — the only
    Meshtastic-derived content is the design in this spec file.

## 8. Test plan

Unit tests (JVM, no device needed):

- **Contains — circle:** centre inside; point at exactly the radius
  (inside, boundary inclusive); point just outside; a point 1 km from
  the centre with a 100 m radius (outside). Use a case where planar
  approximation would give the wrong answer (high latitude or large
  radius) to prove great-circle math is in use.
- **Contains — box:** inside; on each of the four edges (inside);
  just outside each edge; a box that touches the equator / prime
  meridian on one edge only.
- **Contains — OR:** circle-only point, box-only point, both, neither;
  with both shapes set and with each shape alone.
- **Decode — presence:** radius 0 + no box → `null`; radius > 0 → circle
  only; box only → box only; both → both; all-zero box → `null`.
- **Decode — (0,0):** (0,0) pin dropped on mesh decode and on QR decode;
  (0.0, −93.1) and (45.0, 0.0) pins kept; all-zero box treated as absent;
  mixed-zero box kept.
- **Decode — normalization:** transposed box (south > north, west >
  east) decodes to the intended rectangle.
- **Icon validation:** code points 0, −1, 0xD800, 0xDFFF, 0x110000 →
  default glyph; 0x1F4CD (a valid astral-plane glyph) → that glyph;
  0x41 → that glyph. Pin kept in every case.
- **Mesh round-trip:** geofenced `TRUSTED_MESH` pin encodes and decodes
  with identical geofence; geofenced `PRIVATE_VAULT` pin is rejected by
  `encodePinShare`; `EXPORTABLE` pin round-trips.
- **QR round-trip:** geofenced pin encodes to `HDM1.` text and decodes
  identically; a pack of a realistic pin count with geofences stays
  under 90,000 characters.
- **Wire version:** a test asserting the chosen `VERSION` behavior —
  either an old-version payload still decodes (VERSION stays 1) or is
  rejected (VERSION bumped), matching the PR body's stated decision.
- **Migration:** Room migration test — a database at the previous schema
  version with pins migrates, and every pin reads back with no geofence.

Integration / device tests (Moto G leg, laptop/CI gate as applicable):

- Render a geofenced pin on the map; confirm the polygon appears under
  the marker and matches the pin's region at two zoom levels.
- Edit a geofence in `PinDropSheet`, save, reload the pin, confirm the
  saved region matches what was entered.
- Share a geofenced pin over the mesh (or QR, if the mesh leg is
  unavailable) to a second device/profile and confirm the region arrives
  intact and renders.
- Walk/drive test for the alert engine is **out of scope** for this spec
  (no engine is built here); it belongs to the engine's own spec.

Negative / regression checks:

- All existing tests in the touched modules still pass; in particular,
  ungeofenced pins behave byte-for-byte as before (no overlay, no extra
  payload fields, no migration side effects on existing rows).
- No test in the suite depends on Meshtastic code or imports anything
  from it.

## 9. Open questions for Glenn (do not guess)

1. **Circle tessellation density:** the spec requires the overlay and
   the contains-test to agree within a stated tolerance, but the vertex
   count (fixed vs. adaptive by radius) is the implementer's choice.
   Confirm the implementer's choice in the PR, or state a preferred
   fixed count here.
2. **Box editor affordance:** radius input plus four bound fields, or
   drag-on-map box drawing? The spec allows either; a preference would
   narrow the implementation PR.
3. **Notify flags now or later:** the flags are specified here but the
   alert engine is a separate spec. Confirm the flags should ship in the
   model with the engine to follow, rather than waiting for the engine
   spec to land first.

## 10. Traceability

- REA pass 1: `~/workspace/huntingdog/rea/rea-pass-1-2026-12-07.md`,
  pattern 1B (Meshtastic, GPL-3.0, ideas-only).
- Observed source (reference only, not part of the repo):
  `~/workspace/huntingdog/rea/sources/meshtastic-Geofence.kt`,
  `~/workspace/huntingdog/rea/sources/meshtastic-WaypointFeatures.kt`
  (Meshtastic-Android, head `9a76230`, GPL-3.0).
- HuntingDog files verified against `main` `5789185a` on 2026-12-07:
  `VaultModels.kt` (VaultPin: 9 pin types, no geofence, no icon),
  `MantlePacketCodec.kt` (`PinSharePayload`, `VERSION = 1`,
  `VaultPolicy.meshExport` gate), `QrPinPackCodec.kt` (`HDM1.`,
  `MAX_TEXT_CHARS = 90_000`), `MapScreen.kt` (`NativeMapCanvas`,
  `PinDropSheet`, `PinIconCatalog.drawableFor`).
