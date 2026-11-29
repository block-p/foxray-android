package org.foxholers.app;

import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class FoxholeTileService extends TileService {
    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(FoxholeVpnService.connected || FoxholeVpnService.starting
            ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (FoxholeVpnService.connected || FoxholeVpnService.starting) {
            startService(new Intent(this, FoxholeVpnService.class)
                .setAction(FoxholeVpnService.ACTION_DISCONNECT));
        } else if (VpnService.prepare(this) != null) {
            Intent open = new Intent(this, TileConnectActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(open);
            }
        } else {
            startForegroundService(new Intent(this, FoxholeVpnService.class)
                .setAction(FoxholeVpnService.ACTION_CONNECT)
                .putExtra(FoxholeVpnService.EXTRA_COUNTRY, "fastest"));
        }
    }
}
