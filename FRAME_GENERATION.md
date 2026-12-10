# SmoothNya Experimental Optical-Flow Frame Generation & Lightweight Neural SR

> **STATUS: EXPERIMENTAL — PENDING REAL-DEVICE VERIFICATION**
>
> Both the independent optical-flow `FrameGenerationEngine` and benchmark-gated lightweight neural super-resolution (`ncnn` / C++17 runtime) are **disabled by default** and strictly opt-in. Unit tests and Android NDK cross-compilations (`arm64-v8a` and `armeabi-v7a`) have been verified in CI/host environments, while end-to-end physical Android GPU latency, thermal behavior, and visual quality remain **PENDING REAL-DEVICE VERIFICATION**. No physical-device FPS or latency claims are made in this document.

---

## 1. Honest Feasibility Analysis of External Android Frame Generation

Running frame generation externally over third-party games on non-rooted Android is fundamentally harder than native in-engine frame generation (such as AMD FSR 3 or NVIDIA DLSS 3 integrated inside a game engine):

1. **No Game Motion Vectors or Hardware Depth Buffer**:
   - External screen capture (`MediaProjection` / `ImageReader`) receives only the final composited 2D RGBA frame.
   - As verified directly against AMD FidelityFX SDK source (`ffx_frameinterpolation.cpp` and `Snowapril/fsr3-android`, commit `3a369b3d`), AMD FSR 3 Frame Interpolation asserts non-null `depth` and `motionVectors` (`RG16F` + `D32F`) and requires 4 distinct `VkQueue`s (`FrameInterpolationSwapchainVK`). It cannot be dropped into an external screen-capture pipeline.
   - Consequently, external frame generation must estimate motion from pure RGB pixels using optical flow, which is inherently vulnerable to fast camera cuts, thin UI overlays (HUD/crosshairs/subtitles), transparency, disocclusions, and flat untextured surfaces.
2. **Inherent Added Latency (~1.0 to 1.5 Source Frames + Compute Time)**:
   - Synthesizing an intermediate frame `I(t = 0.5)` between `prev` (`t = 0`) and `curr` (`t = 1`) cannot begin until `curr` has finished rendering and been captured.
   - Adding optical-flow compute latency plus half-interval pacing hold (`T / 2`, e.g., `16.67 ms` for a 30 FPS source) means external frame generation inevitably increases input-to-photon latency. It is therefore unsuitable for latency-critical competitive shooters and must be strictly opt-in with automatic latency kill-switches.
3. **Single-SoC GPU & Thermal Contention**:
   - Mobile GPUs (Adreno, Mali, PowerVR, Xclipse) share memory bandwidth and thermal headroom with the foreground game. Running heavy ML models or unbounded optical flow can drop the game's own `sourceFps` below baseline and trigger thermal throttling.

---

## 2. License Audit & Clean-Room Rejection of Proprietary `Lossless.dll`

Direct source-code audits documented in [RESEARCH.md](RESEARCH.md) established why SmoothNya **strictly rejects** code and binaries from `LSFG-Android` / `MotionStride`:

| Upstream Project | Pinned SHA | Source Audit Finding | SmoothNya Decision |
| --- | --- | --- | --- |
| `FrankBarretta/LSFG-Android` (+ `lsfg-vk-android`) | `da867e91` / `b55b1820` | Relies 100% on extracting 48 proprietary THS compute shaders from a user-supplied Windows `Lossless.dll`; umbrella LICENSE declares a Non-Commercial / No Play Store restriction. | **REJECTED.** Zero `Lossless.dll` extractors, zero extracted SPIR-V blobs, zero proprietary THS shader graphs. |
| `FrankBarretta/LSFG-Android-Application` | `b8475419` | Direct license contradiction between `LICENSE` (GPL-3.0) and `README.md` (Custom Non-Commercial / No Play Store). | **REJECTED for code reuse.** Only public Android platform mechanics studied for clean-room design. |
| `Taveszfito/MotionStride` | `9bd205b3` | Direct derivative of `LSFG-Android-Application` + `lsfg-vk-android`; contains **no open-source optical flow or frame-generation algorithm** (requires proprietary `Lossless.dll`) and commits prebuilt `.so` blobs. | **REJECTED.** Zero code or binaries reused. |
| `Snowapril/fsr3-android` | `3a369b3d` | MIT pure-RGB `ffx_opticalflow` concept audited; discovered critical Mali subgroup-16 shader bug (`if (ffxWaveLaneCount() == 32)` skips waves 2-3 when `gl_SubgroupSize == 16`). Prebuilt Windows DLLs forbidden under GPL-3.0. | **CLEAN-ROOM REDESIGN.** Built original GPL-3.0 pyramidal optical flow + Mali subgroup-size-agnostic GPU compute descriptor. |
| `Tencent/ncnn` | `3c87e84f` | `BSD-3-Clause` (100% GPL-3.0 compatible) Android Vulkan FP16 ML inference engine. | **SUPPORTED (Optional, Benchmark-Gated).** Clean `#ifdef SMOOTHNYA_WITH_NCNN` integration + self-contained C++17 fallback runtime. |

