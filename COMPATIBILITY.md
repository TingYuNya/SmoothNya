# SmoothNya 兼容性矩阵与能力边界说明 (`COMPATIBILITY.md`)

> **真实性披露原则（Truthfulness Policy）**
>
> 本项目严格区分**作者本人真机实测结果**与**基于公开源码审计、AOSP 规范及 JVM/NDK 自动化单元测试的理论/实验实现**，绝不以单一测试机推演“全品牌全版本已适配”。
>
> 截至 **SmoothNya v2.0.0**：
> - **唯一完成作者本人真机实测验证的设备**：**OPPO Find N6 卫星通信版（`PLP120`，ColorOS 17.0.1 / Android 17 / API 37）**，且已验证范围严格限定为 **Oplus 刷新率锁定（`120 / 90 / 60 Hz` 与智能自动）、折叠屏内外双屏折合切换状态同步、可选 Shizuku 关闭 ADFR 3.0 硬件 1 Hz 静态降帧、分应用无障碍规则、控制中心快捷磁贴与省电联动**。
> - **已知问题 / 部分支持**：**OPPO Find X8 Ultra（ColorOS 16.1 / API 36）** 在 `v1.4.2` 上开启强锁 120 Hz 时界面无报错但屏幕实际仍停留在 60 Hz。`v1.4.3`–`v2.0.0` 新增的多通道自适应升级与 ColorOS 16+ UID-2000 `peak_refresh_rate=1` 策略（强制经由 `VerificationEngine` 核验物理 `Display.Mode`）**仍待真机实测验证**。
> - **其余全部 28 个厂商适配器、API 28–36 运行时路径、Vulkan 1.1 / GLES 3.2 超分（FSR 1.0 / CAS / Anime4K）、基准门控 NCNN 轻量神经超分、原创金字塔光流插帧、Wireless ADB、Dhizuku、Root 与 7 级分辨率引擎**，目前均处于 **已完成代码实现与自动化单元测试 / 待真机验证（`理论兼容` / `实验性` / `未测试`）** 状态。

---

## 1. 兼容分级标准

| 分级标识 | 代码枚举 (`VerificationStatus`) | 严格定义 |
| --- | --- | --- |
| **已验证** | `VERIFIED` | 经作者本人在物理真机上实际运行并核验生效的特定机型、ROM 版本与功能子集。 |
| **部分支持** | `PARTIAL` | 存在已知机型/版本失效反馈或受限条件，已提供多通道回退/兜底策略，但仍待真机复测确认。 |
| **理论兼容** | `THEORETICAL` | 基于公开 AOSP 源码、上游 MIT/Apache-2.0/GPL 开源项目源码审计或 Oplus 统一框架接口分析完成代码与单元测试，尚未经过作者真机实测。 |
| **未测试** | `UNTESTED` | 适配器已注册，仅使用标准 AOSP `DisplayModeDirector` / `cmd game` / 公开 SDK 路径（零虚构私有键），尚未取得该 OEM 实机数据。 |
| **实验性** | 独立标记 (`EXPERIMENTAL`) | 默认关闭、需用户显式开启的高风险或高算力管线（如外部光流插帧、基准门控神经超分），仅完成代码与单元测试，待真机验证。 |
| **不支持** | `UNSUPPORTED` | 因操作系统非 Android、最低 SDK 限制、厂商移除核心服务、Android 平台安全边界或物理面板硬件上限而明确无法支持。 |

---

## 2. Android API 28 (Android 9) 至 API 37 (Android 17) 系统接口兼容矩阵

SmoothNya v2.0.0 采用 `minSdk = 28`、`compileSdk = 35`、`targetSdk = 35`，并在运行时动态反射与版本分支兼容至 `API 37 (Android 17)`。下表按 AOSP `frameworks/base` 与 `frameworks/native` 源码核验结果列出各系统接口的可用性与 SmoothNya 降级行为：

