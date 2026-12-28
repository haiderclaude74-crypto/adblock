package com.example.adblock;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

// زر AdBlock بالستارة
public class AdTileService extends TileService {

    @Override
    public void onStartListening() {
        show(AdVpnService.active);
    }

    @Override
    public void onClick() {
        Intent service = new Intent(this, AdVpnService.class);
        if (AdVpnService.active) {
            startService(service.setAction("STOP"));
            show(false);
        } else if (VpnService.prepare(this) == null) {
            startForegroundService(service);
            show(true);
        } else {
            // بعد ما انطيت موافقة الـ VPN، نفتح التطبيق
            Intent app = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(
                        this, 3, app, PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(app);
            }
        }
    }

    private void show(boolean on) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
