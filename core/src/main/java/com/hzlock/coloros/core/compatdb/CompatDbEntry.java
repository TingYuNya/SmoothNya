package com.hzlock.coloros.core.compatdb;

import com.hzlock.coloros.core.engine.VerificationStatus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable data-only compatibility database record describing verified or theoretical display
 * interfaces, hardware limits, fallback paths, and runtime telemetry for a device/ROM class.
 */
public final class CompatDbEntry {

    public static final class DisplayCapabilitiesSpec {
        private final boolean ltpo;
        private final boolean vrr;
        private final boolean arr;
        private final boolean foldable;
        private final List<Integer> supportedRatesHz;
        private final String notes;

        public DisplayCapabilitiesSpec(
                boolean ltpo,
                boolean vrr,
                boolean arr,
                boolean foldable,
                List<Integer> supportedRatesHz,
                String notes) {
            this.ltpo = ltpo;
            this.vrr = vrr;
            this.arr = arr;
            this.foldable = foldable;
            this.supportedRatesHz = supportedRatesHz != null
                    ? Collections.unmodifiableList(new ArrayList<>(supportedRatesHz))
                    : Collections.emptyList();
            this.notes = notes != null ? notes : "";
        }

        public static DisplayCapabilitiesSpec empty() {
            return new DisplayCapabilitiesSpec(false, false, false, false, Collections.emptyList(), "");
        }

        public boolean isLtpo() {
            return ltpo;
        }

        public boolean isVrr() {
            return vrr;
        }

        public boolean isArr() {
            return arr;
        }

        public boolean isFoldable() {
            return foldable;
        }

        public List<Integer> getSupportedRatesHz() {
            return supportedRatesHz;
        }

        public String getNotes() {
            return notes;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("ltpo", ltpo);
            obj.put("vrr", vrr);
            obj.put("arr", arr);
            obj.put("foldable", foldable);
            JSONArray rates = new JSONArray();
            for (Integer hz : supportedRatesHz) {
                rates.put(hz);
            }
            obj.put("supportedRatesHz", rates);
            obj.put("notes", notes);
            return obj;
        }

