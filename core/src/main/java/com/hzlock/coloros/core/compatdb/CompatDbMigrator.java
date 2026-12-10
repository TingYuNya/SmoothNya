package com.hzlock.coloros.core.compatdb;

import com.hzlock.coloros.core.engine.VerificationStatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Deterministic schema migrator for SmoothNya compatibility database documents.
 * Supports migrating legacy v0 schemas to {@link #CURRENT_SCHEMA_VERSION} (v1) and rejects unknown
 * future schema versions cleanly.
 */
public final class CompatDbMigrator {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public static final class UnsupportedSchemaVersionException extends Exception {
        private final int foundVersion;

        public UnsupportedSchemaVersionException(int foundVersion) {
            super("Unsupported compatibility DB schemaVersion=" + foundVersion
                    + " (max supported=" + CURRENT_SCHEMA_VERSION + ")");
            this.foundVersion = foundVersion;
        }

        public int getFoundVersion() {
            return foundVersion;
        }
    }

    /**
     * Migrates {@code root} in-place/copy to {@link #CURRENT_SCHEMA_VERSION}.
     */
    public JSONObject migrate(JSONObject root) throws JSONException, UnsupportedSchemaVersionException {
        if (root == null) {
            throw new JSONException("Compat DB root JSON object is null");
        }
        int version = root.optInt("schemaVersion", root.optInt("schema_version", 0));
        if (version == CURRENT_SCHEMA_VERSION) {
            return root;
        }
        if (version > CURRENT_SCHEMA_VERSION) {
            throw new UnsupportedSchemaVersionException(version);
        }
        if (version < 0) {
            throw new UnsupportedSchemaVersionException(version);
        }
        return migrateV0ToV1(root);
    }

    private JSONObject migrateV0ToV1(JSONObject v0Root) throws JSONException {
        JSONObject v1Root = new JSONObject();
        v1Root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
        v1Root.put("databaseVersion", v0Root.optString("databaseVersion",
                v0Root.optString("version", "0.0.0-migrated")));
        v1Root.put("generatedAt", v0Root.optString("generatedAt", ""));
        v1Root.put("description", v0Root.optString("description", "Migrated from v0 schema"));

        JSONArray sourceArray = v0Root.optJSONArray("entries");
        if (sourceArray == null) {
            sourceArray = v0Root.optJSONArray("devices");
        }
        JSONArray migratedEntries = new JSONArray();
        if (sourceArray != null) {
            for (int i = 0; i < sourceArray.length(); i++) {
                JSONObject legacy = sourceArray.optJSONObject(i);
                if (legacy != null) {
                    migratedEntries.put(migrateEntryV0ToV1(legacy, i));
                }
            }
        }
        v1Root.put("entries", migratedEntries);
        return v1Root;
    }

    private JSONObject migrateEntryV0ToV1(JSONObject legacy, int index) throws JSONException {
        JSONObject entry = new JSONObject();
        entry.put("id", legacy.optString("id", "migrated_v0_entry_" + index));
        entry.put("vendor", legacy.optString("vendor", "Generic"));
        entry.put("model", legacy.optString("model", "*"));
        entry.put("rom", legacy.optString("rom", "AOSP"));
        entry.put("minApi", legacy.optInt("minApi", legacy.optInt("min_api", 28)));
        entry.put("maxApi", legacy.optInt("maxApi", legacy.optInt("max_api", 99)));
        entry.put("firmwareFingerprint", legacy.optString("firmwareFingerprint",
                legacy.optString("firmware_fingerprint", "")));

        JSONObject dispCaps = legacy.optJSONObject("displayCapabilities");
        if (dispCaps == null) {
            dispCaps = new JSONObject();
            dispCaps.put("ltpo", legacy.optBoolean("ltpo", false));
            dispCaps.put("vrr", legacy.optBoolean("vrr", false));
            dispCaps.put("arr", legacy.optBoolean("arr", false));
            dispCaps.put("foldable", legacy.optBoolean("foldable", false));
            dispCaps.put("supportedRatesHz", legacy.optJSONArray("rates") != null
                    ? legacy.optJSONArray("rates") : new JSONArray());
            dispCaps.put("notes", "Migrated from v0 record");
        }
        entry.put("displayCapabilities", dispCaps);

        entry.put("verifiedRefreshInterfaces", copyOrEmptyArray(
                legacy.optJSONArray("verifiedRefreshInterfaces"),
                legacy.optJSONArray("refresh_interfaces")));
        entry.put("verifiedResolutionInterfaces", copyOrEmptyArray(
                legacy.optJSONArray("verifiedResolutionInterfaces"),
                legacy.optJSONArray("resolution_interfaces")));
        entry.put("binderDescriptor", legacy.optString("binderDescriptor",
                legacy.optString("binder_descriptor", "")));

        // Legacy v0 txIds flat map -> structured v1 transactionIds with pendingReverify=true
        JSONObject txObj = legacy.optJSONObject("transactionIds");
        if (txObj == null) {
            JSONObject legacyTxMap = legacy.optJSONObject("txIds");
            txObj = new JSONObject();
            JSONObject codes = new JSONObject();
            if (legacyTxMap != null) {
                Iterator<String> keys = legacyTxMap.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    codes.put(k, legacyTxMap.optInt(k));
                }
            }
            txObj.put("codes", codes);
            txObj.put("pendingReverify", true);
            txObj.put("notes", "Migrated from v0 flat txIds; requires live re-verification");
        }
        entry.put("transactionIds", txObj);

        entry.put("applicableBackends", copyOrEmptyArray(
                legacy.optJSONArray("applicableBackends"),
                legacy.optJSONArray("backends")));
        entry.put("graphicsApis", copyOrEmptyArray(legacy.optJSONArray("graphicsApis"), null));
        entry.put("gpuDriverLimits", copyOrEmptyArray(legacy.optJSONArray("gpuDriverLimits"), null));
        entry.put("knownIssues", copyOrEmptyArray(
                legacy.optJSONArray("knownIssues"),
                legacy.optJSONArray("issues")));
        entry.put("fallbackPaths", copyOrEmptyArray(
                legacy.optJSONArray("fallbackPaths"),
                legacy.optJSONArray("fallbacks")));
        entry.put("verifiedDate", legacy.optString("verifiedDate", ""));
        entry.put("testSource", legacy.optString("testSource", "v0_migration"));
        entry.put("successRecords", legacy.optInt("successRecords", 0));
        entry.put("failureRecords", legacy.optInt("failureRecords", 0));

        String rawStatus = legacy.optString("status", "");
        if (rawStatus.trim().isEmpty()) {
            if (legacy.has("verified")) {
                rawStatus = legacy.optBoolean("verified", false)
                        ? VerificationStatus.VERIFIED.name()
                        : VerificationStatus.THEORETICAL.name();
            } else {
                rawStatus = VerificationStatus.THEORETICAL.name();
            }
        }
        entry.put("status", VerificationStatus.fromString(rawStatus).name());
        return entry;
    }

    private static JSONArray copyOrEmptyArray(JSONArray primary, JSONArray fallback) {
        if (primary != null) {
            return primary;
        }
        if (fallback != null) {
            return fallback;
        }
        return new JSONArray();
    }
}
