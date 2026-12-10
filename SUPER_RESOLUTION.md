# SmoothNya Super-Resolution & Native GPU Pipeline Architecture

This document specifies the design, platform boundaries, zero-copy memory architecture, shader mathematics, mobile GPU quirk mitigations, and engineering trade-offs of SmoothNya's `:native-gfx` module (`libsmoothnya_gfx.so`).

All shaders, constants, and native GPU orchestration code in `:native-gfx` are strictly license-clean under SmoothNya's `GPL-3.0` license and MIT-attributed open mathematics (AMD GPUOpen FSR 1.0, AMD FidelityFX CAS, and Anime4K). SmoothNya contains zero proprietary shader blobs, zero `Lossless.dll` extractors, and zero binary-only vendor DLLs.

---

## 1. Decoupled Three-Stage Architecture

SmoothNya separates frame acquisition, GPU super-resolution, and display presentation into three decoupled subsystems joined exclusively by zero-copy `AHardwareBuffer` (gralloc DMA-BUF) handles:

```mermaid
flowchart LR
    subgraph Capture["Stage 1: Capture Subsystem (Android Framework)"]
        MP["MediaProjection / Single-App Task (API 34+)"]
        VD["VirtualDisplay (Reused via resize())"]
        IR["ImageReader (RGBA_8888, GPU_SAMPLED | GPU_COLOR_OUTPUT)"]
        MP --> VD --> IR
    end

    subgraph NativeGfx["Stage 2: Native GPU SR Pipeline (:native-gfx)"]
        Probe["gpu_probe: Dynamic dlopen(libvulkan.so) + EGL/GLES 3.x Probe"]
        VK["Vulkan 1.1 Compute Pipeline\n(3-Frame Ring, VkPipelineCache, AHB LRU Cache)"]
        GLES["OpenGL ES 3.2 Automatic Fallback\n(Program Binary Cache, RGBA16F Signed FBO Pool)"]
        Probe --> VK
        VK -- "Init failure or VK_ERROR_DEVICE_LOST" --> GLES
    end

    subgraph Present["Stage 3: Presentation Subsystem"]
        TV["TextureView / Trusted Overlay Surface"]
        SF["SurfaceFlinger / HWC Overlay Plane"]
        TV --> SF
    end

    IR -- "Zero-Copy HardwareBuffer (AHardwareBuffer*)" --> NativeGfx
    NativeGfx -- "Zero-Copy Output AHardwareBuffer*" --> TV
```

### Design Invariants

1. **Zero Link-Time Vulkan Dependency**: `CMakeLists.txt` links only `log`, `android`, `EGL`, `GLESv3`, and `dl`. `libvulkan.so` is always loaded dynamically via `dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL)` and `vkGetInstanceProcAddr` / `vkGetDeviceProcAddr`. Devices on API 28 without a working Vulkan ICD still load `libsmoothnya_gfx.so` cleanly and automatically route to OpenGL ES 3.2.
2. **Zero Per-Frame CPU Copies**: Neither `VulkanPipeline` nor `GlesPipeline` calls `AHardwareBuffer_lock`, `glReadPixels`, or `Bitmap` copies on the render path. Input and output `HardwareBuffer` objects cross JNI via `AHardwareBuffer_fromHardwareBuffer()` and are bound directly to GPU memory descriptors.
3. **Graceful Degradation at Every Boundary**:
   - Missing native library on JVM host tests: `NativeGfxBridge` catches `UnsatisfiedLinkError` and returns deterministic fallback values (`GpuCapabilities.unavailable(...)`, pure-Java FSR/CAS constant calculators, handle `0L`).
   - Vulkan initialization failure or runtime `VK_ERROR_DEVICE_LOST`: `VulkanPipeline` tears down Vulkan state, sets `degradedToGles = true`, and `smoothnya_gfx_jni.cpp` retries the active frame immediately on `GlesPipeline`.
   - Shader compilation failure: `GlesPipeline` captures `glGetShaderInfoLog`/`glGetProgramInfoLog`, frees partial handles, and surfaces error telemetry without aborting the process.

---

## 2. Android 12-17 Platform Boundaries

External post-processing pipelines on non-rooted Android face hard OS-level security boundaries verified directly against AOSP `frameworks/base` and `frameworks/native`:

