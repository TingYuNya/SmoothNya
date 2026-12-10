package com.hzlock.coloros.ui;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.ConfigurationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.DeviceProfile;
import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.RefreshController;
import com.hzlock.coloros.ShizukuBridge;
import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.governor.TelemetrySnapshot;
import com.hzlock.coloros.core.permission.BackendId;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Clean, beginner-friendly Device Info & Diagnostic Feedback screen.
 * Displays concise hardware facts (Device/ROM, Display/LTPO, GPU Vulkan/GLES, Battery/Thermal)
 * and a one-tap zero-PII diagnostic report copy action.
 */
public class DeviceCompatActivity extends Activity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    private HyperUiKit.Palette palette;
    private HyperUiKit.SafeInsets safeInsets = new HyperUiKit.SafeInsets(0, 0, 0, 0);
    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout contentContainer;
    private TextView tvStatusPill;

    private boolean lastDarkMode;
    private float lastDensity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HyperUiKit.applySubActivityCreateTransition(this);
        mountUi();
        refreshAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (palette != null) {
            HyperUiKit.applySystemBarAppearance(this, palette.darkMode);
        }
        refreshAsync();
    }

    @Override
    protected void onDestroy() {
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
        tvStatusPill = HyperUiKit.createStatusPill(this, "就绪", palette.accent, palette.accentSoft);
        topBarWrap.addView(HyperUiKit.createTopBar(this, palette, "设备信息与反馈", tvStatusPill));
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
        renderCards();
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

    private void refreshAsync() {
        bgExec.execute(() -> {
            PlatformRuntime.getInstance(this).refreshProbedMetadata(this);
            mainHandler.post(this::renderCards);
        });
    }

    private void renderCards() {
        if (contentContainer == null) return;
        contentContainer.removeAllViews();

        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        DeviceCapabilities caps = rt.getDeviceCapabilities();
        TelemetrySnapshot tel = rt.sampleTelemetryAndEvaluate(this);
        Display disp = HyperUiKit.getActiveDisplaySafe(this);

        String authLabel;
        if (Prefs.isRootAuthEnabled(this) && rt.getBackendManager().isBackendOperational(BackendId.ROOT)) {
            authLabel = "Root 常态化";
        } else if (ShizukuBridge.isPermissionGranted()) {
            authLabel = "Shizuku 已授权";
        } else if (RefreshController.hasSecureSettingsPermission(this)) {
            authLabel = "持久权限";
        } else {
            authLabel = "基础免权";
        }

        HyperUiKit.styleStatusPill(
                this,
                tvStatusPill,
                authLabel,
                palette.accent,
                palette.accentSoft);

        // Card 1: Device & System
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "设备与系统"));
        LinearLayout devCard = HyperUiKit.createHyperCard(this, palette);
        devCard.setPadding(HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 14));
        HyperUiKit.addKeyValueRow(this, palette, devCard, "设备型号",
                DeviceProfile.getDeviceDisplayName() + " (" + Build.MODEL + ")");
        devCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));
        HyperUiKit.addKeyValueRow(this, palette, devCard, "系统版本",
                DeviceProfile.getRomLabel() + " · Android " + Build.VERSION.RELEASE);
        devCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));
        HyperUiKit.addKeyValueRow(this, palette, devCard, "当前授权通道", authLabel);
        devCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));
        HyperUiKit.addKeyValueRow(this, palette, devCard, "刷新率通道",
                RefreshController.getEngineLabel(this));
        contentContainer.addView(devCard, HyperUiKit.cardMargin(this, 0, 14));

        // Card 2: Screen & GPU
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "屏幕与图形能力"));
        LinearLayout gfxCard = HyperUiKit.createHyperCard(this, palette);
        gfxCard.setPadding(HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 14));

        String screenText = "--";
        if (disp != null && disp.getMode() != null) {
            Display.Mode m = disp.getMode();
            screenText = m.getPhysicalWidth() + " × " + m.getPhysicalHeight()
                    + " · 最高 " + Math.round(DeviceProfile.getDisplayMaxHz(disp)) + " Hz";
        }
        HyperUiKit.addKeyValueRow(this, palette, gfxCard, "当前屏幕", screenText);
        gfxCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));

        String ltpoText = (caps != null && (caps.supportsLtpo() || caps.supportsVrr()))
                ? "支持 LTPO / 可变刷新率"
                : "标准多档刷新率";
        HyperUiKit.addKeyValueRow(this, palette, gfxCard, "屏幕特性", ltpoText);
        gfxCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));

        String gpuText = readGraphicsApiSummary();
        HyperUiKit.addKeyValueRow(this, palette, gfxCard, "图形接口", gpuText);
        gfxCard.addView(HyperUiKit.createHairlineDivider(this, palette, 0));

        String tempText = TelemetrySnapshot.isAvailable(tel.getBatteryTempC())
                ? String.format(Locale.US, "%.1f °C", tel.getBatteryTempC())
                : TelemetrySnapshot.NA;
        if (TelemetrySnapshot.isAvailable(tel.getAndroidThermalStatus())) {
            tempText += " · " + TelemetrySnapshot.formatThermalStatus(tel.getAndroidThermalStatus());
        }
        HyperUiKit.addKeyValueRow(this, palette, gfxCard, "温度与热状态", tempText);
        contentContainer.addView(gfxCard, HyperUiKit.cardMargin(this, 0, 14));

        // Card 3: One-Tap Diagnostic Copy
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "问题反馈"));
        LinearLayout fbCard = HyperUiKit.createHyperCard(this, palette);
        fbCard.setPadding(HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 16),
                HyperUiKit.dp(this, 18), HyperUiKit.dp(this, 16));

        TextView tvHint = new TextView(this);
        tvHint.setText("若遇到机型未生效或显示异常，可一键复制不含个人隐私的诊断信息用于反馈排查。");
        tvHint.setTextSize(12.5f);
        tvHint.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvHint.setTextColor(palette.textSecondary);
        fbCard.addView(tvHint);

        TextView btnCopy = HyperUiKit.createActionButton(
                this, palette, "复制诊断信息（不含隐私）", palette.accent, palette.accentSoft, 0,
                v -> copyCleanReport());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = HyperUiKit.dp(this, 12);
        fbCard.addView(btnCopy, cLp);

        contentContainer.addView(fbCard, HyperUiKit.cardMargin(this, 0, 16));
    }

    private String readGraphicsApiSummary() {
        StringBuilder sb = new StringBuilder();
        try {
            PackageManager pm = getPackageManager();
            if (pm != null && pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)) {
                sb.append("Vulkan");
            }
        } catch (Throwable ignored) {}
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ConfigurationInfo ci = am != null ? am.getDeviceConfigurationInfo() : null;
            if (ci != null && ci.getGlEsVersion() != null) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("OpenGL ES ").append(ci.getGlEsVersion());
            }
        } catch (Throwable ignored) {}
        return sb.length() > 0 ? sb.toString() : "标准图形硬件";
    }

    private void copyCleanReport() {
        try {
            String report = PlatformRuntime.getInstance(this)
                    .buildFullDiagnosticReport(this, HyperUiKit.getActiveDisplaySafe(this));
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya Diagnostic", report));
                Toast.makeText(this, "已复制诊断信息（不含隐私）", Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
