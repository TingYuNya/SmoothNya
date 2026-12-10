package com.hzlock.coloros.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.HyperSwitch;
import com.hzlock.coloros.core.framegen.FrameGenConfig;
import com.hzlock.coloros.core.framegen.FrameGenState;
import com.hzlock.coloros.core.framegen.FrameGenTelemetry;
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
import com.hzlock.coloros.nativegfx.NativeGfxBridge;
import com.hzlock.coloros.nativegfx.NativeNeuralSrBridge;
import com.hzlock.coloros.nativegfx.NativeSrConfig;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Visual HyperOS 2 Display Enhancement Workbench:
 * Enhancement Presets, 7-Tier Resolution Control (with visible 15-second wm confirmation &
 * automatic rollback), Rootless Super-Resolution Studio (Spatial + Benchmark-Gated Neural SR +
 * Live Native Benchmark + MediaProjection), and Isolated Experimental Frame Generation.
 */
public class DisplayStudioActivity extends Activity {

    private static final int REQ_MEDIA_PROJECTION = 2201;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    private HyperUiKit.Palette palette;
    private HyperUiKit.SafeInsets safeInsets = new HyperUiKit.SafeInsets(0, 0, 0, 0);
    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout contentContainer;
    private TextView tvTopBadge;

    // Live status views
    private TextView tvActualBanner;
    private TextView tvPresetDesc;
    private final Map<PlatformRuntime.EnhancementPreset, TextView> presetChips =
            new EnumMap<>(PlatformRuntime.EnhancementPreset.class);

    // Resolution views
    private EditText etGamePkg;
    private SeekBar sbResScale;
    private TextView tvResScaleVal;
    private TextView tvResPreview;
    private TextView tvResTierNote;
    private int selectedScalePct = 75;

    // Super-Resolution views
    private final Map<SrAlgorithm, TextView> algChips = new EnumMap<>(SrAlgorithm.class);
    private final Map<SrQualityPreset, TextView> srPresetChips = new EnumMap<>(SrQualityPreset.class);
    private final Map<SrPresentationMode, TextView> modeChips = new EnumMap<>(SrPresentationMode.class);
    private SeekBar sbSharpness;
    private TextView tvSharpnessVal;
    private TextView tvSrAlgDesc;
    private TextView tvBenchmarkOut;
    private TextView tvSrTelemetry;
    private TextView btnCaptureToggle;

    private SrAlgorithm selectedSrAlg = SrAlgorithm.AMD_FSR1;
    private SrQualityPreset selectedSrPreset = SrQualityPreset.QUALITY;
    private SrPresentationMode selectedPresentationMode = SrPresentationMode.FLOATING_PREVIEW;
    private float selectedSharpness = 0.55f;

    // Experimental Frame Generation views
    private HyperSwitch swFrameGen;
    private TextView tvFgFiveMetrics;
    private TextView tvFgStatusDetail;

    private AlertDialog activeWmDialog;
    private WmConfirmSession activeWmSession;
    private boolean lastDarkMode;
    private float lastDensity;

    private final Runnable liveTicker = new Runnable() {
        @Override
        public void run() {
            refreshLiveTelemetry();
            mainHandler.postDelayed(this, 800);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HyperUiKit.applySubActivityCreateTransition(this);
        syncSelectionsFromRuntime();
        mountUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (palette != null) {
            HyperUiKit.applySystemBarAppearance(this, palette.darkMode);
        }
        refreshLiveTelemetry();
        mainHandler.removeCallbacks(liveTicker);
        mainHandler.post(liveTicker);
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(liveTicker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        dismissWmDialogQuietly();
        bgExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void finish() {
        super.finish();
        HyperUiKit.applySubActivityFinishTransition(this);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean nowDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float nowDensity = getResources().getDisplayMetrics().density;
        if (nowDark != lastDarkMode || Math.abs(nowDensity - lastDensity) > 0.01f) {
            mountUi();
        } else {
            applyResponsivePadding();
        }
    }

    private void syncSelectionsFromRuntime() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        SrConfig cfg = rt.getDesiredSrConfig();
        if (cfg != null) {
            selectedSrAlg = cfg.getAlgorithm() == SrAlgorithm.NATIVE_BYPASS
                    ? SrAlgorithm.AMD_FSR1
                    : cfg.getAlgorithm();
            selectedSrPreset = cfg.getPreset();
            selectedPresentationMode = cfg.getPresentationMode();
            selectedSharpness = cfg.getSharpness();
        }
    }

    private void mountUi() {
        palette = HyperUiKit.Palette.from(this);
        lastDarkMode = palette.darkMode;
        lastDensity = getResources().getDisplayMetrics().density;
        HyperUiKit.configureSystemBars(this, palette.darkMode);

        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackgroundColor(palette.bg);

        topBarWrap = new LinearLayout(this);
        topBarWrap.setOrientation(LinearLayout.VERTICAL);
        topBarWrap.setBackgroundColor(palette.bg);
        tvTopBadge = HyperUiKit.createStatusPill(this, "待机", palette.accent, palette.accentSoft);
        topBarWrap.addView(HyperUiKit.createTopBar(this, palette, "显示增强工作室", tvTopBadge));
        rootView.addView(topBarWrap);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(contentContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootView.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        buildLiveBannerAndPresets();
        buildResolutionSection();
        buildSuperResolutionSection();
        buildFrameGenSection();

        setContentView(rootView);
        HyperUiKit.attachSafeInsets(rootView, insets -> {
            safeInsets = insets;
            topBarWrap.setPadding(0, insets.top, 0, 0);
            applyResponsivePadding();
        });
        rootView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
            if ((r - l) != (or2 - ol)) {
                applyResponsivePadding();
            }
        });
        rootView.requestApplyInsets();
        applyResponsivePadding();
        updateResolutionPreview();
        refreshLiveTelemetry();
    }

    private void applyResponsivePadding() {
        if (rootView == null || contentContainer == null) return;
        int w = rootView.getWidth() > 0 ? rootView.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int side = HyperUiKit.computeResponsiveSidePadPx(this, w, safeInsets);
        contentContainer.setPadding(
                safeInsets.left + side,
                HyperUiKit.dp(this, 6),
                safeInsets.right + side,
                safeInsets.bottom + HyperUiKit.dp(this, 28));
    }

    private void buildLiveBannerAndPresets() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);

