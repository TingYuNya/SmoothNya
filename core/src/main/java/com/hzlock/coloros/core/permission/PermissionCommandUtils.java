package com.hzlock.coloros.core.permission;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Shared validation, escaping, and ContentResolver helpers for permission backends.
 */
final class PermissionCommandUtils {
    static final long DEFAULT_TIMEOUT_MS = 5_000L;
    static final long MIN_TIMEOUT_MS = 50L;
    static final long MAX_TIMEOUT_MS = 120_000L;
    static final int MAX_STDOUT_BYTES = 256 * 1024;
    static final int MAX_STDERR_BYTES = 32 * 1024;

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");
    private static final Pattern SETTING_KEY_PATTERN =
            Pattern.compile("^[a-zA-Z0-9._:/-]+$");

    private PermissionCommandUtils() {}

    static long normalizeTimeoutMs(long timeoutMs) {
        if (timeoutMs <= 0L) {
            return DEFAULT_TIMEOUT_MS;
        }
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, timeoutMs));
    }

    static boolean isValidPackageName(String packageName) {
        return packageName != null && PACKAGE_NAME_PATTERN.matcher(packageName).matches();
    }

    static boolean isValidSettingKey(String key) {
        return key != null && !key.isEmpty() && key.length() <= 192 && SETTING_KEY_PATTERN.matcher(key).matches();
    }

    static String shellSingleQuote(String raw) {
        if (raw == null) {
            return "''";
        }
        return "'" + raw.replace("'", "'\"'\"'") + "'";
    }

    static String buildSettingsGetCommand(SettingNamespace namespace, String key) {
        return "settings get " + namespace.getCliName() + " " + key;
    }

    static String buildSettingsPutCommand(SettingNamespace namespace, String key, String value) {
        return "settings put " + namespace.getCliName() + " " + key + " " + shellSingleQuote(value);
    }

    static String buildSettingsDeleteCommand(SettingNamespace namespace, String key) {
        return "settings delete " + namespace.getCliName() + " " + key;
    }

    static String buildGrantWriteSecureSettingsCommand(String packageName) {
        return "pm grant " + packageName + " android.permission.WRITE_SECURE_SETTINGS";
    }

    static ExecResult parseSettingsGetOutput(BackendId backendId, ExecResult raw) {
        if (raw == null) {
            return ExecResult.failure(backendId, "Null shell result for settings get", 0L);
        }
        if (!raw.isOk()) {
            return raw;
        }
        String trimmed = raw.getStdout().trim();
        if ("null".equals(trimmed)) {
            return ExecResult.settingAbsent(backendId, raw.getDurationMs());
        }
        return ExecResult.settingFound(backendId, trimmed, raw.getDurationMs());
    }

    static ExecResult readViaContentResolver(
            BackendId backendId,
            Context context,
            SettingNamespace namespace,
            String key) {
        long start = System.nanoTime();
        if (context == null) {
            return ExecResult.failure(backendId, "Context is null", elapsedMs(start));
        }
        if (namespace == null || !isValidSettingKey(key)) {
            return ExecResult.failure(backendId, "Invalid namespace or setting key", elapsedMs(start));
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return ExecResult.failure(backendId, "ContentResolver is unavailable", elapsedMs(start));
        }
        try {
            String value = switch (namespace) {
                case SYSTEM -> Settings.System.getString(resolver, key);
                case SECURE -> Settings.Secure.getString(resolver, key);
                case GLOBAL -> Settings.Global.getString(resolver, key);
            };
            long elapsed = elapsedMs(start);
            if (value == null) {
                return ExecResult.settingAbsent(backendId, elapsed);
            }
            return ExecResult.settingFound(backendId, value, elapsed);
        } catch (Throwable t) {
            return ExecResult.failure(
                    backendId,
                    "ContentResolver read failed for " + namespace.getCliName() + "/" + key + ": " + t.getMessage(),
                    elapsedMs(start));
        }
    }

    static ExecResult writeViaContentResolver(
            BackendId backendId,
            Context context,
            SettingNamespace namespace,
            String key,
            String value) {
        long start = System.nanoTime();
        if (context == null) {
            return ExecResult.failure(backendId, "Context is null", elapsedMs(start));
        }
        if (namespace == null || !isValidSettingKey(key)) {
            return ExecResult.failure(backendId, "Invalid namespace or setting key", elapsedMs(start));
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return ExecResult.failure(backendId, "ContentResolver is unavailable", elapsedMs(start));
        }
        try {
            boolean ok = switch (namespace) {
                case SYSTEM -> Settings.System.putString(resolver, key, value);
                case SECURE -> Settings.Secure.putString(resolver, key, value);
                case GLOBAL -> Settings.Global.putString(resolver, key, value);
            };
            long elapsed = elapsedMs(start);
            if (ok) {
                return ExecResult.success(backendId, value != null ? value : "", elapsed);
            }
            return ExecResult.failure(
                    backendId,
                    "Settings provider returned false writing " + namespace.getCliName() + "/" + key,
                    elapsed);
        } catch (Throwable t) {
            return ExecResult.failure(
                    backendId,
                    "ContentResolver write failed for " + namespace.getCliName() + "/" + key + ": " + t.getMessage(),
                    elapsedMs(start));
        }
    }

    static ExecResult deleteViaContentResolver(
            BackendId backendId,
            Context context,
            SettingNamespace namespace,
            String key) {
        long start = System.nanoTime();
        if (context == null) {
            return ExecResult.failure(backendId, "Context is null", elapsedMs(start));
        }
        if (namespace == null || !isValidSettingKey(key)) {
            return ExecResult.failure(backendId, "Invalid namespace or setting key", elapsedMs(start));
        }
        ContentResolver resolver = context.getContentResolver();
        if (resolver == null) {
            return ExecResult.failure(backendId, "ContentResolver is unavailable", elapsedMs(start));
        }
        try {
            Uri uri = switch (namespace) {
                case SYSTEM -> Settings.System.CONTENT_URI;
                case SECURE -> Settings.Secure.CONTENT_URI;
                case GLOBAL -> Settings.Global.CONTENT_URI;
            };
            int deleted = resolver.delete(uri, "name=?", new String[]{key});
            long elapsed = elapsedMs(start);
            return ExecResult.success(backendId, Integer.toString(deleted), elapsed);
        } catch (Throwable t) {
            // Some OEM SettingsProviders reject delete() and only accept putString(null).
            try {
                boolean cleared = switch (namespace) {
                    case SYSTEM -> Settings.System.putString(resolver, key, null);
                    case SECURE -> Settings.Secure.putString(resolver, key, null);
                    case GLOBAL -> Settings.Global.putString(resolver, key, null);
                };
                long elapsed = elapsedMs(start);
                if (cleared) {
                    return ExecResult.success(backendId, "cleared_null", elapsed);
                }
                return ExecResult.failure(
                        backendId,
                        "Delete fallback failed for " + namespace.getCliName() + "/" + key,
                        elapsed);
            } catch (Throwable fallbackError) {
                return ExecResult.failure(
                        backendId,
                        "Delete failed for " + namespace.getCliName() + "/" + key + ": " + fallbackError.getMessage(),
                        elapsedMs(start));
            }
        }
    }

    static String drainStreamBounded(InputStream stream, int maxCaptureBytes) {
        if (stream == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        try (InputStream is = stream) {
            int n;
            while ((n = is.read(buf)) != -1) {
                int remaining = maxCaptureBytes - out.size();
                if (remaining > 0) {
                    out.write(buf, 0, Math.min(n, remaining));
                }
                // Keep draining past capture limit to prevent child process pipe deadlock.
            }
        } catch (IOException ignored) {
            // Stream closed on timeout or process exit.
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
