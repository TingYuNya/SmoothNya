package com.hzlock.coloros.core.recovery;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Restores system, display, and per-app state from durable pre-mutation snapshots on any failure,
 * crash, process kill cold-start, Binder disconnect, permission revocation, display switch, boot,
 * or user-initiated One-Tap Restore / Emergency Stop.
 *
 * Enforces the External-Modification Guard: before restoring any key, the live state is read back.
 * If the current value differs from {@code expectedAppliedValue} AND differs from
 * {@code originalValue}, the key was modified externally by the user or OS; RecoveryManager logs a
 * conflict warning and skips overwriting it unless {@code forceUserOverride == true}.
 */
public final class RecoveryManager {
    private static final String LOG_TAG = "SmoothNyaRecovery";

    private final SnapshotManager snapshotManager;
    private final StateAccess.StateReader stateReader;
    private final StateAccess.StateWriter stateWriter;
    private final StateAccess.DiagnosticLogger logger;

    public RecoveryManager(
            SnapshotManager snapshotManager,
            StateAccess.StateReader stateReader,
            StateAccess.StateWriter stateWriter) {
        this(snapshotManager, stateReader, stateWriter, StateAccess.NOOP_LOGGER);
    }

    public RecoveryManager(
            SnapshotManager snapshotManager,
            StateAccess.StateReader stateReader,
            StateAccess.StateWriter stateWriter,
            StateAccess.DiagnosticLogger logger) {
        this.snapshotManager = Objects.requireNonNull(snapshotManager, "snapshotManager");
        this.stateReader = Objects.requireNonNull(stateReader, "stateReader");
        this.stateWriter = Objects.requireNonNull(stateWriter, "stateWriter");
        this.logger = logger != null ? logger : StateAccess.NOOP_LOGGER;
    }

    /**
     * Reloads durable snapshots from disk (e.g., after process kill, crash, or reboot) and
     * restores all pending keys safely without overriding external user modifications.
     */
    public RecoveryReport recoverAfterColdStart(RecoveryTrigger trigger) {
        RecoveryTrigger effectiveTrigger = trigger != null ? trigger : RecoveryTrigger.PROCESS_KILL_COLD_START;
        try {
            snapshotManager.reloadFromDisk();
        } catch (IOException e) {
            logger.log("E", LOG_TAG, "Failed to reload snapshots on " + effectiveTrigger + ": " + e.getMessage());
            return new RecoveryReport(
                    effectiveTrigger,
                    null,
                    false,
                    Collections.emptyList(),
                    "trigger=" + effectiveTrigger + " reloadFailed=" + e.getMessage());
        }
        return restoreAll(effectiveTrigger, false);
    }

    public RecoveryReport restoreAll(RecoveryTrigger trigger, boolean forceUserOverride) {
        List<SnapshotValue> all = snapshotManager.getAllSnapshots();
        return restoreSnapshotCollection(all, null, trigger, forceUserOverride);
    }

    public RecoveryReport restoreScope(String scope, RecoveryTrigger trigger, boolean forceUserOverride) {
        List<SnapshotValue> scoped = snapshotManager.getSnapshotsForScope(scope);
        return restoreSnapshotCollection(scoped, scope, trigger, forceUserOverride);
    }

    public RecoveryReport restoreKeys(
            Collection<SnapshotValue> targets,
            RecoveryTrigger trigger,
            boolean forceUserOverride) {
        if (targets == null || targets.isEmpty()) {
            return new RecoveryReport(
                    trigger != null ? trigger : RecoveryTrigger.STRATEGY_FAILURE,
                    null,
                    forceUserOverride,
                    Collections.emptyList(),
                    "trigger=" + trigger + " restored=0 skipped=0 failed=0");
        }
        List<SnapshotValue> resolved = new ArrayList<>();
        for (SnapshotValue candidate : targets) {
            if (candidate == null) {
                continue;
            }
            SnapshotValue liveRecord = snapshotManager.getSnapshotById(candidate.compositeId());
            resolved.add(liveRecord != null ? liveRecord : candidate);
        }
        return restoreSnapshotCollection(resolved, null, trigger, forceUserOverride);
    }

    public RecoveryReport emergencyStop(boolean forceUserOverride) {
        return restoreAll(RecoveryTrigger.EMERGENCY_STOP, forceUserOverride);
    }

