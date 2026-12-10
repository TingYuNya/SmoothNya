package com.hzlock.coloros.core.engine;

import java.util.Locale;

/**
 * Truthful real-device verification tier for strategies and compatibility database records.
 */
public enum VerificationStatus {
    VERIFIED(40),
    PARTIAL(22),
    THEORETICAL(10),
    UNTESTED(2),
    UNSUPPORTED(-1000);

    private final int baseScore;

    VerificationStatus(int baseScore) {
        this.baseScore = baseScore;
    }

    public int getBaseScore() {
        return baseScore;
    }

    public boolean isExecutable() {
        return this != UNSUPPORTED;
    }

    public static VerificationStatus fromString(String value) {
        if (value == null || value.trim().isEmpty()) {
            return UNTESTED;
        }
        String normalized = value.trim().toUpperCase(Locale.US);
        for (VerificationStatus status : values()) {
            if (status.name().equals(normalized)) {
                return status;
            }
        }
        return UNTESTED;
    }
}
