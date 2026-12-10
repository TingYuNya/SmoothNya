package com.hzlock.coloros.core.recovery;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

/**
 * Immutable snapshot of a single system/display/app state entry captured prior to mutation.
 *
 * Explicitly distinguishes keys that did not exist ({@code existed == false}, i.e. ABSENT) from
 * keys that held an empty or default value, so restoration can delete absent keys rather than
 * writing synthetic defaults.
 */
public final class SnapshotValue {
    public static final String ABSENT_DISPLAY = "<ABSENT>";
    public static final String SCOPE_GLOBAL = "global";

    private final String key;
    private final String namespace;
    private final boolean existed;
    private final String originalValue;
    private final String expectedAppliedValue;
    private final long timestampMs;
    private final String scope;

    public SnapshotValue(
            String key,
            String namespace,
            boolean existed,
            String originalValue,
            String expectedAppliedValue,
            long timestampMs,
            String scope) {
        this.key = requireNonEmpty(key, "key");
        this.namespace = requireNonEmpty(namespace, "namespace");
        this.existed = existed;
        this.originalValue = existed ? originalValue : null;
        this.expectedAppliedValue = expectedAppliedValue;
        this.timestampMs = timestampMs;
        this.scope = (scope == null || scope.trim().isEmpty()) ? SCOPE_GLOBAL : scope.trim();
    }

    public static SnapshotValue present(
            String scope,
            String namespace,
            String key,
            String originalValue,
            String expectedAppliedValue,
            long timestampMs) {
        return new SnapshotValue(key, namespace, true, originalValue, expectedAppliedValue, timestampMs, scope);
    }

    public static SnapshotValue absent(
            String scope,
            String namespace,
            String key,
            String expectedAppliedValue,
            long timestampMs) {
        return new SnapshotValue(key, namespace, false, null, expectedAppliedValue, timestampMs, scope);
    }

    public static String buildCompositeId(String scope, String namespace, String key) {
        String normalizedScope = (scope == null || scope.trim().isEmpty()) ? SCOPE_GLOBAL : scope.trim();
        return normalizedScope + "|" + requireNonEmpty(namespace, "namespace") + "|" + requireNonEmpty(key, "key");
    }

    public String compositeId() {
        return buildCompositeId(scope, namespace, key);
    }

    public String getKey() {
        return key;
    }

    public String getNamespace() {
        return namespace;
    }

    public boolean existed() {
        return existed;
    }

    public boolean isAbsent() {
        return !existed;
    }

    public String getOriginalValue() {
        return originalValue;
    }

    public String getExpectedAppliedValue() {
        return expectedAppliedValue;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    public String getScope() {
        return scope;
    }

    /**
     * Produces a derived snapshot preserving the original baseline ({@code existed} and
     * {@code originalValue}) while updating the latest {@code expectedAppliedValue}.
     */
    public SnapshotValue withExpectedAppliedValue(String newExpectedAppliedValue, long updatedTimestampMs) {
        return new SnapshotValue(
                key,
                namespace,
                existed,
                originalValue,
                newExpectedAppliedValue,
                Math.max(timestampMs, updatedTimestampMs),
                scope);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("key", key);
        obj.put("namespace", namespace);
        obj.put("existed", existed);
        if (existed && originalValue != null) {
            obj.put("originalValue", originalValue);
        } else {
            obj.put("originalValue", JSONObject.NULL);
        }
        if (expectedAppliedValue != null) {
            obj.put("expectedAppliedValue", expectedAppliedValue);
        } else {
            obj.put("expectedAppliedValue", JSONObject.NULL);
        }
        obj.put("timestampMs", timestampMs);
        obj.put("scope", scope);
        return obj;
    }

    public static SnapshotValue fromJson(JSONObject obj) throws JSONException {
        if (obj == null) {
            throw new JSONException("SnapshotValue JSON object is null");
        }
        String key = obj.getString("key");
        String namespace = obj.getString("namespace");
        boolean existed = obj.getBoolean("existed");
        String originalValue = obj.isNull("originalValue") ? null : obj.getString("originalValue");
        String expectedAppliedValue = obj.isNull("expectedAppliedValue") ? null : obj.getString("expectedAppliedValue");
        long timestampMs = obj.optLong("timestampMs", 0L);
        String scope = obj.optString("scope", SCOPE_GLOBAL);
        return new SnapshotValue(key, namespace, existed, originalValue, expectedAppliedValue, timestampMs, scope);
    }

    private static String requireNonEmpty(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must be non-empty");
        }
        return value.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SnapshotValue)) return false;
        SnapshotValue that = (SnapshotValue) o;
        return existed == that.existed
                && timestampMs == that.timestampMs
                && Objects.equals(key, that.key)
                && Objects.equals(namespace, that.namespace)
                && Objects.equals(originalValue, that.originalValue)
                && Objects.equals(expectedAppliedValue, that.expectedAppliedValue)
                && Objects.equals(scope, that.scope);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, namespace, existed, originalValue, expectedAppliedValue, timestampMs, scope);
    }

    @Override
    public String toString() {
        return "SnapshotValue{"
                + "scope='" + scope + '\''
                + ", namespace='" + namespace + '\''
                + ", key='" + key + '\''
                + ", original=" + (existed ? ("'" + originalValue + '\'') : ABSENT_DISPLAY)
                + ", expectedApplied='" + expectedAppliedValue + '\''
                + ", timestampMs=" + timestampMs
                + '}';
    }
}
