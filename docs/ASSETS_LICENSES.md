# Bundled Asset Licences — HuntingDog

HD-47 draft (16 Dec 2026), inventoried at main `482712fb`. Per-asset
machine-readable record: `manifests/assets_manifest.json` (schema
`2.0.0-draft`), with path, type, source/author, licence, permission basis,
and status per asset. **Owner confirmation is outstanding — this draft is
not final and must not be merged as final until Glenn answers the
owner questions in the manifest (`provenance.owner_questions`, Q1–Q13)
and chooses the final form (repo MIT vs all-rights-reserved carve-out).**

## Counts

- Total inventoried entries: 75
- Known: 1 (vendored `GpxLogger.kt`, MIT)
- Partial: 7 (2 seed databases + 5 bundled JSON data/config files)
- UNKNOWN: 67 (all artwork/icons/glyphs/animations, handbook PDFs, audit blueprint, Gradle wrapper)
- Fonts: none in repo. Sounds: none in repo. GGUF weights: none bundled.

UNKNOWN means author/licence/permission is not recorded in the repo. No
open licence is claimed for UNKNOWN assets, and none may be redistributed
outside the app/repo until Glenn confirms provenance per asset or group.

Corrections vs the prior version of this file: `ic_hound_voice_orb.jpg`
and `ic_hound_voice_orb_night.jpg` were listed here but are not in the
repo tree at the inventoried commit (Q13); round launcher icons, vector
drawables, Lottie animations, bundled data, handbook PDFs, vendored
source, and Gradle wrapper files were not inventoried and now are.

## launcher_icons (20)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/free/res/mipmap-hdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-hdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-mdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-mdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xxhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xxhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xxxhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/free/res/mipmap-xxxhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-hdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-hdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-mdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-mdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xxhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xxhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xxxhdpi/ic_launcher.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/pro/res/mipmap-xxxhdpi/ic_launcher_round.png` | launcher-icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## store_listing_icons (2)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `store_listings/play_icon_free_512.png` | store-listing icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `store_listings/play_icon_pro_512.png` | store-listing icon (raster) | UNKNOWN author; recorded in prior manifest as project-created | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## screens_and_orbs (7)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/res/drawable-nodpi/bg_drone_recon.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_fishing_bathymetry.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_loading_radar.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_menu_topo.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_splash_title.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_splash_title_night.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/bg_survival_journal.jpg` | in-app background/splash artwork (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## tactical_pins (9)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/res/drawable-nodpi/ic_pin_camp.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_compass.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_drone.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_scout.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_secret_fishing.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_stand_blind.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_trail_cam.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_trap.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable-nodpi/ic_pin_water.png` | tactical pin glyph (raster) | UNKNOWN author and source | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## vector_drawables (4)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/res/drawable/bg_launch.xml` | vector drawable (XML) | UNKNOWN author; in-repo file, no attribution recorded | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable/bg_launch_red.xml` | vector drawable (XML) | UNKNOWN author; in-repo file, no attribution recorded | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable/ic_splash_hound.xml` | vector drawable (XML) | UNKNOWN author; in-repo file, no attribution recorded | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/drawable/ic_splash_hound_red.xml` | vector drawable (XML) | UNKNOWN author; in-repo file, no attribution recorded | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## animations (2)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/res/raw/lottie_launch_dial.json` | Lottie animation (JSON) | UNKNOWN author; in-file name only (HuntingDog launch dial), no author metadata | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |
| `app/src/main/res/raw/lottie_launch_dial_red.json` | Lottie animation (JSON) | UNKNOWN author; in-file name only (HuntingDog launch dial), no author metadata | UNKNOWN — unrecorded; not under an open licence until owner confirms | unknown |