SmoothNya's optical-flow engine (`optical_flow_fg.h/.cpp` and `PyramidalOpticalFlowSynthesizer.java`) is **100% clean-room GPL-3.0** with zero proprietary DLLs or shaders.

---

## 3. Clean-Room Pyramidal Optical-Flow Architecture

SmoothNya explicitly prohibits labeling simple linear alpha-blending (`(prev + curr) * 0.5`) as motion-compensated frame generation. Both the native C++17 engine (`native-gfx/src/main/cpp/optical_flow_fg.cpp`) and the core Java reference synthesizer (`core/.../framegen/PyramidalOpticalFlowSynthesizer.java`) implement a full multi-stage motion-compensated pipeline:

```mermaid
flowchart TD
    Prev["Previous Frame (RGBA8)"] --> Dedup["1. Duplicate Detector\n(8x8 Quantized Luma FNV-1a + Diff)"]
    Curr["Current Frame (RGBA8)"] --> Dedup
    Dedup -- "Duplicate" --> BypassDup["BYPASS_DUPLICATE\n(Skip Synthesis, Do Not Inflate sourceFps/generatedFps)"]
    Dedup -- "Unique" --> Pyr["2. 3-Level Gaussian Luma Pyramid\n(5-Tap [1,4,6,4,1]/16 Decimation)"]
    Pyr --> SCD["3. Scene-Cut Detector\n(256-Bin Luma Histogram Bhattacharyya + L1 + SAD Jump)"]
    SCD -- "Scene Cut" --> BypassSCD["BYPASS_SCENE_CUT\n(Emit Original Cleanly, Zero Ghost Blend)"]
    SCD -- "Continuous" --> Flow["4. Bidirectional Coarse-to-Fine Optical Flow\n(F_01 & F_10: SAD Block Search + Lucas-Kanade 2x2 Sub-Pixel + 3x3 Median)"]
    Flow --> Occ["5. Forward-Backward Consistency Occlusion Detector\n(|F_01(x) + F_10(x + F_01(x))| > threshold)"]
    Occ --> Warp["6. Forward-Splatted Intermediate Motion Field +\nOcclusion-Weighted Bidirectional Warp (alpha = 0.5)"]
    Warp --> Pace["7. FramePacingScheduler\n(Half-Interval Cadence + Jitter Monitor)"]
```

### Key Algorithmic Stages

