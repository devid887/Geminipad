package com.floatsketch.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Foreground mediaProjection service supporting FloatSketch v5.1 Live Session Mode:
 * - When Live Session Mode ("Ask Once Per Session") is ON, holds ONE persistent
 *   MediaProjection + VirtualDisplay + ImageReader(maxImages = 2) across multiple
 *   Copy/Share captures with zero repeated permission dialogs.
 * - Handles onCapturedContentResize(w, h) cleanly (recreates ImageReader, resizes
 *   VirtualDisplay, swaps Surface without re-prompting).
 * - Cleans up cleanly inside MediaProjection.Callback.onStop() or ACTION_END_SESSION.
 * - When Live Session Mode is OFF ("Ask Every Time"), behaves as one-shot capture.
 */
public class ScreenCaptureService extends Service {

    public enum ExportAction {
        COPY,
        SHARE,
        SAVE
    }

    public interface SessionCallback {
        void onCaptureSessionFinished();
    }

    public static final String EXTRA_RESULT_CODE = "extra_result_code";
    public static final String EXTRA_RESULT_DATA = "extra_result_data";
    public static final String ACTION_END_SESSION = "com.floatsketch.app.action.END_CAPTURE_SESSION";

    private static final String CHANNEL_ID = "floatsketch_capture_channel";
    private static final int NOTIFICATION_ID = 102;
    private static final String SKETCHES_DIR = "sketches";
    private static final String GALLERY_SUBDIR = "FloatSketch";

    private static final long INITIAL_CAPTURE_DELAY_MS = 380L;
    private static final long SESSION_CAPTURE_DELAY_MS = 180L;
    private static final long SECOND_FRAME_WAIT_MS = 260L;
    private static final long CAPTURE_TIMEOUT_MS = 2200L;
    private static final float FALLBACK_PADDING_DP = 48f;
    private static final int MAX_FALLBACK_SIDE_PX = 2400;

    // Live in-process session reference (never leaks across processes)
    private static volatile ScreenCaptureService activeInstance;

    // Pending capture payload handoff (avoids putting large bitmaps into Intent extras)
    private static Bitmap pendingInkBitmap;
    private static int pendingOffsetX;
    private static int pendingOffsetY;
    private static int pendingStatusBarHeight;
    private static ExportAction pendingAction = ExportAction.COPY;
    private static SessionCallback pendingCallback;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private MediaProjection mediaProjection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;

    private Bitmap sessionInkBitmap;
    private int sessionOffsetX;
    private int sessionOffsetY;
    private int sessionStatusBarHeight;
    private ExportAction sessionAction = ExportAction.COPY;
    private SessionCallback sessionCallback;

    private int displayWidth;
    private int displayHeight;
    private int densityDpi;
    private boolean keepSessionAlive = true;
    private boolean sessionReady = false;
    private boolean captureInProgress = false;
    private boolean frameHandled = true;
    private long earliestFrameTimeMs;
    private int postDelayFrameCount = 0;
    private Bitmap firstCapturedFrame;

    private final Runnable secondFrameFallbackRunnable = () -> {
        if (!frameHandled && firstCapturedFrame != null) {
            Bitmap chosen = firstCapturedFrame;
            firstCapturedFrame = null;
            finalizeCapturedFrame(chosen);
        }
    };

    private final Runnable timeoutRunnable = () -> {
        if (!frameHandled) {
            if (firstCapturedFrame != null) {
                Bitmap chosen = firstCapturedFrame;
                firstCapturedFrame = null;
                finalizeCapturedFrame(chosen);
                return;
            }
            frameHandled = true;
            captureInProgress = false;
            Bitmap fallbackInk = consumeSessionInk();
            exportFallbackCard(this, fallbackInk, sessionAction, "Capture timed out — saved sketch card");
            notifyAndClearCallback();
            if (!keepSessionAlive) {
                releaseProjectionResources();
                stopSelf();
            }
        }
    };

