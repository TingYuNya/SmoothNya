package com.hzlock.coloros.core.display;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link FoldableDisplayCoordinator}, {@link DisplayProfileKey},
 * {@link DisplayDescriptor}, {@link PerDisplayConfig}, and OPPO Find N6 ({@code PLP120}) baseline
 * isolation and metadata invariants.
 */
public class FoldableDisplayCoordinatorTest {

    // -------------------------------------------------------------------------
    // OPPO Find N6 (PLP120) Outer <-> Inner Isolation
    // -------------------------------------------------------------------------

    @Test
    public void findN6OuterAndInnerDisplayConfigsAreStrictlyIsolatedAndNeverLeak() {
        FoldableDisplayCoordinator.FindN6BaselineProfile baseline =
                FoldableDisplayCoordinator.createFindN6BaselineProfile();
        FoldableDisplayCoordinator coordinator = new FoldableDisplayCoordinator();

        List<FoldableDisplayCoordinator.DisplaySwitchEvent> reprobeEvents = new ArrayList<>();
        coordinator.addCapabilityReprobeListener(reprobeEvents::add);

        DisplayDescriptor outer = baseline.getOuterCoverDisplay();
        DisplayDescriptor inner = baseline.getInnerUnfoldedDisplay();
        DisplayProfileKey outerKey = baseline.getOuterCoverProfileKey();
        DisplayProfileKey innerKey = baseline.getInnerUnfoldedProfileKey();

        // Both panels share displayId=0 on Android foldables, yet keys MUST be distinct.
        assertEquals(0, outer.getDisplayId());
        assertEquals(0, inner.getDisplayId());
        assertNotEquals(outerKey, innerKey);

        // Configure outer cover (1140x2616) with custom aggressive settings.
        PerDisplayConfig outerCustomConfig = PerDisplayConfig.builder()
                .targetRefreshHz(90.0f)
                .refreshModeName("OPLUS_NORMAL_70")
                .resolutionScale(0.75f)
                .customDpi(420)
                .srPresetName("PERFORMANCE")
                .allowFrameGen(true)
                .build();
        coordinator.setConfig(outerKey, outerCustomConfig);

        // Activate outer cover display.
        FoldableDisplayCoordinator.DisplaySwitchEvent outerEvent =
                coordinator.onDisplayChanged(outer);
        assertEquals(FoldPosture.CLOSED_COVER, coordinator.getCurrentPosture());
        assertEquals(outerCustomConfig, outerEvent.getResolvedConfig());
        assertEquals(outerCustomConfig, coordinator.getActiveConfig());
        assertEquals(1140, coordinator.getActiveDisplay().getPhysicalWidth());
        assertEquals(2616, coordinator.getActiveDisplay().getPhysicalHeight());

        // Unfold to inner panel (2248x2480) BEFORE any inner config is set:
        // Outer config (90Hz, 0.75 scale, 420 DPI, PERFORMANCE, FG=true) MUST NOT leak!
        FoldableDisplayCoordinator.DisplaySwitchEvent unfoldEvent =
                coordinator.onPostureChanged(FoldPosture.OPENED_INNER, inner);

        assertTrue(unfoldEvent.isPanelSwitched());
        assertTrue(unfoldEvent.isReprobeRequired());
        assertFalse(unfoldEvent.isExplicitConfigFound());
        assertFalse(unfoldEvent.isPreviousDisplayConfigInherited());
        assertEquals(FoldPosture.OPENED_INNER, coordinator.getCurrentPosture());
        assertEquals(innerKey, coordinator.getActiveProfileKey());
        assertEquals(2248, coordinator.getActiveDisplay().getPhysicalWidth());
        assertEquals(2480, coordinator.getActiveDisplay().getPhysicalHeight());

        // Must resolve strictly to neutral systemDefault(), NOT outerCustomConfig!
        assertEquals(PerDisplayConfig.systemDefault(), unfoldEvent.getResolvedConfig());
        assertEquals(PerDisplayConfig.systemDefault(), coordinator.getActiveConfig());
        assertNotEquals(outerCustomConfig.getTargetRefreshHz(), unfoldEvent.getResolvedConfig().getTargetRefreshHz(), 0.01f);
        assertNotEquals(outerCustomConfig.getResolutionScale(), unfoldEvent.getResolvedConfig().getResolutionScale(), 0.01f);
        assertNotEquals(outerCustomConfig.getCustomDpi(), unfoldEvent.getResolvedConfig().getCustomDpi());

        // Now assign an independent inner config and verify round-trip switching.
        PerDisplayConfig innerCustomConfig = PerDisplayConfig.builder()
                .targetRefreshHz(120.0f)
                .refreshModeName("OPLUS_STRONG_140")
                .resolutionScale(0.90f)
                .customDpi(480)
                .srPresetName("QUALITY")
                .allowFrameGen(false)
                .build();
        coordinator.setConfig(innerKey, innerCustomConfig);

        // Fold back to outer cover -> restores outerCustomConfig untouched.
        FoldableDisplayCoordinator.DisplaySwitchEvent foldBackEvent =
                coordinator.onPostureChanged(FoldPosture.CLOSED_COVER, outer);
        assertTrue(foldBackEvent.isPanelSwitched());
        assertTrue(foldBackEvent.isExplicitConfigFound());
        assertEquals(outerCustomConfig, foldBackEvent.getResolvedConfig());
        assertEquals(outerCustomConfig, coordinator.getActiveConfig());

        // Unfold back to inner -> restores innerCustomConfig untouched.
        FoldableDisplayCoordinator.DisplaySwitchEvent unfoldAgainEvent =
                coordinator.onPostureChanged(FoldPosture.OPENED_INNER, inner);
        assertTrue(unfoldAgainEvent.isPanelSwitched());
        assertTrue(unfoldAgainEvent.isExplicitConfigFound());
        assertEquals(innerCustomConfig, unfoldAgainEvent.getResolvedConfig());
        assertEquals(innerCustomConfig, coordinator.getActiveConfig());

        // All 4 display/posture transitions triggered fresh capability re-probes.
        assertEquals(4, reprobeEvents.size());
    }

