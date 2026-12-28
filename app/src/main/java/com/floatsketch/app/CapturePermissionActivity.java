package com.floatsketch.app;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;

/**
 * Translucent single-instance trampoline Activity that requests a one-shot
 * MediaProjection grant for Live Mode screenshot compositing without bringing
 * MainActivity to the foreground or appearing in Recents.
 */
public class CapturePermissionActivity extends Activity {

    private static final int REQ_MEDIA_PROJECTION = 301;
    private static final String STATE_LAUNCHED = "capture_dialog_launched";

    private boolean dialogLaunched = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (savedInstanceState != null) {
            dialogLaunched = savedInstanceState.getBoolean(STATE_LAUNCHED, false);
        }
        if (dialogLaunched) {
            return;
        }

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            ScreenCaptureService.handleCaptureCancelled(this);
            finish();
            return;
        }

        Intent captureIntent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            captureIntent = manager.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay()
            );
        } else {
            captureIntent = manager.createScreenCaptureIntent();
        }

        dialogLaunched = true;
        try {
            startActivityForResult(captureIntent, REQ_MEDIA_PROJECTION);
        } catch (RuntimeException e) {
            ScreenCaptureService.handleCaptureCancelled(this);
            finish();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_LAUNCHED, dialogLaunched);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                ScreenCaptureService.startCapture(this, resultCode, data);
            } else {
                ScreenCaptureService.handleCaptureCancelled(this);
            }
        }
        finish();
    }
}
