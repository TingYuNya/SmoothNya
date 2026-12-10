package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Tier-1 permission backend (priority 10) backed solely by standard public Android SDK APIs.
 * Requires zero special permissions, zero background daemons, and never triggers user prompts.
 */
public final class NormalSdkBackend implements PermissionBackend {

    public static final String DISPLAY_NAME = "Normal Android SDK";
    public static final String PURPOSE_DISCLOSURE =
            "Uses standard Android SDK APIs to read public system settings and communicate with "
                    + "unprivileged system services. Requires no extra permissions or background services.";

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.BINDER_UNPRIVILEGED));

    interface Operations {
        ExecResult read(Context context, SettingNamespace namespace, String key);

        ExecResult transact(String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs);
    }

    private static final Operations DEFAULT_OPS = new Operations() {
        @Override
        public ExecResult read(Context context, SettingNamespace namespace, String key) {
            return PermissionCommandUtils.readViaContentResolver(BackendId.NORMAL_SDK, context, namespace, key);
        }

        @Override
        public ExecResult transact(
                String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
            return LocalBinderTransactor.transact(
                    BackendId.NORMAL_SDK, serviceName, descriptor, txCode, payload, timeoutMs);
        }
    };

    private final Operations ops;
    private volatile BackendState state = BackendState.CONNECTED;
    private volatile String lastError;
    private volatile long lastCheckedMs;

    public NormalSdkBackend() {
        this(DEFAULT_OPS);
    }

    NormalSdkBackend(Operations ops) {
        this.ops = ops != null ? ops : DEFAULT_OPS;
        this.lastCheckedMs = System.currentTimeMillis();
    }

    @Override
    public BackendId getId() {
        return BackendId.NORMAL_SDK;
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
        return BackendId.NORMAL_SDK.getDefaultPriority();
    }

    @Override
    public BackendState probe(Context context) {
        state = BackendState.CONNECTED;
        lastError = null;
        lastCheckedMs = System.currentTimeMillis();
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
        return ExecResult.unsupported(
                BackendId.NORMAL_SDK,
                "writeSetting",
                "Normal SDK backend cannot mutate Settings tables without elevated permissions");
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        return ExecResult.unsupported(
                BackendId.NORMAL_SDK,
                "deleteSetting",
                "Normal SDK backend cannot delete Settings keys without elevated permissions");
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.NORMAL_SDK,
                "executeShell",
                "Normal SDK backend does not execute privileged shell commands");
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        ExecResult res = ops.transact(serviceName, descriptor, txCode, payload, timeoutMs);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public void release() {
        lastError = null;
        // Normal SDK requires no external session; keep connected for immediate fallback use.
        state = BackendState.CONNECTED;
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        return new BackendReport(
                getId(),
                getDisplayName(),
                state,
                getDefaultPriority(),
                true,
                true,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                false);
    }
}
