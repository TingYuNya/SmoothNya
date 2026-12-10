# SmoothNya Permission Backends Architecture (`PERMISSION_BACKENDS.md`)

## 1. Overview

Package: `com.hzlock.coloros.core.permission` (`:core` module, `minSdk=28`, `compileSdk=35`, Java 17).

SmoothNya uses an 8-tier `PermissionBackend` architecture coordinated by `BackendManager`. Every backend follows four non-negotiable engineering invariants verified against AOSP `frameworks/base`, `frameworks/native`, `RikkaApps/Shizuku-API`, `MuntashirAkon/libadb-android`, and `iamr0s/Dhizuku`:

1. **Zero Silent Privilege Escalation**: `BackendManager.selectBestFor(...)` and `getActiveCandidatesFor(...)` select strictly from user-enabled, ALREADY-granted, and currently `CONNECTED` backends. Passive probing (`probeAll(Context)`) never triggers system settings dialogs, Shizuku permission popups, wireless ADB pairing, or Superuser (`su`) dialogs.
2. **Truthful Scoped Capabilities**: Each backend advertises only capabilities genuinely permitted by the Android OS under its execution UID and SELinux context.
3. **Persistent Low-Friction Preference**: Once `WRITE_SECURE_SETTINGS` is granted via a one-shot `pm grant`, `SecureSettingsBackend` (priority `30`, non-persistent) takes precedence over `ShizukuBackend` (priority `50`, persistent daemon) for all overlapping capabilities, minimizing ongoing Shizuku daemon dependency.
4. **Bounded Timeouts and Clean Degradation**: Every shell, TCP, and Binder invocation enforces explicit deadlines, cleans up processes/FDs on timeout, and degrades to the next already-granted backend on disconnect.

---

## 2. Backend Tier Summary & Default Priority Order

Lower numeric priority wins during `BackendManager` selection.

| Tier | `BackendId` | Default Priority | Persistent Daemon? | Enabled by Default | Summary |
| --- | --- | --- | --- | --- | --- |
| 1 | `NORMAL_SDK` | `10` | No | Yes | Standard Android SDK read-only settings and unprivileged Binder IPC. |
| 2 | `WRITE_SETTINGS` | `20` | No | Yes | Standard Android `Settings.System.canWrite(ctx)` for `Settings.System` keys. |
| 3 | `SECURE_SETTINGS` | `30` | No | Yes | Persistent `WRITE_SECURE_SETTINGS` grant for `Settings.Secure`, `Settings.Global`, and in-process `IWindowManager` size/density control. |
| 4 | `WIRELESS_ADB` | `40` | Yes | Yes | Android 11+ (API 30+) local TLSv1.3/SPAKE2 wireless ADB pairing and pure-Java ADB TCP shell client (UID 2000). |
| 5 | `SHIZUKU` | `50` | Yes | Yes | Decoupled `ShizukuHostAdapter` wrapper for Shell/Sui shell exec, `ShizukuBinderWrapper` proxy, `cmd game`, and one-shot `pm grant`. |
| 6 | `DHIZUKU` | `60` | Yes | Yes | Honest Device Owner (`com.rosan.dhizuku` / `IDhizuku`) provider strictly scoped to AOSP's 11-key `GLOBAL_SETTINGS_ALLOWLIST`. |
| 7 | `ROOT` | `70` | No | **No (Opt-In Only)** | `su -c` (UID 0). Strictly disabled by default; never probed or invoked until `setRootOptIn(true)`. |
| 8 | `READ_ONLY` | `100` | No | Yes | Always-`CONNECTED` read-only diagnostic fallback requiring zero permissions. |

Custom priorities and per-backend user enable/disable toggles are managed through `BackendManager.setPriority(...)`, `setPriorityOrder(...)`, and `setBackendEnabled(...)`.

---

## 3. Verified Capability Matrix

| `BackendCapability` | `NORMAL_SDK` | `WRITE_SETTINGS` | `SECURE_SETTINGS` | `WIRELESS_ADB` | `SHIZUKU` | `DHIZUKU` | `ROOT` | `READ_ONLY` |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `READ_SETTINGS` | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes |
| `WRITE_SYSTEM_SETTINGS` | No | Yes | No | Yes | Yes | No | Yes | No |
| `WRITE_SECURE_SETTINGS` | No | No | Yes | Yes | Yes | No | Yes | No |
| `WRITE_GLOBAL_SETTINGS` | No | No | Yes | Yes | Yes | No | Yes | No |
| `BINDER_UNPRIVILEGED` | Yes | No | No | No | Yes | No | Yes | No |
| `BINDER_SHELL_PROXY` | No | No | No | No | Yes | No | Yes | No |
| `SHELL_EXEC` | No | No | No | Yes | Yes | No | Yes | No |
| `GAME_MODE_CMD` | No | No | No | Yes | Yes | No | Yes | No |
| `WM_DISPLAY_CONTROL` | No | No | Yes | Yes | Yes | No | Yes | No |
| `DPM_GLOBAL_ALLOWLIST` | No | No | No | No | No | Yes | No | No |
| `GRANT_SECURE_SETTINGS` | No | No | No | Yes | Yes | No | Yes | No |
| `ROOT_EXEC` | No | No | No | No | No | No | Yes | No |

