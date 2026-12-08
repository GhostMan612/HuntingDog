# WO-008 — Hostile Read-Only Audit & Release Readiness (v0.1.0-alpha)

**Verdict: PASS for unsigned release verification. No blocking findings. No real release keystore exists in git; store publication still requires a separately held production signing key.**

- Tested app source: `1ec2afcbf7c99c304fd37142c462a4eda83a0c1c` (debug/Moto), release APK hashes below. Documentation-only follow-up commits are not claimed as installed.
- Canonical checkout: `C:\HuntingDog`, restart baseline merged PR #6 (`485807f`).
- Method: skeptical code/config/doc inspection plus full local and CI gates. Every claim below names its evidence.

## 1. Encryption and key management — PASS

| Control | Evidence |
| --- | --- |
| Vault key random, wrapped, AAD-bound | `VaultKeyStore.kt`: 32-byte `SecureRandom` password, AndroidKeystore AES-GCM, `updateAAD(alias)`, envelope `1‖IV‖ciphertext` in `noBackupFilesDir`, `password.fill(0)` on failure paths and in `PreservingCipherFactory.close()` (`VaultDatabase.kt`). |
| No silent reset | `PreservingCipherFactory` corruption handler throws `IllegalStateException` and retains original data; `VaultKeyStore` errors when a wrapped key is missing/corrupt instead of recreating (`missingWrappedKeyNeverSilentlyCreatesANewVaultKey`, tamper test). |
| Wrong-key / plaintext rejection | `VaultDeviceTest.wrongKeyAndPlainSqliteCannotReadOrDestroyVault` on emulator + Moto. |
| Mesh identity keys | `AndroidMeshIdentityStore` (`MeshIdentityStore.kt`): independent Ed25519/X25519 seeds encrypted with a Keystore AES-GCM key in `noBackupFilesDir/mesh_identity.json`; v2 binds `updateAAD(ALIAS)`, v1 files migrate in place without losing identity; seeds `fill(0)` after use; `MeshIdentity.toString()` redacts private keys. |
| No hardcoded secrets / logging | Grep over `app/src/main/java`: no API keys/passphrases/hardcoded passwords, no `Log.*`/`println` of key material. Only key-variable names in `VaultKeyStore`/`VaultDatabase`/`MeshIdentityStore`. |

Residual notes (non-blocking):

- `VaultDatabase.open()` zeroes the SQLCipher password copy on builder failure and on close; the caller-supplied `key` array in tests is the caller's responsibility (production path loads from `VaultKeyStore`).
- Mesh identity private seeds exist transiently as `ByteArray`s inside `MeshIdentity`/`seedBytesForStorage()`; they are never logged or serialized to disk in plaintext.

## 2. Backup, extraction and network surface — PASS

| Control | Evidence |
| --- | --- |
| Backup disabled | `AndroidManifest.xml`: `allowBackup=false`, `fullBackupContent=false`, `dataExtractionRules=@xml/data_extraction_rules`. |
| Extraction blocked both paths | `res/xml/data_extraction_rules.xml`: `cloud-backup` and `device-transfer` exclude root/file/database/sharedpref/external. Device test `applicationDisablesBackup`. |
| Cleartext off | `usesCleartextTraffic=false`; release hygiene verifier asserts it in merged manifests. |
| Map resource allowlist | `NativeMapCanvas` `FileSource.setResourceTransform` passes only `asset://`, `file://`, `pmtiles://file://`, `mbtiles:///`; everything else is rewritten to a blocked asset. Bundled styles contain no remote glyphs/sprites/tiles. |
| Model downloads | `GgufModelStore`: credential-free HTTPS only, direct 200 (no redirects), `Accept-Encoding: identity`, 30 s connect/per-read timeouts plus a 10-minute total download deadline, Range resume onto the `<model>.partial` file with re-verified offset hashing, expected-size + `GGUF` magic + SHA-256 verified before atomic move into `noBackupFilesDir/models/`; re-verified before load. No placeholder URLs or weights in git (`*.gguf` ignored; none tracked). Pro refuses non-commercial weight licences at download time (see `GgufModelSpec.weightLicense`/`commercialOk`, Plan E). |
| App network endpoints | Grep finds only the GPX namespace constant (`http://www.topografix.com/GPX/1/1`, an identifier, not a fetch), the MN DNR LakeFinder `https://` link opened by user action, and the HTTPS model downloader. `INTERNET` permission exists solely for the opt-in model download. |
| Debug deep link isolation | `huntingdog://verify` intent filter exists only in `app/src/debug/AndroidManifest.xml`. `verify_release_hygiene.py` fails if it (or `android:scheme="huntingdog"`) appears in merged `freeRelease`/`proRelease` manifests — **passed** on the local unsigned release builds. |

