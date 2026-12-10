package com.hzlock.coloros.core.display;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Multi-display and foldable posture coordinator enforcing strict per-panel configuration
 * isolation and fresh capability re-probing across display switches, fold posture transitions,
 * rotations, multi-window changes, and external display hot-plug events.
 *
 * <p>Isolation invariant: switching from panel A to panel B NEVER copies or applies panel A's
 * resolution scale, DPI, refresh rate, SR preset, or Frame Generation settings onto panel B.
 */
public final class FoldableDisplayCoordinator {

    public static final String STATUS_PENDING_REVERIFY = "pending_reverify";
    public static final String OPLUS_SCREENMODE_SERVICE = "oplusscreenmode";
    public static final String OPLUS_SCREENMODE_DESCRIPTOR = "com.oplus.screenmode.IOplusScreenMode";

    public enum TriggerReason {
        DISPLAY_CHANGED,
        CONFIGURATION_CHANGED,
        ROTATION_CHANGED,
        MULTI_WINDOW_CHANGED,
        POSTURE_CHANGED,
        EXTERNAL_DISPLAY_ADDED,
        EXTERNAL_DISPLAY_REMOVED
    }

    /**
     * Listener notified whenever a display, posture, rotation, multi-window, or external display
     * transition requires a fresh capability re-probe and per-display config switch.
     */
    public interface CapabilityReprobeListener {
        void onCapabilityReprobeRequired(DisplaySwitchEvent event);
    }

    /**
     * Immutable event delivered to {@link CapabilityReprobeListener} describing the active display
     * transition and the newly resolved independent {@link PerDisplayConfig}.
     */
    public static final class DisplaySwitchEvent {
        private final TriggerReason triggerReason;
        private final DisplayProfileKey previousProfileKey;
        private final DisplayProfileKey newProfileKey;
        private final DisplayDescriptor activeDisplay;
        private final DisplayDescriptor affectedDisplay;
        private final PerDisplayConfig resolvedConfig;
        private final boolean explicitConfigFound;
        private final boolean panelSwitched;
        private final boolean reprobeRequired;
        private final boolean targetHzSupportedOnDisplay;
        private final long timestampMs;

        public DisplaySwitchEvent(
                TriggerReason triggerReason,
                DisplayProfileKey previousProfileKey,
                DisplayProfileKey newProfileKey,
                DisplayDescriptor activeDisplay,
                DisplayDescriptor affectedDisplay,
                PerDisplayConfig resolvedConfig,
                boolean explicitConfigFound,
                boolean panelSwitched,
                boolean reprobeRequired,
                boolean targetHzSupportedOnDisplay,
                long timestampMs) {
            this.triggerReason = Objects.requireNonNull(triggerReason, "triggerReason");
            this.previousProfileKey = previousProfileKey;
            this.newProfileKey = newProfileKey;
            this.activeDisplay = activeDisplay;
            this.affectedDisplay = affectedDisplay;
            this.resolvedConfig = Objects.requireNonNull(resolvedConfig, "resolvedConfig");
            this.explicitConfigFound = explicitConfigFound;
            this.panelSwitched = panelSwitched;
            this.reprobeRequired = reprobeRequired;
            this.targetHzSupportedOnDisplay = targetHzSupportedOnDisplay;
            this.timestampMs = timestampMs;
        }

        public TriggerReason getTriggerReason() {
            return triggerReason;
        }

        public DisplayProfileKey getPreviousProfileKey() {
            return previousProfileKey;
        }

        public DisplayProfileKey getNewProfileKey() {
            return newProfileKey;
        }

        public DisplayDescriptor getActiveDisplay() {
            return activeDisplay;
        }

        public DisplayDescriptor getAffectedDisplay() {
            return affectedDisplay;
        }

        public PerDisplayConfig getResolvedConfig() {
            return resolvedConfig;
        }

        public boolean isExplicitConfigFound() {
            return explicitConfigFound;
        }

        public boolean isPanelSwitched() {
            return panelSwitched;
        }

        public boolean isReprobeRequired() {
            return reprobeRequired;
        }

        public boolean isTargetHzSupportedOnDisplay() {
            return targetHzSupportedOnDisplay;
        }

