package com.hzlock.coloros.core.resolution;

import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.StateAccess;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Confirmation and automatic-rollback state machine guarding global {@code wm size} / {@code wm density}
 * overrides with a mandatory visible 15-second countdown.
 *
 * <p>If the user does not explicitly call {@link #confirm()} before the countdown expires (or calls
 * {@link #cancelAndRestore()}), {@code WmConfirmSession} automatically invokes
 * {@link RecoveryManager} to restore the display's pre-mutation size and density baseline.
 */
public final class WmConfirmSession {

    public static final long DEFAULT_COUNTDOWN_MS = 15_000L;

    public enum State {
        IDLE,
        COUNTING_DOWN,
        CONFIRMED,
        CANCELLED_RESTORED,
        TIMED_OUT_RESTORED
    }

    public interface CountdownListener {
        default void onTick(long remainingMs) {}

        void onStateChanged(State previous, State next, RecoveryReport recoveryReport);
    }

    private final String sessionId;
    private final int displayId;
    private final String scope;
    private final RecoveryManager recoveryManager;
    private final StateAccess.Clock clock;
    private final Runnable onRollbackHook;
    private final CopyOnWriteArrayList<CountdownListener> listeners = new CopyOnWriteArrayList<>();

    private State state = State.IDLE;
    private long durationMs = DEFAULT_COUNTDOWN_MS;
    private long startedAtMs = 0L;
    private long deadlineAtMs = 0L;
    private RecoveryReport lastRecoveryReport;
    private ScheduledFuture<?> tickFuture;
    private ScheduledFuture<?> timeoutFuture;

    public WmConfirmSession(
            String sessionId,
            int displayId,
            String scope,
            RecoveryManager recoveryManager,
            StateAccess.Clock clock,
            Runnable onRollbackHook) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.displayId = displayId;
        this.scope = Objects.requireNonNull(scope, "scope");
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager");
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.onRollbackHook = onRollbackHook;
    }

    public void addListener(CountdownListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(CountdownListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public String getSessionId() {
        return sessionId;
    }

    public int getDisplayId() {
        return displayId;
    }

    public String getScope() {
        return scope;
    }

    public synchronized State getState() {
        return state;
    }

    public synchronized long getDurationMs() {
        return durationMs;
    }

    public synchronized long getDeadlineAtMs() {
        return deadlineAtMs;
    }

    public synchronized RecoveryReport getLastRecoveryReport() {
        return lastRecoveryReport;
    }

    public synchronized long getRemainingMs() {
        if (state != State.COUNTING_DOWN) {
            return 0L;
        }
        return Math.max(0L, deadlineAtMs - clock.nowMs());
    }

    public synchronized boolean isActive() {
        return state == State.COUNTING_DOWN;
    }

    public synchronized boolean isConfirmed() {
        return state == State.CONFIRMED;
    }

    public synchronized boolean isRestored() {
        return state == State.CANCELLED_RESTORED || state == State.TIMED_OUT_RESTORED;
    }

    /**
     * Starts the visible countdown using the standard 15-second ({@link #DEFAULT_COUNTDOWN_MS}) window.
     */
    public void startCountdown() {
        startCountdown(DEFAULT_COUNTDOWN_MS);
    }

    /**
     * Starts the confirmation countdown without binding an external executor (deterministic for
     * manual {@link #poll()} / {@link #onTimeoutExpired()} control and unit tests).
     */
    public synchronized void startCountdown(long countdownMs) {
        startCountdownInternal(countdownMs, null);
    }

    /**
     * Starts the confirmation countdown backed by a {@link ScheduledExecutorService} emitting 1-second
     * ticks and automatically firing {@link #onTimeoutExpired()} when the deadline elapses.
     */
    public synchronized void startCountdown(long countdownMs, ScheduledExecutorService executor) {
        startCountdownInternal(countdownMs, executor);
    }

    private void startCountdownInternal(long countdownMs, ScheduledExecutorService executor) {
        if (state != State.IDLE) {
            throw new IllegalStateException("WmConfirmSession already transitioned to " + state);
        }
        long effectiveDuration = countdownMs > 0L ? countdownMs : DEFAULT_COUNTDOWN_MS;
        State previous = this.state;
        this.durationMs = effectiveDuration;
        this.startedAtMs = clock.nowMs();
        this.deadlineAtMs = this.startedAtMs + effectiveDuration;
        this.state = State.COUNTING_DOWN;

        if (executor != null) {
            this.tickFuture = executor.scheduleAtFixedRate(
                    () -> {
                        long remaining = getRemainingMs();
                        dispatchTick(remaining);
                        if (remaining <= 0L) {
                            onTimeoutExpired();
                        }
                    },
                    0L,
                    1_000L,
                    TimeUnit.MILLISECONDS);
            this.timeoutFuture = executor.schedule(
                    this::onTimeoutExpired,
                    effectiveDuration,
                    TimeUnit.MILLISECONDS);
        }
        dispatchStateChanged(previous, State.COUNTING_DOWN, null);
    }

    /**
     * Checks the injectable clock and automatically executes {@link #onTimeoutExpired()} if the
     * countdown deadline has elapsed while still unconfirmed.
     */
    public RecoveryReport poll() {
        long remaining;
        synchronized (this) {
            if (state != State.COUNTING_DOWN) {
                return lastRecoveryReport;
            }
            remaining = Math.max(0L, deadlineAtMs - clock.nowMs());
        }
        dispatchTick(remaining);
        if (remaining <= 0L) {
            return onTimeoutExpired();
        }
        return null;
    }

    /**
     * Confirms the display resolution change, cancelling the pending automatic rollback.
     *
     * @return {@code true} if confirmed (or already confirmed), {@code false} if already rolled back or idle.
     */
    public boolean confirm() {
        State previous;
        synchronized (this) {
            if (state == State.CONFIRMED) {
                return true;
            }
            if (state != State.COUNTING_DOWN) {
                return false;
            }
            previous = state;
            state = State.CONFIRMED;
            cancelScheduledFuturesLocked();
        }
        dispatchStateChanged(previous, State.CONFIRMED, null);
        return true;
    }

    /**
     * User explicitly cancels the preview and triggers immediate rollback via {@link RecoveryManager}.
     */
    public RecoveryReport cancelAndRestore() {
        return rollbackInternal(State.CANCELLED_RESTORED, RecoveryTrigger.USER_ONE_TAP_RESTORE);
    }

    /**
     * Invoked when the 15-second confirmation window expires without confirmation; automatically
     * rolls back display size and density via {@link RecoveryManager}.
     */
    public RecoveryReport onTimeoutExpired() {
        return rollbackInternal(State.TIMED_OUT_RESTORED, RecoveryTrigger.UNCONFIRMED_TIMEOUT);
    }

    private RecoveryReport rollbackInternal(State targetState, RecoveryTrigger trigger) {
        State previous;
        synchronized (this) {
            if (state == State.CONFIRMED || state == State.IDLE) {
                return lastRecoveryReport;
            }
            if (state == State.CANCELLED_RESTORED || state == State.TIMED_OUT_RESTORED) {
                return lastRecoveryReport;
            }
            previous = state;
            state = targetState;
            cancelScheduledFuturesLocked();
        }

        if (onRollbackHook != null) {
            try {
                onRollbackHook.run();
            } catch (Throwable ignored) {
                // Always proceed to RecoveryManager restoration even if secondary hook throws.
            }
        }
        RecoveryReport report = recoveryManager.restoreScope(scope, trigger, true);
        synchronized (this) {
            this.lastRecoveryReport = report;
        }
        dispatchStateChanged(previous, targetState, report);
        return report;
    }

    private void cancelScheduledFuturesLocked() {
        if (tickFuture != null) {
            tickFuture.cancel(false);
            tickFuture = null;
        }
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
    }

    private void dispatchTick(long remainingMs) {
        for (CountdownListener listener : listeners) {
            try {
                listener.onTick(remainingMs);
            } catch (Throwable ignored) {
                // Isolate listener faults.
            }
        }
    }

    private void dispatchStateChanged(State previous, State next, RecoveryReport report) {
        for (CountdownListener listener : listeners) {
            try {
                listener.onStateChanged(previous, next, report);
            } catch (Throwable ignored) {
                // Isolate listener faults.
            }
        }
    }
}
