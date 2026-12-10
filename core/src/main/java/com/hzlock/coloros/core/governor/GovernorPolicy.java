package com.hzlock.coloros.core.governor;

import android.os.PowerManager;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable threshold, hysteresis deadband, and cooldown policy for {@link PerformanceGovernor}.
 *
 * <p>Degrade thresholds and recovery thresholds are intentionally separated by explicit hysteresis
 * margins and a recovery cooldown (&gt;= 15 s by default) so thermal or frame-time fluctuations
 * near a threshold cannot cause tier oscillation.
 */
public final class GovernorPolicy {

    public static final float DEFAULT_TARGET_FRAME_BUDGET_MS = 1000.0f / 60.0f;

    // Degrade thresholds (PowerManager.THERMAL_STATUS_MODERATE = 2, CRITICAL = 4)
    public static final int DEFAULT_DEGRADE_THERMAL_STATUS = PowerManager.THERMAL_STATUS_MODERATE;
    public static final int DEFAULT_EMERGENCY_THERMAL_STATUS = PowerManager.THERMAL_STATUS_CRITICAL;
    public static final float DEFAULT_DEGRADE_BATTERY_TEMP_C = 42.0f;
    public static final float DEFAULT_EMERGENCY_BATTERY_TEMP_C = 47.0f;
    public static final float DEFAULT_DEGRADE_SOC_TEMP_C = 78.0f;
    public static final float DEFAULT_EMERGENCY_SOC_TEMP_C = 90.0f;
    public static final float DEFAULT_DEGRADE_FRAME_TIME_MULTIPLIER = 1.25f;
    public static final float DEFAULT_DEGRADE_DROPPED_FRAME_RATE = 0.10f;
    public static final long DEFAULT_DEGRADE_SUSTAIN_MS = 3_000L;
    public static final long DEFAULT_DEGRADE_STEP_COOLDOWN_MS = 3_000L;

    // Recovery thresholds (PowerManager.THERMAL_STATUS_LIGHT = 1)
    public static final int DEFAULT_RECOVER_MAX_THERMAL_STATUS = PowerManager.THERMAL_STATUS_LIGHT;
    public static final float DEFAULT_RECOVER_MAX_BATTERY_TEMP_C = 38.0f;
    public static final float DEFAULT_RECOVER_MAX_SOC_TEMP_C = 68.0f;
    public static final float DEFAULT_RECOVER_FRAME_TIME_MULTIPLIER = 0.85f;
    public static final float DEFAULT_RECOVER_MAX_DROPPED_FRAME_RATE = 0.02f;
    public static final long DEFAULT_RECOVER_COOLDOWN_MS = 15_000L;
    public static final long DEFAULT_RECOVER_SUSTAIN_MS = 0L;

    private final float targetFrameBudgetMs;
    private final int degradeThermalStatus;
    private final int emergencyThermalStatus;
    private final float degradeBatteryTempC;
    private final float emergencyBatteryTempC;
    private final float degradeSocTempC;
    private final float emergencySocTempC;
    private final float degradeFrameTimeMultiplier;
    private final float degradeDroppedFrameRate;
    private final long degradeSustainMs;
    private final long degradeStepCooldownMs;

    private final int recoverMaxThermalStatus;
    private final float recoverMaxBatteryTempC;
    private final float recoverMaxSocTempC;
    private final float recoverFrameTimeMultiplier;
    private final float recoverMaxDroppedFrameRate;
    private final long recoverCooldownMs;
    private final long recoverSustainMs;

