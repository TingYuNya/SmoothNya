package com.hzlock.coloros.core.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Scores, filters, and deterministically sorts candidate {@link ExecutionStrategy} instances across
 * all 13 required architectural dimensions while strictly forbidding silent privilege escalation.
 *
 * The 13 evaluated dimensions:
 * 1. Device capability (LTPO / VRR / ARR / display modes)
 * 2. API level range
 * 3. Vendor and ROM family compatibility
 * 4. Firmware / fingerprint affinity
 * 5. Required Binder service existence
 * 6. Required Binder interface descriptor exact match
 * 7. Required Android permission already granted
 * 8. Required permission backend already granted
 * 9. Historical execution success rate
 * 10. Real-device verification status
 * 11. Estimated performance/overhead cost
 * 12. Rollback capability
 * 13. User risk preference
 */
public final class StrategyResolver {

    public static final String DIM_DEVICE_CAPABILITY = "device_capability";
    public static final String DIM_API_LEVEL = "api_level";
    public static final String DIM_VENDOR_ROM = "vendor_rom";
    public static final String DIM_FIRMWARE = "firmware";
    public static final String DIM_SERVICE_EXISTENCE = "service_existence";
    public static final String DIM_SERVICE_DESCRIPTOR = "service_descriptor";
    public static final String DIM_REQUIRED_PERMISSION = "required_permission";
    public static final String DIM_GRANTED_BACKEND = "granted_backend";
    public static final String DIM_HISTORICAL_SUCCESS = "historical_success_rate";
    public static final String DIM_VERIFICATION_STATUS = "verification_status";
    public static final String DIM_ESTIMATED_COST = "estimated_performance_cost";
    public static final String DIM_ROLLBACK_CAPABILITY = "rollback_capability";
    public static final String DIM_RISK_PREFERENCE = "user_risk_preference";

    public static final class HistoryStats {
        public static final HistoryStats EMPTY = new HistoryStats(0, 0);

        private final int successes;
        private final int failures;

        public HistoryStats(int successes, int failures) {
            this.successes = Math.max(0, successes);
            this.failures = Math.max(0, failures);
        }

        public int getSuccesses() {
            return successes;
        }

        public int getFailures() {
            return failures;
        }

        public double smoothedRate() {
            // Laplace smoothing keeps unseen strategies neutral at 0.5
            return (successes + 1.0) / (successes + failures + 2.0);
        }
    }

    @FunctionalInterface
    public interface StrategyHistoryProvider {
        HistoryStats getHistory(String strategyId);
    }

    public static final StrategyHistoryProvider EMPTY_HISTORY = strategyId -> HistoryStats.EMPTY;

    public static final class ScoredStrategy {
        private final ExecutionStrategy strategy;
        private final double totalScore;
        private final Map<String, Double> dimensionScores;

        public ScoredStrategy(
                ExecutionStrategy strategy,
                double totalScore,
                Map<String, Double> dimensionScores) {
            this.strategy = Objects.requireNonNull(strategy, "strategy");
            this.totalScore = totalScore;
            this.dimensionScores = Collections.unmodifiableMap(new LinkedHashMap<>(dimensionScores));
        }

        public ExecutionStrategy getStrategy() {
            return strategy;
        }

        public double getTotalScore() {
            return totalScore;
        }

        public Map<String, Double> getDimensionScores() {
            return dimensionScores;
        }
    }

    public static final class RejectedStrategy {
        private final ExecutionStrategy strategy;
        private final String dimension;
        private final String reason;

        public RejectedStrategy(ExecutionStrategy strategy, String dimension, String reason) {
            this.strategy = Objects.requireNonNull(strategy, "strategy");
            this.dimension = dimension;
            this.reason = reason;
        }

        public ExecutionStrategy getStrategy() {
            return strategy;
        }

        public String getDimension() {
            return dimension;
        }

        public String getReason() {
            return reason;
        }
    }

    public static final class ResolutionPlan {
        private final List<ScoredStrategy> rankedCandidates;
        private final List<RejectedStrategy> rejectedStrategies;

