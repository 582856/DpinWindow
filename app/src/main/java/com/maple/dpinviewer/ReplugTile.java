package com.maple.dpinviewer;

import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick settings tile: relink DP once, same as unplugging and replugging the cable. */
public final class ReplugTile extends TileService {
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onClick() {
        new Thread(() -> {
            final boolean ok = DpReplug.run();
            handler.post(() -> {
                Tile tile = getQsTile();
                if (tile == null) return;
                tile.setLabel(ok ? "DP 重协商" : "重协商（需 root）");
                tile.setState(Tile.STATE_INACTIVE);
                tile.updateTile();
            });
        }, "dp-replug-tile").start();
    }

    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("DP 重协商");
        tile.setState(Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
