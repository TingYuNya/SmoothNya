package com.hzlock.coloros.core.permission;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable point-in-time diagnostic snapshot of a {@link PermissionBackend}.
 */
public final class BackendReport {
    public final BackendId id;
    public final String displayName;
    public final BackendState state;
    public final int priority;
    public final boolean granted;
    public final boolean userEnabled;
    public final Set<BackendCapability> capabilities;
    public final String purposeDisclosure;
    public final String lastError;
    public final long lastCheckedMs;
    public final boolean requiresPersistentService;

    public BackendReport(
            BackendId id,
            String displayName,
            BackendState state,
            int priority,
            boolean granted,
            boolean userEnabled,
            Set<BackendCapability> capabilities,
            String purposeDisclosure,
            String lastError,
            long lastCheckedMs,
            boolean requiresPersistentService) {
        this.id = Objects.requireNonNull(id, "id");
        this.displayName = displayName != null ? displayName : id.name();
        this.state = Objects.requireNonNull(state, "state");
        this.priority = priority;
        this.granted = granted;
        this.userEnabled = userEnabled;
        if (capabilities == null || capabilities.isEmpty()) {
            this.capabilities = Collections.emptySet();
        } else {
            this.capabilities = Collections.unmodifiableSet(EnumSet.copyOf(capabilities));
        }
        this.purposeDisclosure = purposeDisclosure != null ? purposeDisclosure : "";
        this.lastError = lastError;
        this.lastCheckedMs = lastCheckedMs;
        this.requiresPersistentService = requiresPersistentService;
    }

    public BackendReport withManagerOverrides(int effectivePriority, boolean effectiveUserEnabled, BackendState effectiveState) {
        boolean effectiveGranted = effectiveUserEnabled && granted && effectiveState == BackendState.CONNECTED;
        return new BackendReport(
                id,
                displayName,
                effectiveState != null ? effectiveState : state,
                effectivePriority,
                effectiveGranted,
                effectiveUserEnabled,
                capabilities,
                purposeDisclosure,
                lastError,
                lastCheckedMs,
                requiresPersistentService);
    }

    public BackendId getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public BackendState getState() {
        return state;
    }

    public int getPriority() {
        return priority;
    }

    public boolean isGranted() {
        return granted;
    }

    public boolean isUserEnabled() {
        return userEnabled;
    }

    public Set<BackendCapability> getCapabilities() {
        return capabilities;
    }

    public String getPurposeDisclosure() {
        return purposeDisclosure;
    }

    public String getLastError() {
        return lastError;
    }

    public long getLastCheckedMs() {
        return lastCheckedMs;
    }

    public boolean isRequiresPersistentService() {
        return requiresPersistentService;
    }

    public boolean isOperational() {
        return userEnabled && granted && state == BackendState.CONNECTED;
    }

    @Override
    public String toString() {
        return "BackendReport{"
                + "id=" + id
                + ", state=" + state
                + ", priority=" + priority
                + ", granted=" + granted
                + ", userEnabled=" + userEnabled
                + ", persistent=" + requiresPersistentService
                + ", capabilities=" + capabilities.size()
                + '}';
    }
}