### 2.1 Untrusted-Touch Protection (`BLOCK_UNTRUSTED_TOUCHES`, Android 12+)

- Android 12 (API 31) blocks touch events passing through non-system overlay windows whose opacity exceeds the maximum obscuring opacity (`0.8f`) or that host separate child `SurfaceControl` layers.
- **Why `SurfaceView` fails**: A `SurfaceView` attaches a child BLAST `SurfaceControl` whose opacity and input metadata trigger `BLOCK_UNTRUSTED_TOUCHES`, preventing touches from reaching the underlying game.
- **Compliant presentation patterns**:
  - `TextureView` inside `TYPE_APPLICATION_OVERLAY` configured with an empty `TOUCHABLE_INSETS_REGION` (avoiding `FLAG_NOT_TOUCHABLE` alpha clamping on OEM ROMs), plus a VSYNC `Choreographer` invalidation heartbeat on MediaTek/Mali devices where `SurfaceTexture` can stall after frame 1.
  - Opt-in `TYPE_ACCESSIBILITY_OVERLAY` (exempt from untrusted-touch filtering as a trusted accessibility layer) with `FLAG_NOT_TOUCHABLE` and `alpha = 1.0f`.

### 2.2 `FLAG_SECURE` Enforcement & Capture Self-Feedback Avoidance

- In AOSP `MediaProjectionManagerService.canProjectSecureVideo()`, the platform hardcodes `return false;` for all `MediaProjection` sessions. `DisplayManagerService.createVirtualDisplayInternal()` requires `CAPTURE_SECURE_VIDEO_OUTPUT` (unavailable to normal apps and unavailable even to ADB Shell / Shizuku UID 2000). Any window marked `WindowManager.LayoutParams.FLAG_SECURE` (banking apps, DRM video streams) is hardware-redacted to black frames by SurfaceFlinger.
- **Never apply `FLAG_SECURE` to SmoothNya's own overlay to stop recursion**: On MediaTek and several OEM ROMs, marking the overlay `FLAG_SECURE` causes SurfaceFlinger to redact the overlay region to solid black inside the `VirtualDisplay`, creating a black feedback loop. Instead:
  - Use Android 14+ (API 34+) single-app task capture (`RECORD_CONTENT_TASK`), which naturally excludes SmoothNya's overlay window because it belongs to a different task.
  - On full-display fallback (API 31-33), exclude the overlay via `PRIVATE_FLAG_EXCLUDE_FROM_SCREEN_CAPTURE` (`0x00080000`) / `eSkipScreenshot` where supported, and create the `VirtualDisplay` with `flags = 0` (avoiding `AUTO_MIRROR` / `PRESENTATION` self-capture flags that loop on PowerVR).

### 2.3 API 34+ Single-App `MediaProjection` Lifecycle Rules

For `targetSdk >= 34` (Android 14 through Android 17), AOSP enforces four strict invariants:

1. **Consent Ordering**: User consent via `MediaProjectionManager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())` must complete first; then the app must start a Foreground Service with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` **before** calling `getMediaProjection()`.
2. **Mandatory Callback Registration**: `mediaProjection.registerCallback(...)` must be invoked before `createVirtualDisplay()` or AOSP throws `IllegalStateException`.
3. **Single-Use Token & `VirtualDisplay` Reuse**: Calling `getMediaProjection()` or `createVirtualDisplay()` twice with the same consent token throws `SecurityException`. Dimension changes (rotation, split-screen, aspect-ratio transitions reported by `Callback.onCapturedContentResize(w, h)`) must reuse the existing `VirtualDisplay` via `virtualDisplay.resize(w, h, dpi)` and swap the `ImageReader` surface with `virtualDisplay.setSurface(...)`.
4. **Single Global Session**: `ContentRecordingController` permits only one active capture session device-wide; launching a system screen recorder pauses or stops an active `MediaProjection`.

---

## 3. Zero-Copy `AHardwareBuffer` Import Architecture

### 3.1 Gralloc Usage Flags & AFBC/UBWC Preservation

Allocating capture or intermediate `HardwareBuffer` surfaces with any `CPU_READ_*` or `CPU_WRITE_*` flag forces gralloc HALs on Adreno (UBWC) and Mali (AFBC) to disable lossless hardware framebuffer compression or demote to linear memory, substantially increasing memory bandwidth and power draw.

Recommended zero-copy usage flags:

```text
Input ImageReader / Capture AHB:
  AHARDWAREBUFFER_USAGE_CPU_READ_NEVER