| Android 版本 (API) | `WindowInsetsController` | `Display.Mode` & 备选刷新率 | `Surface.setFrameRate` | `ARR` (`Display.hasArrSupport`) | `GameManagerService` (`cmd game`) | `MediaProjection` 单应用捕获 | `ThermalStatus` (`PowerManager`) | `AHardwareBuffer` 零拷贝 | `Wireless ADB TLS` | SmoothNya 实机验证状态 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **Android 9 (API 28)** | 不支持（回退传统 `systemUiVisibility`） | 基础 `Display.Mode`（无 `getAlternativeRefreshRates`） | 不支持（回退 `LayoutParams.preferredRefreshRate`） | 不支持 | 不支持 | 仅整屏捕获（无单应用任务捕获） | 不支持（只读 `/sys/class/thermal/` 与电池温度回退） | 支持 `fromHardwareBuffer` 与 Vulkan AHB 扩展；无 `getId()`，采用单帧瞬时导入不缓存指针 | 不支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 10 (API 29)** | 不支持（回退传统 `systemUiVisibility`） | 基础 `Display.Mode` | 不支持（回退 `LayoutParams.preferredRefreshRate`） | 不支持 | 不支持 | 仅整屏捕获 | 支持 `getCurrentThermalStatus()` 与监听 | 同 API 28（无 `AHardwareBuffer_getId()`，禁止裸指针缓存） | 不支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 11 (API 30)** | 支持 | 基础 `Display.Mode` | 支持 2 参数重载（`DEFAULT` / `FIXED_SOURCE`） | 不支持 | 不支持 | 仅整屏捕获 | 支持 | 同 API 28（无 `AHardwareBuffer_getId()`，采用单帧安全释放） | **开始支持**（本地 TLSv1.3 + SPAKE2 配对） | 已完成代码与单元测试 / **待真机验证**（ColorOS 11 待验证；OxygenOS 11 不支持 Oplus 通道） |
| **Android 12 (API 31)** | 支持 | **新增** `Mode.getAlternativeRefreshRates()` | **新增** 3 参数重载（`changeFrameRateStrategy`） | 不支持 | 引入基础 Game Mode API（`cmd game set` 尚未稳定） | 仅整屏捕获；引入 `BLOCK_UNTRUSTED_TOUCHES` 触摸拦截边界 | 支持 | **新增 `AHardwareBuffer_getId()`**，启用 12 槽安全 LRU 缓存（按 `(id, role)` 与尺寸校验） | 支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 12L (API 32)** | 支持 | 支持 `getAlternativeRefreshRates()`，增强折叠屏/大屏支持 | 支持 3 参数重载 | 不支持 | 基础 Game Mode API | 仅整屏捕获；受 `BLOCK_UNTRUSTED_TOUCHES` 约束 | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 13 (API 33)** | 支持 | 支持 `getAlternativeRefreshRates()` | 支持 3 参数重载 | 不支持 | **支持 `cmd game set`**（**强制英文模式词**：`--mode performance\|battery`，仅限 `CATEGORY_GAME`，重启生效） | 仅整屏捕获；新增侧载 APK「受限设置」无障碍限制 | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 14 (API 34)** | 支持 | 支持 `getAlternativeRefreshRates()` | **新增** `clearFrameRate()` | 不支持 | **语法变更为数字模式**（`--mode 1\|2\|3\|4`，可省略走自定义模式） | **新增单应用任务捕获**（`createConfigForUserChoice()`、`RECORD_CONTENT_TASK`）；强制先授权后启 `MEDIA_PROJECTION` FGS、必须先 `registerCallback()`、单次令牌复用需 `VirtualDisplay.resize()` | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 15 (API 35)** | 支持（默认强制 Edge-to-Edge） | **新增**合成 ARR 模式（`Mode.isSynthetic()`） | 支持 `setFrameRate` / `clearFrameRate` | **新增** `Display.hasArrSupport()` 与 `getSuggestedFrameRate()` | 支持数字模式；AOSP 默认启用 `GameDefaultFrameRateOverride`（60 Hz 默认游戏上限，可用 `cmd game set --fps` 覆盖） | 支持单应用任务捕获与全套 API 34+ 生命周期约束 | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | 已完成代码与单元测试 / **待真机验证** |
| **Android 16 (API 36)** | 支持（Edge-to-Edge） | 支持物理与合成 ARR 模式 | **新增** `FRAME_RATE_COMPATIBILITY_GTE` 与 `FrameRateParams` | 支持 `hasArrSupport()` | 支持数字模式（注：ColorOS 16 UID-2000 `cmd display set-user-preferred-display-mode` 会抛 `SecurityException`） | 支持单应用任务捕获与 `FLAG_SECURE` 硬件脱敏 | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | **部分支持 / 待真机验证**（OPPO Find X8 Ultra ColorOS 16.1 已知问题待复测） |
| **Android 17 (API 37)** | 支持（Edge-to-Edge） | 支持物理与合成 ARR 模式 | 支持 | 支持 `hasArrSupport()` | 支持数字模式 | 支持单应用任务捕获与 `FLAG_SECURE` 硬件脱敏 | 支持 | 支持 `AHardwareBuffer_getId()` LRU 缓存 | 支持 | **已验证（仅限 OPPO Find N6 / ColorOS 17.0.1 Oplus 刷新率锁定、折叠屏切换与 Shizuku ADFR 3.0 防 1 Hz）**；其余新模块待真机验证 |

### 关键 Android 平台行为边界（AOSP 源码核验）

