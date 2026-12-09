# SmoothNya Upstream Open-Source Research & License Compliance Report

> All 22 target repositories (+ companion `lsfg-vk-android` and `Dhizuku-API` submodules) were shallow-cloned into an isolated off-repo scratch workspace, pinned to exact commit SHAs, inspected directly at the source-code level (Java/Kotlin/C++/GLSL/HLSL/AIDL/LICENSE), and audited against SmoothNya's `GPL-3.0` license. Zero third-party binaries, proprietary shaders, or incompatible source code were copied into SmoothNya.

## Master Summary & GPL-3.0 Compatibility Matrix

| # | Repository | Pinned Commit SHA | License | GPL-3.0 Compat | SmoothNya Architectural Decision |
| --- | --- | --- | --- | --- | --- |
| 1 | `mahmutaunal/Adaptive-Hz` | `a82bf587` | MIT | Compatible | Reference multi-OEM refresh keys & Samsung token lease |
| 2 | `OhMyDitzzy/Scalara` | `f5e0b226` | Apache-2.0 | Compatible | Reference one-shot `WRITE_SECURE_SETTINGS` grant & FGS countdown revert (exclude `hidden_api_policy` mutation) |
| 3 | `Dreamucxe/GameCore` | `6fe61af6` | MIT | Compatible | Reference Android 13 vs 14+ `cmd game set` scaling grammar & AOSP safe refresh write order |
| 4 | `hoanfnho7/GameUpscaler` | `2a412924` | MIT | Compatible | Reference `SurfaceFlinger --timestats` real FPS, DRM/GPU sysfs telemetry & vivo `rms` Binder design |
| 5 | `neveSZ/onehz` | `b16a186f` | MIT | Compatible | Reference zero-fork `IContentProvider` settings, HyperOS 1/2/3 dual keys & Samsung `SemFloatingFeature` |
| 6 | `anlaki-py/akihz` | `bba20c75` | MIT | Compatible | Reference unknown-OEM snapshot-diff discovery, rollback journal & mandatory `--timestats -disable` cleanup |
| 7 | `Kangmori/Hz120Switch` | `99390261` | None (All Rights Reserved) | **INCOMPATIBLE** | **DO NOT REUSE CODE**; cite only factual ColorOS 16 empirical behavior (`peak_refresh_rate=1` under UID 2000) |
| 8 | `jiesou/Android-Screener` | `731f6b9e` | MIT | Compatible | Reference `IWindowManager` forced display size flow (note: its Frame Rate tab is unimplemented) |
| 9 | `FrankBarretta/LSFG-Android` (+ `lsfg-vk-android`) | `da867e91` / `b55b1820` | Custom Non-Commercial / MIT (vk) | **INCOMPATIBLE (App/DLL)** | **DO NOT REUSE App or proprietary `Lossless.dll` shaders**; MIT vk AHB import patterns studied for clean-room design |
| 10 | `FrankBarretta/LSFG-Android-Application` | `b8475419` | Contradictory GPL-3.0 vs Non-Commercial README | **INCOMPATIBLE / AMBIGUOUS** | **DO NOT REUSE CODE**; clean-room independent Android capture & presentation implementation |
| 11 | `Taveszfito/MotionStride` | `9bd205b3` | Custom / Derivative of LSFG (`Lossless.dll` + prebuilt `.so`) | **INCOMPATIBLE** | **DO NOT REUSE CODE OR BINARIES**; independent open-license optical flow & pacing engine built from scratch |
| 12 | `GPUOpen-Effects/FidelityFX-FSR` | `a21ffb8f` | MIT | Compatible | **REUSE ALGORITHM**: AMD FSR 1.0 EASU (12-tap directional Lanczos2) & RCAS (5-tap no-clip sharpen) |
| 13 | `GPUOpen-LibrariesAndSDKs/FidelityFX-SDK` | `7539ae8b` | MIT (source) / Binary-only signed DLLs | **Source OK / Signed DLLs FORBIDDEN** | **DO NOT DISTRIBUTE `signedbin/*.dll`**; reference only MIT GPU source math |
| 14 | `Snowapril/fsr3-android` | `3a369b3d` | MIT (source) / Prebuilt DLLs | **Source OK / Prebuilt DLLs FORBIDDEN** | Reference MIT standalone CAS (`ffx_cas.h`) & pure-RGB optical-flow concepts (patching Mali subgroup-16 issue); full FSR3 FI requires game depth+MV |
| 15 | `bloc97/Anime4K` | `7684e958` | MIT | Compatible | Reference MIT spatial/CNN shaders translated to explicit Vulkan/GLES passes with `RGBA16F` signed intermediates |
| 16 | `Tencent/ncnn` | `3c87e84f` | BSD-3-Clause | Compatible | Benchmark-gated Vulkan FP16 neural SR backend architecture & optional C++ runtime integration |
| 17 | `MuntashirAkon/libadb-android` | `c849886e` | Dual GPL-3.0-or-later / Apache-2.0 | Compatible | Reference Android 11+ wireless ADB TLSv1.3 + SPAKE2 pairing & pure-Java protocol (avoiding 4 identified upstream pitfalls) |
| 18 | `tytydraco/LADB` | `60f48029` | Custom BSD-like (Clause 3 Play Store ban) | **INCOMPATIBLE** | **DO NOT REUSE CODE OR BINARIES** |
| 19 | `RikkaApps/Shizuku-API` | `5ab1d6f8` | MIT | Compatible | Primary privileged channel patterns (`ShizukuProvider`, `IShizukuService`, `ShizukuBinderWrapper`, `UserService`) |
| 20 | `iamr0s/Dhizuku` (+ `Dhizuku-API`) | `9aa183f5` / `b071b449` | GPL-3.0-or-later / MIT | Compatible | Honest scoped Device Owner backend (verified via AOSP `DevicePolicyManagerService`: can toggle `adb_wifi_enabled`, CANNOT write `peak/min_refresh_rate` or invoke `cmd game`/`wm`) |
| 21 | AOSP `platform/frameworks/base` | `1cdfff55` | Apache-2.0 | Compatible | Authoritative verification of `DisplayModeDirector`, `GameManagerService`, `WindowManagerShellCommand`, `MediaProjection` (API 34+ single-app & `FLAG_SECURE`), `Display`/`Surface` |
| 22 | AOSP `platform/frameworks/native` | `4f463a6b` | Apache-2.0 | Compatible | Authoritative verification of SurfaceFlinger Scheduler VRR/ARR, `AHardwareBuffer` zero-copy usage flags, `service call` parcel rules (`null` for `IBinder`) |

---

## Part 1: Multi-Vendor Refresh Rate, Resolution Scaling & Telemetry Projects (Group A)

# SmoothNya Upstream Research — Group A Source-Code Audit Report

**Audit Date:** 2026-12-10  
**Target Downstream Project:** SmoothNya (`GPL-3.0`)  
**Scope:** Real source-code audit (shallow clone `--depth 1` + GitHub REST metadata/releases/issues) of 8 upstream Android refresh-rate, resolution-scaling, and performance-telemetry repositories.  
**Verification Standard:** Every Settings key, Binder transaction, AIDL interface, shell command, permission check, and known bug below was directly verified in cloned source files and GitHub API responses.

---

## Executive Summary & Comparison Matrix