| AHARDWAREBUFFER_USAGE_CPU_WRITE_NEVER
| AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE
| AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT

Output Presentation AHB:
  AHARDWAREBUFFER_USAGE_CPU_READ_NEVER
| AHARDWAREBUFFER_USAGE_CPU_WRITE_NEVER
| AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE
| AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER
| AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY
```

### 3.2 `AHardwareBuffer_getId()` LRU Import Cache

Android `ImageReader` / `BufferQueue` frequently recycles native `AHardwareBuffer*` pointer addresses after buffers are released and reallocated. Keying a GPU import cache by raw pointer address risks sampling stale `VkImage` or `EGLImageKHR` mappings.

- Both `VulkanPipeline` and `GlesPipeline` dynamically resolve `AHardwareBuffer_getId` via `dlsym(RTLD_DEFAULT, "AHardwareBuffer_getId")` (available on Android 12 / API 31+, safely `nullptr` on API 28-30).
- **API 31+**: Cache entries (LRU capacity = 12) are keyed by `(ahbId, usageRole)`. Every cache hit validates `(width, height, stride, format, usage)` before reuse and holds an `AHardwareBuffer_acquire()` reference until LRU eviction or pipeline teardown.
- **API 28-30**: When `AHardwareBuffer_getId` is absent, pipelines refuse raw-pointer caching and perform an ephemeral single-frame import followed by synchronous GPU retirement (`vkWaitForFences` / `glFinish`) and immediate destruction of the imported handle.

### 3.3 Vulkan & EGL Import Sequences

- **Vulkan 1.1 (`vulkan_pipeline.cpp`)**:
  1. `AHardwareBuffer_describe(ahb, &desc)`
  2. `vkGetAndroidHardwareBufferPropertiesANDROID(device, ahb, &props)` (with chained `VkAndroidHardwareBufferFormatPropertiesANDROID`)
  3. `vkCreateImage` with `VkExternalMemoryImageCreateInfo(VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID)` and `VK_IMAGE_TILING_OPTIMAL`
  4. `vkAllocateMemory` with `VkMemoryDedicatedAllocateInfo` + `VkImportAndroidHardwareBufferInfoANDROID` using Android UMA-safe `findMemoryTypeIndex`
  5. `vkBindImageMemory` + `vkCreateImageView`
  6. Per-frame `VK_QUEUE_FAMILY_EXTERNAL` acquire and release `VkImageMemoryBarrier` transitions via core Vulkan 1.1 `vkCmdPipelineBarrier`
- **OpenGL ES 3.2 (`gles_pipeline.cpp`)**:
  1. `eglGetNativeClientBufferANDROID(ahb)` -> `EGLClientBuffer`
  2. `eglCreateImageKHR(display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, clientBuf, {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE})`
  3. Input AHB: bound to `GL_TEXTURE_EXTERNAL_OES` via `glEGLImageTargetTexture2DOES` (sampled through `GL_OES_EGL_image_external_essl3`)
  4. Output AHB: bound to `GL_TEXTURE_2D` and attached to an FBO (`GL_COLOR_ATTACHMENT0`) for direct zero-copy GPU write-out

---

## 4. Vulkan 1.1 Compute + OpenGL ES 3.2 Automatic Fallback

### 4.1 Vulkan 1.1 Compute Runtime (`vulkan_pipeline.h/.cpp`)

- **3-Frame Ring Buffer (`kFramesInFlight = 3`)**: Each ring slot owns an independent `VkCommandBuffer`, signaled `VkFence`, `VkSemaphore`, `VkDescriptorSet`, and persistently mapped `SrUniformPayload` UBO (`VkBuffer` + `VkDeviceMemory`). Frame submission waits on the slot's fence (100 ms timeout) so the CPU never overwrites in-flight uniforms or command buffers.
- **`VkPipelineCache` Disk Persistence**: Persisted to `<cacheDir>/smoothnya_vk_pipeline.cache` with a binary header validating `magic`, `version`, `vendorID`, `deviceID`, and `pipelineCacheUUID`. OTA GPU driver updates automatically invalidate stale blobs without risking driver crashes.
- **Signed Intermediate Image**: Allocates a `VK_FORMAT_R16G16B16A16_SFLOAT` (`STORAGE | SAMPLED | TRANSFER`) intermediate when `shaderStorageImageExtendedFormats` is supported, falling back safely to `VK_FORMAT_R8G8B8A8_UNORM` on restricted devices.
- **Crash Isolation**: Any `VK_ERROR_DEVICE_LOST`, `VK_ERROR_OUT_OF_DEVICE_MEMORY`, or missing device feature triggers `markDegraded()`, destroys Vulkan objects cleanly, and transfers execution to OpenGL ES 3.2.

### 4.2 OpenGL ES 3.2 Automatic Fallback (`gles_pipeline.h/.cpp`)

- **HWUI-Safe EGL Management**: Probes and initializes against `EGL_DEFAULT_DISPLAY` while saving and restoring the calling thread's prior `(EGLDisplay, EGLSurface, EGLContext)`. It **never** calls `eglTerminate(EGL_DEFAULT_DISPLAY)`, avoiding teardown of Android's process-wide HWUI/RenderThread EGL state. Prefers `EGL_KHR_surfaceless_context` with automatic 1x1 Pbuffer fallback.
- **Shader Program Binary Cache**: Uses `GL_OES_get_program_binary` / ES 3.0 core `glGetProgramBinary` & `glProgramBinary` keyed by 64-bit FNV-1a hashes of both shader source and `(GL_RENDERER | GL_VERSION)` to avoid cold-start compilation hitching.
- **`GL_RGBA16F` Signed Intermediate FBO Pool**: Maintains two ping-pong `GL_RGBA16F` textures + FBOs verified via `glCheckFramebufferStatus == GL_FRAMEBUFFER_COMPLETE`:
  - FSR 1.0 uses `fboPool_[0]` (`dstW x dstH`) between EASU (Pass 1) and RCAS (Pass 2).
  - Anime4K uses `fboPool_[1]` (`srcW x srcH`) as a **mandatory signed floating-point** feature map between Pass 1 (Sobel/Laplacian/MaxL) and Pass 2 (CReLU restoration + highlight clamp).

---

## 5. Super-Resolution Algorithms & Mathematics

All algorithms are implemented consistently across CPU reference kernels (`sr_algorithms.cpp`), OpenGL ES 3.20 fragment shaders (`sr_shaders.h`), and Vulkan 1.1 GLSL compute templates (`local_size_x = 8, local_size_y = 8`, guarded FP16 via `GL_EXT_shader_explicit_arithmetic_types_float16`).

| Algorithm ID | Name | Passes | Intermediate Format | License Provenance | Best Use Case |
| --- | --- | --- | --- | --- | --- |
| `0` | Bilinear | 1 | None | Clean-room GPL-3.0 | Baseline / minimal GPU budget |
| `1` | Bicubic Catmull-Rom (`a = -0.5`) | 1 (4x4) | None | Clean-room GPL-3.0 | General smooth UI / 2D scaling |
| `2` | Lanczos-2 | 1 (4x4) | None | Clean-room GPL-3.0 | Crisp texture / text edges |
| `3` | AMD FidelityFX CAS | 1 (3x3 + 5-tap) | None | MIT (`ffx_cas.h`) | Native-res or modest upscale sharpening |
| `4` | AMD FSR 1.0 (EASU + RCAS) | 2 | `RGBA16F` (`dstW x dstH`) | MIT (`FidelityFX-FSR`) | Primary 3D game spatial upscaling (1.3x-2.0x) |
| `5` | Anime4K 2-Pass Edge Restore + Clamp | 2 | Signed `RGBA16F` (`srcW x srcH`) | MIT (`bloc97/Anime4K`) | Cel-shaded / 2D / anime line art |

### 5.1 AMD FSR 1.0 EASU & RCAS Exact Constants

- **EASU (`FsrEasuCon`, `computeFsr1EasuConstants`)**:
  - `con0 = { inVpW/outW, inVpH/outH, 0.5*inVpW/outW - 0.5, 0.5*inVpH/outH - 0.5 }`
  - `con1 = { 1/inW, 1/inH, 1/inW, -1/inH }`
  - `con2 = { -1/inW, 2/inH, 1/inW, 2/inH }`
  - `con3 = { 0, 4/inH, 0, 0 }`
  - Evaluates a 12-tap cross neighborhood (`b,c / e,f,g,h / i,j,k,l / n,o`), 2x fast luma `0.5*B + (0.5*R + G)`, bilinearly-weighted local gradient direction and feature length, diagonal stretch, fast polynomial Lanczos2 kernel (`wB = 0.4*d2 - 1`, `wA = lob*d2 - 1`, `w = (25/16 * wB^2 - 9/16) * wA^2`), and strict `[min4, max4]` deringing clamp against `(f, g, j, k)`.
- **RCAS (`FsrRcasCon`, `computeFsr1RcasConstants`)**:
  - Clamps `sharpnessStops` to `[0.0, 2.0]` (0.0 = maximum sharpness, 2.0 = 1/4 strength; `linearSharp = exp2(-stops)`).
  - Enforces exact no-clip negative lobe bound `FSR_RCAS_LIMIT = 0.25 - 1/16 = 0.1875` across 5-tap cross `(b, d, e, f, h)` with optional high-pass noise attenuation (`lobe *= -0.5 * nz + 1.0`).
- **Standard Quality Presets (`NativeSrConfig.QualityPreset`)**:
  - Ultra Quality: `1.3x`, Quality: `1.5x`, Balanced: `1.7x`, Performance: `2.0x` (even-pixel rounded).

### 5.2 AMD FidelityFX CAS Exact Constants

- `const0 = { inW/outW, inH/outH, 0.5*inW/outW - 0.5, 0.5*inH/outH - 0.5 }`
- Sharpness peak: `peak = -1.0 / lerp(8.0, 5.0, clamp(sharpness, 0.0, 1.0))` (range `[-0.20, -0.125]`), area ratio clamped to `FFX_CAS_AREA_LIMIT = 4.0`.
- Uses 3x3 soft min/max (`betterDiagonals`), green-channel contrast amplification `amp = sqrt(clamp(min(mnG, 2 - mxG) / mxG, 0, 1))`, and 5-tap cross resolve `(w*(b+d+f+h) + e) / (1 + 4*w)`.

### 5.3 Anime4K Signed `RGBA16F` Requirement

Anime4K's CReLU activation splits a signed feature activation `x` into `pos = max(x, 0.0)` and `neg = max(-x, 0.0)` so both dark outline valleys and bright highlight ridges are reconstructed without doubling texture storage. Rendering Pass 1 into `RGBA8_UNORM` clamps negative activations to `0.0`, destroying dark-line restoration. SmoothNya therefore requires `GL_RGBA16F` (verified via `GL_EXT_color_buffer_half_float` / ES 3.2) or `VK_FORMAT_R16G16B16A16_SFLOAT` (`shaderStorageImageExtendedFormats`) for Pass 1, followed by local max-luminance highlight clamping (`currL - min(currL, maxL)`) in Pass 2 to eliminate ringing overshoot.

---

## 6. Mobile GPU Vendor Quirk Handling

`gpu_probe.cpp` identifies vendors via PCI/Khronos `vendorID` with GLES renderer-string fallback and applies targeted mitigations:

| Vendor (`vendorID`) | Identified Hardware | Known Mobile Driver Quirks & SmoothNya Mitigations |
| --- | --- | --- |
| Qualcomm Adreno (`0x5143`) | Adreno 6xx / 7xx / 8xx | Strict ESSL 3.20 `#extension` ordering (must precede `precision`); UBWC compression requires `CPU_READ_NEVER | CPU_WRITE_NEVER`; strong FP16 (`VK_KHR_shader_float16_int8`) support. |
| Arm Mali / Immortalis (`0x13B5`) | Mali-G57/G68/G77/G78/G710/G715, Immortalis-G720 | **Subgroup-16 quirk** (`hasMaliWave16Quirk`): 64-thread workgroups span 4 waves rather than 2; future optical-flow shaders must reduce across `gl_SubgroupSize`. **`vulkanMemoryModel` `DEVICE_LOST` quirk** (`disableVulkanMemoryModelQuirk`): never request `vulkanMemoryModel` on Mali Bifrost/Valhall. Never chain `VkPhysicalDeviceVulkan13Features` on pre-1.3 drivers. Probe `shaderStorageImageExtendedFormats` before `RGBA16F` storage images. Use UMA-safe memory type fallback (`DEVICE_LOCAL | HOST_VISIBLE` heaps). Avoid `textureGather(samplerExternalOES)` in GLES. |
| Imagination PowerVR (`0x1010`) | PowerVR Rogue / B-Series / D-Series | Avoid `AUTO_MIRROR` / `PRESENTATION` `VirtualDisplay` flags (self-capture feedback loop); explicitly validate `GL_RGBA16F` FBO completeness via `glCheckFramebufferStatus`; graceful fallback to `GL_RGBA8` when half-float render targets are unsupported. |
| Samsung / AMD Xclipse (`0x144D` / `0x1002`) | Xclipse 920 / 940 (RDNA mobile) | Full Vulkan 1.1+ compute and FP16 support; subgroup size 32/64; validate pipeline cache UUID on Exynos OTA driver updates. |

