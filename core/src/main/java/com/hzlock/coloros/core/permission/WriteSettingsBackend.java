package com.hzlock.coloros.core.permission;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Tier-2 permission backend (priority 20) backed by Android's standard
 * {@code Settings.System.canWrite(Context)} ("Modify system settings") grant.
 * Writes strictly to {@link SettingNamespace#SYSTEM} without requiring ADB, Shizuku, or Root.
 */
public final class WriteSettingsBackend implements PermissionBackend {

    public static final String DISPLAY_NAME = "Modify System Settings (WRITE_SETTINGS)";
    public static final String PURPOSE_DISCLOSURE =
            "Requests Android's standard 'Modify system settings' (WRITE_SETTINGS) permission to "
                    + "write Settings.System display keys (such as min_refresh_rate and peak_refresh_rate) "
                    + "locally without requiring ADB, Shizuku, or Root.";

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.WRITE_SYSTEM_SETTINGS));

    interface Operations {
        boolean canWrite(Context context);

        ExecResult read(Context context, SettingNamespace namespace, String key);

        ExecResult writeSystem(Context context, String key, String value);

        ExecResult deleteSystem(Context context, String key);
    }

    private static final Operations DEFAULT_OPS = new Operations() {
        @Override
        public boolean canWrite(Context context) {
            if (context == null) {
                return false;
            }
            try {
                return Settings.System.canWrite(context);
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public ExecResult read(Context context, SettingNamespace namespace, String key) {
            return PermissionCommandUtils.readViaContentResolver(BackendId.WRITE_SETTINGS, context, namespace, key);
        }

        @Override
        public ExecResult writeSystem(Context context, String key, String value) {
            return PermissionCommandUtils.writeViaContentResolver(
                    BackendId.WRITE_SETTINGS, context, SettingNamespace.SYSTEM, key, value);
        }

        @Override
        public ExecResult deleteSystem(Context context, String key) {
            return PermissionCommandUtils.deleteViaContentResolver(
                    BackendId.WRITE_SETTINGS, context, SettingNamespace.SYSTEM, key);
        }
    };

    private final Operations ops;
    private volatile BackendState state = BackendState.UNINITIALIZED;
    private volatile String lastError;
    private volatile long lastCheckedMs;

    public WriteSettingsBackend() {
        this(DEFAULT_OPS);
    }

    WriteSettingsBackend(Operations ops) {
        this.ops = ops != null ? ops : DEFAULT_OPS;
    }

    /**
     * Builds the explicit Android Settings intent so the UI can guide the user after disclosing purpose.
     * SmoothNya never launches this intent silently during {@link #probe(Context)}.
     */
    public static Intent buildGrantSettingsIntent(String packageName) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
        if (packageName != null && !packageName.isEmpty()) {
            intent.setData(Uri.parse("package:" + packageName));
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    @Override
    public BackendId getId() {
        return BackendId.WRITE_SETTINGS;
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
        return BackendId.WRITE_SETTINGS.getDefaultPriority();
    }

    @Override
    public BackendState probe(Context context) {
        state = BackendState.PROBING;
        lastCheckedMs = System.currentTimeMillis();
        if (context == null) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Context is null; cannot verify Settings.System.canWrite";
            return state;
        }
        if (ops.canWrite(context)) {
            state = BackendState.CONNECTED;
            lastError = null;
        } else {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Modify system settings (WRITE_SETTINGS) is not granted";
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
        if (namespace != SettingNamespace.SYSTEM) {
            return ExecResult.unsupported(
                    BackendId.WRITE_SETTINGS,
                    "writeSetting(" + namespace + ")",
                    "WRITE_SETTINGS can only write Settings.System keys");
        }
        if (context == null || !ops.canWrite(context)) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Modify system settings (WRITE_SETTINGS) is not granted";
            return ExecResult.failure(BackendId.WRITE_SETTINGS, lastError, 0L);
        }
        ExecResult res = ops.writeSystem(context, key, value);
        lastError = res.isOk() ? null : res.getError();
        if (res.isOk()) {
            state = BackendState.CONNECTED;
        }
        return res;
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        if (namespace != SettingNamespace.SYSTEM) {
            return ExecResult.unsupported(
                    BackendId.WRITE_SETTINGS,
                    "deleteSetting(" + namespace + ")",
                    "WRITE_SETTINGS can only delete Settings.System keys");
        }
        if (context == null || !ops.canWrite(context)) {
            state = BackendState.PERMISSION_DENIED;
            lastError = "Modify system settings (WRITE_SETTINGS) is not granted";
            return ExecResult.failure(BackendId.WRITE_SETTINGS, lastError, 0L);
        }
        ExecResult res = ops.deleteSystem(context, key);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.WRITE_SETTINGS,
                "executeShell",
                "WRITE_SETTINGS does not provide shell execution");
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.WRITE_SETTINGS,
                "transactBinder",
                "WRITE_SETTINGS does not proxy privileged Binder transactions");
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
