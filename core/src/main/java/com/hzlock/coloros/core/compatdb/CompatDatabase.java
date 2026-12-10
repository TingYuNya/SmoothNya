package com.hzlock.coloros.core.compatdb;

import android.content.res.AssetManager;

import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.VerificationStatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Versioned, cryptographically verifiable compatibility database for SmoothNya.
 *
 * Matching hierarchy (strictest to broadest):
 * 1. Firmware fingerprint exact/prefix match
 * 2. Exact Model + ROM + API range match
 * 3. Vendor + ROM + API range match (including explicit UNSUPPORTED ROM classification)
 * 4. Generic AOSP / API-range match
 *
 * Remote updates are accepted ONLY after both Ed25519 signature verification and strict data-only
 * schema validation pass.
 */
public final class CompatDatabase {

    public static final String DEFAULT_ASSET_NAME = "compat_db_v1.json";

    public enum MatchTier {
        FINGERPRINT,
        MODEL_ROM,
        VENDOR_ROM,
        API_GENERIC,
        NONE
    }

    public static final class MatchResult {
        private final CompatDbEntry entry;
        private final MatchTier tier;
        private final String matchReason;

        public MatchResult(CompatDbEntry entry, MatchTier tier, String matchReason) {
            this.entry = entry;
            this.tier = Objects.requireNonNull(tier, "tier");
            this.matchReason = matchReason != null ? matchReason : "";
        }

        public static MatchResult noMatch() {
            return new MatchResult(null, MatchTier.NONE, "no_matching_entry");
        }

        public boolean isMatched() {
            return entry != null;
        }

        public CompatDbEntry getEntry() {
            return entry;
        }

        public MatchTier getTier() {
            return tier;
        }

        public String getMatchReason() {
            return matchReason;
        }
    }

    public static final class RemoteMergeResult {
        private final boolean merged;
        private final int updatedCount;
        private final int addedCount;
        private final String reason;

        private RemoteMergeResult(boolean merged, int updatedCount, int addedCount, String reason) {
            this.merged = merged;
            this.updatedCount = updatedCount;
            this.addedCount = addedCount;
            this.reason = reason != null ? reason : "";
        }

        public static RemoteMergeResult success(int updatedCount, int addedCount) {
            return new RemoteMergeResult(
                    true,
                    updatedCount,
                    addedCount,
                    "merged_signed_update:updated=" + updatedCount + ",added=" + addedCount);
        }

        public static RemoteMergeResult rejected(String reason) {
            return new RemoteMergeResult(false, 0, 0, reason);
        }

        public boolean isMerged() {
            return merged;
        }

        public int getUpdatedCount() {
            return updatedCount;
        }

        public int getAddedCount() {
            return addedCount;
        }

        public String getReason() {
            return reason;
        }
    }

    private final CompatDbMigrator migrator;
    private final CompatDbSignatureVerifier signatureVerifier;
    private final Map<String, CompatDbEntry> entries = new LinkedHashMap<>();
    private int schemaVersion = CompatDbMigrator.CURRENT_SCHEMA_VERSION;
    private String databaseVersion = "";

    public CompatDatabase() {
        this(new CompatDbMigrator(), new CompatDbSignatureVerifier());
    }

    public CompatDatabase(CompatDbMigrator migrator, CompatDbSignatureVerifier signatureVerifier) {
        this.migrator = Objects.requireNonNull(migrator, "migrator");
        this.signatureVerifier = Objects.requireNonNull(signatureVerifier, "signatureVerifier");
    }

    public static CompatDatabase fromJson(String json)
            throws JSONException, CompatDbMigrator.UnsupportedSchemaVersionException {
        CompatDatabase db = new CompatDatabase();
        db.loadFromJson(json);
        return db;
    }

    public static CompatDatabase fromAsset(AssetManager assets, String assetName)
            throws IOException, JSONException, CompatDbMigrator.UnsupportedSchemaVersionException {
        Objects.requireNonNull(assets, "assets");
        String file = (assetName == null || assetName.trim().isEmpty()) ? DEFAULT_ASSET_NAME : assetName;
        try (InputStream is = assets.open(file)) {
            return fromStream(is);
        }
    }

