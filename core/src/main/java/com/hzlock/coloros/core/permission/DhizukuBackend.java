package com.hzlock.coloros.core.permission;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tier-6 permission backend (priority 60): honest, tightly scoped Dhizuku Device Owner backend.
 *
 * <p>Verified directly against AOSP {@code DevicePolicyManagerService.java}:
 * Dhizuku executes under an unprivileged regular app UID ({@code u0_aXXX}), NOT Shell (UID 2000)
 * and NOT Root (UID 0). Consequently, this backend ONLY declares and exposes:
 * <ul>
 *   <li>{@link BackendCapability#READ_SETTINGS}</li>
 *   <li>{@link BackendCapability#DPM_GLOBAL_ALLOWLIST} (the 11 AOSP Device Owner Global keys,
 *       notably {@code adb_wifi_enabled} / {@code adb_enabled} for bootstrapping Wireless ADB)</li>
 * </ul>
 * It explicitly NEVER claims {@code WRITE_SYSTEM_SETTINGS}, {@code WRITE_SECURE_SETTINGS},
 * {@code WRITE_GLOBAL_SETTINGS}, {@code SHELL_EXEC}, {@code GAME_MODE_CMD},
 * {@code WM_DISPLAY_CONTROL}, {@code BINDER_SHELL_PROXY}, or {@code GRANT_SECURE_SETTINGS}.
 */
public final class DhizukuBackend implements PermissionBackend {

    public static final String DEFAULT_DHIZUKU_PACKAGE = "com.rosan.dhizuku";
    public static final String IDHIZUKU_DESCRIPTOR = "com.rosan.dhizuku.aidl.IDhizuku";
    public static final String PROVIDER_SUFFIX_PRIMARY = ".dhizuku_server.provider";
    public static final String PROVIDER_SUFFIX_LEGACY = ".server.provider";

    private static final int IDHIZUKU_TX_IS_PERMISSION_GRANTED = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int IDHIZUKU_TX_REMOTE_BINDER = IBinder.FIRST_CALL_TRANSACTION + 10;

    public static final String DISPLAY_NAME = "Dhizuku (Device Owner — Scoped Allowlist)";
    public static final String PURPOSE_DISCLOSURE =
            "Connects to an existing Dhizuku Device Owner provider strictly for AOSP-allowlisted "
                    + "DevicePolicyManager Global settings (such as adb_wifi_enabled to bootstrap Wireless ADB). "
                    + "Because Device Owner runs as an app UID rather than Shell/Root, it cannot write "
                    + "refresh-rate keys, run cmd game/wm, or grant WRITE_SECURE_SETTINGS.";

    /**
     * Exact 11-key AOSP {@code DevicePolicyManagerService.GLOBAL_SETTINGS_ALLOWLIST}.
     */
    public static final Set<String> DPM_GLOBAL_SETTINGS_ALLOWLIST;

    static {
        Set<String> keys = new HashSet<>();
        keys.add("adb_enabled");
        keys.add("adb_wifi_enabled");
        keys.add("auto_time");
        keys.add("auto_time_zone");
        keys.add("bluetooth_on");
        keys.add("data_roaming");
        keys.add("development_settings_enabled");
        keys.add("mode_ringer");
        keys.add("network_preference");
        keys.add("usb_mass_storage_enabled");
        keys.add("wifi_on");
        DPM_GLOBAL_SETTINGS_ALLOWLIST = Collections.unmodifiableSet(keys);
    }

    private static final Set<BackendCapability> CAPABILITIES = Collections.unmodifiableSet(
            EnumSet.of(BackendCapability.READ_SETTINGS, BackendCapability.DPM_GLOBAL_ALLOWLIST));

    /**
     * Discovery snapshot returned by probing the Device Owner / Dhizuku provider.
     */
    static final class ProbeInfo {
        final boolean providerPresent;
        final boolean connected;
        final boolean permissionGranted;
        final String ownerPackage;
        final String error;

        ProbeInfo(boolean providerPresent, boolean connected, boolean permissionGranted, String ownerPackage, String error) {
            this.providerPresent = providerPresent;
            this.connected = connected;
            this.permissionGranted = permissionGranted;
            this.ownerPackage = ownerPackage;
            this.error = error;
        }
    }

    interface DhizukuBridge {
        ProbeInfo probe(Context context);

        ProbeInfo initialize(Context context);

        boolean isAlive();

        ExecResult readSetting(Context context, SettingNamespace namespace, String key);

        ExecResult setAllowlistedGlobalSetting(Context context, String key, String value);

        void release();
    }

    private static final class AndroidDhizukuBridge implements DhizukuBridge {
        private volatile IBinder serviceBinder;
        private volatile ComponentName deviceOwnerAdmin;
        private volatile String ownerPackage;

        @Override
        public ProbeInfo probe(Context context) {
            if (context == null) {
                return new ProbeInfo(false, false, false, null, "Context is null");
            }
            // Per Dhizuku upstream audit: use isBinderAlive() rather than pingBinder() so a frozen
            // Dhizuku server process is not killed by Android's cached-app freezer.
            IBinder binder = this.serviceBinder;
            if (binder != null && binder.isBinderAlive()) {
                boolean granted = checkPermissionViaBinder(binder);
                return new ProbeInfo(true, granted, granted, ownerPackage,
                        granted ? null : "Dhizuku permission denied by server");
            }
            ComponentName owner = findDhizukuDeviceOwner(context);
            if (owner != null) {
                this.deviceOwnerAdmin = owner;
                this.ownerPackage = owner.getPackageName();
                return new ProbeInfo(true, false, false, ownerPackage, null);
            }
            if (isPackageInstalled(context, DEFAULT_DHIZUKU_PACKAGE)) {
                return new ProbeInfo(
                        false,
                        false,
                        false,
                        DEFAULT_DHIZUKU_PACKAGE,
                        "com.rosan.dhizuku is installed but not active as Device Owner");
            }
            return new ProbeInfo(false, false, false, null, "Dhizuku Device Owner provider not found");
        }

        @Override
        public ProbeInfo initialize(Context context) {
            ProbeInfo info = probe(context);
            if (info.connected) {
                return info;
            }
            if (!info.providerPresent || info.ownerPackage == null) {
                return info;
            }
            IBinder binder = fetchDhizukuBinder(context, info.ownerPackage);
            if (binder == null || !binder.isBinderAlive()) {
                return new ProbeInfo(
                        true,
                        false,
                        false,
                        info.ownerPackage,
                        "Failed to obtain live IDhizuku binder from " + info.ownerPackage);
            }
            this.serviceBinder = binder;
            boolean granted = checkPermissionViaBinder(binder);
            return new ProbeInfo(
                    true,
                    granted,
                    granted,
                    info.ownerPackage,
                    granted ? null : "Dhizuku client permission not granted for this app");
        }

        @Override
        public boolean isAlive() {
            IBinder binder = this.serviceBinder;
            return binder != null && binder.isBinderAlive();
        }

        @Override
        public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
            return PermissionCommandUtils.readViaContentResolver(BackendId.DHIZUKU, context, namespace, key);
        }

        @Override
        public ExecResult setAllowlistedGlobalSetting(Context context, String key, String value) {
            long start = System.nanoTime();
            IBinder binder = this.serviceBinder;
            ComponentName admin = this.deviceOwnerAdmin;
            if (binder == null || !binder.isBinderAlive() || admin == null) {
                return ExecResult.failure(
                        BackendId.DHIZUKU,
                        "Dhizuku IDhizuku binder or Device Owner component is not active",
                        PermissionCommandUtils.elapsedMs(start));
            }
            // Invokes IDevicePolicyManager.setGlobalSetting via Dhizuku's remote binder proxy
            // (IDhizuku.TRANSACT_CODE_REMOTE_BINDER = 10) when DPM service handle is resolvable.
            try {
                Class<?> smClass = Class.forName("android.os.ServiceManager");
                IBinder dpmBinder = (IBinder) smClass.getMethod("getService", String.class)
                        .invoke(null, Context.DEVICE_POLICY_SERVICE);
                if (dpmBinder == null) {
                    return ExecResult.failure(
                            BackendId.DHIZUKU,
                            "Unable to resolve device_policy system service",
                            PermissionCommandUtils.elapsedMs(start));
                }
                Class<?> stubClass = Class.forName("android.app.admin.IDevicePolicyManager$Stub");
                java.lang.reflect.Field txField = stubClass.getDeclaredField("TRANSACTION_setGlobalSetting");
                txField.setAccessible(true);
                int setGlobalTx = txField.getInt(null);

                Parcel inner = Parcel.obtain();
                Parcel outer = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    inner.writeInterfaceToken("android.app.admin.IDevicePolicyManager");
                    inner.writeInt(1);
                    admin.writeToParcel(inner, 0);
                    inner.writeString(key);
                    inner.writeString(value);

                    outer.writeInterfaceToken(IDHIZUKU_DESCRIPTOR);
                    outer.writeStrongBinder(dpmBinder);
                    outer.writeInt(setGlobalTx);
                    outer.writeInt(0);
                    outer.appendFrom(inner, 0, inner.dataSize());

                    boolean ok = binder.transact(IDHIZUKU_TX_REMOTE_BINDER, outer, reply, 0);
                    reply.readException();
                    long elapsed = PermissionCommandUtils.elapsedMs(start);
                    if (!ok) {
                        return ExecResult.failure(BackendId.DHIZUKU, "Dhizuku remote transact returned false", elapsed);
                    }
                    return ExecResult.success(BackendId.DHIZUKU, value != null ? value : "", elapsed);
                } finally {
                    reply.recycle();
                    outer.recycle();
                    inner.recycle();
                }
            } catch (Throwable t) {
                return ExecResult.failure(
                        BackendId.DHIZUKU,
                        "Dhizuku DPM setGlobalSetting failed for " + key + ": " + t.getMessage(),
                        PermissionCommandUtils.elapsedMs(start));
            }
        }

        @Override
        public void release() {
            serviceBinder = null;
        }

        private static ComponentName findDhizukuDeviceOwner(Context context) {
            try {
                DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
                if (dpm == null) {
                    return null;
                }
                List<ComponentName> admins = dpm.getActiveAdmins();
                if (admins == null) {
                    return null;
                }
                PackageManager pm = context.getPackageManager();
                for (ComponentName admin : admins) {
                    String pkg = admin.getPackageName();
                    if (dpm.isDeviceOwnerApp(pkg)) {
                        if (DEFAULT_DHIZUKU_PACKAGE.equals(pkg)
                                || hasProvider(pm, pkg + PROVIDER_SUFFIX_PRIMARY)
                                || hasProvider(pm, pkg + PROVIDER_SUFFIX_LEGACY)) {
                            return admin;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Non-fatal probe failure.
            }
            return null;
        }

        private static boolean hasProvider(PackageManager pm, String authority) {
            if (pm == null) {
                return false;
            }
            try {
                return pm.resolveContentProvider(authority, 0) != null;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private static boolean isPackageInstalled(Context context, String pkg) {
            try {
                PackageManager pm = context.getPackageManager();
                return pm != null && pm.getPackageInfo(pkg, 0) != null;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private static IBinder fetchDhizukuBinder(Context context, String ownerPkg) {
            ContentResolver resolver = context.getContentResolver();
            if (resolver == null) {
                return null;
            }
            String[] authorities = new String[]{
                    ownerPkg + PROVIDER_SUFFIX_PRIMARY,
                    ownerPkg + PROVIDER_SUFFIX_LEGACY
            };
            Bundle args = new Bundle();
            args.putBinder("client", new Binder());
            for (String authority : authorities) {
                try {
                    Uri uri = Uri.parse("content://" + authority);
                    Bundle reply = resolver.call(uri, "client", null, args);
                    if (reply != null) {
                        IBinder binder = reply.getBinder("server");
                        if (binder == null) {
                            binder = reply.getBinder("binder");
                        }
                        if (binder != null && binder.isBinderAlive()) {
                            return binder;
                        }
                    }
                } catch (Throwable ignored) {
                    // Try fallback authority suffix.
                }
            }
            return null;
        }

        private static boolean checkPermissionViaBinder(IBinder binder) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(IDHIZUKU_DESCRIPTOR);
                boolean ok = binder.transact(IDHIZUKU_TX_IS_PERMISSION_GRANTED, data, reply, 0);
                reply.readException();
                return ok && reply.readInt() != 0;
            } catch (Throwable ignored) {
                return false;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
    }

    private final DhizukuBridge bridge;
    private volatile BackendState state = BackendState.UNINITIALIZED;
    private volatile String activeOwnerPackage;
    private volatile String lastError;
    private volatile long lastCheckedMs;

    public DhizukuBackend() {
        this(new AndroidDhizukuBridge());
    }

    DhizukuBackend(DhizukuBridge bridge) {
        this.bridge = bridge != null ? bridge : new AndroidDhizukuBridge();
    }

    /**
     * Returns {@code true} strictly if {@code key} is in AOSP's
     * {@code DevicePolicyManagerService.GLOBAL_SETTINGS_ALLOWLIST}.
     */
    public static boolean isGlobalKeyAllowlisted(String key) {
        return key != null && DPM_GLOBAL_SETTINGS_ALLOWLIST.contains(key);
    }

    public String getActiveOwnerPackage() {
        return activeOwnerPackage;
    }

    @Override
    public BackendId getId() {
        return BackendId.DHIZUKU;
    }

    @Override
    public String getDisplayName() {
        return DISPLAY_NAME;
    }

    @Override
    public String getPurposeDisclosure() {
        return PURPOSE_DISCLOSURE;
    }

    @Override
    public int getDefaultPriority() {
        return BackendId.DHIZUKU.getDefaultPriority();
    }

    @Override
    public BackendState probe(Context context) {
        state = BackendState.PROBING;
        lastCheckedMs = System.currentTimeMillis();
        ProbeInfo info = bridge.probe(context);
        activeOwnerPackage = info.ownerPackage;
        if (info.connected && info.permissionGranted) {
            state = BackendState.CONNECTED;
            lastError = null;
        } else if (info.providerPresent && info.error != null) {
            state = BackendState.PERMISSION_DENIED;
            lastError = info.error;
        } else if (info.providerPresent) {
            state = BackendState.AVAILABLE;
            lastError = null;
        } else {
            state = BackendState.DISCONNECTED;
            lastError = info.error != null ? info.error : "Dhizuku Device Owner is not active";
        }
        return state;
    }

    @Override
    public BackendState initialize(Context context) {
        state = BackendState.PROBING;
        lastCheckedMs = System.currentTimeMillis();
        ProbeInfo info = bridge.initialize(context);
        activeOwnerPackage = info.ownerPackage;
        if (info.connected && info.permissionGranted) {
            state = BackendState.CONNECTED;
            lastError = null;
        } else if (info.providerPresent) {
            state = BackendState.PERMISSION_DENIED;
            lastError = info.error != null ? info.error : "Dhizuku permission not granted";
        } else {
            state = BackendState.DISCONNECTED;
            lastError = info.error != null ? info.error : "Dhizuku Device Owner is not active";
        }
        return state;
    }

    @Override
    public boolean isConnected() {
        if (state != BackendState.CONNECTED) {
            return false;
        }
        if (!bridge.isAlive()) {
            state = BackendState.DISCONNECTED;
            lastError = "Dhizuku IDhizuku binder disconnected";
            return false;
        }
        return true;
    }

    @Override
    public BackendState getState() {
        return state;
    }

    @Override
    public Set<BackendCapability> getCapabilities() {
        return CAPABILITIES;
    }

    @Override
    public ExecResult readSetting(Context context, SettingNamespace namespace, String key) {
        ExecResult res = bridge.readSetting(context, namespace, key);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult writeSetting(Context context, SettingNamespace namespace, String key, String value) {
        if (namespace != SettingNamespace.GLOBAL) {
            return ExecResult.unsupported(
                    BackendId.DHIZUKU,
                    "writeSetting(" + namespace + "/" + key + ")",
                    "AOSP DevicePolicyManagerService restricts Device Owner writes outside the narrow Global allowlist; "
                            + "cannot write Settings.System (e.g. peak_refresh_rate) or Settings.Secure display keys");
        }
        if (!isGlobalKeyAllowlisted(key)) {
            return ExecResult.unsupported(
                    BackendId.DHIZUKU,
                    "writeSetting(global/" + key + ")",
                    "Key '" + key + "' is NOT in AOSP DevicePolicyManagerService.GLOBAL_SETTINGS_ALLOWLIST");
        }
        if (!isConnected()) {
            return ExecResult.failure(
                    BackendId.DHIZUKU,
                    lastError != null ? lastError : "Dhizuku backend is not connected",
                    0L);
        }
        ExecResult res = bridge.setAllowlistedGlobalSetting(context, key, value);
        lastError = res.isOk() ? null : res.getError();
        return res;
    }

    @Override
    public ExecResult deleteSetting(Context context, SettingNamespace namespace, String key) {
        return ExecResult.unsupported(
                BackendId.DHIZUKU,
                "deleteSetting",
                "DevicePolicyManager.setGlobalSetting does not support arbitrary Settings deletion");
    }

    @Override
    public ExecResult executeShell(String command, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.DHIZUKU,
                "executeShell",
                "Dhizuku executes under an unprivileged app UID, not Shell (UID 2000); SHELL_EXEC/cmd game/wm are unsupported");
    }

    @Override
    public ExecResult transactBinder(
            String serviceName, String descriptor, int txCode, byte[] payload, long timeoutMs) {
        return ExecResult.unsupported(
                BackendId.DHIZUKU,
                "transactBinder(" + serviceName + ")",
                "Dhizuku cannot proxy Shell/SurfaceFlinger/Display/WindowManager Binder calls; only DPM_GLOBAL_ALLOWLIST is supported");
    }

    @Override
    public void release() {
        bridge.release();
        if (state == BackendState.CONNECTED) {
            state = BackendState.DISCONNECTED;
        }
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public BackendReport buildReport() {
        boolean connected = isConnected();
        return new BackendReport(
                getId(),
                getDisplayName(),
                state,
                getDefaultPriority(),
                connected,
                true,
                CAPABILITIES,
                getPurposeDisclosure(),
                lastError,
                lastCheckedMs,
                true);
    }
}
