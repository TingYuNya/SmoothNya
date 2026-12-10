package com.hzlock.coloros.core.recovery;

/**
 * Enumerates all lifecycle and safety triggers that invoke {@link RecoveryManager}.
 */
public enum RecoveryTrigger {
    STRATEGY_FAILURE,
    APP_CRASH,
    PROCESS_KILL_COLD_START,
    BINDER_DISCONNECT,
    PERMISSION_REVOKED,
    DISPLAY_SWITCH,
    BOOT_COMPLETED,
    USER_ONE_TAP_RESTORE,
    EMERGENCY_STOP,
    UNCONFIRMED_TIMEOUT,
    THERMAL_PROTECTION
}
