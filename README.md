<p align="center">
  <img src="assets/mascot_icon.svg" width="136" alt="SmoothNya Logo">
</p>

<h1 align="center">丝滑喵 (SmoothNya)</h1>

<p align="center">
  <strong>免 Root 全局高刷锁定与分应用刷新率调度工具，适配 OPPO / 一加 / 真我（ColorOS & OxygenOS）全系高刷机型</strong>
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><img src="https://img.shields.io/github/v/release/TingYuNya/SmoothNya?style=flat-square&label=Release&color=3482FF" alt="Latest Release"></a>
  <a href="https://github.com/TingYuNya/SmoothNya/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/TingYuNya/SmoothNya/build.yml?style=flat-square&label=Android%20CI" alt="Android CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square" alt="License: GPL v3"></a>
  <img src="https://img.shields.io/badge/Android-11%20--%2017%20(API%2030%2B)-2E74FF?style=flat-square" alt="Android 11 to 17">
  <img src="https://img.shields.io/badge/ROM-ColorOS%2011--17%20%7C%20OxygenOS%2012--17-191919?style=flat-square" alt="ColorOS and OxygenOS">
</p>

<p align="center">
  <a href="https://github.com/TingYuNya/SmoothNya/releases/latest"><strong>前往 Releases 下载最新安装包 (SmoothNya-Universal.apk)</strong></a>
</p>

---

## 免责声明

本工具通过 Android 跨进程通信（Binder / 反射互操作）调用了 ColorOS / Oplus 未公开的系统底层刷新率调度接口，**后续系统 OTA 更新或安全补丁随时可能封堵或变更相关接口导致部分或全部功能失效**；同时，强制锁定高刷新率及禁用 LTPO 静态降帧会显著增加整机功耗、屏幕老化风险与机身发热，**一切使用后果与风险均由使用者自行承担**。本项目仅包含原创应用代码与资源，不包含任何厂商专有系统文件或反编译产物。

---

## 支持范围

### 系统版本支持

当前明确支持 **Android 17（ColorOS 17 / OxygenOS 17 / realme UI 7）及以下**系统版本（最低支持 **Android 11 / API 30**）：

| 系统分支 | 明确支持版本范围 | 说明 |
| --- | --- | --- |
| ColorOS | ColorOS 11 至 ColorOS 17（及以下） | 已在 ColorOS 17.0.1（Android 17）完成实机底层验证；高于 ColorOS 17 或后续 OTA 版本视官方接口策略而定 |
| OxygenOS | OxygenOS 12 至 OxygenOS 17（及以下） | 与 ColorOS 共用 Oplus 统一显示调度框架 |
| realme UI | realme UI 3 至 realme UI 7（及以下） | 与 ColorOS 共用 Oplus 统一显示调度框架 |
| Android 基线 | Android 11（API 30）至 Android 17（API 37） | 低于 Android 11 的旧版本不予支持 |

### 机型与刷新率支持

应用会在运行时通过 `Display.getSupportedModes()` 自动探测当前设备的硬件刷新率与屏幕形态，**无需按机型硬编码**，动态支持 `60 / 72 / 90 / 120 / 144 / 165 / 185 Hz` 档位：

| 品牌 | 适配系列 | 典型刷新率 / 特性支持 |
| --- | --- | --- |
| OPPO | Find X 系列、Find N 折叠屏系列、Reno 系列、K 系列、A 系列高刷机型、OPPO Pad 系列 | 90 / 120 / 144 Hz；折叠屏内外双屏折合切换自动同步 |
| 一加（OnePlus） | 数字旗舰系列、Ace 系列、OnePlus Open 折叠屏、OnePlus Pad 系列 | 90 / 120 / 144 / 165 Hz；默认 140 级强锁，兼容含独立插帧芯片机型 |
| 真我（realme） | GT 系列、Neo 系列等基于 Oplus 统一框架的高刷机型 | 90 / 120 / 144 Hz；自动识别面板档位 |

---

## 核心特性