        /**
         * Invariant witness: SmoothNya NEVER carries over the previous display's settings onto a
         * different physical display or fold posture.
         */
        public boolean isPreviousDisplayConfigInherited() {
            return false;
        }

        public long getTimestampMs() {
            return timestampMs;
        }

        @Override
        public String toString() {
            return "DisplaySwitchEvent{reason=" + triggerReason
                    + ", prev=" + previousProfileKey
                    + ", next=" + newProfileKey
                    + ", panelSwitched=" + panelSwitched
                    + ", reprobe=" + reprobeRequired
                    + ", explicitCfg=" + explicitConfigFound
                    + ", config=" + resolvedConfig
                    + '}';
        }
    }

    /**
     * Built-in baseline profile for real-device author reference hardware:
     * OPPO Find N6 ({@code PLP120}, ColorOS 17, Android API 37).
     */
    public static final class FindN6BaselineProfile {
        private final String deviceName;
        private final String model;
        private final String romVersion;
        private final int apiLevel;
        private final DisplayDescriptor outerCoverDisplay;
        private final DisplayDescriptor innerUnfoldedDisplay;
        private final PerDisplayConfig outerCoverDefaultConfig;
        private final PerDisplayConfig innerUnfoldedDefaultConfig;
        private final String binderServiceName;
        private final String binderDescriptor;
        private final Map<String, Integer> defaultTransactionIds;
        private final String transactionIdStatus;
        private final boolean norm70NullOkSufficientProofOfGlobalLock;

        private FindN6BaselineProfile(
                String deviceName,
                String model,
                String romVersion,
                int apiLevel,
                DisplayDescriptor outerCoverDisplay,
                DisplayDescriptor innerUnfoldedDisplay,
                PerDisplayConfig outerCoverDefaultConfig,
                PerDisplayConfig innerUnfoldedDefaultConfig,
                String binderServiceName,
                String binderDescriptor,
                Map<String, Integer> defaultTransactionIds,
                String transactionIdStatus,
                boolean norm70NullOkSufficientProofOfGlobalLock) {
            this.deviceName = deviceName;
            this.model = model;
            this.romVersion = romVersion;
            this.apiLevel = apiLevel;
            this.outerCoverDisplay = outerCoverDisplay;
            this.innerUnfoldedDisplay = innerUnfoldedDisplay;
            this.outerCoverDefaultConfig = outerCoverDefaultConfig;
            this.innerUnfoldedDefaultConfig = innerUnfoldedDefaultConfig;
            this.binderServiceName = binderServiceName;
            this.binderDescriptor = binderDescriptor;
            this.defaultTransactionIds = Collections.unmodifiableMap(new LinkedHashMap<>(defaultTransactionIds));
            this.transactionIdStatus = transactionIdStatus;
            this.norm70NullOkSufficientProofOfGlobalLock = norm70NullOkSufficientProofOfGlobalLock;
        }

        public String getDeviceName() {
            return deviceName;
        }

        public String getModel() {
            return model;
        }

        public String getRomVersion() {
            return romVersion;
        }

        public int getApiLevel() {
            return apiLevel;
        }

        public DisplayDescriptor getOuterCoverDisplay() {
            return outerCoverDisplay;
        }

        public DisplayDescriptor getInnerUnfoldedDisplay() {
            return innerUnfoldedDisplay;
        }

        public DisplayProfileKey getOuterCoverProfileKey() {
            return outerCoverDisplay.getProfileKey();
        }

        public DisplayProfileKey getInnerUnfoldedProfileKey() {
            return innerUnfoldedDisplay.getProfileKey();
        }

        public PerDisplayConfig getOuterCoverDefaultConfig() {
            return outerCoverDefaultConfig;
        }

        public PerDisplayConfig getInnerUnfoldedDefaultConfig() {
            return innerUnfoldedDefaultConfig;
        }

        public String getBinderServiceName() {
            return binderServiceName;
        }

        public String getBinderDescriptor() {
            return binderDescriptor;
        }

        public Map<String, Integer> getDefaultTransactionIds() {
            return defaultTransactionIds;
        }

        public String getTransactionIdStatus() {
            return transactionIdStatus;
        }

        public boolean isTransactionIdsPendingReverify() {
            return STATUS_PENDING_REVERIFY.equals(transactionIdStatus);
        }

