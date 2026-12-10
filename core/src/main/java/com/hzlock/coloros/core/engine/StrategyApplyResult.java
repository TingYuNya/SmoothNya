package com.hzlock.coloros.core.engine;

/**
 * Raw result returned by {@link ExecutionStrategy#apply(ExecutionContext)} before Stage 5
 * independent verification.
 */
public final class StrategyApplyResult {
    private final boolean invoked;
    private final String rawPathTag;
    private final String appliedStateHint;
    private final String errorMessage;
    private final long elapsedMs;
    private final boolean exitCodeOnly;
    private final boolean timedOut;

    private StrategyApplyResult(
            boolean invoked,
            String rawPathTag,
            String appliedStateHint,
            String errorMessage,
            long elapsedMs,
            boolean exitCodeOnly,
            boolean timedOut) {
        this.invoked = invoked;
        this.rawPathTag = rawPathTag != null ? rawPathTag : "";
        this.appliedStateHint = appliedStateHint != null ? appliedStateHint : "";
        this.errorMessage = errorMessage != null ? errorMessage : "";
        this.elapsedMs = Math.max(0L, elapsedMs);
        this.exitCodeOnly = exitCodeOnly;
        this.timedOut = timedOut;
    }

    public static StrategyApplyResult ok(String rawPathTag, String appliedStateHint, long elapsedMs) {
        return new StrategyApplyResult(true, rawPathTag, appliedStateHint, "", elapsedMs, false, false);
    }

    public static StrategyApplyResult exitCodeZeroOnly(String rawPathTag, long elapsedMs) {
        return new StrategyApplyResult(true, rawPathTag, "", "", elapsedMs, true, false);
    }

    public static StrategyApplyResult failed(String rawPathTag, String errorMessage, long elapsedMs) {
        return new StrategyApplyResult(false, rawPathTag, "", errorMessage, elapsedMs, false, false);
    }

    public static StrategyApplyResult timedOut(String rawPathTag, long elapsedMs) {
        return new StrategyApplyResult(false, rawPathTag, "", "apply_timeout", elapsedMs, false, true);
    }

    public boolean isInvoked() {
        return invoked;
    }

    public String getRawPathTag() {
        return rawPathTag;
    }

    public String getAppliedStateHint() {
        return appliedStateHint;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public boolean isExitCodeOnly() {
        return exitCodeOnly;
    }

    public boolean isTimedOut() {
        return timedOut;
    }
}
