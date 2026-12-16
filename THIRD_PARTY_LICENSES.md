# Third-Party Licences — HuntingDog

Plan E (A-P2-17). The licence inventory for everything the app ships or
builds with. The machine-readable source of truth is
`manifests/third_party_dependencies.json`; `tools/generate_sbom.py` turns it
into a CycloneDX SBOM, and `--check` fails when a dependency declared in
Gradle (or the llama.cpp tag in CMake) has no record here. NOTE (T4-F2,
8 Dec 2026): the CI step that runs `--check` is not yet wired into
`.github/workflows/ci.yml` — that wiring is a workflow change, not part of
this inventory. The generated attribution file is `NOTICE`.

No AboutLibraries integration was added: it would pull a new Gradle plugin
and runtime dependency into the app for the same inventory this generated
NOTICE + SBOM already record. An in-app Open Source Licences screen remains
a follow-up; it is not built in Plan E.

## Runtime libraries (shipped in the APK)

| Component | Version | Licence |
| --- | --- | --- |
| androidx.core:core-ktx | 1.15.0 | Apache License 2.0 |
| androidx.core:core-splashscreen | 1.0.1 | UNKNOWN in repo — owner confirmation outstanding (HD-47 Q8) |
| com.airbnb.android:lottie-compose | 6.7.1 | Apache License 2.0 (as recorded in app/build.gradle.kts) |
| androidx.documentfile:documentfile | 1.0.1 | Apache License 2.0 |
| androidx.activity:activity-compose | 1.10.1 | Apache License 2.0 |
| androidx.lifecycle:lifecycle-runtime-compose | 2.9.0 | Apache License 2.0 |
| androidx.lifecycle:lifecycle-viewmodel-compose | 2.9.0 | Apache License 2.0 |
| Compose libraries via the Compose BOM (androidx.compose.ui:ui, material3, material-icons-core, material-icons-extended) | BOM 2026.11.01 | Apache License 2.0 |
| org.jetbrains.kotlinx:kotlinx-serialization-json | 1.8.0 | Apache License 2.0 |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.10.1 | Apache License 2.0 |
| androidx.room:room-runtime, room-ktx | 2.7.2 | Apache License 2.0 |
| net.zetetic:sqlcipher-android | 4.21.0 | BSD-style (SQLCipher Community Edition licence) |
| org.bouncycastle:bcprov-jdk18on | 1.81 | Bouncy Castle licence (MIT-style) |
| org.maplibre.gl:android-sdk | 11.8.0 | BSD 2-Clause License |
| androidx.camera:camera-core, camera-camera2, camera-lifecycle, camera-view | 1.3.4 | Apache License 2.0 |
| com.google.zxing:core | 3.5.3 | Apache License 2.0 |
| com.android.billingclient:billing-ktx (Free flavor only — WO-014 trial + Free-to-Pro upgrade) | 7.1.1 | Android Software Development Kit License Agreement |
| llama.cpp (native, fetched at build time by CMake FetchContent, tag `b8999` = commit `b97ebdc98f6053604a19d861c08d8087601b96e0`) | b8999 | MIT License |

Compose libraries resolve through the Compose BOM (`androidx.compose:compose-bom:2026.11.01`);
their individual resolved versions are whatever that BOM pins, and are not restated here.

## Vendored source code (copied into the repo, not a Gradle dependency)

| Component | Source | Licence |
| --- | --- | --- |
| `app/src/main/java/com/huntingdog/core/track/GpxLogger.kt` | mikhail-angelov/2maps-and, master `9359cd2`, `app/src/main/java/com/bconf/a2maps_and/location/GpxLogger.kt` (REA auto-copy, 8 Dec 2026) | MIT License |

The full MIT notice is kept in the file header. Vendored source is not a
Gradle dependency, so it is not recorded in
`manifests/third_party_dependencies.json` and `tools/generate_sbom.py --check`
does not cover it; this section is the inventory record for it.

## Test-only libraries (not shipped in the APK)

| Component | Version | Licence |
| --- | --- | --- |
| junit:junit | 4.13.2 | Eclipse Public License 1.0 |
| org.jetbrains.kotlinx:kotlinx-coroutines-test | 1.10.1 | Apache License 2.0 |
| org.xerial:sqlite-jdbc | 3.46.1.0 | Apache License 2.0 |
| androidx.test:runner | 1.6.2 | Apache License 2.0 |
| androidx.test.ext:junit | 1.2.1 | Apache License 2.0 |
| androidx.compose.ui:ui-test-junit4 (via the Compose BOM) | BOM 2026.11.01 | Apache License 2.0 |
| androidx.compose.ui:ui-tooling, ui-test-manifest (debug only, via the Compose BOM) | BOM 2026.11.01 | Apache License 2.0 |

## Build toolchain (not shipped in the APK)

| Component | Version | Licence |
| --- | --- | --- |
| com.android.application (Android Gradle Plugin) | 9.1.1 | Apache License 2.0 |
| org.jetbrains.kotlin.plugin.compose (Kotlin Compose plugin) | 2.2.10 | Apache License 2.0 |
| org.jetbrains.kotlin.plugin.serialization (Kotlin Serialization plugin) | 2.2.10 | Apache License 2.0 |
| com.google.devtools.ksp (Kotlin Symbol Processing; Room compiler) | 2.3.9 | Apache License 2.0 |

## Notes

- **Apache License 2.0 §4(d) NOTICE:** the Apache-licensed components above
  ship no separate NOTICE file of their own beyond their licence; the
  attribution in this file and in `NOTICE` is the preserved notice. The full
  text of the Apache License 2.0 is the standard published text
  (https://www.apache.org/licenses/LICENSE-2.0) and is not reproduced here.
- **SQLCipher:** the `sqlcipher-android` AAR ships native `.so` files under
  the SQLCipher Community Edition BSD-style licence.
- **Play Billing Library:** `billing-ktx` is licensed under the Android
  Software Development Kit License Agreement, not Apache 2.0 (Google's Play
  Billing Library 4.1 release notes). There is no SPDX identifier for that
  licence; the inventory records it as `LicenseRef-Android-SDK`.
- **llama.cpp:** fetched at build time, not vendored; the pinned tag is
  `b8999` in `app/src/main/cpp/CMakeLists.txt`. Bumping the tag requires a
  matching inventory update, or the `--check` step fails.
- **No model weights are bundled.** GGUF weights are downloaded or imported
  by the user; their licences are recorded per model in
  `manifests/gguf_models.json` (currently empty — no model is shipped or
  suggested) and enforced at download time.
- **Bundled images and other assets:** see `docs/ASSETS_LICENSES.md` and
  the per-asset `manifests/assets_manifest.json` (HD-47 draft) —
  provenance is UNKNOWN for 67 of 75 inventoried entries, partial for 7,
  known for 1 (vendored GpxLogger.kt); no open licence is claimed for
  the unknown entries until Glenn confirms.
- **Seed data:** see `manifests/mn_dnr_seed_manifest.json` — MNDNR General
  Geographic Data License Agreement.