    // -------------------------------------------------------------------------
    // Rotation, Multi-Window & Half-Opened Re-Probe Triggers
    // -------------------------------------------------------------------------

    @Test
    public void rotationMultiWindowAndHalfOpenedPostureTriggerFreshCapabilityReprobe() {
        FoldableDisplayCoordinator.FindN6BaselineProfile baseline =
                FoldableDisplayCoordinator.createFindN6BaselineProfile();
        FoldableDisplayCoordinator coordinator = new FoldableDisplayCoordinator();
        List<FoldableDisplayCoordinator.DisplaySwitchEvent> events = new ArrayList<>();
        coordinator.addCapabilityReprobeListener(events::add);

        DisplayDescriptor inner = baseline.getInnerUnfoldedDisplay();
        PerDisplayConfig innerCfg = baseline.getInnerUnfoldedDefaultConfig();
        coordinator.setConfig(inner.getProfileKey(), innerCfg);
        coordinator.onDisplayChanged(inner);
        assertEquals(1, events.size());

        // Rotate 0 -> 1 (90 degrees) with swapped logical dimensions
        FoldableDisplayCoordinator.DisplaySwitchEvent rotEvent =
                coordinator.onConfigurationChanged(0, 2480, 2248, 1, false);
        assertEquals(FoldableDisplayCoordinator.TriggerReason.ROTATION_CHANGED, rotEvent.getTriggerReason());
        assertTrue(rotEvent.isReprobeRequired());
        assertEquals(1, coordinator.getActiveDisplay().getRotation());
        assertEquals(2480, coordinator.getActiveDisplay().getLogicalWidth());
        assertEquals(2248, coordinator.getActiveDisplay().getLogicalHeight());
        assertEquals(innerCfg, rotEvent.getResolvedConfig());
        assertEquals(2, events.size());

        // Enter multi-window split-screen
        FoldableDisplayCoordinator.DisplaySwitchEvent mwEvent =
                coordinator.onConfigurationChanged(0, 1240, 2248, 1, true);
        assertEquals(FoldableDisplayCoordinator.TriggerReason.MULTI_WINDOW_CHANGED, mwEvent.getTriggerReason());
        assertTrue(mwEvent.isReprobeRequired());
        assertTrue(coordinator.getActiveDisplay().isInMultiWindow());
        assertEquals(3, events.size());

        // Identical configuration repeated -> should NOT spam redundant re-probe listener
        FoldableDisplayCoordinator.DisplaySwitchEvent noopEvent =
                coordinator.onConfigurationChanged(0, 1240, 2248, 1, true);
        assertFalse(noopEvent.isReprobeRequired());
        assertEquals(3, events.size());

        // Half-opened tabletop posture gets its own isolated DisplayProfileKey
        FoldableDisplayCoordinator.DisplaySwitchEvent halfEvent =
                coordinator.onPostureChanged(FoldPosture.HALF_OPENED);
        assertEquals(FoldableDisplayCoordinator.TriggerReason.POSTURE_CHANGED, halfEvent.getTriggerReason());
        assertTrue(halfEvent.isPanelSwitched());
        assertEquals(FoldPosture.HALF_OPENED, coordinator.getCurrentPosture());
        assertEquals(PerDisplayConfig.systemDefault(), halfEvent.getResolvedConfig());
        assertEquals(4, events.size());
    }

