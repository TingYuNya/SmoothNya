package com.hzlock.coloros.core.permission;

/**
 * Granular capabilities that a {@link PermissionBackend} can truthfully provide.
 */
public enum BackendCapability {
    READ_SETTINGS,
    WRITE_SYSTEM_SETTINGS,
    WRITE_SECURE_SETTINGS,
    WRITE_GLOBAL_SETTINGS,
    BINDER_UNPRIVILEGED,
    BINDER_SHELL_PROXY,
    SHELL_EXEC,
    GAME_MODE_CMD,
    WM_DISPLAY_CONTROL,
    DPM_GLOBAL_ALLOWLIST,
    GRANT_SECURE_SETTINGS,
    ROOT_EXEC
}
