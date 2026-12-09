# SmoothNya Platform Architecture (`ARCHITECTURE.md`)

## 1. Design Principles & Non-Regression Guarantee

SmoothNya 2.0 expands the `v1.4.4` Oplus refresh-rate controller into a cross-vendor, multi-backend Android display enhancement platform while enforcing strict preservation constraints:

1. **Zero Feature Removal**: All 14 legacy `v1.4.4` Java classes (`src/com/hzlock/coloros/*`, `src/moe/shizuku/api/*`, `src/rikka/shizuku/*`), all XML resources (`res/*`), persistent signing identity (`SHA-256: 148edb9b...5e94841a`), and existing HyperOS 2 UI flows remain intact and operational.
2. **Incremental Adapter Wrapping**: New platform subsystems live in `:core` (`com.hzlock.coloros.core.*`) and `:native-gfx` (`com.hzlock.coloros.nativegfx.*`), wrapping existing Oplus implementations through clean adapter facades rather than rewriting or deleting them.
3. **Truthful State & Telemetry**: Target/requested state is always separated from actual applied/measured state. Unreadable hardware telemetry returns `N/A` / `Unknown` — never simulated values.
4. **No Silent Privilege Escalation**: Automatic fallback operates strictly within already-granted backends; requesting any new permission requires explicit user confirmation with stated purpose.
5. **Reversible & Safe by Default**: Every state-mutating strategy snapshots prior values (distinguishing `ABSENT` from defaults), verifies real effect, supports bounded retries with circuit breaking, and restores cleanly across crashes, kills, Binder deaths, display switches, and reboots without overwriting external user edits.

---

## 2. Audit of Existing `v1.4.4` Codebase: Risks, Duplication & Extension Points

| Area | Existing Location | Identified Risk / Duplication | Non-Destructive Extension Hook |
| --- | --- | --- | --- |
| **Oplus Binder & Multi-Path Escalation** | `src/com/hzlock/coloros/RefreshController.java` (1,765 lines) | Mixes Oplus Binder transport, Settings fallback, Shizuku shell, ADFR VRR, power-save checks, per-app deduplication, and diagnostics in a single static facade. Also uses `norm70_null:ok` return value synchronously before display read-back completes. | Keep `RefreshController` untouched for legacy callers; wrap it inside `OplusVendorAdapter` and `RefreshRateEngine`, routing all global/per-app verification through `VerificationEngine` (never accepting `norm70_null:ok` as verified without physical `Display.Mode` confirmation). |
| **Shizuku Transport** | `src/com/hzlock/coloros/ShizukuBridge.java` (397 lines) | Only supports `IShizukuService` shell `newProcess` (deprecated upstream in Shizuku 13.x); lacks Binder proxy wrapping (`ShizukuBinderWrapper`), unified timeout control, and non-Shizuku backends (Wireless ADB, Dhizuku, Root). | Wrap `ShizukuBridge` inside `ShizukuBackend` (`PermissionBackend` tier 5), while adding `NormalSdkBackend`, `WriteSettingsBackend`, `SecureSettingsBackend`, `WirelessAdbBackend`, `DhizukuBackend`, `RootBackend` (default OFF), and `ReadOnlyBackend` under `BackendManager`. |
| **Device & Foldable Detection** | `src/com/hzlock/coloros/DeviceProfile.java` (434 lines) | Oplus-focused ROM detection (`oplusrom`/`realmeui`/`oxygen`) and heuristic foldable form-factor detection (`ratio`, model substrings); stores single global target rate rather than per-`displayId`/`uniqueId`/fold-posture profiles. | Preserve `DeviceProfile` API; build `FoldableDisplayCoordinator` and `CapabilityEngine` on top of it, keying display profiles by `(displayId, uniqueId, posture)` and never blindly carrying old display settings onto newly active panels. |
| **Snapshot & Recovery** | `src/com/hzlock/coloros/Prefs.java` (dirty booleans) | Tracks dirty flags for `nearflash150`, `fod130`, `shizuku_sim`, `sys_settings`, but does not record exact pre-change key values (`ABSENT` vs original value) or guard against overwriting external user changes. | Introduce persistent `SnapshotManager` + `RecoveryManager` (atomic JSON snapshots with expected-value verification) alongside existing `Prefs` dirty flags. |
| **UI Monoliths** | `MainActivity.java` (2,015 lines), `AppRulesActivity.java` (1,148 lines) | Programmatic HyperOS 2 UI helper methods (`roundBg`, `createHyperCard`, `createHyperSwitchRow`, `configureSystemBars`) are duplicated across both Activities. | Keep both Activities intact; introduce shared `HyperUiKit` for new extension Activities (`DisplayStudioActivity`, `PermissionBackendsActivity`, `DeviceCompatActivity`, `DiagnosticsCenterActivity`) and add compact, non-intrusive entry cards + emergency controls to `MainActivity`. |
| **Default Transaction IDs** | `RefreshController.java` L53–L59 | Hardcoded ColorOS 12–17 default tx IDs (`4/11/13/16/18/21/31`) when reflection is blocked. | Preserve defaults for Oplus compat, but register them in versioned `compat_db_v1.json` as `pending_reverify` entries for OPPO Find N6 (`PLP120`, ColorOS 17, API 37) and prohibit blind write-probing on unknown OEM services. |

---

## 3. Multi-Module Project Topology

