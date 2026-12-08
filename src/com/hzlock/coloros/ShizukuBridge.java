package com.hzlock.coloros;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight zero-dependency Shizuku v13 Binder client for writing
 * Settings.System.adfr_factory_mode (ADFR 3.0 hardware 1Hz disable) without root.
 */
public final class ShizukuBridge {
    private static final String TAG = "HzLockShizuku";
    private static final String SERVICE_DESC = "moe.shizuku.server.IShizukuService";
    private static final String APP_DESC = "moe.shizuku.server.IShizukuApplication";
    private static final String PROC_DESC = "moe.shizuku.server.IRemoteProcess";

    private static final int TX_NEW_PROCESS = 8;
    private static final int TX_ATTACH_V12 = 14;
    private static final int TX_REQUEST_PERMISSION = 15;
    private static final int TX_CHECK_SELF_PERMISSION = 16;
    private static final int TX_ATTACH_V13 = 18;

    private static final int PROC_TX_WAIT_FOR = 4;
    private static final int PROC_TX_DESTROY = 6;

    public interface Listener {
        void onShizukuStateChanged();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();

    private static volatile IBinder sBinder;
    private static volatile boolean sPermissionGranted = false;
    private static volatile boolean sAttached = false;

    private static final IBinder.DeathRecipient DEATH_RECIPIENT = () -> {
        sBinder = null;
        sPermissionGranted = false;
        sAttached = false;
        notifyListeners();
    };

    private static final Binder APP_CALLBACK = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                if (code == 2) { // bindApplication(Bundle)
                    data.enforceInterface(APP_DESC);
                    Bundle b = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                    if (b != null) {
                        sPermissionGranted = b.getBoolean("shizuku:attach-reply-permission-granted", false);
                    }
                    sAttached = true;
                    notifyListeners();
                    return true;
                } else if (code == 3) { // dispatchRequestPermissionResult(int, Bundle)
                    data.enforceInterface(APP_DESC);
                    data.readInt(); // requestCode
                    Bundle b = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
                    if (b != null) {
                        sPermissionGranted = b.getBoolean("shizuku:request-permission-reply-allowed", false);
                    }
                    notifyListeners();
                    return true;
                } else if (code == 10001) { // showPermissionConfirmation
                    data.enforceInterface(APP_DESC);
                    data.readInt();
                    data.readInt();
                    data.readString();
                    data.readInt();
                    if (reply != null) reply.writeNoException();
                    return true;
                } else if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(APP_DESC);
                    return true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "IShizukuApplication onTransact error", t);
            }
            try {
                return super.onTransact(code, data, reply, flags);
            } catch (Throwable ignored) {
                return false;
            }
        }
    };

    private ShizukuBridge() {}

    public static void addListener(Listener l) {
        if (l != null) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                try {
                    l.onShizukuStateChanged();
                } catch (Throwable ignored) {}
            }
        });
    }

    public static IBinder getRawBinder() {
        return sBinder;
    }

    public static boolean isBinderAlive() {
        IBinder b = sBinder;
        return b != null && b.pingBinder();
    }

    public static boolean isPermissionGranted() {
        if (!isBinderAlive()) return false;
        if (sPermissionGranted) return true;
        IBinder b = sBinder;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESC);
            b.transact(TX_CHECK_SELF_PERMISSION, data, reply, 0);
            reply.readException();
            sPermissionGranted = (reply.readInt() != 0);
            return sPermissionGranted;
        } catch (Throwable ignored) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static void onBinderReceived(IBinder binder, Context ctx) {
        if (binder == null || binder == sBinder) return;
        IBinder prev = sBinder;
        if (prev != null) {
            try {
                prev.unlinkToDeath(DEATH_RECIPIENT, 0);
            } catch (Throwable ignored) {}
        }
        sBinder = binder;
        sAttached = false;
        sPermissionGranted = false;
        try {
            binder.linkToDeath(DEATH_RECIPIENT, 0);
        } catch (Throwable ignored) {}

        String pkg = ctx.getPackageName();
        boolean attached = attachV13(binder, pkg);
        if (!attached) {
            attachV12(binder, pkg);
        }
        if (!sPermissionGranted) {
            isPermissionGranted();
        }
        notifyListeners();
    }

    private static boolean attachV13(IBinder binder, String pkg) {
        Bundle args = new Bundle();
        args.putInt("shizuku:attach-api-version", 13);
        args.putString("shizuku:attach-package-name", pkg);
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESC);
            data.writeStrongBinder(APP_CALLBACK);
            data.writeInt(1);
            args.writeToParcel(data, 0);
            boolean ok = binder.transact(TX_ATTACH_V13, data, reply, 0);
            reply.readException();
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "attachV13 failed: " + t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean attachV12(IBinder binder, String pkg) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESC);
            data.writeStrongBinder(APP_CALLBACK);
            data.writeString(pkg);
            boolean ok = binder.transact(TX_ATTACH_V12, data, reply, 0);
            reply.readException();
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "attachV12 failed: " + t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static boolean requestPermission(int requestCode) {
        IBinder b = sBinder;
        if (b == null || !b.pingBinder()) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESC);
            data.writeInt(requestCode);
            b.transact(TX_REQUEST_PERMISSION, data, reply, 0);
            reply.readException();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "requestPermission failed: " + t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static void runShellCommandAsync(String shellCommand, Runnable onComplete) {
        EXEC.execute(() -> {
            runShellCommandSync(shellCommand);
            if (onComplete != null) {
                MAIN.post(onComplete);
            }
        });
    }

    public static boolean runShellCommandSync(String shellCommand) {
        IBinder b = sBinder;
        if (b == null || !b.pingBinder() || !isPermissionGranted()) {
            return false;
        }
        IBinder procBinder = null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESC);
            data.writeStringArray(new String[]{"sh", "-c", shellCommand});
            data.writeStringArray(null);
            data.writeString(null);
            b.transact(TX_NEW_PROCESS, data, reply, 0);
            reply.readException();
            procBinder = reply.readStrongBinder();
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku newProcess failed: " + t);
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }

        if (procBinder == null) return false;
        Parcel wData = Parcel.obtain();
        Parcel wReply = Parcel.obtain();
        try {
            wData.writeInterfaceToken(PROC_DESC);
            procBinder.transact(PROC_TX_WAIT_FOR, wData, wReply, 0);
            wReply.readException();
            int exitCode = wReply.readInt();
            return exitCode == 0;
        } catch (Throwable t) {
            Log.w(TAG, "Shizuku waitFor failed: " + t);
            return false;
        } finally {
            wReply.recycle();
            wData.recycle();
            Parcel dData = Parcel.obtain();
            Parcel dReply = Parcel.obtain();
            try {
                dData.writeInterfaceToken(PROC_DESC);
                procBinder.transact(PROC_TX_DESTROY, dData, dReply, 0);
            } catch (Throwable ignored) {
            } finally {
                dReply.recycle();
                dData.recycle();
            }
        }
    }
}
