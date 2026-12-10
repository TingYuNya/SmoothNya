package com.hzlock.coloros.core.framegen;

/**
 * Explicit runtime states for SmoothNya's isolated experimental {@link FrameGenerationEngine}.
 */
public enum FrameGenState {
    IDLE,
    RUNNING,
    BYPASS_SCENE_CUT,
    BYPASS_DUPLICATE,
    AUTO_DISABLED_LATENCY,
    AUTO_DISABLED_JITTER,
    AUTO_DISABLED_FLOW_FAILURE,
    AUTO_DISABLED_THERMAL,
    ERROR;

    public boolean isAutoDisabled() {
        return this == AUTO_DISABLED_LATENCY
                || this == AUTO_DISABLED_JITTER
                || this == AUTO_DISABLED_FLOW_FAILURE
                || this == AUTO_DISABLED_THERMAL;
    }

    public boolean isBypass() {
        return this == BYPASS_SCENE_CUT || this == BYPASS_DUPLICATE;
    }

    public boolean isActiveSynthesisSession() {
        return this == RUNNING || this == BYPASS_SCENE_CUT || this == BYPASS_DUPLICATE;
    }
}
