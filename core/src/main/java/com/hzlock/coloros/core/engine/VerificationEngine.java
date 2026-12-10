package com.hzlock.coloros.core.engine;

import java.util.Locale;
import java.util.Objects;

/**
 * Independent post-apply verification engine enforcing SmoothNya's truthfulness invariant:
 * command exit code {@code 0} or an unverified Oplus {@code norm70_null:ok} Binder return code
 * alone is NEVER accepted as proof of an applied display lock.
 */
public final class VerificationEngine {

    public static final double DEFAULT_HZ_TOLERANCE = 3.5;

    /**
     * Verifies actual live OS/display/renderer state after a strategy invocation.
     */
    @FunctionalInterface
    public interface StrategyVerifier {
        VerifyOutcome verify(
                ExecutionStrategy strategy,
                ExecutionContext context,
                StrategyApplyResult applyResult);
    }

    /**
     * Immutable verification verdict distinguishing independently measured state from rejected
     * weak signals.
     */
    public static final class VerifyOutcome {
        private final boolean verified;
        private final String actualState;
        private final String reason;
        private final boolean independentlyMeasured;
        private final boolean rejectedWeakSignal;

        public VerifyOutcome(boolean verified, String actualState, String reason) {
            this(verified, actualState, reason, verified, false);
        }

        private VerifyOutcome(
                boolean verified,
                String actualState,
                String reason,
                boolean independentlyMeasured,
                boolean rejectedWeakSignal) {
            this.verified = verified;
            this.actualState = actualState != null ? actualState : "";
            this.reason = reason != null ? reason : "";
            this.independentlyMeasured = independentlyMeasured;
            this.rejectedWeakSignal = rejectedWeakSignal;
        }

        public static VerifyOutcome verified(String actualState, String reason) {
            return new VerifyOutcome(true, actualState, reason, true, false);
        }

        public static VerifyOutcome failed(String actualState, String reason) {
            return new VerifyOutcome(false, actualState, reason, true, false);
        }

        public static VerifyOutcome rejectedWeakSignal(String actualState, String reason) {
            return new VerifyOutcome(false, actualState, reason, false, true);
        }

        public boolean isVerified() {
            return verified;
        }

        public String getActualState() {
            return actualState;
        }

        public String getReason() {
            return reason;
        }

        public boolean isIndependentlyMeasured() {
            return independentlyMeasured;
        }

        public boolean isRejectedWeakSignal() {
            return rejectedWeakSignal;
        }

        @Override
        public String toString() {
            return "VerifyOutcome{verified=" + verified
                    + ", actualState='" + actualState + '\''
                    + ", reason='" + reason + '\''
                    + ", rejectedWeakSignal=" + rejectedWeakSignal
                    + '}';
        }
    }

    /**
     * Runs {@code verifier} and unconditionally applies both {@link #rejectExitCodeOnly} and
     * {@link #rejectUnverifiedOplusNorm70} safety guards.
     */
    public VerifyOutcome verify(
            ExecutionStrategy strategy,
            ExecutionContext context,
            StrategyApplyResult applyResult,
            StrategyVerifier verifier) {
        Objects.requireNonNull(strategy, "strategy");
        Objects.requireNonNull(context, "context");

        if (applyResult == null) {
            return VerifyOutcome.failed("N/A", "null_apply_result");
        }
        if (!applyResult.isInvoked()) {
            return VerifyOutcome.failed("N/A",
                    applyResult.isTimedOut() ? "apply_timed_out" : ("apply_failed:" + applyResult.getErrorMessage()));
        }
        if (verifier == null) {
            return VerifyOutcome.rejectedWeakSignal(
                    applyResult.getRawPathTag(),
                    "No independent verifier provided; refusing to trust invocation status alone");
        }

        VerifyOutcome measured = verifier.verify(strategy, context, applyResult);
        if (measured == null) {
            return VerifyOutcome.failed("N/A", "null_verify_outcome");
        }

        VerifyOutcome norm70Checked = rejectUnverifiedOplusNorm70(applyResult, measured);
        if (!norm70Checked.isVerified()) {
            return norm70Checked;
        }

        return rejectExitCodeOnly(applyResult, norm70Checked);
    }

