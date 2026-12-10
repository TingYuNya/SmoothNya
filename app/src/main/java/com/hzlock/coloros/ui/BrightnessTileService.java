package com.hzlock.coloros.ui;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.R;

/**
 * Control Center Quick Settings tile to toggle Screen Brightness Lock with one tap.
 * Captures the current screen brightness automatically when toggled ON from the shade.
 */
public class BrightnessTileService extends TileService {

    public static void requestTileUpdate(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 24) return;
        try {
            requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), BrightnessTileService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTileUi();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean currentlyLocked = Prefs.isBrightnessLockEnabled(this);
        if (currentlyLocked) {
            BrightnessGuardService.unlockAndRestore(this);
            Toast.makeText(this, "已解锁亮度并恢复原设置", Toast.LENGTH_SHORT).show();
        } else {
            boolean canControl = BrightnessLockController.canWriteSystemSettings(this)
                    || BrightnessLockController.hasPrivilegedShell(this);
            if (!canControl) {
                Toast.makeText(this, "请打开丝滑喵「亮度」页授予修改系统设置权限", Toast.LENGTH_LONG).show();
                syncTileUi();
                return;
            }
            // Capture current brightness faithfully so tapping the QS tile locks right where the user is!
            BrightnessLockController.CurrentBrightnessReading cur =
                    BrightnessLockController.readCurrentSystemBrightness(this);
            Prefs.setBrightnessTargetRawInt(this, cur.rawInt);
            BrightnessGuardService.startOrUpdate(this, cur.perceptualFraction, cur.rawInt);
            int pct = BrightnessLockController.floatToPercent(cur.perceptualFraction);
            Toast.makeText(this, "已锁定当前亮度 " + pct + "%", Toast.LENGTH_SHORT).show();
        }
        syncTileUi();
    }

    private void syncTileUi() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean locked = Prefs.isBrightnessLockEnabled(this);
        int pct = BrightnessLockController.floatToPercent(Prefs.getBrightnessTargetFloat(this));
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_nav_brightness));
        tile.setLabel("亮度锁定");
        tile.setState(locked ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(locked ? ("已锁 " + pct + "%") : "未开启");
        }
        tile.updateTile();
    }
}
