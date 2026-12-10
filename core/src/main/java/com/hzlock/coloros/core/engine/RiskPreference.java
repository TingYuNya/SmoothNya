package com.hzlock.coloros.core.engine;

/**
 * User-configurable execution risk tolerance controlling strategy ranking and safety gating.
 */
public enum RiskPreference {
    /**
     * Strictly prioritizes real-device verified/partial low-risk strategies with rollback support;
     * blocks untested or high-risk experimental paths.
     */
    CONSERVATIVE,

    /**
     * Default balanced mode: prefers verified strategies, permits theoretical vendor paths with
     * rollback when verified paths are unavailable, and blocks critical-risk unverified paths.
     */
    BALANCED,

    /**
     * Opt-in experimental mode: allows theoretical and untested strategies while still enforcing
     * pre-mutation snapshotting, live verification, and rollback-before-fallback.
     */
    EXPERIMENTAL
}
