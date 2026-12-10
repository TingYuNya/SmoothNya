package com.hzlock.coloros.core.vendor;

import com.hzlock.coloros.core.engine.ExecutionStrategy;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.refresh.RefreshRequest;
import com.hzlock.coloros.core.resolution.ResolutionRequest;

import java.util.List;

/**
 * Contract for an OEM / ROM display adapter registered in {@link VendorRegistry}.
 *
 * <p>Adapters MUST adhere to SmoothNya's truthfulness and capability-first invariants:
 * <ul>
 *   <li>Score devices capability-first ({@link #matchScore(DeviceIdentity)} in {@code [0..100]}).</li>
 *   <li>Explicitly reject non-Android environments such as HarmonyOS NEXT ({@link #isExplicitlyUnsupported(DeviceIdentity)}).</li>
 *   <li>NEVER fabricate unverified private Settings keys or raw Binder transaction IDs.</li>
 *   <li>NEVER blindly probe or write unknown Binder services.</li>
 * </ul>
 */
public interface VendorAdapter {

    VendorId getVendorId();

    String getDisplayName();

    /**
     * Computes a capability-first match score in {@code [0..100]} for {@code identity}.
     * {@code 0} indicates no match.
     */
    int matchScore(DeviceIdentity identity);

    /**
     * Returns {@code true} when {@code identity} represents an explicitly unsupported platform
     * boundary (such as HarmonyOS NEXT native lacking AOSP Binder/DisplayManager).
     */
    boolean isExplicitlyUnsupported(DeviceIdentity identity);

    /**
     * Honest real-device verification tier for this adapter's primary strategies.
     */
    VerificationStatus getVerificationStatus();

    /**
     * Builds ordered candidate refresh-rate {@link ExecutionStrategy} instances using ONLY verified
     * mechanisms and already-granted backends from {@code backendManager}.
     */
    List<ExecutionStrategy> buildRefreshStrategies(
            DeviceIdentity identity,
            RefreshRequest request,
            BackendManager backendManager);

    /**
     * Builds ordered candidate resolution-scaling {@link ExecutionStrategy} instances using ONLY
     * verified mechanisms and already-granted backends from {@code backendManager}.
     */
    List<ExecutionStrategy> buildResolutionStrategies(
            DeviceIdentity identity,
            ResolutionRequest request,
            BackendManager backendManager);

    /**
     * Human-readable verified caveats, OEM quirks, and known limitations surfaced in diagnostics UI.
     */
    List<String> getKnownCaveats();

    default String getUnsupportedReason(DeviceIdentity identity) {
        if (identity != null && identity.isHarmonyOsNextNative()) {
            return "HarmonyOS NEXT is a non-Android OS without AOSP Binder, SettingsProvider, or DisplayManager.";
        }
        return "";
    }
}