        /**
         * Strictly returns {@code false}: {@code norm70_null:ok} from {@code oplusscreenmode}
         * Binder alone does NOT prove a global refresh-rate lock without physical
         * {@code Display.Mode} read-back.
         */
        public boolean isNorm70NullOkSufficientProofOfGlobalLock() {
            return norm70NullOkSufficientProofOfGlobalLock;
        }

        /**
         * Evaluates whether a global lock attempt on Find N6 is genuinely verified.
         * Explicitly rejects {@code norm70_null:ok} (or any Binder-only tag) unless independent
         * physical {@code Display.Mode} confirmation succeeded.
         */
        public boolean isGlobalLockVerified(String binderReturnTag, boolean physicalDisplayModeConfirmed) {
            if (!physicalDisplayModeConfirmed) {
                return false;
            }
            if (binderReturnTag != null && binderReturnTag.toLowerCase(Locale.US).contains("norm70_null")) {
                // Only valid when physicalDisplayModeConfirmed is true (already checked above).
                return true;
            }
            return true;
        }
    }

    private final Object lock = new Object();
    private final Map<Integer, DisplayDescriptor> displaysById = new LinkedHashMap<>();
    private final Map<String, DisplayDescriptor> displaysByUniqueId = new LinkedHashMap<>();
    private final Map<DisplayProfileKey, PerDisplayConfig> configsByKey = new LinkedHashMap<>();
    private final CopyOnWriteArrayList<CapabilityReprobeListener> reprobeListeners =
            new CopyOnWriteArrayList<>();

    private Integer activeInternalDisplayId;
    private DisplayProfileKey activeProfileKey;
    private FoldPosture currentPosture = FoldPosture.UNKNOWN;

    public FoldableDisplayCoordinator() {
    }

    /**
     * Factory for the built-in OPPO Find N6 ({@code PLP120}, ColorOS 17, Android API 37) baseline
     * test profile separating outer cover ({@code 1140x2616}, {@link FoldPosture#CLOSED_COVER})
     * and inner unfolded ({@code 2248x2480}, {@link FoldPosture#OPENED_INNER}) panels.
     */
    public static FindN6BaselineProfile createFindN6BaselineProfile() {
        List<DisplayDescriptor.ModeInfo> outerModes = Arrays.asList(
                new DisplayDescriptor.ModeInfo(1, 1140, 2616, 60.0f),
                new DisplayDescriptor.ModeInfo(2, 1140, 2616, 90.0f),
                new DisplayDescriptor.ModeInfo(3, 1140, 2616, 120.0f));

        List<DisplayDescriptor.ModeInfo> innerModes = Arrays.asList(
                new DisplayDescriptor.ModeInfo(11, 2248, 2480, 60.0f),
                new DisplayDescriptor.ModeInfo(12, 2248, 2480, 90.0f),
                new DisplayDescriptor.ModeInfo(13, 2248, 2480, 120.0f));

        DisplayDescriptor outerCover = DisplayDescriptor.builder()
                .displayId(0)
                .uniqueId("local:oppo_plp120_cover")
                .name("OPPO Find N6 Cover Display")
                .physicalWidth(1140)
                .physicalHeight(2616)
                .logicalWidth(1140)
                .logicalHeight(2616)
                .rotation(0)
                .inMultiWindow(false)
                .activeModeId(3)
                .nominalHz(120.0f)
                .supportedModes(outerModes)
                .foldPosture(FoldPosture.CLOSED_COVER)
                .isInternal(true)
                .build();

        DisplayDescriptor innerUnfolded = DisplayDescriptor.builder()
                .displayId(0)
                .uniqueId("local:oppo_plp120_inner")
                .name("OPPO Find N6 Inner Display")
                .physicalWidth(2248)
                .physicalHeight(2480)
                .logicalWidth(2248)
                .logicalHeight(2480)
                .rotation(0)
                .inMultiWindow(false)
                .activeModeId(13)
                .nominalHz(120.0f)
                .supportedModes(innerModes)
                .foldPosture(FoldPosture.OPENED_INNER)
                .isInternal(true)
                .build();

        PerDisplayConfig outerDefault = PerDisplayConfig.builder()
                .targetRefreshHz(120.0f)
                .refreshModeName("OPLUS_STRONG_140")
                .resolutionScale(1.0f)
                .customDpi(PerDisplayConfig.DPI_SYSTEM_DEFAULT)
                .srPresetName("OFF")
                .allowFrameGen(false)
                .build();

        PerDisplayConfig innerDefault = PerDisplayConfig.builder()
                .targetRefreshHz(120.0f)
                .refreshModeName("OPLUS_STRONG_140")
                .resolutionScale(1.0f)
                .customDpi(PerDisplayConfig.DPI_SYSTEM_DEFAULT)
                .srPresetName("BALANCED")
                .allowFrameGen(false)
                .build();

        Map<String, Integer> txIds = new LinkedHashMap<>();
        txIds.put("requestRefreshRate", 4);
        txIds.put("enterPSOnRate", 11);
        txIds.put("requestRefreshRateWithToken", 13);
        txIds.put("enterPSOnRateWithToken", 16);
        txIds.put("keepHighRefreshRate", 18);
        txIds.put("requestMemcRate", 21);
        txIds.put("requestNearFlashWithToken", 31);

        return new FindN6BaselineProfile(
                "OPPO Find N6",
                "PLP120",
                "ColorOS 17",
                37,
                outerCover,
                innerUnfolded,
                outerDefault,
                innerDefault,
                OPLUS_SCREENMODE_SERVICE,
                OPLUS_SCREENMODE_DESCRIPTOR,
                txIds,
                STATUS_PENDING_REVERIFY,
                false);
    }