- **真正免 Root 全局锁帧**：直接与 Oplus 底层显示模式服务交互，绕开常规 `min_refresh_rate` 在高版本 ColorOS 上被系统强行重置的问题；以无绑定 Token 方式提交投票，**划掉或关闭应用后台后锁帧依然保持**。内置 **ColorOS 16 / 16.1 多通道自适应与实测核验引擎**，若首选通道未生效会自动级联尝试 Token 会话强锁、150 级高优、70 级插帧直通（兼容独显插帧机型）及 Shizuku 通道，并自动检测系统「标准 60Hz」上限与提供一键诊断信息复制。
- **分应用刷新率规则**：通过轻量事件驱动的无障碍服务（`canRetrieveWindowContent="false"`，不读取任何屏幕内容、零后台轮询），支持为单个应用独立指定「跟随全局」「系统自适应（恢复 LTPO 省电）」或任意本机支持的固定档位（如阅读器 / 视频软件自动恢复自适应，游戏 / 常用软件保持锁定高刷）；自动忽略输入法、状态栏与系统弹窗，避免切换闪烁。
- **动态多档位切换**：自动读取本机支持的所有高刷档位（如 `自动 / 165 / 144 / 120 / 90 / 60 Hz`）并自适应排布界面卡片与控制中心循环列表。
- **双策略可选**：
  - **强锁模式（140 级优先权，默认）**：压制系统温控降频、低亮度降频以及单应用帧率限制，且不受独立插帧芯片接管 70 级接口的影响。
  - **温控友好模式（70 级优先权）**：覆盖常规应用与低亮度限帧，同时保留系统高温降频保护。
- **禁止静止掉帧（ADFR 2.0 / 3.0 适配）**：
  - 支持关闭 ADFR / TouchIdle，阻止 LTPO 屏幕在静止画面下掉帧；
  - 内置轻量零依赖 Shizuku v13 桥接（**完全可选**）：授权 Shizuku 后，可在新一代 ADFR 3.0 LTPO 面板（如 Find N6 / Find X8 / 一加 13·15 等）上彻底关闭硬件 1 Hz 静态降频；切回自动、进入省电模式或切换到设为自适应的应用时自动还原 LTPO 省电。
- **省电模式下禁用高刷（可选）**：通过系统原生 `JobScheduler` 的 `TriggerContentUri` 监听普通省电（`low_power`）与超级省电（`super_powersave_mode_state`），**零常驻通知、低开销**；进入省电自动暂停高刷并恢复 LTPO，退出省电自动恢复原锁定档位。
- **下拉控制中心磁贴**：配备猫耳耳机主题控制中心图标，支持「一键开关自动与锁定」或「循环切档」两种单击行为；长按磁贴可直达设置页。
- **开机自动恢复**：重启后按上次选定档位自动重新锁定，基础锁帧无需重新连接电脑。
- **多端自适应与极简澎湃风格 UI**：实时响应窗口尺寸变化，自动在直板手机 / 折叠屏外屏单栏、折叠屏展开 / 平板双栏以及窄分屏小窗间平滑切换，带指数减速曲线动效与减弱动态效果兼容；日夜间 OLED 纯黑自适应，零第三方 SDK、零联网权限。

---

## 权限与授权说明

| 功能 | 所需权限 / 方式 | 说明 |
| --- | --- | --- |
| 基础全局锁高刷（60–185 Hz） | 无需任何额外权限 | 安装即用，免 Root、免 Shizuku、免电脑 |
| 分应用刷新率规则 | 无障碍服务（可选） | 仅订阅 `TYPE_WINDOW_STATE_CHANGED` 包名变化，声明 `canRetrieveWindowContent="false"`，无法读取屏幕内容 |
| 控制中心磁贴与开机恢复 | `RECEIVE_BOOT_COMPLETED` | 建议将应用加入系统电池优化白名单与允许后台运行 |
| 关闭 ADFR / TouchIdle（ADFR 2.0） | `WRITE_SECURE_SETTINGS`（可选） | 可通过 Shizuku 自动写入，或一次性执行 ADB 授权命令 |
| 彻底防硬件 1 Hz（ADFR 3.0） | Shizuku 授权（可选） | 仅针对新一代 ADFR 3.0 面板；在应用内点击对应项即可一键请求 Shizuku 授权 |

