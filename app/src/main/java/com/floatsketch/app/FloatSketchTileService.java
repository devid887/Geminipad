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
 * Android Quick Settings tile (by DEV STUDIO) with zero-bubble Quick-Draw support:
 * - When Quick-Draw Mode ("No Persistent Bubble") is ON, tapping the tile collapses
 *   the shade and opens the floating drawing pad directly over the current app.
 * - When OFF, tapping toggles the classic persistent floating bubble ON/OFF.
 * - Android 14–16 compliant startActivityAndCollapse(PendingIntent).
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

        if (!Settings.canDrawOverlays(this)) {
            openMainActivityAndCollapse();
            return;
        }

        BubblePrefs prefs = new BubblePrefs(this);
        boolean quickDrawMode = prefs.isQuickDrawNoBubble();

        if (OverlayService.isRunning()) {
            if (quickDrawMode) {
                Intent openIntent = new Intent(this, OverlayService.class);
                openIntent.setAction(OverlayService.ACTION_QUICK_DRAW);
                ContextCompat.startForegroundService(this, openIntent);
                updateTile(true, "Drawing");
            } else {
                stopService(new Intent(this, OverlayService.class));
                updateTile(false, "Tap to sketch");
            }
            return;
        }

        Intent startIntent = new Intent(this, OverlayService.class);
        startIntent.setAction(quickDrawMode ? OverlayService.ACTION_QUICK_DRAW : OverlayService.ACTION_START);
        ContextCompat.startForegroundService(this, startIntent);
        updateTile(true, quickDrawMode ? "Quick Draw" : "Active");
    }

    private void syncTileState() {
        BubblePrefs prefs = new BubblePrefs(this);
        boolean active = OverlayService.isRunning();
        String sub = active
                ? (prefs.isQuickDrawNoBubble() ? "Quick Draw" : "Active")
                : (prefs.isQuickDrawNoBubble() ? "Instant pad" : "Tap to sketch");
        updateTile(active, sub);
    }

    private void updateTile(boolean active, String subtitle) {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("FloatSketch");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(subtitle);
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
