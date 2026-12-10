# SmoothNya Fallback, Verification, and Recovery Engine (`FALLBACK_ENGINE.md`)

## 1. Overview

Every display or system state mutation in SmoothNya executes through `com.hzlock.coloros.core.engine.FallbackEngine`, backed by `CapabilityEngine`, `StrategyResolver`, `VerificationEngine`, `SnapshotManager`, and `RecoveryManager`.

The engine enforces three foundational invariants:
1. **No blind writes**: Capabilities, display modes, Binder service presence, and interface descriptors are probed strictly read-only before planning.
2. **Truthful verification**: Command exit code `0` or an Oplus `norm70_null:ok` Binder acknowledgement alone is never accepted as proof of an applied display lock.
3. **Rollback before downgrade**: On any apply failure, exception, timeout, verification mismatch, weak-signal rejection, or performance budget overrun, captured pre-mutation snapshots are restored first before retrying or moving to the next candidate strategy.

---

## 2. Strict 7-Stage Execution Pipeline

```text
1. PROBE     -> CapabilityEngine builds immutable DeviceCapabilities (read-only)
2. PLAN      -> StrategyResolver scores & filters candidates across 13 dimensions;
                checks circuit breaker, TTL failure cache, and anti-loop visited set
3. SNAPSHOT  -> SnapshotManager reads & atomically persists pre-mutation baselines
                (distinguishing ABSENT from present values; preserving original baseline)
4. APPLY     -> Executes selected ExecutionStrategy within timeout & performance budget
5. VERIFY    -> VerificationEngine confirms real live OS/Display state (rejects exit:0
                and unverified norm70_null:ok weak signals)
6. MONITOR   -> MonitorHook attaches thermal/display/performance health checks
7. RESTORE   -> On ANY failure in stages 4-6, executes strategy.rollback() AND
                RecoveryManager.restoreKeys() BEFORE retrying or advancing to next candidate
```

Every stage transition appends a timestamped `FallbackEngine.TraceStep` to `FallbackExecutionResult.getTraceSteps()`, and every downgrade appends an explicit machine-readable reason to `FallbackExecutionResult.getDowngradeReasons()`.

---

## 3. 13-Dimension Strategy Resolver

`StrategyResolver` evaluates every candidate `ExecutionStrategy` across 13 explicit dimensions recorded in `ScoredStrategy.getDimensionScores()` and sorts eligible candidates deterministically by descending total score (tie-broken by strategy `id()`):

| # | Dimension Key | Disqualification Gate | Scoring Role |
| --- | --- | --- | --- |
| 1 | `device_capability` | Disqualifies if strategy requires LTPO, VRR, or ARR absent on device | Rewards exact hardware capability match |
| 2 | `api_level` | Disqualifies if `apiLevel < minApi` or `apiLevel > maxApi` | Rewards exact API-pin matches over broad ranges |
| 3 | `vendor_rom` | Disqualifies on explicit vendor or ROM-family mismatch | Rewards exact vendor and ROM match |
| 4 | `firmware` | None (soft affinity) | Rewards matching firmware/fingerprint/ROM-version hint |
| 5 | `service_existence` | Disqualifies if `requiredServiceName()` is absent | Rewards confirmed present Binder services |
| 6 | `service_descriptor` | Disqualifies if live `IBinder.getInterfaceDescriptor()` differs from `requiredDescriptor()` | Rewards exact descriptor verification |
| 7 | `required_permission` | Disqualifies if `requiredPermission()` is not already granted | Enforces zero silent permission prompts |
| 8 | `granted_backend` | Disqualifies if `requiredBackendId()` is not in `capabilities.grantedBackendIds` | Enforces zero silent privilege escalation; prefers least-privileged granted backend |
| 9 | `historical_success_rate` | None | Laplace-smoothed `(s + 1) / (s + f + 2)` mapped to `[-20, +20]` |
| 10 | `verification_status` | Disqualifies `UNSUPPORTED` | `VERIFIED` (+40) > `PARTIAL` (+22) > `THEORETICAL` (+10) > `UNTESTED` (+2) |
| 11 | `estimated_performance_cost` | None | Lower `estimatedCostScore()` (`0..100`) receives higher score (`0..+20`) |
| 12 | `rollback_capability` | Disqualifies non-rollback strategies in `CONSERVATIVE` mode | `+15` for rollback support, `-15` without rollback |
| 13 | `user_risk_preference` | `CONSERVATIVE` blocks `HIGH`/`CRITICAL` and `UNTESTED`; `BALANCED` blocks unverified `CRITICAL` | Adjusts ranking across `CONSERVATIVE`, `BALANCED`, and `EXPERIMENTAL` |

---

## 4. Verification Truthfulness Guards