如不使用 Shizuku，仅需通过电脑 ADB 一次性授予 `WRITE_SECURE_SETTINGS`（重启保留）：

```bash
adb shell pm grant com.hzlock.coloros android.permission.WRITE_SECURE_SETTINGS
```

---

## 工作原理概述

1. **显示模式投票与实测自愈**：按序探测 `oplusscreenmode`（ColorOS 12–17 / OxygenOS 12–17）与 `opposcreenmode`（ColorOS 11），同时通过方法名与字段反射解析 Binder 事务号；提交 140 级或 70 级（含独显插帧芯片直通）投票后自动核验实时 `Display.Mode`，若在 ColorOS 16 / 16.1 等系统上未生效则自动尝试多路兼容通道并记忆最佳路径，切回自动时完整释放所有层级投票。
2. **ADFR 与静态防掉帧**：通过 `settings_shutdown_adfr_oti` 关闭系统级 ADFR / TouchIdle；在已授权 Shizuku 的 ADFR 3.0 设备上同步切换 `adfr_factory_mode`，在锁定高刷与恢复省电之间完整闭环。
3. **分应用规则优先级**：`省电模式暂停高刷 > 当前前台应用独立规则 > 全局锁定档位`。内置状态去重缓存，停留在同一应用或相同目标档位时不重复发起任何 Binder 或 Shizuku 调用。
4. **零通知省电联动**：注册 `JobInfo.TriggerContentUri` 监听系统省电键变化，无需常驻前台服务通知即可在后台响应省电模式开关。

---

## 本地构建

本项目不依赖 Gradle 与任何外部第三方库，仅需 **JDK 17** 与 **Android SDK（Platform API 35 + Build-Tools 35.0.0）** 即可秒级编译签名。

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

构建完成后将在仓库根目录生成已对齐并签名的 `SmoothNya-Universal.apk`。GitHub Actions 工作流（[`.github/workflows/build.yml`](.github/workflows/build.yml)）在每次推送与 Pull Request 时会自动执行完整的资源编译、字节码转换、APK 签名校验与包体合规检查；推送形如 `v1.4.1` 的版本标签时会自动发布 GitHub Release 并附带 `SmoothNya-Universal.apk` 与 `SHA256SUMS.txt`。

---

## 工程结构

```text
.
├── AndroidManifest.xml
├── build.ps1                                   # Windows 一键编译签名脚本
├── build.sh                                    # Linux / macOS / CI 编译签名脚本
├── .github/workflows/build.yml                 # GitHub Actions 自动化构建与校验
├── assets/
│   └── mascot_icon.svg                         # 丝滑喵矢量图标源码
├── res/                                        # 自适应矢量图标、控制中心磁贴图标、主题与中英资源
└── src/
    ├── com/hzlock/coloros/
    │   ├── MainActivity.java                   # 主设置界面、多端单/双栏自适应与实时刷新率监测
    │   ├── AppRulesActivity.java               # 分应用刷新率规则管理界面
    │   ├── AppRuleAccessibilityService.java    # 零轮询前台应用切换监听服务
    │   ├── MotionKit.java                      # 指数减速动效、折合平滑过渡与减弱动态效果支持
    │   ├── HyperSwitch.java                    # 自绘弹性动画药丸开关
    │   ├── DeviceProfile.java                  # 全系机型、ROM 与硬件刷新率自动识别
    │   ├── RefreshController.java              # 跨版本 Oplus 锁帧、分应用调度与 ADFR 核心
    │   ├── RefreshTileService.java             # 下拉控制中心快捷磁贴服务
    │   ├── PowerSaveWatcherJobService.java     # 省电 / 超级省电后台监听任务
    │   ├── BootReceiver.java                   # 开机自启恢复广播接收器
    │   ├── ShizukuBridge.java                  # 零依赖 Shizuku v13 Binder 桥接
    │   └── Prefs.java                          # 全局配置、分应用规则与全系档位映射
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
