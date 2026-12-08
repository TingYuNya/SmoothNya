package com.hzlock.coloros;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Lightweight native motion utilities following exponential deceleration curves,
 * cancelable transitions, uniform-only scaling (zero text stretching), and
 * automatic respect for Android's system reduced-motion setting.
 */
public final class MotionKit {

    // Crisp start (21.5% progress in first 16ms frame) with silky landing
    public static final Interpolator EXPO_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    // Clean, shorter exit acceleration
    public static final Interpolator ACCEL_OUT = new PathInterpolator(0.4f, 0f, 1f, 1f);
    // Snappy release settle
    public static final Interpolator TACTILE_RELEASE = new PathInterpolator(0.18f, 1f, 0.32f, 1f);

    private static final int TAG_NUMBER_ANIM = 0x534E0001;
    private static final int TAG_COLOR_ANIM = 0x534E0002;
    private static final int TAG_VIS_TARGET = 0x534E0003;

    private MotionKit() {}

    public static boolean isReducedMotion(Context ctx) {
        if (ctx == null) return false;
        try {
            float scale = Settings.Global.getFloat(
                    ctx.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f);
            return scale <= 0.01f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Tactile uniform press-down and release feedback.
     * In reduced-motion mode, skips scale transform and uses subtle alpha feedback only.
     */
    public static void attachPressFeedback(View view, float pressedScale) {
        view.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            boolean reduced = isReducedMotion(v.getContext());
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                if (reduced) {
                    v.animate().alpha(0.78f).setDuration(80).start();
                } else {
                    v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .setDuration(85)
                            .setInterpolator(EXPO_OUT)
                            .start();
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                if (reduced) {
                    v.animate().alpha(1f).setDuration(120).start();
                } else {
                    v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(180)
                            .setInterpolator(TACTILE_RELEASE)
                            .start();
                }
            }
            return false;
        });
    }

    /**
     * One-time subtle staggered card entrance on initial screen mount.
     */
    public static void animateInitialEntrance(View[] views, Context ctx) {
        if (views == null || views.length == 0) return;
        boolean reduced = isReducedMotion(ctx);
        float density = ctx.getResources().getDisplayMetrics().density;
        float offsetPx = 12f * density;
        for (int i = 0; i < views.length; i++) {
            View v = views[i];
            if (v == null) continue;
            v.animate().cancel();
            if (reduced) {
                v.setAlpha(0f);
                v.setTranslationY(0f);
                v.animate()
                        .alpha(1f)
                        .setDuration(140)
                        .setStartDelay(i * 15L)
                        .start();
            } else {
                v.setAlpha(0f);
                v.setTranslationY(offsetPx);
                v.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(270)
                        .setStartDelay(i * 28L)
                        .setInterpolator(EXPO_OUT)
                        .start();
            }
        }
    }

    /**
     * Smooth, uniform-scale layout settle on foldable fold/unfold, rotation, or split-screen resize.
     * Never animates container width/height or non-uniform scale, preventing clipping & text stretching.
     * Fully interruptible if the user rapidly folds/unfolds.
     */
    public static void animateFoldOrResizeSettle(View[] views, Context ctx) {
        if (views == null || views.length == 0) return;
        boolean reduced = isReducedMotion(ctx);
        float density = ctx.getResources().getDisplayMetrics().density;
        float dy = 8f * density;
        for (int i = 0; i < views.length; i++) {
            View v = views[i];
            if (v == null || v.getVisibility() != View.VISIBLE) continue;
            v.animate().cancel();
            if (reduced) {
                v.setAlpha(0.84f);
                v.setScaleX(1f);
                v.setScaleY(1f);
                v.setTranslationY(0f);
                v.animate()
                        .alpha(1f)
                        .setDuration(140)
                        .start();
            } else {
                v.setAlpha(0.76f);
                v.setScaleX(0.982f);
                v.setScaleY(0.982f);
                v.setTranslationY(dy);
                v.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(235)
                        .setStartDelay(i * 22L)
                        .setInterpolator(EXPO_OUT)
                        .start();
            }
        }
    }