    private RecoveryReport restoreSnapshotCollection(
            List<SnapshotValue> targets,
            String scopeFilter,
            RecoveryTrigger trigger,
            boolean forceUserOverride) {
        RecoveryTrigger safeTrigger = trigger != null ? trigger : RecoveryTrigger.USER_ONE_TAP_RESTORE;
        List<SnapshotValue> ordered = new ArrayList<>(targets);
        // Restore in reverse capture order (LIFO) so ordered write sequences unwind cleanly.
        Collections.reverse(ordered);

        List<RecoveryReport.ItemReport> itemReports = new ArrayList<>(ordered.size());
        List<String> resolvedIds = new ArrayList<>();
        StringBuilder diag = new StringBuilder();
        diag.append("trigger=").append(safeTrigger);
        if (scopeFilter != null) {
            diag.append(" scope=").append(scopeFilter);
        }
        diag.append(" forceUserOverride=").append(forceUserOverride);

        for (SnapshotValue snapshot : ordered) {
            StateAccess.LiveState current = stateReader.read(
                    snapshot.getScope(),
                    snapshot.getNamespace(),
                    snapshot.getKey());

            if (current == null || !current.isReadable()) {
                String err = current == null ? "null_live_state" : current.getError();
                String msg = "Read failed for " + snapshot.compositeId() + ": " + err;
                logger.log("E", LOG_TAG, msg);
                diag.append("\n  [FAIL_READ] ").append(msg);
                itemReports.add(new RecoveryReport.ItemReport(
                        snapshot,
                        RecoveryReport.ItemOutcome.FAILED_READ,
                        current == null ? "<NULL>" : current.displayValue(),
                        msg));
                continue;
            }

            boolean matchesOriginal = matchesOriginalBaseline(current, snapshot);
            if (matchesOriginal) {
                String msg = snapshot.compositeId() + " already at baseline " + current.displayValue();
                diag.append("\n  [ALREADY_BASELINE] ").append(msg);
                itemReports.add(new RecoveryReport.ItemReport(
                        snapshot,
                        RecoveryReport.ItemOutcome.SKIPPED_ALREADY_ORIGINAL,
                        current.displayValue(),
                        msg));
                resolvedIds.add(snapshot.compositeId());
                continue;
            }

            boolean externalModified = isExternallyModified(current, snapshot);
            if (externalModified && !forceUserOverride) {
                String warning = "External modification conflict on " + snapshot.compositeId()
                        + ": expectedApplied=" + snapshot.getExpectedAppliedValue()
                        + ", original=" + (snapshot.existed() ? snapshot.getOriginalValue() : SnapshotValue.ABSENT_DISPLAY)
                        + ", current=" + current.displayValue()
                        + "; skipping restore to protect user edit";
                logger.log("W", LOG_TAG, warning);
                diag.append("\n  [CONFLICT_SKIP] ").append(warning);
                itemReports.add(new RecoveryReport.ItemReport(
                        snapshot,
                        RecoveryReport.ItemOutcome.SKIPPED_EXTERNAL_MODIFICATION,
                        current.displayValue(),
                        warning));
                // Retain snapshot so an explicit forceUserOverride later can still restore if requested.
                continue;
            }

            StateAccess.WriteResult writeResult;
            RecoveryReport.ItemOutcome successOutcome;
            String actionDescription;
            if (snapshot.isAbsent()) {
                writeResult = stateWriter.delete(
                        snapshot.getScope(),
                        snapshot.getNamespace(),
                        snapshot.getKey());
                successOutcome = RecoveryReport.ItemOutcome.DELETED_ABSENT_KEY;
                actionDescription = "Deleted previously-absent key " + snapshot.compositeId();
            } else {
                writeResult = stateWriter.write(
                        snapshot.getScope(),
                        snapshot.getNamespace(),
                        snapshot.getKey(),
                        snapshot.getOriginalValue());
                successOutcome = RecoveryReport.ItemOutcome.RESTORED_VALUE;
                actionDescription = "Restored " + snapshot.compositeId()
                        + " from " + current.displayValue()
                        + " to " + snapshot.getOriginalValue();
            }

            if (writeResult != null && writeResult.isSucceeded()) {
                if (externalModified) {
                    actionDescription += " (forceUserOverride=true)";
                }
                logger.log("I", LOG_TAG, actionDescription);
                diag.append("\n  [").append(successOutcome).append("] ").append(actionDescription);
                itemReports.add(new RecoveryReport.ItemReport(
                        snapshot,
                        successOutcome,
                        current.displayValue(),
                        actionDescription));
                resolvedIds.add(snapshot.compositeId());
            } else {
                String err = writeResult == null ? "null_write_result" : writeResult.getError();
                String msg = "Restore write failed for " + snapshot.compositeId() + ": " + err;
                logger.log("E", LOG_TAG, msg);
                diag.append("\n  [FAIL_WRITE] ").append(msg);
                itemReports.add(new RecoveryReport.ItemReport(
                        snapshot,
                        RecoveryReport.ItemOutcome.FAILED_WRITE,
                        current.displayValue(),
                        msg));
            }
        }

        if (!resolvedIds.isEmpty()) {
            try {
                snapshotManager.removeSnapshots(resolvedIds);
            } catch (IOException e) {
                logger.log("W", LOG_TAG, "Snapshots restored in OS but failed to persist cleanup: " + e.getMessage());
                diag.append("\n  [CLEANUP_WARN] ").append(e.getMessage());
            }
        }

        RecoveryReport report = new RecoveryReport(
                safeTrigger,
                scopeFilter,
                forceUserOverride,
                itemReports,
                diag.toString());

        return report;
    }

    private static boolean matchesOriginalBaseline(StateAccess.LiveState current, SnapshotValue snapshot) {
        if (snapshot.isAbsent()) {
            return current.isAbsent();
        }
        return current.existed() && Objects.equals(current.getValue(), snapshot.getOriginalValue());
    }

    /**
     * External-Modification Guard: returns true when the live value differs from
     * {@code expectedAppliedValue} AND differs from {@code originalValue}.
     */
    private static boolean isExternallyModified(StateAccess.LiveState current, SnapshotValue snapshot) {
        String expected = snapshot.getExpectedAppliedValue();
        if (expected == null) {
            return false;
        }
        boolean matchesExpected = current.existed() && Objects.equals(current.getValue(), expected);
        boolean matchesOriginal = matchesOriginalBaseline(current, snapshot);
        return !matchesExpected && !matchesOriginal;
    }
}