    // -------------------------------------------------------------------------
    // External Monitor Isolation
    // -------------------------------------------------------------------------

    @Test
    public void externalMonitorHotPlugAndRemovalStayIsolatedFromInternalPanel() {
        FoldableDisplayCoordinator.FindN6BaselineProfile baseline =
                FoldableDisplayCoordinator.createFindN6BaselineProfile();
        FoldableDisplayCoordinator coordinator = new FoldableDisplayCoordinator();
        List<FoldableDisplayCoordinator.DisplaySwitchEvent> events = new ArrayList<>();
        coordinator.addCapabilityReprobeListener(events::add);

        // Active internal Find N6 inner panel with 120Hz + 0.85 scale + FrameGen enabled
        DisplayDescriptor inner = baseline.getInnerUnfoldedDisplay();
        PerDisplayConfig internalCfg = PerDisplayConfig.builder()
                .targetRefreshHz(120.0f)
                .refreshModeName("OPLUS_STRONG_140")
                .resolutionScale(0.85f)
                .customDpi(460)
                .srPresetName("BALANCED")
                .allowFrameGen(true)
                .build();
        coordinator.setConfig(inner.getProfileKey(), internalCfg);
        coordinator.onDisplayChanged(inner);

        // Hot-plug external 4K@60Hz USB-C / HDMI monitor
        DisplayDescriptor externalMonitor = DisplayDescriptor.builder()
                .displayId(2)
                .uniqueId("hdmi:external_4k_60")
                .name("External 4K Monitor")
                .physicalWidth(3840)
                .physicalHeight(2160)
                .activeModeId(101)
                .nominalHz(60.0f)
                .addSupportedMode(new DisplayDescriptor.ModeInfo(101, 3840, 2160, 60.0f))
                .foldPosture(FoldPosture.EXTERNAL_MONITOR)
                .isInternal(false)
                .build();

        FoldableDisplayCoordinator.DisplaySwitchEvent addEvent =
                coordinator.onExternalDisplayAdded(externalMonitor);
        assertEquals(FoldableDisplayCoordinator.TriggerReason.EXTERNAL_DISPLAY_ADDED, addEvent.getTriggerReason());
        assertTrue(addEvent.isReprobeRequired());
        assertFalse(addEvent.isPreviousDisplayConfigInherited());

        // External display MUST NOT inherit internal panel's 120Hz / 0.85 scale / FrameGen!
        assertEquals(PerDisplayConfig.systemDefault(), addEvent.getResolvedConfig());
        assertEquals(1, coordinator.getExternalDisplays().size());
        assertNotNull(coordinator.getDisplayById(2));
        assertNotNull(coordinator.getDisplayByUniqueId("hdmi:external_4k_60"));

        // Internal active panel, posture, and config remain untouched
        assertEquals(FoldPosture.OPENED_INNER, coordinator.getCurrentPosture());
        assertEquals(inner.getProfileKey(), coordinator.getActiveProfileKey());
        assertEquals(internalCfg, coordinator.getActiveConfig());

        // Configure external monitor independently and confirm internal panel unaffected
        PerDisplayConfig externalCfg = PerDisplayConfig.builder()
                .targetRefreshHz(60.0f)
                .refreshModeName("FIXED_60")
                .resolutionScale(1.0f)
                .srPresetName("QUALITY")
                .allowFrameGen(false)
                .build();
        coordinator.setConfig(externalMonitor.getProfileKey(), externalCfg);
        assertEquals(externalCfg, coordinator.getConfig(externalMonitor.getProfileKey()));
        assertEquals(internalCfg, coordinator.getActiveConfig());

        // Disconnect external monitor -> removed from active maps and re-probes internal panel
        FoldableDisplayCoordinator.DisplaySwitchEvent removeEvent =
                coordinator.onExternalDisplayRemoved(2);
        assertEquals(FoldableDisplayCoordinator.TriggerReason.EXTERNAL_DISPLAY_REMOVED, removeEvent.getTriggerReason());
        assertTrue(removeEvent.isReprobeRequired());
        assertTrue(coordinator.getExternalDisplays().isEmpty());
        assertNull(coordinator.getDisplayById(2));
        assertNull(coordinator.getDisplayByUniqueId("hdmi:external_4k_60"));
        assertEquals(internalCfg, removeEvent.getResolvedConfig());
        assertEquals(inner.getProfileKey(), removeEvent.getNewProfileKey());
    }

