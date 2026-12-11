# SPEC: PR #35 settings drawer never opens on Tune tap (vault smoke, 2x identical)

Status: REAL DEFECT, NOT VM-FIXABLE from static reading. #35 LEFT OPEN.
Head: 6d9e7424 (fix commit for the matchParentSize compile error).
Branch: feat/cyberdeck-banner-settings-splash. Base fec425a3 (stale vs main f8aa80ff).

## Symptom (deterministic, 2 consecutive runs)
android-vault fails in tools/smoke_release_apks.py, free edition:
`RuntimeError: free: settings drawer content not shown after opening`
- Run 48104401279 attempt 1, vault job 147621775593 (16:34:51 UTC)
- Run 48104401279 attempt 2 (re-run of failed jobs), vault job 147626994733 (16:42:06 UTC)
- Both: tap "Open Settings" at (991, 69), poll 15s for text "Settings • Vault",
  never appears; final dump shows Vault tab, no drawer. App alive, no crash/ANR.
- etl-and-android is SUCCESS on the same head both times (compile fix verified).

Logs: vault-fail-35-full.log, vault-fail-35b-full.log (work dir).

## What was verified statically (all reads correct — no fix to make from here)
- AppBanner Tune button: CyberdeckIconButton onClick = onOpenDrawer,
  contentDescription "Open Settings", bounds [960,38][1023,101] px, tap (991,69)
  is its centre. (HuntingDogApp.kt:596-601)
- AppBanner call site (non-Map tabs): onOpenDrawer = { settingsDrawerOpen = true }.
  (HuntingDogApp.kt:259-264)
- Drawer: AnimatedVisibility(visible = settingsDrawerOpen) in a full-screen Box
  overlay sibling of the Scaffold; Surface 320dp right-aligned with title
  Text("Settings • $tab") -> "Settings • Vault" on the Vault tab, Close button
  "Close Settings". (HuntingDogApp.kt:475-530)
- CyberdeckIconButton: 48dp Box, .clickable(onClick) after clip/background,
  enabled by default. (CyberdeckIconButton.kt)
- Swipe-zone Box (right edge, 24dp wide, offset y=96dp, below the 52dp banner)
  cannot cover the banner tap at y~26dp. No code path closes the drawer on tap
  (BackHandler only on back press; scrim clickable only while open).
- The drawer check is NEW in #35 (smoke script changed "Hound Mind & Soul" ->
  "Settings • Vault" for the WO-014 per-tab drawer). It has never passed on any
  head, so there is no last-good reference; the interaction may have been broken
  since the WO-014 rebase of #35.

## Hypotheses to test on device/laptop (in order)
1. Tap interception: does an invisible overlay (swipe-zone pointerInput,
   AnimatedVisibility scrim, or the LazyColumn) consume the Tune tap? Tap the
   Tune button manually on a device/emulator with layout bounds shown and watch
   settingsDrawerOpen (add a temporary log or use Layout Inspector).
2. AnimatedVisibility with animations disabled (smoke sets animator scale 0):
   does the slideInHorizontally+fadeIn enter transition ever report visible?
   Try removing the enter/exit transitions or testing with animations on.
3. CyberdeckIconButton clickable vs graphicsLayer clip: does the 48dp clickable
   actually receive the tap (replace temporarily with a plain IconButton and
   re-run the smoke step)?
4. State: is settingsDrawerOpen reset by a recomposition (remember scope) or
   does the Crossfade(launching)/GlobalSettingsScreen branch recompose the
   Scaffold and drop the state? Log the state change on Tune tap.

## Resume point
- Fix on branch feat/cyberdeck-banner-settings-splash (head 6d9e7424), re-run
  vault; etl is already green on this head, so only the vault job needs to go
  green. Then merge under the standing rule (green + MERGEABLE/CLEAN).
- Do NOT re-run the vault job again from the VM without a code change: two
  identical failures already discriminate flake vs real.
- Note: #35's base fec425a3 is 3 merges behind main; if the drawer fix takes a
  while, the PR will need a rebase onto current main (code files, not the
  handbook rebase script) before merging.