    private GovernorPolicy(Builder builder) {
        this.targetFrameBudgetMs = builder.targetFrameBudgetMs;
        this.degradeThermalStatus = builder.degradeThermalStatus;
        this.emergencyThermalStatus = builder.emergencyThermalStatus;
        this.degradeBatteryTempC = builder.degradeBatteryTempC;
        this.emergencyBatteryTempC = builder.emergencyBatteryTempC;
        this.degradeSocTempC = builder.degradeSocTempC;
        this.emergencySocTempC = builder.emergencySocTempC;
        this.degradeFrameTimeMultiplier = builder.degradeFrameTimeMultiplier;
        this.degradeDroppedFrameRate = builder.degradeDroppedFrameRate;
        this.degradeSustainMs = builder.degradeSustainMs;
        this.degradeStepCooldownMs = builder.degradeStepCooldownMs;

        this.recoverMaxThermalStatus = builder.recoverMaxThermalStatus;
        this.recoverMaxBatteryTempC = builder.recoverMaxBatteryTempC;
        this.recoverMaxSocTempC = builder.recoverMaxSocTempC;
        this.recoverFrameTimeMultiplier = builder.recoverFrameTimeMultiplier;
        this.recoverMaxDroppedFrameRate = builder.recoverMaxDroppedFrameRate;
        this.recoverCooldownMs = builder.recoverCooldownMs;
        this.recoverSustainMs = builder.recoverSustainMs;

        validate();
    }

    private void validate() {
        if (!TelemetrySnapshot.isAvailable(targetFrameBudgetMs) || targetFrameBudgetMs <= 0.0f) {
            throw new IllegalArgumentException("targetFrameBudgetMs must be > 0");
        }
        if (recoverMaxThermalStatus < 0 || recoverMaxThermalStatus >= degradeThermalStatus) {
            throw new IllegalArgumentException(
                    "recoverMaxThermalStatus (" + recoverMaxThermalStatus
                            + ") must be >= 0 and < degradeThermalStatus (" + degradeThermalStatus + ")");
        }
        if (emergencyThermalStatus < degradeThermalStatus) {
            throw new IllegalArgumentException(
                    "emergencyThermalStatus (" + emergencyThermalStatus
                            + ") must be >= degradeThermalStatus (" + degradeThermalStatus + ")");
        }
        if (recoverMaxBatteryTempC >= degradeBatteryTempC) {
            throw new IllegalArgumentException(
                    "recoverMaxBatteryTempC must be strictly less than degradeBatteryTempC (hysteresis margin)");
        }
        if (emergencyBatteryTempC <= degradeBatteryTempC) {
            throw new IllegalArgumentException(
                    "emergencyBatteryTempC must be > degradeBatteryTempC");
        }
        if (recoverMaxSocTempC >= degradeSocTempC) {
            throw new IllegalArgumentException(
                    "recoverMaxSocTempC must be strictly less than degradeSocTempC (hysteresis margin)");
        }
        if (emergencySocTempC <= degradeSocTempC) {
            throw new IllegalArgumentException(
                    "emergencySocTempC must be > degradeSocTempC");
        }
        if (recoverFrameTimeMultiplier <= 0.0f || recoverFrameTimeMultiplier >= degradeFrameTimeMultiplier) {
            throw new IllegalArgumentException(
                    "recoverFrameTimeMultiplier must be in (0, degradeFrameTimeMultiplier)");
        }
        if (recoverMaxDroppedFrameRate < 0.0f || recoverMaxDroppedFrameRate >= degradeDroppedFrameRate) {
            throw new IllegalArgumentException(
                    "recoverMaxDroppedFrameRate must be >= 0 and < degradeDroppedFrameRate");
        }
        if (degradeSustainMs < 0L || degradeStepCooldownMs < 0L
                || recoverCooldownMs < 0L || recoverSustainMs < 0L) {
            throw new IllegalArgumentException("Durations and cooldowns must be >= 0");
        }
    }

    public static GovernorPolicy defaults() {
        return builder().build();
    }

