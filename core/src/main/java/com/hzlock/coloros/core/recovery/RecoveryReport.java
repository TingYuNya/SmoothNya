package com.hzlock.coloros.core.recovery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Structured report returned by {@link RecoveryManager} after attempting restoration of snapshots.
 */
public final class RecoveryReport {

    public enum ItemOutcome {
        RESTORED_VALUE,
        DELETED_ABSENT_KEY,
        SKIPPED_EXTERNAL_MODIFICATION,
        SKIPPED_ALREADY_ORIGINAL,
        FAILED_READ,
        FAILED_WRITE
    }

    public static final class ItemReport {
        private final SnapshotValue snapshot;
        private final ItemOutcome outcome;
        private final String observedLiveValue;
        private final String detail;

        public ItemReport(
                SnapshotValue snapshot,
                ItemOutcome outcome,
                String observedLiveValue,
                String detail) {
            this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
            this.outcome = Objects.requireNonNull(outcome, "outcome");
            this.observedLiveValue = observedLiveValue;
            this.detail = detail != null ? detail : "";
        }

        public SnapshotValue getSnapshot() {
            return snapshot;
        }

        public ItemOutcome getOutcome() {
            return outcome;
        }

        public String getObservedLiveValue() {
            return observedLiveValue;
        }

        public String getDetail() {
            return detail;
        }
    }

    private final RecoveryTrigger trigger;
    private final String scopeFilter;
    private final boolean forceUserOverride;
    private final int restoredCount;
    private final int deletedAbsentCount;
    private final int skippedExternalEditCount;
    private final int skippedAlreadyOriginalCount;
    private final int failedCount;
    private final List<ItemReport> items;
    private final String diagnosticSummary;

    public RecoveryReport(
            RecoveryTrigger trigger,
            String scopeFilter,
            boolean forceUserOverride,
            List<ItemReport> items,
            String diagnosticSummary) {
        this.trigger = Objects.requireNonNull(trigger, "trigger");
        this.scopeFilter = scopeFilter;
        this.forceUserOverride = forceUserOverride;
        this.items = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(items, "items")));
        int restored = 0;
        int deleted = 0;
        int skippedExternal = 0;
        int skippedOriginal = 0;
        int failed = 0;
        for (ItemReport item : this.items) {
            switch (item.getOutcome()) {
                case RESTORED_VALUE:
                    restored++;
                    break;
                case DELETED_ABSENT_KEY:
                    deleted++;
                    break;
                case SKIPPED_EXTERNAL_MODIFICATION:
                    skippedExternal++;
                    break;
                case SKIPPED_ALREADY_ORIGINAL:
                    skippedOriginal++;
                    break;
                case FAILED_READ:
                case FAILED_WRITE:
                    failed++;
                    break;
            }
        }
        this.restoredCount = restored;
        this.deletedAbsentCount = deleted;
        this.skippedExternalEditCount = skippedExternal;
        this.skippedAlreadyOriginalCount = skippedOriginal;
        this.failedCount = failed;
        this.diagnosticSummary = diagnosticSummary != null ? diagnosticSummary : "";
    }

    public RecoveryTrigger getTrigger() {
        return trigger;
    }

    public String getScopeFilter() {
        return scopeFilter;
    }

    public boolean isForceUserOverride() {
        return forceUserOverride;
    }

    public int getRestoredCount() {
        return restoredCount + deletedAbsentCount;
    }

    public int getRestoredValueCount() {
        return restoredCount;
    }

    public int getDeletedAbsentCount() {
        return deletedAbsentCount;
    }

    public int getSkippedCount() {
        return skippedExternalEditCount + skippedAlreadyOriginalCount;
    }

    public int getSkippedExternalEditCount() {
        return skippedExternalEditCount;
    }

    public int getSkippedAlreadyOriginalCount() {
        return skippedAlreadyOriginalCount;
    }

    public int getFailedCount() {
        return failedCount;
    }

    public List<ItemReport> getItems() {
        return items;
    }

    public String getDiagnosticSummary() {
        return diagnosticSummary;
    }

    public boolean isFullyClean() {
        return failedCount == 0;
    }

    public boolean hasExternalConflicts() {
        return skippedExternalEditCount > 0;
    }
}
