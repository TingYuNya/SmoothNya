package com.hzlock.coloros.core.permission;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable execution result produced by {@link PermissionBackend} operations.
 * Distinguishes transport/permission errors from absent setting keys and carries
 * optional raw Binder reply bytes when produced by {@code transactBinder(...)}.
 */
public final class ExecResult {
    public final boolean ok;
    public final int exitCode;
    public final String stdout;
    public final String stderr;
    public final String error;
    public final boolean timedOut;
    public final long durationMs;
    public final BackendId backendId;
    public final boolean settingAbsent;
    private final byte[] replyBytes;

    public ExecResult(
            boolean ok,
            int exitCode,
            String stdout,
            String stderr,
            String error,
            boolean timedOut,
            long durationMs,
            BackendId backendId) {
        this(ok, exitCode, stdout, stderr, error, timedOut, durationMs, backendId, false, null);
    }

    public ExecResult(
            boolean ok,
            int exitCode,
            String stdout,
            String stderr,
            String error,
            boolean timedOut,
            long durationMs,
            BackendId backendId,
            boolean settingAbsent,
            byte[] replyBytes) {
        this.ok = ok;
        this.exitCode = exitCode;
        this.stdout = stdout != null ? stdout : "";
        this.stderr = stderr != null ? stderr : "";
        this.error = error;
        this.timedOut = timedOut;
        this.durationMs = Math.max(0L, durationMs);
        this.backendId = backendId;
        this.settingAbsent = settingAbsent;
        this.replyBytes = replyBytes != null ? Arrays.copyOf(replyBytes, replyBytes.length) : null;
    }

    public static ExecResult success(BackendId backendId, String stdout, long durationMs) {
        return new ExecResult(true, 0, stdout, "", null, false, durationMs, backendId);
    }

    public static ExecResult success(
            BackendId backendId, int exitCode, String stdout, String stderr, long durationMs) {
        return new ExecResult(true, exitCode, stdout, stderr, null, false, durationMs, backendId);
    }

    public static ExecResult settingFound(BackendId backendId, String value, long durationMs) {
        return new ExecResult(
                true, 0, value != null ? value : "", "", null, false, durationMs, backendId, false, null);
    }

    public static ExecResult settingAbsent(BackendId backendId, long durationMs) {
        return new ExecResult(true, 0, "", "", null, false, durationMs, backendId, true, null);
    }

    public static ExecResult binderSuccess(BackendId backendId, byte[] replyBytes, long durationMs) {
        return new ExecResult(
                true, 0, "", "", null, false, durationMs, backendId, false, replyBytes);
    }

    public static ExecResult failure(BackendId backendId, String error, long durationMs) {
        return new ExecResult(false, -1, "", "", error, false, durationMs, backendId);
    }

    public static ExecResult failure(
            BackendId backendId, int exitCode, String stdout, String stderr, String error, long durationMs) {
        return new ExecResult(false, exitCode, stdout, stderr, error, false, durationMs, backendId);
    }

    public static ExecResult timeout(BackendId backendId, String error, long durationMs) {
        return new ExecResult(false, -1, "", "", error, true, durationMs, backendId);
    }

    public static ExecResult unsupported(BackendId backendId, String operation, String reason) {
        String msg = operation + " is not supported by " + backendId + ": " + reason;
        return new ExecResult(false, -1, "", "", msg, false, 0L, backendId);
    }

    public boolean isOk() {
        return ok;
    }

    public int getExitCode() {
        return exitCode;
    }

    public String getStdout() {
        return stdout;
    }

    public String getStderr() {
        return stderr;
    }

    public String getError() {
        return error;
    }

    public boolean isTimedOut() {
        return timedOut;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public BackendId getBackendId() {
        return backendId;
    }

    public boolean isSettingAbsent() {
        return settingAbsent;
    }

    public byte[] getReplyBytes() {
        return replyBytes != null ? Arrays.copyOf(replyBytes, replyBytes.length) : null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ExecResult that)) return false;
        return ok == that.ok
                && exitCode == that.exitCode
                && timedOut == that.timedOut
                && durationMs == that.durationMs
                && settingAbsent == that.settingAbsent
                && Objects.equals(stdout, that.stdout)
                && Objects.equals(stderr, that.stderr)
                && Objects.equals(error, that.error)
                && backendId == that.backendId
                && Arrays.equals(replyBytes, that.replyBytes);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(ok, exitCode, stdout, stderr, error, timedOut, durationMs, backendId, settingAbsent);
        return 31 * result + Arrays.hashCode(replyBytes);
    }

    @Override
    public String toString() {
        return "ExecResult{"
                + "ok=" + ok
                + ", exitCode=" + exitCode
                + ", timedOut=" + timedOut
                + ", durationMs=" + durationMs
                + ", backendId=" + backendId
                + ", settingAbsent=" + settingAbsent
                + (error != null ? ", error='" + error + '\'' : "")
                + '}';
    }
}