    public static GovernorPolicy forTargetFps(float targetFps) {
        if (!TelemetrySnapshot.isAvailable(targetFps) || targetFps <= 0.0f) {
            throw new IllegalArgumentException("targetFps must be > 0, got " + targetFps);
        }
        return builder().targetFrameBudgetMs(1000.0f / targetFps).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return builder()
                .targetFrameBudgetMs(targetFrameBudgetMs)
                .degradeThermalStatus(degradeThermalStatus)
                .emergencyThermalStatus(emergencyThermalStatus)
                .degradeBatteryTempC(degradeBatteryTempC)
                .emergencyBatteryTempC(emergencyBatteryTempC)
                .degradeSocTempC(degradeSocTempC)
                .emergencySocTempC(emergencySocTempC)
                .degradeFrameTimeMultiplier(degradeFrameTimeMultiplier)
                .degradeDroppedFrameRate(degradeDroppedFrameRate)
                .degradeSustainMs(degradeSustainMs)
                .degradeStepCooldownMs(degradeStepCooldownMs)
                .recoverMaxThermalStatus(recoverMaxThermalStatus)
                .recoverMaxBatteryTempC(recoverMaxBatteryTempC)
                .recoverMaxSocTempC(recoverMaxSocTempC)
                .recoverFrameTimeMultiplier(recoverFrameTimeMultiplier)
                .recoverMaxDroppedFrameRate(recoverMaxDroppedFrameRate)
                .recoverCooldownMs(recoverCooldownMs)
                .recoverSustainMs(recoverSustainMs);
    }

    public float getTargetFrameBudgetMs() {
        return targetFrameBudgetMs;
    }

    public int getDegradeThermalStatus() {
        return degradeThermalStatus;
    }

    public int getEmergencyThermalStatus() {
        return emergencyThermalStatus;
    }

    public float getDegradeBatteryTempC() {
        return degradeBatteryTempC;
    }

    public float getEmergencyBatteryTempC() {
        return emergencyBatteryTempC;
    }

    public float getDegradeSocTempC() {
        return degradeSocTempC;
    }

    public float getEmergencySocTempC() {
        return emergencySocTempC;
    }

    public float getDegradeFrameTimeMultiplier() {
        return degradeFrameTimeMultiplier;
    }

    public float getDegradeFrameTimeThresholdMs() {
        return targetFrameBudgetMs * degradeFrameTimeMultiplier;
    }

    public float getDegradeDroppedFrameRate() {
        return degradeDroppedFrameRate;
    }

    public long getDegradeSustainMs() {
        return degradeSustainMs;
    }

    public long getDegradeStepCooldownMs() {
        return degradeStepCooldownMs;
    }

    public int getRecoverMaxThermalStatus() {
        return recoverMaxThermalStatus;
    }

    public float getRecoverMaxBatteryTempC() {
        return recoverMaxBatteryTempC;
    }

    public float getRecoverMaxSocTempC() {
        return recoverMaxSocTempC;
    }

    public float getRecoverFrameTimeMultiplier() {
        return recoverFrameTimeMultiplier;
    }

    public float getRecoverFrameTimeThresholdMs() {
        return targetFrameBudgetMs * recoverFrameTimeMultiplier;
    }

    public float getRecoverMaxDroppedFrameRate() {
        return recoverMaxDroppedFrameRate;
    }

    public long getRecoverCooldownMs() {
        return recoverCooldownMs;
    }

