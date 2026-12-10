package com.hzlock.coloros.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.hzlock.coloros.HyperSwitch;
import com.hzlock.coloros.ShizukuBridge;
import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.BackendReport;
import com.hzlock.coloros.core.permission.BackendState;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.permission.SecureSettingsBackend;
import com.hzlock.coloros.core.permission.WirelessAdbBackend;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HyperOS 2 Permission Backends Manager displaying all 8 tiered backends with live probe state,
 * capabilities, purpose disclosure, enable/disable switches, priority up/down controls, one-shot
 * WRITE_SECURE_SETTINGS grant, Wireless ADB pairing dialog, and explicit high-risk Root opt-in.
 */
public class PermissionBackendsActivity extends Activity {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    private HyperUiKit.Palette palette;
    private HyperUiKit.SafeInsets safeInsets = new HyperUiKit.SafeInsets(0, 0, 0, 0);
    private LinearLayout rootView;
    private LinearLayout topBarWrap;
    private LinearLayout contentContainer;
    private LinearLayout backendsListContainer;
    private TextView tvActiveCountPill;

    private boolean lastDarkMode;
    private float lastDensity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HyperUiKit.applySubActivityCreateTransition(this);
        mountUi();
        probeAllAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (palette != null) {
            HyperUiKit.applySystemBarAppearance(this, palette.darkMode);
        }
        probeAllAsync();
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
        tvActiveCountPill = HyperUiKit.createStatusPill(this, "探测中", palette.accent, palette.accentSoft);
        topBarWrap.addView(HyperUiKit.createTopBar(this, palette, "权限后端管理", tvActiveCountPill));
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

        buildQuickActionsCard();

        contentContainer.addView(HyperUiKit.createSectionHeader(this, palette, "8 级分层权限后端（按优先级排序 · 零静默提权）"));
        backendsListContainer = new LinearLayout(this);
        backendsListContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.addView(backendsListContainer);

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
        renderBackendCards();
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

    private void buildQuickActionsCard() {
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        TextView notice = HyperUiKit.createNoticeBanner(
                this,
                "零静默提权承诺：SmoothNya 仅使用您已明确授予且启用的权限后端；获得一次 WRITE_SECURE_SETTINGS 持久授权后，即可显著降低对常驻 Shizuku 守护进程的依赖；Root 后端默认完全关闭。",
                palette.infoText,
                palette.infoBg);
        card.addView(notice);

        // Row 1: One-shot WRITE_SECURE_SETTINGS + Copy ADB command
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r1Lp.topMargin = HyperUiKit.dp(this, 12);
        row1.setLayoutParams(r1Lp);

        TextView btnGrant = HyperUiKit.createActionButton(
                this, palette, "一次性授予 SecureSettings", palette.accent, palette.accentSoft, 0,
                v -> runOneShotSecureGrant());
        row1.addView(btnGrant, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));

