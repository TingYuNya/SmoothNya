<p align="center">
  <img src="assets/mascot_icon.svg" width="136" alt="SmoothNya Logo">
</p>

<h1 align="center">丝滑喵 (SmoothNya)</h1>

<p align="center">
  <strong>面向基于 Oplus 显示调度框架设备的免 Root 全局高刷锁定与分应用刷新率调度工具（ColorOS / OxygenOS / realme UI）</strong>
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><img src="https://img.shields.io/github/v/release/TingYuNya/SmoothNya?style=flat-square&label=Release&color=3482FF" alt="Latest Release"></a>
  <a href="https://github.com/TingYuNya/SmoothNya/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/TingYuNya/SmoothNya/build.yml?style=flat-square&label=Android%20CI" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square" alt="License: GPL v3"></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20(API%2030--37)-2E74FF?style=flat-square" alt="Android 11 and above">
  <img src="https://img.shields.io/badge/Verified-Find%20N6%20(ColorOS%2017.0.1)-1F883D?style=flat-square" alt="Real-device verified on OPPO Find N6 ColorOS 17.0.1">
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><strong>前往 Releases 下载最新安装包 (SmoothNya-Universal.apk)</strong></a>
</p>

---

## 免责声明

本工具通过 Android 跨进程通信（Binder / 反射互操作）调用了 ColorOS / Oplus 未公开的系统底层刷新率调度接口，**后续系统 OTA 更新或安全补丁随时可能封堵或变更相关接口导致部分或全部功能失效**；同时，强制锁定高刷新率及禁用 LTPO 静态降帧会显著增加整机功耗、屏幕老化风险与机身发热，**一切使用后果与风险均由使用者自行承担**。本项目仅包含原创应用代码与资源，不包含任何厂商专有系统文件或反编译产物。

---

## 适配状态与兼容说明

> **真实性原则**：本项目坚持如实披露兼容边界，不以单一测试机推演“全系适配”。截至 `v1.4.4`，**仅 1 台设备完成作者本人的实机验证**；其余所有系统分支与机型均按实际技术依据与社区反馈状态严格分级标注。

### 1. 实机已验证（Verified）

| 设备型号 | 系统版本 | 已实机验证通过项 |
| --- | --- | --- |
| **OPPO Find N6 卫星通信版** | **ColorOS 17.0.1（Android 17 / API 37）** | 全局锁定 `120 / 90 / 60 Hz` 与切回 `智能自动`；折叠屏内外双屏折合切换状态同步；可选 Shizuku 通道关闭 ADFR 3.0 硬件 1 Hz 静态降帧（切回自动或省电模式时还原）；分应用无障碍规则、控制中心磁贴与省电联动 |

### 2. 已知待验证 / 存在限制风险（Pending Verification / Known Caveat）

| 系统分支 | Android 基线 | 现状与风险如实说明 |
| --- | --- | --- |
| **ColorOS 16 / 16.1**<br>同基线 **OxygenOS 16 / realme UI 7.0** | Android 16（API 36） | 已有实测用户反馈 **OPPO Find X8 Ultra（ColorOS 16.1）** 在 `v1.4.2` 上开启强锁 120 Hz 时界面无报错但屏幕实际仍停留在 60 Hz。`v1.4.3`–`v1.4.4` 已补充多通道自适应升级（140 级 Token 会话强锁、150 级高优、70 级插帧直通、130 级保高刷以及修复后的 Shizuku 系统级通道）与一键复制诊断信息功能。**目前仍待 ColorOS 16 / 16.1 实机反馈验证，不保证免权限通道必然生效**，部分版本可能需要借助 Shizuku 或仍受系统策略限制。 |
| **ColorOS 11 / realme UI 2.0** | Android 11（API 30） | 仅基于早期 `opposcreenmode` 服务接口（`v1.4.4` 改为实时探测 Binder 接口描述符，以兼容 `opposcreenmode` 绑定 `IOplusScreenMode` 或 `IOppoScreenMode`）做理论兼容，**未经作者实机测试**；该基线不含 `oplus_vrr_service`，不支持 ADFR 2.0 / 3.0 防 1 Hz 功能。 |

### 3. 理论兼容 · 未经作者实机验证（Theoretical / Community Feedback Welcome）

基于 Oplus 统一显示调度框架（提供 `oplusscreenmode` 服务），以下系统版本在接口层面上属于**理论兼容，但尚未经过作者逐一实机验证**：