    /**
     * Guard: rejects any result where the strategy only observed exit code 0 / Binder ok AND the
     * verification outcome failed to supply an independent live state measurement.
     */
    public static VerifyOutcome rejectExitCodeOnly(
            StrategyApplyResult applyResult,
            VerifyOutcome candidateOutcome) {
        if (candidateOutcome == null) {
            return VerifyOutcome.rejectedWeakSignal("exit:0",
                    "Rejected exit-code-0-only result: missing independent verification outcome");
        }
        if (!candidateOutcome.isVerified()) {
            return candidateOutcome;
        }
        String rawTag = applyResult != null ? applyResult.getRawPathTag().trim().toLowerCase(Locale.US) : "";
        String state = candidateOutcome.getActualState().trim().toLowerCase(Locale.US);

        boolean weakStateClaim = state.isEmpty()
                || "ok".equals(state)
                || "0".equals(state)
                || "exit:0".equals(state)
                || "exit_code_0".equals(state)
                || "success".equals(state)
                || "norm70_null:ok".equals(state);

        if ((applyResult != null && applyResult.isExitCodeOnly() && (!candidateOutcome.isIndependentlyMeasured() || weakStateClaim))
                || weakStateClaim
                || ("exit:0".equals(rawTag) && weakStateClaim)) {
            return VerifyOutcome.rejectedWeakSignal(
                    candidateOutcome.getActualState(),
                    "Rejected exit-code-0-only confirmation without independent live state read-back");
        }
        return candidateOutcome;
    }

    /**
     * Guard: explicitly rejects Oplus {@code norm70_null:ok} Binder return values unless an
     * independent live display state confirmation proves the lock took effect.
     */
    public static VerifyOutcome rejectUnverifiedOplusNorm70(
            StrategyApplyResult applyResult,
            VerifyOutcome candidateOutcome) {
        String rawTag = applyResult != null ? applyResult.getRawPathTag().trim().toLowerCase(Locale.US) : "";
        String hint = applyResult != null ? applyResult.getAppliedStateHint().trim().toLowerCase(Locale.US) : "";
        boolean isNorm70Ok = rawTag.contains("norm70_null") || hint.contains("norm70_null:ok");
        if (!isNorm70Ok) {
            return candidateOutcome != null
                    ? candidateOutcome
                    : VerifyOutcome.failed("N/A", "missing_verify_outcome");
        }
        if (candidateOutcome == null || !candidateOutcome.isVerified()) {
            return VerifyOutcome.rejectedWeakSignal(
                    candidateOutcome != null ? candidateOutcome.getActualState() : "norm70_null:ok",
                    "Rejected unverified Oplus norm70_null:ok: Binder ok does not prove global refresh-rate lock");
        }
        String state = candidateOutcome.getActualState().trim().toLowerCase(Locale.US);
        boolean claimsOnlyBinderOk = state.isEmpty()
                || state.contains("norm70_null")
                || "ok".equals(state)
                || "0".equals(state)
                || "exit:0".equals(state);
        if (!candidateOutcome.isIndependentlyMeasured() || claimsOnlyBinderOk) {
            return VerifyOutcome.rejectedWeakSignal(
                    candidateOutcome.getActualState(),
                    "Rejected Oplus norm70_null:ok without physical Display.Mode refresh-rate verification");
        }
        return candidateOutcome;
    }

    /**
     * Direct numeric guard for Oplus {@code norm70_null:ok} refresh-rate verification against live
     * measured physical display Hz.
     */
    public static VerifyOutcome rejectUnverifiedOplusNorm70(
            String rawPathTag,
            Double measuredRefreshRateHz,
            double targetRefreshRateHz,
            double toleranceHz) {
        String normalizedTag = rawPathTag == null ? "" : rawPathTag.trim().toLowerCase(Locale.US);
        double effectiveTol = toleranceHz > 0 ? toleranceHz : DEFAULT_HZ_TOLERANCE;
        if (measuredRefreshRateHz == null || measuredRefreshRateHz.isNaN() || measuredRefreshRateHz <= 0.0) {
            return VerifyOutcome.rejectedWeakSignal(
                    rawPathTag != null ? rawPathTag : "norm70_null:ok",
                    "Rejected " + (normalizedTag.isEmpty() ? "norm70_null:ok" : rawPathTag)
                            + ": live physical Display.Mode Hz unavailable");
        }
        double delta = Math.abs(measuredRefreshRateHz - targetRefreshRateHz);
        String formattedActual = String.format(Locale.US, "display_mode:%.1fHz", measuredRefreshRateHz);
        if (delta > effectiveTol) {
            return VerifyOutcome.rejectedWeakSignal(
                    formattedActual,
                    "Rejected " + (normalizedTag.isEmpty() ? "norm70_null:ok" : rawPathTag)
                            + ": physical display remained at " + formattedActual
                            + " (target=" + String.format(Locale.US, "%.1fHz", targetRefreshRateHz) + ")");
        }
        return VerifyOutcome.verified(
                formattedActual,
                "Confirmed physical display refresh rate " + formattedActual + " within tolerance");
    }
}