## bundled_data (7)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/assets/db/atlas_ref_seed.db` | bundled seed database (SQLite) | Built by etl/build_mn_seed.py from manifests/mn_dnr_seed_manifest.json; regulation rows transcribed from official MN DNR pages (per-row source_url); survival_guides rows have no recorded author | MNDNR General Geographic Data License Agreement as recorded in manifests/mn_dnr_seed_manifest.json (non-exclusive, non-sublicensable; MNDNR acknowledgement required; data may not be sold commercially or privately without written MNDNR permission; DNR retains copyright) | partial |
| `app/src/main/assets/db/layer_catalog_seed.db` | bundled seed database (SQLite) | Built by etl/build_layer_catalog_seed.py from manifests/layer_catalog_seed_manifest.json (12 layers, 10 sources, tile endpoints intentionally NULL) | UNKNOWN for upstream sources — catalog attributions are generic placeholders (e.g. 'Aerial imagery served from an offline pack'); no upstream provider or licence recorded | partial |
| `app/src/main/assets/map/activities.json` | bundled data/config (JSON) | In-repo file; no third-party attribution recorded; individual author UNKNOWN | PARTIAL — presumed project material under repo LICENSE (MIT, Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)) but that coverage is not stated for data/config files; owner to confirm | partial |
| `app/src/main/assets/map/huntingdog_night_style.json` | bundled data/config (JSON) | In-repo file; no third-party attribution recorded; individual author UNKNOWN | PARTIAL — presumed project material under repo LICENSE (MIT, Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)) but that coverage is not stated for data/config files; owner to confirm | partial |
| `app/src/main/assets/map/huntingdog_offline_style.json` | bundled data/config (JSON) | In-repo file; no third-party attribution recorded; individual author UNKNOWN | PARTIAL — presumed project material under repo LICENSE (MIT, Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)) but that coverage is not stated for data/config files; owner to confirm | partial |
| `app/src/main/assets/presets/default_pin_presets.json` | bundled data/config (JSON) | In-repo file; no third-party attribution recorded; individual author UNKNOWN | PARTIAL — presumed project material under repo LICENSE (MIT, Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)) but that coverage is not stated for data/config files; owner to confirm | partial |
| `app/src/main/assets/routing-config.json` | bundled data/config (JSON) | In-repo file; no third-party attribution recorded; individual author UNKNOWN | PARTIAL — presumed project material under repo LICENSE (MIT, Copyright (c) 2026 Glenn Lee Clark IV (GhostMan612)) but that coverage is not stated for data/config files; owner to confirm | partial |

## documentation_assets (20)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `docs/handbooks/android_background_sensors_thermal_complete_masterbook_v1_1.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/android_gradle_kts_ndk_16kb_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/android_graphics_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/android_security_hardening_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/android_sensors_gnss_camerax_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/cv_ocr_drone_complete_masterbook_v1_1_4_hh6b.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/geo_maplibre_mbtiles_complete_masterbook_v1_2.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/git_github_actions_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/jetpack_compose_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/kotlin_android_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/multimedia_mediastore_ffmpeg_whisper_complete_masterbook_6_g07d.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/offline_backup_restore_encrypted_portability_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/offline_mesh_p2p_sync_crdts_complete_masterbook_v1_1_2_zxva.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/on_device_ai_local_llms_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/oss_licensing_compliance_sbom_complete_masterbook_v1_1.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/play_billing_release_complete_masterbook_v1_1.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/sql_sqlite_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/testing_qa_complete_masterbook.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `docs/handbooks/transit_gtfs_multimodal_routing_complete_masterbook_8_pg2x.pdf` | reference handbook (PDF, not shipped in APK) | UNKNOWN author/licence; docs/handbooks/README.md records the set as handed over by Glenn (4-8 Dec 2026); some PDF metadata authors recorded there as 'Sovereign Engineering Masterbook Series' or 'Gemini' | UNKNOWN — no licence recorded in repo | unknown |
| `blueprints/HuntingDog_Audit.html` | audit blueprint (HTML, not shipped in APK) | UNKNOWN author | UNKNOWN — no licence recorded in repo | unknown |

