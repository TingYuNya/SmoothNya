<p align="center">
  <img src="assets/mascot_icon.svg" width="136" alt="SmoothNya Logo">
</p>

<h1 align="center">丝滑喵 (SmoothNya)</h1>

<p align="center">
  <strong>面向 Android 9–17（API 28+）的免 Root 显示增强与跨厂商高刷调度平台（Oplus 实机验证基线 + 29 厂商适配器 + 原生 Vulkan/GLES 超分与实验性光流插帧架构）</strong>
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><img src="https://img.shields.io/github/v/release/TingYuNya/SmoothNya?style=flat-square&label=Release&color=3482FF" alt="Latest Release"></a>
  <a href="https://github.com/TingYuNya/SmoothNya/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/TingYuNya/SmoothNya/build.yml?style=flat-square&label=Android%20CI" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg?style=flat-square" alt="License: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-9%20--%2017%20(API%2028%2B)-2E74FF?style=flat-square" alt="Android 9 to 17 (API 28+)">
  <img src="https://img.shields.io/badge/Verified-Find%20N6%20(ColorOS%2017.0.1)-1F883D?style=flat-square" alt="Real-device verified on OPPO Find N6 ColorOS 17.0.1">
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><strong>前往 Releases 下载最新安装包 (SmoothNya-Universal.apk)</strong></a>
  &nbsp;|&nbsp;
  <a href="COMPATIBILITY.md"><strong>完整兼容矩阵</strong></a>
  &nbsp;|&nbsp;
  <a href="CHANGELOG.md"><strong>更新日志</strong></a>
</p>

---

## 免责声明

本工具在兼容设备上通过 Android 跨进程通信（Binder / 反射互操作 / 系统设置 / `MediaProjection`）调用显示调度、分辨率与原生 GPU 渲染接口：**后续系统 OTA 更新或安全补丁随时可能变更或限制未公开接口导致部分功能失效**；强制锁定高刷新率、禁用 LTPO 静态降帧以及运行实时 GPU 超分或实验性光流插帧均会明显增加整机功耗、机身发热与屏幕老化风险，**一切使用后果与风险均由使用者自行承担**。

本项目基于 **GNU General Public License v3.0 (GPL-3.0)** 开源，仅包含原创应用/C++17 代码与合规归属的开放算法（见 [`THIRD_PARTY_NOTICES`](THIRD_PARTY_NOTICES)），**不包含任何厂商专有系统文件、反编译产物、`Lossless.dll` 提取器或闭源第三方二进制 DLL**。

---

## 适配状态与四级真实性披露

> **真实性原则**：本项目绝不以单一测试机推演“全品牌全版本已验证”。截至 `v2.0.0`，**仅 1 台设备完成作者本人实机验证**（且仅限 Oplus 刷新率锁定、折叠屏切换同步与可选 Shizuku ADFR 3.0 通道）；其余 28 个厂商适配器、API 28–36 路径以及 v2.0.0 新增的全部原生 GPU / 神经超分 / 光流插帧 / 分辨率与权限模块均明确标注为 **已完成代码与单元测试 / 待真机验证**。完整明细请参阅 [`COMPATIBILITY.md`](COMPATIBILITY.md)。

