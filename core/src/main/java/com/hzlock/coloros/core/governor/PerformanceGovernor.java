package com.hzlock.coloros.core.governor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hysteresis-driven thermal and frame-budget performance governor.
 *
 * <p>Behavior guarantees:
 * <ul>
 *   <li>Under sustained overheating or frame-budget overrun, steps strictly downward one tier at a
 *       time: {@code FULL_ENHANCED -> FRAMEGEN_PAUSED -> SR_REDUCED -> NATIVE_BYPASS}.</li>
 *   <li>Under critical/emergency thermal conditions, bypasses immediately to
 *       {@link GovernorTier#NATIVE_BYPASS} with zero sustain delay.</li>
 *   <li>Steps back up strictly one tier at a time only after every readable metric is inside the
 *       hysteresis recovery band AND the configured cooldown window has elapsed without
 *       entering the deadband or stress zone.</li>
 *   <li>Never attempts to defeat OS thermal throttling or fabricate unreadable telemetry.</li>
 * </ul>
 */
public final class PerformanceGovernor {

    public static final int DEFAULT_MAX_HISTORY = 256;
    private static final long UNSET_TIME = Long.MIN_VALUE;

    /**
     * Listener notified when the governor transitions tiers or evaluates telemetry.
     */
    public interface GovernorListener {
        void onTierChanged(GovernorDecision decision, TelemetrySnapshot telemetry);

        default void onTelemetryEvaluated(GovernorDecision decision, TelemetrySnapshot telemetry) {
            // Optional hook for live HUD subscribers.
        }
    }

    private final Object lock = new Object();
    private final CopyOnWriteArrayList<GovernorListener> listeners = new CopyOnWriteArrayList<>();
    private final Deque<GovernorDecision> decisionHistory = new ArrayDeque<>();
    private final int maxHistory;

    private GovernorPolicy policy;
    private GovernorTier currentTier = GovernorTier.FULL_ENHANCED;
    private TelemetrySnapshot latestTelemetry = TelemetrySnapshot.empty(0L);
    private GovernorDecision latestDecision;
    private boolean hasTelemetry;

    private long lastEvaluatedMs = UNSET_TIME;
    private long lastTransitionMs = UNSET_TIME;
    private long degradeConditionSinceMs = UNSET_TIME;
    private long recoverConditionSinceMs = UNSET_TIME;
    private long lastNonRecoverableMs = UNSET_TIME;

    public PerformanceGovernor() {
        this(GovernorPolicy.defaults(), DEFAULT_MAX_HISTORY);
    }

    public PerformanceGovernor(GovernorPolicy policy) {
        this(policy, DEFAULT_MAX_HISTORY);
    }

    public PerformanceGovernor(GovernorPolicy policy, int maxHistory) {
        this.policy = Objects.requireNonNull(policy, "policy");
        if (maxHistory < 1) {
            throw new IllegalArgumentException("maxHistory must be >= 1, got " + maxHistory);
        }
        this.maxHistory = maxHistory;
    }

    public void addListener(GovernorListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(GovernorListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public GovernorPolicy getPolicy() {
        synchronized (lock) {
            return policy;
        }
    }

    public void updatePolicy(GovernorPolicy newPolicy) {
        Objects.requireNonNull(newPolicy, "newPolicy");
        synchronized (lock) {
            this.policy = newPolicy;
        }
    }

    public GovernorTier getCurrentTier() {
        synchronized (lock) {
            return currentTier;
        }
    }

    public TelemetrySnapshot getLatestTelemetry() {
        synchronized (lock) {
            return latestTelemetry;
        }
    }

    public boolean hasTelemetry() {
        synchronized (lock) {
            return hasTelemetry;
        }
    }

    public GovernorDecision getLatestDecision() {
        synchronized (lock) {
            return latestDecision;
        }
    }

    /**
     * Returns an immutable chronological snapshot of recorded tier-change decisions.
     */
    public List<GovernorDecision> getDecisionHistory() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(decisionHistory));
        }
    }

    /**
     * Evaluates a fresh {@link TelemetrySnapshot} through the hysteresis state machine.
     */
    public GovernorDecision evaluate(TelemetrySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");

        GovernorDecision decision;
        synchronized (lock) {
            long now = normalizeTimestampLocked(snapshot.getTimestampMs());
            this.latestTelemetry = snapshot;
            this.hasTelemetry = true;

            GovernorTier previous = currentTier;

            // 1. Immediate emergency thermal bypass (zero sustain delay)
            String emergencyReason = detectEmergencyCondition(snapshot, policy);
            if (emergencyReason != null) {
                degradeConditionSinceMs = UNSET_TIME;
                recoverConditionSinceMs = UNSET_TIME;
                lastNonRecoverableMs = now;
                currentTier = GovernorTier.NATIVE_BYPASS;
                if (previous != currentTier) {
                    lastTransitionMs = now;
                }
                decision = new GovernorDecision(previous, currentTier, emergencyReason, now);
                recordDecisionLocked(decision);
            } else {
                // 2. Normal sustained stress check
                String degradeReason = detectDegradeCondition(snapshot, policy);
                if (degradeReason != null) {
                    recoverConditionSinceMs = UNSET_TIME;
                    lastNonRecoverableMs = now;
                    if (degradeConditionSinceMs == UNSET_TIME) {
                        degradeConditionSinceMs = now;
                    }
                    long sustainedMs = now - degradeConditionSinceMs;
                    long sinceTransitionMs = (lastTransitionMs == UNSET_TIME)
                            ? Long.MAX_VALUE
                            : (now - lastTransitionMs);

                    if (currentTier != GovernorTier.NATIVE_BYPASS
                            && sustainedMs >= policy.getDegradeSustainMs()
                            && sinceTransitionMs >= policy.getDegradeStepCooldownMs()) {
                        currentTier = currentTier.stepDown();
                        lastTransitionMs = now;
                        // Keep continuous stress tracking anchored to the transition timestamp
                        // so ongoing stress steps cleanly once per sustain window.
                        degradeConditionSinceMs = now;
                        decision = new GovernorDecision(
                                previous,
                                currentTier,
                                "step_down:" + degradeReason + " (sustained=" + sustainedMs + "ms)",
                                now);
                    } else {
                        String holdReason = (currentTier == GovernorTier.NATIVE_BYPASS)
                                ? "at_safest_bypass:" + degradeReason
                                : "stress_pending_sustain:" + degradeReason
                                        + " (" + sustainedMs + "/" + policy.getDegradeSustainMs() + "ms)";
                        decision = new GovernorDecision(previous, currentTier, holdReason, now);
                    }
                    recordDecisionLocked(decision);
                } else if (!snapshot.hasAnyGovernorSignal()) {
                    // 3. No readable governor signals: never guess or blindly upgrade.
                    degradeConditionSinceMs = UNSET_TIME;
                    recoverConditionSinceMs = UNSET_TIME;
                    lastNonRecoverableMs = now;
                    decision = new GovernorDecision(previous, currentTier, "no_readable_telemetry_hold", now);
                    recordDecisionLocked(decision);
                } else if (isWithinRecoveryBand(snapshot, policy)) {
                    // 4. All readable signals are strictly within recovery band.
                    degradeConditionSinceMs = UNSET_TIME;
                    if (recoverConditionSinceMs == UNSET_TIME) {
                        recoverConditionSinceMs = now;
                    }
                    long sinceTransitionMs = (lastTransitionMs == UNSET_TIME)
                            ? Long.MAX_VALUE
                            : (now - lastTransitionMs);
                    long sinceNonRecoverableMs = (lastNonRecoverableMs == UNSET_TIME)
                            ? Long.MAX_VALUE
                            : (now - lastNonRecoverableMs);
                    long recoverSustainElapsed = now - recoverConditionSinceMs;

                    if (currentTier != GovernorTier.FULL_ENHANCED
                            && sinceTransitionMs >= policy.getRecoverCooldownMs()
                            && sinceNonRecoverableMs >= policy.getRecoverCooldownMs()
                            && recoverSustainElapsed >= policy.getRecoverSustainMs()) {
                        currentTier = currentTier.stepUp();
                        lastTransitionMs = now;
                        recoverConditionSinceMs = now;
                        decision = new GovernorDecision(
                                previous,
                                currentTier,
                                "step_up:recovered_after_cooldown (cooldown=" + sinceTransitionMs + "ms)",
                                now);
                    } else {
                        String reason = (currentTier == GovernorTier.FULL_ENHANCED)
                                ? "steady_full_enhanced"
                                : "recovery_cooldown_active ("
                                        + Math.min(sinceTransitionMs, sinceNonRecoverableMs)
                                        + "/" + policy.getRecoverCooldownMs() + "ms)";
                        decision = new GovernorDecision(previous, currentTier, reason, now);
                    }
                    recordDecisionLocked(decision);
                } else {
                    // 5. Hysteresis deadband: hold current tier with zero oscillation.
                    degradeConditionSinceMs = UNSET_TIME;
                    recoverConditionSinceMs = UNSET_TIME;
                    lastNonRecoverableMs = now;
                    decision = new GovernorDecision(previous, currentTier, "hysteresis_deadband_hold", now);
                    recordDecisionLocked(decision);
                }
            }
        }

        notifyListeners(decision, snapshot);
        return decision;
    }

    /**
     * Immediately forces {@link GovernorTier#NATIVE_BYPASS} (for example, on user Emergency Stop
     * or external pipeline safety fault).
     */
    public GovernorDecision forceNativeBypass(String reason, long timestampMs) {
        GovernorDecision decision;
        TelemetrySnapshot snapshot;
        synchronized (lock) {
            long now = normalizeTimestampLocked(timestampMs);
            GovernorTier previous = currentTier;
            currentTier = GovernorTier.NATIVE_BYPASS;
            degradeConditionSinceMs = UNSET_TIME;
            recoverConditionSinceMs = UNSET_TIME;
            lastNonRecoverableMs = now;
            if (previous != currentTier) {
                lastTransitionMs = now;
            }
            snapshot = latestTelemetry;
            String label = (reason != null && !reason.trim().isEmpty())
                    ? "forced_native_bypass:" + reason.trim()
                    : "forced_native_bypass";
            decision = new GovernorDecision(previous, currentTier, label, now);
            recordDecisionLocked(decision);
        }
        notifyListeners(decision, snapshot);
        return decision;
    }

    /**
     * Resets the governor back to {@link GovernorTier#FULL_ENHANCED} and clears hysteresis timers.
     */
    public GovernorDecision reset(long timestampMs) {
        GovernorDecision decision;
        TelemetrySnapshot snapshot;
        synchronized (lock) {
            long now = timestampMs >= 0L ? timestampMs : System.currentTimeMillis();
            GovernorTier previous = currentTier;
            currentTier = GovernorTier.FULL_ENHANCED;
            lastEvaluatedMs = now;
            lastTransitionMs = UNSET_TIME;
            degradeConditionSinceMs = UNSET_TIME;
            recoverConditionSinceMs = UNSET_TIME;
            lastNonRecoverableMs = UNSET_TIME;
            snapshot = latestTelemetry;
            decision = new GovernorDecision(previous, currentTier, "governor_reset", now);
            recordDecisionLocked(decision);
        }
        notifyListeners(decision, snapshot);
        return decision;
    }

    private long normalizeTimestampLocked(long candidateMs) {
        long ts = candidateMs >= 0L ? candidateMs : System.currentTimeMillis();
        if (lastEvaluatedMs != UNSET_TIME && ts < lastEvaluatedMs) {
            ts = lastEvaluatedMs;
        }
        lastEvaluatedMs = ts;
        return ts;
    }

    private void recordDecisionLocked(GovernorDecision decision) {
        this.latestDecision = decision;
        if (decision.isChanged()) {
            while (decisionHistory.size() >= maxHistory) {
                decisionHistory.removeFirst();
            }
            decisionHistory.addLast(decision);
        }
    }

    private void notifyListeners(GovernorDecision decision, TelemetrySnapshot snapshot) {
        for (GovernorListener listener : listeners) {
            try {
                if (decision.isChanged()) {
                    listener.onTierChanged(decision, snapshot);
                }
                listener.onTelemetryEvaluated(decision, snapshot);
            } catch (Throwable ignored) {
                // Never allow a faulty subscriber to crash governance.
            }
        }
    }

    private static String detectEmergencyCondition(TelemetrySnapshot s, GovernorPolicy p) {
        if (TelemetrySnapshot.isAvailable(s.getAndroidThermalStatus())
                && s.getAndroidThermalStatus() >= p.getEmergencyThermalStatus()) {
            return "emergency_thermal_status:"
                    + TelemetrySnapshot.formatThermalStatus(s.getAndroidThermalStatus());
        }
        if (TelemetrySnapshot.isAvailable(s.getBatteryTempC())
                && s.getBatteryTempC() >= p.getEmergencyBatteryTempC()) {
            return String.format(Locale.US, "emergency_battery_temp:%.1fC", s.getBatteryTempC());
        }
        if (TelemetrySnapshot.isAvailable(s.getGpuTempC())
                && s.getGpuTempC() >= p.getEmergencySocTempC()) {
            return String.format(Locale.US, "emergency_gpu_temp:%.1fC", s.getGpuTempC());
        }
        if (TelemetrySnapshot.isAvailable(s.getCpuTempC())
                && s.getCpuTempC() >= p.getEmergencySocTempC()) {
            return String.format(Locale.US, "emergency_cpu_temp:%.1fC", s.getCpuTempC());
        }
        return null;
    }

    private static String detectDegradeCondition(TelemetrySnapshot s, GovernorPolicy p) {
        List<String> triggers = new ArrayList<>(4);
        if (TelemetrySnapshot.isAvailable(s.getAndroidThermalStatus())
                && s.getAndroidThermalStatus() >= p.getDegradeThermalStatus()) {
            triggers.add("thermal=" + TelemetrySnapshot.formatThermalStatus(s.getAndroidThermalStatus()));
        }
        if (TelemetrySnapshot.isAvailable(s.getBatteryTempC())
                && s.getBatteryTempC() >= p.getDegradeBatteryTempC()) {
            triggers.add(String.format(Locale.US, "battery=%.1fC", s.getBatteryTempC()));
        }
        if (TelemetrySnapshot.isAvailable(s.getGpuTempC())
                && s.getGpuTempC() >= p.getDegradeSocTempC()) {
            triggers.add(String.format(Locale.US, "gpu=%.1fC", s.getGpuTempC()));
        }
        if (TelemetrySnapshot.isAvailable(s.getCpuTempC())
                && s.getCpuTempC() >= p.getDegradeSocTempC()) {
            triggers.add(String.format(Locale.US, "cpu=%.1fC", s.getCpuTempC()));
        }
        if (TelemetrySnapshot.isAvailable(s.getP95FrameTimeMs())
                && s.getP95FrameTimeMs() > p.getDegradeFrameTimeThresholdMs()) {
            triggers.add(String.format(
                    Locale.US,
                    "p95=%.2fms>%.2fms",
                    s.getP95FrameTimeMs(),
                    p.getDegradeFrameTimeThresholdMs()));
        }
        if (TelemetrySnapshot.isAvailable(s.getDroppedFrameRate())
                && s.getDroppedFrameRate() > p.getDegradeDroppedFrameRate()) {
            triggers.add(String.format(Locale.US, "dropped=%.1f%%", s.getDroppedFrameRate() * 100.0f));
        }
        return triggers.isEmpty() ? null : String.join(",", triggers);
    }

    private static boolean isWithinRecoveryBand(TelemetrySnapshot s, GovernorPolicy p) {
        if (TelemetrySnapshot.isAvailable(s.getAndroidThermalStatus())
                && s.getAndroidThermalStatus() > p.getRecoverMaxThermalStatus()) {
            return false;
        }
        if (TelemetrySnapshot.isAvailable(s.getBatteryTempC())
                && s.getBatteryTempC() > p.getRecoverMaxBatteryTempC()) {
            return false;
        }
        if (TelemetrySnapshot.isAvailable(s.getGpuTempC())
                && s.getGpuTempC() > p.getRecoverMaxSocTempC()) {
            return false;
        }
        if (TelemetrySnapshot.isAvailable(s.getCpuTempC())
                && s.getCpuTempC() > p.getRecoverMaxSocTempC()) {
            return false;
        }
        if (TelemetrySnapshot.isAvailable(s.getP95FrameTimeMs())
                && s.getP95FrameTimeMs() > p.getRecoverFrameTimeThresholdMs()) {
            return false;
        }
        if (TelemetrySnapshot.isAvailable(s.getDroppedFrameRate())
                && s.getDroppedFrameRate() > p.getRecoverMaxDroppedFrameRate()) {
            return false;
        }
        return true;
    }
}
