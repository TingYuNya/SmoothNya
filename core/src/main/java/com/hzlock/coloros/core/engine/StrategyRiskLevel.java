package com.hzlock.coloros.core.engine;

/**
 * Risk classification for a single candidate execution strategy.
 */
public enum StrategyRiskLevel {
    LOW(0),
    MEDIUM(1),
    HIGH(2),
    CRITICAL(3);

    private final int severity;

    StrategyRiskLevel(int severity) {
        this.severity = severity;
    }

    public int getSeverity() {
        return severity;
    }
}