| Android 版本（API） | ColorOS | OxygenOS | realme UI | 当前兼容分级 |
| --- | --- | --- | --- | --- |
| Android 11（API 30） | ColorOS 11 | **不支持**（OxygenOS 11 未合并框架） | realme UI 2.0 | ColorOS 11 / realme UI 2.0 属「已知待验证」；OxygenOS 11 明确不支持 |
| Android 12（API 31） | ColorOS 12 | OxygenOS 12 | realme UI 3.0 | 理论兼容（未实机验证） |
| Android 13（API 33） | ColorOS 13 | OxygenOS 13 | realme UI 4.0 | 理论兼容（未实机验证） |
| Android 14（API 34） | ColorOS 14 | OxygenOS 14 | realme UI 5.0 | 理论兼容（未实机验证） |
| Android 15（API 35） | ColorOS 15 | OxygenOS 15 | realme UI 6.0 | 理论兼容（未实机验证） |
| Android 16（API 36） | ColorOS 16 / 16.1 | OxygenOS 16 | realme UI 7.0 | **已知待验证 / 存在限制风险**（见第 2 节） |
| Android 17（API 37） | ColorOS 17 | OxygenOS 17（未上市基线） | realme UI 8.0（未上市基线） | 仅 **OPPO Find N6（ColorOS 17.0.1）** 已实测；其余机型与分支尚未实机验证 |