    // -------------------------------------------------------------------------
    // OPPO Find N6 Baseline Metadata, pending_reverify & norm70_null:ok Guard
    // -------------------------------------------------------------------------

    @Test
    public void findN6BaselineMetadataPreservesOplusPathMarksPendingReverifyAndRejectsUnverifiedNorm70() {
        FoldableDisplayCoordinator.FindN6BaselineProfile profile =
                FoldableDisplayCoordinator.createFindN6BaselineProfile();

        // Hardware / OS identity
        assertEquals("OPPO Find N6", profile.getDeviceName());
        assertEquals("PLP120", profile.getModel());
        assertEquals("ColorOS 17", profile.getRomVersion());
        assertEquals(37, profile.getApiLevel());

        // Distinct panel resolutions and fold postures
        DisplayDescriptor outer = profile.getOuterCoverDisplay();
        DisplayDescriptor inner = profile.getInnerUnfoldedDisplay();
        assertEquals(1140, outer.getPhysicalWidth());
        assertEquals(2616, outer.getPhysicalHeight());
        assertEquals(FoldPosture.CLOSED_COVER, outer.getFoldPosture());
        assertEquals(2248, inner.getPhysicalWidth());
        assertEquals(2480, inner.getPhysicalHeight());
        assertEquals(FoldPosture.OPENED_INNER, inner.getFoldPosture());
        assertNotEquals(profile.getOuterCoverProfileKey(), profile.getInnerUnfoldedProfileKey());

        // Preserved oplusscreenmode path & pending_reverify transaction IDs
        assertEquals("oplusscreenmode", profile.getBinderServiceName());
        assertEquals("com.oplus.screenmode.IOplusScreenMode", profile.getBinderDescriptor());
        assertEquals("pending_reverify", profile.getTransactionIdStatus());
        assertTrue(profile.isTransactionIdsPendingReverify());

        Map<String, Integer> txIds = profile.getDefaultTransactionIds();
        assertEquals(Integer.valueOf(4), txIds.get("requestRefreshRate"));
        assertEquals(Integer.valueOf(11), txIds.get("enterPSOnRate"));
        assertEquals(Integer.valueOf(13), txIds.get("requestRefreshRateWithToken"));
        assertEquals(Integer.valueOf(16), txIds.get("enterPSOnRateWithToken"));
        assertEquals(Integer.valueOf(18), txIds.get("keepHighRefreshRate"));
        assertEquals(Integer.valueOf(21), txIds.get("requestMemcRate"));
        assertEquals(Integer.valueOf(31), txIds.get("requestNearFlashWithToken"));

        // norm70_null:ok alone is NEVER sufficient proof of global lock
        assertFalse(profile.isNorm70NullOkSufficientProofOfGlobalLock());
        assertFalse(profile.isGlobalLockVerified("norm70_null:ok", false));
        assertFalse(profile.isGlobalLockVerified("ps140_null:ok", false));
        assertTrue(profile.isGlobalLockVerified("norm70_null:ok", true));
    }
}