    private final Runnable pollFrameRunnable = new Runnable() {
        @Override
        public void run() {
            if (!frameHandled) {
                tryAcquireFrame();
            }
        }
    };

    public static boolean hasActiveSession() {
        ScreenCaptureService inst = activeInstance;
        return inst != null && inst.sessionReady && inst.mediaProjection != null && inst.virtualDisplay != null;
    }

    public static void prepareSession(Bitmap inkBitmap, int offsetX, int offsetY,
                                      int statusBarHeight, ExportAction action,
                                      SessionCallback callback) {
        if (pendingInkBitmap != null && pendingInkBitmap != inkBitmap && !pendingInkBitmap.isRecycled()) {
            pendingInkBitmap.recycle();
        }
        pendingInkBitmap = inkBitmap;
        pendingOffsetX = offsetX;
        pendingOffsetY = offsetY;
        pendingStatusBarHeight = Math.max(0, statusBarHeight);
        pendingAction = (action != null) ? action : ExportAction.COPY;
        pendingCallback = callback;
    }

    public static void startCapture(Context context, int resultCode, Intent data) {
        Intent serviceIntent = new Intent(context, ScreenCaptureService.class);
        serviceIntent.putExtra(EXTRA_RESULT_CODE, resultCode);
        serviceIntent.putExtra(EXTRA_RESULT_DATA, data);
        ContextCompat.startForegroundService(context, serviceIntent);
    }

    /**
     * Reuses the already-active persistent MediaProjection + VirtualDisplay session
     * to grab a clean frame with zero repeated permission dialogs.
     */
    public static boolean captureFromActiveSession(Bitmap inkBitmap, int offsetX, int offsetY,
                                                   int statusBarHeight, ExportAction action,
                                                   SessionCallback callback) {
        ScreenCaptureService inst = activeInstance;
        if (inst == null || !inst.sessionReady || inst.mediaProjection == null || inst.virtualDisplay == null) {
            return false;
        }
        prepareSession(inkBitmap, offsetX, offsetY, statusBarHeight, action, callback);
        inst.mainHandler.post(() -> inst.beginCaptureCycle(SESSION_CAPTURE_DELAY_MS, true));
        return true;
    }

    public static void endActiveSession(Context context) {
        ScreenCaptureService inst = activeInstance;
        if (inst != null) {
            Intent stop = new Intent(context, ScreenCaptureService.class);
            stop.setAction(ACTION_END_SESSION);
            try {
                context.startService(stop);
            } catch (RuntimeException ignored) {
                context.stopService(new Intent(context, ScreenCaptureService.class));
            }
        }
    }

    public static void handleCaptureCancelled(Context context) {
        Bitmap ink = pendingInkBitmap;
        ExportAction action = pendingAction;
        SessionCallback callback = pendingCallback;
        pendingInkBitmap = null;
        pendingCallback = null;

        exportFallbackCard(context.getApplicationContext(), ink, action,
                "Capture cancelled — saved sketch card");
        if (callback != null) {
            callback.onCaptureSessionFinished();
        }
    }

