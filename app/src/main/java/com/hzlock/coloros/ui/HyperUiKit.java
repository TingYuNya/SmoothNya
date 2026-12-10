package com.hzlock.coloros.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.text.TextUtils;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.hzlock.coloros.HyperSwitch;
import com.hzlock.coloros.MotionKit;
import com.hzlock.coloros.R;

/**
 * Reusable Xiaomi HyperOS 2 design system kit shared across SmoothNya v2.0.0 platform surfaces.
 * Matches {@link com.hzlock.coloros.MainActivity} and {@link com.hzlock.coloros.AppRulesActivity}
 * identically across day/OLED-black night modes and API 28–37 edge-to-edge system bars + cutouts.
 */
public final class HyperUiKit {

    private HyperUiKit() {}

    /**
     * Immutable HyperOS 2 day / OLED-black night color palette.
     */
    public static final class Palette {
        public final boolean darkMode;
        public final int bg;
        public final int card;
        public final int subTile;
        public final int subTileActive;
        public final int textPrimary;
        public final int textSecondary;
        public final int sectionHeader;
        public final int accent;
        public final int accentSoft;
        public final int green;
        public final int greenSoft;
        public final int amberBg;
        public final int amberText;
        public final int red;
        public final int redSoft;
        public final int infoBg;
        public final int infoText;
        public final int pillInactive;
        public final int chipInactive;
        public final int divider;
        public final int ripple;
        public final int ringStroke;

        private Palette(boolean darkMode) {
            this.darkMode = darkMode;
            if (darkMode) {
                this.bg = 0xFF000000;
                this.card = 0xFF1A1A1A;
                this.subTile = 0xFF242426;
                this.subTileActive = 0xFF142640;
                this.textPrimary = 0xFFF2F2F2;
                this.textSecondary = 0xFF8E8E93;
                this.sectionHeader = 0xFF8E8E93;
                this.accent = 0xFF3B86FF;
                this.accentSoft = 0x293B86FF;
                this.green = 0xFF34D399;
                this.greenSoft = 0x2434D399;
                this.amberBg = 0xFF2E2212;
                this.amberText = 0xFFFBBF24;
                this.red = 0xFFF87171;
                this.redSoft = 0x29EF4444;
                this.infoBg = 0xFF1B2432;
                this.infoText = 0xFF93C5FD;
                this.pillInactive = 0xFF262629;
                this.chipInactive = 0xFF1F1F22;
                this.divider = 0xFF2A2A2D;
                this.ripple = 0x1AFFFFFF;
                this.ringStroke = 0xFF4C4C52;
            } else {
                this.bg = 0xFFF7F7F7;
                this.card = 0xFFFFFFFF;
                this.subTile = 0xFFF5F6F8;
                this.subTileActive = 0xFFEBF3FF;
                this.textPrimary = 0xFF191919;
                this.textSecondary = 0xFF787878;
                this.sectionHeader = 0xFF7D7D7D;
                this.accent = 0xFF3482FF;
                this.accentSoft = 0x1A3482FF;
                this.green = 0xFF16A34A;
                this.greenSoft = 0x1816A34A;
                this.amberBg = 0xFFFFF4E5;
                this.amberText = 0xFFB45309;
                this.red = 0xFFDC2626;
                this.redSoft = 0x1ADC2626;
                this.infoBg = 0xFFEFF6FF;
                this.infoText = 0xFF2563EB;
                this.pillInactive = 0xFFF1F2F4;
                this.chipInactive = 0xFFECEEF2;
                this.divider = 0xFFEDEDEF;
                this.ripple = 0x12000000;
                this.ringStroke = 0xFFCFD3DC;
            }
        }

        public static Palette from(Context context) {
            int uiMode = context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            return new Palette(uiMode == Configuration.UI_MODE_NIGHT_YES);
        }
    }

