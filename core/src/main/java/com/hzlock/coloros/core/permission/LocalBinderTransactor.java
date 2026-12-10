package com.hzlock.coloros.core.permission;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Shared timeout-bounded in-process Binder transaction helper used by unprivileged
 * and {@code WRITE_SECURE_SETTINGS} backends.
 */
final class LocalBinderTransactor {
    private static final ExecutorService BINDER_EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "smoothnya-local-binder");
        t.setDaemon(true);
        return t;
    });

    private LocalBinderTransactor() {}

    static ExecResult transact(
            BackendId backendId,
            String serviceName,
            String descriptor,
            int txCode,
            byte[] payload,
            long timeoutMs) {
        long start = System.nanoTime();
        if (serviceName == null || serviceName.trim().isEmpty()) {
            return ExecResult.failure(backendId, "serviceName must not be empty", PermissionCommandUtils.elapsedMs(start));
        }
        if (txCode <= 0) {
            return ExecResult.failure(backendId, "txCode must be positive", PermissionCommandUtils.elapsedMs(start));
        }
        long effectiveTimeout = PermissionCommandUtils.normalizeTimeoutMs(timeoutMs);
        Future<ExecResult> future = BINDER_EXEC.submit(() -> {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                IBinder binder = lookupService(serviceName);
                if (binder == null) {
                    return ExecResult.failure(
                            backendId,
                            "System service not found or inaccessible: " + serviceName,
                            PermissionCommandUtils.elapsedMs(start));
                }
                if (!binder.isBinderAlive()) {
                    return ExecResult.failure(
                            backendId,
                            "Target Binder is not alive: " + serviceName,
                            PermissionCommandUtils.elapsedMs(start));
                }
                if (descriptor != null && !descriptor.isEmpty()) {
                    data.writeInterfaceToken(descriptor);
                }
                if (payload != null && payload.length > 0) {
                    data.unmarshall(payload, 0, payload.length);
                    data.setDataPosition(0);
                    // Preserve interface token when raw payload does not include one.
                    if (descriptor != null && !descriptor.isEmpty()) {
                        Parcel wrapped = Parcel.obtain();
                        try {
                            wrapped.writeInterfaceToken(descriptor);
                            wrapped.appendFrom(data, 0, data.dataSize());
                            data.recycle();
                            data = wrapped;
                        } catch (Throwable t) {
                            wrapped.recycle();
                            throw t;
                        }
                    }
                }
                boolean ok = binder.transact(txCode, data, reply, 0);
                reply.readException();
                byte[] replyBytes = reply.marshall();
                long elapsed = PermissionCommandUtils.elapsedMs(start);
                if (!ok) {
                    return ExecResult.failure(backendId, "Binder transact returned false for " + serviceName, elapsed);
                }
                return ExecResult.binderSuccess(backendId, replyBytes, elapsed);
            } catch (SecurityException se) {
                return ExecResult.failure(
                        backendId,
                        "Binder SecurityException on " + serviceName + ": " + se.getMessage(),
                        PermissionCommandUtils.elapsedMs(start));
            } catch (Throwable t) {
                return ExecResult.failure(
                        backendId,
                        "Binder transaction failed on " + serviceName + ": " + t.getMessage(),
                        PermissionCommandUtils.elapsedMs(start));
            } finally {
                reply.recycle();
                data.recycle();
            }
        });

        try {
            return future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            return ExecResult.timeout(
                    backendId,
                    "Binder transaction timed out after " + effectiveTimeout + "ms on " + serviceName,
                    PermissionCommandUtils.elapsedMs(start));
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return ExecResult.failure(
                    backendId,
                    "Binder transaction interrupted on " + serviceName,
                    PermissionCommandUtils.elapsedMs(start));
        } catch (Throwable t) {
            future.cancel(true);
            return ExecResult.failure(
                    backendId,
                    "Binder execution error on " + serviceName + ": " + t.getMessage(),
                    PermissionCommandUtils.elapsedMs(start));
        }
    }

    private static IBinder lookupService(String serviceName) {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            Object res = getService.invoke(null, serviceName);
            return res instanceof IBinder ? (IBinder) res : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
