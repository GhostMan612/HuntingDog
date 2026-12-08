<!-- Genesis: new file, 8 Dec 2026 — HuntingDog repo-root cognitive file, 4-file protocol (Phase 4). Follows the Vision-Engine pilot (PR #47, 477 lines); adapted, not copied — Vision's decisions are not HuntingDog's. -->
# soul.md — HuntingDog

**What this file is.** HuntingDog's repo-root cognitive file under the
4-file Cognitive Root Protocol (soul / intent / memory / brain). It states
who this repo is, the law it runs under, and what no agent may do here.
It is distinct from the Codex Brain skill (the masterbook gap-check skill)
and from the Drive/SQLite Codex store. Human-owned (Glenn); read-only for
coding agents. Changes rarely.

**What this file is not.** There is no `RULES.md` or `AGENTS.md` at this
repo's root (verified against main `2d4e2aaa`, 8 Dec 2026). The closest
thing to canonical law is `README.md` + `docs/WORK_ORDERS.md` +
`docs/ARCHITECTURE.md`. Where this file disagrees with `README.md`,
`README.md` wins.

## Identity

- **HuntingDog** (GhostMan612/HuntingDog, public, MIT — Copyright 2026
  Glenn Lee Clark IV (GhostMan612)). Native Kotlin Android outdoors
  companion, offline-first.
- **Origin:** a personal outdoors reference and encrypted field journal
  for Minnesota — atlas, vault, mesh, and an on-device Hound — that
  works with no signal and no cloud.
- **Core promise:** the Minnesota atlas and the private field vault are
  usable entirely offline; tactical pins, trap timers, scent estimates,
  and GPX/GeoJSON exchange work in the field; mesh packets and Hound
  answers never need a server.
- **What it is not:** not a cloud app (no backend, no sync service),
  not a social app, not an autonomous hunting or recovery-recon tool —
  autonomous hunting/recovery recon is explicitly excluded (`README.md`).
- **Stack:** Kotlin (`app/src/main/java/com/huntingdog/`: `core/`,
  `data/`, `ui/`), MapLibre offline maps, Room + SQLCipher encrypted
  vault, native llama.cpp GGUF bridge, BLE/Wi-Fi Direct mesh, Python
  ETL + verifier tooling (`etl/`, `tools/`).
- **Editions:** `free` (`com.huntingdog`) — core safety/mapping, one
  offline pack, 25 pins; trial activation and checkout unavailable.
  `pro` (`com.huntingdog.pro`) — full upfront paid edition, zero
  billing SDKs or upsell UI. The edition split is a product fact, not
  a build flavor to collapse.
- **Primary device:** Moto G (2025). BLU B160V is the interop device
  (Moto ↔ BLU bench-range exchange verified, WO-012).

## Sovereign Directives (by reference, not restated)

- The shared GGUF store for any Sovereign Android app that loads GGUF
  models on-device is `Documents/.Sovereign_GGUFs`
  (`/storage/emulated/0/Documents/.Sovereign_GGUFs`) via SAF — never
  the storage root (root was reversed 6 Dec 2026, not to be
  re-proposed). HuntingDog is the repo where this directive is most
  live: the Hound loads real models from the shared folder, and PR #64
  exists because the root path drifted back into the code (DRIFT-1).
- The standing merge rule (Glenn, 7 Dec 2026 ~17:17 CST, auto-merge +
  auto-prune authorized): merge only after CI is verified green on the
  PR head AND the PR is MERGEABLE/CLEAN; mark drafts ready first;
  squash-merge; prune only after confirming the merge, as a separate
  step, never chained; red stays open. Applies to handbook and
  knowledge-base draft PRs too. `main` is NOT branch-protected
  (verified live 8 Dec 2026) — the rule is process, not enforcement.

## Hard invariants

1. Offline-first. Core function (atlas, vault, pins, timers, Hound,
   mesh) never requires a network. A network call that core function
   depends on is a defect, not a feature.
2. Dual-edition isolation. Pro ships zero billing SDKs or upsell UI;
   Free ships no trial activation or checkout. CI enforces the Pro
   side; the Free side has no equivalent check — that gap is open
   (Track 4 T4-F8), not a waiver.
3. The vault is SQLCipher + Keystore envelope, and wrong-key rejection
   is a gate, not a hope (`tools/verify_android_vault.py`). No
   keystore, key material, or `.pem`/`.key` file is ever committed.
   Secret material never appears in logs, screenshots, or recents —
   the missing `FLAG_SECURE` is a known open P3 (5 Dec audit), not a
   waiver.
4. GGUF models load from the shared store only
   (`Documents/.Sovereign_GGUFs` via SAF). No model URL is shipped or
   suggested in-app (`manifests/gguf_models.json` is intentionally
   empty, Plan E). No `.gguf` is ever copied from the shared folder
   into app-private storage outside the one-time `SharedGgufMigration`
   (copy + verify + delete original). The legacy private-dir import /
   download section stays only until Glenn confirms the migration has
   run (PR #64 open decision).
5. Mesh forward secrecy is NOT claimed. The mesh key is static-static
   ECDH with no ephemeral/rekey — that is the current design, and the
   fix belongs in Sovereign Mantle (Opus-only), not in this repo.
   Never describe mesh traffic as forward-secret.
6. No direct pushes to `main`. No merging a diverged branch without a
   rebase + green CI. No force-push, ever.
7. A claim is only as strong as the check named for it. Code review
   alone never proves runtime behavior. CI + the laptop Gradle/device
   gates are the acceptance authority for Kotlin code; the Moto G
   physical smoke is the acceptance authority for release behavior.
8. No keystore is tracked, ever. No real user data, real pins, or real
   locations in tests or fixtures. Synthetic data only.
9. Full code only. No TODO stubs, no placeholder implementations.

## Do-Not boundaries

- No direct pushes to `main`. No merging outside the standing
  green+clean rule. No agent approves its own PR, merges, or sends a
  message on Glenn's behalf.
- No workflow-file edits from this VM (token lacks `workflow` scope) —
  Glenn's browser/laptop route. `.github/workflows/ci.yml` is the only
  workflow; its push branch allowlist is already stale (ends at
  `wo-011-*`, Track 4 T4-F6) and still must not be touched from here.
- No decision-grade choice settled inside a PR body. Present the
  choice, wait for Glenn's nod. The open decisions are listed in
  `intent.md` and `memory.md`; none closes here.
- Do not re-propose the storage-root GGUF path. Do not re-litigate
  sound areas (SQLCipher vault design, dual-edition split, SAF-only
  shared store, seed reproducibility as a goal) without new evidence.
- Do not touch PR #35's files from another PR. The cyberdeck banner /
  settings / splash surface is #35's scope; other PRs stay out of it.
- No decompiled or proprietary code in the repo, ever. Decompiled
  output lives in clean rooms outside the repo; only behavioral specs
  cross into reports and specs. REA copies are permissive-licensed
  only, with attribution, each its own draft PR.
- No LICENSE change unprompted. The repo is MIT; the license is
  Glenn's decision alone.