---

## 7. Honest Taxonomy: Spatial SR vs Temporal SR vs Logical Display Scaling

SmoothNya intentionally draws a clear engineering boundary between three fundamentally different resolution technologies so users and developers are never misled about capabilities or trade-offs:

1. **Spatial Single-Frame Super-Resolution (Implemented in `:native-gfx`)**:
   - Algorithms: **AMD FSR 1.0 (EASU + RCAS)**, **FidelityFX CAS**, **Anime4K**, **Lanczos-2**, **Bicubic**.
   - Inputs required: **Current RGB frame only** (directly available from `MediaProjection` / `ImageReader` `AHardwareBuffer`).
   - Trade-offs: Zero temporal ghosting, low latency (single-frame compute/fragment pass), works externally without modifying the target game. Cannot recover sub-pixel detail that is absent from the single input frame.
2. **Temporal Motion-Vector & Depth Super-Resolution / Frame Generation (AMD FSR 2 / FSR 3)**:
   - Inputs required by AMD FSR 2/3 (`ffx_frameinterpolation.cpp` asserts non-null): Per-pixel game-engine **Motion Vectors (`RG16F`)**, **Hardware Depth Buffer (`D32F`)**, sub-pixel **Halton camera jitter**, camera near/far/FOV matrices, and **4 distinct `VkQueue`s** for `FrameInterpolationSwapchainVK`.
   - Why external Android capture cannot drop in FSR 2/3: Android `MediaProjection` exposes only the final composited 2D RGBA frame, with no access to a non-debuggable game's internal G-buffer, depth, or motion vectors.
   - Path for future milestones: Pure-RGB optical flow (such as MIT `ffx_opticalflow` after patching its Mali subgroup-16 wave reduction bug) or lightweight neural SR/flow models executed on `ncnn` Vulkan FP16 (`BSD-3-Clause`), gated by live per-device GPU benchmarks.