```text
SmoothNya/
├── settings.gradle.kts               # Multi-module root (:core, :native-gfx, :app)
├── build.gradle.kts                  # AGP 8.7.3 + Kotlin 2.0.21 + JDK 17
├── AndroidManifest.xml               # Single unified manifest (minSdk 28, targetSdk 35)
├── src/ & res/                       # Preserved v1.4.4 sources & resources (mapped into :app)
├── core/                             # :core library — platform orchestration & engines
│   └── src/main/
│       ├── assets/compat_db_v1.json  # Versioned, signed compatibility database
│       └── java/com/hzlock/coloros/core/
│           ├── permission/           # PermissionBackend (8 backends) + BackendManager
│           ├── engine/               # CapabilityEngine, StrategyResolver, FallbackEngine, VerificationEngine
│           ├── recovery/             # SnapshotManager, RecoveryManager
│           ├── compatdb/             # CompatDatabase, CompatDbMigrator, Ed25519SignatureVerifier
│           ├── vendor/               # VendorAdapter + VendorRegistry (29 adapters)
│           ├── refresh/              # RefreshRateEngine + RefreshMetrics (strict separation)
│           ├── resolution/           # ResolutionEngine (7-tier cascade + 15s rollback)
│           ├── display/              # FoldableDisplayCoordinator (per-display/posture isolation)
│           ├── superres/             # SuperResolutionEngine + MediaProjectionCaptureController
│           ├── framegen/             # FrameGenerationEngine + FrameGenTelemetry
│           └── governor/             # PerformanceGovernor (real telemetry + hysteresis)
├── native-gfx/                       # :native-gfx library — C++17 / NDK 27 / CMake 3.31
│   └── src/main/
│       ├── cpp/
│       │   ├── gpu_probe.cpp         # Vulkan 1.1 / GLES 3.2 / FP16 / AHB / GPU vendor detection
│       │   ├── vulkan_pipeline.cpp   # Vulkan Compute FSR 1.0 (EASU+RCAS), CAS, Anime4K, pools, cache
│       │   ├── gles_pipeline.cpp     # OpenGL ES 3.2 automatic fallback + RGBA16F Anime4K/FSR/CAS
│       │   ├── sr_algorithms.cpp     # CPU/reference + shader uniform builders (Bilinear..FSR1..NCNN)
│       │   ├── ncnn_upscaler.cpp     # Optional benchmark-gated NCNN lightweight neural SR bridge
│       │   ├── optical_flow_fg.cpp   # Pyramidal block-matching/LK optical flow, warp, occlusion, SCD
│       │   └── smoothnya_gfx_jni.cpp # JNI bridge with crash/loss safe degradation
│       └── java/com/hzlock/coloros/nativegfx/
│           └── NativeGfxBridge.java
└── app/                              # :app application — preserved UI + HyperOS 2 extension pages
    └── src/main/java/com/hzlock/coloros/ui/
        ├── HyperUiKit.java
        ├── DisplayStudioActivity.java
        ├── PermissionBackendsActivity.java
        ├── DeviceCompatActivity.java
        ├── DiagnosticsCenterActivity.java
        ├── FpsOverlayService.java
        └── MediaProjectionCaptureService.java
```

---

## 4. Core Execution Pipeline

Every display mutation executes through `FallbackEngine` with strict invariants:

1. **Probe**: Query `CapabilityEngine`, `BackendManager`, `FoldableDisplayCoordinator`, and `CompatDatabase` for current display, GPU, ROM, and already-granted backends.
2. **Plan**: `StrategyResolver` scores candidate strategies using all 13 dimensions (hardware capability, API level, vendor/ROM, firmware, service existence, descriptor, required permission, granted backends, historical success rate, real-device verification status, performance cost, rollback capability, user risk preference) and filters out circuit-broken or failing-cached strategies.
3. **Snapshot**: `SnapshotManager` persists pre-mutation values (`ABSENT` or exact original value) atomically to disk before any write.
4. **Apply**: Execute the selected strategy via its bound `PermissionBackend` with strict call timeout.
5. **Verify**: `VerificationEngine` reads back real OS/Display/Renderer state (never trusting exit code `0` or `norm70_null:ok` alone).
6. **Monitor**: `PerformanceGovernor` & display listeners watch thermal status, frame time, external overrides, and display switches.
7. **Restore**: On failure, timeout, verification mismatch, thermal trip, unconfirmed `wm size` countdown, Binder disconnect, or user Emergency Stop, `RecoveryManager` rolls back to the snapshot (skipping keys modified externally by the user) before `FallbackEngine` advances to the next candidate strategy.

---

## 5. Graphics & Frame-Generation Decoupling

- `SuperResolutionEngine` decouples **Capture** (`MediaProjection` single-app on API 34+ / `ImageReader` `AHardwareBuffer` with `FLAG_SECURE`/DRM exclusion) from **Processing** (`VulkanComputeBackend` primary -> `Gles3Backend` fallback -> optional benchmark-gated `NcnnBackend`) and **Presentation** (external display / floating preview / non-interactive video mode + self-capture feedback loop detector).
- `FrameGenerationEngine` is fully isolated from `RefreshRateEngine` and `SuperResolutionEngine`: optical-flow estimation, occlusion/scene-cut/duplicate-frame detection, and motion-compensated warping run behind strict latency/jitter/thermal budgets and auto-disable cleanly without affecting refresh-rate or super-resolution stability.
