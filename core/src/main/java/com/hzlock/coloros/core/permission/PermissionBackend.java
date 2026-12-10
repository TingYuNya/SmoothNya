package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.util.Set;

/**
 * Unified abstraction for a SmoothNya privilege/permission transport backend.
 *
 * <p>Implementations MUST obey strict truthfulness and non-escalation contracts:
 * <ul>
 *   <li>{@link #probe(Context)} must never trigger interactive prompts, silent pairing, or root escalation.</li>
 *   <li>{@link #getCapabilities()} must declare only capabilities genuinely permitted by Android/AOSP.</li>
 *   <li>All external/IPC/process calls must honor explicit timeouts and clean up resources on failure.</li>
 * </ul>
 */
public interface PermissionBackend {

    BackendId getId();

    String getDisplayName();

    String getPurposeDisclosure();

    int getDefaultPriority();

    BackendState probe(Context context);

    BackendState initialize(Context context);

    boolean isConnected();

    BackendState getState();

    Set<BackendCapability> getCapabilities();

    default boolean hasCapability(BackendCapability capability) {
        return capability != null && getCapabilities().contains(capability);
    }

    ExecResult readSetting(Context context, SettingNamespace namespace, String key);

    ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value);

    ExecResult deleteSetting(Context context, SettingNamespace namespace, String key);

    ExecResult executeShell(String command, long timeoutMs);

    ExecResult transactBinder(
            String serviceName,
            String descriptor,
            int txCode,
            byte[] payload,
            long timeoutMs);

    void release();

    String getLastError();

    BackendReport buildReport();
}
