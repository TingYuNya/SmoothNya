package com.hzlock.coloros;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Xiaomi HyperOS 2 styled Per-App Refresh Rate Rules manager.
 * Live responsive across phones, foldables (outer <-> inner), tablets, and split-screen windows.
 */
public class AppRulesActivity extends Activity {

    private static final class AppEntry {
        final String packageName;
        final String label;
        final String lowerLabel;
        final String lowerPkg;
        final boolean isSystem;
        int ruleRateId;

        AppEntry(String packageName, String label, boolean isSystem, int ruleRateId) {
            this.packageName = packageName;
            this.label = label;
            this.lowerLabel = label.toLowerCase(Locale.ROOT);
            this.lowerPkg = packageName.toLowerCase(Locale.ROOT);
            this.isSystem = isSystem;
            this.ruleRateId = ruleRateId;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newFixedThreadPool(2);
    private final LruCache<String, Drawable> iconCache = new LruCache<>(160);

    private final List<AppEntry> allApps = new ArrayList<>();
    private final List<AppEntry> visibleApps = new ArrayList<>();

    private boolean filterOnlyConfigured = false;
    private boolean showSystemApps = false;
    private String searchQuery = "";
    private boolean appsLoaded = false;

    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout topBar;
    private TextView tvRuleCountPill;
    private HyperSwitch swEnableRules;
    private TextView tvServiceStatus;
    private TextView tvServiceDesc;
    private View clearRulesDivider;
    private View clearRulesRow;
    private TextView chipAll;
    private TextView chipConfigured;
    private TextView chipSystem;
    private TextView tvEmptyHint;
    private ListView listView;
    private AppListAdapter adapter;

    // Responsive state
    private int lastAppliedWidthPx = -1;
    private boolean lastWasWide = false;
    private float lastDensity = 0f;
    private float lastFontScale = 0f;
    private int insetTopPx = 0;
    private int insetBottomPx = 0;
    private int insetLeftPx = 0;
    private int insetRightPx = 0;

    // HyperOS 2 palette
    private boolean darkMode;
    private int colorBg;
    private int colorCard;
    private int colorSubTile;
    private int colorTextPrimary;
    private int colorTextSecondary;
    private int colorSectionHeader;
    private int colorAccent;
    private int colorAccentSoft;
    private int colorGreen;
    private int colorGreenSoft;
    private int colorAmber;
    private int colorDivider;
    private int colorRipple;
    private int colorChipInactive;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 34 && !MotionKit.isReducedMotion(this)) {
            Api34TransitionHelper.applyOpenAndClose(this);
        }
        mountUi();
        loadInstalledAppsAsync();
    }

