package com.hzlock.coloros.core.recovery;

import java.util.Objects;

/**
 * Lightweight, backend-agnostic state read/write contracts used by {@link SnapshotManager} and
 * {@link RecoveryManager}. Keeps recovery cleanly decoupled from concrete permission backends.
 */
public final class StateAccess {
    private StateAccess() {}

    @FunctionalInterface
    public interface Clock {
        long nowMs();
    }

    @FunctionalInterface
    public interface DiagnosticLogger {
        void log(String level, String tag, String message);
    }

    public static final DiagnosticLogger NOOP_LOGGER = (level, tag, message) -> {};

    public interface StateReader {
        LiveState read(String scope, String namespace, String key);
    }

    public interface StateWriter {
        WriteResult write(String scope, String namespace, String key, String value);

        WriteResult delete(String scope, String namespace, String key);
    }

    /**
     * Represents a live read-back of a system/display/app key.
     */
    public static final class LiveState {
        private final boolean readable;
        private final boolean existed;
        private final String value;
        private final String error;

        private LiveState(boolean readable, boolean existed, String value, String error) {
            this.readable = readable;
            this.existed = existed;
            this.value = value;
            this.error = error;
        }

        public static LiveState present(String value) {
            return new LiveState(true, true, value, null);
        }

        public static LiveState absent() {
            return new LiveState(true, false, null, null);
        }

        public static LiveState unreadable(String error) {
            return new LiveState(false, false, null, error != null ? error : "unreadable");
        }

        public boolean isReadable() {
            return readable;
        }

        public boolean existed() {
            return existed;
        }

        public boolean isAbsent() {
            return readable && !existed;
        }

        public String getValue() {
            return value;
        }

        public String getError() {
            return error;
        }

        public String displayValue() {
            if (!readable) {
                return "<UNREADABLE:" + error + ">";
            }
            return existed ? String.valueOf(value) : SnapshotValue.ABSENT_DISPLAY;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof LiveState)) return false;
            LiveState liveState = (LiveState) o;
            return readable == liveState.readable
                    && existed == liveState.existed
                    && Objects.equals(value, liveState.value)
                    && Objects.equals(error, liveState.error);
        }

        @Override
        public int hashCode() {
            return Objects.hash(readable, existed, value, error);
        }
    }

    /**
     * Represents the outcome of restoring or deleting a single state key.
     */
    public static final class WriteResult {
        private final boolean succeeded;
        private final String error;

        private WriteResult(boolean succeeded, String error) {
            this.succeeded = succeeded;
            this.error = error;
        }

        public static WriteResult ok() {
            return new WriteResult(true, null);
        }

        public static WriteResult failed(String error) {
            return new WriteResult(false, error != null ? error : "write_failed");
        }

        public boolean isSucceeded() {
            return succeeded;
        }

        public String getError() {
            return error;
        }
    }
}