    /**
     * Safe system bar + display cutout insets delivered across API 28–37.
     */
    public static final class SafeInsets {
        public final int top;
        public final int bottom;
        public final int left;
        public final int right;

        public SafeInsets(int top, int bottom, int left, int right) {
            this.top = top;
            this.bottom = bottom;
            this.left = left;
            this.right = right;
        }
    }

    public interface SafeInsetsListener {
        void onSafeInsets(SafeInsets insets);
    }

    public static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static float dpf(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    @SuppressWarnings("deprecation")
    public static void configureSystemBars(Activity activity, boolean darkMode) {
        Window window = activity.getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                decor.setSystemUiVisibility(flags);
            }
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        }
        try {
            if (Build.VERSION.SDK_INT >= 29 && Build.VERSION.SDK_INT < 35) {
                window.setStatusBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.setNavigationBarContrastEnforced(false);
            }
        } catch (Throwable ignored) {}
        applySystemBarAppearance(activity, darkMode);
    }

    @SuppressWarnings("deprecation")
    public static void applySystemBarAppearance(Activity activity, boolean darkMode) {
        Window window = activity.getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = null;
            try {
                controller = window.getInsetsController();
            } catch (Throwable ignored) {}
            if (controller == null) {
                View decor = window.getDecorView();
                if (decor != null) {
                    try {
                        controller = decor.getWindowInsetsController();
                    } catch (Throwable ignored) {}
                }
            }
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(darkMode ? 0 : mask, mask);
            }
        } else {
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                if (!darkMode) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    public static void attachSafeInsets(View rootView, SafeInsetsListener listener) {
        if (rootView == null || listener == null) return;
        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            SafeInsets safe;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets s = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safe = new SafeInsets(s.top, s.bottom, s.left, s.right);
            } else {
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                @SuppressWarnings("deprecation")
                int left = insets.getSystemWindowInsetLeft();
                @SuppressWarnings("deprecation")
                int right = insets.getSystemWindowInsetRight();
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    top = Math.max(top, cutout.getSafeInsetTop());
                    bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                    left = Math.max(left, cutout.getSafeInsetLeft());
                    right = Math.max(right, cutout.getSafeInsetRight());
                }
                safe = new SafeInsets(top, bottom, left, right);
            }
            listener.onSafeInsets(safe);
            return insets;
        });
    }

    @SuppressWarnings("deprecation")
    public static Display getActiveDisplaySafe(Activity activity) {
        if (activity == null) return null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Display d = activity.getDisplay();
                if (d != null) return d;
            } catch (Throwable ignored) {}
        }
        try {
            DisplayManager dm = (DisplayManager) activity.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) return d;
            }
        } catch (Throwable ignored) {}
        try {
            if (activity.getWindowManager() != null) {
                return activity.getWindowManager().getDefaultDisplay();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static void launchSubActivity(Activity caller, Class<?> targetActivity) {
        caller.startActivity(new Intent(caller, targetActivity));
        if (Build.VERSION.SDK_INT < 34 && !MotionKit.isReducedMotion(caller)) {
            applyLegacyOpenTransition(caller);
        }
    }

    public static void applySubActivityCreateTransition(Activity activity) {
        if (Build.VERSION.SDK_INT >= 34 && !MotionKit.isReducedMotion(activity)) {
            Api34TransitionHelper.applyOpenAndClose(activity);
        }
    }

    public static void applySubActivityFinishTransition(Activity activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            Api34TransitionHelper.applyClose(activity, !MotionKit.isReducedMotion(activity));
        } else if (!MotionKit.isReducedMotion(activity)) {
            applyLegacyCloseTransition(activity);
        }
    }

    @SuppressWarnings("deprecation")
    private static void applyLegacyOpenTransition(Activity activity) {
        activity.overridePendingTransition(R.anim.hyper_slide_in_right, R.anim.hyper_slide_out_left);
    }

    @SuppressWarnings("deprecation")
    private static void applyLegacyCloseTransition(Activity activity) {
        activity.overridePendingTransition(R.anim.hyper_slide_in_left, R.anim.hyper_slide_out_right);
    }

    private static final class Api34TransitionHelper {
        static void applyOpenAndClose(Activity activity) {
            if (Build.VERSION.SDK_INT >= 34) {
                activity.overrideActivityTransition(
                        Activity.OVERRIDE_TRANSITION_OPEN,
                        R.anim.hyper_slide_in_right,
                        R.anim.hyper_slide_out_left);
                activity.overrideActivityTransition(
                        Activity.OVERRIDE_TRANSITION_CLOSE,
                        R.anim.hyper_slide_in_left,
                        R.anim.hyper_slide_out_right);
            }
        }

        static void applyClose(Activity activity, boolean animate) {
            if (Build.VERSION.SDK_INT >= 34) {
                if (animate) {
                    activity.overrideActivityTransition(
                            Activity.OVERRIDE_TRANSITION_CLOSE,
                            R.anim.hyper_slide_in_left,
                            R.anim.hyper_slide_out_right);
                } else {
                    activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
                }
            }
        }
    }

    public static GradientDrawable roundBg(
            Context ctx, int fillColor, int radiusDp, float strokeWidthDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dpf(ctx, radiusDp));
        if (strokeWidthDp > 0f) {
            d.setStroke(Math.max(1, Math.round(dpf(ctx, strokeWidthDp))), strokeColor);
        }
        return d;
    }

    public static Drawable rippleRounded(
            Context ctx,
            int rippleColor,
            int fillColor,
            int radiusDp,
            float strokeWidthDp,
            int strokeColor) {
        GradientDrawable content = roundBg(ctx, fillColor, radiusDp, strokeWidthDp, strokeColor);
        GradientDrawable mask = roundBg(ctx, Color.WHITE, radiusDp, 0f, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static Drawable hyperRowRipple(Context ctx, Palette p, boolean topRound, boolean bottomRound) {
        float r = dpf(ctx, 20);
        float[] radii = new float[]{
                topRound ? r : 0, topRound ? r : 0,
                topRound ? r : 0, topRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0,
                bottomRound ? r : 0, bottomRound ? r : 0
        };
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radii);
        return new RippleDrawable(ColorStateList.valueOf(p.ripple), null, mask);
    }

    public static LinearLayout createHyperCard(Context ctx, Palette p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(ctx, p.card, 20, 0f, 0));
        return card;
    }

    public static TextView createSectionHeader(Context ctx, Palette p, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(p.sectionHeader);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(ctx, 14);
        lp.topMargin = dp(ctx, 6);
        lp.bottomMargin = dp(ctx, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static LinearLayout.LayoutParams cardMargin(Context ctx, int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, topDp);
        lp.bottomMargin = dp(ctx, bottomDp);
        return lp;
    }

    public static View createHairlineDivider(Context ctx, Palette p, int horizontalInsetDp) {
        View v = new View(ctx);
        v.setBackgroundColor(p.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(dpf(ctx, 0.6f))));
        lp.leftMargin = dp(ctx, horizontalInsetDp);
        lp.rightMargin = dp(ctx, horizontalInsetDp);
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * Builds a HyperOS 2 pinned top bar with back navigation icon, title, and optional right badge.
     */
    public static LinearLayout createTopBar(
            Activity activity, Palette p, String title, TextView rightBadge) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 16), dp(activity, 6));
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 52)));

        ImageView btnBack = new ImageView(activity);
        btnBack.setImageResource(R.drawable.ic_hyper_back);
        btnBack.setColorFilter(p.textPrimary);
        btnBack.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnBack.setPadding(dp(activity, 10), dp(activity, 10), dp(activity, 10), dp(activity, 10));
        btnBack.setBackground(rippleRounded(activity, p.ripple, Color.TRANSPARENT, 20, 0f, 0));
        btnBack.setClickable(true);
        btnBack.setFocusable(true);
        btnBack.setContentDescription("返回");
        btnBack.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            activity.finish();
        });
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40));
        backLp.rightMargin = dp(activity, 4);
        bar.addView(btnBack, backLp);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title);
        tvTitle.setTextSize(18);
        tvTitle.setMaxLines(1);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(p.textPrimary);
        bar.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (rightBadge != null) {
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = dp(activity, 8);
            bar.addView(rightBadge, bLp);
        }
        return bar;
    }

    public static TextView createStatusPill(Context ctx, String text, int textColor, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(textColor);
        tv.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
        tv.setBackground(roundBg(ctx, bgColor, 14, 0f, 0));
        return tv;
    }

    public static void styleStatusPill(Context ctx, TextView tv, String text, int textColor, int bgColor) {
        if (tv == null) return;
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setBackground(roundBg(ctx, bgColor, 14, 0f, 0));
    }

    public static TextView createChip(
            Context ctx, Palette p, String label, boolean active, View.OnClickListener onClick) {
        TextView chip = new TextView(ctx);
        chip.setText(label);
        chip.setTextSize(12.5f);
        chip.setSingleLine(true);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setPadding(dp(ctx, 13), dp(ctx, 7), dp(ctx, 13), dp(ctx, 7));
        chip.setClickable(true);
        chip.setFocusable(true);
        styleChip(ctx, p, chip, active);
        MotionKit.attachPressFeedback(chip, 0.96f);
        if (onClick != null) {
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                onClick.onClick(v);
            });
        }
        return chip;
    }

    public static void styleChip(Context ctx, Palette p, TextView chip, boolean active) {
        if (chip == null) return;
        if (active) {
            chip.setTextColor(p.accent);
            chip.setBackground(roundBg(ctx, p.subTileActive, 16, 1.2f, p.accent));
        } else {
            chip.setTextColor(p.textSecondary);
            chip.setBackground(roundBg(ctx, p.chipInactive, 16, 0f, 0));
        }
    }

    public static TextView createActionButton(
            Context ctx,
            Palette p,
            String label,
            int textColor,
            int bgColor,
            int strokeColor,
            View.OnClickListener onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextSize(13.5f);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setTextColor(textColor);
        btn.setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11));
        btn.setBackground(rippleRounded(ctx, p.ripple, bgColor, 14, strokeColor != 0 ? 1f : 0f, strokeColor));
        btn.setClickable(true);
        btn.setFocusable(true);
        MotionKit.attachPressFeedback(btn, 0.97f);
        if (onClick != null) {
            btn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                onClick.onClick(v);
            });
        }
        return btn;
    }

    public static TextView addKeyValueRow(
            Context ctx, Palette p, LinearLayout parent, String key, String initialVal) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(ctx, 4);
        rLp.bottomMargin = dp(ctx, 4);
        row.setLayoutParams(rLp);

        TextView tvK = new TextView(ctx);
        tvK.setText(key);
        tvK.setTextSize(13);
        tvK.setTextColor(p.textSecondary);
        row.addView(tvK);

        TextView tvV = new TextView(ctx);
        tvV.setText(initialVal);
        tvV.setTextSize(13);
        tvV.setFontFeatureSettings("tnum");
        tvV.setGravity(Gravity.END);
        tvV.setTextColor(p.textPrimary);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vLp.leftMargin = dp(ctx, 12);
        row.addView(tvV, vLp);

        parent.addView(row);
        return tvV;
    }

    public static View createHyperChevronRow(
            Context ctx,
            Palette p,
            String title,
            String desc,
            String rightHint,
            View.OnClickListener onClick,
            boolean topRound,
            boolean bottomRound) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));
        row.setMinimumHeight(dp(ctx, 60));
        row.setBackground(hyperRowRipple(ctx, p, topRound, bottomRound));
        row.setClickable(true);
        row.setFocusable(true);
        if (onClick != null) {
            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                onClick.onClick(v);
            });
        }

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(ctx, 10);
        texts.setLayoutParams(tLp);

        TextView tvT = new TextView(ctx);
        tvT.setText(title);
        tvT.setTextSize(15.5f);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(p.textPrimary);
        texts.addView(tvT);

        if (desc != null && !desc.isEmpty()) {
            TextView tvD = new TextView(ctx);
            tvD.setText(desc);
            tvD.setTextSize(12.5f);
            tvD.setLineSpacing(dpf(ctx, 2), 1f);
            tvD.setTextColor(p.textSecondary);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(ctx, 3);
            texts.addView(tvD, dLp);
        }

        row.addView(texts);

        TextView tvHint = new TextView(ctx);
        tvHint.setText(rightHint != null ? rightHint : "");
        tvHint.setTextSize(13);
        tvHint.setMaxLines(1);
        tvHint.setTextColor(p.accent);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.rightMargin = dp(ctx, 4);
        row.addView(tvHint, hLp);

        ImageView ivArrow = new ImageView(ctx);
        ivArrow.setImageResource(R.drawable.ic_hyper_chevron);
        ivArrow.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)));
        row.addView(ivArrow);
        row.setTag(tvHint);
        return row;
    }

    public static View createHyperSwitchRow(
            Context ctx,
            Palette p,
            String title,
            String desc,
            HyperSwitch sw,
            boolean topRound,
            boolean bottomRound) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 18), dp(ctx, 14));
        row.setMinimumHeight(dp(ctx, 60));
        row.setBackground(hyperRowRipple(ctx, p, topRound, bottomRound));
        row.setClickable(true);
        row.setFocusable(true);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(ctx, 14);
        texts.setLayoutParams(tLp);

        TextView tvT = new TextView(ctx);
        tvT.setText(title);
        tvT.setTextSize(15.5f);
        tvT.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvT.setTextColor(p.textPrimary);
        texts.addView(tvT);

        if (desc != null && !desc.isEmpty()) {
            TextView tvD = new TextView(ctx);
            tvD.setText(desc);
            tvD.setTextSize(12.5f);
            tvD.setLineSpacing(dpf(ctx, 2), 1f);
            tvD.setTextColor(p.textSecondary);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(ctx, 3);
            texts.addView(tvD, dLp);
        }

        row.addView(texts);
        row.addView(sw);
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            sw.toggle();
        });
        return row;
    }

    public static TextView createNoticeBanner(Context ctx, String text, int textColor, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setLineSpacing(dpf(ctx, 2.5f), 1f);
        tv.setTextColor(textColor);
        tv.setBackground(roundBg(ctx, bgColor, 14, 0f, 0));
        tv.setPadding(dp(ctx, 13), dp(ctx, 10), dp(ctx, 13), dp(ctx, 10));
        return tv;
    }

    /**
     * Computes responsive horizontal padding so wide tablets/unfolded foldables center cleanly
     * at max 880dp–980dp while compact phones use 16dp edge margins.
     */
    public static int computeResponsiveSidePadPx(Context ctx, int liveWidthPx, SafeInsets insets) {
        int safeW = Math.max(1, liveWidthPx - insets.left - insets.right);
        float widthDp = safeW / ctx.getResources().getDisplayMetrics().density;
        int minPad;
        int maxContentPx;
        if (widthDp < 360f) {
            minPad = dp(ctx, 12);
            maxContentPx = safeW;
        } else if (widthDp < 600f) {
            minPad = dp(ctx, 16);
            maxContentPx = safeW;
        } else if (widthDp < 840f) {
            minPad = dp(ctx, 20);
            maxContentPx = dp(ctx, 880);
        } else {
            minPad = dp(ctx, 28);
            maxContentPx = dp(ctx, 980);
        }
        return Math.max(minPad, (safeW - maxContentPx) / 2);
    }
}