1. **`DisplayModeDirector` 优先级冲突**：AOSP 将 `Settings.System.min_refresh_rate` 置于 Priority 3，低于应用自身请求（Priority 5–7）、低电量模式（Priority 18）和高温保护（Priority 20）。因此仅写入 `min_refresh_rate` 在许多设备上会被应用自身的 60 Hz 请求或省电策略覆盖，SmoothNya 一律采用 `min=0.0 -> peak -> min` 安全写序并通过物理 `Display.Mode` 回读核验真实生效状态。
2. **`IWindowManager` 与 `wm size / density` 边界**：`setForcedDisplaySize` 与 `setForcedDisplayDensityForUser` 仅需 `WRITE_SECURE_SETTINGS`（重启持久），但 AOSP 强制 `density >= 72` 且写入会持久化至 `display_settings.xml`。SmoothNya 在 `ResolutionEngine` 中强制执行偶数像素保比例、密度下限检查、写前原子快照与 **15 秒倒计时确认自动回滚**。
3. **`MediaProjection` 与 `FLAG_SECURE`**：AOSP `MediaProjectionManagerService.canProjectSecureVideo()` 硬编码 `return false;`，任何声明 `FLAG_SECURE` 或 DRM 保护的窗口都会被 SurfaceFlinger 脱敏为黑帧。SmoothNya 绝不绕过 `FLAG_SECURE`，也不将 `FLAG_SECURE` 错误施加在自身预览层上（避免 MediaTek / OEM 机型黑屏自捕获死循环）。

---

## 3. 29 个厂商适配器（VendorAdapter）兼容矩阵

`com.hzlock.coloros.core.vendor.VendorRegistry` 共注册 **29 个厂商/ROM 适配器**。核心设计准则：**零虚构 OEM 私有 Settings 键、零盲目写探测未知 Binder 服务、所有未实测适配器严格标注真实状态**。

### 3.1 Oplus 系（4 个适配器）

| # | `VendorId` | 显示名称 | 兼容分级 | 核验接口 / 策略路径 | 关键限制与说明 |
| --- | --- | --- | --- | --- | --- |
| 1 | `OPPO_COLOROS` | OPPO ColorOS | **已验证（仅 Find N6 ColorOS 17.0.1）**；**部分支持（Find X8 Ultra ColorOS 16.1）**；其余机型与版本 **理论兼容** | `oplusscreenmode` / `opposcreenmode`（实时探测 `IBinder.getInterfaceDescriptor()`，Strong 140 / Token 140 / NearFlash 150 / Normal 70 / MEMC 21 / FOD 130 / Legacy 11）、`oplus_vrr_service`（ADFR 2.0/3.0）、ColorOS 16+ UID-2000 `system/peak_refresh_rate=1`（需 Shizuku/Wireless ADB + 物理 `Display.Mode` 核验）、AOSP 回退 | 仅 **OPPO Find N6 卫星通信版 (`PLP120`, ColorOS 17.0.1 / API 37)** 完成作者真机验证。**Find X8 Ultra (ColorOS 16.1)** 在 `v1.4.2` 曾停留 60 Hz，`v1.4.3–v2.0.0` 多通道升级与 `peak_refresh_rate=1` 待实测复核。`norm70_null:ok` 绝不单独作为锁帧成功依据；部分 144 Hz OLED 开启单脉冲类 DC 调光会封顶 120 Hz；硬编码事务号（`4/11/13/16/18/21/31`）在 `compat_db_v1.json` 中标记 `pendingReverify=true`。 |
| 2 | `ONEPLUS_COLOROS` | OnePlus ColorOS | **理论兼容**（已完成代码与单元测试 / 待真机验证） | 同 Oplus 统一显示框架路径（国行一加 ColorOS，基于 `oplusscreenmode` 与 `ro.oplus.pipeline_key=CN` 识别） | 未经作者实机验证；依赖运行时实时探测 `oplusscreenmode` 描述符与 `Display.Mode` 核验。 |
| 3 | `ONEPLUS_OXYGENOS` | OnePlus OxygenOS | OxygenOS 12–15 **理论兼容**；OxygenOS 16 **部分支持**；**OxygenOS 11 Oplus 通道明确 `不支持`** | 合并后版本（OxygenOS 12+）走 Oplus 统一框架路径 + AOSP 回退 | **OxygenOS 11（Android 11）** 位于一加合并 ColorOS 底层框架之前，系统无 `oplusscreenmode` / `opposcreenmode` 服务，`OplusVendorAdapter.isOplusBinderPathAllowed()` 明确将其排除。 |
| 4 | `REALME_UI` | realme UI | 完整版 realme UI 3–6 **理论兼容**；realme UI 2.0 / 7.0 **部分支持**；**Go / S / T / R Edition Oplus 通道明确 `不支持`** | 完整版 realme UI 走 Oplus 统一框架路径 + AOSP 回退 | **realme UI Go / S / T / R Edition** 精简移除了 Oplus 显示调度服务，代码层明确禁止走 Oplus Binder 通道；realme UI 2.0 无 `oplus_vrr_service`，不支持 ADFR 防 1 Hz。 |

### 3.2 主流多厂商深度适配器（8 个适配器，均基于上游开源源码审计，待真机验证）

