package com.floatsketch.app;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.core.content.ContextCompat;

/**
 * Android Quick Settings tile allowing one-tap toggle of FloatSketch directly
 * from the Quick Settings shade. Opens MainActivity when overlay permission is missing.
 */
public class FloatSketchTileService extends TileService {

    public static void requestTileRefresh(Context context) {
        try {
            requestListeningState(
                    context.getApplicationContext(),
                    new ComponentName(context.getApplicationContext(), FloatSketchTileService.class)
            );
        } catch (RuntimeException ignored) {
            // Some OEM builds restrict listening-state requests when tile isn't added
        }
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTileState();
    }

    @Override
    public void onClick() {
        super.onClick();

        if (OverlayService.isRunning()) {
            stopService(new Intent(this, OverlayService.class));
            updateTile(false);
            return;
        }

        if (!Settings.canDrawOverlays(this)) {
            openMainActivityAndCollapse();
            return;
        }

        Intent startIntent = new Intent(this, OverlayService.class);
        startIntent.setAction(OverlayService.ACTION_START);
        ContextCompat.startForegroundService(this, startIntent);
        updateTile(true);
    }

    private void syncTileState() {
        updateTile(OverlayService.isRunning());
    }

    private void updateTile(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("FloatSketch");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(active ? "Active" : "Tap to sketch");
        }
        tile.updateTile();
    }

    private void openMainActivityAndCollapse() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PendingIntent pi = PendingIntent.getActivity(
                    this,
                    501,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            startActivityAndCollapse(pi);
        } else {
            startLegacyActivityAndCollapse(intent);
        }
    }

    @SuppressWarnings("deprecation")
    private void startLegacyActivityAndCollapse(Intent intent) {
        startActivityAndCollapse(intent);
    }
}
