package com.hzlock.coloros;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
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
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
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
import com.hzlock.coloros.ui.BrightnessGuardService;
import com.hzlock.coloros.ui.BrightnessLockController;
import com.hzlock.coloros.ui.BrightnessTileService;
import com.hzlock.coloros.ui.DeviceCompatActivity;
import com.hzlock.coloros.ui.FpsChartView;
import com.hzlock.coloros.ui.FpsOverlayService;
import com.hzlock.coloros.ui.FpsSessionStore;
import com.hzlock.coloros.ui.HyperUiKit;
import com.hzlock.coloros.ui.PlatformRuntime;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String GITHUB_REPO_URL = "https://github.com/TingYuNya/SmoothNya";
    private static final String AUTHOR_NAME = "TingYuNya";

    // 4-Tab Floating Capsule Bottom Navigation: Refresh · Brightness · Monitor · Settings
    private static final String STATE_ACTIVE_TAB = "smoothnya_active_tab";
    private static final int TAB_REFRESH = 0;
    private static final int TAB_BRIGHTNESS = 1;
    private static final int TAB_MONITOR = 2;
    private static final int TAB_SETTINGS = 3;
    private static final int TAB_COUNT = 4;

    // Mode grid column styles: 1-col (narrow split), 2-col (phone/cover), 4-col (unfolded/tablet)
    private static final int GRID_COLS_1 = 1;
    private static final int GRID_COLS_2 = 2;
    private static final int GRID_COLS_4 = 4;

    // Silky overshoot spring curve for sliding capsule indicator
    private static final Interpolator CAPSULE_SPRING = new PathInterpolator(0.22f, 1.08f, 0.36f, 1f);

    private DisplayManager displayManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    // Root FrameLayout (content column + subtle bottom fade scrim + animated floating capsule)
    private FrameLayout rootView;
    private LinearLayout mainColumn;
    private LinearLayout topBarWrap;
    private LinearLayout topBar;
    private ScrollView scrollView;
    private LinearLayout contentContainer;
    private LinearLayout pageHeaderBlock;
    private LinearLayout tabBodyHost;
    private View bottomScrim;

    // Animated Floating Capsule Navigation Bar
    private FrameLayout floatingNavCapsule;
    private FrameLayout navCapsuleTrack;
    private View navIndicatorPill;
    private final LinearLayout[] navTabItems = new LinearLayout[TAB_COUNT];
    private final ImageView[] navTabIcons = new ImageView[TAB_COUNT];
    private final TextView[] navTabLabels = new TextView[TAB_COUNT];
    private ValueAnimator navSlideAnimator;
    private int activeTab = TAB_REFRESH;
    private int mountedTab = -1;
    private boolean activityResumed = false;

    // Tab body containers
    private LinearLayout secRefreshTab;
    private LinearLayout secBrightnessTab;
    private LinearLayout secMonitorTab;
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

    // Tab 1 (Brightness) controls
    private static final int[] BRIGHTNESS_PRESETS = new int[]{30, 50, 80, 100};
    private static final int[] SCALE_OVERRIDE_VALUES = new int[]{0, 255, 1023, 2047, 4095, 8191, 16383};
    private TextView tvBrightnessHeroVal;
    private TextView tvBrightnessHeroPill;
    private TextView tvBrightnessHeroSummary;
    private HyperSwitch swBrightnessLock;
    private TextView tvBrightnessLockSub;
    private TextView tvBrightnessPercent;
    private SeekBar sbBrightness;
    private TextView tvBrightnessGuardNote;
    private HyperSwitch swBrightnessHwReinforce;
    private HyperSwitch swBrightnessOverlayGuard;
    private HyperSwitch swBrightnessDisableExtraDim;
    private TextView tvBrightnessScaleHint;
    private TextView tvBrightnessDiagLine;
    private final TextView[] brightnessPresetChips = new TextView[BRIGHTNESS_PRESETS.length];
    private boolean pendingBrightnessLockAfterPerm = false;
    private boolean pendingBrightnessOverlayAfterPerm = false;
    private boolean updatingBrightnessSeekbar = false;
    private boolean brightnessSeekbarDragging = false;
    private int lastSentDragPercent = -1;

    // Tab 1 (Monitor: Live FPS HUD + Curve + Recorder + History Export)
    private TextView tvMonitorBigFps;
    private TextView tvMonitorSub;
    private TextView btnRecordToggle;
    private FpsChartView dashboardChart;
    private TextView tvKpiAvg;
    private TextView tvKpiLow1;
    private TextView tvKpiMin;
    private TextView tvKpiTemp;
    private LinearLayout historyActionBar;
    private HyperSwitch swFpsOverlay;
    private HyperSwitch swHudCurve;
    private HyperSwitch swHudTemp;
    private LinearLayout historyListContainer;
    private List<FpsSessionStore.SessionRecord> savedSessions = Collections.emptyList();
    private FpsSessionStore.SessionRecord inspectedSession = null; // null = live monitoring mode
    private Boolean lastRenderedRecState = null;

    // Tab 2 (Settings) controls
    private TextView tvAuthModeBanner;
    private TextView tvShizukuHint;
    private TextView tvSecureGrantHint;
    private HyperSwitch swRootAuth;
    private HyperSwitch swTileCycle;
    private HyperSwitch swBootRestore;

    // HyperOS 2 Clean Palette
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
            if (activeTab == TAB_BRIGHTNESS && !brightnessSeekbarDragging) {
                refreshBrightnessLockUi();
            } else if (activeTab == TAB_MONITOR && FpsOverlayService.isRecording()) {
                updateMonitorHeaderAndControls();
            }
            handler.postDelayed(this, 450);
        }
    };

    private final FpsOverlayService.TelemetryListener fpsListener =
            (latest, liveWindow, recording) -> runOnUiThread(() -> {
                if (activeTab == TAB_MONITOR && inspectedSession == null) {
                    renderLiveMonitorSample(latest, liveWindow, recording);
                }
            });

    private final BrightnessGuardService.GuardListener brightnessGuardListener =
            (locked, targetFloat, interceptCount, thermalCap, channels) ->
                    runOnUiThread(() -> {
                        refreshBrightnessLockUi();
                        updateLiveDisplayReadout();
                    });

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
        if (activeTab == TAB_MONITOR && inspectedSession != null) {
            inspectedSession = null;
            refreshMonitorTabFull();
            return;
        }
        if (activeTab != TAB_REFRESH) {
            selectTab(TAB_REFRESH, true);
            return;
        }
        super.onBackPressed();
    }

    private void mountUi(boolean playEntrance) {
        lastDensity = getResources().getDisplayMetrics().density;
        lastFontScale = getResources().getConfiguration().fontScale;
        mountedTab = -1;
        lastRenderedRecState = null;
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
        updateAuthSectionStatus();
        updateLiveDisplayReadout();
        reloadSavedSessionsAsync();

        updateTabHeaderAndCapsuleImmediate();
        mountActiveTabBody();
        applyResponsiveLayout(initW, false);

        if (playEntrance && !initialEntrancePlayed) {
            initialEntrancePlayed = true;
            MotionKit.animateInitialEntrance(new View[]{pageHeaderBlock, tabBodyHost}, this);
        }
    }

    @Override
    protected void onDestroy() {
        if (navSlideAnimator != null) {
            navSlideAnimator.cancel();
        }
        FpsOverlayService.removeListener(fpsListener);
        FpsOverlayService.setDashboardWatching(this, false);
        BrightnessGuardService.removeListener(brightnessGuardListener);
        bgExec.shutdownNow();
        ShizukuBridge.removeListener(shizukuListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        applySystemBarAppearance();
        if (displayManager != null) {
            displayManager.registerDisplayListener(displayListener, handler);
        }
        registerPowerSaveWatchers();
        PowerSaveWatcherJobService.syncSchedule(this);
        rebuildRateGridIfNeeded(false);
        syncControlsFromPrefs();
        updateAppRulesRowStatus();
        updateAuthSectionStatus();
        updateLiveDisplayReadout();
        syncDashboardWatchingState();
        FpsOverlayService.addListener(fpsListener);
        BrightnessGuardService.addListener(brightnessGuardListener);
        if (pendingBrightnessLockAfterPerm
                && (BrightnessLockController.canWriteSystemSettings(this)
                || BrightnessLockController.hasPrivilegedShell(this))) {
            pendingBrightnessLockAfterPerm = false;
            BrightnessGuardService.startOrUpdate(
                    this, Prefs.getBrightnessTargetFloat(this), Prefs.getBrightnessTargetRawInt(this));
            Toast.makeText(this, "已开启亮度锁定（实时防自动与后台偷降）", Toast.LENGTH_SHORT).show();
        } else if (Prefs.isBrightnessLockEnabled(this)
                && !BrightnessGuardService.isRunning()
                && (BrightnessLockController.canWriteSystemSettings(this)
                || BrightnessLockController.hasPrivilegedShell(this))) {
            BrightnessGuardService.startOrUpdate(
                    this, Prefs.getBrightnessTargetFloat(this), Prefs.getBrightnessTargetRawInt(this));
        }
        if (pendingBrightnessOverlayAfterPerm && Settings.canDrawOverlays(this)) {
            pendingBrightnessOverlayAfterPerm = false;
            Prefs.setBrightnessOverlayGuardEnabled(this, true);
            BrightnessGuardService.refreshGuardOptions(this);
            Toast.makeText(this, "已开启防应用窗口降亮锚点", Toast.LENGTH_SHORT).show();
        }
        refreshBrightnessLockUi();
        if (activeTab == TAB_MONITOR) {
            reloadSavedSessionsAsync();
            refreshMonitorTabFull();
        }
        if (rootView != null && rootView.getWidth() > 0) {
            applyResponsiveLayout(rootView.getWidth(), false);
        }
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
        handler.removeCallbacks(ticker);
        FpsOverlayService.removeListener(fpsListener);
        FpsOverlayService.setDashboardWatching(this, false);
        BrightnessGuardService.removeListener(brightnessGuardListener);
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
        }
        unregisterPowerSaveWatchers();
    }

    private void syncDashboardWatchingState() {
        boolean watch = activityResumed && (activeTab == TAB_MONITOR);
        FpsOverlayService.setDashboardWatching(this, watch);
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

    private void onDisplayEnvironmentChanged() {
        rebuildRateGridIfNeeded(false);
        if (rootView != null && rootView.getWidth() > 0) {
            int curW = rootView.getWidth();
            if (curW != lastAppliedWidthPx) {
                boolean widthChanged = (lastAppliedWidthPx > 0 && Math.abs(curW - lastAppliedWidthPx) > dp(40));
                applyResponsiveLayout(curW, widthChanged);
            }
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
    // UI Construction (Root FrameLayout + Scroll Body + Animated Floating Capsule)
    // =========================================================================

    private View buildUi() {
        rootView = new FrameLayout(this);
        rootView.setBackgroundColor(colorBg);

        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setBackgroundColor(colorBg);
        rootView.addView(mainColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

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
        contentContainer.setPadding(dp(16), dp(2), dp(16), dp(98));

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

        tabBodyHost = new LinearLayout(this);
        tabBodyHost.setOrientation(LinearLayout.VERTICAL);
        contentContainer.addView(tabBodyHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildRefreshTab();
        buildBrightnessTab();
        buildMonitorTab();
        buildSettingsTab();

        scrollView.addView(contentContainer);

        // Subtle compact bottom fade scrim (keeps toggles crisp without gray veiling)
        bottomScrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, (colorBg & 0x00FFFFFF) | 0x66000000, (colorBg & 0x00FFFFFF) | 0xD8000000});
        bottomScrim.setBackground(scrimBg);
        bottomScrim.setClickable(false);
        bottomScrim.setFocusable(false);
        rootView.addView(bottomScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM));

        // Animated Sliding-Pill Floating Capsule Navigation Bar
        buildFloatingNavCapsule();
        FrameLayout.LayoutParams capLp = new FrameLayout.LayoutParams(
                dp(324), dp(62), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        capLp.bottomMargin = dp(14);
        rootView.addView(floatingNavCapsule, capLp);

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

    /**
     * Floating Capsule with a single real sliding active indicator pill that glides smoothly
     * across tabs with spring overshoot + subtle elastic stretch + icon bounce + color crossfade.
     */
    private void buildFloatingNavCapsule() {
        floatingNavCapsule = new FrameLayout(this);
        floatingNavCapsule.setPadding(dp(6), dp(5), dp(6), dp(5));
        floatingNavCapsule.setBackground(roundBg(colorCapsuleBg, 31, 0.9f, colorCapsuleStroke));
        floatingNavCapsule.setElevation(dpf(12));
        floatingNavCapsule.setClipToOutline(true);
        if (Build.VERSION.SDK_INT >= 28) {
            floatingNavCapsule.setOutlineAmbientShadowColor(darkMode ? 0x66000000 : 0x26000000);
            floatingNavCapsule.setOutlineSpotShadowColor(darkMode ? 0x88000000 : 0x30000000);
        }

        navCapsuleTrack = new FrameLayout(this);
        floatingNavCapsule.addView(navCapsuleTrack, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer A: Sliding liquid-capsule active pill
        navIndicatorPill = new View(this);
        navIndicatorPill.setBackground(roundBg(colorAccentSoft, 26, 0f, 0));
        navCapsuleTrack.addView(navIndicatorPill, new FrameLayout.LayoutParams(
                dp(88), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.CENTER_VERTICAL));

        // Keep sliding pill width & X synced whenever capsule resizes (phone <-> unfolded)
        navCapsuleTrack.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
            int trackW = r - l;
            if (trackW > 0) {
                int slotW = trackW / TAB_COUNT;
                ViewGroup.LayoutParams pLp = navIndicatorPill.getLayoutParams();
                if (pLp.width != slotW) {
                    pLp.width = slotW;
                    navIndicatorPill.setLayoutParams(pLp);
                }
                if (navSlideAnimator == null || !navSlideAnimator.isRunning()) {
                    navIndicatorPill.setTranslationX(activeTab * (float) slotW);
                }
            }
        });

        // Layer B: 4 Equal-Width Interactive Tab Buttons
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        navCapsuleTrack.addView(tabRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final String[] labels = new String[]{"刷新率", "亮度", "监控", "设置"};
        final int[] icons = new int[]{
                R.drawable.ic_qs_hz,         // Iconic SmoothNya cat-ear headphone Hz tile emblem!
                R.drawable.ic_nav_brightness,
                R.drawable.ic_nav_monitor,
                R.drawable.ic_nav_settings
        };
        final int[] iconSizesDp = new int[]{21, 20, 20, 19};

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
            int sz = dp(iconSizesDp[i]);
            item.addView(iv, new LinearLayout.LayoutParams(sz, sz));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(10.5f);
            tv.setSingleLine(true);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = dp(2);
            item.addView(tv, tvLp);

            MotionKit.attachPressFeedback(item, 0.91f);
            item.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                selectTab(tabIdx, true);
            });

            navTabItems[i] = item;
            navTabIcons[i] = iv;
            navTabLabels[i] = tv;
            tabRow.addView(item, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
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
        final int prevTab = activeTab;
        activeTab = tabIndex;

        updateHeaderTextForTab();
        animateCapsuleTransition(prevTab, activeTab, animate);
        mountActiveTabBody();
        if (scrollView != null) {
            scrollView.scrollTo(0, 0);
        }
        updateTopBarScrollAlpha(0);
        syncDashboardWatchingState();

        if (activeTab == TAB_BRIGHTNESS) {
            refreshBrightnessLockUi();
        } else if (activeTab == TAB_MONITOR) {
            reloadSavedSessionsAsync();
            refreshMonitorTabFull();
        } else if (activeTab == TAB_SETTINGS) {
            updateAuthSectionStatus();
        }
        updateLiveDisplayReadout();

        // Directional spatial page transition (slides cleanly in the direction of tab travel)
        if (animate && tabBodyHost != null) {
            tabBodyHost.animate().cancel();
            if (MotionKit.isReducedMotion(this)) {
                tabBodyHost.setAlpha(0.75f);
                tabBodyHost.setTranslationX(0f);
                tabBodyHost.setTranslationY(0f);
                tabBodyHost.animate().alpha(1f).setDuration(110).start();
            } else {
                float dir = (activeTab > prevTab) ? 1f : -1f;
                tabBodyHost.setAlpha(0f);
                tabBodyHost.setTranslationX(dir * dpf(14));
                tabBodyHost.setTranslationY(0f);
                tabBodyHost.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(210)
                        .setInterpolator(MotionKit.EXPO_OUT)
                        .start();
            }
        }
    }

    private void animateCapsuleTransition(int fromTab, int toTab, boolean animate) {
        if (navIndicatorPill == null || navCapsuleTrack == null) return;
        if (navSlideAnimator != null) {
            navSlideAnimator.cancel();
            navSlideAnimator = null;
        }

        int trackW = navCapsuleTrack.getWidth();
        float slotW = trackW > 0 ? (trackW / (float) TAB_COUNT) : dp(90);
        float targetX = toTab * slotW;
        boolean reduced = !animate || MotionKit.isReducedMotion(this) || trackW <= 0;

        if (reduced) {
            navIndicatorPill.setTranslationX(targetX);
            navIndicatorPill.setScaleX(1f);
            navIndicatorPill.setScaleY(1f);
            applyStaticTabColors();
            return;
        }

        final float startX = navIndicatorPill.getTranslationX();
        final ArgbEvaluator argb = new ArgbEvaluator();
        final int activeCol = colorAccent;
        final int inactiveCol = colorTextSecondary;

        // Immediately set non-involved tabs cleanly to inactive
        for (int i = 0; i < TAB_COUNT; i++) {
            if (i != fromTab && i != toTab) {
                setTabVisualColor(i, inactiveCol, false);
            }
        }

        // Elastic icon bounce on target tab
        ImageView targetIcon = navTabIcons[toTab];
        if (targetIcon != null) {
            targetIcon.animate().cancel();
            targetIcon.setScaleX(0.82f);
            targetIcon.setScaleY(0.82f);
            targetIcon.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(250)
                    .setInterpolator(CAPSULE_SPRING)
                    .start();
        }
        ImageView prevIcon = navTabIcons[fromTab];
        if (prevIcon != null) {
            prevIcon.animate().cancel();
            prevIcon.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
        }

        navSlideAnimator = ValueAnimator.ofFloat(0f, 1f);
        navSlideAnimator.setDuration(265);
        navSlideAnimator.setInterpolator(CAPSULE_SPRING);
        navSlideAnimator.addUpdateListener(anim -> {
            float eased = (float) anim.getAnimatedValue();
            float rawFrac = anim.getAnimatedFraction();
            navIndicatorPill.setTranslationX(startX + (targetX - startX) * eased);

            // Subtle liquid droplet stretch mid-flight, settles cleanly at 1.0
            float wave = (float) Math.sin(Math.PI * Math.min(1f, Math.max(0f, rawFrac)));
            navIndicatorPill.setScaleX(1f + 0.085f * wave);
            navIndicatorPill.setScaleY(1f - 0.035f * wave);

            float colorT = Math.min(1f, Math.max(0f, rawFrac * 1.25f));
            int toCol = (int) argb.evaluate(colorT, inactiveCol, activeCol);
            int fromCol = (int) argb.evaluate(colorT, activeCol, inactiveCol);
            setTabVisualColor(toTab, toCol, colorT >= 0.4f);
            setTabVisualColor(fromTab, fromCol, colorT < 0.4f);
        });
        navSlideAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                navIndicatorPill.setScaleX(1f);
                navIndicatorPill.setScaleY(1f);
                applyStaticTabColors();
            }
        });
        navSlideAnimator.start();
    }

    private void updateTabHeaderAndCapsuleImmediate() {
        updateHeaderTextForTab();
        applyStaticTabColors();
        if (navCapsuleTrack != null && navIndicatorPill != null && navCapsuleTrack.getWidth() > 0) {
            float slotW = navCapsuleTrack.getWidth() / (float) TAB_COUNT;
            navIndicatorPill.setTranslationX(activeTab * slotW);
        }
    }

    private void updateHeaderTextForTab() {
        if (tvLargeTitle == null || tvTopBarTitle == null || tvSub == null) return;
        switch (activeTab) {
            case TAB_BRIGHTNESS:
                tvLargeTitle.setText("亮度锁定");
                tvTopBarTitle.setText("亮度锁定");
                tvSub.setText("HLG 感知校准 · 实时拦截自动与后台偷降亮度");
                break;
            case TAB_MONITOR:
                tvLargeTitle.setText("帧率监控");
                tvTopBarTitle.setText("帧率监控");
                tvSub.setText("实时 FPS 悬浮窗 · 动态波形曲线 · 历史录制与 CSV 导出");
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

    private void applyStaticTabColors() {
        for (int i = 0; i < TAB_COUNT; i++) {
            boolean selected = (i == activeTab);
            setTabVisualColor(i, selected ? colorAccent : colorTextSecondary, selected);
        }
    }

    private void setTabVisualColor(int idx, int color, boolean mediumWeight) {
        if (idx < 0 || idx >= TAB_COUNT) return;
        if (navTabIcons[idx] != null) {
            navTabIcons[idx].setImageTintList(ColorStateList.valueOf(color));
        }
        if (navTabLabels[idx] != null) {
            navTabLabels[idx].setTextColor(color);
            navTabLabels[idx].setTypeface(Typeface.create(
                    mediumWeight ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        }
    }

    private void mountActiveTabBody() {
        if (tabBodyHost == null || mountedTab == activeTab) return;
        mountedTab = activeTab;
        tabBodyHost.removeAllViews();
        switch (activeTab) {
            case TAB_BRIGHTNESS:
                tabBodyHost.addView(secBrightnessTab);
                break;
            case TAB_MONITOR:
                tabBodyHost.addView(secMonitorTab);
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
    // Tab 0: Refresh Rate (Clean, Zero Jargon, Beginner-Friendly)
    // =========================================================================

    private void buildRefreshTab() {
        secRefreshTab = new LinearLayout(this);
        secRefreshTab.setOrientation(LinearLayout.VERTICAL);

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
    // Tab 1: Brightness Lock (HLG Perceptual Curve, Anti-Stealth-Dim & Calibration)
    // =========================================================================

    private void buildBrightnessTab() {
        secBrightnessTab = new LinearLayout(this);
        secBrightnessTab.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Live Brightness Hero Readout (mirrors Tab 0 Hero visual hierarchy)
        LinearLayout bHero = createHyperCard();
        bHero.setPadding(dp(20), dp(18), dp(20), dp(16));

        LinearLayout bHeroTop = new LinearLayout(this);
        bHeroTop.setOrientation(LinearLayout.HORIZONTAL);
        bHeroTop.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout bValGroup = new LinearLayout(this);
        bValGroup.setOrientation(LinearLayout.HORIZONTAL);
        bValGroup.setGravity(Gravity.BOTTOM);

        tvBrightnessHeroVal = new TextView(this);
        tvBrightnessHeroVal.setText("--");
        tvBrightnessHeroVal.setTextSize(46);
        tvBrightnessHeroVal.setSingleLine(true);
        tvBrightnessHeroVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvBrightnessHeroVal.setFontFeatureSettings("tnum");
        tvBrightnessHeroVal.setTextColor(colorTextPrimary);
        bValGroup.addView(tvBrightnessHeroVal);

        TextView tvPctUnit = new TextView(this);
        tvPctUnit.setText(" %");
        tvPctUnit.setTextSize(16);
        tvPctUnit.setSingleLine(true);
        tvPctUnit.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams pctUnitLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pctUnitLp.bottomMargin = dp(6);
        bValGroup.addView(tvPctUnit, pctUnitLp);

        bHeroTop.addView(bValGroup);
        bHeroTop.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1, 1f));

        tvBrightnessHeroPill = new TextView(this);
        tvBrightnessHeroPill.setText("未锁定");
        tvBrightnessHeroPill.setTextSize(12.5f);
        tvBrightnessHeroPill.setSingleLine(true);
        tvBrightnessHeroPill.setEllipsize(TextUtils.TruncateAt.END);
        tvBrightnessHeroPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvBrightnessHeroPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        bHeroTop.addView(tvBrightnessHeroPill);

        bHero.addView(bHeroTop);

        tvBrightnessHeroSummary = new TextView(this);
        tvBrightnessHeroSummary.setText("正在读取当前屏幕亮度与面板满程…");
        tvBrightnessHeroSummary.setTextSize(12.5f);
        tvBrightnessHeroSummary.setSingleLine(true);
        tvBrightnessHeroSummary.setEllipsize(TextUtils.TruncateAt.END);
        tvBrightnessHeroSummary.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams bSumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bSumLp.topMargin = dp(8);
        bHero.addView(tvBrightnessHeroSummary, bSumLp);

        secBrightnessTab.addView(bHero, cardMargin(0, 14));

        // Card 2: Lock Switch + HLG Slider + Sync Current + Quick Presets
        secBrightnessTab.addView(createSectionHeader("亮度控制与锁定"));
        LinearLayout lockCard = createHyperCard();

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(dp(18), dp(14), dp(18), dp(14));
        topRow.setMinimumHeight(dp(64));
        topRow.setBackground(hyperRowRipple(true, false));

        LinearLayout topTexts = new LinearLayout(this);
        topTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ttLp.rightMargin = dp(14);
        topTexts.setLayoutParams(ttLp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("锁定屏幕亮度");
        tvTitle.setTextSize(15.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(colorTextPrimary);
        topTexts.addView(tvTitle);

        tvBrightnessLockSub = new TextView(this);
        tvBrightnessLockSub.setText("关闭自动亮度，实时拦截系统与后台偷降");
        tvBrightnessLockSub.setTextSize(12.5f);
        tvBrightnessLockSub.setLineSpacing(dpf(1.5f), 1f);
        tvBrightnessLockSub.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        topTexts.addView(tvBrightnessLockSub, subLp);

        topRow.addView(topTexts);

        swBrightnessLock = new HyperSwitch(this);
        swBrightnessLock.setTheme(darkMode, colorAccent);
        topRow.addView(swBrightnessLock);
        topRow.setOnClickListener(v -> swBrightnessLock.performClick());
        lockCard.addView(topRow);
        lockCard.addView(createHairlineDivider(18));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(12), dp(18), dp(14));

        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTargetLbl = new TextView(this);
        tvTargetLbl.setText("锁定目标");
        tvTargetLbl.setTextSize(13.5f);
        tvTargetLbl.setTextColor(colorTextSecondary);
        labelRow.addView(tvTargetLbl, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvBrightnessPercent = new TextView(this);
        tvBrightnessPercent.setText("70%");
        tvBrightnessPercent.setTextSize(15.5f);
        tvBrightnessPercent.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvBrightnessPercent.setFontFeatureSettings("tnum");
        tvBrightnessPercent.setTextColor(colorAccent);
        LinearLayout.LayoutParams pctLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pctLp.rightMargin = dp(10);
        labelRow.addView(tvBrightnessPercent, pctLp);

        TextView btnSyncCurrent = new TextView(this);
        btnSyncCurrent.setText("同步当前");
        btnSyncCurrent.setTextSize(12f);
        btnSyncCurrent.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btnSyncCurrent.setTextColor(colorAccent);
        btnSyncCurrent.setBackground(roundBg(colorAccentSoft, 12, 0f, 0));
        btnSyncCurrent.setPadding(dp(10), dp(5), dp(10), dp(5));
        btnSyncCurrent.setClickable(true);
        btnSyncCurrent.setFocusable(true);
        btnSyncCurrent.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            BrightnessLockController.CurrentBrightnessReading cur =
                    BrightnessLockController.readCurrentSystemBrightness(this);
            int pct = BrightnessLockController.floatToPercent(cur.perceptualFraction);
            onBrightnessTargetPicked(pct, cur.rawInt, true);
            Toast.makeText(this, "已无损同步当前亮度：" + pct + "%（原始值 " + cur.rawInt + "）", Toast.LENGTH_SHORT).show();
        });
        labelRow.addView(btnSyncCurrent);
        body.addView(labelRow);

        sbBrightness = new SeekBar(this);
        sbBrightness.setMax(95); // 5% .. 100% safe range
        sbBrightness.setProgressTintList(ColorStateList.valueOf(colorAccent));
        sbBrightness.setThumbTintList(ColorStateList.valueOf(colorAccent));
        sbBrightness.setProgressBackgroundTintList(
                ColorStateList.valueOf(darkMode ? 0xFF333842 : 0xFFE2E6EE));
        sbBrightness.setPadding(dp(6), dp(8), dp(6), dp(8));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = dp(4);
        sbLp.bottomMargin = dp(6);
        body.addView(sbBrightness, sbLp);

        sbBrightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (updatingBrightnessSeekbar) return;
                int pct = progress + 5;
                tvBrightnessPercent.setText(pct + "%");
                updateBrightnessPresetChipStyles(pct);
                if (fromUser) {
                    float f = BrightnessLockController.percentToFloat(pct);
                    Prefs.setBrightnessTargetFloat(MainActivity.this, f);
                    Prefs.setBrightnessTargetRawInt(MainActivity.this, -1);
                    if (Prefs.isBrightnessLockEnabled(MainActivity.this)
                            && Math.abs(pct - lastSentDragPercent) >= 2) {
                        lastSentDragPercent = pct;
                        BrightnessGuardService.startOrUpdate(MainActivity.this, f, -1);
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                brightnessSeekbarDragging = true;
                lastSentDragPercent = seekBar.getProgress() + 5;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                brightnessSeekbarDragging = false;
                int pct = seekBar.getProgress() + 5;
                lastSentDragPercent = pct;
                onBrightnessTargetPicked(pct, -1, false);
            }
        });

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < BRIGHTNESS_PRESETS.length; i++) {
            final int presetPct = BRIGHTNESS_PRESETS[i];
            TextView chip = new TextView(this);
            chip.setText(presetPct + "%");
            chip.setTextSize(12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setFontFeatureSettings("tnum");
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setPadding(dp(6), dp(7), dp(6), dp(7));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                onBrightnessTargetPicked(presetPct, -1, true);
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) cLp.leftMargin = dp(8);
            presetRow.addView(chip, cLp);
            brightnessPresetChips[i] = chip;
        }
        body.addView(presetRow);

        tvBrightnessGuardNote = new TextView(this);
        tvBrightnessGuardNote.setTextSize(11.5f);
        tvBrightnessGuardNote.setLineSpacing(dpf(1.8f), 1f);
        tvBrightnessGuardNote.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(10);
        body.addView(tvBrightnessGuardNote, noteLp);

        lockCard.addView(body);
        secBrightnessTab.addView(lockCard, cardMargin(0, 14));

        // Card 3: Anti-Stealth-Dim Protection Layers
        secBrightnessTab.addView(createSectionHeader("防偷降策略"));
        LinearLayout guardCard = createHyperCard();

        swBrightnessHwReinforce = new HyperSwitch(this);
        swBrightnessHwReinforce.setTheme(darkMode, colorAccent);
        guardCard.addView(createHyperSwitchRow(
                "底层硬件复核（Shizuku / Root）",
                "比对系统实际输出亮度并用 cmd display 强制拉回，专治不改系统设置的暗中降亮",
                swBrightnessHwReinforce, true, false));
        guardCard.addView(createHairlineDivider(18));

        swBrightnessOverlayGuard = new HyperSwitch(this);
        swBrightnessOverlayGuard.setTheme(darkMode, colorAccent);
        guardCard.addView(createHyperSwitchRow(
                "防应用窗口降亮",
                "挂载 1×1 透明不可触摸悬浮锚点（HLG 校准），压制视频或游戏应用强制拉暗当前窗口",
                swBrightnessOverlayGuard, false, false));
        guardCard.addView(createHairlineDivider(18));

        swBrightnessDisableExtraDim = new HyperSwitch(this);
        swBrightnessDisableExtraDim.setTheme(darkMode, colorAccent);
        guardCard.addView(createHyperSwitchRow(
                "锁定期间禁用极暗模式",
                "自动关闭系统「极暗 / 降低白点值」，解锁后还原（需持久权限或 Shizuku）",
                swBrightnessDisableExtraDim, false, true));

        secBrightnessTab.addView(guardCard, cardMargin(0, 14));

        // Card 4: Panel Scale Calibration, QS Tile & Honest Hardware Readout
        secBrightnessTab.addView(createSectionHeader("面板校准与快捷方式"));
        LinearLayout calCard = createHyperCard();

        View scaleRow = createHyperChevronRow(
                "面板亮度满程校准",
                "若滑块比例与系统亮度条偏差，可手动指定本机硬件满程（参考 Tideo 校准方案）",
                "自动",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    showBrightnessScaleDialog();
                },
                true, false);
        tvBrightnessScaleHint = (TextView) scaleRow.getTag();
        calCard.addView(scaleRow);
        calCard.addView(createHairlineDivider(18));

        calCard.addView(createHyperChevronRow(
                "添加亮度快捷磁贴",
                "在下拉控制中心一键锁定/解锁当前屏幕亮度",
                "添加",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    requestAddBrightnessQsTile();
                },
                false, false));
        calCard.addView(createHairlineDivider(18));

        tvBrightnessDiagLine = new TextView(this);
        tvBrightnessDiagLine.setTextSize(11.5f);
        tvBrightnessDiagLine.setLineSpacing(dpf(2f), 1f);
        tvBrightnessDiagLine.setTextColor(colorTextSecondary);
        tvBrightnessDiagLine.setPadding(dp(18), dp(12), dp(18), dp(14));
        tvBrightnessDiagLine.setText("底层诊断：授权 Shizuku / Root 并开启锁定后可实时查看硬件亮度输出与温控上限");
        calCard.addView(tvBrightnessDiagLine);

        secBrightnessTab.addView(calCard, cardMargin(0, 14));
    }

    private void showBrightnessScaleDialog() {
        BrightnessLockController.BrightnessRange curRange =
                BrightnessLockController.detectBrightnessRange(this);
        int curOverride = Prefs.getBrightnessScaleOverride(this);
        String[] labels = new String[]{
                "自动识别（当前：" + curRange.maxInt + "）",
                "255（标准 AOSP 8-bit）",
                "1023（10-bit 面板）",
                "2047（11-bit 面板）",
                "4095（常见 ColorOS / HyperOS 12-bit）",
                "8191（旗舰高阶 13-bit 面板）",
                "16383（14-bit 面板）"
        };
        int checked = 0;
        for (int i = 0; i < SCALE_OVERRIDE_VALUES.length; i++) {
            if (SCALE_OVERRIDE_VALUES[i] == curOverride) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("面板亮度满程校准")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    int chosen = SCALE_OVERRIDE_VALUES[which];
                    Prefs.setBrightnessScaleOverride(this, chosen);
                    Prefs.setBrightnessTargetRawInt(this, -1);
                    if (Prefs.isBrightnessLockEnabled(this)) {
                        BrightnessGuardService.refreshGuardOptions(this);
                    }
                    refreshBrightnessLockUi();
                    Toast.makeText(
                            this,
                            chosen == 0 ? "已切回自动识别满程" : ("已设置面板满程为 " + chosen),
                            Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void onBrightnessLockToggled(boolean enable) {
        if (enable) {
            boolean canControl = BrightnessLockController.canWriteSystemSettings(this)
                    || BrightnessLockController.hasPrivilegedShell(this);
            if (!canControl) {
                if (swBrightnessLock != null) {
                    swBrightnessLock.setOnCheckedChangeListener(null);
                    swBrightnessLock.setChecked(false, false);
                    swBrightnessLock.setOnCheckedChangeListener((sw, c) -> onBrightnessLockToggled(c));
                }
                pendingBrightnessLockAfterPerm = true;
                new AlertDialog.Builder(this)
                        .setTitle("需要「修改系统设置」权限")
                        .setMessage("锁定屏幕亮度需要修改系统亮度与关闭自动亮度，并持续拦截后台偷降（无需 Root 或 Shizuku）。授权返回后将自动开启锁定。")
                        .setPositiveButton("去授权", (d, w) -> openWriteSettingsPermission())
                        .setNegativeButton("取消", (d, w) -> pendingBrightnessLockAfterPerm = false)
                        .show();
                return;
            }
            float target = Prefs.getBrightnessTargetFloat(this);
            int explicitRaw = Prefs.getBrightnessTargetRawInt(this);
            BrightnessGuardService.startOrUpdate(this, target, explicitRaw);
            refreshBrightnessLockUi();
            updateLiveDisplayReadout();
            Toast.makeText(
                    this,
                    "已锁定亮度 " + BrightnessLockController.floatToPercent(target) + "%（防偷降守护中）",
                    Toast.LENGTH_SHORT).show();
        } else {
            pendingBrightnessLockAfterPerm = false;
            BrightnessGuardService.unlockAndRestore(this);
            refreshBrightnessLockUi();
            updateLiveDisplayReadout();
            Toast.makeText(this, "已解锁亮度并恢复原系统设置", Toast.LENGTH_SHORT).show();
        }
    }

    private void onBrightnessOverlayGuardToggled(boolean enable) {
        if (enable && !Settings.canDrawOverlays(this)) {
            if (swBrightnessOverlayGuard != null) {
                swBrightnessOverlayGuard.setOnCheckedChangeListener(null);
                swBrightnessOverlayGuard.setChecked(false, false);
                swBrightnessOverlayGuard.setOnCheckedChangeListener(
                        (sw, c) -> onBrightnessOverlayGuardToggled(c));
            }
            pendingBrightnessOverlayAfterPerm = true;
            new AlertDialog.Builder(this)
                    .setTitle("需要「悬浮窗」权限")
                    .setMessage("防应用窗口降亮会在屏幕左上角挂载 1×1 完全透明不可触摸锚点，压制视频与游戏应用单独拉暗当前窗口。")
                    .setPositiveButton("去授权", (d, w) -> openOverlayPermissionSettings())
                    .setNegativeButton("取消", (d, w) -> pendingBrightnessOverlayAfterPerm = false)
                    .show();
            return;
        }
        pendingBrightnessOverlayAfterPerm = false;
        Prefs.setBrightnessOverlayGuardEnabled(this, enable);
        BrightnessGuardService.refreshGuardOptions(this);
        refreshBrightnessLockUi();
    }

    private void onBrightnessTargetPicked(int pct, int explicitRawInt, boolean updateSeekBar) {
        float target = BrightnessLockController.percentToFloat(pct);
        Prefs.setBrightnessTargetFloat(this, target);
        Prefs.setBrightnessTargetRawInt(this, explicitRawInt);
        if (updateSeekBar && sbBrightness != null) {
            updatingBrightnessSeekbar = true;
            sbBrightness.setProgress(Math.max(0, Math.min(95, pct - 5)));
            updatingBrightnessSeekbar = false;
        }
        if (tvBrightnessPercent != null) {
            tvBrightnessPercent.setText(pct + "%");
        }
        updateBrightnessPresetChipStyles(pct);
        if (Prefs.isBrightnessLockEnabled(this)) {
            BrightnessGuardService.startOrUpdate(this, target, explicitRawInt);
            refreshBrightnessLockUi();
            updateLiveDisplayReadout();
        }
    }

    private void updateBrightnessPresetChipStyles(int selectedPct) {
        for (int i = 0; i < BRIGHTNESS_PRESETS.length; i++) {
            TextView chip = brightnessPresetChips[i];
            if (chip == null) continue;
            boolean active = (BRIGHTNESS_PRESETS[i] == selectedPct);
            if (active) {
                chip.setBackground(roundBg(colorSubTileActive, 10, 1.2f, colorAccent));
                chip.setTextColor(colorAccent);
            } else {
                chip.setBackground(roundBg(colorSubTile, 10, 0f, 0));
                chip.setTextColor(colorTextSecondary);
            }
        }
    }

    private void refreshBrightnessLockUi() {
        if (swBrightnessLock == null || sbBrightness == null || tvBrightnessPercent == null) return;
        boolean locked = Prefs.isBrightnessLockEnabled(this);
        float target = Prefs.getBrightnessTargetFloat(this);
        int targetPct = BrightnessLockController.floatToPercent(target);

        BrightnessLockController.CurrentBrightnessReading live =
                BrightnessLockController.readCurrentSystemBrightness(this);
        int livePct = BrightnessLockController.floatToPercent(live.perceptualFraction);
        int intercepts = BrightnessGuardService.getInterceptCount();
        BrightnessLockController.DisplayHardwareSnapshot hw = BrightnessGuardService.getHardwareSnapshot();

        // 1. Hero live readout
        if (tvBrightnessHeroVal != null) {
            int displayPct = livePct;
            if (hw != null && hw.valid && Float.isFinite(hw.actualLinear)) {
                displayPct = Math.round(BrightnessLockController.linearFloatToPerceptual(
                        hw.actualLinear, 0.01f, 1.0f) * 100f);
            }
            tvBrightnessHeroVal.setText(String.valueOf(Math.max(0, Math.min(100, displayPct))));
        }
        if (tvBrightnessHeroPill != null) {
            if (!locked) {
                tvBrightnessHeroPill.setText(live.autoMode ? "系统自动" : "手动模式");
                tvBrightnessHeroPill.setTextColor(colorTextSecondary);
                tvBrightnessHeroPill.setBackground(roundBg(colorPillInactive, 16, 0f, 0));
            } else if (hw != null && hw.thermalCapping && Float.isFinite(hw.brightnessMax)) {
                int capPct = Math.round(BrightnessLockController.linearFloatToPerceptual(
                        hw.brightnessMax, 0.01f, 1.0f) * 100f);
                tvBrightnessHeroPill.setText("温控上限 " + capPct + "%");
                tvBrightnessHeroPill.setTextColor(colorAmberText);
                tvBrightnessHeroPill.setBackground(roundBg(colorAmberBg, 16, 0f, 0));
            } else {
                tvBrightnessHeroPill.setText("已锁 " + targetPct + "%");
                tvBrightnessHeroPill.setTextColor(colorAccent);
                tvBrightnessHeroPill.setBackground(roundBg(colorAccentSoft, 16, 0f, 0));
            }
        }
        if (tvBrightnessHeroSummary != null) {
            StringBuilder s = new StringBuilder();
            s.append("系统值 ").append(live.rawInt).append(" / ").append(live.maxInt);
            if (locked) {
                s.append(" · 已拦截 ").append(intercepts).append(" 次");
            } else if (live.extraDimActive) {
                s.append(" · 极暗已开");
            }
            tvBrightnessHeroSummary.setText(s.toString());
        }

        // 2. Switches & slider
        swBrightnessLock.setOnCheckedChangeListener(null);
        swBrightnessLock.setChecked(locked, false);
        swBrightnessLock.setOnCheckedChangeListener((sw, isChecked) -> onBrightnessLockToggled(isChecked));

        if (swBrightnessHwReinforce != null) {
            swBrightnessHwReinforce.setOnCheckedChangeListener(null);
            swBrightnessHwReinforce.setChecked(Prefs.isBrightnessHwReinforceEnabled(this), false);
            swBrightnessHwReinforce.setOnCheckedChangeListener((sw, isChecked) -> {
                Prefs.setBrightnessHwReinforceEnabled(this, isChecked);
                BrightnessGuardService.refreshGuardOptions(this);
                refreshBrightnessLockUi();
            });
        }
        if (swBrightnessOverlayGuard != null) {
            boolean overlayOn = Prefs.isBrightnessOverlayGuardEnabled(this) && Settings.canDrawOverlays(this);
            swBrightnessOverlayGuard.setOnCheckedChangeListener(null);
            swBrightnessOverlayGuard.setChecked(overlayOn, false);
            swBrightnessOverlayGuard.setOnCheckedChangeListener(
                    (sw, isChecked) -> onBrightnessOverlayGuardToggled(isChecked));
        }
        if (swBrightnessDisableExtraDim != null) {
            swBrightnessDisableExtraDim.setOnCheckedChangeListener(null);
            swBrightnessDisableExtraDim.setChecked(Prefs.isBrightnessDisableExtraDim(this), false);
            swBrightnessDisableExtraDim.setOnCheckedChangeListener((sw, isChecked) -> {
                Prefs.setBrightnessDisableExtraDim(this, isChecked);
                BrightnessGuardService.refreshGuardOptions(this);
                refreshBrightnessLockUi();
            });
        }

        if (!brightnessSeekbarDragging) {
            updatingBrightnessSeekbar = true;
            sbBrightness.setProgress(Math.max(0, Math.min(95, targetPct - 5)));
            updatingBrightnessSeekbar = false;
            tvBrightnessPercent.setText(targetPct + "%");
            updateBrightnessPresetChipStyles(targetPct);
        }

        // 3. Status subtitles & honest hardware diagnostics
        if (tvBrightnessLockSub != null) {
            if (!locked) {
                tvBrightnessLockSub.setText("关闭自动亮度，实时拦截系统与后台偷降");
                tvBrightnessLockSub.setTextColor(colorTextSecondary);
            } else if (hw != null && hw.thermalCapping && Float.isFinite(hw.brightnessMax)) {
                int capPct = Math.round(BrightnessLockController.linearFloatToPerceptual(
                        hw.brightnessMax, 0.01f, 1.0f) * 100f);
                tvBrightnessLockSub.setText("已锁定 " + targetPct + "% · 硬件温控限亮中（上限 " + capPct + "%）");
                tvBrightnessLockSub.setTextColor(colorAmberText);
            } else if (intercepts > 0) {
                tvBrightnessLockSub.setText("已锁定 " + targetPct + "% · 本次已拦截 " + intercepts + " 次偷降");
                tvBrightnessLockSub.setTextColor(colorAccent);
            } else {
                tvBrightnessLockSub.setText("已锁定 " + targetPct + "% · 实时防偷降守护运行中");
                tvBrightnessLockSub.setTextColor(colorAccent);
            }
        }

        if (tvBrightnessGuardNote != null) {
            String channels = BrightnessLockController.describeActiveChannels(this);
            if (locked) {
                if (hw != null && hw.thermalCapping) {
                    tvBrightnessGuardNote.setText(
                            "生效通道：" + channels + " · 硬件高温保护触发时遵循安全上限，软件偷降仍持续拦截");
                    tvBrightnessGuardNote.setTextColor(colorAmberText);
                } else {
                    tvBrightnessGuardNote.setText(
                            "生效通道：" + channels + " · 下拉通知栏可随时一键解锁并恢复原亮度");
                    tvBrightnessGuardNote.setTextColor(colorTextSecondary);
                }
            } else {
                tvBrightnessGuardNote.setText(
                        "开启时自动快照原亮度模式与数值，关闭即还原 · 硬件高温保护触发时遵循系统安全上限");
                tvBrightnessGuardNote.setTextColor(colorTextSecondary);
            }
        }

        if (tvBrightnessScaleHint != null) {
            int ov = Prefs.getBrightnessScaleOverride(this);
            tvBrightnessScaleHint.setText(ov >= 255 ? ("手动 " + ov) : ("自动 (" + live.maxInt + ")"));
        }

        if (tvBrightnessDiagLine != null) {
            if (hw != null && hw.valid) {
                StringBuilder d = new StringBuilder("底层硬件读数：");
                if (Float.isFinite(hw.actualLinear)) {
                    d.append(hw.sourceField.isEmpty() ? "mScreenBrightness" : hw.sourceField)
                            .append("=")
                            .append(String.format(Locale.US, "%.3f", hw.actualLinear));
                }
                if (Float.isFinite(hw.brightnessMax)) {
                    d.append(" · 上限=").append(String.format(Locale.US, "%.3f", hw.brightnessMax));
                    if (!hw.maxReason.isEmpty()) {
                        d.append("(").append(hw.maxReason).append(")");
                    }
                }
                if (hw.appliedLowPower) {
                    d.append(" · 省电降亮生效中");
                }
                tvBrightnessDiagLine.setText(d.toString());
            } else if (BrightnessLockController.hasPrivilegedShell(this)) {
                tvBrightnessDiagLine.setText("底层诊断：开启「锁定屏幕亮度」并保持「底层硬件复核」即可实时读回硬件亮度与温控上限");
            } else {
                tvBrightnessDiagLine.setText("底层诊断：在「设置」授权 Shizuku 或 Root 后，可启用硬件级亮度复核与真实温控上限读取");
            }
        }
    }

    private void requestAddBrightnessQsTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "请下拉控制中心点击编辑，手动拖入「亮度锁定」磁贴", Toast.LENGTH_LONG).show();
            return;
        }
        Api33TileHelper.requestAddBrightnessTile(this);
    }

    // =========================================================================
    // Tab 1: Monitor (Real-Time FPS Curve, Floating HUD Options & History CSV)
    // =========================================================================

    private void buildMonitorTab() {
        secMonitorTab = new LinearLayout(this);
        secMonitorTab.setOrientation(LinearLayout.VERTICAL);
        HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);

        // Card 1: Live FPS Curve Dashboard + One-Tap Session Recording
        secMonitorTab.addView(createSectionHeader("实时曲线与录制"));
        LinearLayout chartCard = createHyperCard();
        chartCard.setPadding(dp(18), dp(16), dp(18), dp(16));

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout metricTexts = new LinearLayout(this);
        metricTexts.setOrientation(LinearLayout.VERTICAL);

        tvMonitorBigFps = new TextView(this);
        tvMonitorBigFps.setText("-- FPS");
        tvMonitorBigFps.setTextSize(30);
        tvMonitorBigFps.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvMonitorBigFps.setFontFeatureSettings("tnum");
        tvMonitorBigFps.setTextColor(colorTextPrimary);
        metricTexts.addView(tvMonitorBigFps);

        tvMonitorSub = new TextView(this);
        tvMonitorSub.setText("实时监测中 · 280ms 采样");
        tvMonitorSub.setTextSize(12);
        tvMonitorSub.setMaxLines(1);
        tvMonitorSub.setEllipsize(TextUtils.TruncateAt.END);
        tvMonitorSub.setTextColor(colorTextSecondary);
        metricTexts.addView(tvMonitorSub);

        headRow.addView(metricTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnRecordToggle = HyperUiKit.createActionButton(
                this, uiPalette, "开始录制", colorAccent, colorAccentSoft, 0,
                v -> onRecordToggleClicked());
        btnRecordToggle.setPadding(dp(16), dp(9), dp(16), dp(9));
        headRow.addView(btnRecordToggle);
        chartCard.addView(headRow);

        dashboardChart = new FpsChartView(this, false);
        dashboardChart.applyTheme(darkMode, colorAccent);
        LinearLayout.LayoutParams chartLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(160));
        chartLp.topMargin = dp(12);
        chartCard.addView(dashboardChart, chartLp);

        // 4-Column KPI Row: Avg | 1% Low | Min | Peak Temp
        LinearLayout kpiRow = new LinearLayout(this);
        kpiRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams kpiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kpiLp.topMargin = dp(12);
        kpiRow.setLayoutParams(kpiLp);

        tvKpiAvg = addKpiTile(kpiRow, "平均", "--", false);
        tvKpiLow1 = addKpiTile(kpiRow, "1% Low", "--", true);
        tvKpiMin = addKpiTile(kpiRow, "最低", "--", true);
        tvKpiTemp = addKpiTile(kpiRow, "峰值温度", "--", true);
        chartCard.addView(kpiRow);

        // Contextual Bar when inspecting a recorded session: Export CSV / Copy / Back to Live
        historyActionBar = new LinearLayout(this);
        historyActionBar.setOrientation(LinearLayout.HORIZONTAL);
        historyActionBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams habLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        habLp.topMargin = dp(12);
        historyActionBar.setLayoutParams(habLp);

        TextView btnExportCsv = HyperUiKit.createActionButton(
                this, uiPalette, "导出 CSV", colorAccent, colorAccentSoft, 0,
                v -> exportInspectedSessionCsv());
        historyActionBar.addView(btnExportCsv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCopyStats = HyperUiKit.createActionButton(
                this, uiPalette, "复制战报", colorTextPrimary, colorSubTile, 0,
                v -> copyInspectedSessionSummary());
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cpLp.leftMargin = dp(8);
        historyActionBar.addView(btnCopyStats, cpLp);

        TextView btnBackLive = HyperUiKit.createActionButton(
                this, uiPalette, "回到实时", colorTextSecondary, colorPillInactive, 0,
                v -> {
                    inspectedSession = null;
                    refreshMonitorTabFull();
                });
        LinearLayout.LayoutParams blLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        blLp.leftMargin = dp(8);
        historyActionBar.addView(btnBackLive, blLp);

        chartCard.addView(historyActionBar);
        secMonitorTab.addView(chartCard, cardMargin(0, 14));

        // Card 2: Floating HUD Controls
        secMonitorTab.addView(createSectionHeader("悬浮窗选项"));
        LinearLayout hudCard = createHyperCard();

        swFpsOverlay = new HyperSwitch(this);
        swFpsOverlay.setTheme(darkMode, colorAccent);
        swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
        swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
        hudCard.addView(createHyperSwitchRow(
                "实时帧率悬浮窗",
                "竖屏顶部居中 · 横屏自动左上角（需 Shizuku / Root）",
                swFpsOverlay, true, false));
        hudCard.addView(createHairlineDivider(18));

        swHudCurve = new HyperSwitch(this);
        swHudCurve.setTheme(darkMode, colorAccent);
        swHudCurve.setChecked(Prefs.isHudShowCurve(this), false);
        swHudCurve.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setHudShowCurve(this, isChecked);
            FpsOverlayService.applyHudPreferences(this);
        });
        hudCard.addView(createHyperSwitchRow(
                "悬浮窗显示 FPS 曲线",
                "在悬浮窗内实时绘制近期帧率波动波形",
                swHudCurve, false, false));
        hudCard.addView(createHairlineDivider(18));

        swHudTemp = new HyperSwitch(this);
        swHudTemp.setTheme(darkMode, colorAccent);
        swHudTemp.setChecked(Prefs.isHudShowTemp(this), false);
        swHudTemp.setOnCheckedChangeListener((sw, isChecked) -> {
            Prefs.setHudShowTemp(this, isChecked);
            FpsOverlayService.applyHudPreferences(this);
        });
        hudCard.addView(createHyperSwitchRow(
                "悬浮窗显示电池温度",
                "同步显示当前机身电池温度，过热时变红提示",
                swHudTemp, false, true));

        secMonitorTab.addView(hudCard, cardMargin(0, 14));

        // Card 3: Recorded History List & One-Tap Export
        secMonitorTab.addView(createSectionHeader("历史录制记录"));
        LinearLayout historyCard = createHyperCard();
        historyListContainer = new LinearLayout(this);
        historyListContainer.setOrientation(LinearLayout.VERTICAL);
        historyCard.addView(historyListContainer);
        secMonitorTab.addView(historyCard, cardMargin(0, 14));
    }

    private TextView addKpiTile(LinearLayout parent, String label, String initialVal, boolean addLeftMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setBackground(roundBg(colorSubTile, 12, 0f, 0));
        tile.setPadding(dp(6), dp(9), dp(6), dp(9));

        TextView tvVal = new TextView(this);
        tvVal.setText(initialVal);
        tvVal.setTextSize(15f);
        tvVal.setSingleLine(true);
        tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvVal.setFontFeatureSettings("tnum");
        tvVal.setTextColor(colorTextPrimary);
        tile.addView(tvVal);

        TextView tvLbl = new TextView(this);
        tvLbl.setText(label);
        tvLbl.setTextSize(11f);
        tvLbl.setSingleLine(true);
        tvLbl.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = dp(2);
        tile.addView(tvLbl, lLp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (addLeftMargin) lp.leftMargin = dp(7);
        parent.addView(tile, lp);
        return tvVal;
    }

    // =========================================================================
    // Tab 1 Actions: HUD Toggle, Session Recording, Live Curve & CSV Export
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
            if (!FpsOverlayService.start(this)) {
                swFpsOverlay.setOnCheckedChangeListener(null);
                swFpsOverlay.setChecked(false, true);
                swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
                Toast.makeText(this, "悬浮窗启动失败", Toast.LENGTH_SHORT).show();
            }
        } else {
            FpsOverlayService.stop(this);
        }
    }

    private void onRecordToggleClicked() {
        if (FpsOverlayService.isRecording()) {
            bgExec.execute(() -> {
                FpsSessionStore.SessionRecord saved = FpsOverlayService.stopRecordingAndSave(this);
                List<FpsSessionStore.SessionRecord> updated =
                        FpsSessionStore.loadAllSessionsFromDir(FpsSessionStore.getSessionsDir(this));
                handler.post(() -> {
                    savedSessions = updated;
                    if (saved != null) {
                        inspectedSession = saved;
                    }
                    refreshMonitorTabFull();
                    Toast.makeText(this,
                            saved != null ? "录制已保存（点击可导出 CSV 或复制战报）" : "录制不足 1 秒，未保存",
                            Toast.LENGTH_LONG).show();
                });
            });
        } else {
            inspectedSession = null;
            FpsOverlayService.startRecording(this);
            updateMonitorHeaderAndControls();
            Toast.makeText(this, "已开始后台录制帧率，切去游戏后返回即可停止并导出", Toast.LENGTH_LONG).show();
        }
    }

    private void reloadSavedSessionsAsync() {
        bgExec.execute(() -> {
            List<FpsSessionStore.SessionRecord> list =
                    FpsSessionStore.loadAllSessionsFromDir(FpsSessionStore.getSessionsDir(this));
            handler.post(() -> {
                savedSessions = list;
                renderHistoryList();
            });
        });
    }

    private void refreshMonitorTabFull() {
        if (tvMonitorBigFps == null) return;
        updateMonitorHeaderAndControls();
        if (inspectedSession != null) {
            renderInspectedSession(inspectedSession);
        } else {
            List<FpsSessionStore.Sample> liveBuf = FpsOverlayService.isRecording()
                    ? FpsOverlayService.getRecordingBufferSnapshot()
                    : FpsOverlayService.getLiveRingSnapshot();
            renderLiveMonitorSample(
                    FpsOverlayService.getLatestSample(),
                    liveBuf,
                    FpsOverlayService.isRecording());
        }
        renderHistoryList();
    }

    private void updateMonitorHeaderAndControls() {
        if (btnRecordToggle == null) return;
        boolean rec = FpsOverlayService.isRecording();
        if (lastRenderedRecState == null || lastRenderedRecState != rec) {
            lastRenderedRecState = rec;
            btnRecordToggle.setText(rec ? "停止并保存" : "开始录制");
            btnRecordToggle.setTextColor(rec ? colorRed : colorAccent);
            btnRecordToggle.setBackground(HyperUiKit.rippleRounded(
                    this, colorRipple, rec ? colorRedSoft : colorAccentSoft, 14, 0f, 0));
        }

        if (swFpsOverlay != null && swFpsOverlay.isChecked() != FpsOverlayService.isRunning()) {
            swFpsOverlay.setOnCheckedChangeListener(null);
            swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
            swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
        }
        if (inspectedSession == null && rec && tvMonitorSub != null) {
            tvMonitorSub.setText("后台录制中 · " + FpsSessionStore.formatDuration(
                    FpsOverlayService.getRecordingElapsedMs()));
        }
    }

    private void renderLiveMonitorSample(
            FpsSessionStore.Sample latest,
            List<FpsSessionStore.Sample> window,
            boolean recording) {
        if (tvMonitorBigFps == null || dashboardChart == null) return;
        historyActionBar.setVisibility(View.GONE);
        updateMonitorHeaderAndControls();

        float panelMaxHz = Math.max(60f, DeviceProfile.getDisplayMaxHz(getActiveDisplaySafe()));
        if (latest != null) {
            boolean hasAppFps = latest.fps >= 0f;
            int shownVal = Math.max(0, Math.round(hasAppFps ? latest.fps : latest.displayHz));
            String unit = hasAppFps ? " FPS" : " Hz";
            tvMonitorBigFps.setText(shownVal + unit);
            tvMonitorBigFps.setTextColor(shownVal == 0
                    ? colorTextSecondary
                    : FpsOverlayService.colorForRate(shownVal));

            if (recording) {
                tvMonitorSub.setText("后台录制中 · " + FpsSessionStore.formatDuration(
                        FpsOverlayService.getRecordingElapsedMs())
                        + (latest.packageName.isEmpty() ? "" : (" · " + shortPkgLabel(latest.packageName))));
            } else if (hasAppFps) {
                tvMonitorSub.setText("实时监测 · 屏幕 " + Math.round(latest.displayHz) + " Hz"
                        + (latest.packageName.isEmpty() ? "" : (" · " + shortPkgLabel(latest.packageName))));
            } else {
                tvMonitorSub.setText("当前为免权模式（显示刷新率；授权 Shizuku / Root 可测前台 FPS）");
            }
            dashboardChart.applyTheme(darkMode, shownVal == 0 ? colorAccent : FpsOverlayService.colorForRate(shownVal));
        } else {
            tvMonitorBigFps.setText("-- FPS");
            tvMonitorBigFps.setTextColor(colorTextPrimary);
            dashboardChart.applyTheme(darkMode, colorAccent);
        }

        List<FpsSessionStore.Sample> plotList = recording
                ? FpsOverlayService.getRecordingBufferSnapshot()
                : window;
        dashboardChart.setSamples(plotList, panelMaxHz);
        renderStatsIntoKpis(FpsSessionStore.computeStats(plotList));
    }

    private void renderInspectedSession(FpsSessionStore.SessionRecord rec) {
        if (rec == null || tvMonitorBigFps == null || dashboardChart == null) return;
        historyActionBar.setVisibility(View.VISIBLE);
        FpsSessionStore.SessionStats st = rec.stats;
        String unit = st.hasRealAppFps ? " FPS" : " Hz";
        tvMonitorBigFps.setText(String.format(Locale.US, "%.1f%s", st.avgFps, unit));
        tvMonitorBigFps.setTextColor(FpsOverlayService.colorForRate(Math.round(st.avgFps)));

        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.US);
        String pkg = st.dominantPackage.isEmpty() ? "全局画面" : shortPkgLabel(st.dominantPackage);
        tvMonitorSub.setText("回看 · " + pkg + " · " + sdf.format(new Date(rec.startTimeMs))
                + " · " + FpsSessionStore.formatDuration(st.durationMs));

        dashboardChart.applyTheme(darkMode, colorAccent);
        dashboardChart.setSamples(rec.samples, Math.max(60f, st.avgDisplayHz));
        renderStatsIntoKpis(st);
    }

    private void renderStatsIntoKpis(FpsSessionStore.SessionStats st) {
        if (tvKpiAvg == null) return;
        if (st == null || st.sampleCount == 0) {
            tvKpiAvg.setText("--");
            tvKpiLow1.setText("--");
            tvKpiMin.setText("--");
            tvKpiTemp.setText("--");
            return;
        }
        tvKpiAvg.setText(String.format(Locale.US, "%.1f", st.avgFps));
        tvKpiLow1.setText(String.format(Locale.US, "%.1f", st.onePercentLowFps));
        tvKpiMin.setText(String.format(Locale.US, "%.0f", st.minFps));
        tvKpiTemp.setText(Float.isNaN(st.peakTempC)
                ? "--"
                : String.format(Locale.US, "%.1f°C", st.peakTempC));
    }

    private void renderHistoryList() {
        if (historyListContainer == null) return;
        historyListContainer.removeAllViews();
        if (savedSessions == null || savedSessions.isEmpty()) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText("暂无录制记录。点击上方「开始录制」，切去打游戏或刷应用后返回保存，即可查看完整 FPS 曲线并导出 CSV。");
            tvEmpty.setTextSize(12.5f);
            tvEmpty.setLineSpacing(dpf(2.5f), 1f);
            tvEmpty.setTextColor(colorTextSecondary);
            tvEmpty.setPadding(dp(18), dp(18), dp(18), dp(18));
            historyListContainer.addView(tvEmpty);
            return;
        }

        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        int count = savedSessions.size();
        for (int i = 0; i < count; i++) {
            final FpsSessionStore.SessionRecord rec = savedSessions.get(i);
            final boolean topRound = (i == 0);
            final boolean botRound = (i == count - 1);
            if (i > 0) {
                historyListContainer.addView(createHairlineDivider(18));
            }
            boolean selected = inspectedSession != null && inspectedSession.id.equals(rec.id);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), dp(13), dp(14), dp(13));
            row.setBackground(selected
                    ? roundBg(colorSubTileActive, 0, 0f, 0)
                    : hyperRowRipple(topRound, botRound));
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                inspectedSession = rec;
                refreshMonitorTabFull();
                if (scrollView != null) {
                    scrollView.smoothScrollTo(0, 0);
                }
            });

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);

            FpsSessionStore.SessionStats st = rec.stats;
            String title = (st.dominantPackage.isEmpty() ? "全局画面" : shortPkgLabel(st.dominantPackage))
                    + " · " + FpsSessionStore.formatDuration(st.durationMs);
            TextView tvT = new TextView(this);
            tvT.setText(title);
            tvT.setTextSize(15f);
            tvT.setSingleLine(true);
            tvT.setEllipsize(TextUtils.TruncateAt.END);
            tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tvT.setTextColor(selected ? colorAccent : colorTextPrimary);
            texts.addView(tvT);

            String unit = st.hasRealAppFps ? "FPS" : "Hz";
            String sub = String.format(
                    Locale.US,
                    "%s · 均 %.1f %s · 1%% Low %.1f",
                    sdf.format(new Date(rec.startTimeMs)),
                    st.avgFps, unit, st.onePercentLowFps);
            TextView tvD = new TextView(this);
            tvD.setText(sub);
            tvD.setTextSize(12f);
            tvD.setFontFeatureSettings("tnum");
            tvD.setTextColor(colorTextSecondary);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(2);
            texts.addView(tvD, dLp);

            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView btnDel = new TextView(this);
            btnDel.setText("删除");
            btnDel.setTextSize(12f);
            btnDel.setTextColor(colorTextSecondary);
            btnDel.setPadding(dp(10), dp(6), dp(10), dp(6));
            btnDel.setBackground(roundBg(colorPillInactive, 10, 0f, 0));
            btnDel.setOnClickListener(v -> confirmDeleteSession(rec));
            row.addView(btnDel);

            historyListContainer.addView(row);
        }
    }

    private void exportInspectedSessionCsv() {
        final FpsSessionStore.SessionRecord rec = inspectedSession;
        if (rec == null) return;
        bgExec.execute(() -> {
            FpsSessionStore.ExportResult res = FpsSessionStore.exportSessionToDownloads(this, rec);
            handler.post(() -> Toast.makeText(this,
                    res.ok ? ("已导出 CSV 至：" + res.locationLabel)
                            : ("导出失败：" + res.error),
                    Toast.LENGTH_LONG).show());
        });
    }

    private void copyInspectedSessionSummary() {
        if (inspectedSession == null) return;
        try {
            String summary = FpsSessionStore.formatShareableSummary(inspectedSession);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya FPS Summary", summary));
                Toast.makeText(this, "已复制帧率战报，可直接粘贴分享", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDeleteSession(FpsSessionStore.SessionRecord rec) {
        new AlertDialog.Builder(this)
                .setTitle("删除这条帧率记录？")
                .setMessage("删除后无法恢复（如已导出 CSV，下载目录文件不受影响）。")
                .setPositiveButton("删除", (d, w) -> bgExec.execute(() -> {
                    FpsSessionStore.deleteSessionFromDir(FpsSessionStore.getSessionsDir(this), rec.id);
                    List<FpsSessionStore.SessionRecord> updated =
                            FpsSessionStore.loadAllSessionsFromDir(FpsSessionStore.getSessionsDir(this));
                    handler.post(() -> {
                        if (inspectedSession != null && inspectedSession.id.equals(rec.id)) {
                            inspectedSession = null;
                        }
                        savedSessions = updated;
                        refreshMonitorTabFull();
                    });
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    private String shortPkgLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "系统桌面";
        try {
            CharSequence label = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0));
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Throwable ignored) {}
        int lastDot = pkg.lastIndexOf('.');
        return (lastDot > 0 && lastDot < pkg.length() - 1) ? pkg.substring(lastDot + 1) : pkg;
    }

    // =========================================================================
    // Tab 2: Settings (Simple Auth: Free / Shizuku / Root + Tile + Restore)
    // =========================================================================

    private void buildSettingsTab() {
        secSettingsTab = new LinearLayout(this);
        secSettingsTab.setOrientation(LinearLayout.VERTICAL);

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
                "推荐折腾玩家：解锁静止防掉帧与实时前台 FPS 曲线监测",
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

        secSettingsTab.addView(createSectionHeader("恢复与关于"));
        LinearLayout aboutCard = createHyperCard();

        aboutCard.addView(createHyperChevronRow(
                "一键恢复默认设置",
                "关闭悬浮窗、录制与亮度锁定，恢复系统自动刷新率与原亮度",
                "恢复",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    confirmOneTapRestore();
                },
                true, false));
        aboutCard.addView(createHairlineDivider(18));

        aboutCard.addView(createHyperChevronRow(
                "设备信息与问题反馈",
                "查看机型、屏幕、硬件能力并一键复制诊断信息（不含隐私）",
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
    // Responsive & Foldable Gallery Layout Engine
    // =========================================================================

    private static int resolveModeColsForWidthDp(float widthDp) {
        if (widthDp < 320f) return GRID_COLS_1;
        if (widthDp >= 520f) return GRID_COLS_4;
        return GRID_COLS_2;
    }

    private void applyResponsiveLayout(int liveWidthPx, boolean animate) {
        if (rootView == null || contentContainer == null || topBar == null || liveWidthPx <= 0) return;
        boolean widthSignificantlyChanged =
                (lastAppliedWidthPx > 0 && Math.abs(liveWidthPx - lastAppliedWidthPx) > dp(40));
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
            minPad = dp(24);
            maxContentPx = dp(600);
        } else {
            minPad = dp(32);
            maxContentPx = dp(660);
        }

        int sidePad = Math.max(minPad, (safeWidthPx - maxContentPx) / 2);
        int leftPad = insetLeftPx + sidePad;
        int rightPad = insetRightPx + sidePad;

        contentContainer.setPadding(leftPad, dp(2), rightPad, insetBottomPx + dp(98));
        topBar.setPadding(leftPad + dp(4), dp(4), rightPad + dp(4), dp(4));

        if (floatingNavCapsule != null) {
            FrameLayout.LayoutParams capLp = (FrameLayout.LayoutParams) floatingNavCapsule.getLayoutParams();
            int targetCapW = (widthDp >= 560f) ? dp(360) : Math.min(safeWidthPx - dp(24), dp(324));
            int targetBottom = insetBottomPx + dp(14);
            if (capLp.width != targetCapW || capLp.bottomMargin != targetBottom) {
                capLp.width = targetCapW;
                capLp.bottomMargin = targetBottom;
                floatingNavCapsule.setLayoutParams(capLp);
            }
        }
        if (bottomScrim != null) {
            FrameLayout.LayoutParams scLp = (FrameLayout.LayoutParams) bottomScrim.getLayoutParams();
            int targetH = insetBottomPx + dp(62);
            if (scLp.height != targetH) {
                scLp.height = targetH;
                bottomScrim.setLayoutParams(scLp);
            }
        }

        int wantCols = resolveModeColsForWidthDp(widthDp);
        if (wantCols != desiredModeCols) {
            desiredModeCols = wantCols;
            rebuildRateGridIfNeeded(true);
        }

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

        if (animate && widthSignificantlyChanged && tabBodyHost != null) {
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
                dp(13),
                dp(compactWideRow ? 12 : 14),
                dp(13));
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
    // Tab 2 Actions: Auth & Restore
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
                tvAuthModeBanner.setText("当前授权：Root 常态化已就绪（UID 0）\n全机型高刷、静止防掉帧与实时前台 FPS 曲线监测均已解锁。");
                tvAuthModeBanner.setTextColor(colorGreen);
                tvAuthModeBanner.setBackground(roundBg(colorGreenSoft, 12, 0f, 0));
            } else if (shizukuOk) {
                tvAuthModeBanner.setText("当前授权：Shizuku 常态化已就绪"
                        + (secureOk ? "（已具备持久权限）" : "")
                        + "\n静止防掉帧与实时前台 FPS 曲线监测均已解锁。");
                tvAuthModeBanner.setTextColor(colorInfoText);
                tvAuthModeBanner.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
            } else if (rootOptIn) {
                tvAuthModeBanner.setText("当前授权：已开启 Root 开关，但未检测到 su 授权（自动回退免权通道）");
                tvAuthModeBanner.setTextColor(colorAmberText);
                tvAuthModeBanner.setBackground(roundBg(colorAmberBg, 12, 0f, 0));
            } else {
                tvAuthModeBanner.setText("当前授权：基础免权模式（小白开箱即用）\n支持免权锁定刷新率；如需静止防掉帧或实时前台 FPS 曲线，开启下方 Shizuku 或 Root 即可。");
                tvAuthModeBanner.setTextColor(colorInfoText);
                tvAuthModeBanner.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
            }
        }
    }

    private void onRootAuthToggled(boolean enable) {
        if (enable) {
            new AlertDialog.Builder(this)
                    .setTitle("开启 Root 常态化授权？")
                    .setMessage("开启后将通过 su 通道执行刷新率防掉帧与实时 FPS 曲线监测，并记住您的选择，重启后自动保持。\n\n普通用户使用默认免权或 Shizuku 即可，确认开启 Root 吗？")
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
                .setMessage("将关闭帧率悬浮窗、后台录制与亮度锁定，恢复原亮度设置并切回系统自动刷新率。")
                .setPositiveButton("恢复默认", (d, w) -> {
                    FpsOverlayService.stopEverything(this);
                    BrightnessGuardService.unlockAndRestore(this);
                    PlatformRuntime.getInstance(this).restoreAllDefaults(this);
                    syncControlsFromPrefs();
                    refreshBrightnessLockUi();
                    updateAuthSectionStatus();
                    updateLiveDisplayReadout();
                    if (activeTab == TAB_MONITOR) {
                        refreshMonitorTabFull();
                    }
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

    private void openOverlayPermissionSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            Toast.makeText(this, "请开启「允许显示在其他应用的上层」，再返回重试", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "请手动前往系统设置授予悬浮窗权限", Toast.LENGTH_LONG).show();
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
        refreshBrightnessLockUi();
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
            StringBuilder extra = new StringBuilder();
            if (zeroDropOn) {
                extra.append(" · 已开启防掉帧");
            } else if (RefreshController.isPowerSaveActive(this)) {
                extra.append(" · 省电中");
            }
            if (Prefs.isBrightnessLockEnabled(this)) {
                extra.append(" · 亮度锁 ")
                        .append(BrightnessLockController.floatToPercent(Prefs.getBrightnessTargetFloat(this)))
                        .append("%");
            }
            tvDisplaySummary.setText(screenSummary + extra);
        }
        if (activeTab == TAB_SETTINGS) {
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
            requestAddSpecificTile(
                    activity,
                    new ComponentName(activity, RefreshTileService.class),
                    activity.getString(R.string.tile_label),
                    R.drawable.ic_qs_hz);
        }

        static void requestAddBrightnessTile(Activity activity) {
            requestAddSpecificTile(
                    activity,
                    new ComponentName(activity, BrightnessTileService.class),
                    "亮度锁定",
                    R.drawable.ic_nav_brightness);
        }

        private static void requestAddSpecificTile(
                Activity activity, ComponentName cn, String label, int iconRes) {
            try {
                android.app.StatusBarManager sbm = activity.getSystemService(android.app.StatusBarManager.class);
                if (sbm == null) {
                    Toast.makeText(activity, "请从下拉控制中心右上角手动添加「" + label + "」磁贴", Toast.LENGTH_LONG).show();
                    return;
                }
                sbm.requestAddTileService(
                        cn,
                        label,
                        Icon.createWithResource(activity, iconRes),
                        activity.getMainExecutor(),
                        resultCode -> {
                            if (resultCode == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                Toast.makeText(activity, "已添加「" + label + "」到控制中心", Toast.LENGTH_SHORT).show();
                            } else if (resultCode == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                Toast.makeText(activity, "控制中心已添加「" + label + "」磁贴", Toast.LENGTH_SHORT).show();
                            }
                        });
            } catch (Throwable t) {
                Toast.makeText(activity, "请从下拉控制中心右上角手动添加「" + label + "」磁贴", Toast.LENGTH_LONG).show();
            }
        }
    }
}
