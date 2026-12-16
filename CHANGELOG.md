# 更新日志 (`CHANGELOG.md`)

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 规范与语义化版本号（[Semantic Versioning](https://semver.org/lang/zh-CN/)）。

> **真实性披露说明**：截至 `v2.0.0`，作者本人仅在 **OPPO Find N6 卫星通信版（`PLP120`，ColorOS 17.0.1 / Android 17 / API 37）** 上完成了 Oplus 刷新率锁定、折叠屏内外双屏状态同步与可选 Shizuku ADFR 3.0 防硬件 1 Hz 的实机验证。`v2.0.0` 中新增的跨厂商适配、API 28–36 兼容、原生 GPU 超分、神经超分、光流插帧、多后端权限与分辨率缩放模块均已完成代码与单元测试，但仍标注为**待真机验证**。

---

## [2.1.0] - 2026-12-16

新增独立的 **「亮度」主导航标签**（悬浮药囊升级为 4 标签：`刷新率` / `亮度` / `监控` / `设置`）与参考 `Tideo-Auto-Brightness` (MIT) / `Auto-Shine` (GPL-3.0) / AOSP `BrightnessUtils` (Apache-2.0) 重构的**跨厂商防偷降亮度锁定引擎**（`versionCode = 11`、`versionName = "2.1.0"`），保持约 `940 KB` 极简纯 Java 安装包与固定签名身份。

### Added

- **独立「亮度」标签页与四重防偷降亮度引擎（`BrightnessLockController` + `BrightnessGuardService` + `BrightnessTileService`）**（已完成代码与单元测试，待真机验证）：
  - **独立底部导航栏「亮度」页**：顶部实时百分比 Hero 读数与系统原始值展示、开关锁定、HLG 感知曲线 `5%–100%` 滑块、`30% / 50% / 80% / 100%` 快捷档位与「同步当前」无损采集当前原始整数亮度。
  - **移除合成浮点键并采用写后回读确认（参考 `Tideo-Auto-Brightness` DC-002）**：彻底摒弃会遮蔽系统降亮的自定义 `screen_brightness_float` 写入；直接操作真实 `Settings.System.SCREEN_BRIGHTNESS` 并在每次写入后回读 ROM 实际接受值，避免与 ColorOS / HyperOS LUT 量化拉锯。
  - **AOSP HLG 感知曲线与 `dumpsys display` 底层硬件复核**：引入 AOSP `BrightnessUtils` HLG 对数曲线（滑块比例与系统亮度条 1:1 匹配）；当授权 Shizuku / Root 时，每 `1.8 s` 解析 `dumpsys display` 真实 `mScreenBrightness / mDisplayBrightness / mCurrentScreenBrightness` 与 `hbmTransitionPoint / brightnessMax / brightnessMaxReason / mAppliedLowPower`，专治 ColorOS 不改系统设置却暗中拉低面板亮度的软降亮，并以 `cmd display set-brightness` 强力拉回；同时准确区分常规 HBM 边界与真实硬件温控上限，绝不破坏系统硬件温控保护。
  - **独立策略开关与面板满程校准**：新增「底层硬件复核」「防应用窗口降亮（默认关闭，开启后挂载 HLG 校准的 `1×1` 不可触摸透明锚点）」「锁定期间禁用极暗（Extra Dim）」「面板亮度满程校准（自动 / `255 / 1023 / 2047 / 4095 / 8191 / 16383`）」与下拉控制中心 **「亮度锁定」快捷磁贴（`BrightnessTileService`）**。
  - **安全快照与干净还原**：锁定前自动快照原亮度模式、原亮度值与极暗开关；关闭锁亮度、点击通知栏「解锁并恢复」或使用「设置 -> 一键恢复默认设置」时忠实恢复原设置；支持随「开机自动恢复锁定」重启恢复。

### Fixed

- **彻底去除刷新率变动时的整页抖动与震动**：修复 `MainActivity` 中 `DisplayListener.onDisplayChanged` 在刷新率/亮度波动时误触整页 `animateFoldOrResizeSettle` 动画的问题（现仅在折叠/旋转引起实际宽度变化 `> 40dp` 时触发）；移除 `MotionKit.animateHzNumber` 缩放回弹与点击刷新率档位时的马达触感震动；收窄 `BrightnessGuardService` 监听范围至物理屏幕尺寸真实变化。

### Security

- 将 `FpsOverlayService` 传递至特权 Shell 的图层与包名参数升级为严格 POSIX 单引号转义（`quotePosixShellArg`），彻底防御包含 `\`、`$()`、反引号或换行符的恶意窗口名命令注入。
- 为 `BrightnessLockController` 可选 Root 子进程增加立即关闭 stdin、独立守护线程限长排空输出与 4 秒超时强杀，防止挂起；同时对快照还原写入的整数参数做严格范围校验。
- 为 `FpsSessionStore.deleteSessionFromDir` 增加严格 ID 正则白名单（`fps_[0-9]{1,20}`）防御路径穿越，并为 CSV 文本字段增加电子表格公式前缀（`=` / `+` / `-` / `@`）转义。

---

## [2.0.0] - 2026-12-10

将 SmoothNya 从单一 Oplus 刷新率锁定工具扩展为覆盖 Android 9–17（`minSdk = 28`）的多模块显示增强平台，完整保留全部 `v1.4.4` 既有功能、资源、界面流程与持久化签名身份（`versionCode = 10`、`versionName = "2.0.0"`）。

### Added

- **M1 — Gradle 多模块与 NDK/CMake 工程基线**：
  - 迁移至 Gradle 8.11.1 + AGP 8.7.3 + Kotlin 2.0.21 + JDK 17 多模块拓扑（`:app`、`:core`、`:native-gfx`）。
  - 扩展最低支持版本至 `minSdk = 28`（Android 9.0），保持 `compileSdk = 35`、`targetSdk = 35`，集成 NDK `27.3.13750724` 与 CMake `3.31.6`（编译 `arm64-v8a` 与 `armeabi-v7a` 双 ABI）。
  - 保留全部 14 个 `v1.4.4` Java 源文件与 `res/` 资源，新增 `:app` 回归测试套件（`LegacyBaselineRegressionTest`），并同步更新 `build.sh` 与 `build.ps1`。
- **M2 — 22 个上游开源项目源码级审计与合规文档**：
  - 新增 [`RESEARCH.md`](RESEARCH.md)，对 22 个上游开源仓库（含 companion 子模块，锁定精确 commit SHA）完成源码级机制、缺陷与 GPL-3.0 协议兼容性审计。
  - 新增 [`THIRD_PARTY_NOTICES`](THIRD_PARTY_NOTICES)，规范标注 MIT / Apache-2.0 / BSD-3-Clause / GPL 归属，并明确排除不兼容或闭源产物（`Lossless.dll`、`signedbin/*.dll`、`Hz120Switch`、`LADB`、`LSFG-Android`、`MotionStride`）。
- **M3 — 既有代码风险审计与多模块架构规范**：
  - 新增 [`ARCHITECTURE.md`](ARCHITECTURE.md)，审计 `v1.4.4` 既有模块耦合点，确立零功能回退、适配器渐进包装、状态真实性与可逆安全边界。
- **M4 — 8 级权限后端、7 阶段回退引擎、原子快照恢复与 Ed25519 签名兼容库**（已完成代码与单元测试，待真机验证）：
  - 新增 `com.hzlock.coloros.core.permission`：8 级权限后端（`NORMAL_SDK`、`WRITE_SETTINGS`、`SECURE_SETTINGS`、`WIRELESS_ADB`、`SHIZUKU`、`DHIZUKU`、`ROOT`[默认关闭且不自动探测]、`READ_ONLY`）与 `BackendManager`，强制零静默提权，支持经由已授权特权通道一次性授予持久化 `WRITE_SECURE_SETTINGS` 并优先使用非常驻通道；`DhizukuBackend` 严格遵循 AOSP `DevicePolicyManagerService` 11 键全局白名单与 `isBinderAlive()` 冻结安全检查；`WirelessAdbBackend` 实现纯 Java ADB TCP 协议与每会话 `SSLContext` + `maxData` 分块流控。
  - 新增 `com.hzlock.coloros.core.engine`：`CapabilityEngine`（纯只读设备/服务描述符/ARR/VRR/GPU 探测）、`StrategyResolver`（13 维策略评分）、`FallbackEngine`（严格 7 阶段 `Probe -> Plan -> Snapshot -> Apply -> Verify -> Monitor -> Restore` 管线，具备有限重试、指数退避、TTL 失败缓存、熔断器、防循环集合与耗时预算保护）与 `VerificationEngine`（明确拒绝仅凭 `exit:0` 或未核验 `norm70_null:ok` 判定成功）。
  - 新增 `com.hzlock.coloros.core.recovery`：`SnapshotManager`、`FileSnapshotStore`（区分 `ABSENT` 与原始键值，采用临时文件 fsync + 原子替换落盘）与 `RecoveryManager`（LIFO 逆序回滚与防覆盖用户外部修改保护）。
  - 新增 `com.hzlock.coloros.core.compatdb`：`core/src/main/assets/compat_db_v1.json`、`CompatDatabase`、`CompatDbMigrator` 与 `CompatDbSignatureVerifier`（标准 JCA Ed25519 验签 + fail-closed 纯数据 JSON Schema 校验，拒绝任何可执行或安全降级字段）。
  - 新增技术文档 [`PERMISSION_BACKENDS.md`](PERMISSION_BACKENDS.md)、[`FALLBACK_ENGINE.md`](FALLBACK_ENGINE.md)、[`SECURITY.md`](SECURITY.md)。
- **M5 — 29 个厂商适配器、跨厂商刷新率引擎与 7 级分辨率引擎**（已完成代码与单元测试，待真机验证）：
  - 新增 `com.hzlock.coloros.core.vendor`：`VendorRegistry` 注册全部 29 个 `VendorId` 适配器（4 个 Oplus 系、Samsung One UI、4 个 Xiaomi/Redmi/POCO、3 个 vivo/iQOO、17 个零虚构私有键的标准 AOSP/OEM 适配器）；显式拦截 HarmonyOS NEXT 原生系统为 `UNSUPPORTED`；显式将 OxygenOS 11 与 realme UI Go/S/T/R Edition 排除在 Oplus Binder 路径之外；修复上游遗漏 POCO 识别与 Lenovo ZUI 误写 `secure/refresh_rate_mode` 缺陷。
  - 新增 `com.hzlock.coloros.core.refresh`：`RefreshRateEngine`、5 通道分离的 `RefreshMetrics`，以及 ColorOS 16+ UID-2000 `Settings.System.peak_refresh_rate=1` 兜底策略（仅在已授权 Shizuku/Wireless ADB 下启用并强制物理 `Display.Mode` 核验）。
  - 新增 `com.hzlock.coloros.core.resolution`：7 级最小影响面 `ResolutionEngine`，严格区分 Android 13（`--mode performance|battery`）与 Android 14+（`--mode 1|2|3|4`）的 `cmd game set` 语法；对高影响面 `wm size / density` 强制偶数像素保比例、`density >= 72` 下限校验、写前快照、如实标注逻辑分辨率与 **15 秒倒计时确认自动回滚（`WmConfirmSession`）**。
- **M6 — 免 Root 实时空间超分编排引擎**（已完成代码与单元测试，待真机验证）：
  - 新增 `com.hzlock.coloros.core.superres`：`SuperResolutionEngine`（A -> G 级联回退与 `Capture -> Process -> Present` 三段解耦）、`MediaProjectionCaptureController`（遵循 Android 14+ 单应用任务捕获、先授权后启 `MEDIA_PROJECTION` FGS、先注册回调及 `VirtualDisplay.resize()` 令牌复用规则）、`SelfCaptureLoopDetector`（同屏重叠与 8x8 感知 FNV-1a 递归自捕获检测）、`FLAG_SECURE`/DRM 自动暂停至 `PAUSED_SECURE_CONTENT` 与帧时间超预算自动降档。
- **M7 — 原生 C++17 Vulkan 1.1 & OpenGL ES 3.2 GPU 超分管线**（已完成代码、NDK 交叉编译与单元测试，待真机验证）：
  - 新增 `:native-gfx`（`libsmoothnya_gfx.so`）：`gpu_probe.cpp`（动态 `dlopen("libvulkan.so")`，无链接期 Vulkan 依赖；识别 Adreno / Mali / Immortalis / PowerVR / Xclipse 并启用 Mali subgroup-16 与 `vulkanMemoryModel` 规避门控）、`vulkan_pipeline.cpp`（3 帧环形队列、带 UUID 校验的 `VkPipelineCache` 磁盘持久化、API 31+ `AHardwareBuffer_getId()` 12 槽 LRU 缓存与 API 28–30 单帧安全释放）、`gles_pipeline.cpp`（不调用 `eglTerminate` 的 HWUI 安全 EGL 管理、着色器程序二进制缓存与有符号 `GL_RGBA16F` 乒乓 FBO 池）、`sr_algorithms.cpp` / `sr_shaders.h`（实现 Bilinear、Catmull-Rom Bicubic、Lanczos-2、AMD FidelityFX CAS、AMD FSR 1.0 EASU+RCAS、Anime4K 双通道 CReLU 边缘还原）与 `NativeGfxBridge`。
  - 新增技术文档 [`SUPER_RESOLUTION.md`](SUPER_RESOLUTION.md)。
- **M8 — 迟滞温控性能调度器与折叠屏/多屏姿态隔离**（已完成代码与单元测试，待真机验证）：
  - 新增 `com.hzlock.coloros.core.governor`：`PerformanceGovernor`（`FULL_ENHANCED -> FRAMEGEN_PAUSED -> SR_REDUCED -> NATIVE_BYPASS` 逐级迟滞升降档、临界高温零延迟直通、`ThermalAndSysfsReader` 对不可读硬件节点严格返回 `N/A`）。
  - 新增 `com.hzlock.coloros.core.display`：`FoldableDisplayCoordinator`（按 `(displayId, uniqueId, posture)` 严格隔离多屏与折叠屏内外屏配置，屏幕切换、旋转、分屏或外接屏热插拔时自动触发能力重探测且绝不跨屏泄漏参数）。
- **M9 — 基准门控轻量神经超分与原创光流插帧引擎（实验性，默认关闭，待真机验证）**：
  - 新增 `ncnn_upscaler.cpp` 与 `NativeNeuralSrBridge`：支持 `FSRCNN-2x` / `ESPCN-2x` / `FSRCNNX-2x`（BT.709 亮度通道 + Catmull-Rom 色度重建），支持可选 `-DSMOOTHNYA_NCNN_DIR` 接入 BSD-3-Clause Tencent `ncnn` Vulkan FP16 与零外部依赖 C++17 回退运行时，启用前强制 `benchmarkModelMs()` 耗时与 NaN/Inf 数值完整性门控。
  - 新增 `optical_flow_fg.cpp`、`NativeFrameGenBridge` 与 `com.hzlock.coloros.core.framegen`：100% 原创 clean-room GPL-3.0 3 级高斯金字塔 + 双向 SAD/Lucas-Kanade 亚像素光流 + 前后一致性遮挡掩膜 + 256-bin 直方图切镜旁路 + 8x8 FNV-1a 重复帧过滤 + 前向 Splatting 运动补偿合成 + Mali subgroup-16 安全计算着色器描述符 + 5 指标真实帧率分离（`sourceFps` / `captureFps` / `generatedFps` / `presentedFps` / `displayHz`）+ 延迟/抖动/光流失败/温控自动熔断；与刷新率及超分模块完全解耦隔离，明确禁止简单线性混合冒充插帧。
  - 新增技术文档 [`FRAME_GENERATION.md`](FRAME_GENERATION.md)。
- **纯粹聚焦「刷新率 · 监控 · 设置」3 标签弹性悬浮药囊、折叠屏画廊排版、实时 FPS 曲线录制导出与极致瘦身（`~900 KB`）**：
  - 从界面彻底移除「外部录屏超分」与「全局分辨率缩放」等低频复杂入口，并从发布包解耦未使用的 `:native-gfx` 原生 `.so` 与多余 `kotlin-stdlib` 依赖，发布 APK 体积由 `5.55 MB` 大幅瘦身至 **`921,005` 字节（约 `900 KB`，0 个 `.so` 文件）**，冷启动提速至 `232 ms`；`:native-gfx` C++17 模块源码与独立单元测试保留在仓库供后续扩展。
  - 聚焦高频核心体验：3 标签底部悬浮药囊（`刷新率` / `监控` / `设置`），`刷新率` 图标统一采用控制中心磁贴同款猫耳耳机 `Hz` 徽标，并为药囊指示滑块加入弹性过冲滑动、微拉伸、图标弹跳、颜色渐变与方向性切页动效；优化底部渐变遮罩高度与透明度，避免灰蒙遮挡卡片开关。
  - 针对折叠屏展开态（如 OPPO Find N6 `2248x2480`）优化为 600dp 居中画廊排版、横向通栏状态卡与四列刷新率档位行，消除旧版双栏留白与顶边不齐问题。
  - 新增「帧率监控」主标签页（`FpsChartView` + `FpsSessionStore`）并深度加固 `FpsOverlayService`：
    - `280 ms` 实时采样 + `500 ms` 稀疏帧安全滑窗（始终显示实时数字如 `120 FPS` / `0 FPS`，不再显示「静止」或误报稀疏帧）。
    - 多候选 SurfaceFlinger 图层回退探测（优先读取 `mCurrentFocus` 与高优先级 `SurfaceView(BLAST)` / `VRI-` 新图层，自动跳过仅返回 8 字节空头的父容器层，根治 `0.0 FPS` 锁死）。
    - 录制期间自动提升为静默 `specialUse` 前台服务并消除 `onPause` 竞态，彻底解决切至游戏/桌面后台录制被 ColorOS 冻结成 `00:00` 的问题；新增不足 1 秒 / 3 个样本自动过滤，拒绝产生无效 `00:00` 垃圾记录。
    - 悬浮窗支持**竖屏顶部居中、横屏（`ROTATION_90` / `ROTATION_270`）自动移至左上角**且避开状态栏时钟；支持实时波形曲线开关、电池温度显示、应用内历史曲线回放、一键导出 UTF-8 BOM CSV 至 `Download/SmoothNya/` 及复制战报。
    - 修正 `FpsChartView` 右侧端点圆点与 `0` 刻度重叠问题，以及窄外屏回放副标题截断时长的问题。
  - 「设置」页精简为「基础免权（小白开箱即用） / Shizuku 常态化授权 / Root 常态化授权（默认关闭，持久化记忆）」三档，配合一键写入持久权限、快捷磁贴、一键恢复默认与纯 Java 极简版「设备信息与反馈」页（通过 Android SDK 原生读取 Vulkan / OpenGL ES 版本）。
- **M10 — 完整兼容矩阵、更新日志与 CI 自动化升级**：
  - 新增 [`COMPATIBILITY.md`](COMPATIBILITY.md) 与 [`CHANGELOG.md`](CHANGELOG.md)。
  - 全面更新 [`README.md`](README.md) 与 [`.github/workflows/build.yml`](.github/workflows/build.yml)。

### Changed

- CI 工作流（`.github/workflows/build.yml`）升级为自动安装 Android SDK API 35、Build-Tools `35.0.0`、NDK `27.3.13750724` 与 CMake `3.31.6`；在构建发布 APK 前强制执行全模块单元测试（`:core:testDebugUnitTest`、`:native-gfx:testDebugUnitTest`、`:app:testDebugUnitTest`）；自动发布版本号来源迁移至 `app/build.gradle.kts`。

### Security

- 仓库合规审计放行唯一的 `gradle/wrapper/gradle-wrapper.jar`，同时继续严禁任何其他 `.jar`、`.dex`、`.smali`、`Lossless.dll`、`*.dll`、`oplus-services*` 与 `oplus-framework*` 文件进入仓库。
- 所有特权后端与兼容数据库遵循零静默提权、不削弱 SELinux / `hidden_api_policy` / `BLOCK_UNTRUSTED_TOUCHES`、严守 `FLAG_SECURE` / DRM 边界与 fail-closed Ed25519 验签策略。

---

## [1.4.4] - 2026-12-09

### Fixed

- 改进 Oplus 服务探测逻辑：对 `oplusscreenmode` 与旧版 `opposcreenmode` 实时调用 `IBinder.getInterfaceDescriptor()`，避免 ColorOS 11 / realme UI 2.0 环境下 `IOplusScreenMode` 与 `IOppoScreenMode` 接口错配。
- 过滤外接显示器与虚拟投屏显示器对内置屏幕刷新率档位识别的干扰，在 60 Hz 物理屏及折叠屏 60 Hz 外屏上主动跳过超硬件上限升级，消除误报。
- 加固 `ShizukuBridge`、`ShizukuProvider`、`BootReceiver`、`PowerSaveWatcherJobService` 与 `RefreshTileService` 的跨版本边界处理与状态一致性。

### Changed

- 重写 `README.md` 适配说明，确立严格的四级真实性披露规范，如实区分已实机验证机型（仅 OPPO Find N6 ColorOS 17.0.1）、ColorOS 16.1 已知待验证问题、理论兼容范围与明确不支持边界。

---

## [1.4.3] - 2026-12-09

### Added

- 针对 ColorOS 16 / 16.1（如 OPPO Find X8 Ultra 在 `v1.4.2` 停留在 60 Hz 的反馈），新增多通道自适应锁帧升级链路：Token 绑定 140 级会话强锁（`ps140_token` / `mgr_ps140`）、150 级高优（`nearflash150`）、70 级插帧直通（`memc70`）、130 级保高刷（`fod130`）及修复后的 Shizuku 系统级兜底通道。
- 新增锁帧后实时物理 `Display.Mode` 回读核验与高优先级脏通道持久化追踪，确保切回自动或进入省电模式时干净释放全部投票与系统键。
- 新增「关于 -> 兼容性诊断信息」一键复制脱敏诊断报告功能。

---

## [1.4.2] - 2026-12-09

### Changed

- 打磨折叠屏展开态双栏顶部卡片排版与视觉层次。
- 升级 `.github/workflows/build.yml`：使用 Node 24 原生 GitHub Actions（零弃用警告）、引入仓库持久化签名密钥以支持后续版本无痛覆盖更新，并在推送至 `main`/`master` 或 `v*` 标签时自动发布附带 `SmoothNya-Universal.apk` 与 `SHA256SUMS.txt` 的 GitHub Release。

---

## [1.4.1] - 2026-12-09

### Fixed

- 修复折叠屏从展开态切换回折叠态时的布局溢出问题。

### Added

- 新增多设备响应式自适应布局（覆盖 `<320 dp` 竖折窄外屏单列、直板手机、折叠屏展开双栏与平板宽屏）。
- 新增 `MotionKit` 指数减速动效、折合平滑过渡动画资源（`res/anim/hyper_slide_*.xml`）与系统「减弱动态效果」自适应支持。

---

## [1.4.0] - 2026-12-09

### Added

- SmoothNya 首个公开版本发布，奠定 Oplus 显示调度框架核心基础：
  - 免 Root 全局刷新率锁定（`120 / 90 / 60 Hz` 与智能自动），支持强锁模式（140 级）与温控友好模式（70 级）。
  - 零轮询事件驱动分应用刷新率无障碍服务（`canRetrieveWindowContent="false"`，自动忽略输入法、状态栏与系统弹窗）。
  - 面向具备 `oplus_vrr_service` 的 LTPO OLED 设备提供禁用 ADFR 2.0 / 3.0 静态掉帧选项，内置零外部依赖 Shizuku v13 桥接（`ShizukuBridge`、`ShizukuProvider`、`BinderContainer`）实现可选防硬件 1 Hz。
  - 零常驻通知省电模式联动（`PowerSaveWatcherJobService` 监听 `low_power`、`oplus_power_save_mode`、`super_powersave_mode_state`）、下拉控制中心快捷磁贴（`RefreshTileService`）与开机自动恢复（`BootReceiver`）。
  - 日夜间 OLED 纯黑自适应 HyperOS 2 风格界面与自绘弹性药丸开关（`HyperSwitch`），零第三方 SDK、零联网权限。
  - 在 **OPPO Find N6 卫星通信版（ColorOS 17.0.1 / Android 17）** 上完成实机验证。
