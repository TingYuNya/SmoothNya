package com.hzlock.coloros.core.governor;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Debug;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strictly read-only Android thermal, battery, memory, sysfs, and SurfaceFlinger TimeStats reader.
 *
 * <p>Safety invariants:
 * <ul>
 *   <li>NEVER writes to any {@code /sys} node or thermal daemon.</li>
 *   <li>NEVER attempts to disable thermal throttling or bypass hardware temperature protection.</li>
 *   <li>Guards {@link PowerManager#getCurrentThermalStatus()} behind Android 10 (API 29+).</li>
 *   <li>Catches all SELinux / I/O denials and returns {@link TelemetrySnapshot#UNAVAILABLE}
 *       ({@code Float.NaN} -&gt; {@code "N/A"}) instead of fabricating numbers.</li>
 * </ul>
 */
public final class ThermalAndSysfsReader {

    /**
     * SurfaceFlinger TimeStats lifecycle commands (matching upstream {@code akihz} &amp;
     * {@code GameUpscaler} findings in {@code RESEARCH.md}). Callers that enable TimeStats MUST
     * run {@link #CMD_TIMESTATS_DISABLE} on service stop to avoid leaving SurfaceFlinger
     * collecting statistics indefinitely.
     */
    public static final String CMD_TIMESTATS_ENABLE = "dumpsys SurfaceFlinger --timestats -clear -enable";
    public static final String CMD_TIMESTATS_DUMP_CLEAR =
            "dumpsys SurfaceFlinger --timestats -dump -clear -maxlayers 64";
    public static final String CMD_TIMESTATS_DISABLE = "dumpsys SurfaceFlinger --timestats -disable";

    public static final String DEFAULT_THERMAL_SYSFS_DIR = "/sys/class/thermal";
    private static final int MAX_THERMAL_ZONES = 128;
    private static final float MIN_PLAUSIBLE_TEMP_C = -20.0f;
    private static final float MAX_PLAUSIBLE_TEMP_C = 130.0f;
    private static final float MICROAMP_THRESHOLD = 15_000.0f;

    private static final String[] IGNORED_LAYER_SUBSTRINGS = {
            "statusbar",
            "navigationbar",
            "screendecor",
            "wallpaper",
            "notificationshade",
            "inputmethod",
            "dimlayer",
            "colorfade",
            "gamecube",
            "smoothnyaoverlay",
            "fpsoverlay",
            "pipmenu",
            "letterbox"
    };

    private static final Pattern LAYER_NAME_PATTERN =
            Pattern.compile("^\\s*layerName\\s*=\\s*(.+?)\\s*$");
    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^\\s*packageName\\s*=\\s*(.+?)\\s*$");
    private static final Pattern TOTAL_FRAMES_PATTERN =
            Pattern.compile("^\\s*totalFrames\\s*=\\s*(\\d+)\\s*$");
    private static final Pattern DROPPED_FRAMES_PATTERN =
            Pattern.compile("^\\s*droppedFrames\\s*=\\s*(\\d+)\\s*$");
    private static final Pattern JANKY_FRAMES_PATTERN =
            Pattern.compile("^\\s*jankyFrames\\s*=\\s*(\\d+)\\s*$");
    private static final Pattern AVG_FPS_PATTERN =
            Pattern.compile("^\\s*averageFPS\\s*=\\s*([0-9]+(?:\\.[0-9]+)?)\\s*$");
    private static final Pattern PRESENT_LATENCY_PATTERN =
            Pattern.compile("^\\s*(?:presentToPresent|postToPresent|acquireToPresent|latchToPresent)\\s*(?:avg|mean)?\\s*=\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(?:ms)?\\s*$");

    private final File thermalRootDir;
    private final int sdkInt;
    private final boolean dualCellBattery;

    public ThermalAndSysfsReader() {
        this(new File(DEFAULT_THERMAL_SYSFS_DIR), Build.VERSION.SDK_INT, false);
    }

    public ThermalAndSysfsReader(boolean dualCellBattery) {
        this(new File(DEFAULT_THERMAL_SYSFS_DIR), Build.VERSION.SDK_INT, dualCellBattery);
    }

    public ThermalAndSysfsReader(File thermalRootDir, int sdkInt, boolean dualCellBattery) {
        this.thermalRootDir = thermalRootDir != null ? thermalRootDir : new File(DEFAULT_THERMAL_SYSFS_DIR);
        this.sdkInt = sdkInt;
        this.dualCellBattery = dualCellBattery;
    }

    /**
     * Reads {@link PowerManager#getCurrentThermalStatus()} on API 29+. Returns
     * {@link TelemetrySnapshot#INT_UNAVAILABLE} on API 28 or if unavailable.
     */
    public int readAndroidThermalStatus(Context context) {
        if (context == null || sdkInt < Build.VERSION_CODES.Q) {
            return TelemetrySnapshot.INT_UNAVAILABLE;
        }
        try {
            PowerManager pm = (PowerManager) context.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            if (pm == null) {
                return TelemetrySnapshot.INT_UNAVAILABLE;
            }
            int status = pm.getCurrentThermalStatus();
            return status >= 0 ? status : TelemetrySnapshot.INT_UNAVAILABLE;
        } catch (Throwable ignored) {
            return TelemetrySnapshot.INT_UNAVAILABLE;
        }
    }

    /**
     * Reads battery temperature ({@link BatteryManager#EXTRA_TEMPERATURE}) and instantaneous power
     * draw ({@link BatteryManager#BATTERY_PROPERTY_CURRENT_NOW} * {@link BatteryManager#EXTRA_VOLTAGE})
     * via the sticky {@link Intent#ACTION_BATTERY_CHANGED} broadcast.
     */
    public BatteryReading readBatteryReading(Context context) {
        if (context == null) {
            return BatteryReading.unavailable();
        }
        float batteryTempC = TelemetrySnapshot.UNAVAILABLE;
        int voltageRaw = -1;
        try {
            Intent sticky = context.getApplicationContext()
                    .registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (sticky != null) {
                int rawTemp = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (rawTemp != Integer.MIN_VALUE) {
                    float candidateC = rawTemp / 10.0f;
                    if (candidateC >= MIN_PLAUSIBLE_TEMP_C && candidateC <= MAX_PLAUSIBLE_TEMP_C) {
                        batteryTempC = candidateC;
                    }
                }
                voltageRaw = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            }
        } catch (Throwable ignored) {
            // Leave unreadable fields as UNAVAILABLE.
        }

        int currentNowRaw = Integer.MIN_VALUE;
        try {
            BatteryManager bm = (BatteryManager) context.getApplicationContext()
                    .getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                currentNowRaw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            }
        } catch (Throwable ignored) {
            // Leave currentNowRaw as sentinel.
        }

        float powerWatts = computePowerWatts(currentNowRaw, voltageRaw, dualCellBattery);
        return new BatteryReading(batteryTempC, powerWatts);
    }

    /**
     * Pure helper computing instantaneous battery power draw in Watts from Android
     * {@code BATTERY_PROPERTY_CURRENT_NOW} and {@code EXTRA_VOLTAGE}.
     *
     * <p>Handles OEMs that report mA instead of AOSP-standard µA (heuristic {@code abs > 15_000}
     * treated as µA, matching {@code RESEARCH.md}) and normalizes mV vs V.
     */
    public static float computePowerWatts(int currentNowRaw, int voltageRaw, boolean dualCellBattery) {
        if (currentNowRaw == Integer.MIN_VALUE || currentNowRaw == 0 || voltageRaw <= 0) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        float absCurrent = Math.abs((float) currentNowRaw);
        float amps = absCurrent > MICROAMP_THRESHOLD
                ? (absCurrent / 1_000_000.0f)
                : (absCurrent / 1_000.0f);

        float volts;
        if (voltageRaw > 1000) {
            volts = voltageRaw / 1000.0f;
        } else if (voltageRaw < 100) {
            volts = voltageRaw;
        } else {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        if (volts <= 0.5f || volts > 25.0f) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        // Only apply dual-cell 2x multiplier when voltage reflects a single cell (< 6.5V).
        float cellMultiplier = (dualCellBattery && volts < 6.5f) ? 2.0f : 1.0f;
        float watts = amps * volts * cellMultiplier;
        if (!TelemetrySnapshot.isAvailable(watts) || watts < 0.0f || watts > 250.0f) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        return watts;
    }

    /**
     * Strictly read-only scan of {@code /sys/class/thermal/thermal_zone*} catching all SELinux
     * and I/O errors cleanly and returning {@link TelemetrySnapshot#UNAVAILABLE} for unreadable
     * sensors.
     */
    public SysfsThermalReading readSysfsThermalZones() {
        Map<String, String> zoneReadings = new LinkedHashMap<>();
        try {
            if (!thermalRootDir.exists() || !thermalRootDir.isDirectory()) {
                return SysfsThermalReading.unavailable();
            }
            for (int i = 0; i < MAX_THERMAL_ZONES; i++) {
                File zoneDir = new File(thermalRootDir, "thermal_zone" + i);
                if (!zoneDir.exists()) {
                    if (i > 16 && zoneReadings.isEmpty()) {
                        // Avoid unnecessary probes when directory is empty or SELinux-hidden.
                        continue;
                    }
                    continue;
                }
                String type = readSingleLineReadOnly(new File(zoneDir, "type"));
                String temp = readSingleLineReadOnly(new File(zoneDir, "temp"));
                if (type != null && temp != null) {
                    zoneReadings.put(type + "#" + i, temp);
                }
            }
        } catch (SecurityException ignored) {
            return SysfsThermalReading.unavailable();
        } catch (Throwable ignored) {
            return SysfsThermalReading.unavailable();
        }
        return classifyThermalZones(zoneReadings);
    }

    /**
     * Pure helper classifying a map of {@code zoneType -> rawTempString} into peak CPU, GPU, and
     * battery temperatures in Celsius. Unparseable or out-of-range readings are ignored safely.
     */
    public static SysfsThermalReading classifyThermalZones(Map<String, String> zoneTypeToRawTemp) {
        if (zoneTypeToRawTemp == null || zoneTypeToRawTemp.isEmpty()) {
            return SysfsThermalReading.unavailable();
        }
        float maxCpu = TelemetrySnapshot.UNAVAILABLE;
        float maxGpu = TelemetrySnapshot.UNAVAILABLE;
        float maxBattery = TelemetrySnapshot.UNAVAILABLE;

        for (Map.Entry<String, String> entry : zoneTypeToRawTemp.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String type = entry.getKey().toLowerCase(Locale.US);
            int hashIdx = type.indexOf('#');
            if (hashIdx >= 0) {
                type = type.substring(0, hashIdx);
            }
            float tempC = parseSysfsTempC(entry.getValue());
            if (!TelemetrySnapshot.isAvailable(tempC)) {
                continue;
            }
            if (isGpuThermalZone(type)) {
                maxGpu = maxOrValue(maxGpu, tempC);
            } else if (isCpuThermalZone(type)) {
                maxCpu = maxOrValue(maxCpu, tempC);
            } else if (isBatteryThermalZone(type)) {
                maxBattery = maxOrValue(maxBattery, tempC);
            }
        }
        return new SysfsThermalReading(maxCpu, maxGpu, maxBattery);
    }

    /**
     * Parses a raw sysfs thermal zone value (millidegrees, decidegrees, or whole degrees Celsius).
     */
    public static float parseSysfsTempC(String raw) {
        if (raw == null) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        try {
            double parsed = Double.parseDouble(trimmed);
            if (Double.isNaN(parsed) || Double.isInfinite(parsed)) {
                return TelemetrySnapshot.UNAVAILABLE;
            }
            double abs = Math.abs(parsed);
            double celsius;
            if (abs >= 1000.0) {
                celsius = parsed / 1000.0;
            } else if (abs >= 150.0) {
                celsius = parsed / 10.0;
            } else {
                celsius = parsed;
            }
            if (celsius < MIN_PLAUSIBLE_TEMP_C || celsius > MAX_PLAUSIBLE_TEMP_C) {
                return TelemetrySnapshot.UNAVAILABLE;
            }
            return (float) celsius;
        } catch (NumberFormatException ignored) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
    }

    /**
     * Reads memory usage in megabytes from {@link ActivityManager.MemoryInfo}, with safe fallback
     * to process native + Dalvik heap allocation if system memory info is unavailable.
     */
    public float readMemoryUsedMb(Context context) {
        if (context != null) {
            try {
                ActivityManager am = (ActivityManager) context.getApplicationContext()
                        .getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(info);
                    if (info.totalMem > 0L && info.totalMem >= info.availMem) {
                        long usedBytes = info.totalMem - info.availMem;
                        return usedBytes / (1024.0f * 1024.0f);
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to native heap probe.
            }
        }
        try {
            long nativeBytes = Debug.getNativeHeapAllocatedSize();
            Runtime rt = Runtime.getRuntime();
            long jvmBytes = Math.max(0L, rt.totalMemory() - rt.freeMemory());
            long totalBytes = Math.max(0L, nativeBytes) + jvmBytes;
            if (totalBytes > 0L) {
                return totalBytes / (1024.0f * 1024.0f);
            }
        } catch (Throwable ignored) {
            // Unavailable.
        }
        return TelemetrySnapshot.UNAVAILABLE;
    }

    /**
     * Parses raw output of {@code dumpsys SurfaceFlinger --timestats -dump} into per-layer records
     * and selects the best foreground application/game layer (filtering system UI and overlays)
     * with millisecond-quantization FPS snapping (matching {@code RESEARCH.md}).
     */
    public static TimeStatsResult parseSurfaceFlingerTimeStats(
            String dumpOutput,
            String preferredPackage,
            float displayRefreshRateHz) {
        List<LayerTimeStats> layers = parseAllTimeStatsLayers(dumpOutput);
        if (layers.isEmpty()) {
            return TimeStatsResult.unavailable();
        }
        LayerTimeStats best = selectPreferredLayer(layers, preferredPackage);
        if (best == null) {
            return TimeStatsResult.unavailable();
        }
        float rawFps = best.averageFps;
        float snappedFps = TelemetrySnapshot.isAvailable(rawFps)
                ? snapQuantizedFps(rawFps, displayRefreshRateHz)
                : TelemetrySnapshot.UNAVAILABLE;
        long effectiveDropped = best.droppedFrames >= 0 ? best.droppedFrames : best.jankyFrames;
        float droppedRate = (best.totalFrames > 0L && effectiveDropped >= 0L)
                ? Math.min(1.0f, effectiveDropped / (float) best.totalFrames)
                : TelemetrySnapshot.UNAVAILABLE;

        return new TimeStatsResult(
                best.layerName,
                best.packageName,
                best.totalFrames,
                best.droppedFrames,
                best.jankyFrames,
                rawFps,
                snappedFps,
                droppedRate,
                best.presentLatencyMs);
    }

    /**
     * Computes delta FPS and dropped-frame rate between two consecutive
     * {@code dumpsys SurfaceFlinger --timestats -dump} captures over {@code elapsedSec}.
     */
    public static TimeStatsResult parseSurfaceFlingerTimeStatsDelta(
            String previousDump,
            String currentDump,
            String preferredPackage,
            float elapsedSec,
            float displayRefreshRateHz) {
        if (!TelemetrySnapshot.isAvailable(elapsedSec) || elapsedSec <= 0.0f) {
            return TimeStatsResult.unavailable();
        }
        List<LayerTimeStats> currLayers = parseAllTimeStatsLayers(currentDump);
        if (currLayers.isEmpty()) {
            return TimeStatsResult.unavailable();
        }
        LayerTimeStats curr = selectPreferredLayer(currLayers, preferredPackage);
        if (curr == null) {
            return TimeStatsResult.unavailable();
        }
        List<LayerTimeStats> prevLayers = parseAllTimeStatsLayers(previousDump);
        LayerTimeStats prev = findLayerByName(prevLayers, curr.layerName);
        if (prev == null || curr.totalFrames <= prev.totalFrames) {
            return parseSurfaceFlingerTimeStats(currentDump, preferredPackage, displayRefreshRateHz);
        }

        long deltaFrames = curr.totalFrames - prev.totalFrames;
        float deltaFps = deltaFrames / elapsedSec;
        float snappedFps = snapQuantizedFps(deltaFps, displayRefreshRateHz);

        long currDrop = curr.droppedFrames >= 0 ? curr.droppedFrames : curr.jankyFrames;
        long prevDrop = prev.droppedFrames >= 0 ? prev.droppedFrames : prev.jankyFrames;
        long deltaDrop = (currDrop >= 0 && prevDrop >= 0 && currDrop >= prevDrop)
                ? (currDrop - prevDrop)
                : -1L;
        float droppedRate = deltaDrop >= 0L
                ? Math.min(1.0f, deltaDrop / (float) deltaFrames)
                : TelemetrySnapshot.UNAVAILABLE;

        return new TimeStatsResult(
                curr.layerName,
                curr.packageName,
                deltaFrames,
                deltaDrop,
                deltaDrop,
                deltaFps,
                snappedFps,
                droppedRate,
                curr.presentLatencyMs);
    }

    /**
     * Corrects SurfaceFlinger TimeStats integer-millisecond quantization artifacts (e.g., 120 Hz
     * frames binning to 8 ms = 125.0 FPS), per {@code RESEARCH.md} ({@code akihz}).
     */
    public static float snapQuantizedFps(float measuredFps, float displayRefreshRateHz) {
        if (!TelemetrySnapshot.isAvailable(measuredFps) || measuredFps <= 0.0f) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        if (!TelemetrySnapshot.isAvailable(displayRefreshRateHz) || displayRefreshRateHz <= 0.0f) {
            return measuredFps;
        }
        if (measuredFps > displayRefreshRateHz) {
            double floorMs = Math.floor(1000.0 / displayRefreshRateHz);
            if (floorMs > 0.0) {
                double quantizedCeiling = (1000.0 / floorMs) * 1.01;
                if (measuredFps <= quantizedCeiling) {
                    return displayRefreshRateHz;
                }
            }
        }
        return measuredFps;
    }

    /**
     * Assembles a real {@link TelemetrySnapshot} from hardware/OS probes and optional live
     * pipeline measurements. Unreadable fields remain strictly {@link TelemetrySnapshot#UNAVAILABLE}.
     */
    public TelemetrySnapshot readSnapshot(
            Context context,
            FrameTimeWindow frameTimeWindow,
            TimeStatsResult timeStats,
            float outputFps,
            float gpuProcessMs,
            float captureLatencyMs,
            float presentLatencyMs,
            int bufferQueueDepth,
            long timestampMs) {
        int thermalStatus = readAndroidThermalStatus(context);
        BatteryReading battery = readBatteryReading(context);
        SysfsThermalReading sysfs = readSysfsThermalZones();
        float memUsedMb = readMemoryUsedMb(context);

        FrameTimeWindow.Stats windowStats = frameTimeWindow != null
                ? frameTimeWindow.snapshot()
                : FrameTimeWindow.Stats.unavailable(0);

        float appRealFps = windowStats.getRealFps();
        if (!TelemetrySnapshot.isAvailable(appRealFps) && timeStats != null) {
            appRealFps = timeStats.getSnappedFps();
        }

        float droppedRate = windowStats.getDroppedFrameRate();
        if (!TelemetrySnapshot.isAvailable(droppedRate) && timeStats != null) {
            droppedRate = timeStats.getDroppedFrameRate();
        }

        float effectivePresentLatency = presentLatencyMs;
        if (!TelemetrySnapshot.isAvailable(effectivePresentLatency) && timeStats != null) {
            effectivePresentLatency = timeStats.getPresentLatencyMs();
        }

        float batteryTempC = TelemetrySnapshot.isAvailable(battery.getBatteryTempC())
                ? battery.getBatteryTempC()
                : sysfs.getBatteryTempC();

        return TelemetrySnapshot.builder()
                .appRealFps(appRealFps)
                .outputFps(outputFps)
                .frameTimeMs(windowStats.getAvgFrameTimeMs())
                .p95FrameTimeMs(windowStats.getP95FrameTimeMs())
                .onePercentLowFps(windowStats.getOnePercentLowFps())
                .gpuProcessMs(gpuProcessMs)
                .captureLatencyMs(captureLatencyMs)
                .presentLatencyMs(effectivePresentLatency)
                .gpuTempC(sysfs.getGpuTempC())
                .cpuTempC(sysfs.getCpuTempC())
                .batteryTempC(batteryTempC)
                .androidThermalStatus(thermalStatus)
                .memoryUsedMb(memUsedMb)
                .powerWatts(battery.getPowerWatts())
                .droppedFrameRate(droppedRate)
                .bufferQueueDepth(bufferQueueDepth)
                .timestampMs(timestampMs)
                .build();
    }

    static List<LayerTimeStats> parseAllTimeStatsLayers(String dumpOutput) {
        if (dumpOutput == null || dumpOutput.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<LayerTimeStats> layers = new ArrayList<>();
        String currentLayer = null;
        String currentPkg = "";
        long totalFrames = -1L;
        long droppedFrames = -1L;
        long jankyFrames = -1L;
        float averageFps = TelemetrySnapshot.UNAVAILABLE;
        float presentLatencyMs = TelemetrySnapshot.UNAVAILABLE;

        String[] lines = dumpOutput.split("\\r?\\n");
        for (String line : lines) {
            Matcher layerMatcher = LAYER_NAME_PATTERN.matcher(line);
            if (layerMatcher.matches()) {
                if (currentLayer != null) {
                    layers.add(new LayerTimeStats(
                            currentLayer, currentPkg, totalFrames, droppedFrames, jankyFrames,
                            averageFps, presentLatencyMs));
                }
                currentLayer = layerMatcher.group(1).trim();
                currentPkg = "";
                totalFrames = -1L;
                droppedFrames = -1L;
                jankyFrames = -1L;
                averageFps = TelemetrySnapshot.UNAVAILABLE;
                presentLatencyMs = TelemetrySnapshot.UNAVAILABLE;
                continue;
            }
            if (currentLayer == null) {
                continue;
            }
            Matcher pkgMatcher = PACKAGE_NAME_PATTERN.matcher(line);
            if (pkgMatcher.matches()) {
                currentPkg = pkgMatcher.group(1).trim();
                continue;
            }
            Matcher totalMatcher = TOTAL_FRAMES_PATTERN.matcher(line);
            if (totalMatcher.matches()) {
                totalFrames = parseLongSafe(totalMatcher.group(1), -1L);
                continue;
            }
            Matcher droppedMatcher = DROPPED_FRAMES_PATTERN.matcher(line);
            if (droppedMatcher.matches()) {
                droppedFrames = parseLongSafe(droppedMatcher.group(1), -1L);
                continue;
            }
            Matcher jankyMatcher = JANKY_FRAMES_PATTERN.matcher(line);
            if (jankyMatcher.matches()) {
                jankyFrames = parseLongSafe(jankyMatcher.group(1), -1L);
                continue;
            }
            Matcher fpsMatcher = AVG_FPS_PATTERN.matcher(line);
            if (fpsMatcher.matches()) {
                averageFps = parseFloatSafe(fpsMatcher.group(1));
                continue;
            }
            Matcher latMatcher = PRESENT_LATENCY_PATTERN.matcher(line);
            if (latMatcher.matches()) {
                presentLatencyMs = parseFloatSafe(latMatcher.group(1));
            }
        }
        if (currentLayer != null) {
            layers.add(new LayerTimeStats(
                    currentLayer, currentPkg, totalFrames, droppedFrames, jankyFrames,
                    averageFps, presentLatencyMs));
        }
        return Collections.unmodifiableList(layers);
    }

    private static LayerTimeStats selectPreferredLayer(List<LayerTimeStats> layers, String preferredPackage) {
        String normalizedPkg = preferredPackage != null ? preferredPackage.trim().toLowerCase(Locale.US) : "";
        LayerTimeStats best = null;
        int bestScore = Integer.MIN_VALUE;

        for (LayerTimeStats layer : layers) {
            if (isIgnoredSystemLayer(layer.layerName)) {
                continue;
            }
            if (layer.totalFrames <= 0L && !TelemetrySnapshot.isAvailable(layer.averageFps)) {
                continue;
            }
            int score = 0;
            String lowName = layer.layerName.toLowerCase(Locale.US);
            String lowPkg = layer.packageName.toLowerCase(Locale.US);

            if (!normalizedPkg.isEmpty()) {
                if (lowPkg.equals(normalizedPkg) || lowName.contains(normalizedPkg)) {
                    score += 1000;
                }
            }
            if (lowName.contains("surfaceview") || lowName.contains("blast")) {
                score += 200;
            }
            if (TelemetrySnapshot.isAvailable(layer.averageFps) && layer.averageFps > 0.0f) {
                score += 50;
            }
            if (layer.totalFrames > 0L) {
                score += (int) Math.min(500L, layer.totalFrames);
            }
            if (score > bestScore) {
                bestScore = score;
                best = layer;
            }
        }
        return best;
    }

    private static LayerTimeStats findLayerByName(List<LayerTimeStats> layers, String layerName) {
        if (layerName == null) {
            return null;
        }
        for (LayerTimeStats layer : layers) {
            if (layerName.equals(layer.layerName)) {
                return layer;
            }
        }
        return null;
    }

    private static boolean isIgnoredSystemLayer(String layerName) {
        if (layerName == null || layerName.trim().isEmpty()) {
            return true;
        }
        String low = layerName.toLowerCase(Locale.US);
        for (String ignored : IGNORED_LAYER_SUBSTRINGS) {
            if (low.contains(ignored)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGpuThermalZone(String type) {
        return type.contains("gpu")
                || type.contains("kgsl")
                || type.contains("mali")
                || type.contains("adreno")
                || type.contains("g3d");
    }

    private static boolean isCpuThermalZone(String type) {
        return type.contains("cpu")
                || type.contains("tsens")
                || type.contains("soc")
                || type.contains("cluster")
                || type.contains("prime")
                || type.contains("big")
                || type.contains("little")
                || type.contains("x86_pkg");
    }

    private static boolean isBatteryThermalZone(String type) {
        return type.contains("battery") || type.contains("batt") || type.contains("bms");
    }

    private static float maxOrValue(float current, float candidate) {
        return TelemetrySnapshot.isAvailable(current) ? Math.max(current, candidate) : candidate;
    }

    private static String readSingleLineReadOnly(File file) {
        if (file == null || !file.exists() || !file.isFile() || !file.canRead()) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            return reader.readLine();
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private static long parseLongSafe(String raw, long fallback) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float parseFloatSafe(String raw) {
        try {
            float v = Float.parseFloat(raw.trim());
            return TelemetrySnapshot.isAvailable(v) ? v : TelemetrySnapshot.UNAVAILABLE;
        } catch (NumberFormatException ignored) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
    }

    public static final class BatteryReading {
        private final float batteryTempC;
        private final float powerWatts;

        public BatteryReading(float batteryTempC, float powerWatts) {
            this.batteryTempC = batteryTempC;
            this.powerWatts = powerWatts;
        }

        public static BatteryReading unavailable() {
            return new BatteryReading(TelemetrySnapshot.UNAVAILABLE, TelemetrySnapshot.UNAVAILABLE);
        }

        public float getBatteryTempC() {
            return batteryTempC;
        }

        public float getPowerWatts() {
            return powerWatts;
        }
    }

    public static final class SysfsThermalReading {
        private final float cpuTempC;
        private final float gpuTempC;
        private final float batteryTempC;

        public SysfsThermalReading(float cpuTempC, float gpuTempC, float batteryTempC) {
            this.cpuTempC = cpuTempC;
            this.gpuTempC = gpuTempC;
            this.batteryTempC = batteryTempC;
        }

        public static SysfsThermalReading unavailable() {
            return new SysfsThermalReading(
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE);
        }

        public float getCpuTempC() {
            return cpuTempC;
        }

        public float getGpuTempC() {
            return gpuTempC;
        }

        public float getBatteryTempC() {
            return batteryTempC;
        }
    }

    public static final class LayerTimeStats {
        final String layerName;
        final String packageName;
        final long totalFrames;
        final long droppedFrames;
        final long jankyFrames;
        final float averageFps;
        final float presentLatencyMs;

        LayerTimeStats(
                String layerName,
                String packageName,
                long totalFrames,
                long droppedFrames,
                long jankyFrames,
                float averageFps,
                float presentLatencyMs) {
            this.layerName = layerName;
            this.packageName = packageName;
            this.totalFrames = totalFrames;
            this.droppedFrames = droppedFrames;
            this.jankyFrames = jankyFrames;
            this.averageFps = averageFps;
            this.presentLatencyMs = presentLatencyMs;
        }
    }

    public static final class TimeStatsResult {
        private final String layerName;
        private final String packageName;
        private final long totalFrames;
        private final long droppedFrames;
        private final long jankyFrames;
        private final float rawAverageFps;
        private final float snappedFps;
        private final float droppedFrameRate;
        private final float presentLatencyMs;

        public TimeStatsResult(
                String layerName,
                String packageName,
                long totalFrames,
                long droppedFrames,
                long jankyFrames,
                float rawAverageFps,
                float snappedFps,
                float droppedFrameRate,
                float presentLatencyMs) {
            this.layerName = layerName != null ? layerName : "";
            this.packageName = packageName != null ? packageName : "";
            this.totalFrames = totalFrames;
            this.droppedFrames = droppedFrames;
            this.jankyFrames = jankyFrames;
            this.rawAverageFps = rawAverageFps;
            this.snappedFps = snappedFps;
            this.droppedFrameRate = droppedFrameRate;
            this.presentLatencyMs = presentLatencyMs;
        }

        public static TimeStatsResult unavailable() {
            return new TimeStatsResult(
                    "",
                    "",
                    -1L,
                    -1L,
                    -1L,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE);
        }

        public boolean isAvailable() {
            return !layerName.isEmpty()
                    && (TelemetrySnapshot.isAvailable(snappedFps) || totalFrames > 0L);
        }

        public String getLayerName() {
            return layerName;
        }

        public String getPackageName() {
            return packageName;
        }

        public long getTotalFrames() {
            return totalFrames;
        }

        public long getDroppedFrames() {
            return droppedFrames;
        }

        public long getJankyFrames() {
            return jankyFrames;
        }

        public float getRawAverageFps() {
            return rawAverageFps;
        }

        public float getSnappedFps() {
            return snappedFps;
        }

        public float getDroppedFrameRate() {
            return droppedFrameRate;
        }

        public float getPresentLatencyMs() {
            return presentLatencyMs;
        }
    }
}