        LinearLayout bannerCard = HyperUiKit.createHyperCard(this, palette);
        bannerCard.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("实时生效状态（请求模式 vs 实际执行）");
        tvTitle.setTextSize(13);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(palette.textSecondary);
        bannerCard.addView(tvTitle);

        tvActualBanner = new TextView(this);
        tvActualBanner.setTextSize(13.5f);
        tvActualBanner.setLineSpacing(HyperUiKit.dpf(this, 2.5f), 1f);
        tvActualBanner.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = HyperUiKit.dp(this, 6);
        bannerCard.addView(tvActualBanner, bLp);

        contentContainer.addView(bannerCard, HyperUiKit.cardMargin(this, 4, 12));

        // Mode Presets Section
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "增强模式预设（自动模式最低权限开箱即用）"));
        LinearLayout presetCard = HyperUiKit.createHyperCard(this, palette);
        presetCard.setPadding(HyperUiKit.dp(this, 14), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 14), HyperUiKit.dp(this, 14));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        presetChips.clear();
        PlatformRuntime.EnhancementPreset currentPreset = rt.getRequestedPreset();
        for (PlatformRuntime.EnhancementPreset p : PlatformRuntime.EnhancementPreset.values()) {
            TextView chip = HyperUiKit.createChip(this, palette, p.displayName, p == currentPreset, v -> {
                rt.applyEnhancementPreset(this, p);
                syncSelectionsFromRuntime();
                refreshChipGroups();
                refreshLiveTelemetry();
                Toast.makeText(this, "已切换请求模式：" + p.displayName, Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = HyperUiKit.dp(this, 8);
            row.addView(chip, lp);
            presetChips.put(p, chip);
        }
        hsv.addView(row);
        presetCard.addView(hsv);

        tvPresetDesc = new TextView(this);
        tvPresetDesc.setTextSize(12.5f);
        tvPresetDesc.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvPresetDesc.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = HyperUiKit.dp(this, 10);
        presetCard.addView(tvPresetDesc, dLp);

        contentContainer.addView(presetCard, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildResolutionSection() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "7 级最小影响半径分辨率控制"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        // Honest notice: wm size != real render resolution
        TextView notice = HyperUiKit.createNoticeBanner(
                this,
                "诚实说明：优先使用 Android 13+ 分应用 Game Mode 缩放（Tier 3，仅对 CATEGORY_GAME 在下次启动时生效）；"
                        + "全局 wm size（Tier 6）仅调整逻辑显示尺寸，不等于应用真实 GPU 渲染分辨率，且强制配备 15 秒倒计时确认与自动回滚。",
                palette.amberText,
                palette.amberBg);
        card.addView(notice);

        // Scale slider 50%..100%
        LinearLayout sliderHead = new LinearLayout(this);
        sliderHead.setOrientation(LinearLayout.HORIZONTAL);
        sliderHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.topMargin = HyperUiKit.dp(this, 12);
        sliderHead.setLayoutParams(shLp);

        TextView tvLabel = new TextView(this);
        tvLabel.setText("目标缩放比例（50% – 100%）");
        tvLabel.setTextSize(14);
        tvLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvLabel.setTextColor(palette.textPrimary);
        sliderHead.addView(tvLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvResScaleVal = new TextView(this);
        tvResScaleVal.setText(selectedScalePct + "%");
        tvResScaleVal.setTextSize(14);
        tvResScaleVal.setFontFeatureSettings("tnum");
        tvResScaleVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvResScaleVal.setTextColor(palette.accent);
        sliderHead.addView(tvResScaleVal);
        card.addView(sliderHead);

        sbResScale = new SeekBar(this);
        sbResScale.setMax(10); // 50%..100% in 5% steps
        sbResScale.setProgress((selectedScalePct - 50) / 5);
        sbResScale.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                selectedScalePct = 50 + progress * 5;
                tvResScaleVal.setText(selectedScalePct + "%");
                updateResolutionPreview();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        card.addView(sbResScale);

        tvResPreview = new TextView(this);
        tvResPreview.setTextSize(12.5f);
        tvResPreview.setFontFeatureSettings("tnum");
        tvResPreview.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.topMargin = HyperUiKit.dp(this, 6);
        card.addView(tvResPreview, pvLp);

        tvResTierNote = new TextView(this);
        tvResTierNote.setTextSize(12);
        tvResTierNote.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams tnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tnLp.topMargin = HyperUiKit.dp(this, 4);
        card.addView(tvResTierNote, tnLp);

        // Per-app Game Mode package input
        etGamePkg = new EditText(this);
        etGamePkg.setHint("分应用游戏包名（例如 com.miHoYo.Yuanshen）");
        etGamePkg.setSingleLine(true);
        etGamePkg.setTextSize(13.5f);
        etGamePkg.setTextColor(palette.textPrimary);
        etGamePkg.setHintTextColor(palette.textSecondary);
        etGamePkg.setBackground(HyperUiKit.roundBg(this, palette.subTile, 12, 0f, 0));
        etGamePkg.setPadding(HyperUiKit.dp(this, 12), HyperUiKit.dp(this, 10),
                HyperUiKit.dp(this, 12), HyperUiKit.dp(this, 10));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = HyperUiKit.dp(this, 10);
        card.addView(etGamePkg, etLp);

        // Per-app buttons row
        LinearLayout appBtnRow = new LinearLayout(this);
        appBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = HyperUiKit.dp(this, 10);
        appBtnRow.setLayoutParams(abLp);

        TextView btnApplyGame = HyperUiKit.createActionButton(
                this, palette, "应用 Game Mode 缩放", palette.accent, palette.accentSoft, 0,
                v -> applyPerAppGameDownscale());
        appBtnRow.addView(btnApplyGame, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnResetGame = HyperUiKit.createActionButton(
                this, palette, "重置游戏缩放", palette.textPrimary, palette.subTile, 0,
                v -> resetPerAppGameDownscale());
        LinearLayout.LayoutParams rgLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rgLp.leftMargin = HyperUiKit.dp(this, 8);
        appBtnRow.addView(btnResetGame, rgLp);
        card.addView(appBtnRow);

        // Global wm size row (with mandatory 15s countdown!)
        LinearLayout wmBtnRow = new LinearLayout(this);
        wmBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wbLp.topMargin = HyperUiKit.dp(this, 8);
        wmBtnRow.setLayoutParams(wbLp);

        TextView btnApplyWm = HyperUiKit.createActionButton(
                this, palette, "全局逻辑分辨率 (15s 确认)", palette.amberText, palette.amberBg, 0,
                v -> applyGlobalWmWithCountdown());
        wmBtnRow.addView(btnApplyWm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));

        TextView btnRestoreWm = HyperUiKit.createActionButton(
                this, palette, "恢复原生尺寸", palette.textPrimary, palette.subTile, 0,
                v -> restoreDisplayWm());
        LinearLayout.LayoutParams rwLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        rwLp.leftMargin = HyperUiKit.dp(this, 8);
        wmBtnRow.addView(btnRestoreWm, rwLp);
        card.addView(wmBtnRow);

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildSuperResolutionSection() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "免 Root 实时超分辨率工作室（FSR 1.0 / CAS / Anime4K / 轻量神经 SR）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        TextView honestSr = HyperUiKit.createNoticeBanner(
                this,
                "透明边界：支持空间超分（FSR 1.0 EASU+RCAS、AMD CAS、Anime4K、Lanczos/Bicubic/Bilinear）与基准测试门控的轻量神经 SR（FSRCNN/ESPCN/FSRCNNX）。"
                        + "严格不宣称 FSR 2/3 时域超分（外部抓屏无深度/运动矢量），严格不绕过 FLAG_SECURE/DRM。",
                palette.infoText,
                palette.infoBg);
        card.addView(honestSr);

        // Algorithm Picker
        card.addView(createSubLabel("超分算法（神经 SR 需通过本地帧时基准门控）"));
        HorizontalScrollView hsvAlg = new HorizontalScrollView(this);
        hsvAlg.setHorizontalScrollBarEnabled(false);
        LinearLayout algRow = new LinearLayout(this);
        algRow.setOrientation(LinearLayout.HORIZONTAL);
        algChips.clear();
        SrAlgorithm[] algs = new SrAlgorithm[]{
                SrAlgorithm.BILINEAR,
                SrAlgorithm.BICUBIC,
                SrAlgorithm.LANCZOS,
                SrAlgorithm.AMD_CAS,
                SrAlgorithm.AMD_FSR1,
                SrAlgorithm.ANIME4K,
                SrAlgorithm.FSRCNN,
                SrAlgorithm.ESPCN,
                SrAlgorithm.FSRCNNX
        };
        for (SrAlgorithm alg : algs) {
            String label = alg.requiresNeuralRuntime() ? (alg.name() + " (门控)") : shortAlgName(alg);
            TextView chip = HyperUiKit.createChip(this, palette, label, alg == selectedSrAlg, v -> {
                selectedSrAlg = alg;
                pushSrConfigToRuntime();
                refreshChipGroups();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = HyperUiKit.dp(this, 8);
            algRow.addView(chip, lp);
            algChips.put(alg, chip);
        }
        hsvAlg.addView(algRow);
        card.addView(hsvAlg);

        tvSrAlgDesc = new TextView(this);
        tvSrAlgDesc.setTextSize(12);
        tvSrAlgDesc.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams adLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        adLp.topMargin = HyperUiKit.dp(this, 6);
        card.addView(tvSrAlgDesc, adLp);

        // Quality Preset Picker
        card.addView(createSubLabel("缩放质量档位"));
        HorizontalScrollView hsvPreset = new HorizontalScrollView(this);
        hsvPreset.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        srPresetChips.clear();
        for (SrQualityPreset qp : SrQualityPreset.values()) {
            TextView chip = HyperUiKit.createChip(this, palette, qp.getDisplayName(), qp == selectedSrPreset, v -> {
                selectedSrPreset = qp;
                pushSrConfigToRuntime();
                refreshChipGroups();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = HyperUiKit.dp(this, 8);
            presetRow.addView(chip, lp);
            srPresetChips.put(qp, chip);
        }
        hsvPreset.addView(presetRow);
        card.addView(hsvPreset);

        // Sharpness Slider
        LinearLayout sharpHead = new LinearLayout(this);
        sharpHead.setOrientation(LinearLayout.HORIZONTAL);
        sharpHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sHeadLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sHeadLp.topMargin = HyperUiKit.dp(this, 10);
        sharpHead.setLayoutParams(sHeadLp);

        TextView tvSharpLbl = new TextView(this);
        tvSharpLbl.setText("RCAS / CAS 锐化强度");
        tvSharpLbl.setTextSize(13.5f);
        tvSharpLbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvSharpLbl.setTextColor(palette.textPrimary);
        sharpHead.addView(tvSharpLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSharpnessVal = new TextView(this);
        tvSharpnessVal.setText(Math.round(selectedSharpness * 100f) + "%");
        tvSharpnessVal.setTextSize(13.5f);
        tvSharpnessVal.setFontFeatureSettings("tnum");
        tvSharpnessVal.setTextColor(palette.accent);
        sharpHead.addView(tvSharpnessVal);
        card.addView(sharpHead);

        sbSharpness = new SeekBar(this);
        sbSharpness.setMax(100);
        sbSharpness.setProgress(Math.round(selectedSharpness * 100f));
        sbSharpness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                selectedSharpness = progress / 100f;
                tvSharpnessVal.setText(progress + "%");
                if (fromUser) {
                    pushSrConfigToRuntime();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        card.addView(sbSharpness);

        // Presentation Mode Picker
        card.addView(createSubLabel("输出呈现模式（严格遵守 Android 12+ 防不可信触摸安全）"));
        HorizontalScrollView hsvMode = new HorizontalScrollView(this);
        hsvMode.setHorizontalScrollBarEnabled(false);
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeChips.clear();
        for (SrPresentationMode pm : SrPresentationMode.values()) {
            TextView chip = HyperUiKit.createChip(this, palette, presentationModeZh(pm), pm == selectedPresentationMode, v -> {
                selectedPresentationMode = pm;
                pushSrConfigToRuntime();
                refreshChipGroups();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = HyperUiKit.dp(this, 8);
            modeRow.addView(chip, lp);
            modeChips.put(pm, chip);
        }
        hsvMode.addView(modeRow);
        card.addView(hsvMode);

        // Benchmark & MediaProjection action buttons
        LinearLayout srBtnRow = new LinearLayout(this);
        srBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sbrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbrLp.topMargin = HyperUiKit.dp(this, 12);
        srBtnRow.setLayoutParams(sbrLp);

        TextView btnBench = HyperUiKit.createActionButton(
                this, palette, "运行本地 Native 基准测试", palette.textPrimary, palette.subTile, 0,
                v -> runLocalNativeBenchmark());
        srBtnRow.addView(btnBench, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnCaptureToggle = HyperUiKit.createActionButton(
                this, palette, "启动免 Root 捕获", palette.accent, palette.accentSoft, 0,
                v -> toggleMediaProjectionCapture());
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ctLp.leftMargin = HyperUiKit.dp(this, 8);
        srBtnRow.addView(btnCaptureToggle, ctLp);
        card.addView(srBtnRow);

        tvBenchmarkOut = new TextView(this);
        tvBenchmarkOut.setTextSize(12);
        tvBenchmarkOut.setFontFeatureSettings("tnum");
        tvBenchmarkOut.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvBenchmarkOut.setTextColor(palette.textSecondary);
        tvBenchmarkOut.setText(PlatformRuntime.getInstance(this).getLastBenchmarkSummary());
        LinearLayout.LayoutParams boLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boLp.topMargin = HyperUiKit.dp(this, 10);
        card.addView(tvBenchmarkOut, boLp);

        tvSrTelemetry = new TextView(this);
        tvSrTelemetry.setTextSize(12);
        tvSrTelemetry.setFontFeatureSettings("tnum");
        tvSrTelemetry.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = HyperUiKit.dp(this, 6);
        card.addView(tvSrTelemetry, stLp);

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildFrameGenSection() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "实验性光流插帧（默认关闭 · 独立故障隔离）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);

        swFrameGen = new HyperSwitch(this);
        swFrameGen.setTheme(palette.darkMode, palette.accent);
        FrameGenTelemetry initFg = PlatformRuntime.getInstance(this).getFrameGenerationEngine().getTelemetry();
        swFrameGen.setChecked(initFg.getState().isActiveSynthesisSession(), false);
        swFrameGen.setOnCheckedChangeListener((view, isChecked) -> {
            if (isChecked) {
                promptFrameGenExperimentalOptIn();
            } else {
                PlatformRuntime.getInstance(this).getFrameGenerationEngine().stop();
                refreshLiveTelemetry();
                Toast.makeText(this, "实验性光流插帧已关闭", Toast.LENGTH_SHORT).show();
            }
        });
        card.addView(HyperUiKit.createHyperSwitchRow(
                this,
                palette,
                "启用实验性光流插帧 (2x)",
                "默认关闭。基于独立光流运动补偿中间帧合成（非简单线性混合），会引入额外延迟与 GPU 负载；高延迟/抖动/过热自动熔断。",
                swFrameGen,
                true,
                false));

        card.addView(HyperUiKit.createHairlineDivider(this, palette, 16));

        LinearLayout metricsWrap = new LinearLayout(this);
        metricsWrap.setOrientation(LinearLayout.VERTICAL);
        metricsWrap.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        tvFgFiveMetrics = new TextView(this);
        tvFgFiveMetrics.setTextSize(12.5f);
        tvFgFiveMetrics.setFontFeatureSettings("tnum");
        tvFgFiveMetrics.setLineSpacing(HyperUiKit.dpf(this, 2.5f), 1f);
        tvFgFiveMetrics.setTextColor(palette.textPrimary);
        metricsWrap.addView(tvFgFiveMetrics);

        tvFgStatusDetail = new TextView(this);
        tvFgStatusDetail.setTextSize(12);
        tvFgStatusDetail.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvFgStatusDetail.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fsLp.topMargin = HyperUiKit.dp(this, 6);
        metricsWrap.addView(tvFgStatusDetail, fsLp);

        card.addView(metricsWrap);
        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private TextView createSubLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = HyperUiKit.dp(this, 12);
        lp.bottomMargin = HyperUiKit.dp(this, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    // -------------------------------------------------------------------------
    // Actions: Resolution Control + Visible 15s Countdown AlertDialog
    // -------------------------------------------------------------------------

    private void updateResolutionPreview() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        ResolutionEngine re = rt.getResolutionEngine();
        ResolutionEngine.DisplayBaseline base = re.getDisplayBaseline(Display.DEFAULT_DISPLAY);
        int nw = base != null ? base.getCanonicalWidth() : 1080;
        int nh = base != null ? base.getCanonicalHeight() : 2400;
        int ndpi = base != null ? base.getNativeDpi() : 420;
        float ratio = selectedScalePct / 100f;
        try {
            ResolutionEngine.ScaledDimensions dims = ResolutionEngine.computeScaledDimensions(
                    nw, nh, ratio, 0, 0, true);
            int targetDpi = ResolutionEngine.resolveAndValidateTargetDpi(ndpi, 0, dims.getEffectiveScale());
            String gameArg = ResolutionEngine.formatValidatedGameDownscale(ratio);
            tvResPreview.setText(String.format(
                    Locale.US,
                    "等比预览：%d×%d (%d dpi) → %d×%d (%d dpi · %.0f%%) · GameMode 参数: %s",
                    nw, nh, ndpi, dims.getWidth(), dims.getHeight(), targetDpi,
                    dims.getEffectiveScale() * 100f, gameArg));
            ResolutionPlan plan = re.plan(
                    ResolutionRequest.builder()
                            .displayId(Display.DEFAULT_DISPLAY)
                            .scaleRatio(ratio)
                            .preserveAspectRatio(true)
                            .build(),
                    Build.VERSION.SDK_INT);
            tvResTierNote.setText("当前计划层级：" + plan.getSelectedTier().name()
                    + (plan.isLogicalOnly() ? "（仅逻辑尺寸，非真实渲染分辨率）" : ""));
        } catch (Throwable t) {
            tvResPreview.setText("参数校验失败：" + t.getMessage());
        }
    }

    private void applyPerAppGameDownscale() {
        String pkg = etGamePkg != null ? etGamePkg.getText().toString().trim() : "";
        if (TextUtils.isEmpty(pkg)) {
            Toast.makeText(this, "请先输入目标游戏包名", Toast.LENGTH_SHORT).show();
            return;
        }
        float ratio = selectedScalePct / 100f;
        bgExec.execute(() -> {
            ResolutionRequest req;
            try {
                req = ResolutionRequest.builder()
                        .displayId(Display.DEFAULT_DISPLAY)
                        .packageName(pkg)
                        .scaleRatio(ratio)
                        .appIsGameCategory(true)
                        .allowGlobalWmFallback(false)
                        .build();
            } catch (IllegalArgumentException e) {
                mainHandler.post(() -> Toast.makeText(this, "包名或比例无效：" + e.getMessage(), Toast.LENGTH_LONG).show());
                return;
            }
            ResolutionEngine.ResolutionApplyResult res =
                    PlatformRuntime.getInstance(this).getResolutionEngine().apply(req, Build.VERSION.SDK_INT);
            mainHandler.post(() -> {
                Toast.makeText(this,
                        (res.isSucceeded() ? "已下发 Game Mode 缩放：" : "未生效：") + res.getDetail(),
                        Toast.LENGTH_LONG).show();
                refreshLiveTelemetry();
            });
        });
    }

    private void resetPerAppGameDownscale() {
        String pkg = etGamePkg != null ? etGamePkg.getText().toString().trim() : "";
        if (TextUtils.isEmpty(pkg)) {
            Toast.makeText(this, "请输入需要重置的游戏包名", Toast.LENGTH_SHORT).show();
            return;
        }
        bgExec.execute(() -> {
            try {
                var res = PlatformRuntime.getInstance(this).getResolutionEngine().resetAppResolution(pkg);
                mainHandler.post(() -> Toast.makeText(this,
                        res.isOk() ? "已重置 " + pkg + " 的 Game Mode 缩放" : "重置失败：" + res.getError(),
                        Toast.LENGTH_LONG).show());
            } catch (IllegalArgumentException e) {
                mainHandler.post(() -> Toast.makeText(this, "包名格式错误：" + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void applyGlobalWmWithCountdown() {
        float ratio = selectedScalePct / 100f;
        if (Math.abs(ratio - 1.0f) < 0.01f) {
            Toast.makeText(this, "当前为 100% 原生尺寸，无需执行 wm size 修改", Toast.LENGTH_SHORT).show();
            return;
        }
        bgExec.execute(() -> {
            ResolutionRequest req = ResolutionRequest.builder()
                    .displayId(Display.DEFAULT_DISPLAY)
                    .scaleRatio(ratio)
                    .preserveAspectRatio(true)
                    .allowGlobalWmFallback(true)
                    .build();
            ResolutionEngine.ResolutionApplyResult res =
                    PlatformRuntime.getInstance(this).getResolutionEngine().apply(req, Build.VERSION.SDK_INT);
            mainHandler.post(() -> {
                if (!res.isSucceeded()) {
                    Toast.makeText(this, "无法执行全局 wm size：" + res.getDetail(), Toast.LENGTH_LONG).show();
                    return;
                }
                WmConfirmSession session = res.getConfirmSession();
                if (session != null) {
                    showVisible15SecondWmCountdownDialog(session, res.getPlan());
                } else {
                    Toast.makeText(this, res.getDetail(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void showVisible15SecondWmCountdownDialog(WmConfirmSession session, ResolutionPlan plan) {
        dismissWmDialogQuietly();
        this.activeWmSession = session;

        String dimInfo = plan != null
                ? (plan.getTargetWidth() + "×" + plan.getTargetHeight() + "（逻辑尺寸，非真实 GPU 渲染分辨率）")
                : "逻辑分辨率已变更";

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("确认保留全局逻辑分辨率？")
                .setMessage(dimInfo + "\n\n请在 15 秒内点击「确认保留」，若画面异常或未操作，系统将自动通过 RecoveryManager 回滚恢复原始分辨率。")
                .setCancelable(false)
                .setPositiveButton("确认保留", (d, w) -> {
                    session.confirm();
                    Toast.makeText(this, "已确认保留当前逻辑分辨率", Toast.LENGTH_SHORT).show();
                    dismissWmDialogQuietly();
                    refreshLiveTelemetry();
                })
                .setNegativeButton("立即恢复", (d, w) -> {
                    bgExec.execute(() -> {
                        session.cancelAndRestore();
                        mainHandler.post(() -> {
                            Toast.makeText(this, "已立即回滚恢复原始分辨率", Toast.LENGTH_SHORT).show();
                            dismissWmDialogQuietly();
                            refreshLiveTelemetry();
                        });
                    });
                });

        activeWmDialog = builder.create();
        activeWmDialog.show();

        session.addListener(new WmConfirmSession.CountdownListener() {
            @Override
            public void onTick(long remainingMs) {
                long sec = Math.max(0L, (remainingMs + 999L) / 1000L);
                mainHandler.post(() -> {
                    if (activeWmDialog != null && activeWmDialog.isShowing()) {
                        activeWmDialog.setMessage(dimInfo
                                + "\n\n剩余确认时间：" + sec + " 秒\n未确认将自动回滚恢复原始分辨率。");
                    }
                });
            }

            @Override
            public void onStateChanged(
                    WmConfirmSession.State previous,
                    WmConfirmSession.State next,
                    RecoveryReport recoveryReport) {
                if (next == WmConfirmSession.State.TIMED_OUT_RESTORED) {
                    mainHandler.post(() -> {
                        dismissWmDialogQuietly();
                        Toast.makeText(DisplayStudioActivity.this,
                                "15 秒未确认，已自动回滚恢复原始分辨率", Toast.LENGTH_LONG).show();
                        refreshLiveTelemetry();
                    });
                }
            }
        });
    }

    private void dismissWmDialogQuietly() {
        if (activeWmDialog != null) {
            try {
                if (activeWmDialog.isShowing()) {
                    activeWmDialog.dismiss();
                }
            } catch (Throwable ignored) {}
            activeWmDialog = null;
        }
        activeWmSession = null;
    }

    private void restoreDisplayWm() {
        bgExec.execute(() -> {
            RecoveryReport rep = PlatformRuntime.getInstance(this)
                    .getResolutionEngine()
                    .restoreDisplayResolution(Display.DEFAULT_DISPLAY, RecoveryTrigger.USER_ONE_TAP_RESTORE);
            mainHandler.post(() -> {
                Toast.makeText(this,
                        "原生尺寸恢复完成（恢复 " + rep.getRestoredCount() + " 项）",
                        Toast.LENGTH_SHORT).show();
                refreshLiveTelemetry();
            });
        });
    }

    // -------------------------------------------------------------------------
    // Actions: Super-Resolution Studio, Local Native Benchmark & MediaProjection
    // -------------------------------------------------------------------------

    private void pushSrConfigToRuntime() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        SrConfig cfg = SrConfig.builder()
                .algorithm(selectedSrAlg)
                .preset(selectedSrPreset)
                .sharpness(selectedSharpness)
                .outputSize(1920, 1080)
                .presentationMode(selectedPresentationMode)
                .autoPerformanceAdjust(true)
                .enableNeuralBenchmarkGate(true)
                .build();
        rt.updateDesiredSrConfig(cfg);
    }

    private void runLocalNativeBenchmark() {
        tvBenchmarkOut.setText("正在运行本地 Native 基准测试（" + selectedSrAlg.getDisplayName() + "）...");
        final SrAlgorithm alg = selectedSrAlg;
        final float sharp = selectedSharpness;
        bgExec.execute(() -> {
            String summary;
            if (!NativeGfxBridge.isNativeLoaded()) {
                summary = "Native 引擎未加载（" + NativeGfxBridge.getLoadError() + "），已安全降级为 Java 校验路径。";
            } else if (alg.requiresNeuralRuntime()) {
                NativeNeuralSrBridge.Topology topo = switch (alg) {
                    case ESPCN -> NativeNeuralSrBridge.Topology.ESPCN_2X;
                    case FSRCNNX -> NativeNeuralSrBridge.Topology.FSRCNNX_2X;
                    default -> NativeNeuralSrBridge.Topology.FSRCNN_2X;
                };
                long handle = NativeNeuralSrBridge.createSession(topo, true, true, true, 16.67, 4);
                try {
                    NativeNeuralSrBridge.NeuralBenchmarkReport rep =
                            NativeNeuralSrBridge.benchmarkModel(handle, topo, 160, 90, 16.67, 1, 3);
                    boolean gate = NativeNeuralSrBridge.evaluateBenchmarkGate(
                            rep.measuredMs, rep.targetBudgetMs, rep.validOutput, rep.nanInfCount);
                    summary = String.format(
                            Locale.US,
                            "轻量神经 SR 基准 (%s): %.2f ms / 预算 %.2f ms · 门控=%s · 有效=%s · NaN/Inf=%d · 后端=%s",
                            topo.displayName,
                            rep.measuredMs,
                            rep.targetBudgetMs,
                            gate ? "通过 (PASS)" : "拒绝降级 (REJECTED)",
                            rep.validOutput,
                            rep.nanInfCount,
                            NativeNeuralSrBridge.getBackendName(handle));
                } finally {
                    NativeNeuralSrBridge.releaseSession(handle);
                }
            } else {
                NativeSrConfig.Algorithm nativeAlg = switch (alg) {
                    case BILINEAR -> NativeSrConfig.Algorithm.BILINEAR;
                    case BICUBIC -> NativeSrConfig.Algorithm.BICUBIC;
                    case LANCZOS -> NativeSrConfig.Algorithm.LANCZOS2;
                    case AMD_CAS -> NativeSrConfig.Algorithm.CAS;
                    case ANIME4K -> NativeSrConfig.Algorithm.ANIME4K;
                    default -> NativeSrConfig.Algorithm.FSR1;
                };
                NativeGfxBridge.BenchmarkReport rep = NativeGfxBridge.runReferenceBenchmark(
                        nativeAlg, 640, 360, 1280, 720, sharp);
                summary = rep.nativeExecuted
                        ? String.format(
                                Locale.US,
                                "空间 SR 基准 (%s 360p→720p): %.2f ms · 有效=%s · NaN/Inf=%d · 边缘对比增量=%.4f",
                                alg.getDisplayName(),
                                rep.elapsedMs,
                                rep.validOutput,
                                rep.nanInfCount,
                                rep.edgeContrastDelta)
                        : "本地参考基准测试不可用（Native 返回 unavailable）";
            }
            PlatformRuntime.getInstance(this).setLastBenchmarkSummary(summary);
            mainHandler.post(() -> tvBenchmarkOut.setText(summary));
        });
    }

    @SuppressWarnings("deprecation")
    private void toggleMediaProjectionCapture() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        if (MediaProjectionCaptureService.isFgsRunning() || rt.getSuperResolutionEngine().getState().isActive()) {
            MediaProjectionCaptureService.stopService(this);
            rt.stopCaptureAndEnhancementPipelines();
            refreshLiveTelemetry();
            Toast.makeText(this, "已停止免 Root 屏幕捕获与超分管线", Toast.LENGTH_SHORT).show();
            return;
        }

        pushSrConfigToRuntime();
        // 1. Start FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION strictly BEFORE requesting/acquiring MediaProjection!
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
                Toast.makeText(this, "无法创建屏幕捕获授权请求：" + t.getMessage(), Toast.LENGTH_LONG).show();
                MediaProjectionCaptureService.stopService(this);
                return;
            }
        }
        if (consent != null) {
            startActivityForResult(consent, REQ_MEDIA_PROJECTION);
        } else {
            Toast.makeText(this, "当前环境不支持 MediaProjection 捕获", Toast.LENGTH_SHORT).show();
            MediaProjectionCaptureService.stopService(this);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                MediaProjectionCaptureService.attachProjectionResult(this, resultCode, data);
                Toast.makeText(this, "已获得单次屏幕捕获授权，超分管线启动中", Toast.LENGTH_SHORT).show();
            } else {
                MediaProjectionCaptureService.stopService(this);
                PlatformRuntime.getInstance(this).stopCaptureAndEnhancementPipelines();
                Toast.makeText(this, "已取消屏幕捕获授权", Toast.LENGTH_SHORT).show();
            }
            refreshLiveTelemetry();
        }
    }

    // -------------------------------------------------------------------------
    // Actions: Experimental Frame Generation Opt-In
    // -------------------------------------------------------------------------

    private void promptFrameGenExperimentalOptIn() {
        new AlertDialog.Builder(this)
                .setTitle("开启实验性光流插帧？")
                .setMessage("实验性功能声明：\n"
                        + "• 采用独立金字塔光流运动补偿中间帧合成，非简单透明混合。\n"
                        + "• 会增加帧呈现延迟与 GPU/CPU 功耗，可能产生局部遮挡伪影。\n"
                        + "• 若检测到高延迟（>35ms）、帧抖动、连续光流失败或设备严重发热，将自动熔断并回退原生输出。\n\n"
                        + "确定要手动开启吗？")
                .setPositiveButton("已知晓风险，开启", (d, w) -> {
                    PlatformRuntime rt = PlatformRuntime.getInstance(this);
                    Display disp = HyperUiKit.getActiveDisplaySafe(this);
                    if (disp != null && disp.getMode() != null) {
                        rt.getFrameGenerationEngine().reportDisplayHz(disp.getMode().getRefreshRate());
                    }
                    FrameGenConfig cfg = FrameGenConfig.builder()
                            .enabled(true)
                            .maxAddedLatencyMs(FrameGenConfig.DEFAULT_MAX_ADDED_LATENCY_MS)
                            .maxPacingJitterMs(FrameGenConfig.DEFAULT_MAX_PACING_JITTER_MS)
                            .maxThermalStatus(FrameGenConfig.THERMAL_STATUS_SEVERE)
                            .build();
                    rt.getFrameGenerationEngine().start(cfg);
                    refreshLiveTelemetry();
                })
                .setNegativeButton("保持关闭", (d, w) -> {
                    swFrameGen.setOnCheckedChangeListener(null);
                    swFrameGen.setChecked(false, true);
                    reattachFrameGenListener();
                })
                .setOnCancelListener(d -> {
                    swFrameGen.setOnCheckedChangeListener(null);
                    swFrameGen.setChecked(false, true);
                    reattachFrameGenListener();
                })
                .show();
    }

    private void reattachFrameGenListener() {
        swFrameGen.setOnCheckedChangeListener((view, isChecked) -> {
            if (isChecked) {
                promptFrameGenExperimentalOptIn();
            } else {
                PlatformRuntime.getInstance(this).getFrameGenerationEngine().stop();
                refreshLiveTelemetry();
            }
        });
    }

    // -------------------------------------------------------------------------
    // Live UI Refresh
    // -------------------------------------------------------------------------

    private void refreshChipGroups() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        PlatformRuntime.EnhancementPreset req = rt.getRequestedPreset();
        for (Map.Entry<PlatformRuntime.EnhancementPreset, TextView> e : presetChips.entrySet()) {
            HyperUiKit.styleChip(this, palette, e.getValue(), e.getKey() == req);
        }
        for (Map.Entry<SrAlgorithm, TextView> e : algChips.entrySet()) {
            HyperUiKit.styleChip(this, palette, e.getValue(), e.getKey() == selectedSrAlg);
        }
        for (Map.Entry<SrQualityPreset, TextView> e : srPresetChips.entrySet()) {
            HyperUiKit.styleChip(this, palette, e.getValue(), e.getKey() == selectedSrPreset);
        }
        for (Map.Entry<SrPresentationMode, TextView> e : modeChips.entrySet()) {
            HyperUiKit.styleChip(this, palette, e.getValue(), e.getKey() == selectedPresentationMode);
        }
        if (tvSrAlgDesc != null) {
            tvSrAlgDesc.setText(selectedSrAlg.getDisplayName() + "：" + selectedSrAlg.getTruthfulDescription());
        }
        if (tvPresetDesc != null) {
            tvPresetDesc.setText(req.displayName + "：" + req.description);
        }
    }

    private void refreshLiveTelemetry() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        PlatformRuntime.EffectiveRuntimeState eff = rt.getEffectiveRuntimeState();
        refreshChipGroups();

        if (tvActualBanner != null) {
            tvActualBanner.setText("请求模式：" + eff.requestedPreset.displayName
                    + "\n实际通道：" + eff.activeBackendLabel + "（" + eff.activeRefreshPath + "）"
                    + "\n实际超分：" + eff.activeSrPath.getTierCode() + " · " + eff.activeSrAlgorithm.getDisplayName()
                    + "\n实际温控档位：" + PlatformRuntime.formatGovernorTierZh(eff.governorTier)
                    + (eff.downgraded ? "（已触发自动保护/降级）" : ""));
        }
        if (tvTopBadge != null) {
            boolean running = eff.srState.isActive() || eff.frameGenState.isActiveSynthesisSession();
            HyperUiKit.styleStatusPill(
                    this,
                    tvTopBadge,
                    running ? "运行中" : "待机",
                    running ? palette.green : palette.accent,
                    running ? palette.greenSoft : palette.accentSoft);
        }

        SrTelemetry sr = rt.getSuperResolutionEngine().getTelemetry();
        if (tvSrTelemetry != null) {
            tvSrTelemetry.setText(String.format(
                    Locale.US,
                    "SR 状态=%s · 路径=%s · GPU后端=%s · 捕获=%.1f FPS · 耗时=%.2f ms · 呈现=%.1f FPS · 降级=%d",
                    sr.getState(),
                    sr.getActivePath().getTierCode(),
                    sr.getActiveBackend(),
                    sr.getCaptureFps(),
                    sr.getProcessTimeMs(),
                    sr.getPresentFps(),
                    sr.getDowngradeCount()));
        }
        if (btnCaptureToggle != null) {
            boolean capActive = MediaProjectionCaptureService.isFgsRunning() || sr.getState().isActive();
            btnCaptureToggle.setText(capActive ? "停止捕获" : "启动免 Root 捕获");
            btnCaptureToggle.setTextColor(capActive ? palette.red : palette.accent);
            btnCaptureToggle.setBackground(HyperUiKit.rippleRounded(
                    this, palette.ripple, capActive ? palette.redSoft : palette.accentSoft, 14, 0f, 0));
        }

        Display disp = HyperUiKit.getActiveDisplaySafe(this);
        if (disp != null && disp.getMode() != null) {
            rt.getFrameGenerationEngine().reportDisplayHz(disp.getMode().getRefreshRate());
        }
        FrameGenTelemetry fg = rt.getFrameGenerationEngine().getTelemetry();
        if (tvFgFiveMetrics != null) {
            tvFgFiveMetrics.setText(String.format(
                    Locale.US,
                    "5 维帧率分离读数：源 %.1f FPS · 捕获 %.1f FPS · 生成 %.1f FPS · 呈现 %.1f FPS · 刷新率 %.1f Hz",
                    fg.getSourceFps(),
                    fg.getCaptureFps(),
                    fg.getGeneratedFps(),
                    fg.getPresentedFps(),
                    fg.getDisplayHz()));
        }
        if (tvFgStatusDetail != null) {
            tvFgStatusDetail.setText(String.format(
                    Locale.US,
                    "状态=%s · 附加延迟=+%.1f ms · 抖动=%.1f ms · 场景切换旁路=%d · 重复帧旁路=%d · 热状态=%d%s",
                    fg.getState(),
                    fg.getAddedLatencyMs(),
                    fg.getPacingJitterMs(),
                    fg.getSceneCutCount(),
                    fg.getDuplicateFrameCount(),
                    fg.getThermalStatus(),
                    fg.getLastDisableReason().isEmpty() ? "" : ("\n停用/保护原因：" + fg.getLastDisableReason())));
        }
        if (swFrameGen != null && swFrameGen.isChecked() != fg.getState().isActiveSynthesisSession()
                && fg.getState() != FrameGenState.IDLE) {
            swFrameGen.setOnCheckedChangeListener(null);
            swFrameGen.setChecked(fg.getState().isActiveSynthesisSession(), true);
            reattachFrameGenListener();
        }
    }

    private static String shortAlgName(SrAlgorithm alg) {
        return switch (alg) {
            case BILINEAR -> "Bilinear";
            case BICUBIC -> "Bicubic";
            case LANCZOS -> "Lanczos";
            case AMD_CAS -> "AMD CAS";
            case AMD_FSR1 -> "AMD FSR 1.0";
            case ANIME4K -> "Anime4K";
            default -> alg.name();
        };
    }

    private static String presentationModeZh(SrPresentationMode mode) {
        return switch (mode) {
            case EXTERNAL_DISPLAY -> "外接显示器";
            case FLOATING_PREVIEW -> "浮动预览";
            case SPLIT_SIDE_BY_SIDE -> "分屏并排";
            case NON_INTERACTIVE_VIDEO -> "非交互视频增强";
            case NATIVE_BYPASS -> "原生旁路";
        };
    }
}
