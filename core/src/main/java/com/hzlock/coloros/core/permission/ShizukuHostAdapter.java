package com.hzlock.coloros.core.permission;

import java.util.Arrays;

/**
 * Decoupled host bridge allowing the {@code :app} module to plug its existing
 * {@code ShizukuBridge} (or official Shizuku-API / UserService client) into
 * {@link ShizukuBackend} in {@code :core} without introducing a circular module dependency.
 */
public interface ShizukuHostAdapter {

    /**
     * Output from a synchronous shell invocation over Shizuku.
     */
    final class ShellOutput {
        public final boolean ok;
        public final int exitCode;
        public final String stdout;
        public final String stderr;
        public final String error;

        public ShellOutput(boolean ok, int exitCode, String stdout, String stderr, String error) {
            this.ok = ok;
            this.exitCode = exitCode;
            this.stdout = stdout != null ? stdout : "";
            this.stderr = stderr != null ? stderr : "";
            this.error = error;
        }

        public static ShellOutput success(String stdout) {
            return new ShellOutput(true, 0, stdout, "", null);
        }

        public static ShellOutput failure(int exitCode, String stdout, String stderr, String error) {
            return new ShellOutput(false, exitCode, stdout, stderr, error);
        }
    }

    /**
     * Output from a proxied Binder transaction (equivalent to {@code ShizukuBinderWrapper} /
     * {@code IShizukuService.transact(BINDER_TRANSACTION_transact = 1, ...)}).
     */
    final class RemoteTransactResult {
        public final boolean ok;
        private final byte[] replyPayload;
        public final String error;

        public RemoteTransactResult(boolean ok, byte[] replyPayload, String error) {
            this.ok = ok;
            this.replyPayload = replyPayload != null ? Arrays.copyOf(replyPayload, replyPayload.length) : null;
            this.error = error;
        }

        public static RemoteTransactResult success(byte[] replyPayload) {
            return new RemoteTransactResult(true, replyPayload, null);
        }

        public static RemoteTransactResult failure(String error) {
            return new RemoteTransactResult(false, null, error);
        }

        public byte[] getReplyPayload() {
            return replyPayload != null ? Arrays.copyOf(replyPayload, replyPayload.length) : null;
        }
    }

    /**
     * Callback invoked when the Shizuku binder attaches, receives permission changes, or dies.
     */
    interface StateListener {
        void onShizukuStateChanged();
    }

    boolean isBinderAlive();

    boolean isPermissionGranted();

    /**
     * Returns the Shizuku server UID if known ({@code 2000} for ADB Shell, {@code 0} for Root/Sui,
     * {@code -1} when unavailable).
     */
    default int getServerUid() {
        return -1;
    }

    ShellOutput runShellWithOutput(String cmd);

    /**
     * Executes a remote Binder transaction through Shizuku's {@code transactRemote} proxy
     * ({@code IShizukuService} tx code {@code 1}).
     *
     * @param serviceName         system service name (e.g. {@code "display"}, {@code "window"}, {@code "game"})
     * @param interfaceDescriptor AIDL interface descriptor to verify/write
     * @param transactionCode     target service transaction code
     * @param payload             serialized Parcel payload bytes (may be null or empty)
     * @param flags               target Binder flags (typically {@code 0})
     */
    RemoteTransactResult transactRemote(
            String serviceName,
            String interfaceDescriptor,
            int transactionCode,
            byte[] payload,
            int flags);

    default void addStateListener(StateListener listener) {
        // Optional hook for push disconnect notifications.
    }

    default void removeStateListener(StateListener listener) {
        // Optional hook for push disconnect notifications.
    }
}
