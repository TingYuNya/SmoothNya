package com.hzlock.coloros.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import java.util.List;

/**
 * Hardware-accelerated, zero-allocation-on-draw live & historical FPS waveform chart.
 *
 * <p>Supports two visual styles:
 * <ul>
 *   <li><b>Compact HUD mode</b> ({@code compactHud = true}): sleek mini sparkline inside the
 *       floating FPS pill with crisp emerald/cyan line, subtle area fill, and 60/120 dotted guide.</li>
 *   <li><b>Dashboard mode</b> ({@code compactHud = false}): full-width light/dark HyperOS 2 chart
 *       with Y-axis ticks (0/60/90/120), smooth area gradient, and live glowing end marker.</li>
 * </ul>
 */
public final class FpsChartView extends View {

    private final boolean compactHud;
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    private float[] points = new float[0];
    private float maxScaleHz = 120f;
    private int accentColor = 0xFF34D399;
    private int gridColor = 0x26FFFFFF;
    private int labelColor = 0xFF8E8E93;
    private int lastGradHeight = -1;
    private int lastGradColor = 0;

    public FpsChartView(Context context, boolean compactHud) {
        super(context);
        this.compactHud = compactHud;
        float d = context.getResources().getDisplayMetrics().density;

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, 0.8f * d));
        gridPaint.setPathEffect(new DashPathEffect(new float[]{3f * d, 3f * d}, 0f));

        labelPaint.setTextSize((compactHud ? 8.5f : 10.5f) * d);
        labelPaint.setFontFeatureSettings("tnum");

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth((compactHud ? 1.75f : 2.2f) * d);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        dotHaloPaint.setStyle(Paint.Style.FILL);

        applyTheme(true, compactHud ? 0xFF34D399 : 0xFF3482FF);
    }

    public void applyTheme(boolean dark, int lineColor) {
        this.accentColor = lineColor;
        if (compactHud) {
            this.gridColor = 0x33FFFFFF;
            this.labelColor = 0x99FFFFFF;
        } else if (dark) {
            this.gridColor = 0x26FFFFFF;
            this.labelColor = 0xFF8E8E93;
        } else {
            this.gridColor = 0x1F000000;
            this.labelColor = 0xFF8A8E96;
        }
        gridPaint.setColor(gridColor);
        labelPaint.setColor(labelColor);
        linePaint.setColor(accentColor);
        dotPaint.setColor(accentColor);
        dotHaloPaint.setColor((accentColor & 0x00FFFFFF) | 0x38000000);
        lastGradColor = 0;
        invalidate();
    }

    public void setSamples(List<FpsSessionStore.Sample> samples, float panelMaxHz) {
        if (samples == null || samples.isEmpty()) {
            this.points = new float[0];
            this.maxScaleHz = normalizeCeiling(panelMaxHz);
            invalidate();
            return;
        }
        // Downsample very long recorded sessions (> 240 points) cleanly while preserving drops
        int n = samples.size();
        int maxPts = compactHud ? 56 : 180;
        if (n <= maxPts) {
            float[] arr = new float[n];
            float peak = panelMaxHz;
            for (int i = 0; i < n; i++) {
                float v = samples.get(i).effectivePlotValue();
                arr[i] = v;
                if (v > peak) peak = v;
            }
            this.points = arr;
            this.maxScaleHz = normalizeCeiling(peak);
        } else {
            float[] arr = new float[maxPts];
            float peak = panelMaxHz;
            float bucket = (float) n / maxPts;
            for (int i = 0; i < maxPts; i++) {
                int start = (int) (i * bucket);
                int end = Math.min(n, Math.max(start + 1, (int) ((i + 1) * bucket)));
                float minV = Float.MAX_VALUE;
                float sumV = 0f;
                for (int j = start; j < end; j++) {
                    float v = samples.get(j).effectivePlotValue();
                    sumV += v;
                    if (v < minV) minV = v;
                    if (v > peak) peak = v;
                }
                float avgV = sumV / (end - start);
                // Bias slightly toward frame drops so stutters stay visibly honest
                arr[i] = (minV * 0.45f) + (avgV * 0.55f);
            }
            this.points = arr;
            this.maxScaleHz = normalizeCeiling(peak);
        }
        invalidate();
    }

    private static float normalizeCeiling(float hz) {
        if (hz > 150f) return 180f;
        if (hz > 128f) return 144f;
        if (hz > 95f) return 120f;
        if (hz > 65f) return 90f;
        return 60f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 4 || h <= 4) return;

        float d = getResources().getDisplayMetrics().density;
        float padTop = compactHud ? (3f * d) : (10f * d);
        float padBottom = compactHud ? (3f * d) : (12f * d);
        float padLeft = compactHud ? (2f * d) : (4f * d);
        float padRight = compactHud ? (2f * d) : (42f * d);
        float plotW = Math.max(1f, w - padLeft - padRight);
        float plotH = Math.max(1f, h - padTop - padBottom);

        // Reference dashed grid lines
        float[] refMarks = compactHud
                ? new float[]{60f, maxScaleHz}
                : (maxScaleHz >= 120f ? new float[]{0f, 60f, 90f, maxScaleHz} : new float[]{0f, 30f, 60f, maxScaleHz});
        for (float mark : refMarks) {
            if (mark > maxScaleHz + 0.5f) continue;
            float y = padTop + plotH * (1f - (mark / maxScaleHz));
            canvas.drawLine(padLeft, y, padLeft + plotW, y, gridPaint);
            if (!compactHud) {
                String txt = String.valueOf(Math.round(mark));
                canvas.drawText(txt, padLeft + plotW + (11f * d), y + (3.5f * d), labelPaint);
            }
        }

        if (points.length == 0) {
            if (!compactHud) {
                String empty = "等待采样数据...";
                float tw = labelPaint.measureText(empty);
                canvas.drawText(empty, padLeft + (plotW - tw) * 0.5f, padTop + plotH * 0.5f, labelPaint);
            }
            return;
        }

        // Update vertical area gradient only when height or color changes
        if (lastGradHeight != h || lastGradColor != accentColor) {
            lastGradHeight = h;
            lastGradColor = accentColor;
            int topColor = (accentColor & 0x00FFFFFF) | (compactHud ? 0x44000000 : 0x3D000000);
            int botColor = (accentColor & 0x00FFFFFF) | 0x04000000;
            fillPaint.setShader(new LinearGradient(
                    0f, padTop, 0f, padTop + plotH, topColor, botColor, Shader.TileMode.CLAMP));
        }

        linePath.reset();
        fillPath.reset();

        int n = points.length;
        float stepX = (n > 1) ? (plotW / (n - 1)) : plotW;
        float lastX = padLeft;
        float lastY = padTop + plotH;

        for (int i = 0; i < n; i++) {
            float clamped = Math.max(0f, Math.min(maxScaleHz, points[i]));
            float x = (n == 1) ? (padLeft + plotW) : (padLeft + i * stepX);
            float y = padTop + plotH * (1f - (clamped / maxScaleHz));
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, padTop + plotH);
                fillPath.lineTo(x, y);
            } else {
                // Smooth midpoint quad curve to avoid jagged stairsteps without overshooting
                float midX = (lastX + x) * 0.5f;
                float midY = (lastY + y) * 0.5f;
                linePath.quadTo(lastX, lastY, midX, midY);
                fillPath.quadTo(lastX, lastY, midX, midY);
            }
            lastX = x;
            lastY = y;
        }
        if (n > 1) {
            linePath.lineTo(lastX, lastY);
            fillPath.lineTo(lastX, lastY);
        } else {
            linePath.moveTo(padLeft, lastY);
            linePath.lineTo(padLeft + plotW, lastY);
            fillPath.moveTo(padLeft, padTop + plotH);
            fillPath.lineTo(padLeft, lastY);
            fillPath.lineTo(padLeft + plotW, lastY);
        }
        fillPath.lineTo(lastX, padTop + plotH);
        fillPath.close();

        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(linePath, linePaint);

        // Live endpoint dot
        float dotR = (compactHud ? 2.2f : 3.5f) * d;
        canvas.drawCircle(lastX, lastY, dotR * 2.0f, dotHaloPaint);
        canvas.drawCircle(lastX, lastY, dotR, dotPaint);
    }
}
