package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Tier-7 permission backend (priority 70): Root ({@code su -c}, UID 0).
 *
 * <p><b>STRICT SAFETY INVARIANT:</b> This backend is <b>DISABLED BY DEFAULT</b>
 * ({@link #isRootOptIn()} == {@code false}). Until the user explicitly opts in via
 * {@link #setRootOptIn(boolean)}, SmoothNya will NEVER inspect {@code su} paths,
 * spawn {@code su}, or trigger a Superuser authorization prompt during {@link #probe(Context)},
 * {@link #initialize(Context)}, or any execution method.
 *
 * <p>When explicitly opted in and initialized, commands run with concurrent stdout/stderr draining,
 * strict timeout enforcement, and forced child-process destruction on timeout.
 */
public final class RootBackend implements PermissionBackend {

    public static final String DISPLAY_NAME = "Root (su — Explicit Opt-In Only)";
    public static final String PURPOSE_DISCLOSURE =
            "OPTIONAL & DISABLED BY DEFAULT. When explicitly enabled by the user, executes commands "
                    + "through 'su -c' (UID 0) for full Settings/Shell/SurfaceFlinger backdoor control "
                    + "and one-shot WRITE_SECURE_SETTINGS grants. SmoothNya never probes su or triggers "
                    + "a Superuser dialog without explicit opt-in.";

    private static final long DEFAULT_INIT_TIMEOUT_MS = 3_000L;

    private static final String[] STANDARD_SU_PATHS = new String[]{
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/vendor/bin/su",
            "/debug_ramdisk/su",
            "/data/adb/magisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su"
    };

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(
                    BackendCapability.READ_SETTINGS,
                    BackendCapability.WRITE_SYSTEM_SETTINGS,
                    BackendCapability.WRITE_SECURE_SETTINGS,
                    BackendCapability.WRITE_GLOBAL_SETTINGS,
                    BackendCapability.BINDER_UNPRIVILEGED,
                    BackendCapability.BINDER_SHELL_PROXY,
                    BackendCapability.SHELL_EXEC,
                    BackendCapability.GAME_MODE_CMD,
                    BackendCapability.WM_DISPLAY_CONTROL,
                    BackendCapability.GRANT_SECURE_SETTINGS,
                    BackendCapability.ROOT_EXEC));

    /**
     * Injectable execution seam so unit tests can verify opt-in isolation, timeout destruction,
     * and recovery without spawning a real {@code su} binary.
     */
    interface SuExecutor {
        String findSuBinary();

        ExecResult runSuCommand(String suBinary, String command, long timeoutMs);
    }

    static final class ProcessSuExecutor implements SuExecutor {
        private final ExecutorService streamExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "smoothnya-su-drain");
            t.setDaemon(true);
            return t;
        });

        @Override
        public String findSuBinary() {
            for (String path : STANDARD_SU_PATHS) {
                File f = new File(path);
                if (f.exists() && f.isFile() && f.canExecute()) {
                    return path;
                }
            }
            return null;
        }

        @Override
        public ExecResult runSuCommand(String suBinary, String command, long timeoutMs) {
            long start = System.nanoTime();
            long effectiveTimeout = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);
            String executable = (suBinary != null && !suBinary.isEmpty()) ? suBinary : "su";
            Process process = null;
            Future<String> stdoutFuture = null;
            Future<String> stderrFuture = null;
            try {
                ProcessBuilder pb = new ProcessBuilder(executable, "-c", command);
                process = pb.start();

                final Process proc = process;
                stdoutFuture = streamExecutor.submit(() ->
                        PermissionCommandUtils.drainStreamBounded(
                                proc.getInputStream(), PermissionCommandUtils.MAX_STDOUT_BYTES));
                stderrFuture = streamExecutor.submit(() ->
                        PermissionCommandUtils.drainStreamBounded(
                                proc.getErrorStream(), PermissionCommandUtils.MAX_STDERR_BYTES));

                boolean finished = process.waitFor(effectiveTimeout, TimeUnit.MILLISECONDS);
                if (!finished) {
                    destroyProcessCleanly(process);
                    cancelQuietly(stdoutFuture);
                    cancelQuietly(stderrFuture);
                    return ExecResult.timeout(
                            BackendId.ROOT,
                            "Root command timed out after " + effectiveTimeout + "ms and process was destroyed",
                            PermissionCommandUtils.elapsedMs(start));
                }

                int exitCode = process.exitValue();
                String stdout = awaitDrain(stdoutFuture, 500L);
                String stderr = awaitDrain(stderrFuture, 500L);
                long elapsed = PermissionCommandUtils.elapsedMs(start);
                if (exitCode == 0) {
                    return ExecResult.success(BackendId.ROOT, 0, stdout, stderr, elapsed);
                }
                String err = stderr.isEmpty() ? "su exited with code " + exitCode : stderr.trim();
                return ExecResult.failure(BackendId.ROOT, exitCode, stdout, stderr, err, elapsed);
            } catch (InterruptedException ie) {
                if (process != null) {
                    destroyProcessCleanly(process);
                }
                cancelQuietly(stdoutFuture);
                cancelQuietly(stderrFuture);
                Thread.currentThread().interrupt();
                return ExecResult.failure(
                        BackendId.ROOT, "Root command interrupted", PermissionCommandUtils.elapsedMs(start));
            } catch (IOException ioe) {
                if (process != null) {
                    destroyProcessCleanly(process);
                }
                cancelQuietly(stdoutFuture);
                cancelQuietly(stderrFuture);
                return ExecResult.failure(
                        BackendId.ROOT,
                        "Failed to start su process: " + ioe.getMessage(),
                        PermissionCommandUtils.elapsedMs(start));
            }
        }

        static void destroyProcessCleanly(Process process) {
            if (process == null) {
                return;
            }
            try {
                process.getOutputStream().close();
            } catch (Throwable ignored) {}
            try {
                process.getInputStream().close();
            } catch (Throwable ignored) {}
            try {
                process.getErrorStream().close();
            } catch (Throwable ignored) {}
            try {
                process.destroy();
                if (!process.waitFor(200L, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    process.waitFor(200L, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException ie) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } catch (Throwable ignored) {
                try {
                    process.destroyForcibly();
                } catch (Throwable ignoredAgain) {}
            }
        }

        private static String awaitDrain(Future<String> future, long waitMs) {
            if (future == null) {
                return "";
            }
            try {
                return future.get(waitMs, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
                future.cancel(true);
                return "";
            }
        }

        private static void cancelQuietly(Future<?> future) {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private final SuExecutor suExecutor;
    private volatile boolean rootOptIn = false;
    private volatile BackendState state = BackendState.DISABLED_BY_USER;
    private volatile String resolvedSuPath;
    private volatile String lastError = "Root backend is disabled by default (opt-in required)";
    private volatile long lastCheckedMs;

    public RootBackend() {
        this(new ProcessSuExecutor());
    }

    RootBackend(SuExecutor suExecutor) {
        this.suExecutor = suExecutor != null ? suExecutor : new ProcessSuExecutor();
    }

    public boolean isRootOptIn() {
        return rootOptIn;
    }

    /**
     * Explicitly opts in or out of Root usage. Disabling immediately drops any active root state.
     * Enabling transitions to {@link BackendState#UNINITIALIZED} without silently spawning {@code su}.
     */
    public synchronized void setRootOptIn(boolean optIn) {
        this.rootOptIn = optIn;
        if (!optIn) {
            this.resolvedSuPath = null;
            this.state = BackendState.DISABLED_BY_USER;
            this.lastError = "Root backend is disabled by user";
        } else if (this.state == BackendState.DISABLED_BY_USER) {
            this.state = BackendState.UNINITIALIZED;
            this.lastError = null;
        }
    }

    @Override
    public BackendId getId() {
        return BackendId.ROOT;
    }

    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String getPurposeDisclosure() {
        return PURPOSE_DISCLOSURE;
    }

    @Override
    public int getDefaultPriority() {
        return BackendId.ROOT.getDefaultPriority();
    }

    /**
     * When opted out (the default), returns {@link BackendState#DISABLED_BY_USER} immediately
     * without checking the filesystem or spawning {@code su}.
     * When opted in, passively checks binary presence without triggering a Superuser prompt.
     */
    @Override
    public BackendState probe(Context context) {
        lastCheckedMs = System.currentTimeMillis();
        if (!rootOptIn) {
            state = BackendState.DISABLED_BY_USER;
            lastError = "Root backend is disabled by default (opt-in required)";
            return state;
        }
        String su = suExecutor.findSuBinary();
        this.resolvedSuPath = su;
        if (su == null) {
            state = BackendState.DISCONNECTED;
            lastError = "su binary not found in standard root paths";
            return state;
        }
        if (state == BackendState.CONNECTED) {
            lastError = null;
            return BackendState.CONNECTED;
        }
        state = BackendState.AVAILABLE;
        lastError = null;
        return state;
    }

    /**
     * Explicitly verifies UID 0 access via {@code su -c id} ONLY after {@link #setRootOptIn(boolean)}
     * has been enabled.
     */
    @Override
    public BackendState initialize(Context context) {
        lastCheckedMs = System.currentTimeMillis();
        if (!rootOptIn) {
            state = BackendState.DISABLED_BY_USER;
            lastError = "Root backend is disabled by default (opt-in required)";
            return state;
        }
        String su = suExecutor.findSuBinary();
        this.resolvedSuPath = su;
        if (su == null) {
            state = BackendState.DISCONNECTED;
            lastError = "su binary not found";
            return state;
        }
        ExecResult idCheck = suExecutor.runSuCommand(su, "id", DEFAULT_INIT_TIMEOUT_MS);
        if (idCheck.isTimedOut()) {
            state = BackendState.ERROR;
            lastError = idCheck.getError();
            return state;
        }
        if (idCheck.isOk() && idCheck.getStdout().contains("uid=0")) {
            state = BackendState.CONNECTED;
            lastError = null;
            return state;
        }
        state = BackendState.PERMISSION_DENIED;
        lastError = idCheck.getError() != null ? idCheck.getError() : "Superuser access denied";
        return state;
    }

    @Override
    public boolean isConnected() {
        return rootOptIn && state == BackendState.CONNECTED;
    }

    @Override
    public BackendState getState() {
        return rootOptIn ? state : BackendState.DISABLED_BY_USER;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    public ExecResult grantWriteSecureSettingsOneShot(String packageName, long timeoutMs) {
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            return ExecResult.failure(BackendId.ROOT, "Invalid Android package name: " + packageName, 0L);
        }
        return executeShell(PermissionCommandUtils.buildGrantWriteSecureSettingsCommand(packageName), timeoutMs);
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.ROOT, "Invalid namespace or setting key", 0L);
        }
        ExecResult raw = executeShell(
                PermissionCommandUtils.buildSettingsGetCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
        return PermissionCommandUtils.parseSettingsGetOutput(BackendId.ROOT, raw);
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.ROOT, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsPutCommand(namespace, key, value),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.ROOT, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsDeleteCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        if (!rootOptIn) {
            return ExecResult.failure(
                    BackendId.ROOT,
                    "Root backend is disabled by default; explicit setRootOptIn(true) is required",
                    0L);
        }
        if (state != BackendState.CONNECTED) {
            return ExecResult.failure(
                    BackendId.ROOT,
                    "Root backend is not initialized/connected (state=" + state + ")",
                    0L);
        }
        if (command == null || command.trim().isEmpty()) {
            return ExecResult.failure(BackendId.ROOT, "Shell command must not be empty", 0L);
        }
        ExecResult res = suExecutor.runSuCommand(resolvedSuPath, command, timeoutMs);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        if (!rootOptIn || state != BackendState.CONNECTED) {
            return ExecResult.failure(BackendId.ROOT, "Root backend is not opted in or connected", 0L);
        }
        if (serviceName == null || !serviceName.matches("^[a-zA-Z0-9._-]+$") || txCode <= 0) {
            return ExecResult.failure(BackendId.ROOT, "Invalid serviceName or txCode for root Binder call", 0L);
        }
        if (payload != null && payload.length > 0) {
            return ExecResult.unsupported(
                    BackendId.ROOT,
                    "transactBinder(rawParcel)",
                    "Root shell 'service call' does not accept arbitrary raw Parcel bytes; pass typed service call via executeShell or use Sui/ShizukuBinderWrapper");
        }
        return executeShell("service call " + serviceName + " " + txCode, timeoutMs);
    }

    @Override
    public void release() {
        resolvedSuPath = null;
        if (!rootOptIn) {
            state = BackendState.DISABLED_BY_USER;
        } else if (state == BackendState.CONNECTED) {
            state = BackendState.DISCONNECTED;
        }
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        boolean connected = isConnected();
        return new BackendReport(
                getId(),
                getDisplayName(),
                getState(),
                getDefaultPriority(),
                connected,
                rootOptIn,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                false);
    }
}