| # | `VendorId` | 显示名称 | 兼容分级 | 核验接口 / 策略路径 | 关键限制与说明 |
| --- | --- | --- | --- | --- | --- |
| 5 | `SAMSUNG_ONE_UI` | Samsung One UI | **理论兼容**（已完成代码与单元测试 / 待真机验证） | `Settings.Secure.refresh_rate_mode`（严格枚举：`0`=60 Hz 标准、`1`=自适应、`2`=高刷，**绝不写入字面 Hz**）、有序 `min/peak_refresh_rate`、`SemFloatingFeature` 只读 HFR 探测、Shizuku 会话级 `IDisplayManager.acquireRefreshRateMin/MaxLimitToken`（进程死亡自动释放） | 依据 `Adaptive-Hz` 与 `onehz` 源码审计实现。三星在 `refresh_rate_mode=0` 下会隐藏高刷显示模式，需缓存全集；三星键盘焦点切换需去抖防闪烁。 |
| 6 | `XIAOMI_MIUI` | Xiaomi MIUI | **理论兼容**（已完成代码与单元测试 / 待真机验证） | `Settings.Secure.user_refresh_rate`（主路由）+ `miui_refresh_rate` 备选回退，变更前强制**双键同时快照** | 依据 `Adaptive-Hz` 与 `onehz` 源码审计实现；需经 `Display.Mode` 实测校验以防系统 PowerKeeper / DisplayFeature 覆盖。 |
| 7 | `XIAOMI_HYPEROS` | Xiaomi HyperOS | **理论兼容**（已完成代码与单元测试 / 待真机验证） | HyperOS 1 路由至 `Settings.Secure.user_refresh_rate`；HyperOS 2 / 3 路由至 `Settings.Secure.miui_refresh_rate`；变更前强制双键快照 | 同上；通过系统属性 `ro.mi.os.version.name` 等识别主版本号，并保留双键互备回退。 |
| 8 | `REDMI` | Redmi | **理论兼容**（已完成代码与单元测试 / 待真机验证） | 同 Xiaomi MIUI / HyperOS 路由与双键快照策略 | 独立识别 `redmi` 品牌与机型，不与小米主品牌或 POCO 冲突。 |
| 9 | `POCO` | POCO | **理论兼容**（已完成代码与单元测试 / 待真机验证） | 同 Xiaomi MIUI / HyperOS 路由与双键快照策略 | 修正上游 `akihz` 遗漏 `poco` 识别的缺陷，独立匹配 `poco` 品牌/机型/指纹。 |
| 10 | `VIVO_ORIGINOS` | vivo OriginOS | **理论兼容**（已完成代码与单元测试 / 待真机验证） | `system/vivo_screen_refresh_rate_mode`（及可用时 `global` 镜像）、能力门控 `rms` Binder `tx=36` (FixRate) / `tx=24` (Release，**仅在检测到 `rms` 服务且已授权 Shizuku `BINDER_SHELL_PROXY` 时启用**） | 依据 `GameUpscaler` 源码审计实现。`rms` 事务号标记 `pendingReverify=true`，不支持纯 Root Shell 模式；OriginOS GameCube 可能忽略 AOSP `cmd game set`；绝不向 `secure/refresh_rate_mode` 盲写字面 Hz。 |
| 11 | `VIVO_FUNTOUCH_OS` | vivo Funtouch OS | **理论兼容**（已完成代码与单元测试 / 待真机验证） | `system/vivo_screen_refresh_rate_mode` + 能力门控 `rms`（若存在）+ AOSP 有序回退 | 海外版 Funtouch OS 路由，严禁盲目探测不存在的 `rms` 服务。 |
| 12 | `IQOO` | iQOO | **理论兼容**（已完成代码与单元测试 / 待真机验证） | 同 vivo OriginOS / Funtouch OS 策略与能力门控 `rms` 通道 | 独立识别 `iqoo` 品牌/机型，保留相同安全边界。 |

### 3.3 标准 AOSP 与诚实通用 OEM 适配器（17 个适配器，零虚构私有键，待真机验证）

以下 17 个适配器统一由 `AospGenericVendorAdapter` 驱动，**严格只使用经 AOSP 源码核验的公开与标准接口**：`Settings.System` 安全顺序写入（`min_refresh_rate=0.0 -> peak_refresh_rate -> min_refresh_rate`，`Locale.US` 浮点格式）、API 33+ `cmd game set`（按应用）以及零权限公开 SDK 窗口/Surface 刷新率提示。

| # | `VendorId` | 显示名称 | 兼容分级 | 核验接口 / 策略路径 | 关键限制与说明 |
| --- | --- | --- | --- | --- | --- |
| 13 | `AOSP` | AOSP | **理论兼容**（待真机验证） | 标准 AOSP `DisplayModeDirector` 有序写 + `cmd game set` + SDK 提示 | 受 AOSP `Vote` 优先级限制（`min_refresh_rate` 位于 Priority 3）。 |
| 14 | `GOOGLE_PIXEL` | Google Pixel | **理论兼容**（待真机验证） | 标准 AOSP `DisplayModeDirector` + `GameManagerService` + SDK 提示 | Android 15+ 默认 60 Hz 游戏上限可通过 `cmd game set --fps` 覆盖（需 Shizuku / Wireless ADB）。 |
| 15 | `LINEAGE_OS` | LineageOS | **理论兼容**（待真机验证） | 标准 AOSP 路径（通过 `ro.lineage.version` 识别） | 视具体机型内核/HWC 实现，须经物理 `Display.Mode` 核验。 |
| 16 | `NOTHING_OS` | Nothing OS | **理论兼容**（待真机验证） | 标准 AOSP 路径（识别 Nothing / CMF 品牌与版本属性） | 未实测；零私有键假设。 |
| 17 | `MOTOROLA` | Motorola MyUX / Hello UI | **理论兼容**（待真机验证） | 标准 AOSP 路径 | 未实测；零私有键假设。 |
| 18 | `SONY_XPERIA` | Sony Xperia | **理论兼容**（待真机验证） | 标准 AOSP 路径 | 未实测；部分 Xperia 4K/120 Hz 机型受 OEM 显示模式策略约束。 |
| 19 | `ASUS_ZENUI` | ASUS ZenUI | **理论兼容**（待真机验证） | 标准 AOSP 路径 | 未实测；零私有键假设。 |
| 20 | `ASUS_ROG_UI` | ASUS ROG UI | **理论兼容**（待真机验证） | 标准 AOSP 路径（区分 ROG 机型与 ZenUI） | 未实测；ROG 高于 120 Hz 档位（144/165 Hz）受系统 Armoury Crate 策略影响。 |
| 21 | `GENERIC_ANDROID` | Generic Android | **理论兼容**（待真机验证） | 通用非 HarmonyOS NEXT Android 兜底适配器（标准 AOSP 路径） | 当设备未命中其他 28 个适配器时自动承接；强制 `Display.Mode` 回读核验。 |
| 22 | `HONOR_MAGIC_OS` | HONOR MagicOS | **未测试**（已完成代码与单元测试 / 待真机验证） | 标准 AOSP 路径（零虚构 MagicOS 私有键） | 尚未获得真机样本，MagicOS 系统调度器可能覆盖标准 `min/peak_refresh_rate`。 |
| 23 | `HUAWEI_EMUI` | Huawei EMUI | **未测试**（已完成代码与单元测试 / 待真机验证） | 标准 AOSP 路径（零虚构 EMUI 私有键） | 仅针对基于 Android 的 EMUI；尚未真机测试。 |
| 24 | `HARMONYOS_APK_LEGACY` | HarmonyOS (Legacy APK) | **未测试**（仅限兼容 APK 的旧版 HarmonyOS 2/3/4） | 标准 AOSP 路径（仅限保留 AOSP 兼容层的旧版 HarmonyOS） | **仅适用保留 Android 兼容层的旧版 HarmonyOS；HarmonyOS NEXT 原生系统明确 `不支持` 并由 `VendorRegistry` 主动拦截拒绝。** |
| 25 | `NUBIA_MYOS` | nubia MyOS | **未测试**（待真机验证） | 标准 AOSP 路径 | 尚未真机测试；零私有键假设。 |
| 26 | `REDMAGIC_OS` | REDMAGIC OS | **未测试**（待真机验证） | 标准 AOSP 路径（与 nubia MyOS 区分识别） | 尚未真机测试；高刷游戏模式可能由系统独显/游戏空间接管。 |
| 27 | `LENOVO_ZUI` | Lenovo ZUI | **未测试**（待真机验证） | 标准 AOSP 路径 | **明确禁止写入 `secure/refresh_rate_mode`**，规避上游 `Adaptive-Hz` Issue #36 导致联想 ZUI 被误重置回“智能刷新率”的问题。 |
| 28 | `TECNO_HIOS` | TECNO HiOS | **未测试**（待真机验证） | 标准 AOSP 路径 | 联发科 / PowerVR 平台常见「接受写入但面板不切换」现象，必须依赖 `VerificationEngine` 物理模式校验识别 `NotHonoured`。 |
| 29 | `INFINIX_XOS` | Infinix XOS | **未测试**（待真机验证） | 标准 AOSP 路径 | 同 TECNO HiOS，依赖物理模式核验，绝不假报生效。 |

### 3.4 明确不支持（`UNSUPPORTED`）的系统、接口与硬件边界

以下场景在 SmoothNya 架构、兼容库 (`compat_db_v1.json`) 或操作系统底层均属于**明确不支持**：

1. **HarmonyOS NEXT 原生系统**：非 Android 操作系统，不包含 AOSP Runtime、Binder IPC、`DisplayManager`、`SettingsProvider` 与 Android APK 运行环境；`VendorRegistry.resolve()` 第一道门禁直接返回 `UNSUPPORTED`。
2. **Android 8.1 及以下（API <= 27）**：工程 `minSdk = 28`，无法安装运行。
3. **OxygenOS 11 Oplus 通道**：合并 ColorOS 框架前版本，无 `oplusscreenmode` / `opposcreenmode` 服务（`compat_db_v1.json` 标记 `UNSUPPORTED`）。
4. **realme UI Go / S / T / R Edition Oplus 通道**：入门精简版系统移除 Oplus 显示服务（`compat_db_v1.json` 标记 `UNSUPPORTED`）。
5. **受保护 DRM / `FLAG_SECURE` 内容捕获**：银行/认证界面、Widevine DRM 视频等受 Android 系统硬件安全边界保护，无法通过 `MediaProjection` 捕获（SurfaceFlinger 强制黑屏），SmoothNya 自动暂停至 `PAUSED_SECURE_CONTENT` 且绝不尝试绕过。
6. **物理 60 Hz 面板与 60 Hz 副屏突破上限**：软件无法让 60 Hz 硬件面板运行于 90/120 Hz（例如 OPPO Pad Air、realme Pad、OPPO Find N 初代 / Find N2 Flip / Find N3 Flip 的 60 Hz 外屏）。
7. **真 AMD FSR 2 / FSR 3 时域超分与游戏引擎内插帧**：外部捕获无法获取游戏内部 `RG16F` 运动矢量与 `D32F` 深度缓冲，`SuperResolutionEngine.isTrueFsr2Or3Supported()` 恒为 `false`。
8. **专有 `Lossless.dll` 与闭源签名 DLL**：与 GPL-3.0 协议冲突，代码库与 CI 审计均严禁引入。

---

## 4. 移动 GPU 家族兼容矩阵（`:native-gfx` / `libsmoothnya_gfx.so`）

`native-gfx/src/main/cpp/gpu_probe.cpp` 在运行时通过动态 `dlopen("libvulkan.so")` 与不破坏 HWUI 的 EGL 探测识别五大主流移动 GPU 家族，并按实证驱动缺陷应用针对性保护。**注：以下全部 5 个 GPU 家族的原生 C++17 管线均已完成交叉编译（`arm64-v8a` / `armeabi-v7a`）与主机单元测试，端到端真机 GPU 延迟与画质仍处于 `待真机验证` 状态。**

| 移动 GPU 家族 | PCI / Khronos `vendorID` 与识别规则 | Vulkan 1.1 Compute | OpenGL ES 3.2 | FP16 / `RGBA16F` 中间缓冲 | `AHardwareBuffer` 零拷贝导入 | 已知移动驱动缺陷与 SmoothNya 代码级规避 | 故障回退保障 | 验证状态 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **Qualcomm Adreno** (6xx / 7xx / 8xx) | `0x5143` / 渲染器含 `adreno`、`qualcomm` | 支持（主路径；3 帧环形队列 + `VkPipelineCache` UUID 校验） | 支持（自动回退） | 广泛支持 `VK_KHR_shader_float16_int8` 与 `RGBA16F` 存储/渲染缓冲 | 支持；严格要求 `CPU_READ_NEVER \| CPU_WRITE_NEVER` 以保留 UBWC 无损压缩；API 31+ 按 `AHardwareBuffer_getId()` LRU 缓存 | ESSL 3.20 严格要求 `#extension` 指令置于 `precision` 之前；已按规范排序全部 GLSL 源码 | Vulkan 失败或 `VK_ERROR_DEVICE_LOST` -> 自动降级 GLES 3.2 -> `NATIVE_BYPASS` | 已完成代码与单元测试 / **待真机验证** |
| **Arm Mali** (Bifrost / Valhall：G57 / G68 / G77 / G78 / G710 / G715) | `0x13B5` / 渲染器含 `mali`、`arm` | 支持（启用专用驱动缺陷门控） | 支持（自动回退；需防 `SurfaceTexture` 首帧停滞心跳） | 需先探测 `shaderStorageImageExtendedFormats`；缺失时安全退回 `RGBA8_UNORM`；GLES 下检验 `GL_EXT_color_buffer_half_float` | 支持；严格保留 AFBC 压缩标记；使用 UMA 兼容内存堆匹配（`DEVICE_LOCAL \| HOST_VISIBLE`） | 1. **Subgroup-16 缺陷 (`hasMaliWave16Quirk`)**：64 线程工作组对应 4 个 Wave 而非 2 个，光流着色器已改为动态按 `gl_SubgroupSize` 归约；<br>2. **`vulkanMemoryModel` 崩溃缺陷 (`disableVulkanMemoryModelQuirk`)**：强制禁用 `vulkanMemoryModel` 防止 Bifrost/Valhall 触发 `VK_ERROR_DEVICE_LOST`；<br>3. 不在非 Vulkan 1.3 驱动上链式查询 `VkPhysicalDeviceVulkan13Features`；<br>4. 规避 GLES 中 `textureGather(samplerExternalOES)` 兼容性问题 | 同上；着色器编译或 FBO 不完整时无崩溃降级至 `NATIVE_BYPASS` | 已完成代码与单元测试 / **待真机验证** |
| **Arm Immortalis** (G715 / G720 / G925) | `0x13B5` / 渲染器含 `immortalis`（代码归类 `ARM_MALI` 并继承全部 Arm 安全门控） | 支持（Vulkan 1.1–1.3 Compute） | 支持（自动回退） | 支持 FP16 与 `RGBA16F`（仍经运行时特性探测确认） | 支持 AFBC 零拷贝与 API 31+ `AHardwareBuffer_getId()` LRU 缓存 | 继承 Arm Mali 安全门控（动态 `gl_SubgroupSize` 归约、禁用 `vulkanMemoryModel`、UMA 安全内存选择、不链式注入未知 Vulkan 1.3 结构体） | Vulkan 异常 -> 自动降级 GLES 3.2 -> `NATIVE_BYPASS` | 已完成代码与单元测试 / **待真机验证** |
| **Imagination PowerVR** (Rogue / B-Series / D-Series) | `0x1010` / 渲染器含 `powervr`、`imagination` | 部分旧机型缺乏完整 Vulkan 1.1 计算或 AHB 扩展（由 `gpu_probe` 自动判定） | 支持（主要回退路径；严格验证 FBO 完整性） | 显式调用 `glCheckFramebufferStatus == GL_FRAMEBUFFER_COMPLETE` 验证 `GL_RGBA16F`，不支持时安全降级 `GL_RGBA8` | 支持 EGL `EGL_ANDROID_image_native_buffer` 导入；API 28–30 走单帧同步释放不缓存裸指针 | 创建 `VirtualDisplay` 时规避 `AUTO_MIRROR` / `PRESENTATION` 标志，防止 PowerVR 自捕获反馈死循环；MediaTek+PowerVR 平台刷新率写操作强制 `Display.Mode` 核验 | 无 Vulkan ICD 时 `dlopen` 返回失败并透明路由至 GLES 3.2，无链接期崩溃；GLES 不可用则 `NATIVE_BYPASS` | 已完成代码与单元测试 / **待真机验证** |
| **Samsung Xclipse** (920 / 940，AMD RDNA 移动架构) | `0x144D` / `0x1002` / 渲染器含 `xclipse`、`samsung`、`radeon` | 支持（完整 Vulkan 1.1+ Compute，Subgroup 32/64） | 支持（自动回退） | 支持 FP16（`VK_KHR_shader_float16_int8`）与 `RGBA16F` | 支持零拷贝 AHB 导入与 API 31+ LRU 缓存 | 持久化 `VkPipelineCache` 头部严格校验 `vendorID`、`deviceID` 与 `pipelineCacheUUID`，防止 Exynos OTA 驱动更新后缓存失效崩溃 | Vulkan 异常 -> 自动降级 GLES 3.2 -> `NATIVE_BYPASS` | 已完成代码与单元测试 / **待真机验证** |

> **零链接期 Vulkan 依赖与 HWUI 保护保障**：`CMakeLists.txt` 仅链接 `log`、`android`、`EGL`、`GLESv3` 与 `dl`，永不静态或直接链接 `libvulkan.so`；`GlesPipeline` 与 `gpu_probe` 永不调用 `eglTerminate(EGL_DEFAULT_DISPLAY)`，并完整保存恢复调用线程的 EGL 上下文，确保不破坏 Android 进程级 HWUI / RenderThread。

---

## 5. 功能成熟度分级表（Feature Maturity Matrix）

| 成熟度级别 | 模块 / 功能 | 覆盖范围与补充说明 |
| --- | --- | --- |
| **已完成且真机验证** | Oplus 全局高刷锁定（`120 / 90 / 60 Hz` 与智能自动） | 仅限 **OPPO Find N6 卫星通信版 (`PLP120`, ColorOS 17.0.1 / API 37)**；含强锁 140 级与温控友好 70 级策略 |
| **已完成且真机验证** | 折叠屏内外双屏切换状态同步 | 仅限 **OPPO Find N6 (`PLP120`, ColorOS 17.0.1)** 实机验证 |
| **已完成且真机验证** | 可选 Shizuku ADFR 3.0 关闭硬件 1 Hz 静态降帧与自动还原 | 仅限 **OPPO Find N6 (`PLP120`, ColorOS 17.0.1)** 实机验证 |
| **已完成且真机验证** | 分应用无障碍规则（零轮询、`canRetrieveWindowContent="false"`）、控制中心快捷磁贴、省电联动（`JobScheduler`）与开机恢复 | 仅限 **OPPO Find N6 (`PLP120`, ColorOS 17.0.1)** 实机验证 |
| **已完成代码与自动化测试（待真机验证）** | 8 级权限后端（`NORMAL_SDK`、`WRITE_SETTINGS`、`SECURE_SETTINGS`、`WIRELESS_ADB`、`SHIZUKU`、`DHIZUKU`、`ROOT`[默认关闭]、`READ_ONLY`）与一次性 `WRITE_SECURE_SETTINGS` 授权优先路由 | `:core` 实现 + 完整单元测试；零静默提权；`DhizukuBackend` 严格限定 AOSP 11 键白名单；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | 7 阶段回退引擎（`FallbackEngine`）、13 维策略评分（`StrategyResolver`）、真实性核验（`VerificationEngine`）、原子持久化快照与防外部修改冲突恢复（`SnapshotManager` / `RecoveryManager`） | `:core` 实现 + 完整单元测试；明确拒绝仅凭 `exit:0` 或未核验 `norm70_null:ok` 判定生效；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | Ed25519 签名验证与纯数据 Schema 兼容库（`CompatDatabase` / `compat_db_v1.json`） | `:core` 实现 + 完整单元测试；fail-closed 拒绝篡改与任何可执行字段；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | ColorOS 16 / 16.1 多通道升级与 UID-2000 `peak_refresh_rate=1` 策略 | 面向 Find X8 Ultra 等 ColorOS 16 机型，强制物理 `Display.Mode` 核验；**待真机复测验证** |
| **已完成代码与自动化测试（待真机验证）** | 其余 28 个厂商适配器（OnePlus、realme、Samsung One UI、Xiaomi MIUI/HyperOS、Redmi、POCO、vivo/iQOO、Google Pixel、AOSP、LineageOS 等）与跨厂商 `RefreshRateEngine` | `:core` 实现 + 完整单元测试；严格零虚构私有键；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | 7 级最小影响面分辨率引擎（`ResolutionEngine`：`cmd game` API 33/34+ 语法分流、`wm size/density` 偶数保比例与 `>=72` DPI 下限、15 秒确认自动回滚） | `:core` 实现 + 完整单元测试；如实标注 `wm size` 仅为逻辑分辨率；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | 免 Root `MediaProjection` 实时空间超分编排（`SuperResolutionEngine`）与原生 C++17 GPU 管线（Vulkan 1.1 Compute + GLES 3.2 自动降级：AMD FSR 1.0 EASU+RCAS、CAS、Anime4K、Lanczos-2、Bicubic、Bilinear） | `:core` + `:native-gfx` 实现、双 ABI (`arm64-v8a`/`armeabi-v7a`) NDK 编译与单元测试通过；含自捕获环检测与 `FLAG_SECURE` 暂停保护；**待真机验证** |
| **已完成代码与自动化测试（待真机验证）** | 迟滞温控性能调度器（`PerformanceGovernor`）与多屏/折叠屏姿态配置隔离协调器（`FoldableDisplayCoordinator`） | `:core` 实现 + 完整单元测试；不可读硬件传感器严格返回 `N/A`；**待真机验证** |
| **实验性（待真机验证）** | 基准门控轻量神经超分（`ncnn_upscaler`：`FSRCNN-2x` / `ESPCN-2x` / `FSRCNNX-2x`，可选 `-DSMOOTHNYA_NCNN_DIR` 链接 BSD-3-Clause Tencent `ncnn` Vulkan FP16） | 默认关闭；启用前强制 `benchmarkModelMs()` 耗时与 NaN/Inf 门控，不达标自动拒启并退回空间超分；**待真机验证** |
| **实验性（待真机验证）** | 100% 原创 GPL-3.0 金字塔光流插帧引擎（`FrameGenerationEngine` / `optical_flow_fg`） | 默认关闭；含 3 级高斯金字塔、双向 SAD+LK 光流、前后一致性遮挡检测、256-bin 切镜旁路、8x8 重复帧过滤、Mali subgroup-16 安全着色器描述符、5 指标真实帧率分离与延迟/抖动/温控熔断；与刷新率及超分完全隔离；**待真机验证** |
| **暂不支持** | HarmonyOS NEXT 原生系统、Android 8.1 及以下（API <= 27）、OxygenOS 11 Oplus 通道、realme UI Go/S/T/R Edition Oplus 通道、受保护 DRM/`FLAG_SECURE` 捕获、突破物理 60 Hz 硬件面板上限、真游戏引擎内时域超分（FSR 2/3）及闭源 `Lossless.dll` | 平台架构、系统安全边界、硬件物理条件或开源协议限制导致明确不支持 |

---

## 6. 社区实测反馈与真机认证贡献

欢迎在非 Find N6 设备或任意 Android 9–17 系统版本上测试 SmoothNya，并将应用内脱敏诊断报告（仅包含设备/ROM 标识、显示模式、底层策略轨迹与核验结果，不含 IMEI、序列号、账号或屏幕内容）提交至 [GitHub Issues](https://github.com/TingYuNya/SmoothNya/issues)。经复现核实的实机结果将同步更新至本矩阵与 `core/src/main/assets/compat_db_v1.json`。