    public long getRecoverSustainMs() {
        return recoverSustainMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GovernorPolicy that)) return false;
        return Float.compare(that.targetFrameBudgetMs, targetFrameBudgetMs) == 0
                && degradeThermalStatus == that.degradeThermalStatus
                && emergencyThermalStatus == that.emergencyThermalStatus
                && Float.compare(that.degradeBatteryTempC, degradeBatteryTempC) == 0
                && Float.compare(that.emergencyBatteryTempC, emergencyBatteryTempC) == 0
                && Float.compare(that.degradeSocTempC, degradeSocTempC) == 0
                && Float.compare(that.emergencySocTempC, emergencySocTempC) == 0
                && Float.compare(that.degradeFrameTimeMultiplier, degradeFrameTimeMultiplier) == 0
                && Float.compare(that.degradeDroppedFrameRate, degradeDroppedFrameRate) == 0
                && degradeSustainMs == that.degradeSustainMs
                && degradeStepCooldownMs == that.degradeStepCooldownMs
                && recoverMaxThermalStatus == that.recoverMaxThermalStatus
                && Float.compare(that.recoverMaxBatteryTempC, recoverMaxBatteryTempC) == 0
                && Float.compare(that.recoverMaxSocTempC, recoverMaxSocTempC) == 0
                && Float.compare(that.recoverFrameTimeMultiplier, recoverFrameTimeMultiplier) == 0
                && Float.compare(that.recoverMaxDroppedFrameRate, recoverMaxDroppedFrameRate) == 0
                && recoverCooldownMs == that.recoverCooldownMs
                && recoverSustainMs == that.recoverSustainMs;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                targetFrameBudgetMs,
                degradeThermalStatus,
                emergencyThermalStatus,
                degradeBatteryTempC,
                emergencyBatteryTempC,
                degradeSocTempC,
                emergencySocTempC,
                degradeFrameTimeMultiplier,
                degradeDroppedFrameRate,
                degradeSustainMs,
                degradeStepCooldownMs,
                recoverMaxThermalStatus,
                recoverMaxBatteryTempC,
                recoverMaxSocTempC,
                recoverFrameTimeMultiplier,
                recoverMaxDroppedFrameRate,
                recoverCooldownMs,
                recoverSustainMs);
    }

    @Override
    public String toString() {
        return String.format(
                Locale.US,
                "GovernorPolicy{budget=%.2fms, degrade=[thermal>=%d, batt>=%.1fC, p95>%.2fms, sustain=%dms], "
                        + "recover=[thermal<=%d, batt<=%.1fC, p95<=%.2fms, cooldown=%dms], emergency=[thermal>=%d, batt>=%.1fC]}",
                targetFrameBudgetMs,
                degradeThermalStatus,
                degradeBatteryTempC,
                getDegradeFrameTimeThresholdMs(),
                degradeSustainMs,
                recoverMaxThermalStatus,
                recoverMaxBatteryTempC,
                getRecoverFrameTimeThresholdMs(),
                recoverCooldownMs,
                emergencyThermalStatus,
                emergencyBatteryTempC);
    }

    public static final class Builder {
        private float targetFrameBudgetMs = DEFAULT_TARGET_FRAME_BUDGET_MS;
        private int degradeThermalStatus = DEFAULT_DEGRADE_THERMAL_STATUS;
        private int emergencyThermalStatus = DEFAULT_EMERGENCY_THERMAL_STATUS;
        private float degradeBatteryTempC = DEFAULT_DEGRADE_BATTERY_TEMP_C;
        private float emergencyBatteryTempC = DEFAULT_EMERGENCY_BATTERY_TEMP_C;
        private float degradeSocTempC = DEFAULT_DEGRADE_SOC_TEMP_C;
        private float emergencySocTempC = DEFAULT_EMERGENCY_SOC_TEMP_C;
        private float degradeFrameTimeMultiplier = DEFAULT_DEGRADE_FRAME_TIME_MULTIPLIER;
        private float degradeDroppedFrameRate = DEFAULT_DEGRADE_DROPPED_FRAME_RATE;
        private long degradeSustainMs = DEFAULT_DEGRADE_SUSTAIN_MS;
        private long degradeStepCooldownMs = DEFAULT_DEGRADE_STEP_COOLDOWN_MS;

        private int recoverMaxThermalStatus = DEFAULT_RECOVER_MAX_THERMAL_STATUS;
        private float recoverMaxBatteryTempC = DEFAULT_RECOVER_MAX_BATTERY_TEMP_C;
        private float recoverMaxSocTempC = DEFAULT_RECOVER_MAX_SOC_TEMP_C;
        private float recoverFrameTimeMultiplier = DEFAULT_RECOVER_FRAME_TIME_MULTIPLIER;
        private float recoverMaxDroppedFrameRate = DEFAULT_RECOVER_MAX_DROPPED_FRAME_RATE;
        private long recoverCooldownMs = DEFAULT_RECOVER_COOLDOWN_MS;
        private long recoverSustainMs = DEFAULT_RECOVER_SUSTAIN_MS;

        public Builder targetFrameBudgetMs(float targetFrameBudgetMs) {
            this.targetFrameBudgetMs = targetFrameBudgetMs;
            return this;
        }

        public Builder targetFps(float targetFps) {
            if (!TelemetrySnapshot.isAvailable(targetFps) || targetFps <= 0.0f) {
                throw new IllegalArgumentException("targetFps must be > 0, got " + targetFps);
            }
            this.targetFrameBudgetMs = 1000.0f / targetFps;
            return this;
        }

        public Builder degradeThermalStatus(int degradeThermalStatus) {
            this.degradeThermalStatus = degradeThermalStatus;
            return this;
        }

        public Builder emergencyThermalStatus(int emergencyThermalStatus) {
            this.emergencyThermalStatus = emergencyThermalStatus;
            return this;
        }

        public Builder degradeBatteryTempC(float degradeBatteryTempC) {
            this.degradeBatteryTempC = degradeBatteryTempC;
            return this;
        }

        public Builder emergencyBatteryTempC(float emergencyBatteryTempC) {
            this.emergencyBatteryTempC = emergencyBatteryTempC;
            return this;
        }

        public Builder degradeSocTempC(float degradeSocTempC) {
            this.degradeSocTempC = degradeSocTempC;
            return this;
        }

        public Builder emergencySocTempC(float emergencySocTempC) {
            this.emergencySocTempC = emergencySocTempC;
            return this;
        }

        public Builder degradeFrameTimeMultiplier(float degradeFrameTimeMultiplier) {
            this.degradeFrameTimeMultiplier = degradeFrameTimeMultiplier;
            return this;
        }

        public Builder degradeDroppedFrameRate(float degradeDroppedFrameRate) {
            this.degradeDroppedFrameRate = degradeDroppedFrameRate;
            return this;
        }

        public Builder degradeSustainMs(long degradeSustainMs) {
            this.degradeSustainMs = degradeSustainMs;
            return this;
        }

        public Builder degradeStepCooldownMs(long degradeStepCooldownMs) {
            this.degradeStepCooldownMs = degradeStepCooldownMs;
            return this;
        }

        public Builder recoverMaxThermalStatus(int recoverMaxThermalStatus) {
            this.recoverMaxThermalStatus = recoverMaxThermalStatus;
            return this;
        }

        public Builder recoverMaxBatteryTempC(float recoverMaxBatteryTempC) {
            this.recoverMaxBatteryTempC = recoverMaxBatteryTempC;
            return this;
        }

        public Builder recoverMaxSocTempC(float recoverMaxSocTempC) {
            this.recoverMaxSocTempC = recoverMaxSocTempC;
            return this;
        }

        public Builder recoverFrameTimeMultiplier(float recoverFrameTimeMultiplier) {
            this.recoverFrameTimeMultiplier = recoverFrameTimeMultiplier;
            return this;
        }

        public Builder recoverMaxDroppedFrameRate(float recoverMaxDroppedFrameRate) {
            this.recoverMaxDroppedFrameRate = recoverMaxDroppedFrameRate;
            return this;
        }

        public Builder recoverCooldownMs(long recoverCooldownMs) {
            this.recoverCooldownMs = recoverCooldownMs;
            return this;
        }

        public Builder recoverSustainMs(long recoverSustainMs) {
            this.recoverSustainMs = recoverSustainMs;
            return this;
        }

        public GovernorPolicy build() {
            return new GovernorPolicy(this);
        }
    }
}
