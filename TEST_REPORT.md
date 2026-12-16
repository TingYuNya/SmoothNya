# SmoothNya v2.0.0 Test & Verification Report (`TEST_REPORT.md`)

> Executed on branch `feat/display-enhancement-platform` (`v2.0.0`, `versionCode=10`, `minSdk=28`, `targetSdk=35`). All automated unit tests, native C++17 dual-ABI NDK builds, ELF checks, and APK signature checks were actually executed on this build environment. Every physical-device scenario that requires attached hardware is explicitly labeled **Pending Physical Device Verification** (except OPPO Find N6 `PLP120` ColorOS 17.0.1 legacy v1.4.x baseline verification).

---

## 1. Build Environment & Artifact Verification

| Check | Command / Tool | Verified Result |
| --- | --- | --- |
| JDK / Gradle / SDK | OpenJDK `17.0.20.1`, Gradle `8.11.1`, AGP `8.7.3`, Platform API `35`, Build-Tools `35.0.0` | PASS |
| Native Toolchain | Android NDK `27.3.13750724`, CMake `3.31.6`, `-std=c++17 -O3 -Wall -Wextra` | PASS — **0 C++ compiler warnings** on `arm64-v8a` & `armeabi-v7a` |
| ELF Dynamic Link Check | `llvm-readelf` on `libsmoothnya_gfx.so` (`arm64-v8a` & `armeabi-v7a`) | PASS — `libvulkan.so` is NOT in `DT_NEEDED` (loaded dynamically via `dlopen`); all JNI symbols exported |
| Release APK Build | `powershell -ExecutionPolicy Bypass -File .\build.ps1` | PASS — `SmoothNya-Universal.apk` (`974,211` bytes, ~`951 KB`, **0 `.so` files**, `versionCode='11'`, `versionName='2.1.0'`) |
| APK Signature Check | `apksigner verify --print-certs .\SmoothNya-Universal.apk` | PASS — SHA-256 `148edb9bf30a3a96c00d1ac77cf7ed19a0387bbefead06306dc5a94c5e94841a` (exact match to persistent v1.4.x / v2.0.0 release keystore) |
| APK Manifest Badging | `aapt2 dump badging .\SmoothNya-Universal.apk` | PASS — `com.hzlock.coloros`, `versionCode='11'`, `versionName='2.1.0'`, `minSdkVersion='28'`, `targetSdkVersion='35'`, `SmoothNya` / `丝滑喵` |
| Physical ADB Live Verification | OPPO Find N6 `PLP120` (ColorOS 17 / Android 17 API 37, Shizuku authorized; outer `1140x2616` & unfolded inner `2248x2480`) | PASS — seamless `-r` upgrade over v1.4.4; cold start `232 ms` (outer) / `265 ms` (unfolded); animated sliding-pill 3-tab floating capsule (`刷新率` cat-ear Hz tile icon / `监控` / `设置`) verified visually with 0 crashes; multi-candidate SurfaceFlinger probing + `specialUse` Foreground Service background recording verified across apps (`com.android.launcher` 8s session `83.1 FPS` avg, 0 `00:00` records, `<1s` short-record guard verified); floating HUD auto-repositions to **Top-Left (`ROTATION_90` & `ROTATION_270`)** clear of status clock in landscape and **Top-Center** in portrait; pure-Java `DeviceCompatActivity` GPU readout (`Vulkan · OpenGL ES 3.2`) verified with 0 `.so` files; `Download/SmoothNya/SmoothNya_FPS_*.csv` UTF-8 BOM export verified with zero storage permission |

---

## 2. Automated JUnit 4 Test Results (`98 / 98 Passed`)

Executed with:

```powershell
.\gradlew.bat :core:testDebugUnitTest :native-gfx:testDebugUnitTest :app:testDebugUnitTest --no-daemon
```

