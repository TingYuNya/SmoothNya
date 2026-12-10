package com.hzlock.coloros.core.engine;

import com.hzlock.coloros.core.recovery.SnapshotValue;

import java.util.Objects;

/**
 * Declares a single state entry that an {@link ExecutionStrategy} intends to mutate, allowing
 * {@link FallbackEngine} to snapshot its pre-mutation baseline before calling {@code apply()}.
 */
public final class SnapshotTarget {
    private final String scope;
    private final String namespace;
    private final String key;
    private final String expectedAppliedValue;

    public SnapshotTarget(String scope, String namespace, String key, String expectedAppliedValue) {
        this.scope = (scope == null || scope.trim().isEmpty()) ? SnapshotValue.SCOPE_GLOBAL : scope.trim();
        this.namespace = requireNonEmpty(namespace, "namespace");
        this.key = requireNonEmpty(key, "key");
        this.expectedAppliedValue = expectedAppliedValue;
    }

    public String getScope() {
        return scope;
    }

    public String getNamespace() {
        return namespace;
    }

    public String getKey() {
        return key;
    }

    public String getExpectedAppliedValue() {
        return expectedAppliedValue;
    }

    private static String requireNonEmpty(String val, String field) {
        if (val == null || val.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must be non-empty");
        }
        return val.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SnapshotTarget)) return false;
        SnapshotTarget that = (SnapshotTarget) o;
        return Objects.equals(scope, that.scope)
                && Objects.equals(namespace, that.namespace)
                && Objects.equals(key, that.key)
                && Objects.equals(expectedAppliedValue, that.expectedAppliedValue);
    }

    @Override
    public int hashCode() {
        return Objects.hash(scope, namespace, key, expectedAppliedValue);
    }
}
