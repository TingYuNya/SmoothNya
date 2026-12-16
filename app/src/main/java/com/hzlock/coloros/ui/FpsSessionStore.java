package com.hzlock.coloros.ui;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-contained FPS session recorder, statistics calculator, local history store,
 * and standard CSV / plain-text summary exporter.
 *
 * <p>Stores each recorded session as a lightweight UTF-8 CSV file with metadata header comments
 * inside {@code filesDir/fps_sessions/}, enabling zero-dependency persistence and direct export
 * to {@code Downloads/SmoothNya/} via {@link MediaStore.Downloads} (API 29+, no storage permission).
 */
public final class FpsSessionStore {

    private static final String DIR_NAME = "fps_sessions";
    private static final int MAX_SAVED_SESSIONS = 30;
    private static final int MAX_SAMPLES_PER_SESSION = 18_000; // ~85 min at 280ms cadence

    public static final class Sample {
        public final long timestampMs;
        public final String packageName;
        public final float displayHz;
        public final float fps; // >= 0 when measured; < 0 when no privileged FPS source available
        public final float tempC; // Float.NaN if unavailable

        public Sample(long timestampMs, String packageName, float displayHz, float fps, float tempC) {
            this.timestampMs = timestampMs;
            this.packageName = packageName != null ? packageName : "";
            this.displayHz = displayHz;
            this.fps = fps;
            this.tempC = tempC;
        }

        public float effectivePlotValue() {
            return fps >= 0f ? fps : Math.max(0f, displayHz);
        }
    }

    public static final class SessionStats {
        public final int sampleCount;
        public final long durationMs;
        public final float avgFps;
        public final float onePercentLowFps;
        public final float minFps;
        public final float maxFps;
        public final float avgDisplayHz;
        public final float peakTempC; // Float.NaN if unavailable
        public final boolean hasRealAppFps;
        public final String dominantPackage;

        public SessionStats(
                int sampleCount,
                long durationMs,
                float avgFps,
                float onePercentLowFps,
                float minFps,
                float maxFps,
                float avgDisplayHz,
                float peakTempC,
                boolean hasRealAppFps,
                String dominantPackage) {
            this.sampleCount = sampleCount;
            this.durationMs = durationMs;
            this.avgFps = avgFps;
            this.onePercentLowFps = onePercentLowFps;
            this.minFps = minFps;
            this.maxFps = maxFps;
            this.avgDisplayHz = avgDisplayHz;
            this.peakTempC = peakTempC;
            this.hasRealAppFps = hasRealAppFps;
            this.dominantPackage = dominantPackage != null ? dominantPackage : "";
        }
    }

    public static final class SessionRecord {
        public final String id;
        public final String deviceLabel;
        public final long startTimeMs;
        public final List<Sample> samples;
        public final SessionStats stats;

        public SessionRecord(
                String id,
                String deviceLabel,
                long startTimeMs,
                List<Sample> samples,
                SessionStats stats) {
            this.id = id;
            this.deviceLabel = deviceLabel != null ? deviceLabel : "";
            this.startTimeMs = startTimeMs;
            this.samples = samples != null ? Collections.unmodifiableList(samples) : Collections.emptyList();
            this.stats = stats != null ? stats : computeStats(this.samples);
        }
    }

    public static final class ExportResult {
        public final boolean ok;
        public final String fileName;
        public final String locationLabel;
        public final String error;

        public ExportResult(boolean ok, String fileName, String locationLabel, String error) {
            this.ok = ok;
            this.fileName = fileName;
            this.locationLabel = locationLabel;
            this.error = error;
        }
    }

    private FpsSessionStore() {}