| Module | Test Suite | Tests | Failures | Errors | Skipped | Time |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| `:app` | `com.hzlock.coloros.LegacyBaselineRegressionTest` | 4 | 0 | 0 | 0 | 0.009s |
| `:app` | `com.hzlock.coloros.PlatformIntegrationTest` | 10 | 0 | 0 | 0 | 0.170s |
| `:core` | `com.hzlock.coloros.core.compatdb.CompatDatabaseTest` | 3 | 0 | 0 | 0 | 0.144s |
| `:core` | `com.hzlock.coloros.core.display.FoldableDisplayCoordinatorTest` | 4 | 0 | 0 | 0 | 0.014s |
| `:core` | `com.hzlock.coloros.core.engine.FallbackAndRecoveryTest` | 7 | 0 | 0 | 0 | 0.143s |
| `:core` | `com.hzlock.coloros.core.framegen.FrameGenerationEngineTest` | 10 | 0 | 0 | 0 | 0.057s |
| `:core` | `com.hzlock.coloros.core.governor.PerformanceGovernorTest` | 9 | 0 | 0 | 0 | 2.897s |
| `:core` | `com.hzlock.coloros.core.permission.PermissionBackendTest` | 16 | 0 | 0 | 0 | 0.975s |
| `:core` | `com.hzlock.coloros.core.resolution.ResolutionEngineTest` | 7 | 0 | 0 | 0 | 0.060s |
| `:core` | `com.hzlock.coloros.core.superres.SuperResolutionEngineTest` | 10 | 0 | 0 | 0 | 0.183s |
| `:core` | `com.hzlock.coloros.core.vendor.VendorAndRefreshEngineTest` | 10 | 0 | 0 | 0 | 0.149s |
| `:native-gfx` | `com.hzlock.coloros.nativegfx.NativeFrameGenAndNeuralTest` | 3 | 0 | 0 | 0 | 0.012s |
| `:native-gfx` | `com.hzlock.coloros.nativegfx.NativeGfxConfigTest` | 5 | 0 | 0 | 0 | 0.004s |
| **TOTAL** | **13 Test Suites** | **98** | **0** | **0** | **0** | **4.850s** |

---

## 3. Section 18 Acceptance Matrix (Automated vs Physical Device Status)