## 3. Dual-edition store isolation — PASS

- `app/build.gradle.kts`: `com.android.billingclient:billing-ktx:7.1.1` is `freeImplementation` only; `pro` flavor has its own `EditionEntitlementProvider` (`LIFETIME_PRO`) and no billing source files (`app/src/pro/**` inspected; only entitlement provider + launcher icons).
- CI dependency gate (`grep billingclient` on `proDebugRuntimeClasspath`) passes; `verify_release_hygiene.py` additionally asserts zero `com.android.vending.BILLING` permission and zero `com/android/billingclient` dex markers in the **pro release unsigned APK** — passed locally and in CI.
- Trial activation/checkout UI is not exposed in either edition (Free settings text + scaffold provider unchanged); expired/expiry-less trial snapshots fail closed in `hasAccess(...)`.

## 4. SQL, XXE, privacy and concurrency — PASS

- **Parameterized SQL only:** Room `@Query` bind parameters (`:id`, `:peerId`, …) and `rawQuery(sql, args)` in `AndroidAtlas`; `execSQL` appears only with constant DDL/trigger strings. Grep found no string-concatenated/interpolated SQL. Atlas FTS input is tokenized/quoted/bounded by `AtlasRepository.ftsExpression` (8 terms, length-capped), covered by injection tests.
- **XXE:** `SpatialExchangeCodec.importGpx` rejects `DOCTYPE`/`ENTITY` before parsing, installs throwing entity resolvers on both SAX and DOM parsers, sets `isExpandEntityReferences=false`, and bounds size/depth/element counts. Output encoding is manual string building.
- **Secret/private exclusion (defense in depth):** `VaultPolicy.forStorage` normalization + `meshExport` filter; `MESH_CANDIDATES_SQL` exclusion; INSERT/UPDATE/retype SQLite triggers; `SpatialExchangeCodec` standard-export filtering; `MantlePacketCodec.encodePinShare`/`decodePin` rejection; `VaultRepository.recordReceivedMeshPacket` rejection. Device/JVM tests cover caller-controlled visibility bypass attempts.
- **Lifecycle cleanup / no background leaks:** `FieldSensorRepository` registers only with a foreground subscriber (`awaitClose` + `finally` both release sensors/location/GNSS; GNSS unregister wrapped in `runCatching` on both paths); voice bridge stops on `ON_STOP`/dismiss/`onCleared`; mesh transport stops on activity stop, sheet dismiss, and `onCleared`, and `stopDiscovery` no longer touches Bluetooth when never started. Device tests assert zero registrations/resources after stop.

## 5. Doc-vs-code reconciliation — PASS after WO-008 fixes

Remediated during this audit:

- `README.md`: updated WO-003-era claims (mesh/AI “remain later”, WO-005 on hold, v1→v2 only) to the accepted WO-004→007 history, mesh/AI boundaries, Room v3, canonical C: checkout, and release/asset verification commands.
- `docs/ARCHITECTURE.md`: `HoundAiEngine` now describes the narrow runtime bridge (native adapter not bundled) and no-backup persona path; `MantleMeshTransport` no longer claims Meshtastic LoRa; Room v3 and WO-004 acceptance corrected.
- `docs/WORK_ORDERS.md`: WO-006/WO-007 results marked accepted with merge commits; WO-008 authorization/scope/exit recorded.

Verified still accurate: seed counts/hashes (4 seasons, 3 fishing, 2 lands, 4 guides; committed-bytes SHA-256 `62afeb57…`, version-independent `.dump` SHA-256 `3215c5c6…` — see the §9 Plan E correction), fail-closed **Verify with MN DNR** labels, WO-004 Moto receipt (TEE raw level 1, StrongBox not advertised), WO-005 native-boundary honesty, WO-006 two-device radio boundary, WO-007 deferred drone assets. No placeholder URLs, dead assets, or overclaimed capabilities were found.