`VerificationEngine` wraps every `StrategyVerifier` with two unconditional weak-signal guards:

- **`rejectExitCodeOnly`**: Rejects any invocation that only observed exit code `0` or returned non-specific state strings (`""`, `"ok"`, `"0"`, `"exit:0"`, `"exit_code_0"`, `"success"`) without an independent live state read-back.
- **`rejectUnverifiedOplusNorm70`**: Explicitly rejects Oplus `norm70_null:ok` acknowledgements unless independent physical `Display.Mode` read-back confirms the active refresh rate matches the target within tolerance (default `3.5 Hz`).

This prevents false-positive lock reporting such as the documented ColorOS 16.1 Find X8 Ultra `v1.4.2` behavior where Binder calls returned without error while the physical display stayed at 60 Hz.

---

## 5. Stability Controls: Retries, Backoff, Cache, Circuit Breaker, Anti-Loop

Configured via `FallbackEngine.Policy`:

1. **Finite per-strategy retries**: Each strategy runs `1 + maxRetriesPerStrategy` attempts at most (never unbounded loops).
2. **Bounded exponential backoff**: Retry `k` sleeps `min(maxBackoffMs, initialBackoffMs * 2^(k - 1))` using an injectable `Sleeper` (deterministic zero-delay recording in unit tests).
3. **TTL failure-path cache**: Once a strategy exhausts its retries, `(featureKey, strategyId)` is cached for `failureCacheTtlMs` so subsequent executions skip the broken path cleanly until TTL expiry or explicit cache invalidation.
4. **Session circuit breaker**: Consecutive strategy failures increment a session counter. Reaching `circuitBreakerThreshold` trips the breaker for `circuitBreakerCooldownMs`, returning `circuitBroken = true` and halting further mutations until cooldown expires or the user resets it. Any verified success resets the failure counter to `0`.
5. **Anti-loop visited-strategy set**: Every execution maintains a per-run `Set<String> visitedStrategyIds`. Duplicate or cyclic strategy IDs are skipped immediately with `anti_loop_skip:<id>`.
6. **Performance budget enforcement**: If `applyResult.getElapsedMs()` exceeds `policy.performanceBudgetMs` or `context.timeoutMs`, or if Stage 6 `MonitorHook` returns `MonitorOutcome.budgetOverrun(...)`, the engine immediately triggers Stage 7 `RESTORE` and downgrades.

---

## 6. Durable Snapshots and External-Modification Guard

Package `com.hzlock.coloros.core.recovery` ensures crash-proof, reboot-safe, non-destructive restoration:

- **Explicit `ABSENT` modeling (`SnapshotValue`)**: Records `existed = false` with `originalValue = null` when a key did not exist prior to mutation. Restoring an `ABSENT` snapshot calls `StateWriter.delete(...)` instead of writing `"null"` or `"0"`.
- **Atomic disk persistence (`FileSnapshotStore`)**: Serializes snapshots to JSON in a sibling temporary file, flushes and fsyncs the file descriptor, and atomically replaces the target file (`Files.move` with `ATOMIC_MOVE` + `REPLACE_EXISTING` fallback). Process kills or power loss mid-write leave the previous valid snapshot file intact.
- **Session baseline preservation (`SnapshotManager`)**: Capturing a key twice in one active session (for example `60 -> 90 -> 120`) preserves the original pre-session baseline (`60`, or `ABSENT`) and only updates `expectedAppliedValue`.
- **Lifecycle recovery triggers (`RecoveryTrigger`)**: Supports `STRATEGY_FAILURE`, `APP_CRASH`, `PROCESS_KILL_COLD_START`, `BINDER_DISCONNECT`, `PERMISSION_REVOKED`, `DISPLAY_SWITCH`, `BOOT_COMPLETED`, `USER_ONE_TAP_RESTORE`, `EMERGENCY_STOP`, `UNCONFIRMED_TIMEOUT`, and `THERMAL_PROTECTION`.
- **LIFO unwind order**: Snapshots are restored in reverse capture order so multi-key sequences (such as `min_refresh_rate` -> `peak_refresh_rate`) unwind cleanly.
- **External-Modification Guard (`RecoveryManager`)**: Before restoring each key, live OS state is read back.
  - If `current == original`: marked `SKIPPED_ALREADY_ORIGINAL` and cleaned up.
  - If `current != expectedAppliedValue` AND `current != originalValue`: the user or OS modified this key externally. Unless `forceUserOverride == true`, `RecoveryManager` logs a conflict warning, skips overwriting the key (`SKIPPED_EXTERNAL_MODIFICATION`), records the conflict in `RecoveryReport`, and retains the snapshot only if the user later invokes an explicit forced restore.
