package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Lowest-priority safety fallback backend (priority 100).
 * Always {@link BackendState#CONNECTED}, exposes strictly {@link BackendCapability#READ_SETTINGS},
 * and guarantees SmoothNya can always inspect settings and display diagnostics even when all
 * mutating backends are denied or disconnected.
 */
public final class ReadOnlyBackend implements PermissionBackend {

    public static final String DISPLAY_NAME = "Read-Only Fallback";
    public static final String PURPOSE_DISCLOSURE =
            "Always-available read-only diagnostic mode. Reads public Android Settings values without "
                    + "requesting permissions or mutating any device configuration.";

    private static final Set<BackendCapability> CAPABILITIES =
            Collections.unmodifiableSet(EnumSet.of(BackendCapability.READ_SETTINGS));

    interface Reader {
        ExecResult read(Context context, SettingNamespace namespace, String key);
    }

    private static final Reader DEFAULT_READER =
            (context, namespace, key) ->
                    PermissionCommandUtils.readViaContentResolver(BackendId.READ_ONLY, context, namespace, key);

    private final Reader reader;
    private volatile String lastError;
    private volatile long lastCheckedMs;

    public ReadOnlyBackend() {
        this(DEFAULT_READER);
    }

    ReadOnlyBackend(Reader reader) {
        this.reader = reader != null ? reader : DEFAULT_READER;
        this.lastCheckedMs = System.currentTimeMillis();
    }

    @Override
    public BackendId getId() {
        return BackendId.READ_ONLY;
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
        return BackendId.READ_ONLY.getDefaultPriority();
    }

    @Override
    public BackendState probe(Context context) {
        lastCheckedMs = System.currentTimeMillis();
        lastError = null;
        return BackendState.CONNECTED;
    }

    @Override
    public BackendState initialize(Context context) {
        return probe(context);
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public BackendState getState() {
        return BackendState.CONNECTED;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        ExecResult res = reader.read(context, namespace, key);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        return ExecResult.unsupported(
                BackendId.READ_ONLY,
                "writeSetting",
                "ReadOnlyBackend never modifies device settings");
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        return ExecResult.unsupported(
                BackendId.READ_ONLY,
                "deleteSetting",
                "ReadOnlyBackend never deletes device settings");
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.READ_ONLY,
                "executeShell",
                "ReadOnlyBackend never executes shell commands");
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.READ_ONLY,
                "transactBinder",
                "ReadOnlyBackend never invokes Binder transactions");
    }

    @Override
    public void release() {
        lastError = null;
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
                BackendState.CONNECTED,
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
