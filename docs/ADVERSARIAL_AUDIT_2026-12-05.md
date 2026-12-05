# Adversarial Deep Audit — 2026-12-05 (supplement to WO-008)

**Verdict: core crypto/vault/atlas/map code is genuinely solid and green, but the WO-008
"PASS, no blocking findings" is too generous. Several medium functional breaks and large
untested/dead surfaces remain. Recommendation: do not sign off PR #8 as-is; fix the P1 items
below under a new reviewed work order, delete or wire the dead code, then re-verify.**

- Scope: canonical checkout `C:\HuntingDog`, branch `wo-008-final-audit-release`, HEAD
  `3af1371f5a2f87bbdabf757b8e063f009e1d4a3a` (app code identical to Moto-tested `1ec2afc`;
  the only later commit is documentation).
- Method: full-source skeptical read of every `main` source file, caller-graph greps for
  every public type/function, test/gate-script review, plus live local + physical-Moto runs.
- Negative results first (checked hard, held up): no `TODO`/`FIXME` in code; DNA header present
  on every `.kt`/`.py`; no secret/private pin leak path found through mesh, export, GPX/GeoJSON,
  AI tools, or SQL (layered `VaultPolicy` + SQL candidates + triggers + codec rejection);
  all SQL parameterized, FTS input token-quoted/bounded; XXE classic vectors blocked
  (DOCTYPE/ENTITY regex + throwing resolvers + parser depth/count caps); BouncyCastle 1.81
  rejects small-order Ed25519 public keys at construction (behaviorally verified with the
  identity-point forgery: `IllegalArgumentException: invalid public key`) and X25519
  all-zero shared secrets are rejected in `MeshKeyMaterial.agree`; vault wrong-key/tamper/
  missing-key behavior and backup/cleartext/deep-link isolation all verified by tests on device.

## End-to-end evidence gathered for this audit (all at HEAD `3af1371`)

| Gate | Result |
| --- | --- |
| Python suites (`tools/test_*.py`) | **15 passed** |
| Seed reproducibility | PASS — `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae` (committed asset byte-identical) |
| Asset verifier / release hygiene | PASS / PASS |
| JVM | **Free 237 / Pro 236**, 0 failures/errors/skips (19 suites each) |
| Builds | `assembleFree/ProDebug`, `assembleFree/ProRelease` (R8+lintVital), `assembleFree/ProDebugAndroidTest` — **BUILD SUCCESSFUL** (3 deprecation warnings; 1 type-mismatch warning in test `JdbcReferenceQuery.kt:11`) |
| Physical Moto G 2025 gate (`ZT4222BMWN`, API 36/arm64) | **35 Android tests/edition PASS** + distinct-PID restarts (Free `13795 → 13851`, Pro `15127 → 15176`), embedded `SOURCE_COMMIT=3af1371…` in both editions |
| Release APKs (local, HEAD) | Free unsigned `0f917fc9…` (62,485,707 B), Pro unsigned `e7d24f6c…` (62,242,338 B) |

Feature coverage truth table (device-evidenced vs not):

- **Evidenced working:** vault crypto lifecycle, migrations, atlas install/FTS, pin/journal/
  track CRUD + caps + secret guards, spatial import/export round trips (device), mesh
  codec + secret exclusion (device via repositories, not radios), mesh sheet UI + Free
  receive-only, discovery stop cleanup (physical start/stop), Hound deterministic tools/
  persona/model *storage* (no native inference), sensor registration stop/unsubscribe,
  verify deep links, tab UI, snapshotter tile rendering, field-status strip.
- **Not evidenced anywhere:** minified **release** APK runtime (unsigned APKs cannot install;
  CI assembles only), BLE/Wi-Fi-Direct send/receive (`sendEncrypted`/`sendBle`/
  `sendWifiDirect`/`handleWifiSocket` have **zero** test references), live GNSS fix features
  (probe test is excluded from every gate), native GGUF inference (honestly labelled),
  actual voice recognition/TTS playback (fake backend in unit tests; device test checks
  stop-cleanup only), trial/billing (unreachable/dead), parcel/drone (dead code).

## P1 — functional breaks (fix before sign-off)

1. **SOS packs can never carry GPS.** Sensors run only on Map/Settings
   (`HuntingDogApp.kt:82`), but the mesh sheet — the only place `createMeshSos` is reachable —
   opens from the Vault tab (`HuntingDogApp.kt:192`), where telemetry is the blank default.
   `FieldViewModel.kt:377-389` therefore always encodes `latitude=null, longitude=null` with
   no warning to the sender. A safety feature silently degraded on its only UI path.