    /**
     * Smooth numeric roll for live Hz readout (e.g. 60 -> 120) with subtle uniform pulse.
     */
    public static void animateHzNumber(final TextView tv, int fromHz, final int toHz) {
        if (tv == null) return;
        Object prev = tv.getTag(TAG_NUMBER_ANIM);
        if (prev instanceof ValueAnimator) {
            ((ValueAnimator) prev).cancel();
        }
        if (fromHz <= 0 || fromHz == toHz || isReducedMotion(tv.getContext())) {
            tv.setText(String.valueOf(toHz));
            return;
        }
        ValueAnimator va = ValueAnimator.ofInt(fromHz, toHz);
        va.setDuration(210);
        va.setInterpolator(EXPO_OUT);
        va.addUpdateListener(a -> tv.setText(String.valueOf((int) a.getAnimatedValue())));
        tv.setTag(TAG_NUMBER_ANIM, va);
        va.start();

        tv.animate().cancel();
        tv.setScaleX(0.95f);
        tv.setScaleY(0.95f);
        tv.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200)
                .setInterpolator(EXPO_OUT)
                .start();
    }

    /**
     * Crisp uniform pop for selected checkmark badge or updated counter pill.
     */
    public static void animatePop(View view) {
        if (view == null) return;
        view.animate().cancel();
        if (isReducedMotion(view.getContext())) {
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setAlpha(0.5f);
            view.animate().alpha(1f).setDuration(130).start();
            return;
        }
        view.setScaleX(0.76f);
        view.setScaleY(0.76f);
        view.setAlpha(0.4f);
        view.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(210)
                .setInterpolator(EXPO_OUT)
                .start();
    }

    /**
     * Interruptible show/hide transition with no bare delayed hide timers.
     */
    public static void setVisibleAnimated(final View view, final boolean show) {
        if (view == null) return;
        Object curTarget = view.getTag(TAG_VIS_TARGET);
        if (curTarget instanceof Boolean && ((Boolean) curTarget) == show) {
            if (show && view.getVisibility() == View.VISIBLE && view.getAlpha() >= 0.99f) return;
            if (!show && view.getVisibility() == View.GONE) return;
        }
        view.setTag(TAG_VIS_TARGET, show);
        view.animate().cancel();
        boolean reduced = isReducedMotion(view.getContext());
        float dy = reduced ? 0f : (-6f * view.getResources().getDisplayMetrics().density);

        if (show) {
            if (view.getVisibility() != View.VISIBLE) {
                view.setAlpha(0f);
                view.setTranslationY(dy);
                view.setVisibility(View.VISIBLE);
            }
            view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(reduced ? 130 : 210)
                    .setInterpolator(EXPO_OUT)
                    .setListener(null)
                    .start();
        } else {
            if (view.getVisibility() == View.GONE) return;
            final boolean[] cancelled = {false};
            view.animate()
                    .alpha(0f)
                    .translationY(dy)
                    .setDuration(reduced ? 110 : 145)
                    .setInterpolator(ACCEL_OUT)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationCancel(Animator animation) {
                            cancelled[0] = true;
                        }

                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (!cancelled[0]) {
                                view.setVisibility(View.GONE);
                                view.setAlpha(1f);
                                view.setTranslationY(0f);
                            }
                        }
                    })
                    .start();
        }
    }

    public static void animateTextColor(final TextView tv, int fromColor, int toColor) {
        if (tv == null || fromColor == toColor) return;
        Object prev = tv.getTag(TAG_COLOR_ANIM);
        if (prev instanceof ValueAnimator) {
            ((ValueAnimator) prev).cancel();
        }
        if (isReducedMotion(tv.getContext())) {
            tv.setTextColor(toColor);
            return;
        }
        ValueAnimator va = ValueAnimator.ofObject(new ArgbEvaluator(), fromColor, toColor);
        va.setDuration(190);
        va.setInterpolator(EXPO_OUT);
        va.addUpdateListener(a -> tv.setTextColor((int) a.getAnimatedValue()));
        tv.setTag(TAG_COLOR_ANIM, va);
        va.start();
    }
}
