# Hunting Dog — Phase 0 Master Architecture

## 1. Hard Invariants

1. **Two-Database Isolation**
   - `atlas_ref.db` (Read-Only): Offline survival manual (FTS5), first-aid protocols, Minnesota DNR hunting seasons, WMAs, and lake catch/slot limits. Replaced atomically on pack update; never stores user data.
   - `field_vault.db` (SQLCipher AES-256, `allowBackup="false"`): Tactical pins (trail cams, stands/blinds, traps, blood trails, secret fishing spots), encrypted field journal (media import unavailable), imported GPX breadcrumb tracks (no recorder), and Sovereign Mantle E2EE mesh state.
2. **Commercial Dual-Edition Boundary (`flavorDimensions += "edition"`)**
   - Shared UI and domain code read only `StateFlow<EntitlementSnapshot>` from `EntitlementRepository`.
   - `app/src/free/` currently contains an in-memory trial scaffold, not production entitlements. Do not expose activation until durable eligibility, restart, expiry, and clock-change tests pass. Play and Galaxy Store billing require separate integrations; Amazon is a Fire-device target.
   - `app/src/pro/` compiles `EntitlementTier.LIFETIME_PRO` with zero billing dependencies or paywall UI.
   - Free and Pro have separate sandboxes and Keystore keys. Plan explicit, authenticated encrypted vault transfer; do not assume shared app data or expose an untested transfer flow.
3. **Narrow Hardware & External Interfaces**
   - `HoundAiEngine`: Narrow `LlamaRuntimeBridge` boundary implemented by a bundled native `llama.cpp` JNI bridge since WO-010 (raw completion, no chat template; measured Moto G warm prefill 283–325 ms on Qwen2.5-0.5B Q4_K_M — see `docs/AI_BENCHMARK_MOTO_G_2025.md`) plus deterministic offline rule/FTS tools and the Hound Voice Orb. Persona Markdown lives in app-private `noBackupFilesDir/persona/{soul,intent,memory}.md` (not SQLCipher-encrypted).
   - `MantleMeshTransport`: Sovereign Mantle canonical-CBOR Ed25519/X25519 packets over QR text packs, BLE GATT/advertising, and Wi-Fi Direct discovery/transfer behind a foreground-only Android boundary. Meshtastic LoRa is not implemented. Two-device interoperability was verified Moto ↔ BLU at bench range in WO-012 (`docs/MESH_INTEROP_QA_MOTO_BLU.md`); range characterization remains unclaimed.
   - Aircraft reconnaissance shipped in WO-011: the DJI WPML recon planner (`DjiWpmlCodec`, compliance gate, encrypted mission persistence) replaces the former `DroneController`/DJI/simulator scaffold types removed in WO-009 as dead code. `bg_drone_recon.jpg` and `ic_pin_drone.png` are active assets, and the asset manifest verifier reports zero deferred assets. Physical DJI flight remains untested (no aircraft or App Key attached). Season warnings and acknowledgments do not confer legal clearance.
   - Parcel layers are not implemented. The former `ParcelLayerProvider` interface scaffold was removed in WO-009; no parcel tiles or owner lookup are wired.
4. **Field UX Restraint**
   - Red-Light Night Mode (`HuntingDogTheme(nightVisionMode = true)`) preserves dark adaptation in pre-dawn stands.
   - Secret Fishing Spots must be excluded from mesh exports unconditionally, including when callers request a shareable visibility. This requires repository/export tests, not just a private UI default.
5. **Evidence Gates**
   - Reference regulation entries show an official source, effective dates, and verification status. Unverified, stale, ambiguous, or geographically unresolved data says "Verify with MN DNR"; a seed date range alone cannot establish "Open".
   - Fixed pack metadata and two byte-identical builds establish seed reproducibility within the pinned toolchain.
   - Plain SQLite and JVM tests cannot verify Android encryption. Both editions must pass SQLCipher wrong-key rejection and fresh-process reopen tests using Android Keystore before WO-002 closes or WO-003 starts.

## WO-003 Spatial Core

- MapLibre 11.8 reads local `pmtiles://file://` and `mbtiles:///` sources directly.
  The bundled styles have no remote resources. Header/metadata-validated archives
  live in `noBackupFilesDir/map_packs/`; no terrain packs are bundled.