## 6. Release builds (R8) — PASS (unsigned)

- `release` buildType: `isMinifyEnabled=true`, `isShrinkResources=true`, default optimize file + `app/proguard-rules.pro` keeping Room, SQLCipher JNI, kotlinx.serialization, BouncyCastle, and MapLibre bridges.
- Local extrema: `assembleFreeRelease` + `assembleProRelease` **BUILD SUCCESSFUL**; `lintVital*Release` passed; `verify_release_hygiene.py` passed (`Release hygiene verification passed`).
- No signing config and no tracked `.jks`/`.keystore` (`git ls-files` clean; hygiene script enforces). Store upload still requires the maintainer's private production key, kept outside git.

| Unsigned release APK (tested source `1ec2afc`) | SHA-256 |
| --- | --- |
| Free release | `85fc9ae63d14e3e924cda8a083114215e7e2a579160ee9a43f52b6a0888e3cec` |
| Pro release | `616bc217b2bae8be8f34d5e3791f0cf18ab1fac4adf5205caac598eb0dff1d95` |

## 7. Test evidence

| Gate | Result |
| --- | --- |
| Seed reproducibility | PASS — `62afeb579ae9714503db0efa578ebef79afc1189a4f2ad0334d6801452e749ae` |
| Python suites | **15 passed** (evidence parser 5 + assets 5 + release hygiene 5) |
| Asset verifier | PASS — zero dead assets |
| JVM | **Free 237 / Pro 236**, zero failures/errors/skips |
| Debug + instrumentation builds | PASS (both editions) |
| Release R8 builds | PASS (both editions, unsigned) |
| Release hygiene | PASS locally and in CI |
| PR CI (tested source) | [`47505880296`](https://github.com/GhostMan612/HuntingDog/actions/runs/47505880296) attempt 3 PASS both jobs; downloaded artifacts re-verified locally (Free 237 / Pro 236 JVM, 35 emulator tests/edition on API 35, distinct-PID restarts Free `4862 → 4899`, Pro `5424 → 5463`). Attempt 1 failed on transient lint dependency resolution (`lintVitalAnalyzeFreeRelease` could not resolve Groovy/Kotlin-reflect/httpclient POMs); attempt 2's emulator process crashed during `MeshVaultDeviceTest`; the unchanged failed-job rerun (attempt 3) passed `android-vault`. |
| Moto G 2025 | **35 Android tests/edition PASS** + distinct-PID restarts (Free `28383 → 28442`, Pro `30499 → 30568`) |

Local Moto evidence (gitignored): `artifacts/wo008/moto-android-results-1ec2afc.json` SHA-256 `29b980c68db6f604a3bad63d813453ea97fc4f94ff7108c3842863b18fb8aed3`; provenance `artifacts/wo008/moto-provenance-1ec2afc.json` SHA-256 `cd1f5793e21dececcae24d526e8c23c3497a5265b375e9e4538518ae3969c7d2`. Debug APK hashes: Free `206b05e0c9b48e82a8328e7484ec3c6dc27471f285802f734f51535339138f4c`, Pro `c30d588f9618744622c51cb1630f2933dbc172c4f716c185c890e219565dc560` (debug signer `4f10c749…fd6361`, local only).

## 8. Explicitly unverified / deferred (unchanged)

- Native `llama.cpp` GGUF inference, cold/warm prefill latency, and peak memory: **not tested** (no bundled runtime/weights).
- Two-device BLE/Wi-Fi Direct range/interoperability: **not tested** (one-device Moto start/stop/capability only).
- StrongBox vault keys: **not advertised/used** (TEE `TRUSTED_ENVIRONMENT`, raw 1).
- Live DJI aircraft control/telemetry and autonomous recon: **deferred** (WO-006B); drone assets remain `deferred_wo006b`.
- Production store publication: blocked only on the maintainer's private signing key and store listing steps outside this repo.

**Sign-off recommendation:** merge WO-008 as the v0.1.0-alpha release-readiness baseline once final-head CI is green. No WO-009 is defined; further work needs a new reviewed work order.

## 9. WO-009 remediation cross-reference (2026-12-05)

The adversarial deep audit (`ADVERSARIAL_AUDIT_2026-12-05.md`, commit `e78434d`) withdrew the sign-off recommendation above. WO-009 (branch `wo-009-adversarial-remediation`, tested source `af0b3eff8200264f73d6c23fdedf1396ac6e3fa3`, stacked on PR #8) closes it as follows. Every claim below names its evidence.

| Deep-audit item | WO-009 fix | Evidence |
| --- | --- | --- |
| P1-1 SOS packs never carry GPS | Sensors foreground while mesh sheet open (`sensorsActiveForTab`); live FIX/NO FIX readout beside the SOS button | `SensorsForegroundTest`; mesh-sheet device assertion; Moto gate |
| P1-2 Identity `.bak` silently discarded | Existence check includes AtomicFile `.bak`; `openRead()` recovers it | `MeshIdentityDeviceTest.backupOnlyIdentityIsRecoveredWithoutRotation` (Moto + emulator) |
| P1-3 Wi-Fi listener fragile/over-exposed | Per-connection isolation, `Semaphore(4)`, 10 s timeout, pre-read length reject, old socket closed on restart, clean close on stop; bind scope documented in code (foreground window only, dynamic P2P address) | Code + Moto/emulator discovery cleanup tests |
| P1-4 Packets dropped while VM busy | `SerialPacketProcessor` queue (64, SUSPEND) serializes inbound processing independent of UI busy state; decode/queue failures surface in mesh status | `SerialPacketProcessorTest` (serial order + overflow) |
| P1-5 Discovery double-start leaks | Teardown-before-restart for BLE and Wi-Fi (receiver recreated per start, old server socket closed) | Code + physical start/stop cleanup test |
| P1-6 Unscoped BLE scan + unbound radio sends | Service-UUID scan filter; dedupe by `(bearer, key)` only; BLE advertised-key recipient match and Wi-Fi explicit confirmation required (`RadioRecipientBinding`) | `RadioRecipientBindingTest`; MeshSheet confirmation dialog |
| P1-7 Received payloads ephemeral | `refreshDecodedLedger()` decodes stored ledger entries on ready/receive; MeshSheet shows decoded summaries | `MeshVaultDeviceTest.receivedTextSosAndStandPayloadsPersistAndDecodeAfterReopen` |
| P1-8 R8 release runtime unproven | ProGuard wholesale keeps replaced with targeted keeps; CI signs minified release APKs with a runner-ephemeral keystore and runs `tools/smoke_release_apks.py` (launch + all-tab UIAutomator navigation + pid-scoped logcat scan) on the API 35 emulator; same script passed locally on Moto | CI run `47521295956` attempt 2 (both jobs PASS, incl. "Minified release runtime gate"); Moto smoke both editions |
| P2 dead drone/parcel + orphaned methods | Deleted (`core/drone/*`, `ParcelLayerProvider`, `refreshPersonaPrefix`, `meshPeerById`, `ledgerById`, `requirePinCapacity`, `nativeAvailable/Loaded`, `AndroidMeshTransport.close()`); `MantleAccessPolicy.canReceive()` NOT deleted by WO-009 — it survived at `MantlePacketCodec.kt:84` (zero callers) until Plan E deleted it (see Plan E correction note below) | Grep zero-ref at 3602a6e (table below); JVM/device suites green; asset verifier still passes (drone assets remain `deferred_wo006b`) |
| P2 dead deps/permissions | Navigation3, `ui-tooling-preview` removed (WO-009). Free billing-ktx was removed then RESTORED by WO-014 (PR #50, freeImplementation, 7-day trial + Free-to-Pro upgrade) — Free is intentionally NOT BILLING-free, so the hygiene verifier's BILLING checks are Pro-only by design. `FOREGROUND_SERVICE[_LOCATION]` was removed then RE-ADDED for TrackRecordingService (location foreground service); both editions allow only those two FG-service permissions (verifier allowlist, T4-F8). Pro merged release manifest stays BILLING-free | Hygiene verifier + manifest inspection |
| P2 phantom `ProFeature` values | Enum trimmed to the two enforced features; `hasAccess(feature)` exhaustive over them | `EntitlementSnapshotTest` + provider tests green |
| P2 unpersisted settings | `UiPreferences` in `noBackupFilesDir` (AtomicFile, `.bak`-aware load) | `UiPreferencesTest` |
| P2 GGUF removal trapped by entitlement | `GgufModelStore.remove()` ungated; VM removal bypasses Hound access gate; Free UI lists stored models with Remove | `GgufModelStoreTest.explicitModelRemovalWorksWithoutAccess…` |
| P2 map-pack metadata OOM + orphans | MBTiles cumulative metadata cap 1 MiB, PMTiles cap 1 MiB; orphaned pack files listed in Map Tools and removable | `OfflineMapPackManagerTest.orphanedPackFileIsListedAndRemovable` |
| P2 coarse-only location loop | `deriveGnssState` reports `COARSE_ONLY` distinct from `PERMISSION_REQUIRED` | `GnssStateTest` |
| P3 BLE reassembly O(n²)/unbounded | `BleReassemblyBuffer`: ≤4 assemblies, ≤64 KiB total, 30 s TTL, linear `ByteArrayOutputStream` assembly | `BleReassemblyBufferTest` (6 tests) |
| P3 triggers missing on migrated DBs | Guards installed `IF NOT EXISTS` in `onCreate`, `onOpen`, and both migrations | `SpatialVaultTest.reopenedVaultWithoutTriggersRegainsSecretGuards` |
| P3 weak gates/tooling | JVM floor 200; hygiene keystore check fail-closed incl. `.pem`/`.key`/`key.properties`; CI push branches `wo-008-*`/`wo-009-*`; physical harness C:-compatible (`validate_qa_paths`, LOCALAPPDATA adb fallback) | Python suites 22 passed incl. new fail-closed/path tests; CI |
| P3 doc overclaims | README/ARCHITECTURE/WORK_ORDERS corrected (flora, drone logs/scaffold, parcel provider, Navigation 3, sensor foreground scope, WO-005 hold superseded); this cross-reference added | Doc inspection |

### Plan E corrections (2026-12-06, main `3602a6e`)

The §9 row above was wrong in one place, and the recorded seed hash was
stale as a reproducibility identifier. Corrected here; the original row text
is preserved above with the correction inline.

**`canReceive()` (A-P3-15).** WO-009 did not delete
`MantleAccessPolicy.canReceive()`. Zero-ref greps re-run at `3602a6e`
(`grep -rn <symbol> app/src/`, plus a `core/drone/` directory check) give:

| Symbol the §9 row names | Hits in `app/src/` at 3602a6e | Verdict |
| --- | --- | --- |
| `core/drone/*` | directory absent (`core/` holds only `ai`, `entitlement`, `map`, `mesh`, `recon`, `sensors`) | Deleted by WO-009 ✓ |
| `ParcelLayerProvider` | 0 (docs-only mentions) | Deleted ✓ |
| `refreshPersonaPrefix` | 0 (docs-only mentions) | Deleted ✓ |
| `canReceive` | 1 — the definition itself (`MantlePacketCodec.kt:84`, `fun canReceive(): Boolean = true`); zero callers | NOT deleted by WO-009 — deleted by Plan E in this PR |
| `meshPeerById` | 0 | Deleted ✓ |
| `ledgerById` | 0 | Deleted ✓ |
| `requirePinCapacity` | 0 in `app/src/` including tests | Deleted ✓ (the deep audit's "tests only" claim for `OfflineMapPackManager.requirePinCapacity` finds no hits at 3602a6e) |
| `nativeAvailable` / `nativeLoaded` | 0 | Deleted ✓ |
| `AndroidMeshTransport.close()` | no such method (only internal socket/GATT `close()` calls) | Deleted ✓ |

One further correction to the deep audit itself: it claims a
`MeshUiState.canReceive` member "defined, never read" — no such member
exists in `MeshUiState.kt` at 3602a6e (the state holds `canSend`, not
`canReceive`). The false §9 claim therefore rested on a single surviving
method, not two. `docs/WORK_ORDERS.md` WO-009 Scope (P2) is annotated to
match.

**Seed hash.** The recorded hash `62afeb57…` (in §5, §7, and the WO-009
evidence below) is the byte hash of the committed asset
`app/src/main/assets/db/atlas_ref_seed.db` — re-verified still matching
those bytes at `3602a6e` (2026-12-06) — but it is NOT the hash a fresh
rebuild produces: the rebuild's bytes drift with the SQLite version stamp
(3.45.1 vs 3.50.4 in the old audit), so `62afeb57…` cannot serve as the
reproducibility identifier. The current verified value is the
version-independent `sqlite3 .dump` SHA-256
`3215c5c6215f18e53193ba776b13e7a3ea6be5bbdf52ac8738a38aaebbd8f0b5`
(pinned with writer SQLite 3.45.1), recorded in `etl/seed_gate.json` and
gated in CI by `tools/verify_seed_gate.py` (Plan E seed gate, option b),
which hashes the committed asset without rebuilding it. The old
`--verify-reproducible` step is unchanged and still runs after the gate.

WO-009 evidence at tested source `af0b3ef`: seed `62afeb57…ae749ae`; Python **22 passed**; JVM **Free 256 / Pro 255** (CI artifacts re-verified: 0 fail/err/skip); unsigned release SHA-256 Free `9b0fa07b…39c62`, Pro `2925698c…658808` (locally debug-key-signed copies `ceff1787…9358` / `c8fc4fd0…53cc` used only for the Moto smoke); Moto G 2025 gate **38 Android tests/edition PASS** + distinct-PID restarts (Free `28336 → 28385`, Pro `29536 → 29580`) with embedded `SOURCE_COMMIT=af0b3ef…`; Moto minified-release smoke passed both editions; CI [`47521295956`](https://github.com/GhostMan612/HuntingDog/actions/runs/47521295956) attempt 2 PASS both jobs including the new ephemeral-signed release runtime gate (attempt 1: emulator `Process crashed` in the mesh tests, unchanged rerun passed — the recurring emulator instability, not a code assertion).

Plan B (2026-12-06, branch `fix/plan-b-identity-vault`, re-verification head `3602a6e`) implements the fixes for the remaining P1#2 / A-P3-1 / P3-d items: validity-based `.bak` fallback with base re-materialisation in `AndroidMeshIdentityStore.loadOrCreate()` (including the v1→v2 upgrade rewrite path) and in `VaultKeyStore.loadOrCreate()`, encode-path `finally` key zeroing, `deriveKey` shared-secret zeroing, and `getEncoded()` original zeroing in `MeshIdentity.generate()`. Evidence: `MeshIdentityDeviceTest` torn/empty/corrupt-base tests, `VaultKeyStoreDeviceTest`, `MantleKeyZeroingTest`, and genuine v1/v2/v3 migration tests in `VaultMigrationDeviceTest` (device/CI runs pending at PR time — see the PR body). P3-a is closed as option (b) in the residuals below; the v1 sunset (option (a)) is NOT implemented — it needs Glenn's decision on whether any pre-WO-009 v1 device still matters.

Accepted residuals explicitly **out of WO-009 scope** (from the deep audit, still open for a future work order): atlas installed-DB body re-hash, `FLAG_SECURE`, persona multi-file atomicity/TOCTOU, XXE factory feature-hardening beyond the current regex+resolver defense, `onCleared`-under-IO races, and the generic ±30-minute solunar window labelling. Native GGUF inference, two-device radio interoperability, StrongBox, live DJI control, billing checkout, and Free→Pro transfer remain unverified/deferred exactly as in §8. P3-d key-zeroing (encode-path `finally`, shared-secret zeroing, `getEncoded()` originals) is no longer a residual — it is fixed by Plan B above. P3-a v1 identity acceptance IS now an explicit accepted residual (Plan B, option (b)): v1 (no-AAD) mesh identities remain accepted and are auto-upgraded to v2 on load; the auto-upgrade bounds exposure to a single load, so acceptance is recorded here rather than silently carried. No sunset date is set — a v1 sunset (option (a)) needs Glenn's decision on whether any pre-WO-009 v1 device still matters.
