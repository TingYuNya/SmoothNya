package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Tier-5 permission backend (priority 50) wrapping {@link ShizukuHostAdapter} (bridged from
 * {@code :app}'s {@code ShizukuBridge} or official Shizuku-API).
 *
 * <p>Enforces strict executor timeouts on every shell and Binder call, immediately degrades on
 * Binder death, and supports a one-shot {@link #grantWriteSecureSettingsOneShot(String, long)}
 * flow so persistent {@link SecureSettingsBackend} can take over eligible operations and reduce
 * ongoing dependency on the Shizuku daemon.
 */
public final class ShizukuBackend implements PermissionBackend {

    public static final String DISPLAY_NAME = "Shizuku / Sui (Shell Binder Proxy)";
    public static final String PURPOSE_DISCLOSURE =
            "Uses an already-authorized Shizuku / Sui service to execute privileged Binder proxies "
                    + "(ShizukuBinderWrapper), Game Mode interventions (cmd game), and Shell settings "
                    + "commands. Can also perform a one-shot WRITE_SECURE_SETTINGS grant so persistent "
                    + "operations no longer depend on keeping Shizuku running.";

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
                    BackendCapability.GRANT_SECURE_SETTINGS));

    interface StateChangeCallback {
        void onStateChanged(BackendId id, BackendState previousState, BackendState newState, String reason);
    }

    private final ExecutorService executor;
    private final ShizukuHostAdapter.StateListener adapterListener = this::refreshStateFromAdapter;

    private volatile ShizukuHostAdapter hostAdapter;
    private volatile BackendState state = BackendState.UNINITIALIZED;
    private volatile String lastError;
    private volatile long lastCheckedMs;
    private volatile StateChangeCallback stateChangeCallback;

    public ShizukuBackend() {
        this(null);
    }

    public ShizukuBackend(ShizukuHostAdapter hostAdapter) {
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "smoothnya-shizuku-exec");
            t.setDaemon(true);
            return t;
        });
        setHostAdapter(hostAdapter);
    }

    public synchronized void setHostAdapter(ShizukuHostAdapter adapter) {
        ShizukuHostAdapter previous = this.hostAdapter;
        if (previous != null) {
            try {
                previous.removeStateListener(adapterListener);
            } catch (Throwable ignored) {
                // Best-effort unsubscribe.
            }
        }
        this.hostAdapter = adapter;
        if (adapter != null) {
            try {
                adapter.addStateListener(adapterListener);
            } catch (Throwable ignored) {
                // Best-effort subscribe.
            }
        }
        refreshStateFromAdapter();
    }

    public ShizukuHostAdapter getHostAdapter() {
        return hostAdapter;
    }

    void setStateChangeCallback(StateChangeCallback callback) {
        this.stateChangeCallback = callback;
    }

    private void refreshStateFromAdapter() {
        BackendState previous = this.state;
        ShizukuHostAdapter adapter = this.hostAdapter;
        lastCheckedMs = System.currentTimeMillis();
        BackendState next;
        String reason = null;
        if (adapter == null) {
            next = BackendState.DISCONNECTED;
            lastError = "ShizukuHostAdapter is not attached";
            reason = lastError;
        } else {
            boolean alive;
            try {
                alive = adapter.isBinderAlive();
            } catch (Throwable t) {
                alive = false;
                lastError = "Shizuku binder check failed: " + t.getMessage();
            }
            if (!alive) {
                next = BackendState.DISCONNECTED;
                lastError = "Shizuku binder is not alive";
                reason = lastError;
            } else {
                boolean granted;
                try {
                    granted = adapter.isPermissionGranted();
                } catch (Throwable t) {
                    granted = false;
                    lastError = "Shizuku permission check failed: " + t.getMessage();
                }
                if (granted) {
                    next = BackendState.CONNECTED;
                    lastError = null;
                } else {
                    next = BackendState.PERMISSION_DENIED;
                    lastError = "Shizuku permission is not granted";
                    reason = lastError;
                }
            }
        }
        this.state = next;
        StateChangeCallback cb = this.stateChangeCallback;
        if (cb != null && previous != next) {
            cb.onStateChanged(BackendId.SHIZUKU, previous, next, reason);
        }
    }

    @Override
    public BackendId getId() {
        return BackendId.SHIZUKU;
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
        return BackendId.SHIZUKU.getDefaultPriority();
    }

    /**
     * Passively inspects binder liveness and existing grant status without requesting permission.
     */
    @Override
    public BackendState probe(Context context) {
        refreshStateFromAdapter();
        return state;
    }

    @Override
    public BackendState initialize(Context context) {
        return probe(context);
    }

    @Override
    public boolean isConnected() {
        ShizukuHostAdapter adapter = this.hostAdapter;
        if (adapter == null) {
            markDisconnected("ShizukuHostAdapter is not attached");
            return false;
        }
        try {
            if (!adapter.isBinderAlive()) {
                markDisconnected("Shizuku binder died");
                return false;
            }
            if (!adapter.isPermissionGranted()) {
                transitionState(BackendState.PERMISSION_DENIED, "Shizuku permission revoked");
                return false;
            }
        } catch (Throwable t) {
            markDisconnected("Shizuku liveness check threw: " + t.getMessage());
            return false;
        }
        if (state != BackendState.CONNECTED) {
            transitionState(BackendState.CONNECTED, null);
        }
        return true;
    }

    @Override
    public BackendState getState() {
        return state;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    /**
     * One-shot grant of {@code android.permission.WRITE_SECURE_SETTINGS} for {@code packageName}
     * via this already-authorized Shizuku backend.
     */
    public ExecResult grantWriteSecureSettingsOneShot(String packageName) {
        return grantWriteSecureSettingsOneShot(packageName, PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    public ExecResult grantWriteSecureSettingsOneShot(String packageName, long timeoutMs) {
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            return ExecResult.failure(BackendId.SHIZUKU, "Invalid Android package name: " + packageName, 0L);
        }
        return executeShell(PermissionCommandUtils.buildGrantWriteSecureSettingsCommand(packageName), timeoutMs);
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.SHIZUKU, "Invalid namespace or setting key", 0L);
        }
        ExecResult raw = executeShell(
                PermissionCommandUtils.buildSettingsGetCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
        return PermissionCommandUtils.parseSettingsGetOutput(BackendId.SHIZUKU, raw);
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.SHIZUKU, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsPutCommand(namespace, key, value),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace == null || !PermissionCommandUtils.isValidSettingKey(key)) {
            return ExecResult.failure(BackendId.SHIZUKU, "Invalid namespace or setting key", 0L);
        }
        return executeShell(
                PermissionCommandUtils.buildSettingsDeleteCommand(namespace, key),
                PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        long start = System.nanoTime();
        if (command == null || command.trim().isEmpty()) {
            return ExecResult.failure(BackendId.SHIZUKU, "Shell command must not be empty", 0L);
        }
        if (!isConnected()) {
            return ExecResult.failure(
                    BackendId.SHIZUKU,
                    lastError != null ? lastError : "Shizuku backend is not connected",
                    PermissionCommandUtils.elapsedMs(start));
        }
        final ShizukuHostAdapter adapter = this.hostAdapter;
        long effectiveTimeout = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);

        Future<ExecResult> future = executor.submit(() -> {
            try {
                ShizukuHostAdapter.ShellOutput out = adapter.runShellWithOutput(command);
                long elapsed = PermissionCommandUtils.elapsedMs(start);
                if (out == null) {
                    if (!adapter.isBinderAlive()) {
                        markDisconnected("Shizuku binder died during shell execution");
                    }
                    return ExecResult.failure(BackendId.SHIZUKU, "Shizuku adapter returned null ShellOutput", elapsed);
                }
                if (out.ok) {
                    lastError = null;
                    return ExecResult.success(BackendId.SHIZUKU, out.exitCode, out.stdout, out.stderr, elapsed);
                }
                if (!adapter.isBinderAlive()) {
                    markDisconnected("Shizuku binder disconnected during shell command");
                }
                String err = out.error != null ? out.error : "Shizuku shell failed with exitCode=" + out.exitCode;
                lastError = err;
                return ExecResult.failure(BackendId.SHIZUKU, out.exitCode, out.stdout, out.stderr, err, elapsed);
            } catch (Throwable t) {
                if (!safeIsAlive(adapter)) {
                    markDisconnected("Shizuku binder died: " + t.getMessage());
                }
                String err = "Shizuku shell exception: " + t.getMessage();
                lastError = err;
                return ExecResult.failure(BackendId.SHIZUKU, err, PermissionCommandUtils.elapsedMs(start));
            }
        });

        try {
            return future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            String err = "Shizuku shell timed out after " + effectiveTimeout + "ms";
            lastError = err;
            if (!safeIsAlive(adapter)) {
                markDisconnected(err);
            }
            return ExecResult.timeout(BackendId.SHIZUKU, err, PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            lastError = "Shizuku shell call interrupted";
            return ExecResult.failure(BackendId.SHIZUKU, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            lastError = "Shizuku executor error: " + t.getMessage();
            return ExecResult.failure(BackendId.SHIZUKU, lastError, PermissionCommandUtils.elapsedMs(start));
        }
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        long start = System.nanoTime();
        if (serviceName == null || serviceName.trim().isEmpty()) {
            return ExecResult.failure(BackendId.SHIZUKU, "serviceName must not be empty", 0L);
        }
        if (txCode <= 0) {
            return ExecResult.failure(BackendId.SHIZUKU, "txCode must be positive", 0L);
        }
        if (!isConnected()) {
            return ExecResult.failure(
                    BackendId.SHIZUKU,
                    lastError != null ? lastError : "Shizuku backend is not connected",
                    PermissionCommandUtils.elapsedMs(start));
        }
        final ShizukuHostAdapter adapter = this.hostAdapter;
        long effectiveTimeout = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);

        Future<ExecResult> future = executor.submit(() -> {
            try {
                ShizukuHostAdapter.RemoteTransactResult res =
                        adapter.transactRemote(serviceName, descriptor, txCode, payload, 0);
                long elapsed = PermissionCommandUtils.elapsedMs(start);
                if (res == null) {
                    if (!safeIsAlive(adapter)) {
                        markDisconnected("Shizuku binder died during remote transact");
                    }
                    return ExecResult.failure(BackendId.SHIZUKU, "Shizuku transactRemote returned null", elapsed);
                }
                if (res.ok) {
                    lastError = null;
                    return ExecResult.binderSuccess(BackendId.SHIZUKU, res.getReplyPayload(), elapsed);
                }
                if (!safeIsAlive(adapter)) {
                    markDisconnected("Shizuku binder disconnected during remote transact");
                }
                lastError = res.error != null ? res.error : "Shizuku remote Binder transact failed";
                return ExecResult.failure(BackendId.SHIZUKU, lastError, elapsed);
            } catch (Throwable t) {
                if (!safeIsAlive(adapter)) {
                    markDisconnected("Shizuku binder died during transact: " + t.getMessage());
                }
                lastError = "Shizuku transactRemote exception: " + t.getMessage();
                return ExecResult.failure(BackendId.SHIZUKU, lastError, PermissionCommandUtils.elapsedMs(start));
            }
        });

        try {
            return future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            String err = "Shizuku Binder transact timed out after " + effectiveTimeout + "ms on " + serviceName;
            lastError = err;
            if (!safeIsAlive(adapter)) {
                markDisconnected(err);
            }
            return ExecResult.timeout(BackendId.SHIZUKU, err, PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            lastError = "Shizuku Binder transact interrupted";
            return ExecResult.failure(BackendId.SHIZUKU, lastError, PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            lastError = "Shizuku Binder executor error: " + t.getMessage();
            return ExecResult.failure(BackendId.SHIZUKU, lastError, PermissionCommandUtils.elapsedMs(start));
        }
    }

    @Override
    public void release() {
        ShizukuHostAdapter adapter = this.hostAdapter;
        if (adapter != null) {
            try {
                adapter.removeStateListener(adapterListener);
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
        }
        transitionState(BackendState.DISCONNECTED, "Released by caller");
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        boolean connected = (state == BackendState.CONNECTED);
        return new BackendReport(
                getId(),
                getDisplayName(),
                state,
                getDefaultPriority(),
                connected,
                true,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                true);
    }

    private void markDisconnected(String reason) {
        transitionState(BackendState.DISCONNECTED, reason);
    }

    private void transitionState(BackendState next, String reason) {
        BackendState previous = this.state;
        this.state = next;
        this.lastError = (next == BackendState.CONNECTED) ? null : reason;
        StateChangeCallback cb = this.stateChangeCallback;
        if (cb != null && previous != next) {
            cb.onStateChanged(BackendId.SHIZUKU, previous, next, reason);
        }
    }

    private static boolean safeIsAlive(ShizukuHostAdapter adapter) {
        if (adapter == null) {
            return false;
        }
        try {
            return adapter.isBinderAlive();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
