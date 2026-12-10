package com.hzlock.coloros.ui;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.hzlock.coloros.DeviceProfile;
import com.hzlock.coloros.core.compatdb.CompatDatabase;
import com.hzlock.coloros.core.compatdb.CompatDbEntry;
import com.hzlock.coloros.core.display.DisplayDescriptor;
import com.hzlock.coloros.core.display.DisplayProfileKey;
import com.hzlock.coloros.core.display.FoldableDisplayCoordinator;
import com.hzlock.coloros.core.display.PerDisplayConfig;
import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.vendor.DeviceIdentity;
import com.hzlock.coloros.core.vendor.VendorAdapter;
import com.hzlock.coloros.core.vendor.VendorRegistry;
import com.hzlock.coloros.nativegfx.GpuCapabilities;
import com.hzlock.coloros.nativegfx.NativeGfxBridge;
import com.hzlock.coloros.nativegfx.NativeNeuralSrBridge;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HyperOS 2 Device Compatibility & GPU Capability Profiler displaying real read-only probed
 * hardware facts: VendorAdapter match, API & ROM properties, Display/LTPO/VRR/ARR modes,
 * Foldable posture & per-display profiles, Native Vulkan/GLES/FP16/AHB GPU capabilities,
 * matched {@code compat_db_v1.json} record, and Ed25519 remote DB verification status.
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
        tvStatusPill = HyperUiKit.createStatusPill(this, "探测中", palette.accent, palette.accentSoft);
        topBarWrap.addView(HyperUiKit.createTopBar(this, palette, "设备兼容与 GPU 能力", tvStatusPill));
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
        renderProfileCards();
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
            mainHandler.post(this::renderProfileCards);
        });
    }

    private void renderProfileCards() {
        if (contentContainer == null) return;
        contentContainer.removeAllViews();

        PlatformRuntime rt = PlatformRuntime.getInstance(this);
        DeviceCapabilities caps = rt.getDeviceCapabilities();
        DeviceIdentity id = rt.getDeviceIdentity();
        VendorRegistry.VendorResolution vr = rt.getVendorResolution();
        CompatDatabase.MatchResult cm = rt.getCompatMatch();
        GpuCapabilities gpu = rt.getGpuCapabilities();

        VerificationStatus badgeStatus = cm.isMatched()
                ? cm.getEntry().getStatus()
                : (vr != null ? vr.getVerificationStatus() : VerificationStatus.UNTESTED);
        styleVerificationPill(tvStatusPill, badgeStatus);

        buildVendorAndRomCard(caps, id, vr);
        buildDisplayAndFoldableCard(caps, rt.getFoldableCoordinator());
        buildNativeGpuCard(gpu);
        buildCompatDbAndEd25519Card(rt, cm);
    }

    private void buildVendorAndRomCard(
            DeviceCapabilities caps, DeviceIdentity id, VendorRegistry.VendorResolution vr) {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "厂商适配器与系统 ROM 探测（只读）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        String adapterStr = (vr == null)
                ? "未解析"
                : (vr.isUnsupported()
                        ? "UNSUPPORTED (" + vr.getReason() + ")"
                        : (vr.getAdapter().getDisplayName() + " · 匹配分 " + vr.getMatchScore()));
        HyperUiKit.addKeyValueRow(this, palette, card, "VendorAdapter", adapterStr);
        HyperUiKit.addKeyValueRow(this, palette, card, "验证等级",
                vr != null ? vr.getVerificationStatus().name() : "UNTESTED");
        HyperUiKit.addKeyValueRow(this, palette, card, "设备型号",
                DeviceProfile.getDeviceDisplayName() + " (" + Build.MODEL + ")");
        HyperUiKit.addKeyValueRow(this, palette, card, "Android / API",
                "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        HyperUiKit.addKeyValueRow(this, palette, card, "ROM 标识",
                DeviceProfile.getRomLabel()
                        + (caps != null ? (" [" + caps.getRomFamily() + "]") : ""));

        if (id != null && !id.getRomProperties().isEmpty()) {
            StringBuilder props = new StringBuilder();
            int n = 0;
            for (Map.Entry<String, String> e : id.getRomProperties().entrySet()) {
                if (n++ > 0) props.append("\n");
                props.append(e.getKey()).append(" = ").append(e.getValue());
            }
            addDetailBlock(card, "已探测 ROM 属性", props.toString());
        }

        if (caps != null && !caps.getAvailableServices().isEmpty()) {
            StringBuilder svcs = new StringBuilder();
            for (String svc : caps.getAvailableServices()) {
                if (svcs.length() > 0) svcs.append("\n");
                String desc = caps.getServiceDescriptor(svc);
                svcs.append(svc).append(desc != null && !desc.isEmpty() ? (" → " + desc) : " (存活)");
            }
            addDetailBlock(card, "只读探测 Binder 服务与描述符", svcs.toString());
        }

        if (vr != null && vr.getAdapter() != null) {
            VendorAdapter adapter = vr.getAdapter();
            List<String> caveats = adapter.getKnownCaveats();
            if (caveats != null && !caveats.isEmpty()) {
                StringBuilder cv = new StringBuilder();
                for (String c : caveats) {
                    if (cv.length() > 0) cv.append("\n");
                    cv.append("• ").append(c);
                }
                addDetailBlock(card, "适配器已知边界与提示", cv.toString());
            }
        }

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 4, 14));
    }

    private void buildDisplayAndFoldableCard(
            DeviceCapabilities caps, FoldableDisplayCoordinator coordinator) {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "屏幕模式（LTPO / VRR / ARR）与折叠屏姿态隔离"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        if (caps != null) {
            HyperUiKit.addKeyValueRow(this, palette, card, "LTPO / VRR / ARR",
                    (caps.supportsLtpo() ? "LTPO✓" : "LTPO✗")
                            + " · " + (caps.supportsVrr() ? "VRR✓" : "VRR✗")
                            + " · " + (caps.supportsArr() ? "ARR✓" : "ARR✗"));
            HyperUiKit.addKeyValueRow(this, palette, card, "物理最高刷新率",
                    caps.getMaxRefreshRateHz() > 0f
                            ? String.format(Locale.US, "%.1f Hz", caps.getMaxRefreshRateHz())
                            : "N/A");

            if (!caps.getDisplayModes().isEmpty()) {
                StringBuilder ms = new StringBuilder();
                for (DeviceCapabilities.DisplayModeInfo m : caps.getDisplayModes()) {
                    if (ms.length() > 0) ms.append("\n");
                    ms.append("Display #").append(m.getDisplayId())
                            .append(" · Mode #").append(m.getModeId())
                            .append(" · ").append(m.getWidth()).append("×").append(m.getHeight())
                            .append(String.format(Locale.US, " @ %.2f Hz", m.getRefreshRateHz()));
                }
                addDetailBlock(card, "硬件 Display.Mode 列表", ms.toString());
            }
        }

        if (coordinator != null) {
            HyperUiKit.addKeyValueRow(this, palette, card, "当前折叠/形态姿态",
                    coordinator.getCurrentPosture().getDisplayName());
            DisplayProfileKey activeKey = coordinator.getActiveProfileKey();
            HyperUiKit.addKeyValueRow(this, palette, card, "活跃独立配置键",
                    activeKey != null ? activeKey.toString() : "默认主屏");
            PerDisplayConfig activeCfg = coordinator.getActiveConfig();
            HyperUiKit.addKeyValueRow(this, palette, card, "当前屏独立配置",
                    String.format(Locale.US, "目标=%.0fHz · 缩放=%.0f%% · SR=%s · FG=%s",
                            activeCfg.getTargetRefreshHz(),
                            activeCfg.getResolutionScale() * 100f,
                            activeCfg.getSrPresetName(),
                            activeCfg.isAllowFrameGen() ? "开" : "关"));

            List<DisplayDescriptor> displays = coordinator.getAllActiveDisplays();
            if (!displays.isEmpty()) {
                StringBuilder ds = new StringBuilder();
                for (DisplayDescriptor d : displays) {
                    if (ds.length() > 0) ds.append("\n");
                    ds.append(d.isInternal() ? "[内置] " : "[外接] ")
                            .append(d.getName())
                            .append(" (id=").append(d.getDisplayId())
                            .append(", ").append(d.getPhysicalWidth()).append("×").append(d.getPhysicalHeight())
                            .append(String.format(Locale.US, " @ %.1fHz, ", d.getNominalHz()))
                            .append(d.getFoldPosture().name()).append(")");
                }
                addDetailBlock(card, "已跟踪多屏与隔离配置", ds.toString());
            }
        }

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildNativeGpuCard(GpuCapabilities gpu) {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "Native GPU 图形引擎画像（Vulkan 1.1 / OpenGL ES 3.2）"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        HyperUiKit.addKeyValueRow(this, palette, card, "Native 引擎状态",
                NativeGfxBridge.isNativeLoaded()
                        ? ("已加载 · " + NativeGfxBridge.getVersion())
                        : ("未加载 (" + NativeGfxBridge.getLoadError() + ")"));
        HyperUiKit.addKeyValueRow(this, palette, card, "GPU 厂商 / 设备",
                gpu.vendor.name() + (gpu.deviceName.isEmpty() ? "" : (" · " + gpu.deviceName)));
        HyperUiKit.addKeyValueRow(this, palette, card, "推荐图形后端",
                gpu.recommendedBackend.name());
        HyperUiKit.addKeyValueRow(this, palette, card, "Vulkan API",
                gpu.vulkanAvailable
                        ? (gpu.vulkanMajor + "." + gpu.vulkanMinor + "." + gpu.vulkanPatch
                                + " (ComputeQueue=" + gpu.computeQueueCount + ")")
                        : "不可用 / N/A");
        HyperUiKit.addKeyValueRow(this, palette, card, "FP16 / AHB 零拷贝",
                (gpu.shaderFloat16 ? "FP16✓" : "FP16✗")
                        + " · " + (gpu.ahbExternalMemory ? "AHB_ExtMem✓" : "AHB_ExtMem✗")
                        + " · " + (gpu.storageImageExtendedFormats ? "ExtFmt✓" : "ExtFmt✗"));
        HyperUiKit.addKeyValueRow(this, palette, card, "Subgroup / 驱动规避",
                "size=" + gpu.subgroupSize
                        + " · MaliWave16=" + gpu.hasMaliWave16Quirk
                        + " · NoVMM=" + gpu.disableVulkanMemoryModelQuirk);
        HyperUiKit.addKeyValueRow(this, palette, card, "OpenGL ES",
                gpu.glesAvailable
                        ? (gpu.glesMajor + "." + gpu.glesMinor
                                + (gpu.glesRenderer.isEmpty() ? "" : (" · " + gpu.glesRenderer)))
                        : "不可用 / N/A");
        HyperUiKit.addKeyValueRow(this, palette, card, "EGL AHB / HalfFloat",
                (gpu.eglAndroidImageNativeBuffer ? "EGL_AHB✓" : "EGL_AHB✗")
                        + " · " + (gpu.glesColorBufferHalfFloat ? "HalfFloat✓" : "HalfFloat✗"));
        HyperUiKit.addKeyValueRow(this, palette, card, "NCNN 神经 SR 链接",
                NativeNeuralSrBridge.isNcnnLinked() ? "已链接外部 NCNN Vulkan" : "内置轻量 C++17 基准门控实现");
        if (!gpu.probeError.isEmpty()) {
            addDetailBlock(card, "GPU 探测备注", gpu.probeError);
        }

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void buildCompatDbAndEd25519Card(PlatformRuntime rt, CompatDatabase.MatchResult cm) {
        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "兼容性数据库（compat_db_v1.json）与 Ed25519 安全校验"));
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        CompatDatabase db = rt.getCompatDatabase();
        HyperUiKit.addKeyValueRow(this, palette, card, "本地基线库",
                (rt.isCompatDbLoadedFromAsset() ? "已加载 assets/compat_db_v1.json" : "内存空库")
                        + " · v" + db.getDatabaseVersion() + " (" + db.size() + " 条)");

        if (cm.isMatched()) {
            CompatDbEntry e = cm.getEntry();
            HyperUiKit.addKeyValueRow(this, palette, card, "命中记录 ID", e.getId());
            HyperUiKit.addKeyValueRow(this, palette, card, "匹配层级 / 验证状态",
                    cm.getTier().name() + " · " + e.getStatus().name());
            HyperUiKit.addKeyValueRow(this, palette, card, "API 范围 / 验证日期",
                    "API " + e.getMinApi() + "–" + e.getMaxApi()
                            + (e.getVerifiedDate().isEmpty() ? "" : (" · " + e.getVerifiedDate())));
            HyperUiKit.addKeyValueRow(this, palette, card, "实测成功 / 失败计数",
                    e.getSuccessRecords() + " / " + e.getFailureRecords());
            if (!e.getVerifiedRefreshInterfaces().isEmpty()) {
                addDetailBlock(card, "已登记刷新率接口", String.join(" · ", e.getVerifiedRefreshInterfaces()));
            }
            if (!e.getFallbackPaths().isEmpty()) {
                addDetailBlock(card, "回退路径", String.join(" → ", e.getFallbackPaths()));
            }
            if (!e.getKnownIssues().isEmpty()) {
                addDetailBlock(card, "已知限制与问题", "• " + String.join("\n• ", e.getKnownIssues()));
            }
        } else {
            HyperUiKit.addKeyValueRow(this, palette, card, "命中记录", "未命中特定条目（按实时能力只读探测与通用安全策略运行）");
        }

        card.addView(HyperUiKit.createHairlineDivider(this, palette, 0));

        boolean ed25519Ok = rt.isEd25519ProviderAvailable();
        HyperUiKit.addKeyValueRow(this, palette, card, "Ed25519 验签提供者",
                ed25519Ok ? "JCA Ed25519 可用（Fail-Closed 已就绪）" : "当前运行时缺少 Ed25519 JCA（严格拒绝未验签远程更新）");
        addDetailBlock(card, "远程库安全策略",
                "仅允许纯数据 JSON Schema 白名单字段并通过 Ed25519 数字签名校验后合并；严格拒绝任何 shell/command/dex/soUrl/SELinux/grantPermission 字段。");

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 0, 14));
    }

    private void addDetailBlock(LinearLayout parent, String title, String content) {
        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextSize(12);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = HyperUiKit.dp(this, 10);
        parent.addView(tvT, tLp);

        TextView tvC = new TextView(this);
        tvC.setText(content);
        tvC.setTextSize(12);
        tvC.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvC.setTextColor(palette.textPrimary);
        tvC.setBackground(HyperUiKit.roundBg(this, palette.subTile, 12, 0f, 0));
        tvC.setPadding(HyperUiKit.dp(this, 10), HyperUiKit.dp(this, 8),
                HyperUiKit.dp(this, 10), HyperUiKit.dp(this, 8));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = HyperUiKit.dp(this, 4);
        parent.addView(tvC, cLp);
    }

    private void styleVerificationPill(TextView pill, VerificationStatus status) {
        if (pill == null || status == null) return;
        switch (status) {
            case VERIFIED -> HyperUiKit.styleStatusPill(this, pill, "VERIFIED", palette.green, palette.greenSoft);
            case PARTIAL -> HyperUiKit.styleStatusPill(this, pill, "PARTIAL", palette.accent, palette.accentSoft);
            case THEORETICAL -> HyperUiKit.styleStatusPill(this, pill, "THEORETICAL", palette.infoText, palette.infoBg);
            case UNSUPPORTED -> HyperUiKit.styleStatusPill(this, pill, "UNSUPPORTED", palette.red, palette.redSoft);
            default -> HyperUiKit.styleStatusPill(this, pill, "UNTESTED", palette.amberText, palette.amberBg);
        }
    }
}