## vendored_source (1)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `app/src/main/java/com/huntingdog/core/track/GpxLogger.kt` | vendored/adapted source code | Mikhail Angelov; adapted from mikhail-angelov/2maps-and master 9359cd29025359c3561d22106586df100e2fe4c8 (full provenance in file header) | MIT License, Copyright (c) 2025-2026 Mikhail Angelov (full notice in file header and NOTICE) | known |

## build_tooling (3)

| Asset | Type | Source/author | Licence | Status |
| --- | --- | --- | --- | --- |
| `gradle/wrapper/gradle-wrapper.jar` | build tooling (Gradle wrapper) | Gradle wrapper for distribution gradle-9.3.1-bin.zip (gradle/wrapper/gradle-wrapper.properties, sha256 pinned there) | UNKNOWN in repo — no Gradle licence recorded in repo metadata | unknown |
| `gradlew` | build tooling (Gradle wrapper) | Gradle wrapper for distribution gradle-9.3.1-bin.zip (gradle/wrapper/gradle-wrapper.properties, sha256 pinned there) | UNKNOWN in repo — no Gradle licence recorded in repo metadata | unknown |
| `gradlew.bat` | build tooling (Gradle wrapper) | Gradle wrapper for distribution gradle-9.3.1-bin.zip (gradle/wrapper/gradle-wrapper.properties, sha256 pinned there) | UNKNOWN in repo — no Gradle licence recorded in repo metadata | unknown |

## What still needs Glenn

- Q1 Launcher + store icons (22 files): who made them, with what tool/source, and under what licence may they be distributed (repo MIT, or all-rights-reserved carve-out)?
- Q2 Background/splash artwork (7 bg_*.jpg): author and source per file — own work, AI-generated (which tool/terms), stock, or third-party? Permission for commercial/store distribution?
- Q3 Tactical pin glyphs (9 ic_pin_*.png): author and source per file, same questions as Q2?
- Q4 Vector drawables (bg_launch*, ic_splash_hound*) and Lottie animations (lottie_launch_dial*): project-created? By whom, and MIT or reserved?
- Q5 Handbook PDFs (19 files in docs/handbooks/): author(s) and licence, and is redistribution in this public repo permitted? README records some metadata authors as 'Sovereign Engineering Masterbook Series' / 'Gemini' — confirm per book or as a set.
- Q6 blueprints/HuntingDog_Audit.html: author and licence / redistribution basis?
- Q7 Gradle wrapper (jar + gradlew scripts, Gradle 9.3.1): confirm recording Gradle's licence in NOTICE/third-party inventory (none is recorded in the repo today).
- Q8 androidx.core:core-splashscreen 1.0.1 is declared in app/build.gradle.kts but absent from manifests/third_party_dependencies.json/NOTICE with no licence stated in repo: confirm its licence (expected Apache-2.0 as an AndroidX library) before this draft records it as known.
- Q9 Atlas seed data: is the recorded MNDNR licence sufficient for a paid Pro edition given its 'may not be sold commercially or privately without written permission' term, or is written MNDNR permission / the DNR General Data and Software License Agreement needed? Who authored the survival_guides rows? Confirm the exact MNDNR acknowledgement wording for NOTICE/store listing.
- Q10 Layer catalog seed: when tile sources/offline packs are wired, which upstream providers, and under what licences/attributions? (Today endpoints are NULL and attributions are placeholders.)
- Q11 Bundled JSON data/config (activities, map styles, pin presets, routing-config): confirm these are project material under the repo MIT licence, or name any third-party source.
- Q12 Final form (owner call): do confirmed project assets ship under the repo MIT licence, or under an all-rights-reserved/trademark carve-out stated in LICENSE/NOTICE? This draft does not choose.
- Q13 docs/ASSETS_LICENSES.md previously listed ic_hound_voice_orb.jpg / ic_hound_voice_orb_night.jpg, which are not in the repo tree at main 482712fb: were they deleted intentionally, and should any orb artwork be re-added with provenance?
