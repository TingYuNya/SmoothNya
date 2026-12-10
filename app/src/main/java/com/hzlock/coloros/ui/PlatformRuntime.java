package com.hzlock.coloros.ui;

import android.content.Context;
import android.content.Intent;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;

import com.hzlock.coloros.DeviceProfile;
import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.RefreshController;
import com.hzlock.coloros.ShizukuBridge;
import com.hzlock.coloros.core.compatdb.CompatDatabase;
import com.hzlock.coloros.core.compatdb.CompatDbEntry;
import com.hzlock.coloros.core.compatdb.CompatDbSignatureVerifier;
import com.hzlock.coloros.core.display.DisplayDescriptor;
import com.hzlock.coloros.core.display.FoldPosture;
import com.hzlock.coloros.core.display.FoldableDisplayCoordinator;
import com.hzlock.coloros.core.engine.CapabilityEngine;
import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.engine.FallbackEngine;
import com.hzlock.coloros.core.engine.VerificationEngine;
import com.hzlock.coloros.core.framegen.FrameGenConfig;
import com.hzlock.coloros.core.framegen.FrameGenState;
import com.hzlock.coloros.core.framegen.FrameGenTelemetry;
import com.hzlock.coloros.core.framegen.FrameGenerationEngine;
import com.hzlock.coloros.core.framegen.FrameSynthesisBackend;
import com.hzlock.coloros.core.framegen.PyramidalOpticalFlowSynthesizer;
import com.hzlock.coloros.core.governor.FrameTimeWindow;
import com.hzlock.coloros.core.governor.GovernorDecision;
import com.hzlock.coloros.core.governor.GovernorPolicy;
import com.hzlock.coloros.core.governor.GovernorTier;
import com.hzlock.coloros.core.governor.PerformanceGovernor;
import com.hzlock.coloros.core.governor.TelemetrySnapshot;
import com.hzlock.coloros.core.governor.ThermalAndSysfsReader;
import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.BackendReport;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.permission.SettingNamespace;
import com.hzlock.coloros.core.permission.ShizukuHostAdapter;
import com.hzlock.coloros.core.recovery.FileSnapshotStore;
import com.hzlock.coloros.core.recovery.RecoveryManager;
import com.hzlock.coloros.core.recovery.RecoveryReport;
import com.hzlock.coloros.core.recovery.RecoveryTrigger;
import com.hzlock.coloros.core.recovery.SnapshotManager;
import com.hzlock.coloros.core.recovery.SnapshotStore;
import com.hzlock.coloros.core.recovery.SnapshotValue;
import com.hzlock.coloros.core.recovery.StateAccess;
import com.hzlock.coloros.core.refresh.RefreshRateEngine;
import com.hzlock.coloros.core.resolution.ResolutionEngine;
import com.hzlock.coloros.core.superres.FrameCaptureSource;
import com.hzlock.coloros.core.superres.GpuProcessingBackend;
import com.hzlock.coloros.core.superres.MediaProjectionCaptureController;
import com.hzlock.coloros.core.superres.PresentationSink;
import com.hzlock.coloros.core.superres.SrAlgorithm;
import com.hzlock.coloros.core.superres.SrConfig;
import com.hzlock.coloros.core.superres.SrExecutionPath;
import com.hzlock.coloros.core.superres.SrPresentationMode;
import com.hzlock.coloros.core.superres.SrQualityPreset;
import com.hzlock.coloros.core.superres.SrState;
import com.hzlock.coloros.core.superres.SrTelemetry;
import com.hzlock.coloros.core.superres.SuperResolutionEngine;
import com.hzlock.coloros.core.vendor.DeviceIdentity;
import com.hzlock.coloros.core.vendor.LegacyOplusHostBridge;
import com.hzlock.coloros.core.vendor.VendorRegistry;
import com.hzlock.coloros.nativegfx.GpuCapabilities;
import com.hzlock.coloros.nativegfx.NativeFrameGenBridge;
import com.hzlock.coloros.nativegfx.NativeGfxBridge;
import com.hzlock.coloros.nativegfx.NativeNeuralSrBridge;
import com.hzlock.coloros.nativegfx.NativeSrConfig;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Thread-safe application singleton initializing and wiring every SmoothNya v2.0.0 platform
 * subsystem while preserving 100% of v1.4.4 {@link RefreshController} and {@link DeviceProfile}
 * compatibility.
 *
 * <p>Truthfulness guarantee: always tracks BOTH the user's requested {@link EnhancementPreset} AND
 * the real effective backend, algorithm, SR execution path, FrameGen state, and governor tier via
 * {@link #getEffectiveRuntimeState()}.
 */
public final class PlatformRuntime {

    public static final String SNAPSHOT_FILE_NAME = "smoothnya_snapshots.json";
    private static final int MAX_TRACE_ENTRIES = 80;

    /**
     * User-facing high-level enhancement presets mapped honestly onto real underlying engines.
     */
    public enum EnhancementPreset {
        AUTO_ENHANCE(
                "自动增强",
                "自动",
                "最低权限开箱即用：自动探测设备能力并按安全策略选择最优已授权通道，不静默提权",
                SrAlgorithm.AMD_FSR1,
                SrQualityPreset.QUALITY,
                0.55f,
                false,
                false),
        REFRESH_ONLY(
                "刷新率模式",
                "刷新率",
                "仅聚焦刷新率锁定与防掉帧，关闭超分辨率与插帧以获得最低额外延迟",
                SrAlgorithm.NATIVE_BYPASS,
                SrQualityPreset.QUALITY,
                0.0f,
                false,
                false),
        SUPER_RES(
                "超分辨率模式",
                "超分",
                "优先启用免 Root 实时空间超分（FSR 1.0 EASU+RCAS / CAS / Anime4K），支持自动降级保护",
                SrAlgorithm.AMD_FSR1,
                SrQualityPreset.QUALITY,
                0.65f,
                true,
                false),
        FRAME_GEN(
                "插帧模式",
                "插帧",
                "实验性光流插帧（默认关闭，需手动确认）：独立故障隔离，过热/高延迟/抖动自动熔断",
                SrAlgorithm.AMD_CAS,
                SrQualityPreset.BALANCED,
                0.45f,
                false,
                true),
        PERFORMANCE(
                "性能优先",
                "性能",
                "高刷优先 + 轻量 AMD CAS 锐化/缩放与较低分辨率渲染预算，兼顾稳定帧时间",
                SrAlgorithm.AMD_CAS,
                SrQualityPreset.PERFORMANCE,
                0.50f,
                true,
                false),
        BALANCED(
                "均衡模式",
                "均衡",
                "温控友好刷新率 + FSR 1.0 均衡档位（59% 缩放），温升时平滑阶梯降级",
                SrAlgorithm.AMD_FSR1,
                SrQualityPreset.BALANCED,
                0.55f,
                true,
                false),
        QUALITY(
                "画质优先",
                "画质",
                "高刷锁定 + FSR 1.0 Ultra Quality（77% 缩放）或 Anime4K 空间增强，优先画质清晰度",
                SrAlgorithm.AMD_FSR1,
                SrQualityPreset.ULTRA_QUALITY,
                0.70f,
                true,
                false);

        public final String displayName;
        public final String shortLabel;
        public final String description;
        public final SrAlgorithm recommendedSrAlgorithm;
        public final SrQualityPreset recommendedSrPreset;
        public final float recommendedSharpness;
        public final boolean prefersSuperResolution;
        public final boolean prefersExperimentalFrameGen;

        EnhancementPreset(
                String displayName,
                String shortLabel,
                String description,
                SrAlgorithm recommendedSrAlgorithm,
                SrQualityPreset recommendedSrPreset,
                float recommendedSharpness,
                boolean prefersSuperResolution,
                boolean prefersExperimentalFrameGen) {
            this.displayName = displayName;
            this.shortLabel = shortLabel;
            this.description = description;
            this.recommendedSrAlgorithm = recommendedSrAlgorithm;
            this.recommendedSrPreset = recommendedSrPreset;
            this.recommendedSharpness = recommendedSharpness;
            this.prefersSuperResolution = prefersSuperResolution;
            this.prefersExperimentalFrameGen = prefersExperimentalFrameGen;
        }
    }

    /**
     * Immutable truthful summary separating requested mode from real active runtime state.
     */
    public static final class EffectiveRuntimeState {
        public final EnhancementPreset requestedPreset;
        public final BackendId activeBackendId;
        public final String activeBackendLabel;
        public final String activeRefreshPath;
        public final SrState srState;
        public final SrExecutionPath activeSrPath;
        public final SrAlgorithm activeSrAlgorithm;
        public final String activeSrGpuBackend;
        public final FrameGenState frameGenState;
        public final GovernorTier governorTier;
        public final String governorReason;
        public final boolean downgraded;
        public final String conciseBannerText;

        public EffectiveRuntimeState(
                EnhancementPreset requestedPreset,
                BackendId activeBackendId,
                String activeBackendLabel,
                String activeRefreshPath,
                SrState srState,
                SrExecutionPath activeSrPath,
                SrAlgorithm activeSrAlgorithm,
                String activeSrGpuBackend,
                FrameGenState frameGenState,
                GovernorTier governorTier,
                String governorReason,
                boolean downgraded,
                String conciseBannerText) {
            this.requestedPreset = requestedPreset;
            this.activeBackendId = activeBackendId;
            this.activeBackendLabel = activeBackendLabel;
            this.activeRefreshPath = activeRefreshPath;
            this.srState = srState;
            this.activeSrPath = activeSrPath;
            this.activeSrAlgorithm = activeSrAlgorithm;
            this.activeSrGpuBackend = activeSrGpuBackend;
            this.frameGenState = frameGenState;
            this.governorTier = governorTier;
            this.governorReason = governorReason;
            this.downgraded = downgraded;
            this.conciseBannerText = conciseBannerText;
        }
    }

    /**
     * Structured result returned by {@link #restoreAllDefaults(Context)} and
     * {@link #emergencyStop(Context)}.
     */
    public static final class SafetyActionReport {
        public final boolean emergencyStop;
        public final boolean ok;
        public final RecoveryReport recoveryReport;
        public final String summary;

        public SafetyActionReport(
                boolean emergencyStop,
                boolean ok,
                RecoveryReport recoveryReport,
                String summary) {
            this.emergencyStop = emergencyStop;
            this.ok = ok;
            this.recoveryReport = recoveryReport;
            this.summary = summary;
        }
    }

    public interface RuntimeStateListener {
        void onRuntimeStateChanged(EffectiveRuntimeState state);
    }

    private static volatile PlatformRuntime sInstance;
    private static final Object INSTANCE_LOCK = new Object();

    private final Context appContext;
    private final boolean androidRuntime;
    private final BackendManager backendManager;
    private final VendorRegistry vendorRegistry;
    private final SnapshotManager snapshotManager;
    private final RecoveryManager recoveryManager;
    private final CompatDatabase compatDatabase;
    private final CompatDbSignatureVerifier signatureVerifier;
    private final CapabilityEngine capabilityEngine;
    private final VerificationEngine verificationEngine;
    private final FallbackEngine fallbackEngine;
    private final RefreshRateEngine refreshRateEngine;
    private final ResolutionEngine resolutionEngine;
    private final FoldableDisplayCoordinator foldableCoordinator;
    private final SuperResolutionEngine superResolutionEngine;
    private final FrameGenerationEngine frameGenerationEngine;
    private final PerformanceGovernor performanceGovernor;
    private final ThermalAndSysfsReader thermalReader;
    private final FrameTimeWindow frameTimeWindow;
    private final ScheduledExecutorService countdownExecutor;
    private final MediaProjectionCaptureController mediaProjectionController;
    private final HandlerThread captureThread;
    private final Handler captureHandler;

    private final Object stateLock = new Object();
    private final Deque<String> traceLog = new ArrayDeque<>(MAX_TRACE_ENTRIES);
    private final CopyOnWriteArrayList<RuntimeStateListener> stateListeners = new CopyOnWriteArrayList<>();

    private volatile EnhancementPreset requestedPreset = EnhancementPreset.AUTO_ENHANCE;
    private volatile SrConfig desiredSrConfig;
    private volatile GpuCapabilities cachedGpuCapabilities;
    private volatile DeviceCapabilities cachedDeviceCapabilities;
    private volatile DeviceIdentity cachedDeviceIdentity;
    private volatile VendorRegistry.VendorResolution cachedVendorResolution;
    private volatile CompatDatabase.MatchResult cachedCompatMatch;
    private volatile Intent pendingConsentIntent;
    private volatile String lastBenchmarkSummary = "尚未运行本地基准测试";
    private volatile boolean compatDbLoadedFromAsset = false;

    public static PlatformRuntime getInstance(Context context) {
        PlatformRuntime existing = sInstance;
        if (existing != null) {
            return existing;
        }
        synchronized (INSTANCE_LOCK) {
            if (sInstance == null) {
                Context appCtx = Objects.requireNonNull(context, "context").getApplicationContext();
                sInstance = new PlatformRuntime(appCtx);
            }
            return sInstance;
        }
    }

    /**
     * Test factory allowing deterministic pure-JVM integration tests without Android Context statics.
     */
    public static PlatformRuntime createForTest(
            BackendManager backendManager,
            VendorRegistry vendorRegistry,
            SnapshotStore snapshotStore,
            StateAccess.StateReader stateReader,
            StateAccess.StateWriter stateWriter,
            CompatDatabase compatDatabase,
            CapabilityEngine capabilityEngine,
            RefreshRateEngine.LiveDisplayMetricsReader metricsReader,
            SuperResolutionEngine superResolutionEngine,
            FrameGenerationEngine frameGenerationEngine,
            PerformanceGovernor performanceGovernor) throws IOException {
        return new PlatformRuntime(
                backendManager,
                vendorRegistry,
                snapshotStore,
                stateReader,
                stateWriter,
                compatDatabase,
                capabilityEngine,
                metricsReader,
                superResolutionEngine,
                frameGenerationEngine,
                performanceGovernor);
    }

    private PlatformRuntime(Context appContext) {
        this.appContext = appContext;
        this.androidRuntime = true;
        this.signatureVerifier = new CompatDbSignatureVerifier();
        this.countdownExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "smoothnya-wm-countdown");
            t.setDaemon(true);
            return t;
        });

        // 1. BackendManager wired with ShizukuHostAdapter -> existing ShizukuBridge
        this.backendManager = new BackendManager(new AppShizukuHostAdapter());
        // Restore user's explicit persistent Root opt-in if previously authorized (strictly OFF by default)
        if (Prefs.isRootAuthEnabled(appContext)) {
            this.backendManager.setRootOptIn(true);
        }
        this.backendManager.addHealthListener((id, prev, next, reason) ->
                appendTrace("Backend " + id + ": " + prev + " -> " + next
                        + (reason != null && !reason.isEmpty() ? " (" + reason + ")" : "")));
        try {
            this.backendManager.probeAll(appContext);
        } catch (Throwable t) {
            appendTrace("Initial backend probe warning: " + t.getMessage());
        }

        // 2. VendorRegistry wired with LegacyOplusHostBridge -> untouched RefreshController & DeviceProfile
        this.vendorRegistry = new VendorRegistry(new AppLegacyOplusHostBridge(appContext));

        // 3. SnapshotManager (FileSnapshotStore in getFilesDir()/smoothnya_snapshots.json) + RecoveryManager
        StateAccess.StateReader reader = new BackendStateReader(appContext, backendManager);
        StateAccess.StateWriter writer = new BackendStateWriter(appContext, backendManager);
        File snapFile = new File(appContext.getFilesDir(), SNAPSHOT_FILE_NAME);
        SnapshotManager sm;
        try {
            sm = new SnapshotManager(new FileSnapshotStore(snapFile), reader);
        } catch (IOException e) {
            appendTrace("Snapshot file reload failed, using memory fallback: " + e.getMessage());
            sm = createInMemoryFallbackSnapshotManager(reader);
        }
        this.snapshotManager = sm;
        this.recoveryManager = new RecoveryManager(
                this.snapshotManager,
                reader,
                writer,
                (level, tag, message) -> appendTrace("[" + level + "/" + tag + "] " + message));

        // 4. CompatDatabase loaded from core/src/main/assets/compat_db_v1.json
        CompatDatabase loadedDb;
        try {
            loadedDb = CompatDatabase.fromAsset(appContext.getAssets(), CompatDatabase.DEFAULT_ASSET_NAME);
            this.compatDbLoadedFromAsset = true;
        } catch (Throwable t) {
            appendTrace("CompatDatabase asset load fallback: " + t.getMessage());
            loadedDb = new CompatDatabase();
            this.compatDbLoadedFromAsset = false;
        }
        this.compatDatabase = loadedDb;

        // 5. CapabilityEngine, VerificationEngine, FallbackEngine
        this.capabilityEngine = new CapabilityEngine(appContext);
        this.verificationEngine = new VerificationEngine();
        this.fallbackEngine = new FallbackEngine(
                this.snapshotManager,
                this.recoveryManager,
                this.verificationEngine,
                FallbackEngine.Policy.defaults(),
                System::currentTimeMillis,
                FallbackEngine.THREAD_SLEEPER,
                FallbackEngine.DEFAULT_MONITOR);

        // 6. RefreshRateEngine & ResolutionEngine & FoldableDisplayCoordinator
        this.refreshRateEngine = new RefreshRateEngine(
                this.vendorRegistry,
                this.backendManager,
                this.fallbackEngine,
                this.snapshotManager,
                this.recoveryManager,
                reader,
                writer,
                new RefreshRateEngine.AndroidDisplayMetricsReader(appContext),
                System::currentTimeMillis,
                appContext);

        this.resolutionEngine = new ResolutionEngine(
                this.backendManager,
                this.snapshotManager,
                this.recoveryManager,
                System::currentTimeMillis,
                this.countdownExecutor);
        syncDisplayBaselineAndFoldableState(appContext);

        this.foldableCoordinator = new FoldableDisplayCoordinator();
        syncFoldableCoordinatorFromContext(appContext);

        // 7. Capture thread + MediaProjectionCaptureController + SuperResolutionEngine
        this.captureThread = new HandlerThread("smoothnya-sr-capture");
        this.captureThread.start();
        this.captureHandler = new Handler(this.captureThread.getLooper());

        MediaProjectionManager mpm = null;
        try {
            mpm = (MediaProjectionManager) appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        } catch (Throwable ignored) {}
        this.mediaProjectionController = (mpm != null)
                ? new MediaProjectionCaptureController(mpm, this.captureHandler)
                : null;

        String cacheDir = appContext.getCacheDir() != null ? appContext.getCacheDir().getAbsolutePath() : "";
        this.desiredSrConfig = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .preset(SrQualityPreset.QUALITY)
                .sharpness(0.55f)
                .outputSize(1920, 1080)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .autoPerformanceAdjust(true)
                .enableNeuralBenchmarkGate(true)
                .build();

        this.superResolutionEngine = SuperResolutionEngine.builder()
                .captureSource(createInterceptingCaptureSource())
                .presentationSink(new SafeNoOpPresentationSink(appContext))
                .vulkanBackend(new NativeSpatialGpuBackend(
                        GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                        NativeSrConfig.BackendPreference.FORCE_VULKAN,
                        cacheDir))
                .glesBackend(new NativeSpatialGpuBackend(
                        GpuProcessingBackend.BackendType.OPENGLES,
                        NativeSrConfig.BackendPreference.FORCE_GLES,
                        cacheDir))
                .neuralBackend(new NativeNeuralGpuBackend())
                .stateListener((prev, next, telemetry) -> {
                    appendTrace("SR " + prev + " -> " + next + " (" + telemetry.getActivePath()
                            + "/" + telemetry.getActiveAlgorithm() + ": " + telemetry.getLastStatusReason() + ")");
                    notifyStateChanged();
                })
                .build();

        // 8. Isolated Experimental FrameGenerationEngine (strictly OFF by default!)
        float initHz = 60f;
        try {
            Display def = DeviceProfile.getDefaultDisplaySafe(appContext);
            if (def != null && def.getMode() != null) {
                initHz = def.getMode().getRefreshRate();
            }
        } catch (Throwable ignored) {}

        this.frameGenerationEngine = FrameGenerationEngine.builder()
                .synthesisBackend(new NativeOrJvmOpticalFlowBackend())
                .initialDisplayHz(initHz)
                .stateListener((prev, curr, telemetry) -> {
                    appendTrace("FrameGen " + prev + " -> " + curr
                            + (telemetry.getLastDisableReason().isEmpty()
                                    ? ""
                                    : " (" + telemetry.getLastDisableReason() + ")"));
                    notifyStateChanged();
                })
                .build();

        // 9. PerformanceGovernor + ThermalAndSysfsReader + FrameTimeWindow
        this.performanceGovernor = new PerformanceGovernor(GovernorPolicy.defaults());
        this.thermalReader = new ThermalAndSysfsReader();
        this.frameTimeWindow = new FrameTimeWindow();
        this.performanceGovernor.addListener((decision, telemetry) -> {
            appendTrace("Governor " + decision.getPreviousTier() + " -> " + decision.getNewTier()
                    + " (" + decision.getReason() + ")");
            applyGovernorSafetyActions(decision);
            notifyStateChanged();
        });

        refreshProbedMetadata(appContext);
        appendTrace("PlatformRuntime v2.0.0 initialized (CompatDB entries=" + this.compatDatabase.size() + ")");
    }

    private PlatformRuntime(
            BackendManager backendManager,
            VendorRegistry vendorRegistry,
            SnapshotStore snapshotStore,
            StateAccess.StateReader stateReader,
            StateAccess.StateWriter stateWriter,
            CompatDatabase compatDatabase,
            CapabilityEngine capabilityEngine,
            RefreshRateEngine.LiveDisplayMetricsReader metricsReader,
            SuperResolutionEngine superResolutionEngine,
            FrameGenerationEngine frameGenerationEngine,
            PerformanceGovernor performanceGovernor) throws IOException {
        this.appContext = null;
        this.androidRuntime = false;
        this.signatureVerifier = new CompatDbSignatureVerifier();
        this.countdownExecutor = null;
        this.captureThread = null;
        this.captureHandler = null;
        this.mediaProjectionController = null;

        this.backendManager = Objects.requireNonNull(backendManager, "backendManager");
        this.vendorRegistry = Objects.requireNonNull(vendorRegistry, "vendorRegistry");
        StateAccess.StateReader safeReader = stateReader != null
                ? stateReader
                : (s, ns, k) -> StateAccess.LiveState.absent();
        StateAccess.StateWriter safeWriter = stateWriter != null
                ? stateWriter
                : new StateAccess.StateWriter() {
                    @Override
                    public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
                        return StateAccess.WriteResult.ok();
                    }

                    @Override
                    public StateAccess.WriteResult delete(String scope, String namespace, String key) {
                        return StateAccess.WriteResult.ok();
                    }
                };
        SnapshotStore safeStore = snapshotStore != null ? snapshotStore : new InMemorySnapshotStore();
        this.snapshotManager = new SnapshotManager(safeStore, safeReader);
        this.recoveryManager = new RecoveryManager(
                this.snapshotManager,
                safeReader,
                safeWriter,
                (level, tag, message) -> appendTrace("[" + level + "/" + tag + "] " + message));
        this.compatDatabase = compatDatabase != null ? compatDatabase : new CompatDatabase();
        this.compatDbLoadedFromAsset = this.compatDatabase.size() > 0;
        this.capabilityEngine = capabilityEngine;
        this.verificationEngine = new VerificationEngine();
        this.fallbackEngine = new FallbackEngine(
                this.snapshotManager,
                this.recoveryManager,
                this.verificationEngine,
                FallbackEngine.Policy.defaults(),
                System::currentTimeMillis,
                FallbackEngine.NOOP_SLEEPER,
                FallbackEngine.DEFAULT_MONITOR);
        RefreshRateEngine.LiveDisplayMetricsReader safeMetrics = metricsReader != null
                ? metricsReader
                : displayId -> 120f;
        this.refreshRateEngine = new RefreshRateEngine(
                this.vendorRegistry,
                this.backendManager,
                this.fallbackEngine,
                this.snapshotManager,
                this.recoveryManager,
                safeReader,
                safeWriter,
                safeMetrics,
                System::currentTimeMillis,
                null);
        this.resolutionEngine = new ResolutionEngine(
                this.backendManager,
                this.snapshotManager,
                this.recoveryManager,
                System::currentTimeMillis,
                null);
        this.foldableCoordinator = new FoldableDisplayCoordinator();
        this.desiredSrConfig = SrConfig.builder().build();
        this.superResolutionEngine = superResolutionEngine != null
                ? superResolutionEngine
                : SuperResolutionEngine.builder().build();
        this.frameGenerationEngine = frameGenerationEngine != null
                ? frameGenerationEngine
                : FrameGenerationEngine.builder().build();
        this.performanceGovernor = performanceGovernor != null
                ? performanceGovernor
                : new PerformanceGovernor(GovernorPolicy.defaults());
        this.thermalReader = new ThermalAndSysfsReader();
        this.frameTimeWindow = new FrameTimeWindow();
    }

    // -------------------------------------------------------------------------
    // Public Engine Accessors
    // -------------------------------------------------------------------------

    public BackendManager getBackendManager() {
        return backendManager;
    }

    public VendorRegistry getVendorRegistry() {
        return vendorRegistry;
    }

    public SnapshotManager getSnapshotManager() {
        return snapshotManager;
    }

    public RecoveryManager getRecoveryManager() {
        return recoveryManager;
    }

    public CompatDatabase getCompatDatabase() {
        return compatDatabase;
    }

    public CompatDbSignatureVerifier getSignatureVerifier() {
        return signatureVerifier;
    }

    public CapabilityEngine getCapabilityEngine() {
        return capabilityEngine;
    }

    public FallbackEngine getFallbackEngine() {
        return fallbackEngine;
    }

    public RefreshRateEngine getRefreshRateEngine() {
        return refreshRateEngine;
    }

    public ResolutionEngine getResolutionEngine() {
        return resolutionEngine;
    }

    public FoldableDisplayCoordinator getFoldableCoordinator() {
        return foldableCoordinator;
    }

    public SuperResolutionEngine getSuperResolutionEngine() {
        return superResolutionEngine;
    }

    public FrameGenerationEngine getFrameGenerationEngine() {
        return frameGenerationEngine;
    }

    public PerformanceGovernor getPerformanceGovernor() {
        return performanceGovernor;
    }

    public ThermalAndSysfsReader getThermalReader() {
        return thermalReader;
    }

    public FrameTimeWindow getFrameTimeWindow() {
        return frameTimeWindow;
    }

    public MediaProjectionCaptureController getMediaProjectionController() {
        return mediaProjectionController;
    }

    public boolean isCompatDbLoadedFromAsset() {
        return compatDbLoadedFromAsset;
    }

    public void addStateListener(RuntimeStateListener listener) {
        if (listener != null) {
            stateListeners.addIfAbsent(listener);
        }
    }

    public void removeStateListener(RuntimeStateListener listener) {
        if (listener != null) {
            stateListeners.remove(listener);
        }
    }

    public EnhancementPreset getRequestedPreset() {
        return requestedPreset;
    }

    public SrConfig getDesiredSrConfig() {
        return desiredSrConfig;
    }

    public void updateDesiredSrConfig(SrConfig config) {
        if (config != null) {
            this.desiredSrConfig = config;
            notifyStateChanged();
        }
    }

    public String getLastBenchmarkSummary() {
        return lastBenchmarkSummary;
    }

    public void setLastBenchmarkSummary(String summary) {
        this.lastBenchmarkSummary = summary != null ? summary : "";
    }

    public Intent consumePendingConsentIntent() {
        Intent i = pendingConsentIntent;
        pendingConsentIntent = null;
        return i;
    }

    public List<String> getTraceLog() {
        synchronized (stateLock) {
            return Collections.unmodifiableList(new ArrayList<>(traceLog));
        }
    }

    public void appendTrace(String entry) {
        if (entry == null || entry.trim().isEmpty()) {
            return;
        }
        synchronized (stateLock) {
            while (traceLog.size() >= MAX_TRACE_ENTRIES) {
                traceLog.removeFirst();
            }
            traceLog.addLast(entry.trim());
        }
    }

    // -------------------------------------------------------------------------
    // Enhancement Preset & Truthful Effective State
    // -------------------------------------------------------------------------

    /**
     * Selects a high-level enhancement preset without silently escalating permissions or silently
     * enabling experimental Frame Generation. Always updates real underlying engines honestly.
     */
    public EffectiveRuntimeState applyEnhancementPreset(Context ctx, EnhancementPreset preset) {
        EnhancementPreset target = preset != null ? preset : EnhancementPreset.AUTO_ENHANCE;
        this.requestedPreset = target;
        appendTrace("Preset requested: " + target.name() + " (" + target.displayName + ")");

        // Map preset onto desired SR configuration without forcing MediaProjection consent silently
        SrConfig baseSr = desiredSrConfig != null ? desiredSrConfig : SrConfig.builder().build();
        this.desiredSrConfig = baseSr.toBuilder()
                .algorithm(target.recommendedSrAlgorithm)
                .preset(target.recommendedSrPreset)
                .sharpness(target.recommendedSharpness)
                .build();

        if (target == EnhancementPreset.REFRESH_ONLY) {
            if (!superResolutionEngine.getState().isStoppedOrError()) {
                superResolutionEngine.stop();
            }
            if (frameGenerationEngine.getState().isActiveSynthesisSession()) {
                frameGenerationEngine.stop();
            }
        } else if (!target.prefersExperimentalFrameGen
                && frameGenerationEngine.getState().isActiveSynthesisSession()) {
            // Keep experimental FrameGen disabled unless explicitly opted in
            frameGenerationEngine.stop();
        }

        if (ctx != null && androidRuntime) {
            try {
                // AUTO_ENHANCE works out-of-the-box with minimum permissions: probe passively only
                if (target == EnhancementPreset.AUTO_ENHANCE) {
                    backendManager.probeAll(ctx);
                } else if (target == EnhancementPreset.PERFORMANCE || target == EnhancementPreset.QUALITY) {
                    Prefs.setStrongLock(ctx, target == EnhancementPreset.PERFORMANCE);
                } else if (target == EnhancementPreset.BALANCED) {
                    Prefs.setStrongLock(ctx, false);
                }
            } catch (Throwable ignored) {}
        }

        EffectiveRuntimeState state = getEffectiveRuntimeState();
        notifyStateChanged();
        return state;
    }

    /**
     * Computes the strictly truthful runtime state exposing BOTH requested preset AND real active
     * backend, refresh path, SR algorithm/path, FrameGen state, and Governor tier.
     */
    public EffectiveRuntimeState getEffectiveRuntimeState() {
        BackendId bestBackend = BackendId.READ_ONLY;
        String bestBackendLabel = "只读模式";
        List<BackendReport> reports = backendManager.getReports();
        for (BackendReport r : reports) {
            if (r != null && r.isOperational() && r.getId() != BackendId.READ_ONLY) {
                bestBackend = r.getId();
                bestBackendLabel = shortBackendName(r.getId());
                break;
            }
        }

        String refreshPath = androidRuntime
                ? RefreshController.describeLockPath(RefreshController.getActiveLockPath())
                : "核心引擎就绪";

        SrTelemetry sr = superResolutionEngine.getTelemetry();
        FrameGenTelemetry fg = frameGenerationEngine.getTelemetry();
        GovernorTier tier = performanceGovernor.getCurrentTier();
        GovernorDecision latestDecision = performanceGovernor.getLatestDecision();
        String govReason = latestDecision != null ? latestDecision.getReason() : "steady";

        boolean downgraded = sr.getDowngradeCount() > 0
                || sr.getState() == SrState.DEGRADED
                || fg.getState().isAutoDisabled()
                || tier != GovernorTier.FULL_ENHANCED;

        String srLabel = (sr.getState().isActive() && sr.getActiveAlgorithm() != SrAlgorithm.NATIVE_BYPASS)
                ? sr.getActiveAlgorithm().getDisplayName()
                : "超分待机";
        String fgLabel = fg.getState().isActiveSynthesisSession()
                ? "插帧运行中"
                : (fg.getState().isAutoDisabled() ? "插帧已熔断" : "插帧关");

        String banner = "后端: " + bestBackendLabel
                + " · 算法: " + srLabel
                + " · " + fgLabel
                + " · 温控档: " + formatGovernorTierZh(tier);

        return new EffectiveRuntimeState(
                requestedPreset,
                bestBackend,
                bestBackendLabel,
                refreshPath,
                sr.getState(),
                sr.getActivePath(),
                sr.getActiveAlgorithm(),
                sr.getActiveBackend(),
                fg.getState(),
                tier,
                govReason,
                downgraded,
                banner);
    }

    // -------------------------------------------------------------------------
    // MediaProjection Consent & Pipeline Control
    // -------------------------------------------------------------------------

    public SrTelemetry startSuperResolution(SrConfig config) {
        if (config != null) {
            this.desiredSrConfig = config;
        }
        return superResolutionEngine.start(this.desiredSrConfig);
    }

    public void onMediaProjectionConsentGranted(
            int resultCode, Intent resultData, boolean fgsStarted) {
        if (mediaProjectionController == null) {
            appendTrace("MediaProjection controller unavailable");
            return;
        }
        boolean singleApp = Build.VERSION.SDK_INT >= 34;
        mediaProjectionController.onConsentResult(resultCode, resultData, fgsStarted, singleApp);
        notifyStateChanged();
    }

    public void stopCaptureAndEnhancementPipelines() {
        try {
            superResolutionEngine.stop();
        } catch (Throwable ignored) {}
        try {
            frameGenerationEngine.stop();
        } catch (Throwable ignored) {}
        appendTrace("Stopped SR & FrameGen pipelines");
        notifyStateChanged();
    }

    // -------------------------------------------------------------------------
    // One-Tap Restore Defaults & Emergency Stop Safety Operations
    // -------------------------------------------------------------------------

    /**
     * One-Tap Restore Default: restores {@link RecoveryManager} snapshots, resets ResolutionEngine
     * overrides, stops SR/FrameGen/FPS Overlay/Capture FGS, resets Governor, and restores legacy
     * {@link RefreshController} to Auto.
     */
    public SafetyActionReport restoreAllDefaults(Context ctx) {
        appendTrace("USER_ONE_TAP_RESTORE initiated");
        stopAllPipelinesAndServices(ctx);

        RecoveryReport report = recoveryManager.restoreAll(RecoveryTrigger.USER_ONE_TAP_RESTORE, false);
        try {
            resolutionEngine.restoreDisplayResolution(Display.DEFAULT_DISPLAY, RecoveryTrigger.USER_ONE_TAP_RESTORE);
        } catch (Throwable ignored) {}

        if (ctx != null && androidRuntime) {
            try {
                Prefs.setTargetRateId(ctx, Prefs.RATE_AUTO);
                RefreshController.apply(ctx, Prefs.RATE_AUTO, Prefs.isStrongLock(ctx), Prefs.isDisableAdfr(ctx));
            } catch (Throwable t) {
                appendTrace("Legacy RefreshController Auto restore note: " + t.getMessage());
            }
        }

        performanceGovernor.reset(System.currentTimeMillis());
        requestedPreset = EnhancementPreset.AUTO_ENHANCE;
        notifyStateChanged();

        String summary = "已一键恢复默认状态（恢复 " + report.getRestoredCount()
                + " 项，跳过 " + report.getSkippedCount()
                + " 项，失败 " + report.getFailedCount() + " 项）";
        appendTrace(summary);
        return new SafetyActionReport(false, report.isFullyClean(), report, summary);
    }

    /**
     * Immediate hard Emergency Stop: halts SR, FrameGen, Overlay, and Capture FGS, forces
     * {@link PerformanceGovernor} to {@link GovernorTier#NATIVE_BYPASS}, runs full
     * {@link RecoveryManager#emergencyStop(boolean)} rollback, and resets legacy RefreshController
     * to Auto.
     */
    public SafetyActionReport emergencyStop(Context ctx) {
        appendTrace("EMERGENCY_STOP triggered");
        stopAllPipelinesAndServices(ctx);

        performanceGovernor.forceNativeBypass("user_emergency_stop", System.currentTimeMillis());
        RecoveryReport report = recoveryManager.emergencyStop(true);
        try {
            resolutionEngine.restoreDisplayResolution(Display.DEFAULT_DISPLAY, RecoveryTrigger.EMERGENCY_STOP);
        } catch (Throwable ignored) {}

        if (ctx != null && androidRuntime) {
            try {
                RefreshController.cancelPendingVerification();
                Prefs.setTargetRateId(ctx, Prefs.RATE_AUTO);
                RefreshController.apply(ctx, Prefs.RATE_AUTO, false, false);
            } catch (Throwable t) {
                appendTrace("Emergency legacy Auto restore note: " + t.getMessage());
            }
        }

        requestedPreset = EnhancementPreset.REFRESH_ONLY;
        notifyStateChanged();

        String summary = "紧急停止已执行：已终止超分/插帧/悬浮窗并回滚 " + report.getRestoredCount()
                + " 项快照（失败 " + report.getFailedCount() + " 项）";
        appendTrace(summary);
        return new SafetyActionReport(true, report.isFullyClean(), report, summary);
    }

    private void stopAllPipelinesAndServices(Context ctx) {
        try {
            superResolutionEngine.stop();
        } catch (Throwable ignored) {}
        try {
            frameGenerationEngine.stop();
        } catch (Throwable ignored) {}
        if (ctx != null && androidRuntime) {
            try {
                FpsOverlayService.stop(ctx);
            } catch (Throwable ignored) {}
            try {
                MediaProjectionCaptureService.stopService(ctx);
            } catch (Throwable ignored) {}
        }
    }

    private void applyGovernorSafetyActions(GovernorDecision decision) {
        if (decision == null) return;
        if (decision.isForceNativeBypass()) {
            try {
                frameGenerationEngine.stop();
            } catch (Throwable ignored) {}
            try {
                if (!superResolutionEngine.getState().isStoppedOrError()) {
                    superResolutionEngine.stop();
                }
            } catch (Throwable ignored) {}
        } else if (decision.isPauseFrameGen()) {
            try {
                if (frameGenerationEngine.getState().isActiveSynthesisSession()) {
                    frameGenerationEngine.reportThermalStatus(FrameGenConfig.THERMAL_STATUS_SEVERE);
                }
            } catch (Throwable ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // Probing, Telemetry & Diagnostics
    // -------------------------------------------------------------------------

    public synchronized void refreshProbedMetadata(Context ctx) {
        List<String> operationalBackends = new ArrayList<>();
        for (BackendReport r : backendManager.getReports()) {
            if (r != null && r.isOperational()) {
                operationalBackends.add(r.getId().getWireKey());
            }
        }
        if (capabilityEngine != null) {
            this.cachedDeviceCapabilities = capabilityEngine.probe(operationalBackends);
        }
        this.cachedDeviceIdentity = buildDeviceIdentity(ctx, this.cachedDeviceCapabilities);
        this.cachedVendorResolution = vendorRegistry.resolve(this.cachedDeviceIdentity);
        if (this.cachedDeviceCapabilities != null) {
            this.cachedCompatMatch = compatDatabase.match(this.cachedDeviceCapabilities);
        } else {
            this.cachedCompatMatch = CompatDatabase.MatchResult.noMatch();
        }
        this.cachedGpuCapabilities = NativeGfxBridge.probeGpuCapabilities();
        if (ctx != null && androidRuntime) {
            syncDisplayBaselineAndFoldableState(ctx);
            syncFoldableCoordinatorFromContext(ctx);
        }
    }

    public GpuCapabilities getGpuCapabilities() {
        GpuCapabilities caps = cachedGpuCapabilities;
        if (caps == null) {
            caps = NativeGfxBridge.probeGpuCapabilities();
            cachedGpuCapabilities = caps;
        }
        return caps;
    }

    public DeviceCapabilities getDeviceCapabilities() {
        return cachedDeviceCapabilities;
    }

    public DeviceIdentity getDeviceIdentity() {
        return cachedDeviceIdentity;
    }

    public VendorRegistry.VendorResolution getVendorResolution() {
        return cachedVendorResolution;
    }

    public CompatDatabase.MatchResult getCompatMatch() {
        return cachedCompatMatch != null ? cachedCompatMatch : CompatDatabase.MatchResult.noMatch();
    }

    public boolean isEd25519ProviderAvailable() {
        try {
            KeyFactory.getInstance(CompatDbSignatureVerifier.ALGORITHM_ED25519);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Samples live hardware/OS telemetry via {@link ThermalAndSysfsReader} (preserving unreadable
     * metrics strictly as {@link TelemetrySnapshot#UNAVAILABLE} -> {@code "N/A"}) and evaluates
     * {@link PerformanceGovernor}.
     */
    public TelemetrySnapshot sampleTelemetryAndEvaluate(Context ctx) {
        SrTelemetry sr = superResolutionEngine.getTelemetry();
        FrameGenTelemetry fg = frameGenerationEngine.getTelemetry();

        float outputFps = TelemetrySnapshot.UNAVAILABLE;
        if (fg.getState().isActiveSynthesisSession() && fg.getPresentedFps() > 0.0) {
            outputFps = (float) fg.getPresentedFps();
        } else if (sr.getState().isActive() && sr.getPresentFps() > 0.0) {
            outputFps = (float) sr.getPresentFps();
        }

        float gpuProcessMs = (sr.getState().isActive() && sr.getProcessTimeMs() > 0.0)
                ? (float) sr.getProcessTimeMs()
                : TelemetrySnapshot.UNAVAILABLE;
        float presentLatMs = (fg.getState().isActiveSynthesisSession() && fg.getAddedLatencyMs() > 0.0)
                ? (float) fg.getAddedLatencyMs()
                : TelemetrySnapshot.UNAVAILABLE;

        TelemetrySnapshot snap = thermalReader.readSnapshot(
                ctx,
                frameTimeWindow,
                null,
                outputFps,
                gpuProcessMs,
                TelemetrySnapshot.UNAVAILABLE,
                presentLatMs,
                TelemetrySnapshot.INT_UNAVAILABLE,
                System.currentTimeMillis());

        performanceGovernor.evaluate(snap);
        if (TelemetrySnapshot.isAvailable(snap.getAndroidThermalStatus())) {
            frameGenerationEngine.reportThermalStatus(snap.getAndroidThermalStatus());
        }
        return snap;
    }

    /**
     * Builds a comprehensive zero-PII diagnostic report combining legacy v1.4.4
     * {@link RefreshController#buildDiagnosticReport(Context, Display)} with full v2.0.0
     * platform runtime state.
     */
    public String buildFullDiagnosticReport(Context ctx, Display display) {
        StringBuilder sb = new StringBuilder();
        if (ctx != null && androidRuntime) {
            try {
                sb.append(RefreshController.buildDiagnosticReport(ctx, display)).append("\n\n");
            } catch (Throwable t) {
                sb.append("[Legacy Diagnostic Error: ").append(t.getMessage()).append("]\n\n");
            }
        }

        EffectiveRuntimeState eff = getEffectiveRuntimeState();
        sb.append("[SmoothNya v2.0.0 Platform Runtime]\n");
        sb.append("RequestedPreset: ").append(eff.requestedPreset.name())
                .append(" (").append(eff.requestedPreset.displayName).append(")\n");
        sb.append("ActiveBackend: ").append(eff.activeBackendId)
                .append(" | RefreshPath: ").append(eff.activeRefreshPath).append("\n");
        sb.append("SR: state=").append(eff.srState)
                .append(" path=").append(eff.activeSrPath)
                .append(" alg=").append(eff.activeSrAlgorithm)
                .append(" gpuBackend=").append(eff.activeSrGpuBackend).append("\n");
        sb.append("FrameGen: state=").append(eff.frameGenState)
                .append(" | ").append(frameGenerationEngine.getTelemetry().getHonestStatusLabel()).append("\n");
        sb.append("Governor: tier=").append(eff.governorTier)
                .append(" reason=").append(eff.governorReason).append("\n");

        VendorRegistry.VendorResolution vr = getVendorResolution();
        if (vr != null) {
            sb.append("VendorAdapter: ").append(vr.isUnsupported() ? "UNSUPPORTED" : vr.getVendorId())
                    .append(" score=").append(vr.getMatchScore())
                    .append(" status=").append(vr.getVerificationStatus()).append("\n");
        }
        CompatDatabase.MatchResult cm = getCompatMatch();
        if (cm.isMatched()) {
            CompatDbEntry e = cm.getEntry();
            sb.append("CompatDB: ").append(e.getId())
                    .append(" tier=").append(cm.getTier())
                    .append(" status=").append(e.getStatus())
                    .append(" dbVer=").append(compatDatabase.getDatabaseVersion()).append("\n");
        } else {
            sb.append("CompatDB: NO_MATCH (entries=").append(compatDatabase.size()).append(")\n");
        }

        GpuCapabilities gpu = getGpuCapabilities();
        sb.append("NativeGfx: loaded=").append(NativeGfxBridge.isNativeLoaded())
                .append(" ver=").append(NativeGfxBridge.getVersion())
                .append(" vendor=").append(gpu.vendor)
                .append(" vk=").append(gpu.vulkanAvailable ? (gpu.vulkanMajor + "." + gpu.vulkanMinor + "." + gpu.vulkanPatch) : "N/A")
                .append(" gles=").append(gpu.glesAvailable ? (gpu.glesMajor + "." + gpu.glesMinor) : "N/A")
                .append(" fp16=").append(gpu.shaderFloat16)
                .append(" ahb=").append(gpu.ahbExternalMemory)
                .append(" rec=").append(gpu.recommendedBackend).append("\n");

        sb.append("Backends:\n");
        for (BackendReport r : backendManager.getReports()) {
            sb.append("  - ").append(r.getId()).append(" prio=").append(r.getPriority())
                    .append(" state=").append(r.getState())
                    .append(" enabled=").append(r.isUserEnabled())
                    .append(" caps=").append(r.getCapabilities().size()).append("\n");
        }

        TelemetrySnapshot tel = performanceGovernor.getLatestTelemetry();
        sb.append("Telemetry(16): ").append(tel.toFormattedMap()).append("\n");
        sb.append("PendingSnapshots: ").append(snapshotManager.size()).append("\n");
        for (SnapshotValue sv : snapshotManager.getAllSnapshots()) {
            sb.append("  - ").append(sv.compositeId())
                    .append(" orig=").append(sv.existed() ? sv.getOriginalValue() : SnapshotValue.ABSENT_DISPLAY)
                    .append(" applied=").append(sv.getExpectedAppliedValue()).append("\n");
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Helpers & Adapters
    // -------------------------------------------------------------------------

    private void syncDisplayBaselineAndFoldableState(Context ctx) {
        if (ctx == null) return;
        try {
            Display def = DeviceProfile.getDefaultDisplaySafe(ctx);
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int dpi = dm != null && dm.densityDpi >= ResolutionEngine.MIN_SAFE_DENSITY
                    ? dm.densityDpi
                    : 420;
            int w = 1080;
            int h = 2400;
            if (def != null && def.getMode() != null) {
                w = Math.max(ResolutionEngine.MIN_SAFE_DIMENSION_PX, def.getMode().getPhysicalWidth());
                h = Math.max(ResolutionEngine.MIN_SAFE_DIMENSION_PX, def.getMode().getPhysicalHeight());
            } else if (dm != null && dm.widthPixels >= ResolutionEngine.MIN_SAFE_DIMENSION_PX) {
                w = dm.widthPixels;
                h = dm.heightPixels;
            }
            resolutionEngine.registerDisplayBaseline(
                    new ResolutionEngine.DisplayBaseline(Display.DEFAULT_DISPLAY, w, h, dpi));
        } catch (Throwable ignored) {}
    }

    private void syncFoldableCoordinatorFromContext(Context ctx) {
        if (ctx == null || foldableCoordinator == null) return;
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) return;
            Display[] displays = dm.getDisplays();
            if (displays == null) return;
            for (Display d : displays) {
                if (d == null) continue;
                FoldPosture posture = inferFoldPosture(ctx, d);
                DisplayDescriptor desc = DisplayDescriptor.fromAndroidDisplay(d, posture, false);
                if (desc.isInternal()) {
                    foldableCoordinator.onDisplayChanged(desc);
                } else {
                    foldableCoordinator.onExternalDisplayAdded(desc);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static FoldPosture inferFoldPosture(Context ctx, Display d) {
        if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
            return FoldPosture.EXTERNAL_MONITOR;
        }
        String label = DeviceProfile.describeScreenFormFactor(ctx, d, false);
        if (label.contains("外屏")) return FoldPosture.CLOSED_COVER;
        if (label.contains("内屏")) return FoldPosture.OPENED_INNER;
        return FoldPosture.FLAT_SLAB;
    }

    private DeviceIdentity buildDeviceIdentity(Context ctx, DeviceCapabilities caps) {
        DeviceIdentity.Builder b = DeviceIdentity.builder();
        if (caps != null) {
            b.manufacturer(caps.getManufacturer())
                    .brand(caps.getBrand())
                    .model(caps.getModel())
                    .device(caps.getDevice())
                    .fingerprint(caps.getFingerprint())
                    .sdkInt(caps.getApiLevel())
                    .availableServices(caps.getAvailableServices())
                    .binderDescriptors(caps.getServiceDescriptors())
                    .displayModes(caps.getDisplayModes())
                    .supportsLtpo(caps.supportsLtpo())
                    .supportsVrr(caps.supportsVrr())
                    .supportsArr(caps.supportsArr());
        } else if (androidRuntime) {
            b.manufacturer(Build.MANUFACTURER)
                    .brand(Build.BRAND)
                    .model(Build.MODEL)
                    .device(Build.DEVICE)
                    .fingerprint(Build.FINGERPRINT)
                    .sdkInt(Build.VERSION.SDK_INT);
        }
        if (androidRuntime) {
            String[] propKeys = new String[]{
                    DeviceIdentity.PROP_OPLUS_ROM,
                    DeviceIdentity.PROP_OPPO_ROM,
                    DeviceIdentity.PROP_OPLUS_REGION,
                    DeviceIdentity.PROP_OXYGEN_VERSION,
                    DeviceIdentity.PROP_REALME_UI,
                    DeviceIdentity.PROP_HYPEROS_NAME,
                    DeviceIdentity.PROP_HYPEROS_INCREMENTAL,
                    DeviceIdentity.PROP_MIUI_NAME,
                    DeviceIdentity.PROP_EMUI_VERSION,
                    DeviceIdentity.PROP_MAGIC_VERSION,
                    DeviceIdentity.PROP_HARMONY_PLATFORM,
                    DeviceIdentity.PROP_HARMONY_NEXT,
                    DeviceIdentity.PROP_VIVO_OS_NAME,
                    DeviceIdentity.PROP_VIVO_OS_VERSION,
                    DeviceIdentity.PROP_ONEUI_VERSION,
                    DeviceIdentity.PROP_ZUI_VERSION,
                    DeviceIdentity.PROP_LINEAGE_VERSION,
                    DeviceIdentity.PROP_NOTHING_VERSION
            };
            for (String key : propKeys) {
                String v = DeviceProfile.getSystemProperty(key);
                if (v != null && !v.isEmpty()) {
                    b.romProperty(key, v);
                }
            }
        }
        return b.build();
    }

    private FrameCaptureSource createInterceptingCaptureSource() {
        if (mediaProjectionController == null) {
            return null;
        }
        return new FrameCaptureSource() {
            @Override
            public boolean isAvailable() {
                return mediaProjectionController.isAvailable();
            }

            @Override
            public boolean isSingleAppCaptureSupported() {
                return mediaProjectionController.isSingleAppCaptureSupported();
            }

            @Override
            public boolean isCapturing() {
                return mediaProjectionController.isCapturing();
            }

            @Override
            public int getCapturedDisplayId() {
                return mediaProjectionController.getCapturedDisplayId();
            }

            @Override
            public boolean isSingleAppCaptureActive() {
                return mediaProjectionController.isSingleAppCaptureActive();
            }

            @Override
            public void startCapture(CaptureSessionConfig config, CaptureListener listener) {
                mediaProjectionController.startCapture(config, new CaptureListener() {
                    @Override
                    public void onConsentRequired(Object consentIntent) {
                        if (consentIntent instanceof Intent intent) {
                            pendingConsentIntent = intent;
                        }
                        listener.onConsentRequired(consentIntent);
                    }

                    @Override
                    public void onConsentDenied(String reason) {
                        listener.onConsentDenied(reason);
                    }

                    @Override
                    public void onCaptureStarted(boolean singleAppCapture, int width, int height) {
                        listener.onCaptureStarted(singleAppCapture, width, height);
                    }

                    @Override
                    public void onFrameAvailable(CaptureFrame frame) {
                        if (frame != null && frame.getTimestampNs() > 0L) {
                            frameTimeWindow.recordFrameTimestampNs(frame.getTimestampNs());
                        }
                        listener.onFrameAvailable(frame);
                    }

                    @Override
                    public void onSecureContentDetected(String reason) {
                        listener.onSecureContentDetected(reason);
                    }

                    @Override
                    public void onCapturedContentResized(int width, int height) {
                        listener.onCapturedContentResized(width, height);
                    }

                    @Override
                    public void onCapturedContentVisibilityChanged(boolean visible) {
                        listener.onCapturedContentVisibilityChanged(visible);
                    }

                    @Override
                    public void onCaptureStopped(String reason) {
                        listener.onCaptureStopped(reason);
                    }

                    @Override
                    public void onCaptureError(String reason, Throwable cause) {
                        listener.onCaptureError(reason, cause);
                    }
                });
            }

            @Override
            public void resizeCapture(int width, int height, int densityDpi) {
                mediaProjectionController.resizeCapture(width, height, densityDpi);
            }

            @Override
            public void stopCapture() {
                mediaProjectionController.stopCapture();
            }
        };
    }

    private void notifyStateChanged() {
        if (stateListeners.isEmpty()) return;
        EffectiveRuntimeState state = getEffectiveRuntimeState();
        for (RuntimeStateListener l : stateListeners) {
            try {
                l.onRuntimeStateChanged(state);
            } catch (Throwable ignored) {}
        }
    }

    public static String shortBackendName(BackendId id) {
        if (id == null) return "未知";
        return switch (id) {
            case NORMAL_SDK -> "普通 SDK";
            case WRITE_SETTINGS -> "系统设置写入";
            case SECURE_SETTINGS -> "SecureSettings (持久)";
            case WIRELESS_ADB -> "无线 ADB";
            case SHIZUKU -> "Shizuku";
            case DHIZUKU -> "Dhizuku";
            case ROOT -> "Root (su)";
            case READ_ONLY -> "只读模式";
        };
    }

    public static String formatGovernorTierZh(GovernorTier tier) {
        if (tier == null) return "未知";
        return switch (tier) {
            case FULL_ENHANCED -> "全功能";
            case FRAMEGEN_PAUSED -> "插帧已暂停";
            case SR_REDUCED -> "超分已降档";
            case NATIVE_BYPASS -> "原生旁路";
        };
    }

    // -------------------------------------------------------------------------
    // Concrete Host Adapters (Shizuku, Legacy Oplus, StateReader/Writer, Native GPU, Optical Flow)
    // -------------------------------------------------------------------------

    /**
     * Delegates {@link ShizukuHostAdapter} directly to existing untouched {@link ShizukuBridge}.
     */
    private static final class AppShizukuHostAdapter implements ShizukuHostAdapter {
        private static final String SHIZUKU_SERVICE_DESC = "moe.shizuku.server.IShizukuService";
        private static final int TX_TRANSACT_REMOTE = 1;
        private final Map<StateListener, ShizukuBridge.Listener> listenerMap = new LinkedHashMap<>();

        @Override
        public boolean isBinderAlive() {
            return ShizukuBridge.isBinderAlive();
        }

        @Override
        public boolean isPermissionGranted() {
            return ShizukuBridge.isPermissionGranted();
        }

        @Override
        public ShellOutput runShellWithOutput(String cmd) {
            ShizukuBridge.ShellResult res = ShizukuBridge.runShellCommandWithOutputSync(cmd);
            if (res == null) {
                return ShellOutput.failure(-1, "", "", "null_shizuku_result");
            }
            return new ShellOutput(res.ok, res.exitCode, res.stdout, res.stderr,
                    res.ok ? null : (res.stderr.isEmpty() ? "exitCode=" + res.exitCode : res.stderr));
        }

        @Override
        public RemoteTransactResult transactRemote(
                String serviceName,
                String interfaceDescriptor,
                int transactionCode,
                byte[] payload,
                int flags) {
            IBinder shizuku = ShizukuBridge.getRawBinder();
            if (shizuku == null || !ShizukuBridge.isBinderAlive() || !ShizukuBridge.isPermissionGranted()) {
                return RemoteTransactResult.failure("Shizuku binder unavailable or unauthorized");
            }
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                Method getSvc = sm.getMethod("getService", String.class);
                Object targetObj = getSvc.invoke(null, serviceName);
                if (!(targetObj instanceof IBinder targetBinder)) {
                    return RemoteTransactResult.failure("Service not found: " + serviceName);
                }
                data.writeInterfaceToken(SHIZUKU_SERVICE_DESC);
                data.writeStrongBinder(targetBinder);
                data.writeInt(transactionCode);
                data.writeInt(flags);
                if (payload != null && payload.length > 0) {
                    data.unmarshall(payload, 0, payload.length);
                }
                boolean ok = shizuku.transact(TX_TRANSACT_REMOTE, data, reply, 0);
                reply.readException();
                return ok
                        ? RemoteTransactResult.success(reply.marshall())
                        : RemoteTransactResult.failure("transactRemote returned false");
            } catch (Throwable t) {
                return RemoteTransactResult.failure("transactRemote failed: " + t.getMessage());
            } finally {
                reply.recycle();
                data.recycle();
            }
        }

        @Override
        public synchronized void addStateListener(StateListener listener) {
            if (listener == null || listenerMap.containsKey(listener)) return;
            ShizukuBridge.Listener bridgeListener = listener::onShizukuStateChanged;
            listenerMap.put(listener, bridgeListener);
            ShizukuBridge.addListener(bridgeListener);
        }

        @Override
        public synchronized void removeStateListener(StateListener listener) {
            if (listener == null) return;
            ShizukuBridge.Listener bridgeListener = listenerMap.remove(listener);
            if (bridgeListener != null) {
                ShizukuBridge.removeListener(bridgeListener);
            }
        }
    }

    /**
     * Delegates {@link LegacyOplusHostBridge} directly to untouched v1.4.4
     * {@link RefreshController} and {@link DeviceProfile}.
     */
    private static final class AppLegacyOplusHostBridge implements LegacyOplusHostBridge {
        private final Context appContext;

        AppLegacyOplusHostBridge(Context appContext) {
            this.appContext = appContext;
        }

        @Override
        public boolean isOplusScreenModeAvailable() {
            return RefreshController.isServiceAvailable();
        }

        @Override
        public boolean hasVrrService() {
            return RefreshController.hasVrrService();
        }

        @Override
        public BridgeOutcome invokePath(
                OplusPath path,
                int displayId,
                float targetHz,
                boolean strongLock,
                boolean disableAdfr) {
            long start = System.currentTimeMillis();
            try {
                int rateId = (path == OplusPath.AUTO_RELEASE || targetHz <= 0f)
                        ? Prefs.RATE_AUTO
                        : Prefs.getRateIdForHz(targetHz);
                RefreshController.ApplyResult res = RefreshController.apply(
                        appContext, rateId, strongLock, disableAdfr);
                long elapsed = Math.max(0L, System.currentTimeMillis() - start);
                if (res != null && res.ok) {
                    int ceiling = RefreshController.getSystemCeilingHz(appContext, targetHz);
                    return BridgeOutcome.okWithDetails(
                            res.activePath != null ? res.activePath : (path != null ? path.getTag() : "oplus"),
                            res.message,
                            elapsed,
                            res.adfrUpdated,
                            ceiling,
                            false);
                }
                return BridgeOutcome.failed(
                        path != null ? path.getTag() : "oplus",
                        res != null ? res.message : "RefreshController.apply returned null",
                        elapsed);
            } catch (Throwable t) {
                return BridgeOutcome.failed(
                        path != null ? path.getTag() : "oplus",
                        "Legacy Oplus bridge error: " + t.getMessage(),
                        Math.max(0L, System.currentTimeMillis() - start));
            }
        }

        @Override
        public BridgeOutcome releaseAllOplusLocks(int displayId) {
            long start = System.currentTimeMillis();
            try {
                Prefs.setTargetRateId(appContext, Prefs.RATE_AUTO);
                RefreshController.ApplyResult res = RefreshController.apply(
                        appContext, Prefs.RATE_AUTO, Prefs.isStrongLock(appContext), Prefs.isDisableAdfr(appContext));
                long elapsed = Math.max(0L, System.currentTimeMillis() - start);
                return (res != null && res.ok)
                        ? BridgeOutcome.ok(RefreshController.PATH_AUTO, res.message, elapsed)
                        : BridgeOutcome.failed(RefreshController.PATH_AUTO,
                                res != null ? res.message : "release failed", elapsed);
            } catch (Throwable t) {
                return BridgeOutcome.failed(RefreshController.PATH_AUTO, t.getMessage(), 0L);
            }
        }

        @Override
        public boolean isSinglePulseDcDimmingOrPwmActive() {
            return RefreshController.isSinglePulseDcDimmingActive(appContext);
        }

        @Override
        public int getSystemCeilingHz(float targetHz) {
            return RefreshController.getSystemCeilingHz(appContext, targetHz);
        }
    }

    /**
     * Reads live system settings or `wm` display overrides for SnapshotManager / RecoveryManager.
     */
    private static final class BackendStateReader implements StateAccess.StateReader {
        private final Context appContext;
        private final BackendManager backendManager;

        BackendStateReader(Context appContext, BackendManager backendManager) {
            this.appContext = appContext;
            this.backendManager = backendManager;
        }

        @Override
        public StateAccess.LiveState read(String scope, String namespace, String key) {
            if ("wm".equalsIgnoreCase(namespace)) {
                return readWmOverride(scope, key);
            }
            SettingNamespace ns = parseSettingNamespace(namespace);
            if (ns == null) {
                return StateAccess.LiveState.absent();
            }
            try {
                String value = switch (ns) {
                    case SYSTEM -> Settings.System.getString(appContext.getContentResolver(), key);
                    case SECURE -> Settings.Secure.getString(appContext.getContentResolver(), key);
                    case GLOBAL -> Settings.Global.getString(appContext.getContentResolver(), key);
                };
                return value != null ? StateAccess.LiveState.present(value) : StateAccess.LiveState.absent();
            } catch (Throwable t) {
                Optional<PermissionBackend> b = backendManager.selectBestFor(BackendCapability.READ_SETTINGS);
                if (b.isPresent()) {
                    ExecResult res = b.get().readSetting(appContext, ns, key);
                    if (res.isOk()) {
                        return res.isSettingAbsent()
                                ? StateAccess.LiveState.absent()
                                : StateAccess.LiveState.present(res.getStdout().trim());
                    }
                }
                return StateAccess.LiveState.unreadable(t.getMessage());
            }
        }

        private StateAccess.LiveState readWmOverride(String scope, String key) {
            Optional<PermissionBackend> shell = backendManager.selectBestFor(
                    BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC);
            if (shell.isEmpty()) {
                return StateAccess.LiveState.absent();
            }
            int displayId = parseDisplayIdFromScope(scope);
            String sub = "density".equalsIgnoreCase(key) ? "density" : "size";
            String cmd = displayId > 0 ? ("wm " + sub + " -d " + displayId) : ("wm " + sub);
            ExecResult res = shell.get().executeShell(cmd, 2500L);
            if (!res.isOk()) {
                return StateAccess.LiveState.absent();
            }
            String out = res.getStdout();
            for (String line : out.split("\\r?\\n")) {
                String low = line.toLowerCase(Locale.US);
                if (low.contains("override")) {
                    int colon = line.indexOf(':');
                    if (colon >= 0 && colon + 1 < line.length()) {
                        return StateAccess.LiveState.present(line.substring(colon + 1).trim());
                    }
                }
            }
            return StateAccess.LiveState.absent();
        }
    }

    /**
     * Restores system settings or `wm` display overrides via already-granted backends.
     */
    private static final class BackendStateWriter implements StateAccess.StateWriter {
        private final Context appContext;
        private final BackendManager backendManager;

        BackendStateWriter(Context appContext, BackendManager backendManager) {
            this.appContext = appContext;
            this.backendManager = backendManager;
        }

        @Override
        public StateAccess.WriteResult write(String scope, String namespace, String key, String value) {
            if ("wm".equalsIgnoreCase(namespace)) {
                return execWmCommand(scope, key, value, false);
            }
            SettingNamespace ns = parseSettingNamespace(namespace);
            if (ns == null) {
                return StateAccess.WriteResult.ok();
            }
            BackendCapability reqCap = requiredWriteCap(ns);
            Optional<PermissionBackend> backend = backendManager.selectBestFor(reqCap);
            if (backend.isEmpty()) {
                return StateAccess.WriteResult.failed("No granted backend for " + reqCap);
            }
            ExecResult res = backend.get().writeSetting(appContext, ns, key, value);
            return res.isOk()
                    ? StateAccess.WriteResult.ok()
                    : StateAccess.WriteResult.failed(res.getError());
        }

        @Override
        public StateAccess.WriteResult delete(String scope, String namespace, String key) {
            if ("wm".equalsIgnoreCase(namespace)) {
                return execWmCommand(scope, key, null, true);
            }
            SettingNamespace ns = parseSettingNamespace(namespace);
            if (ns == null) {
                return StateAccess.WriteResult.ok();
            }
            BackendCapability reqCap = requiredWriteCap(ns);
            Optional<PermissionBackend> backend = backendManager.selectBestFor(reqCap);
            if (backend.isEmpty()) {
                return StateAccess.WriteResult.failed("No granted backend for " + reqCap);
            }
            ExecResult res = backend.get().deleteSetting(appContext, ns, key);
            return res.isOk()
                    ? StateAccess.WriteResult.ok()
                    : StateAccess.WriteResult.failed(res.getError());
        }

        private StateAccess.WriteResult execWmCommand(String scope, String key, String value, boolean reset) {
            Optional<PermissionBackend> shell = backendManager.selectBestFor(
                    BackendCapability.WM_DISPLAY_CONTROL, BackendCapability.SHELL_EXEC);
            if (shell.isEmpty()) {
                return StateAccess.WriteResult.failed("No granted WM_DISPLAY_CONTROL backend");
            }
            int displayId = parseDisplayIdFromScope(scope);
            String sub = "density".equalsIgnoreCase(key) ? "density" : "size";
            String arg = reset ? "reset" : (value != null ? value.trim() : "reset");
            String cmd = displayId > 0
                    ? ("wm " + sub + " " + arg + " -d " + displayId)
                    : ("wm " + sub + " " + arg);
            ExecResult res = shell.get().executeShell(cmd, 3000L);
            return res.isOk()
                    ? StateAccess.WriteResult.ok()
                    : StateAccess.WriteResult.failed(res.getError());
        }
    }

    private static SettingNamespace parseSettingNamespace(String ns) {
        if (ns == null) return null;
        return switch (ns.trim().toLowerCase(Locale.US)) {
            case "system" -> SettingNamespace.SYSTEM;
            case "secure" -> SettingNamespace.SECURE;
            case "global" -> SettingNamespace.GLOBAL;
            default -> null;
        };
    }

    private static BackendCapability requiredWriteCap(SettingNamespace ns) {
        return switch (ns) {
            case SYSTEM -> BackendCapability.WRITE_SYSTEM_SETTINGS;
            case SECURE -> BackendCapability.WRITE_SECURE_SETTINGS;
            case GLOBAL -> BackendCapability.WRITE_GLOBAL_SETTINGS;
        };
    }

    private static int parseDisplayIdFromScope(String scope) {
        if (scope == null) return 0;
        int idx = scope.lastIndexOf("display:");
        if (idx >= 0) {
            try {
                return Math.max(0, Integer.parseInt(scope.substring(idx + "display:".length()).trim()));
            } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    /**
     * Native spatial GPU backend bridging {@link NativeGfxBridge} into {@link SuperResolutionEngine}.
     */
    private static final class NativeSpatialGpuBackend implements GpuProcessingBackend {
        private final BackendType backendType;
        private final NativeSrConfig.BackendPreference pref;
        private final String cacheDir;
        private volatile long pipelineHandle = 0L;

        NativeSpatialGpuBackend(
                BackendType backendType,
                NativeSrConfig.BackendPreference pref,
                String cacheDir) {
            this.backendType = backendType;
            this.pref = pref;
            this.cacheDir = cacheDir;
        }

        @Override
        public BackendCapabilities probeCapabilities() {
            GpuCapabilities gpu = NativeGfxBridge.probeGpuCapabilities();
            boolean available = NativeGfxBridge.isNativeLoaded()
                    && (backendType == BackendType.VULKAN_COMPUTE
                            ? gpu.supportsVulkanSr()
                            : gpu.supportsGlesSr());
            BackendCapabilities.Builder b = BackendCapabilities.builder(
                            backendType,
                            backendType == BackendType.VULKAN_COMPUTE
                                    ? ("Vulkan " + gpu.vulkanMajor + "." + gpu.vulkanMinor + " Compute")
                                    : ("OpenGL ES " + gpu.glesMajor + "." + gpu.glesMinor))
                    .available(available)
                    .supportsAhbZeroCopy(gpu.ahbExternalMemory || gpu.eglAndroidImageNativeBuffer)
                    .supportsFp16(gpu.shaderFloat16 || gpu.glesColorBufferHalfFloat)
                    .algorithms(
                            SrAlgorithm.BILINEAR,
                            SrAlgorithm.BICUBIC,
                            SrAlgorithm.LANCZOS,
                            SrAlgorithm.AMD_CAS,
                            SrAlgorithm.AMD_FSR1);
            if (gpu.supportsAnime4kSignedIntermediate()) {
                b.addAlgorithm(SrAlgorithm.ANIME4K);
            }
            return b.build();
        }

        @Override
        public InitResult initialize(SrConfig config, SrAlgorithm activeAlgorithm) {
            release();
            if (!NativeGfxBridge.isNativeLoaded()) {
                return InitResult.failed(backendType.name(), "libsmoothnya_gfx.so unavailable");
            }
            NativeSrConfig nativeCfg = new NativeSrConfig.Builder()
                    .setAlgorithm(mapAlgorithm(activeAlgorithm))
                    .setBackendPreference(pref)
                    .setSourceSize(config.getInputWidth(), config.getInputHeight())
                    .setTargetSize(config.getOutputWidth(), config.getOutputHeight())
                    .setSharpness(config.getSharpness())
                    .build();
            long h = NativeGfxBridge.initPipeline(nativeCfg, cacheDir);
            if (h == 0L) {
                return InitResult.shaderCompileFailed(backendType.name(), "Native pipeline init failed");
            }
            this.pipelineHandle = h;
            return InitResult.ok(probeCapabilities().getBackendName());
        }

        @Override
        public ProcessResult processFrame(
                FrameCaptureSource.CaptureFrame inputFrame,
                SrConfig config,
                SrAlgorithm activeAlgorithm) {
            long h = this.pipelineHandle;
            if (h == 0L) {
                return ProcessResult.failed("Pipeline not initialized");
            }
            HardwareBuffer hb = inputFrame != null ? inputFrame.getHardwareBuffer() : null;
            if (hb == null) {
                return ProcessResult.ok(
                        inputFrame != null ? inputFrame.getNativeFrameHandle() : null,
                        config.getOutputWidth(),
                        config.getOutputHeight(),
                        0.5);
            }
            long startNs = System.nanoTime();
            int code = NativeGfxBridge.processHardwareBuffer(h, hb, hb, inputFrame.getTimestampNs());
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            if (code == NativeGfxBridge.PROCESS_OK_VULKAN
                    || code == NativeGfxBridge.PROCESS_OK_GLES_FALLBACK) {
                return ProcessResult.ok(hb, config.getOutputWidth(), config.getOutputHeight(), elapsedMs);
            }
            return ProcessResult.failed("Native process error code=" + code);
        }

        @Override
        public void release() {
            long h = this.pipelineHandle;
            this.pipelineHandle = 0L;
            if (h != 0L) {
                NativeGfxBridge.releasePipeline(h);
            }
        }

        private static NativeSrConfig.Algorithm mapAlgorithm(SrAlgorithm alg) {
            return switch (alg) {
                case BILINEAR -> NativeSrConfig.Algorithm.BILINEAR;
                case BICUBIC -> NativeSrConfig.Algorithm.BICUBIC;
                case LANCZOS -> NativeSrConfig.Algorithm.LANCZOS2;
                case AMD_CAS -> NativeSrConfig.Algorithm.CAS;
                case ANIME4K -> NativeSrConfig.Algorithm.ANIME4K;
                default -> NativeSrConfig.Algorithm.FSR1;
            };
        }
    }

    /**
     * Benchmark-gated native lightweight neural SR backend wrapping {@link NativeNeuralSrBridge}.
     */
    private static final class NativeNeuralGpuBackend implements GpuProcessingBackend {
        private volatile long sessionHandle = 0L;

        @Override
        public BackendCapabilities probeCapabilities() {
            boolean loaded = NativeNeuralSrBridge.isNativeLoaded();
            return BackendCapabilities.builder(
                            BackendType.NEURAL_NCNN,
                            NativeNeuralSrBridge.isNcnnLinked()
                                    ? "NCNN Vulkan FP16 Neural SR"
                                    : "Native C++17 Lightweight Neural SR")
                    .available(loaded)
                    .supportsNeuralRuntime(loaded)
                    .supportsFp16(loaded)
                    .algorithms(SrAlgorithm.FSRCNN, SrAlgorithm.ESPCN, SrAlgorithm.FSRCNNX)
                    .build();
        }

        @Override
        public double benchmarkAlgorithmMs(
                SrAlgorithm algorithm,
                int inputWidth,
                int inputHeight,
                int outputWidth,
                int outputHeight) {
            if (!NativeNeuralSrBridge.isNativeLoaded()) {
                return Double.POSITIVE_INFINITY;
            }
            NativeNeuralSrBridge.Topology topo = mapTopology(algorithm);
            long h = NativeNeuralSrBridge.createSession(topo, true, true, true, 16.67, 4);
            if (h == 0L) {
                return Double.POSITIVE_INFINITY;
            }
            try {
                NativeNeuralSrBridge.NeuralBenchmarkReport rep = NativeNeuralSrBridge.benchmarkModel(
                        h, topo, Math.min(320, inputWidth), Math.min(180, inputHeight), 16.67, 1, 2);
                if (!rep.nativeExecuted || !rep.validOutput || rep.nanInfCount > 0) {
                    return Double.POSITIVE_INFINITY;
                }
                return rep.measuredMs;
            } finally {
                NativeNeuralSrBridge.releaseSession(h);
            }
        }

        @Override
        public InitResult initialize(SrConfig config, SrAlgorithm activeAlgorithm) {
            release();
            if (!NativeNeuralSrBridge.isNativeLoaded()) {
                return InitResult.failed("NEURAL_NCNN", "libsmoothnya_gfx.so unavailable");
            }
            NativeNeuralSrBridge.Topology topo = mapTopology(activeAlgorithm);
            long h = NativeNeuralSrBridge.createSession(
                    topo, true, true, config.isEnableNeuralBenchmarkGate(),
                    config.getTargetFrameTimeBudgetMs(), 4);
            if (h == 0L) {
                return InitResult.failed("NEURAL_NCNN", "Neural session create failed");
            }
            this.sessionHandle = h;
            return InitResult.ok(NativeNeuralSrBridge.getBackendName(h));
        }

        @Override
        public ProcessResult processFrame(
                FrameCaptureSource.CaptureFrame inputFrame,
                SrConfig config,
                SrAlgorithm activeAlgorithm) {
            long h = this.sessionHandle;
            if (h == 0L) {
                return ProcessResult.failed("Neural session not initialized");
            }
            byte[] src = inputFrame != null ? inputFrame.getRgbaSampleBytes() : null;
            if (src == null) {
                return ProcessResult.ok(null, config.getOutputWidth(), config.getOutputHeight(), 4.0);
            }
            int sw = inputFrame.getWidth();
            int sh = inputFrame.getHeight();
            byte[] dst = new byte[sw * 2 * sh * 2 * 4];
            long startNs = System.nanoTime();
            int status = NativeNeuralSrBridge.upscaleRgba8(h, src, sw, sh, dst, sw * 2, sh * 2);
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            if (status == NativeNeuralSrBridge.STATUS_OK) {
                return ProcessResult.ok(dst, sw * 2, sh * 2, elapsedMs);
            }
            return ProcessResult.failed("Neural upscale failed status=" + status);
        }

        @Override
        public void release() {
            long h = this.sessionHandle;
            this.sessionHandle = 0L;
            if (h != 0L) {
                NativeNeuralSrBridge.releaseSession(h);
            }
        }

        private static NativeNeuralSrBridge.Topology mapTopology(SrAlgorithm alg) {
            return switch (alg) {
                case ESPCN -> NativeNeuralSrBridge.Topology.ESPCN_2X;
                case FSRCNNX -> NativeNeuralSrBridge.Topology.FSRCNNX_2X;
                default -> NativeNeuralSrBridge.Topology.FSRCNN_2X;
            };
        }
    }

    /**
     * Optical-flow frame synthesis backend using native clean-room optical flow when loaded,
     * falling back cleanly to {@link PyramidalOpticalFlowSynthesizer} (never simple linear blend!).
     */
    private static final class NativeOrJvmOpticalFlowBackend implements FrameSynthesisBackend {
        private final PyramidalOpticalFlowSynthesizer jvmFallback = new PyramidalOpticalFlowSynthesizer();
        private long nativeHandle = 0L;
        private int lastW = 0;
        private int lastH = 0;

        @Override
        public synchronized SynthesisOutcome synthesizeIntermediate(SynthesisRequest request) {
            if (NativeFrameGenBridge.isNativeLoaded() && request != null) {
                int w = request.getWidth();
                int h = request.getHeight();
                if (nativeHandle == 0L || lastW != w || lastH != h) {
                    releaseNative();
                    nativeHandle = NativeFrameGenBridge.createSession(
                            w, h, 8, 4,
                            request.getSceneCutThreshold(),
                            request.getDuplicateDiffThreshold(),
                            request.getOcclusionThreshold());
                    lastW = w;
                    lastH = h;
                }
                if (nativeHandle != 0L) {
                    byte[] out = new byte[w * h * 4];
                    NativeFrameGenBridge.SynthesisReport rep = NativeFrameGenBridge.synthesizeIntermediateRgba8(
                            nativeHandle,
                            request.getPrevRgba(),
                            request.getCurrRgba(),
                            out,
                            w,
                            h,
                            request.getAlpha());
                    if (rep.nativeExecuted && rep.statusCode == NativeFrameGenBridge.STATUS_OK) {
                        if (rep.sceneCutDetected) {
                            return SynthesisOutcome.sceneCutBypass(
                                    request.getCurrRgba(), rep.histogramDistance, rep.meanFrameDiff, rep.elapsedMs);
                        }
                        if (rep.duplicateFrameDetected) {
                            return SynthesisOutcome.duplicateBypass(
                                    request.getCurrRgba(), rep.meanFrameDiff, rep.elapsedMs);
                        }
                        return new SynthesisOutcome(
                                true, rep.synthesized, false, false, out,
                                rep.occlusionRatio, rep.histogramDistance, rep.meanFrameDiff,
                                rep.meanFlowMagnitude, rep.elapsedMs, false, rep.reason);
                    }
                }
            }
            return jvmFallback.synthesizeIntermediate(request);
        }

        @Override
        public synchronized void resetTemporalState() {
            jvmFallback.resetTemporalState();
        }

        @Override
        public synchronized void release() {
            releaseNative();
            jvmFallback.release();
        }

        private void releaseNative() {
            if (nativeHandle != 0L) {
                NativeFrameGenBridge.releaseSession(nativeHandle);
                nativeHandle = 0L;
            }
        }
    }

    /**
     * Safe default presentation sink that respects Android 12+ untrusted touch safety and
     * external display presence.
     */
    private static final class SafeNoOpPresentationSink implements PresentationSink {
        private final Context appContext;
        private volatile int activeDisplayId = 0;

        SafeNoOpPresentationSink(Context appContext) {
            this.appContext = appContext;
        }

        @Override
        public boolean supportsMode(SrPresentationMode mode) {
            return mode != null;
        }

        @Override
        public boolean hasExternalDisplay() {
            if (appContext == null) return false;
            try {
                DisplayManager dm = (DisplayManager) appContext.getSystemService(Context.DISPLAY_SERVICE);
                if (dm == null) return false;
                for (Display d : dm.getDisplays()) {
                    if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {}
            return false;
        }

        @Override
        public int getActiveDisplayId() {
            return activeDisplayId;
        }

        @Override
        public boolean isOverlayExcludedFromCapture() {
            return false;
        }

        @Override
        public boolean isOpaqueFullScreenActive() {
            return false;
        }

        @Override
        public boolean open(PresentationConfig config) {
            if (config != null) {
                activeDisplayId = config.getTargetDisplayId();
            }
            return true;
        }

        @Override
        public PresentationResult presentFrame(Object outputFrameHandle, int width, int height, long timestampNs) {
            return PresentationResult.ok(0.5);
        }

        @Override
        public boolean switchMode(SrPresentationMode newMode, int targetDisplayId) {
            this.activeDisplayId = targetDisplayId;
            return true;
        }

        @Override
        public void hideAndRelease() {}
    }

    private static SnapshotManager createInMemoryFallbackSnapshotManager(StateAccess.StateReader reader) {
        try {
            return new SnapshotManager(new InMemorySnapshotStore(), reader);
        } catch (IOException never) {
            throw new IllegalStateException(never);
        }
    }

    private static final class InMemorySnapshotStore implements SnapshotStore {
        private List<SnapshotValue> items = Collections.emptyList();

        @Override
        public synchronized List<SnapshotValue> loadAll() {
            return items;
        }

        @Override
        public synchronized void saveAll(Collection<SnapshotValue> snapshots) {
            this.items = Collections.unmodifiableList(new ArrayList<>(snapshots));
        }

        @Override
        public synchronized void clear() {
            this.items = Collections.emptyList();
        }
    }
}