---

## 4. Priority Selection & One-Shot `WRITE_SECURE_SETTINGS` Grant Design

### 4.1 Why Persistent `SecureSettingsBackend` Beats `ShizukuBackend`

Android's `android.permission.WRITE_SECURE_SETTINGS` is a `development` protection-level permission that persists across device reboots once granted via `pm grant`. Per AOSP `IWindowManager.aidl` (`@EnforcePermission("WRITE_SECURE_SETTINGS")`), holding this permission allows direct in-process:

- `Settings.Secure` writes (such as `match_content_frame_rate`, Samsung `refresh_rate_mode`, HyperOS `miui_refresh_rate` / `user_refresh_rate`)
- `Settings.Global` writes (such as animation scales)
- `IWindowManager` forced display size and density control (`WM_DISPLAY_CONTROL`)

Because `SecureSettingsBackend` has default priority `30` (`requiresPersistentService = false`) while `ShizukuBackend` has priority `50` (`requiresPersistentService = true`), `BackendManager` automatically selects `SecureSettingsBackend` whenever both are connected (and also prefers non-persistent backends on equal-priority ties). Shizuku is reserved strictly for capabilities `WRITE_SECURE_SETTINGS` cannot satisfy (such as `cmd game`, `BINDER_SHELL_PROXY`, or `SHELL_EXEC`).

### 4.2 One-Shot Grant Flow

`BackendManager.grantWriteSecureSettingsViaPrivilegedBackend(Context, String packageName)`:

1. Validates `packageName` strictly against `^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$` to prevent shell injection.
2. Short-circuits if `SecureSettingsBackend` is already granted and `CONNECTED`.
3. Queries `getActiveCandidatesFor(GRANT_SECURE_SETTINGS, SHELL_EXEC)` — strictly ALREADY-authorized privileged backends (`WIRELESS_ADB`, `SHIZUKU`, or opted-in `ROOT`). If none are connected, fails cleanly with the copyable PC ADB command (`SecureSettingsBackend.getAdbGrantCommand(pkg)`).
4. Runs `pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS` with bounded timeout.
5. Immediately re-probes `SecureSettingsBackend.probe(context)` and verifies `isConnected() == true` before reporting success (never blindly trusting exit code `0`).
6. Subsequent `BackendManager.selectBestFor(WRITE_SECURE_SETTINGS)` and `selectBestFor(WM_DISPLAY_CONTROL)` calls immediately route to `SecureSettingsBackend` and continue operating even if Shizuku later disconnects or the device reboots.

---

## 5. Dhizuku Real AOSP Platform Boundaries

Direct source audit of AOSP `frameworks/base/services/devicepolicy/java/com/android/server/devicepolicy/DevicePolicyManagerService.java` establishes that Dhizuku executes under an unprivileged application UID (`u0_aXXX`, SELinux `untrusted_app`) with Device Owner admin status — **not** Shell (UID `2000`) and **not** Root (UID `0`).

Accordingly, `DhizukuBackend` enforces the real AOSP restrictions:

- **Allowed**: `READ_SETTINGS` and `DPM_GLOBAL_ALLOWLIST` covering the exact 11 keys in `DevicePolicyManagerService.GLOBAL_SETTINGS_ALLOWLIST`:
  `adb_enabled`, `adb_wifi_enabled`, `auto_time`, `auto_time_zone`, `bluetooth_on`, `data_roaming`, `development_settings_enabled`, `mode_ringer`, `network_preference`, `usb_mass_storage_enabled`, `wifi_on`.
- **Primary practical role**: Toggling `Settings.Global.adb_wifi_enabled` (when the user already runs Dhizuku) to help bootstrap `WirelessAdbBackend`.
- **Explicitly rejected and never advertised**: `WRITE_SYSTEM_SETTINGS` (`peak_refresh_rate`, `min_refresh_rate`), `WRITE_SECURE_SETTINGS` (`match_content_frame_rate`), arbitrary `WRITE_GLOBAL_SETTINGS`, `SHELL_EXEC`, `GAME_MODE_CMD`, `WM_DISPLAY_CONTROL`, `BINDER_SHELL_PROXY`, and `GRANT_SECURE_SETTINGS`.
- **Cached-App Freezer Safety**: Binder liveness checks use `IBinder.isBinderAlive()` instead of `IBinder.pingBinder()`, avoiding premature termination of a frozen Dhizuku server process by Android's cached-app freezer.

---

## 6. Wireless ADB Backend Flow & Upstream Pitfall Mitigations