        public ResolutionPlan(
                List<ScoredStrategy> rankedCandidates,
                List<RejectedStrategy> rejectedStrategies) {
            this.rankedCandidates = Collections.unmodifiableList(new ArrayList<>(rankedCandidates));
            this.rejectedStrategies = Collections.unmodifiableList(new ArrayList<>(rejectedStrategies));
        }

        public List<ScoredStrategy> getRankedCandidates() {
            return rankedCandidates;
        }

        public List<RejectedStrategy> getRejectedStrategies() {
            return rejectedStrategies;
        }

        public boolean hasCandidates() {
            return !rankedCandidates.isEmpty();
        }
    }

    private final StrategyHistoryProvider historyProvider;

    public StrategyResolver() {
        this(EMPTY_HISTORY);
    }

    public StrategyResolver(StrategyHistoryProvider historyProvider) {
        this.historyProvider = historyProvider != null ? historyProvider : EMPTY_HISTORY;
    }

    public ResolutionPlan resolve(
            String featureKey,
            List<ExecutionStrategy> candidates,
            DeviceCapabilities capabilities,
            RiskPreference riskPreference) {
        Objects.requireNonNull(capabilities, "capabilities");
        RiskPreference effectiveRisk = riskPreference != null ? riskPreference : RiskPreference.BALANCED;

        List<ScoredStrategy> eligible = new ArrayList<>();
        List<RejectedStrategy> rejected = new ArrayList<>();

        if (candidates != null) {
            for (ExecutionStrategy strategy : candidates) {
                if (strategy == null) {
                    continue;
                }
                if (featureKey != null && !featureKey.equals(strategy.featureKey())) {
                    rejected.add(new RejectedStrategy(
                            strategy,
                            DIM_DEVICE_CAPABILITY,
                            "feature_mismatch:" + strategy.featureKey()));
                    continue;
                }
                evaluateCandidate(strategy, capabilities, effectiveRisk, eligible, rejected);
            }
        }

        eligible.sort(Comparator
                .comparingDouble(ScoredStrategy::getTotalScore).reversed()
                .thenComparing(s -> s.getStrategy().id()));

        return new ResolutionPlan(eligible, rejected);
    }

