# SmoothNya Security, Privilege, and Integrity Model (`SECURITY.md`)

## 1. Core Security Principles

SmoothNya operates on sensitive Android display and framework interfaces. Its architecture enforces strict least-privilege boundaries, cryptographic supply-chain verification for compatibility data, and explicit user sovereignty over every elevated action.

---

## 2. Zero Silent Privilege Escalation

1. **Granted-Backend-Only Execution**: `StrategyResolver` disqualifies any strategy whose `requiredBackendId()` is not present in `DeviceCapabilities.getGrantedBackendIds()` or whose `requiredPermission()` is not already granted. `FallbackEngine` automatically falls back only across already-authorized backends.
2. **Explicit User Consent**: Requesting any elevated capability (`WRITE_SETTINGS`, `WRITE_SECURE_SETTINGS`, Shizuku, Wireless ADB, Dhizuku, MediaProjection, Accessibility, or Root) requires an explicit user action with clear explanation of purpose, scope, and revocation steps.
3. **Least-Privilege Ranking**: When multiple already-granted backends can satisfy a strategy with equal verification quality, `StrategyResolver` prefers the lowest-privilege backend (`normal_sdk` / `read_only` > `write_settings` > `secure_settings` > `shizuku` > `wireless_adb` > `dhizuku` > `root`).

---

## 3. Prohibited System Weakening and Bypasses

SmoothNya strictly prohibits weakening Android OS security boundaries:

- **No SELinux bypass**: SmoothNya never runs `setenforce 0`, never patches SELinux policy, and rejects any remote compatibility payload referencing `selinux` or `disableSelinux`.
- **No untrusted-touch bypass**: SmoothNya never alters `block_untrusted_touches`, never obscures security dialogs, and never attempts overlay tap-jacking.
- **No global hidden-API weakening**: SmoothNya never mutates `Settings.Global.hidden_api_policy*` device-wide (which would lower security boundaries for every app on the device).
- **No blind Binder write probing**: `CapabilityEngine` only calls read-only service checks (`checkService` / `getService`) and `IBinder.getInterfaceDescriptor()` on a fixed allowlist; unknown OEM services are never probed with write transactions.
- **No arbitrary command execution endpoints**: Internal services and receivers must never expose unauthenticated exported `exec(String)` surfaces.

---

## 4. `FLAG_SECURE` and DRM Protection Exclusion

For capture-based display features (such as MediaProjection super-resolution preview):
- Windows marked `WindowManager.LayoutParams.FLAG_SECURE` and DRM-protected media surfaces are strictly respected by Android's `MediaProjection` / `SurfaceFlinger` security boundary.
- SmoothNya never attempts to strip `FLAG_SECURE`, hook SurfaceFlinger DRM checks, or capture protected banking/authentication/DRM content.
- Single-app capture (API 34+) is preferred whenever available, and self-capture feedback loops are detected and stopped cleanly.

---

## 5. Root Backend Policy (Strict Opt-In Only)

- Root (`su`) is **disabled by default** and never probed or invoked unless the user explicitly enables Root opt-in in settings.
- Even when enabled, Root carries the lowest backend preference score in `StrategyResolver`, is never chosen when a lower-privilege verified backend succeeds, and remains bound to the same snapshot, verification, and rollback guarantees as every other backend.

---

## 6. Signed Compatibility Database (`CompatDatabase`)

Compatibility data (`core/src/main/assets/compat_db_v1.json`) and any future remote updates are strictly **data-only** and guarded by two mandatory gates in `CompatDbSignatureVerifier`:

### Gate 1: Real Ed25519 Digital Signature Verification
- Uses standard JCA `KeyFactory.getInstance("Ed25519")` (`X509EncodedKeySpec`) and `Signature.getInstance("Ed25519")`.
- Any single-byte payload modification, invalid Base64 encoding, or mismatched key causes immediate fail-closed rejection before JSON parsing or merging.
- If a legacy runtime lacks an Ed25519 JCA provider (`NoSuchAlgorithmException`), verification fails closed with `providerUnavailable = true` and a diagnostic error — never falling back to unsigned acceptance.

### Gate 2: Strict Data-Only Schema Enforcement
Even if a remote payload carries a valid Ed25519 signature, `validateSafeRemotePayload(String json)` recursively inspects the entire JSON tree and rejects the payload if it contains:
- Any forbidden executable or privilege key at any depth (`shell`, `command`, `commands`, `cmd`, `exec`, `execute`, `script`, `scripts`, `dex`, `dexUrl`, `apkUrl`, `soUrl`, `nativeLib`, `binaryUrl`, `payloadUrl`, `securityPolicy`, `disableSelinux`, `selinux`, `grantPermission`, `grantPermissions`, `rootCommand`, `su`, `eval`, `className`, `reflectionTarget`).
- Any unexpected key outside the strict allowlist of compatibility metadata fields.
- Dangerous executable string patterns (`setenforce 0`, `sh -c`, `su -c`, `rm -rf`, `chmod +x`, or remote `.dex`/`.so`/`.apk`/`.sh` URLs).
- Non-integer Binder transaction IDs.

Legacy hardcoded transaction IDs (such as Oplus `4/11/13/16/18/21/31` and Vivo `rms` `36/24`) are explicitly marked `pendingReverify: true` so OTA firmware shifts trigger live verification rather than blind trust.

---

## 7. Privacy-Safe Diagnostics and Minimal Data Collection

- SmoothNya requires no network permissions for core offline operation and bundles zero third-party analytics or ad SDKs.
- Optional Accessibility service for per-app refresh-rate rules declares `android:canRetrieveWindowContent="false"`, subscribes solely to foreground window-state changes, and never reads on-screen text or UI hierarchy contents.
- Exported diagnostic reports (`RecoveryReport.getDiagnosticSummary()`, `FallbackExecutionResult.getTraceSteps()`, and compatibility diagnostics) contain only hardware/ROM identity, display modes, strategy IDs, verification verdicts, and recovery counters — never IMEI, serial numbers, Android ID, accounts, installed-app private data, or screen content.