| # | Repository | Pinned Commit SHA | License (Verified) | GPL-3.0 Compat | minSdk / targetSdk | Primary Transport | Core Verified Capabilities | Key Audit Finding / Gotcha |
|---|---|---|---|---|---|---|---|---|
| 1 | [Adaptive-Hz](https://github.com/mahmutaunal/Adaptive-Hz) | `a82bf587e6c1b00b9615d88161f8962fdf820bd2` | **MIT** | **Compatible** (preserve copyright/MIT notice) | 31 / 37 | `WRITE_SECURE_SETTINGS` + Accessibility + Shizuku `UserService` + Root (legacy/grant) | Samsung `IRefreshRateToken` Binder tokens, HyperOS 1/2/3 key routing + reversible leases, `getevent -lt` touch boost | `OtherStrategy` writes `secure/refresh_rate_mode` blindly (breaks Lenovo ZUI, Issue #36); relies heavily on Accessibility Service |
| 2 | [Scalara](https://github.com/OhMyDitzzy/Scalara) | `f5e0b226c1a598e346d955c456bf17c521ce7ca7` | **Apache-2.0** (+ `NOTICE`) | **Compatible** (GPLv3+ accepts Apache-2.0; preserve `NOTICE`) | 24 / 36 | One-shot Shizuku `UserService` (`pm grant`) -> in-process `IWindowManager` reflection | One-shot `WRITE_SECURE_SETTINGS` grant, `IWindowManager` forced size/DPI, FGS countdown auto-revert (`PreviewRevertService`) | Globally disables `hidden_api_policy* = 1` and never restores it; `MyUserService` waits before draining stdout/stderr |
| 3 | [GameCore](https://github.com/Dreamucxe/GameCore) | `6fe61af6f87a0570d26485386d1b90bcc98ea5b7` | **MIT** | **Compatible** | 26 / 34 | Reflected `Shizuku.newProcess` + `WRITE_SETTINGS` / `WRITE_SECURE_SETTINGS` | Per-app `cmd game` (Android 13 vs 14+ grammar), `wm size` with dead-man's switch, `min=0 -> peak -> min` write ordering + `dumpsys display` read-back, `ShizukuStartupProvider`, `gfxinfo framestats` | Uses `@hide Shizuku.newProcess` instead of `UserService`; `gfxinfo` cannot read Vulkan/Unity `SurfaceView` games (honestly reported) |
| 4 | [GameUpscaler](https://github.com/hoanfnho7/GameUpscaler) | `2a412924de5c837c91089edc55c7273bc6aae20f` | **MIT** | **Compatible** | 26 / 34 | Root (`su`) or reflected `Shizuku.newProcess` + `ShizukuBinderWrapper` (`rms`) | SSAA `wm size`/`wm density`, **Vivo/iQOO `rms` Binder `tx=36/24`**, `SurfaceFlinger --timestats` + DRM sysfs FPS, GPU/CPU/VRAM/Thermal/Wattage HUD, Thermal Guard | Blindly writes Hz (e.g. `120`) into `secure/refresh_rate_mode` (wrong on Samsung); never disables `--timestats` on service destroy |
| 5 | [onehz](https://github.com/neveSZ/onehz) | `b16a186f89f46e2de4c8f9772fc4bdd8b767b306` | **MIT** (`NOTICE`: Adaptive-Hz; `LICENSES/GPL-3.0.txt` is README Obtainium badge only) | **Compatible** (preserve MIT + Adaptive-Hz notices) | 31 / 37 | Shizuku `UserService` (**zero-fork Binder `DirectSettingsClient`** + `Os.poll` evdev + `IActivityTaskManager`) | **Direct `SettingsProvider` Binder RPC**, zero-process binary `/dev/input/eventX` parser, zero-Accessibility `ITaskStackListener` foreground + Codec2/MediaSession video detection, Samsung ECO/AOD keys, F-Droid offline flavor | Fails closed outside Samsung/Xiaomi/verified AOSP; `ITaskStackListener` hardcodes transaction code `1` |
| 6 | [akihz](https://github.com/anlaki-py/akihz) | `bba20c7569b2f73f38e6f2ced64d727a3122c21e` | **MIT** | **Compatible** | 30 / 36 | Shizuku `UserService` (manual Parcel `ICommandService`) OR Root (`su`) | 10-OEM `OemKeyCatalog`, snapshot-diff `SettingsCandidateDetector` + transactional `CustomProfileManager`, `SurfaceFlinger --timestats -dump -clear` + ms-quantization FPS fix | **Security flaw:** `DebugCliReceiver` is `exported="true"` with no permission guard; `refresh_rate_mode` writes `2/3` even on Samsung (wrong); `isXiaomi()` omits `poco` |
| 7 | [Hz120Switch](https://github.com/Kangmori/Hz120Switch) | `993902615fc85794bb10efea6b3fc7388c7827f4` | **NONE** (no `LICENSE` file or header — **All Rights Reserved**) | **NOT Compatible** (code cannot be copied; empirical facts/concepts only) | 26 / 35 | Shizuku `UserService` (`IUserService.aidl`, `sh -c`) | Empirical ColorOS 16 / Android 16 (PHY110) toggle: `settings put system peak_refresh_rate 1` / `delete`, QS tile + shortcut | **No open-source license**; ColorOS-specific magic value `1`; resets on reboot; exposes arbitrary `exec(String)` over AIDL |
| 8 | [Android-Screener](https://github.com/jiesou/Android-Screener) | `731f6b9e637c7b8d2cc03758beaa66a5a131d446` | **MIT** | **Compatible** | 28 / 34 | `ShizukuBinderWrapper` + `HiddenApiBypass` (`IWindowManager`, `IUserManager`) | Clean `HiddenApiBypass` + `ShizukuBinderWrapper` calls to `IWindowManager` (`setForcedDisplaySize`, `setForcedDisplayDensityForUser`, `getInitial*`, `getBase*`) | **Frame rate tab is unimplemented** (`"frameRate feature is not implemented yet"`); hardcoded `userId = 0`; unmanaged DialogFragment countdown; crashes if Shizuku unavailable |

---

## 1. Adaptive-Hz (`mahmutaunal/Adaptive-Hz`)

- **Repository URL:** https://github.com/mahmutaunal/Adaptive-Hz
- **Pinned Commit SHA:** `a82bf587e6c1b00b9615d88161f8962fdf820bd2` (2026-09-14, `v2.4.0` Beta; 114 stars, 8 forks, 10 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`: **MIT License** (`Copyright (c) 2025 Mahmut Alperen Ünal`).
  - **Verdict:** **Fully compatible with GPL-3.0.** Code/design may be incorporated into SmoothNya provided the original copyright and MIT permission notice are preserved.

### Core File Paths & Key Classes/Functions
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/system/RefreshRateController.kt` — `applySetting()`, `resolveXiaomiProfile()`, `detectHyperOsVersion()`, `writeGenericRefreshRateLimits()`, `resolveDisplayMinMax()`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/system/CustomRefreshRateController.kt` — `resolveCapabilities()`, `applyFixedRate()`, `applySamsungFixedRate()`, `applyHyperOsFixedRate()`, `restoreOriginal()`, `recoverPersistentOverridesAfterRestart()`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/system/HyperOsCustomRefreshRateContract.kt` — `orderCandidates()`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/engine/model/DeviceVendor.kt` — `DeviceVendorDetector.detect()`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/engine/strategy/{SamsungStrategy,XiaomiStrategy,OtherStrategy}.kt`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/engine/AdaptiveHzEngine.kt` — `processEvent()`, `handleRawTouchSignal()`, `applyCustomOrLegacy()`, `boostNow()`, `applyLow()`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/shizuku/SamsungRefreshRateTokenController.kt` & `SamsungRefreshRateTokenContract.kt` — Binder reflection for `IRefreshRateToken`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/shizuku/SamsungRefreshRateModeLease.kt` & `HyperOsRefreshRateSettingLease.kt`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/shizuku/InputMonitorUserService.kt` & `IInputMonitorService.aidl`
- `app/src/main/java/com/mahmutalperenunal/adaptivehz/core/system/RootManager.kt` — `grantWriteSecureSettings()`, `writeRefreshRateSetting()`

### Verified Technical Mechanism
1. **Multi-Vendor Detection & Settings Keys (`RefreshRateController.kt`, `*Strategy.kt`):**
   - `DeviceVendorDetector.detect()` matches `Build.MANUFACTURER` / `Build.BRAND` against `xiaomi`/`redmi`/`poco` -> `XIAOMI`, `samsung` -> `SAMSUNG`, else `OTHER`.
   - **Samsung (legacy/non-Shizuku path):** writes `Settings.Secure.putInt("refresh_rate_mode", v)` where `0` = Minimum/Normal, `1` = System/Adaptive, `2` = High/Maximum.
   - **Xiaomi / HyperOS (non-Shizuku path):** detects major version via reflected `android.os.SystemProperties.get()` checking `ro.mi.os.version.name`, `ro.mi.os.version.incremental`, `ro.build.version.incremental`, `Build.VERSION.INCREMENTAL`, `Build.DISPLAY` with regex `(?:HYPER\s*OS|HYPEROS)\s*[_\- ]?(\d+)` and `(?:^|[^A-Z])OS\s*[_\- ]?(\d+)`:
     - **HyperOS 1:** `Settings.Secure` key `user_refresh_rate`; adaptive LOW/HIGH write physical `minHz`/`maxHz`; persistent `FORCE_MINIMUM` writes special value `0`, `FORCE_MAXIMUM` writes special value `1`, `SYSTEM_CONTROLLED` writes `0`.
     - **HyperOS 2 & 3 (and fallback):** `Settings.Secure` key `miui_refresh_rate`; writes physical `minHz`/`maxHz`; `SYSTEM_CONTROLLED` writes `0`.
   - **Other / Experimental:** `OtherStrategy` writes `Settings.Secure` key `refresh_rate_mode` (`0` low/system, `2` high).
   - **Battery Saver Override fallback (`RefreshWritePolicy.BATTERY_SAVER_OVERRIDE_*`):** writes `peak_refresh_rate` and `min_refresh_rate` as floats trying `SYSTEM` -> `SECURE` -> `GLOBAL` via `ContentResolver`.
2. **Samsung Session-Scoped Binder Tokens (`SamsungRefreshRateTokenController.kt`, `InputMonitorUserService.kt`):**
   - Inside the Shizuku `UserService` (UID 2000 shell), first opens full range via `SamsungRefreshRateModeLease.prepareHighRange()` (`settings put secure refresh_rate_mode 2` while saving original `0..2`).
   - Resolves `android.os.ServiceManager.getService("display")` -> `android.hardware.display.IDisplayManager$Stub.asInterface(binder)`.
   - Reflects and strictly validates exact Samsung framework signatures (`SamsungRefreshRateTokenContract`):
     - `acquireRefreshRateMinLimitToken(android.os.IBinder, int, java.lang.String): com.samsung.android.hardware.display.IRefreshRateToken`
     - `acquireRefreshRateMaxLimitToken(android.os.IBinder, int, java.lang.String): com.samsung.android.hardware.display.IRefreshRateToken`
     - `IRefreshRateToken.release(): void`
   - Passes a process-local `ownerToken = Binder()` and tag `"AdaptiveHz"`. Because tokens are tied to the `UserService` process Binder, `DisplayManagerService` automatically drops the refresh-rate constraint on process death (`linkToDeath` also monitors client app death; if explicit release fails, `InputMonitorUserService` intentionally calls `exitProcess(0)` to guarantee Binder-death cleanup!).
3. **HyperOS 3 Runtime-Verified Custom Fixed Rate (`CustomRefreshRateController.kt`, `HyperOsRefreshRateSettingLease.kt`):**
   - Orders candidate keys (`user_refresh_rate`, `miui_refresh_rate`) favoring whichever matches the active physical `display.mode.refreshRate`.
   - Snapshots both keys before mutating, writes via Shizuku `/system/bin/settings put secure <key> <hz>`, and **verifies an actual physical display mode transition** via `DisplayManager.getDisplay(DEFAULT_DISPLAY).mode.refreshRate` polling (even probing a neighbor rate first if already at target Hz to prove the key actually drives the panel). Rolls back both keys on failure or client death.
4. **Input Detection:**
   - Primary: `AccessibilityService` (`AdaptiveHzService`) listening to `TYPE_TOUCH_INTERACTION_START/END`, `TYPE_VIEW_SCROLLED`, `TYPE_WINDOW_CONTENT_CHANGED`, `TYPE_WINDOW_STATE_CHANGED`.
   - Optional Shizuku raw touch: `InputMonitorUserService` spawns `/system/bin/sh -c "exec /system/bin/getevent -lt <devicePath>"`, parses `BTN_TOUCH DOWN/UP`, `ABS_MT_TRACKING_ID ffffffff`, and throttled (75 ms) `ABS_MT_POSITION_X/Y`.
5. **Root Path (`RootManager.kt`):**
   - Strictly scoped to `su -c "pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS"` and restoring legacy `system/min_refresh_rate` / `system/peak_refresh_rate` snapshots.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 31` (Android 12), `compileSdk = 37`, `targetSdk = 37`.
- **OEMs:** Samsung One UI (Settings mode + `IRefreshRateToken`), Xiaomi/Redmi/POCO MIUI & HyperOS 1/2/3. Experimental `OTHER` vendor path is unreliable outside Samsung-like ROMs.

### Permission Requirements
- `WRITE_SECURE_SETTINGS` (mandatory for core non-Shizuku operation; granted via ADB or optional Root `pm grant`)
- `BIND_ACCESSIBILITY_SERVICE` (mandatory for app-aware switching & non-Shizuku interaction detection)
- `moe.shizuku.manager.permission.API_V23` (optional; required for raw touch input, Samsung `IRefreshRateToken`, and HyperOS 3 custom-rate lease)
- `PACKAGE_USAGE_STATS`, `QUERY_ALL_PACKAGES`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `INTERNET` (GitHub update checker).

### Known Issues & Limitations (Code + GitHub Issues)
- **Issue #36 (open):** `OtherStrategy` writes `secure/refresh_rate_mode=0` on unsupported OEMs such as Lenovo ZUI (Android 16), which resets Lenovo's display mode to "Intelligent" instead of capping Hz.
- **Issue #35 (open):** Opening Samsung Keyboard causes rapid refresh-rate flickering and severe keyboard lag (window/content change events + rapid mode switching).
- **Issue #31 (closed):** Earlier Shizuku versions leaked orphaned `getevent` / UserService processes (mitigated in `v2.4.0` via `clientDeathRecipient` + `destroySafely()`).
- **Code limitation:** `InputMonitorUserService` spawns `/system/bin/settings` per read/write (fork overhead) and spawns `/system/bin/sh -c "exec getevent -lt ..."` instead of direct evdev/Binder RPC. Also `CustomRefreshRateController` does not support ColorOS/OxygenOS/Pixel/AOSP.

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (Concepts & MIT Code):**
  - `SamsungRefreshRateTokenController` + `SamsungRefreshRateTokenContract` (exact `IDisplayManager.acquireRefreshRateMin/MaxLimitToken` reflection + process-Binder death guarantee + `exitProcess(0)` fail-safe).
  - `HyperOsRefreshRateSettingLease` & `HyperOsCustomRefreshRateContract` (two-key snapshot, neighbor-rate physical-mode verification probe, rollback-on-client-death).
  - `CustomRefreshRateController.selectStableSupportedRates()` (caching physical mode superset keyed by `Build.FINGERPRINT|displayId|W|H` because Samsung hides modes under active refresh policies).
- **Non-Reusable:**
  - `OtherStrategy` (incorrectly assumes `secure/refresh_rate_mode` works globally).
  - Accessibility-service-dependent foreground/touch loop (heavy battery/privacy footprint; `onehz`'s Shizuku `ITaskStackListener` + evdev approach is far cleaner when Shizuku is present).

---

## 2. Scalara (`OhMyDitzzy/Scalara`)

- **Repository URL:** https://github.com/OhMyDitzzy/Scalara
- **Pinned Commit SHA:** `f5e0b226c1a598e346d955c456bf17c521ce7ca7` (2026-08-22, `v1.0.1`; 6 stars, 0 forks, 0 open issues, 12 open Dependabot PRs)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE` + `NOTICE`: **Apache License 2.0** (`Copyright 2026 Ditzzy`).
  - **Verdict:** **Compatible with GPL-3.0** (FSF confirms Apache-2.0 is one-way compatible with GPLv3; note it is *not* compatible with GPLv2). Must retain Apache-2.0 copyright and `NOTICE` attributions for any reused code.

### Core File Paths & Key Classes/Functions
- `app/src/main/aidl/id/ditzzy/scalara/setup/IUserService.aidl` — `String grantSecureSettings(String packageName) = 1;`
- `app/src/main/java/id/ditzzy/scalara/setup/MyUserService.java` — `grantSecureSettings()` (`pm grant`)
- `app/src/main/java/id/ditzzy/scalara/setup/ShizukuManager.java` — `grantSecureSettings()` (bind non-daemon UserService -> invoke -> unbind immediately)
- `app/src/main/java/id/ditzzy/scalara/setup/SetupActivity.java` — Dual-track setup wizard (ADB vs. Shizuku one-shot grant + `onResume` re-check + 300 ms post-grant verification)
- `app/src/main/java/id/ditzzy/scalara/setup/SecureSettingsPermission.java` — `isGranted()` (`ContextCompat.checkSelfPermission`)
- `app/src/main/java/id/ditzzy/scalara/resolution/DisplayResolutionController.java` & `WindowManagerConstants.java` — Hidden `IWindowManager` reflection
- `app/src/main/java/id/ditzzy/scalara/resolution/PreviewRevertService.java` — `FOREGROUND_SERVICE_SPECIAL_USE` countdown auto-revert service

### Verified Technical Mechanism
1. **One-Shot `WRITE_SECURE_SETTINGS` Grant Flow (`SetupActivity` -> `ShizukuManager` -> `MyUserService`):**
   - User chooses **ADB** (copies `adb shell pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS`; auto-verified in `onResume()`) or **Shizuku**.
   - In the Shizuku branch: once Shizuku binder is alive and Shizuku permission is granted (`REQUEST_CODE_PERMISSION = 4102`), `ShizukuManager.grantSecureSettings()` binds a **non-daemon** `UserService` (`args.daemon(false).processNameSuffix("privileged_service").version(1)`).
   - Inside `onServiceConnected`, it calls `userService.grantSecureSettings(packageName)` which executes `Runtime.getRuntime().exec(new String[]{"pm", "grant", packageName, "android.permission.WRITE_SECURE_SETTINGS"})`.
   - In `finally`, it immediately calls `Shizuku.unbindUserService(args, this, true)` so the privileged process terminates immediately — **Shizuku is never needed again** for normal app operation (the `WRITE_SECURE_SETTINGS` grant persists across reboots!).
   - `SetupActivity` waits 300 ms (`postDelayed(this::verifyShizukuGrant, 300)`) and confirms via `ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_SECURE_SETTINGS)`.
2. **In-Process Resolution & Density Override (`DisplayResolutionController.java`):**
   - Constructor writes three **global** hidden-API policy bypass keys via `Settings.Global.putInt`:
     - `hidden_api_policy = 1`
     - `hidden_api_policy_pre_p_apps = 1`
     - `hidden_api_policy_p_apps = 1`
   - Obtains `IWindowManager` via reflection: `android.view.WindowManagerGlobal.getWindowManagerService()`.
   - Calls `android.view.IWindowManager` methods:
     - `setForcedDisplaySize(Display.DEFAULT_DISPLAY, width, height)`
     - `clearForcedDisplaySize(Display.DEFAULT_DISPLAY)`
     - `getInitialDisplaySize(Display.DEFAULT_DISPLAY, Point)`
     - `getInitialDisplayDensity(Display.DEFAULT_DISPLAY)`
     - API <= 25: `setForcedDisplayDensity(0, dpi)` / `clearForcedDisplayDensity(0)`
     - API >= 26: `setForcedDisplayDensityForUser(0, dpi, USER_ID = -3)` / `clearForcedDisplayDensityForUser(0, USER_ID = -3)` (`-3` = `UserHandle.USER_CURRENT_OR_SELF`).
3. **Preview Auto-Revert (`PreviewRevertService.java`):**
   - Runs a `specialUse` foreground service with a `CountDownTimer` (default 10 s), live notification with "Revert now" action, static `MutableLiveData<Integer>` for UI countdown observation, and defensive `onDestroy()` revert attempt.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 24`, `compileSdk = 36`, `targetSdk = 36`.
- **OEMs:** Generic AOSP / multi-OEM (any device where `WRITE_SECURE_SETTINGS` suffices for `IWindowManager.setForcedDisplaySize/DensityForUser`).

### Permission Requirements
- `WRITE_SECURE_SETTINGS` (persisted via one-shot ADB or Shizuku `pm grant`)
- `moe.shizuku.manager.permission.API` declared in manifest (Note: `shizuku-provider` merges `API_V23` automatically)
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` (preview countdown FGS)
- `INTERNET` (only for GitHub contributors list in `AboutActivity`).

### Known Issues & Limitations (Code Audit)
- **Critical security/hygiene flaw:** `DisplayResolutionController` globally sets `Settings.Global` `hidden_api_policy* = 1` for the entire device and **never restores it**. Moreover, on modern Android (API 29+), `VMRuntime` may already have cached hidden-API enforcement for the running process, meaning reflection can fail until a process restart unless a local bypass (like `HiddenApiBypass`) is used instead.
- **Process deadlock risk in `MyUserService.java`:** calls `process.waitFor()` *before* reading `process.getInputStream()` / `getErrorStream()`.
- **Minor manifest/security warts:** `AndroidManifest.xml` unnecessarily declares `<service android:name=".setup.MyUserService" ... />` even though `MyUserService` extends `IUserService.Stub` (not `android.app.Service`); `MyUserService.grantSecureSettings(packageName)` does not validate `packageName` against `BuildConfig.APPLICATION_ID`.
- **Process-death gap in `PreviewRevertService`:** Does not persist a pending-override ledger to disk; if the process is killed outright during a broken preview, it will not auto-revert on next launch (unlike `GameCore`'s persisted dead-man's switch).
- **No refresh-rate control at all** — strictly resolution/DPI.

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (Concepts & Apache-2.0 Code with `NOTICE`):**
  - **One-shot Shizuku -> `pm grant WRITE_SECURE_SETTINGS` -> unbind UX & architecture** (`SetupActivity` + `ShizukuManager` pattern), ideal for SmoothNya if SmoothNya needs a frictionless onboarding flow for `WRITE_SECURE_SETTINGS` (fixing the `waitFor()` drain order and pinning `BuildConfig.APPLICATION_ID`).
  - `PreviewRevertService` FGS countdown pattern (pair with `GameCore`'s persisted pending-override store for true crash-safety).
- **Non-Reusable:**
  - Mutating global `Settings.Global.hidden_api_policy* = 1` (never weaken device-wide hidden-API enforcement; use `HiddenApiBypass` or run inside Shizuku `UserService` instead).

---

## 3. GameCore (`Dreamucxe/GameCore`)

- **Repository URL:** https://github.com/Dreamucxe/GameCore
- **Pinned Commit SHA:** `6fe61af6f87a0570d26485386d1b90bcc98ea5b7` (2026-12-09, `v5.18.0`; 38 stars, 3 forks, 0 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`: **MIT License** (`Copyright (c) 2026 Dreamucxe`). Note `app/src/main/assets/licenses/` contains OFL font licenses (unrelated to core code).
  - **Verdict:** **Fully compatible with GPL-3.0.**

### Core File Paths & Key Classes/Functions
- `app/src/main/java/com/gamecore/domain/gaming/GameModeController.kt` — Per-app `cmd game` scaling, frame cap, and mode controller
- `app/src/main/java/com/gamecore/core/model/ResolutionScaleModels.kt` — `GameMode`, `GameModeMode`, `ResolutionScale` (even-pixel rounding, Android 13 vs 14+ grammar rules)
- `app/src/main/java/com/gamecore/domain/display/DisplaySizeController.kt` — `wm size` override, verification loop (`DisplaySizeVerdict`), dead-man's switch arming
- `app/src/main/java/com/gamecore/core/system/RefreshRateController.kt` — `min=0 -> peak -> min` write ordering + `dumpsys display` mode verification + MediaTek/PowerVR chipset hints
- `app/src/main/java/com/gamecore/core/shizuku/ShellCommand.kt` — Compile-time allowlisted sealed command hierarchy + `WritableSetting` enum + `ValueForm` validators + `SelfGrantablePermission` / `SelfAppOp`
- `app/src/main/java/com/gamecore/core/shizuku/ShizukuShell.kt` — Serialized `Mutex` shell execution, `drainWithin()` FD-closing watchdog, byte-capped stream readers
- `app/src/main/java/com/gamecore/core/shizuku/ShizukuStartupProvider.kt` — Crash-proof `ShizukuProvider` subclass
- `app/src/main/java/com/gamecore/core/system/SettingsWriter.kt` — 3-tier settings writer (`WRITE_SETTINGS` -> `WRITE_SECURE_SETTINGS` -> `Shizuku`) with numeric read-back verification
- `app/src/main/java/com/gamecore/core/system/FrameRateProbe.kt` & `DumpsysParsers.kt` — `dumpsys gfxinfo <pkg> framestats` ring-buffer cursor + `dumpsys display` / `thermalservice` / `activity` / `SurfaceFlinger --latency` parsers

### Verified Technical Mechanism
1. **Per-App Resolution Scaling & Frame Capping (`GameModeController.kt`, `ShellCommand.kt`, `ResolutionScaleModels.kt`):**
   - Uses Android's `cmd game` shell interface (requires Shizuku UID 2000; Android 13+ / API 33+):
     - **Android 13 (API 33):** `--mode` is mandatory and spelled as a word (`performance` or `battery`):
       `cmd game set --mode <performance|battery> [--fps <30|40|45|60|90|120>] [--downscale <0.3..0.9 step 0.05 | disable>] <package>`
     - **Android 14+ (API 34+):** `--mode` is optional (omitting writes custom mode) and spelled as an integer (`2` = `GAME_MODE_PERFORMANCE`, `3` = `GAME_MODE_BATTERY`):
       `cmd game set [--mode <2|3>] [--fps <n>] [--downscale <factor>] <package>`
     - **Single-command atomicity:** `cmd game set` overwrites the entire intervention config for that mode, so scale + fps + mode are ALWAYS combined into one argv.
     - **Mode-only:** `cmd game mode <performance|battery> <package>`.
     - **Restore:** `cmd game reset <package>` (tracked in `RestorePointRepository` *before* writing; prevents stacking overrides across packages if a previous game failed to reset).
     - **Honest reporting:** Since `cmd game` has no read-back command and applies only on next app launch, every write reports `OptimizationResult.Unverified(readbackUnavailable = true)`.
   - **Whole-display fallback (Android 12 or Android 13 without mode):** `DisplaySizeController` runs `wm size <W>x<H>` (even-pixel rounded, oriented to natural panel orientation) / `wm size reset`, verified via `wm size` output after 400 ms x 3 settle attempts, protected by a **persisted dead-man's switch** (`DisplayOverrideStore` + `DisplaySizeConfirmActivity` + `DisplayOverrideActionReceiver`) that recovers even after process death or reboot.
2. **Refresh-Rate Pinning & Verification (`RefreshRateController.kt`):**
   - Uses `Settings.System` keys `min_refresh_rate` and `peak_refresh_rate` (formatted with `Locale.US` `"%.1f"`, never decimal-comma!).
   - **Critical write ordering:** Always writes `min_refresh_rate = 0` **first**, then `peak_refresh_rate = target`, then `min_refresh_rate = target` — prevents rejection on ROMs that forbid setting `min > current peak` or `peak < current min`.
   - **Verification (`verify()`):** Polls up to 3x (400 ms settle) checking `dumpsys display` (`mActiveModeId=` / `activeModeId` cross-referenced with `{id=..., width=..., height=..., fps=...}`) as authoritative witness (because `Display.getRefreshRate()` legitimately drops on static screens). Distinguishes `Applied`, `NotHonoured` (e.g., MediaTek/PowerVR silently accepting and ignoring writes), and `AppliedUnverified`.
3. **Safe Shizuku Architecture (`ShizukuStartupProvider.kt`, `ShizukuShell.kt`):**
   - `ShizukuStartupProvider extends ShizukuProvider()` wraps `attachInfo()`, `onCreate()`, and `call()` in `try/catch (Throwable)` to prevent launch crashes when Sui's internal `ServiceManager.getService` reflection hits hidden-API denial!
   - `ShizukuShell.drainWithin()` spawns a coroutine watchdog that explicitly **closes stdout/stderr file descriptors** on timeout to break blocked native `read()` syscalls, capped at 2 MB stdout / 32 KB stderr, serialized behind a `Mutex` with a 20 s queue timeout.
   - `SelfGrantablePermission` / `SelfAppOp`: self-grants `PACKAGE_USAGE_STATS` (`appops set <pkg> android:get_usage_stats allow`), `WRITE_SETTINGS` (`appops set <pkg> android:write_settings allow`), and `WRITE_SECURE_SETTINGS` (`pm grant <pkg> ...`), strictly locked to `BuildConfig.APPLICATION_ID`.
4. **Settings Keys (`WritableSetting`):**
   - `system`: `min_refresh_rate`, `peak_refresh_rate`, `screen_brightness`, `screen_brightness_mode`, `accelerometer_rotation`, `user_rotation`, `screen_off_timeout`.
   - `global`: `window_animation_scale`, `transition_animation_scale`, `animator_duration_scale`, `low_power`.
   - `secure`: `night_display_activated`, `night_display_color_temperature`, `display_color_mode`, `accessibility_display_daltonizer_enabled`, `accessibility_display_daltonizer`, `reduce_bright_colors_activated`, `reduce_bright_colors_level`, `accessibility_display_inversion_enabled`.
5. **FPS Probing (`FrameRateProbe.kt`):**
   - Uses `dumpsys gfxinfo <pkg> framestats` (parses dynamic column headers `Flags`, `IntendedVsync`, `FrameCompleted`; filters `Flags == 0`; computes real vsync-interval FPS, 1% low, p95/p99 frame time, jank count with per-consumer ring-buffer cursors). Explicitly reports `Unavailable(NATIVE_RENDERER)` for Unity/Unreal/Vulkan `SurfaceView` games rather than fabricating numbers.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 26`, `compileSdk = 34`, `targetSdk = 34`.
- **Per-app `cmd game`:** Android 13+ (API 33+) with mode; mode-neutral custom interventions require Android 14+ (API 34+). Note some OEMs (e.g., Vivo/OriginOS GameCube, some ColorOS builds) may ignore `cmd game` interventions.
- **Refresh rate:** Generic AOSP `min/peak_refresh_rate` only — lacks OEM-specific keys (Samsung `refresh_rate_mode` / `IRefreshRateToken`, Xiaomi `miui_refresh_rate`, ColorOS `peak_refresh_rate=1`, Vivo `rms`).

### Permission Requirements
- Optional/tiered: `WRITE_SETTINGS`, `WRITE_SECURE_SETTINGS`, `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, `ACCESS_NOTIFICATION_POLICY`, `MODIFY_AUDIO_SETTINGS`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `moe.shizuku.manager.permission.API_V23`, `FOREGROUND_SERVICE_{SPECIAL_USE,DATA_SYNC,MEDIA_PROJECTION}`, `POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `INTERNET` (latency ping only), optional `BIND_NOTIFICATION_LISTENER_SERVICE` & `BIND_ACCESSIBILITY_SERVICE`.

### Known Issues & Limitations (Code + GitHub Issues)
- **Issue #2 (closed, static audit):** Confirmed refresh-rate pinning via `min/peak_refresh_rate` is often accepted-but-ignored on MediaTek/PowerVR ROMs (which GameCore explicitly detects and surfaces as `NotHonoured`).
- **Reflects `@hide Shizuku.newProcess()`:** Every command forks a child process via hidden `Shizuku.newProcess` reflection rather than using an official Shizuku `UserService` AIDL/Binder channel — fragile if future Shizuku removes `newProcess`, and higher latency than in-process Binder RPC.
- **No OEM refresh-rate strategies** (no ColorOS `peak_refresh_rate=1`, no Samsung/HyperOS/Vivo routes).
- **FPS probe blind to native Vulkan/GLES `SurfaceView` games** (by deliberate honesty policy; does not use `SurfaceFlinger --timestats`).

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (Highly Recommended, MIT):**
  - `ShizukuStartupProvider` (must-have crash protection around `rikka.shizuku.ShizukuProvider`).
  - `GameModeController` + `ResolutionScaleModels.GameMode` (battle-tested Android 13 vs 14+ `cmd game` grammar & single-argv atomicity + `cmd game reset` ledger).
  - `RefreshRateController` `min=0 -> peak -> min` write sequencing + `Locale.US` float formatting + `dumpsys display` `mActiveModeId` verification (`DumpsysParsers.parseDisplay`).
  - `ShellCommand` sealed allowlist + `SelfGrantablePermission` / `SelfAppOp` (`appops set` fallback when `pm grant` rejects appop-backed permissions).
  - `DisplaySizeController`'s persisted dead-man's switch pattern if SmoothNya ever touches `wm size`.
- **Non-Reusable:**
  - `Shizuku.newProcess` reflection (prefer `UserService` + `onehz`'s `DirectSettingsClient`).
  - Giant gaming suite bloat (AimLab 3D, ROM launcher, plugin marketplace, SQLCipher).

---

## 4. GameUpscaler (`hoanfnho7/GameUpscaler`)

- **Repository URL:** https://github.com/hoanfnho7/GameUpscaler
- **Pinned Commit SHA:** `2a412924de5c837c91089edc55c7273bc6aae20f` (2026-11-30, `v1.1.2`; 3 stars, 0 forks, 0 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`: **MIT License** (`Copyright (c) 2026 Hoang Nho`).
  - **Verdict:** **Fully compatible with GPL-3.0.**

### Core File Paths & Key Classes/Functions
- `app/src/main/java/com/nho/upscaler/ShizukuHelper.kt` — Unified Root (`su`) / Shizuku (`newProcess` + `ShizukuBinderWrapper`) engine: `launchGameWithUpscale()`, `resetDisplay()`, `transactVivoRms()`, `applyVivoRmsRefreshRate()`, `ensureAppKeepAlive()`, `buildBackupRefreshSettingsCmd()`
- `app/src/main/java/com/nho/upscaler/FpsOverlayService.kt` — Persistent `sh` telemetry loop (`ensureShellSession()`, `execPersistentShizuku()`, `startTelemetryLoop()`, `startThermalLoop()`, `evaluateThermalGuard()`, `readInstantWattage()`)
- `app/src/main/java/com/nho/upscaler/telemetry/FpsStatsTracker.kt` — `SurfaceFlinger --timestats` delta FPS/jank tracker + DRM sysfs fallback with frozen-tick detection
- `app/src/main/java/com/nho/upscaler/telemetry/TelemetryParsers.kt` — Thermal HAL (`dumpsys thermalservice` live vs. cached) & sysfs classifier, GPU MHz normalizer, `/proc/stat` CPU% calculator

### Verified Technical Mechanism
1. **SSAA Resolution Upscaling & Per-Game Control (`ShizukuHelper.launchGameWithUpscale()`):**
   - Queries `wm size` (`Physical size`) and `wm density` (`Physical density`), multiplies both `W`, `H`, and `PHYS_DEN` by `factor / 100` (e.g., 110–125% SSAA), and applies `wm size ${NEW_W}x${NEW_H}; wm density ${NEW_DEN}`.
   - **Per-game FPS cap:** tries `cmd game set --mode performance --fps <fpsCap> <pkg>`, falling back to `device_config put game_overlay <pkg> mode=2,fps=<fpsCap>:mode=3,fps=<fpsCap>`, followed by `cmd game mode performance <pkg>`.
   - **Auto-restore watcher:** spawns a background shell loop `sleep 8; while pidof <pkg> >/dev/null 2>&1; do sleep 3; done` and on exit restores `wm size reset`, `wm density reset`, `cmd game reset`, `device_config delete game_overlay`, Vivo RMS release, and runs `/data/local/tmp/gameupscaler_hz_restore.sh`.
2. **Refresh Rate Control & Vivo/iQOO OriginOS RMS Binder (`ShizukuHelper.kt`):**
   - **7-key settings backup/write** (backed up to `/data/local/tmp/gameupscaler_hz_restore.sh` with `umask 077`):
     - `system/peak_refresh_rate` (`$hz.0`), `system/min_refresh_rate` (`$hz.0`)
     - `global/peak_refresh_rate` (`$hz`), `global/min_refresh_rate` (`$hz`)
     - `secure/refresh_rate_mode` (`$hz`)
     - `system/vivo_screen_refresh_rate_mode` (`$hz`), `global/vivo_screen_refresh_rate_mode` (`$hz`)
   - **Non-Vivo display mode command:** `cmd display set-user-preferred-display-mode $PW $PH ${hz}.0 0` (restored via `cmd display clear-user-preferred-display-mode 0`).
   - **Vivo/iQOO OriginOS `rms` Binder (`transactVivoRms()`):**
     - Obtains `SystemServiceHelper.getSystemService("rms")`, wraps with `ShizukuBinderWrapper(raw)`.
     - **Lock (`tx = 36`, `VIVO_RMS_TX_SET_FIX_RATE`):** writes `long 831204701L` (`VIVO_RMS_MAGIC_HANDLE`), `String "FixRate"`, `String "GameUpscaler_Fixed$hz"`, and 14 ints `{0, 0, hz, 0, 0, 0, 100, 0, 0, 0, 15, 0, 0, 0}` — **must be sent AFTER the 7 Settings keys**.
     - **Release (`tx = 24`, `VIVO_RMS_TX_RELEASE`):** writes `int 0`, `long 831204701L`.
3. **App Keep-Alive Shell Recipe (`ensureAppKeepAlive()`):**
   - Runs `dumpsys deviceidle whitelist +<pkg>`, `cmd appops set <pkg> RUN_IN_BACKGROUND allow`, `RUN_ANY_IN_BACKGROUND allow`, `am set-standby-bucket <pkg> active`, `am set-bg-restriction-level --user 0 <pkg> unrestricted`, `am unfreeze --sticky <pkg>`.
4. **Real-Time FPS & Hardware Telemetry Engine (`FpsOverlayService.kt`, `FpsStatsTracker.kt`, `TelemetryParsers.kt`):**
   - **Fast loop (150–300 ms active, 1200 ms idle) via persistent `sh` pipe** (with dedicated `HudShStderrDrain` thread to prevent 64 KB pipe stall and unique `___HUD_EOF_<nanoTime>___` framing):
     - **FPS & Jank (primary):** enables once via `dumpsys SurfaceFlinger --timestats -clear -enable`, then polls `dumpsys SurfaceFlinger --timestats -dump`, diffs per-layer `totalFrames` and `jankyFrames` over `dtSec` (filtering out own overlay, `gamecube`, `StatusBar`, `NavigationBar`, `ScreenDecor`, etc.). Works for native Vulkan/OpenGL games!
     - **FPS (fallback):** reads `/sys/class/drm/sde-crtc-0/measured_fps` or `/sys/class/drm/card0/sde-crtc-0/measured_fps` with frozen-value guard (`frozenDrmTicks < 4`).
     - **GPU Load (%):** reads `/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage` (Adreno), `/sys/kernel/gpu/gpu_busy`, `/sys/module/ged/parameters/gpu_loading` (MediaTek), or `/sys/class/misc/mali0/device/utilization` (Mali).
     - **Instant Wattage:** `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` * `EXTRA_VOLTAGE` * (`dualCellBattery ? 2.0 : 1.0`) with mA vs uA auto-scaling (`absCurr > 15_000`).
   - **Slow loop (1 s, isolated fresh shell command):**
     - Direct Java reads first (zero overhead): sticky `ACTION_BATTERY_CHANGED` (bypasses Android 14+/OriginOS broadcast throttling), `/sys/class/power_supply/{battery,bms}/temp`, `/sys/class/thermal/thermal_zone0..120`, `/sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq`, Adreno/Mali GPU freq sysfs, `ActivityManager.getMemoryInfo()`.
     - Shell fallback when SELinux denies direct read: batched `grep -H . /sys/class/thermal/...`, `/proc/stat`, `/proc/gpufreqv2/gpufreq_status` (MediaTek GPU freq), `dumpsys activity activities` (foreground pkg), `dumpsys gpu` (`Global total` / `Proc <pid> total:` VRAM), `/proc/<pid>/status` (`VmRSS`), and fallback `dumpsys thermalservice` strictly preferring `"Current temperatures from HAL"` over `"Cached temperatures"`.
   - **Thermal Guard:** Auto-resets SSAA/refresh rate if battery temp exceeds user threshold or battery % drops below minimum.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 26`, `compileSdk = 34`, `targetSdk = 34`.
- **OEMs:** Heavily tuned for **Vivo / iQOO (OriginOS)** (via `rms` Binder + `vivo_screen_refresh_rate_mode`), plus general AOSP/Snapdragon/MediaTek/Mali devices for HUD telemetry and SSAA.

### Permission Requirements
- Root (`su`) OR Shizuku (`dev.rikka.shizuku:api/provider:13.1.5`; relies on `ShizukuProvider`'s merged `API_V23`).
- `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `QUERY_ALL_PACKAGES`, `INTERNET` + `REQUEST_INSTALL_PACKAGES` (OTA self-updater), `INSTALL_SHORTCUT`.

### Known Issues & Limitations (Code Audit)
- **Bug on Samsung / non-Vivo OEMs:** `REFRESH_SETTINGS_KEYS` blindly writes literal Hz (e.g. `120`) to `secure/refresh_rate_mode`, which expects enum `0/1/2` on Samsung One UI (and `0/2/3` on older OnePlus/MIUI).
- **ColorOS 16 incompatibility:** `cmd display set-user-preferred-display-mode` throws `SecurityException: Package android does not belong to 2000` on ColorOS 16 (as proven in `Hz120Switch`), and ColorOS LTPO unlock requires `peak_refresh_rate=1` rather than `120.0`.
- **`--timestats` never disabled on stop:** `FpsOverlayService.onDestroy()` never runs `dumpsys SurfaceFlinger --timestats -disable`, leaving SurfaceFlinger collecting stats indefinitely after HUD closes.
- **Vivo `rms` Binder fragility:** Raw transaction codes (`24`, `36`) and magic handle (`831204701L`) are OriginOS-internal ABI and only work via Shizuku (`isShizukuReady()`), **not** when running in Root-only mode without Shizuku!
- **Shell architecture:** Uses reflected `@hide Shizuku.newProcess` and constructs shell command strings (`sh -c`), though package names are sanitized with `^[a-zA-Z0-9._]+$`. `wm size` without a dead-man's switch risks stuck resolution if `pidof` watcher dies.

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (MIT):**
  - **Vivo / iQOO OriginOS `rms` Binder protocol** (`tx=36` FixRate / `tx=24` release via `ShizukuBinderWrapper` — HUGE discovery for multi-OEM expansion!).
  - **`FpsStatsTracker` & `TelemetryParsers`** (pure JVM-testable SurfaceFlinger `--timestats` delta + DRM sysfs + live-vs-cached `dumpsys thermalservice` + multi-GPU sysfs paths).
  - **`ensureAppKeepAlive()`** shell recipe (DeviceIdle whitelist + AppOps + standby bucket + `am unfreeze --sticky`) for ColorOS/OriginOS/HyperOS FGS survival.
  - Persistent `sh` pipe with dedicated stderr drain thread + unique EOF marker.
- **Non-Reusable:**
  - Blind 7-key Hz spray (especially writing Hz to `secure/refresh_rate_mode`).
  - Leaving `SurfaceFlinger --timestats` enabled on destroy.

---

## 5. onehz (`neveSZ/onehz`)

- **Repository URL:** https://github.com/neveSZ/onehz
- **Pinned Commit SHA:** `b16a186f89f46e2de4c8f9772fc4bdd8b767b306` (2026-12-06, `v1.3.3`; 10 stars, 1 fork, 0 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`, `NOTICE`, `THIRD_PARTY_NOTICES.md`, `CREDITS.md`: **MIT License** (`Copyright (c) 2026 neveSZ`; includes portions of Adaptive-Hz `Copyright (c) 2025 Mahmut Alperen Ünal`, MIT). Note: `LICENSES/GPL-3.0.txt` applies *solely* to the README Obtainium badge image (`docs/assets/obtainium-badge.png`, excluded from APK).
  - **Verdict:** **Fully compatible with GPL-3.0** (preserve MIT notices for both `onehz` and `Adaptive-Hz`).

### Core File Paths & Key Classes/Functions
- `app/src/main/java/io/github/nevesz/onehz/shizuku/DirectSettingsClient.kt` — **Zero-fork in-process `SettingsProvider` Binder RPC** (`get()`, `put()`, `delete()`, `resolveHandle()`, `acquireHolder()`)
- `app/src/main/java/io/github/nevesz/onehz/shizuku/OneHzUserService.kt` & `IOneHzService.aidl` — Shizuku `UserService`: direct binary evdev touch monitor, `ITaskStackListener` foreground monitor, Codec2/MediaSession video detector, Doze controller, captured-settings auto-restore on death
- `app/src/main/java/io/github/nevesz/onehz/shizuku/BinaryEvdevParser.kt` & `MtTouchParser.kt` — Zero-allocation 64-bit/32-bit `struct input_event` MT-B parser
- `app/src/main/java/io/github/nevesz/onehz/shizuku/TaskManagerForegroundResolver.kt` — Hidden `IActivityTaskManager` Binder foreground + PiP resolver
- `app/src/main/java/io/github/nevesz/onehz/engine/SessionArbiter.kt` — Vendor rate writes, Samsung ECO bypass keys, self-healing audit, crash-recovery restore
- `app/src/main/java/io/github/nevesz/onehz/core/DisplayProfile.kt`, `DisplayRates.kt`, `AospRoute.kt` — Vendor detection, Samsung `SemFloatingFeature` rate discovery, `DisplayModeDirector` AOSP probe
- `app/src/main/java/io/github/nevesz/onehz/engine/AodBrightnessController.kt` — Samsung `system/debug_aod_brightness` driver

### Verified Technical Mechanism
1. **Zero-Fork Direct SettingsProvider Binder RPC (`DirectSettingsClient.kt`):**
   - Runs inside the Shizuku `UserService` (UID 2000 shell or UID 0 root), completely eliminating `/system/bin/settings` process forks on hot paths!
   - Resolves `IActivityManager` via `android.app.ActivityManager.getService()` (fallback `ServiceManager.getService("activity")` -> `IActivityManager$Stub.asInterface`).
   - Acquires `ContentProviderHolder` via `getContentProviderExternal("settings", 0, Binder(), "*cmd*")` (3-arg overload fallback), reads `holder.provider` (`IContentProvider`).
   - Builds `AttributionSource.Builder(Process.myUid()).setPackageName(uid == 0 ? "root" : "com.android.shell").build()`.
   - Calls `provider.call(attribution, "settings", "GET_<ns>"|"PUT_<ns>"|"DELETE_<ns>", key, Bundle{_user=0, value=...})`.
   - Handles `DeadObjectException` with single automatic re-acquire and falls back transparently to `/system/bin/cmd settings` with a 30 s cooldown on error.
2. **Zero-Process Binary Evdev Touch Monitoring (`OneHzUserService.runBinaryEvdev()`, `BinaryEvdevParser.kt`):**
   - Opens `/dev/input/eventX` directly via `android.system.Os.open(path, O_RDONLY | O_NONBLOCK, 0)` + `Os.pipe()` wake pipe + `Os.poll(pollFds, -1)` + `Os.read()` into a reused `ByteArray(eventSize * 64)`.
   - Zero child processes (`getevent` is fallback only if `Os.open` fails), zero per-event allocations, supports both 64-bit (24-byte) and 32-bit (16-byte) `struct input_event` via `Os.uname().machine`.
   - Parses MT-B (`ABS_MT_SLOT` `0x2f`, `ABS_MT_TRACKING_ID` `0x39`) with `Long` 64-bit slot bitmask (`BTN_TOUCH` `0x14a` fallback); emits **only** 0->1 (DOWN) and 1->0 (UP) edges (no MOVE Binder spam!).
3. **Zero-Accessibility Foreground App & PiP Tracking (`OneHzUserService.kt`, `TaskManagerForegroundResolver.kt`):**
   - Registers a dynamic `Proxy` of `android.app.ITaskStackListener` via `ActivityTaskManager.getService().registerTaskStackListener(...)` intercepting `onTransact(code == 1)` (`onTaskStackChanged`).
   - Queries foreground + pinned PiP packages in a single Binder call via `IActivityTaskManager.getAllRootTaskInfosOnDisplay(0)` / `getFocusedRootTaskInfo()` / `getTasks()` (fallback `dumpsys activity activities` with 250 ms cache).
4. **Multi-Signal Video Playback Detection (`OneHzUserService.videoPlaybackWithConfig()`):**
   - Combines `dumpsys media_session` (paused session blocks floor), `dumpsys media.resource_manager` (Codec2 video codec PIDs matched via direct `/proc/<pid>/cmdline` reads, avoiding `ps -A`), `dumpsys audio` (`USAGE_MEDIA` started PIDs), and PiP detection, triggered reactively by `AudioManager.AudioPlaybackCallback` + post-touch-up probe (no polling timer!).
5. **Vendor Refresh-Rate Routes (`SessionArbiter.kt`, `DisplayProfile.kt`, `DisplayRates.kt`, `AospRoute.kt`):**
   - **Samsung:** `secure/refresh_rate_mode = 2` (and `refresh_rate_mode_cover` allowlisted) + `system/peak_refresh_rate` + `system/min_refresh_rate`. Discovers full LTPO rate list (e.g., 10/24/30/48/60/80/120 Hz) via reflected `com.samsung.android.feature.SemFloatingFeature.getInstance().getString("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_SUPPORTED_REFRESH_RATE")` (and `SUB_HFR...` for foldables!).
     - **Samsung Battery Saver ECO bypass:** snapshots & zeroes `global/pms_settings_refresh_rate_enabled`, `pms_settings_refresh_rate_cover_enabled`, `psm_refresh_rate_tag`, `psm_refresh_rate_cover_tag` (`restricted_device_performance` also allowlisted).
     - **Samsung AOD brightness:** `system/debug_aod_brightness` (0..255), pre-written on `SCREEN_BRIGHTNESS` changes to beat the ~45 ms AOD init race.
   - **Xiaomi / HyperOS:** `secure/user_refresh_rate` (HyperOS 1) or `secure/miui_refresh_rate` (HyperOS 2+), verified present before selecting; integer Hz `1..240`.
   - **AOSP route:** probed once via `dumpsys display` checking for `mSupportedRefreshRates` AND (`mDefaultPeakRefreshRate` OR `mDefaultRefreshRate`); writes `system/peak_refresh_rate` + `system/min_refresh_rate`.
   - **Fail-closed:** Unsupported vendors are blocked cleanly without writing anything.
   - **Safety:** `OneHzUserService` tracks every mutated `(namespace, key) -> originalValue` in `writtenSettings` and restores ALL writes + exits (`exitProcess(0)`) on client Binder death or 30 s orphan startup timeout.
6. **Optional Doze Control:** `cmd deviceidle force-idle [light]` / `unforce` + `motion` (needed on One UI where `unforce` alone stays `IDLE`) + `cmd deviceidle whitelist +/-<pkg>`.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 31` (Android 12; required for `AttributionSource` in `DirectSettingsClient`), `compileSdk = 37`, `targetSdk = 37`.
- **OEMs:** Samsung One UI (including LTPO & foldables), Xiaomi/Redmi/POCO HyperOS 1/2/3, and verified AOSP `DisplayModeDirector` ROMs. Explicitly blocks unverified OEMs (no ColorOS `peak_refresh_rate=1` or Vivo `rms`).

### Permission Requirements
- **Zero Accessibility Service, zero `WRITE_SECURE_SETTINGS`, zero `PACKAGE_USAGE_STATS`, zero `INTERNET` (in `fdroid` flavor)!**
- Only `moe.shizuku.manager.permission.API_V23` (required), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `QUERY_ALL_PACKAGES` (+ `INTERNET` only in `github` flavor).

### Known Issues & Limitations (Code Audit)
- **`ITaskStackListener` transaction code hardcoded (`1`):** `OneHzUserService.kt:209` assumes `onTaskStackChanged` is always transaction `1`; while stable across AOSP 12–16, a vendor AIDL reorder would silently break task-stack callbacks (gracefully falls back to post-touch probe).
- **Exported `OneHzActionReceiver` (`AndroidManifest.xml:75-85`):** `android:exported="true"` with no permission guard allows any app (intended for Tasker/automation) to send `PAUSE_TIMED`, `RESUME`, `SET_PROFILE`, `TOGGLE`.
- **No `min=0` clearing before `peak`/`min` writes in `applySamsung()` / `applyAosp()`:** `SessionArbiter` writes `peak_refresh_rate` then `min_refresh_rate` directly — on some AOSP/OEM builds where lowering `peak` below existing `min` is rejected, writing `min=0` first (like `GameCore`) is safer.
- **No ColorOS / Vivo / OnePlus specific routes.**

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (Crown-Jewel Reference Architecture, MIT):**
  - **`DirectSettingsClient.kt`:** Zero-fork `SettingsProvider` Binder RPC inside Shizuku `UserService` — massive latency, CPU, and battery win over spawning `/system/bin/settings` on every rate/app transition! (Check API 31+ `AttributionSource` vs. API 29-30 String-package `call()` overload if supporting lower `minSdk`.)
  - **`BinaryEvdevParser` + `Os.open`/`Os.poll`/`Os.read` evdev reader:** Zero-process touch detection.
  - **`TaskManagerForegroundResolver` + `ITaskStackListener`:** Zero-Accessibility foreground & PiP detection!
  - **`OneHzUserService` orphan startup watchdog (30 s) + `writtenSettings` death auto-restore.**
  - **F-Droid offline flavor build hygiene** (`dependenciesInfo { includeInApk = false }`, `vcsInfo { include = false }`, zero `INTERNET` in `fdroid` flavor).
  - **Samsung `SemFloatingFeature` rate discovery + Samsung ECO global bypass keys.**
- **Non-Reusable:**
  - Hard-failing closed on non-Samsung/Xiaomi/AOSP ROMs (SmoothNya specifically targets ColorOS and broader OEMs).
  - Unprotected `exported="true"` control BroadcastReceiver unless gated or opt-in.

---

## 6. akihz (`anlaki-py/akihz`)

- **Repository URL:** https://github.com/anlaki-py/akihz
- **Pinned Commit SHA:** `bba20c7569b2f73f38e6f2ced64d727a3122c21e` (2026-11-07, `v0.0.55` stable; `v0.0.56-beta.1` released 2026-11-17; 42 stars, 3 forks, 0 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`: **MIT License** (`Copyright (c) 2026 anlaki`).
  - **Verdict:** **Fully compatible with GPL-3.0.**

### Core File Paths & Key Classes/Functions
- `app/src/main/kotlin/akihz/anlaki/dev/data/OemKeyCatalog.kt` & `OemSettingsStrategy.kt` — 10-OEM key tables + manual OEM override
- `app/src/main/kotlin/akihz/anlaki/dev/data/RefreshRateSettingValue.kt` — Value mapping for `refresh_rate_mode` / `active` / `smooth_display_entry_point`
- `app/src/main/kotlin/akihz/anlaki/dev/data/ShizukuRefreshRates.kt` & `ShizukuSettingsGateway.kt` — Settings read/write/reset
- `app/src/main/kotlin/akihz/anlaki/dev/data/ICommandService.kt`, `ICommandServiceImpl.kt`, `ShizukuConnection.kt`, `RootCommandService.kt` — Hand-written Binder IPC + dual Shizuku/Root transport
- `app/src/main/kotlin/akihz/anlaki/dev/data/CustomProfileManager.kt` & `SettingsCandidateDetector.kt` — Snapshot-diff key discovery + transactional test/rollback journal
- `app/src/main/kotlin/akihz/anlaki/dev/presentation/fps/FpsMonitorService.kt` & `data/fps/TimeStatsParser.kt` — `SurfaceFlinger --timestats` 500 ms FPS monitor + millisecond-quantization fix
- `app/src/main/kotlin/akihz/anlaki/dev/DebugCliReceiver.kt` — Exported debug BroadcastReceiver

### Verified Technical Mechanism
1. **Multi-OEM Key Catalog (`OemKeyCatalog.kt`, `OemSettingsStrategy.kt`):**
   - Defines `readKeys`, `writeKeys`, `lockKeys`, `modeKey` for 10 OEM profiles + AOSP + manual override:
     - **Xiaomi/Redmi:** `secure/miui_refresh_rate`, `secure/user_refresh_rate`, `global/user_preferred_refresh_rate`, `global/refresh_rate_mode` (+ `system/peak_refresh_rate`, `system/min_refresh_rate` in `lockKeys`).
     - **Samsung:** `secure/refresh_rate_mode`, `system/peak_refresh_rate`, `system/min_refresh_rate`, `secure/user_refresh_rate`.
     - **OnePlus:** `system/peak_refresh_rate`, `system/min_refresh_rate`, `secure/refresh_rate_mode`, `system/user_refresh_rate`.
     - **OPPO:** `system/peak_refresh_rate`, `system/min_refresh_rate`, `secure/user_refresh_rate`, `global/user_preferred_refresh_rate`.
     - **vivo/iQOO:** `secure/active`, `system/peak_refresh_rate`, `system/min_refresh_rate`, `global/refresh_rate_mode`.
     - **realme:** `secure/user_refresh_rate`, `system/peak_refresh_rate`, `system/min_refresh_rate`, `global/user_preferred_refresh_rate`.
     - **ASUS/ROG, Motorola, Sony:** `system/peak_refresh_rate`, `system/min_refresh_rate`, `global/user_preferred_refresh_rate`.
     - **Google Pixel:** `system/peak_refresh_rate`, `system/min_refresh_rate`, `secure/smooth_display_entry_point`, `global/user_preferred_refresh_rate`.
   - `RefreshRateSettingValue.forKey()` maps: `"refresh_rate_mode" -> (hz <= 60 ? 2 : 3)`, `"active" | "smooth_display_entry_point" -> 1`, else `hz`.
   - `resetRefreshRate()` executes `settings delete` on every `writeKey`, then writes `0` to `modeKey` if `supportsMode`.
2. **User-Guided Custom Key Discovery & Transactional Profiles (`CustomProfileManager.kt`, `SettingsCandidateDetector.kt`):**
   - Runs `settings list {secure,system,global}` at baseline and after user toggles display refresh rate in System Settings; diffs snapshots and ranks keys containing `"refresh_rate"` (`+100` changed across snapshots, `+50` known OEM key, `+25` keyword, `+5` value in `24..360`).
   - Enforces a **test-before-enable** workflow (`beginTest()` journals `originals` to persistent storage before writing, `recoverInterruptedTest()` restores on restart, `applyTransaction()` rolls back all keys if any write fails).
3. **Dual Transport (Shizuku Daemon UserService + Root `su`):**
   - `ICommandService` is a hand-written `Binder`/`IInterface` (no `.aidl` compiler required!) implementing `runCommand`, `runSettingsCommand(List<String>)` (argument-array `/system/bin/settings` avoiding shell injection), `destroy()`, `getPid()`.
   - `ShizukuConnection` binds `ICommandServiceImpl` with `.daemon(true).version(4)` and reference-counted `ConnectionOwnership` across UI, QS tile, and FPS monitor.
   - `RootCommandService` implements the exact same `ICommandService.Stub` interface using `su -c` with shell-argument quoting (`quoteShellArgument`).
4. **Live FPS Monitor (`FpsMonitorService.kt`, `TimeStatsParser.kt`):**
   - On connect: `dumpsys SurfaceFlinger --timestats -clear -enable`.
   - Every 500 ms: detects foreground package via `dumpsys window` (fallback `dumpsys activity activities`), runs `dumpsys SurfaceFlinger --timestats -dump -clear -maxlayers 64`, parses `layerName =`, `totalFrames =`, `averageFPS =`, prioritizes game surface layers (`preferredSurface()`).
   - **Quantization fix (`TimeStatsParser.displayFps()`):** Because TimeStats bins frame durations in integer milliseconds, 120 Hz (8.33 ms) bins to 8 ms = `125.0 FPS`; snaps `measuredFps` back to `displayRefreshRate` when `measuredFps <= (1000 / floor(1000 / displayHz)) * 1.01`.
   - On destroy: cleanly runs `dumpsys SurfaceFlinger --timestats -disable` guarded by a `Mutex`.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 30` (Android 11), `compileSdk = 37`, `targetSdk = 36`.
- **OEMs:** Broad catalog (10 OEMs + Custom Key Discovery fallback), though actual correctness varies by ROM (confirmed working on Galaxy S24 Ultra per Issue #18).

### Permission Requirements
- Shizuku (`dev.rikka.shizuku:api/provider`) OR Root (`su`).
- `SYSTEM_ALERT_WINDOW` (FPS overlay), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `INTERNET` + `REQUEST_INSTALL_PACKAGES` (GitHub self-updater).

### Known Issues & Limitations (Code Audit)
- **Security vulnerability (`AndroidManifest.xml:162-168` + `DebugCliReceiver.kt`):** `DebugCliReceiver` (`akihz.anlaki.dev.DEBUG_CLI`) is `android:exported="true"` in **release builds** with zero permission or `BuildConfig.DEBUG` checks, allowing any local app to kill Shizuku helper processes (`kill_stale`), clear crash logs, or start/stop performance recording. `CrashLogActivity` and `PerformanceMonitorActivity` are also `exported="true"`.
- **Incorrect Samsung mode encoding:** `RefreshRateSettingValue` writes `2` (<=60 Hz) / `3` (>60 Hz) and resets to `0` for `secure/refresh_rate_mode`. On Samsung One UI, `0` = Standard 60 Hz, `1` = Adaptive, `2` = High — `3` is invalid and `0` on reset locks Samsung to 60 Hz instead of Adaptive!
- **POCO omitted from `OemSettingsStrategy.isXiaomi()`:** Only checks `"xiaomi"` and `"redmi"`, causing POCO devices to fall back to generic AOSP keys unless manually overridden.
- **OPPO/ColorOS catalog misses `peak_refresh_rate=1`:** Writes literal Hz to `peak_refresh_rate` / `min_refresh_rate`, which does not unlock ColorOS 16 LTPO 120 Hz.
- **No `lockKeys` usage in `ShizukuRefreshRates.kt`:** `lockKeys` are defined in `OemKeyCatalog` but `setRefreshRate()` only iterates `strategy.writeKeys`!
- **High fork overhead in FPS monitor:** Every 500 ms forks `dumpsys window` + `dumpsys SurfaceFlinger --timestats` via `/system/bin/sh -c` (no persistent shell or Binder RPC).

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (MIT):**
  - **`SettingsCandidateDetector` + `CustomProfileManager`:** Snapshot-diff OEM key discovery with test-before-enable and persisted rollback journal — fantastic power-user escape hatch for unknown OEMs/ROM updates!
  - **`TimeStatsParser.displayFps()`** millisecond-quantization snapping formula + `dumpsys SurfaceFlinger --timestats -dump -clear -maxlayers 64` + clean `-disable` teardown.
  - **Unified `ICommandService` abstraction** cleanly swappable between Shizuku `UserService` and `RootCommandService` + `ConnectionOwnership` ref-counting.
- **Non-Reusable:**
  - `RefreshRateSettingValue` hardcoded `2/3` mode mapping (wrong for Samsung One UI).
  - Unprotected `exported="true"` `DebugCliReceiver` and debug activities in release manifest.

---

## 7. Hz120Switch (`Kangmori/Hz120Switch`)

- **Repository URL:** https://github.com/Kangmori/Hz120Switch
- **Pinned Commit SHA:** `993902615fc85794bb10efea6b3fc7388c7827f4` (2026-10-17, `v1.0`; 1 star, 0 forks, 0 open issues)
- **License & GPL-3.0 Compatibility:**
  - Verified in repo root, source headers, and GitHub API (`license = null`): **NO LICENSE FILE AND NO LICENSE DECLARATION ANYWHERE.**
  - **Verdict:** **ALL RIGHTS RESERVED — NOT COMPATIBLE WITH GPL-3.0.** SmoothNya MUST NOT copy or adapt any source code, layouts, drawables, or strings from this repository. Only publicly observable Android/ColorOS platform facts and empirical test conclusions may be referenced as background knowledge.

### Core File Paths & Key Classes/Functions
- `app/src/main/aidl/com/dsh/hz120/IUserService.aidl` — `exec(String command)`, `getUid()`
- `app/src/main/java/com/dsh/hz120/UserService.java` — `IUserService.Stub` executing `/system/bin/sh -c <command>` with 20 s timeout
- `app/src/main/java/com/dsh/hz120/Shell.java` — Shared process-wide Shizuku `UserService` (`daemon(false)`) connection & waiter queue
- `app/src/main/java/com/dsh/hz120/MainActivity.java` — Status UI + `dumpsys display | grep -m1 mActiveModeId` verification + pinned shortcut creation
- `app/src/main/java/com/dsh/hz120/HzTileService.java` — QS tile toggling `peak_refresh_rate`
- `app/src/main/java/com/dsh/hz120/ToggleActivity.java` — Translucent `noHistory` shortcut toggle activity

### Verified Technical Mechanism (ColorOS 16 / Android 16 Empirical Findings)
- **Core Toggle Commands (executed via Shizuku UID 2000 `UserService`):**
  - Read state: `settings get system peak_refresh_rate` (`"1"` = forced 120 Hz ON)
  - Enable forced 120 Hz on ColorOS 16: `settings put system peak_refresh_rate 1` (literal string `"1"`, **NOT** `120` or `120.0`!)
  - Restore adaptive mode: `settings delete system peak_refresh_rate`
  - Verify active display mode: `dumpsys display | grep -m1 mActiveModeId` (grepped on-device to stay well under Binder 1 MB transaction buffer!).
- **Documented Empirical Test Matrix on PHY110 (Find X7 Ultra) / ColorOS 16 / Android 16 (`README.md`):**
  - App-level `Settings.System.put*("peak_refresh_rate")` or direct `ContentResolver.insert`: throws `IllegalArgumentException: You cannot keep your settings in the secure settings.` (blocked inside `SettingsProvider`).
  - Lowering `targetSdk = 22`: bypasses provider hard-throw, but triggers `ReviewPermissionsActivity` on every launch and requires `--bypass-low-target-sdk-block`.
  - `cmd display set-user-preferred-display-mode`: throws `SecurityException: Package android does not belong to 2000`.
  - `service call SurfaceFlinger`: fails with `Operation not permitted` (SELinux).
  - **Shizuku UID 2000 `settings put system peak_refresh_rate 1`**: switches `mActiveModeId` from `2` (90 Hz adaptive) to `3` (120 Hz locked); `settings delete` reverts to `2`.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`.
- **OEMs:** Strictly **OPPO ColorOS** (tested on ColorOS 16 / Android 16 / Find X7 Ultra PHY110; relies on ColorOS's proprietary `peak_refresh_rate = 1` unlock quirk).

### Permission Requirements
- Only `moe.shizuku.manager.permission.API_V23` (+ `<meta-data android:name="moe.shizuku.client.V3_SUPPORT" android:value="true" />` for manual non-Gradle build) and `BIND_QUICK_SETTINGS_TILE`. Zero network or storage permissions.

### Known Issues & Limitations (Code + README)
- **No license (legal blocker for any code reuse).**
- **Arbitrary command execution surface** in `IUserService.exec(String)` (no allowlist).
- **Reboot reset:** Rebooting stops Shizuku and ColorOS resets `peak_refresh_rate` back to `120.0`.
- **OTA fragility:** ColorOS updates could change the undocumented `peak_refresh_rate = 1` behavior at any time; disables LTPO down-clocking (higher idle power).
- **Unbounded stdout buffering** in `UserService.run()` before `waitFor(20s)` (no byte cap, though callers only invoke tiny commands).

### Reusable vs. Non-Reusable for SmoothNya
- **Non-Reusable (Code):** **100% of source code is non-reusable** due to missing license (All Rights Reserved).
- **Factual Knowledge (Public Platform Behavior):**
  - Confirms ColorOS 16 / Android 16 behavior: `settings put system peak_refresh_rate 1` / `delete` via UID 2000 is the working mechanism, while `Settings.System` direct write, `cmd display set-user-preferred-display-mode`, and `service call SurfaceFlinger` fail with specific exceptions.
  - Confirms Binder payload caution when running `dumpsys display` across AIDL (filter to `mActiveModeId` / mode table on the `UserService` side before returning over Binder).

---

## 8. Android-Screener (`jiesou/Android-Screener`)

- **Repository URL:** https://github.com/jiesou/Android-Screener
- **Pinned Commit SHA:** `731f6b9e637c7b8d2cc03758beaa66a5a131d446` (2025-06-28; 279 stars, 70 forks, 7 open issues; effectively unmaintained per `dev` release note: *"I am busy with my studies and have no time to update this app"*)
- **License & GPL-3.0 Compatibility:**
  - Verified from `LICENSE`: **MIT License** (`Copyright (c) 2023 jiechus`).
  - **Verdict:** **Fully compatible with GPL-3.0.**

### Core File Paths & Key Classes/Functions
- `app/src/main/java/top/jiecs/screener/units/ApiCaller.kt` — `asInterface()`, `fetchScreenResolution()`, `applyResolution()`, `resetResolution()`, `fetchUsers()`
- `app/src/main/java/top/jiecs/screener/MainActivity.kt` — Shizuku permission check
- `app/src/main/java/top/jiecs/screener/ui/resolution/ResolutionViewModel.kt` & `ConfirmationDialogFragment.kt` — Resolution screen + 9 s revert dialog
- `app/src/main/java/top/jiecs/screener/ui/framerate/FrameRateViewModel.kt` — Stub (`"frameRate feature is not implemented yet"`)
- `app/src/main/java/top/jiecs/screener/ui/displaymode/{DisplayModeViewModel,DataStoreManager}.kt` — Saved resolution/DPI presets in DataStore JSON

### Verified Technical Mechanism
1. **Direct Privileged Binder Calls via `ShizukuBinderWrapper` + `HiddenApiBypass` (`ApiCaller.kt`):**
   - Uses `org.lsposed.hiddenapibypass:hiddenapibypass:4.3` (avoids mutating global `hidden_api_policy` like `Scalara` does!).
   - Wraps system service binders directly from the app process (no `UserService`, no shell fork!):
     ```kotlin
     ShizukuBinderWrapper(SystemServiceHelper.getSystemService(serviceName)).let {
         Class.forName("$className\$Stub").run {
             HiddenApiBypass.invoke(this, null, "asInterface", it)
         }
     }
     ```
   - Targets two hidden AIDL services:
     - **`android.view.IWindowManager` (`"window"`):**
       - `getInitialDisplaySize(Display.DEFAULT_DISPLAY, Point)` & `getInitialDisplayDensity(0)` (physical)
       - `getBaseDisplaySize(Display.DEFAULT_DISPLAY, Point)` & `getBaseDisplayDensity(0)` (current override)
       - `setForcedDisplaySize(Display.DEFAULT_DISPLAY, width, height)`
       - `setForcedDisplayDensityForUser(Display.DEFAULT_DISPLAY, dpi, 0)`
       - `clearForcedDisplaySize(Display.DEFAULT_DISPLAY)`
       - `clearForcedDisplayDensityForUser(Display.DEFAULT_DISPLAY, 0)`
     - **`android.os.IUserManager` (`"user"`):** `getUsers(true, true, true)` -> reads `android.content.pm.UserInfo.{id, name}`.
2. **Frame Rate Control (`FrameRateViewModel.kt`):**
   - **COMPLETELY UNIMPLEMENTED.** Despite the repository description claiming *"adjusting screen resolution and frame rate"*, `FrameRateViewModel` consists solely of a `MutableLiveData` holding `"frameRate feature is not implemented yet"`.

### Applicable Android API Versions & OEMs
- **SDK:** `minSdk = 28` (Android 9), `compileSdk = 34`, `targetSdk = 34`.
- **OEMs:** Generic AOSP / multi-OEM (any device where Shizuku UID 2000 / 0 can transact `IWindowManager`).

### Permission Requirements
- Only Shizuku (`dev.rikka.shizuku:api/provider:13.1.5` merging `moe.shizuku.manager.permission.API_V23`). No `WRITE_SECURE_SETTINGS`, no Accessibility, no `INTERNET`.

### Known Issues & Limitations (Code + GitHub Issues)
- **Issues #11 (closed), #15 (open), #17 (open):** Frame rate changing does not exist in code at all.
- **Issue #14 (open — "crashes when i open it"):** `ApiCaller`'s `init` block unconditionally calls `asInterface("android.view.IWindowManager", "window")` and `asInterface("android.os.IUserManager", "user")` with no `try/catch` or `Shizuku.pingBinder()` check; furthermore, `iWindowManager` / `iUserManager` are `companion object lateinit var`s re-initialized on every `ApiCaller()` instantiation! If Shizuku isn't active or `HiddenApiBypass` fails, the app crashes immediately.
- **Hardcoded `userId = 0`:** `setForcedDisplayDensityForUser(..., 0)` / `clearForcedDisplayDensityForUser(..., 0)` ignores `fetchUsers()` and breaks secondary users (unlike `Scalara`'s `USER_CURRENT_OR_SELF = -3`).
- **Unsafe revert mechanism:** `ConfirmationDialogFragment` launches an unmanaged `CoroutineScope(Dispatchers.Main).launch` countdown inside a `DialogFragment`; if the activity is killed or backgrounded during an unusable resolution, the 9-second revert never runs.
- **Issues #13, #16:** Unsigned/debug release APK installation issues.

### Reusable vs. Non-Reusable for SmoothNya
- **Reusable (MIT):**
  - The clean **5-line `ShizukuBinderWrapper` + `HiddenApiBypass`** helper pattern for invoking hidden system Binder services (`IWindowManager`, `IDisplayManager`, etc.) without mutating global `hidden_api_policy` and without spawning shell processes (must wrap in `try/catch (Throwable)` and check `Shizuku.pingBinder()`).
  - `getBaseDisplaySize` / `getBaseDisplayDensity` alongside `getInitial*` to read both physical and overridden resolution/DPI directly via Binder without parsing `wm size` stdout.
- **Non-Reusable:**
  - `FrameRateViewModel` (empty stub).
  - Unmanaged `DialogFragment` revert timer, hardcoded `userId = 0`, and unguarded `lateinit` companion initialization.

---

## Cross-Repository Architectural Synthesis for SmoothNya (GPL-3.0)

Synthesizing verified patterns across all 8 audited repositories yields a clear, license-clean blueprint for SmoothNya:

1. **Privileged Transport Layer (Zero-Fork First, Resilient Always):**
   - Wrap `ShizukuProvider` in a crash-proof subclass (`GameCore/ShizukuStartupProvider`, MIT) so Sui hidden-API failures can never crash app startup.
   - Inside Shizuku `UserService`, adopt **`onehz/DirectSettingsClient` (MIT)** for zero-fork `SettingsProvider` Binder RPC (`IActivityManager.getContentProviderExternal("settings")` -> `IContentProvider.call`) with `/system/bin/cmd settings` fallback, plus **orphan startup timeout + `linkToDeath` auto-restore** of every mutated key.
   - Optionally support a unified `ICommandService` adapter (`akihz`, MIT) to seamlessly support Root (`su`) alongside Shizuku, AND offer **`Scalara`'s one-shot `pm grant WRITE_SECURE_SETTINGS` -> unbind** onboarding flow (Apache-2.0, retain `NOTICE`) for users who prefer not to keep Shizuku running for `Settings.Secure`-only paths.
2. **Verified Multi-OEM Refresh-Rate Matrix:**
   - **ColorOS (OPPO/OnePlus/realme on ColorOS 16/Android 16):** `system/peak_refresh_rate = 1` (enable forced max) / `delete` (restore adaptive) via UID 2000 (empirically confirmed by `Hz120Switch`; write original GPL-3.0 code — do not copy `Hz120Switch` code).
   - **Samsung One UI:** Prefer session-scoped `IDisplayManager.acquireRefreshRateMin/MaxLimitToken` Binder tokens (`Adaptive-Hz`, MIT) with `secure/refresh_rate_mode = 2` lease + Samsung ECO global bypass (`onehz`, MIT) + `SemFloatingFeature` rate list (`onehz`, MIT). Never write `2/3` or literal Hz to `secure/refresh_rate_mode`.
   - **Xiaomi / Redmi / POCO (MIUI / HyperOS 1/2/3):** Detect `ro.mi.os.version.*` + include `poco`; route HyperOS 1 to `secure/user_refresh_rate`, HyperOS 2/3 to `secure/miui_refresh_rate` with runtime physical-mode probe & dual-key snapshot rollback (`Adaptive-Hz`, MIT).
   - **Vivo / iQOO (OriginOS):** `vivo_screen_refresh_rate_mode` + `ShizukuBinderWrapper` `rms` Binder `tx=36` FixRate / `tx=24` release (`GameUpscaler`, MIT).
   - **Generic AOSP (`DisplayModeDirector`):** Verify `mSupportedRefreshRates` in `dumpsys display` (`onehz/AospRoute`, MIT); write in **`min=0 -> peak -> min`** order using `Locale.US` `"%.1f"` and verify via `dumpsys display` `mActiveModeId` (`GameCore/RefreshRateController`, MIT) so MediaTek/PowerVR silent-ignores are honestly detected.
   - **Unknown OEM Escape Hatch:** `akihz/SettingsCandidateDetector` + `CustomProfileManager` snapshot-diff + test-before-enable rollback journal (MIT).
3. **Per-App Resolution Scaling & Safety:**
   - On Android 13+, prefer **`GameCore/GameModeController` (`cmd game set` / `cmd game reset`, MIT)** respecting the critical Android 13 (`--mode performance|battery` mandatory) vs. Android 14+ (optional numeric `--mode 2|3`) grammar split and single-argv atomicity.
   - If offering global `wm size` / `IWindowManager.setForcedDisplaySize`: combine `Android-Screener`'s `HiddenApiBypass` + `ShizukuBinderWrapper` (`USER_CURRENT = -3`), `Scalara`'s FGS countdown (`PreviewRevertService`), and `GameCore`'s persisted dead-man's switch (`DisplayOverrideStore`).
4. **Zero-Accessibility Foreground, Touch & FPS Telemetry:**
   - **Foreground / PiP:** `onehz/TaskManagerForegroundResolver` + `ITaskStackListener` (MIT).
   - **Touch:** `onehz/BinaryEvdevParser` + `Os.open`/`Os.poll`/`Os.read` (MIT) — zero child processes, zero allocations.
   - **FPS:** Combine `akihz` (`dumpsys SurfaceFlinger --timestats -dump -clear -maxlayers 64` + `TimeStatsParser.displayFps()` ms-quantization snap + mandatory `-disable` on stop, MIT) with `GameUpscaler`'s persistent shell + DRM sysfs fallback (`FpsStatsTracker`, MIT) when gaming HUD telemetry is desired.


---

## Part 2: Graphics, Super-Resolution, Optical Flow & Frame Generation Projects (Group B)

# Upstream Research Audit — Group B (Android Graphics, Vulkan, OpenGL ES, Shaders & ML Inference)

**Target Project**: SmoothNya (`GPL-3.0`)  
**Audit Date**: 2026-12-09  
**Audit Scope**: Direct source-code inspection (no README-only summaries) of 8 upstream repositories (+ `lsfg-vk-android` submodule) cloned inside `upstream_research/group_b/`.

---

## 1. Executive Summary & Compatibility Matrix

| # | Repository | Exact Pinned Commit SHA | License (Actual Files) | GPL-3.0 Verdict | Proprietary / Non-Reusable Traps | Primary Value for SmoothNya |
|---|---|---|---|---|---|---|
| 1 | `FrankBarretta/LSFG-Android` (+ `lsfg-vk-android` submodule) | `da867e918d65289ceb38f75e354b197dc08ffd29` (sub: `b55b1820c81294b62c787384462eaef9bb6d6e7d`) | Root: **MIT** (top-level only); `lsfg-vk-android`: **MIT**; root LICENSE claims app is Custom Non-Commercial (contradicting app's `LICENSE`) | **Mixed / Caution** (`lsfg-vk-android` C++ Vulkan/AHB wrapper is MIT; app has license conflict; **Lossless.dll shaders FORBIDDEN**) | **User-supplied `Lossless.dll`** (48 DXBC + 48 FP16 SPV + 48 FP32 SPV proprietary THS shaders); root LICENSE's "No Play Store / No Commercial" clause | Reference Android Vulkan/AHB sharing, Mali `vkCmdPipelineBarrier2` sync1 shim, Mali storage-image & `robustness2` fallback patterns |
| 2 | `FrankBarretta/LSFG-Android-Application` | `b84754199823615d32d65fe33ea59481dca88dcf` | `LICENSE`: **GPL-3.0-or-later** (Francesco Barretta); `README.md` §§294–313 still states **Custom Non-Commercial / No Play Store** | **Ambiguous / High Legal Risk** (GPL-3.0 file vs Non-Commercial README & umbrella LICENSE; requires upstream clarification or clean-room reimplementation) | **`Lossless.dll`** + extracted SPIR-V blobs (`filesDir/spirv/*`); conflicting Non-Commercial / No Play Store terms in `README.md` | Architectural lessons for Android `MediaProjection` + `TextureView` touch-passthrough (`TOUCHABLE_INSETS_REGION`), `eSkipScreenshot`/`privateFlags`, WSI swapchain vs CPU blit |
| 3 | `Taveszfito/MotionStride` | `9bd205b3767c14e6bb625304bc260dc359309469` | No root `LICENSE`; `README.md` cites `LICENSES/LSFG_Android_App_LICENSE.txt` (**GPL-3.0**), `LSFG_VK_LICENSE.md` (**MIT**), `DXBC_LICENSE.md` (**zlib**), `PE_PARSE_LICENSE.txt` (**MIT**), `VOLK_LICENSE.md` (**MIT**) | **Conditional / Caution** (inherits `LSFG-Android-Application` license provenance; **still requires proprietary `Lossless.dll`**; ships prebuilt `.so` blobs) | **`Lossless.dll`** (required at runtime — **NO open-source optical flow or frame-gen**); committed `app/nativePrebuilt/arm64-v8a/liblsfg-android.so` & `jniLibs/` binaries | Reference designs for `AHardwareBuffer_getId` LRU import cache (`AndroidAhbImportCache`), `CapturedImageLease` zero-copy capture, Sync-FD cross-device semaphores, dedicated WSI present thread, 8×8 FNV luma dedup & cadence filter |
| 4 | `GPUOpen-Effects/FidelityFX-FSR` | `a21ffb8f6c13233ba336352bdff293894c706575` | **MIT** (`license.txt`) | **100% GPL-3.0 Compatible (CLEAN)** | None (pure MIT source headers & GLSL/HLSL samples) | Production-ready **FSR 1.0 EASU** (12-tap anisotropic Lanczos2) & **RCAS** (5-tap contrast-adaptive sharpening) in `ffx_fsr1.h` + `ffx_a.h` with FP16 & FP32 Vulkan GLSL compute paths |
| 5 | `GPUOpen-LibrariesAndSDKs/FidelityFX-SDK` (AMD FSR SDK 2.4.0 "Redstone") | `7539ae8b6568ad29ed78a753404351daf3b5cca7` | `docs/license.md`: **Dual header** — Binary-Only/No-RE default clause (lines 1–13) + **MIT** for all 943 enumerated files, **BUT** signed DLLs lack Corresponding Source | **Split Verdict**: Source C++/HLSL (**MIT, CLEAN**); `signedbin/*.dll`, `acs/*.dll`, `ags/*.dll`, `MediaDelivery.exe` (**NON-REUSABLE under GPL-3.0 §6**) | **`Kits/FidelityFX/signedbin/amd_fidelityfx_*.dll`** (FSR 4.1.1 ML, FSR 4.0.2 ML FG, Ray Regen, Radiance Cache — closed source, x64 Windows only); standalone **CAS removed** in SDK 2.x | MIT-licensed `ffx_fsr1.h`, **Optical Flow v5** (`ffx_opticalflow_*` pure-RGB block-SAD + SCD), FSR 3.1.6 Frame Interpolation HLSL shaders |
| 6 | `Snowapril/fsr3-android` (fork of FidelityFX SDK v1.1.4) | `3a369b3d2d3734de0f6e7aa84084879fe7f70535` | **MIT** (`LICENSE.txt`, `sdk/LICENSE.txt`, `docs/license.md`) | **Split Verdict**: All SDK v1.1.4 source + Android VK port (**MIT, CLEAN**); `PrebuiltSignedDLL/*.dll` (**NON-REUSABLE**) | **`PrebuiltSignedDLL/amd_fidelityfx_{dx12,vk}.{dll,lib}`** (Windows binaries); also **FSR3 Frame Interpolation requires game Motion Vectors + Depth** (unsuitable as-is for screen-capture FG) | **MIT Standalone FidelityFX CAS (`ffx_cas.h` + `ffx_cas_sharpen_pass.glsl`)**; MIT **Android Vulkan GLSL Optical Flow v5** (`ffx_opticalflow_*`); Android UMA `findMemoryTypeIndex` fix; POSIX `ffx_fi_platform.h` |
| 7 | `bloc97/Anime4K` | `7684e9586f8dcc738af08a1cdceb024cc184f426` | **MIT** (`LICENSE`) | **100% GPL-3.0 Compatible (CLEAN)** | None (weights are baked into MIT GLSL files) | Clean-room real-time **CNN (`Restore`, `Upscale`, `Upscale+Denoise`, `3DGraphics_Upscale_x2_US`)** & analytical (`Clamp_Highlights`, `Deblur`, `Denoise`) shaders; requires translating `mpv` `//!HOOK` directives to Vulkan/GLES passes |
| 8 | `Tencent/ncnn` | `3c87e84f0cfe95f143bff14810a0deca4cbc90a9` | **BSD-3-Clause** (`LICENSE.txt`; bundled zlib/BSD-2-Clause/BSD-3-Clause math/toolchain; Khronos `glslang` submodule) | **100% GPL-3.0 Compatible (CLEAN)** | None (all components permissive & GPL-3.0 compatible) | Best-in-class Android **Vulkan FP16 / INT8 / Cooperative Matrix** inference engine (`libvulkan.so` dynamic loader, Adreno/Mali quirk workarounds, `VkMat`/`VkCompute` zero-copy GPU pipeline, `VkAndroidHardwareBufferImageAllocator`) |

---

## 2. Strategic Engineering Takeaways for SmoothNya

1. **Neither `LSFG-Android` nor `MotionStride` contains an open-source frame-generation algorithm.** Actual source inspection proves that **`MotionStride` is a direct derivative of `LSFG-Android-Application` + `lsfg-vk-android`** — both rely 100% on parsing a user-supplied proprietary Windows `Lossless.dll` (`pe-parse` + DXVK `dxbc` + SPIR-V binding rewriter) to run THS's 48 proprietary compute shaders. SmoothNya **cannot** reuse `Lossless.dll`, its extracted SPIR-V blobs, or any THS shader pipeline.
2. **SmoothNya's open-source (license-clean) frame-generation & upscaling building blocks from Group B**:
   - **Spatial Upscaling + Sharpening (Zero temporal inputs needed)**:
     - **AMD FSR 1.0 (`FidelityFX-FSR/ffx-fsr/ffx_fsr1.h`, MIT)** — Authentic 12-tap directional anisotropic Lanczos2 (`EASU`) + 5-tap noise-aware `RCAS`, with both FP16 (`A_HALF`) and FP32 GLSL Vulkan compute paths.
     - **AMD FidelityFX CAS (`fsr3-android/sdk/include/FidelityFX/gpu/cas/ffx_cas.h`, MIT)** — Standalone 1-pass sharpening/scaling up to 4× area (`FFX_CAS_AREA_LIMIT = 4.0`). *(Note: Removed from `FidelityFX-SDK` 2.4.0, preserved in `fsr3-android` based on SDK 1.1.4!)*
     - **Anime4K v4 (`bloc97/Anime4K/glsl/`, MIT)** — Ultra-fast 4-pass compact CNNs (`Upscale_CNN_x2_S`, `3DGraphics_Upscale_x2_US`, `Restore_CNN_S`, `Clamp_Highlights`) easily ported from `mpv` hooks to Vulkan compute/fragment passes (`RGBA16F` intermediates).
   - **Pure-RGB Optical Flow + Scene Change Detection (No Depth/Game MV needed)**:
     - **AMD FidelityFX Optical Flow v5 (`ffx_opticalflow`, MIT)** in `FidelityFX-SDK` / `fsr3-android` operates **solely on RGB frames** (7-level luma pyramid + block-SAD search + 256-bin histogram SCD). **Critical bug found in source**: `ffx_opticalflow_compute_optical_flow_v5.h` hardcodes `if (ffxWaveLaneCount() == 32)` for cross-subgroup reduction (`MaxWaves = 2`), which **breaks on Mali GPUs with subgroup size 16** (4 waves per 64-thread WG) — SmoothNya must fix this to a generic `gl_SubgroupSize`-aware loop before shipping on Mali!
     - **FSR 3 Frame Interpolation (`ffx_frameinterpolation`) CANNOT be dropped directly into screen-capture mode**: `ffxFrameInterpolationPrepare()` explicitly `FFX_ASSERT`s non-null `depth` and `motionVectors`, and `computeInterpolatedColor()` forces `fGameMvBias = 1.0` for the first 10 frames after every reset. SmoothNya would either write its own pure-optical-flow warping + disocclusion/inpainting shader using `ffx_opticalflow` output, OR run a learned flow/interpolation network (e.g., RIFE/IFRNet/LiteFlow) via **ncnn Vulkan FP16**.
   - **Mobile ML Inference Engine**:
     - **`Tencent/ncnn` (BSD-3-Clause)** gives battle-tested Adreno/Mali Vulkan FP16 compute (`use_fp16_packed/storage/arithmetic`), built-in `VkAndroidHardwareBufferImageAllocator` + `convert_ycbcr.comp`, and zero-copy `VkMat` / `VkCompute` execution.
   - **Android Capture & Overlay Hardening Lessons** (verified in `LSFG-Android-Application` & `MotionStride` source):
     - Never use `SurfaceView` for a full-screen untrusted overlay (child BLAST `SurfaceControl` triggers `BLOCK_UNTRUSTED_TOUCHES`); use `TextureView` with empty `TOUCHABLE_INSETS_REGION` (avoiding `FLAG_NOT_TOUCHABLE` 0.8 alpha clamp on `TYPE_APPLICATION_OVERLAY`) or `TYPE_ACCESSIBILITY_OVERLAY`.
     - Never use `FLAG_SECURE` to exclude the overlay from `MediaProjection` (causes opaque black feedback loop on MediaTek/OEM ROMs); use `PRIVATE_FLAG_EXCLUDE_FROM_SCREEN_CAPTURE` (`0x00080000`) / `eSkipScreenshot` or Android 14+ app-only capture.
     - Cache `AHardwareBuffer` Vulkan imports keyed by `AHardwareBuffer_getId()` (API 31+) rather than raw pointer address (Android recycles pointers).

---

## 3. Detailed Per-Repository Source-Code Audits

---

### Repo 1: `FrankBarretta/LSFG-Android` (+ `lsfg-vk-android` submodule)

- **Repository URL**: `https://github.com/FrankBarretta/LSFG-Android`
- **Pinned Commit SHA**: `da867e918d65289ceb38f75e354b197dc08ffd29` (2026-05-09, *"Update submodule reference for LSFG-Android-Application"*)
- **Pinned Submodules (`.gitmodules` & `git ls-tree HEAD`)**:
  - `lsfg-vk-android` (`https://github.com/FrankBarretta/lsfg-vk-android.git`, branch `release`): **`b55b1820c81294b62c787384462eaef9bb6d6e7d`** (2026-05-04, *"feat: implement compatibility shim for vkCmdPipelineBarrier2 to support legacy Vulkan devices"*)
  - `LSFG-Android-Application` (`https://github.com/FrankBarretta/LSFG-Android-Application.git`): **`b84754199823615d32d65fe33ea59481dca88dcf`** (audited in Repo 2)

#### Exact License & GPL-3.0 Compatibility Verdict
- **Top-level umbrella (`LSFG-Android/LICENSE`, 52 lines)**: **MIT License** scoped *strictly* to root files (`README.md`, `.gitmodules`). Lines 18–21 state:
  - `LSFG-Android/` (now `LSFG-Android-Application`): *"Custom License (No Play Store, No Commercial Use)"* — **directly contradicts** `LSFG-Android-Application/LICENSE`, which is actually GPL-3.0!
  - `lsfg-vk-android/`: **MIT License** (`lsfg-vk-android/LICENSE.md`, Copyright 2025 `lsfg-vk`).
- **Third-party submodules inside `lsfg-vk-android/thirdparty/`**: `volk` (MIT), `pe-parse` (MIT), DXVK `dxbc` (zlib/libpng), `toml11` (MIT).
- **GPL-3.0 Compatibility Verdict**:
  - **`lsfg-vk-android` C++ Vulkan scaffolding & Android patches**: **MIT -> GPL-3.0 Compatible** (only the generic Vulkan/AHB wrapper mechanics; *not* any shader pipeline tied to `Lossless.dll`).
  - **Proprietary Asset Warning (NON-REUSABLE)**: `Lossless.dll` (THS / Lossless Scaling) and all 48×3 extracted DXBC/FP16/FP32 SPIR-V shader blobs are proprietary, copyrighted, and strictly **NON-REUSABLE**.

#### Core File Paths & Key Functions / Algorithms (`lsfg-vk-android`)
- **`framegen/public/lsfg_3_1.hpp` & `lsfg_3_1p.hpp`**:
  - Android extensions under `#ifdef __ANDROID__`:
    - `createContextFromAHB(AHardwareBuffer* in0, AHardwareBuffer* in1, const std::vector<AHardwareBuffer*>& outN, VkExtent2D extent, VkFormat format)` — replaces Linux `OPAQUE_FD` sharing because Adreno/Mali drivers reject `vkGetMemoryFdKHR(OPAQUE_FD)` on AHB-imported memory.
    - `waitIdle()` — calls `vkDeviceWaitIdle` on framegen's internal `VkDevice` to avoid write-after-read races across the two independent `VkDevice` instances (no cross-device Vulkan semaphore).
- **`framegen/src/core/device.cpp` (lines 41–539)** — *Highly informative mobile Vulkan compatibility code*:
  - Android required extensions: `VK_ANDROID_external_memory_android_hardware_buffer`, `VK_KHR_external_memory`, `VK_KHR_sampler_ycbcr_conversion`, `VK_KHR_dedicated_allocation`, `VK_KHR_get_memory_requirements2`, `VK_KHR_bind_memory2`, `VK_KHR_maintenance1`.
  - **Sync2 compatibility shim (lines 155–171, 489–517)**: Uses core `vkCmdPipelineBarrier2` on Vulkan 1.3, aliases `vkCmdPipelineBarrier2KHR` on 1.1/1.2 with `VK_KHR_synchronization2`, and falls back to `Utils::cmdPipelineBarrier2` translating `VkDependencyInfo` into legacy Vulkan 1.0 `vkCmdPipelineBarrier` on devices like Mali-G57 MC2 (Vulkan 1.1.177).
  - **Mali Bifrost/Valhall `DEVICE_LOST` workarounds (lines 211–329, 366–447)**:
    - Probes and conditionally enables `shaderStorageImageExtendedFormats`, `shaderStorageImageReadWithoutFormat`, `shaderStorageImageWriteWithoutFormat` (required by `R16G16B16A16_SFLOAT` storage images; absent -> `VK_ERROR_DEVICE_LOST` on first compute dispatch).
    - Probes `vulkanMemoryModel` via `VkPhysicalDeviceVulkan12Features` rather than blindly requesting it (Mali-G57/G68/G77 silently accept `vkCreateDevice` then crash with `DEVICE_LOST` on first dispatch).
    - Uses extension-specific feature structs (`VkPhysicalDeviceSynchronization2FeaturesKHR`, etc.) on pre-1.3 drivers because Mali drivers corrupt state / `SIGSEGV` when handed `VkPhysicalDeviceVulkan13Features`.
    - **`VK_EXT_robustness2` fallback (lines 527–538)**: When `nullDescriptor` is unavailable, allocates a 1×1 `VK_FORMAT_R8G8B8A8_UNORM` `fallbackDescriptorImage` (`SAMPLED | STORAGE`) instead of failing device creation.
- **`framegen/src/core/image.cpp` (lines 248–382)**:
  - `Image::Image(device, extent, format, usage, aspectFlags, AHardwareBuffer* ahb)`: Queries `vkGetAndroidHardwareBufferPropertiesANDROID`, creates `VkImage` with `VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID` (`VK_IMAGE_TILING_OPTIMAL`), allocates dedicated memory via `VkMemoryDedicatedAllocateInfo` + `VkImportAndroidHardwareBufferInfoANDROID`, binds memory, creates `VkImageView`, and initializes tracked layout to `VK_IMAGE_LAYOUT_GENERAL`.
- **`framegen/v3.1_src/context.cpp` (lines 16–288)**:
  - Fixed 7-level shader chain expecting proprietary `Lossless.dll` shaders: `Mipmaps` -> 7×`Alpha` -> `Beta` -> 7×`Gamma` + 3×`Delta` (levels 4..6) -> `Generate`.
  - Wraps each dispatch with `VK_QUEUE_FAMILY_EXTERNAL` <-> `computeFamilyIdx` `VkImageMemoryBarrier2` acquire/release transitions on `inImg_0`, `inImg_1`, and `outImgs[pass]`.

#### Android API / GPU & Permission Requirements
- **Android API**: `minSdk 29` (NDK `android-29`, C++20, `arm64-v8a` / `x86_64`); `AHardwareBuffer` Vulkan import requires API 26+.
- **Vulkan**: Vulkan 1.1+ with `VK_KHR_timeline_semaphore` (mandatory; core in 1.2) + `VK_ANDROID_external_memory_android_hardware_buffer` + `shaderStorageImageExtendedFormats` for FP16 storage images.
- **Permissions**: None in `lsfg-vk-android` library itself (see Repo 2 for app permissions).

#### Known Issues / Limitations
- Cannot hook another app's swapchain on non-rooted Android 12+ (no Linux Vulkan implicit layer injection into non-debuggable apps); relies on `MediaProjection` + overlay (~50–80 ms added latency).
- Separate `VkInstance`/`VkDevice` inside `framegen` calls global `volkLoadInstance`/`volkLoadDevice`, clobbering host function pointers unless isolated into a `VolkDeviceTable`.
- Cross-device sync uses `vkDeviceWaitIdle()` (`waitIdle()`), stalling GPU pipelines.
- Hardwired to `Lossless.dll` 7-level descriptor layouts.

#### Reusable vs Non-Reusable
- **Reusable (MIT, license-clean)**: `framegen/src/core/image.cpp` AHB import sequence; `framegen/src/core/device.cpp` Mali/Adreno feature-probing logic, `fallbackDescriptorImage` pattern, and `Utils::cmdPipelineBarrier2` sync1 compat shim; `VK_QUEUE_FAMILY_EXTERNAL` acquire/release barrier helpers.
- **Non-Reusable**: `Lossless.dll`, `src/extract/*` (DXBC PE extraction specifically targeting `Lossless.dll`), `framegen/v3.1*` / `v3.1p*` hardwired shader graph (useless without THS's proprietary shaders).

---

### Repo 2: `FrankBarretta/LSFG-Android-Application`

- **Repository URL**: `https://github.com/FrankBarretta/LSFG-Android-Application`
- **Pinned Commit SHA**: `b84754199823615d32d65fe33ea59481dca88dcf` (2026-05-09, *"Merge pull request #6 from KeithKirenai/main"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **CRITICAL LICENSE CONTRADICTION FOUND IN SOURCE**:
  - `LICENSE` (674 lines) is verbatim **GNU General Public License v3.0 (GPL-3.0-or-later)** (`Copyright (C) 2026 Francesco Barretta`).
  - **HOWEVER**, `README.md` (lines 294–313) AND the parent umbrella `LSFG-Android/LICENSE` (lines 18–19) explicitly declare: **"Custom License: No Play Store, No Commercial Use — Commercial use is NOT permitted ... Publishing on Google Play ... is NOT permitted."**
- **GPL-3.0 Verdict**: **NON-REUSABLE AS DIRECT CODE COPY WITHOUT UPSTREAM CLARIFICATION** (severe legal ambiguity between `LICENSE` [GPL-3.0] and `README.md`/umbrella `LICENSE` [non-commercial restriction incompatible with GPL-3.0 §10]). Under GPL-3.0 §7, further restrictions attached to a GPL-3.0 work may be stripped, *if* the copyright holder genuinely intended GPL-3.0 — but because both READMEs and the umbrella LICENSE still proclaim a non-commercial custom license, SmoothNya must treat direct code copy as **legally tainted** and only reference its **architectural patterns** via clean-room implementation. Furthermore, `Lossless.dll` and extracted SPIR-V blobs are **strictly proprietary / NON-REUSABLE**.

#### Core File Paths & Key Functions / Shaders / Algorithms
- **Capture Pipeline**:
  - `app/src/main/java/com/lsfg/android/session/CaptureEngine.kt`: Creates `VirtualDisplay` (`flags = 0`, intentionally avoiding `AUTO_MIRROR`/`PRESENTATION` which trigger self-capture feedback loops on PowerVR) targeting `ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 5, USAGE_GPU_SAMPLED_IMAGE | USAGE_GPU_COLOR_OUTPUT)`. Listener calls `acquireNextImage()` (chosen over `acquireLatestImage()` to preserve temporal continuity) and forwards `img.hardwareBuffer` + `img.timestamp` via `NativeBridge.pushFrame(hb, timestamp)`. Reuses the single `VirtualDisplay` via `vd.resize()` + `vd.surface = ...` to respect Android 14's single-use `MediaProjection` token restriction.
  - `ShizukuCaptureEngine.kt`, `RootCaptureEngine.kt`, `PrivilegedScreenCapture.kt`: Reflects hidden `android.window.ScreenCapture$DisplayCaptureArgs$Builder.setUid(targetUid)` / `SurfaceControl.captureDisplay` via Shizuku (`dev.rikka.shizuku:api:13.1.5`) or libsu (`com.github.topjohnwu.libsu:5.3.0`) as a target-UID-filtered timing side-channel (`reportShizukuTiming`).
- **Overlay & Touch Passthrough**:
  - `app/src/main/java/com/lsfg/android/session/OverlayManager.kt`:
    - Hosts a `TextureView` (`isOpaque = false`) rather than `SurfaceView` (avoids child BLAST `SurfaceControl` getting blocked by Android 12+ `BLOCK_UNTRUSTED_TOUCHES`).
    - Supports `TYPE_APPLICATION_OVERLAY` (default) or opt-in `TYPE_ACCESSIBILITY_OVERLAY` (via `LsfgAccessibilityService`).
    - Omits `FLAG_NOT_TOUCHABLE` (avoids AOSP 0.8 alpha clamp) and sets an empty `TOUCHABLE_INSETS_REGION`.
    - Reflects `WindowManager.LayoutParams.privateFlags |= 0x00080000` (`PRIVATE_FLAG_EXCLUDE_FROM_SCREEN_CAPTURE`, API 31+) + `installSkipScreenshot` (`eSkipScreenshot`), avoiding `FLAG_SECURE` (which renders black in `VirtualDisplay` on MediaTek/OEM ROMs).
    - Drives `TextureView.invalidate()` from `Choreographer` every VSYNC to work around MediaTek/Mali `SurfaceTexture` freeze after frame 1.
- **Native Vulkan Session, AHB Bridge & Render Loop**:
  - `app/src/main/cpp/android_vk_session.cpp`: Maintains per-session `VolkDeviceTable` (`vk.fn.*`) and manually resolves & caches `PFN_vkCreateAndroidSurfaceKHR` / WSI functions via `vkGetInstanceProcAddr` (preventing clobbering by `lsfg-vk-android`'s `volkLoadInstance`/`volkLoadDevice` and working around Adreno 840 / HyperOS volk bugs).
  - `app/src/main/cpp/ahb_image_bridge.cpp`: `createAhbImage()` allocates `AHardwareBuffer` with `GPU_SAMPLED_IMAGE | GPU_COLOR_OUTPUT | CPU_READ_OFTEN` (CPU-cached layout lowers `AHardwareBuffer_lock` flush overhead by ~10× when CPU-blit fallback is used); `importAhbImage()` wraps incoming `ImageReader` AHBs via `vkGetAndroidHardwareBufferPropertiesANDROID` + dedicated `VkImportAndroidHardwareBufferInfoANDROID`.
  - `app/src/main/cpp/lsfg_render_loop.cpp` (~2730 lines): Worker thread copies incoming `ImageReader` AHB into ping-pong `inSlot[0..1]` (`copyAhbImage` / `blitAhbImageGpu`), detects duplicate frames (`shouldSuppressGeneratedFrames`), calls `LSFG_3_1::presentContext` + `waitIdle()`, and presents output via Vulkan WSI swapchain (`createSwapchain` / `blitOutputToSwapchain`) or `ANativeWindow_lock` memcpy fallback (`blitOutputToWindow`).
- **Proprietary DLL Shader Extraction (NON-REUSABLE)**:
  - `app/src/main/cpp/android_shader_loader.cpp`: Parses `Lossless.dll` PE `RT_RCDATA` resources via `pe-parse`:
    - IDs `255..302`: 48 DXBC compute shaders translated to SPIR-V via DXVK `dxbc` and version-capped to SPIR-V 1.3 (`0x00010300`) for Mali.
    - IDs `304..351` (`id + 49`): Precompiled **FP16 SPIR-V** (`OpCapability Float16`) with in-place `OpDecorate Binding` rewriting (`rewrite_spirv_bindings_dense`) into `[uniform, sampler, sampled_image, storage_image]` group order.
    - IDs `353..400` (`id + 98`): Precompiled **FP32 SPIR-V** (`MemoryModel Logical GLSL450`, avoiding `VulkanMemoryModel` on Mali).
- **Post-Processing Shaders (Scaffolded, UI Hidden)**:
  - `app/src/main/cpp/gpu_postprocess.comp` (+ precompiled `gpu_postprocess.spv`): GLSL 450 compute shader (`16×8` WG, `22×14` shared-memory tile with 3-px halo for 1:1 scale) implementing bilinear, bicubic, 6×6 Lanczos, custom approximate anisotropic `"sampleFsrEasu"` (NOT authentic AMD FSR 1.0!), custom Laplacian `"fsrRcas"`, `contrastAdaptive`, `animeEdge`, and `deband`.
  - `nnapi_npu.cpp`, `nnapi_postprocess.cpp`, `cpu_postprocess.cpp`: Unfinished scaffolding.

#### Android API / GPU & Permission Requirements
- **Android API**: `minSdk = 29`, `compileSdk = 35`, `targetSdk = 35`, NDK `27.0.12077973`, CMake `3.22.1`, ABIs `arm64-v8a` / `x86_64`.
- **Vulkan**: Manifest `<uses-feature android:name="android.hardware.vulkan.version" android:version="0x401000" android:required="true" />` (Vulkan 1.1+); runtime `android_vk_session.cpp` requests `VK_API_VERSION_1_2` + 10 mandatory device extensions (including `VK_KHR_external_memory_fd`, `VK_KHR_external_semaphore_fd`, `VK_ANDROID_external_memory_android_hardware_buffer`).
- **Permissions (`AndroidManifest.xml`)**: `INTERNET`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_SPECIAL_USE` (`lsfg_shizuku_capture_pacing`), `SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `moe.shizuku.manager.permission.API_V23`, optional `BIND_ACCESSIBILITY_SERVICE`, plus runtime `MediaProjection` consent.

#### Known Issues / Limitations
- Full-frame copy (`copyAhbImage`) on every incoming capture frame adds bandwidth/latency overhead.
- `android_vk_session.cpp` requires `VK_KHR_external_memory_fd` and `VK_KHR_external_semaphore_fd` in `kRequiredDeviceExt`, even though Android uses AHB sharing.
- `SYSTEM_ALERT_WINDOW` + `MediaProjection` + `AccessibilityService` combination violates Google Play policy (sideload-only).
- License conflict between `LICENSE` (GPL-3.0) and `README.md` (Non-Commercial / No Play Store).

#### Reusable vs Non-Reusable
- **Reusable (Concepts / Clean-Room Engineering Patterns Only — NOT verbatim copy until license ambiguity resolved)**: `TextureView` + empty `TOUCHABLE_INSETS_REGION` touch-passthrough; `privateFlags |= 0x00080000` / `eSkipScreenshot` capture exclusion; MediaTek `Choreographer` `TextureView` invalidation workaround; `VirtualDisplay` reuse on Android 14+; `VolkDeviceTable` per-device isolation.
- **Non-Reusable**: Verbatim Kotlin/C++ source (pending upstream license contradiction resolution); `android_shader_loader.cpp` (`Lossless.dll` extractor); `gpu_postprocess.spv` (binary blob without matching clean license clarity); `Lossless.dll` and all extracted `.spv` shaders.

---

### Repo 3: `Taveszfito/MotionStride`

- **Repository URL**: `https://github.com/Taveszfito/MotionStride`
- **Pinned Commit SHA**: `9bd205b3767c14e6bb625304bc260dc359309469` (2026-11-08, *"Add public project README"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **No root `LICENSE` file.** `README.md` (lines 129–135) states the Android app is distributed under **GPL-3.0** via `LICENSES/LSFG_Android_App_LICENSE.txt` (verbatim GPL-3.0, Copyright 2026 Francesco Barretta), alongside `LICENSES/LSFG_VK_LICENSE.md` (MIT), `LICENSES/DXBC_LICENSE.md` (zlib/libpng), `LICENSES/PE_PARSE_LICENSE.txt` (MIT), and `LICENSES/VOLK_LICENSE.md` (MIT).
- **GPL-3.0 Verdict**: **CONDITIONAL / CAUTION**:
  - Original Java/C++ additions authored by Taveszfito under GPL-3.0 (`AndroidAhbImportCache`, `CaptureCadence`, `FrameSignature`, `output_pacing_policy.hpp`, direct-AHB leasing) are **GPL-3.0 compatible**, *subject to* resolving the upstream `LSFG-Android-Application` provenance conflict for shared files.
  - **CRITICAL PROPRIETARY TRAP (NON-REUSABLE)**: **MotionStride does NOT implement open-source optical flow or frame generation!** Actual source inspection proves it bundles `lsfg-vk-android` + byte-for-byte identical `android_shader_loader.cpp` + `DllInspector.java` and **requires a user-supplied proprietary `Lossless.dll`**.
  - **Prebuilt Binaries (NON-REUSABLE)**: Commits `app/nativePrebuilt/arm64-v8a/liblsfg-android.so`, `libc++_shared.so`, and duplicates in `app/src/main/jniLibs/arm64-v8a/` (binary artifacts must never be copied into SmoothNya).

#### Core File Paths & Key Functions / Shaders / Algorithms
- **Zero-Copy Direct AHB Capture Path (MotionStride's core native innovation over LSFG-Android)**:
  - `lsfg-vk-android/framegen/include/core/android_ahb_import_cache.hpp`: `AndroidAhbImportCache` — LRU cache (`kMaxCachedBuffers = 12`) mapping system-wide `uint64_t` ID from `AHardwareBuffer_getId()` (dynamically loaded via `dlsym`, API 31+; explicitly refuses bare pointer caching because Android recycles addresses) to imported `Core::Image` (`VkImage`/`VkDeviceMemory`/`VkImageView`) + retained `AHardwareBuffer_acquire` ref. Validates `width/height/stride/format/usage/vkFormat/vkUsage/aspect` on hit.
  - `lsfg-vk-android/framegen/v3.1_src/context.cpp` (lines 143–308): Adds `Context::presentDynamic(vk, AHardwareBuffer* current, inSem, outSem)` — imports `ImageReader` AHBs directly via `directAhbImportCache.get(...)` with `VK_IMAGE_USAGE_SAMPLED_BIT`, updates dynamic descriptors in `mipmaps.updateDynamicInput` / `generate.updateDynamicInputs`, and supports **Sync-FD cross-device semaphores** (`Core::ExportSyncFdTag{}` + `exportSyncFd(vk.device)`), eliminating the full-frame capture copy!
  - `app/src/main/cpp/lsfg_render_loop.cpp` (192 KB vs 132 KB in LSFG-Android): Adds `CapturedImageLease` (holds JNI global ref to Java `android.media.Image` and invokes `Image.close()` only after GPU retirement) and a **dedicated WSI `presentThread` + bounded `PresentJob` queue** so `vkQueuePresentKHR` blocking stalls do not stall compute generation.
- **Frame Deduplication, Cadence Conditioning & Output Pacing**:
  - `app/src/main/java/com/prismforge/mobile/FrameSignature.java`: 8×8 grid FNV-1a luma hash (`0x811c9dc5` / `0x01000193`, `luma = (77*r + 150*g + 29*b) >> 10`) caching the 64 byte offsets between resizes to avoid per-frame divisions.
  - `app/src/main/java/com/prismforge/mobile/CaptureCadence.java`: Drops duplicate hashes, tracks EMA-filtered period (`0.90/0.10`, clamped 0.5×–1.5×), snaps within 8% to `{120, 90, 60, 45, 30}` Hz, and applies conservative ±0.5 ms phase-step conditioning (`MAX_PHASE_STEP_NS = 500_000L`) with p95 jitter telemetry.
  - `app/src/main/cpp/output_pacing_policy.hpp`: `shouldSoftwarePaceOutput(capHz, vsyncPeriodNs, fifoSwapchainActive)` returns `capHz * vsyncPeriodNs < 995_000_000LL` — disables redundant software sleeps when FIFO WSI already matches target cap within 0.5%.
- **App-Only Capture & Trusted Overlay**:
  - `app/src/main/java/com/prismforge/mobile/NativeLsfgService.java`: Separates `captureThread`, `nativeThread` (slow Vulkan init), and `telemetryThread`; uses `MediaProjection.Callback.onCapturedContentResize()` + `RESIZE_QUIET_MS = 950L` settle window; allocates 8 `ImageReader` slots in direct-AHB mode vs 2 in copied mode.
  - `app/src/main/java/com/prismforge/mobile/GameVideoOverlay.java`: Hosts an opaque `TextureView` (`setOpaque(true)`) inside `TYPE_ACCESSIBILITY_OVERLAY` with `FLAG_NOT_TOUCHABLE`, `alpha = 1.0f`, and `preferredRefreshRate = 120.0f` (exempt from untrusted-touch filter because it is a trusted accessibility window).

#### Android API / GPU & Permission Requirements
- **Android API**: `build.gradle.kts` declares `minSdk = 34`, `compileSdk = 36`, `targetSdk = 36`, `arm64-v8a` only, NDK `27.0.12077973`. **CRITICAL HARD GATE**: `NativeLsfgService.java:205` throws `IllegalStateException` unless **`Build.VERSION.SDK_INT >= 37` (Android 17)** and `EXTRA_APP_ONLY == true`!
- **Vulkan**: Forked from an *earlier* `lsfg-vk-android` (`device.cpp` is 8.7 KB vs 26.8 KB in Repo 1); calls `vkCmdPipelineBarrier2` directly without Repo 1's sync1 compatibility shim or Mali storage-image workarounds — requires **Vulkan 1.3** (or `VK_KHR_synchronization2`) + `VK_ANDROID_external_memory_android_hardware_buffer` + `VK_KHR_external_semaphore_fd` (Sync-FD).
- **Permissions (`AndroidManifest.xml`)**: Minimal — **NO `INTERNET`**, **NO `SYSTEM_ALERT_WINDOW`**: only `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, and `BIND_ACCESSIBILITY_SERVICE` (required for `PrismForgeAccessibilityService`).

#### Known Issues / Limitations
- Hard-coded `SDK_INT < 37` check makes the service non-functional on Android 14–16 without removing that guard.
- Missing Repo 1's May 2026 Mali/legacy-Vulkan fixes (`vkCmdPipelineBarrier2` shim, `shaderStorageImageExtendedFormats` probing).
- Still 100% dependent on proprietary `Lossless.dll`.
- Prebuilt mode (`prismforgeNativeMode=prebuilt`, default in `build.gradle.kts:13`) ships an older `liblsfg-android.so` without direct-AHB support.

#### Reusable vs Non-Reusable
- **Reusable (GPL-3.0 / Clean Engineering Designs)**: `AndroidAhbImportCache` (`AHardwareBuffer_getId` LRU import caching), `CapturedImageLease` Java `Image` lifetime management, `output_pacing_policy.hpp`, `FrameSignature.java` (8×8 FNV luma dedup), `CaptureCadence.java`, dedicated WSI present thread pattern, Sync-FD semaphore handoff pattern.
- **Non-Reusable**: `Lossless.dll`, `DllInspector.java` / `NativeLsfgShaders.java` / `android_shader_loader.cpp` (Lossless.dll extraction), `app/nativePrebuilt/*` & `app/src/main/jniLibs/*` prebuilt `.so` binaries, `lsfg-vk-android/framegen/v3.1*` proprietary shader bindings.

---

### Repo 4: `GPUOpen-Effects/FidelityFX-FSR` (FSR 1.0)

- **Repository URL**: `https://github.com/GPUOpen-Effects/FidelityFX-FSR`
- **Pinned Commit SHA**: `a21ffb8f6c13233ba336352bdff293894c706575` (2021-11-15, *"FidelityFX FSR v1.0.2"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **License (`license.txt`)**: **MIT License** (`Copyright (c) 2021 Advanced Micro Devices, Inc.`).
- **GPL-3.0 Verdict**: **100% GPL-3.0 COMPATIBLE (CLEAN & DIRECTLY REUSABLE)** — pure source headers, zero proprietary binaries.

#### Core File Paths & Key Functions / Shaders / Algorithms
- **`ffx-fsr/ffx_a.h`** (portability & math macros: `A_GPU`, `A_GLSL`, `A_HALF`, `ARmp8x8(a)` workgroup swizzle `AU2(ABfe(a,1u,3u), ABfiM(ABfe(a,3u,3u), a, 1u))`).
- **`ffx-fsr/ffx_fsr1.h` (1,199 lines)** — Pure spatial, single-frame upscaler (NO motion vectors, NO depth, NO temporal history!):
  1. **EASU (Edge Adaptive Spatial Upsampling, lines 156–594)**:
     - **Constant Setup `FsrEasuCon(con0..con3, inViewportX/Y, inSizeX/Y, outSizeX/Y)`**:
       - `con0 = { inVpX/outX, inVpY/outY, 0.5*inVpX/outX - 0.5, 0.5*inVpY/outY - 0.5 }`
       - `con1 = { 1/inX, 1/inY, +1/inX, -1/inY }` (offset from upper-left of tap `f` to `gather4` center `(0)`)
       - `con2 = { -1/inX, +2/inY, +1/inX, +2/inY }` (offsets from `(0)` to `gather4` centers `(1)` and `(2)`)
       - `con3 = { 0, +4/inY, 0, 0 }` (offset from `(0)` to `gather4` center `(3)`)
     - **12-Tap Gather4 Cross-Neighborhood** (`b,c / e,f,g,h / i,j,k,l / n,o`) via 4× `textureGather` per channel (`FsrEasuR/G/B{F,H}`), avoiding 12 scalar fetches.
     - **Fast Luma**: `L = 0.5*B + (0.5*R + G)` (2× luma in 2 FMAs).
     - **Bilinearly-Weighted Gradient Direction & Feature Length (`FsrEasuSet{F,H}`)**: Evaluates `+` cross gradients on 4 central taps `(f,g,j,k)`, squares gradient non-reversal ratio, normalizes (`zro = dirR < 1/32768`), computes diagonal stretch `stretch = (dx²+dy²) / max(|dx|,|dy|)` (`1.0` axis-aligned -> `sqrt(2)` diagonal), anisotropic lengths `len2 = (1 + (stretch - 1)*len, 1 - 0.5*len)`, negative-lobe parameter `lob = 0.5 + ((0.25 - 0.04) - 0.5)*len` (shifts from `0.5` to `0.21`), clip `clp = 1/lob`.
     - **Exact Fast Lanczos2 Polynomial Kernel (`FsrEasuTap{F,H}`, lines 265–270)**:
       - `wB = (2/5)*d2 - 1`; `wA = lob*d2 - 1`; `w = ((25/16)*wB² - (25/16 - 1)) * wA²` (no `sin()`, `sqrt()`, or `rcp()`!).
     - **Deringing**: Clamps normalized output strictly to `[min4, max4]` of the 4 nearest taps `(f, g, j, k)`.
     - **Precision variants**: `FsrEasuF` (FP32) and `FsrEasuH` (packed FP16 processing 2 taps in parallel via `FsrEasuTapH`/`FsrEasuSetH`).
  2. **RCAS (Robust Contrast Adaptive Sharpening, lines 602–985)**:
     - **Exact Limit Constant**: `#define FSR_RCAS_LIMIT (0.25 - (1.0 / 16.0))` (`0.1875`).
     - **Constant Setup `FsrRcasCon(con, sharpness)`**: `sharpness` in stops (`0.0` = max sharpening, `>0` = halving stops; typical `0.2` stops). Computes `linearSharp = exp2(-sharpness)`, stores `con[0] = floatBitsToUint(linearSharp)` and `con[1] = packHalf2x16(vec2(linearSharp))`.
     - **5-Tap Cross Filter (`b, d, e, f, h`)**: Computes `mn4`, `mx4` of `{b,d,f,h}`, exact no-clip negative lobe limits `hitMin = min(mn4, e) / (4*mx4)` and `hitMax = (1 - max(mx4, e)) / (4*mn4 - 4)`, selects `lobe = max(-FSR_RCAS_LIMIT, min(max3(lobeR, lobeG, lobeB), 0)) * linearSharp`, optional `#define FSR_RCAS_DENOISE` attenuates `lobe *= (-0.5*nz + 1.0)` using 5-tap high-pass noise detector `nz`, resolves `(lobe*(b+d+h+f) + e) / (4*lobe + 1)`.
     - **Precision variants**: `FsrRcasF` (FP32), `FsrRcasH` (FP16), `FsrRcasHx2` (2 packed 8×8 tiles in a 16×8 region).
  3. **Extras**: `LFGA` (Linear Film Grain Applicator), `SRTM` (Simple Reversible Tone-Mapper for HDR `[0..FP16_MAX] <-> [0..1]`), `TEPD` (Temporal Energy Preserving Dither 8-bit/10-bit).
- **Exact Vulkan Compute Dispatch (`sample/src/VK/FSR_Pass.glsl` & `FSR_Filter.cpp`)**:
  - **Workgroup size**: `layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;`
  - **Each workgroup processes a `16×16` pixel tile** (4 quadrants of `8×8` using `ARmp8x8(gl_LocalInvocationID.x)` + `(0,0)`, `(+8,0)`, `(+8,+8)`, `(0,+8)` for 2D texture-cache locality).
  - **Dispatch dimensions (`FSR_Filter.cpp:177–179`)**:
    - `dispatchX = (displayWidth + 15) / 16`
    - `dispatchY = (displayHeight + 15) / 16`
    - `dispatchZ = 1`
  - **Descriptor bindings**: `binding 0` = UBO (`Const0..3`, `Sample`), `binding 1` = `texture2D` (`SAMPLED_IMAGE`), `binding 2` = `image2D` (`STORAGE_IMAGE`, `rgba16f`/`rgba8`/`rgba32f`), `binding 3` = `sampler` (`LINEAR`, `CLAMP_TO_EDGE`).
  - **Two-pass chain**: EASU (`input -> intermediate`) -> `VkImageMemoryBarrier` (`SHADER_WRITE -> SHADER_READ`) -> RCAS (`intermediate -> output`).

#### Android API / GPU & Permission Requirements
- **Android API**: Any Vulkan 1.0+ device (API 24+) for FP32 (`SAMPLE_SLOW_FALLBACK=1`); Vulkan 1.1+ with `VK_KHR_shader_float16_int8` + `VK_KHR_16bit_storage` (`GL_EXT_shader_16bit_storage`, `GL_EXT_shader_explicit_arithmetic_types`) for fast FP16 (`A_HALF`). Also portable to OpenGL ES 3.1 compute or GLES 3.0 fragment shaders (using `textureGather` + `mediump`).
- **Permissions**: None (pure shaders).

#### Known Issues / Limitations
- Spatial-only (1×–4× area scaling); expects perceptually encoded sRGB/gamma-2.0 `[0,1]` RGB input (use `SRTM` if HDR linear).
- `ffx_a.h` enables `GL_KHR_shader_subgroup_*` / `GL_ARB_gpu_shader_int64` only under optional `#ifdef` paths — for Android GLSL compilation, keep `A_HALF` / `A_GLSL` clean and strip unused subgroup/int64 extensions if targeting older mobile GPUs.
- Sample uses `rgba16f`/`rgba32f` storage image; on Android `RGBA_8888` overlays, declare `rgba8` (or `rgba16f` intermediate) and verify `shaderStorageImageExtendedFormats` if using `rgb10_a2`.

#### Reusable vs Non-Reusable
- **Reusable (MIT, 100% clean)**: `ffx-fsr/ffx_a.h`, `ffx-fsr/ffx_fsr1.h` (EASU + RCAS + SRTM + TEPD), `sample/src/VK/FSR_Pass.glsl` dispatch structure.
- **Non-Reusable**: None (ignore Windows/Cauldron sample harness).

---

### Repo 5: `GPUOpen-LibrariesAndSDKs/FidelityFX-SDK` (AMD FSR SDK 2.4.0 "Redstone")

- **Repository URL**: `https://github.com/GPUOpen-LibrariesAndSDKs/FidelityFX-SDK`
- **Pinned Commit SHA**: `7539ae8b6568ad29ed78a753404351daf3b5cca7` (2026-10-28, *"AMD FSR SDK 2.4.0"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **License (`docs/license.md`, `Kits/FidelityFX/docs/license.md`)**:
  - Lines 1–13 state a **Binary-Only / No Reverse Engineering** default license (*"in binary form only ... No reverse engineering, decompilation, or disassembly of this Software is permitted"*).
  - Lines 15–969 enumerate all 943 tracked files under the **MIT License** (`Copyright (C) Advanced Micro Devices, Inc.`).
- **CRITICAL GPL-3.0 COMPLIANCE TRAP**:
  - Despite their paths appearing in the `docs/license.md` list, **`Kits/FidelityFX/signedbin/*.dll`** (FSR 4.1.1 ML Upscaler, FSR 4.0.2 ML Frame Generation, FSR Ray Regeneration 1.2.1, FSR Radiance Caching 0.9.0, Loader DLLs), **`Kits/OpenSource/amd/{acs,ags}/*.{dll,lib}`**, and **`Tools/media_delivery/MediaDelivery.exe`** have **NO Corresponding Source code** in the repository!
  - Under **GPL-3.0 §1 & §6**, SmoothNya **CANNOT** bundle or link any binary lacking Corresponding Source (and they are Windows x64 binaries anyway).
- **Verdict**: **SPLIT** — Pure C++/HLSL source files (FSR 2.3.4, FSR 3.1.5 Upscaler, FSR 3.1.6 Frame Generation + Optical Flow v5, `ffx_fsr1.h`, `backend/vk`) are **MIT -> GPL-3.0 Compatible**; all `signedbin/*` & prebuilt `.dll`/`.lib`/`.exe` are **STRICTLY NON-REUSABLE**.

#### Core File Paths & Key Functions / Shaders / Algorithms
- **MAJOR STRUCTURAL CHANGE IN SDK 2.x**:
  - **Standalone FidelityFX CAS (`ffx_cas.h`) was REMOVED in FidelityFX SDK 2.x!** Only an orphan screenshot `docs/samples/media/contrast-adaptive-sharpening/cas-sample.png` remains. For standalone CAS, use SDK v1.1.4 (present in Repo 6 `fsr3-android`)!
  - **FSR 1.0 EASU + RCAS IS still present** at `Kits/FidelityFX/upscalers/fsr3/include/gpu/fsr1/ffx_fsr1.h` (modernized naming: `ffxFsrPopulateEasuConstants`, `ffxFsrEasuFloat`, `ffxFsrRcas*`), alongside `ffx_fsr2_rcas.h` and `ffx_fsr3upscaler_rcas.h` (RCAS pass used at the end of FSR2/FSR3 upscaling).
- **Open-Source Optical Flow v5 (`Kits/FidelityFX/framegeneration/fsr3/`)**:
  - `include/ffx_opticalflow.h`, `internal/ffx_opticalflow.cpp`, `include/gpu/opticalflow/ffx_opticalflow_*.h`, `internal/shaders/ffx_opticalflow_*_pass.hlsl`.
  - Pure-RGB 7-pass pipeline (NO game motion vectors, NO depth): `prepare_luma` -> `compute_luminance_pyramid` (7 levels via SPD) -> `generate_scd_histogram` (256 bins) -> `compute_scd_divergence` (scene cut detection) -> `compute_optical_flow_v5` (8×8 block, ±8 search radius, packed luma QSad/msad4) -> `filter_optical_flow_v5` -> `scale_optical_flow_advanced_v5`.
- **Open-Source FSR 3.1.6 Frame Interpolation (`Kits/FidelityFX/framegeneration/fsr3/`)**:
  - `include/ffx_frameinterpolation.h`, `internal/ffx_frameinterpolation.cpp`, `include/gpu/frameinterpolation/ffx_frameinterpolation*.h`, `vk/FrameInterpolationSwapchainVK.cpp`.
  - Requires game-engine motion vectors + depth + camera parameters (see Repo 6 audit for exact shader details).
- **Vulkan Backend**: `Kits/FidelityFX/backend/vk/ffx_vk.cpp` (desktop-oriented; HLSL-only shaders compiled via DXC, unlike SDK v1.1.4 which also shipped `.glsl` shaders).

#### Android API / GPU & Permission Requirements
- **Desktop Windows/DX12/Vulkan target out of the box** (`Visual Studio 2022`, DXC HLSL shaders, `Kits/FidelityFX/signedbin/*.dll` are Windows x64). Android requires cross-compiling HLSL->SPIR-V via DXC (with wave32-only + UMA fixes as done in Repo 6) and cannot use any FSR 4 ML DLLs.
- **Permissions**: None.

#### Known Issues / Limitations
- Windows MAX_PATH failures on long filenames (`ffx_frameinterpolation_compute_game_vector_field_inpainting_pyramid.h`) unless `core.longpaths` / short paths are used.
- Standalone CAS, SPD sample, Blur, Lens, LPM, etc. were stripped out in SDK 2.x.
- Ray Regeneration & Radiance Cache are DX12-only closed-source binaries.
- HLSL-only shaders in SDK 2.4.0 (GLSL shader files were dropped after SDK 1.1.4).

#### Reusable vs Non-Reusable
- **Reusable (MIT source)**: `Kits/FidelityFX/upscalers/fsr3/include/gpu/fsr1/ffx_fsr1.h`, `ffx_opticalflow_*` (RGB optical flow + SCD shaders, with Mali wave-16 fix!), `ffx_spd.h`, `ffx_frameinterpolation_inpainting.h` (pyramid hole-filling logic).
- **Non-Reusable**: ALL files in `Kits/FidelityFX/signedbin/*` (FSR 4 ML Upscaler, FSR 4 ML FG, Denoiser, Radiance Cache, Loader DLLs/LIBs), `Kits/OpenSource/amd/{acs,ags}/*.{dll,lib}`, `Tools/media_delivery/MediaDelivery.exe`.

---

### Repo 6: `Snowapril/fsr3-android`

- **Repository URL**: `https://github.com/Snowapril/fsr3-android`
- **Pinned Commit SHA**: `3a369b3d2d3734de0f6e7aa84084879fe7f70535` (2026-08-16, *"Add IMPLEMENTATION.md and TODO.md; untrack stray build artifacts"*)
- **Baseline**: Fork of AMD FidelityFX SDK **v1.1.4** (`c6efa6b`) with an Android `arm64-v8a` Vulkan port (`VK_ANDROID_ARM64`) and `NativeActivity` test app.

#### Exact License & GPL-3.0 Compatibility Verdict
- **License (`LICENSE.txt`, `sdk/LICENSE.txt`, `docs/license.md`)**: **MIT License** (`Copyright (C) 2024 Advanced Micro Devices, Inc.`; all Android port modifications provided under MIT per `IMPLEMENTATION.md:222`).
- **Third-party build tools**: `SPIRV-Reflect` (Apache-2.0), `MD5`, `tiny-process-library` (MIT), `dxc` (LLVM/MIT/MS).
- **CRITICAL PROPRIETARY BINARY FLAG**: Repository still inherits upstream **`PrebuiltSignedDLL/amd_fidelityfx_{dx12,vk}.{dll,lib}`** (6.6 MB & 9.3 MB Windows binaries) — **NON-REUSABLE** under GPL-3.0 §6 (not needed on Android anyway).
- **GPL-3.0 Verdict**: **MIT Source + Android Port -> 100% GPL-3.0 COMPATIBLE (CLEAN)**; exclude `PrebuiltSignedDLL/`.

#### Core File Paths & Key Functions / Shaders / Algorithms
- **CRITICAL FINDING #1 — Standalone FidelityFX CAS (Preserved in SDK 1.1.4!)**:
  - `sdk/include/FidelityFX/gpu/cas/ffx_cas.h` (1,271 lines), `ffx_cas_sharpen.h`, `sdk/src/backends/vk/shaders/cas/ffx_cas_sharpen_pass.glsl`, `sdk/include/FidelityFX/host/ffx_cas.h`.
  - Exact CAS math:
    - `FFX_CAS_AREA_LIMIT = 4.0` (up to 4× area scaling or 1:1 sharpening).
    - `ffxCasSetup(const0, const1, sharpness, inW, inH, outW, outH)`: `sharp = -1.0 / lerp(8.0, 5.0, saturate(sharpness))` (ranges `-0.125` to `-0.2`), packs `const1[0] = sharp`, `const1[1] = packHalf2x16(sharp, 0)`.
    - `casFilterNoScaling` / `casFilterNoScalingHalf` (2× `8×8` tiles packed in FP16): 3×3 neighborhood (`a..i`), soft min/max (`FFX_CAS_BETTER_DIAGONALS` adds diagonal 3×3 min/max to cross min/max -> factor 2.0), `amplify = sqrt(saturate(min(minC, 2.0 - maxC) / maxC))`, `weight = amplify * peak`, 5-tap cross resolve `(w*(b+d+f+h) + e) / (1 + 4*w)` using green-channel weight.
    - GLSL compute workgroup: `layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;` (16×16 tile per WG).
- **CRITICAL FINDING #2 — FSR3 Motion-Vector, Depth & Queue Requirements (Why Full FSR3 FG Cannot Drive Screen Capture Directly)**:
  - `samples/android_fsr3/app/src/main/cpp/fsr3_integration.cpp` (lines 245–299): Every frame must supply **render-target color (`RGBA8`) + per-pixel game Motion Vectors (`RG16F`, `(ndcPrev - ndcCurr)`) + hardware Depth Buffer (`D32F`) + camera near/far/FOV + subpixel Halton jitter**.
  - `sdk/src/components/frameinterpolation/ffx_frameinterpolation.cpp` (lines 857–858): `ffxFrameInterpolationPrepare()` executes `FFX_ASSERT(!ffxFrameInterpolationResourceIsNull(params->depth))` and `FFX_ASSERT(!ffxFrameInterpolationResourceIsNull(params->motionVectors))` before dispatching `RECONSTRUCT_AND_DILATE`!
  - `sdk/include/FidelityFX/gpu/frameinterpolation/ffx_frameinterpolation.h` (lines 91–166): `computeInterpolatedColor()` blends game-MV warped color (`fPrevColorGame`/`fCurrColorGame` with depth-based disocclusion mask) and optical-flow warped color (`fPrevColorOF`/`fCurrColorOF`), using `fGameMvBias` — and lines 162–163 force `fGameMvBias = 1.0f` whenever `FrameIndexSinceLastReset() < 10`! Without real game MVs + depth, FSR3 Frame Interpolation either asserts/fails or degrades severely.
  - **4 Distinct `VkQueue` Requirement (`samples/android_fsr3/app/src/main/cpp/vk_context.cpp:88–128`)**: The `FrameInterpolationSwapchainVK` requires **4 distinct `VkQueue`s** (`gameQueue`, `presentQueue`, `asyncCompute`, `imageAcquire`). On GPUs exposing fewer than 4 queues (including many Mali GPUs and Android emulator `gfxstream`), it falls back to `FFX_FSR3_ENABLE_UPSCALING_ONLY`.
- **CRITICAL FINDING #3 — Pure-RGB Optical Flow v5 (`ffx_opticalflow`) + Mali Subgroup-16 Bug!**
  - `sdk/include/FidelityFX/host/ffx_opticalflow.h` & `sdk/src/components/opticalflow/ffx_opticalflow.cpp`: **Takes ONLY RGB `color`** (no depth, no game MVs!) and outputs 1/8-res `opticalFlowVector` (`BlockSize = 8`, 7-level luminance pyramid, ±8 search radius) + `opticalFlowSCD` (256-bin histogram Scene Change Detection). Includes full GLSL compute shaders under `sdk/src/backends/vk/shaders/opticalflow/`!
  - **CRITICAL MOBILE GPU BUG FOUND IN SHADER SOURCE (`sdk/include/FidelityFX/gpu/opticalflow/ffx_opticalflow_compute_optical_flow_v5.h:42–88`)**:
    - `BlockSad64()` and `SadMapMinReduction256()` assume `ThreadCount = 64` has at most `MaxWaves = 2` subgroups and check `if (ffxWaveLaneCount() == 32)` to merge the 2 waves via `sWaveSad[2]` / `sWaveMin[2]`.
    - **On Mali GPUs where `subgroupSize == 16`** (4 subgroups per 64-thread workgroup!), `ffxWaveLaneCount() == 16` **skips the cross-wave reduction entirely**, silently producing corrupt SAD sums and wrong motion vectors! SmoothNya MUST patch this to support `waveLaneCount == 16` (`MaxWaves = 4`, full loop reduction over `64 / gl_SubgroupSize` waves).
- **Android Port Engineering Gems**:
  - `sdk/src/backends/vk/ffx_vk.cpp`: **Android UMA `findMemoryTypeIndex` fix** — upstream skipped `HOST_VISIBLE` heaps when only `DEVICE_LOCAL` was requested, failing every allocation on Mali/UMA GPUs! Fixed with fallback candidate.
  - `sdk/src/backends/vk/FrameInterpolationSwapchain/ffx_fi_platform.h`: Clean Win32->POSIX shim (`CreateEvent`->`mutex+cv`, `CRITICAL_SECTION`->`recursive_mutex`, `QPC`->`CLOCK_MONOTONIC`, sleep-until-500µs hybrid spin wait).
  - `FFX_NO_WAVE64_SHADERS`: Compiles out wave64 permutations so `requiredSubgroupSize = 64` never crashes mobile GPUs.
  - `FFX_SDK_DEFAULT_CONTEXT_SIZE` doubled on Android because `wchar_t` is 4 bytes vs 2 bytes on Windows (`FfxFsr3Context` is ~4 MB -> **must be heap-allocated**).

#### Android API / GPU & Permission Requirements
- **Android API**: `minSdk = 31` (`libvulkan.so` exports Vulkan 1.2 core `vkWaitSemaphores` / `vkGetSemaphoreCounterValue` starting API 31), `compileSdk/targetSdk = 35`, NDK `29.0.14206865`, `arm64-v8a`.
- **Vulkan**: Vulkan 1.2+ (`timelineSemaphore` mandatory; `shaderFloat16`, `storageBuffer16BitAccess`, `shaderInt16`, `VK_KHR_synchronization2` optional); 4 distinct `VkQueue`s needed for `FrameInterpolationSwapchainVK`.
- **Permissions**: None (`NativeActivity` sample has zero Android permissions).

#### Known Issues / Limitations
- **Frame generation is UNTESTED on physical Android hardware** (`TODO.md:8–27` — only upscaling was tested on emulator/llvmpipe/gfxstream; FP16 path also untested).
- Frame pacing uses `CLOCK_MONOTONIC` without `VK_GOOGLE_display_timing` or `AChoreographer` (judder expected on SurfaceFlinger).
- `ffx_opticalflow_compute_optical_flow_v5.h` wave-16 bug on Mali (discovered above).
- FSR3 FI requires game-engine depth + motion vectors (incompatible with external screen-capture).

#### Reusable vs Non-Reusable
- **Reusable (MIT, 100% clean)**: Standalone **FidelityFX CAS** (`sdk/include/FidelityFX/gpu/cas/*` + `sdk/src/backends/vk/shaders/cas/ffx_cas_sharpen_pass.glsl`); **FidelityFX Optical Flow v5** (`ffx_opticalflow*` GLSL shaders + host logic, **after patching Mali subgroup-16 reduction!**); `ffx_frameinterpolation_inpainting.h` pyramid hole-filling; `ffx_vk.cpp` Android UMA memory fix; `ffx_fi_platform.h` POSIX shim; host `ffx_shader_compiler` POSIX/GLSL-only fixes.
- **Non-Reusable**: `PrebuiltSignedDLL/amd_fidelityfx_{dx12,vk}.{dll,lib}` (Windows prebuilt binaries lacking GPL-3.0 Corresponding Source); FSR3 Upscaler / FSR3 FI swapchain as drop-in for screen-capture (technically incompatible due to depth/MV/4-queue requirements).

---

### Repo 7: `bloc97/Anime4K`

- **Repository URL**: `https://github.com/bloc97/Anime4K`
- **Pinned Commit SHA**: `7684e9586f8dcc738af08a1cdceb024cc184f426` (2024-04-25, *"Added Anime4K-GUI project (#209)"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **License (`LICENSE`, 21 lines; headers in every `.glsl` file)**: **MIT License** (`Copyright (c) 2019-2021 bloc97`).
- **GPL-3.0 Verdict**: **100% GPL-3.0 COMPATIBLE (CLEAN & DIRECTLY REUSABLE)** — all GLSL shaders and baked CNN weights are MIT-licensed text files.

#### Core File Paths & Key Functions / Shaders / Algorithms
Total of **48 GLSL shader files** across 6 categories (`glsl/`):
1. **CNN 2× Upscalers (`glsl/Upscale/Anime4K_Upscale_CNN_x2_{S,M,L,VL,UL}.glsl` & `Upscale+Denoise/Anime4K_Upscale_Denoise_CNN_x2_*.glsl`)**:
   - Example traced: **`Anime4K_Upscale_CNN_x2_S.glsl`** (only 158 lines, 4 total passes!):
     - Pass 1 (`Conv-4x3x3x3`): 3×3 convolution on `MAIN` (`RGB`) -> 4-channel signed feature map (`conv2d_tf`, `//!COMPONENTS 4`).
     - Pass 2 (`Conv-4x3x3x8`): Applies **CReLU (Concatenated ReLU)** `go_0 = max(x, 0.0)` and `go_1 = max(-x, 0.0)` (doubling 4 signed channels into 8 non-negative channels without extra texture storage!) -> 3×3 conv (`18× mat4` multiplies + `vec4` bias) -> `conv2d_1_tf`.
     - Pass 3 (`Conv-4x3x3x8`): CReLU + 3×3 conv -> `conv2d_last_tf` (4 channels representing a 2×2 residual subpixel block).
     - Pass 4 (`Depth-to-Space`): At `2×` output resolution (`MAIN.w*2 × MAIN.h*2`), computes subpixel quadrant `i0 = ivec2(fract(pos * size) * 2.0)`, selects channel `conv2d_last_tf[i0.y * 2 + i0.x]`, and adds residual to bilinearly sampled `MAIN_tex(MAIN_pos)`!
   - **3D Game Variant (`glsl/Upscale/Anime4K_3DGraphics_Upscale_x2_US.glsl` & `Anime4K_3DGraphics_AA_Upscale_x2_US.glsl`, 112 lines!)**: Ultra-Small 4-pass CNN (`4x3x3x3 -> 4x3x3x8 -> 4x3x3x4 -> Depth-to-Space`) specifically trained for **3D rendered graphics** (not just 2D anime!) — ultra-cheap on mobile GPUs!
2. **CNN Restorers (`glsl/Restore/Anime4K_Restore_CNN_{S,M,L,VL,UL}.glsl`, `Restore_CNN_Soft_*`, `Restore_GAN_{UL,UUL}`)**: Pre-upscale deblur/decompression CNNs (same CReLU `mat4` residual architecture at 1× native res).
3. **Analytical / Non-CNN Shaders**:
   - `glsl/Restore/Anime4K_Clamp_Highlights.glsl` (90 lines): Separable 5-tap horizontal + 5-tap vertical max-luma filter (`STATSMAX`, `//!COMPONENTS 1`), followed by highlight clamping (`color - (currLuma - min(currLuma, maxLuma))`) to suppress CNN ringing/overshoot.
   - `glsl/Upscale/Anime4K_Upscale_Original_x2.glsl` / `DoG_x2` / `DTD_x2`, `Deblur/Anime4K_Deblur_{DoG,Original}.glsl`, `Denoise/Anime4K_Denoise_Bilateral_{Mean,Median,Mode}.glsl`, `Experimental-Effects/{Darken,Thin}_*.glsl`, `AutoDownscalePre_{x2,x4}.glsl`.
- **Scaling Cost Rule (`md/GLSL_Instructions_Advanced.md:36,88`)**: Each CNN tier (`S -> M -> L -> VL -> UL`) ~2× GPU cost; running a shader *after* a 2× upscale costs **4×** more pixels.

#### Android API / GPU & Permission Requirements
- **Format / Translation Requirement**: Files are written in **`mpv` user-shader hook dialect** (`//!HOOK`, `//!BIND`, `//!SAVE`, `//!WIDTH`, `//!HEIGHT`, `//!COMPONENTS`, `*_texOff()`, `*_pos`, `*_pt`, `*_size`), **NOT** standalone Vulkan GLSL or OpenGL ES shaders.
- **Porting to SmoothNya (Vulkan Compute / Fragment or GLES 3.0+)**:
  - Straightforward automated/mechanical transpiler: split each `//!DESC` block into a separate fragment or compute pass, replace `*_texOff(vec2(dx,dy))` with `texture(tex, uv + vec2(dx,dy)*invSize)` (or `texelFetch` / shared-memory tiled loads in compute!), and allocate **signed floating-point intermediate textures (`VK_FORMAT_R16G16B16A16_SFLOAT` / `GL_RGBA16F`)** — **CRITICAL**: `RGBA8_UNORM` breaks CReLU (`max(-x, 0.0)`) because negative feature values get clamped to 0!
  - Works on **OpenGL ES 3.0+ (`EXT_color_buffer_half_float` / core in GLES 3.2)** and **Vulkan 1.0+** (`API 24+`). Using `mediump` / `float16_t` halves register pressure on Adreno/Mali.
- **Permissions**: None.

#### Known Issues / Limitations
- `//!WHEN` guards and `mpv` hook stages (`MAIN`, `PREKERNEL`) require custom pass scheduling in SmoothNya.
- `Upscale_CNN_x2_S` / `3DGraphics_Upscale_x2_US` output a scalar residual broadcast to RGB (`vec4(c0,c0,c0,c0) + MAIN_tex(pos)`), meaning it enhances luminance sharpness/structure while relying on bilinear chroma upsampling (fast, slight chroma softness on colored text).
- Larger tiers (`L`, `VL`, `UL`, `GAN`) are too heavy for 60–120 FPS real-time mobile gaming; stick to `US` (`3DGraphics_Upscale_x2_US`), `S`, or at most `M` at 720p/1080p!
- Anime-trained modes (`Restore_CNN_*`, `Upscale_CNN_*`) can over-sharpen/oil-paint photorealistic 3D games; expose them as an optional "Anime / Cel-Shaded / 3D-US" scaler preset alongside FSR 1.0.

#### Reusable vs Non-Reusable
- **Reusable (MIT, 100% clean)**: ALL 48 GLSL shaders in `glsl/` (especially `Anime4K_3DGraphics_Upscale_x2_US.glsl`, `Anime4K_3DGraphics_AA_Upscale_x2_US.glsl`, `Anime4K_Upscale_CNN_x2_S.glsl`, `Anime4K_Upscale_Denoise_CNN_x2_S.glsl`, `Anime4K_Restore_CNN_S.glsl`, `Anime4K_Clamp_Highlights.glsl`) once translated from `mpv` hooks to Vulkan compute/fragment passes with `RGBA16F` intermediates.
- **Non-Reusable**: None (`tensorflow/` training scripts only needed if SmoothNya retrains custom weights).

---

### Repo 8: `Tencent/ncnn`

- **Repository URL**: `https://github.com/Tencent/ncnn`
- **Pinned Commit SHA**: `3c87e84f0cfe95f143bff14810a0deca4cbc90a9` (2026-12-09, *"vulkan: clean up VkCompute and VkTransfer command helpers (#7391)"*)

#### Exact License & GPL-3.0 Compatibility Verdict
- **License (`LICENSE.txt`, 86 lines)**: **BSD 3-Clause License** (`Copyright (C) 2017 Tencent`).
- **Bundled third-party components**: `neon_mathfun.h` / `sse_mathfun.h` / `avx_mathfun.h` (**zlib**), `squeezenet` / `caffe.proto` (**BSD-2-Clause**), `android.toolchain.cmake` (**BSD-3-Clause**), `glslang` submodule (`5017667d...`, Khronos **BSD-3-Clause / MIT / Apache-2.0**).
- **GPL-3.0 Verdict**: **100% GPL-3.0 COMPATIBLE (CLEAN & DIRECTLY REUSABLE)**.

#### Core File Paths & Key Functions / Shaders / Algorithms
- **Vulkan Runtime & Hardware Capability / Quirk Engine (`src/gpu.h`, `src/gpu.cpp`)**:
  - `create_gpu_instance()` / `get_gpu_device()` / `destroy_gpu_instance()`: In-house `NCNN_SIMPLEVK=ON` loader dynamically `dlopen`s `libvulkan.so` (zero link-time Vulkan dependency; safe fallback on non-Vulkan devices).
  - `GpuInfo`: Exhaustive capability probing & mobile GPU quirk database (`src/gpu.cpp:513–588, 1277–1300`):
    - FP16/BF16/INT8/INT16: `support_fp16_packed()`, `support_fp16_storage()`, `support_fp16_uniform()`, `support_fp16_arithmetic()`, `support_int8_*()`, `support_bf16_*()`, `support_fp16_image()`.
    - Cooperative matrix (modern mobile GPU matrix engines): `support_VK_KHR_cooperative_matrix()`, `support_VK_QCOM_cooperative_matrix_conversion()` (Qualcomm Adreno!).
    - Real-world Adreno (`0x5143`) & Mali (`0x13b5`) workarounds: `bug_storage_buffer_no_l1()` (Adreno 5xx/6xx), `bug_corrupted_online_pipeline_cache()`, `bug_implicit_fp16_arithmetic()`, disables buggy `storageBuffer16BitAccess` on Mali `< 1.0.82` and buggy FP16 arithmetic on old Adreno lacking 16-bit storage.
- **FP16 / Vulkan Inference Configuration (`src/option.h`, `src/option.cpp`)**:
  - `Option` defaults: `lightmode = true`, `use_packing_layout = true`, `use_fp16_packed = true`, `use_fp16_storage = true`, `use_fp16_arithmetic = true`, `use_fp16_uniform = true`, `use_int8_packed/storage/arithmetic = true`, `use_shader_local_memory = true`, `use_cooperative_matrix = true`, `use_subgroup_ops = true`, `use_winograd_convolution = true`, `use_sgemm_convolution = true`, `flush_denormals = 3` (DAZ+FTZ).
  - **Must explicitly enable GPU**: `net.opt.use_vulkan_compute = true;` (`option.cpp:38` defaults to `false`).
- **Zero-Copy Vulkan Execution & Android `AHardwareBuffer` API (`src/net.h`, `src/command.h`, `src/allocator.h/.cpp`, `src/pipeline.h`, `src/convert_ycbcr.comp`)**:
  - `Net::load_param` / `load_model` (supports `AAssetManager*` directly on Android, zero temp file copy!).
  - Zero-copy GPU-to-GPU inference: `Extractor::input(blob, const VkMat& in)` and `Extractor::extract(blob, VkMat& feat, VkCompute& cmd)` keep all intermediate tensors resident in Vulkan device memory (`VkBlobAllocator`) without CPU staging!
  - **Built-in Android `AHardwareBuffer` Import (`__ANDROID_API__ >= 26`, `NCNN_PLATFORM_API=ON`)**:
    - `VkAndroidHardwareBufferImageAllocator(vkdev, AHardwareBuffer* hb)` (`src/allocator.cpp:3086–3323`): Calls `vkGetAndroidHardwareBufferPropertiesANDROID`, imports AHB via `VkImportAndroidHardwareBufferInfoANDROID` + `VkMemoryDedicatedAllocateInfo`, creates `VkSamplerYcbcrConversionKHR` (`format = VK_FORMAT_UNDEFINED`, `VkExternalFormatANDROID`).
    - `ImportAndroidHardwareBufferPipeline` + `VkCompute::record_import_android_hardware_buffer(pipeline, srcVkImageMat, dstVkMat)` runs `src/convert_ycbcr.comp` (supports rotation 1..8, resize, and outputs `PIXEL_RGB`/`BGR`/`GRAY`/`RGBA`/`BGRA` directly into FP16/FP32 `VkMat` storage buffers!).
- **Android Build System (`CMakeLists.txt`, `build-android.cmd`)**:
  - Key flags: `-DNCNN_VULKAN=ON -DNCNN_SIMPLEVK=ON -DNCNN_PLATFORM_API=ON -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26` (or `android-29` for SmoothNya); automatically disables RTTI/exceptions on Android for tiny binary size (`NCNN_DISABLE_RTTI=ON`, `NCNN_DISABLE_EXCEPTION=ON`).

#### Android API / GPU & Permission Requirements
- **Android API**: `android-21`+ for `arm64-v8a` Vulkan compute; **`android-26`+** for `VkAndroidHardwareBufferImageAllocator` & `ImportAndroidHardwareBufferPipeline`.
- **Vulkan**: Vulkan 1.0+ baseline (dynamically loaded via `NCNN_SIMPLEVK`); automatically leverages Vulkan 1.1/1.2/1.3 features (`VK_KHR_16bit_storage`, `VK_KHR_shader_float16_int8`, `VK_KHR_push_descriptor`, `VK_KHR_cooperative_matrix`, `VK_ANDROID_external_memory_android_hardware_buffer`, `VK_KHR_sampler_ycbcr_conversion`) when present.
- **Permissions**: None.

#### Known Issues / Limitations
- **Device Ownership**: `ncnn::VulkanDevice` creates its own `VkInstance`/`VkDevice` (cannot wrap an externally created `VkDevice`). SmoothNya should either (a) obtain `ncnn::get_gpu_device()->vkdevice()` and run SmoothNya's custom Vulkan shaders on the same `VkDevice` (zero cross-device overhead!), or (b) share frames via `AHardwareBuffer` import across devices.
- **`VkAndroidHardwareBufferImageAllocator` YCbCr/ExternalFormat assumption**: `src/allocator.cpp:3141,3291` hardcodes `VK_FORMAT_UNDEFINED` + `VkSamplerYcbcrConversionKHR` + `VkExternalFormatANDROID` (designed primarily for camera/decoder YUV AHBs). While Android drivers generally populate `externalFormat` for all AHBs, for `RGBA_8888` `ImageReader` AHBs SmoothNya should test whether direct `VK_FORMAT_R8G8B8A8_UNORM` AHB import + custom `VkCompute` upload shader is cleaner/faster across Adreno/Mali/PowerVR than routing RGBA through `VkSamplerYcbcrConversionKHR`.
- **Binary size with `glslang`**: Compiling with `NCNN_VULKAN=ON` embeds `glslang` (~2–4 MB stripped in `arm64-v8a`) for runtime SPIR-V specialization; enable `PipelineCache` persistence to disk (`opt.pipeline_cache`) to avoid first-frame shader compilation stutter.

#### Reusable vs Non-Reusable
- **Reusable (BSD-3-Clause, 100% clean)**: Entire `ncnn` library (`NCNN_VULKAN=ON`, `NCNN_SIMPLEVK=ON`, `NCNN_PLATFORM_API=ON`) for executing any open-source ML upscaler (Real-ESRGAN-compact, Real-CUGAN, Anime4K-ncnn) or lightweight optical-flow / frame-interpolation model (e.g., RIFE-v4-lite / IFRNet-small) in Vulkan FP16 on Android; `VkCompute` + `VkMat` zero-copy pipeline; `src/gpu.cpp` Adreno/Mali quirk detection.
- **Non-Reusable**: None (ensure any ML model weights loaded into `ncnn` are themselves MIT/Apache-2.0/BSD/GPL-3.0 compatible — never proprietary weights).


---

## Part 3: Permission Backends & AOSP Framework / Native Internals (Group C)

# SmoothNya (GPL-3.0) Upstream Source-Code Audit — Group C

**Audit Scope:** Android Privileged Channels (Local Wireless ADB, Shizuku, Dhizuku) & AOSP Display/Graphics/MediaProjection Internals (`frameworks/base`, `frameworks/native`)  
**Audit Date:** 2026-12-10  
**Methodology:** Direct shallow/sparse git checkout and line-level source-code inspection (no README-only summaries).

---

## Executive Summary & License Compatibility Matrix

| # | Repository | Pinned Commit SHA (Date) | Exact License | GPL-3.0 Compatibility | Verdict for SmoothNya (GPL-3.0) |
|---|---|---|---|---|---|
| 1 | `MuntashirAkon/libadb-android` | `c849886ebc6d48e7b46d967e78a6bb65c90c3b74` (2025-12-08) | Dual `GPL-3.0-or-later OR Apache-2.0`; some files `BSD-3-Clause AND (GPL-3.0-or-later OR Apache-2.0)` or `MIT AND (GPL-3.0-or-later OR Apache-2.0)` | **COMPATIBLE** (GPL-3.0-or-later, Apache-2.0, BSD-3-Clause, MIT are all GPL-3.0 compatible) | **REUSE (Recommended)** as pure-JVM wireless ADB pairing/shell library (mitigate 4 source bugs found below) |
| 2 | `tytydraco/LADB` | `60f48029cf9d8e0bc848ca41a7bd76694d4ab796` (2026-07-26) | **Custom Non-Free BSD-like License** (Clause 3: *"Under no circumstances shall this project be uploaded to the Google Play Store by anyone except for the original developer"*) + Apache-2.0 prebuilt `jniLibs/*/libadb.so` | **STRICTLY INCOMPATIBLE** (Clause 3 is a "further restriction" prohibited by GPL-3.0 §§ 7 & 10) | **DO NOT REUSE CODE.** Clean-room lessons only (e.g., `mobile_data_always_on` / NSD stale-port pitfall) |
| 3 | `RikkaApps/Shizuku-API` | `5ab1d6f844ca6d24fff691bdaa3bc44c308ce1ca` (2026-11-19) | `MIT` | **COMPATIBLE** | **REUSE (Primary Privileged Channel)** via `dev.rikka.shizuku:api` & `:provider` (`ShizukuBinderWrapper` + `UserService`) |
| 4 | `iamr0s/Dhizuku` *(+ companion `iamr0s/Dhizuku-API`)* | `9aa183f55391b94dee23b97734d8ec4b5a53069c` (2026-12-06) *(`Dhizuku-API`: `b071b44916982bbd4afe2464478d60204b5d3e1b`, 2026-12-02)* | `Dhizuku`: `GPL-3.0-or-later` <br>`Dhizuku-API`: `MIT` | **COMPATIBLE** | **NOT SUITABLE AS CORE DISPLAY CHANNEL.** Cannot write refresh-rate settings or invoke Shell/SF APIs; optional bootstrap helper only (`adb_wifi_enabled`) |
| 5 | `aosp/platform/frameworks/base` | `1cdfff555f4a21f71ccc978290e2e212e2f8b168` (2025-03-26) | `Apache-2.0` (`MODULE_LICENSE_APACHE2`, `NOTICE`) | **COMPATIBLE** (Apache-2.0 -> GPL-3.0 one-way compatible; preserve NOTICE attributions if copying code) | **AUTHORITATIVE REFERENCE & API TARGET** (hidden API stubs, Binder/Shell contracts, permission boundaries) |
| 6 | `aosp/platform/frameworks/native` | `4f463a6b1de9198963dc6aff74154a504ba3f8f6` (2025-03-25) | `Apache-2.0` (`MODULE_LICENSE_APACHE2`, `NOTICE`) | **COMPATIBLE** (Apache-2.0 -> GPL-3.0 one-way compatible) | **AUTHORITATIVE REFERENCE & NDK/IPC TARGET** (`AHardwareBuffer` NDK zero-copy, Scheduler voting model, `service call` limits) |

---

## 1. `MuntashirAkon/libadb-android`

- **Repository URL:** `https://github.com/MuntashirAkon/libadb-android`
- **Pinned Commit SHA:** `c849886ebc6d48e7b46d967e78a6bb65c90c3b74` (branch `master`, 2025-12-08, `"Update spake2-android library"`)
- **Published Artifact Version:** `io.github.muntashirakon:libadb:3.1.1` (`libadb/build.gradle`)
- **License & GPL-3.0 Compatibility:**
  - `COPYING` declares `SPDX-License-Identifier: GPL-3.0-or-later OR Apache-2.0`.
  - Per-file SPDX audit of `libadb/src/main/java/io/github/muntashirakon/adb/`:
    - `AdbConnection.java`, `AdbProtocol.java`, `AdbStream.java`, `AdbAuthenticationFailedException.java`: `BSD-3-Clause AND (GPL-3.0-or-later OR Apache-2.0)` (derived from Cameron Gutman's AdbLib).
    - `PRNGFixes.java`: `MIT AND (GPL-3.0-or-later OR Apache-2.0)`.
    - All other library files (`AbsAdbConnectionManager.java`, `PairingConnectionCtx.java`, `PairingAuthCtx.java`, `AndroidPubkey.java`, `SslUtils.java`, `AdbMdns.java`, `LocalServices.java`, `KeyPair.java`, `AndroidUtils.java`): `GPL-3.0-or-later OR Apache-2.0`.
    - `AdbPairingRequiredException.java`: no SPDX header (covered by repo `COPYING`).
  - Dependencies (`libadb/build.gradle:53-57`): `androidx.annotation:annotation:1.9.1` (Apache-2.0), `org.bouncycastle:bcprov-jdk15to18:1.81` (MIT-style Bouncy Castle License), `com.github.MuntashirAkon.spake2-java:spake2-android:2.2.1` (Apache-2.0 / MIT / BoringSSL-based).
  - **Verdict:** **Fully GPL-3.0 compatible** (elect `GPL-3.0-or-later`, retain BSD-3-Clause / MIT notices for the derived files).

### Core File Paths & Exact Technical Implementation

1. **Android 11+ Wireless Debugging TLS + SPAKE2 Pairing:**
   - `libadb/src/main/java/io/github/muntashirakon/adb/PairingConnectionCtx.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/PairingAuthCtx.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/SslUtils.java`
   - **Flow:**
     1. Connects raw TCP socket to `(host, pairingPort)` with `setTcpNoDelay(true)`, then wraps in TLSv1.3 `SSLSocket` using `SslUtils.getSslContext(keyPair)` (lines 123–140).
     2. `SslUtils.getSslContext()` tries `org.conscrypt.OpenSSLProvider` first (custom Conscrypt if bundled), falling back to platform `SSLContext.getInstance("TLSv1.3")` on API 29+ (`Build.VERSION_CODES.Q`, lines 38–52), initialized with an `X509ExtendedKeyManager` presenting the app's RSA private key + self-signed X.509 cert (`chooseClientAlias` matches `"RSA"`) and an all-accepting `X509TrustManager`.
     3. **Keying material binding** (`PairingConnectionCtx.java:144-179`): Reflects `Conscrypt.exportKeyingMaterial(sslSocket, "adb-label\u0000", null, 64)` (on `com.android.org.conscrypt.Conscrypt` for system Conscrypt or `org.conscrypt.Conscrypt` if custom). Concatenates `passwordBytes = pairingCodeUtf8 || exportedKeyMaterial(64)` to bind the PAKE exchange to the TLS channel.
     4. **SPAKE2 over Ed25519** (`PairingAuthCtx.java:35-90`): Instantiates `Spake2Context(Spake2Role.Alice, "adb pair client\0", "adb pair server\0")`, generates PAKE message, exchanges 6-byte big-endian `PairingPacketHeader(version=1, type=SPAKE2_MSG(0), payloadSize)` + payload. On receiving Bob's message, calls `mSpake2Ctx.processMessage(theirMsg)` and derives a 128-bit AES-GCM key via BouncyCastle `HKDFBytesGenerator(SHA256Digest)` with `info = "adb pairing_auth aes-128-gcm key"`, salt = `null`.
     5. **PeerInfo Exchange** (`PairingConnectionCtx.java:235-274`): Serializes `PeerInfo` (fixed 8192-byte buffer: `1 byte type=ADB_RSA_PUB_KEY(0)` + `8191 bytes` zero-padded `AndroidPubkey.encodeWithName(rsaPubKey, deviceName)`), encrypts with AES-128-GCM using 12-byte little-endian counter IV (`mEncIv++`, starting at `0`), sends packet with `type=PEER_INFO(1)`, reads and decrypts daemon's `PeerInfo` (`mDecIv++`).

2. **mDNS Discovery:**
   - `libadb/src/main/java/io/github/muntashirakon/adb/android/AdbMdns.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/android/AndroidUtils.java`
   - Uses Android `NsdManager.discoverServices("_%s._tcp", PROTOCOL_DNS_SD, listener)` for three service types: `adb` (`_adb._tcp`), `adb-tls-pairing` (`_adb-tls-pairing._tcp`), and `adb-tls-connect` (`_adb-tls-connect._tcp`).
   - On `onServiceResolved` (lines 112–128): iterates all local `NetworkInterface.getNetworkInterfaces()` IP addresses to verify `serviceInfo.getHost()` belongs to the **local device**, AND checks `isPortAvailable(port)` (lines 130–137) by attempting `ServerSocket.bind(AndroidUtils.getHostIpAddress(ctx), port)` — returns `true` when `bind()` throws `IOException` (confirming a daemon is actively bound to that port).
   - `AbsAdbConnectionManager.autoConnect()` (lines 230–279) races both `_adb._tcp` and `_adb-tls-connect._tcp` simultaneously behind a `CountDownLatch(1)`.

3. **RSA Keypair & ADB Custom Binary Pubkey Format:**
   - `libadb/src/main/java/io/github/muntashirakon/adb/AndroidPubkey.java`
   - `app/src/main/java/io/github/muntashirakon/adb/testapp/AdbConnectionManager.java`
   - Encodes a 2048-bit `RSAPublicKey` into Android's 524-byte little-endian `RSAPublicKey` struct (`ANDROID_PUBKEY_ENCODED_SIZE = 12 + 2 * 256 = 524` bytes): `uint32 modulus_size_words (64)`, `uint32 n0inv = -1 / N[0] mod 2^32`, `uint8[256] modulus (LE)`, `uint8[256] rr = (2^2048)^2 mod N (LE)`, `uint32 exponent` — then Base64-encodes it and appends `" <deviceName>\0"`.
   - Legacy ADB auth signing (`adbAuthSign`, lines 89–95): raw `"RSA/ECB/NoPadding"` encryption over hardcoded PKCS#1 v1.5 SHA-1 `DigestInfo` padding + 20-byte token.
   - **Note:** The library itself (`AbsAdbConnectionManager`) delegates key generation/storage to the app subclass (`getPrivateKey()`, `getCertificate()`, `getDeviceName()`). The sample app (`app/.../AdbConnectionManager.java:71-106`) uses `android.sun.security.x509.X509CertImpl` (a separate `sun-security-android` library) to mint a 2048-bit RSA keypair and self-signed X.509 certificate; in SmoothNya, BouncyCastle's `JcaX509v3CertificateBuilder` (or `bcpkix`) should be used cleanly instead of `sun.security.*`.

4. **ADB TCP Wire Protocol & Command Execution:**
   - `libadb/src/main/java/io/github/muntashirakon/adb/AdbProtocol.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/AdbConnection.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/AdbStream.java`
   - `libadb/src/main/java/io/github/muntashirakon/adb/LocalServices.java`
   - **Packet format** (`AdbProtocol.java:205-243`): 24-byte little-endian header `{command, arg0, arg1, data_length, data_check, ~command}` + payload. Supports `A_CNXN`, `A_AUTH`, `A_STLS` (`0x534c5453`), `A_OPEN`, `A_OKAY`, `A_WRTE`, `A_CLSE`.
   - **Version/Payload scaling**: API < 24 -> `MAX_PAYLOAD_V1` (4 KiB), API 24–27 -> `MAX_PAYLOAD_V2` (256 KiB), API 28+ -> `MAX_PAYLOAD_V3` (1 MiB) and `A_VERSION_SKIP_CHECKSUM = 0x01000001`.
   - **Handshake (`AdbConnection.java:280-335`)**:
     - Client sends `A_CNXN(version, maxData, "host::\0")`.
     - On Android 11+ Wireless Debugging (`_adb-tls-connect._tcp`), `adbd` replies `A_STLS`. Client echoes `A_STLS`, upgrades the live `Socket` in-place to TLSv1.3 `SSLSocket` presenting its paired X.509 cert (`SslUtils.getSslContext`), switches `mIsTls = true`, and receives `A_CNXN`. If the device has not paired this key, TLS handshake fails with `SSLProtocolException("...protocol error...")`, which `waitForConnection()` translates into `AdbPairingRequiredException` (lines 546–551).
     - On legacy TCP ADB (`5555`), `adbd` replies `A_AUTH(ADB_AUTH_TOKEN)` -> client signs with RSA private key (`ADB_AUTH_SIGNATURE`), falling back to sending `ADB_AUTH_RSAPUBLICKEY` if rejected.
   - **Command Execution**: `openStream("shell:<cmd>")` or `openStream(LocalServices.SHELL)` (interactive `shell:`) sends `A_OPEN(localId, 0, "shell:...\0")`, waits for `A_OKAY`, then exposes `AdbStream.openInputStream()` / `openOutputStream()` backed by `A_WRTE` + `A_OKAY` flow control.

### API Versions, Permissions, Pitfalls & Reusability

- **Applicable API Versions:** Library `minSdk 1`, `targetSdk 35`; `AdbMdns` requires API 16+; TLSv1.3 without custom Conscrypt requires API 29+ (Android 10); Android Wireless Debugging pairing itself requires **API 30+ (Android 11+)**.
- **Permissions Required:** `android.permission.INTERNET`, `android.permission.ACCESS_NETWORK_STATE` (optional for Wi-Fi checks). No root, no `WRITE_SECURE_SETTINGS`, no native `adb` binary required.
- **Concrete Source-Code Pitfalls Discovered:**
  1. **Inverted Boolean Bug in `AdbConnection.Builder.connect()` (`AdbConnection.java:719, 743`)**: `if (adbConnection.connect()) { throw new IOException("Unable to establish a new connection."); }` — throws `IOException` when connection **succeeds**! Always use `AbsAdbConnectionManager` or `Builder.build()` + `conn.connect()`.
  2. **Flow-Control Violation in `AdbStream.write()` (`AdbStream.java:222-244`)**: When writing > `maxData` bytes in a single call, the loop sends back-to-back `A_WRTE` packets without waiting for intermediate `A_OKAY` acknowledgements, causing `adbd` to drop the connection (acknowledged by an inline `TODO`). Chunk writes to `<= maxData` and wait, or keep shell commands short.
  3. **Static Singleton `SslUtils.sslContext` (`SslUtils.java:26, 35-37`)**: Cached statically for the lifetime of the JVM process. Rotating/regenerating the app's RSA keypair at runtime will silently keep using the old `SSLContext` until process restart!
  4. **Hidden API Reflection (`PairingConnectionCtx.java:169-173`)**: Calls `com.android.org.conscrypt.Conscrypt.exportKeyingMaterial` via reflection; while currently allowed on Android 10–15 (`greylist`), bundling `org.conscrypt:conscrypt-android` eliminates hidden-API risk entirely (the code already auto-detects `org.conscrypt.OpenSSLProvider` first!).
  5. **Test App Cert Expiry (`app/.../AdbConnectionManager.java:82`)**: Sample sets cert validity to only 24 hours (`+ 86400000` ms) — in production, generate a long-lived self-signed cert (e.g., 10–30 years) and persist both PKCS#8 private key and X.509 cert in app-private storage (or AndroidKeyStore).
  6. **Silent `AdbMdns` `ResolveListener` contention (`AdbMdns.java:103`)**: Calling `NsdManager.resolveService()` concurrently on multiple discovered services can fail with `FAILURE_ALREADY_ACTIVE` (silently swallowed in `onResolveFailed` line 185).
- **Reusable vs Non-Reusable:**
  - **Reusable:** Entire `libadb` library via Maven/Gradle (`io.github.muntashirakon:libadb:3.1.1` or vendored/patched fork) for SmoothNya's built-in "wireless ADB self-bootstrap" (to start a local privileged server or grant `WRITE_SECURE_SETTINGS` without PC/Shizuku).
  - **Non-Reusable:** `app/.../AdbConnectionManager.java` (`android.sun.security.*` + 24h cert expiry), `AdbConnection.Builder.connect()`.

---

## 2. `tytydraco/LADB`

- **Repository URL:** `https://github.com/tytydraco/LADB`
- **Pinned Commit SHA:** `60f48029cf9d8e0bc848ca41a7bd76694d4ab796` (branch `main`, 2026-07-26, `"Update version code + allow non-matching IP"`)
- **License & GPL-3.0 Compatibility:**
  - `LICENSE` (lines 1–25) is a custom modified BSD-style license containing **Clause 3**:
    > *"3. Under no circumstances shall this project be uploaded to the Google Play Store by anyone except for the original developer."*
  - `app/src/main/jniLibs/LICENSE` is Apache-2.0 (covering the prebuilt AOSP `adb` binaries).
  - **Verdict:** **STRICTLY INCOMPATIBLE WITH GPL-3.0.** GPL-3.0 §§ 7 & 10 prohibit adding further restrictions on conveying/redistribution (an exclusive distribution-channel monopoly is non-free and violates the FSF/OSI Free Software Definition). **Zero source code from `LADB` may be copied into SmoothNya.**

### Core File Paths & Exact Technical Implementation

1. **Architecture — Prebuilt Native `adb` Binary, NOT Pure Kotlin/Java Protocol:**
   - `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86,x86_64}/libadb.so` (3.7–5.9 MiB prebuilt native `adb` executables renamed as `.so`).
   - `app/build.gradle:44-48`: Sets `packagingOptions { jniLibs { useLegacyPackaging = true } }` so PackageManager extracts `libadb.so` onto disk at `context.applicationInfo.nativeLibraryDir`, bypassing Android 10+ (API 29) W^X `execve` SELinux blocks on `app_data_file`.
   - `app/src/main/java/com/draco/ladb/utils/ADB.kt:36, 414-440`: Spawns `ProcessBuilder("${nativeLibraryDir}/libadb.so", ...)` with `HOME = context.filesDir.path` and `TMPDIR = context.cacheDir.path` (so native `adb` auto-generates and stores RSA keys at `$HOME/.android/adbkey` and `adbkey.pub`).

2. **Pairing & Connection Flow (`ADB.kt`):**
   - **Pairing (`ADB.kt:388-409`):** Runs `libadb.so pair localhost:$port`, blindly `Thread.sleep(5000)`, pipes `$pairingCode\n` into stdin via `PrintStream`, waits up to 10s, forcibly destroys it, then runs `libadb.so kill-server`.
   - **Self-granting & Workarounds (`ADB.kt:120-162, 265-267, 298-365`):**
     - Once connected to `adb shell`, automatically sends `pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS` (line 266).
     - On subsequent launches, if `WRITE_SECURE_SETTINGS` is held:
       - Disables `Settings.Global["mobile_data_always_on"] = 0` (comment notes it breaks Android's NSD/DNS resolver, lines 294–314).
       - On Android 11+, **cycles `Settings.Global["adb_wifi_enabled"]` TWICE** (`0 -> 1 -> 0 -> 1`, sleeping 3s each = 12s!) to force `adbd` to broadcast a fresh mDNS port (lines 322–365).
   - **Command Execution (`ADB.kt:219-283, 445-452`):** Starts `libadb.so start-server`, runs `libadb.so connect localhost:$adbPort`, spawns one persistent `libadb.so [-s <serial>] shell` process with stdout+stderr redirected to a temp `outputBufferFile`, and writes commands to its `outputStream`.

3. **mDNS Discovery (`DnsDiscover.kt`):**
   - `app/src/main/java/com/draco/ladb/utils/DnsDiscover.kt`
   - Calls `nsdManager.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, discoveryListener)` (line 49).
   - Handles `NsdManager.FAILURE_ALREADY_ACTIVE` by recursively re-invoking `resolveService(serviceInfo)` (lines 198–202).
   - **Stale NSD Record Heuristic (`DnsDiscover.kt:91-163`):** Parses `expirationTime: <ISO-8601>` out of `NsdServiceInfo.toString()` via regex and compares suffix numbers `(2)`, `(3)` on service names to pick the newest advertised port.

### API Versions, Permissions, Pitfalls & Reusability

- **Applicable API Versions:** `minSdk 26`, `targetSdk 36`; wireless ADB pairing requires API 30+.
- **Permissions Required:** `INTERNET`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `WRITE_SECURE_SETTINGS` (declared for post-bootstrap self-grant).
- **Pitfalls Discovered:**
  1. **License Incompatibility** with GPL-3.0 (Clause 3).
  2. **Fragile `Thread.sleep(5000)` pairing & 12-second double toggle** of `adb_wifi_enabled`.
  3. **LAN Mis-targeting Bug (`DnsDiscover.kt:176-179`)**: Latest commit `60f48029` commented out `return` when `discoveredAddress != ipAddress`, meaning it can discover and attempt to connect to a *different* Android phone on the same Wi-Fi LAN!
  4. **Binary Bloat & W^X Fragility:** Bundling 4–6 MiB per ABI of prebuilt `adb` ELF binaries requires `useLegacyPackaging = true` and breaks if Android tightens `nativeLibraryDir` subprocess execution or 16 KiB page alignment on old binaries.
  5. **Brittle `NsdServiceInfo.toString()` regex** for `expirationTime` (not part of any public API contract).
- **Reusable vs Non-Reusable:**
  - **Non-Reusable:** **ALL code** (GPL-3.0 incompatible + inferior architecture compared to `libadb-android`).
  - **Clean-Room Knowledge Only:** Be aware of `mobile_data_always_on` interfering with mDNS, and handle `NsdManager.FAILURE_ALREADY_ACTIVE` via a serialized resolve queue (NOT unbounded recursion) in SmoothNya's own mDNS wrapper.

---

## 3. `RikkaApps/Shizuku-API`

- **Repository URL:** `https://github.com/RikkaApps/Shizuku-API`
- **Pinned Commit SHA:** `5ab1d6f844ca6d24fff691bdaa3bc44c308ce1ca` (branch `master`, 2026-11-19, `"typos: correct @param types in Javadoc..."`)
- **Published Version:** `13.1.6` (`manifest.gradle`), `minSdk 24`, `compileSdk 37`, `targetSdk 37` (`settings.gradle`)
- **License & GPL-3.0 Compatibility:** `MIT` (`LICENSE`) -> **Fully GPL-3.0 compatible**.

### Core File Paths & Exact Technical Implementation

1. **Binder Delivery (`ShizukuProvider` & `Sui`):**
   - `provider/src/main/java/rikka/shizuku/ShizukuProvider.java`
   - `provider/src/main/java/moe/shizuku/api/BinderContainer.java`
   - `api/src/main/java/rikka/sui/Sui.java`
   - **Manifest Contract (`ShizukuProvider.java:35-57`, `provider/src/main/AndroidManifest.xml`):**
     - Client declares `<provider android:name="rikka.shizuku.ShizukuProvider" android:authorities="${applicationId}.shizuku" android:exported="true" android:multiprocess="false" android:permission="android.permission.INTERACT_ACROSS_USERS_FULL" />` (enforced in `attachInfo()` lines 162–166: throws `IllegalStateException` if `multiprocess == true` or `exported == false`).
     - `INTERACT_ACROSS_USERS_FULL` is held by Shell (UID 2000) and Root (UID 0) but NOT ordinary apps, preventing spoofing by untrusted apps.
     - Manifest also merges `<uses-permission android:name="moe.shizuku.manager.permission.API_V23" />` and `<meta-data android:name="moe.shizuku.client.V3_SUPPORT" android:value="true" />`.
   - **Push Delivery (Shizuku Server -> Client):** When client starts, Shizuku server calls `ContentProvider.call(METHOD_SEND_BINDER = "sendBinder", extras)` containing `BinderContainer` (`Parcelable` wrapping `IBinder`) under key `moe.shizuku.privileged.api.intent.extra.BINDER`. `handleSendBinder()` (lines 210–231) forwards to `Shizuku.onBinderReceived(container.binder, pkg)`.
   - **Multi-process Sharing (`METHOD_GET_BINDER`):** Secondary processes call `ShizukuProvider.requestBinderForNonProviderProcess(ctx)` -> calls `content://<pkg>.shizuku` with `METHOD_GET_BINDER` and registers a non-exported `BroadcastReceiver` for `moe.shizuku.api.action.BINDER_RECEIVED` (`RECEIVER_NOT_EXPORTED` on API 33+, lines 133–137).
   - **Sui (Magisk/Zygisk Root Bridge, `Sui.java:11-38`):** During `ShizukuProvider.onCreate()` (lines 172–177), automatically calls `Sui.init(pkg)` which sends raw Binder transaction `('_'<<24)|('S'<<16)|('U'<<8)|'I'` with `BRIDGE_ACTION_GET_BINDER = 2` directly to system service `"activity"` (`android.app.IActivityManager`) to retrieve the root `IShizukuService` binder without needing the Shizuku Manager app!
   - **Handshake (`Shizuku.java:81-163`):** Upon receiving `IBinder`, links a `DeathRecipient` and calls `attachApplicationV13` (tx code `18` with `Bundle` containing `SERVER_VERSION = 13` and `packageName`), falling back to `attachApplicationV11` (tx code `14`). Server calls back `IShizukuApplication.bindApplication(Bundle)` with `serverUid`, `serverVersion`, `serverPatchVersion`, `serverSeContext`, `permissionGranted`, and `shouldShowRequestPermissionRationale`, triggering `OnBinderReceivedListener`.

2. **`IShizukuService` & `IRemoteProcess` AIDL:**
   - `aidl/src/main/aidl/moe/shizuku/server/IShizukuService.aidl`
   - `aidl/src/main/aidl/moe/shizuku/server/IRemoteProcess.aidl`
   - `shared/src/main/java/rikka/shizuku/ShizukuApiConstants.java`
   - **Explicit Transaction Codes (`IShizukuService.aidl`):**
     - `BINDER_TRANSACTION_transact = 1` (handled manually in `Service.onTransact`, NOT in AIDL!)
     - `getVersion() = 2`, `getUid() = 3`, `checkPermission(perm) = 4`, `newProcess(cmd, env, dir) = 7`, `getSELinuxContext() = 8`, `getSystemProperty = 9`, `setSystemProperty = 10`, `addUserService = 11`, `removeUserService = 12`, `requestPermission = 14`, `checkSelfPermission = 15`, `shouldShowRequestPermissionRationale = 16`, `attachApplication = 17` (AIDL slot `17` -> `FIRST_CALL_TRANSACTION + 17 = 18`!).
   - **`IRemoteProcess` (`api/.../ShizukuRemoteProcess.java`, `server-shared/.../RemoteProcessHolder.java`):**
     - Server executes `Runtime.getRuntime().exec(cmd, env, dir)` (`Service.java:314`), wraps stdin/stdout/stderr streams into `ParcelFileDescriptor` pipes (`ParcelFileDescriptorUtil.pipeTo/pipeFrom`), and links `DeathRecipient` to client's `IShizukuApplication` token so the child process is auto-destroyed if the client crashes (`RemoteProcessHolder.java:25-41`).
     - **CRITICAL FINDING (`Shizuku.java:491`):** `Shizuku.newProcess()` is marked **`private`** and `@deprecated` (scheduled for removal in API 14)! Official replacements are `ShizukuBinderWrapper` (for system-service Binder IPC) and `Shizuku.bindUserService()` (for privileged multi-step / shell / native code).

3. **`ShizukuBinderWrapper` & `transactRemote`:**
   - `api/src/main/java/rikka/shizuku/ShizukuBinderWrapper.java`
   - `api/src/main/java/rikka/shizuku/Shizuku.java:469-475`
   - `api/src/main/java/rikka/shizuku/SystemServiceHelper.java`
   - `server-shared/src/main/java/rikka/shizuku/server/Service.java:136-168, 327-332`
   - **Exact Wire Format:**
     1. Client obtains a system service `IBinder` via `SystemServiceHelper.getSystemService("display")` (reflects `android.os.ServiceManager.getService`), wraps it in `new ShizukuBinderWrapper(binder)`, and passes to `IDisplayManager.Stub.asInterface(...)` or `IGameManagerService.Stub.asInterface(...)`.
     2. On `transact(code, data, reply, flags)` (`ShizukuBinderWrapper.java:30-50`): constructs `newData` containing:
        - `writeInterfaceToken("moe.shizuku.server.IShizukuService")`
        - `writeStrongBinder(original)` (target system service handle)
        - `writeInt(code)` (target AIDL transaction code)
        - *(if Shizuku v13+)* `writeInt(flags)` (target flags; outer transact uses `flags = 0`)
        - `appendFrom(data, 0, data.dataSize())` (original serialized arguments + target interface token)
     3. Sends via `Shizuku.transactRemote(newData, reply, 0)` -> `IShizukuService.transact(BINDER_TRANSACTION_transact = 1, ...)`.
     4. Server (`Service.java:136-168`): enforces `clientRecord.allowed`, unpacks `targetBinder`, `targetCode`, `targetFlags`, copies remaining bytes into `newData`, executes:
        ```java
        long id = Binder.clearCallingIdentity();
        targetBinder.transact(targetCode, newData, reply, targetFlags);
        Binder.restoreCallingIdentity(id);
        ```
        Because `Binder.clearCallingIdentity()` switches the Binder calling UID/PID to the Shizuku server process (UID `2000` `u:r:shell:s0` or UID `0` root), `system_server` evaluates all permission checks against Shell/Root!

4. **`UserService` (Privileged `app_process` Worker):**
   - `server-shared/src/main/java/rikka/shizuku/server/UserServiceManager.java`
   - `server-shared/src/main/java/rikka/shizuku/server/UserService.java`
   - Server validates caller owns `componentName.getPackageName()` (`ensureCallingPackageForUserService`, lines 49–60), spawns a separate `app_process` running as UID 2000 or UID 0, loads the app's APK classes via `ActivityThread.systemMain().getSystemContext().createPackageContextAsUser(pkg, CONTEXT_INCLUDE_CODE | CONTEXT_IGNORE_SECURITY, userHandle)` (`UserService.java:50-59`), instantiates the user's `IBinder` service class, and returns it via `attachUserService`.
   - **Bonus:** Zero hidden-API restrictions inside the `UserService` process, and you can execute `Runtime.exec` or call hidden Binder/native APIs directly inside it without touching deprecated `Shizuku.newProcess()`!

### API Versions, Permissions, Pitfalls & Reusability

- **Applicable API Versions:** `minSdk 24` (Android 7.0), `targetSdk 37`. Works on Android 11+ via Wireless Debugging or Root/Sui.
- **Permissions:** App declares `moe.shizuku.manager.permission.API_V23` (auto-merged by `:provider`), requests runtime grant via `Shizuku.requestPermission(code)`. Server runs as UID 2000 (`shell`, `u:r:shell:s0`) or UID 0 (`root`).
- **Known Pitfalls:**
  1. `Shizuku.newProcess()` is `private` — do NOT rely on reflection to call it; use `ShizukuBinderWrapper` (fastest, zero fork overhead) or a lightweight `UserService` (for shell commands / complex logic).
  2. `ShizukuBinderWrapper` fails for system APIs that validate `callingPackage` against `Binder.getCallingUid()` unless you pass `"com.android.shell"` (when `getUid() == 2000`) or `"android"`/`"root"` (when `getUid() == 0`) as the package name parameter!
  3. `UserService` is NOT a real Android app process (`Context.registerReceiver`, `getContentResolver()` often fail or require `ActivityThread` workarounds); keep it stateless/IPC-focused and implement transaction `16777115` (`destroy()` = `16777114` in AIDL) calling `System.exit(0)` so `unbindUserService(..., remove=true)` actually terminates it (`Shizuku.java:703-707`).
  4. `SystemServiceHelper.getSystemService()` caches `IBinder` statically without `DeathRecipient` — fine for `system_server` services, risky for restartable native services unless checked with `isBinderAlive()`.
- **Reusable vs Non-Reusable:**
  - **Reusable:** `dev.rikka.shizuku:api` + `dev.rikka.shizuku:provider` (Maven dependencies) — ideal primary privileged backend for SmoothNya.
  - **Non-Reusable:** Deprecated `Shizuku.newProcess()`, `SystemServiceHelper.obtainParcel()` (throws `UnsupportedOperationException`).

---

## 4. `iamr0s/Dhizuku` (+ Companion `iamr0s/Dhizuku-API`)

- **Repository URLs:**
  - Server App: `https://github.com/iamr0s/Dhizuku` @ `9aa183f55391b94dee23b97734d8ec4b5a53069c` (branch `main`, 2026-12-06, `"Synchronized the translation (#369)"`)
  - API & Server-API Library: `https://github.com/iamr0s/Dhizuku-API` @ `b071b44916982bbd4afe2464478d60204b5d3e1b` (branch `main`, 2026-12-02, `Dhizuku-SERVER_API:0.3.0`)
- **License & GPL-3.0 Compatibility:**
  - `Dhizuku`: `GPL-3.0-or-later` (`LICENSE:634-648`).
  - `Dhizuku-API`: `MIT` (`Dhizuku-API/LICENSE`).
  - **Verdict:** **Fully GPL-3.0 compatible**.

### Core File Paths & Exact Technical Implementation

1. **Binder Delivery & `IDhizuku` Interface:**
   - `Dhizuku/app/src/main/java/com/rosan/dhizuku/server/MyDhizukuProvider.kt` -> extends `Dhizuku-API/.../server_api/DhizukuProvider.java`
   - `Dhizuku/app/src/main/java/com/rosan/dhizuku/server/MyDhizukuService.kt` -> extends `Dhizuku-API/.../server_api/DhizukuService.java`
   - `Dhizuku-API/dhizuku-api/src/main/aidl/com/rosan/dhizuku/aidl/IDhizuku.aidl`
   - `Dhizuku-API/dhizuku-api/src/main/java/com/rosan/dhizuku/api/Dhizuku.java` & `DhizukuBinderWrapper.java`
   - **Discovery & Handshake (`Dhizuku.java:52-138`):** Client queries `DevicePolicyManager.getActiveAdmins()` to find whichever package is currently `isDeviceOwnerApp()` (or `isProfileOwnerApp()`), builds URI `content://<ownerPkg>.dhizuku_server.provider` (also `.server.provider`), and calls `ContentResolver.call(uri, "client", null, extras)` passing `IDhizukuClient` binder. `DhizukuProvider.call()` creates a per-`(uid:pid)` `MyDhizukuService` instance, links `DeathRecipient`, and returns `IDhizuku` binder in the reply `Bundle`.
   - **`IDhizuku.aidl` Methods:**
     - `getVersionCode() = 0`, `getVersionName() = 1`, `isPermissionGranted() = 2`
     - Manual `TRANSACT_CODE_REMOTE_BINDER = 10` (`DhizukuService.java:131-145`): identical proxy pattern to Shizuku (`writeStrongBinder`, `remoteCode`, `remoteFlags`, payload) dispatched through `DhizukuProcess.get().remoteTransact(...)`.
     - `remoteProcess(cmd, env, dir) = 11`, `bindUserService = 12`, `unbindUserService = 13`, `unbindUserServiceByConnection = 14` (loads client's service class inside Dhizuku's process/app_process with Dhizuku's `Context`!), `getDelegatedScopes = 15`, `setDelegatedScopes = 16`, `addLockTaskModeListener = 17`, `removeLockTaskModeListener = 18`.
   - **Server-Side Security Enforcement (`MyDhizukuService.kt:45-142`):**
     - `checkCallingPermission()`: checks `settingsRepo.isDhizukuEnabled`, queries Room DB `appRepo.findByUID(callingUid)`, verifies `allowApi && !blocked`, AND verifies **APK signing certificate match** (`packageInfo.signature == entity.signature`)!
     - **Anti-Hijack Ownership Guard (`MyDhizukuService.kt:45-84, 113-120`):** Intercepts `android.app.admin.IDevicePolicyManager` transactions matching `TRANSACTION_transferOwnership`, `clearDeviceOwner`, `clearDeviceOwnerApp`, `clearProfileOwner`, `setDeviceOwner`, `setProfileOwner` and silently blocks them (posting a Toast + Notification) unless the user explicitly toggled `isAllowOwnershipChanges`!
   - **Activation Mechanism (`ActivateViewModel.kt:178-267`):** Besides `adb shell dpm set-device-owner com.rosan.dhizuku/.server.DhizukuDAReceiver`, Dhizuku can self-activate via Shizuku on Android 12+ (`Build.VERSION_CODES.S`) by temporarily flipping `Settings.Secure.user_setup_complete` `1 -> 0`, calling hidden `DevicePolicyManager.forceUpdateUserSetupComplete(userId)` + `setActiveAdmin` + `setDeviceOwner`, and restoring `user_setup_complete = 1`.

2. **EXACT Device Owner Permissions vs Shell (UID 2000) & Root (UID 0):**
   - **Crucial Architectural Fact:** Dhizuku runs as an **unprivileged regular app UID (`u0_aXXX`, SELinux `untrusted_app`)** whose *only* elevated capability is being registered as the active `DeviceOwner` (or `ProfileOwner`) in `DevicePolicyManagerService`. Therefore, `Dhizuku.remoteTransact()`, `Dhizuku.newProcess()`, and Dhizuku `UserService` execute as Dhizuku's app UID — **NOT UID 2000 (Shell) and NOT UID 0 (Root)!**
   - Verified directly against **AOSP `frameworks/base/services/devicepolicy/java/com/android/server/devicepolicy/DevicePolicyManagerService.java` (lines 702–755, 15022–15093, 16772–16860)**:

| Capability / API | Dhizuku (Device Owner, `u0_aXXX`) | Shizuku / ADB (Shell, UID `2000`) | Root / Sui (UID `0`) | AOSP Source Proof |
|---|---|---|---|---|
| `Settings.System`: `peak_refresh_rate`, `min_refresh_rate`, OEM refresh keys | **NO** (`SecurityException`) — `SYSTEM_SETTINGS_ALLOWLIST` allows **ONLY 3 keys**: `screen_brightness`, `screen_brightness_mode`, `screen_off_timeout` | **YES** (`WRITE_SETTINGS` + `WRITE_SECURE_SETTINGS`) | **YES** | `DevicePolicyManagerService.java:745-748, 15080-15083`; `packages/Shell/AndroidManifest.xml:149-150` |
| `Settings.Secure`: `match_content_frame_rate` | **NO** — `SECURE_SETTINGS_DEVICEOWNER_ALLOWLIST` allows **ONLY 4 keys**: `default_input_method`, `skip_first_use_hints`, `install_non_market_apps`, `location_mode` | **YES** (`WRITE_SECURE_SETTINGS`) | **YES** | `DevicePolicyManagerService.java:716-724, 15274` |
| `Settings.Global`: `adb_enabled`, `adb_wifi_enabled` | **YES** (included in 11-key `GLOBAL_SETTINGS_ALLOWLIST`!) | **YES** | **YES** | `DevicePolicyManagerService.java:725-736, 15047-15051` |
| `cmd game set` / `IGameManagerService` (`MANAGE_GAME_MODE`) | **NO** | **YES** | **YES** | `GameManagerService.java:1725`; `Shell/AndroidManifest.xml:652` |
| `wm size` / `wm density` (`IWindowManager.setForcedDisplay*`) | **NO** (`WRITE_SECURE_SETTINGS` required) | **YES** | **YES** | `IWindowManager.aidl:127-138` |
| `DisplayManager.setShouldAlwaysRespectAppRequestedMode` (`OVERRIDE_DISPLAY_MODE_REQUESTS`) | **NO** | **YES** | **YES** | `DisplayManagerService.java:5207`; `Shell/AndroidManifest.xml:540` |
| `SurfaceComposerAIDL` (`ACCESS_SURFACE_FLINGER`) | **NO** | **YES** (subject to SELinux) | **YES** | `SurfaceFlinger.cpp:5080`; `Shell/AndroidManifest.xml:198` |
| `SurfaceFlinger` Backdoors `1034/1035/1036/1039` (`HARDWARE_TEST`) | **NO** | **NO** (on stock AOSP!) | **YES** | `SurfaceFlinger.cpp:6384-6389`; absent from `Shell/AndroidManifest.xml` |
| Grant runtime (`DANGEROUS`) permissions silently (`dpm.setPermissionGrantState`) | **YES** (except sensor perms on newer Android if restricted) | **YES** (`pm grant`) | **YES** | `DevicePolicyManagerService.java:16772-16860` |
| Grant `signature\|privileged` / `development` permissions (e.g. `WRITE_SECURE_SETTINGS`) | **NO** | **YES** (`development` perms like `WRITE_SECURE_SETTINGS` via `pm grant`) | **YES** | `DhizukuState.kt:55` (filters `PROTECTION_DANGEROUS` only) |
| Silent app hide/suspend/install/uninstall, LockTask/Kiosk, `DELEGATION_*` scopes | **YES** (Device Owner core domain) | **YES** (mostly via `pm`) | **YES** | `IDhizuku.aidl:26-32`; `DevicePolicyManager.java` |
| Capture screen (`CAPTURE_VIDEO_OUTPUT` / `CAPTURE_SECURE_VIDEO_OUTPUT`) | **NO** (must use `MediaProjection` consent) | `CAPTURE_VIDEO_OUTPUT`: **YES**; `CAPTURE_SECURE_VIDEO_OUTPUT`: **NO** | **YES** (kernel/SF) | `DisplayManagerService.java:1866-1883`; `Shell/AndroidManifest.xml:199` |

### API Versions, Permissions, Pitfalls & Reusability

- **Applicable API Versions:** `Dhizuku` app `minSdk 23`, `targetSdk 37`; `setDelegatedScopes` requires API 26+; `transferOwnership` requires API 28+.
- **Known Pitfalls:**
  1. **Zero display/refresh-rate power:** Device Owner CANNOT set `peak_refresh_rate`, `min_refresh_rate`, `match_content_frame_rate`, `wm size`/`density`, `cmd game`, or call SurfaceFlinger!
  2. **Provisioning friction & side effects:** Setting a Device Owner normally requires removing all user accounts (or Shizuku `user_setup_complete=0` trick), displays persistent *"This device belongs to your organization"* lockscreen/QS banners, and blocks work profiles / multi-user features on some OEMs (including ColorOS!).
  3. **Process freeze caveat (`Dhizuku.java:148`):** Comment notes `pingBinder()` on a frozen Dhizuku server process gets it killed by Android's cached-app freezer, so `Dhizuku` checks `isBinderAlive()` instead.
- **Reusable vs Non-Reusable:**
  - **Non-Reusable for SmoothNya Core:** Do **NOT** adopt Dhizuku as a refresh-rate or game-mode backend — it fundamentally lacks every required permission.
  - **Niche Optional Use Only:** At most, if a user *already* runs Dhizuku, `dpm.setGlobalSetting(admin, Settings.Global.ADB_WIFI_ENABLED, "1")` could theoretically enable Wireless Debugging without `WRITE_SECURE_SETTINGS` to bootstrap `libadb-android` (low ROI given provisioning friction).

---

## 5. AOSP `platform/frameworks/base`

- **Repository URL:** `https://android.googlesource.com/platform/frameworks/base/`
- **Pinned Commit SHA:** `1cdfff555f4a21f71ccc978290e2e212e2f8b168` (branch `main`, 2025-03-26, `"Merge \"Remove Redundant Variable for getStatusBarHeightForRotation\" into main"`)
- **License & GPL-3.0 Compatibility:** `Apache-2.0` (`MODULE_LICENSE_APACHE2`, `NOTICE`) -> **Compatible with GPL-3.0** (one-way: Apache-2.0 code may be incorporated into a GPL-3.0 project; retain Apache-2.0 copyright & `NOTICE` notices).

### 5.1 `DisplayModeDirector`, `Vote`, `VoteSummary` (`services/core/java/com/android/server/display/mode/`)

- **Core Files:**
  - `services/core/java/com/android/server/display/mode/Vote.java`
  - `services/core/java/com/android/server/display/mode/VoteSummary.java`
  - `services/core/java/com/android/server/display/mode/DisplayModeDirector.java`
- **23-Tier Priority Ladder (`Vote.java:33-146`):**
  - `0` `PRIORITY_DEFAULT_RENDER_FRAME_RATE` -> `[0, defaultRefreshRate]`
  - `1` `PRIORITY_FLICKER_REFRESH_RATE` (brightness blocking zone)
  - `2` `PRIORITY_HIGH_BRIGHTNESS_MODE`
  - **`3` `PRIORITY_USER_SETTING_MIN_RENDER_FRAME_RATE`** -> `[minRefreshRate, +∞]`
  - `4` `PRIORITY_USER_SETTING_DISPLAY_PREFERRED_SIZE`
  - **`5` `PRIORITY_APP_REQUEST_RENDER_FRAME_RATE_RANGE`** (`LayoutParams.preferredMin/MaxRefreshRate`)
  - **`6` `PRIORITY_APP_REQUEST_BASE_MODE_REFRESH_RATE`** (`preferredRefreshRate` / `preferredDisplayModeId` / `config_highRefreshRateBlacklist`)
  - `7` `PRIORITY_APP_REQUEST_SIZE`
  - **`8` `PRIORITY_USER_SETTING_PEAK_REFRESH_RATE`** -> physical `[0, max(min, peak)]` (when `mPeakRefreshRatePhysicalLimitEnabled`)
  - **`9` `PRIORITY_USER_SETTING_PEAK_RENDER_FRAME_RATE`** -> render `[0, max(min, peak)]`
  - `10–11` `PRIORITY_SYNCHRONIZED_*` (60Hz sync with external display), `12` `PRIORITY_LIMIT_MODE`, `13` `PRIORITY_AUTH_OPTIMIZER_RENDER_FRAME_RATE`, `14–15` `PRIORITY_LAYOUT_LIMITED_*`, `16` `PRIORITY_SYSTEM_REQUESTED_MODES`
  - **`17–18` `PRIORITY_LOW_POWER_MODE_MODES` / `RENDER_RATE`** -> `[0, 60]` when `Settings.Global.LOW_POWER_MODE != 0`
  - `19` `PRIORITY_FLICKER_REFRESH_RATE_SWITCH`
  - **`20` `PRIORITY_SKIN_TEMPERATURE`** -> `[0, 60]` at thermal `CRITICAL`
  - **`21` `PRIORITY_PROXIMITY`**, **`22` `PRIORITY_UDFPS`** (fingerprint sensor lock)
- **Settings Mapping (`DisplayModeDirector.java:968-1283`):**
  - Observes `Settings.System.PEAK_REFRESH_RATE`, `Settings.System.MIN_REFRESH_RATE`, `Settings.Global.LOW_POWER_MODE`, `Settings.Secure.MATCH_CONTENT_FRAME_RATE`.
  - **Special values (`DisplayModeDirector.java:1187-1239`):**
    - `Float.POSITIVE_INFINITY` (`"Infinity"`) in `min_refresh_rate` or `peak_refresh_rate` dynamically resolves to `getMaxRefreshRateLocked(displayId)`.
    - `peak_refresh_rate == 0f` clears both peak votes (`null`), falling back to `defaultRefreshRate`.
    - External displays are **explicitly skipped** (`if (mDisplayObserver.isExternalDisplayLocked(displayId)) return;`, line 1209).
  - **`match_content_frame_rate` (`DisplayModeDirector.java:401-420, 1274-1283`; `DisplayManager.java:553-576`):**
    - `0` = `SWITCHING_TYPE_NONE` (`MATCH_CONTENT_FRAMERATE_NEVER`): forces `disableModeSwitching(baseFps)` + `disableRenderRateSwitching(baseFps)` on BOTH `primarySummary` AND `appRequestSummary` — locking physical and render rates to `baseMode.getRefreshRate()`.
    - `1` = `SWITCHING_TYPE_WITHIN_GROUPS` (seamless only)
    - `2` = `SWITCHING_TYPE_ACROSS_AND_WITHIN_GROUPS` (`allowGroupSwitching = true`)
    - `3` = `SWITCHING_TYPE_RENDER_FRAME_RATE_ONLY` (physical locked, render divisors allowed)
- **CRITICAL Architectural Pitfall (Why `min_refresh_rate=120` Alone Fails to Lock Apps!):**
  - In `getDesiredDisplayModeSpecs()` (`DisplayModeDirector.java:344-370`), votes are folded from `MAX_PRIORITY (22)` down to `lowestConsideredPriority (0)`. If the intersection of votes produces an empty mode list, `lowestConsideredPriority++` drops the lowest-priority votes one by one!
  - Because `PRIORITY_USER_SETTING_MIN_RENDER_FRAME_RATE (3)` is **BELOW** `PRIORITY_APP_REQUEST_* (5–7)`, `LOW_POWER_MODE (18)`, and `SKIN_TEMPERATURE (20)`, ANY app that requests 60Hz via `WindowManager.LayoutParams.preferredDisplayModeId` or `preferredMaxRefreshRate = 60` (or any app on `config_highRefreshRateBlacklist`) **conflicts with priority 3 and causes `min_refresh_rate` to be dropped**, while `peak_refresh_rate = 120` (`[0, 120]`) still permits 60Hz!
  - Additionally, `VoteSummary.isRenderRateAchievable()` (lines 308–322) allows a 120Hz physical panel to satisfy `[50, 70]` render rate via integer divisor (`120 / 2 = 60Hz`) when `mSupportsFrameRateOverride` is true.
  - Note: `DisplayManagerService.setShouldAlwaysRespectAppRequestedMode(boolean)` requires `OVERRIDE_DISPLAY_MODE_REQUESTS` (held by Shell), while `setRefreshRateSwitchingType(int)` requires `MODIFY_REFRESH_RATE_SWITCHING_TYPE` (not in Shell manifest; use `settings put secure match_content_frame_rate` instead!).

### 5.2 `Display.java` & `Surface.java` (`core/java/android/view/`)

- **`Display.java` (`1270–1367`, `2464–2514`):**
  - `getSupportedModes()` returns `appsSupportedModes` (may include synthetic ARR modes where `Mode.isSynthetic() == true`); hidden `getSystemSupportedModes()` returns physical `supportedModes`.
  - `Mode.getRefreshRate()` returns `mPeakRefreshRate`; hidden `@TestApi Mode.getVsyncRate()` returns hardware VSync rate (e.g., 240Hz TE for 120Hz VRR panel); `Mode.getAlternativeRefreshRates()` (API 31+) returns seamless switch targets in the same mode group.
  - Android 15/16 ARR APIs (`@FlaggedApi`): `Display.hasArrSupport()`, `Display.getSuggestedFrameRate(FRAME_RATE_CATEGORY_NORMAL | HIGH)`.
- **`Surface.java` (`207–295`, `1120–1330`):**
  - `setFrameRate(float frameRate, int compatibility, int changeFrameRateStrategy)` (API 30+; 3-arg overload API 31+): calls `nativeSetFrameRate(mNativeObject, ...)`. Passing `0f` (or `clearFrameRate()`, API 34+) clears the vote.
  - **Compatibility constants:**
    - `FRAME_RATE_COMPATIBILITY_DEFAULT = 0` (API 30+; games/general — in Android 16/Baklava javadoc explicitly recommended for games)
    - `FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1` (API 30+; video with fixed cadence; maps to `ExplicitExactOrMultiple`)
    - `FRAME_RATE_COMPATIBILITY_GTE = 2` (Android 16 `@FlaggedApi FLAG_ARR_SETFRAMERATE_GTE_ENUM`; UI/scrolling >= rate)
    - Hidden platform-only: `EXACT = 100` (HRR denylist), `NO_VOTE = 101`, `MIN = 102`.
  - **Change strategies:** `CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS = 0`, `CHANGE_FRAME_RATE_ALWAYS = 1`.
  - **New `FrameRateParams` (`Surface.java:1123-1243`, `@FlaggedApi FLAG_ARR_SETFRAMERATE_API`):** Builder for `desiredMinRate`, `desiredMaxRate`, `fixedSourceRate`, `changeFrameRateStrategy` (note `TODO(b/362798998)`: currently falls back to mapping into `nativeSetFrameRate` single rate).
  - **Key Limitation:** `Surface.setFrameRate()` ONLY affects surfaces presented to SurfaceFlinger (no effect on `MediaCodec` or offscreen surfaces) and **only governs the calling app's own Surface** — SmoothNya cannot call `setFrameRate()` directly on another app's `Surface`, though an invisible/1x1 overlay window or focused overlay can influence SurfaceFlinger's `RefreshRateSelector` (with weight proportional to screen area — see Section 6.1!).

### 5.3 `GameManagerService` & `GameManagerShellCommand` (`services/core/java/com/android/server/app/`)

- **Core Files:**
  - `services/core/java/com/android/server/app/GameManagerService.java`
  - `services/core/java/com/android/server/app/GameManagerShellCommand.java`
- **Command & Internals (`cmd game`):**
  - `cmd game set [--mode <1|2|3|4>] [--user <uid>] [--downscale <0.3..0.9|disable>] [--fps <int>] <pkg>` -> invokes `GameManagerService.setGameModeConfigOverride(pkg, userId, gameMode, fpsStr, downscaleRatio)` (default `gameMode = GAME_MODE_CUSTOM (4)`, `GameManagerShellCommand.java:240, 306`).
  - `cmd game mode [--user <uid>] [standard|performance|battery|custom] <pkg>` -> `IGameManagerService.setGameMode(...)`.
  - `cmd game reset [--mode performance|battery] <pkg>` -> `resetGameModeConfigOverride(...)`.
  - **Permission Required:** `android.permission.MANAGE_GAME_MODE` (`GameManagerService.java:1056, 1169, 1725, 1795`) — **held by Shell (UID 2000)** (`packages/Shell/AndroidManifest.xml:652`), so works via ADB or Shizuku `ShizukuBinderWrapper` on `Context.GAME_SERVICE` (`"game"`).
  - **How `--fps` works (`GameManagerService.java:1678-1693, 2234-2235, 2287`):** Calls JNI `nativeSetGameModeFrameRateOverride(uid, fps)` -> SurfaceFlinger `Scheduler::setGameModeFrameRateForUid(uid, fps)`! Passing `0` resets/clears the override. Note `ro.surface_flinger.game_default_frame_rate_override` (default `60`, line 1588) sets the default game cap when `game_default_frame_rate` flag is enabled!
  - **How `--downscale` works (`GameManagerService.java:1704-1705, 1778-1780`):** Stores scaling factor in `GameManagerSettings` (`GameModeConfiguration`), read dynamically on **game restart** by `CompatModePackages.getCompatScale()` (Surface/Window buffer downscaling). Valid ratios in CLI help: `0.3, 0.35, 0.4, 0.45, 0.5, 0.55, 0.6, 0.65, 0.7, 0.75, 0.8, 0.85, 0.9` or `disable` (`-1`).
- **Known Pitfalls:**
  1. **Hard `CATEGORY_GAME` Gate (`GameManagerShellCommand.java:100-115`):** `applicationInfo.category == ApplicationInfo.CATEGORY_GAME` (`android:appCategory="game"` in manifest) is strictly enforced by `cmd game`. Non-game apps (or games missing `appCategory="game"`) are rejected!
  2. **Requires App Restart for `--downscale`:** Downscale ratio is read at process launch (`CompatModePackages`); it does not hot-resize an already-running game process.
  3. **Game Opt-Out (`willGamePerformOptimizations`, line 1701):** If a game declares in its manifest game-mode XML that it handles optimizations itself for a given mode (e.g., `PERFORMANCE` or `BATTERY`), `updateInterventions()` calls `resetFps()` and skips FPS override — using `GAME_MODE_CUSTOM (4)` via `cmd game set` avoids this.
  4. **API Version:** Game Mode API introduced in **API 31 (Android 12)**; `GAME_MODE_CUSTOM` and `cmd game set --downscale --fps` stabilized in **API 33+ (Android 13+)**.

### 5.4 `WindowManagerShellCommand` (`services/core/java/com/android/server/wm/`)

- **Core Files:**
  - `services/core/java/com/android/server/wm/WindowManagerShellCommand.java`
  - `services/core/java/com/android/server/wm/WindowManagerService.java` (`6035–6245`)
  - `core/java/android/view/IWindowManager.aidl` (`127–139`)
- **Implementation:**
  - `wm size [reset|<W>x<H>|<W>pxx<H>px|<W>dpx<H>dp] [-d <displayId>]` (`lines 214–249, 438–453`): Calls `IWindowManager.setForcedDisplaySize(displayId, w, h)` / `clearForcedDisplaySize(displayId)`.
  - `wm density [reset|<DENSITY>] [-d <displayId> | -u <uniqueId>]` (`lines 300–351`): Enforces `density >= 72` (line 337); calls `IWindowManager.setForcedDisplayDensityForUser(displayId, density, UserHandle.USER_CURRENT)` / `clearForcedDisplayDensityForUser(...)`.
  - Other useful subcommands: `wm scaling [auto|off]` (`setForcedDisplayScalingMode`), `wm user-rotation [free|lock [0..3]]`, `wm fixed-to-user-rotation [enabled|disabled|default|enabled_if_no_auto_rotation]`, `wm disable-blur [0|1]`.
- **Permissions (`IWindowManager.aidl:127-138`):** `@EnforcePermission("WRITE_SECURE_SETTINGS")` on all four size/density methods!
  - **Key Insight for SmoothNya:** Because `setForcedDisplaySize` / `setForcedDisplayDensityForUser` ONLY require `WRITE_SECURE_SETTINGS` (NOT root and NOT `cmd window` shell spawn!), SmoothNya can invoke `IWindowManager` directly via `ShizukuBinderWrapper` **OR even directly from its own process once granted `WRITE_SECURE_SETTINGS`** (via `pm grant`) using hidden-API bypass!
- **Pitfalls:** Persists across reboots (`display_settings.xml`) — if an app crashes without restoring, the user's screen stays scaled/distorted! Always implement a watchdog / auto-revert timer and safe bounds checks (`>= 72` dpi, aspect ratio preservation).

### 5.5 `MediaProjection` Single-App Capture (API 34+) & `FLAG_SECURE` Enforcement

- **Core Files:**
  - `media/java/android/media/projection/MediaProjection.java`
  - `media/java/android/media/projection/MediaProjectionConfig.java`
  - `media/java/android/media/projection/MediaProjectionManager.java`
  - `services/core/java/com/android/server/media/projection/MediaProjectionManagerService.java`
  - `services/core/java/com/android/server/wm/ContentRecordingController.java`
  - `services/core/java/com/android/server/display/DisplayManagerService.java`
  - `services/core/java/com/android/server/display/VirtualDisplayAdapter.java`
- **API 34+ (Android 14+) Single-App Capture & Hardened Lifecycle:**
  1. **Consent Customization (`MediaProjectionConfig.java:55-125`):**
     - `createConfigForUserChoice()` (`CAPTURE_REGION_USER_CHOICE = 0`, default): consent dialog lets user choose either *"A single app"* or *"Entire screen"*.
     - `createConfigForDefaultDisplay()` (`CAPTURE_REGION_FIXED_DISPLAY = 1`): locks consent dialog to `DEFAULT_DISPLAY` (note compat override `OVERRIDE_DISABLE_MEDIA_PROJECTION_SINGLE_APP_OPTION = 316897322L` in `MediaProjectionManager.java:90`).
  2. **Task-Level Recording (`MediaProjectionManagerService.java:587-594`, `ContentRecordingController.java:77-137`):** When user selects a single app (`RECORD_CONTENT_TASK`), server builds `ContentRecordingSession.createTaskSession(taskWindowContainerToken, mTaskId)` and attaches it to the `VirtualDisplay`'s `DisplayContent` (only one `ContentRecordingSession` is allowed system-wide; a new one pauses/takes over any existing one).
  3. **Mandatory Callback & Dynamic Resize/Visibility (`MediaProjection.java:70-71, 245-253, 402-430`):**
     - For `targetSdk >= 34` (`MEDIA_PROJECTION_REQUIRES_CALLBACK`), calling `createVirtualDisplay()` without first calling `registerCallback()` throws **`IllegalStateException`**!
     - `Callback.onCapturedContentResize(w, h)` and `Callback.onCapturedContentVisibilityChanged(isVisible)` notify the host when the single-app task resizes (e.g., split-screen/rotation) or is obscured, requiring `virtualDisplay.resize(...)` + updating output `Surface` to avoid letterboxing.
  4. **Single-Use Consent & FGS Order (`MediaProjectionManager.java:238-247`, `MediaProjectionManagerService.java:1137-1153`):**
     - `targetSdk >= 34` MUST obtain user consent **first**, then start a foreground service with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` **before** calling `getMediaProjection()` (which internally invokes `mImpl.start()`, throwing `SecurityException` if `hasRunningForegroundService(uid, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` is false).
     - Re-using the same consent token for a second `getMediaProjection()` or second `createVirtualDisplay()` throws `SecurityException` on `targetSdk >= 34`.
- **`FLAG_SECURE` Hard Enforcement (Exact AOSP Source Proof):**
  1. `MediaProjectionManagerService.java:1092-1094`:
     ```java
     @Override // Binder call
     public boolean canProjectSecureVideo() {
         return false;
     }
     ```
     **Hardcoded `false` for ALL `MediaProjection` tokens!**
  2. `DisplayManagerService.java:1876-1883`:
     ```java
     if (callingUid != Process.SYSTEM_UID && (flags & VIRTUAL_DISPLAY_FLAG_SECURE) != 0) {
         if (!canProjectSecureVideo(projection)
                 && !hasSecureVideoOutputPermission("createVirtualDisplayInternal")) {
             throw new SecurityException("Requires CAPTURE_SECURE_VIDEO_OUTPUT ...");
         }
     }
     ```
  3. `VirtualDisplayAdapter.java:179-182, 572-573`: Only sets `DisplayDeviceInfo.FLAG_SECURE` and passes `secure = true` to `SurfaceControl.createDisplay()` if `VIRTUAL_DISPLAY_FLAG_SECURE` survived the `DisplayManagerService` gate.
  4. **Result:** Neither normal apps (via `MediaProjection`) nor Shell/Shizuku (UID 2000 — holds `CAPTURE_VIDEO_OUTPUT`, NOT `CAPTURE_SECURE_VIDEO_OUTPUT`) can create a secure mirroring `VirtualDisplay`. Any `WindowManager.LayoutParams.FLAG_SECURE` surface is redacted (black frames) by SurfaceFlinger during mirroring!
  5. **Pitfall for Frame-Interpolation / Capture Architectures:** If SmoothNya ever explores screen-capture pipelines, `MediaProjection` cannot capture DRM/`FLAG_SECURE` windows, shows an unavoidable per-session consent dialog on Android 14+, and locks out concurrent screen recorders (`ContentRecordingController` allows only 1 active session globally).

---

## 6. AOSP `platform/frameworks/native`

- **Repository URL:** `https://android.googlesource.com/platform/frameworks/native/`
- **Pinned Commit SHA:** `4f463a6b1de9198963dc6aff74154a504ba3f8f6` (branch `main`, 2025-03-25, `"Merge \"Add capability to send tls server port\" into main"`)
- **License & GPL-3.0 Compatibility:** `Apache-2.0` (`MODULE_LICENSE_APACHE2`, `NOTICE`) -> **Compatible with GPL-3.0**.

### 6.1 SurfaceFlinger Scheduler: Refresh-Rate Voting, VRR / ARR, FrameRateOverrides & Backdoors

- **Core Files:**
  - `services/surfaceflinger/Scheduler/RefreshRateSelector.h` & `RefreshRateSelector.cpp`
  - `services/surfaceflinger/Scheduler/Scheduler.h` & `Scheduler.cpp`
  - `services/surfaceflinger/Scheduler/LayerHistory.cpp`
  - `services/surfaceflinger/Scheduler/FrameRateCompatibility.h`
  - `services/surfaceflinger/Scheduler/FrameRateOverrideMappings.cpp`
  - `services/surfaceflinger/SurfaceFlinger.cpp` (`1396–1445`, `5076–5086`, `6275–6760`, `7765–7776`)
- **Layer Voting & Weighted Scoring (`RefreshRateSelector.cpp:310–958`, `LayerHistory.cpp:192–397`):**
  - `LayerHistory::summarize()` computes each active layer's **area weight**: `weight = layerArea / mDisplayArea` (`LayerHistory.cpp:220-221`) — a tiny 1x1 overlay has weight `~0.0`, though an explicit vote still flips `hasExplicitVoteLayers = true` (which affects idle and touch boost!).
  - **9 `LayerVoteType` values (`RefreshRateSelector.h:152-167`):** `NoVote`, `Min`, `Max`, `Heuristic`, `ExplicitDefault`, `ExplicitExactOrMultiple`, `ExplicitExact`, `ExplicitGte`, `ExplicitCategory`.
  - **Scoring rules (`RefreshRateSelector.cpp:326-474`):**
    - Exact integer divisor (`getFrameRateDivisor(displayFps, layerFps) > 0`, tolerance `0.0009f` to distinguish 59.94 vs 60.00) scores `1.0f * seamlessness` (`kSeamedSwitchPenalty = 0.95f`).
    - Non-exact match incurs `kNonExactMatchingPenalty = 0.95f`:
      - `ExplicitDefault`: `layerPeriod / (ceil(layerPeriod / displayPeriod) * displayPeriod)`.
      - `ExplicitGte`: `1.0f` if `refreshRate >= desired`, else `(refreshRate / desired)^2`.
      - `ExplicitExactOrMultiple` & `Heuristic`: `0.8f` for fractional 1000/1001 pairs (if `multiplier >= 0.75f`), `0` if `< 60Hz` and desired favors `>= 60Hz`, else pulldown cadence `1 / iter`.
      - `ExplicitCategory` (`RefreshRateSelector.cpp:1684-1701`): hardcoded ranges — `Low = [48, 120]Hz`, `Normal = [60, 120]Hz`, `High = [90, 120]Hz` (with `TODO(b/293651105)` to make OEM-configurable).
  - **Primary vs App-Request Range Escape (`RefreshRateSelector.cpp:770-781`):** ONLY **focused** layers with `ExplicitDefault` or `ExplicitExact` are allowed to score modes outside `policy.primaryRanges` (within `appRequestRanges`).
  - **Touch Boost & Idle (`RefreshRateSelector.cpp:542-577, 653-672, 910-942`):**
    - Global touch (`signals.touch`) or UI Toolkit `FrameRateCategory::HighHint` boosts to highest descending refresh rate **UNLESS** the focused app has an `ExplicitDefault` vote (explicitly designed so games calling `setFrameRate(..., DEFAULT)` are NOT touch-boosted!).
    - Idle (`signals.idle`) drops to ascending lowest mode unless `primaryRangeIsSingleRate() && hasExplicitVoteLayers`.
- **VRR / ARR Mechanics (`RefreshRateSelector.cpp:106-259, 1279-1282`, `LayerHistory.cpp:282-384`):**
  - `mIsVrrDevice = FlagManager::vrr_config() && activeMode->getVrrConfig().has_value()` (`RefreshRateSelector.cpp:1280-1281`).
  - On VRR/ARR panels, a single physical mode has a high base `vsyncRate` (e.g., 240Hz TE) and `peakFps` (e.g., 120Hz). `createFrameRateModes()` enumerates synthetic `FrameRateMode` divisors `vsyncRate / divisor` down to `kMinSupportedFrameRate = 20_Hz` (`RefreshRateSelector.h:53`, `cpp:188-208`) — allowing seamless, tear-free transitions between 120/80/60/48/40/30/24/20 Hz without HWC mode switches!
  - On **MRR** (multi-refresh-rate, non-VRR) panels, `Layer::FrameRateCompatibility::Gte` is promoted to `LayerVoteType::Max` (`LayerHistory.cpp:286-293`) to prevent janky MRR switches during animations/scrolling.
- **Per-UID Frame Rate Overrides & Priority (`FrameRateOverrideMappings.cpp:23-53`, `LayerHistory.cpp:299-346`, `Scheduler.cpp:1289-1321`):**
  - **Legacy path (`!game_default_frame_rate` flag):**
    1. `mFrameRateOverridesFromBackdoor` (SurfaceFlinger tx `1039`, **highest**)
    2. `mFrameRateOverridesFromGameManager` (`cmd game set --fps`)
    3. `mFrameRateOverridesByContent` (`Surface.setFrameRate` divisors, min `30_Hz`, `RefreshRateSelector.cpp:975`)
  - **New path (`game_default_frame_rate` flag enabled, `LayerHistory.cpp:299-346`):**
    - Backdoor (`1039`) remains highest in `FrameRateOverrideMappings`.
    - Inside `LayerHistory`, game overrides become `ExplicitDefault` layer votes in order: **1) `GameModeFrameRateOverride` (`cmd game set --fps`) -> 2) app's `setFrameRate` -> 3) `GameDefaultFrameRateOverride` (`ro.surface_flinger.game_default_frame_rate_override`, default 60Hz!)**.
    - **Huge insight:** On Android 15+, AOSP automatically caps games to 60Hz via `GameDefaultFrameRateOverride` unless the game calls `setFrameRate()`, the user disables the Developer Option *"Disable default frame rate for games"*, OR `cmd game set --fps <high>` overrides it!
- **SurfaceFlinger Backdoor Transactions (`SurfaceFlinger.cpp:6362-6390, 6606-6722, 7773-7776`):**
  - Guarded by `uid != AID_SYSTEM && !PermissionCache::checkCallingPermission("android.permission.HARDWARE_TEST")` -> **requires Root (UID 0) or `system_server` (UID 1000); FAILS with `PERMISSION_DENIED` under Shell/Shizuku-ADB (UID 2000) on stock AOSP!**
  - `1034`: Toggle Refresh Rate Overlay (`i32 1` on, `i32 0` off, other queries bool).
  - `1035`: `setActiveModeFromBackdoor(i32 modeId, [i64 physicalDisplayId], [f minFps], [f maxFps])` -> forces physical `[fps, fps]` + sets **`mDebugDisplayModeSetByBackdoor = true`**, causing `SurfaceFlinger::setDesiredDisplayModeSpecsInternal()` (line 7773) to **ignore all subsequent `DisplayModeDirector` updates** (even thermal/battery/app requests!). Pass invalid `modeId` (e.g. `-1`) to clear `mDebugDisplayModeSetByBackdoor = false` and restore normal scheduling.
  - `1036`: Frame-rate flexibility override (`i32 1` sets `OverridePolicy(allowGroupSwitching=true)`, `i32 0` clears with `NoOverridePolicy`).
  - `1039`: `setPreferredRefreshRateForUid(i32 uid, f refreshRateHz)` -> highest-priority per-UID override (`0.0f` clears).
  - Meanwhile, AIDL `SurfaceComposerAIDL` methods (e.g., `setDesiredDisplayModeSpecs`, line 9090) check `callingThreadHasUnscopedSurfaceFlingerAccess()` (`AID_GRAPHICS`, `AID_SYSTEM`, or `ACCESS_SURFACE_FLINGER`, lines 5076–5086) — `com.android.shell` holds `ACCESS_SURFACE_FLINGER`, though SELinux policy and `DisplayModeDirector` overwriting it on the next event still apply!

### 6.2 `AHardwareBuffer` Zero-Copy Usage Flags (`libs/nativewindow/`)

- **Core Files:**
  - `libs/nativewindow/AHardwareBuffer.cpp`
  - `libs/nativewindow/include/android/hardware_buffer.h`
  - `libs/nativewindow/include/vndk/hardware_buffer.h`
- **Zero-Copy Architecture & Usage Flags (`hardware_buffer.h:217-359`, `AHardwareBuffer.cpp:140-555, 653-788`):**
  - Every `AHardwareBuffer` is a zero-copy C wrapper over `android::GraphicBuffer` (gralloc DMA-BUF handle). Passing it across processes via **Binder** (`AHardwareBuffer_writeToParcel`/`readFromParcel`, lines 519–536) or **Unix domain socket** (`AHardwareBuffer_sendHandleToUnixSocket`/`recvHandleFromUnixSocket` using `SCM_RIGHTS`, lines 349–474) duplicates only file descriptors — zero pixel copy!
  - **Essential Zero-Copy GPU/Display Flags (verified 1:1 with HIDL `BufferUsage` via `static_assert` in `AHardwareBuffer.cpp:755-786`):**
    - `AHARDWAREBUFFER_USAGE_CPU_READ_NEVER (0)` + `CPU_WRITE_NEVER (0)`: **Mandatory for optimal zero-copy GPU/AFBC/UBWC compressed tiling!** Adding `CPU_READ_*`/`CPU_WRITE_*` forces gralloc to disable hardware lossless framebuffer compression or allocate linear/cached memory, tanking GPU bandwidth!
    - `AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE (1UL << 8)`: Zero-copy texture import into OpenGL ES (`eglGetNativeClientBufferANDROID` -> `eglCreateImageKHR` -> `glEGLImageTargetTexture2DOES`) or Vulkan (`VK_ANDROID_external_memory_android_hardware_buffer`).
    - `AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER` / `GPU_COLOR_OUTPUT (1UL << 9)`: GPU render target attachment.
    - `AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY (1ULL << 11)`: Required when presenting directly via `ASurfaceTransaction_setBuffer` so HWC can scan out the buffer on a hardware overlay plane without GPU composition!
    - `AHARDWAREBUFFER_USAGE_FRONT_BUFFER (1ULL << 32)`: Single-buffered ultra-low-latency direct scanout hint (prioritizes overlay plane & avoids intermediate composition cache).
    - `AHARDWAREBUFFER_USAGE_VIDEO_ENCODE (1UL << 16)`: Direct hardware encoder consumption.
    - `AHARDWAREBUFFER_USAGE_PROTECTED_CONTENT (1UL << 14)`: Strictly mutually exclusive with any `CPU_READ_*` or `CPU_WRITE_*` flag (`AHardwareBuffer.cpp:703-708` rejects allocation!).
    - `AHARDWAREBUFFER_USAGE_GPU_DATA_BUFFER (1UL << 24)`: Requires `AHARDWAREBUFFER_FORMAT_BLOB` (`height=1, layers=1`), mutually exclusive with `GPU_SAMPLED_IMAGE`/`GPU_FRAMEBUFFER`/`VIDEO_ENCODE` (lines 664–682).
- **API Levels & Pitfalls:**
  - Core APIs (`allocate`, `lock`, `unlock`, `sendHandleToUnixSocket`): **API 26+**.
  - `lockPlanes`, `isSupported`, `lockAndGetInfo`: **API 29+**. Note `isSupported()` falls back to a 4x4 trial allocation if gralloc HAL lacks `isSupported` (`AHardwareBuffer.cpp:489-505`), and `lockAndGetInfo()` fails with `INVALID_OPERATION` on Gralloc 2.x devices (`lines 215–218`).
  - `getId`: **API 31+**.
  - `allocateWithOptions`, `getDataSpace`, `setDataSpace`: **API 35 (Android 15, `__ANDROID_API_V__`)**.
  - **Pitfall:** Always set `desc.rfu0 = 0; desc.rfu1 = 0;` (non-zero fails `AHardwareBuffer_isValidDescription`, line 659), pass explicit sync `fence` FDs to `lock`/`unlock` rather than blocking CPU stalls, and check `AHardwareBuffer_isSupported()` before combining `FRONT_BUFFER | COMPOSER_OVERLAY | GPU_FRAMEBUFFER` across OEM grallocs.

### 6.3 `cmds/service/service.cpp` (`service call` Parcel Rules)

- **Core File:** `cmds/service/service.cpp` (lines 113–360)
- **Exact Parcel Construction Rules:**
  1. Looks up `sm->checkService(serviceName)` and reads `ifName = service->getInterfaceDescriptor()`.
  2. Automatically calls `data.markForBinder(service)` and **`data.writeInterfaceToken(ifName)`** (lines 122–125) — callers MUST NOT manually write the interface descriptor.
  3. Parses sequential typed arguments into `Parcel`:
     - `i32 N` -> `data.writeInt32(atoi(N))` (base-10 only; hex `0x...` parses as `0`!)
     - `i64 N` -> `data.writeInt64(atoll(N))`
     - `f N` -> `data.writeFloat(atof(N))`
     - `d N` -> `data.writeDouble(atof(N))`
     - `s16 STR` -> `data.writeString16(String16(STR))`
     - `null` -> **`data.writeStrongBinder(nullptr)`** (writes a null Binder object, NOT a null String16 — for a null AIDL `String`, pass `i32 -1` or `i32 0` depending on Java/C++ parcel convention!)
     - `fd PATH` -> opens `O_RDONLY` and calls `data.writeFileDescriptor(fd, true)`
     - `afd PATH` -> copies file into ashmem region and writes FD
     - `nfd N` -> wraps numeric FD `atoi(N)`
     - `intent key=val ...` -> writes legacy Intent parcel (`action`, `data`, `type`, `launchFlags`, `component`, `categories`, null extras `-1`; stops only at end of argv!).
  4. Executes `service->transact(code, data, &reply)` with `flags = 0` (always synchronous) and dumps raw `reply` hex bytes.
- **Pitfalls & Limitations:**
  1. **No `s8` (UTF-8 string), no `byte[]`, no `Parcelable` helper, no non-null `IBinder` handle, no `FLAG_ONEWAY` support.**
  2. **AIDL Transaction Code Drift:** Hardcoded numeric codes (`service call display 15 ...`) shift across Android releases and OEM ROMs (ColorOS/HyperOS/OneUI often insert custom AIDL methods mid-interface, shifting every subsequent transaction code!).
  3. **Verdict for SmoothNya:** Only use `service call` for stable, well-known fixed native backdoor codes (such as `SurfaceFlinger 1035/1036/1039` under **Root**). For ALL Java/AIDL system services (`display`, `window`, `game`, `package`), use **Shizuku `ShizukuBinderWrapper`** + Java stub reflection (`TRANSACTION_<methodName>`) instead of hardcoded `service call` codes!

---

## 7. Actionable Synthesis for SmoothNya (GPL-3.0)

### Recommended Privileged Channel Hierarchy
1. **Tier 1 — Shizuku / Sui (`RikkaApps/Shizuku-API`, MIT):** Primary zero-fork privileged channel. Use `ShizukuBinderWrapper` for `IDisplayManager`, `IWindowManager`, `IGameManagerService` (works under both ADB UID 2000 and Root UID 0), plus a `UserService` if shell commands or hidden-API logic are needed (never reflect private `Shizuku.newProcess()`).
2. **Tier 2 — Built-in Wireless ADB (`MuntashirAkon/libadb-android`, GPL-3.0-or-later):** Self-contained Android 11+ wireless debugging pairing & bootstrap (zero external Shizuku app requirement, zero native `adb` binary). Patch/avoid `AdbConnection.Builder.connect()`, `SslUtils` static cache, and `AdbStream.write()` chunking; bundle `org.conscrypt:conscrypt-android` to eliminate `com.android.org.conscrypt` hidden-API reflection.
3. **Tier 3 — Root (`su` / Sui UID 0):** Unlocks SurfaceFlinger backdoor `1035` (`setActiveModeFromBackdoor` + `mDebugDisplayModeSetByBackdoor`, bypassing `DisplayModeDirector` thermal/app/power overrides!) and `1039` (highest-priority per-UID FPS override).
4. **Explicitly Excluded:**
   - **`tytydraco/LADB`**: **DO NOT USE** (GPL-3.0 incompatible Play Store monopoly clause + inferior prebuilt-binary design).
   - **`iamr0s/Dhizuku`**: **DO NOT USE as core backend** (Device Owner cannot write `peak_refresh_rate`, `min_refresh_rate`, `match_content_frame_rate`, `wm`, `cmd game`, or `SurfaceFlinger`).

### Refresh-Rate Control Reality Check (AOSP Mechanisms)
- **Settings-based (`WRITE_SECURE_SETTINGS` / Shell):** Writing `Settings.System.min_refresh_rate` + `peak_refresh_rate` + `Settings.Secure.match_content_frame_rate = 0` works on many devices, **but** AOSP `DisplayModeDirector` puts `MIN_RENDER_FRAME_RATE` at Priority `3` (below App Request Priorities `5–7`, Low Power `18`, and Thermal `20`).
- **Game-Specific (`MANAGE_GAME_MODE` / Shell):** `cmd game set --mode 4 --fps <target> <pkg>` overrides Android 15's 60Hz `game_default_frame_rate_override` (requires `appCategory="game"`).
- **Hard Lock (Root only on stock AOSP):** `SurfaceFlinger` tx `1035` sets `mDebugDisplayModeSetByBackdoor = true`, completely insulating the chosen mode from `DisplayModeDirector` until reset with `modeId = -1`.
- **Zero-Copy Graphics (if rendering/compositing):** Use `AHardwareBuffer` with `CPU_READ_NEVER | CPU_WRITE_NEVER | GPU_SAMPLED_IMAGE | GPU_FRAMEBUFFER | COMPOSER_OVERLAY` (optionally `FRONT_BUFFER`), never CPU-lock unless required.