    private void mountUi() {
        lastDensity = getResources().getDisplayMetrics().density;
        lastFontScale = getResources().getConfiguration().fontScale;
        lastAppliedWidthPx = -1;

        initPalette();
        configureSystemBars();
        setContentView(buildUi());
        applySystemBarAppearance();
        if (rootView != null) {
            rootView.post(this::applySystemBarAppearance);
            rootView.requestApplyInsets();
        }
        applyResponsiveLayout(getResources().getDisplayMetrics().widthPixels, false);
        if (appsLoaded) {
            applyFilterAndSort();
        }
        updateHeaderStates(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applySystemBarAppearance();
        updateHeaderStates(false);
        if (rootView != null && rootView.getWidth() > 0) {
            applyResponsiveLayout(rootView.getWidth(), false);
        }
    }

    @Override
    public void finish() {
        super.finish();
        if (Build.VERSION.SDK_INT >= 34) {
            Api34TransitionHelper.applyClose(this, !MotionKit.isReducedMotion(this));
        } else if (!MotionKit.isReducedMotion(this)) {
            applyLegacyCloseTransition();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyLegacyCloseTransition() {
        overridePendingTransition(R.anim.hyper_slide_in_left, R.anim.hyper_slide_out_right);
    }

    @Override
    protected void onDestroy() {
        bgExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean nowDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float nowDensity = getResources().getDisplayMetrics().density;
        float nowFontScale = newConfig.fontScale;
        if (nowDark != darkMode
                || Math.abs(nowDensity - lastDensity) > 0.01f
                || Math.abs(nowFontScale - lastFontScale) > 0.01f) {
            mountUi();
            if (rootView != null) {
                rootView.post(() -> {
                    if (rootView != null && rootView.getWidth() > 0) {
                        applyResponsiveLayout(rootView.getWidth(), true);
                    }
                });
            }
        } else if (rootView != null) {
            rootView.post(() -> {
                if (rootView != null) {
                    int w = rootView.getWidth() > 0
                            ? rootView.getWidth()
                            : getResources().getDisplayMetrics().widthPixels;
                    applyResponsiveLayout(w, true);
                }
            });
        }
    }

    private void initPalette() {
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        darkMode = (uiMode == Configuration.UI_MODE_NIGHT_YES);
        if (darkMode) {
            colorBg = 0xFF000000;
            colorCard = 0xFF1A1A1A;
            colorSubTile = 0xFF242426;
            colorTextPrimary = 0xFFF2F2F2;
            colorTextSecondary = 0xFF8E8E93;
            colorSectionHeader = 0xFF8E8E93;
            colorAccent = 0xFF3B86FF;
            colorAccentSoft = 0x293B86FF;
            colorGreen = 0xFF34D399;
            colorGreenSoft = 0x2434D399;
            colorAmber = 0xFFFBBF24;
            colorDivider = 0xFF2A2A2D;
            colorRipple = 0x1AFFFFFF;
            colorChipInactive = 0xFF1F1F22;
        } else {
            colorBg = 0xFFF7F7F7;
            colorCard = 0xFFFFFFFF;
            colorSubTile = 0xFFEFEFF3;
            colorTextPrimary = 0xFF191919;
            colorTextSecondary = 0xFF787878;
            colorSectionHeader = 0xFF7D7D7D;
            colorAccent = 0xFF3482FF;
            colorAccentSoft = 0x1A3482FF;
            colorGreen = 0xFF16A34A;
            colorGreenSoft = 0x1816A34A;
            colorAmber = 0xFFB45309;
            colorDivider = 0xFFEDEDEF;
            colorRipple = 0x12000000;
            colorChipInactive = 0xFFECEEF2;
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

    @SuppressWarnings("deprecation")
    private Display getActiveDisplaySafe() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Display d = getDisplay();
                if (d != null) return d;
            } catch (Throwable ignored) {}
        }
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) return d;
            }
        } catch (Throwable ignored) {}
        try {
            if (getWindowManager() != null) {
                return getWindowManager().getDefaultDisplay();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private float dpf(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private GradientDrawable roundBg(int fillColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dpf(radiusDp));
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

    private Drawable cardItemBg(boolean topRound, boolean bottomRound) {
        float r = dpf(20);
        float[] radii = new float[]{
                topRound ? r : 0, topRound ? r : 0,
                topRound ? r : 0, topRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0
        };
        GradientDrawable content = new GradientDrawable();
        content.setColor(colorCard);
        content.setCornerRadii(radii);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radii);
        return new RippleDrawable(ColorStateList.valueOf(colorRipple), content, mask);
    }

    private View buildUi() {
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackgroundColor(colorBg);

        // Pinned HyperOS Top Bar (ALWAYS MATCH_PARENT; horizontal centering via live symmetric padding)
        topBarWrap = new LinearLayout(this);
        topBarWrap.setOrientation(LinearLayout.VERTICAL);
        topBarWrap.setBackgroundColor(colorBg);

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(10), dp(4), dp(16), dp(4));
        topBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        FrameLayout backBtn = new FrameLayout(this);
        backBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        backBtn.setBackground(roundBg(Color.TRANSPARENT, 20));
        backBtn.setClickable(true);
        backBtn.setFocusable(true);
        MotionKit.attachPressFeedback(backBtn, 0.90f);
        backBtn.setOnClickListener(v -> finish());
        ImageView ivBack = new ImageView(this);
        ivBack.setImageResource(R.drawable.ic_hyper_back);
        ivBack.setColorFilter(colorTextPrimary);
        backBtn.addView(ivBack, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        topBar.addView(backBtn);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("分应用刷新率规则");
        tvTitle.setTextSize(18);
        tvTitle.setMaxLines(1);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(colorTextPrimary);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dp(4);
        titleLp.rightMargin = dp(8);
        topBar.addView(tvTitle, titleLp);

        tvRuleCountPill = new TextView(this);
        tvRuleCountPill.setText("0 条规则");
        tvRuleCountPill.setTextSize(12);
        tvRuleCountPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvRuleCountPill.setTextColor(colorAccent);
        tvRuleCountPill.setBackground(roundBg(colorAccentSoft, 14));
        tvRuleCountPill.setPadding(dp(11), dp(5), dp(11), dp(5));
        topBar.addView(tvRuleCountPill);

        topBarWrap.addView(topBar);
        rootView.addView(topBarWrap);

        // Full-width ListView centered purely via live symmetric horizontal padding (NEVER overflows on fold!)
        listView = new ListView(this);
        listView.setBackgroundColor(colorBg);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(new ColorDrawable(Color.TRANSPARENT));
        listView.setClipToPadding(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setPadding(dp(16), dp(4), dp(16), dp(28));
        rootView.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listView.addHeaderView(buildHeaderView(), null, false);
        listView.addFooterView(buildFooterView(), null, false);
        adapter = new AppListAdapter();
        listView.setAdapter(adapter);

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

        return rootView;
    }

    private void applyResponsiveLayout(int liveWidthPx, boolean animate) {
        if (listView == null || topBar == null || liveWidthPx <= 0) return;
        lastAppliedWidthPx = liveWidthPx;
        int safeWidthPx = Math.max(1, liveWidthPx - insetLeftPx - insetRightPx);
        float widthDp = safeWidthPx / getResources().getDisplayMetrics().density;

        boolean nowWide = widthDp >= 600f;
        int minPad = widthDp < 360f ? dp(12) : (nowWide ? dp(24) : dp(16));
        int maxColPx = nowWide ? dp(740) : safeWidthPx;
        int sidePad = Math.max(minPad, (safeWidthPx - maxColPx) / 2);
        int leftPad = insetLeftPx + sidePad;
        int rightPad = insetRightPx + sidePad;

        listView.setPadding(leftPad, dp(4), rightPad, insetBottomPx + dp(28));
        topBar.setPadding(Math.max(insetLeftPx + dp(6), leftPad - dp(6)), dp(4), rightPad, dp(4));

        if (animate && nowWide != lastWasWide) {
            MotionKit.animateFoldOrResizeSettle(new View[]{listView}, this);
        }
        lastWasWide = nowWide;
    }

    private View buildHeaderView() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        // 1. Master Switch & Accessibility Service Card
        LinearLayout ctrlCard = new LinearLayout(this);
        ctrlCard.setOrientation(LinearLayout.VERTICAL);
        ctrlCard.setBackground(roundBg(colorCard, 20));

        swEnableRules = new HyperSwitch(this);
        swEnableRules.setTheme(darkMode, colorAccent);
        swEnableRules.setChecked(Prefs.isAppRulesEnabled(this), false);
        swEnableRules.setOnCheckedChangeListener((sw, checked) -> {
            Prefs.setAppRulesEnabled(this, checked);
            RefreshController.resetAppliedCache();
            RefreshController.applyCurrent(this);
            updateHeaderStates(false);
        });
        ctrlCard.addView(createSwitchRow(
                "启用分应用规则",
                "切换前台应用时自动应用该应用的独立刷新率，退出后恢复全局设置",
                swEnableRules, true, false));
        ctrlCard.addView(createDivider(18));

        LinearLayout svcRow = new LinearLayout(this);
        svcRow.setOrientation(LinearLayout.HORIZONTAL);
        svcRow.setGravity(Gravity.CENTER_VERTICAL);
        svcRow.setPadding(dp(18), dp(14), dp(16), dp(14));
        svcRow.setMinimumHeight(dp(62));
        svcRow.setBackground(hyperRowRipple(false, true));
        svcRow.setClickable(true);
        svcRow.setFocusable(true);
        svcRow.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            openAccessibilitySettings();
        });

        LinearLayout svcTexts = new LinearLayout(this);
        svcTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stLp.rightMargin = dp(10);
        svcTexts.setLayoutParams(stLp);

        TextView tvSvcTitle = new TextView(this);
        tvSvcTitle.setText("前台应用监听服务");
        tvSvcTitle.setTextSize(15.5f);
        tvSvcTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvSvcTitle.setTextColor(colorTextPrimary);
        svcTexts.addView(tvSvcTitle);

        tvServiceDesc = new TextView(this);
        tvServiceDesc.setTextSize(12.5f);
        tvServiceDesc.setLineSpacing(dpf(2), 1f);
        tvServiceDesc.setTextColor(colorTextSecondary);
        LinearLayout.LayoutParams sdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sdLp.topMargin = dp(2);
        svcTexts.addView(tvServiceDesc, sdLp);

        svcRow.addView(svcTexts);

        tvServiceStatus = new TextView(this);
        tvServiceStatus.setTextSize(13);
        tvServiceStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams ssLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ssLp.rightMargin = dp(4);
        svcRow.addView(tvServiceStatus, ssLp);

        ImageView ivArrow = new ImageView(this);
        ivArrow.setImageResource(R.drawable.ic_hyper_chevron);
        ivArrow.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        svcRow.addView(ivArrow);
        ctrlCard.addView(svcRow);

        clearRulesDivider = createDivider(18);
        ctrlCard.addView(clearRulesDivider);

        LinearLayout clearRow = new LinearLayout(this);
        clearRow.setOrientation(LinearLayout.HORIZONTAL);
        clearRow.setGravity(Gravity.CENTER_VERTICAL);
        clearRow.setPadding(dp(18), dp(13), dp(18), dp(13));
        clearRow.setBackground(hyperRowRipple(false, true));
        clearRow.setClickable(true);
        clearRow.setFocusable(true);
        clearRow.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            confirmClearAllRules();
        });
        TextView tvClear = new TextView(this);
        tvClear.setText("清空全部独立规则");
        tvClear.setTextSize(14.5f);
        tvClear.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvClear.setTextColor(0xFFEF4444);
        clearRow.addView(tvClear);
        clearRulesRow = clearRow;
        ctrlCard.addView(clearRow);

        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccLp.bottomMargin = dp(14);
        header.addView(ctrlCard, ccLp);

        // 2. Search Bar (HyperOS Pill)
        EditText etSearch = new EditText(this);
        etSearch.setHint("搜索应用名称或包名");
        etSearch.setHintTextColor(colorTextSecondary);
        etSearch.setTextColor(colorTextPrimary);
        etSearch.setTextSize(14.5f);
        etSearch.setSingleLine(true);
        etSearch.setBackground(roundBg(colorCard, 22));
        etSearch.setPadding(dp(18), dp(12), dp(18), dp(12));
        if (!searchQuery.isEmpty()) {
            etSearch.setText(searchQuery);
        }
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilterAndSort();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.bottomMargin = dp(10);
        header.addView(etSearch, sbLp);

        // 3. Filter Chips Row (horizontally scrollable so <340dp screens & large fontScale never clip)
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chipsScroll.setFillViewport(false);

        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);

        chipAll = buildFilterChip("全部应用", v -> {
            filterOnlyConfigured = false;
            updateChipStyles();
            applyFilterAndSort();
        });
        chipConfigured = buildFilterChip("已设规则", v -> {
            filterOnlyConfigured = true;
            updateChipStyles();
            applyFilterAndSort();
        });
        chipSystem = buildFilterChip("显示系统应用", v -> {
            showSystemApps = !showSystemApps;
            updateChipStyles();
            applyFilterAndSort();
        });

        LinearLayout.LayoutParams c1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c1.rightMargin = dp(8);
        chipsRow.addView(chipAll, c1);

        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2.rightMargin = dp(8);
        chipsRow.addView(chipConfigured, c2);

        chipsRow.addView(chipSystem);
        chipsScroll.addView(chipsRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = dp(12);
        header.addView(chipsScroll, crLp);

        TextView tvSec = new TextView(this);
        tvSec.setText("应用列表（轻触配置独立刷新率）");
        tvSec.setTextSize(12.5f);
        tvSec.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvSec.setTextColor(colorSectionHeader);
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slLp.leftMargin = dp(14);
        slLp.bottomMargin = dp(8);
        header.addView(tvSec, slLp);

        updateChipStyles();
        return header;
    }

    private View buildFooterView() {
        tvEmptyHint = new TextView(this);
        tvEmptyHint.setText("正在加载应用列表...");
        tvEmptyHint.setTextSize(13.5f);
        tvEmptyHint.setTextColor(colorTextSecondary);
        tvEmptyHint.setGravity(Gravity.CENTER);
        tvEmptyHint.setPadding(dp(16), dp(28), dp(16), dp(28));
        return tvEmptyHint;
    }

    private View createSwitchRow(String title, String desc, HyperSwitch sw,
                                 boolean topRound, boolean bottomRound) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(18), dp(14));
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
        tvT.setTextSize(15.5f);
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

    private View createDivider(int insetDp) {
        View v = new View(this);
        v.setBackgroundColor(colorDivider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(dpf(0.6f))));
        lp.leftMargin = dp(insetDp);
        lp.rightMargin = dp(insetDp);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView buildFilterChip(String text, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setSingleLine(true);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(dp(13), dp(7), dp(13), dp(7));
        tv.setClickable(true);
        tv.setFocusable(true);
        MotionKit.attachPressFeedback(tv, 0.94f);
        tv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            onClick.onClick(v);
        });
        return tv;
    }

    private void updateChipStyles() {
        styleChip(chipAll, !filterOnlyConfigured);
        styleChip(chipConfigured, filterOnlyConfigured);
        styleChip(chipSystem, showSystemApps);
    }

    private void styleChip(TextView tv, boolean selected) {
        if (tv == null) return;
        if (selected) {
            tv.setBackground(roundBg(colorAccentSoft, 16));
            tv.setTextColor(colorAccent);
        } else {
            tv.setBackground(roundBg(colorChipInactive, 16));
            tv.setTextColor(colorTextSecondary);
        }
    }

    private void updateHeaderStates(boolean animatePill) {
        int count = Prefs.getAppRuleCount(this);
        if (tvRuleCountPill != null) {
            tvRuleCountPill.setText(count + " 条规则");
            if (animatePill) {
                MotionKit.animatePop(tvRuleCountPill);
            }
        }
        if (chipConfigured != null) {
            chipConfigured.setText(count > 0 ? ("已设规则 (" + count + ")") : "已设规则");
        }
        boolean running = AppRuleAccessibilityService.isRunning()
                || AppRuleAccessibilityService.isEnabledInSettings(this);
        if (tvServiceStatus != null && tvServiceDesc != null) {
            if (running) {
                tvServiceStatus.setText("运行中");
                tvServiceStatus.setTextColor(colorGreen);
                tvServiceDesc.setText("无障碍事件实时触发，零后台轮询耗电，不读取屏幕内容");
            } else {
                tvServiceStatus.setText("去开启");
                tvServiceStatus.setTextColor(colorAmber);
                if (Build.VERSION.SDK_INT >= 33 && !ShizukuBridge.isPermissionGranted()) {
                    tvServiceDesc.setText("请在无障碍「已下载的应用」中开启（若开关变灰，需先在应用信息右上角「⋮」允许受限设置）");
                } else {
                    tvServiceDesc.setText("请在系统无障碍「已下载的应用」中开启「丝滑喵 · 分应用刷新率」");
                }
            }
        }
        int clearVis = count > 0 ? View.VISIBLE : View.GONE;
        if (clearRulesDivider != null) clearRulesDivider.setVisibility(clearVis);
        if (clearRulesRow != null) clearRulesRow.setVisibility(clearVis);
    }

    private void openAccessibilitySettings() {
        if (ShizukuBridge.isPermissionGranted()) {
            ShizukuBridge.runShellCommandAsync(
                    "appops set " + getPackageName() + " ACCESS_RESTRICTED_SETTINGS allow",
                    () -> {
                        if (!isFinishing() && !isDestroyed()) {
                            launchAccessibilitySettings(false);
                        }
                    });
            return;
        }
        boolean running = AppRuleAccessibilityService.isRunning()
                || AppRuleAccessibilityService.isEnabledInSettings(this);
        if (Build.VERSION.SDK_INT >= 33 && !running) {
            new AlertDialog.Builder(this)
                    .setTitle("开启前台应用监听")
                    .setMessage("请在系统无障碍 →「已下载的应用」中开启「丝滑喵 · 分应用刷新率」。\n\n"
                            + "Android 13+ 侧载安装若提示「受限设置」且开关呈灰色：\n"
                            + "请先点击下方「打开应用信息」→ 右上角三点「⋮」→「允许受限设置」，再返回开启无障碍。")
                    .setPositiveButton("前往无障碍设置", (d, w) -> launchAccessibilitySettings(true))
                    .setNeutralButton("打开应用信息", (d, w) -> openAppInfoSettings())
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        launchAccessibilitySettings(Build.VERSION.SDK_INT >= 33);
    }

    private void launchAccessibilitySettings(boolean showRestrictedHint) {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            String hint = showRestrictedHint
                    ? "请在「已下载的应用」中开启「丝滑喵」；若开关变灰，请先在应用信息 → 右上角三点允许受限设置"
                    : "请在「已下载的应用」中开启「丝滑喵 · 分应用刷新率」";
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开无障碍设置：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openAppInfoSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            Toast.makeText(this, "请点击右上角三点「⋮」→「允许受限设置」，再返回开启无障碍", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开应用信息：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmClearAllRules() {
        new AlertDialog.Builder(this)
                .setTitle("清空全部独立规则")
                .setMessage("确定将所有已配置的应用重置为「跟随全局设置」？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> {
                    Prefs.clearAllAppRules(this);
                    for (AppEntry e : allApps) {
                        e.ruleRateId = Prefs.RULE_FOLLOW_GLOBAL;
                    }
                    RefreshController.resetAppliedCache();
                    RefreshController.applyCurrent(this);
                    updateHeaderStates(true);
                    applyFilterAndSort();
                    Toast.makeText(this, "已清空全部应用规则", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void loadInstalledAppsAsync() {
        bgExecutor.execute(() -> {
            PackageManager pm = getPackageManager();
            Map<String, Integer> rules = Prefs.getAllAppRules(this);
            List<ApplicationInfo> installed = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            List<AppEntry> loaded = new ArrayList<>(installed.size());
            String myPkg = getPackageName();
            for (ApplicationInfo ai : installed) {
                if (myPkg.equals(ai.packageName)) continue;
                boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                boolean hasLaunch = pm.getLaunchIntentForPackage(ai.packageName) != null;
                int rule = rules.containsKey(ai.packageName) ? rules.get(ai.packageName) : Prefs.RULE_FOLLOW_GLOBAL;
                if (!hasLaunch && rule == Prefs.RULE_FOLLOW_GLOBAL) continue;

                CharSequence labelCs = ai.loadLabel(pm);
                String label = TextUtils.isEmpty(labelCs) ? ai.packageName : labelCs.toString().trim();
                loaded.add(new AppEntry(ai.packageName, label, isSys, rule));
            }
            mainHandler.post(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                appsLoaded = true;
                applyFilterAndSort();
                updateHeaderStates(false);
            });
        });
    }

    private void applyFilterAndSort() {
        visibleApps.clear();
        for (AppEntry e : allApps) {
            boolean hasRule = (e.ruleRateId != Prefs.RULE_FOLLOW_GLOBAL);
            if (filterOnlyConfigured && !hasRule) continue;
            if (!showSystemApps && e.isSystem && !hasRule) continue;
            if (!searchQuery.isEmpty()
                    && !e.lowerLabel.contains(searchQuery)
                    && !e.lowerPkg.contains(searchQuery)) {
                continue;
            }
            visibleApps.add(e);
        }

        Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(visibleApps, (a, b) -> {
            boolean ar = (a.ruleRateId != Prefs.RULE_FOLLOW_GLOBAL);
            boolean br = (b.ruleRateId != Prefs.RULE_FOLLOW_GLOBAL);
            if (ar != br) return ar ? -1 : 1;
            int cmp = collator.compare(a.label, b.label);
            return cmp != 0 ? cmp : a.packageName.compareTo(b.packageName);
        });

        if (tvEmptyHint != null) {
            if (!appsLoaded) {
                tvEmptyHint.setText("正在加载应用列表...");
                tvEmptyHint.setVisibility(View.VISIBLE);
            } else if (visibleApps.isEmpty()) {
                tvEmptyHint.setText(filterOnlyConfigured ? "尚未为任何应用配置独立规则" : "没有匹配的应用");
                tvEmptyHint.setVisibility(View.VISIBLE);
            } else {
                tvEmptyHint.setVisibility(View.GONE);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void showRulePickerDialog(final AppEntry entry) {
        int[] hwIds = DeviceProfile.getSelectableRateIds(this, getActiveDisplaySafe());
        List<Integer> optIds = new ArrayList<>(hwIds.length + 1);
        optIds.add(Prefs.RULE_FOLLOW_GLOBAL);
        for (int id : hwIds) {
            optIds.add(id);
        }
        boolean hasVrr = RefreshController.hasVrrService();
        String[] labels = new String[optIds.size()];
        int checkedIdx = 0;
        for (int i = 0; i < optIds.size(); i++) {
            int id = optIds.get(i);
            labels[i] = (id == Prefs.RATE_AUTO && !hasVrr)
                    ? "系统自适应（恢复默认调度）"
                    : Prefs.ruleOptionLabel(id);
            if (id == entry.ruleRateId) {
                checkedIdx = i;
            }
        }

        new AlertDialog.Builder(this)
                .setTitle(entry.label)
                .setSingleChoiceItems(labels, checkedIdx, (dialog, which) -> {
                    int chosen = optIds.get(which);
                    entry.ruleRateId = chosen;
                    Prefs.setAppRule(this, entry.packageName, chosen);
                    RefreshController.resetAppliedCache();
                    updateHeaderStates(true);
                    applyFilterAndSort();
                    dialog.dismiss();
                    String msg = (chosen == Prefs.RULE_FOLLOW_GLOBAL)
                            ? (entry.label + "：已恢复跟随全局")
                            : (entry.label + "：已设为 " + Prefs.ruleBadgeLabel(chosen));
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static final class ViewHolder {
        LinearLayout container;
        ImageView ivIcon;
        TextView tvLabel;
        TextView tvPkg;
        TextView tvBadge;
        View divider;
        String boundPkg;
    }

    private final class AppListAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleApps.size(); }
        @Override public AppEntry getItem(int pos) { return visibleApps.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder vh;
            if (convertView == null) {
                LinearLayout wrap = new LinearLayout(AppRulesActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL);

                LinearLayout row = new LinearLayout(AppRulesActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(12), dp(16), dp(12));
                row.setMinimumHeight(dp(64));

                ImageView ivIcon = new ImageView(AppRulesActivity.this);
                LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(40), dp(40));
                icLp.rightMargin = dp(13);
                row.addView(ivIcon, icLp);

                LinearLayout texts = new LinearLayout(AppRulesActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tLp.rightMargin = dp(10);
                texts.setLayoutParams(tLp);

                TextView tvLabel = new TextView(AppRulesActivity.this);
                tvLabel.setTextSize(15);
                tvLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                tvLabel.setTextColor(colorTextPrimary);
                tvLabel.setMaxLines(1);
                tvLabel.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(tvLabel);

                TextView tvPkg = new TextView(AppRulesActivity.this);
                tvPkg.setTextSize(11.5f);
                tvPkg.setTextColor(colorTextSecondary);
                tvPkg.setMaxLines(1);
                tvPkg.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                pLp.topMargin = dp(2);
                texts.addView(tvPkg, pLp);

                row.addView(texts);

                TextView tvBadge = new TextView(AppRulesActivity.this);
                tvBadge.setTextSize(12);
                tvBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                tvBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
                row.addView(tvBadge);

                wrap.addView(row);

                View div = createDivider(69);
                wrap.addView(div);

                vh = new ViewHolder();
                vh.container = row;
                vh.ivIcon = ivIcon;
                vh.tvLabel = tvLabel;
                vh.tvPkg = tvPkg;
                vh.tvBadge = tvBadge;
                vh.divider = div;
                wrap.setTag(vh);
                convertView = wrap;
            } else {
                vh = (ViewHolder) convertView.getTag();
            }

            final AppEntry entry = visibleApps.get(position);
            boolean first = (position == 0);
            boolean last = (position == visibleApps.size() - 1);

            vh.container.setBackground(cardItemBg(first, last));
            vh.divider.setVisibility(last ? View.GONE : View.VISIBLE);
            vh.tvLabel.setText(entry.label);
            vh.tvPkg.setText(entry.packageName);
            vh.boundPkg = entry.packageName;

            if (entry.ruleRateId == Prefs.RULE_FOLLOW_GLOBAL) {
                vh.tvBadge.setText("跟随全局");
                vh.tvBadge.setTextColor(colorTextSecondary);
                vh.tvBadge.setBackground(roundBg(colorSubTile, 12));
            } else if (entry.ruleRateId == Prefs.RATE_AUTO) {
                vh.tvBadge.setText("自适应");
                vh.tvBadge.setTextColor(colorGreen);
                vh.tvBadge.setBackground(roundBg(colorGreenSoft, 12));
            } else {
                vh.tvBadge.setText(Prefs.ruleBadgeLabel(entry.ruleRateId));
                vh.tvBadge.setTextColor(colorAccent);
                vh.tvBadge.setBackground(roundBg(colorAccentSoft, 12));
            }

            Drawable cached = iconCache.get(entry.packageName);
            if (cached != null) {
                vh.ivIcon.setImageDrawable(cached);
            } else {
                vh.ivIcon.setImageDrawable(null);
                final ViewHolder targetVh = vh;
                final String pkg = entry.packageName;
                bgExecutor.execute(() -> {
                    Drawable d = null;
                    try {
                        d = getPackageManager().getApplicationIcon(pkg);
                    } catch (Throwable ignored) {}
                    if (d != null) {
                        iconCache.put(pkg, d);
                        final Drawable finalD = d;
                        mainHandler.post(() -> {
                            if (pkg.equals(targetVh.boundPkg)) {
                                targetVh.ivIcon.setImageDrawable(finalD);
                            }
                        });
                    }
                });
            }

            vh.container.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                showRulePickerDialog(entry);
            });

            return convertView;
        }
    }

    private static final class Api34TransitionHelper {
        static void applyOpenAndClose(Activity activity) {
            try {
                activity.overrideActivityTransition(
                        Activity.OVERRIDE_TRANSITION_OPEN,
                        R.anim.hyper_slide_in_right,
                        R.anim.hyper_slide_out_left);
                activity.overrideActivityTransition(
                        Activity.OVERRIDE_TRANSITION_CLOSE,
                        R.anim.hyper_slide_in_left,
                        R.anim.hyper_slide_out_right);
            } catch (Throwable ignored) {}
        }

        static void applyClose(Activity activity, boolean animate) {
            try {
                if (animate) {
                    activity.overrideActivityTransition(
                            Activity.OVERRIDE_TRANSITION_CLOSE,
                            R.anim.hyper_slide_in_left,
                            R.anim.hyper_slide_out_right);
                } else {
                    activity.clearOverrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE);
                }
            } catch (Throwable ignored) {}
        }
    }
}
