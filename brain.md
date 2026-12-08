<!-- Genesis: new file, 8 Dec 2026 — HuntingDog repo-root cognitive file, 4-file protocol (Phase 4). Follows the Vision-Engine pilot (PR #47); adapted, not copied. -->
# brain.md — HuntingDog

**What this file is.** HuntingDog's repo-root cognitive file under the
4-file Cognitive Root Protocol. A map, not an encyclopedia: directory /
module topology, entry points, commands, and typed links to external
knowledge. Pointers only — never inline full docs. Every on-main path
below was verified against main's tree (`2d4e2aaa`, 8 Dec 2026). Paths
in open PRs are marked as such and are NOT on main yet. Distinct from
the Codex Brain skill and from the Drive/SQLite Codex store. If this
file disagrees with `README.md`, `README.md` wins.

## Read order

`soul.md` → `intent.md` → `memory.md` → `brain.md`, before touching
code.

## Topology (on main)

```
.                               # repo root
├── README.md                   # product law: WOs landed, editions, verification
├── LICENSE / NOTICE / THIRD_PARTY_LICENSES.md
│                               # MIT; SBOM/licence inventory (SBOM step unwired, T4-F2)
├── app/                        # Kotlin Android app (free + pro editions)
│   ├── build.gradle.kts        # versionCode 1, 0.1.0-alpha, no signingConfig
│   ├── proguard-rules.pro      # release keeps (Room, SQLCipher, kotlinx, BC, MapLibre)
│   └── src/main/java/com/huntingdog/
│       ├── MainActivity.kt
│       ├── core/               # ai, entitlement, map, mesh, recon, sensors,
│       │                       # track (GpxLogger), vault
│       ├── data/               # atlas, map, vault
│       └── ui/                 # ai, billing, map, mesh, recon, sensors, theme
│                               # + HuntingDogApp.kt, FieldViewModel.kt,
│                               # HoundMindState.kt, MeshUiState.kt
├── docs/                       # ARCHITECTURE.md, WORK_ORDERS.md (WO-001–008),
│   │                           # ADVERSARIAL_AUDIT_2026-12-05.md, device QA
│   │                           # docs (*_MOTO_G_2025), SHARED_GGUF_STORE_DEVICE_SPEC.md
│   ├── handbooks/              # 5 PDFs on main + README.md (see Knowledge links)
│   └── rea/                    # 2maps-and-gpx-logger.md + specs/
├── etl/                        # build_mn_seed.py, seed_gate.json
├── manifests/                  # assets_manifest.json, gguf_models.json (empty
│                               # by design, Plan E), mn_dnr_seed_manifest.json,
│                               # third_party_dependencies.json
├── schemas/                    # atlas_ref.sql, field_vault.sql
├── store_listings/             # Play listing material (no release yet — A-P2-19)
├── tools/                      # verify_*.py gates, generate_sbom.py,
│   │                           # mesh_interop_gate.py, smoke_release_apks.py,
│   │                           # benchmark_llama_moto.py, enter_build_shell.ps1
│   └── test_*.py               # Python suites (67 tests, Track 4)
└── .github/workflows/          # ci.yml — the only workflow (2 jobs)
```

## Modules

- `core/ai` — Hound on-device AI: local model load from the shared
  GGUF store, deterministic offline tools, voice orb state. The GGUF
  bridge is native llama.cpp (WO-010); no model URL is shipped.
- `core/mesh` — Sovereign Mantle signed/encrypted mesh packets:
  identity store, transport (BLE GATT + Wi-Fi Direct), encode/decode.
  Static-static ECDH today — no forward secrecy (see `soul.md`).
- `core/vault` (+ `data/vault`) — SQLCipher + Keystore envelope field
  vault, FTS5 search, secret-spot export guards.
- `core/track` — GPX track writing (`GpxLogger`, merged PR #61);
  intended caller is PR #44's TrackRecordingService (open PR, not
  wired yet).
- `core/map` / `data/map` / `data/atlas` — MapLibre offline maps,
  PMTiles/MBTiles packs, MN DNR seed atlas, tactical pins.
- `core/recon` — DJI WPML recon planning surface; `core/sensors` —
  field sensors (GNSS, compass, wind); `core/entitlement` — Free/Pro
  gating (`ProFeature`; trial eligibility exists but the trial is
  unreachable from UI today).
- `ui/` — one package per surface (`map`, `mesh`, `recon`, `sensors`,
  `ai`, `billing`, `theme`); `HuntingDogApp.kt` is the tab host
  (Map / Atlas / Survival / Vault); `FieldViewModel.kt` is the shared
  view-model (GGUF store state, mesh SOS, Hound models).
- `etl/` — Minnesota seed build (`build_mn_seed.py`), reproducible
  by construction; the committed-asset drift gate
  (`tools/verify_seed_gate.py`) exists but is unwired in CI (T4-F1).
- `tools/` — the gates CI runs plus device/interop gates
  (`mesh_interop_gate.py`, `verify_physical_moto.py`) that run on the
  laptop + Moto G, never in CI.

## Entry points

- `app/src/main/java/com/huntingdog/MainActivity.kt` — app entry.
- `app/src/main/java/com/huntingdog/ui/HuntingDogApp.kt` — tab host
  + settings drawer (`Hound Mind & Soul` lives here).
- `app/src/main/java/com/huntingdog/ui/FieldViewModel.kt` — shared
  view-model: GGUF shared-store state, mesh SOS, Hound models.
- `etl/build_mn_seed.py` — seed build + `--verify-reproducible`.
- `tools/verify_seed_gate.py` — committed-asset drift gate (unwired).
- `tools/verify_assets_manifest.py` — zero dead media gate.
- `tools/verify_jvm_results.py` — JVM ≥200-per-edition gate.
- `tools/verify_release_hygiene.py` — ProGuard keeps, no tracked
  keystores, manifest flags, Pro billing isolation.
- `tools/verify_android_vault.py` — device vault gate (explicit
  serial, non-destructive).
- `tools/smoke_release_apks.py` — minified release smoke (all tabs +
  drawer + logcat crash markers).
- `tools/generate_sbom.py` — CycloneDX SBOM from
  `manifests/third_party_dependencies.json` (unwired in CI, T4-F2).

## Commands (exact; CI + laptop are the acceptance authority)

- Seed: `python3 etl/build_mn_seed.py --verify-reproducible`
- Asset manifest: `python3 tools/verify_assets_manifest.py`
- Python suites: `python3 -m unittest discover -s tools -p "test_*.py"`
  (67 tests, Track 4, head `5789185`).
- Unit tests + debug builds (laptop/CI, from repo root):
  `./gradlew testFreeDebugUnitTest testProDebugUnitTest`
- Full build (laptop/CI):
  `./gradlew assembleFreeDebug assembleProDebug assembleFreeRelease
  assembleProRelease`
- Release hygiene: `python3 tools/verify_release_hygiene.py`
- Device vault gate (laptop, explicit serial):
  `python tools/verify_android_vault.py --serial emulator-5554`
  (after assembling debug + androidTest APKs for both editions).
- CI (`.github/workflows/ci.yml`, 2 jobs): `etl-and-android` then
  `android-vault`. Runs on PRs to `main`; push triggers cover `main`
  + `wo-002-*`…`wo-011-*` only (stale allowlist, T4-F6).
- This VM has no Android SDK and no device: Gradle/device gates do
  not run here. CI on the PR head is the gate this VM can observe.

## Knowledge links (typed)

- **Handbooks on main** (`docs/handbooks/`, 5 PDFs + `README.md`):
  Geo/MapLibre v1.2; Play Billing & Store Release v1.0; Offline Mesh
  / CRDT v1.1; Transit / GTFS / Multimodal Routing; OSS Licensing /
  Compliance / SBOM v1.1. 13+ more in open draft PRs (see Pending).
- **Work orders + architecture** (`docs/`): `WORK_ORDERS.md`
  (WO-001–WO-008), `ARCHITECTURE.md`, `README.md` (later WOs).
- **Device evidence** (`docs/`): `AI_BENCHMARK_MOTO_G_2025.md`
  (GGUF inference on Moto G), `MESH_INTEROP_QA_MOTO_BLU.md`
  (WO-012 bench range), `DEVICE_QA_MOTO_G_2025.md`,
  `FIELD_UX_QA_MOTO_G_2025.md`, `MESH_DEVICE_QA_MOTO_G_2025.md`,
  `RECON_MISSION_QA_MOTO_G_2025.md`, `BILLING_TRANSFER_QA_MOTO_G_2025.md`,
  `UX_POLISH_MOTO_G_2025.md`, `RELEASE_AUDIT_v0_1_0.md`.
- **GGUF spec** (`docs/SHARED_GGUF_STORE_DEVICE_SPEC.md`):
  LFM3-1.7B-Q4_K_M pinned (URL + SHA-256), Qwen3.5-0.8B suggested
  unpinned, 3B refused on Moto G, shared folder
  `Documents/.Sovereign_GGUFs`. Canonical store spec lives in the
  workspace (`~/workspace/shared-gguf-store/SPEC.md`).
- **Audit + Track 4** (workspace, not in repo):
  `~/workspace/huntingdog/audit-2026-12-05/` — the 5 Dec audit notes
  and `track4-fresh-2026-12-07.md` (T4-F1..F10, head `5789185`).
- **REA specs** (`docs/rea/`): `2maps-and-gpx-logger.md` (merged
  #61) + `specs/`.
- **Drive — "coding cheat sheets" folder** (Google Drive, link only;
  the Codex Brain skill inventories it by path, 64 sets + 1 zip as of
  the 8 Dec check-in). PDFs are human reading; agent memory is Markdown.
- **Manifests** (`manifests/`): `gguf_models.json` (empty by design),
  `assets_manifest.json` (provenance: licence `unrecorded` for the
  three asset groups until confirmed), `mn_dnr_seed_manifest.json`,
  `third_party_dependencies.json`.

## Pending — in open PRs, NOT on main (do not cite as on-main paths)

- `docs/state/` / `REPO_STATE.md` — do not exist on main. A refresh
  PR is planned in a later phase; do not invent the path until it
  lands.
- **PR #21** (draft, mergeable) — closeout decisions + repo state
  snapshot (2026-12-06). The decision record until it merges.
- **PR #64** (draft, mergeable, CI unstable) — GGUF drift fix: root
  path removal, shared→private copy removal, D-2 user-supplied-hash
  shared download. Head `71c3cec`.
- **PR #35** (draft) — cyberdeck banner / settings / splash (P2–P6):
  `ui/theme/cyberdeck/` (ThemedBanner, LaunchScreen, BrassFrame),
  `ui/ai/HoundMindSoulSettings.kt`, `ui/map/MapScreen.kt`,
  `ui/mesh/MeshSheet.kt`, `ui/recon/ReconMissionSheet.kt`,
  `tools/smoke_release_apks.py`. Do not touch these files from
  another PR.
- **PR #25** (draft) — Plan D mesh data model: ledger bounds,
  sent-pack clearing, local tombstones.
- **PRs #41 / #43 / #44 / #45** (drafts) — REA copies C6 / C4 / C3 /
  C9. #44's TrackRecordingService is the intended caller of merged
  #61's `GpxLogger`.
- **Handbook PRs #11 / #15 / #16 / #18 / #49 / #51–#59** (drafts) —
  CV/OCR/Drone, Multimedia/FFmpeg/Whisper, Background/Sensors/Thermal,
  Offline Backup/Restore, Jetpack Compose, On-Device AI/Local LLMs,
  Android Security, Kotlin & Android, Gradle KTS/NDK/16 KB, SQL &
  SQLite, Sensors/GNSS/CameraX, Testing & QA, Android Graphics, Git &
  GitHub Actions CI-CD. **#62** Play Billing v1.1 re-place, **#63**
  Geo v1.2 errata (Meshtastic licensing + Geo D14 glyph pin). All
  collide on `docs/handbooks/README.md`; rebase sequentially.