- Free pack and pin limits are checked against edition snapshots. Pin creation
  and bulk import enforce caps inside Room transactions; editing at capacity is
  allowed. Inactive/expired trial snapshots do not grant unlimited capacity.
- Room schema v2 adds encrypted breadcrumb storage through a non-destructive v1
  migration, and v3 adds Sovereign Mantle `mesh_peers`/`mesh_ledger` through a
  non-destructive v2→v3 migration. The SQLCipher factory, Keystore envelope and
  secret-spot triggers remain unchanged. Android tests verify migration
  retention and encrypted pin-edit/track round trips.
- GPX/GeoJSON exchange is not the planned encrypted vault/edition transfer.
  Standard exports filter private/secret locations; an explicit one-export UI
  confirmation permits plaintext private spatial files. It never changes the
  unconditional mesh exclusion. Import assigns fresh IDs/private visibility.
- Wind cones are pure geodesic estimates using manually entered wind-from
  bearings, not live weather. Trap indicators fail closed on missing/future check
  timestamps. Public-land dots represent atlas centers, not legal access polygons.
- Android CI compares actual raster pixels from generated one-tile MBTiles and
  PMTiles archives. A background-only map, skipped GL test or loaded style alone
  cannot satisfy the offline-render gate. Emulator evidence is not WO-004 hardware
  or StrongBox validation.

## WO-004 Foreground Field Telemetry

- `FieldSensorRepository` exposes a `StateFlow` backed by `callbackFlow`,
  `awaitClose`, foreground gating and zero-timeout `WhileSubscribed` sharing.
  Map/Settings collection is lifecycle-bound. Both `onStop` and unsubscribe must
  release raw GPS, GNSS-status and sensor registrations; no tracking service is
  introduced.
- Rotation-vector orientation is display-remapped; accelerometer/magnetometer
  rotation matrices provide the fallback. Magnetic heading is distinguished from
  true heading, which requires fresh coordinates, geomagnetic declination and
  adequate sensor accuracy.
- GPS comes from `LocationManager.GPS_PROVIDER`, not a GMS/fused provider or
  fabricated/default coordinates. Position remains in memory and is not written
  to saved-instance state or the committed hardware report.
- Solar events and pressure trend calculations are pure Kotlin. UTC timestamps
  and the conventional ±30-minute light estimate do not override the fail-closed
  MN DNR regulation boundary. Pressure warm-up/absence is explicit; a pressure
  slope is not a reliable weather or animal-behavior prediction.
- Key security inspection reads the actual AES wrapping key's `KeyInfo` level.
  StrongBox feature advertising and a separately generated/deleted StrongBox test
  key are separate observations; neither changes or upgrades the vault's key.
- Debug deep links can select only five tab names and night mode. The physical
  gate checks the actual visible tab/night state, app-UID-scoped logs, source/APK
  hashes, live GNSS/sensor evidence and teardown. PNG/XML/logs stay gitignored;
  the generated Markdown report may be committed after the tested source commit.
  WO-004 was accepted and PR #3 merged at `fbb701e`; later work orders followed
  the same tested-source → evidence-commit pattern.

## Planned Free-to-Pro Vault Transfer (Not Implemented or Exposed)

1. The user explicitly requests an export in Free and chooses an external
   destination using Android's Storage Access Framework. Never silently use
   mesh, cloud sync, clipboard, or another app's sandbox as a transport.
2. Export a versioned logical snapshot, not a raw database plus its Keystore
   key. Generate a cryptographically random transfer secret (separate from
   the local vault key) and authenticated-encrypt the snapshot with a random
   nonce and authenticated format/schema metadata. Convey the transfer secret
   separately from the encrypted file; do not embed it in a URI or filename.
3. Pro requires user-selected file plus secret, enforces input size/version
   bounds, and authenticates the whole envelope before parsing or writing.
   A wrong secret, truncated file, or tampered metadata must leave the existing
   vault untouched. No plaintext temporary database or journal.
4. Import through a single transaction into Pro's independently keyed vault,
   after preview and explicit conflict confirmation. Preserve Free's data and
   Pro's existing data by default; never assume that Keystore aliases or app
   sandboxes can be shared between editions.
5. Acceptance requires two-app Android tests covering successful transfer,
   wrong secret, tampering, unsupported schema, interrupted import, duplicate
   IDs/conflicts, and preservation of secret-spot privacy. Until these pass,
   neither edition offers transfer UI or implies that purchasing Pro moves data.