1. **Duplicate-Frame Detector**: Computes an 8x8 quantized luma 64-bit FNV-1a signature alongside sampled mean absolute luma difference. Duplicate frames skip optical-flow computation completely (`BYPASS_DUPLICATE`) and never inflate `sourceFps` or `generatedFps`.
2. **3-Level Gaussian Luma Pyramid**: Constructs full-res, 1/2-res, and 1/4-res BT.709 luminance levels using a separable 5-tap Gaussian kernel (`[1, 4, 6, 4, 1] / 16`).
3. **Scene-Cut Detector (SCD)**: Evaluates 256-bin normalized luma histogram Bhattacharyya distance, L1 histogram distance, and temporal mean frame-diff jump ratio. Cut frames immediately bypass interpolation (`BYPASS_SCENE_CUT`) and output `curr` cleanly without ghosted double-exposure artifacts.
4. **Coarse-to-Fine Block-Matching (SAD) + Lucas-Kanade Sub-Pixel Refinement**: Propagates coarse block vectors from level 2 to level 0, performs integer SAD search with zero-motion bias on flat backgrounds, refines to sub-pixel precision via 2-iteration Lucas-Kanade 2x2 structure tensor inversion (guarded by determinant conditioning), and denoises outliers with a 3x3 spatial median filter.
5. **Forward-Backward Flow Consistency Occlusion Detector**: Evaluates both `|F_01(x) + F_10(x + F_01(x))|` and `|F_10(x) + F_01(x + F_10(x))|` against an adaptive pixel threshold. Pixels visible in only one frame are warped strictly from the non-occluded view rather than smeared across moving boundaries.
6. **Forward-Splatted Bidirectional Motion-Compensated Warp**: Splats non-occluded forward (`F_01`) and backward (`F_10`) flow vectors to their intermediate position `q` at `alpha = 0.5` with photometric-consistency and moving-foreground priority weighting, ensuring objects moving further than their own width still reconstruct crisply at the true midpoint.
7. **Mali Subgroup-16-Safe GPU Compute Shader Descriptor**: `getMaliSafeOpticalFlowShaderDescriptor()` defines a Vulkan/GLES GLSL 450 compute template using `shared float sWaveSad[8]` and a dynamic `numWaves = (64u + gl_SubgroupSize - 1u) / gl_SubgroupSize` loop (explicitly avoiding AMD `ffx_opticalflow`'s `waveLaneCount == 32` bug on Arm Mali subgroup-16 hardware, and setting `requiresVulkanMemoryModel = false` to avoid Mali Bifrost/Valhall `VK_ERROR_DEVICE_LOST`).

---

## 4. Benchmark-Gated Lightweight Neural Super-Resolution (`ncnn_upscaler`)

`native-gfx/src/main/cpp/ncnn_upscaler.{h,cpp}` and `NativeNeuralSrBridge.java` implement a strictly benchmark-gated 2x lightweight neural super-resolution runtime supporting three mobile topologies:

- **FSRCNN-2x** (`5x5` feature extraction -> `1x1` shrinking -> `3x3` mapping -> `1x1` expanding -> `3x3` sub-pixel conv + `PixelShuffle r=2`)
- **ESPCN-2x** (`5x5` -> `3x3` -> `3x3` sub-pixel conv + `PixelShuffle r=2`)
- **FSRCNNX-2x** (residual-connected mapping blocks + `1x1` expand + `PixelShuffle r=2`)

All three operate on **luma `Y` (BT.709)** with global bicubic residual skip and **Catmull-Rom 4x4 bicubic reconstruction on `Cb/Cr`** chroma.

### Upstream `ncnn` Integration & Strict Benchmark Gate

- **Optional Tencent `ncnn` (BSD-3-Clause)**: Passing `-DSMOOTHNYA_NCNN_DIR=<path-to-ncnn-android-vulkan-sdk>` to CMake automatically enables `SMOOTHNYA_WITH_NCNN=1`, links `ncnn`, configures `ncnn::Net` with `opt.use_vulkan_compute = true` and `use_fp16_packed/storage/arithmetic = true`, and loads external `.param` + `.bin` weights.
- **Self-Contained C++17 Runtime**: Default builds require zero external binary SDKs, supporting `.snn` binary weight files as well as built-in deterministic Sobel/directional edge-preserving filter-bank weights (with optional FP16 quantization) for verifiable host/device benchmarking.
- **Hard Benchmark Gate (`benchmarkModelMs`)**: Before neural SR can run, `benchmarkModelMs()` measures real wall-clock inference time across warmup + timed runs and checks output numerical integrity (`nanInfCount == 0`, valid dynamic range). If `measuredMs > targetBudgetMs` or output fails validation, the runtime **refuses to enable** (`STATUS_ERR_BENCHMARK_GATE_BLOCKED`) and callers step down cleanly to spatial FSR 1.0 / CAS / Anime4K.

---

## 5. 5-Metric FPS Truthfulness Standard

`FrameGenTelemetry` strictly separates five distinct timing quantities so the UI and diagnostics never conflate synthetic frames or panel refresh rate with real game performance:

| Metric | Field | Honest Definition |
| --- | --- | --- |
| **1. Source FPS** | `sourceFps` | Rate of unique, non-duplicate content frames produced by the underlying app/game. Duplicate captures never increment this metric. |
| **2. Capture FPS** | `captureFps` | Raw rate at which frames arrive from the capture pipeline (`ImageReader` / `MediaProjection`), including duplicate frames. |
| **3. Generated FPS** | `generatedFps` | Rate of genuinely motion-compensated synthesized intermediate frames only. Strictly `0.0` when idle, bypassed (scene cut / duplicate), or auto-disabled. |
| **4. Presented FPS** | `presentedFps` | Combined rate of original + synthesized frames submitted to the display presentation sink. |
| **5. Display Hz** | `displayHz` | Physical/active display panel refresh rate (e.g., 60 / 90 / 120 / 144 Hz), tracked independently of all four FPS metrics. |

Additionally, `FrameGenTelemetry.isSimpleLinearBlend()` is hardcoded `false`, and `FrameGenerationEngine` actively rejects any `FrameSynthesisBackend` outcome that reports `simpleLinearBlend == true`.

---

## 6. Kill-Switches & Architectural Isolation

`FrameGenerationEngine` (`com.hzlock.coloros.core.framegen`) has **zero compile-time or runtime dependencies** on `RefreshRateEngine` or `SuperResolutionEngine`:

- **Total Fault Isolation**: Every public method (`start`, `submitFrame`, `reportThermalStatus`, `reportDisplayHz`, `recordPresentationJitter`, `stop`, `release`) and every backend/sink/listener callback executes inside `try / catch (Throwable)`. A crash inside optical flow or presentation overlay teardown can never propagate to refresh-rate locking or spatial super-resolution.
- **Automatic Safety Kill-Switches**:

| Trigger Condition | Resulting State | Action Taken |
| --- | --- | --- |
| Added latency (`synthesis + pacing delay`) > `maxAddedLatencyMs` | `AUTO_DISABLED_LATENCY` | Disables synthesis immediately; passes original frames through cleanly. |
| Pacing cadence jitter > `maxPacingJitterMs` for `maxJitterBreaches` consecutive intervals | `AUTO_DISABLED_JITTER` | Disables synthesis immediately to avoid stutter/judder. |
| Consecutive optical-flow errors / rejected linear-blend outputs >= `maxConsecutiveFlowFailures` | `AUTO_DISABLED_FLOW_FAILURE` | Disables synthesis immediately; prevents runaway CPU/GPU waste. |
| Device thermal status >= `maxThermalStatus` (default `THERMAL_STATUS_SEVERE` = 3) | `AUTO_DISABLED_THERMAL` | Disables synthesis immediately to protect battery and SoC thermals. |
| Abrupt scene transition (256-bin histogram / SAD jump) | `BYPASS_SCENE_CUT` | Emits clean original frame with zero ghosting; automatically resumes on continuous motion. |
| Repeated identical frame (8x8 FNV-1a + near-zero diff) | `BYPASS_DUPLICATE` | Skips redundant optical flow; preserves truthful `sourceFps` and `generatedFps`. |

---

## 7. Android 12-17 Platform & Security Boundaries

All external capture and overlay rules audited in [RESEARCH.md](RESEARCH.md) and [SUPER_RESOLUTION.md](SUPER_RESOLUTION.md) apply strictly to experimental Frame Generation:

- **Android 12+ Untrusted Touch Protection (`BLOCK_UNTRUSTED_TOUCHES`)**: Never bypass or weaken Android's untrusted-touch filter. Presentation overlays must use `TextureView` with compliant touch-passthrough geometry (or opt-in `TYPE_ACCESSIBILITY_OVERLAY`) rather than a child-`SurfaceControl` `SurfaceView` that blocks touches.
- **`FLAG_SECURE` / DRM Respect**: `MediaProjectionManagerService.canProjectSecureVideo()` is hardcoded `false` in AOSP. SmoothNya never attempts to bypass `FLAG_SECURE`, and never places `FLAG_SECURE` on its own overlay (which causes black self-capture loops on MediaTek/OEM ROMs).
- **Android 14+ Single-App `MediaProjection` Rules**: Consent must precede `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` startup, `MediaProjection.Callback` must be registered before `createVirtualDisplay()`, and dimension changes must reuse the single `VirtualDisplay` via `resize()` rather than reusing a single-use consent token.

---

## 8. Real-Device Verification Checklist (PENDING)

Before removing the `EXPERIMENTAL` label or enabling any GPU offload path by default, physical Android hardware verification is required across Adreno, Mali (subgroup-16), and PowerVR devices:

- [ ] Verify end-to-end `MediaProjection` -> `AHardwareBuffer` -> `optical_flow_fg` -> `TextureView` latency under real 30 FPS and 60 FPS games.
- [ ] Verify Mali subgroup-16 compute dispatch (`gl_SubgroupSize == 16`, 4 waves per 64-thread workgroup) produces identical SAD flow vectors to the C++17 reference without `VK_ERROR_DEVICE_LOST`.
- [ ] Measure real-device `benchmarkModelMs()` timings for `FSRCNN-2x`, `ESPCN-2x`, and `FSRCNNX-2x` with upstream Tencent `ncnn` Vulkan FP16 (`-DSMOOTHNYA_NCNN_DIR=...`) at 540p -> 1080p and 720p -> 1440p.
- [ ] Confirm thermal kill-switch (`PowerManager.THERMAL_STATUS_SEVERE`) and latency/jitter auto-disable behavior during 15-minute sustained gameplay sessions.
- [ ] Audit HUD/UI text sharpness and disocclusion artifacts on fast panning scenes and sudden menu/loading-screen cuts.
