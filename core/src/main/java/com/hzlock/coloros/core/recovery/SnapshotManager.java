package com.hzlock.coloros.core.recovery;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Manages pre-mutation snapshots with strict baseline preservation and atomic disk durability.
 *
 * Core invariant: if the same {@code (scope, namespace, key)} is mutated multiple times within an
 * active session, the original pre-session baseline ({@code existed} and {@code originalValue}) is
 * NEVER overwritten; only {@code expectedAppliedValue} is advanced.
 */
public final class SnapshotManager {
    private final SnapshotStore store;
    private final StateAccess.StateReader stateReader;
    private final StateAccess.Clock clock;
    private final Map<String, SnapshotValue> snapshots = new LinkedHashMap<>();

    public SnapshotManager(SnapshotStore store, StateAccess.StateReader stateReader) throws IOException {
        this(store, stateReader, System::currentTimeMillis);
    }

    public SnapshotManager(
            SnapshotStore store,
            StateAccess.StateReader stateReader,
            StateAccess.Clock clock) throws IOException {
        this.store = Objects.requireNonNull(store, "store");
        this.stateReader = Objects.requireNonNull(stateReader, "stateReader");
        this.clock = Objects.requireNonNull(clock, "clock");
        reloadFromDisk();
    }

    /**
     * Reloads persisted snapshots from the underlying durable store (used on cold-start recovery
     * after crash, process kill, or reboot).
     */
    public synchronized void reloadFromDisk() throws IOException {
        snapshots.clear();
        for (SnapshotValue value : store.loadAll()) {
            snapshots.put(value.compositeId(), value);
        }
    }

    /**
     * Captures the current live value of {@code (scope, namespace, key)} prior to mutation and
     * persists it atomically.
     *
     * If a baseline snapshot already exists for this key in the active session, the original
     * baseline ({@code existed}, {@code originalValue}) is preserved untouched and only
     * {@code expectedAppliedValue} is updated.
     */
    public synchronized SnapshotValue captureBeforeWrite(
            String scope,
            String namespace,
            String key,
            String expectedAppliedValue) throws IOException {
        String id = SnapshotValue.buildCompositeId(scope, namespace, key);
        long now = clock.nowMs();

        SnapshotValue existing = snapshots.get(id);
        if (existing != null) {
            SnapshotValue updated = existing.withExpectedAppliedValue(expectedAppliedValue, now);
            snapshots.put(id, updated);
            persistLocked();
            return updated;
        }

        StateAccess.LiveState live = stateReader.read(scope, namespace, key);
        if (live == null || !live.isReadable()) {
            String err = live == null ? "null_state_reader_result" : live.getError();
            throw new IOException("Cannot capture baseline snapshot for " + id + ": " + err);
        }

        SnapshotValue captured = live.existed()
                ? SnapshotValue.present(scope, namespace, key, live.getValue(), expectedAppliedValue, now)
                : SnapshotValue.absent(scope, namespace, key, expectedAppliedValue, now);

        snapshots.put(id, captured);
        persistLocked();
        return captured;
    }

    /**
     * Updates {@code expectedAppliedValue} for an already-captured snapshot without disturbing its
     * original baseline.
     */
    public synchronized SnapshotValue updateExpectedAppliedValue(
            String scope,
            String namespace,
            String key,
            String expectedAppliedValue) throws IOException {
        String id = SnapshotValue.buildCompositeId(scope, namespace, key);
        SnapshotValue existing = snapshots.get(id);
        if (existing == null) {
            return null;
        }
        SnapshotValue updated = existing.withExpectedAppliedValue(expectedAppliedValue, clock.nowMs());
        snapshots.put(id, updated);
        persistLocked();
        return updated;
    }

    public synchronized SnapshotValue getSnapshot(String scope, String namespace, String key) {
        return snapshots.get(SnapshotValue.buildCompositeId(scope, namespace, key));
    }

    public synchronized SnapshotValue getSnapshotById(String compositeId) {
        return snapshots.get(compositeId);
    }

    public synchronized List<SnapshotValue> getAllSnapshots() {
        return Collections.unmodifiableList(new ArrayList<>(snapshots.values()));
    }

    public synchronized List<SnapshotValue> getSnapshotsForScope(String scope) {
        if (scope == null || scope.trim().isEmpty()) {
            return getAllSnapshots();
        }
        String normalized = scope.trim();
        List<SnapshotValue> filtered = new ArrayList<>();
        for (SnapshotValue value : snapshots.values()) {
            if (normalized.equals(value.getScope())) {
                filtered.add(value);
            }
        }
        return Collections.unmodifiableList(filtered);
    }

    public synchronized boolean hasPendingSnapshots() {
        return !snapshots.isEmpty();
    }

    public synchronized int size() {
        return snapshots.size();
    }

    public synchronized void removeSnapshot(String compositeId) throws IOException {
        if (snapshots.remove(compositeId) != null) {
            persistLocked();
        }
    }

    public synchronized void removeSnapshots(Collection<String> compositeIds) throws IOException {
        boolean changed = false;
        for (String id : compositeIds) {
            if (snapshots.remove(id) != null) {
                changed = true;
            }
        }
        if (changed) {
            persistLocked();
        }
    }

    public synchronized void clearAll() throws IOException {
        snapshots.clear();
        store.clear();
    }

    private void persistLocked() throws IOException {
        if (snapshots.isEmpty()) {
            store.clear();
        } else {
            store.saveAll(snapshots.values());
        }
    }
}
