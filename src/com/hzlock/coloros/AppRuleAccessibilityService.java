package com.hzlock.coloros;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Lightweight, privacy-safe event-driven foreground app watcher for Per-App Refresh Rate Rules.
 * - Zero background polling (driven exclusively by TYPE_WINDOW_STATE_CHANGED).
 * - canRetrieveWindowContent="false": cannot read any screen text, UI tree, or user input.
 * - Filters out system overlays, notification shade, and active IME windows to prevent flicker.
 */
public class AppRuleAccessibilityService extends AccessibilityService {

    private static volatile boolean sRunning = false;

    private static final Set<String> IGNORED_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.oplus.exsystemservice",
            "com.coloros.exsystemservice",
            "com.oplus.screenshot",
            "com.coloros.screenshot",
            "com.oplus.notificationmanager",
            "com.coloros.notificationmanager",
            "com.coloros.floatassistant",
            "com.oplus.gesture",
            "com.coloros.gesture",
            "com.oplus.wallpapers",
            "com.oplus.subsys",
            "com.oplus.games",
            "com.oplus.cosa",
            "com.oplus.smartsidebar",
            "com.coloros.smartsidebar",
            "com.oplus.screenrecorder",
            "com.coloros.screenrecorder",
            "com.oplus.stylus",
            "com.oplus.pencilengine",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller"
    ));

    private volatile String cachedImePackage;
    private long lastImeCheckMs = 0L;

    public static boolean isRunning() {
        return sRunning;
    }

    public static boolean isEnabledInSettings(Context ctx) {
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(enabled)) return false;
            String flatFull = new ComponentName(ctx, AppRuleAccessibilityService.class).flattenToString();
            String flatShort = new ComponentName(ctx, AppRuleAccessibilityService.class).flattenToShortString();
            for (String item : enabled.split(":")) {
                if (flatFull.equalsIgnoreCase(item) || flatShort.equalsIgnoreCase(item)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sRunning = true;
        RefreshController.resetAppliedCache();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null || pkgCs.length() == 0) {
            return;
        }
        String pkg = pkgCs.toString();
        if (shouldIgnore(pkg, event.getClassName())) {
            return;
        }
        RefreshController.onForegroundAppChanged(this, pkg);
    }

    private boolean shouldIgnore(String pkg, CharSequence classNameCs) {
        if (IGNORED_PACKAGES.contains(pkg)) {
            return true;
        }
        if (classNameCs != null) {
            String cls = classNameCs.toString();
            if (cls.startsWith("android.widget.Toast")
                    || cls.startsWith("android.inputmethodservice.")
                    || cls.startsWith("com.android.systemui.")
                    || cls.contains("VolumeDialog")
                    || cls.contains("SoftInputWindow")) {
                return true;
            }
        }
        String imePkg = getCurrentImePackage();
        return imePkg != null && imePkg.equals(pkg);
    }

    private String getCurrentImePackage() {
        long now = System.currentTimeMillis();
        if (now - lastImeCheckMs < 15_000L && cachedImePackage != null) {
            return cachedImePackage;
        }
        lastImeCheckMs = now;
        try {
            String ime = Settings.Secure.getString(
                    getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null) {
                int slash = ime.indexOf('/');
                cachedImePackage = (slash > 0) ? ime.substring(0, slash) : ime;
            }
        } catch (Throwable ignored) {}
        return cachedImePackage;
    }

    @Override
    public void onInterrupt() {
        // No continuous state to interrupt
    }

    @Override
    public boolean onUnbind(Intent intent) {
        sRunning = false;
        RefreshController.clearForegroundAppAndRestore(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        RefreshController.clearForegroundAppAndRestore(this);
        super.onDestroy();
    }
}