| 兼容分级 | 覆盖范围 | 真实状态与说明 |
| --- | --- | --- |
| **1. 实机已验证（Verified）** | **OPPO Find N6 卫星通信版**（`PLP120`，ColorOS 17.0.1 / Android 17 / API 37） | 唯一经作者真机验证的设备，已验证范围包括：Oplus 全局锁定 `120 / 90 / 60 Hz` 与切回 `智能自动`、折叠屏内外双屏切换状态同步、可选 Shizuku 关闭 ADFR 3.0 硬件 1 Hz 静态降帧与自动还原、分应用无障碍规则、控制中心快捷磁贴与省电联动。 |
| **2. 部分支持 / 已知待验证（Partial / Known Caveat）** | **OPPO Find X8 Ultra**（ColorOS 16.1 / API 36）及同基线 ColorOS 16 / OxygenOS 16 / realme UI 7.0；ColorOS 11 / realme UI 2.0 | 社区反馈 Find X8 Ultra（ColorOS 16.1）在 `v1.4.2` 上开启强锁 120 Hz 时界面无报错但屏幕实际停留在 60 Hz。`v1.4.3`–`v2.0.0` 已补充多通道自适应升级（`ps140_token`、`nearflash150`、`memc70`、`fod130`）与 ColorOS 16+ UID-2000 `peak_refresh_rate=1` 策略（强制经 `VerificationEngine` 核验物理 `Display.Mode`），**仍待真机复测验证**。ColorOS 11 / realme UI 2.0 仅理论兼容且无 `oplus_vrr_service`。 |
| **3. 理论兼容 / 未测试 / 实验性（已完成代码与单元测试 · 待真机验证）** | 其余 **28 个厂商适配器**（OnePlus ColorOS / OxygenOS 12–15、realme UI 3–6、Samsung One UI、Xiaomi MIUI / HyperOS、Redmi、POCO、vivo OriginOS / Funtouch OS、iQOO、Google Pixel、AOSP、LineageOS、Nothing OS、Motorola、Sony Xperia、ASUS ZenUI / ROG UI、HONOR MagicOS、Huawei EMUI、旧版兼容 APK 的 HarmonyOS 2/3/4、nubia MyOS、REDMAGIC OS、Lenovo ZUI、TECNO HiOS、Infinix XOS、Generic Android）、API 28–36 构建、Vulkan 1.1 / GLES 3.2 超分、NCNN 神经超分、光流插帧、Wireless ADB、Dhizuku、Root、7 级分辨率引擎 | 全部核心引擎均已通过 JVM 单元测试及 NDK 双 ABI（`arm64-v8a` / `armeabi-v7a`）交叉编译，零虚构 OEM 私有键；**尚未经过作者真机实测**，欢迎在应用内复制脱敏诊断报告至 [GitHub Issues](https://github.com/TingYuNya/SmoothNya/issues) 协助实机验证。 |
| **4. 明确不支持或受硬件物理限制（Unsupported）** | **HarmonyOS NEXT 原生系统**、**Android 8.1 及以下（API <= 27）**、**OxygenOS 11 Oplus 通道**、**realme UI Go / S / T / R Edition Oplus 通道**、**受保护 DRM / `FLAG_SECURE` 内容捕获**、**物理 60 Hz 面板与 60 Hz 副屏突破上限**、**真 FSR 2 / FSR 3 游戏内时域超分及闭源 `Lossless.dll`** | 操作系统非 Android、低于 `minSdk = 28`、厂商精简服务、Android 平台硬安全边界或面板物理限制，明确不可支持且绝不绕过安全机制。 |

---

## 核心特性与成熟度区分

### 已完成且实机验证（仅限 OPPO Find N6 / ColorOS 17.0.1）

- **Oplus 免权限全局高刷锁定与双策略**：直接与 Oplus 显示模式服务交互，支持 `120 / 90 / 60 Hz` 与 `智能自动`；提供强锁模式（140 级）与温控友好模式（70 级），并支持实时物理 `Display.Mode` 核验与高优先级脏通道干净释放。
- **3 标签弹性悬浮药囊与折叠屏画廊排版**：聚焦「刷新率 / 监控 / 设置」三大高频入口，配备猫耳耳机 `Hz` 磁贴同款图标与弹性滑块切页动效；折叠屏展开态自动切换为 600dp 居中画廊与四列刷新率档位行，外接/虚拟显示器干扰已过滤。
- **实时 FPS 悬浮窗、波形曲线、后台录制与 CSV 导出**：280 ms 高频采样（始终显示实时数字，支持多候选 SurfaceFlinger 图层回退探测与 `specialUse` 前台服务录制保活）；悬浮窗**竖屏顶部居中、横屏自动移至左上角**且避开状态栏时钟；支持平均帧 / 1% Low / 最低帧 / 峰值温度统计、历史回放及一键导出 UTF-8 BOM CSV 至 `Download/SmoothNya/`。
- **可选 Shizuku / Root 常态化授权与 ADFR 3.0 防硬件 1 Hz**：默认零权限开箱即用；折腾用户可在设置页开启 Shizuku 或 Root（默认关闭）常态化授权并一次性写入 `WRITE_SECURE_SETTINGS`；仅对具备 `oplus_vrr_service` 的 LTPO OLED 启用 ADFR 防降帧并在切回自动/省电时自动还原。
- **分应用刷新率规则、快捷磁贴、零通知省电联动与极致瘦身（约 `900 KB`）**：无障碍服务声明 `canRetrieveWindowContent="false"` 且零轮询；通过 `JobScheduler` 的 `TriggerContentUri` 监听省电模式，零常驻通知；发布 APK 剥离未使用 `.so` 与多余依赖，体积约 `900 KB`（0 个 `.so` 文件）。

### 已完成代码与自动化测试 · 待真机验证（v2.0.0–v2.1.0 扩展）

- **独立「亮度」标签与跨厂商防偷降亮度锁定（`BrightnessLockController` + `BrightnessGuardService` + `BrightnessTileService`）**：底部悬浮药囊提供独立「亮度」主标签（`刷新率 / 亮度 / 监控 / 设置`）与控制中心「亮度锁定」快捷磁贴；参考 `Tideo-Auto-Brightness` (MIT) 与 AOSP `BrightnessUtils` HLG 对数曲线，直接监听与回读真实 `Settings.System.SCREEN_BRIGHTNESS`（支持自动与手动 `255 / 1023 / 2047 / 4095 / 8191 / 16383` 面板满程校准及无损「同步当前」）；授权 Shizuku/Root 后支持每 `1.8 s` 解析 `dumpsys display` 真实 `mScreenBrightness` 并通过 `cmd display set-brightness` 强力拉回暗中降亮；可选开启「防应用窗口降亮（HLG 校准 `1x1` 透明锚点）」与「禁用极暗模式」；触发系统硬件温控限亮（`brightnessMaxReason`）时如实提示上限且绝不破坏硬件温控保护。
- **8 级权限后端与零静默提权（`:core`）**：统一协调 `NORMAL_SDK`、`WRITE_SETTINGS`、`SECURE_SETTINGS`、`WIRELESS_ADB`（API 30+ 本地 TLSv1.3/SPAKE2 纯 Java 客户端）、`SHIZUKU`、`DHIZUKU`（严格遵循 AOSP 11 键全局白名单）、`ROOT`（默认关闭，仅显式开启后探测）与 `READ_ONLY`；支持一次性 `pm grant WRITE_SECURE_SETTINGS` 后优先使用低开销非常驻通道。
- **7 阶段回退引擎、原子快照与 Ed25519 兼容库（`:core`）**：所有状态变更严格执行 `Probe -> Plan (13 维评分) -> Snapshot (fsync 原子落盘 + ABSENT 建模) -> Apply -> Verify (拒绝仅凭 exit:0 或未核验 norm70_null:ok) -> Monitor -> Restore (LIFO 逆序 + 防覆盖用户外部修改)`，内置熔断器、TTL 失败缓存与防循环机制；内置兼容库支持 fail-closed Ed25519 验签与纯数据 Schema 审计。
- **29 个厂商适配器与跨厂商刷新率引擎（`:core`）**：覆盖 Oplus 4 分支、Samsung One UI（严格 `0/1/2` 枚举 + `SemFloatingFeature` + `IRefreshRateToken` 租约）、Xiaomi/Redmi/POCO（MIUI / HyperOS 1/2/3 双键快照路由）、vivo/iQOO（`vivo_screen_refresh_rate_mode` + 能力门控 `rms` Binder）及 17 个零虚构私有键的标准 AOSP 适配器；主动拦截 HarmonyOS NEXT 并规避 Lenovo ZUI 误写问题。
- **7 级最小影响面分辨率引擎（`:core`）**：优先按应用级 `cmd game set --downscale`（严格区分 Android 13 英文模式词与 Android 14+ 数字模式），仅在显式允许时触及全局逻辑 `wm size / density`，强制偶数保比例、`density >= 72` 下限、写前快照与 **15 秒倒计时确认自动回滚**，并如实区分逻辑分辨率与游戏实际渲染分辨率。
- **免 Root 实时空间超分与 C++17 原生 GPU 管线（`:core` + `:native-gfx`）**：基于 `MediaProjection`（API 34+ 单应用任务捕获与 `VirtualDisplay.resize()`）+ 零拷贝 `AHardwareBuffer`（API 31+ `AHardwareBuffer_getId()` LRU 缓存，保留 UBWC/AFBC），主路径采用动态 `dlopen` 加载的 **Vulkan 1.1 Compute**，失败或 `VK_ERROR_DEVICE_LOST` 时无崩溃自动降级至 **OpenGL ES 3.2**（HWUI 安全 EGL + 有符号 `GL_RGBA16F` FBO 池）；内置 **AMD FSR 1.0 (EASU+RCAS)**、**AMD FidelityFX CAS**、**Anime4K 2-Pass CReLU**、**Lanczos-2**、**Catmull-Rom Bicubic** 与 **Bilinear**，并配备自捕获死循环检测与 `FLAG_SECURE` 自动暂停保护。
- **迟滞温控调度与折叠屏姿态隔离（`:core`）**：`PerformanceGovernor` 在过热或帧超时时按 `FULL_ENHANCED -> FRAMEGEN_PAUSED -> SR_REDUCED -> NATIVE_BYPASS` 逐级平滑降档（临界高温零延迟直通，不可读传感器严格返回 `N/A`）；`FoldableDisplayCoordinator` 按 `(displayId, uniqueId, posture)` 严格隔离多屏配置。

### 实验性功能 · 默认关闭 · 待真机验证

- **基准门控轻量神经超分（`ncnn_upscaler`）**：支持 `FSRCNN-2x` / `ESPCN-2x` / `FSRCNNX-2x`，可选通过 `-DSMOOTHNYA_NCNN_DIR` 链接 BSD-3-Clause Tencent `ncnn` Vulkan FP16（默认构建内置零外部依赖 C++17 回退运行时）；启用前强制通过 `benchmarkModelMs()` 实测耗时与 NaN/Inf 校验门控，不达标则拒绝开启并退回空间超分。
- **100% 原创 GPL-3.0 金字塔光流插帧引擎（`FrameGenerationEngine` / `optical_flow_fg`）**：与刷新率及超分模块完全解耦隔离；实现 3 级高斯金字塔、双向 SAD+LK 亚像素光流、前后一致性遮挡检测、256-bin 切镜旁路、8x8 FNV-1a 重复帧过滤、前向 Splatting 运动补偿合成与 Mali subgroup-16 安全着色器描述符；严格区分 `sourceFps` / `captureFps` / `generatedFps` / `presentedFps` / `displayHz` 五项真实指标，绝不将简单线性混合冒充插帧，并内置延迟、抖动、连续失败与温控自动熔断。

---

## 权限、系统限制与授权说明

SmoothNya 遵循**零静默提权**原则：任何新增权限或特权通道均需用户显式确认，未授权时自动限定在当前已具备的最低权限集合内运行。

| 能力 / 通道 | 所需权限或方式 | 适用场景与真实边界 |
| --- | --- | --- |
| Oplus 基础全局锁帧 | 默认无需额外权限 | 目前仅在 **OPPO Find N6 (ColorOS 17.0.1)** 实机验证免权限生效；ColorOS 16 / 16.1 待实测验证 |
| 标准系统设置回退 | `WRITE_SETTINGS`（可选） | 写入标准 `Settings.System`（`min_refresh_rate` / `peak_refresh_rate`），多数 OEM 调度器可能覆盖，强制经 `Display.Mode` 核验 |
| 持久化高阶设置与 `IWindowManager` | `WRITE_SECURE_SETTINGS`（可选，重启保留） | 通过电脑 ADB 或已授权的 Shizuku / Wireless ADB 一次性授予，授予后优先替代常驻 Shizuku 通道 |
| 特权 Shell / `cmd game` / ADFR 3.0 / OEM Binder 代理 | Shizuku 或 Wireless ADB（API 30+，可选） | 用于 ADFR 3.0 防硬件 1 Hz、`cmd game set`、ColorOS 16+ 兜底、Samsung 令牌租约与 vivo `rms` 通道 |
| Device Owner 受限辅助 | Dhizuku（可选） | 严格限定于 AOSP 11 键全局白名单（主要可用于辅助开启 `adb_wifi_enabled`），**无法**直接修改刷新率或执行 `cmd game` / `wm` |
| Root 通道 | `su`（**默认关闭**，需用户显式开启 Opt-In） | 未开启前永不探测或触发 Superuser 弹窗；开启后仍处于最低优先级并受同样快照与回滚约束 |
| 分应用刷新率规则 | 无障碍服务（可选） | 仅订阅窗口切换事件，声明 `canRetrieveWindowContent="false"`，无法读取屏幕内容 |
| 实时空间超分 / 实验性光流预览 | `MediaProjection` 会话授权（可选） | 严格遵守 Android 14+ 单应用捕获与 `FLAG_SECURE` / DRM 硬件红线 |

通过电脑 ADB 一次性授予 `WRITE_SECURE_SETTINGS`（重启保留）：

```bash
adb shell pm grant com.hzlock.coloros android.permission.WRITE_SECURE_SETTINGS
```

### Android 13+ 侧载「受限设置」与 ColorOS 后台保活

- **解锁侧载无障碍开关（Android 13+）**：前往系统 **「设置 -> 应用管理 -> 丝滑喵」**，点击右上角菜单选择 **「允许受限设置」** 并验证身份后，即可在无障碍设置中启用 **「丝滑喵 · 分应用刷新率」**。
- **ColorOS 后台保活**：如需开机自动恢复、省电模式联动或在命中 Token 绑定通道时维持锁帧，请前往系统电池与权限设置为「丝滑喵」开启 **允许自启动**、**允许后台行为** 并关闭 **电池优化**。

---

## 技术文档索引

| 文档 | 内容摘要 |
| --- | --- |
| [`RESEARCH.md`](RESEARCH.md) | 22 个上游开源仓库（含 AOSP `frameworks/base` 与 `frameworks/native`）源码级机制、缺陷与 GPL-3.0 协议审计 |
| [`ARCHITECTURE.md`](ARCHITECTURE.md) | `v1.4.4` 既有代码审计、多模块架构拓扑、7 阶段核心管线与图形/插帧解耦设计 |
| [`COMPATIBILITY.md`](COMPATIBILITY.md) | **API 28–37 系统接口矩阵**、**29 个厂商适配器矩阵**、**五大移动 GPU 家族矩阵**与**功能成熟度分级表** |
| [`PERMISSION_BACKENDS.md`](PERMISSION_BACKENDS.md) | 8 级权限后端优先级、能力矩阵、一次性 `WRITE_SECURE_SETTINGS` 授权流、Dhizuku 真实边界与 Wireless ADB 流控 |
| [`FALLBACK_ENGINE.md`](FALLBACK_ENGINE.md) | 7 阶段回退引擎、13 维策略评分、真实性核验护栏、稳定性熔断、原子快照与防外部修改冲突恢复 |
| [`SUPER_RESOLUTION.md`](SUPER_RESOLUTION.md) | 免 Root `MediaProjection` 捕获、零拷贝 `AHardwareBuffer`、Vulkan 1.1 / GLES 3.2 超分数学公式与移动 GPU 缺陷规避 |
| [`FRAME_GENERATION.md`](FRAME_GENERATION.md) | 实验性原创金字塔光流插帧、基准门控 NCNN 轻量神经超分、5 指标真实帧率标准、熔断机制与实机验证清单 |
| [`SECURITY.md`](SECURITY.md) | 零静默提权、禁止削弱系统安全边界、`FLAG_SECURE`/DRM 红线、Ed25519 验签与纯数据 Schema 强制门禁 |
| [`TEST_REPORT.md`](TEST_REPORT.md) | 多模块自动化单元测试、NDK 交叉编译与发布检验报告（由最终测试流水线生成） |
| [`CHANGELOG.md`](CHANGELOG.md) | 从 `v1.4.0` 到 `v2.0.0`（含 M1–M10 全里程碑）的完整版本变更记录 |
| [`THIRD_PARTY_NOTICES`](THIRD_PARTY_NOTICES) | 全部 GPL-3.0 兼容上游算法/规范的许可证归属与版权声明 |

---

## 本地构建与自动化 CI

### 构建环境要求

- **JDK 17**（Temurin / OpenJDK 17）
- **Android SDK**：
  - `platforms;android-35`（`compileSdk = 35`，`minSdk = 28`）
  - `build-tools;35.0.0`
  - `ndk;27.3.13750724`
  - `cmake;3.31.6`
- 仓库内置 Gradle Wrapper（Gradle `8.11.1` / AGP `8.7.3` / Kotlin `2.0.21`），无需手动预装 Gradle。

### Linux / macOS

```bash
export ANDROID_HOME=/path/to/android-sdk
chmod +x ./gradlew ./build.sh

# 1. 运行全模块单元测试（:core / :native-gfx / :app）
./gradlew :core:testDebugUnitTest :native-gfx:testDebugUnitTest :app:testDebugUnitTest --no-daemon

# 2. 编译、对齐并签名 Release APK（输出至仓库根目录 SmoothNya-Universal.apk）
./build.sh
```

### Windows (PowerShell)

```powershell
$env:ANDROID_HOME = "C:\path\to\android-sdk"

# 1. 运行全模块单元测试（:core / :native-gfx / :app）
.\gradlew.bat :core:testDebugUnitTest :native-gfx:testDebugUnitTest :app:testDebugUnitTest --no-daemon

# 2. 编译、对齐并签名 Release APK（输出至仓库根目录 SmoothNya-Universal.apk）
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

> **可选 Tencent `ncnn` Vulkan SDK 编译开关**：默认构建零外部二进制依赖；如需在本地交叉编译时启用上游 `BSD-3-Clause` Tencent `ncnn` Vulkan FP16 运行时，可向 CMake 传递 `-DSMOOTHNYA_NCNN_DIR=/path/to/ncnn-android-vulkan`。

### GitHub Actions 自动化流水线

[`.github/workflows/build.yml`](.github/workflows/build.yml) 采用 Node 24 原生 Actions（`checkout@v7`、`setup-java@v6`、`upload-artifact@v7`，零警告），每次推送或 Pull Request 自动执行：

1. 自动补齐 Android SDK API 35、Build-Tools `35.0.0`、NDK `27.3.13750724` 与 CMake `3.31.6`；
2. 执行仓库合规审计（仅放行 `gradle/wrapper/gradle-wrapper.jar`，严禁任何其他 `.jar`、`.dex`、`.smali`、`Lossless.dll`、`*.dll`、`oplus-services*`、`oplus-framework*`）；
3. 先行运行全模块单元测试（`:core`、`:native-gfx`、`:app`），全部通过后再执行 `./build.sh` 编译并校验签名；
4. 自动从 `app/build.gradle.kts` 解析 `versionName`，在推送至 `main` / `master` 或 `v*` 标签时发布或更新 GitHub Release，并附带固定签名的 `SmoothNya-Universal.apk` 与 `SHA256SUMS.txt`（支持直接覆盖升级）。

---

## 工程结构

```text
.
├── settings.gradle.kts                         # Gradle 多模块根配置 (:core, :native-gfx, :app)
├── build.gradle.kts                            # AGP 8.7.3 + Kotlin 2.0.21 根配置
├── AndroidManifest.xml                         # 统一应用清单 (minSdk 28, targetSdk 35)
├── build.sh / build.ps1                        # Linux/macOS 与 Windows 一键编译签名脚本
├── .github/workflows/build.yml                 # GitHub Actions CI（测试、编译、签名、自动 Release）
├── assets/
│   └── mascot_icon.svg                         # 丝滑喵矢量图标源码
├── app/                                        # :app 应用模块（映射既有 src/ 与 res/ + 扩展 UI 与回归测试）
│   ├── build.gradle.kts                        # 版本配置 (versionName 2.0.0)、签名与模块依赖
│   └── src/
│       ├── main/java/com/hzlock/coloros/ui/    # HyperUiKit 与 v2.0.0 扩展界面/服务
│       └── test/                               # LegacyBaselineRegressionTest 回归测试
├── src/ & res/                                 # 完整保留的 v1.4.4 既有界面、Oplus 通道与 Shizuku 桥接
├── core/                                       # :core 核心平台与编排库（纯 Java 17 + 完整单元测试）
│   └── src/main/
│       ├── assets/compat_db_v1.json            # 版本化、支持 Ed25519 验签的纯数据兼容库基线
│       └── java/com/hzlock/coloros/core/
│           ├── permission/                     # 8 级权限后端与 BackendManager
│           ├── engine/                         # CapabilityEngine / StrategyResolver / FallbackEngine / VerificationEngine
│           ├── recovery/                       # SnapshotManager / FileSnapshotStore / RecoveryManager
│           ├── compatdb/                       # CompatDatabase / CompatDbMigrator / CompatDbSignatureVerifier
│           ├── vendor/                         # VendorRegistry 与 29 个厂商适配器
│           ├── refresh/                        # 跨厂商 RefreshRateEngine 与 5 通道 RefreshMetrics
│           ├── resolution/                     # 7 级最小影响面 ResolutionEngine 与 15 秒回滚会话
│           ├── display/                        # FoldableDisplayCoordinator 多屏/折叠屏姿态隔离
│           ├── superres/                       # 免 Root SuperResolutionEngine / MediaProjection / 自捕获环检测
│           ├── governor/                       # PerformanceGovernor 迟滞温控调度与真实传感器读取
│           └── framegen/                       # 实验性原创金字塔光流 FrameGenerationEngine（隔离运行）
├── native-gfx/                                 # :native-gfx 原生图形库（C++17 / NDK 27 / CMake 3.31；默认发布 APK 已解耦瘦身至 ~900 KB，模块保留于仓库供单测与扩展）
│   └── src/main/
│       ├── cpp/
│       │   ├── CMakeLists.txt                  # libsmoothnya_gfx.so 构建配置（零链接期 Vulkan 依赖）
│       │   ├── gpu_probe.{h,cpp}               # 动态 dlopen Vulkan / HWUI 安全 EGL 探测与 GPU 缺陷识别
│       │   ├── vulkan_pipeline.{h,cpp}         # Vulkan 1.1 Compute（3 帧环、PipelineCache、AHB LRU）
│       │   ├── gles_pipeline.{h,cpp}           # OpenGL ES 3.2 自动降级（程序缓存、RGBA16F FBO 池）
│       │   ├── sr_algorithms.{h,cpp}           # FSR 1.0 (EASU+RCAS)、CAS、Anime4K、Lanczos-2、Bicubic
│       │   ├── sr_shaders.h                    # GLSL 450 Compute & ESSL 3.20 Fragment 着色器源码
│       │   ├── ncnn_upscaler.{h,cpp}           # 基准门控轻量神经超分（可选链接 Tencent ncnn）
│       │   ├── optical_flow_fg.{h,cpp}         # 原创 GPL-3.0 金字塔光流插帧与 Mali subgroup-16 规避
│       │   └── smoothnya_gfx_jni.cpp           # JNI 桥接与崩溃/设备丢失自动降级保护
│       └── java/com/hzlock/coloros/nativegfx/  # NativeGfxBridge / NativeNeuralSrBridge / NativeFrameGenBridge
└── docs (*.md, THIRD_PARTY_NOTICES)            # 技术文档、兼容矩阵、安全模型、测试报告与合规声明
```

---

## 作者

- **TingYuNya** — [https://github.com/TingYuNya](https://github.com/TingYuNya)
- 项目仓库：[https://github.com/TingYuNya/SmoothNya](https://github.com/TingYuNya/SmoothNya)

---

## 开源协议

本项目基于 **GNU General Public License v3.0 (GPL-3.0)** 协议开源，完整条款请参阅 [`LICENSE`](LICENSE)，第三方开源算法与规范归属请参阅 [`THIRD_PARTY_NOTICES`](THIRD_PARTY_NOTICES)。