3. **Logical Display & Game-Mode Scaling (`wm size` / `cmd game set --downscale`)**:
   - Changes the resolution at which the app or display renders (reducing GPU fragment shading load inside the game itself), relying on SurfaceFlinger/HWC bilinear scaling for final scanout.
   - Complementary to `:native-gfx`: Android's `cmd game set --downscale <0.3..0.9> <pkg>` (API 33+, `CATEGORY_GAME` apps, applied on next launch) lowers render cost inside the game, while spatial SR (`:native-gfx`) operates as an optional post-process sharpening/upscaling stage when a capture-and-present session is active.

---

## 8. License Compliance & Attribution

- **SmoothNya `:native-gfx` code**: `GPL-3.0-or-later`.
- **AMD FidelityFX FSR 1.0 (EASU/RCAS) & CAS math**: MIT License (`Copyright (c) Advanced Micro Devices, Inc.`), fully compatible with `GPL-3.0`.
- **Anime4K CReLU edge-restoration & highlight-clamping design**: MIT License (`Copyright (c) 2019-2021 bloc97`), fully compatible with `GPL-3.0`.
- **Android NDK / Khronos Vulkan / EGL / OpenGL ES headers**: Apache-2.0 / Khronos MIT, fully compatible with `GPL-3.0`.
- **Explicitly excluded**: Proprietary `Lossless.dll` shaders/extractors and binary-only `signedbin/*.dll` / `PrebuiltSignedDLL/*` artifacts lacking GPL-3.0 Corresponding Source.