    private void evaluateCandidate(
            ExecutionStrategy strategy,
            DeviceCapabilities caps,
            RiskPreference riskPreference,
            List<ScoredStrategy> eligible,
            List<RejectedStrategy> rejected) {
        Map<String, Double> breakdown = new LinkedHashMap<>();

        // 1. Device capability
        if (strategy.requiresLtpo() && !caps.supportsLtpo()) {
            rejected.add(new RejectedStrategy(strategy, DIM_DEVICE_CAPABILITY, "missing_ltpo_capability"));
            return;
        }
        if (strategy.requiresVrr() && !caps.supportsVrr()) {
            rejected.add(new RejectedStrategy(strategy, DIM_DEVICE_CAPABILITY, "missing_vrr_capability"));
            return;
        }
        if (strategy.requiresArr() && !caps.supportsArr()) {
            rejected.add(new RejectedStrategy(strategy, DIM_DEVICE_CAPABILITY, "missing_arr_capability"));
            return;
        }
        double capabilityScore = 10.0;
        if (strategy.requiresArr() && caps.supportsArr()) {
            capabilityScore += 6.0;
        }
        if (strategy.requiresLtpo() && caps.supportsLtpo()) {
            capabilityScore += 4.0;
        }
        breakdown.put(DIM_DEVICE_CAPABILITY, capabilityScore);

        // 2. API level
        int api = caps.getApiLevel();
        if (api < strategy.minApi() || api > strategy.maxApi()) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_API_LEVEL,
                    "api_out_of_range:device=" + api + ",allowed=[" + strategy.minApi() + "," + strategy.maxApi() + "]"));
            return;
        }
        double apiScore = (strategy.minApi() == api && strategy.maxApi() == api) ? 12.0 : 8.0;
        breakdown.put(DIM_API_LEVEL, apiScore);

        // 3. Vendor / ROM
        Set<String> vendors = strategy.targetVendors();
        Set<String> roms = strategy.targetRomFamilies();
        String deviceVendor = caps.getManufacturer().toLowerCase(Locale.US);
        String deviceBrand = caps.getBrand().toLowerCase(Locale.US);
        String deviceRom = caps.getRomFamily().toLowerCase(Locale.US);

        double vendorRomScore = 0.0;
        if (vendors != null && !vendors.isEmpty()) {
            if (containsIgnoreCase(vendors, deviceVendor) || containsIgnoreCase(vendors, deviceBrand)) {
                vendorRomScore += 14.0;
            } else {
                rejected.add(new RejectedStrategy(
                        strategy,
                        DIM_VENDOR_ROM,
                        "vendor_mismatch:device=" + deviceVendor));
                return;
            }
        } else {
            vendorRomScore += 3.0;
        }

        if (roms != null && !roms.isEmpty()) {
            if (containsIgnoreCase(roms, deviceRom)) {
                vendorRomScore += 14.0;
            } else {
                rejected.add(new RejectedStrategy(
                        strategy,
                        DIM_VENDOR_ROM,
                        "rom_mismatch:device=" + deviceRom));
                return;
            }
        } else {
            vendorRomScore += 2.0;
        }
        breakdown.put(DIM_VENDOR_ROM, vendorRomScore);

        // 4. Firmware / fingerprint affinity
        double firmwareScore = 0.0;
        String fwHint = strategy.targetFirmwareHint();
        if (fwHint != null && !fwHint.trim().isEmpty()) {
            String normalizedHint = fwHint.trim().toLowerCase(Locale.US);
            String fp = caps.getFingerprint().toLowerCase(Locale.US);
            String fw = caps.getFirmwareVersion().toLowerCase(Locale.US);
            String romVer = caps.getRomVersion().toLowerCase(Locale.US);
            if (fp.contains(normalizedHint) || fw.contains(normalizedHint) || romVer.contains(normalizedHint)) {
                firmwareScore = 15.0;
            } else {
                firmwareScore = -4.0;
            }
        }
        breakdown.put(DIM_FIRMWARE, firmwareScore);

        // 5. Service existence
        String reqService = strategy.requiredServiceName();
        double serviceScore = 0.0;
        if (reqService != null && !reqService.trim().isEmpty()) {
            if (!caps.hasService(reqService)) {
                rejected.add(new RejectedStrategy(
                        strategy,
                        DIM_SERVICE_EXISTENCE,
                        "missing_service:" + reqService));
                return;
            }
            serviceScore = 12.0;
        } else {
            serviceScore = 2.0;
        }
        breakdown.put(DIM_SERVICE_EXISTENCE, serviceScore);

        // 6. Service descriptor exact match
        String reqDescriptor = strategy.requiredDescriptor();
        double descriptorScore = 0.0;
        if (reqDescriptor != null && !reqDescriptor.trim().isEmpty()) {
            String liveDescriptor = caps.getServiceDescriptor(reqService);
            if (!reqDescriptor.equals(liveDescriptor)) {
                rejected.add(new RejectedStrategy(
                        strategy,
                        DIM_SERVICE_DESCRIPTOR,
                        "descriptor_mismatch:expected=" + reqDescriptor + ",actual=" + liveDescriptor));
                return;
            }
            descriptorScore = 14.0;
        }
        breakdown.put(DIM_SERVICE_DESCRIPTOR, descriptorScore);

        // 7. Required permission already granted (no silent privilege escalation)
        String reqPerm = strategy.requiredPermission();
        if (reqPerm != null && !reqPerm.trim().isEmpty() && !caps.hasPermission(reqPerm)) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_REQUIRED_PERMISSION,
                    "permission_not_granted:" + reqPerm));
            return;
        }
        double permissionScore = (reqPerm == null || reqPerm.trim().isEmpty()) ? 6.0 : 4.0;
        breakdown.put(DIM_REQUIRED_PERMISSION, permissionScore);

        // 8. Granted backend check (no silent privilege escalation)
        String reqBackend = strategy.requiredBackendId();
        if (reqBackend != null && !reqBackend.trim().isEmpty() && !caps.hasBackend(reqBackend)) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_GRANTED_BACKEND,
                    "backend_not_granted:" + reqBackend));
            return;
        }
        double backendScore = backendPreferenceScore(reqBackend);
        breakdown.put(DIM_GRANTED_BACKEND, backendScore);

        // 9. Historical success rate
        HistoryStats stats = historyProvider.getHistory(strategy.id());
        if (stats == null) {
            stats = HistoryStats.EMPTY;
        }
        double historyScore = (stats.smoothedRate() - 0.5) * 40.0; // range [-20, +20]
        breakdown.put(DIM_HISTORICAL_SUCCESS, historyScore);

        // 10. Real-device verification status
        VerificationStatus status = strategy.verificationStatus();
        if (status == null || !status.isExecutable()) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_VERIFICATION_STATUS,
                    "unsupported_status:" + status));
            return;
        }
        double verificationScore = status.getBaseScore();
        breakdown.put(DIM_VERIFICATION_STATUS, verificationScore);

        // 11. Estimated performance cost (0..100 -> +20..0)
        int clampedCost = Math.max(0, Math.min(100, strategy.estimatedCostScore()));
        double costScore = (100 - clampedCost) * 0.2;
        breakdown.put(DIM_ESTIMATED_COST, costScore);

        // 12. Rollback capability
        boolean rollbackSupported = strategy.supportsRollback();
        if (!rollbackSupported && riskPreference == RiskPreference.CONSERVATIVE) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_ROLLBACK_CAPABILITY,
                    "rollback_required_in_conservative_mode"));
            return;
        }
        double rollbackScore = rollbackSupported ? 15.0 : -15.0;
        breakdown.put(DIM_ROLLBACK_CAPABILITY, rollbackScore);

        // 13. User risk preference
        StrategyRiskLevel risk = strategy.riskLevel() != null ? strategy.riskLevel() : StrategyRiskLevel.MEDIUM;
        Double riskScore = evaluateRiskPreference(riskPreference, risk, status);
        if (riskScore == null) {
            rejected.add(new RejectedStrategy(
                    strategy,
                    DIM_RISK_PREFERENCE,
                    "blocked_by_risk_preference:" + riskPreference + ",risk=" + risk + ",status=" + status));
            return;
        }
        breakdown.put(DIM_RISK_PREFERENCE, riskScore);

        double total = 0.0;
        for (Double val : breakdown.values()) {
            total += val;
        }
        eligible.add(new ScoredStrategy(strategy, total, breakdown));
    }

    private static Double evaluateRiskPreference(
            RiskPreference preference,
            StrategyRiskLevel risk,
            VerificationStatus status) {
        switch (preference) {
            case CONSERVATIVE:
                if (risk == StrategyRiskLevel.HIGH || risk == StrategyRiskLevel.CRITICAL) {
                    return null;
                }
                if (status == VerificationStatus.UNTESTED) {
                    return null;
                }
                return risk == StrategyRiskLevel.LOW ? 14.0 : 4.0;
            case BALANCED:
                if (risk == StrategyRiskLevel.CRITICAL && status != VerificationStatus.VERIFIED) {
                    return null;
                }
                switch (risk) {
                    case LOW:
                        return 10.0;
                    case MEDIUM:
                        return 4.0;
                    case HIGH:
                        return -8.0;
                    case CRITICAL:
                    default:
                        return -18.0;
                }
            case EXPERIMENTAL:
            default:
                switch (risk) {
                    case LOW:
                        return 6.0;
                    case MEDIUM:
                        return 4.0;
                    case HIGH:
                        return 0.0;
                    case CRITICAL:
                    default:
                        return -6.0;
                }
        }
    }

    /**
     * Prefers least-privileged already-granted backends when capability and verification are equal
     * (never grants new permissions).
     */
    private static double backendPreferenceScore(String backendId) {
        if (backendId == null) {
            return 5.0;
        }
        switch (backendId.toLowerCase(Locale.US)) {
            case "normal_sdk":
            case "read_only":
                return 10.0;
            case "write_settings":
                return 9.0;
            case "secure_settings":
                return 8.0;
            case "shizuku":
                return 7.0;
            case "wireless_adb":
                return 6.0;
            case "dhizuku":
                return 5.0;
            case "root":
                return 3.0;
            default:
                return 4.0;
        }
    }

    private static boolean containsIgnoreCase(Set<String> set, String needle) {
        if (needle == null) {
            return false;
        }
        for (String item : set) {
            if (item != null && item.equalsIgnoreCase(needle)) {
                return true;
            }
        }
        return false;
    }
}
