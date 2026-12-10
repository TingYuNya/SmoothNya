package com.hzlock.coloros.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.core.governor.GovernorDecision;
import com.hzlock.coloros.core.governor.TelemetrySnapshot;
import com.hzlock.coloros.core.recovery.SnapshotValue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HyperOS 2 Diagnostics & Safety Recovery Center displaying:
 * live 16-metric {@link com.hzlock.coloros.core.governor.PerformanceGovernor} telemetry (strictly
 * formatting unreadable metrics as {@code N/A}), active backend/algorithm banner, fallback &
 * governor downgrade trace log, pending {@link com.hzlock.coloros.core.recovery.SnapshotManager}
 * records, prominent One-Tap Restore Default & Emergency Stop controls, and copyable full report.
 */
public class DiagnosticsCenterActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());

    private HyperUiKit.Palette palette;
    private HyperUiKit.SafeInsets safeInsets = new HyperUiKit.SafeInsets(0, 0, 0, 0);
    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout contentContainer;
    private TextView tvGovBadge;

    private TextView tvActiveBanner;
    private final Map<String, TextView> metricValueViews = new LinkedHashMap<>();
    private TextView tvTraceLog;
    private TextView tvSnapshotsList;
    private TextView tvReportPreview;

    private boolean lastDarkMode;
    private float lastDensity;

    private final Runnable telemetryTicker = new Runnable() {
        @Override
        public void run() {
            refreshLiveDiagnostics();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HyperUiKit.applySubActivityCreateTransition(this);
        mountUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (palette != null) {
            HyperUiKit.applySystemBarAppearance(this, palette.darkMode);
        }
        handler.removeCallbacks(telemetryTicker);
        handler.post(telemetryTicker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(telemetryTicker);
        super.onPause();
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
        tvGovBadge = HyperUiKit.createStatusPill(this, "全功能", palette.green, palette.greenSoft);
        topBarWrap.addView(HyperUiKit.createTopBar(this, palette, "诊断与安全恢复中心", tvGovBadge));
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

        buildActiveBannerAndSafetyCard();
        buildTelemetry16Card();
        buildTraceAndSnapshotsCards();
        buildFullReportCard();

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
        refreshLiveDiagnostics();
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

    private void buildActiveBannerAndSafetyCard() {
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("当前实际运行通道与算法");
        tvTitle.setTextSize(13);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(palette.textSecondary);
        card.addView(tvTitle);

        tvActiveBanner = new TextView(this);
        tvActiveBanner.setTextSize(13.5f);
        tvActiveBanner.setLineSpacing(HyperUiKit.dpf(this, 2.5f), 1f);
        tvActiveBanner.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = HyperUiKit.dp(this, 6);
        card.addView(tvActiveBanner, bLp);

        LinearLayout safetyRow = new LinearLayout(this);
        safetyRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = HyperUiKit.dp(this, 14);
        safetyRow.setLayoutParams(srLp);

        TextView btnRestore = HyperUiKit.createActionButton(
                this, palette, "一键恢复默认状态", palette.accent, palette.accentSoft, 0,
                v -> {
                    PlatformRuntime.SafetyActionReport rep =
                            PlatformRuntime.getInstance(this).restoreAllDefaults(this);
                    Toast.makeText(this, rep.summary, Toast.LENGTH_LONG).show();
                    refreshLiveDiagnostics();
                });
        safetyRow.addView(btnRestore, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));

        TextView btnEmergency = HyperUiKit.createActionButton(
                this, palette, "紧急停止", palette.red, palette.redSoft, palette.red,
                v -> {
                    PlatformRuntime.SafetyActionReport rep =
                            PlatformRuntime.getInstance(this).emergencyStop(this);
                    Toast.makeText(this, rep.summary, Toast.LENGTH_LONG).show();
                    refreshLiveDiagnostics();
                });
        LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f);
        emLp.leftMargin = HyperUiKit.dp(this, 10);
        safetyRow.addView(btnEmergency, emLp);

        card.addView(safetyRow);
        contentContainer.addView(card, HyperUiKit.cardMargin(this, 4, 14));
    }

    private void buildTelemetry16Card() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "PerformanceGovernor 实时 16 项性能与热控遥测（不可读严格显示 N/A）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12));

        metricValueViews.clear();
        String[][] rows = new String[][]{
                {"appRealFps", "应用真实帧率 (App Real FPS)"},
                {"outputFps", "输出呈现帧率 (Output FPS)"},
                {"frameTimeMs", "平均帧时间 (Frame Time)"},
                {"p95FrameTimeMs", "P95 帧时间 (P95 Frame Time)"},
                {"onePercentLowFps", "1% Low FPS"},
                {"gpuProcessMs", "GPU 处理耗时 (GPU Process)"},
                {"captureLatencyMs", "捕获延迟 (Capture Latency)"},
                {"presentLatencyMs", "呈现延迟 (Present Latency)"},
                {"gpuTempC", "GPU 温度 (GPU Temp)"},
                {"cpuTempC", "CPU 温度 (CPU Temp)"},
                {"batteryTempC", "电池温度 (Battery Temp)"},
                {"androidThermalStatus", "系统热状态 (Thermal Status)"},
                {"memoryUsedMb", "内存占用 (Memory Used)"},
                {"powerWatts", "瞬时功耗 (Power Draw)"},
                {"droppedFrameRate", "掉帧率 (Dropped Frame Rate)"},
                {"bufferQueueDepth", "缓冲队列深度 (Queue Depth)"}
        };
        for (int i = 0; i < rows.length; i++) {
            TextView tvVal = HyperUiKit.addKeyValueRow(this, palette, card, rows[i][1], TelemetrySnapshot.NA);
            metricValueViews.put(rows[i][0], tvVal);
            if (i + 1 < rows.length) {
                card.addView(HyperUiKit.createHairlineDivider(this, palette, 0));
            }
        }
        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildTraceAndSnapshotsCards() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "回退与热控降级追踪日志"));
        LinearLayout traceCard = HyperUiKit.createHyperCard(this, palette);
        traceCard.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12));
        tvTraceLog = new TextView(this);
        tvTraceLog.setTextSize(11.5f);
        tvTraceLog.setFontFeatureSettings("tnum");
        tvTraceLog.setLineSpacing(HyperUiKit.dpf(this, 2.5f), 1f);
        tvTraceLog.setTextColor(palette.textPrimary);
        traceCard.addView(tvTraceLog);
        contentContainer.addView(traceCard, HyperUiKit.cardMargin(this, 0, 14));

        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "活跃 SnapshotManager 系统修改快照"));
        LinearLayout snapCard = HyperUiKit.createHyperCard(this, palette);
        snapCard.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 12));
        tvSnapshotsList = new TextView(this);
        tvSnapshotsList.setTextSize(12);
        tvSnapshotsList.setLineSpacing(HyperUiKit.dpf(this, 2.5f), 1f);
        tvSnapshotsList.setTextColor(palette.textPrimary);
        snapCard.addView(tvSnapshotsList);
        contentContainer.addView(snapCard, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildFullReportCard() {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "完整兼容与运行时诊断报告（零隐私数据）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        TextView btnCopy = HyperUiKit.createActionButton(
                this, palette, "复制完整诊断报告（含 v1.4.4 底层通道 + v2.0.0 平台状态）",
                palette.accent, palette.accentSoft, 0,
                v -> copyFullReport());
        card.addView(btnCopy);

        tvReportPreview = new TextView(this);
        tvReportPreview.setTextSize(11f);
        tvReportPreview.setFontFeatureSettings("tnum");
        tvReportPreview.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvReportPreview.setTextColor(palette.textSecondary);
        tvReportPreview.setBackground(HyperUiKit.roundBg(this, palette.subTile, 12, 0f, 0));
        tvReportPreview.setPadding(HyperUiKit.dp(this, 10), HyperUiKit.dp(this, 8),
                HyperUiKit.dp(this, 10), HyperUiKit.dp(this, 8));
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rpLp.topMargin = HyperUiKit.dp(this, 10);
        card.addView(tvReportPreview, rpLp);

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void refreshLiveDiagnostics() {
        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        TelemetrySnapshot snap = rt.sampleTelemetryAndEvaluate(this);
        PlatformRuntime.EffectiveRuntimeState eff = rt.getEffectiveRuntimeState();

        if (tvGovBadge != null) {
            boolean safeFull = !eff.governorTier.isNativeBypass() && !eff.governorTier.isSuperResReduced();
            HyperUiKit.styleStatusPill(
                    this,
                    tvGovBadge,
                    PlatformRuntime.formatGovernorTierZh(eff.governorTier),
                    safeFull ? palette.green : palette.amberText,
                    safeFull ? palette.greenSoft : palette.amberBg);
        }

        if (tvActiveBanner != null) {
            tvActiveBanner.setText("请求预设：" + eff.requestedPreset.displayName
                    + "\n实际后端：" + eff.activeBackendLabel + "（" + eff.activeBackendId + "）"
                    + "\n刷新率路径：" + eff.activeRefreshPath
                    + "\n超分管线：" + eff.activeSrPath.getHonestLabel() + " · " + eff.activeSrAlgorithm.getDisplayName()
                    + "\n光流插帧：" + eff.frameGenState
                    + "\n热控调度：" + eff.governorTier + "（" + eff.governorReason + "）");
        }

        Map<String, String> formatted = snap.toFormattedMap();
        for (Map.Entry<String, TextView> e : metricValueViews.entrySet()) {
            String val = formatted.get(e.getKey());
            e.getValue().setText(val != null ? val : TelemetrySnapshot.NA);
        }

        if (tvTraceLog != null) {
            StringBuilder sb = new StringBuilder();
            List<GovernorDecision> decisions = rt.getPerformanceGovernor().getDecisionHistory();
            if (!decisions.isEmpty()) {
                sb.append("【热控档位跃迁】\n");
                int start = Math.max(0, decisions.size() - 6);
                for (int i = start; i < decisions.size(); i++) {
                    GovernorDecision d = decisions.get(i);
                    sb.append("• ").append(d.getPreviousTier()).append(" → ").append(d.getNewTier())
                            .append(" (").append(d.getReason()).append(")\n");
                }
            }
            List<String> traces = rt.getTraceLog();
            if (!traces.isEmpty()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("【运行时与回退事件】\n");
                int start = Math.max(0, traces.size() - 12);
                for (int i = start; i < traces.size(); i++) {
                    sb.append("• ").append(traces.get(i)).append("\n");
                }
            }
            tvTraceLog.setText(sb.length() > 0 ? sb.toString().trim() : "暂无降级或异常事件记录");
        }

        if (tvSnapshotsList != null) {
            List<SnapshotValue> snaps = rt.getSnapshotManager().getAllSnapshots();
            if (snaps.isEmpty()) {
                tvSnapshotsList.setText("当前无待恢复的系统修改快照（系统保持原始基线状态）。");
            } else {
                StringBuilder sb = new StringBuilder();
                for (SnapshotValue sv : snaps) {
                    if (sb.length() > 0) sb.append("\n");
                    sb.append("• [").append(sv.getScope()).append("] ")
                            .append(sv.getNamespace()).append("/").append(sv.getKey())
                            .append(" | 原始=")
                            .append(sv.existed() ? sv.getOriginalValue() : SnapshotValue.ABSENT_DISPLAY)
                            .append(" → 期望=").append(sv.getExpectedAppliedValue());
                }
                tvSnapshotsList.setText(sb.toString());
            }
        }

        if (tvReportPreview != null) {
            String full = rt.buildFullDiagnosticReport(this, HyperUiKit.getActiveDisplaySafe(this));
            tvReportPreview.setText(full);
        }
    }

    private void copyFullReport() {
        try {
            String full = PlatformRuntime.getInstance(this)
                    .buildFullDiagnosticReport(this, HyperUiKit.getActiveDisplaySafe(this));
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya Full Diagnostic", full));
                Toast.makeText(this, "已复制完整诊断报告（不含任何隐私信息）", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
