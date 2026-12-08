# WO-013 Field UX QA Receipt — Moto G (2025)

- Device: Moto G (2025), serial `ZT4222BMWN`, Android 16 / API 36, arm64-v8a (per vault-gate results)
- Tested app source: `4710e80` (JVM/Python/seed gates), `5bfc50b` (Moto vault gate + release smoke; diff after `4710e80` is androidTest-only)
- Capture method: Pro debug APK installed on-device; UI verified by screenshots and `uiautomator` hierarchy dumps during this session (probe files removed afterwards)

## Deterministic gates

- JVM: Free 314 / Pro 313, zero failures — including new `DnrUrlPolicyTest`, `LiveMapStyleTest`, `SovereignGgufDirsTest`, `SurvivalCategoriesTest`, `HoundOrbModeTest` cases
- Python: 42 passed; asset manifest and release hygiene verification PASS
- Seed: reproducible double-build SHA-256 `09eaf56f72269e692243cbfd5ae150f294deae070064c4e97824f2d1ce349afb`; seed gate re-pinned (dump SHA-256 `fee6436223fe072e4d27290b1cfcbbedbe9b64445159433062820e3bc1cd4765`) and passing; 14 survival guides (was 4)
- Moto vault gate: 47 Android cases per edition PASS plus distinct-PID restarts (Free `30215 → 30258`, Pro `31465 → 31508`), including the offline MBTiles/PMTiles render tests — offline rendering stays verified with zero network
- Minified R8 release smoke (ephemeral-signed): PASS both editions (Free pid `3587`, Pro pid `4589`)

## On-device confirmations

- **Live map layers**: Street (OpenStreetMap), Topo (OpenTopoMap), and Satellite (Esri World Imagery) HTTPS tiles rendered on the physical Moto with the compact layer chip switcher (Street/Topo/Satellite/Offline) overlaid; status line names the active source and attribution. Offline mode remains the existing local MBTiles/PMTiles path.
- **Live GPS**: real fix recorded by the platform at `44.929515, -93.101018` (hAcc 2.1 m, 19 satellites); the map centered on the fix at street zoom with the blue location puck, heading line, and accuracy halo; "Center on Me" button present. No hardcoded demo waypoints exist in the UI/data model — the map renders vault pins, public-land centers, tracks, and recon waypoints only.
- **Animated dog Hound orb**: the Hound sheet renders the glowing orb with a geometric hound-head silhouette (ears, eyes, nose) in Idle mode on-device. Listening/Thinking/Speaking animation states are implemented and mode-selected by tested pure logic (`houndOrbMode`); only Idle was captured in this probe.
- **In-app MN DNR mini-browser**: tapping "View official source" opened the hardened WebView dialog in-app (no external browser) showing the live MN DNR deer page with Back/Forward/Reload, page title "Deer hunting | Minnesota DNR", host `www.dnr.state.mn.us`, and Close. Allowlist/blocking is JVM-tested (HTTPS + `*.dnr.state.mn.us`/`dnr.state.mn.us`/`*.state.mn.us` only; cleartext, lookalike hosts, user-info URLs, and file schemes blocked). The offline fallback state is implemented but was not exercised with networking disabled in this probe.
- **Survival skills**: Category dropdown ("All categories" plus the six catalog categories) and expandable cards with priority badges rendered on-device; expanding a card showed the numbered step checklist and red warnings. FTS5 search behavior is covered by JVM and device tests.
- **Shared `.Sovereign_GGUFs`**: the Hound sheet displayed the resolved path `/storage/emulated/0/.Sovereign_GGUFs` and the "Link .Sovereign_GGUFs folder" SAF button. A probe `.gguf` file placed in that directory via shell was listed by the shell and removed after the probe; direct app-private fallback scanning is JVM-tested. The SAF picker flow itself (user grant + copy) requires an interactive folder choice and was not driven in this probe; no `MANAGE_EXTERNAL_STORAGE` permission is declared or requested.

## Navigation addendum (right-side Settings drawer, 4 tabs)

- Bottom bar is now exactly Map / Atlas / Survival / Vault in order, with Rounded icons when selected and Outlined icons when unselected (Map, MenuBook, LocalFireDepartment, Lock).
- Settings moved out of the bottom bar into a right-side sidebar drawer: top-bar Tune trigger (`contentDescription = "Open Settings"`) at the top-right below the status bar, scrim tap / Close Settings button / rightward swipe to close, and a right-edge swipe strip that is disabled on the Map tab (`gesturesEnabled` equivalent: `tab != "Map"`) so panning the live map never opens it. Material 3's `ModalNavigationDrawer` is start-anchored only, so the end-side drawer is implemented with equivalent sheet/scrim/gesture behavior.
- Verified on the Moto G: the release smoke (ephemeral-signed, both editions) drives all four tabs in order plus drawer open/close through the real UI (Free pid `28490`, Pro pid `29061`); hierarchy dumps show the drawer panel anchored right (title x≈195/720, Close at far right) with edition, version, shared GGUF path, and Hound Mind & Soul content. Screenshot capture of the opened drawer was repeatedly defeated by the secure lockscreen re-locking; the tap-driven smoke and hierarchy bounds are the recorded evidence. The renamed instrumentation test `fourTabsReachableInOrderAndSettingsDrawerOpensAndCloses` passes in the 48-test vault gate (Free `14760 → 14804`, Pro `16771 → 16816`).

