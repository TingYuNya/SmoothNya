package com.hzlock.coloros;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Regression baseline verifying that all v1.4.4 rate mappings, labels, and core
 * helper constants remain 100% intact during incremental platform expansion.
 */
public class LegacyBaselineRegressionTest {

    @Test
    public void rateIdToHzMappingPreserved() {
        assertEquals(0f, Prefs.getHzForRateId(Prefs.RATE_AUTO), 0.01f);
        assertEquals(60f, Prefs.getHzForRateId(Prefs.RATE_60), 0.01f);
        assertEquals(72f, Prefs.getHzForRateId(Prefs.RATE_72), 0.01f);
        assertEquals(90f, Prefs.getHzForRateId(Prefs.RATE_90), 0.01f);
        assertEquals(120f, Prefs.getHzForRateId(Prefs.RATE_120), 0.01f);
        assertEquals(144f, Prefs.getHzForRateId(Prefs.RATE_144), 0.01f);
        assertEquals(165f, Prefs.getHzForRateId(Prefs.RATE_165), 0.01f);
        assertEquals(185f, Prefs.getHzForRateId(Prefs.RATE_185), 0.01f);
    }

    @Test
    public void fractionalHzDetectionPreserved() {
        assertEquals(Prefs.RATE_60, Prefs.getRateIdForHz(59.94f));
        assertEquals(Prefs.RATE_90, Prefs.getRateIdForHz(90.0f));
        assertEquals(Prefs.RATE_120, Prefs.getRateIdForHz(119.88f));
        assertEquals(Prefs.RATE_120, Prefs.getRateIdForHz(120.00001f));
        assertEquals(Prefs.RATE_144, Prefs.getRateIdForHz(143.86f));
        assertEquals(Prefs.RATE_165, Prefs.getRateIdForHz(164.83f));
    }

    @Test
    public void highRefreshRateAndLabelsPreserved() {
        assertFalse(Prefs.isHighRefreshRate(Prefs.RATE_AUTO));
        assertFalse(Prefs.isHighRefreshRate(Prefs.RATE_60));
        assertTrue(Prefs.isHighRefreshRate(Prefs.RATE_90));
        assertTrue(Prefs.isHighRefreshRate(Prefs.RATE_120));
        assertTrue(Prefs.isHighRefreshRate(Prefs.RATE_144));
        assertEquals("系统自动", Prefs.rateLabel(Prefs.RATE_AUTO));
        assertEquals("120 Hz", Prefs.rateLabel(Prefs.RATE_120));
        assertEquals("跟随全局", Prefs.ruleBadgeLabel(Prefs.RULE_FOLLOW_GLOBAL));
        assertEquals("自适应", Prefs.ruleBadgeLabel(Prefs.RATE_AUTO));
    }

    @Test
    public void legacyLockPathDescriptionsPreserved() {
        assertEquals("140 级持久强锁", RefreshController.describeLockPath(RefreshController.PATH_PS140_NULL));
        assertEquals("140 级会话强锁", RefreshController.describeLockPath(RefreshController.PATH_PS140_TOKEN));
        assertEquals("70 级插帧直通", RefreshController.describeLockPath(RefreshController.PATH_MEMC70));
        assertEquals("Shizuku 系统级通道", RefreshController.describeLockPath(RefreshController.PATH_SHIZUKU_SIM));
    }
}