    /**
     * Deletes every cached PNG in cache/sketches/. Called when OverlayService stops.
     */
    public static void purgeAllCachedSketches(Context context) {
        File dir = new File(context.getCacheDir(), SKETCHES_DIR);
        if (!dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_END_SESSION.equals(intent.getAction())) {
            releaseProjectionResources();
            stopSelf();
            return START_NOT_STICKY;
        }

        startForegroundCompat(buildNotification());

        BubblePrefs prefs = new BubblePrefs(this);
        keepSessionAlive = prefs.isLiveSessionMode();

        // If already running a valid persistent session, never call getMediaProjection() again.
        if (sessionReady && mediaProjection != null && virtualDisplay != null) {
            beginCaptureCycle(SESSION_CAPTURE_DELAY_MS, true);
            return START_NOT_STICKY;
        }

        if (captureInProgress) {
            return START_NOT_STICKY;
        }

        takePendingPayload();

        if (intent == null) {
            finishWithFallback("Unable to start capture — saved sketch card");
            return START_NOT_STICKY;
        }

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = getIntentExtraCompat(intent, EXTRA_RESULT_DATA);
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            finishWithFallback("Capture cancelled — saved sketch card");
            return START_NOT_STICKY;
        }

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            finishWithFallback("Capture unavailable — saved sketch card");
            return START_NOT_STICKY;
        }

        try {
            mediaProjection = manager.getMediaProjection(resultCode, resultData);
        } catch (RuntimeException e) {
            mediaProjection = null;
        }

        if (mediaProjection == null) {
            finishWithFallback("Capture denied — saved sketch card");
            return START_NOT_STICKY;
        }

        // Android 14–16 mandates registering MediaProjection.Callback BEFORE createVirtualDisplay()
        projectionCallback = new MediaProjection.Callback() {
            @Override
            public void onStop() {
                sessionReady = false;
                if (!frameHandled) {
                    if (firstCapturedFrame != null) {
                        Bitmap chosen = firstCapturedFrame;
                        firstCapturedFrame = null;
                        finalizeCapturedFrame(chosen);
                    } else {
                        finishWithFallback("Capture stopped — saved sketch card");
                    }
                } else {
                    releaseProjectionResources();
                    stopSelf();
                }
            }

            @Override
            public void onCapturedContentResize(int width, int height) {
                if (width <= 0 || height <= 0 || virtualDisplay == null || mediaProjection == null) {
                    return;
                }
                if (width == displayWidth && height == displayHeight) {
                    return;
                }
                resizePersistentVirtualDisplay(width, height);
            }
        };
        mediaProjection.registerCallback(projectionCallback, mainHandler);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        densityDpi = dm.densityDpi;
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm != null) {
            Rect fullBounds = getMaximumDisplayBounds(wm, dm);
            displayWidth = Math.max(1, fullBounds.width());
            displayHeight = Math.max(1, fullBounds.height());
        } else {
            displayWidth = Math.max(1, dm.widthPixels);
            displayHeight = Math.max(1, dm.heightPixels);
        }

        imageReader = createConfiguredImageReader(displayWidth, displayHeight);

        try {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "FloatSketchCapture",
                    displayWidth,
                    displayHeight,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    mainHandler
            );
            sessionReady = true;
        } catch (RuntimeException e) {
            finishWithFallback("Display capture failed — saved sketch card");
            return START_NOT_STICKY;
        }

        beginCaptureCycle(INITIAL_CAPTURE_DELAY_MS, false);
        return START_NOT_STICKY;
    }

    private ImageReader createConfiguredImageReader(int width, int height) {
        ImageReader reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(r -> {
            if (frameHandled) {
                Image stale = r.acquireLatestImage();
                if (stale != null) stale.close();
                return;
            }
            if (SystemClock.uptimeMillis() < earliestFrameTimeMs) {
                Image early = r.acquireLatestImage();
                if (early != null) early.close();
                return;
            }
            tryAcquireFrame();
        }, mainHandler);
        return reader;
    }

    private void resizePersistentVirtualDisplay(int newWidth, int newHeight) {
        displayWidth = newWidth;
        displayHeight = newHeight;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        densityDpi = dm.densityDpi;

        ImageReader oldReader = imageReader;
        ImageReader newReader = createConfiguredImageReader(newWidth, newHeight);
        imageReader = newReader;

        try {
            virtualDisplay.resize(newWidth, newHeight, densityDpi);
            virtualDisplay.setSurface(newReader.getSurface());
        } catch (RuntimeException ignored) {
        }

        if (oldReader != null) {
            oldReader.setOnImageAvailableListener(null, null);
            try {
                oldReader.close();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void takePendingPayload() {
        if (sessionInkBitmap != null && sessionInkBitmap != pendingInkBitmap && !sessionInkBitmap.isRecycled()) {
            sessionInkBitmap.recycle();
        }
        sessionInkBitmap = pendingInkBitmap;
        sessionOffsetX = pendingOffsetX;
        sessionOffsetY = pendingOffsetY;
        sessionStatusBarHeight = pendingStatusBarHeight;
        sessionAction = pendingAction;
        sessionCallback = pendingCallback;
        pendingInkBitmap = null;
        pendingCallback = null;
    }

    private void beginCaptureCycle(long settleDelayMs, boolean takePending) {
        if (captureInProgress) {
            return;
        }
        if (takePending) {
            takePendingPayload();
        }
        captureInProgress = true;
        frameHandled = false;
        postDelayFrameCount = 0;
        if (firstCapturedFrame != null && !firstCapturedFrame.isRecycled()) {
            firstCapturedFrame.recycle();
            firstCapturedFrame = null;
        }

        // Flush any stale frame before waiting for clean post-hide image
        if (imageReader != null) {
            try {
                Image stale = imageReader.acquireLatestImage();
                if (stale != null) stale.close();
            } catch (RuntimeException ignored) {
            }
        }

        earliestFrameTimeMs = SystemClock.uptimeMillis() + settleDelayMs;
        mainHandler.removeCallbacks(pollFrameRunnable);
        mainHandler.removeCallbacks(timeoutRunnable);
        mainHandler.removeCallbacks(secondFrameFallbackRunnable);
        mainHandler.postDelayed(pollFrameRunnable, settleDelayMs);
        mainHandler.postDelayed(timeoutRunnable, CAPTURE_TIMEOUT_MS);
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }
        sessionReady = false;
        mainHandler.removeCallbacksAndMessages(null);
        releaseProjectionResources();
        if (firstCapturedFrame != null && !firstCapturedFrame.isRecycled()) {
            firstCapturedFrame.recycle();
            firstCapturedFrame = null;
        }
        Bitmap leftover = consumeSessionInk();
        if (leftover != null && !leftover.isRecycled()) {
            leftover.recycle();
        }
        super.onDestroy();
    }

    private void tryAcquireFrame() {
        if (frameHandled || imageReader == null) {
            return;
        }
        Image image = null;
        try {
            image = imageReader.acquireLatestImage();
            if (image == null) {
                mainHandler.postDelayed(pollFrameRunnable, 40L);
                return;
            }

            Bitmap decoded = unpackImageToBitmap(image, displayWidth, displayHeight);
            image.close();
            image = null;

            if (decoded == null) {
                mainHandler.postDelayed(pollFrameRunnable, 40L);
                return;
            }

            postDelayFrameCount++;
            // In persistent session mode, a single post-hide clean frame after 180ms is instant & crisp
            if (!keepSessionAlive && postDelayFrameCount == 1) {
                if (firstCapturedFrame != null && !firstCapturedFrame.isRecycled()) {
                    firstCapturedFrame.recycle();
                }
                firstCapturedFrame = decoded;
                mainHandler.removeCallbacks(secondFrameFallbackRunnable);
                mainHandler.postDelayed(secondFrameFallbackRunnable, SECOND_FRAME_WAIT_MS);
                mainHandler.postDelayed(pollFrameRunnable, 55L);
                return;
            }

            if (firstCapturedFrame != null && !firstCapturedFrame.isRecycled()) {
                firstCapturedFrame.recycle();
                firstCapturedFrame = null;
            }
            finalizeCapturedFrame(decoded);
        } catch (RuntimeException e) {
            if (image != null) {
                image.close();
            }
            if (!frameHandled) {
                if (firstCapturedFrame != null) {
                    Bitmap chosen = firstCapturedFrame;
                    firstCapturedFrame = null;
                    finalizeCapturedFrame(chosen);
                } else {
                    finishWithFallback("Capture error — saved sketch card");
                }
            }
        }
    }

    private void finalizeCapturedFrame(Bitmap screenBitmap) {
        if (frameHandled) {
            screenBitmap.recycle();
            return;
        }
        frameHandled = true;
        captureInProgress = false;
        mainHandler.removeCallbacks(timeoutRunnable);
        mainHandler.removeCallbacks(pollFrameRunnable);
        mainHandler.removeCallbacks(secondFrameFallbackRunnable);

        Bitmap ink = consumeSessionInk();
        ExportAction action = sessionAction;
        int cropTop = Math.max(0, Math.min(sessionStatusBarHeight, screenBitmap.getHeight() / 4));

        if (!keepSessionAlive) {
            releaseProjectionResources();
        }
        compositeAndDispatch(screenBitmap, ink, sessionOffsetX, sessionOffsetY, cropTop, action);
        notifyAndClearCallback();
        if (!keepSessionAlive) {
            stopSelf();
        }
    }

    private Bitmap unpackImageToBitmap(Image image, int targetW, int targetH) {
        if (image.getFormat() != PixelFormat.RGBA_8888 && image.getFormat() != ImageFormat.FLEX_RGBA_8888) {
            return null;
        }
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) return null;
        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();
        if (buffer == null) return null;
        buffer.rewind();

        int imgW = Math.min(targetW, image.getWidth());
        int imgH = Math.min(targetH, image.getHeight());
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int tightRowBytes = imgW * 4;

        if (pixelStride == 4 && rowStride == tightRowBytes && imgW == targetW && imgH == targetH) {
            Bitmap exact = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
            exact.copyPixelsFromBuffer(buffer);
            return exact;
        }

        int rowPadding = rowStride - pixelStride * imgW;
        if (pixelStride == 4 && rowPadding >= 0 && rowPadding % pixelStride == 0) {
            int paddedWidth = imgW + (rowPadding / pixelStride);
            int expectedBytes = rowStride * imgH;
            if (buffer.remaining() >= expectedBytes - rowPadding) {
                Bitmap padded = Bitmap.createBitmap(paddedWidth, imgH, Bitmap.Config.ARGB_8888);
                padded.copyPixelsFromBuffer(buffer);
                if (paddedWidth == imgW) return padded;
                Bitmap cropped = Bitmap.createBitmap(padded, 0, 0, imgW, imgH);
                padded.recycle();
                return cropped;
            }
        }

        byte[] tightBytes = new byte[tightRowBytes * imgH];
        byte[] rowBuf = new byte[Math.max(tightRowBytes, rowStride)];
        for (int row = 0; row < imgH; row++) {
            int rowStart = row * rowStride;
            if (rowStart >= buffer.limit()) break;
            buffer.position(rowStart);
            int readable = Math.min(rowStride, buffer.remaining());
            buffer.get(rowBuf, 0, readable);

            int dstRow = row * tightRowBytes;
            if (pixelStride == 4) {
                System.arraycopy(rowBuf, 0, tightBytes, dstRow, Math.min(tightRowBytes, readable));
            } else {
                for (int col = 0; col < imgW; col++) {
                    int srcIdx = col * pixelStride;
                    int dstIdx = dstRow + col * 4;
                    if (srcIdx + 3 < readable) {
                        tightBytes[dstIdx] = rowBuf[srcIdx];
                        tightBytes[dstIdx + 1] = rowBuf[srcIdx + 1];
                        tightBytes[dstIdx + 2] = rowBuf[srcIdx + 2];
                        tightBytes[dstIdx + 3] = rowBuf[srcIdx + 3];
                    }
                }
            }
        }

        Bitmap out = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
        out.copyPixelsFromBuffer(ByteBuffer.wrap(tightBytes));
        return out;
    }

    private void compositeAndDispatch(Bitmap screenBitmap, Bitmap inkBitmap,
                                      int offsetX, int offsetY,
                                      int statusBarCropTop, ExportAction action) {
        int outW = screenBitmap.getWidth();
        int outH = Math.max(1, screenBitmap.getHeight() - statusBarCropTop);
        Bitmap composited = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(composited);
            canvas.drawBitmap(screenBitmap, 0f, -statusBarCropTop, null);
            if (inkBitmap != null && !inkBitmap.isRecycled()) {
                canvas.drawBitmap(inkBitmap, offsetX, offsetY - statusBarCropTop, null);
            }
            dispatchBitmap(this, composited, action, "Screenshot copied", "Saved to Pictures/FloatSketch");
        } finally {
            screenBitmap.recycle();
            if (inkBitmap != null && !inkBitmap.isRecycled()) {
                inkBitmap.recycle();
            }
            composited.recycle();
        }
    }

    private void finishWithFallback(String toastMessage) {
        frameHandled = true;
        captureInProgress = false;
        mainHandler.removeCallbacksAndMessages(null);
        Bitmap ink = consumeSessionInk();
        ExportAction action = sessionAction;
        releaseProjectionResources();
        exportFallbackCard(this, ink, action, toastMessage);
        notifyAndClearCallback();
        stopSelf();
    }

    private Bitmap consumeSessionInk() {
        Bitmap b = sessionInkBitmap;
        sessionInkBitmap = null;
        return b;
    }

    private void notifyAndClearCallback() {
        SessionCallback cb = sessionCallback;
        sessionCallback = null;
        if (cb != null) {
            cb.onCaptureSessionFinished();
        }
    }

    private void releaseProjectionResources() {
        sessionReady = false;
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (RuntimeException ignored) {
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.setOnImageAvailableListener(null, null);
            try {
                imageReader.close();
            } catch (RuntimeException ignored) {
            }
            imageReader = null;
        }
        if (mediaProjection != null) {
            if (projectionCallback != null) {
                try {
                    mediaProjection.unregisterCallback(projectionCallback);
                } catch (RuntimeException ignored) {
                }
                projectionCallback = null;
            }
            try {
                mediaProjection.stop();
            } catch (RuntimeException ignored) {
            }
            mediaProjection = null;
        }
    }

    private static void exportFallbackCard(Context context, Bitmap inkBitmap,
                                           ExportAction action, String copyToast) {
        if (inkBitmap == null || inkBitmap.isRecycled()) {
            Toast.makeText(context, "No sketch to export", Toast.LENGTH_SHORT).show();
            return;
        }

        int w = inkBitmap.getWidth();
        int h = inkBitmap.getHeight();
        int[] rowPixels = new int[w];

        int minX = w, minY = h, maxX = -1, maxY = -1;
        double lumSum = 0.0;
        int lumCount = 0;

        for (int y = 0; y < h; y++) {
            inkBitmap.getPixels(rowPixels, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = rowPixels[x];
                int a = Color.alpha(c);
                if (a > 8) {
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                    if (a > 64) {
                        float r = Color.red(c) / 255f;
                        float g = Color.green(c) / 255f;
                        float b = Color.blue(c) / 255f;
                        lumSum += (0.2126 * r + 0.7152 * g + 0.0722 * b);
                        lumCount++;
                    }
                }
            }
        }

        int padPx = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, FALLBACK_PADDING_DP, context.getResources().getDisplayMetrics()));
        int cropL = (maxX >= 0) ? Math.max(0, minX - padPx) : 0;
        int cropT = (maxY >= 0) ? Math.max(0, minY - padPx) : 0;
        int cropR = (maxX >= 0) ? Math.min(w, maxX + padPx + 1) : w;
        int cropB = (maxY >= 0) ? Math.min(h, maxY + padPx + 1) : h;

        int rawW = Math.max(1, cropR - cropL);
        int rawH = Math.max(1, cropB - cropT);
        float maxSide = Math.max(rawW, rawH);
        float scale = (maxSide > MAX_FALLBACK_SIDE_PX) ? (MAX_FALLBACK_SIDE_PX / maxSide) : 1f;
        int outW = Math.max(1, Math.round(rawW * scale));
        int outH = Math.max(1, Math.round(rawH * scale));
        int bgColor = (lumCount == 0 || (lumSum / lumCount) >= 0.45)
                ? BubblePrefs.BoardMode.MATTE_SLATE.bgColor
                : BubblePrefs.BoardMode.WARM_PAPER.bgColor;

        Bitmap card = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(card);
            c.drawColor(bgColor);
            c.scale(scale, scale);
            c.drawBitmap(inkBitmap, -cropL, -cropT, null);
            dispatchBitmap(context, card, action, copyToast, "Saved sketch to Pictures/FloatSketch");
        } finally {
            inkBitmap.recycle();
            card.recycle();
        }
    }

    static void dispatchBitmap(Context context, Bitmap bitmap, ExportAction action,
                               String copyToast, String saveToast) {
        if (bitmap == null || bitmap.isRecycled()) {
            Toast.makeText(context, "Failed to export PNG", Toast.LENGTH_SHORT).show();
            return;
        }
        if (action == ExportAction.SAVE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                boolean saved = saveBitmapToGallery(context, bitmap);
                Toast.makeText(context, saved ? saveToast : "Failed to save to Gallery", Toast.LENGTH_SHORT).show();
                return;
            }
            Uri uri = saveBitmapToProvider(context, bitmap);
            dispatchUri(context, uri, true, copyToast);
            return;
        }
        Uri uri = saveBitmapToProvider(context, bitmap);
        dispatchUri(context, uri, action == ExportAction.SHARE, copyToast);
    }

    static boolean saveBitmapToGallery(Context context, Bitmap bitmap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        ContentResolver resolver = context.getContentResolver();
        String fileName = "FloatSketch_" + System.currentTimeMillis() + ".png";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + File.separator + GALLERY_SUBDIR);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (itemUri == null) return false;
        try (OutputStream out = resolver.openOutputStream(itemUri)) {
            if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                resolver.delete(itemUri, null, null);
                return false;
            }
        } catch (IOException e) {
            resolver.delete(itemUri, null, null);
            return false;
        }

        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        resolver.update(itemUri, values, null, null);
        return true;
    }

    static Uri saveBitmapToProvider(Context context, Bitmap bitmap) {
        File sketchesDir = prepareCleanSketchDir(context);
        if (sketchesDir == null) return null;
        File outFile = new File(sketchesDir, "floatsketch_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) return null;
        } catch (IOException e) {
            return null;
        }
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", outFile);
    }

    static File prepareCleanSketchDir(Context context) {
        File sketchesDir = new File(context.getCacheDir(), SKETCHES_DIR);
        if (!sketchesDir.exists() && !sketchesDir.mkdirs()) return null;
        File[] existing = sketchesDir.listFiles();
        if (existing != null) {
            for (File f : existing) {
                if (f.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        return sketchesDir;
    }

    static void dispatchUri(Context context, Uri uri, boolean isShare, String copyToast) {
        if (uri == null) {
            Toast.makeText(context, "Failed to save PNG", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isShare) {
            ClipboardManager cb = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newUri(context.getContentResolver(), "FloatSketch PNG", uri));
                Toast.makeText(context, copyToast, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(context, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        Intent baseShare = new Intent(Intent.ACTION_SEND);
        baseShare.setType("image/png");
        baseShare.putExtra(Intent.EXTRA_STREAM, uri);
        baseShare.setClipData(ClipData.newRawUri("FloatSketch PNG", uri));
        baseShare.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent chooser = Intent.createChooser(baseShare, "Share sketch");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            context.startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(context, "No app available to share PNG", Toast.LENGTH_SHORT).show();
        }
    }

    private void createNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "FloatSketch Screen Capture", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Keeps Live screen capture ready without repeated prompts");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent endIntent = new Intent(this, ScreenCaptureService.class);
        endIntent.setAction(ACTION_END_SESSION);
        PendingIntent endPi = PendingIntent.getService(
                this, 202, endIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_pencil)
                .setContentTitle("FloatSketch Live Capture")
                .setContentText("Ready for clean screenshots")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "End Session", endPi)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private static Rect getMaximumDisplayBounds(WindowManager wm, DisplayMetrics dm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return wm.getMaximumWindowMetrics().getBounds();
        }
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    @SuppressWarnings("deprecation")
    private static Intent getIntentExtraCompat(Intent intent, String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(key, Intent.class);
        }
        return intent.getParcelableExtra(key);
    }
}