        TextView btnCopyAdb = HyperUiKit.createActionButton(
                this, palette, "复制 ADB 命令", palette.textPrimary, palette.subTile, 0,
                v -> copyAdbGrantCommand());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f);
        cLp.leftMargin = HyperUiKit.dp(this, 8);
        row1.addView(btnCopyAdb, cLp);
        card.addView(row1);

        // Row 2: Wireless ADB Pairing + Re-probe All + Write Settings shortcut
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = HyperUiKit.dp(this, 8);
        row2.setLayoutParams(r2Lp);

        TextView btnWireless = HyperUiKit.createActionButton(
                this, palette, "无线 ADB 配对", palette.textPrimary, palette.subTile, 0,
                v -> showWirelessAdbPairingDialog());
        row2.addView(btnWireless, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnProbe = HyperUiKit.createActionButton(
                this, palette, "重新探测全部", palette.textPrimary, palette.subTile, 0,
                v -> probeAllAsync());
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pLp.leftMargin = HyperUiKit.dp(this, 8);
        row2.addView(btnProbe, pLp);
        card.addView(row2);

        // Row 3: Quick permission helpers (WRITE_SETTINGS + Shizuku)
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r3Lp.topMargin = HyperUiKit.dp(this, 8);
        row3.setLayoutParams(r3Lp);

        TextView btnWriteSettings = HyperUiKit.createActionButton(
                this, palette, "修改系统设置权限", palette.textSecondary, palette.chipInactive, 0,
                v -> openWriteSettingsPage());
        row3.addView(btnWriteSettings, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnShizuku = HyperUiKit.createActionButton(
                this, palette, "请求 Shizuku 授权", palette.textSecondary, palette.chipInactive, 0,
                v -> requestShizukuAuth());
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sLp.leftMargin = HyperUiKit.dp(this, 8);
        row3.addView(btnShizuku, sLp);
        card.addView(row3);

        contentContainer.addView(card, HyperUiKit.cardMargin(this, 4, 14));
    }

    private void renderBackendCards() {
        if (backendsListContainer == null) return;
        backendsListContainer.removeAllViews();

        BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
        List<BackendReport> reports = bm.getReports();
        int operationalCount = 0;
        for (BackendReport r : reports) {
            if (r.isOperational()) operationalCount++;
        }
        if (tvActiveCountPill != null) {
            HyperUiKit.styleStatusPill(
                    this,
                    tvActiveCountPill,
                    operationalCount + "/" + reports.size() + " 就绪",
                    operationalCount > 1 ? palette.green : palette.accent,
                    operationalCount > 1 ? palette.greenSoft : palette.accentSoft);
        }

        for (int i = 0; i < reports.size(); i++) {
            final int index = i;
            final BackendReport r = reports.get(i);
            backendsListContainer.addView(
                    buildSingleBackendCard(r, index, reports),
                    HyperUiKit.cardMargin(this, 0, 12));
        }
    }

    private LinearLayout buildSingleBackendCard(
            BackendReport report, int index, List<BackendReport> orderedReports) {
        LinearLayout card = HyperUiKit.createHyperCard(this, palette);
        card.setPadding(HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14),
                HyperUiKit.dp(this, 16), HyperUiKit.dp(this, 14));

        // Top row: Name + Priority + State Pill + Switch
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);

        String titleText = PlatformRuntime.shortBackendName(report.getId())
                + (report.getId() == BackendId.ROOT ? " [默认关闭]" : "");
        TextView tvName = new TextView(this);
        tvName.setText(titleText);
        tvName.setTextSize(15.5f);
        tvName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvName.setTextColor(palette.textPrimary);
        titleWrap.addView(tvName);

        TextView tvSub = new TextView(this);
        tvSub.setText("优先级 #" + report.getPriority() + " · " + report.getDisplayName()
                + (report.isRequiresPersistentService() ? " · 需常驻服务" : " · 无需常驻"));
        tvSub.setTextSize(11.5f);
        tvSub.setTextColor(palette.textSecondary);
        titleWrap.addView(tvSub);

        top.addView(titleWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        HyperSwitch sw = new HyperSwitch(this);
        sw.setTheme(palette.darkMode, report.getId() == BackendId.ROOT ? palette.red : palette.accent);
        sw.setChecked(report.isUserEnabled(), false);
        sw.setOnCheckedChangeListener((view, checked) -> handleBackendToggle(report.getId(), checked, sw));
        top.addView(sw);
        card.addView(top);

        // State pill + Priority up/down controls
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = HyperUiKit.dp(this, 10);
        mid.setLayoutParams(mLp);

        TextView pill = createStatePill(report.getState());
        mid.addView(pill);

        LinearLayout spacer = new LinearLayout(this);
        mid.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView btnUp = HyperUiKit.createChip(this, palette, "上移 ↑", false, v -> {
            if (index > 0) {
                swapPriorityOrder(orderedReports, index, index - 1);
            }
        });
        btnUp.setAlpha(index > 0 ? 1f : 0.4f);
        mid.addView(btnUp);

        TextView btnDown = HyperUiKit.createChip(this, palette, "下移 ↓", false, v -> {
            if (index + 1 < orderedReports.size()) {
                swapPriorityOrder(orderedReports, index, index + 1);
            }
        });
        btnDown.setAlpha(index + 1 < orderedReports.size() ? 1f : 0.4f);
        LinearLayout.LayoutParams dnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dnLp.leftMargin = HyperUiKit.dp(this, 6);
        mid.addView(btnDown, dnLp);
        card.addView(mid);

        // Capabilities summary
        StringBuilder capSb = new StringBuilder("能力集合：");
        if (report.getCapabilities().isEmpty()) {
            capSb.append("无");
        } else {
            int k = 0;
            for (BackendCapability cap : report.getCapabilities()) {
                if (k++ > 0) capSb.append(" · ");
                capSb.append(cap.name());
            }
        }
        TextView tvCaps = new TextView(this);
        tvCaps.setText(capSb.toString());
        tvCaps.setTextSize(11.5f);
        tvCaps.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvCaps.setTextColor(palette.accent);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = HyperUiKit.dp(this, 8);
        card.addView(tvCaps, capLp);

        // Purpose disclosure
        TextView tvPurpose = new TextView(this);
        tvPurpose.setText("用途披露：" + report.getPurposeDisclosure());
        tvPurpose.setTextSize(12);
        tvPurpose.setLineSpacing(HyperUiKit.dpf(this, 2), 1f);
        tvPurpose.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.topMargin = HyperUiKit.dp(this, 6);
        card.addView(tvPurpose, pLp);

        if (report.getLastError() != null && !report.getLastError().trim().isEmpty()) {
            TextView tvErr = new TextView(this);
            tvErr.setText("最近探测信息：" + report.getLastError());
            tvErr.setTextSize(11.5f);
            tvErr.setTextColor(palette.amberText);
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            eLp.topMargin = HyperUiKit.dp(this, 4);
            card.addView(tvErr, eLp);
        }

        return card;
    }

    private TextView createStatePill(BackendState state) {
        int textColor;
        int bgColor;
        String label;
        switch (state) {
            case CONNECTED -> {
                label = "已连接 (CONNECTED)";
                textColor = palette.green;
                bgColor = palette.greenSoft;
            }
            case AVAILABLE -> {
                label = "可用 (AVAILABLE)";
                textColor = palette.accent;
                bgColor = palette.accentSoft;
            }
            case PERMISSION_DENIED -> {
                label = "未授权 (DENIED)";
                textColor = palette.amberText;
                bgColor = palette.amberBg;
            }
            case DISABLED_BY_USER -> {
                label = "用户已禁用";
                textColor = palette.textSecondary;
                bgColor = palette.pillInactive;
            }
            case DISCONNECTED -> {
                label = "未连接";
                textColor = palette.textSecondary;
                bgColor = palette.pillInactive;
            }
            case ERROR -> {
                label = "异常 (ERROR)";
                textColor = palette.red;
                bgColor = palette.redSoft;
            }
            default -> {
                label = state.name();
                textColor = palette.textSecondary;
                bgColor = palette.pillInactive;
            }
        }
        return HyperUiKit.createStatusPill(this, label, textColor, bgColor);
    }

    private void handleBackendToggle(BackendId id, boolean enabled, HyperSwitch sw) {
        BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
        if (id == BackendId.ROOT && enabled) {
            // Mandatory explicit high-risk opt-in dialog for RootBackend!
            new AlertDialog.Builder(this)
                    .setTitle("高风险权限警告：开启 Root (su) 后端")
                    .setMessage("Root 后端拥有 UID 0 最高系统权限，默认严格关闭且不主动探测 su。\n\n"
                            + "仅建议在无 Shizuku / 无线 ADB 且熟悉回滚机制的高级用户场景下手动开启。"
                            + "开启后 SmoothNya 将允许通过 su 执行已验证的显示参数控制与一次性授权。\n\n"
                            + "确认显式同意开启 Root 后端吗？")
                    .setPositiveButton("已知晓高风险，启用 Root", (d, w) -> {
                        bm.setRootOptIn(true);
                        probeAllAsync();
                    })
                    .setNegativeButton("取消（保持关闭）", (d, w) -> {
                        sw.setOnCheckedChangeListener(null);
                        sw.setChecked(false, true);
                        renderBackendCards();
                    })
                    .setOnCancelListener(d -> {
                        sw.setOnCheckedChangeListener(null);
                        sw.setChecked(false, true);
                        renderBackendCards();
                    })
                    .show();
            return;
        }
        if (id == BackendId.ROOT) {
            bm.setRootOptIn(false);
        } else {
            bm.setBackendEnabled(id, enabled);
        }
        probeAllAsync();
    }

    private void swapPriorityOrder(List<BackendReport> current, int a, int b) {
        List<BackendId> order = new ArrayList<>(current.size());
        for (BackendReport r : current) {
            order.add(r.getId());
        }
        BackendId tmp = order.get(a);
        order.set(a, order.get(b));
        order.set(b, tmp);
        PlatformRuntime.getInstance(this).getBackendManager().setPriorityOrder(order);
        renderBackendCards();
    }

    private void probeAllAsync() {
        bgExec.execute(() -> {
            PlatformRuntime rt = PlatformRuntime.getInstance(this);
            rt.getBackendManager().probeAll(this);
            rt.refreshProbedMetadata(this);
            mainHandler.post(this::renderBackendCards);
        });
    }

    private void runOneShotSecureGrant() {
        Toast.makeText(this, "正在通过已授权特权后端尝试一次性授予 WRITE_SECURE_SETTINGS...", Toast.LENGTH_SHORT).show();
        bgExec.execute(() -> {
            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
            ExecResult res = bm.grantWriteSecureSettingsViaPrivilegedBackend(this, getPackageName());
            bm.probeAll(this);
            mainHandler.post(() -> {
                String msg = res.isOk()
                        ? ("授权成功并已验证生效：" + res.getStdout())
                        : ("未能自动授权：" + res.getError());
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                renderBackendCards();
            });
        });
    }

    private void copyAdbGrantCommand() {
        try {
            String cmd = SecureSettingsBackend.getAdbGrantCommand(getPackageName());
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SmoothNya ADB Grant", cmd));
                Toast.makeText(this, "已复制：" + cmd, Toast.LENGTH_LONG).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "复制失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showWirelessAdbPairingDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(HyperUiKit.dp(this, 20), HyperUiKit.dp(this, 12),
                HyperUiKit.dp(this, 20), HyperUiKit.dp(this, 4));

        TextView tvHint = new TextView(this);
        tvHint.setText("请在系统「开发者选项 → 无线调试 → 使用配对码配对设备」中查看本机 IP:端口 与 6 位配对码（Android 11+）。");
        tvHint.setTextSize(12.5f);
        form.addView(tvHint);

        EditText etHostPort = new EditText(this);
        etHostPort.setHint("主机:配对端口（例如 127.0.0.1:37215）");
        etHostPort.setText("127.0.0.1:");
        etHostPort.setSingleLine(true);
        form.addView(etHostPort);

        EditText etCode = new EditText(this);
        etCode.setHint("6 位数字配对码（例如 123456）");
        etCode.setInputType(InputType.TYPE_CLASS_NUMBER);
        etCode.setSingleLine(true);
        form.addView(etCode);

        new AlertDialog.Builder(this)
                .setTitle("无线 ADB 显式配对 (TLSv1.3 / SPAKE2)")
                .setView(form)
                .setPositiveButton("开始配对", (d, w) -> {
                    String hp = etHostPort.getText().toString().trim();
                    String code = etCode.getText().toString().trim();
                    executeWirelessAdbPair(hp, code);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void executeWirelessAdbPair(String hostPort, String pairingCode) {
        String host = "127.0.0.1";
        int port;
        try {
            int colon = hostPort.lastIndexOf(':');
            if (colon <= 0 || colon >= hostPort.length() - 1) {
                throw new IllegalArgumentException("请按 host:port 格式填写，例如 127.0.0.1:37215");
            }
            host = hostPort.substring(0, colon).trim();
            port = Integer.parseInt(hostPort.substring(colon + 1).trim());
        } catch (Exception e) {
            Toast.makeText(this, "地址格式无效：" + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        final String finalHost = host;
        final int finalPort = port;
        bgExec.execute(() -> {
            PermissionBackend b = PlatformRuntime.getInstance(this)
                    .getBackendManager()
                    .getBackend(BackendId.WIRELESS_ADB);
            if (!(b instanceof WirelessAdbBackend wireless)) {
                mainHandler.post(() -> Toast.makeText(this, "无线 ADB 后端未注册", Toast.LENGTH_SHORT).show());
                return;
            }
            try {
                WirelessAdbBackend.PairingConfig cfg = new WirelessAdbBackend.PairingConfig(
                        finalHost, finalPort, pairingCode, "smoothnya@local", 8000L, Build.VERSION.SDK_INT);
                ExecResult res = wireless.pairExplicitly(cfg);
                mainHandler.post(() -> {
                    Toast.makeText(this,
                            res.isOk() ? "无线 ADB 配对成功：" + res.getStdout() : "配对未完成：" + res.getError(),
                            Toast.LENGTH_LONG).show();
                    renderBackendCards();
                });
            } catch (IllegalArgumentException e) {
                mainHandler.post(() -> Toast.makeText(this, "配对参数错误：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void openWriteSettingsPage() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "请前往系统设置 → 应用管理授予修改系统设置权限", Toast.LENGTH_LONG).show();
        }
    }

    private void requestShizukuAuth() {
        if (ShizukuBridge.isPermissionGranted()) {
            Toast.makeText(this, "Shizuku 已授权并连接", Toast.LENGTH_SHORT).show();
            probeAllAsync();
        } else if (ShizukuBridge.isBinderAlive()) {
            ShizukuBridge.requestPermission(2101);
        } else {
            Toast.makeText(this, "未检测到运行中的 Shizuku 服务", Toast.LENGTH_LONG).show();
        }
    }
}
