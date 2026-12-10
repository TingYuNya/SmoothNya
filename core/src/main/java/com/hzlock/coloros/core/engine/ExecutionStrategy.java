package com.hzlock.coloros.core.engine;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Contract for a single candidate execution strategy targeting a display/platform feature.
 *
 * Strategies declare their exact hardware, API, service, descriptor, backend, permission, risk,
 * cost, rollback, and snapshot-target requirements so {@link StrategyResolver} and
 * {@link FallbackEngine} can plan, snapshot, apply, verify, monitor, and roll back cleanly.
 */
public interface ExecutionStrategy {

    String id();

    String featureKey();

    String displayName();

    /**
     * Decoupled backend identifier (e.g. "normal_sdk", "write_settings", "secure_settings",
     * "shizuku", "wireless_adb", "dhizuku", "root", "read_only").
     */
    String requiredBackendId();

    /**
     * Optional Binder service name required by this strategy (null if none).
     */
    String requiredServiceName();

    /**
     * Optional exact Binder interface descriptor required by this strategy (null if none).
     */
    String requiredDescriptor();

    int minApi();

    int maxApi();

    VerificationStatus verificationStatus();

    /**
     * Estimated runtime performance/power/latency overhead score in [0..100] (lower is cheaper).
     */
    int estimatedCostScore();

    boolean supportsRollback();

    StrategyRiskLevel riskLevel();

    /**
     * Declares every state key this strategy will mutate so Stage 3 can capture baselines first.
     */
    List<SnapshotTarget> snapshotTargets(ExecutionContext context);

    /**
     * Applies the mutation. Never considered successful until Stage 5 verification succeeds.
     */
    StrategyApplyResult apply(ExecutionContext context) throws Exception;

    /**
     * Strategy-specific rollback hook (e.g., releasing in-memory Binder tokens or sessions) invoked
     * alongside {@link com.hzlock.coloros.core.recovery.RecoveryManager} state restoration.
     */
    boolean rollback(ExecutionContext context) throws Exception;

    /**
     * Optional lowercase vendor allowlist (empty = vendor-agnostic).
     */
    default Set<String> targetVendors() {
        return Collections.emptySet();
    }

    /**
     * Optional lowercase ROM family allowlist (empty = ROM-agnostic).
     */
    default Set<String> targetRomFamilies() {
        return Collections.emptySet();
    }

    /**
     * Optional firmware/fingerprint substring or prefix for exact firmware boost.
     */
    default String targetFirmwareHint() {
        return null;
    }

    /**
     * Optional Android permission string required beyond backend presence (null if none).
     */
    default String requiredPermission() {
        return null;
    }

    default boolean requiresLtpo() {
        return false;
    }

    default boolean requiresVrr() {
        return false;
    }

    default boolean requiresArr() {
        return false;
    }
}
