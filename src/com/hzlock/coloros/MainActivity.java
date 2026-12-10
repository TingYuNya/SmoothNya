package com.hzlock.coloros;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.resolution.ResolutionEngine;
import com.hzlock.coloros.core.resolution.ResolutionPlan;
import com.hzlock.coloros.core.resolution.ResolutionRequest;
import com.hzlock.coloros.core.resolution.WmConfirmSession;
import com.hzlock.coloros.core.superres.MediaProjectionCaptureController;
import com.hzlock.coloros.core.superres.SrAlgorithm;
import com.hzlock.coloros.core.superres.SrConfig;
import com.hzlock.coloros.core.superres.SrPresentationMode;
import com.hzlock.coloros.core.superres.SrQualityPreset;
import com.hzlock.coloros.core.superres.SrTelemetry;
import com.hzlock.coloros.ui.DeviceCompatActivity;
import com.hzlock.coloros.ui.FpsOverlayService;
import com.hzlock.coloros.ui.HyperUiKit;
import com.hzlock.coloros.ui.MediaProjectionCaptureService;
import com.hzlock.coloros.ui.PlatformRuntime;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String GITHUB_REPO_URL = "https://github.com/TingYuNya/SmoothNya";
    private static final String AUTHOR_NAME = "TingYuNya";
    private static final int REQ_MEDIA_PROJECTION = 2201;

    // 3-Tab Floating Capsule Bottom Navigation
    private static final String STATE_ACTIVE_TAB = "smoothnya_active_tab";
    private static final int TAB_REFRESH = 0;
    private static final int TAB_ENHANCE = 1;
    private static final int TAB_SETTINGS = 2;
    private static final int TAB_COUNT = 3;

    // Mode grid column styles: 1-col (narrow split), 2-col (phone/cover), 4-col (unfolded/tablet)
    private static final int GRID_COLS_1 = 1;
    private static final int GRID_COLS_2 = 2;
    private static final int GRID_COLS_4 = 4;

    private static final int[] SCALE_OPTIONS = new int[]{100, 85, 75, 60};
    private static final SrAlgorithm[] SIMPLE_SR_ALGS = new SrAlgorithm[]{
            SrAlgorithm.AMD_FSR1,
            SrAlgorithm.AMD_CAS,
            SrAlgorithm.ANIME4K
    };
    private static final SrQualityPreset[] SIMPLE_SR_PRESETS = new SrQualityPreset[]{
            SrQualityPreset.QUALITY,
            SrQualityPreset.BALANCED,
            SrQualityPreset.PERFORMANCE
    };

    private DisplayManager displayManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    // Root FrameLayout (content column + subtle bottom fade scrim + floating capsule nav)
    private FrameLayout rootView;
    private LinearLayout mainColumn;
    private LinearLayout topBarWrap;
    private LinearLayout topBar;
    private ScrollView scrollView;
    private LinearLayout contentContainer;
    private LinearLayout pageHeaderBlock;
    private LinearLayout tabBodyHost;
    private View bottomScrim;

    // Floating Capsule Bottom Navigation Bar
    private LinearLayout floatingNavCapsule;
    private final LinearLayout[] navTabItems = new LinearLayout[TAB_COUNT];
    private final ImageView[] navTabIcons = new ImageView[TAB_COUNT];
    private final TextView[] navTabLabels = new TextView[TAB_COUNT];
    private int activeTab = TAB_REFRESH;
    private int mountedTab = -1;

    // Tab section containers
    private LinearLayout secRefreshTab;
    private LinearLayout secEnhanceTab;
    private LinearLayout secSettingsTab;

    // Tab 0 (Refresh) controls
    private LinearLayout heroCard;
    private LinearLayout heroTop;
    private LinearLayout hzGroup;
    private View heroTopSpacer;
    private TextView tvTopBarTitle;
    private TextView tvTopBarHz;
    private TextView tvLargeTitle;
    private TextView tvSub;
    private TextView tvLiveHz;
    private TextView tvUnit;
    private TextView tvStatusPill;
    private TextView tvDisplaySummary;
    private TextView tvPowerSaveBanner;
    private TextView tvFeedback;
    private TextView tvAppRulesHint;
    private LinearLayout modeGridContainer;

    private int[] rateIds = new int[0];
    private LinearLayout[] rateCards = new LinearLayout[0];
    private TextView[] rateTitleViews = new TextView[0];
    private TextView[] rateDescViews = new TextView[0];
    private FrameLayout[] rateCheckBadges = new FrameLayout[0];
    private ImageView[] rateCheckIcons = new ImageView[0];

    private HyperSwitch swStrongLock;
    private HyperSwitch swDisableAdfr;
    private HyperSwitch swPowerSaveDisable;

    // Tab 1 (Enhance) controls
    private HyperSwitch swFpsOverlay;
    private TextView tvSrStatePill;
    private TextView tvSrDesc;
    private TextView tvSharpnessVal;
    private TextView btnSrToggle;
    private final Map<SrAlgorithm, TextView> srAlgChips = new EnumMap<>(SrAlgorithm.class);
    private final Map<SrQualityPreset, TextView> srPresetChips = new EnumMap<>(SrQualityPreset.class);
    private SrAlgorithm selectedSrAlg = SrAlgorithm.AMD_FSR1;
    private SrQualityPreset selectedSrPreset = SrQualityPreset.QUALITY;
    private float selectedSharpness = 0.55f;

    private final TextView[] scaleChips = new TextView[SCALE_OPTIONS.length];
    private int selectedScalePct = 100;
    private TextView tvScalePreview;
    private EditText etGamePackage;
    private AlertDialog activeWmDialog;
    private WmConfirmSession activeWmSession;

    // Tab 2 (Settings) controls
    private TextView tvAuthModeBanner;
    private TextView tvShizukuHint;
    private TextView tvSecureGrantHint;
    private HyperSwitch swRootAuth;
    private HyperSwitch swTileCycle;
    private HyperSwitch swBootRestore;

    // Xiaomi HyperOS 2 / Flagship Clean Palette
    private boolean darkMode;
    private int colorBg;
    private int colorCard;
    private int colorCapsuleBg;
    private int colorCapsuleStroke;
    private int colorSubTile;
    private int colorSubTileActive;
    private int colorTextPrimary;
    private int colorTextSecondary;
    private int colorSectionHeader;
    private int colorAccent;
    private int colorAccentSoft;
    private int colorPillInactive;
    private int colorDivider;
    private int colorRipple;
    private int colorRingStroke;
    private int colorAmberBg;
    private int colorAmberText;
    private int colorInfoBg;
    private int colorInfoText;
    private int colorGreen;
    private int colorGreenSoft;
    private int colorRed;
    private int colorRedSoft;

    private boolean powerReceiversRegistered = false;
    private boolean initialEntrancePlayed = false;
    private int lastAppliedWidthPx = -1;
    private float lastDensity = 0f;
    private float lastFontScale = 0f;
    private int insetTopPx = 0;
    private int insetBottomPx = 0;
    private int insetLeftPx = 0;
    private int insetRightPx = 0;
    private int desiredModeCols = GRID_COLS_2;
    private int builtModeCols = 0;
    private boolean lastStackHeroPill = false;
    private int lastDisplayedHz = -1;
    private int lastSelectedRateId = -999;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateLiveDisplayReadout();
            handler.postDelayed(this, 450);
        }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            runOnUiThread(MainActivity.this::onDisplayEnvironmentChanged);
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            runOnUiThread(MainActivity.this::onDisplayEnvironmentChanged);
        }

        @Override
        public void onDisplayChanged(int displayId) {
            runOnUiThread(MainActivity.this::onDisplayEnvironmentChanged);
        }
    };

    private final BroadcastReceiver powerSaveReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onPowerSaveSystemChanged();
        }
    };

    private final ContentObserver powerSaveObserver = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            onPowerSaveSystemChanged();
        }
    };

    private final ShizukuBridge.Listener shizukuListener = () -> {
        updateAuthSectionStatus();
        if (ShizukuBridge.isPermissionGranted()
                && RefreshController.hasVrrService()
                && RefreshController.resolveEffectiveTargetRateId(MainActivity.this) != Prefs.RATE_AUTO
                && Prefs.isDisableAdfr(MainActivity.this)
                && !RefreshController.isPausedByPowerSave(MainActivity.this)
                && RefreshController.getCurrentAdfrFactoryMode(MainActivity.this) != 1) {
            applyAndRefreshUi();
        } else {
            updateLiveDisplayReadout();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            int savedTab = savedInstanceState.getInt(STATE_ACTIVE_TAB, TAB_REFRESH);
            if (savedTab >= 0 && savedTab < TAB_COUNT) {
                activeTab = savedTab;
            }
        }
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        PowerSaveWatcherJobService.syncSchedule(this);
        syncSrSelectionsFromRuntime();
        mountUi(true);
        ShizukuBridge.addListener(shizukuListener);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_ACTIVE_TAB, activeTab);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (activeTab != TAB_REFRESH) {
            selectTab(TAB_REFRESH, true);
            return;
        }
        super.onBackPressed();
    }

    private void syncSrSelectionsFromRuntime() {
        try {
            SrConfig cfg = PlatformRuntime.getInstance(this).getDesiredSrConfig();
            if (cfg != null) {
                SrAlgorithm alg = cfg.getAlgorithm();
                if (alg == SrAlgorithm.AMD_CAS || alg == SrAlgorithm.ANIME4K || alg == SrAlgorithm.AMD_FSR1) {
                    selectedSrAlg = alg;
                }
                SrQualityPreset qp = cfg.getPreset();
                if (qp == SrQualityPreset.QUALITY || qp == SrQualityPreset.BALANCED || qp == SrQualityPreset.PERFORMANCE) {
                    selectedSrPreset = qp;
                }
                selectedSharpness = Math.max(0f, Math.min(1f, cfg.getSharpness()));
            }
        } catch (Throwable ignored) {}
    }

    private void mountUi(boolean playEntrance) {
        lastDensity = getResources().getDisplayMetrics().density;
        lastFontScale = getResources().getConfiguration().fontScale;
        mountedTab = -1;
        lastAppliedWidthPx = -1;
        lastSelectedRateId = -999;
        lastDisplayedHz = -1;
        int initW = getResources().getDisplayMetrics().widthPixels;
        desiredModeCols = resolveModeColsForWidthDp(initW / Math.max(0.5f, lastDensity));
        builtModeCols = 0;
        lastStackHeroPill = false;

        initPalette();
        configureSystemBars();
        setContentView(buildUi());
        applySystemBarAppearance();
        if (rootView != null) {
            rootView.post(this::applySystemBarAppearance);
            rootView.requestApplyInsets();
        }
        rebuildRateGridIfNeeded(true);
        syncControlsFromPrefs();
        updateAppRulesRowStatus();
        updateEnhanceSectionStatus();
        updateAuthSectionStatus();
        updateLiveDisplayReadout();

        updateTabHeaderAndCapsuleStyles(false);
        mountActiveTabBody();
        applyResponsiveLayout(initW, false);

        if (playEntrance && !initialEntrancePlayed) {
            initialEntrancePlayed = true;
            MotionKit.animateInitialEntrance(new View[]{pageHeaderBlock, tabBodyHost}, this);
        }
    }

    @Override
    protected void onDestroy() {
        dismissWmDialogQuietly();
        bgExec.shutdownNow();
        ShizukuBridge.removeListener(shizukuListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applySystemBarAppearance();
        if (displayManager != null) {
            displayManager.registerDisplayListener(displayListener, handler);
        }
        registerPowerSaveWatchers();
        PowerSaveWatcherJobService.syncSchedule(this);
        rebuildRateGridIfNeeded(false);
        syncControlsFromPrefs();
        updateAppRulesRowStatus();
        updateEnhanceSectionStatus();
        updateAuthSectionStatus();
        updateLiveDisplayReadout();
        if (rootView != null && rootView.getWidth() > 0) {
            applyResponsiveLayout(rootView.getWidth(), false);
        }
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
        }
        unregisterPowerSaveWatchers();
    }

    @Override
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode, Configuration newConfig) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        if (rootView != null) {
            rootView.post(() -> {
                if (rootView != null && rootView.getWidth() > 0) {
                    applyResponsiveLayout(rootView.getWidth(), true);
                }
                updateLiveDisplayReadout();
            });
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean nowDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float nowDensity = getResources().getDisplayMetrics().density;
        float nowFontScale = newConfig.fontScale;
        boolean densityChanged = Math.abs(nowDensity - lastDensity) > 0.01f;
        boolean fontChanged = Math.abs(nowFontScale - lastFontScale) > 0.01f;

        if (nowDark != darkMode || densityChanged || fontChanged) {
            mountUi(false);
            if (rootView != null) {
                rootView.post(() -> {
                    if (rootView != null && rootView.getWidth() > 0) {
                        applyResponsiveLayout(rootView.getWidth(), true);
                    }
                });
            }
        } else {
            rebuildRateGridIfNeeded(false);
            if (rootView != null) {
                rootView.post(() -> {
                    if (rootView != null) {
                        int w = rootView.getWidth() > 0
                                ? rootView.getWidth()
                                : getResources().getDisplayMetrics().widthPixels;
                        applyResponsiveLayout(w, true);
                    }
                });
            }
            updateLiveDisplayReadout();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                MediaProjectionCaptureService.attachProjectionResult(this, resultCode, data);
                Toast.makeText(this, "已开启画面超分增强", Toast.LENGTH_SHORT).show();
            } else {
                MediaProjectionCaptureService.stopService(this);
                PlatformRuntime.getInstance(this).stopCaptureAndEnhancementPipelines();
                Toast.makeText(this, "已取消屏幕捕获授权", Toast.LENGTH_SHORT).show();
            }
            updateEnhanceSectionStatus();
        }
    }

    private void onDisplayEnvironmentChanged() {
        rebuildRateGridIfNeeded(false);
        updateScalePreview();
        if (rootView != null && rootView.getWidth() > 0) {
            applyResponsiveLayout(rootView.getWidth(), true);
        }
        updateLiveDisplayReadout();
    }

    private void registerPowerSaveWatchers() {
        if (powerReceiversRegistered) return;
        try {
            IntentFilter filter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(powerSaveReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(powerSaveReceiver, filter);
            }
            getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(PowerSaveWatcherJobService.KEY_LOW_POWER),
                    false, powerSaveObserver);
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(PowerSaveWatcherJobService.KEY_SUPER_POWER_SAVE),
                    false, powerSaveObserver);
            getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(PowerSaveWatcherJobService.KEY_OPLUS_POWER_SAVE),
                    false, powerSaveObserver);
            powerReceiversRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void unregisterPowerSaveWatchers() {
        if (!powerReceiversRegistered) return;
        try {
            unregisterReceiver(powerSaveReceiver);
        } catch (Throwable ignored) {}
        try {
            getContentResolver().unregisterContentObserver(powerSaveObserver);
        } catch (Throwable ignored) {}
        powerReceiversRegistered = false;
    }

    private void onPowerSaveSystemChanged() {
        if (Prefs.isDisableOnPowerSave(this)
                && RefreshController.resolveEffectiveTargetRateId(this) != Prefs.RATE_AUTO) {
            applyAndRefreshUi();
        } else {
            updateLiveDisplayReadout();
        }
    }

    private void initPalette() {
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        darkMode = (uiMode == Configuration.UI_MODE_NIGHT_YES);
        if (darkMode) {
            colorBg = 0xFF000000;
            colorCard = 0xFF1A1A1C;
            colorCapsuleBg = 0xFA1F2025;
            colorCapsuleStroke = 0x30FFFFFF;
            colorSubTile = 0xFF242428;
            colorSubTileActive = 0xFF142640;
            colorTextPrimary = 0xFFF2F2F2;
            colorTextSecondary = 0xFF8E8E93;
            colorSectionHeader = 0xFF8E8E93;
            colorAccent = 0xFF3B86FF;
            colorAccentSoft = 0x2B3B86FF;
            colorPillInactive = 0xFF26262A;
            colorDivider = 0xFF2A2A2E;
            colorRipple = 0x1AFFFFFF;
            colorRingStroke = 0xFF4C4C52;
            colorAmberBg = 0xFF2E2212;
            colorAmberText = 0xFFFBBF24;
            colorInfoBg = 0xFF182232;
            colorInfoText = 0xFF93C5FD;
            colorGreen = 0xFF34D399;
            colorGreenSoft = 0x2634D399;
            colorRed = 0xFFF87171;
            colorRedSoft = 0x26F87171;
        } else {
            colorBg = 0xFFF6F7F9;
            colorCard = 0xFFFFFFFF;
            colorCapsuleBg = 0xFDFFFFFF;
            colorCapsuleStroke = 0x1A000000;
            colorSubTile = 0xFFF4F5F8;
            colorSubTileActive = 0xFFEBF3FF;
            colorTextPrimary = 0xFF18191C;
            colorTextSecondary = 0xFF767A82;
            colorSectionHeader = 0xFF7A7E86;
            colorAccent = 0xFF3482FF;
            colorAccentSoft = 0x1C3482FF;
            colorPillInactive = 0xFFF0F2F5;
            colorDivider = 0xFFECEEF2;
            colorRipple = 0x12000000;
            colorRingStroke = 0xFFCFD3DC;
            colorAmberBg = 0xFFFFF4E5;
            colorAmberText = 0xFFB45309;
            colorInfoBg = 0xFFEFF6FF;
            colorInfoText = 0xFF2563EB;
            colorGreen = 0xFF059669;
            colorGreenSoft = 0x1A059669;
            colorRed = 0xFFDC2626;
            colorRedSoft = 0x1ADC2626;
        }
    }

    @SuppressWarnings("deprecation")
    private void configureSystemBars() {
        Window window = getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                decor.setSystemUiVisibility(flags);
            }
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        }
        try {
            if (Build.VERSION.SDK_INT >= 29 && Build.VERSION.SDK_INT < 35) {
                window.setStatusBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.setNavigationBarContrastEnforced(false);
            }
        } catch (Throwable ignored) {}
        applySystemBarAppearance();
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarAppearance() {
        Window window = getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = null;
            try {
                controller = window.getInsetsController();
            } catch (Throwable ignored) {}
            if (controller == null) {
                View decor = window.getDecorView();
                if (decor != null) {
                    try {
                        controller = decor.getWindowInsetsController();
                    } catch (Throwable ignored) {}
                }
            }
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(darkMode ? 0 : mask, mask);
            }
        } else {
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                if (!darkMode) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private float dpf(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private GradientDrawable roundBg(int fillColor, int radiusDp, float strokeWidthDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dpf(radiusDp));
        if (strokeWidthDp > 0f) {
            d.setStroke(Math.max(1, Math.round(dpf(strokeWidthDp))), strokeColor);
        }
        return d;
    }

    private Drawable hyperRowRipple(boolean topRound, boolean bottomRound) {
        float r = dpf(20);
        float[] radii = new float[]{
                topRound ? r : 0, topRound ? r : 0,
                topRound ? r : 0, topRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0
        };
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radii);
        return new RippleDrawable(ColorStateList.valueOf(colorRipple), null, mask);
    }

    @SuppressWarnings("deprecation")
    private Display getActiveDisplaySafe() {
        Display d = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                d = getDisplay();
            } catch (Throwable ignored) {}
        }
        if (d == null && displayManager != null) {
            try {
                d = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
            } catch (Throwable ignored) {}
        }
        if (d == null) {
            try {
                if (getWindowManager() != null) {
                    d = getWindowManager().getDefaultDisplay();
                }
            } catch (Throwable ignored) {}
        }
        return d;
    }

    // =========================================================================
    // UI Construction (Root FrameLayout + Scrollable Content + Floating Capsule)
    // =========================================================================

    private View buildUi() {
        rootView = new FrameLayout(this);
        rootView.setBackgroundColor(colorBg);

        // Layer 1: Main vertical content column
        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setBackgroundColor(colorBg);
        rootView.addView(mainColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Pinned Top Bar (title fades in smoothly on scroll; live Hz badge visible on Tabs 1 & 2)
        topBarWrap = new LinearLayout(this);
        topBarWrap.setOrientation(LinearLayout.VERTICAL);
        topBarWrap.setBackgroundColor(colorBg);

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(20), dp(4), dp(20), dp(4));
        topBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        tvTopBarTitle = new TextView(this);
        tvTopBarTitle.setText("丝滑喵");
        tvTopBarTitle.setTextSize(17);
        tvTopBarTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTopBarTitle.setTextColor(colorTextPrimary);
        tvTopBarTitle.setAlpha(0f);
        tvTopBarTitle.setTranslationY(dpf(6));
        topBar.addView(tvTopBarTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvTopBarHz = new TextView(this);
        tvTopBarHz.setText("-- Hz");
        tvTopBarHz.setTextSize(12);
        tvTopBarHz.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTopBarHz.setFontFeatureSettings("tnum");
        tvTopBarHz.setTextColor(colorAccent);
        tvTopBarHz.setPadding(dp(11), dp(5), dp(11), dp(5));
        tvTopBarHz.setBackground(roundBg(colorAccentSoft, 14, 0, 0));
        tvTopBarHz.setAlpha(0f);
        tvTopBarHz.setTranslationY(dpf(6));
        topBar.addView(tvTopBarHz);

        topBarWrap.addView(topBar);
        mainColumn.addView(topBarWrap);

        // Scrollable Body (glides smoothly behind the floating capsule)
        scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(colorBg);
        scrollView.setFillViewport(true);
        scrollView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scrollView.setVerticalScrollBarEnabled(false);
        mainColumn.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setLayoutParams(new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentContainer.setPadding(dp(16), dp(2), dp(16), dp(96));

        // Page Header
        pageHeaderBlock = new LinearLayout(this);
        pageHeaderBlock.setOrientation(LinearLayout.VERTICAL);

        tvLargeTitle = new TextView(this);
        tvLargeTitle.setText("丝滑喵");
        tvLargeTitle.setTextSize(30);
        tvLargeTitle.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tvLargeTitle.setLetterSpacing(-0.01f);
        tvLargeTitle.setTextColor(colorTextPrimary);
        LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltLp.leftMargin = dp(4);
        ltLp.bottomMargin = dp(3);
        pageHeaderBlock.addView(tvLargeTitle, ltLp);

        tvSub = new TextView(this);
        tvSub.setText(DeviceProfile.getDeviceDisplayName() + " · " + DeviceProfile.getRomLabel());
        tvSub.setTextSize(13);
        tvSub.setMaxLines(1);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        tvSub.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.leftMargin = dp(4);
        subLp.bottomMargin = dp(14);
        pageHeaderBlock.addView(tvSub, subLp);
        contentContainer.addView(pageHeaderBlock);

        // Single harmonious centered body host (works seamlessly on phones, unfolded foldables & tablets!)
        tabBodyHost = new LinearLayout(this);
        tabBodyHost.setOrientation(LinearLayout.VERTICAL);
        contentContainer.addView(tabBodyHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildRefreshTab();
        buildEnhanceTab();
        buildSettingsTab();

        scrollView.addView(contentContainer);

        // Layer 2: Soft bottom fade scrim behind the floating capsule
        bottomScrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, (colorBg & 0x00FFFFFF) | 0xCC000000, colorBg});
        bottomScrim.setBackground(scrimBg);
        bottomScrim.setClickable(false);
        bottomScrim.setFocusable(false);
        rootView.addView(bottomScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(94), Gravity.BOTTOM));

        // Layer 3: Floating Capsule Bottom Navigation Bar (3 Tabs)
        buildFloatingNavCapsule();
        FrameLayout.LayoutParams capLp = new FrameLayout.LayoutParams(
                dp(282), dp(60), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        capLp.bottomMargin = dp(14);
        rootView.addView(floatingNavCapsule, capLp);

        // Edge-to-edge Window Insets
        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets safe = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetTopPx = safe.top;
                insetBottomPx = safe.bottom;
                insetLeftPx = safe.left;
                insetRightPx = safe.right;
            } else {
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                @SuppressWarnings("deprecation")
                int left = insets.getSystemWindowInsetLeft();
                @SuppressWarnings("deprecation")
                int right = insets.getSystemWindowInsetRight();
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    top = Math.max(top, cutout.getSafeInsetTop());
                    bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    left = Math.max(left, cutout.getSafeInsetLeft());
                    right = Math.max(right, cutout.getSafeInsetRight());
                }
                insetTopPx = top;
                insetBottomPx = bottom;
                insetLeftPx = left;
                insetRightPx = right;
            }
            topBarWrap.setPadding(0, insetTopPx, 0, 0);
            int w = rootView.getWidth() > 0
                    ? rootView.getWidth()
                    : getResources().getDisplayMetrics().widthPixels;
            applyResponsiveLayout(w, false);
            return insets;
        });

        // Live Resize Listener (Cover <-> Unfolded Inner Screen, Split-Screen, Rotation)
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left;
            int oldW = oldRight - oldLeft;
            if (newW > 0 && newW != lastAppliedWidthPx) {
                boolean animate = (oldW > 0 && Math.abs(newW - oldW) > dp(40));
                rootView.post(() -> applyResponsiveLayout(newW, animate));
            }
        });

        scrollView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) ->
                updateTopBarScrollAlpha(scrollY));

        return rootView;
    }

    private void buildFloatingNavCapsule() {
        floatingNavCapsule = new LinearLayout(this);
        floatingNavCapsule.setOrientation(LinearLayout.HORIZONTAL);
        floatingNavCapsule.setGravity(Gravity.CENTER_VERTICAL);
        floatingNavCapsule.setPadding(dp(6), dp(5), dp(6), dp(5));
        floatingNavCapsule.setBackground(roundBg(colorCapsuleBg, 30, 0.9f, colorCapsuleStroke));
        floatingNavCapsule.setElevation(dpf(12));
        floatingNavCapsule.setClipToOutline(true);
        if (Build.VERSION.SDK_INT >= 28) {
            floatingNavCapsule.setOutlineAmbientShadowColor(darkMode ? 0x66000000 : 0x26000000);
            floatingNavCapsule.setOutlineSpotShadowColor(darkMode ? 0x88000000 : 0x30000000);
        }

        final String[] labels = new String[]{"刷新率", "增强", "设置"};
        final int[] icons = new int[]{
                R.drawable.ic_nav_refresh,
                R.drawable.ic_nav_studio,
                R.drawable.ic_nav_settings
        };

        for (int i = 0; i < TAB_COUNT; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(labels[i]);

            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            item.addView(iv, new LinearLayout.LayoutParams(dp(19), dp(19)));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(10.5f);
            tv.setSingleLine(true);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = dp(2);
            item.addView(tv, tvLp);

            MotionKit.attachPressFeedback(item, 0.92f);
            item.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                selectTab(tabIdx, true);
            });

            navTabItems[i] = item;
            navTabIcons[i] = iv;
            navTabLabels[i] = tv;

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) {
                itemLp.leftMargin = dp(3);
            }
            floatingNavCapsule.addView(item, itemLp);
        }
    }

    private void selectTab(int tabIndex, boolean animate) {
        if (tabIndex < 0 || tabIndex >= TAB_COUNT) return;
        if (tabIndex == activeTab) {
            if (scrollView != null && scrollView.getScrollY() > 0) {
                scrollView.smoothScrollTo(0, 0);
            }
            return;
        }
        activeTab = tabIndex;
        updateTabHeaderAndCapsuleStyles(animate);
        mountActiveTabBody();
        if (scrollView != null) {
            scrollView.scrollTo(0, 0);
        }
        updateTopBarScrollAlpha(0);
        updateEnhanceSectionStatus();
        updateAuthSectionStatus();
        updateLiveDisplayReadout();

        if (animate && tabBodyHost != null) {
            tabBodyHost.animate().cancel();
            if (MotionKit.isReducedMotion(this)) {
                tabBodyHost.setAlpha(0.75f);
                tabBodyHost.setTranslationY(0f);
                tabBodyHost.animate().alpha(1f).setDuration(110).start();
            } else {
                tabBodyHost.setAlpha(0f);
                tabBodyHost.setTranslationY(dpf(6));
                tabBodyHost.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(170)
                        .setInterpolator(MotionKit.EXPO_OUT)
                        .start();
            }
        }
    }

    private void mountActiveTabBody() {
        if (tabBodyHost == null || mountedTab == activeTab) return;
        mountedTab = activeTab;
        tabBodyHost.removeAllViews();
        switch (activeTab) {
            case TAB_ENHANCE:
                tabBodyHost.addView(secEnhanceTab);
                break;
            case TAB_SETTINGS:
                tabBodyHost.addView(secSettingsTab);
                break;
            case TAB_REFRESH:
            default:
                tabBodyHost.addView(secRefreshTab);
                break;
        }
    }

    private void updateTabHeaderAndCapsuleStyles(boolean animatePop) {
        if (tvLargeTitle != null && tvTopBarTitle != null && tvSub != null) {
            switch (activeTab) {
                case TAB_ENHANCE:
                    tvLargeTitle.setText("显示增强");
                    tvTopBarTitle.setText("显示增强");
                    tvSub.setText("实时帧率浮窗 · FSR 1.0 超分 · 分辨率缩放");
                    break;
                case TAB_SETTINGS:
                    tvLargeTitle.setText("设置");
                    tvTopBarTitle.setText("设置");
                    tvSub.setText("授权模式 · 快捷磁贴 · 设备与恢复");
                    break;
                case TAB_REFRESH:
                default:
                    tvLargeTitle.setText("丝滑喵");
                    tvTopBarTitle.setText("丝滑喵");
                    tvSub.setText(DeviceProfile.getDeviceDisplayName() + " · " + DeviceProfile.getRomLabel());
                    break;
            }
        }

        for (int i = 0; i < TAB_COUNT; i++) {
            boolean selected = (i == activeTab);
            if (navTabItems[i] != null) {
                navTabItems[i].setBackground(selected
                        ? roundBg(colorAccentSoft, 25, 0f, 0)
                        : null);
                if (selected && animatePop) {
                    MotionKit.animatePop(navTabItems[i]);
                }
            }
            if (navTabIcons[i] != null) {
                navTabIcons[i].setImageTintList(ColorStateList.valueOf(
                        selected ? colorAccent : colorTextSecondary));
            }
            if (navTabLabels[i] != null) {
                navTabLabels[i].setTextColor(selected ? colorAccent : colorTextSecondary);
                navTabLabels[i].setTypeface(Typeface.create(
                        selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            }
        }
    }

    private void updateTopBarScrollAlpha(int scrollY) {
        if (tvTopBarTitle == null || tvTopBarHz == null) return;
        float t = Math.max(0f, Math.min(1f, (scrollY - dpf(14)) / dpf(40)));
        tvTopBarTitle.setAlpha(t);
        tvTopBarTitle.setTranslationY((1f - t) * dpf(6));
        if (activeTab == TAB_REFRESH) {
            float h = Math.max(0f, Math.min(1f, (scrollY - dpf(84)) / dpf(50)));
            tvTopBarHz.setAlpha(h);
            tvTopBarHz.setTranslationY((1f - h) * dpf(6));
        } else {
            tvTopBarHz.setAlpha(1f);
            tvTopBarHz.setTranslationY(0f);
        }
    }

    // =========================================================================
    // Tab 0: Refresh Rate (Clean, Beginner-Friendly, Zero Jargon)
    // =========================================================================

    private void buildRefreshTab() {
        secRefreshTab = new LinearLayout(this);
        secRefreshTab.setOrientation(LinearLayout.VERTICAL);

        // Hero Card: Big Live Hz + Right Status Pill + 1-line clean screen summary
        heroCard = createHyperCard();
        heroCard.setPadding(dp(20), dp(18), dp(20), dp(16));

        heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);

        hzGroup = new LinearLayout(this);
        hzGroup.setOrientation(LinearLayout.HORIZONTAL);
        hzGroup.setGravity(Gravity.BOTTOM);

        tvLiveHz = new TextView(this);
        tvLiveHz.setText("--");
        tvLiveHz.setTextSize(46);
        tvLiveHz.setSingleLine(true);
        tvLiveHz.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvLiveHz.setFontFeatureSettings("tnum");
        tvLiveHz.setTextColor(colorTextPrimary);
        hzGroup.addView(tvLiveHz);

        tvUnit = new TextView(this);
        tvUnit.setText(" Hz");
        tvUnit.setTextSize(16);
        tvUnit.setSingleLine(true);
        tvUnit.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uLp.bottomMargin = dp(6);
        hzGroup.addView(tvUnit, uLp);

        heroTop.addView(hzGroup);

        heroTopSpacer = new View(this);
        heroTop.addView(heroTopSpacer, new LinearLayout.LayoutParams(dp(8), 1, 1f));

        tvStatusPill = new TextView(this);
        tvStatusPill.setText("系统自动");
        tvStatusPill.setTextSize(12.5f);
        tvStatusPill.setSingleLine(true);
        tvStatusPill.setEllipsize(TextUtils.TruncateAt.END);
        tvStatusPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvStatusPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        heroTop.addView(tvStatusPill);

        heroCard.addView(heroTop);

        tvDisplaySummary = new TextView(this);
        tvDisplaySummary.setText("--");
        tvDisplaySummary.setTextSize(12.5f);
        tvDisplaySummary.setSingleLine(true);
        tvDisplaySummary.setEllipsize(TextUtils.TruncateAt.END);
        tvDisplaySummary.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsLp.topMargin = dp(8);
        heroCard.addView(tvDisplaySummary, dsLp);

        tvPowerSaveBanner = new TextView(this);
        tvPowerSaveBanner.setTextSize(12.5f);
        tvPowerSaveBanner.setTextColor(colorAmberText);
        tvPowerSaveBanner.setBackground(roundBg(colorAmberBg, 12, 0, 0));
        tvPowerSaveBanner.setPadding(dp(12), dp(9), dp(12), dp(9));
        tvPowerSaveBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams psbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psbLp.topMargin = dp(12);
        heroCard.addView(tvPowerSaveBanner, psbLp);

        secRefreshTab.addView(heroCard, cardMargin(0, 14));

        // Refresh Rate Mode Selector Card (4-across on unfolded/wide screens, 2x2 on phones!)
        secRefreshTab.addView(createSectionHeader("刷新率档位"));
        LinearLayout modeCard = createHyperCard();
        modeCard.setPadding(dp(12), dp(12), dp(12), dp(12));

        modeGridContainer = new LinearLayout(this);
        modeGridContainer.setOrientation(LinearLayout.VERTICAL);
        modeCard.addView(modeGridContainer);

        tvFeedback = new TextView(this);
        tvFeedback.setTextSize(12);
        tvFeedback.setTextColor(colorTextSecondary);
        tvFeedback.setPadding(dp(4), dp(10), dp(4), dp(2));
        modeCard.addView(tvFeedback);

        secRefreshTab.addView(modeCard, cardMargin(0, 14));

        // Practical Strategy Card (4 clean, plain-language options)
        secRefreshTab.addView(createSectionHeader("锁帧选项"));
        LinearLayout strategyCard = createHyperCard();
        boolean hasVrr = RefreshController.hasVrrService();

        swStrongLock = new HyperSwitch(this);
        swStrongLock.setTheme(darkMode, colorAccent);
        strategyCard.addView(createHyperSwitchRow(
                "强力锁帧",
                "减少发热和低亮度时的自动降帧（略增耗电）",
                swStrongLock, true, false));
        strategyCard.addView(createHairlineDivider(18));

        swDisableAdfr = new HyperSwitch(this);
        swDisableAdfr.setTheme(darkMode, colorAccent);
        strategyCard.addView(createHyperSwitchRow(
                "静止防掉帧",
                hasVrr
                        ? "阻止 LTPO 屏幕画面静止时回落低帧率"
                        : "仅适用于 LTPO 屏幕（当前屏幕无需开启）",
                swDisableAdfr, false, false));
        strategyCard.addView(createHairlineDivider(18));

        View appRulesRow = createHyperChevronRow(
                "分应用刷新率",
                "为游戏或常用应用单独指定刷新率",
                "去配置",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    startActivity(new Intent(this, AppRulesActivity.class));
                    if (Build.VERSION.SDK_INT < 34 && !MotionKit.isReducedMotion(this)) {
                        applyLegacyOpenTransition();
                    }
                },
                false, false);
        tvAppRulesHint = (TextView) appRulesRow.getTag();
        strategyCard.addView(appRulesRow);
        strategyCard.addView(createHairlineDivider(18));

        swPowerSaveDisable = new HyperSwitch(this);
        swPowerSaveDisable.setTheme(darkMode, colorAccent);
        strategyCard.addView(createHyperSwitchRow(
                "省电模式自动暂停",
                "开启系统省电时自动恢复默认刷新率，退出后恢复锁定",
                swPowerSaveDisable, false, true));

        secRefreshTab.addView(strategyCard, cardMargin(0, 14));
    }

    // =========================================================================
    // Tab 1: Display Enhancement (FPS HUD + Clean FSR 1.0 SR + Safe Resolution)
    // =========================================================================

    private void buildEnhanceTab() {
        secEnhanceTab = new LinearLayout(this);
        secEnhanceTab.setOrientation(LinearLayout.VERTICAL);
        HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);

        // Card 1: Real-Time Refresh Rate & Foreground FPS Overlay
        secEnhanceTab.addView(createSectionHeader("实时监控"));
        LinearLayout hudCard = createHyperCard();
        swFpsOverlay = new HyperSwitch(this);
        swFpsOverlay.setTheme(darkMode, colorAccent);
        swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
        swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
        hudCard.addView(createHyperSwitchRow(
                "实时帧率悬浮窗",
                "顶部居中简洁胶囊显示实时刷新率、前台真实 FPS（需 Shizuku / Root）与温度",
                swFpsOverlay, true, true));
        secEnhanceTab.addView(hudCard, cardMargin(0, 14));

        // Card 2: Rootless Super-Resolution (FSR 1.0 / CAS / Anime4K ONLY)
        secEnhanceTab.addView(createSectionHeader("画面超分（免 Root）"));
        LinearLayout srCard = createHyperCard();
        srCard.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout srHead = new LinearLayout(this);
        srHead.setOrientation(LinearLayout.HORIZONTAL);
        srHead.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvSrTitle = new TextView(this);
        tvSrTitle.setText("画质增强算法");
        tvSrTitle.setTextSize(16);
        tvSrTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvSrTitle.setTextColor(colorTextPrimary);
        srHead.addView(tvSrTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSrStatePill = HyperUiKit.createStatusPill(this, "待机", colorTextSecondary, colorPillInactive);
        srHead.addView(tvSrStatePill);
        srCard.addView(srHead);

        // 3 Algorithm Chips
        LinearLayout algRow = new LinearLayout(this);
        algRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(12);
        algRow.setLayoutParams(arLp);
        srAlgChips.clear();
        for (int i = 0; i < SIMPLE_SR_ALGS.length; i++) {
            final SrAlgorithm alg = SIMPLE_SR_ALGS[i];
            TextView chip = HyperUiKit.createChip(this, uiPalette, shortSrAlgName(alg), alg == selectedSrAlg, v -> {
                selectedSrAlg = alg;
                pushSrConfigToRuntime();
                updateEnhanceSectionStatus();
            });
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            algRow.addView(chip, lp);
            srAlgChips.put(alg, chip);
        }
        srCard.addView(algRow);

        tvSrDesc = new TextView(this);
        tvSrDesc.setTextSize(12);
        tvSrDesc.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams srdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srdLp.topMargin = dp(8);
        srCard.addView(tvSrDesc, srdLp);

        // 3 Quality Presets
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(12);
        presetRow.setLayoutParams(prLp);
        srPresetChips.clear();
        for (int i = 0; i < SIMPLE_SR_PRESETS.length; i++) {
            final SrQualityPreset qp = SIMPLE_SR_PRESETS[i];
            TextView chip = HyperUiKit.createChip(this, uiPalette, shortSrPresetName(qp), qp == selectedSrPreset, v -> {
                selectedSrPreset = qp;
                pushSrConfigToRuntime();
                updateEnhanceSectionStatus();
            });
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            presetRow.addView(chip, lp);
            srPresetChips.put(qp, chip);
        }
        srCard.addView(presetRow);

        // Sharpness Slider
        LinearLayout sharpHead = new LinearLayout(this);
        sharpHead.setOrientation(LinearLayout.HORIZONTAL);
        sharpHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.topMargin = dp(14);
        sharpHead.setLayoutParams(shLp);

        TextView tvSharpLbl = new TextView(this);
        tvSharpLbl.setText("锐化强度");
        tvSharpLbl.setTextSize(13.5f);
        tvSharpLbl.setTextColor(colorTextPrimary);
        sharpHead.addView(tvSharpLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSharpnessVal = new TextView(this);
        tvSharpnessVal.setText(Math.round(selectedSharpness * 100f) + "%");
        tvSharpnessVal.setTextSize(13.5f);
        tvSharpnessVal.setFontFeatureSettings("tnum");
        tvSharpnessVal.setTextColor(colorAccent);
        sharpHead.addView(tvSharpnessVal);
        srCard.addView(sharpHead);

        SeekBar sbSharp = new SeekBar(this);
        sbSharp.setMax(100);
        sbSharp.setProgress(Math.round(selectedSharpness * 100f));
        sbSharp.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                selectedSharpness = progress / 100f;
                if (tvSharpnessVal != null) {
                    tvSharpnessVal.setText(progress + "%");
                }
                if (fromUser) {
                    pushSrConfigToRuntime();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        srCard.addView(sbSharp);

        btnSrToggle = HyperUiKit.createActionButton(
                this, uiPalette, "开启画面超分", colorAccent, colorAccentSoft, 0,
                v -> toggleSuperResolutionCapture());
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = dp(12);
        srCard.addView(btnSrToggle, btLp);

        secEnhanceTab.addView(srCard, cardMargin(0, 14));

        // Card 3: Simple Safe Resolution Scaling
        secEnhanceTab.addView(createSectionHeader("分辨率缩放（需 Shizuku / Root）"));
        LinearLayout resCard = createHyperCard();
        resCard.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout scaleRow = new LinearLayout(this);
        scaleRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < SCALE_OPTIONS.length; i++) {
            final int pct = SCALE_OPTIONS[i];
            String lbl = (pct == 100) ? "原生" : (pct + "%");
            TextView chip = HyperUiKit.createChip(this, uiPalette, lbl, pct == selectedScalePct, v -> {
                selectedScalePct = pct;
                updateScalePreview();
            });
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            scaleRow.addView(chip, lp);
            scaleChips[i] = chip;
        }
        resCard.addView(scaleRow);

        tvScalePreview = new TextView(this);
        tvScalePreview.setTextSize(12.5f);
        tvScalePreview.setFontFeatureSettings("tnum");
        tvScalePreview.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(10);
        resCard.addView(tvScalePreview, spLp);

        etGamePackage = new EditText(this);
        etGamePackage.setHint("选填游戏包名（留空缩放全局，15 秒确认）");
        etGamePackage.setTextSize(13f);
        etGamePackage.setTextColor(colorTextPrimary);
        etGamePackage.setHintTextColor(colorTextSecondary);
        etGamePackage.setSingleLine(true);
        etGamePackage.setBackground(roundBg(colorSubTile, 12, 0f, 0));
        etGamePackage.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = dp(10);
        resCard.addView(etGamePackage, etLp);

        LinearLayout resBtns = new LinearLayout(this);
        resBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.topMargin = dp(12);
        resBtns.setLayoutParams(rbLp);

        TextView btnApplyScale = HyperUiKit.createActionButton(
                this, uiPalette, "应用缩放", colorAccent, colorAccentSoft, 0,
                v -> applySimpleResolutionScale());
        resBtns.addView(btnApplyScale, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        TextView btnResetScale = HyperUiKit.createActionButton(
                this, uiPalette, "恢复原生", colorTextPrimary, colorSubTile, 0,
                v -> resetSimpleResolutionScale());
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        rsLp.leftMargin = dp(10);
        resBtns.addView(btnResetScale, rsLp);
        resCard.addView(resBtns);

        secEnhanceTab.addView(resCard, cardMargin(0, 14));
        updateScalePreview();
    }

    // =========================================================================
    // Tab 2: Settings (Simple Auth: Free / Shizuku / Root + Utilities + About)
    // =========================================================================

    private void buildSettingsTab() {
        secSettingsTab = new LinearLayout(this);
        secSettingsTab.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Authorization Mode (Beginner Free / Shizuku / Persistent Root)
        secSettingsTab.addView(createSectionHeader("授权模式"));
        LinearLayout authCard = createHyperCard();

        LinearLayout bannerWrap = new LinearLayout(this);
        bannerWrap.setOrientation(LinearLayout.VERTICAL);
        bannerWrap.setPadding(dp(16), dp(14), dp(16), dp(12));

        tvAuthModeBanner = new TextView(this);
        tvAuthModeBanner.setTextSize(12.5f);
        tvAuthModeBanner.setLineSpacing(dpf(2), 1f);
        tvAuthModeBanner.setTextColor(colorInfoText);
        tvAuthModeBanner.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
        tvAuthModeBanner.setPadding(dp(12), dp(9), dp(12), dp(9));
        bannerWrap.addView(tvAuthModeBanner);
        authCard.addView(bannerWrap);
        authCard.addView(createHairlineDivider(18));

        View shizukuRow = createHyperChevronRow(
                "Shizuku 常态化授权",
                "推荐折腾玩家：解锁静止防掉帧、真实前台 FPS 监控与分辨率缩放",
                "检测中",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    onShizukuRowClicked();
                },
                false, false);
        tvShizukuHint = (TextView) shizukuRow.getTag();
        authCard.addView(shizukuRow);
        authCard.addView(createHairlineDivider(18));

        swRootAuth = new HyperSwitch(this);
        swRootAuth.setTheme(darkMode, colorAccent);
        authCard.addView(createHyperSwitchRow(
                "Root 常态化授权（高级）",
                "默认关闭；开启后保持 su 授权，重启免重新配对",
                swRootAuth, false, false));
        authCard.addView(createHairlineDivider(18));

        View secureRow = createHyperChevronRow(
                "一次性写入持久权限",
                "通过已授权的 Shizuku / Root 写入系统权限，减少后台常驻依赖",
                "写入",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    runOneShotSecureGrant();
                },
                false, true);
        tvSecureGrantHint = (TextView) secureRow.getTag();
        authCard.addView(secureRow);

        secSettingsTab.addView(authCard, cardMargin(0, 14));

        // Card 2: Quick Tile & Boot Restore
        secSettingsTab.addView(createSectionHeader("快捷方式与自启"));
        LinearLayout autoCard = createHyperCard();

        autoCard.addView(createHyperChevronRow(
                "添加到控制中心",
                "在下拉控制中心添加「丝滑喵」快捷开关",
                "添加",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    requestAddQsTile();
                },
                true, false));
        autoCard.addView(createHairlineDivider(18));

        swTileCycle = new HyperSwitch(this);
        swTileCycle.setTheme(darkMode, colorAccent);
        autoCard.addView(createHyperSwitchRow(
                "磁贴单击循环切换档位",
                "开启后按支持档位依次循环；关闭则一键切换自动与锁定",
                swTileCycle, false, false));
        autoCard.addView(createHairlineDivider(18));

        swBootRestore = new HyperSwitch(this);
        swBootRestore.setTheme(darkMode, colorAccent);
        autoCard.addView(createHyperSwitchRow(
                "开机自动恢复锁定",
                "重启后按上次选定刷新率自动恢复",
                swBootRestore, false, true));

        secSettingsTab.addView(autoCard, cardMargin(0, 14));

        // Card 3: Safety Restore & About
        secSettingsTab.addView(createSectionHeader("恢复与关于"));
        LinearLayout aboutCard = createHyperCard();

        aboutCard.addView(createHyperChevronRow(
                "一键恢复默认设置",
                "关闭悬浮窗与超分，恢复原生分辨率与系统自动刷新率",
                "恢复",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    confirmOneTapRestore();
                },
                true, false));
        aboutCard.addView(createHairlineDivider(18));

        aboutCard.addView(createHyperChevronRow(
                "设备信息与问题反馈",
                "查看机型、屏幕、GPU 能力并一键复制诊断信息（不含隐私）",
                "查看",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    HyperUiKit.launchSubActivity(this, DeviceCompatActivity.class);
                },
                false, false));
        aboutCard.addView(createHairlineDivider(18));

        aboutCard.addView(createAuthorRow());
        aboutCard.addView(createHairlineDivider(18));
        aboutCard.addView(createAboutVersionRow());

        secSettingsTab.addView(aboutCard, cardMargin(0, 14));
    }

    // =========================================================================
    // Responsive & Foldable Layout Engine (Clean Centered Gallery on Foldables!)
    // =========================================================================

    private static int resolveModeColsForWidthDp(float widthDp) {
        if (widthDp < 320f) return GRID_COLS_1;
        if (widthDp >= 520f) return GRID_COLS_4; // Sleek 4-across row on unfolded foldables & tablets!
        return GRID_COLS_2;                      // Classic 2x2 grid on phones & cover screens
    }

    private void applyResponsiveLayout(int liveWidthPx, boolean animate) {
        if (rootView == null || contentContainer == null || topBar == null || liveWidthPx <= 0) return;
        lastAppliedWidthPx = liveWidthPx;
        int safeWidthPx = Math.max(1, liveWidthPx - insetLeftPx - insetRightPx);
        float widthDp = safeWidthPx / getResources().getDisplayMetrics().density;

        int minPad;
        int maxContentPx;
        if (widthDp < 360f) {
            minPad = dp(12);
            maxContentPx = safeWidthPx;
        } else if (widthDp < 560f) {
            minPad = dp(16);
            maxContentPx = safeWidthPx;
        } else if (widthDp < 840f) {
            // Unfolded foldable (e.g. Find N6 691dp): crisp centered 600dp gallery column!
            minPad = dp(24);
            maxContentPx = dp(600);
        } else {
            minPad = dp(32);
            maxContentPx = dp(660);
        }

        int sidePad = Math.max(minPad, (safeWidthPx - maxContentPx) / 2);
        int leftPad = insetLeftPx + sidePad;
        int rightPad = insetRightPx + sidePad;

        // Bottom padding reserves exact breathing space so content scrolls completely past the floating capsule
        contentContainer.setPadding(leftPad, dp(2), rightPad, insetBottomPx + dp(96));
        topBar.setPadding(leftPad + dp(4), dp(4), rightPad + dp(4), dp(4));

        // Update floating capsule width & bottom safe margin
        if (floatingNavCapsule != null) {
            FrameLayout.LayoutParams capLp = (FrameLayout.LayoutParams) floatingNavCapsule.getLayoutParams();
            int targetCapW = (widthDp >= 560f) ? dp(312) : Math.min(safeWidthPx - dp(36), dp(280));
            int targetBottom = insetBottomPx + dp(14);
            if (capLp.width != targetCapW || capLp.bottomMargin != targetBottom) {
                capLp.width = targetCapW;
                capLp.bottomMargin = targetBottom;
                floatingNavCapsule.setLayoutParams(capLp);
            }
        }
        if (bottomScrim != null) {
            FrameLayout.LayoutParams scLp = (FrameLayout.LayoutParams) bottomScrim.getLayoutParams();
            int targetH = insetBottomPx + dp(92);
            if (scLp.height != targetH) {
                scLp.height = targetH;
                bottomScrim.setLayoutParams(scLp);
            }
        }

        // Rebuild Refresh Rate tiles into 4-across (unfolded) or 2x2 (phone)
        int wantCols = resolveModeColsForWidthDp(widthDp);
        if (wantCols != desiredModeCols) {
            desiredModeCols = wantCols;
            rebuildRateGridIfNeeded(true);
        }

        // Only stack Hero pill on tiny ultra-narrow floating windows (< 305dp); NEVER on phones or foldables!
        float heroInnerDp = Math.min(widthDp - 32f, 600f) - 40f;
        boolean stackHeroPill = (heroInnerDp < 275f);
        if (stackHeroPill != lastStackHeroPill) {
            lastStackHeroPill = stackHeroPill;
            if (heroTop != null && heroTopSpacer != null && tvStatusPill != null) {
                if (stackHeroPill) {
                    heroTop.setOrientation(LinearLayout.VERTICAL);
                    heroTop.setGravity(Gravity.START);
                    heroTopSpacer.setVisibility(View.GONE);
                    LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) tvStatusPill.getLayoutParams();
                    pLp.topMargin = dp(8);
                    tvStatusPill.setLayoutParams(pLp);
                } else {
                    heroTop.setOrientation(LinearLayout.HORIZONTAL);
                    heroTop.setGravity(Gravity.CENTER_VERTICAL);
                    heroTopSpacer.setVisibility(View.VISIBLE);
                    LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) tvStatusPill.getLayoutParams();
                    pLp.topMargin = 0;
                    tvStatusPill.setLayoutParams(pLp);
                }
            }
        }

        if (widthDp < 340f) {
            tvLargeTitle.setTextSize(26);
            tvLiveHz.setTextSize(38);
        } else {
            tvLargeTitle.setTextSize(30);
            tvLiveHz.setTextSize(46);
        }

        if (animate && tabBodyHost != null) {
            MotionKit.animateFoldOrResizeSettle(new View[]{pageHeaderBlock, tabBodyHost}, this);
        }
    }

    private void rebuildRateGridIfNeeded(boolean force) {
        int[] detected = DeviceProfile.getSelectableRateIds(this, getActiveDisplaySafe());
        if (!force && Arrays.equals(detected, rateIds) && builtModeCols == desiredModeCols) {
            return;
        }
        rateIds = detected;
        builtModeCols = desiredModeCols;
        modeGridContainer.removeAllViews();

        int n = rateIds.length;
        rateCards = new LinearLayout[n];
        rateTitleViews = new TextView[n];
        rateDescViews = new TextView[n];
        rateCheckBadges = new FrameLayout[n];
        rateCheckIcons = new ImageView[n];

        if (desiredModeCols == GRID_COLS_4 && n >= 3 && n <= 4) {
            // Single sleek horizontal row on unfolded foldables & tablets!
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < n; i++) {
                LinearLayout tile = buildModeSubTile(i, rateIds[i], true);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) tLp.leftMargin = dp(9);
                row.addView(tile, tLp);
            }
            modeGridContainer.addView(row);
            refreshModeCardStyles(false);
            return;
        }

        if (desiredModeCols == GRID_COLS_1) {
            for (int i = 0; i < n; i++) {
                LinearLayout tile = buildModeSubTile(i, rateIds[i], false);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) tLp.topMargin = dp(8);
                modeGridContainer.addView(tile, tLp);
            }
            refreshModeCardStyles(false);
            return;
        }

        int idx = 0;
        boolean oddCount = (n % 2 == 1);
        if (oddCount && n > 0) {
            LinearLayout topTile = buildModeSubTile(0, rateIds[0], false);
            modeGridContainer.addView(topTile, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            idx = 1;
        }

        int rowIndex = oddCount ? 1 : 0;
        while (idx < n) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowIndex > 0) rLp.topMargin = dp(10);

            LinearLayout leftTile = buildModeSubTile(idx, rateIds[idx], false);
            row.addView(leftTile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            idx++;

            if (idx < n) {
                LinearLayout rightTile = buildModeSubTile(idx, rateIds[idx], false);
                LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                rtLp.leftMargin = dp(10);
                row.addView(rightTile, rtLp);
                idx++;
            }

            modeGridContainer.addView(row, rLp);
            rowIndex++;
        }

        refreshModeCardStyles(false);
    }

    private LinearLayout buildModeSubTile(int idx, final int chosenRate, boolean compactWideRow) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(
                dp(compactWideRow ? 12 : 14),
                dp(compactWideRow ? 13 : 13),
                dp(compactWideRow ? 12 : 14),
                dp(compactWideRow ? 13 : 13));
        tile.setClickable(true);
        tile.setFocusable(true);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = new TextView(this);
        tvT.setText(Prefs.rateCardTitle(chosenRate));
        tvT.setTextSize(compactWideRow ? 15f : 16f);
        tvT.setMaxLines(1);
        tvT.setEllipsize(TextUtils.TruncateAt.END);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setFontFeatureSettings("tnum");
        head.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout badge = new FrameLayout(this);
        int badgeSize = dp(19);
        badge.setLayoutParams(new LinearLayout.LayoutParams(badgeSize, badgeSize));

        ImageView ivCheck = new ImageView(this);
        ivCheck.setImageResource(R.drawable.ic_hyper_check);
        badge.addView(ivCheck, new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER));
        head.addView(badge);

        tile.addView(head);

        TextView tvD = new TextView(this);
        tvD.setText(Prefs.rateCardDesc(chosenRate));
        tvD.setTextSize(11.5f);
        tvD.setMaxLines(1);
        tvD.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(4);
        tile.addView(tvD, dLp);

        MotionKit.attachPressFeedback(tile, 0.96f);
        tile.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            Prefs.setTargetRateId(this, chosenRate);
            applyGlobalRateAndRefreshUi(chosenRate);
        });

        rateCards[idx] = tile;
        rateTitleViews[idx] = tvT;
        rateDescViews[idx] = tvD;
        rateCheckBadges[idx] = badge;
        rateCheckIcons[idx] = ivCheck;
        return tile;
    }

    // =========================================================================
    // Tab 1 Actions: FPS Overlay, Super-Resolution, Safe Resolution Scaling
    // =========================================================================

    private void onFpsOverlayToggled(boolean enable) {
        if (enable) {
            if (!Settings.canDrawOverlays(this)) {
                swFpsOverlay.setOnCheckedChangeListener(null);
                swFpsOverlay.setChecked(false, true);
                swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
                try {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                    Toast.makeText(this, "请先授予悬浮窗权限，再返回开启", Toast.LENGTH_LONG).show();
                } catch (Throwable t) {
                    Toast.makeText(this, "请前往系统设置授予悬浮窗权限", Toast.LENGTH_LONG).show();
                }
                return;
            }
            boolean started = FpsOverlayService.start(this);
            if (!started) {
                swFpsOverlay.setOnCheckedChangeListener(null);
                swFpsOverlay.setChecked(false, true);
                swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
                Toast.makeText(this, "悬浮窗启动失败", Toast.LENGTH_SHORT).show();
            }
        } else {
            FpsOverlayService.stop(this);
        }
    }

    private void pushSrConfigToRuntime() {
        try {
            PlatformRuntime rt = PlatformRuntime.getInstance(this);
            SrConfig cfg = SrConfig.builder()
                    .algorithm(selectedSrAlg)
                    .preset(selectedSrPreset)
                    .sharpness(selectedSharpness)
                    .outputSize(1920, 1080)
                    .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                    .autoPerformanceAdjust(true)
                    .enableNeuralBenchmarkGate(true)
                    .build();
            rt.updateDesiredSrConfig(cfg);
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void toggleSuperResolutionCapture() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        if (MediaProjectionCaptureService.isFgsRunning() || rt.getSuperResolutionEngine().getState().isActive()) {
            MediaProjectionCaptureService.stopService(this);
            rt.stopCaptureAndEnhancementPipelines();
            updateEnhanceSectionStatus();
            Toast.makeText(this, "已停止画面超分", Toast.LENGTH_SHORT).show();
            return;
        }
        pushSrConfigToRuntime();
        MediaProjectionCaptureService.startForegroundFirst(this);
        rt.startSuperResolution(rt.getDesiredSrConfig());
        Intent consent = rt.consumePendingConsentIntent();
        if (consent == null) {
            try {
                MediaProjectionManager mpm =
                        (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                if (mpm != null) {
                    consent = MediaProjectionCaptureController.buildScreenCaptureIntent(
                            mpm, Build.VERSION.SDK_INT, true);
                }
            } catch (Throwable t) {
                MediaProjectionCaptureService.stopService(this);
                Toast.makeText(this, "无法请求屏幕捕获授权", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        if (consent != null) {
            startActivityForResult(consent, REQ_MEDIA_PROJECTION);
        } else {
            MediaProjectionCaptureService.stopService(this);
            Toast.makeText(this, "当前系统不支持免 Root 屏幕捕获", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateEnhanceSectionStatus() {
        if (tvSrDesc == null) return;
        try {
            HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);
            for (Map.Entry<SrAlgorithm, TextView> e : srAlgChips.entrySet()) {
                HyperUiKit.styleChip(this, uiPalette, e.getValue(), e.getKey() == selectedSrAlg);
            }
            for (Map.Entry<SrQualityPreset, TextView> e : srPresetChips.entrySet()) {
                HyperUiKit.styleChip(this, uiPalette, e.getValue(), e.getKey() == selectedSrPreset);
            }
            tvSrDesc.setText(plainSrAlgDesc(selectedSrAlg));

            SrTelemetry sr = PlatformRuntime.getInstance(this).getSuperResolutionEngine().getTelemetry();
            boolean active = MediaProjectionCaptureService.isFgsRunning() || sr.getState().isActive();
            if (tvSrStatePill != null) {
                HyperUiKit.styleStatusPill(
                        this,
                        tvSrStatePill,
                        active ? ("运行中 · " + shortSrAlgName(selectedSrAlg)) : "待机",
                        active ? colorGreen : colorTextSecondary,
                        active ? colorGreenSoft : colorPillInactive);
            }
            if (btnSrToggle != null) {
                btnSrToggle.setText(active ? "停止画面超分" : "开启画面超分");
                btnSrToggle.setTextColor(active ? colorRed : colorAccent);
                btnSrToggle.setBackground(HyperUiKit.rippleRounded(
                        this, colorRipple, active ? colorRedSoft : colorAccentSoft, 14, 0f, 0));
            }
            if (swFpsOverlay != null && swFpsOverlay.isChecked() != FpsOverlayService.isRunning()) {
                swFpsOverlay.setOnCheckedChangeListener(null);
                swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
                swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
            }
        } catch (Throwable ignored) {}
    }

    private void updateScalePreview() {
        if (tvScalePreview == null) return;
        HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);
        for (int i = 0; i < SCALE_OPTIONS.length; i++) {
            if (scaleChips[i] != null) {
                HyperUiKit.styleChip(this, uiPalette, scaleChips[i], SCALE_OPTIONS[i] == selectedScalePct);
            }
        }
        Display d = getActiveDisplaySafe();
        int nw = 1080;
        int nh = 2400;
        if (d != null && d.getMode() != null) {
            nw = d.getMode().getPhysicalWidth();
            nh = d.getMode().getPhysicalHeight();
        }
        if (selectedScalePct == 100) {
            tvScalePreview.setText(String.format(Locale.US, "当前原生分辨率：%d × %d（不缩放）", nw, nh));
            return;
        }
        try {
            ResolutionEngine.ScaledDimensions dims = ResolutionEngine.computeScaledDimensions(
                    nw, nh, selectedScalePct / 100f, 0, 0, true);
            tvScalePreview.setText(String.format(
                    Locale.US, "目标预览：%d × %d  →  %d × %d（%d%%）",
                    nw, nh, dims.getWidth(), dims.getHeight(), selectedScalePct));
        } catch (Throwable t) {
            tvScalePreview.setText("比例超出安全范围");
        }
    }

    private void applySimpleResolutionScale() {
        if (selectedScalePct == 100) {
            resetSimpleResolutionScale();
            return;
        }
        final String pkg = etGamePackage != null ? etGamePackage.getText().toString().trim() : "";
        final float ratio = selectedScalePct / 100f;
        bgExec.execute(() -> {
            PlatformRuntime rt = PlatformRuntime.getInstance(this);
            try {
                if (!pkg.isEmpty()) {
                    ResolutionRequest req = ResolutionRequest.builder()
                            .displayId(Display.DEFAULT_DISPLAY)
                            .packageName(pkg)
                            .scaleRatio(ratio)
                            .appIsGameCategory(true)
                            .allowGlobalWmFallback(false)
                            .build();
                    ResolutionEngine.ResolutionApplyResult res =
                            rt.getResolutionEngine().apply(req, Build.VERSION.SDK_INT);
                    handler.post(() -> Toast.makeText(this,
                            res.isSucceeded() ? ("已为 " + pkg + " 设置 " + selectedScalePct + "% 渲染缩放")
                                    : ("需要 Shizuku 或 Root 授权：" + res.getDetail()),
                            Toast.LENGTH_LONG).show());
                } else {
                    ResolutionRequest req = ResolutionRequest.builder()
                            .displayId(Display.DEFAULT_DISPLAY)
                            .scaleRatio(ratio)
                            .preserveAspectRatio(true)
                            .allowGlobalWmFallback(true)
                            .build();
                    ResolutionEngine.ResolutionApplyResult res =
                            rt.getResolutionEngine().apply(req, Build.VERSION.SDK_INT);
                    handler.post(() -> {
                        if (!res.isSucceeded()) {
                            Toast.makeText(this, "需要 Shizuku 或 Root 授权才能缩放全局分辨率", Toast.LENGTH_LONG).show();
                            return;
                        }
                        WmConfirmSession session = res.getConfirmSession();
                        if (session != null) {
                            show15SecondWmConfirmDialog(session, res.getPlan());
                        } else {
                            Toast.makeText(this, "已应用分辨率缩放", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            } catch (IllegalArgumentException e) {
                handler.post(() -> Toast.makeText(this, "参数无效：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void resetSimpleResolutionScale() {
        final String pkg = etGamePackage != null ? etGamePackage.getText().toString().trim() : "";
        selectedScalePct = 100;
        updateScalePreview();
        bgExec.execute(() -> {
            ResolutionEngine re = PlatformRuntime.getInstance(this).getResolutionEngine();
            if (!pkg.isEmpty()) {
                try {
                    ExecResult res = re.resetAppResolution(pkg);
                    handler.post(() -> Toast.makeText(this,
                            res.isOk() ? "已恢复 " + pkg + " 原生分辨率" : "恢复失败：" + res.getError(),
                            Toast.LENGTH_SHORT).show());
                    return;
                } catch (IllegalArgumentException ignored) {}
            }
            RecoveryReport rep = re.restoreDisplayResolution(
                    Display.DEFAULT_DISPLAY, RecoveryTrigger.USER_ONE_TAP_RESTORE);
            handler.post(() -> Toast.makeText(this,
                    rep.getRestoredCount() > 0 ? "已恢复原生分辨率" : "当前已是原生分辨率",
                    Toast.LENGTH_SHORT).show());
        });
    }

    private void show15SecondWmConfirmDialog(WmConfirmSession session, ResolutionPlan plan) {
        dismissWmDialogQuietly();
        activeWmSession = session;
        String dimInfo = plan != null
                ? (plan.getTargetWidth() + " × " + plan.getTargetHeight())
                : "分辨率已调整";

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("保留当前缩放分辨率？")
                .setMessage("已调整为 " + dimInfo + "。\n\n请在 15 秒内点击「保留」，若显示异常或未操作将自动恢复原分辨率。")
                .setCancelable(false)
                .setPositiveButton("保留", (d, w) -> {
                    session.confirm();
                    dismissWmDialogQuietly();
                    Toast.makeText(this, "已保留当前分辨率", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("立即恢复", (d, w) -> bgExec.execute(() -> {
                    session.cancelAndRestore();
                    handler.post(() -> {
                        dismissWmDialogQuietly();
                        selectedScalePct = 100;
                        updateScalePreview();
                        Toast.makeText(this, "已恢复原生分辨率", Toast.LENGTH_SHORT).show();
                    });
                }));

        activeWmDialog = builder.create();
        activeWmDialog.show();

        session.addListener(new WmConfirmSession.CountdownListener() {
            @Override
            public void onTick(long remainingMs) {
                long sec = Math.max(0L, (remainingMs + 999L) / 1000L);
                handler.post(() -> {
                    if (activeWmDialog != null && activeWmDialog.isShowing()) {
                        activeWmDialog.setMessage("已调整为 " + dimInfo
                                + "\n\n剩余确认时间：" + sec + " 秒（超时自动恢复）");
                    }
                });
            }

            @Override
            public void onStateChanged(
                    WmConfirmSession.State previous,
                    WmConfirmSession.State next,
                    RecoveryReport recoveryReport) {
                if (next == WmConfirmSession.State.TIMED_OUT_RESTORED) {
                    handler.post(() -> {
                        dismissWmDialogQuietly();
                        selectedScalePct = 100;
                        updateScalePreview();
                        Toast.makeText(MainActivity.this, "超时未确认，已自动恢复原生分辨率", Toast.LENGTH_LONG).show();
                    });
                }
            }
        });
    }

    private void dismissWmDialogQuietly() {
        if (activeWmDialog != null) {
            try {
                if (activeWmDialog.isShowing()) activeWmDialog.dismiss();
            } catch (Throwable ignored) {}
            activeWmDialog = null;
        }
        activeWmSession = null;
    }

    private static String shortSrAlgName(SrAlgorithm alg) {
        if (alg == SrAlgorithm.AMD_CAS) return "CAS 锐化";
        if (alg == SrAlgorithm.ANIME4K) return "Anime4K";
        return "FSR 1.0";
    }

    private static String shortSrPresetName(SrQualityPreset qp) {
        if (qp == SrQualityPreset.BALANCED) return "均衡";
        if (qp == SrQualityPreset.PERFORMANCE) return "性能";
        return "画质";
    }

    private static String plainSrAlgDesc(SrAlgorithm alg) {
        if (alg == SrAlgorithm.AMD_CAS) {
            return "轻量自适应锐化，几乎不增加 GPU 负担，适合高帧率游戏。";
        }
        if (alg == SrAlgorithm.ANIME4K) {
            return "针对二次元画风与线条边缘优化，清晰还原动漫与手绘画面。";
        }
        return "AMD FSR 1.0 空间重建（EASU + RCAS），在降低渲染负载的同时保持清晰边缘。";
    }

    // =========================================================================
    // Tab 2 Actions: Beginner Free / Shizuku / Persistent Root & Restore
    // =========================================================================

    private void updateAuthSectionStatus() {
        boolean shizukuOk = ShizukuBridge.isPermissionGranted();
        boolean shizukuAlive = ShizukuBridge.isBinderAlive();
        boolean rootOptIn = Prefs.isRootAuthEnabled(this);
        boolean rootOk = false;
        boolean secureOk = RefreshController.hasSecureSettingsPermission(this);

        try {
            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
            rootOk = rootOptIn && bm.isBackendOperational(BackendId.ROOT);
        } catch (Throwable ignored) {}

        if (tvShizukuHint != null) {
            if (shizukuOk) {
                tvShizukuHint.setText("已授权");
                tvShizukuHint.setTextColor(colorAccent);
            } else if (shizukuAlive) {
                tvShizukuHint.setText("去授权");
                tvShizukuHint.setTextColor(colorAmberText);
            } else {
                tvShizukuHint.setText("未运行");
                tvShizukuHint.setTextColor(colorTextSecondary);
            }
        }
        if (tvSecureGrantHint != null) {
            if (secureOk) {
                tvSecureGrantHint.setText("已具备");
                tvSecureGrantHint.setTextColor(colorGreen);
            } else {
                tvSecureGrantHint.setText("写入");
                tvSecureGrantHint.setTextColor(colorAccent);
            }
        }
        if (swRootAuth != null && swRootAuth.isChecked() != rootOptIn) {
            swRootAuth.setOnCheckedChangeListener(null);
            swRootAuth.setChecked(rootOptIn, false);
            swRootAuth.setOnCheckedChangeListener((sw, isChecked) -> onRootAuthToggled(isChecked));
        }
        if (tvAuthModeBanner != null) {
            if (rootOk) {
                tvAuthModeBanner.setText("当前授权：Root 常态化已就绪（UID 0）\n全机型高刷、静止防掉帧、真实前台 FPS 与分辨率缩放已解锁。");
                tvAuthModeBanner.setTextColor(colorGreen);
                tvAuthModeBanner.setBackground(roundBg(colorGreenSoft, 12, 0f, 0));
            } else if (shizukuOk) {
                tvAuthModeBanner.setText("当前授权：Shizuku 常态化已就绪"
                        + (secureOk ? "（已具备持久权限）" : "")
                        + "\n静止防掉帧、真实前台 FPS 悬浮窗与分辨率缩放均已解锁。");
                tvAuthModeBanner.setTextColor(colorInfoText);
                tvAuthModeBanner.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
            } else if (rootOptIn) {
                tvAuthModeBanner.setText("当前授权：已开启 Root 开关，但未检测到 su 授权（自动回退免权通道）");
                tvAuthModeBanner.setTextColor(colorAmberText);
                tvAuthModeBanner.setBackground(roundBg(colorAmberBg, 12, 0f, 0));
            } else {
                tvAuthModeBanner.setText("当前授权：基础免权模式（小白开箱即用）\n支持免权锁定刷新率；如需静止防掉帧、真实 FPS 浮窗或分辨率缩放，开启下方 Shizuku 或 Root 即可。");
                tvAuthModeBanner.setTextColor(colorInfoText);
                tvAuthModeBanner.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
            }
        }
    }

    private void onRootAuthToggled(boolean enable) {
        if (enable) {
            new AlertDialog.Builder(this)
                    .setTitle("开启 Root 常态化授权？")
                    .setMessage("开启后将通过 su 通道执行刷新率防掉帧、真实 FPS 监控与分辨率缩放，并记住您的选择，重启后自动保持。\n\n普通用户使用默认免权或 Shizuku 即可，确认开启 Root 吗？")
                    .setPositiveButton("确认开启", (d, w) -> {
                        Prefs.setRootAuthEnabled(this, true);
                        bgExec.execute(() -> {
                            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
                            bm.setRootOptIn(true);
                            bm.probeAll(this);
                            boolean ok = bm.isBackendOperational(BackendId.ROOT);
                            handler.post(() -> {
                                updateAuthSectionStatus();
                                Toast.makeText(this,
                                        ok ? "Root 常态化授权已就绪" : "未获得 su 授权，请检查面具 / KernelSU 授权列表",
                                        Toast.LENGTH_LONG).show();
                            });
                        });
                    })
                    .setNegativeButton("取消", (d, w) -> {
                        swRootAuth.setOnCheckedChangeListener(null);
                        swRootAuth.setChecked(false, true);
                        swRootAuth.setOnCheckedChangeListener((sw, c) -> onRootAuthToggled(c));
                    })
                    .setOnCancelListener(d -> {
                        swRootAuth.setOnCheckedChangeListener(null);
                        swRootAuth.setChecked(false, true);
                        swRootAuth.setOnCheckedChangeListener((sw, c) -> onRootAuthToggled(c));
                    })
                    .show();
        } else {
            Prefs.setRootAuthEnabled(this, false);
            bgExec.execute(() -> {
                BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
                bm.setRootOptIn(false);
                bm.probeAll(this);
                handler.post(() -> {
                    updateAuthSectionStatus();
                    Toast.makeText(this, "已关闭 Root 常态化授权", Toast.LENGTH_SHORT).show();
                });
            });
        }
    }

    private void runOneShotSecureGrant() {
        if (RefreshController.hasSecureSettingsPermission(this)) {
            Toast.makeText(this, "当前已具备 WRITE_SECURE_SETTINGS 持久权限", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "正在通过已授权通道写入持久权限...", Toast.LENGTH_SHORT).show();
        bgExec.execute(() -> {
            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
            ExecResult res = bm.grantWriteSecureSettingsViaPrivilegedBackend(this, getPackageName());
            bm.probeAll(this);
            handler.post(() -> {
                updateAuthSectionStatus();
                Toast.makeText(this,
                        res.isOk() ? "持久权限写入成功，已减少对 Shizuku 常驻依赖"
                                : "写入失败：请先授权 Shizuku 或开启 Root",
                        Toast.LENGTH_LONG).show();
            });
        });
    }

    private void confirmOneTapRestore() {
        new AlertDialog.Builder(this)
                .setTitle("恢复全部默认设置？")
                .setMessage("将切回系统自动刷新率、关闭帧率悬浮窗与超分，并恢复原生分辨率。")
                .setPositiveButton("恢复默认", (d, w) -> {
                    PlatformRuntime.SafetyActionReport rep =
                            PlatformRuntime.getInstance(this).restoreAllDefaults(this);
                    selectedScalePct = 100;
                    updateScalePreview();
                    syncControlsFromPrefs();
                    updateEnhanceSectionStatus();
                    updateAuthSectionStatus();
                    updateLiveDisplayReadout();
                    Toast.makeText(this, "已恢复系统默认状态", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // =========================================================================
    // Shared HyperOS Card & Row Builders
    // =========================================================================

    private LinearLayout createHyperCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(colorCard, 20, 0f, 0));
        return card;
    }

    private TextView createSectionHeader(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(colorSectionHeader);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(14);
        lp.topMargin = dp(2);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout.LayoutParams cardMargin(int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        return lp;
    }

    private View createHairlineDivider(int horizontalInsetDp) {
        View v = new View(this);
        v.setBackgroundColor(colorDivider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(dpf(0.6f))));
        lp.leftMargin = dp(horizontalInsetDp);
        lp.rightMargin = dp(horizontalInsetDp);
        v.setLayoutParams(lp);
        return v;
    }

    private View createHyperSwitchRow(String title, String desc, HyperSwitch sw,
                                      boolean topRound, boolean bottomRound) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(18), dp(14));
        row.setMinimumHeight(dp(58));
        row.setBackground(hyperRowRipple(topRound, bottomRound));
        row.setClickable(true);
        row.setFocusable(true);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(14);
        texts.setLayoutParams(tLp);

        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextSize(15.5f);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(colorTextPrimary);
        texts.addView(tvT);

        TextView tvD = new TextView(this);
        tvD.setText(desc);
        tvD.setTextSize(12.5f);
        tvD.setLineSpacing(dpf(1.5f), 1f);
        tvD.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(2);
        texts.addView(tvD, dLp);

        row.addView(texts);
        row.addView(sw);
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            sw.toggle();
        });
        return row;
    }

    private View createHyperChevronRow(String title, String desc, String rightHint,
                                       View.OnClickListener onClick,
                                       boolean topRound, boolean bottomRound) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(16), dp(14));
        row.setMinimumHeight(dp(58));
        row.setBackground(hyperRowRipple(topRound, bottomRound));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(onClick);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(10);
        texts.setLayoutParams(tLp);

        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextSize(15.5f);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(colorTextPrimary);
        texts.addView(tvT);

        TextView tvD = new TextView(this);
        tvD.setText(desc);
        tvD.setTextSize(12.5f);
        tvD.setLineSpacing(dpf(1.5f), 1f);
        tvD.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(2);
        texts.addView(tvD, dLp);

        row.addView(texts);

        TextView tvHint = new TextView(this);
        tvHint.setText(rightHint);
        tvHint.setTextSize(13.5f);
        tvHint.setMaxLines(1);
        tvHint.setTextColor(colorAccent);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.rightMargin = dp(4);
        row.addView(tvHint, hLp);

        ImageView ivArrow = new ImageView(this);
        ivArrow.setImageResource(R.drawable.ic_hyper_chevron);
        ivArrow.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.addView(ivArrow);
        row.setTag(tvHint);

        return row;
    }

    private View createAuthorRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(13), dp(16), dp(13));
        row.setMinimumHeight(dp(66));
        row.setBackground(hyperRowRipple(false, false));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            openGitHubRepo();
        });

        FrameLayout avatarWrap = new FrameLayout(this);
        int wrapSize = dp(42);
        LinearLayout.LayoutParams awLp = new LinearLayout.LayoutParams(wrapSize, wrapSize);
        awLp.rightMargin = dp(12);
        avatarWrap.setLayoutParams(awLp);
        avatarWrap.setBackground(roundBg(colorSubTile, 21, 1f, colorDivider));
        avatarWrap.setPadding(dp(1), dp(1), dp(1), dp(1));

        ImageView ivAvatar = new ImageView(this);
        ivAvatar.setImageResource(R.drawable.avatar_tingyunya);
        ivAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ivAvatar.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        ivAvatar.setClipToOutline(true);
        avatarWrap.addView(ivAvatar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(avatarWrap);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(10);
        texts.setLayoutParams(tLp);

        TextView tvName = new TextView(this);
        tvName.setText(AUTHOR_NAME);
        tvName.setTextSize(15.5f);
        tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvName.setTextColor(colorTextPrimary);
        texts.addView(tvName);

        TextView tvDesc = new TextView(this);
        tvDesc.setText("开源作者 · SmoothNya");
        tvDesc.setTextSize(12.5f);
        tvDesc.setTextColor(colorTextSecondary);
        texts.addView(tvDesc);

        row.addView(texts);

        TextView tvHint = new TextView(this);
        tvHint.setText("GitHub");
        tvHint.setTextSize(13.5f);
        tvHint.setTextColor(colorAccent);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.rightMargin = dp(4);
        row.addView(tvHint, hLp);

        ImageView ivArrow = new ImageView(this);
        ivArrow.setImageResource(R.drawable.ic_hyper_chevron);
        ivArrow.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        row.addView(ivArrow);
        return row;
    }

    private View createAboutVersionRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(13), dp(18), dp(13));
        row.setMinimumHeight(dp(50));
        row.setBackground(hyperRowRipple(false, true));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            openGitHubRepo();
        });

        TextView tvK = new TextView(this);
        tvK.setText("版本与开源协议");
        tvK.setTextSize(15);
        tvK.setTextColor(colorTextPrimary);
        row.addView(tvK, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String ver = "2.0.0";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}
        TextView tvV = new TextView(this);
        tvV.setText("v" + ver + " · GPL-3.0");
        tvV.setTextSize(13);
        tvV.setTextColor(colorTextSecondary);
        row.addView(tvV);
        return row;
    }

    @SuppressWarnings("deprecation")
    private void applyLegacyOpenTransition() {
        overridePendingTransition(R.anim.hyper_slide_in_right, R.anim.hyper_slide_out_left);
    }

    // =========================================================================
    // Core Refresh Rate & Legacy Preserved Logic
    // =========================================================================

    private void copyDiagnosticReport() {
        try {
            String report = RefreshController.buildDiagnosticReport(this, getActiveDisplaySafe());
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya Diagnostic", report));
                Toast.makeText(this, "已复制诊断信息（不含隐私）", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openDisplaySettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "请手动前往系统设置 → 显示与亮度 → 屏幕刷新率", Toast.LENGTH_LONG).show();
        }
    }

    private void openWriteSettingsPermission() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            Toast.makeText(this, "请开启「允许修改系统设置」，再返回重试", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "请手动前往应用信息 → 允许修改系统设置", Toast.LENGTH_LONG).show();
        }
    }

    private void openGitHubRepo() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "仓库地址：" + GITHUB_REPO_URL, Toast.LENGTH_LONG).show();
        }
    }

    private void updateAppRulesRowStatus() {
        if (tvAppRulesHint == null) return;
        int count = Prefs.getAppRuleCount(this);
        boolean enabled = Prefs.isAppRulesEnabled(this);
        boolean svcOn = AppRuleAccessibilityService.isRunning()
                || AppRuleAccessibilityService.isEnabledInSettings(this);
        if (!enabled) {
            tvAppRulesHint.setText("已关闭");
            tvAppRulesHint.setTextColor(colorTextSecondary);
        } else if (count > 0 && svcOn) {
            tvAppRulesHint.setText(count + " 个应用");
            tvAppRulesHint.setTextColor(colorAccent);
        } else if (count > 0) {
            tvAppRulesHint.setText("待开监听");
            tvAppRulesHint.setTextColor(colorAmberText);
        } else if (svcOn) {
            tvAppRulesHint.setText("已就绪");
            tvAppRulesHint.setTextColor(colorAccent);
        } else {
            tvAppRulesHint.setText("去配置");
            tvAppRulesHint.setTextColor(colorTextSecondary);
        }
    }

    private void onShizukuRowClicked() {
        if (ShizukuBridge.isPermissionGranted()) {
            applyAndRefreshUi();
            Toast.makeText(this, "Shizuku 已授权并正常工作", Toast.LENGTH_SHORT).show();
        } else if (ShizukuBridge.isBinderAlive()) {
            ShizukuBridge.requestPermission(1001);
        } else {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (launch != null) {
                    startActivity(launch);
                    Toast.makeText(this, "请先启动 Shizuku 服务，再返回授权", Toast.LENGTH_LONG).show();
                    return;
                }
            } catch (Throwable ignored) {}
            Toast.makeText(this, "未检测到运行中的 Shizuku（普通机型不安装也可正常锁高刷）", Toast.LENGTH_LONG).show();
        }
    }

    private void syncControlsFromPrefs() {
        int rateId = Prefs.getTargetRateId(this);
        boolean strong = Prefs.isStrongLock(this);
        boolean disableAdfr = Prefs.isDisableAdfr(this);
        boolean disableOnPowerSave = Prefs.isDisableOnPowerSave(this);
        boolean cycle = Prefs.isTileCycleMode(this);
        boolean boot = Prefs.isAutoRestoreOnBoot(this);
        boolean rootOptIn = Prefs.isRootAuthEnabled(this);

        swStrongLock.setOnCheckedChangeListener(null);
        swDisableAdfr.setOnCheckedChangeListener(null);
        swPowerSaveDisable.setOnCheckedChangeListener(null);
        swTileCycle.setOnCheckedChangeListener(null);
        swBootRestore.setOnCheckedChangeListener(null);
        swRootAuth.setOnCheckedChangeListener(null);

        swStrongLock.setChecked(strong, false);
        swDisableAdfr.setChecked(disableAdfr, false);
        swPowerSaveDisable.setChecked(disableOnPowerSave, false);
        swTileCycle.setChecked(cycle, false);
        swBootRestore.setChecked(boot, false);
        swRootAuth.setChecked(rootOptIn, false);

        swStrongLock.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setStrongLock(this, isChecked);
            if (Prefs.getTargetRateId(this) != Prefs.RATE_AUTO) {
                applyAndRefreshUi();
            } else {
                refreshModeCardStyles(false);
            }
        });
        swDisableAdfr.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setDisableAdfr(this, isChecked);
            if (Prefs.getTargetRateId(this) != Prefs.RATE_AUTO) {
                applyAndRefreshUi();
            } else {
                updateLiveDisplayReadout();
            }
        });
        swPowerSaveDisable.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setDisableOnPowerSave(this, isChecked);
            PowerSaveWatcherJobService.syncSchedule(this, true);
            if (RefreshController.resolveEffectiveTargetRateId(this) != Prefs.RATE_AUTO) {
                applyAndRefreshUi();
            } else {
                updateLiveDisplayReadout();
            }
        });
        swTileCycle.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setTileCycleMode(this, isChecked);
            RefreshController.requestTileUpdate(this);
        });
        swBootRestore.setOnCheckedChangeListener((sw, isChecked) ->
                Prefs.setAutoRestoreOnBoot(this, isChecked));
        swRootAuth.setOnCheckedChangeListener((sw, isChecked) -> onRootAuthToggled(isChecked));

        refreshModeCardStyles(false);
        updateFeedbackLine(rateId, strong, disableAdfr);
    }

    private boolean needsWriteSettingsFallbackPermission() {
        return !RefreshController.isServiceAvailable()
                && !RefreshController.hasWriteSettingsPermission(this)
                && !ShizukuBridge.isPermissionGranted();
    }

    private void updateFeedbackLine(int rateId, boolean strong, boolean disableAdfr) {
        Display d = getActiveDisplaySafe();
        int displayMaxHz = Math.round(DeviceProfile.getDisplayMaxHz(d));
        boolean is60HzOnly = (displayMaxHz > 0 && displayMaxHz <= 61);
        if (needsWriteSettingsFallbackPermission()) {
            tvFeedback.setText("轻触上方提示授予「修改系统设置」后即可使用刷新率锁定");
        } else if (rateId == Prefs.RATE_AUTO) {
            if (is60HzOnly) {
                tvFeedback.setText("当前屏幕最高 " + displayMaxHz + " Hz");
            } else {
                tvFeedback.setText("点击上方档位即可一键锁定全局刷新率");
            }
        } else if (RefreshController.isPausedByPowerSave(this)) {
            tvFeedback.setText("省电模式已暂停高刷，退出省电后自动恢复 " + Prefs.rateLabel(rateId));
        } else {
            String base = (strong ? "强力锁帧 · " : "温控友好 · ") + Prefs.rateLabel(rateId);
            if (RefreshController.hasVrrService() && disableAdfr) {
                base += " · 静止防掉帧";
            }
            tvFeedback.setText(base);
        }
    }

    private void refreshModeCardStyles(boolean animatePop) {
        int selected = Prefs.getTargetRateId(this);
        boolean changed = (selected != lastSelectedRateId);
        lastSelectedRateId = selected;
        for (int i = 0; i < rateIds.length; i++) {
            boolean active = (rateIds[i] == selected);
            if (active) {
                rateCards[i].setBackground(roundBg(colorSubTileActive, 14, 1.5f, colorAccent));
                MotionKit.animateTextColor(rateTitleViews[i], rateTitleViews[i].getCurrentTextColor(), colorAccent);
                rateDescViews[i].setTextColor(darkMode ? 0xFF8BB8FF : 0xFF4C7CD9);
                rateCheckBadges[i].setBackground(roundBg(colorAccent, 10, 0f, 0));
                rateCheckIcons[i].setVisibility(View.VISIBLE);
                if (animatePop && changed) {
                    MotionKit.animatePop(rateCheckBadges[i]);
                }
            } else {
                rateCards[i].setBackground(roundBg(colorSubTile, 14, 0f, 0));
                MotionKit.animateTextColor(rateTitleViews[i], rateTitleViews[i].getCurrentTextColor(), colorTextPrimary);
                rateDescViews[i].setTextColor(colorTextSecondary);
                rateCheckBadges[i].setBackground(roundBg(Color.TRANSPARENT, 10, 1.4f, colorRingStroke));
                rateCheckIcons[i].setVisibility(View.GONE);
            }
        }
    }

    private void applyGlobalRateAndRefreshUi(int chosenRate) {
        applyInternalAndRefreshUi(chosenRate, true);
    }

    private void applyAndRefreshUi() {
        applyInternalAndRefreshUi(RefreshController.resolveEffectiveTargetRateId(this), false);
    }

    private void applyInternalAndRefreshUi(int targetRateId, boolean explicitGlobalTap) {
        refreshModeCardStyles(true);
        boolean strongLock = Prefs.isStrongLock(this);
        boolean disableAdfr = Prefs.isDisableAdfr(this);
        RefreshController.ApplyResult r = explicitGlobalTap
                ? RefreshController.apply(this, targetRateId, strongLock, disableAdfr)
                : RefreshController.applyCurrent(this);
        int effectiveRate = explicitGlobalTap
                ? targetRateId
                : RefreshController.resolveEffectiveTargetRateId(this);
        boolean hasVrr = RefreshController.hasVrrService();

        if (!r.ok) {
            if (needsWriteSettingsFallbackPermission()) {
                tvFeedback.setText("请先授予「修改系统设置」权限");
                Toast.makeText(this, "请授予「修改系统设置」权限", Toast.LENGTH_SHORT).show();
            } else {
                tvFeedback.setText(r.message);
                Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show();
            }
        } else if (r.pausedByPowerSave) {
            tvFeedback.setText(r.message);
        } else if (r.adfrPermissionMissing && disableAdfr && effectiveRate != Prefs.RATE_AUTO && hasVrr) {
            tvFeedback.setText(r.message + "（防静止掉帧可在「设置」中授权 Shizuku 或 Root）");
        } else {
            tvFeedback.setText(r.message);
        }

        if (r.ok && !r.pausedByPowerSave && effectiveRate != Prefs.RATE_AUTO) {
            RefreshController.verifyAndEscalateAsync(
                    this, getActiveDisplaySafe(), effectiveRate, strongLock, vr -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (vr.displayUnsupported) {
                            int capHz = vr.displayMaxHz > 0 ? vr.displayMaxHz : vr.liveHz;
                            tvFeedback.setText("当前屏幕最高 " + capHz + " Hz");
                        } else if (vr.verified && vr.escalated) {
                            tvFeedback.setText("已锁定 " + vr.targetHz + " Hz");
                        } else if (!vr.verified) {
                            if (vr.systemCapped60) {
                                tvFeedback.setText("系统当前设为标准 60Hz，请前往系统显示设置改为高刷或智能切换");
                            } else {
                                tvFeedback.setText("实测为 " + vr.liveHz + " Hz（可在「设置 → 设备信息」复制诊断反馈）");
                            }
                        }
                        updateLiveDisplayReadout();
                    });
        }
        updateLiveDisplayReadout();
        handler.postDelayed(this::updateLiveDisplayReadout, 120);
        handler.postDelayed(this::updateLiveDisplayReadout, 450);
    }

    private void setStatusPill(String text, int textColor, int bgColor) {
        if (tvStatusPill == null) return;
        tvStatusPill.setText(text);
        tvStatusPill.setTextColor(textColor);
        tvStatusPill.setBackground(roundBg(bgColor, 16, 0f, 0));
    }

    private void showHeroBanner(String text, boolean isAlert, View.OnClickListener onClick) {
        if (tvPowerSaveBanner == null) return;
        tvPowerSaveBanner.setText(text);
        tvPowerSaveBanner.setTextColor(isAlert ? colorAmberText : colorInfoText);
        tvPowerSaveBanner.setBackground(roundBg(isAlert ? colorAmberBg : colorInfoBg, 12, 0, 0));
        if (onClick != null) {
            tvPowerSaveBanner.setClickable(true);
            tvPowerSaveBanner.setOnClickListener(onClick);
        } else {
            tvPowerSaveBanner.setOnClickListener(null);
            tvPowerSaveBanner.setClickable(false);
        }
        MotionKit.setVisibleAnimated(tvPowerSaveBanner, true);
    }

    private void hideHeroBanner() {
        if (tvPowerSaveBanner == null) return;
        tvPowerSaveBanner.setOnClickListener(null);
        tvPowerSaveBanner.setClickable(false);
        MotionKit.setVisibleAnimated(tvPowerSaveBanner, false);
    }

    private void updateLiveDisplayReadout() {
        Display d = getActiveDisplaySafe();
        int liveHz = 0;
        String screenSummary = "--";
        if (d != null) {
            float liveRateF = d.getRefreshRate();
            Display.Mode mode = null;
            try {
                mode = d.getMode();
            } catch (Throwable ignored) {}
            if (liveRateF > 0.5f && liveRateF < 500f) {
                liveHz = Math.round(liveRateF);
            } else if (mode != null) {
                liveHz = Math.round(mode.getRefreshRate());
            }
            if (liveHz > 0) {
                if (liveHz != lastDisplayedHz) {
                    MotionKit.animateHzNumber(tvLiveHz, lastDisplayedHz, liveHz);
                    lastDisplayedHz = liveHz;
                }
                tvTopBarHz.setText(liveHz + " Hz");
            }
            if (mode != null) {
                String form = DeviceProfile.describeScreenFormFactor(this, d, isInMultiWindowMode());
                screenSummary = form + " · " + mode.getPhysicalWidth() + "×" + mode.getPhysicalHeight();
            }
        }

        float displayMaxHzF = DeviceProfile.getDisplayMaxHz(d);
        int displayMaxHz = Math.round(displayMaxHzF);
        boolean is60HzOnlyPanel = (displayMaxHz > 0 && displayMaxHz <= 61);

        int target = Prefs.getTargetRateId(this);
        float targetHzF = Prefs.getHzForRateId(target);
        int targetHz = Math.round(targetHzF);
        boolean strong = Prefs.isStrongLock(this);
        boolean paused = RefreshController.isPausedByPowerSave(this);
        boolean hasVrr = RefreshController.hasVrrService();
        int adfrState = hasVrr ? RefreshController.getCurrentAdfrShutdownState(this) : 0;
        int factoryMode = hasVrr ? RefreshController.getCurrentAdfrFactoryMode(this) : 0;
        boolean zeroDropOn = hasVrr && (adfrState == 3 && factoryMode == 1);

        boolean needWriteSettingsBanner = needsWriteSettingsFallbackPermission();
        boolean displayPhysicallyCapped = (target != Prefs.RATE_AUTO && targetHzF > 0f && d != null
                && !DeviceProfile.isTargetHzSupportedOnDisplay(d, targetHzF));
        int activeAppRule = RefreshController.getActiveAppRuleOverride(this);
        boolean splitAppOverrideActive = (isInMultiWindowMode()
                && activeAppRule != Prefs.RULE_FOLLOW_GLOBAL && activeAppRule != target);

        boolean rateMismatchNow = (!displayPhysicallyCapped && !splitAppOverrideActive
                && target != Prefs.RATE_AUTO && targetHz > 0 && liveHz > 0
                && Math.abs(liveHz - targetHz) > 3);
        boolean capped60 = (rateMismatchNow && targetHz > 61 && RefreshController.isSystemCappedAt60Hz(this));
        boolean verifyFailed = (rateMismatchNow && RefreshController.isLastVerifyMismatch());
        boolean cappedBelowTarget = (rateMismatchNow && !capped60
                && (RefreshController.isSystemCappedBelowTarget(this, targetHzF)
                || (verifyFailed && targetHz > 122 && liveHz >= 115 && liveHz <= 125)));

        if (needWriteSettingsBanner) {
            setStatusPill(target == Prefs.RATE_AUTO ? "系统自动" : "需授权设置",
                    target == Prefs.RATE_AUTO ? colorTextSecondary : colorAmberText,
                    target == Prefs.RATE_AUTO ? colorPillInactive : colorAmberBg);
            showHeroBanner("轻触授予「修改系统设置」权限即可解锁刷新率控制 ›", true, v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                openWriteSettingsPermission();
            });
        } else if (target == Prefs.RATE_AUTO) {
            setStatusPill("系统自动", colorTextSecondary, colorPillInactive);
            if (is60HzOnlyPanel) {
                showHeroBanner("当前屏幕硬件最高 " + displayMaxHz + " Hz", false, null);
            } else {
                hideHeroBanner();
            }
        } else if (paused) {
            setStatusPill("省电已暂停", colorAmberText, colorAmberBg);
            showHeroBanner("省电模式下已自动暂停高刷，退出省电后恢复 " + Prefs.rateLabel(target), true, null);
        } else if (displayPhysicallyCapped) {
            int capHz = displayMaxHz > 0 ? displayMaxHz : liveHz;
            setStatusPill("当前屏最高 " + capHz + "Hz", colorInfoText, colorInfoBg);
            showHeroBanner("当前屏幕最高 " + capHz + " Hz，切回高刷屏后自动恢复 " + targetHz + " Hz", false, null);
        } else if (capped60) {
            setStatusPill("受系统 60Hz 限制", colorAmberText, colorAmberBg);
            showHeroBanner("系统当前设为标准 60Hz，轻触前往显示设置改为智能切换或高 ›", true, v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                openDisplaySettings();
            });
        } else if (cappedBelowTarget) {
            int ceilingHz = RefreshController.getSystemCeilingHz(this, targetHzF);
            int shownCap = ceilingHz > 0 ? ceilingHz : liveHz;
            setStatusPill("受 " + shownCap + "Hz 上限限制", colorAmberText, colorAmberBg);
            showHeroBanner("目标 " + targetHz + " Hz 当前受系统上限或调光限制，轻触前往显示设置检查 ›", true, v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                openDisplaySettings();
            });
        } else if (verifyFailed) {
            setStatusPill("未生效 · " + liveHz + "Hz", colorAmberText, colorAmberBg);
            showHeroBanner("实测仍为 " + liveHz + " Hz，轻触复制诊断信息反馈 ›", true, v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                copyDiagnosticReport();
            });
        } else {
            String pill = (strong ? "强锁 " : "已锁 ") + Prefs.shortRateLabel(target);
            setStatusPill(pill, colorAccent, colorAccentSoft);
            if (is60HzOnlyPanel) {
                showHeroBanner("当前屏幕硬件最高 " + displayMaxHz + " Hz", false, null);
            } else if (splitAppOverrideActive) {
                showHeroBanner("分屏应用已配置独立规则（" + Prefs.ruleBadgeLabel(activeAppRule) + "）", false, null);
            } else {
                hideHeroBanner();
            }
        }

        if (tvDisplaySummary != null) {
            String extra = "";
            if (zeroDropOn) {
                extra = " · 已开启防掉帧";
            } else if (RefreshController.isPowerSaveActive(this)) {
                extra = " · 省电中";
            }
            tvDisplaySummary.setText(screenSummary + extra);
        }
        if (activeTab == TAB_ENHANCE) {
            updateEnhanceSectionStatus();
        } else if (activeTab == TAB_SETTINGS) {
            updateAuthSectionStatus();
        }
    }

    private void requestAddQsTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "请下拉控制中心点击编辑，手动拖入「丝滑喵」磁贴", Toast.LENGTH_LONG).show();
            return;
        }
        Api33TileHelper.requestAddTile(this);
    }

    private static final class Api33TileHelper {
        static void requestAddTile(Activity activity) {
            try {
                android.app.StatusBarManager sbm = activity.getSystemService(android.app.StatusBarManager.class);
                if (sbm == null) {
                    Toast.makeText(activity, "请从下拉控制中心右上角手动添加「丝滑喵」磁贴", Toast.LENGTH_LONG).show();
                    return;
                }
                sbm.requestAddTileService(
                        new ComponentName(activity, RefreshTileService.class),
                        activity.getString(R.string.tile_label),
                        Icon.createWithResource(activity, R.drawable.ic_qs_hz),
                        activity.getMainExecutor(),
                        resultCode -> {
                            if (resultCode == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                Toast.makeText(activity, "已添加到控制中心", Toast.LENGTH_SHORT).show();
                            } else if (resultCode == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                Toast.makeText(activity, "控制中心已添加该磁贴", Toast.LENGTH_SHORT).show();
                            }
                        });
            } catch (Throwable t) {
                Toast.makeText(activity, "请从下拉控制中心右上角手动添加「丝滑喵」磁贴", Toast.LENGTH_LONG).show();
            }
        }
    }
}