## Addendum 2 — tactical compass tape + splash screen

- **Compass tape**: `CompassTapeMath` (initial bearing, haversine, relative bearing, shortest-arc heading smoothing, ±60° FOV clamp, distance/heading formatting) is JVM-tested including 359°↔1° wraparound. The tape HUD is pinned across the top of the Map screen: 5° ticks, taller 15° ticks, cardinal/intercardinal labels, center lubber caret with `042° NE`-style badge, vault/mesh/recon waypoint diamonds color-coded by pin type at their real relative bearings, edge chevron for a focused waypoint outside the FOV, and nearest/selected waypoint distance near the reticle. It degrades to a static `000° N` tape with no markers when GNSS/compass is unavailable, and heading comes from the existing sensor repository lifecycle (no new listeners). On this Moto the tape composition is verified by the 48-test instrumentation vault gate at the addendum head (Free `11309 → 11353`, Pro `12507 → 12550`); a screenshot of the tape itself was repeatedly defeated by the secure PIN lockscreen re-engaging between commands, so no tape image is claimed.
- **Splash screen**: the stock black/white system splash (stock Material theme, white-backed PNG launcher icon circle-cropped) is replaced by a tactical-charcoal theme (`Theme.HuntingDog`: `#101613` day / `#0A0D0B` night background) with a transparent vector hound-head splash icon and matching icon background color, eliminating the white box. Verified on-device: burst capture shows the charcoal splash with the centered green hound head and no white box.

## Addendum 3 — immersive full-screen map HUD

- The MapLibre canvas fills the entire Map tab between the banner and bottom navigation bar; all HUD elements float over it in one `Box` overlay.
- Order below the `"Hunting Dog • Map"` banner: full-width `TacticalCompassTape` with zero horizontal padding and a lighter transparent background, then the shadowed Heading/telemetry and tile-status texts directly over the map (no opaque surface), then a row with the compass-rose button (upper-left) and the single collapsed layer dropdown (upper-right, active layer only, menu switches and collapses).
- Compass rose: single tap resets map bearing North-Up (`CameraPosition.bearing(0)` animated); double-tap centers/zooms on the live location with a graceful no-fix message. The standalone "Center on Me" button and the four layer chips are gone.
- Bottom bar (SpaceBetween row over the map): Drop pin left, the animated dog Hound orb dead-center (104dp, refined silhouette: shorter/wider ears, larger skull, centered unclipped in Day and Red-Light; static low-power render on the map dock, full animation in the Hound sheet), Map tools right. The Live/Offline attribution line is collapsed into a small circled-ⓘ button flush (zero padding) below Map tools at the bottom-right corner, expanding on tap to small white shadowed text. All four tabs share one 52dp image banner (≥50% shorter than the former 108dp header, text at the top edge): splash-hound logo button at left opens the full-screen global user settings page, tab name center-left, Tune button at right opens the per-tab slide-out settings drawer; the old scaffold top-bar strip is removed.
- Verified by the 48-test Moto vault gate at the addendum head (Free `26659 → 26736`, Pro `28342 → 28386`) and the release smoke's tab+drawer drive; hierarchy dumps confirm the right-anchored drawer panel (Close at far right). Tape/drawer screenshots remain defeated by the secure lockscreen re-engaging between commands — no image is claimed for those frames.

## Reconciliation note

After the captures above, two further branch commits landed (`134fb44` bottom control bar/banner settings/bigger animated orb; `1eca3ed` compass-tape performance, drawer BackHandler/semantics, DNR error states, splash v31 split, haversine/smoothing guards) and `main` advanced to `365f4d2` (Plan A/B). The merge (`2534d68`) resolved conflicts in `HuntingDogApp.kt`, `SensorsForegroundTest`, and `verify_android_vault.py` preserving both sides; merged-tree JVM suites pass (Free 475 / Pro 474). The screenshots/hierarchy evidence above was captured pre-reconciliation at the recorded heads.

## Limits

- Live tile rendering requires network on the device (verified on the bench Wi-Fi); with no network the live modes show the MapLibre canvas without tiles and Offline mode remains fully functional from local packs.
- GPS accuracy indoors depends on the platform fix; the last-known fallback is used when no live fix is available.
- Live camera-to-screen QR, two-device radio range characterization, and physical DJI flight remain outside this receipt (see WO-012/WO-012B and WO-011 receipts).