    public void addCapabilityReprobeListener(CapabilityReprobeListener listener) {
        if (listener != null) {
            reprobeListeners.addIfAbsent(listener);
        }
    }

    public void removeCapabilityReprobeListener(CapabilityReprobeListener listener) {
        if (listener != null) {
            reprobeListeners.remove(listener);
        }
    }

    /**
     * Registers or updates an independent {@link PerDisplayConfig} for a specific
     * {@link DisplayProfileKey}.
     */
    public void setConfig(DisplayProfileKey key, PerDisplayConfig config) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(config, "config");
        synchronized (lock) {
            configsByKey.put(key, config);
        }
    }

    /**
     * Returns the independent config stored for {@code key}, or {@link PerDisplayConfig#systemDefault()}
     * if none has been configured. Never falls back to another display's or posture's config.
     */
    public PerDisplayConfig getConfig(DisplayProfileKey key) {
        if (key == null) {
            return PerDisplayConfig.systemDefault();
        }
        synchronized (lock) {
            PerDisplayConfig cfg = configsByKey.get(key);
            return cfg != null ? cfg : PerDisplayConfig.systemDefault();
        }
    }

    public boolean hasExplicitConfig(DisplayProfileKey key) {
        if (key == null) {
            return false;
        }
        synchronized (lock) {
            return configsByKey.containsKey(key);
        }
    }

    public PerDisplayConfig removeConfig(DisplayProfileKey key) {
        if (key == null) {
            return null;
        }
        synchronized (lock) {
            return configsByKey.remove(key);
        }
    }

    public Map<DisplayProfileKey, PerDisplayConfig> getAllConfigs() {
        synchronized (lock) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(configsByKey));
        }
    }

    public FoldPosture getCurrentPosture() {
        synchronized (lock) {
            return currentPosture;
        }
    }

    public DisplayProfileKey getActiveProfileKey() {
        synchronized (lock) {
            return activeProfileKey;
        }
    }

    public DisplayDescriptor getActiveDisplay() {
        synchronized (lock) {
            if (activeInternalDisplayId == null) {
                return null;
            }
            return displaysById.get(activeInternalDisplayId);
        }
    }

    /**
     * Returns the independent {@link PerDisplayConfig} for the currently active display/posture.
     */
    public PerDisplayConfig getActiveConfig() {
        synchronized (lock) {
            if (activeProfileKey == null) {
                return PerDisplayConfig.systemDefault();
            }
            PerDisplayConfig cfg = configsByKey.get(activeProfileKey);
            return cfg != null ? cfg : PerDisplayConfig.systemDefault();
        }
    }

    public DisplayDescriptor getDisplayById(int displayId) {
        synchronized (lock) {
            return displaysById.get(displayId);
        }
    }

    public DisplayDescriptor getDisplayByUniqueId(String uniqueId) {
        if (uniqueId == null || uniqueId.trim().isEmpty()) {
            return null;
        }
        synchronized (lock) {
            return displaysByUniqueId.get(uniqueId.trim());
        }
    }

    public List<DisplayDescriptor> getAllActiveDisplays() {
        synchronized (lock) {
            return Collections.unmodifiableList(new ArrayList<>(displaysById.values()));
        }
    }

    public List<DisplayDescriptor> getExternalDisplays() {
        synchronized (lock) {
            List<DisplayDescriptor> externals = new ArrayList<>();
            for (DisplayDescriptor d : displaysById.values()) {
                if (!d.isInternal() || d.getFoldPosture() == FoldPosture.EXTERNAL_MONITOR) {
                    externals.add(d);
                }
            }
            return Collections.unmodifiableList(externals);
        }
    }

    /**
     * Handles a display addition, switch, or mode/panel change (including foldable panel swaps
     * sharing {@code displayId = 0}). Always switches strictly to the new display's own
     * independent {@link PerDisplayConfig} and triggers a fresh capability re-probe.
     */
    public DisplaySwitchEvent onDisplayChanged(DisplayDescriptor updatedDisplay) {
        Objects.requireNonNull(updatedDisplay, "updatedDisplay");
        DisplaySwitchEvent event;
        synchronized (lock) {
            DisplayProfileKey prevKey = activeProfileKey;
            putDisplayLocked(updatedDisplay);

            if (updatedDisplay.isInternal()
                    && updatedDisplay.getFoldPosture() != FoldPosture.EXTERNAL_MONITOR) {
                activeInternalDisplayId = updatedDisplay.getDisplayId();
                currentPosture = updatedDisplay.getFoldPosture();
                activeProfileKey = updatedDisplay.getProfileKey();
            }

            DisplayProfileKey targetKey = updatedDisplay.getProfileKey();
            boolean explicit = configsByKey.containsKey(targetKey);
            PerDisplayConfig resolved = explicit
                    ? configsByKey.get(targetKey)
                    : PerDisplayConfig.systemDefault();
            boolean switched = !Objects.equals(prevKey, targetKey);
            boolean hzSupported = updatedDisplay.supportsRefreshRate(resolved.getTargetRefreshHz(), 3.5f);

            event = new DisplaySwitchEvent(
                    TriggerReason.DISPLAY_CHANGED,
                    prevKey,
                    targetKey,
                    getActiveDisplayLocked(),
                    updatedDisplay,
                    resolved,
                    explicit,
                    switched,
                    true,
                    hzSupported,
                    System.currentTimeMillis());
        }
        notifyReprobeListeners(event);
        return event;
    }

    /**
     * Handles logical configuration updates (rotation, multi-window entry/exit, or logical resize)
     * for {@code displayId} and triggers a fresh capability re-probe whenever display geometry,
     * rotation, or multi-window state changes.
     */
    public DisplaySwitchEvent onConfigurationChanged(
            int displayId,
            int logicalWidth,
            int logicalHeight,
            int rotation,
            boolean inMultiWindow) {
        DisplaySwitchEvent event;
        boolean shouldNotify;
        synchronized (lock) {
            DisplayDescriptor existing = displaysById.get(displayId);
            DisplayProfileKey prevKey = existing != null ? existing.getProfileKey() : activeProfileKey;
            DisplayDescriptor updated;
            TriggerReason reason;

            if (existing == null) {
                updated = DisplayDescriptor.builder()
                        .displayId(displayId)
                        .logicalWidth(logicalWidth)
                        .logicalHeight(logicalHeight)
                        .physicalWidth(logicalWidth)
                        .physicalHeight(logicalHeight)
                        .rotation(rotation)
                        .inMultiWindow(inMultiWindow)
                        .foldPosture(displayId == 0 ? currentPosture : FoldPosture.UNKNOWN)
                        .isInternal(displayId == 0)
                        .build();
                reason = TriggerReason.CONFIGURATION_CHANGED;
                shouldNotify = true;
            } else {
                boolean multiWindowChanged = existing.isInMultiWindow() != inMultiWindow;
                boolean rotationChanged = existing.getRotation() != (((rotation % 4) + 4) % 4);
                boolean sizeChanged = existing.getLogicalWidth() != logicalWidth
                        || existing.getLogicalHeight() != logicalHeight;
                updated = existing.withConfiguration(logicalWidth, logicalHeight, rotation, inMultiWindow);
                if (multiWindowChanged) {
                    reason = TriggerReason.MULTI_WINDOW_CHANGED;
                } else if (rotationChanged) {
                    reason = TriggerReason.ROTATION_CHANGED;
                } else {
                    reason = TriggerReason.CONFIGURATION_CHANGED;
                }
                shouldNotify = multiWindowChanged || rotationChanged || sizeChanged;
            }

            putDisplayLocked(updated);
            if (updated.isInternal() && activeInternalDisplayId == null) {
                activeInternalDisplayId = updated.getDisplayId();
                activeProfileKey = updated.getProfileKey();
            }

            DisplayProfileKey targetKey = updated.getProfileKey();
            boolean explicit = configsByKey.containsKey(targetKey);
            PerDisplayConfig resolved = explicit
                    ? configsByKey.get(targetKey)
                    : PerDisplayConfig.systemDefault();
            boolean hzSupported = updated.supportsRefreshRate(resolved.getTargetRefreshHz(), 3.5f);

            event = new DisplaySwitchEvent(
                    reason,
                    prevKey,
                    targetKey,
                    getActiveDisplayLocked(),
                    updated,
                    resolved,
                    explicit,
                    !Objects.equals(prevKey, targetKey),
                    shouldNotify,
                    hzSupported,
                    System.currentTimeMillis());
        }
        if (shouldNotify) {
            notifyReprobeListeners(event);
        }
        return event;
    }

    /**
     * Handles a fold posture transition accompanied by the newly active physical panel descriptor
     * (for example, OPPO Find N6 switching from outer cover {@code 1140x2616} to inner unfolded
     * {@code 2248x2480}).
     */
    public DisplaySwitchEvent onPostureChanged(FoldPosture newPosture, DisplayDescriptor activeDisplayAfterFold) {
        Objects.requireNonNull(newPosture, "newPosture");
        Objects.requireNonNull(activeDisplayAfterFold, "activeDisplayAfterFold");

        DisplayDescriptor normalized = activeDisplayAfterFold.getFoldPosture() == newPosture
                ? activeDisplayAfterFold
                : activeDisplayAfterFold.withPosture(newPosture);

        DisplaySwitchEvent event;
        synchronized (lock) {
            DisplayProfileKey prevKey = activeProfileKey;
            putDisplayLocked(normalized);
            currentPosture = newPosture;
            activeInternalDisplayId = normalized.getDisplayId();
            activeProfileKey = normalized.getProfileKey();

            boolean explicit = configsByKey.containsKey(activeProfileKey);
            PerDisplayConfig resolved = explicit
                    ? configsByKey.get(activeProfileKey)
                    : PerDisplayConfig.systemDefault();
            boolean switched = !Objects.equals(prevKey, activeProfileKey);
            boolean hzSupported = normalized.supportsRefreshRate(resolved.getTargetRefreshHz(), 3.5f);

            event = new DisplaySwitchEvent(
                    TriggerReason.POSTURE_CHANGED,
                    prevKey,
                    activeProfileKey,
                    normalized,
                    normalized,
                    resolved,
                    explicit,
                    switched,
                    true,
                    hzSupported,
                    System.currentTimeMillis());
        }
        notifyReprobeListeners(event);
        return event;
    }

    /**
     * Handles a fold posture transition on the currently active internal display (for example,
     * transitioning {@link FoldPosture#OPENED_INNER} -&gt; {@link FoldPosture#HALF_OPENED}).
     */
    public DisplaySwitchEvent onPostureChanged(FoldPosture newPosture) {
        Objects.requireNonNull(newPosture, "newPosture");
        DisplayDescriptor current;
        synchronized (lock) {
            current = getActiveDisplayLocked();
        }
        if (current == null) {
            DisplayDescriptor placeholder = DisplayDescriptor.builder()
                    .displayId(0)
                    .foldPosture(newPosture)
                    .isInternal(newPosture != FoldPosture.EXTERNAL_MONITOR)
                    .build();
            return onPostureChanged(newPosture, placeholder);
        }
        return onPostureChanged(newPosture, current.withPosture(newPosture));
    }

    /**
     * Registers a hot-plugged external display strictly isolated under
     * {@link FoldPosture#EXTERNAL_MONITOR}. Never overwrites the internal panel's config or
     * copies internal panel resolution/refresh settings onto the external monitor.
     */
    public DisplaySwitchEvent onExternalDisplayAdded(DisplayDescriptor externalDisplay) {
        Objects.requireNonNull(externalDisplay, "externalDisplay");
        DisplayDescriptor normalizedExternal = externalDisplay.toBuilder()
                .isInternal(false)
                .foldPosture(FoldPosture.EXTERNAL_MONITOR)
                .build();

        DisplaySwitchEvent event;
        synchronized (lock) {
            DisplayProfileKey internalKey = activeProfileKey;
            putDisplayLocked(normalizedExternal);

            DisplayProfileKey externalKey = normalizedExternal.getProfileKey();
            boolean explicit = configsByKey.containsKey(externalKey);
            PerDisplayConfig resolvedExternalConfig = explicit
                    ? configsByKey.get(externalKey)
                    : PerDisplayConfig.systemDefault();
            boolean hzSupported = normalizedExternal.supportsRefreshRate(
                    resolvedExternalConfig.getTargetRefreshHz(), 3.5f);

            event = new DisplaySwitchEvent(
                    TriggerReason.EXTERNAL_DISPLAY_ADDED,
                    internalKey,
                    externalKey,
                    getActiveDisplayLocked(),
                    normalizedExternal,
                    resolvedExternalConfig,
                    explicit,
                    true,
                    true,
                    hzSupported,
                    System.currentTimeMillis());
        }
        notifyReprobeListeners(event);
        return event;
    }

    /**
     * Removes a disconnected external display and triggers a fresh capability re-probe for the
     * active internal display (for instance, lifting OEM external-display refresh caps).
     */
    public DisplaySwitchEvent onExternalDisplayRemoved(int displayId) {
        DisplaySwitchEvent event;
        synchronized (lock) {
            DisplayDescriptor removed = displaysById.remove(displayId);
            DisplayProfileKey removedKey = null;
            if (removed != null) {
                displaysByUniqueId.remove(removed.getUniqueId());
                removedKey = removed.getProfileKey();
            }
            if (activeInternalDisplayId != null && activeInternalDisplayId == displayId) {
                activeInternalDisplayId = null;
                activeProfileKey = null;
            }
            DisplayDescriptor remainingActive = getActiveDisplayLocked();
            DisplayProfileKey remainingKey = remainingActive != null ? remainingActive.getProfileKey() : null;
            boolean explicit = remainingKey != null && configsByKey.containsKey(remainingKey);
            PerDisplayConfig resolved = explicit
                    ? configsByKey.get(remainingKey)
                    : PerDisplayConfig.systemDefault();
            boolean hzSupported = remainingActive == null
                    || remainingActive.supportsRefreshRate(resolved.getTargetRefreshHz(), 3.5f);

            event = new DisplaySwitchEvent(
                    TriggerReason.EXTERNAL_DISPLAY_REMOVED,
                    removedKey,
                    remainingKey,
                    remainingActive,
                    removed,
                    resolved,
                    explicit,
                    true,
                    true,
                    hzSupported,
                    System.currentTimeMillis());
        }
        notifyReprobeListeners(event);
        return event;
    }

    private void putDisplayLocked(DisplayDescriptor descriptor) {
        DisplayDescriptor previousForId = displaysById.put(descriptor.getDisplayId(), descriptor);
        if (previousForId != null && !previousForId.getUniqueId().equals(descriptor.getUniqueId())) {
            displaysByUniqueId.remove(previousForId.getUniqueId());
        }
        displaysByUniqueId.put(descriptor.getUniqueId(), descriptor);
    }

    private DisplayDescriptor getActiveDisplayLocked() {
        return activeInternalDisplayId != null ? displaysById.get(activeInternalDisplayId) : null;
    }

    private void notifyReprobeListeners(DisplaySwitchEvent event) {
        for (CapabilityReprobeListener listener : reprobeListeners) {
            try {
                listener.onCapabilityReprobeRequired(event);
            } catch (Throwable ignored) {
                // Isolate listener failures from coordinator state.
            }
        }
    }
}