    public static File getSessionsDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static SessionStats computeStats(List<Sample> samples) {
        if (samples == null || samples.isEmpty()) {
            return new SessionStats(0, 0L, 0f, 0f, 0f, 0f, 0f, Float.NaN, false, "");
        }
        long firstTs = samples.get(0).timestampMs;
        long lastTs = samples.get(samples.size() - 1).timestampMs;
        long durationMs = Math.max(0L, lastTs - firstTs);

        boolean hasAppFps = false;
        float sumHz = 0f;
        int hzCount = 0;
        float peakTemp = Float.NaN;
        Map<String, Integer> pkgCounts = new HashMap<>();

        List<Float> activeFpsValues = new ArrayList<>(samples.size());
        List<Float> allMeasuredFps = new ArrayList<>(samples.size());

        for (Sample s : samples) {
            if (s.displayHz > 0.5f) {
                sumHz += s.displayHz;
                hzCount++;
            }
            if (!Float.isNaN(s.tempC) && s.tempC > -20f && s.tempC < 120f) {
                peakTemp = Float.isNaN(peakTemp) ? s.tempC : Math.max(peakTemp, s.tempC);
            }
            if (!s.packageName.isEmpty() && !s.packageName.equals("com.hzlock.coloros")) {
                Integer c = pkgCounts.get(s.packageName);
                pkgCounts.put(s.packageName, c == null ? 1 : c + 1);
            }
            if (s.fps >= 0f) {
                hasAppFps = true;
                allMeasuredFps.add(s.fps);
                if (s.fps > 0.5f) {
                    activeFpsValues.add(s.fps);
                }
            }
        }

        // Fall back to all samples (including SmoothNya) if no external app was captured
        if (pkgCounts.isEmpty()) {
            for (Sample s : samples) {
                if (!s.packageName.isEmpty()) {
                    Integer c = pkgCounts.get(s.packageName);
                    pkgCounts.put(s.packageName, c == null ? 1 : c + 1);
                }
            }
        }
        String dominantPkg = "";
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : pkgCounts.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                dominantPkg = e.getKey();
            }
        }

        float avgHz = hzCount > 0 ? (sumHz / hzCount) : 0f;
        List<Float> metricPool;
        if (hasAppFps) {
            // Compute stats over active rendering frames if present, else over all measured FPS samples
            metricPool = !activeFpsValues.isEmpty() ? activeFpsValues : allMeasuredFps;
        } else {
            metricPool = new ArrayList<>(samples.size());
            for (Sample s : samples) {
                if (s.displayHz > 0.5f) {
                    metricPool.add(s.displayHz);
                }
            }
        }

        if (metricPool.isEmpty()) {
            return new SessionStats(samples.size(), durationMs, 0f, 0f, 0f, 0f, avgHz, peakTemp, hasAppFps, dominantPkg);
        }

        Collections.sort(metricPool);
        float sum = 0f;
        for (float v : metricPool) {
            sum += v;
        }
        float avg = sum / metricPool.size();
        float min = metricPool.get(0);
        float max = metricPool.get(metricPool.size() - 1);

        int lowCount = Math.max(1, (int) Math.ceil(metricPool.size() * 0.01));
        float lowSum = 0f;
        for (int i = 0; i < lowCount; i++) {
            lowSum += metricPool.get(i);
        }
        float onePctLow = lowSum / lowCount;

        return new SessionStats(
                samples.size(),
                durationMs,
                avg,
                onePctLow,
                min,
                max,
                avgHz,
                peakTemp,
                hasAppFps,
                dominantPkg);
    }

    public static String formatCsv(SessionRecord record) {
        StringBuilder sb = new StringBuilder(record.samples.size() * 48 + 256);
        sb.append("# smoothnya_fps_v1\n");
        sb.append("# id=").append(cleanCsvField(record.id)).append('\n');
        sb.append("# device=").append(cleanCsvField(record.deviceLabel)).append('\n');
        sb.append("# start_ms=").append(record.startTimeMs).append('\n');
        sb.append("# dominant_package=").append(cleanCsvField(record.stats.dominantPackage)).append('\n');
        sb.append("timestamp_ms,elapsed_s,package,display_hz,fps,frame_time_ms,battery_temp_c\n");
        long baseTs = record.samples.isEmpty() ? record.startTimeMs : record.samples.get(0).timestampMs;
        for (Sample s : record.samples) {
            double elapsedSec = Math.max(0.0, (s.timestampMs - baseTs) / 1000.0);
            String fpsStr = s.fps >= 0f ? String.format(Locale.US, "%.1f", s.fps) : "";
            String ftStr = s.fps > 0.5f ? String.format(Locale.US, "%.2f", 1000.0 / s.fps) : "";
            String tempStr = !Float.isNaN(s.tempC) ? String.format(Locale.US, "%.1f", s.tempC) : "";
            sb.append(s.timestampMs).append(',')
                    .append(String.format(Locale.US, "%.2f", elapsedSec)).append(',')
                    .append(cleanCsvField(s.packageName)).append(',')
                    .append(String.format(Locale.US, "%.1f", s.displayHz)).append(',')
                    .append(fpsStr).append(',')
                    .append(ftStr).append(',')
                    .append(tempStr).append('\n');
        }
        return sb.toString();
    }

    public static SessionRecord parseCsv(String fallbackId, String csvText) {
        if (csvText == null || csvText.isEmpty()) return null;
        String id = fallbackId;
        String device = "";
        long startMs = 0L;
        List<Sample> samples = new ArrayList<>();
        String[] lines = csvText.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) {
                if (line.startsWith("# id=")) {
                    id = line.substring("# id=".length()).trim();
                } else if (line.startsWith("# device=")) {
                    device = line.substring("# device=".length()).trim();
                } else if (line.startsWith("# start_ms=")) {
                    try {
                        startMs = Long.parseLong(line.substring("# start_ms=".length()).trim());
                    } catch (NumberFormatException ignored) {}
                }
                continue;
            }
            if (line.startsWith("timestamp_ms,")) {
                continue;
            }
            String[] cols = line.split(",", -1);
            if (cols.length >= 5) {
                try {
                    long ts = Long.parseLong(cols[0].trim());
                    String pkg = cols[2].trim();
                    float hz = cols[3].trim().isEmpty() ? 0f : Float.parseFloat(cols[3].trim());
                    float fps = cols[4].trim().isEmpty() ? -1f : Float.parseFloat(cols[4].trim());
                    float temp = (cols.length >= 7 && !cols[6].trim().isEmpty())
                            ? Float.parseFloat(cols[6].trim())
                            : Float.NaN;
                    samples.add(new Sample(ts, pkg, hz, fps, temp));
                } catch (NumberFormatException ignored) {}
            }
        }
        if (startMs <= 0L && !samples.isEmpty()) {
            startMs = samples.get(0).timestampMs;
        }
        return new SessionRecord(id, device, startMs, samples, computeStats(samples));
    }

    public static SessionRecord saveSessionToDir(File dir, String deviceLabel, List<Sample> rawSamples)
            throws IOException {
        if (dir == null) throw new IOException("sessions dir is null");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        List<Sample> bounded = rawSamples != null ? new ArrayList<>(rawSamples) : new ArrayList<>();
        if (bounded.size() > MAX_SAMPLES_PER_SESSION) {
            bounded = bounded.subList(bounded.size() - MAX_SAMPLES_PER_SESSION, bounded.size());
        }
        long startMs = bounded.isEmpty() ? System.currentTimeMillis() : bounded.get(0).timestampMs;
        String id = "fps_" + startMs;
        SessionRecord rec = new SessionRecord(id, deviceLabel, startMs, bounded, computeStats(bounded));
        File target = new File(dir, id + ".csv");
        File tmp = new File(dir, id + ".csv.tmp");
        byte[] bytes = formatCsv(rec).getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.flush();
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(bytes);
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        pruneOldSessions(dir);
        return rec;
    }

    public static List<SessionRecord> loadAllSessionsFromDir(File dir) {
        if (dir == null || !dir.exists()) return Collections.emptyList();
        File[] files = dir.listFiles((d, name) -> name.startsWith("fps_") && name.endsWith(".csv"));
        if (files == null || files.length == 0) return Collections.emptyList();
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        List<SessionRecord> out = new ArrayList<>(files.length);
        for (File f : files) {
            try {
                String text = readUtf8File(f);
                String fallbackId = f.getName().replace(".csv", "");
                SessionRecord rec = parseCsv(fallbackId, text);
                if (rec != null && !rec.samples.isEmpty()) {
                    out.add(rec);
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static boolean deleteSessionFromDir(File dir, String id) {
        if (dir == null || id == null || !id.matches("fps_[0-9]{1,20}")) return false;
        File f = new File(dir, id + ".csv");
        return f.exists() && f.delete();
    }

    /**
     * Exports a recorded session directly into public {@code Downloads/SmoothNya/} as UTF-8 BOM CSV
     * (opens cleanly in Excel / WPS / Numbers with zero Chinese garbling and zero storage permissions on API 29+).
     */
    public static ExportResult exportSessionToDownloads(Context ctx, SessionRecord rec) {
        if (ctx == null || rec == null) {
            return new ExportResult(false, "", "", "无效的记录");
        }
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        String fileName = "SmoothNya_FPS_" + sdf.format(new Date(rec.startTimeMs)) + ".csv";
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] csvBytes = formatCsv(rec).getBytes(StandardCharsets.UTF_8);

        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SmoothNya");
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) {
                    return new ExportResult(false, fileName, "", "无法在下载目录创建文件");
                }
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) {
                        return new ExportResult(false, fileName, "", "无法打开输出流");
                    }
                    os.write(bom);
                    os.write(csvBytes);
                    os.flush();
                }
                return new ExportResult(true, fileName, "Download/SmoothNya/" + fileName, null);
            } catch (Throwable t) {
                return new ExportResult(false, fileName, "", t.getMessage());
            }
        } else {
            try {
                File outDir = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "SmoothNya");
                if (!outDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outDir.mkdirs();
                }
                File outFile = new File(outDir, fileName);
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(bom);
                    fos.write(csvBytes);
                    fos.flush();
                }
                return new ExportResult(true, fileName, outFile.getAbsolutePath(), null);
            } catch (Throwable t) {
                return new ExportResult(false, fileName, "", t.getMessage());
            }
        }
    }

    public static String formatShareableSummary(SessionRecord rec) {
        SessionStats st = rec.stats;
        SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        String timeStr = sdf.format(new Date(rec.startTimeMs));
        String unit = st.hasRealAppFps ? "FPS" : "Hz";
        String pkg = st.dominantPackage.isEmpty() ? "全局画面" : st.dominantPackage;
        String tempPart = Float.isNaN(st.peakTempC)
                ? ""
                : String.format(Locale.US, " | 峰值温度 %.1f°C", st.peakTempC);
        return String.format(
                Locale.US,
                "【丝滑喵帧率记录】%s (%s)\n应用：%s | 时长：%s | 采样：%d 点\n平均：%.1f %s | 1%% Low：%.1f %s | 最低：%.0f %s | 最高：%.0f %s%s",
                rec.deviceLabel.isEmpty() ? "Android" : rec.deviceLabel,
                timeStr,
                pkg,
                formatDuration(st.durationMs),
                st.sampleCount,
                st.avgFps, unit,
                st.onePercentLowFps, unit,
                st.minFps, unit,
                st.maxFps, unit,
                tempPart);
    }

    public static String formatDuration(long durationMs) {
        long totalSec = Math.max(0L, durationMs / 1000L);
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", min, sec);
    }

    private static void pruneOldSessions(File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith("fps_") && name.endsWith(".csv"));
        if (files == null || files.length <= MAX_SAVED_SESSIONS) return;
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        for (int i = MAX_SAVED_SESSIONS; i < files.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    private static String readUtf8File(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String cleanCsvField(String raw) {
        if (raw == null) return "";
        String s = raw.replace(",", "_").replace("\r", " ").replace("\n", " ").trim();
        if (!s.isEmpty()) {
            char c = s.charAt(0);
            if (c == '=' || c == '+' || c == '-' || c == '@') {
                return "'" + s;
            }
        }
        return s;
    }
}