`WirelessAdbBackend` implements Android 11+ (API 30+) local wireless debugging support and pure-Java ADB TCP framing (`A_CNXN`, `A_STLS`, `A_AUTH`, `A_OPEN`, `A_OKAY`, `A_WRTE`, `A_CLSE`) without bundling native `adb` ELF binaries:

1. **Zero Silent Pairing**: `probe(Context)` never opens sockets or attempts pairing. Pairing occurs strictly via `pairExplicitly(PairingConfig)` with an explicit API >= 30 check, 6-digit pairing code validation, and local-host check (preventing LAN mis-targeting of other devices on the same Wi-Fi network).
2. **Per-Session `SSLContext`**: `createSessionSslContext(KeyMaterial)` constructs a new `SSLContext` for every pairing and TLS upgrade session rather than caching a static singleton, ensuring rotated 2048-bit RSA keys and X.509 certificates take effect immediately without restarting the process.
3. **Strict Chunked `maxData` Flow Control**: `writeStreamChunked(...)` slices outbound stream payloads to `<= negotiatedMaxData` and waits for a matching `A_OKAY(remoteId, localId)` frame from `adbd` after every `A_WRTE` chunk before sending the next chunk, preventing protocol desynchronization drops on large writes.
4. **Standard ADB Binary Pubkey & Pairing Framing**: Includes pure-Java 524-byte little-endian `encodeAndroidRsaPublicKey(...)`, 6-byte big-endian `encodePairingHeader(...)`, and fixed 8192-byte `buildPairingPeerInfo(...)` encoders, plus a pluggable `Spake2PairingProvider` hook so `:app` can supply Conscrypt `exportKeyingMaterial("adb-label\0", 64)` + Ed25519 SPAKE2/HKDF-SHA256 without bloating `:core`.

---

## 7. Root Opt-In Safety Guarantees

`RootBackend` enforces defense-in-depth against unintended Superuser prompts:

- Starts in `BackendState.DISABLED_BY_USER` with `rootOptIn = false` in both `RootBackend` and `BackendManager`.
- While opted out, `probe()`, `initialize()`, `executeShell()`, `readSetting()`, `writeSetting()`, `deleteSetting()`, and `transactBinder()` return immediately without probing `/system/bin/su` or invoking `ProcessBuilder`.
- After explicit `BackendManager.setRootOptIn(true)`:
  - Passive `probe(Context)` checks only for `su` binary presence on standard paths (transitioning to `AVAILABLE`) without spawning `su`.
  - Explicit `initialize(Context)` verifies `su -c id` (`uid=0`) under a bounded timeout (3 s) before transitioning to `CONNECTED`.
- Every `su -c` command drains `stdout` (capped at 256 KiB) and `stderr` (capped at 32 KiB) concurrently on dedicated daemon threads to avoid 64 KiB pipe deadlocks. On timeout, `RootBackend` closes all stdio pipes, invokes `process.destroy()`, escalates to `process.destroyForcibly()`, cancels drain futures, and returns `ExecResult.timedOut == true`.

---

## 8. Lifecycle, Timeouts, Disconnects & `:app` Host Bridge

### 8.1 `:app` Integration via `ShizukuHostAdapter`

To avoid circular Gradle dependencies (`:app` depends on `:core`), `ShizukuBackend` communicates with `:app`'s existing `ShizukuBridge` exclusively through `ShizukuHostAdapter`:

- `isBinderAlive()` -> `ShizukuBridge.isBinderAlive()`
- `isPermissionGranted()` -> `ShizukuBridge.isPermissionGranted()`
- `runShellWithOutput(cmd)` -> `ShizukuBridge.runShellCommandWithOutputSync(cmd)`
- `transactRemote(...)` -> `IShizukuService.transact(BINDER_TRANSACTION_transact = 1, ...)` using `ShizukuBridge.getRawBinder()`
- `addStateListener` / `removeStateListener` -> `ShizukuBridge.addListener` / `removeListener`

### 8.2 Timeout & Disconnect Recovery

- All timeouts are clamped by `PermissionCommandUtils.normalizeTimeoutMs(...)` (`[50 ms, 120000 ms]`, default `5000 ms`).
- `ShizukuBackend` executes every adapter call inside a daemon `ExecutorService` with `Future.get(timeoutMs, MILLISECONDS)`. A hung command returns `ExecResult.timeout(...)` while keeping the backend healthy for subsequent calls as long as `isBinderAlive()` remains true.
- When a Binder dies or a TCP transport drops, the backend immediately transitions to `BackendState.DISCONNECTED` and notifies registered `BackendManager.HealthListener` callbacks (`onBackendStateChanged` and `onBackendDisconnected`). Subsequent `selectBestFor(...)` calls degrade transparently to the highest-priority remaining connected backend.
- Calling `BackendManager.releaseAll()` releases all active sessions and leaves `NORMAL_SDK` and `READ_ONLY` safely available.
