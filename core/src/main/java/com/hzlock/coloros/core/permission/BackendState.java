package com.hzlock.coloros.core.permission;

/**
 * Observable lifecycle state of a {@link PermissionBackend}.
 */
public enum BackendState {
    UNINITIALIZED,
    PROBING,
    AVAILABLE,
    CONNECTED,
    PERMISSION_DENIED,
    DISCONNECTED,
    DISABLED_BY_USER,
    ERROR
}
