package com.hzlock.coloros;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class RefreshTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        PowerSaveWatcherJobService.syncSchedule(this);
        updateTileUi();
    }

    @Override
    public void onClick() {
        super.onClick();
        int current = Prefs.getTargetRateId(this);
        int next;
        if (Prefs.isTileCycleMode(this)) {
            next = Prefs.nextCycleRateId(this, current);
        } else {
            next = (current == Prefs.RATE_AUTO) ? Prefs.getLastLockedRateId(this) : Prefs.RATE_AUTO;
        }
        Prefs.setTargetRateId(this, next);
        RefreshController.resetAppliedCache();
        RefreshController.ApplyResult r = RefreshController.applyCurrent(this);
        int effective = RefreshController.resolveEffectiveTargetRateId(this);
        if (r.ok && !r.pausedByPowerSave && effective != Prefs.RATE_AUTO) {
            RefreshController.verifyAndEscalateAsync(
                    this,
                    DeviceProfile.getDefaultDisplaySafe(this),
                    effective,
                    Prefs.isStrongLock(this),
                    null);
        }
        updateTileUi();
    }

    private void updateTileUi() {
        Tile tile = getQsTile();
        if (tile == null) return;
        int effectiveTarget = RefreshController.resolveEffectiveTargetRateId(this);
        int appOverride = RefreshController.getActiveAppRuleOverride(this);
        tile.setLabel(getString(R.string.tile_label));
        String subtitle;
        if (effectiveTarget == Prefs.RATE_AUTO) {
            tile.setState(Tile.STATE_INACTIVE);
            subtitle = (appOverride == Prefs.RATE_AUTO ? "分应用自适应" : "系统自动");
        } else if (RefreshController.isPausedByPowerSave(this)) {
            tile.setState(Tile.STATE_INACTIVE);
            subtitle = "省电已暂停";
        } else {
            tile.setState(Tile.STATE_ACTIVE);
            String prefix = (appOverride != Prefs.RULE_FOLLOW_GLOBAL)
                    ? "规则 "
                    : (Prefs.isStrongLock(this) ? "强锁 " : "锁定 ");
            subtitle = prefix + Prefs.shortRateLabel(effectiveTarget);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(subtitle);
        } else {
            tile.setLabel(getString(R.string.tile_label) + " · " + subtitle);
        }
        tile.updateTile();
    }
}
