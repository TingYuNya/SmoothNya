package rikka.shizuku;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import com.hzlock.coloros.ShizukuBridge;

import moe.shizuku.api.BinderContainer;

public class ShizukuProvider extends ContentProvider {
    private static final String EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (method == null) {
            return null;
        }
        Bundle reply = new Bundle();
        if ("sendBinder".equals(method)) {
            if (extras == null) {
                return null;
            }
            extras.setClassLoader(BinderContainer.class.getClassLoader());
            if (!ShizukuBridge.isBinderAlive()) {
                BinderContainer container = extras.getParcelable(EXTRA_BINDER);
                if (container != null && container.binder != null && getContext() != null) {
                    ShizukuBridge.onBinderReceived(container.binder, getContext());
                }
            }
            return reply;
        } else if ("getBinder".equals(method)) {
            IBinder b = ShizukuBridge.getRawBinder();
            if (b == null || !b.pingBinder()) {
                return null;
            }
            reply.putParcelable(EXTRA_BINDER, new BinderContainer(b));
            return reply;
        }
        return reply;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
