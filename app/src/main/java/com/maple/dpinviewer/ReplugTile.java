package com.maple.dpinviewer;

import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick settings tile: relink DP once, same as unplugging and replugging the cable. */
public final class ReplugTile extends TileService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean working;

    @Override
    public void onClick() {
        if (working || DpReplug.isRunning()) return;
        working = true;
        updateTile("正在重协商…", Tile.STATE_UNAVAILABLE);
        new Thread(() -> {
            final DpReplug.Result result = DpReplug.run();
            handler.post(() -> {
                working = false;
                updateTile(result == DpReplug.Result.SUCCESS ? "DP 重协商"
                        : result == DpReplug.Result.BUSY ? "DP 重协商进行中" : "重协商未完成", Tile.STATE_INACTIVE);
            });
        }, "dp-replug-tile").start();
    }

    @Override
    public void onStartListening() {
        boolean busy = working || DpReplug.isRunning();
        updateTile(busy ? "正在重协商…" : "DP 重协商", busy ? Tile.STATE_UNAVAILABLE : Tile.STATE_INACTIVE);
    }

    private void updateTile(String label, int state) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel(label);
        tile.setState(state);
        tile.updateTile();
    }
}
