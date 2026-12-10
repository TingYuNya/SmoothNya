package com.hzlock.coloros;

import android.app.Activity;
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
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.ui.DeviceCompatActivity;
import com.hzlock.coloros.ui.DiagnosticsCenterActivity;
import com.hzlock.coloros.ui.DisplayStudioActivity;
import com.hzlock.coloros.ui.FpsOverlayService;
import com.hzlock.coloros.ui.HyperUiKit;
import com.hzlock.coloros.ui.PermissionBackendsActivity;
import com.hzlock.coloros.ui.PlatformRuntime;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String GITHUB_REPO_URL = "https://github.com/TingYuNya/SmoothNya";
    private static final String AUTHOR_NAME = "TingYuNya";

    // Responsive width tier constants
    private static final int TIER_NONE = -1;
    private static final int TIER_ULTRA_COMPACT = 0; // < 360dp (narrow split-screen / floating window)
    private static final int TIER_COMPACT = 1;       // 360..599dp (phone / folded cover screen)
    private static final int TIER_UNFOLDED = 2;      // 600..839dp (unfolded foldable / compact tablet -> 2-pane)
    private static final int TIER_EXPANDED = 3;      // >= 840dp (tablet landscape / desktop -> wide 2-pane)

    private DisplayManager displayManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Root & responsive layout containers
    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout topBar;
    private ScrollView scrollView;
    private LinearLayout contentContainer;
    private LinearLayout pageHeaderBlock;
    private LinearLayout paneRow;
    private LinearLayout leftPane;
    private LinearLayout rightPane;

    // Semantic section blocks reparented cleanly between 1-pane and 2-pane modes
    private LinearLayout secHero;
    private LinearLayout secModes;
    private LinearLayout secStrategy;
    private LinearLayout secPlatform;
    private LinearLayout secAuto;
    private LinearLayout secAbout;
    private TextView tvTip;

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
    private TextView tvDisplayVal;
    private TextView tvServiceVal;
    private TextView tvPowerSaveBanner;
    private TextView tvFeedback;
    private TextView tvShizukuHint;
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
    private HyperSwitch swTileCycle;
    private HyperSwitch swBootRestore;
    private HyperSwitch swFpsOverlay;

    // SmoothNya v2.0.0 platform section live readout handles
    private TextView tvPlatformLiveState;
    private TextView tvPlatformStudioHint;
    private TextView tvPlatformBackendsHint;
    private final Map<PlatformRuntime.EnhancementPreset, TextView> platformPresetChips =
            new EnumMap<>(PlatformRuntime.EnhancementPreset.class);

    // Xiaomi HyperOS 2 System Settings Palette
    private boolean darkMode;
    private int colorBg;
    private int colorCard;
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

    private boolean powerReceiversRegistered = false;
    private boolean initialEntrancePlayed = false;
    private int currentLayoutTier = TIER_NONE;
    private int lastAppliedWidthPx = -1;
    private float lastDensity = 0f;
    private float lastFontScale = 0f;
    private int insetTopPx = 0;
    private int insetBottomPx = 0;
    private int insetLeftPx = 0;
    private int insetRightPx = 0;
    private boolean singleColModeGrid = false;
    private boolean builtGridSingleCol = false;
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
        updateShizukuRowStatus();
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
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        PowerSaveWatcherJobService.syncSchedule(this);
        mountUi(true);
        ShizukuBridge.addListener(shizukuListener);
    }

    private void mountUi(boolean playEntrance) {
        lastDensity = getResources().getDisplayMetrics().density;
        lastFontScale = getResources().getConfiguration().fontScale;
        currentLayoutTier = TIER_NONE;
        lastAppliedWidthPx = -1;
        lastSelectedRateId = -999;
        lastDisplayedHz = -1;
        int initW = getResources().getDisplayMetrics().widthPixels;
        singleColModeGrid = (initW / Math.max(0.5f, lastDensity)) < 320f;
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
        updateShizukuRowStatus();
        updateAppRulesRowStatus();
        updatePlatformSectionStatus();
        updateLiveDisplayReadout();

        applyResponsiveLayout(initW, false);

        if (playEntrance && !initialEntrancePlayed) {
            initialEntrancePlayed = true;
            MotionKit.animateInitialEntrance(
                    new View[]{pageHeaderBlock, secHero, secModes, secStrategy, secPlatform, secAuto, secAbout},
                    this);
        }
    }

    @Override
    protected void onDestroy() {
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
        updateShizukuRowStatus();
        updateAppRulesRowStatus();
        updatePlatformSectionStatus();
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
            // Cleanly rebuild when theme or display DPI/fontScale changes (e.g. cover <-> inner DPI jump)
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
            colorCard = 0xFF1A1A1A;
            colorSubTile = 0xFF242426;
            colorSubTileActive = 0xFF142640;
            colorTextPrimary = 0xFFF2F2F2;
            colorTextSecondary = 0xFF8E8E93;
            colorSectionHeader = 0xFF8E8E93;
            colorAccent = 0xFF3B86FF;
            colorAccentSoft = 0x293B86FF;
            colorPillInactive = 0xFF262629;
            colorDivider = 0xFF2A2A2D;
            colorRipple = 0x1AFFFFFF;
            colorRingStroke = 0xFF4C4C52;
            colorAmberBg = 0xFF2E2212;
            colorAmberText = 0xFFFBBF24;
            colorInfoBg = 0xFF1B2432;
            colorInfoText = 0xFF93C5FD;
        } else {
            colorBg = 0xFFF7F7F7;
            colorCard = 0xFFFFFFFF;
            colorSubTile = 0xFFF5F6F8;
            colorSubTileActive = 0xFFEBF3FF;
            colorTextPrimary = 0xFF191919;
            colorTextSecondary = 0xFF787878;
            colorSectionHeader = 0xFF7D7D7D;
            colorAccent = 0xFF3482FF;
            colorAccentSoft = 0x1A3482FF;
            colorPillInactive = 0xFFF1F2F4;
            colorDivider = 0xFFEDEDEF;
            colorRipple = 0x12000000;
            colorRingStroke = 0xFFCFD3DC;
            colorAmberBg = 0xFFFFF4E5;
            colorAmberText = 0xFFB45309;
            colorInfoBg = 0xFFEFF6FF;
            colorInfoText = 0xFF2563EB;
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

    private View buildUi() {
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackgroundColor(colorBg);

        // Pinned HyperOS Top App Bar (ALWAYS MATCH_PARENT; horizontal centering done via dynamic padding)
        topBarWrap = new LinearLayout(this);
        topBarWrap.setOrientation(LinearLayout.VERTICAL);
        topBarWrap.setBackgroundColor(colorBg);

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(20), dp(4), dp(20), dp(4));
        topBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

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
        rootView.addView(topBarWrap);

        // Scrollable Settings Body
        scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(colorBg);
        scrollView.setFillViewport(true);
        scrollView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scrollView.setVerticalScrollBarEnabled(false);
        rootView.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setLayoutParams(new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentContainer.setPadding(dp(16), dp(2), dp(16), dp(28));

        // Page Header Block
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
        ltLp.bottomMargin = dp(4);
        pageHeaderBlock.addView(tvLargeTitle, ltLp);

        tvSub = new TextView(this);
        tvSub.setText("SmoothNya · " + DeviceProfile.getDeviceDisplayName() + " · " + DeviceProfile.getRomLabel());
        tvSub.setTextSize(13);
        tvSub.setMaxLines(2);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        tvSub.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.leftMargin = dp(4);
        subLp.bottomMargin = dp(16);
        pageHeaderBlock.addView(tvSub, subLp);
        contentContainer.addView(pageHeaderBlock);

        // Adaptive Pane Row: 1 pane on compact phones/cover screens, 2 panes on unfolded foldables & tablets!
        paneRow = new LinearLayout(this);
        paneRow.setOrientation(LinearLayout.HORIZONTAL);
        paneRow.setBaselineAligned(false);
        paneRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        leftPane = new LinearLayout(this);
        leftPane.setOrientation(LinearLayout.VERTICAL);
        paneRow.addView(leftPane, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rightPane = new LinearLayout(this);
        rightPane.setOrientation(LinearLayout.VERTICAL);
        rightPane.setVisibility(View.GONE);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.04f);
        rpLp.leftMargin = dp(16);
        paneRow.addView(rightPane, rpLp);

        contentContainer.addView(paneRow);

        // Build all self-contained section blocks
        buildSectionHero();
        buildSectionModes();
        buildSectionStrategy();
        buildSectionPlatform();
        buildSectionAuto();
        buildSectionAbout();

        tvTip = new TextView(this);
        tvTip.setText("面向基于 Oplus 显示框架的 OPPO / 一加 / 真我设备（ColorOS / OxygenOS / realme UI），具体生效情况视机型与系统版本而定；长按控制中心「丝滑喵」磁贴可快速进入。");
        tvTip.setTextSize(12);
        tvTip.setLineSpacing(dpf(3), 1f);
        tvTip.setTextColor(colorTextSecondary);
        tvTip.setPadding(dp(12), dp(2), dp(12), dp(8));

        scrollView.addView(contentContainer);

        // Window Insets (edge-to-edge safe across API 28-37 phones, foldables, tablets, cutouts, 3-button & gesture bars)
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

        // Live Layout Change Listener: GUARANTEES zero clipping on Fold <-> Unfold, Split-Screen, Freeform, Rotation!
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left;
            int oldW = oldRight - oldLeft;
            if (newW > 0 && newW != lastAppliedWidthPx) {
                boolean animate = (oldW > 0 && Math.abs(newW - oldW) > dp(40));
                rootView.post(() -> applyResponsiveLayout(newW, animate));
            }
        });

        // Smooth HyperOS Collapsing Top Bar linked to scroll
        final float fadeStart = dpf(14);
        final float fadeEnd = dpf(54);
        final float hzFadeStart = dpf(84);
        final float hzFadeEnd = dpf(134);
        final float slideRange = dpf(6);
        scrollView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            float t = Math.max(0f, Math.min(1f, (scrollY - fadeStart) / (fadeEnd - fadeStart)));
            tvTopBarTitle.setAlpha(t);
            tvTopBarTitle.setTranslationY((1f - t) * slideRange);
            float h = Math.max(0f, Math.min(1f, (scrollY - hzFadeStart) / (hzFadeEnd - hzFadeStart)));
            tvTopBarHz.setAlpha(h);
            tvTopBarHz.setTranslationY((1f - h) * slideRange);
        });

        return rootView;
    }

    private void buildSectionHero() {
        secHero = new LinearLayout(this);
        secHero.setOrientation(LinearLayout.VERTICAL);

        heroCard = createHyperCard();
        heroCard.setPadding(dp(18), dp(18), dp(18), dp(16));

        heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);

        hzGroup = new LinearLayout(this);
        hzGroup.setOrientation(LinearLayout.HORIZONTAL);
        hzGroup.setGravity(Gravity.BOTTOM);
        hzGroup.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
        tvStatusPill.setTextSize(12);
        tvStatusPill.setSingleLine(true);
        tvStatusPill.setEllipsize(TextUtils.TruncateAt.END);
        tvStatusPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvStatusPill.setPadding(dp(11), dp(6), dp(11), dp(6));
        heroTop.addView(tvStatusPill);

        heroCard.addView(heroTop);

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

        View heroDiv = createHairlineDivider(0);
        LinearLayout.LayoutParams hdLp = (LinearLayout.LayoutParams) heroDiv.getLayoutParams();
        hdLp.topMargin = dp(14);
        hdLp.bottomMargin = dp(12);
        heroCard.addView(heroDiv);

        tvDisplayVal = addMetaKeyValueRow(heroCard, "当前屏幕", "--");
        tvServiceVal = addMetaKeyValueRow(heroCard, "底层状态", "--");
        ((LinearLayout.LayoutParams) ((View) tvServiceVal.getParent()).getLayoutParams()).topMargin = dp(6);

        secHero.addView(heroCard, cardMargin(0, 14));
    }

    private void buildSectionModes() {
        secModes = new LinearLayout(this);
        secModes.setOrientation(LinearLayout.VERTICAL);
        secModes.addView(createSectionHeader("刷新率档位"));

        LinearLayout modeCard = createHyperCard();
        modeCard.setPadding(dp(12), dp(12), dp(12), dp(12));

        modeGridContainer = new LinearLayout(this);
        modeGridContainer.setOrientation(LinearLayout.VERTICAL);
        modeCard.addView(modeGridContainer);

        tvFeedback = new TextView(this);
        tvFeedback.setTextSize(12);
        tvFeedback.setTextColor(colorTextSecondary);
        tvFeedback.setPadding(dp(4), dp(11), dp(4), dp(2));
        modeCard.addView(tvFeedback);

        secModes.addView(modeCard, cardMargin(0, 14));
    }

    private void buildSectionStrategy() {
        secStrategy = new LinearLayout(this);
        secStrategy.setOrientation(LinearLayout.VERTICAL);
        secStrategy.addView(createSectionHeader("锁帧策略"));

        LinearLayout strategyCard = createHyperCard();

        boolean hasVrr = RefreshController.hasVrrService();

        swStrongLock = new HyperSwitch(this);
        swStrongLock.setTheme(darkMode, colorAccent);
        strategyCard.addView(createHyperSwitchRow(
                "强锁模式",
                "140 级高优先权压制温控与低亮度降频（会增加发热耗电）；关闭切换为 70 级温控友好并保留高温保护",
                swStrongLock, true, false));
        strategyCard.addView(createHairlineDivider(18));

        swDisableAdfr = new HyperSwitch(this);
        swDisableAdfr.setTheme(darkMode, colorAccent);
        strategyCard.addView(createHyperSwitchRow(
                "禁止静止掉帧",
                hasVrr
                        ? "锁定时关闭 ADFR / TouchIdle，阻止 LTPO 屏幕静止画面回落低帧率"
                        : "仅适用于支持 ADFR 的 LTPO OLED 屏幕（当前设备未检测到 VRR 服务，开启无额外效果）",
                swDisableAdfr, false, false));
        strategyCard.addView(createHairlineDivider(18));

        View shizukuRow = createHyperChevronRow(
                "ADFR 3.0 彻底防 1Hz（Shizuku）",
                hasVrr
                        ? "仅用于 LTPO OLED 屏静止防掉帧或系统级兼容回退（可选，常规机型不开启也可锁档）"
                        : "主要用于 LTPO OLED 屏 ADFR 防掉帧（当前设备非 VRR 屏，仅在需要系统级兼容通道时可选）",
                "检测中",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    onShizukuRowClicked();
                },
                false, false);
        tvShizukuHint = (TextView) shizukuRow.getTag();
        strategyCard.addView(shizukuRow);
        strategyCard.addView(createHairlineDivider(18));

        View appRulesRow = createHyperChevronRow(
                "分应用刷新率规则",
                "按前台应用独立指定自适应或固定刷新率，兼顾流畅与续航",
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
                "省电模式下禁用高刷",
                hasVrr
                        ? "开启省电或超级省电时自动暂停高刷并恢复 LTPO，退出省电后自动恢复"
                        : "开启省电或超级省电时自动暂停高刷锁定并恢复系统默认调度，退出省电后自动恢复",
                swPowerSaveDisable, false, true));

        secStrategy.addView(strategyCard, cardMargin(0, 14));
    }

    @SuppressWarnings("deprecation")
    private void applyLegacyOpenTransition() {
        overridePendingTransition(R.anim.hyper_slide_in_right, R.anim.hyper_slide_out_left);
    }

    private void buildSectionPlatform() {
        secPlatform = new LinearLayout(this);
        secPlatform.setOrientation(LinearLayout.VERTICAL);
        secPlatform.addView(createSectionHeader("显示增强引擎"));

        LinearLayout platformCard = createHyperCard();
        HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);
        PlatformRuntime rt = PlatformRuntime.getInstance(this);

        // Actual active backend + active algorithm live status line & quick preset chips
        LinearLayout headerWrap = new LinearLayout(this);
        headerWrap.setOrientation(LinearLayout.VERTICAL);
        headerWrap.setPadding(dp(16), dp(14), dp(16), dp(12));

        tvPlatformLiveState = new TextView(this);
        tvPlatformLiveState.setTextSize(12.5f);
        tvPlatformLiveState.setLineSpacing(dpf(2), 1f);
        tvPlatformLiveState.setTextColor(colorInfoText);
        tvPlatformLiveState.setBackground(roundBg(colorInfoBg, 12, 0f, 0));
        tvPlatformLiveState.setPadding(dp(11), dp(8), dp(11), dp(8));
        headerWrap.addView(tvPlatformLiveState);

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = dp(10);
        chipScroll.setLayoutParams(csLp);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        platformPresetChips.clear();
        PlatformRuntime.EnhancementPreset currentPreset = rt.getRequestedPreset();
        for (PlatformRuntime.EnhancementPreset preset : PlatformRuntime.EnhancementPreset.values()) {
            TextView chip = HyperUiKit.createChip(this, uiPalette, preset.shortLabel, preset == currentPreset, v -> {
                rt.applyEnhancementPreset(this, preset);
                updatePlatformSectionStatus();
                Toast.makeText(this, "已切换增强预设：" + preset.displayName, Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = dp(7);
            chipRow.addView(chip, cLp);
            platformPresetChips.put(preset, chip);
        }
        chipScroll.addView(chipRow);
        headerWrap.addView(chipScroll);
        platformCard.addView(headerWrap);
        platformCard.addView(createHairlineDivider(18));

        View studioRow = createHyperChevronRow(
                "显示增强工作室（分辨率 · FSR超分 · 插帧）",
                "7 级分辨率控制、免 Root FSR 1.0/CAS/Anime4K 超分、基准测试与实验性光流插帧",
                "进入",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    HyperUiKit.launchSubActivity(this, DisplayStudioActivity.class);
                },
                false, false);
        tvPlatformStudioHint = (TextView) studioRow.getTag();
        platformCard.addView(studioRow);
        platformCard.addView(createHairlineDivider(18));

        View backendsRow = createHyperChevronRow(
                "权限后端管理（8 后端 · 无线ADB · 一次性授权）",
                "按优先级管理 8 级权限通道、无线 ADB 配对、一次性持久授权与显式 Root 开关",
                "管理",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    HyperUiKit.launchSubActivity(this, PermissionBackendsActivity.class);
                },
                false, false);
        tvPlatformBackendsHint = (TextView) backendsRow.getTag();
        platformCard.addView(backendsRow);
        platformCard.addView(createHairlineDivider(18));

        platformCard.addView(createHyperChevronRow(
                "设备兼容与 GPU 能力画像",
                "查看厂商适配器、LTPO/VRR/ARR、折叠屏姿态、Vulkan/GLES 能力与签名兼容库",
                "查看",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    HyperUiKit.launchSubActivity(this, DeviceCompatActivity.class);
                },
                false, false));
        platformCard.addView(createHairlineDivider(18));

        platformCard.addView(createHyperChevronRow(
                "诊断与安全恢复中心",
                "实时 16 项性能热控遥测、降级日志、系统快照记录与完整零隐私报告",
                "诊断",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    HyperUiKit.launchSubActivity(this, DiagnosticsCenterActivity.class);
                },
                false, false));
        platformCard.addView(createHairlineDivider(18));

        swFpsOverlay = new HyperSwitch(this);
        swFpsOverlay.setTheme(darkMode, colorAccent);
        swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
        swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
        platformCard.addView(createHyperSwitchRow(
                "实时 FPS 悬浮窗",
                "轻量化防触摸拦截悬浮胶囊：显示实时 Hz、帧时间/FPS（不可读显示 N/A）与温控状态",
                swFpsOverlay,
                false, false));
        platformCard.addView(createHairlineDivider(18));

        // Compact two-button safety bar: One-Tap Restore Default + Emergency Stop
        LinearLayout safetyBar = new LinearLayout(this);
        safetyBar.setOrientation(LinearLayout.HORIZONTAL);
        safetyBar.setPadding(dp(16), dp(12), dp(16), dp(14));

        TextView btnRestore = HyperUiKit.createActionButton(
                this, uiPalette, "一键恢复默认", colorAccent, colorAccentSoft, 0,
                v -> {
                    PlatformRuntime.SafetyActionReport rep = rt.restoreAllDefaults(this);
                    syncControlsFromPrefs();
                    updatePlatformSectionStatus();
                    updateLiveDisplayReadout();
                    Toast.makeText(this, rep.summary, Toast.LENGTH_LONG).show();
                });
        safetyBar.addView(btnRestore, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        TextView btnEmergency = HyperUiKit.createActionButton(
                this, uiPalette, "紧急停止", uiPalette.red, uiPalette.redSoft, uiPalette.red,
                v -> {
                    PlatformRuntime.SafetyActionReport rep = rt.emergencyStop(this);
                    syncControlsFromPrefs();
                    updatePlatformSectionStatus();
                    updateLiveDisplayReadout();
                    Toast.makeText(this, rep.summary, Toast.LENGTH_LONG).show();
                });
        LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        emLp.leftMargin = dp(10);
        safetyBar.addView(btnEmergency, emLp);

        platformCard.addView(safetyBar);
        secPlatform.addView(platformCard, cardMargin(0, 14));
    }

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
                    Toast.makeText(this, "请先授予「显示在其他应用的上层」权限，再返回开启悬浮窗", Toast.LENGTH_LONG).show();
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

    private void updatePlatformSectionStatus() {
        if (tvPlatformLiveState == null) return;
        try {
            PlatformRuntime rt = PlatformRuntime.getInstance(this);
            PlatformRuntime.EffectiveRuntimeState eff = rt.getEffectiveRuntimeState();
            tvPlatformLiveState.setText("请求：" + eff.requestedPreset.displayName + " ｜ " + eff.conciseBannerText);
            if (tvPlatformStudioHint != null) {
                tvPlatformStudioHint.setText(eff.srState.isActive() ? "超分运行中" : "进入");
            }
            if (tvPlatformBackendsHint != null) {
                tvPlatformBackendsHint.setText(eff.activeBackendLabel);
            }
            HyperUiKit.Palette uiPalette = HyperUiKit.Palette.from(this);
            for (Map.Entry<PlatformRuntime.EnhancementPreset, TextView> e : platformPresetChips.entrySet()) {
                HyperUiKit.styleChip(this, uiPalette, e.getValue(), e.getKey() == eff.requestedPreset);
            }
            if (swFpsOverlay != null && swFpsOverlay.isChecked() != FpsOverlayService.isRunning()) {
                swFpsOverlay.setOnCheckedChangeListener(null);
                swFpsOverlay.setChecked(FpsOverlayService.isRunning(), false);
                swFpsOverlay.setOnCheckedChangeListener((sw, isChecked) -> onFpsOverlayToggled(isChecked));
            }
        } catch (Throwable ignored) {}
    }

    private void buildSectionAuto() {
        secAuto = new LinearLayout(this);
        secAuto.setOrientation(LinearLayout.VERTICAL);
        secAuto.addView(createSectionHeader("控制中心与自动化"));

        LinearLayout autoCard = createHyperCard();

        swTileCycle = new HyperSwitch(this);
        swTileCycle.setTheme(darkMode, colorAccent);
        autoCard.addView(createHyperSwitchRow(
                "控制中心磁贴循环切档",
                "开启：单击磁贴按本机支持档位依次循环；关闭：一键开关自动与锁定",
                swTileCycle, true, false));
        autoCard.addView(createHairlineDivider(18));

        swBootRestore = new HyperSwitch(this);
        swBootRestore.setTheme(darkMode, colorAccent);
        autoCard.addView(createHyperSwitchRow(
                "开机自动恢复锁定",
                "重启后自动按上次选定档位尝试恢复锁定（部分机型需放行自启动；若依赖 Shizuku 兼容通道需重启后重新激活 Shizuku）",
                swBootRestore, false, false));
        autoCard.addView(createHairlineDivider(18));

        autoCard.addView(createHyperChevronRow(
                "添加到控制中心",
                "在下拉控制中心添加「丝滑喵」快捷开关",
                "快捷磁贴",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    requestAddQsTile();
                },
                false, true));

        secAuto.addView(autoCard, cardMargin(0, 14));
    }

    private void buildSectionAbout() {
        secAbout = new LinearLayout(this);
        secAbout.setOrientation(LinearLayout.VERTICAL);
        secAbout.addView(createSectionHeader("关于"));

        LinearLayout aboutCard = createHyperCard();
        aboutCard.addView(createAuthorRow());
        aboutCard.addView(createHairlineDivider(18));
        aboutCard.addView(createHyperChevronRow(
                "兼容性诊断信息",
                "复制机型、刷新率模式与底层通道状态（不含隐私），便于排查机型与系统适配",
                "复制",
                v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    copyDiagnosticReport();
                },
                false, false));
        aboutCard.addView(createHairlineDivider(18));
        aboutCard.addView(createAboutVersionRow());
        secAbout.addView(aboutCard, cardMargin(0, 14));
    }

    /**
     * Multi-device responsive layout engine driven by actual live container width.
     * Supports ultra-compact split-screen/floating windows, standard phones & foldable cover screens,
     * unfolded foldables (2-pane bento dashboard), and landscape tablets.
     */
    private void applyResponsiveLayout(int liveWidthPx, boolean animate) {
        if (rootView == null || liveWidthPx <= 0) return;
        lastAppliedWidthPx = liveWidthPx;
        int safeWidthPx = Math.max(1, liveWidthPx - insetLeftPx - insetRightPx);
        float widthDp = safeWidthPx / getResources().getDisplayMetrics().density;

        int newTier;
        if (widthDp < 360f) {
            newTier = TIER_ULTRA_COMPACT;
        } else if (widthDp < 600f) {
            newTier = TIER_COMPACT;
        } else if (widthDp < 840f) {
            newTier = TIER_UNFOLDED;
        } else {
            newTier = TIER_EXPANDED;
        }

        applyHorizontalAndBottomPadding(liveWidthPx);

        boolean wantSingleCol = (widthDp < 320f);
        if (wantSingleCol != singleColModeGrid) {
            singleColModeGrid = wantSingleCol;
            rebuildRateGridIfNeeded(true);
        }

        boolean dualPane = (newTier == TIER_UNFOLDED || newTier == TIER_EXPANDED);

        // Adaptive typography & Hero header orientation so 120 Hz + pill NEVER squeeze or wrap
        float estHeroInnerDp;
        if (dualPane) {
            float maxContentDp = (newTier == TIER_EXPANDED) ? 980f : 880f;
            float sideDp = (newTier == TIER_EXPANDED) ? 28f : 20f;
            float gutterDp = (newTier == TIER_EXPANDED) ? 22f : 16f;
            float contentDp = Math.min(widthDp - 2f * sideDp, maxContentDp);
            estHeroInnerDp = (contentDp - gutterDp) * (1f / 2.04f) - 36f;
        } else {
            float sideDp = (newTier == TIER_ULTRA_COMPACT) ? 12f : 16f;
            estHeroInnerDp = widthDp - 2f * sideDp - 36f;
        }

        boolean tierChanged = (newTier != currentLayoutTier);
        boolean stackHeroPill = (estHeroInnerDp < 285f);

        int metaMaxLines = (estHeroInnerDp < 340f || widthDp < 420f) ? 2 : 1;
        if (tvDisplayVal != null) tvDisplayVal.setMaxLines(metaMaxLines);
        if (tvServiceVal != null) tvServiceVal.setMaxLines(metaMaxLines);

        if (tierChanged || stackHeroPill != lastStackHeroPill) {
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
            if (newTier == TIER_ULTRA_COMPACT) {
                tvLargeTitle.setTextSize(26);
                tvLiveHz.setTextSize(widthDp < 300f ? 36 : 40);
                tvUnit.setTextSize(15);
            } else if (dualPane) {
                tvLargeTitle.setTextSize(30);
                tvLiveHz.setTextSize(stackHeroPill ? 42 : 46);
                tvUnit.setTextSize(16);
            } else {
                tvLargeTitle.setTextSize(30);
                tvLiveHz.setTextSize(46);
                tvUnit.setTextSize(16);
            }
        }

        if (!tierChanged) {
            return;
        }
        int prevTier = currentLayoutTier;
        currentLayoutTier = newTier;

        // Cleanly reparent section blocks between 1-pane and 2-pane without recreating controls
        detachFromParent(secHero);
        detachFromParent(secModes);
        detachFromParent(secStrategy);
        detachFromParent(secPlatform);
        detachFromParent(secAuto);
        detachFromParent(secAbout);
        detachFromParent(tvTip);

        if (dualPane) {
            rightPane.setVisibility(View.VISIBLE);
            LinearLayout.LayoutParams rpLp = (LinearLayout.LayoutParams) rightPane.getLayoutParams();
            rpLp.leftMargin = dp(newTier == TIER_EXPANDED ? 22 : 16);
            rightPane.setLayoutParams(rpLp);

            // Left pane: Live Hero + Refresh Modes + About
            leftPane.addView(secHero);
            leftPane.addView(secModes);
            leftPane.addView(secAbout);

            // Right pane: Lock Strategy + Display Enhancement Platform + Control Center & Automation + Footer Caption
            rightPane.addView(secStrategy);
            rightPane.addView(secPlatform);
            rightPane.addView(secAuto);
            rightPane.addView(tvTip);
        } else {
            rightPane.setVisibility(View.GONE);
            leftPane.addView(secHero);
            leftPane.addView(secModes);
            leftPane.addView(secStrategy);
            leftPane.addView(secPlatform);
            leftPane.addView(secAuto);
            leftPane.addView(secAbout);
            leftPane.addView(tvTip);
        }

        // Reset scroll bar header fade cleanly when switching fold states
        if (scrollView != null) {
            int sy = scrollView.getScrollY();
            float t = Math.max(0f, Math.min(1f, (sy - dpf(14)) / dpf(40)));
            tvTopBarTitle.setAlpha(t);
            tvTopBarTitle.setTranslationY((1f - t) * dpf(6));
            float h = Math.max(0f, Math.min(1f, (sy - dpf(84)) / dpf(50)));
            tvTopBarHz.setAlpha(h);
            tvTopBarHz.setTranslationY((1f - h) * dpf(6));
        }

        if (animate && prevTier != TIER_NONE) {
            View[] targets = dualPane
                    ? new View[]{pageHeaderBlock, leftPane, rightPane}
                    : new View[]{pageHeaderBlock, secHero, secModes, secStrategy};
            MotionKit.animateFoldOrResizeSettle(targets, this);
        }
    }

    private void applyHorizontalAndBottomPadding(int liveWidthPx) {
        if (contentContainer == null || topBar == null || liveWidthPx <= 0) return;
        int safeWidthPx = Math.max(1, liveWidthPx - insetLeftPx - insetRightPx);
        float widthDp = safeWidthPx / getResources().getDisplayMetrics().density;

        int minPad;
        int maxContentPx;
        if (widthDp < 360f) {
            minPad = dp(12);
            maxContentPx = safeWidthPx;
        } else if (widthDp < 600f) {
            minPad = dp(16);
            maxContentPx = safeWidthPx;
        } else if (widthDp < 840f) {
            minPad = dp(20);
            maxContentPx = dp(880);
        } else {
            minPad = dp(28);
            maxContentPx = dp(980);
        }

        int sidePad = Math.max(minPad, (safeWidthPx - maxContentPx) / 2);
        int leftPad = insetLeftPx + sidePad;
        int rightPad = insetRightPx + sidePad;
        contentContainer.setPadding(leftPad, dp(2), rightPad, insetBottomPx + dp(28));
        topBar.setPadding(leftPad + dp(4), dp(4), rightPad + dp(4), dp(4));
    }

    private static void detachFromParent(View v) {
        if (v == null) return;
        ViewGroup p = (ViewGroup) v.getParent();
        if (p != null) {
            p.removeView(v);
        }
    }

    private void rebuildRateGridIfNeeded(boolean force) {
        int[] detected = DeviceProfile.getSelectableRateIds(this, getActiveDisplaySafe());
        if (!force && Arrays.equals(detected, rateIds) && builtGridSingleCol == singleColModeGrid) {
            return;
        }
        rateIds = detected;
        builtGridSingleCol = singleColModeGrid;
        modeGridContainer.removeAllViews();

        int n = rateIds.length;
        rateCards = new LinearLayout[n];
        rateTitleViews = new TextView[n];
        rateDescViews = new TextView[n];
        rateCheckBadges = new FrameLayout[n];
        rateCheckIcons = new ImageView[n];

        if (singleColModeGrid) {
            for (int i = 0; i < n; i++) {
                LinearLayout tile = buildModeSubTile(i, rateIds[i]);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) {
                    tLp.topMargin = dp(8);
                }
                modeGridContainer.addView(tile, tLp);
            }
            refreshModeCardStyles(false);
            return;
        }

        int idx = 0;
        boolean oddCount = (n % 2 == 1);
        if (oddCount && n > 0) {
            LinearLayout topTile = buildModeSubTile(0, rateIds[0]);
            topTile.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            modeGridContainer.addView(topTile);
            idx = 1;
        }

        int rowIndex = oddCount ? 1 : 0;
        while (idx < n) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (rowIndex > 0) {
                rLp.topMargin = dp(10);
            }

            LinearLayout leftTile = buildModeSubTile(idx, rateIds[idx]);
            leftTile.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(leftTile);
            idx++;

            if (idx < n) {
                LinearLayout rightTile = buildModeSubTile(idx, rateIds[idx]);
                LinearLayout.LayoutParams rtLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                rtLp.leftMargin = dp(10);
                rightTile.setLayoutParams(rtLp);
                row.addView(rightTile);
                idx++;
            }

            modeGridContainer.addView(row, rLp);
            rowIndex++;
        }

        refreshModeCardStyles(false);
    }

    private LinearLayout buildModeSubTile(int idx, final int chosenRate) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(14), dp(13), dp(14), dp(13));
        tile.setClickable(true);
        tile.setFocusable(true);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvT = new TextView(this);
        tvT.setText(Prefs.rateCardTitle(chosenRate));
        tvT.setTextSize(16);
        tvT.setMaxLines(1);
        tvT.setEllipsize(TextUtils.TruncateAt.END);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setFontFeatureSettings("tnum");
        head.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout badge = new FrameLayout(this);
        int badgeSize = dp(20);
        badge.setLayoutParams(new LinearLayout.LayoutParams(badgeSize, badgeSize));

        ImageView ivCheck = new ImageView(this);
        ivCheck.setImageResource(R.drawable.ic_hyper_check);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER);
        badge.addView(ivCheck, cLp);
        head.addView(badge);

        tile.addView(head);

        TextView tvD = new TextView(this);
        tvD.setText(Prefs.rateCardDesc(chosenRate));
        tvD.setTextSize(12);
        tvD.setMaxLines(1);
        tvD.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(4);
        tile.addView(tvD, dLp);

        MotionKit.attachPressFeedback(tile, 0.965f);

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
        lp.topMargin = dp(4);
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

    private TextView addMetaKeyValueRow(LinearLayout parent, String label, String initialVal) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvK = new TextView(this);
        tvK.setText(label);
        tvK.setTextSize(13);
        tvK.setTextColor(colorTextSecondary);
        row.addView(tvK);

        TextView tvV = new TextView(this);
        tvV.setText(initialVal);
        tvV.setTextSize(13);
        tvV.setMaxLines(2);
        tvV.setEllipsize(TextUtils.TruncateAt.END);
        tvV.setGravity(Gravity.END);
        tvV.setTextColor(colorTextPrimary);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vLp.leftMargin = dp(12);
        row.addView(tvV, vLp);

        parent.addView(row);
        return tvV;
    }

    private View createHyperSwitchRow(String title, String desc, HyperSwitch sw,
                                      boolean topRound, boolean bottomRound) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(15), dp(18), dp(15));
        row.setMinimumHeight(dp(62));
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
        tvT.setTextSize(16);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(colorTextPrimary);
        texts.addView(tvT);

        TextView tvD = new TextView(this);
        tvD.setText(desc);
        tvD.setTextSize(12.5f);
        tvD.setLineSpacing(dpf(2), 1f);
        tvD.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(3);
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
        row.setPadding(dp(18), dp(15), dp(16), dp(15));
        row.setMinimumHeight(dp(62));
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
        tvT.setTextSize(16);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(colorTextPrimary);
        texts.addView(tvT);

        TextView tvD = new TextView(this);
        tvD.setText(desc);
        tvD.setTextSize(12.5f);
        tvD.setLineSpacing(dpf(2), 1f);
        tvD.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(3);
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
        row.setPadding(dp(18), dp(14), dp(16), dp(14));
        row.setMinimumHeight(dp(72));
        row.setBackground(hyperRowRipple(true, false));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            openGitHubRepo();
        });

        FrameLayout avatarWrap = new FrameLayout(this);
        int wrapSize = dp(46);
        LinearLayout.LayoutParams awLp = new LinearLayout.LayoutParams(wrapSize, wrapSize);
        awLp.rightMargin = dp(14);
        avatarWrap.setLayoutParams(awLp);
        avatarWrap.setBackground(roundBg(colorSubTile, 23, 1f, colorDivider));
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
        tvName.setTextSize(16.5f);
        tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvName.setTextColor(colorTextPrimary);
        texts.addView(tvName);

        TextView tvDesc = new TextView(this);
        tvDesc.setText("开源作者 · SmoothNya");
        tvDesc.setTextSize(12.5f);
        tvDesc.setMaxLines(1);
        tvDesc.setEllipsize(TextUtils.TruncateAt.END);
        tvDesc.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(2);
        texts.addView(tvDesc, dLp);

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
        row.setPadding(dp(18), dp(14), dp(18), dp(14));
        row.setMinimumHeight(dp(52));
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

    private void copyDiagnosticReport() {
        try {
            String report = RefreshController.buildDiagnosticReport(this, getActiveDisplaySafe());
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya Diagnostic", report));
                Toast.makeText(this, "已复制诊断信息（不含隐私数据），可直接粘贴反馈", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "剪贴板不可用", Toast.LENGTH_SHORT).show();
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
            Toast.makeText(this, "请开启「允许修改系统设置」，再返回重试锁定刷新率", Toast.LENGTH_LONG).show();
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

    private void updateShizukuRowStatus() {
        if (tvShizukuHint == null) return;
        if (ShizukuBridge.isPermissionGranted()) {
            tvShizukuHint.setText("已授权");
            tvShizukuHint.setTextColor(colorAccent);
        } else if (ShizukuBridge.isBinderAlive()) {
            tvShizukuHint.setText("点击授权");
            tvShizukuHint.setTextColor(colorAmberText);
        } else {
            tvShizukuHint.setText("未运行");
            tvShizukuHint.setTextColor(colorTextSecondary);
        }
    }

    private void onShizukuRowClicked() {
        if (ShizukuBridge.isPermissionGranted()) {
            applyAndRefreshUi();
            Toast.makeText(this, RefreshController.hasVrrService()
                    ? "Shizuku 已授权，ADFR 3.0 防掉帧与系统级兼容通道已就绪"
                    : "Shizuku 已授权（系统级兼容通道已就绪；当前非 VRR 屏无需 ADFR 防 1Hz）",
                    Toast.LENGTH_SHORT).show();
        } else if (ShizukuBridge.isBinderAlive()) {
            ShizukuBridge.requestPermission(1001);
        } else {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (launch != null) {
                    startActivity(launch);
                    Toast.makeText(this, "请先启动 Shizuku 服务，再返回本页授权", Toast.LENGTH_LONG).show();
                    return;
                }
            } catch (Throwable ignored) {}
            Toast.makeText(this, "未检测到运行中的 Shizuku（常规机型不安装也可正常锁高刷）", Toast.LENGTH_LONG).show();
        }
    }

    private void syncControlsFromPrefs() {
        int rateId = Prefs.getTargetRateId(this);
        boolean strong = Prefs.isStrongLock(this);
        boolean disableAdfr = Prefs.isDisableAdfr(this);
        boolean disableOnPowerSave = Prefs.isDisableOnPowerSave(this);
        boolean cycle = Prefs.isTileCycleMode(this);
        boolean boot = Prefs.isAutoRestoreOnBoot(this);

        swStrongLock.setOnCheckedChangeListener(null);
        swDisableAdfr.setOnCheckedChangeListener(null);
        swPowerSaveDisable.setOnCheckedChangeListener(null);
        swTileCycle.setOnCheckedChangeListener(null);
        swBootRestore.setOnCheckedChangeListener(null);

        swStrongLock.setChecked(strong, false);
        swDisableAdfr.setChecked(disableAdfr, false);
        swPowerSaveDisable.setChecked(disableOnPowerSave, false);
        swTileCycle.setChecked(cycle, false);
        swBootRestore.setChecked(boot, false);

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
            tvFeedback.setText("未检测到 Oplus 刷新率服务，请先轻触上方提示授予「修改系统设置」以使用配置回退");
        } else if (rateId == Prefs.RATE_AUTO) {
            if (is60HzOnly) {
                tvFeedback.setText("当前屏幕硬件最高 " + displayMaxHz + " Hz，仅支持系统自动与基础 60 Hz 锁定");
            } else {
                tvFeedback.setText("当前由系统自动调度刷新率，轻触上方卡片即可全局锁定");
            }
        } else if (RefreshController.isPausedByPowerSave(this)) {
            tvFeedback.setText("省电模式已暂停高刷（目标 " + Prefs.rateLabel(rateId) + "，退出省电后自动恢复）");
        } else {
            String base = "当前策略：" + (strong ? "140 级强锁" : "70 级温控友好")
                    + " · " + Prefs.rateLabel(rateId);
            if (RefreshController.hasVrrService()) {
                base += (disableAdfr ? " · 已禁止静止掉帧" : " · 允许静态降帧");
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
        int splitAppRule = RefreshController.getActiveAppRuleOverride(this);
        final String splitNote = (explicitGlobalTap && isInMultiWindowMode()
                && splitAppRule != Prefs.RULE_FOLLOW_GLOBAL && splitAppRule != targetRateId)
                ? ("（分屏应用存在独立规则：" + Prefs.ruleBadgeLabel(splitAppRule) + "）")
                : "";
        boolean hasVrr = RefreshController.hasVrrService();

        if (!r.ok) {
            if (needsWriteSettingsFallbackPermission()) {
                tvFeedback.setText("未检测到 Oplus 服务，请先轻触上方提示授予「修改系统设置」权限");
                Toast.makeText(this, "请授予「修改系统设置」权限以启用系统配置回退", Toast.LENGTH_SHORT).show();
            } else {
                tvFeedback.setText(r.message);
                Toast.makeText(this, r.message, Toast.LENGTH_SHORT).show();
            }
        } else if (r.pausedByPowerSave) {
            tvFeedback.setText(r.message);
        } else if (r.adfrPermissionMissing && disableAdfr
                && effectiveRate != Prefs.RATE_AUTO && hasVrr) {
            tvFeedback.setText(r.message + "（如需禁静止掉帧，请授权 Shizuku 或 ADB）" + splitNote);
        } else {
            tvFeedback.setText(r.message
                    + (effectiveRate != Prefs.RATE_AUTO && disableAdfr && r.adfrUpdated && hasVrr
                    ? " · ADFR/OTI 已关闭" : "")
                    + splitNote);
        }
        if (r.ok && !r.pausedByPowerSave && effectiveRate != Prefs.RATE_AUTO) {
            RefreshController.verifyAndEscalateAsync(
                    this, getActiveDisplaySafe(), effectiveRate, strongLock, vr -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (vr.displayUnsupported) {
                            int capHz = vr.displayMaxHz > 0 ? vr.displayMaxHz : vr.liveHz;
                            tvFeedback.setText("当前屏幕硬件最高 " + capHz + " Hz（已保留目标 " + vr.targetHz + " Hz 设置）");
                        } else if (vr.verified && vr.escalated) {
                            tvFeedback.setText("已通过兼容通道锁定 " + vr.targetHz + " Hz（" + vr.pathLabel + "）" + splitNote);
                        } else if (!vr.verified) {
                            if (vr.systemCapped60) {
                                tvFeedback.setText("系统刷新率当前设为「标准 60Hz」，请先在系统显示设置中改为「智能切换」或「高」");
                            } else if (vr.systemCappedBelowTarget
                                    || (vr.targetHz > 122 && vr.liveHz >= 115 && vr.liveHz <= 125)) {
                                tvFeedback.setText("目标 " + vr.targetHz + " Hz 疑似受系统 120Hz 上限、单脉冲 DC 调光或游戏白名单限制");
                            } else {
                                tvFeedback.setText("实测仍为 " + vr.liveHz + " Hz（目标 " + vr.targetHz
                                        + " Hz），轻触上方提示或「关于 → 兼容性诊断信息」可复制报告反馈");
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
        if (d != null) {
            Display.Mode mode = null;
            try {
                mode = d.getMode();
            } catch (Throwable ignored) {}
            if (mode != null) {
                liveHz = Math.round(mode.getRefreshRate());
                if (liveHz != lastDisplayedHz) {
                    MotionKit.animateHzNumber(tvLiveHz, lastDisplayedHz, liveHz);
                    lastDisplayedHz = liveHz;
                }
                tvTopBarHz.setText(liveHz + " Hz");
                int w = mode.getPhysicalWidth();
                int h = mode.getPhysicalHeight();
                String form = DeviceProfile.describeScreenFormFactor(this, d, isInMultiWindowMode());
                tvDisplayVal.setText(form + " · " + w + "×" + h + " · 模式 #" + mode.getModeId());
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
            if (target == Prefs.RATE_AUTO) {
                setStatusPill("系统自动", colorTextSecondary, colorPillInactive);
            } else {
                setStatusPill("需修改系统设置", colorAmberText, colorAmberBg);
            }
            showHeroBanner(
                    "未检测到 Oplus 刷新率服务，当前设备仅支持系统配置回退。轻触授予「修改系统设置」权限 ›",
                    true,
                    v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        openWriteSettingsPermission();
                    });
        } else if (target == Prefs.RATE_AUTO) {
            setStatusPill("系统自动", colorTextSecondary, colorPillInactive);
            if (is60HzOnlyPanel) {
                showHeroBanner("当前屏幕硬件最高 " + displayMaxHz + " Hz，软件无法突破物理刷新率上限", false, null);
            } else {
                hideHeroBanner();
            }
        } else if (paused) {
            setStatusPill("省电已暂停", colorAmberText, colorAmberBg);
            showHeroBanner(
                    "当前处于省电模式，已自动暂停高刷；退出省电后将自动恢复 " + Prefs.rateLabel(target),
                    true,
                    null);
        } else if (displayPhysicallyCapped) {
            int capHz = displayMaxHz > 0 ? displayMaxHz : liveHz;
            setStatusPill("当前屏幕最高 " + capHz + "Hz", colorInfoText, colorInfoBg);
            boolean primaryNonFoldable = (d.getDisplayId() == Display.DEFAULT_DISPLAY && !DeviceProfile.isLikelyFoldable());
            String capMsg = (is60HzOnlyPanel && primaryNonFoldable)
                    ? ("当前屏幕硬件最高 " + capHz + " Hz，软件无法突破物理刷新率上限")
                    : ("当前活动屏幕硬件最高 " + capHz + " Hz（已设目标 " + targetHz + " Hz），切回高刷主/内屏后自动恢复生效");
            showHeroBanner(capMsg, false, null);
        } else if (capped60) {
            setStatusPill("受系统 60Hz 限制", colorAmberText, colorAmberBg);
            showHeroBanner(
                    "检测到系统刷新率设为「标准 60Hz」，会限制高刷锁定。轻触此处前往显示设置改为「智能切换」或「高」 ›",
                    true,
                    v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        openDisplaySettings();
                    });
        } else if (cappedBelowTarget) {
            boolean dcActive = (targetHz > 122 && RefreshController.isSinglePulseDcDimmingActive(this));
            int ceilingHz = RefreshController.getSystemCeilingHz(this, targetHzF);
            if (targetHz > 122) {
                setStatusPill(dcActive ? "受单脉冲 DC 限制" : "受 120Hz 上限限制", colorAmberText, colorAmberBg);
                String msg = dcActive
                        ? "检测到已开启单脉冲 / 类 DC 调光，部分高刷屏会限制在 120Hz 上限。轻触前往显示设置调整调光或刷新率 ›"
                        : "目标 " + targetHz + " Hz 当前受系统 120Hz 档位、单脉冲 DC 调光或游戏白名单限制。轻触前往显示设置检查 ›";
                showHeroBanner(msg, true, v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    openDisplaySettings();
                });
            } else {
                int shownCap = ceilingHz > 0 ? ceilingHz : liveHz;
                setStatusPill("受系统 " + shownCap + "Hz 限制", colorAmberText, colorAmberBg);
                showHeroBanner(
                        "检测到系统刷新率上限为 " + shownCap + " Hz，限制了目标 " + targetHz + " Hz 锁定。轻触前往显示设置调整 ›",
                        true,
                        v -> {
                            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                            openDisplaySettings();
                        });
            }
        } else if (verifyFailed) {
            setStatusPill("未生效 · " + liveHz + "Hz", colorAmberText, colorAmberBg);
            showHeroBanner(
                    "实测仍为 " + liveHz + " Hz（目标 " + targetHz
                            + " Hz），当前系统版本可能限制了免权限通道。轻触复制诊断信息反馈机型 ›",
                    true,
                    v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        copyDiagnosticReport();
                    });
        } else {
            String pill = (strong ? "强锁 " : "锁定 ") + Prefs.shortRateLabel(target);
            if (zeroDropOn) {
                pill += " · 恒定防掉帧";
            } else if (hasVrr && (adfrState == 3 || factoryMode == 1)) {
                pill += " · 防掉帧";
            }
            setStatusPill(pill, colorAccent, colorAccentSoft);
            if (is60HzOnlyPanel) {
                showHeroBanner("当前屏幕硬件最高 " + displayMaxHz + " Hz，软件无法突破物理刷新率上限", false, null);
            } else if (splitAppOverrideActive) {
                showHeroBanner(
                        "当前分屏应用已配置独立规则（" + Prefs.ruleBadgeLabel(activeAppRule) + "），切回该应用焦点时将按规则生效",
                        false,
                        null);
            } else {
                hideHeroBanner();
            }
        }

        boolean permOk = RefreshController.hasSecureSettingsPermission(this);
        String adfrTag;
        if (!hasVrr) {
            adfrTag = "常规屏幕";
        } else if (zeroDropOn) {
            adfrTag = "已禁 1Hz";
        } else if (permOk) {
            adfrTag = (adfrState == 3) ? "ADFR 已关" : "ADFR 就绪";
        } else {
            adfrTag = "ADFR 未授权";
        }
        String powerTag = RefreshController.isPowerSaveActive(this) ? " · 省电中" : "";
        tvServiceVal.setText(RefreshController.getEngineLabel(this) + " · " + adfrTag + powerTag);
        updateShizukuRowStatus();
        updatePlatformSectionStatus();
    }

    private void requestAddQsTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "请下拉控制中心点击右上角编辑，手动拖入「丝滑喵」磁贴", Toast.LENGTH_LONG).show();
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
                                Toast.makeText(activity, "已添加到下拉控制中心", Toast.LENGTH_SHORT).show();
                            } else if (resultCode == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                Toast.makeText(activity, "控制中心已添加该开关", Toast.LENGTH_SHORT).show();
                            }
                        });
            } catch (Throwable t) {
                Toast.makeText(activity, "请从下拉控制中心右上角手动添加「丝滑喵」磁贴", Toast.LENGTH_LONG).show();
            }
        }
    }
}
