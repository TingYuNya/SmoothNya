package com.hzlock.coloros.core.recovery;

import java.io.IOException;
import java.util.Collection;
import java.util.List;

/**
 * Durable storage contract for pre-mutation snapshots.
 * Implementations must guarantee crash/kill resilience via atomic persistence.
 */
public interface SnapshotStore {

    /**
     * Loads all persisted snapshots in insertion/capture order.
     * Returns an empty list if no snapshot file exists yet.
     */
    List<SnapshotValue> loadAll() throws IOException;

    /**
     * Atomically replaces the persisted snapshot set with the provided snapshots.
     */
    void saveAll(Collection<SnapshotValue> snapshots) throws IOException;

    /**
     * Removes all persisted snapshots.
     */
    void clear() throws IOException;
}
