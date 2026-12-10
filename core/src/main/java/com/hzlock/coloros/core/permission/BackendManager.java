package com.hzlock.coloros.core.permission;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Central orchestrator for SmoothNya's 8 tiered {@link PermissionBackend} instances.
 *
 * <p>Core architectural invariants:
 * <ol>
 *   <li><b>Zero silent privilege escalation</b>: {@link #selectBestFor(BackendCapability...)} and
 *       {@link #getActiveCandidatesFor(BackendCapability...)} ONLY consider user-enabled,
 *       ALREADY-granted and connected backends. Unprivileged or denied backends are never
 *       silently escalated, prompted, or paired.</li>
 *   <li><b>Root disabled by default</b>: {@link BackendId#ROOT} starts disabled in both
 *       {@code BackendManager} and {@link RootBackend} and is skipped completely during
 *       {@link #probeAll(Context)} until explicit {@link #setRootOptIn(boolean)} opt-in.</li>
 *   <li><b>Persistent preference over daemon</b>: once {@code WRITE_SECURE_SETTINGS} is granted,
 *       {@link SecureSettingsBackend} (priority 30, non-persistent) is preferred ahead of
 *       {@link ShizukuBackend} (priority 50, persistent daemon) for all capabilities it satisfies.</li>
 *   <li><b>One-shot grant transition</b>: {@link #grantWriteSecureSettingsViaPrivilegedBackend(Context, String)}
 *       uses an already-authorized privileged backend ({@code WIRELESS_ADB}, {@code SHIZUKU}, or
 *       opted-in {@code ROOT}) to grant {@code WRITE_SECURE_SETTINGS} and immediately re-probes
 *       {@link SecureSettingsBackend} to verify real activation.</li>
 * </ol>
 */
public final class BackendManager {

    /**
     * Listener notified whenever a backend transitions state or disconnects unexpectedly.
     */
    public interface HealthListener {
        void onBackendStateChanged(
                BackendId id,
                BackendState previousState,
                BackendState newState,
                String reason);

        default void onBackendDisconnected(BackendId id, String reason) {
            // Optional specialized disconnect hook.
        }
    }

    private final Map<BackendId, PermissionBackend> backends = new EnumMap<>(BackendId.class);
    private final Map<BackendId, Integer> priorities = new EnumMap<>(BackendId.class);
    private final Map<BackendId, Boolean> userEnabled = new EnumMap<>(BackendId.class);
    private final Map<BackendId, BackendState> lastObservedStates = new EnumMap<>(BackendId.class);
    private final CopyOnWriteArrayList<HealthListener> healthListeners = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    private volatile boolean preferNonPersistentOnTie = true;

    public BackendManager() {
        this((ShizukuHostAdapter) null);
    }

    public BackendManager(ShizukuHostAdapter shizukuHostAdapter) {
        this(Arrays.asList(
                new NormalSdkBackend(),
                new WriteSettingsBackend(),
                new SecureSettingsBackend(),
                new WirelessAdbBackend(),
                new ShizukuBackend(shizukuHostAdapter),
                new DhizukuBackend(),
                new RootBackend(),
                new ReadOnlyBackend()));
    }

    public BackendManager(Collection<PermissionBackend> registeredBackends) {
        Objects.requireNonNull(registeredBackends, "registeredBackends");
        for (PermissionBackend backend : registeredBackends) {
            if (backend == null) {
                continue;
            }
            BackendId id = Objects.requireNonNull(backend.getId(), "backend.getId()");
            backends.put(id, backend);
            priorities.put(id, backend.getDefaultPriority());
            // Root is strictly disabled by default; all other backends start enabled.
            boolean enabledByDefault = (id != BackendId.ROOT);
            userEnabled.put(id, enabledByDefault);
            lastObservedStates.put(id, enabledByDefault ? backend.getState() : BackendState.DISABLED_BY_USER);
            wireInternalCallbacks(backend);
        }
    }

    private void wireInternalCallbacks(PermissionBackend backend) {
        if (backend instanceof ShizukuBackend shizuku) {
            shizuku.setStateChangeCallback(this::handleBackendInternalStateChange);
        } else if (backend instanceof WirelessAdbBackend wirelessAdb) {
            wirelessAdb.setDisconnectListener((id, reason) ->
                    handleBackendInternalStateChange(id, BackendState.CONNECTED, BackendState.DISCONNECTED, reason));
        }
    }

    private void handleBackendInternalStateChange(
            BackendId id, BackendState previous, BackendState next, String reason) {
        BackendState oldRecorded;
        boolean enabled;
        synchronized (lock) {
            enabled = Boolean.TRUE.equals(userEnabled.get(id));
            oldRecorded = lastObservedStates.getOrDefault(id, previous);
            BackendState effectiveNext = enabled ? next : BackendState.DISABLED_BY_USER;
            lastObservedStates.put(id, effectiveNext);
            next = effectiveNext;
        }
        if (oldRecorded != next) {
            dispatchStateChanged(id, oldRecorded, next, reason);
            if (next == BackendState.DISCONNECTED && oldRecorded == BackendState.CONNECTED) {
                dispatchDisconnected(id, reason);
            }
        }
    }

    public void addHealthListener(HealthListener listener) {
        if (listener != null) {
            healthListeners.addIfAbsent(listener);
        }
    }

    public void removeHealthListener(HealthListener listener) {
        if (listener != null) {
            healthListeners.remove(listener);
        }
    }

    public PermissionBackend getBackend(BackendId id) {
        synchronized (lock) {
            return backends.get(id);
        }
    }

    public void setShizukuHostAdapter(ShizukuHostAdapter adapter) {
        PermissionBackend b = getBackend(BackendId.SHIZUKU);
        if (b instanceof ShizukuBackend shizuku) {
            shizuku.setHostAdapter(adapter);
        }
    }

    public int getPriority(BackendId id) {
        synchronized (lock) {
            Integer configured = priorities.get(id);
            if (configured != null) {
                return configured;
            }
            return id != null ? id.getDefaultPriority() : Integer.MAX_VALUE;
        }
    }

    public void setPriority(BackendId id, int priority) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            priorities.put(id, priority);
        }
    }

    /**
     * Applies an explicit ordered priority list (earliest element receives lowest numeric priority).
     * Backends omitted from {@code orderedIds} retain their relative order after the listed items.
     */
    public void setPriorityOrder(List<BackendId> orderedIds) {
        Objects.requireNonNull(orderedIds, "orderedIds");
        synchronized (lock) {
            int rank = 10;
            Set<BackendId> assigned = EnumSet.noneOf(BackendId.class);
            for (BackendId id : orderedIds) {
                if (id != null && backends.containsKey(id) && assigned.add(id)) {
                    priorities.put(id, rank);
                    rank += 10;
                }
            }
            List<BackendId> remaining = new ArrayList<>();
            for (BackendId id : backends.keySet()) {
                if (!assigned.contains(id)) {
                    remaining.add(id);
                }
            }
            remaining.sort(Comparator.comparingInt(BackendId::getDefaultPriority));
            for (BackendId id : remaining) {
                priorities.put(id, rank);
                rank += 10;
            }
        }
    }

    public void resetDefaultPriorities() {
        synchronized (lock) {
            for (Map.Entry<BackendId, PermissionBackend> entry : backends.entrySet()) {
                priorities.put(entry.getKey(), entry.getValue().getDefaultPriority());
            }
        }
    }

    public void setPreferNonPersistentOnTie(boolean prefer) {
        this.preferNonPersistentOnTie = prefer;
    }

    public boolean isBackendEnabled(BackendId id) {
        synchronized (lock) {
            if (!Boolean.TRUE.equals(userEnabled.get(id))) {
                return false;
            }
            PermissionBackend backend = backends.get(id);
            if (id == BackendId.ROOT && backend instanceof RootBackend rootBackend) {
                return rootBackend.isRootOptIn();
            }
            return true;
        }
    }

    public boolean isBackendOperational(BackendId id) {
        if (!isBackendEnabled(id)) {
            return false;
        }
        PermissionBackend backend = getBackend(id);
        return backend != null && backend.isConnected() && backend.getState() == BackendState.CONNECTED;
    }

    /**
     * Enables or disables a backend on behalf of the user.
     * Note: for {@link BackendId#ROOT}, enabling a concrete {@link RootBackend} also requires
     * explicit {@link #setRootOptIn(boolean)} (calling {@code setRootOptIn(true)} enables both).
     */
    public void setBackendEnabled(BackendId id, boolean enabled) {
        Objects.requireNonNull(id, "id");
        BackendState previous;
        BackendState next;
        PermissionBackend toRelease = null;
        synchronized (lock) {
            if (!backends.containsKey(id)) {
                return;
            }
            PermissionBackend backend = backends.get(id);
            previous = lastObservedStates.getOrDefault(id, backend.getState());
            userEnabled.put(id, enabled);
            if (!enabled) {
                next = BackendState.DISABLED_BY_USER;
                if (id == BackendId.ROOT && backend instanceof RootBackend rootBackend) {
                    rootBackend.setRootOptIn(false);
                } else if (backend.isConnected() && id != BackendId.NORMAL_SDK && id != BackendId.READ_ONLY) {
                    toRelease = backend;
                }
            } else {
                next = backend.getState();
            }
            lastObservedStates.put(id, next);
        }
        if (toRelease != null) {
            try {
                toRelease.release();
            } catch (Throwable ignored) {
                // Best-effort release on disable.
            }
        }
        if (previous != next) {
            dispatchStateChanged(
                    id,
                    previous,
                    next,
                    enabled ? "Enabled by user" : "Disabled by user");
        }
    }

    public boolean isRootOptIn() {
        return isBackendEnabled(BackendId.ROOT);
    }

    /**
     * Explicit user opt-in switch for {@link BackendId#ROOT}. Must be called before
     * {@link #probeAll(Context)} will ever touch {@link RootBackend}.
     */
    public void setRootOptIn(boolean optIn) {
        BackendState previous;
        BackendState next;
        synchronized (lock) {
            PermissionBackend backend = backends.get(BackendId.ROOT);
            previous = lastObservedStates.getOrDefault(BackendId.ROOT, BackendState.DISABLED_BY_USER);
            if (backend instanceof RootBackend rootBackend) {
                rootBackend.setRootOptIn(optIn);
            }
            userEnabled.put(BackendId.ROOT, optIn);
            next = (backend == null)
                    ? BackendState.DISABLED_BY_USER
                    : (optIn ? backend.getState() : BackendState.DISABLED_BY_USER);
            lastObservedStates.put(BackendId.ROOT, next);
        }
        if (previous != next) {
            dispatchStateChanged(
                    BackendId.ROOT,
                    previous,
                    next,
                    optIn ? "Root explicitly opted in by user" : "Root opted out by user");
        }
    }

    /**
     * Passively probes all user-enabled backends in priority order without triggering interactive
     * permission prompts, silent pairing, or Root escalation. Disabled backends (including
     * {@link BackendId#ROOT} by default) are completely skipped.
     */
    public List<BackendReport> probeAll(Context context) {
        List<PermissionBackend> ordered = getOrderedBackendsSnapshot();
        for (PermissionBackend backend : ordered) {
            BackendId id = backend.getId();
            if (!isBackendEnabled(id)) {
                BackendState prev;
                synchronized (lock) {
                    prev = lastObservedStates.put(id, BackendState.DISABLED_BY_USER);
                }
                if (prev != null && prev != BackendState.DISABLED_BY_USER) {
                    dispatchStateChanged(id, prev, BackendState.DISABLED_BY_USER, "Skipped probe: disabled by user");
                }
                continue;
            }
            probeSingleInternal(backend, context);
        }
        return getReports();
    }

    /**
     * Re-probes a single backend (if user-enabled) and notifies listeners on state transition.
     */
    public BackendState probeBackend(BackendId id, Context context) {
        PermissionBackend backend = getBackend(id);
        if (backend == null) {
            return BackendState.UNINITIALIZED;
        }
        if (!isBackendEnabled(id)) {
            return BackendState.DISABLED_BY_USER;
        }
        return probeSingleInternal(backend, context);
    }

    private BackendState probeSingleInternal(PermissionBackend backend, Context context) {
        BackendId id = backend.getId();
        BackendState previous;
        synchronized (lock) {
            previous = lastObservedStates.getOrDefault(id, backend.getState());
        }
        BackendState next;
        String errorReason = null;
        try {
            next = backend.probe(context);
            if (next == null) {
                next = BackendState.ERROR;
            }
            errorReason = backend.getLastError();
        } catch (Throwable t) {
            next = BackendState.ERROR;
            errorReason = "Probe threw exception: " + t.getMessage();
        }
        synchronized (lock) {
            lastObservedStates.put(id, next);
        }
        if (previous != next) {
            dispatchStateChanged(id, previous, next, errorReason);
            if (previous == BackendState.CONNECTED && next == BackendState.DISCONNECTED) {
                dispatchDisconnected(id, errorReason);
            }
        }
        return next;
    }

    /**
     * Explicit notification hook when external transport health monitoring detects a drop.
     */
    public void reportDisconnect(BackendId id, String reason) {
        if (id == null) {
            return;
        }
        PermissionBackend backend = getBackend(id);
        BackendState previous;
        synchronized (lock) {
            previous = lastObservedStates.getOrDefault(id, BackendState.UNINITIALIZED);
            lastObservedStates.put(id, BackendState.DISCONNECTED);
        }
        if (backend != null) {
            try {
                backend.release();
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
        }
        if (previous != BackendState.DISCONNECTED) {
            dispatchStateChanged(id, previous, BackendState.DISCONNECTED, reason);
        }
        dispatchDisconnected(id, reason);
    }

    /**
     * Returns immutable diagnostic snapshots for all registered backends ordered by effective priority.
     */
    public List<BackendReport> getReports() {
        List<PermissionBackend> ordered = getOrderedBackendsSnapshot();
        List<BackendReport> reports = new ArrayList<>(ordered.size());
        for (PermissionBackend backend : ordered) {
            BackendId id = backend.getId();
            boolean enabled = isBackendEnabled(id);
            int priority = getPriority(id);
            BackendReport raw = backend.buildReport();
            BackendState effectiveState = enabled ? raw.getState() : BackendState.DISABLED_BY_USER;
            reports.add(raw.withManagerOverrides(priority, enabled, effectiveState));
        }
        return Collections.unmodifiableList(reports);
    }

    /**
     * Selects the highest-priority ALREADY-granted, connected, and user-enabled backend that
     * provides all requested capabilities. Never silently escalates or activates denied backends.
     */
    public Optional<PermissionBackend> selectBestFor(BackendCapability... requiredCapabilities) {
        List<PermissionBackend> candidates = getActiveCandidatesFor(requiredCapabilities);
        return candidates.isEmpty() ? Optional.empty() : Optional.of(candidates.get(0));
    }

    public Optional<PermissionBackend> selectBestFor(Set<BackendCapability> requiredCapabilities) {
        List<PermissionBackend> candidates = getActiveCandidatesFor(requiredCapabilities);
        return candidates.isEmpty() ? Optional.empty() : Optional.of(candidates.get(0));
    }

    /**
     * Returns all ALREADY-granted, connected, user-enabled backends matching all requested
     * capabilities, ordered by effective priority (preferring persistent {@link SecureSettingsBackend}
     * over {@link ShizukuBackend} when both satisfy the request).
     */
    public List<PermissionBackend> getActiveCandidatesFor(BackendCapability... requiredCapabilities) {
        Set<BackendCapability> required = EnumSet.noneOf(BackendCapability.class);
        if (requiredCapabilities != null) {
            for (BackendCapability cap : requiredCapabilities) {
                if (cap != null) {
                    required.add(cap);
                }
            }
        }
        return getActiveCandidatesFor(required);
    }

    public List<PermissionBackend> getActiveCandidatesFor(Set<BackendCapability> requiredCapabilities) {
        List<PermissionBackend> ordered = getOrderedBackendsSnapshot();
        List<PermissionBackend> active = new ArrayList<>();
        for (PermissionBackend backend : ordered) {
            BackendId id = backend.getId();
            if (!isBackendEnabled(id)) {
                continue;
            }
            if (!isCurrentlyConnected(backend)) {
                continue;
            }
            if (hasAllCapabilities(backend, requiredCapabilities)) {
                active.add(backend);
            }
        }
        return Collections.unmodifiableList(active);
    }

    /**
     * Attempts a one-shot {@code pm grant <packageName> android.permission.WRITE_SECURE_SETTINGS}
     * using an ALREADY-authorized privileged backend ({@code WIRELESS_ADB}, {@code SHIZUKU}, or
     * explicitly opted-in {@code ROOT}), and immediately re-probes {@link SecureSettingsBackend}
     * to verify real activation.
     *
     * <p>Enforces zero silent escalation: if no privileged backend is already connected, returns a
     * clear failure result containing the copyable ADB command for manual user authorization.
     */
    public ExecResult grantWriteSecureSettingsViaPrivilegedBackend(Context context, String packageName) {
        return grantWriteSecureSettingsViaPrivilegedBackend(
                context, packageName, PermissionCommandUtils.DEFAULT_TIMEOUT_MS);
    }

    public ExecResult grantWriteSecureSettingsViaPrivilegedBackend(
            Context context, String packageName, long timeoutMs) {
        long start = System.nanoTime();
        if (!PermissionCommandUtils.isValidPackageName(packageName)) {
            return ExecResult.failure(
                    BackendId.SECURE_SETTINGS,
                    "Invalid Android package name: " + packageName,
                    PermissionCommandUtils.elapsedMs(start));
        }

        PermissionBackend secureBackend = getBackend(BackendId.SECURE_SETTINGS);
        if (secureBackend != null && isBackendEnabled(BackendId.SECURE_SETTINGS)) {
            if (isCurrentlyConnected(secureBackend)
                    || probeSingleInternal(secureBackend, context) == BackendState.CONNECTED) {
                return ExecResult.success(
                        BackendId.SECURE_SETTINGS,
                        "WRITE_SECURE_SETTINGS is already granted and active",
                        PermissionCommandUtils.elapsedMs(start));
            }
        }

        List<PermissionBackend> granters = getActiveCandidatesFor(
                BackendCapability.GRANT_SECURE_SETTINGS,
                BackendCapability.SHELL_EXEC);
        if (granters.isEmpty()) {
            String manualCmd = SecureSettingsBackend.getAdbGrantCommand(packageName);
            return ExecResult.failure(
                    BackendId.SECURE_SETTINGS,
                    "No already-authorized privileged backend available for one-shot WRITE_SECURE_SETTINGS grant. "
                            + "Run manually via PC ADB: " + manualCmd,
                    PermissionCommandUtils.elapsedMs(start));
        }

        String shellCmd = SecureSettingsBackend.getShellGrantCommand(packageName);
        String lastGrantError = null;
        BackendId lastAttemptedId = BackendId.SECURE_SETTINGS;

        for (PermissionBackend granter : granters) {
            lastAttemptedId = granter.getId();
            ExecResult exec = granter.executeShell(shellCmd, timeoutMs);
            if (!exec.isOk()) {
                lastGrantError = "Grant via " + granter.getId() + " failed: "
                        + (exec.getError() != null ? exec.getError() : "exitCode=" + exec.getExitCode());
                if (exec.isTimedOut()) {
                    // Continue to next already-authorized granter if another exists.
                    continue;
                }
                continue;
            }

            // Immediately re-probe SecureSettingsBackend to confirm the permission actually took effect.
            if (secureBackend != null && isBackendEnabled(BackendId.SECURE_SETTINGS)) {
                BackendState reProbed = probeSingleInternal(secureBackend, context);
                if (reProbed == BackendState.CONNECTED && secureBackend.isConnected()) {
                    return ExecResult.success(
                            BackendId.SECURE_SETTINGS,
                            "Granted WRITE_SECURE_SETTINGS via " + granter.getId() + " and verified active",
                            PermissionCommandUtils.elapsedMs(start));
                }
                lastGrantError = "pm grant exited 0 via " + granter.getId()
                        + " but SecureSettingsBackend verification remained " + reProbed;
            } else {
                return ExecResult.success(
                        granter.getId(),
                        "Executed pm grant via " + granter.getId() + " (SecureSettingsBackend disabled/unregistered)",
                        PermissionCommandUtils.elapsedMs(start));
            }
        }

        return ExecResult.failure(
                lastAttemptedId,
                lastGrantError != null ? lastGrantError : "Failed to grant WRITE_SECURE_SETTINGS",
                PermissionCommandUtils.elapsedMs(start));
    }

    /**
     * Releases all registered backends cleanly.
     */
    public void releaseAll() {
        List<PermissionBackend> all = getOrderedBackendsSnapshot();
        for (PermissionBackend backend : all) {
            BackendId id = backend.getId();
            BackendState prev;
            synchronized (lock) {
                prev = lastObservedStates.getOrDefault(id, backend.getState());
            }
            try {
                backend.release();
            } catch (Throwable ignored) {
                // Best-effort shutdown.
            }
            BackendState next = isBackendEnabled(id) ? backend.getState() : BackendState.DISABLED_BY_USER;
            synchronized (lock) {
                lastObservedStates.put(id, next);
            }
            if (prev != next) {
                dispatchStateChanged(id, prev, next, "Released via BackendManager.releaseAll()");
            }
        }
    }

    private List<PermissionBackend> getOrderedBackendsSnapshot() {
        synchronized (lock) {
            List<PermissionBackend> list = new ArrayList<>(backends.values());
            list.sort((a, b) -> {
                int prioA = priorities.getOrDefault(a.getId(), a.getDefaultPriority());
                int prioB = priorities.getOrDefault(b.getId(), b.getDefaultPriority());
                int cmp = Integer.compare(prioA, prioB);
                if (cmp != 0) {
                    return cmp;
                }
                if (preferNonPersistentOnTie) {
                    boolean persA = a.buildReport().isRequiresPersistentService();
                    boolean persB = b.buildReport().isRequiresPersistentService();
                    int persCmp = Boolean.compare(persA, persB);
                    if (persCmp != 0) {
                        return persCmp;
                    }
                }
                int defCmp = Integer.compare(a.getDefaultPriority(), b.getDefaultPriority());
                if (defCmp != 0) {
                    return defCmp;
                }
                return Integer.compare(a.getId().ordinal(), b.getId().ordinal());
            });
            return list;
        }
    }

    private boolean isCurrentlyConnected(PermissionBackend backend) {
        BackendId id = backend.getId();
        boolean connected;
        BackendState state;
        try {
            connected = backend.isConnected();
            state = backend.getState();
        } catch (Throwable t) {
            connected = false;
            state = BackendState.ERROR;
        }
        BackendState prev;
        synchronized (lock) {
            prev = lastObservedStates.getOrDefault(id, state);
            lastObservedStates.put(id, state);
        }
        if (prev == BackendState.CONNECTED && (!connected || state == BackendState.DISCONNECTED)) {
            dispatchStateChanged(id, prev, state, backend.getLastError());
            if (state == BackendState.DISCONNECTED) {
                dispatchDisconnected(id, backend.getLastError());
            }
        }
        return connected && state == BackendState.CONNECTED;
    }

    private static boolean hasAllCapabilities(
            PermissionBackend backend, Set<BackendCapability> requiredCapabilities) {
        if (requiredCapabilities == null || requiredCapabilities.isEmpty()) {
            return true;
        }
        Set<BackendCapability> supported = backend.getCapabilities();
        if (supported == null) {
            return false;
        }
        return supported.containsAll(requiredCapabilities);
    }

    private void dispatchStateChanged(
            BackendId id, BackendState previous, BackendState next, String reason) {
        for (HealthListener listener : healthListeners) {
            try {
                listener.onBackendStateChanged(id, previous, next, reason);
            } catch (Throwable ignored) {
                // Isolate listener exceptions.
            }
        }
    }

    private void dispatchDisconnected(BackendId id, String reason) {
        for (HealthListener listener : healthListeners) {
            try {
                listener.onBackendDisconnected(id, reason);
            } catch (Throwable ignored) {
                // Isolate listener exceptions.
            }
        }
    }
}
