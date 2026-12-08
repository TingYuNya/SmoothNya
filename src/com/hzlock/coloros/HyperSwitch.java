package com.hzlock.coloros;

import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Checkable;

/**
 * Custom pill toggle switch styled after Xiaomi HyperOS / MIUIX System Settings.
 */
public class HyperSwitch extends View implements Checkable {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(HyperSwitch view, boolean isChecked);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final ArgbEvaluator colorEval = new ArgbEvaluator();

    private int colorTrackOff = 0xFFE2E4E9;
    private int colorTrackOn = 0xFF3482FF;
    private int colorThumb = Color.WHITE;
    private boolean darkMode = false;

    private boolean checked = false;
    private float progress = 0f;
    private ObjectAnimator animator;
    private OnCheckedChangeListener listener;

    public HyperSwitch(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
        setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            toggle();
        });
        applyShadow();
    }

    public void setTheme(boolean dark, int accentColor) {
        this.darkMode = dark;
        this.colorTrackOn = accentColor;
        this.colorTrackOff = dark ? 0xFF3A3A3D : 0xFFE2E4E9;
        this.colorThumb = Color.WHITE;
        applyShadow();
        invalidate();
    }

    private void applyShadow() {
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        if (!darkMode) {
            thumbPaint.setShadowLayer(dp(2.5f), 0f, dp(1f), 0x26000000);
        } else {
            thumbPaint.clearShadowLayer();
        }
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        this.listener = l;
    }

    @Override
    public boolean isChecked() {
        return checked;
    }

    @Override
    public void setChecked(boolean checked) {
        setChecked(checked, true);
    }

    public void setChecked(boolean checked, boolean animate) {
        if (this.checked == checked && (!animate || progress == (checked ? 1f : 0f))) {
            return;
        }
        this.checked = checked;
        float target = checked ? 1f : 0f;
        if (animator != null) {
            animator.cancel();
        }
        if (animate && isAttachedToWindow()) {
            animator = ObjectAnimator.ofFloat(this, "progress", progress, target);
            animator.setDuration(190);
            animator.setInterpolator(new DecelerateInterpolator(1.6f));
            animator.start();
        } else {
            progress = target;
            invalidate();
        }
        if (listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    @Override
    public void toggle() {
        setChecked(!checked, true);
    }

    @SuppressWarnings("unused")
    public void setProgress(float value) {
        this.progress = Math.max(0f, Math.min(1f, value));
        invalidate();
    }

    @SuppressWarnings("unused")
    public float getProgress() {
        return progress;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = Math.round(dp(50f));
        int h = Math.round(dp(30f));
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float pad = dp(1f);
        trackRect.set(pad, pad, w - pad, h - pad);
        float radius = trackRect.height() / 2f;

        int trackColor = (int) colorEval.evaluate(progress, colorTrackOff, colorTrackOn);
        trackPaint.setColor(trackColor);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // Subtle thumb elongation mid-transition (HyperOS / MIUIX SlidingButton feel)
        float inset = dp(3.5f);
        float baseDiameter = trackRect.height() - inset * 2f;
        float stretch = (float) Math.sin(progress * Math.PI) * dp(2.2f);
        float thumbW = baseDiameter + stretch;
        float travel = trackRect.width() - inset * 2f - thumbW;
        float left = trackRect.left + inset + travel * progress;
        float top = trackRect.top + inset;
        thumbRect.set(left, top, left + thumbW, top + baseDiameter);

        thumbPaint.setColor(colorThumb);
        canvas.drawRoundRect(thumbRect, baseDiameter / 2f, baseDiameter / 2f, thumbPaint);
    }
}