    public static CompatDatabase fromStream(InputStream inputStream)
            throws IOException, JSONException, CompatDbMigrator.UnsupportedSchemaVersionException {
        Objects.requireNonNull(inputStream, "inputStream");
        String json = readUtf8(inputStream);
        return fromJson(json);
    }

    public synchronized void loadFromJson(String json)
            throws JSONException, CompatDbMigrator.UnsupportedSchemaVersionException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("Compat DB JSON is empty");
        }
        JSONObject root = migrator.migrate(new JSONObject(json));
        this.schemaVersion = root.optInt("schemaVersion", CompatDbMigrator.CURRENT_SCHEMA_VERSION);
        this.databaseVersion = root.optString("databaseVersion", "");
        this.entries.clear();

        JSONArray array = root.optJSONArray("entries");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                CompatDbEntry entry = CompatDbEntry.fromJson(array.getJSONObject(i));
                this.entries.put(entry.getId(), entry);
            }
        }
    }

    public synchronized int getSchemaVersion() {
        return schemaVersion;
    }

    public synchronized String getDatabaseVersion() {
        return databaseVersion;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized CompatDbEntry getById(String id) {
        return id != null ? entries.get(id) : null;
    }

    public synchronized List<CompatDbEntry> getAllEntries() {
        return Collections.unmodifiableList(new ArrayList<>(entries.values()));
    }

    /**
     * Records a verified runtime success on the given entry ID.
     */
    public synchronized boolean recordSuccess(String entryId) {
        CompatDbEntry existing = entries.get(entryId);
        if (existing == null) {
            return false;
        }
        entries.put(entryId, existing.withRuntimeStats(
                existing.getSuccessRecords() + 1,
                existing.getFailureRecords()));
        return true;
    }

    /**
     * Records a runtime failure on the given entry ID.
     */
    public synchronized boolean recordFailure(String entryId) {
        CompatDbEntry existing = entries.get(entryId);
        if (existing == null) {
            return false;
        }
        entries.put(entryId, existing.withRuntimeStats(
                existing.getSuccessRecords(),
                existing.getFailureRecords() + 1));
        return true;
    }

    /**
     * Verifies Ed25519 signature + strict data-only schema on a remote update payload, then
     * merges entries into the database while preserving local runtime success/failure counters.
     */
    public synchronized RemoteMergeResult mergeSignedRemoteUpdate(
            String remoteJsonPayload,
            String signatureBase64,
            String trustedPublicKeyBase64) {
        CompatDbSignatureVerifier.VerificationResult sigResult =
                signatureVerifier.verifyEd25519Base64(remoteJsonPayload, signatureBase64, trustedPublicKeyBase64);
        if (!sigResult.isValid()) {
            return RemoteMergeResult.rejected("signature_rejected:" + sigResult.getReason());
        }

        CompatDbSignatureVerifier.VerificationResult dataOnlyResult =
                signatureVerifier.validateSafeRemotePayload(remoteJsonPayload);
        if (!dataOnlyResult.isValid()) {
            return RemoteMergeResult.rejected("unsafe_payload_rejected:" + dataOnlyResult.getReason());
        }

        JSONObject migratedRoot;
        try {
            migratedRoot = migrator.migrate(new JSONObject(remoteJsonPayload));
        } catch (Exception e) {
            return RemoteMergeResult.rejected("migration_failed:" + e.getMessage());
        }

        JSONArray array = migratedRoot.optJSONArray("entries");
        if (array == null) {
            return RemoteMergeResult.rejected("missing_entries_array");
        }

        List<CompatDbEntry> parsed = new ArrayList<>(array.length());
        try {
            for (int i = 0; i < array.length(); i++) {
                parsed.add(CompatDbEntry.fromJson(array.getJSONObject(i)));
            }
        } catch (JSONException e) {
            return RemoteMergeResult.rejected("entry_parse_failed:" + e.getMessage());
        }

        int updated = 0;
        int added = 0;
        for (CompatDbEntry incoming : parsed) {
            CompatDbEntry existing = entries.get(incoming.getId());
            if (existing != null) {
                CompatDbEntry mergedEntry = incoming.withRuntimeStats(
                        Math.max(existing.getSuccessRecords(), incoming.getSuccessRecords()),
                        Math.max(existing.getFailureRecords(), incoming.getFailureRecords()));
                entries.put(mergedEntry.getId(), mergedEntry);
                updated++;
            } else {
                entries.put(incoming.getId(), incoming);
                added++;
            }
        }
        String newDbVer = migratedRoot.optString("databaseVersion", "");
        if (!newDbVer.trim().isEmpty()) {
            this.databaseVersion = newDbVer.trim();
        }
        return RemoteMergeResult.success(updated, added);
    }

    /**
     * Resolves the best matching compatibility database entry for {@code caps} following strict
     * precedence: Fingerprint -> Model+ROM -> Vendor+ROM -> API Generic.
     */
    public synchronized MatchResult match(DeviceCapabilities caps) {
        Objects.requireNonNull(caps, "caps");
        String fp = normalize(caps.getFingerprint());
        String model = normalize(caps.getModel());
        String device = normalize(caps.getDevice());
        String vendor = normalize(caps.getManufacturer());
        String brand = normalize(caps.getBrand());
        String romFamily = normalize(caps.getRomFamily());
        String romFull = normalize(caps.getRomFamily() + " " + caps.getRomVersion());
        int api = caps.getApiLevel();

        // Tier 1: Firmware fingerprint match
        if (!fp.isEmpty()) {
            for (CompatDbEntry entry : entries.values()) {
                String entryFp = normalize(entry.getFirmwareFingerprint());
                if (!entryFp.isEmpty() && (fp.equals(entryFp) || fp.startsWith(entryFp))) {
                    return new MatchResult(entry, MatchTier.FINGERPRINT, "fingerprint_match:" + entry.getId());
                }
            }
        }

        // Tier 2: Exact Model + ROM + API range
        CompatDbEntry bestModelMatch = null;
        for (CompatDbEntry entry : entries.values()) {
            if (!apiInRange(api, entry)) {
                continue;
            }
            String entryModel = normalize(entry.getModel());
            if (entryModel.isEmpty() || "*".equals(entryModel)) {
                continue;
            }
            boolean modelMatched = entryModel.equals(model) || entryModel.equals(device);
            if (modelMatched && romMatches(entry.getRom(), romFamily, romFull)) {
                if (bestModelMatch == null || isHigherPriority(entry, bestModelMatch)) {
                    bestModelMatch = entry;
                }
            }
        }
        if (bestModelMatch != null) {
            return new MatchResult(bestModelMatch, MatchTier.MODEL_ROM, "model_rom_match:" + bestModelMatch.getId());
        }

        // Tier 3: Vendor + ROM + API range (handles explicit UNSUPPORTED ROMs before generic AOSP)
        CompatDbEntry bestVendorRomMatch = null;
        for (CompatDbEntry entry : entries.values()) {
            if (!apiInRange(api, entry)) {
                continue;
            }
            String entryModel = normalize(entry.getModel());
            if (!entryModel.isEmpty() && !"*".equals(entryModel)) {
                continue; // model-specific entries should not match unrelated models of the same vendor
            }
            if (vendorMatches(entry.getVendor(), vendor, brand) && romMatches(entry.getRom(), romFamily, romFull)) {
                if (bestVendorRomMatch == null || isHigherPriority(entry, bestVendorRomMatch)) {
                    bestVendorRomMatch = entry;
                }
            }
        }
        if (bestVendorRomMatch != null) {
            return new MatchResult(bestVendorRomMatch, MatchTier.VENDOR_ROM,
                    "vendor_rom_match:" + bestVendorRomMatch.getId());
        }

        // Tier 4: API Generic fallback
        CompatDbEntry bestGeneric = null;
        for (CompatDbEntry entry : entries.values()) {
            if (!apiInRange(api, entry)) {
                continue;
            }
            String entryVendor = normalize(entry.getVendor());
            String entryRom = normalize(entry.getRom());
            boolean isGeneric = "generic".equals(entryVendor) || "aosp".equals(entryVendor)
                    || entryVendor.contains("google") || entryRom.contains("aosp");
            if (isGeneric) {
                if (bestGeneric == null || isHigherPriority(entry, bestGeneric)) {
                    bestGeneric = entry;
                }
            }
        }
        if (bestGeneric != null) {
            return new MatchResult(bestGeneric, MatchTier.API_GENERIC, "api_generic_match:" + bestGeneric.getId());
        }

        return MatchResult.noMatch();
    }

    private static boolean isHigherPriority(CompatDbEntry candidate, CompatDbEntry current) {
        // Explicit UNSUPPORTED match on a specific ROM/platform takes precedence so unsupported
        // targets are reported truthfully rather than downgraded to generic behavior.
        if (candidate.getStatus() == VerificationStatus.UNSUPPORTED
                && current.getStatus() != VerificationStatus.UNSUPPORTED) {
            return true;
        }
        if (current.getStatus() == VerificationStatus.UNSUPPORTED
                && candidate.getStatus() != VerificationStatus.UNSUPPORTED) {
            return false;
        }
        int candSpan = candidate.getMaxApi() - candidate.getMinApi();
        int currSpan = current.getMaxApi() - current.getMinApi();
        if (candSpan != currSpan) {
            return candSpan < currSpan;
        }
        return candidate.getStatus().getBaseScore() > current.getStatus().getBaseScore();
    }

    private static boolean apiInRange(int api, CompatDbEntry entry) {
        return api >= entry.getMinApi() && api <= entry.getMaxApi();
    }

    private static boolean vendorMatches(String entryVendorRaw, String deviceVendor, String deviceBrand) {
        String entryVendor = normalize(entryVendorRaw);
        if (entryVendor.isEmpty() || "*".equals(entryVendor) || "generic".equals(entryVendor)) {
            return false;
        }
        if (entryVendor.equals(deviceVendor) || entryVendor.equals(deviceBrand)) {
            return true;
        }
        // Handle multi-brand vendor groups like "Xiaomi/Redmi/POCO" or "vivo/iQOO" or "Huawei"
        for (String token : entryVendor.split("[/,|]")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty() && (trimmed.equals(deviceVendor) || trimmed.equals(deviceBrand))) {
                return true;
            }
        }
        return false;
    }

    private static boolean romMatches(String entryRomRaw, String deviceRomFamily, String deviceRomFull) {
        String entryRom = normalize(entryRomRaw);
        if (entryRom.isEmpty() || "*".equals(entryRom)) {
            return true;
        }
        String compactEntry = compactAlphaNum(entryRom);
        String compactFamily = compactAlphaNum(deviceRomFamily);
        String compactFull = compactAlphaNum(deviceRomFull);

        // Explicitly distinguish realme UI Go/S/T/R lite from full realme UI
        boolean entryIsLite = compactEntry.contains("lite") || compactEntry.contains("uigo");
        boolean deviceIsLite = compactFamily.contains("lite") || compactFull.contains("lite")
                || compactFull.contains("goedition")
                || compactFull.contains("sedition")
                || compactFull.contains("tedition")
                || compactFull.contains("redition");
        if (entryIsLite != deviceIsLite) {
            return false;
        }
        if (entryIsLite) {
            String baseFamily = compactFamily.replace("lite", "");
            if (!baseFamily.isEmpty() && compactEntry.contains(baseFamily)) {
                return true;
            }
        }

        // Explicitly distinguish HarmonyOS NEXT from generic Android/EMUI
        if (compactEntry.contains("harmonyosnext")) {
            return compactFull.contains("harmonyosnext") || compactFamily.contains("harmonyosnext");
        }

        if (!compactFamily.isEmpty() && compactEntry.contains(compactFamily)) {
            return true;
        }
        if (!compactFull.isEmpty() && (compactFull.contains(compactEntry) || compactEntry.contains(compactFull))) {
            return true;
        }
        return false;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }

    private static String compactAlphaNum(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static String readUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = is.read(buffer)) != -1) {
            bos.write(buffer, 0, read);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