- **关于具体机型**：除上述已实测的 **OPPO Find N6** 外，所有搭载完整 Oplus 显示框架的 **OPPO**（Find X / 其他 Find N / Reno / K / A 高刷机型 / OPPO Pad）、**一加（OnePlus）**（数字旗舰 / Ace / OnePlus Open / OnePlus Pad）、**真我（realme）**（GT / Neo 等完整版 realme UI 高刷机型）均属于**理论兼容，未经作者逐一实机验证**。
- **欢迎提交实测反馈**：如果你在其他机型或系统版本上完成了测试（无论生效与否），欢迎在应用内进入 **「关于 → 兼容性诊断信息」** 一键复制脱敏诊断报告（仅含机型、ROM 版本、显示模式及底层通道状态，不含隐私数据），前往 [GitHub Issues](https://github.com/TingYuNya/SmoothNya/issues) 反馈。经核实的实测结果将持续补充至本页「实机已验证」列表。

### 4. 明确不支持或存在硬件物理限制（Not Supported / Hardware Limits）

- **Android 10 及以下（API <= 29）**：应用最低要求 `minSdk = 30`（Android 11），无法安装。
- **OxygenOS 11（Android 11）**：处于一加合并 ColorOS 底层框架之前，系统无 `oplusscreenmode` / `opposcreenmode` 服务。
- **realme UI Go / S / T / R Edition**：面向入门产品的精简版系统（常见于部分 realme C 系列、Narzo 入门款、realme Pad Mini 等），不含 Oplus 显示调度服务。
- **非 Oplus 品牌设备**：小米 / Redmi、三星、vivo / iQOO、华为 / 荣耀、Google Pixel 等均不含 Oplus 显示服务。在未检测到 Oplus 服务时，应用仅在用户授予「修改系统设置（`WRITE_SETTINGS`）」权限后提供标准 `Settings.System`（`min_refresh_rate` / `peak_refresh_rate`）最佳努力回退，**不保证生效**（多数非 Oplus 系统调度器会覆盖或忽略该键值）。
- **60 Hz 物理屏幕与 60 Hz 副屏**：软件无法突破屏幕面板的硬件刷新率上限。例如 60 Hz 平板与入门机型（OPPO Pad Air、realme Pad、60 Hz 入门 A / C 系列），以及 **OPPO Find N 初代、Find N2 Flip、Find N3 Flip 的 60 Hz 外屏**，在对应屏幕上最高仅能运行于 60 Hz（应用会自动识别当前活动屏幕的物理上限，不会在 60 Hz 副屏上误报锁帧失败）。

### 硬件刷新率与场景限制说明

1. **动态档位识别与 144 Hz / 165 Hz 限制**：应用在运行时通过 `Display.getSupportedModes()` 读取本机内置屏幕支持的档位，覆盖常见市售高刷档位 `60 / 72 / 90 / 120 / 144 / 165 Hz`（不按机型硬编码）。但 **144 Hz / 165 Hz 尚未经作者实机验证**，且实际使用中高于 120 Hz 的目标档位可能因系统设置上限为 120 Hz、部分 144 Hz OLED 开启「单脉冲类 DC 调光」后的硬件封顶，或 165 Hz 仅对游戏白名单开放而实际停留于 120 Hz。
2. **后台划掉后的锁帧保持差异**：当设备命中**无绑定 Token 通道**（`ps140_null` / `nearflash150` / `norm70_null` / `memc70`）时，投票不绑定应用进程，划掉后台后锁帧仍可保持；但当系统（如部分 ColorOS 16 / 16.1 场景）回退至 **Token 绑定会话通道**（`ps140_token` / `mgr_ps140` / `norm70_token`）时，系统 `DeathRecipient` 会在应用进程被杀后自动回收锁帧投票，**此时必须将应用保留在后台并关闭电池优化**。
3. **独立插帧芯片（MEMC / Pixelworks / Oplus FRC）交互说明**：作者尚未在搭载独显插帧芯片的真机上完成实测。技术上，**70 级温控友好模式**与硬件 MEMC 共享 `PRIORITY_MEMC (70)` 优先级，在开启游戏插帧时可能发生相互覆盖或冲突；**140 级强锁模式**会压制 70 级投票与系统温控降频，在高负载场景下会明显增加 SoC 与独显发热及整机功耗。
4. **LTPO OLED 与 LCD 屏幕差异**：禁用静止掉帧（ADFR 2.0 / 3.0）及 Shizuku 硬件 1 Hz 防护**仅适用于具备 `oplus_vrr_service` 的 LTPO OLED 屏幕**（已实测机型仅 OPPO Find N6）。LCD 平板 / 手机及非 LTPO 屏幕本身无硬件 1 Hz 动态降帧能力，无需开启 ADFR 或 Shizuku 防 1 Hz 选项。
5. **外接显示器与投屏场景**：连接 60 Hz 外接显示器、有线投屏或无线投屏时，ColorOS 可能触发 `PRIORITY_LOWRATE_DISPLAY (110)` 策略，导致 70 级温控友好模式被系统压回 60 Hz。

---

## 核心特性

- **Oplus 底层全局锁帧与多通道自适应**：优先直接与 Oplus 显示模式服务交互，避免标准 `min_refresh_rate` 在高版本 ColorOS 上被系统重置。内置实测核验与多通道级联回退（140 级无 Token / Token 会话、150 级高优、70 级插帧直通、130 级保高刷及 Shizuku 系统级通道），持久记录已触发的高优先级通道并在切回自动或进入省电模式时完整释放，同时提供一键复制脱敏诊断信息。
- **分应用刷新率规则**：通过轻量事件驱动的无障碍服务（声明 `canRetrieveWindowContent="false"`，仅订阅前台窗口切换事件、不读取任何屏幕内容、零后台轮询），支持为单个应用单独指定「跟随全局」「系统自适应」或任意本机支持档位；自动忽略输入法、状态栏、侧边栏、游戏浮窗与系统弹窗，降低切换闪烁。
- **动态内置屏幕档位识别**：自动读取本机内置显示面板的真实刷新率（常见 `60 / 72 / 90 / 120 / 144 / 165 Hz`，过滤外接 / 投屏虚拟显示器干扰）并自适应生成选择卡片与控制中心循环列表。
- **双策略可选**：
  - **强锁模式（140 级优先权，默认）**：压制系统温控降频、低亮度降频及单应用限帧，但会带来更高发热与耗电。
  - **温控友好模式（70 级优先权）**：覆盖常规应用与低亮度限帧，同时保留系统高温降频保护；在开启硬件 MEMC 插帧或外接 60 Hz 屏幕时可能受更高优先级策略覆盖。
- **禁止静止掉帧（ADFR 2.0 / 3.0，仅限 LTPO OLED）**：
  - 支持在具备 `oplus_vrr_service` 的 LTPO 设备上关闭 ADFR / TouchIdle；
  - 内置轻量零依赖 Shizuku v13 桥接（**完全可选**）：授权 Shizuku 后，可在支持的 ADFR 3.0 LTPO 面板（已在 **OPPO Find N6** 实机验证）上关闭硬件 1 Hz 静态降帧；切回自动、进入省电模式或切换到自适应应用时自动还原。
- **省电模式联动（可选）**：通过系统原生 `JobScheduler` 的 `TriggerContentUri` 监听普通省电（`low_power`、`oplus_power_save_mode`）与超级省电（`super_powersave_mode_state`），零常驻通知；进入省电自动暂停全局及分应用高刷并恢复 LTPO，退出省电后自动恢复。
- **下拉控制中心磁贴**：内置猫耳耳机主题快捷磁贴，支持「一键开关自动与锁定」或「循环切档」两种单击行为；长按磁贴可直达设置页。
- **开机自动恢复**：重启后按上次选定档位自动重新锁定（需开启系统自启动权限；若当前依赖 Shizuku 通道，重启后需先重新激活 Shizuku）。
- **多端自适应与极简澎湃风格 UI**：适配 Android 15–17 全面屏 Edge-to-Edge 与挖孔安全区，实时响应屏幕尺寸变化（覆盖 `<320 dp` 竖折窄外屏单列、直板手机、折叠屏展开双栏与平板宽屏）；支持日夜间 OLED 纯黑自适应与减弱动态效果；零第三方 SDK、零联网权限。

---

## 权限、系统限制与授权说明

| 功能 | 所需权限 / 方式 | 实际情况与注意事项 |
| --- | --- | --- |
| 基础全局锁高刷（Oplus 兼容通道） | 默认无需额外权限 | **目前仅在 OPPO Find N6（ColorOS 17.0.1）实机验证免权限生效**；ColorOS 16 / 16.1 免权限路径待实测验证，必要时可能需配合 Shizuku |
| 非 Oplus / 精简框架回退 | `WRITE_SETTINGS`（可选） | 在缺失 Oplus 服务时引导前往「修改系统设置」授权，按最佳努力尝试写入标准 `Settings.System`，**不保证生效** |
| 分应用刷新率规则 | 无障碍服务（可选） | 仅订阅 `TYPE_WINDOW_STATE_CHANGED`，声明 `canRetrieveWindowContent="false"`，无法读取屏幕内容 |
| 控制中心磁贴、开机恢复与省电联动 | `RECEIVE_BOOT_COMPLETED` | 需在系统设置中放行自启动与电池优化，否则会被系统后台冻结拦截 |
| 关闭 ADFR / TouchIdle（ADFR 2.0） | `WRITE_SECURE_SETTINGS`（可选） | 仅限 LTPO 设备；可通过 Shizuku 自动写入，或通过电脑 ADB 一次性授权 |
| 彻底防硬件 1 Hz（ADFR 3.0）及系统级回退 | Shizuku 授权（可选） | 在应用内点击对应项即可请求 Shizuku 授权；用于 ADFR 3.0 LTPO 防 1 Hz，或作为 ColorOS 16 等受限系统的兜底通道 |

如不使用 Shizuku，仅需通过电脑 ADB 一次性授予 `WRITE_SECURE_SETTINGS`（重启保留）：

```bash
adb shell pm grant com.hzlock.coloros android.permission.WRITE_SECURE_SETTINGS
```

### Android 13+ 侧载「受限设置」说明

通过 APK 文件直接安装（侧载）后，Android 13 及以上系统会默认限制启用无障碍服务（开关呈灰色不可点）。若未启用 Shizuku 自动放行，请按以下步骤手动解锁：

1. 前往系统 **「设置 → 应用管理 → 丝滑喵」**（应用信息页）；
2. 点击页面右上角菜单（三个点），选择 **「允许受限设置」** 并通过身份验证；
3. 返回无障碍设置，即可开启 **「丝滑喵 · 分应用刷新率」**。

### ColorOS 后台保活与自启动说明

ColorOS 的自启动管理与后台墓碑机制（Oplus Hans）默认会拦截开机广播及后台作业调度。如需确保以下功能可靠运行，请前往系统电池与权限设置中为「丝滑喵」开启 **允许自启动**、**允许后台行为** 并关闭 **电池优化**：

- 重启后的**开机自动恢复锁定**（若设备依赖 Shizuku 通道，重启后仍需先重新激活 Shizuku）；
- **省电模式 / 超级省电自动联动**；
- 命中 **Token 绑定回退通道**时的持续锁帧。

---

## 工作原理概述

1. **实时接口探测与多通道自愈**：按序探测 `oplusscreenmode` 与 `opposcreenmode`，通过 `IBinder.getInterfaceDescriptor()` 实时读取底层接口描述符（避免旧版 `opposcreenmode` 绑定 `IOplusScreenMode` 时的接口错配），再结合反射解析事务号。提交 140 级或 70 级投票后自动核验当前活动屏幕的实时 `Display.Mode`（在 60 Hz 副屏或物理上限不足的屏幕上主动跳过升级）；若未生效则按序尝试多通道回退，并将已触发的高优先级通道持久化记录，确保切回自动或进程重启后均可干净释放所有投票与系统键值。
2. **ADFR 与静态防掉帧**：仅在检测到 `oplus_vrr_service` 的 LTPO 设备上操作 `settings_shutdown_adfr_oti`；在已授权 Shizuku 的 ADFR 3.0 设备上同步切换 `adfr_factory_mode`，并在切回自动或省电时还原。
3. **分应用规则优先级**：`省电模式暂停高刷 > 当前前台应用独立规则 > 全局锁定档位`。内置状态去重缓存，停留在同一应用或相同目标档位时不重复发起 Binder 或 Shizuku 调用。
4. **零通知省电联动**：注册 `JobInfo.TriggerContentUri` 监听 `low_power`、`oplus_power_save_mode` 与 `super_powersave_mode_state` 变化，无需常驻前台服务通知即可在后台响应省电开关。

---

## 本地构建与自动化发布

本项目不依赖 Gradle 与任何外部第三方库，仅需 **JDK 17** 与 **Android SDK（Platform API 35 + Build-Tools 35.0.0）** 即可完成编译与签名。

### Linux / macOS

```bash
export ANDROID_HOME=/path/to/android-sdk
chmod +x ./build.sh
./build.sh
```

### Windows (PowerShell)

```powershell
$env:ANDROID_HOME = "C:\path\to\android-sdk"
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

构建完成后将在仓库根目录生成已对齐并签名的 `SmoothNya-Universal.apk`。

GitHub Actions 工作流（[`.github/workflows/build.yml`](.github/workflows/build.yml)）的自动化流程如下：

- **构建与校验**：每次向 `main` / `master` 推送、推送 `v*` 标签或提交 Pull Request 时，自动执行仓库合规审计、资源编译、DEX 转换、APK 签名校验与 `aapt2` 清单检查；
- **自动发布与更新 Release**：每次推送至 `main` / `master` 分支（自动读取 `AndroidManifest.xml` 中的 `v<versionName>`）或推送 `v*` 标签时，自动发布或覆盖更新对应的 GitHub Release，并附带 `SmoothNya-Universal.apk` 与 `SHA256SUMS.txt`；
- **固定签名覆盖安装**：官方 Release 产物使用仓库持久化签名密钥签名，后续版本可直接覆盖安装升级，无需卸载旧版（Fork 或无签名密钥的 Pull Request 构建会自动使用临时调试签名）。

---

## 工程结构

```text
.
├── AndroidManifest.xml
├── build.ps1                                   # Windows 一键编译签名脚本
├── build.sh                                    # Linux / macOS / CI 编译签名脚本
├── .github/workflows/build.yml                 # GitHub Actions 自动构建、校验与 Release 发布
├── assets/
│   └── mascot_icon.svg                         # 丝滑喵矢量图标源码
├── res/                                        # 自适应矢量图标、控制中心磁贴图标、主题与中英资源
└── src/
    ├── com/hzlock/coloros/
    │   ├── MainActivity.java                   # 主设置界面、多端自适应布局与实时刷新率监测
    │   ├── AppRulesActivity.java               # 分应用刷新率规则管理界面
    │   ├── AppRuleAccessibilityService.java    # 零轮询前台应用切换监听服务
    │   ├── MotionKit.java                      # 指数减速动效、折合平滑过渡与减弱动态效果支持
    │   ├── HyperSwitch.java                    # 自绘弹性动画药丸开关
    │   ├── DeviceProfile.java                  # 屏幕形态、ROM 版本与本机内置屏幕刷新率探测
    │   ├── RefreshController.java              # Oplus 显示模式多通道调度、自愈核验与 ADFR 核心
    │   ├── RefreshTileService.java             # 下拉控制中心快捷磁贴服务
    │   ├── PowerSaveWatcherJobService.java     # 省电 / 超级省电后台监听任务
    │   ├── BootReceiver.java                   # 开机自启恢复广播接收器
    │   ├── ShizukuBridge.java                  # 零依赖 Shizuku v13 Binder 桥接
    │   └── Prefs.java                          # 全局配置、分应用规则、通道状态与刷新率档位映射
    ├── moe/shizuku/api/BinderContainer.java    # Shizuku Binder 传输容器
    └── rikka/shizuku/ShizukuProvider.java      # Shizuku Binder 接收 Provider
```

---

## 作者

- **TingYuNya** — [https://github.com/TingYuNya](https://github.com/TingYuNya)
- 项目仓库：[https://github.com/TingYuNya/SmoothNya](https://github.com/TingYuNya/SmoothNya)

---

## 开源协议

本项目基于 **GNU General Public License v3.0 (GPL-3.0)** 协议开源，完整条款请参阅 [LICENSE](LICENSE)。