2. **Mesh identity silently rotates after a crash during write.** `AndroidMeshIdentityStore`
   checks only `file.baseFile.exists()` (`MeshIdentityStore.kt:219`) before generating a new
   identity, unlike `VaultKeyStore.kt:32` which also checks the AtomicFile `.bak`. Power loss
   in the base→`.bak` window orphans the recoverable identity, pairs break, and the new
   `peerId` is written over the old backup. No test covers this store at all.
3. **Wi-Fi Direct listener is fragile and over-exposed.** `ServerSocket(19006)` binds all
   interfaces (`AndroidMeshTransport.kt:621`), accepts unbounded unauthenticated handlers
   (`:626`), and one malformed length/EOF in `handleWifiSocket` (`:637-647`) throws out of a
   child coroutine, cancelling the accept loop — one garbage connection kills receiving for
   the session. Any host on the same LAN can flood it while discovery is on.
4. **Received mesh packets are silently dropped while the VM is busy.**
   `incomingPackets` → `receiveMeshPacket` → `meshAction` returns early when `busy`
   (`FieldViewModel.kt:179-184,489-490`) with no queue or error; transport `tryEmit` failures
   on the 64-slot flow are also ignored (`AndroidMeshTransport.kt:85,474,647`). A peer's
   PIN_SHARE arriving during any mesh operation is lost after the sender already succeeded.
5. **Double-starting discovery corrupts it.** Buttons stay enabled during discovery
   (`MeshSheet.kt:121-126`, `busy` never set by discovery). A second `startDiscovery`
   overwrites `scannerCallback`/`advertiserCallback` without stopping the first registrations
   (`AndroidMeshTransport.kt:246,271`), freezes the Wi-Fi receiver on a stale generation
   (`:315-318` vs `:124`), and a Wi-Fi server restart silently dead-ends on bind failure
   (`:618-635`). Stop only ever stops the latest callback.
6. **Radio send is not bound to the packet recipient, and BLE "discovery" lists every
   nearby BLE device.** Scan uses empty filters and upserts every result as a "partner"
   (`AndroidMeshTransport.kt:224-251`), deduped by label so unnamed devices collapse into
   each other (`:710-718`). For Wi-Fi, `sendPendingMeshViaRadio` targets the *selected
   discovered device* regardless of the pack's intended peer (`FieldViewModel.kt:450-457`):
   ciphertext plus cleartext header metadata (peer IDs, type, timestamp) can be handed to the
   wrong nearby device while UI reports success.
7. **Received TEXT/SOS/STAND payloads are ephemeral.** Only PIN_SHARE pins are persisted
   (`FieldViewModel.kt:121-135`); text/SOS/stand content lives only in in-memory
   `lastDecoded`, while the ledger blob is stored but never decoded back by any UI.
   Process death loses received SOS/text/stand messages.
8. **Minified release runtime is completely unproven.** CI builds R8 APKs but installs only
   debug APKs on the emulator; hygiene is manifest/dex token grep. `proguard-rules.pro`
   wholesale-keeps `net.zetetic.**`, `kotlinx.serialization.**`, `org.bouncycastle.**`,
   `org.maplibre.**`, and every `*.Companion`. Likely fine, zero evidence — and unsigned
   release APKs cannot be installed to create evidence without a test signing path.

## P2 — dead code, stubs, missing wiring

- **Whole dead subsystems shipped in `main`:** drone stack (`DroneController`,
  `DjiDroneAdapter` — `connect()` always fails, success path unreachable — and
  `SimulatedDroneAdapter`, which fabricates `sim_…_wpN.jpg` filenames) and
  `ParcelLayerProvider`/`ParcelInfo` have zero callers in app *and* tests.
- **Dead entry points:** `FieldViewModel.loadHoundModel` (zero callers; UI says native
  loading unavailable — orphaned plumbing that would claim "Native model loaded" if wired);
  `HoundAiEngine.refreshPersonaPrefix`; `MantleAccessPolicy.canReceive` and
  `MeshUiState.canReceive` (both defined, never read); `VaultRepository.meshPeerById`,
  `VaultDao.ledgerById` (production), `OfflineMapPackManager.requirePinCapacity` (tests only;
  production duplicates the logic and can drift), `LocalHoundAiEngine.nativeAvailable/
  nativeLoaded`, `HoundResponse.toolCalls` (written, never read), `TrapCheckStatus.
  clockUncertain` (never surfaced), `AndroidMeshTransport.close()` (never called; its
  scope is never cancelled), `PinIconCatalog.referencedDrawables` (test helper in `main`).
