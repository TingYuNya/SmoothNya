package com.hzlock.coloros.core.vendor;

import com.hzlock.coloros.core.engine.VerificationStatus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Central registry managing all 29 SmoothNya {@link VendorAdapter} implementations and performing
 * capability-first multi-signal device matching.
 *
 * <p>Architectural guarantees:
 * <ul>
 *   <li>All 29 {@link VendorId} adapters are registered by default.</li>
 *   <li>HarmonyOS NEXT (native non-Android OS) is explicitly rejected with
 *       {@link VerificationStatus#UNSUPPORTED} before any strategy execution.</li>
 *   <li>Never fabricates private Settings keys or raw Binder transaction IDs.</li>
 *   <li>Never blindly writes to unknown Binder services.</li>
 * </ul>
 */
public final class VendorRegistry {

    public static final class CandidateMatch {
        private final VendorId vendorId;
        private final int score;
        private final VerificationStatus verificationStatus;

        public CandidateMatch(VendorId vendorId, int score, VerificationStatus verificationStatus) {
            this.vendorId = vendorId;
            this.score = score;
            this.verificationStatus = verificationStatus;
        }

        public VendorId getVendorId() {
            return vendorId;
        }

        public int getScore() {
            return score;
        }

        public VerificationStatus getVerificationStatus() {
            return verificationStatus;
        }
    }

    public static final class VendorResolution {
        private final VendorId vendorId;
        private final VendorAdapter adapter;
        private final int matchScore;
        private final boolean unsupported;
        private final VerificationStatus verificationStatus;
        private final String reason;
        private final List<CandidateMatch> rankedCandidates;

        private VendorResolution(
                VendorId vendorId,
                VendorAdapter adapter,
                int matchScore,
                boolean unsupported,
                VerificationStatus verificationStatus,
                String reason,
                List<CandidateMatch> rankedCandidates) {
            this.vendorId = vendorId;
            this.adapter = adapter;
            this.matchScore = matchScore;
            this.unsupported = unsupported;
            this.verificationStatus = verificationStatus;
            this.reason = reason != null ? reason : "";
            this.rankedCandidates = Collections.unmodifiableList(new ArrayList<>(rankedCandidates));
        }

        public static VendorResolution matched(
                VendorAdapter adapter,
                int matchScore,
                String reason,
                List<CandidateMatch> rankedCandidates) {
            return new VendorResolution(
                    adapter.getVendorId(),
                    adapter,
                    matchScore,
                    false,
                    adapter.getVerificationStatus(),
                    reason,
                    rankedCandidates);
        }

        public static VendorResolution unsupported(String reason) {
            return new VendorResolution(
                    null,
                    null,
                    0,
                    true,
                    VerificationStatus.UNSUPPORTED,
                    reason,
                    Collections.emptyList());
        }

        public VendorId getVendorId() {
            return vendorId;
        }

        public VendorAdapter getAdapter() {
            return adapter;
        }

        public int getMatchScore() {
            return matchScore;
        }

        public boolean isUnsupported() {
            return unsupported;
        }

        public VerificationStatus getVerificationStatus() {
            return verificationStatus;
        }

        public String getReason() {
            return reason;
        }

        public List<CandidateMatch> getRankedCandidates() {
            return rankedCandidates;
        }
    }

    private final Map<VendorId, VendorAdapter> adapters = new EnumMap<>(VendorId.class);

    public VendorRegistry() {
        this(LegacyOplusHostBridge.UNAVAILABLE, null);
    }

    public VendorRegistry(LegacyOplusHostBridge legacyOplusHostBridge) {
        this(legacyOplusHostBridge, null);
    }

    public VendorRegistry(
            LegacyOplusHostBridge legacyOplusHostBridge,
            SamsungOneUiAdapter.RefreshRateTokenController samsungTokenController) {
        registerDefaultAdapters(legacyOplusHostBridge, samsungTokenController);
    }

    public VendorRegistry(Collection<VendorAdapter> customAdapters) {
        Objects.requireNonNull(customAdapters, "customAdapters");
        for (VendorAdapter adapter : customAdapters) {
            if (adapter != null) {
                adapters.put(Objects.requireNonNull(adapter.getVendorId(), "vendorId"), adapter);
            }
        }
    }

    private void registerDefaultAdapters(
            LegacyOplusHostBridge oplusBridge,
            SamsungOneUiAdapter.RefreshRateTokenController samsungTokenController) {
        // 4 Oplus family adapters
        register(new OplusVendorAdapter(VendorId.OPPO_COLOROS, oplusBridge));
        register(new OplusVendorAdapter(VendorId.ONEPLUS_COLOROS, oplusBridge));
        register(new OplusVendorAdapter(VendorId.ONEPLUS_OXYGENOS, oplusBridge));
        register(new OplusVendorAdapter(VendorId.REALME_UI, oplusBridge));

        // 1 Samsung adapter
        register(new SamsungOneUiAdapter(samsungTokenController));

        // 4 Xiaomi / Redmi / POCO adapters
        register(new XiaomiVendorAdapter(VendorId.XIAOMI_MIUI));
        register(new XiaomiVendorAdapter(VendorId.XIAOMI_HYPEROS));
        register(new XiaomiVendorAdapter(VendorId.REDMI));
        register(new XiaomiVendorAdapter(VendorId.POCO));

        // 3 vivo / iQOO adapters
        register(new VivoVendorAdapter(VendorId.VIVO_ORIGINOS));
        register(new VivoVendorAdapter(VendorId.VIVO_FUNTOUCH_OS));
        register(new VivoVendorAdapter(VendorId.IQOO));

        // 17 AOSP / honest generic OEM adapters (zero fabricated private keys)
        register(new AospGenericVendorAdapter(VendorId.AOSP, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.GOOGLE_PIXEL, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.LINEAGE_OS, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.NOTHING_OS, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.MOTOROLA, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.SONY_XPERIA, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.ASUS_ZENUI, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.ASUS_ROG_UI, VerificationStatus.THEORETICAL, null));
        register(new AospGenericVendorAdapter(VendorId.HONOR_MAGIC_OS, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.HUAWEI_EMUI, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.HARMONYOS_APK_LEGACY, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.NUBIA_MYOS, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.REDMAGIC_OS, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.LENOVO_ZUI, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.TECNO_HIOS, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.INFINIX_XOS, VerificationStatus.UNTESTED, null));
        register(new AospGenericVendorAdapter(VendorId.GENERIC_ANDROID, VerificationStatus.THEORETICAL, null));
    }

    private void register(VendorAdapter adapter) {
        adapters.put(adapter.getVendorId(), adapter);
    }

    public int size() {
        return adapters.size();
    }

    public Set<VendorId> getRegisteredVendorIds() {
        return Collections.unmodifiableSet(EnumSet.copyOf(adapters.keySet()));
    }

    public List<VendorAdapter> getAllAdapters() {
        return Collections.unmodifiableList(new ArrayList<>(adapters.values()));
    }

    public VendorAdapter getAdapter(VendorId vendorId) {
        return vendorId != null ? adapters.get(vendorId) : null;
    }

    /**
     * Resolves the best {@link VendorAdapter} for {@code identity} using capability-first scoring.
     * Explicitly rejects HarmonyOS NEXT native platforms as {@link VerificationStatus#UNSUPPORTED}.
     */
    public VendorResolution resolve(DeviceIdentity identity) {
        Objects.requireNonNull(identity, "identity");

        // 1. Explicit unsupported platform boundary check (HarmonyOS NEXT native)
        if (identity.isHarmonyOsNextNative()) {
            return VendorResolution.unsupported(
                    "HarmonyOS NEXT is a non-Android OS without AOSP Binder, SettingsProvider, or DisplayManager.");
        }
        for (VendorAdapter adapter : adapters.values()) {
            if (adapter.isExplicitlyUnsupported(identity)) {
                String msg = adapter.getUnsupportedReason(identity);
                return VendorResolution.unsupported(
                        msg.isEmpty() ? ("Explicitly unsupported by " + adapter.getDisplayName()) : msg);
            }
        }

        // 2. Score all registered adapters capability-first
        List<CandidateMatch> matches = new ArrayList<>();
        VendorAdapter bestAdapter = null;
        int bestScore = -1;

        for (VendorAdapter adapter : adapters.values()) {
            int rawScore = Math.max(0, Math.min(100, adapter.matchScore(identity)));
            if (rawScore > 0) {
                matches.add(new CandidateMatch(adapter.getVendorId(), rawScore, adapter.getVerificationStatus()));
            }
            if (isBetterCandidate(adapter, rawScore, bestAdapter, bestScore)) {
                bestAdapter = adapter;
                bestScore = rawScore;
            }
        }

        matches.sort(Comparator
                .comparingInt(CandidateMatch::getScore).reversed()
                .thenComparingInt(m -> m.getVendorId() == VendorId.GENERIC_ANDROID ? 1 : 0)
                .thenComparing(m -> m.getVendorId().ordinal()));

        if (bestAdapter == null || bestScore <= 0) {
            VendorAdapter fallback = adapters.get(VendorId.GENERIC_ANDROID);
            if (fallback == null) {
                return VendorResolution.unsupported("No compatible Android vendor adapter registered.");
            }
            return VendorResolution.matched(
                    fallback,
                    10,
                    "Fallback to Generic Android AOSP adapter",
                    matches);
        }

        return VendorResolution.matched(
                bestAdapter,
                bestScore,
                "Matched " + bestAdapter.getDisplayName() + " (score=" + bestScore + ")",
                matches);
    }

    private static boolean isBetterCandidate(
            VendorAdapter candidate,
            int candidateScore,
            VendorAdapter currentBest,
            int currentBestScore) {
        if (candidateScore <= 0) {
            return false;
        }
        if (currentBest == null) {
            return true;
        }
        if (candidateScore != currentBestScore) {
            return candidateScore > currentBestScore;
        }
        // Prefer specific vendor adapters over GENERIC_ANDROID / AOSP on ties
        int candSpecificity = specificityRank(candidate.getVendorId());
        int currSpecificity = specificityRank(currentBest.getVendorId());
        if (candSpecificity != currSpecificity) {
            return candSpecificity > currSpecificity;
        }
        int statusCmp = Integer.compare(
                candidate.getVerificationStatus().getBaseScore(),
                currentBest.getVerificationStatus().getBaseScore());
        if (statusCmp != 0) {
            return statusCmp > 0;
        }
        return candidate.getVendorId().ordinal() < currentBest.getVendorId().ordinal();
    }

    private static int specificityRank(VendorId id) {
        if (id == VendorId.GENERIC_ANDROID) {
            return 0;
        }
        if (id == VendorId.AOSP) {
            return 1;
        }
        return 2;
    }
}