        public static DisplayCapabilitiesSpec fromJson(JSONObject obj) {
            if (obj == null) {
                return empty();
            }
            List<Integer> rates = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("supportedRatesHz");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    rates.add(arr.optInt(i));
                }
            }
            return new DisplayCapabilitiesSpec(
                    obj.optBoolean("ltpo", false),
                    obj.optBoolean("vrr", false),
                    obj.optBoolean("arr", false),
                    obj.optBoolean("foldable", false),
                    rates,
                    obj.optString("notes", ""));
        }
    }

    public static final class TransactionIdSpec {
        private final Map<String, Integer> codes;
        private final boolean pendingReverify;
        private final String notes;

        public TransactionIdSpec(Map<String, Integer> codes, boolean pendingReverify, String notes) {
            this.codes = codes != null
                    ? Collections.unmodifiableMap(new LinkedHashMap<>(codes))
                    : Collections.emptyMap();
            this.pendingReverify = pendingReverify;
            this.notes = notes != null ? notes : "";
        }

        public static TransactionIdSpec empty() {
            return new TransactionIdSpec(Collections.emptyMap(), false, "");
        }

        public Map<String, Integer> getCodes() {
            return codes;
        }

        public boolean isPendingReverify() {
            return pendingReverify;
        }

        public String getNotes() {
            return notes;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            JSONObject codesObj = new JSONObject();
            for (Map.Entry<String, Integer> entry : codes.entrySet()) {
                codesObj.put(entry.getKey(), entry.getValue());
            }
            obj.put("codes", codesObj);
            obj.put("pendingReverify", pendingReverify);
            obj.put("notes", notes);
            return obj;
        }

        public static TransactionIdSpec fromJson(JSONObject obj) {
            if (obj == null) {
                return empty();
            }
            Map<String, Integer> map = new LinkedHashMap<>();
            JSONObject codesObj = obj.optJSONObject("codes");
            if (codesObj != null) {
                Iterator<String> keys = codesObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    map.put(k, codesObj.optInt(k));
                }
            }
            boolean pending = obj.optBoolean("pendingReverify",
                    obj.optBoolean("pending_reverify", false));
            return new TransactionIdSpec(map, pending, obj.optString("notes", ""));
        }
    }

    private final String id;
    private final String vendor;
    private final String model;
    private final String rom;
    private final int minApi;
    private final int maxApi;
    private final String firmwareFingerprint;
    private final DisplayCapabilitiesSpec displayCapabilities;
    private final List<String> verifiedRefreshInterfaces;
    private final List<String> verifiedResolutionInterfaces;
    private final String binderDescriptor;
    private final TransactionIdSpec transactionIds;
    private final List<String> applicableBackends;
    private final List<String> graphicsApis;
    private final List<String> gpuDriverLimits;
    private final List<String> knownIssues;
    private final List<String> fallbackPaths;
    private final String verifiedDate;
    private final String testSource;
    private final int successRecords;
    private final int failureRecords;
    private final VerificationStatus status;

    private CompatDbEntry(Builder b) {
        this.id = requireNonEmpty(b.id, "id");
        this.vendor = nonNull(b.vendor, "Generic");
        this.model = nonNull(b.model, "*");
        this.rom = nonNull(b.rom, "AOSP");
        this.minApi = b.minApi;
        this.maxApi = b.maxApi;
        this.firmwareFingerprint = nonNull(b.firmwareFingerprint, "");
        this.displayCapabilities = b.displayCapabilities != null
                ? b.displayCapabilities
                : DisplayCapabilitiesSpec.empty();
        this.verifiedRefreshInterfaces = unmodifiableCopy(b.verifiedRefreshInterfaces);
        this.verifiedResolutionInterfaces = unmodifiableCopy(b.verifiedResolutionInterfaces);
        this.binderDescriptor = nonNull(b.binderDescriptor, "");
        this.transactionIds = b.transactionIds != null ? b.transactionIds : TransactionIdSpec.empty();
        this.applicableBackends = unmodifiableCopy(b.applicableBackends);
        this.graphicsApis = unmodifiableCopy(b.graphicsApis);
        this.gpuDriverLimits = unmodifiableCopy(b.gpuDriverLimits);
        this.knownIssues = unmodifiableCopy(b.knownIssues);
        this.fallbackPaths = unmodifiableCopy(b.fallbackPaths);
        this.verifiedDate = nonNull(b.verifiedDate, "");
        this.testSource = nonNull(b.testSource, "");
        this.successRecords = Math.max(0, b.successRecords);
        this.failureRecords = Math.max(0, b.failureRecords);
        this.status = b.status != null ? b.status : VerificationStatus.UNTESTED;
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public String getId() {
        return id;
    }

    public String getVendor() {
        return vendor;
    }

    public String getModel() {
        return model;
    }

    public String getRom() {
        return rom;
    }

    public int getMinApi() {
        return minApi;
    }

    public int getMaxApi() {
        return maxApi;
    }

    public String getFirmwareFingerprint() {
        return firmwareFingerprint;
    }

    public DisplayCapabilitiesSpec getDisplayCapabilities() {
        return displayCapabilities;
    }

    public List<String> getVerifiedRefreshInterfaces() {
        return verifiedRefreshInterfaces;
    }

    public List<String> getVerifiedResolutionInterfaces() {
        return verifiedResolutionInterfaces;
    }

    public String getBinderDescriptor() {
        return binderDescriptor;
    }

    public TransactionIdSpec getTransactionIds() {
        return transactionIds;
    }

    public List<String> getApplicableBackends() {
        return applicableBackends;
    }

    public List<String> getGraphicsApis() {
        return graphicsApis;
    }

    public List<String> getGpuDriverLimits() {
        return gpuDriverLimits;
    }

    public List<String> getKnownIssues() {
        return knownIssues;
    }

    public List<String> getFallbackPaths() {
        return fallbackPaths;
    }

    public String getVerifiedDate() {
        return verifiedDate;
    }

    public String getTestSource() {
        return testSource;
    }

    public int getSuccessRecords() {
        return successRecords;
    }

    public int getFailureRecords() {
        return failureRecords;
    }

    public VerificationStatus getStatus() {
        return status;
    }

    public CompatDbEntry withRuntimeStats(int newSuccessRecords, int newFailureRecords) {
        return toBuilder()
                .successRecords(newSuccessRecords)
                .failureRecords(newFailureRecords)
                .build();
    }

    public Builder toBuilder() {
        return new Builder(id)
                .vendor(vendor)
                .model(model)
                .rom(rom)
                .minApi(minApi)
                .maxApi(maxApi)
                .firmwareFingerprint(firmwareFingerprint)
                .displayCapabilities(displayCapabilities)
                .verifiedRefreshInterfaces(verifiedRefreshInterfaces)
                .verifiedResolutionInterfaces(verifiedResolutionInterfaces)
                .binderDescriptor(binderDescriptor)
                .transactionIds(transactionIds)
                .applicableBackends(applicableBackends)
                .graphicsApis(graphicsApis)
                .gpuDriverLimits(gpuDriverLimits)
                .knownIssues(knownIssues)
                .fallbackPaths(fallbackPaths)
                .verifiedDate(verifiedDate)
                .testSource(testSource)
                .successRecords(successRecords)
                .failureRecords(failureRecords)
                .status(status);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("vendor", vendor);
        obj.put("model", model);
        obj.put("rom", rom);
        obj.put("minApi", minApi);
        obj.put("maxApi", maxApi);
        obj.put("firmwareFingerprint", firmwareFingerprint);
        obj.put("displayCapabilities", displayCapabilities.toJson());
        obj.put("verifiedRefreshInterfaces", toJsonArray(verifiedRefreshInterfaces));
        obj.put("verifiedResolutionInterfaces", toJsonArray(verifiedResolutionInterfaces));
        obj.put("binderDescriptor", binderDescriptor);
        obj.put("transactionIds", transactionIds.toJson());
        obj.put("applicableBackends", toJsonArray(applicableBackends));
        obj.put("graphicsApis", toJsonArray(graphicsApis));
        obj.put("gpuDriverLimits", toJsonArray(gpuDriverLimits));
        obj.put("knownIssues", toJsonArray(knownIssues));
        obj.put("fallbackPaths", toJsonArray(fallbackPaths));
        obj.put("verifiedDate", verifiedDate);
        obj.put("testSource", testSource);
        obj.put("successRecords", successRecords);
        obj.put("failureRecords", failureRecords);
        obj.put("status", status.name());
        return obj;
    }

    public static CompatDbEntry fromJson(JSONObject obj) throws JSONException {
        if (obj == null) {
            throw new JSONException("CompatDbEntry JSON object is null");
        }
        String id = obj.getString("id");
        return new Builder(id)
                .vendor(obj.optString("vendor", "Generic"))
                .model(obj.optString("model", "*"))
                .rom(obj.optString("rom", "AOSP"))
                .minApi(obj.optInt("minApi", 28))
                .maxApi(obj.optInt("maxApi", 99))
                .firmwareFingerprint(obj.optString("firmwareFingerprint", ""))
                .displayCapabilities(DisplayCapabilitiesSpec.fromJson(obj.optJSONObject("displayCapabilities")))
                .verifiedRefreshInterfaces(fromJsonStringArray(obj.optJSONArray("verifiedRefreshInterfaces")))
                .verifiedResolutionInterfaces(fromJsonStringArray(obj.optJSONArray("verifiedResolutionInterfaces")))
                .binderDescriptor(obj.optString("binderDescriptor", ""))
                .transactionIds(TransactionIdSpec.fromJson(obj.optJSONObject("transactionIds")))
                .applicableBackends(fromJsonStringArray(obj.optJSONArray("applicableBackends")))
                .graphicsApis(fromJsonStringArray(obj.optJSONArray("graphicsApis")))
                .gpuDriverLimits(fromJsonStringArray(obj.optJSONArray("gpuDriverLimits")))
                .knownIssues(fromJsonStringArray(obj.optJSONArray("knownIssues")))
                .fallbackPaths(fromJsonStringArray(obj.optJSONArray("fallbackPaths")))
                .verifiedDate(obj.optString("verifiedDate", ""))
                .testSource(obj.optString("testSource", ""))
                .successRecords(obj.optInt("successRecords", 0))
                .failureRecords(obj.optInt("failureRecords", 0))
                .status(VerificationStatus.fromString(obj.optString("status", "UNTESTED")))
                .build();
    }

    private static JSONArray toJsonArray(List<String> list) {
        JSONArray array = new JSONArray();
        for (String item : list) {
            array.put(item);
        }
        return array;
    }

    private static List<String> fromJsonStringArray(JSONArray array) {
        if (array == null) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, null);
            if (value != null) {
                list.add(value);
            }
        }
        return list;
    }

    private static List<String> unmodifiableCopy(List<String> list) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(list));
    }

    private static String nonNull(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static String requireNonEmpty(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(field + " must be non-empty");
        }
        return value.trim();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CompatDbEntry)) return false;
        CompatDbEntry that = (CompatDbEntry) o;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    public static final class Builder {
        private final String id;
        private String vendor = "Generic";
        private String model = "*";
        private String rom = "AOSP";
        private int minApi = 28;
        private int maxApi = 99;
        private String firmwareFingerprint = "";
        private DisplayCapabilitiesSpec displayCapabilities = DisplayCapabilitiesSpec.empty();
        private List<String> verifiedRefreshInterfaces = Collections.emptyList();
        private List<String> verifiedResolutionInterfaces = Collections.emptyList();
        private String binderDescriptor = "";
        private TransactionIdSpec transactionIds = TransactionIdSpec.empty();
        private List<String> applicableBackends = Collections.emptyList();
        private List<String> graphicsApis = Collections.emptyList();
        private List<String> gpuDriverLimits = Collections.emptyList();
        private List<String> knownIssues = Collections.emptyList();
        private List<String> fallbackPaths = Collections.emptyList();
        private String verifiedDate = "";
        private String testSource = "";
        private int successRecords = 0;
        private int failureRecords = 0;
        private VerificationStatus status = VerificationStatus.UNTESTED;

        public Builder(String id) {
            this.id = id;
        }

        public Builder vendor(String vendor) {
            this.vendor = vendor;
            return this;
        }

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder rom(String rom) {
            this.rom = rom;
            return this;
        }

        public Builder minApi(int minApi) {
            this.minApi = minApi;
            return this;
        }

        public Builder maxApi(int maxApi) {
            this.maxApi = maxApi;
            return this;
        }

        public Builder firmwareFingerprint(String firmwareFingerprint) {
            this.firmwareFingerprint = firmwareFingerprint;
            return this;
        }

        public Builder displayCapabilities(DisplayCapabilitiesSpec displayCapabilities) {
            this.displayCapabilities = displayCapabilities;
            return this;
        }

        public Builder verifiedRefreshInterfaces(List<String> verifiedRefreshInterfaces) {
            this.verifiedRefreshInterfaces = verifiedRefreshInterfaces;
            return this;
        }

        public Builder verifiedResolutionInterfaces(List<String> verifiedResolutionInterfaces) {
            this.verifiedResolutionInterfaces = verifiedResolutionInterfaces;
            return this;
        }

        public Builder binderDescriptor(String binderDescriptor) {
            this.binderDescriptor = binderDescriptor;
            return this;
        }

        public Builder transactionIds(TransactionIdSpec transactionIds) {
            this.transactionIds = transactionIds;
            return this;
        }

        public Builder applicableBackends(List<String> applicableBackends) {
            this.applicableBackends = applicableBackends;
            return this;
        }

        public Builder graphicsApis(List<String> graphicsApis) {
            this.graphicsApis = graphicsApis;
            return this;
        }

        public Builder gpuDriverLimits(List<String> gpuDriverLimits) {
            this.gpuDriverLimits = gpuDriverLimits;
            return this;
        }

        public Builder knownIssues(List<String> knownIssues) {
            this.knownIssues = knownIssues;
            return this;
        }

        public Builder fallbackPaths(List<String> fallbackPaths) {
            this.fallbackPaths = fallbackPaths;
            return this;
        }

        public Builder verifiedDate(String verifiedDate) {
            this.verifiedDate = verifiedDate;
            return this;
        }

        public Builder testSource(String testSource) {
            this.testSource = testSource;
            return this;
        }

        public Builder successRecords(int successRecords) {
            this.successRecords = successRecords;
            return this;
        }

        public Builder failureRecords(int failureRecords) {
            this.failureRecords = failureRecords;
            return this;
        }

        public Builder status(VerificationStatus status) {
            this.status = status;
            return this;
        }

        public CompatDbEntry build() {
            return new CompatDbEntry(this);
        }
    }
}