- **Dead dependencies/permissions:** Navigation3 runtime+UI (0 imports; tabs are manual
  state, yet README lists Navigation 3 as the UI stack); Play Billing ktx in Free with zero
  code — the Free *release* merged manifest measurably contains the BILLING permission and
  `ProxyBillingActivity` despite "checkout unavailable" copy; `ui-tooling-preview` as
  `implementation` with zero `@Preview`; `FOREGROUND_SERVICE` +
  `FOREGROUND_SERVICE_LOCATION` declared with no `<service>` anywhere.
- **Phantom entitlement surface:** `ProFeature` lists 7 features; `hasAccess` ignores the
  feature argument entirely and only 2 are ever queried in `main`. `UNLIMITED_OFFLINE_REGIONS`,
  `LIDAR_AND_BATHYMETRY`, `COMMERCIAL_PARCEL_LINES`, `DJI_DRONE_RECON`,
  `UNLIMITED_ENCRYPTED_MEDIA` gate nothing (media is in fact rejected outright).
- **Free trial is a trap:** `startProTrialIfEligible` is unreachable from UI and, if wired,
  fails open — in-memory `MutableStateFlow` only, no persistence/one-time flag, wall-clock
  expiry (restart or clock rollback re-enables/extends). `refreshEntitlements` is the only
  production caller path and only downgrades.
- **Unbuilt features with live-looking plumbing:** journal telemetry/media columns
  (`pinId`, `voiceTranscript`, `lat/lon`, barometer/wind/temp/moon, `mediaRelPath`) are never
  populated by any caller; `BreadcrumbTrack` can only be created by file import (no recorder);
  `JournalEntry`→pin FK is never written; own mesh display name is hardcoded
  (`FieldViewModel.kt:152`) with no settings UI despite the plumbing existing;
  `ProFeature`/pack caps aside, `lastSeenUtc` is only updated on receive, never on send.
- **Unpersisted settings:** dark-theme and red-light switches use `rememberSaveable` only —
  cold start resets both; there is no DataStore/SharedPreferences in `main`.
- **Coarse-location dead end:** UI requests FINE+COARSE (`FieldStatusStrip.kt:48`) but the
  repository only honors FINE (`FieldSensorRepository.kt:85`); Android 12+ approximate-only
  grants loop forever on `PERMISSION_REQUIRED` with no coarse path.
- **GGUF store traps user files:** `remove`/`verifiedFile` require Pro access, so a Free
  user whose trial lapses cannot delete a previously downloaded multi-GB model (UI hides
  management entirely). Downloads have per-read timeouts but no total deadline — a trickling
  server pins the `@Synchronized` store and VM busy state indefinitely. Install also rejects
  a *smaller* tier on larger hardware (`GgufModelStore.kt:60`).
- **Map-pack orphaning:** corrupt `.pack.json` makes a pack invisible *and unremovable*
  (data file orphaned); crash between data-file move and metadata write leaves an orphan
  that makes every re-import of the same content fail (`ATOMIC_MOVE` without replace,
  `OfflineMapPackManager.kt:96`). MBTiles inspection accumulates up to 101 metadata values
  of 2 MiB each in memory before the size check (`AndroidMapPackInspector.kt:18-25`) — an
  OOM `Error` from a crafted pack escapes the VM's `catch (Exception)`.
- **Silent no-ops:** `operation()` returns silently when vault is null (reachable via
  long-press pin drop, which unlike the Drop-pin button is not vault-gated —
  `MapScreen.kt:82`); `searchSurvival` returns silently when atlas is null; the map-pack
  list load (`FieldViewModel.kt:195-198`) has no error path; tab switches tear down voice/
  mesh foreground on every change (`HuntingDogApp.kt:80-95` DisposableEffect keyed by tab).
- **Doc overclaims:** `ARCHITECTURE.md:17` claims `ParcelLayerProvider` "serves PAD-US/MN DNR
  … plus commercial providers" (interface only, zero implementations); `:6` claims
  edible/poisonous flora guides (seed categories are only FIRST_AID/WATER/NAVIGATION);
  `:7` lists "drone mission logs" as vault contents (no such entity); README lists
  Navigation 3 in the UI stack (unused). `WORK_ORDERS.md` WO-005 text was never superseded
  in place.

## P3 — hardening, correctness nits, gate weaknesses

- BLE GATT characteristic is unauthenticated (`PERMISSION_READ|WRITE`, no encryption bits);
  reassembly allows 4096 attacker-controlled chunks per address with no expiry/cap and an
  O(n²) concatenation fold at completion (`AndroidMeshTransport.kt:449-475`) — nearby-device
  CPU/memory DoS while discovery is on. The stable 48-bit `SHA256(peerId)` pseudonym is
  broadcast and GATT-readable (tracking while discovery runs).
