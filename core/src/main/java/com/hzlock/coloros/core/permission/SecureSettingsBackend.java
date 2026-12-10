package com.hzlock.coloros.core.permission;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Tier-3 permission backend (priority 30) backed by Android's persistent
 * {@code android.permission.WRITE_SECURE_SETTINGS} grant.
 *
 * <p>Once granted via a one-shot {@code pm grant} (PC ADB, Wireless ADB, Shizuku, or opt-in Root),
 * this permission persists across reboots and eliminates ongoing dependency on a persistent
 * Shizuku daemon for {@code Settings.Secure}, {@code Settings.Global}, and
 * {@code IWindowManager} display size/density control ({@code @EnforcePermission("WRITE_SECURE_SETTINGS")}).
 */
public final class SecureSettingsBackend implements PermissionBackend {

    public static final String PERMISSION_WRITE_SECURE_SETTINGS =
            Manifest.permission.WRITE_SECURE_SETTINGS;
    public static final String DISPLAY_NAME = "Write Secure Settings (Persistent)";
    public static final String PURPOSE_DISCLOSURE =
            "Uses a one-time WRITE_SECURE_SETTINGS grant (persists across reboots) to write "
                    + "Settings.Secure / Settings.Global display keys and control WindowManager "
                    + "forced display size/density directly in-process, reducing dependency on a "
                    + "persistent Shizuku daemon.";

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(
                    BackendCapability.READ_SETTINGS,
                    BackendCapability.WRITE_SECURE_SETTINGS,
                    BackendCapability.WRITE_GLOBAL_SETTINGS,
                    BackendCapability.WM_DISPLAY_CONTROL));

    interface Operations {
        boolean isPermissionGranted(Context context);

        ExecResult read(Context context, SettingNamespace namespace, String key);

        ExecResult write(Context context, SettingNamespace namespace, String key, String value);

        ExecResult delete(Context context, SettingNamespace namespace, String key);

        ExecResult transactWindow(String descriptor, int txCode, byte[] payload, long timeoutMs);
    }

    private static final Operations DEFAULT_OPS = new Operations() {
        @Override
        public boolean isPermissionGranted(Context context) {
            if (context == null) {
                return false;
            }
            try {
                return context.checkSelfPermission(PERMISSION_WRITE_SECURE_SETTINGS)
                        == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public ExecResult read(Context context, SettingNamespace namespace, String key) {
            return PermissionCommandUtils.readViaContentResolver(BackendId.SECURE_SETTINGS, context, namespace, key);
        }

        @Override
        public ExecResult write(Context context, SettingNamespace namespace, String key, String value) {
            return PermissionCommandUtils.writeViaContentResolver(
                    BackendId.SECURE_SETTINGS, context, namespace, key, value);
        }

        @Override
        public ExecResult delete(Context context, SettingNamespace namespace, String key) {
            return PermissionCommandUtils.deleteViaContentResolver(
                    BackendId.SECURE_SETTINGS, context, namespace, key);
        }

        @Override
        public ExecResult transactWindow(String descriptor, int txCode, byte[] payload, long timeoutMs) {
            return LocalBinderTransactor.transact(
                    BackendId.SECURE_SETTINGS, "window", descriptor, txCode, payload, timeoutMs);
        }
    };

    private final Operations ops;
    private volatile BackendState state = BackendState.UNINITIALIZED;
    private volatile String lastError;
    private volatile long lastCheckedMs;

    public SecureSettingsBackend() {
        this(DEFAULT_OPS);
    }

    SecureSettingsBackend(Operations ops) {
        this.ops = ops != null ? ops : DEFAULT_OPS;
    }

    /**
     * Returns the copyable PC ADB command for a one-shot persistent {@code WRITE_SECURE_SETTINGS} grant.
     */
    public static String getAdbGrantCommand(String packageName) {
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            throw new IllegalArgumentException("Invalid Android package name: " + packageName);
        }
        return "adb shell " + PermissionCommandUtils.buildGrantWriteSecureSettingsCommand(packageName);
    }

    /**
     * Returns the on-device shell command executed by already-authorized Shizuku / Wireless ADB / Root.
     */
    public static String getShellGrantCommand(String packageName) {
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            throw new IllegalArgumentException("Invalid Android package name: " + packageName);
        }
        return PermissionCommandUtils.buildGrantWriteSecureSettingsCommand(packageName);
    }

    @Override
    public BackendId getId() {
        return BackendId.SECURE_SETTINGS;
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
        return BackendId.SECURE_SETTINGS.getDefaultPriority();
    }

    @Override
    public BackendState probe(Context context) {
        state = BackendState.PROBING;
        lastCheckedMs = System.currentTimeMillis();
        if (context == null) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Context is null; cannot verify WRITE_SECURE_SETTINGS";
            return state;
        }
        if (ops.isPermissionGranted(context)) {
            state = BackendState.CONNECTED;
            lastError = null;
        } else {
            state = BackendState.PERMISSION_DENIED;
            lastError = "WRITE_SECURE_SETTINGS is not granted";
        }
        return state;
    }

    @Override
    public BackendState initialize(Context context) {
        return probe(context);
    }

    @Override
    public boolean isConnected() {
        return state == BackendState.CONNECTED;
    }

    @Override
    public BackendState getState() {
        return state;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        ExecResult res = ops.read(context, namespace, key);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        if (namespace != SettingNamespace.SECURE && namespace != SettingNamespace.GLOBAL) {
            return ExecResult.unsupported(
                    BackendId.SECURE_SETTINGS,
                    "writeSetting(" + namespace + ")",
                    "SecureSettingsBackend writes Settings.Secure and Settings.Global; use WriteSettingsBackend or Shell for Settings.System");
        }
        if (context == null || !ops.isPermissionGranted(context)) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "WRITE_SECURE_SETTINGS is not granted";
            return ExecResult.failure(BackendId.SECURE_SETTINGS, lastError, 0L);
        }
        ExecResult res = ops.write(context, namespace, key, value);
        lastError = res.isOk() ? null : res.getError();
        if (res.isOk()) {
            state = BackendState.CONNECTED;
        }
        return res;
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace != SettingNamespace.SECURE && namespace != SettingNamespace.GLOBAL) {
            return ExecResult.unsupported(
                    BackendId.SECURE_SETTINGS,
                    "deleteSetting(" + namespace + ")",
                    "SecureSettingsBackend deletes Settings.Secure and Settings.Global keys only");
        }
        if (context == null || !ops.isPermissionGranted(context)) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "WRITE_SECURE_SETTINGS is not granted";
            return ExecResult.failure(BackendId.SECURE_SETTINGS, lastError, 0L);
        }
        ExecResult res = ops.delete(context, namespace, key);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.SECURE_SETTINGS,
                "executeShell",
                "WRITE_SECURE_SETTINGS operates in-process and does not spawn shell commands");
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        if (!isConnected()) {
            return ExecResult.failure(
                    BackendId.SECURE_SETTINGS, "WRITE_SECURE_SETTINGS is not granted/connected", 0L);
        }
        if (!"window".equals(serviceName)) {
            return ExecResult.unsupported(
                    BackendId.SECURE_SETTINGS,
                    "transactBinder(" + serviceName + ")",
                    "WRITE_SECURE_SETTINGS in-process Binder control is scoped to IWindowManager ('window')");
        }
        ExecResult res = ops.transactWindow(descriptor, txCode, payload, timeoutMs);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public void release() {
        lastError = null;
        if (state == BackendState.CONNECTED) {
            state = BackendState.DISCONNECTED;
        }
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        boolean granted = state == BackendState.CONNECTED;
        return new BackendReport(
                getId(),
                getDisplayName(),
                state,
                getDefaultPriority(),
                granted,
                true,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                false);
    }
}