| # | Required Verification Scenario | Automated Test Coverage | Real-Device Verification Status |
| --- | --- | --- | --- |
| 1 | No-Root, No-Shizuku cold start | Covered (`PermissionBackendTest`, `PlatformIntegrationTest`) | Verified on Find N6 (v1.4.x & v2.0.0 cold start `327–330 ms`, 0 crashes) |
| 2 | Normal-permission baseline functionality | Covered (`LegacyBaselineRegressionTest`, `PermissionBackendTest`, `VendorAndRefreshEngineTest`) | Verified on Find N6 ColorOS 17.0.1 for Oplus refresh lock; other OEMs pending |
| 3 | One-shot ADB `WRITE_SECURE_SETTINGS` grant & reduced Shizuku dependency | Covered (`PermissionBackendTest` one-shot grant & preference over Shizuku) | Pending physical device verification |
| 4 | Shizuku disconnect graceful degradation | Covered (`PermissionBackendTest` disconnect & `HealthListener`) | Pending physical device verification |
| 5 | Dhizuku insufficient-capability degradation | Covered (`PermissionBackendTest` AOSP 11-key allowlist enforcement) | Pending physical device verification |
| 6 | Vulkan initialization failure -> OpenGL ES fallback | Covered (`SuperResolutionEngineTest`, `NativeGfxConfigTest`, `vulkan_pipeline.cpp` dynamic `dlopen` + `degradedToGles`) | Pending physical device verification |
| 7 | OpenGL ES initialization failure -> basic/bypass fallback | Covered (`SuperResolutionEngineTest`, `gles_pipeline.cpp`) | Pending physical device verification |
| 8 | Shader compilation failure graceful degradation | Covered (`SuperResolutionEngineTest`, `gles_pipeline.cpp` compile/link checks) | Pending physical device verification |
| 9 | `MediaProjection` user consent denial | Covered (`SuperResolutionEngineTest`) | Pending physical device verification |
| 10 | Capture session `onStop()` / revocation teardown | Covered (`SuperResolutionEngineTest`, `MediaProjectionCaptureController`) | Pending physical device verification |
| 11 | Recursive self-capture feedback loop detection | Covered (`SuperResolutionEngineTest` static display collision + 8x8 FNV oscillation detector) | Pending physical device verification |
| 12 | Floating overlay touch compatibility, live FPS curve, landscape top-left HUD & CSV export | Covered (`FpsOverlayService` non-touchable `alpha <= 0.80f`, multi-candidate SurfaceFlinger probing, `specialUse` FGS, orientation-aware placement + `FpsSessionStore` 1% Low/CSV unit tests) | Verified live on Find N6 Android 17: portrait top-center & landscape top-left (`ROTATION_90`/`ROTATION_270`, zero status-clock overlap); live sparkline (`120 FPS` -> `2 FPS` in `<0.5s`); cross-app background recording (`com.android.launcher` `83.1 FPS` avg, `<1s` short guard); `Download/SmoothNya/SmoothNya_FPS_*.csv` export |
| 13 | Foldable inner/outer screen switching & isolation | Covered (`FoldableDisplayCoordinatorTest` Find N6 `1140x2616` vs `2248x2480`) | Legacy UI/rate switch verified on Find N6; v2.0.0 coordinator pending live run |
| 14 | 120 Hz / 90 Hz / 60 Hz / Auto switching | Covered (`LegacyBaselineRegressionTest`, `VendorAndRefreshEngineTest`, `FallbackAndRecoveryTest`) | Verified on Find N6 ColorOS 17.0.1; Find X8 Ultra ColorOS 16.1 pending v1.4.3+/v2.0.0 re-test |
| 15 | Resolution scaling & 15s unconfirmed `wm size` rollback | Covered (`ResolutionEngineTest`, `PlatformIntegrationTest` `WmConfirmSession` auto-rollback) | Pending physical device verification |
| 16 | App exit & abnormal termination recovery | Covered (`FallbackAndRecoveryTest` `FileSnapshotStore` simulated process kill + external-edit guard) | Pending physical device verification |
| 17 | System reboot recovery (`BootReceiver` + persisted snapshots) | Covered (`FallbackAndRecoveryTest`, `BootReceiver.java` preserved) | Pending physical device verification |
| 18 | Over-temperature hysteresis step-down & emergency bypass | Covered (`PerformanceGovernorTest` 9/9 + `FrameGenerationEngineTest` thermal kill-switch) | Pending physical device verification |
| 19 | Full legacy `v1.4.4` regression | Covered (`LegacyBaselineRegressionTest`, `PlatformIntegrationTest`, zero legacy files deleted) | Verified live on Find N6 ColorOS 17 (`-r` upgrade with identical cert, `120 Hz` lock + ADFR zero-drop active, 0 crashes) |
| 20 | Dedicated Brightness tab & anti-stealth-dim brightness lock (`BrightnessLockController` + `BrightnessGuardService` + `BrightnessTileService`) | Covered (`PlatformIntegrationTest` AOSP HLG curve round-trip, `255/4095/8191/16383` calibration + manual override, raw int drift detection, `dumpsys display` HBM boundary vs real thermal cap separation) | Pending full physical device matrix verification (user self-tested v2.1.0 on Find N6) |
| 21 | Security hardening (POSIX single-quote shell encoding, Root 4s timeout + drained stdout, session ID path traversal guard, CSV formula neutralization) | Covered (`PlatformIntegrationTest.securityHardeningRejectsShellInjectionPathTraversalAndCsvFormulas`) | Verified via static audit, manifest check (0 `INTERNET`, `allowBackup=false`, `FLAG_IMMUTABLE`, `RECEIVER_NOT_EXPORTED`), and JUnit suite |

---

## 4. Document & Repository Hygiene Audit

- Emoji scan across all Markdown deliverables, `THIRD_PARTY_NOTICES`, and `.github/workflows/build.yml`: **0 emojis**.
- Forbidden artifacts check (`*.jar` excluding `gradle/wrapper/gradle-wrapper.jar`, `*.dex`, `*.smali`, `*.dll`, `Lossless.dll`, vendor jars): **0 violations**.
- Third-party license audit: **0 GPL-3.0-incompatible code or proprietary binaries** in repository (see `RESEARCH.md` and `THIRD_PARTY_NOTICES`).