- Mesh identity v1 (no-AAD) files are accepted indefinitely (`MeshIdentityStore.kt:237-238`);
  atlas integrity never re-hashes the installed DB body — stamp+header only
  (`AndroidAtlas.kt:57-63`), tamper at offset ≥16 is accepted forever (then `source_url`
  flows to `openUri`). Vault secret-guard triggers are created only in `onCreate`; the
  "v1 migration retains guards" device test fabricates v1 from a v3 file that already has
  the triggers, and `VaultSchemaTest` CHECKs run against `schemas/field_vault.sql` while the
  production Room schemas (`app/schemas/*/1..3.json`) contain no CHECKs — defense-in-depth
  proof is weaker than claimed (app-level `VaultPolicy` still guards).
- Key zeroing gaps vs the WO-008 claim: mesh encode-path `key.fill(0)` runs only on success
  (no `finally`), the X25519 shared secret is never zeroed, BC `getEncoded()` originals in
  identity generation are not zeroed. Persona apply is multi-file non-atomic (crash =
  mixed-generation stack) and `rememberPreference` reads before the engine mutex (lost
  updates under concurrency). No `FLAG_SECURE` anywhere (secret pins in recents/screenshots).
- `VaultPolicy.forStorage` imposes no title/notes length caps: an imported pin with huge
  notes stores fine, then can never be mesh-encoded (4096 cap at send) and may fail export.
- Map tools text for overdue traps shows raw negative `remainingHours`; selection state
  (`packId`, wind text) is `remember`-only and resets across tab/process boundaries while
  the VM-level manual wind persists invisibly — UI and Hound context disagree after tab hops.
- Vault-tab "Secret fishing spot" toggle is not reset after saving a pin
  (`HuntingDogApp.kt:228`), so the next pin silently defaults to secret.
- Voice: TTS completion never releases audio focus/resources (`resourcesActive` stuck true
  until manual stop; no utterance callback). Sensor stop tests assert the repository's own
  counter, which resets unconditionally even when `removeUpdates` is swallowed by
  `runCatching` — listener leaks in the location/GNSS leg would pass.
- Hound `ask()` misroutes any prompt containing hunting/fishing/take/kill/recover/drone to a
  full DNR dump, and species extraction recognizes only 4 species
  (`LocalHoundAiEngine.kt:85-88`); `CheckDnr` coordinates are validated then ignored.
- Gate/tooling weaknesses: JVM gate needs only ≥25 tests + 6 named suites (actual 237) —
  deleting most suites still passes; release-hygiene keystore check fails open when
  `git ls-files` errors and misses `.pem`/`.key`/`key.properties`; android gate's fixed
  minimum of exactly 35 can mask future skips of required tests; asset verifier counts
  references in comments/tests and exempts any number of `deferred_wo006b` assets;
  CI push branches omit `wo-008-*` (branch pushes without an open PR run nothing);
  `tools/verify_physical_moto.py` still hard-requires D:-drive QA outputs and a pristine
  tree, so it cannot run from the canonical C: checkout; seed CI overwrites the committed
  asset before comparing two fresh builds (committed-asset drift is not directly gated —
  today it matches); `SOURCE_COMMIT` embeds HEAD with no dirty-tree check.
- Release size: local release APKs are 62 MB (4 ABIs, no splits; wholesale ProGuard keeps
  defeat much of R8 shrinking). Debug APK is 77 MB.

## Recommended fix order (new work order, no new features)

1. SOS/GPS wiring (enable sensors while mesh sheet is open, or stamp last-known fix with
   explicit stale/no-fix labelling); mesh-identity `.bak` recovery + tests.
2. Transport hardening: stop-and-recreate on re-start, Wi-Fi loop isolation per-connection,
   bind scope, recipient binding for radio sends, BLE scan service filter, packet-drop
   telemetry/queueing, reassembly caps/timeouts. Add one-device send/receive tests
   (loopback fakes at minimum) and a two-device caveat remains explicit.
3. Persist TEXT/SOS/STAND payloads (or explicitly document ephemerality in UI) and ledger
   retention limits.
4. Release runtime proof: test-signed release variant installed in CI emulator gate.
5. Delete dead code/deps/permissions (drone, parcel, Navigation3, billing-from-Free,
   foreground-service perms, orphan getters/functions) or wire them; persist theme settings
   and any future trial state durably before exposing; fix coarse-location path.
6. Strengthen gates (JVM suite completeness, skip parsing, keystore fail-closed, CI branch
   patterns, C:-compatible physical harness, committed-seed hash check) and correct the
   ARCHITECTURE/README overclaims above.

Explicitly still unverified/deferred after this audit (unchanged, honestly labelled):
native GGUF inference and latency/memory, two-device BLE/Wi-Fi-Direct interoperability
range, StrongBox vault keys, live DJI control, billing checkout, Free→Pro data transfer.
