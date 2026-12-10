package com.hzlock.coloros.core.superres;

/**
 * Lifecycle and operational state of {@link SuperResolutionEngine}.
 */
public enum SrState {
    IDLE,
    AWAITING_CONSENT,
    RUNNING,
    PAUSED_SECURE_CONTENT,
    PAUSED_FEEDBACK_LOOP,
    DEGRADED,
    STOPPED,
    ERROR;

    public boolean isActive() {
        return this == RUNNING || this == DEGRADED;
    }

    public boolean isPaused() {
        return this == PAUSED_SECURE_CONTENT || this == PAUSED_FEEDBACK_LOOP;
    }

    public boolean isStoppedOrError() {
        return this == IDLE || this == STOPPED || this == ERROR;
    }
}
