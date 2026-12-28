package com.floatsketch.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.util.EnumMap;
import java.util.Map;

/**
 * Foreground specialUse service hosting the FloatSketch v3 glass floating bubble,
 * drag-to-dismiss target, notification Draw/Stop actions, sleek frosted obsidian
 * icon pill dock with floating Shapes & Style popovers, and real MediaProjection
 * background screenshot compositing in Live (TRANSPARENT) mode.
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.floatsketch.app.action.START";
    public static final String ACTION_DRAW = "com.floatsketch.app.action.DRAW";
    public static final String ACTION_STOP = "com.floatsketch.app.action.STOP";

    private static final String CHANNEL_ID = "floatsketch_overlay_channel";
    private static final int NOTIFICATION_ID = 2001;
    private static final String SKETCHES_DIR = "sketches";

    private static final long AUTO_DIM_DELAY_MS = 3000L;
    private static final float AUTO_DIM_TARGET_ALPHA = 0.40f;
    private static final long HIDE_UI_DURATION_MS = 4000L;

    private static final int COLOR_DOCK_BG = 0xEB0D1017;
    private static final int COLOR_POPOVER_BG = 0xF20D1017;
    private static final int COLOR_GLASS_RIM = 0x29FFFFFF;
    private static final int COLOR_SEGMENT_BG = 0xFF1A2030;
    private static final int COLOR_ACCENT_BLUE = 0xFF2563EB;
    private static final int COLOR_ACCENT_CYAN = 0xFF06B6D4;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_MUTED = 0xFF94A3B8;

    private static volatile boolean running = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoDimRunnable = this::performAutoDim;
    private final Runnable restoreUiRunnable = this::restoreDockAfterTempHide;

    private BubblePrefs prefs;
    private WindowManager windowManager;
    private int touchSlop;

    // Floating bubble
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private boolean bubbleAdded = false;
    private boolean bubbleOnRight = true;
    private ValueAnimator snapAnimator;

    // Drag-to-dismiss target pill
    private TextView dismissPill;
    private WindowManager.LayoutParams dismissParams;
    private boolean dismissAdded = false;
    private boolean overDismissZone = false;

    // Full-screen overlay
    private FrameLayout overlayRoot;
    private WindowManager.LayoutParams overlayParams;
    private boolean overlayAdded = false;
    private SketchView sketchView;

    // Sleek obsidian pill dock & popovers
    private LinearLayout dockContainer;
    private LinearLayout dockPill;
    private LinearLayout shapesPopover;
    private LinearLayout stylePopover;
    private boolean dockAtTop = true;
    private boolean uiTempHidden = false;
    private Insets safeInsets = Insets.NONE;

    // Dock icon buttons
    private IconGlyphView moveBtn;
    private IconGlyphView penBtn;
    private IconGlyphView shapesBtn;
    private IconGlyphView eraserBtn;
    private StyleDotView styleDotBtn;
    private IconGlyphView undoBtn;
    private IconGlyphView redoBtn;
    private IconGlyphView trashBtn;
    private IconGlyphView copyBtn;
    private IconGlyphView shareBtn;
    private IconGlyphView hideBtn;

    // Shapes popover buttons
    private final Map<SketchView.Tool, IconGlyphView> shapeToolButtons = new EnumMap<>(SketchView.Tool.class);
    private SketchView.Tool lastShapeTool = SketchView.Tool.ARROW;

    // Style popover controls
    private View[] swatchViews;
    private View[] thicknessButtons;
    private final Map<BubblePrefs.CanvasMode, TextView> modeButtons = new EnumMap<>(BubblePrefs.CanvasMode.class);
    private IconGlyphView gridBtn;
    private IconGlyphView hideUiBtn;
    private IconGlyphView powerBtn;

    private final BroadcastReceiver prefsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BubblePrefs.ACTION_PREFS_CHANGED.equals(intent.getAction())) {
                applyLiveBubblePrefs();
            }
        }
    };

    public static boolean isRunning() {
        return running;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new BubblePrefs(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        ContextCompat.registerReceiver(
                this,
                prefsReceiver,
                new IntentFilter(BubblePrefs.ACTION_PREFS_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
        );

        createNotificationChannel();
        startForegroundCompat(buildNotification());
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null) ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission is required", Toast.LENGTH_SHORT).show();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_DRAW.equals(action)) {
            openOverlay();
            return START_STICKY;
        }

        if (!overlayAdded) {
            ensureBubbleAdded();
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (bubbleAdded && bubbleView != null && bubbleParams != null) {
            Rect screen = getScreenBounds();
            bubbleParams.x = computeDockX(screen.width(), bubbleParams.width, bubbleOnRight);
            bubbleParams.y = clamp(bubbleParams.y, dp(36),
                    Math.max(dp(36), screen.height() - bubbleParams.height - dp(48)));
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (overlayAdded && dockContainer != null) {
            applyDockPlacement();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (snapAnimator != null) {
            snapAnimator.cancel();
            snapAnimator = null;
        }
        try {
            unregisterReceiver(prefsReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        removeDismissPill();
        removeViewSafely(overlayRoot, overlayAdded);
        overlayAdded = false;
        removeViewSafely(bubbleView, bubbleAdded);
        bubbleAdded = false;
        super.onDestroy();
    }

    private void createNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "FloatSketch Overlay",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Keeps the floating FloatSketch bubble active with Draw and Stop actions");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent drawIntent = new Intent(this, OverlayService.class);
        drawIntent.setAction(ACTION_DRAW);
        PendingIntent drawPending = PendingIntent.getService(
                this,
                1,
                drawIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, OverlayService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this,
                2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("FloatSketch Active")
                .setContentText("Tap bubble to sketch • Use actions below")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPending)
                .addAction(R.drawable.ic_notification, "Draw", drawPending)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void ensureBubbleAdded() {
        if (bubbleAdded || !running) {
            return;
        }
        if (bubbleView == null) {
            bubbleView = new BubbleView(this);
            bubbleView.applyPrefs(prefs);
            bubbleView.setDockedRight(bubbleOnRight);
            setupBubbleTouchListener(bubbleView);
        } else {
            bubbleView.applyPrefs(prefs);
        }

        int bw = bubbleView.getBubbleWidthPx();
        int bh = bubbleView.getBubbleHeightPx();
        Rect screen = getScreenBounds();

        if (bubbleParams == null) {
            bubbleParams = new WindowManager.LayoutParams(
                    bw,
                    bh,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            bubbleParams.gravity = Gravity.TOP | Gravity.START;
            bubbleParams.x = computeDockX(screen.width(), bw, true);
            bubbleParams.y = Math.max(dp(120), (screen.height() - bh) / 2);
        } else {
            bubbleParams.width = bw;
            bubbleParams.height = bh;
            bubbleParams.x = computeDockX(screen.width(), bw, bubbleOnRight);
            bubbleParams.y = clamp(bubbleParams.y, dp(36),
                    Math.max(dp(36), screen.height() - bh - dp(48)));
        }

        if (!overlayAdded) {
            try {
                windowManager.addView(bubbleView, bubbleParams);
                bubbleAdded = true;
                brightenBubbleImmediately();
                scheduleAutoDim();
            } catch (RuntimeException e) {
                Toast.makeText(this, "Could not show floating bubble", Toast.LENGTH_SHORT).show();
                stopSelf();
            }
        }
    }

    private void applyLiveBubblePrefs() {
        if (bubbleView != null && bubbleParams != null) {
            bubbleView.applyPrefs(prefs);
            int bw = bubbleView.getBubbleWidthPx();
            int bh = bubbleView.getBubbleHeightPx();
            bubbleParams.width = bw;
            bubbleParams.height = bh;
            bubbleView.setDockedRight(bubbleOnRight);

            Rect screen = getScreenBounds();
            bubbleParams.x = computeDockX(screen.width(), bw, bubbleOnRight);
            bubbleParams.y = clamp(bubbleParams.y, dp(36),
                    Math.max(dp(36), screen.height() - bh - dp(48)));

            if (bubbleAdded) {
                try {
                    windowManager.updateViewLayout(bubbleView, bubbleParams);
                } catch (IllegalArgumentException ignored) {
                }
                brightenBubbleImmediately();
                scheduleAutoDim();
            }
        }

        if (sketchView != null && !overlayAdded && !sketchView.hasStrokes()) {
            sketchView.setCanvasMode(prefs.getDefaultCanvasMode());
            refreshStylePopoverUi();
        }
    }

    private void brightenBubbleImmediately() {
        handler.removeCallbacks(autoDimRunnable);
        if (bubbleView != null) {
            bubbleView.animate().cancel();
            bubbleView.setAlpha(prefs.getAlphaFraction());
        }
    }

    private void scheduleAutoDim() {
        handler.removeCallbacks(autoDimRunnable);
        if (bubbleAdded && prefs.isAutoDim()) {
            handler.postDelayed(autoDimRunnable, AUTO_DIM_DELAY_MS);
        }
    }

    private void performAutoDim() {
        if (!bubbleAdded || bubbleView == null || !prefs.isAutoDim()) {
            return;
        }
        float targetAlpha = Math.min(prefs.getAlphaFraction(), AUTO_DIM_TARGET_ALPHA);
        bubbleView.animate().alpha(targetAlpha).setDuration(360).start();
    }

    private int computeDockX(int screenWidth, int bubbleWidth, boolean rightSide) {
        int margin = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) ? 0 : dp(8);
        return rightSide ? Math.max(margin, screenWidth - bubbleWidth - margin) : margin;
    }

    private void setupBubbleTouchListener(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean isDragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (bubbleParams == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (snapAnimator != null) {
                            snapAnimator.cancel();
                        }
                        brightenBubbleImmediately();
                        initialX = bubbleParams.x;
                        initialY = bubbleParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        isDragging = false;
                        overDismissZone = false;
                        v.animate().scaleX(0.90f).scaleY(0.90f).setDuration(85).start();
                        return true;

                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!isDragging && Math.hypot(dx, dy) > touchSlop) {
                            isDragging = true;
                            showDismissPill();
                        }
                        if (isDragging) {
                            Rect screen = getScreenBounds();
                            int bw = bubbleParams.width;
                            int bh = bubbleParams.height;
                            bubbleParams.x = clamp(Math.round(initialX + dx), 0,
                                    Math.max(0, screen.width() - bw));
                            bubbleParams.y = clamp(Math.round(initialY + dy), dp(24),
                                    Math.max(dp(24), screen.height() - bh - dp(16)));
                            try {
                                windowManager.updateViewLayout(bubbleView, bubbleParams);
                            } catch (IllegalArgumentException ignored) {
                            }
                            updateDismissHoverState();
                        }
                        return true;
                    }

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(170)
                                .setInterpolator(new OvershootInterpolator(1.3f)).start();
                        if (isDragging) {
                            boolean shouldStop = overDismissZone
                                    && event.getActionMasked() == MotionEvent.ACTION_UP;
                            if (shouldStop) {
                                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                removeDismissPill();
                                stopSelf();
                                return true;
                            }
                            removeDismissPill();
                            snapBubbleToNearestEdge();
                            scheduleAutoDim();
                        } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                            openOverlay();
                        } else {
                            scheduleAutoDim();
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    private void showDismissPill() {
        if (dismissAdded) {
            return;
        }
        Rect screen = getScreenBounds();
        int pillW = dp(206);
        int pillH = dp(48);

        if (dismissPill == null) {
            dismissPill = new TextView(this);
            dismissPill.setText("✕  Drop here to stop");
            dismissPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            dismissPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            dismissPill.setTextColor(0xFFFFFFFF);
            dismissPill.setGravity(Gravity.CENTER);
            dismissPill.setSingleLine(true);
            dismissPill.setElevation(dp(10));
        }
        styleDismissPill(false);

        dismissParams = new WindowManager.LayoutParams(
                pillW,
                pillH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        dismissParams.gravity = Gravity.TOP | Gravity.START;
        dismissParams.x = (screen.width() - pillW) / 2;
        dismissParams.y = Math.max(dp(120), screen.height() - pillH - dp(54));

        try {
            dismissPill.setTranslationY(dp(64));
            dismissPill.setAlpha(0f);
            dismissPill.setScaleX(0.94f);
            dismissPill.setScaleY(0.94f);
            windowManager.addView(dismissPill, dismissParams);
            dismissAdded = true;
            dismissPill.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } catch (RuntimeException ignored) {
            dismissAdded = false;
        }
    }

    private void updateDismissHoverState() {
        if (!dismissAdded || dismissParams == null || bubbleParams == null || dismissPill == null) {
            return;
        }
        float bx = bubbleParams.x + bubbleParams.width * 0.5f;
        float by = bubbleParams.y + bubbleParams.height * 0.5f;
        int slop = dp(26);
        boolean inside = bx >= (dismissParams.x - slop)
                && bx <= (dismissParams.x + dismissParams.width + slop)
                && by >= (dismissParams.y - slop)
                && by <= (dismissParams.y + dismissParams.height + slop);

        if (inside != overDismissZone) {
            overDismissZone = inside;
            styleDismissPill(inside);
            dismissPill.animate()
                    .scaleX(inside ? 1.12f : 1.0f)
                    .scaleY(inside ? 1.12f : 1.0f)
                    .setDuration(130)
                    .setInterpolator(new OvershootInterpolator(1.2f))
                    .start();
            if (inside) {
                bubbleView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }
    }

    private void styleDismissPill(boolean active) {
        if (dismissPill == null) {
            return;
        }
        dismissPill.setBackground(makeRoundedBg(
                active ? 0xFFE11D48 : 0xCC7F1D1D,
                dp(999),
                active ? 0xFFFFFFFF : 0x88FDA4AF,
                active ? dp(2) : dp(1)
        ));
    }

    private void removeDismissPill() {
        overDismissZone = false;
        if (!dismissAdded || dismissPill == null) {
            return;
        }
        dismissPill.animate().cancel();
        removeViewSafely(dismissPill, true);
        dismissAdded = false;
    }

    private void snapBubbleToNearestEdge() {
        if (!bubbleAdded || bubbleView == null || bubbleParams == null) {
            return;
        }
        Rect screen = getScreenBounds();
        int bw = bubbleParams.width;
        int startX = bubbleParams.x;
        boolean rightSide = startX > (screen.width() - bw) / 2;
        bubbleOnRight = rightSide;
        bubbleView.setDockedRight(rightSide);

        int targetX = computeDockX(screen.width(), bw, rightSide);
        snapAnimator = ValueAnimator.ofInt(startX, targetX);
        snapAnimator.setDuration(240);
        snapAnimator.setInterpolator(new OvershootInterpolator(0.95f));
        snapAnimator.addUpdateListener(animation -> {
            if (!bubbleAdded || bubbleView == null || bubbleParams == null) {
                return;
            }
            bubbleParams.x = (int) animation.getAnimatedValue();
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (IllegalArgumentException ignored) {
            }
        });
        snapAnimator.start();
    }

    private void openOverlay() {
        if (overlayAdded) {
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission revoked", Toast.LENGTH_SHORT).show();
            stopSelf();
            return;
        }

        handler.removeCallbacks(autoDimRunnable);
        removeDismissPill();

        if (overlayRoot == null) {
            buildOverlayUi();
        } else if (!sketchView.hasStrokes()) {
            sketchView.setCanvasMode(prefs.getDefaultCanvasMode());
            refreshStylePopoverUi();
        }

        if (overlayParams == null) {
            overlayParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            overlayParams.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                overlayParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }

        removeViewSafely(bubbleView, bubbleAdded);
        bubbleAdded = false;

        try {
            windowManager.addView(overlayRoot, overlayParams);
            overlayAdded = true;
            closePopovers();
            uiTempHidden = false;
            dockContainer.setVisibility(View.VISIBLE);
            dockContainer.setAlpha(1f);
            applyDockPlacement();
            overlayRoot.requestFocus();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to open drawing overlay", Toast.LENGTH_SHORT).show();
            ensureBubbleAdded();
        }
    }

    private void hideOverlay(boolean restoreBubble) {
        handler.removeCallbacks(restoreUiRunnable);
        closePopovers();
        uiTempHidden = false;
        if (overlayAdded) {
            removeViewSafely(overlayRoot, true);
            overlayAdded = false;
        }
        if (restoreBubble) {
            ensureBubbleAdded();
        } else {
            removeViewSafely(bubbleView, bubbleAdded);
            bubbleAdded = false;
        }
    }

    private void buildOverlayUi() {
        overlayRoot = new FrameLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    if (uiTempHidden) {
                        restoreDockAfterTempHide();
                    } else if (isAnyPopoverOpen()) {
                        closePopovers();
                    } else {
                        hideOverlay(true);
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        overlayRoot.setBackgroundColor(0x00000000);
        overlayRoot.setFocusable(true);
        overlayRoot.setFocusableInTouchMode(true);

        sketchView = new SketchView(this);
        sketchView.setCanvasMode(prefs.getDefaultCanvasMode());
        sketchView.setOnHistoryChangeListener(this::updateHistoryButtons);
        overlayRoot.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Floating container holding the Obsidian Pill Dock + popovers
        dockContainer = new LinearLayout(this);
        dockContainer.setOrientation(LinearLayout.VERTICAL);
        dockContainer.setGravity(Gravity.CENTER_HORIZONTAL);

        dockPill = buildObsidianDock();
        shapesPopover = buildShapesPopover();
        stylePopover = buildStylePopover();

        shapesPopover.setVisibility(View.GONE);
        stylePopover.setVisibility(View.GONE);

        dockContainer.addView(dockPill);
        dockContainer.addView(shapesPopover, popoverLayoutParams());
        dockContainer.addView(stylePopover, popoverLayoutParams());

        overlayRoot.addView(dockContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        ));

        ViewCompat.setOnApplyWindowInsetsListener(overlayRoot, (v, insets) -> {
            safeInsets = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            applyDockPlacement();
            return insets;
        });

        refreshToolState(SketchView.Tool.PEN);
        refreshStylePopoverUi();
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private LinearLayout buildObsidianDock() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(makeRoundedBg(COLOR_DOCK_BG, dp(28), COLOR_GLASS_RIM, dp(1)));
        pill.setElevation(dp(14));
        pill.setPadding(dp(7), dp(5), dp(7), dp(5));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        moveBtn = makeGlyph(IconGlyphView.Glyph.MOVE, "Move dock top or bottom", 36);
        moveBtn.setOnClickListener(v -> {
            dockAtTop = !dockAtTop;
            applyDockPlacement();
        });
        row.addView(moveBtn, glyphParams(2));

        row.addView(makeHairlineDivider());

        penBtn = makeGlyph(IconGlyphView.Glyph.PEN, "Pen tool", 36);
        penBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.PEN);
        });
        row.addView(penBtn, glyphParams(2));

        shapesBtn = makeGlyph(glyphForTool(lastShapeTool), "Shape tools", 36);
        shapesBtn.setAccentColor(IconGlyphView.ACCENT_CYAN);
        shapesBtn.setOnClickListener(v -> togglePopover(shapesPopover));
        row.addView(shapesBtn, glyphParams(2));

        eraserBtn = makeGlyph(IconGlyphView.Glyph.ERASER, "Eraser tool", 36);
        eraserBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.ERASER);
        });
        row.addView(eraserBtn, glyphParams(2));

        styleDotBtn = new StyleDotView(this);
        styleDotBtn.setOnClickListener(v -> togglePopover(stylePopover));
        row.addView(styleDotBtn, glyphParams(3));

        row.addView(makeHairlineDivider());

        undoBtn = makeGlyph(IconGlyphView.Glyph.UNDO, "Undo", 34);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, glyphParams(1));

        redoBtn = makeGlyph(IconGlyphView.Glyph.REDO, "Redo", 34);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, glyphParams(1));

        trashBtn = makeGlyph(IconGlyphView.Glyph.TRASH, "Clear canvas", 34);
        trashBtn.setOnClickListener(v -> sketchView.clearCanvas());
        row.addView(trashBtn, glyphParams(2));

        row.addView(makeHairlineDivider());

        copyBtn = makeGlyph(IconGlyphView.Glyph.COPY, "Copy PNG to clipboard", 36);
        copyBtn.setPrimaryPill(true);
        copyBtn.setAccentColor(COLOR_ACCENT_BLUE);
        copyBtn.setPillCornerDp(18f);
        copyBtn.setOnClickListener(v -> handleExportAction(false));
        row.addView(copyBtn, glyphParams(3));

        shareBtn = makeGlyph(IconGlyphView.Glyph.SHARE, "Share PNG", 36);
        shareBtn.setOnClickListener(v -> handleExportAction(true));
        row.addView(shareBtn, glyphParams(2));

        hideBtn = makeGlyph(IconGlyphView.Glyph.HIDE, "Hide to bubble (long-press to stop)", 34);
        hideBtn.setIdleIconColor(0xFFCBD5E1);
        hideBtn.setOnClickListener(v -> hideOverlay(true));
        hideBtn.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            stopSelf();
            return true;
        });
        row.addView(hideBtn, glyphParams(0));

        scroll.addView(row);
        pill.addView(scroll);
        return pill;
    }

    private LinearLayout buildShapesPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.HORIZONTAL);
        pop.setGravity(Gravity.CENTER_VERTICAL);
        pop.setBackground(makeRoundedBg(COLOR_POPOVER_BG, dp(20), COLOR_GLASS_RIM, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(8), dp(6), dp(8), dp(6));

        addShapeChoice(pop, SketchView.Tool.ARROW, IconGlyphView.Glyph.ARROW, "Arrow vector");
        addShapeChoice(pop, SketchView.Tool.LINE, IconGlyphView.Glyph.LINE, "Straight line");
        addShapeChoice(pop, SketchView.Tool.CIRCLE, IconGlyphView.Glyph.CIRCLE, "Circle");
        addShapeChoice(pop, SketchView.Tool.BOX, IconGlyphView.Glyph.RECT, "Rectangle");

        return pop;
    }

    private void addShapeChoice(LinearLayout parent, SketchView.Tool tool,
                                IconGlyphView.Glyph glyph, String desc) {
        IconGlyphView btn = makeGlyph(glyph, desc, 38);
        btn.setAccentColor(IconGlyphView.ACCENT_CYAN);
        btn.setOnClickListener(v -> {
            lastShapeTool = tool;
            selectTool(tool);
            closePopovers();
        });
        shapeToolButtons.put(tool, btn);
        parent.addView(btn, glyphParams(tool == SketchView.Tool.BOX ? 0 : 4));
    }

    private LinearLayout buildStylePopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(COLOR_POPOVER_BG, dp(22), COLOR_GLASS_RIM, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(10), dp(12), dp(10));

        // Row 1: 6 curated ink swatches
        LinearLayout swatchRow = new LinearLayout(this);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchRow.setGravity(Gravity.CENTER_VERTICAL);

        swatchViews = new View[SketchView.INK_SWATCH_COUNT];
        for (int i = 0; i < SketchView.INK_SWATCH_COUNT; i++) {
            final int index = i;
            View swatch = new View(this);
            int size = dp(28);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(size, size);
            if (i < SketchView.INK_SWATCH_COUNT - 1) {
                slp.setMarginEnd(dp(10));
            }
            swatch.setLayoutParams(slp);
            swatch.setOnClickListener(v -> {
                sketchView.setSelectedSwatchIndex(index);
                if (sketchView.getTool() == SketchView.Tool.ERASER) {
                    selectTool(SketchView.Tool.PEN);
                }
                refreshStylePopoverUi();
            });
            swatchViews[i] = swatch;
            swatchRow.addView(swatch);
        }
        pop.addView(swatchRow);

        // Row 2: Thickness selector dots (S / M / L) + Grid + Hide UI 4s + Stop
        LinearLayout controlsRow = new LinearLayout(this);
        controlsRow.setOrientation(LinearLayout.HORIZONTAL);
        controlsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        crLp.topMargin = dp(10);
        controlsRow.setLayoutParams(crLp);

        thicknessButtons = new View[SketchView.THICKNESS_VALUES.length];
        float[] dotRadiiDp = new float[] { 3.2f, 5.2f, 7.6f };
        for (int i = 0; i < SketchView.THICKNESS_VALUES.length; i++) {
            final int idx = i;
            FrameLayout chip = new FrameLayout(this);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(34), dp(32));
            clp.setMarginEnd(dp(6));
            chip.setLayoutParams(clp);
            chip.setContentDescription("Stroke size " + SketchView.THICKNESS_LABELS[i]);

            View dot = new View(this);
            int d = Math.round(dp(Math.round(dotRadiiDp[i] * 2f)));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(d, d, Gravity.CENTER);
            dot.setLayoutParams(dlp);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(COLOR_TEXT_PRIMARY);
            dot.setBackground(circle);
            chip.addView(dot);

            chip.setOnClickListener(v -> {
                sketchView.setThicknessIndex(idx);
                refreshStylePopoverUi();
            });
            thicknessButtons[i] = chip;
            controlsRow.addView(chip);
        }

        View flexSpace = new View(this);
        controlsRow.addView(flexSpace, new LinearLayout.LayoutParams(0, 1, 1f));

        gridBtn = makeGlyph(IconGlyphView.Glyph.GRID, "Toggle dot grid", 32);
        gridBtn.setOnClickListener(v -> {
            sketchView.toggleDotGrid();
            refreshStylePopoverUi();
        });
        controlsRow.addView(gridBtn, glyphParams(4));

        hideUiBtn = makeGlyph(IconGlyphView.Glyph.EYE, "Hide toolbar for 4 seconds", 32);
        hideUiBtn.setAccentColor(COLOR_ACCENT_CYAN);
        hideUiBtn.setOnClickListener(v -> {
            closePopovers();
            hideDockTemporarily();
        });
        controlsRow.addView(hideUiBtn, glyphParams(4));

        powerBtn = makeGlyph(IconGlyphView.Glyph.POWER, "Stop FloatSketch", 32);
        powerBtn.setIdleIconColor(0xFFFDA4AF);
        powerBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            stopSelf();
        });
        controlsRow.addView(powerBtn, glyphParams(0));

        pop.addView(controlsRow);

        // Row 3: Live / Dark / White segmented mode pills
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setBackground(makeRoundedBg(COLOR_SEGMENT_BG, dp(14), 0x1AFFFFFF, dp(1)));
        modeRow.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        mrLp.topMargin = dp(10);
        modeRow.setLayoutParams(mrLp);

        BubblePrefs.CanvasMode[] modes = BubblePrefs.CanvasMode.values();
        for (int i = 0; i < modes.length; i++) {
            final BubblePrefs.CanvasMode mode = modes[i];
            TextView pill = new TextView(this);
            pill.setText(mode.label);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(10), dp(6), dp(10), dp(6));
            pill.setSingleLine(true);
            pill.setOnClickListener(v -> {
                sketchView.setCanvasMode(mode);
                refreshStylePopoverUi();
            });
            modeButtons.put(mode, pill);
            modeRow.addView(pill, new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
            ));
        }
        pop.addView(modeRow);

        return pop;
    }

    private void selectTool(SketchView.Tool tool) {
        sketchView.setTool(tool);
        refreshToolState(tool);
    }

    private void refreshToolState(SketchView.Tool selected) {
        boolean isShape = (selected == SketchView.Tool.ARROW
                || selected == SketchView.Tool.LINE
                || selected == SketchView.Tool.CIRCLE
                || selected == SketchView.Tool.BOX);

        if (penBtn != null) {
            penBtn.setActive(selected == SketchView.Tool.PEN);
        }
        if (eraserBtn != null) {
            eraserBtn.setActive(selected == SketchView.Tool.ERASER);
        }
        if (shapesBtn != null) {
            shapesBtn.setGlyph(glyphForTool(lastShapeTool));
            shapesBtn.setActive(isShape);
        }
        for (Map.Entry<SketchView.Tool, IconGlyphView> entry : shapeToolButtons.entrySet()) {
            entry.getValue().setActive(entry.getKey() == selected);
        }
    }

    private void refreshStylePopoverUi() {
        if (sketchView == null) {
            return;
        }
        BubblePrefs.CanvasMode mode = sketchView.getCanvasMode();
        int selectedSwatch = sketchView.getSelectedSwatchIndex();

        if (swatchViews != null) {
            for (int i = 0; i < swatchViews.length; i++) {
                int color = SketchView.getSwatchColor(i, mode);
                boolean active = (i == selectedSwatch);
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.OVAL);
                gd.setColor(color);
                if (active) {
                    gd.setStroke(dp(3), COLOR_ACCENT_CYAN);
                } else {
                    gd.setStroke(dp(1), color == SketchView.INK_ADAPTIVE_DARK ? 0x99FFFFFF : 0x55FFFFFF);
                }
                swatchViews[i].setBackground(gd);
                swatchViews[i].setScaleX(active ? 1.14f : 1f);
                swatchViews[i].setScaleY(active ? 1.14f : 1f);
            }
        }

        if (thicknessButtons != null) {
            int activeIdx = sketchView.getThicknessIndex();
            for (int i = 0; i < thicknessButtons.length; i++) {
                boolean active = (i == activeIdx);
                thicknessButtons[i].setBackground(makeRoundedBg(
                        active ? COLOR_ACCENT_BLUE : COLOR_SEGMENT_BG,
                        dp(10),
                        active ? 0xFF60A5FA : 0x22FFFFFF,
                        dp(1)
                ));
            }
        }

        for (Map.Entry<BubblePrefs.CanvasMode, TextView> entry : modeButtons.entrySet()) {
            boolean active = (entry.getKey() == mode);
            TextView tv = entry.getValue();
            tv.setTextColor(active ? 0xFFFFFFFF : COLOR_TEXT_MUTED);
            tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            tv.setBackground(active
                    ? makeRoundedBg(COLOR_ACCENT_BLUE, dp(11), 0x55FFFFFF, dp(1))
                    : null);
        }

        if (gridBtn != null) {
            gridBtn.setActive(sketchView.isShowDotGrid());
            gridBtn.setAccentColor(COLOR_ACCENT_BLUE);
        }
        if (hideUiBtn != null) {
            hideUiBtn.setVisibility(mode == BubblePrefs.CanvasMode.TRANSPARENT ? View.VISIBLE : View.GONE);
        }
        if (styleDotBtn != null) {
            styleDotBtn.update(sketchView.getCurrentInkColor(), sketchView.getThicknessIndex());
        }
    }

    private void updateHistoryButtons(boolean canUndo, boolean canRedo) {
        if (undoBtn != null) {
            undoBtn.setEnabled(canUndo);
            undoBtn.setAlpha(canUndo ? 1f : 0.34f);
        }
        if (redoBtn != null) {
            redoBtn.setEnabled(canRedo);
            redoBtn.setAlpha(canRedo ? 1f : 0.34f);
        }
    }

    private void togglePopover(LinearLayout target) {
        if (target == null) {
            return;
        }
        boolean show = (target.getVisibility() != View.VISIBLE);
        closePopovers();
        if (show) {
            refreshStylePopoverUi();
            target.setVisibility(View.VISIBLE);
            target.setAlpha(0f);
            target.setScaleX(0.94f);
            target.setScaleY(0.94f);
            target.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(170)
                    .setInterpolator(new OvershootInterpolator(1.1f))
                    .start();
        }
    }

    private void closePopovers() {
        if (shapesPopover != null) {
            shapesPopover.setVisibility(View.GONE);
        }
        if (stylePopover != null) {
            stylePopover.setVisibility(View.GONE);
        }
    }

    private boolean isAnyPopoverOpen() {
        return (shapesPopover != null && shapesPopover.getVisibility() == View.VISIBLE)
                || (stylePopover != null && stylePopover.getVisibility() == View.VISIBLE);
    }

    private void applyDockPlacement() {
        if (dockContainer == null || dockPill == null || shapesPopover == null || stylePopover == null) {
            return;
        }
        // Reorder popovers so they always open toward the center of the screen
        dockContainer.removeAllViews();
        if (dockAtTop) {
            dockContainer.addView(dockPill);
            dockContainer.addView(shapesPopover, popoverLayoutParams());
            dockContainer.addView(stylePopover, popoverLayoutParams());
        } else {
            dockContainer.addView(shapesPopover, popoverLayoutParams());
            dockContainer.addView(stylePopover, popoverLayoutParams());
            dockContainer.addView(dockPill);
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (dockAtTop ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL
        );
        lp.leftMargin = safeInsets.left + dp(8);
        lp.rightMargin = safeInsets.right + dp(8);
        lp.topMargin = dockAtTop ? (safeInsets.top + dp(10)) : 0;
        lp.bottomMargin = dockAtTop ? 0 : (safeInsets.bottom + dp(12));
        dockContainer.setLayoutParams(lp);
    }

    private void hideDockTemporarily() {
        if (dockContainer == null || uiTempHidden) {
            return;
        }
        uiTempHidden = true;
        handler.removeCallbacks(restoreUiRunnable);
        dockContainer.animate()
                .alpha(0f)
                .setDuration(140)
                .withEndAction(() -> {
                    if (uiTempHidden && dockContainer != null) {
                        dockContainer.setVisibility(View.INVISIBLE);
                    }
                })
                .start();
        Toast.makeText(this, "Toolbar hidden for 4s", Toast.LENGTH_SHORT).show();
        handler.postDelayed(restoreUiRunnable, HIDE_UI_DURATION_MS);
    }

    private void restoreDockAfterTempHide() {
        handler.removeCallbacks(restoreUiRunnable);
        uiTempHidden = false;
        if (dockContainer != null) {
            dockContainer.setVisibility(View.VISIBLE);
            dockContainer.animate().alpha(1f).setDuration(170).start();
        }
    }

    private void handleExportAction(boolean isShare) {
        if (sketchView == null) {
            return;
        }
        closePopovers();

        if (sketchView.getCanvasMode() == BubblePrefs.CanvasMode.TRANSPARENT) {
            // Real background screenshot + ink composite pipeline
            int[] loc = new int[2];
            sketchView.getLocationOnScreen(loc);
            Bitmap inkBitmap = sketchView.exportInkOnlyBitmap();
            if (inkBitmap == null) {
                Toast.makeText(this, "Failed to prepare sketch", Toast.LENGTH_SHORT).show();
                return;
            }

            ScreenCaptureService.prepareSession(
                    inkBitmap,
                    loc[0],
                    loc[1],
                    isShare,
                    this::ensureBubbleAdded
            );

            // Hide both overlay & bubble so zero FloatSketch pixels appear in capture
            hideOverlay(false);

            Intent permIntent = new Intent(this, CapturePermissionActivity.class);
            permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(permIntent);
            return;
        }

        // DARK / WHITE templates: instant zero-popup smart auto-crop PNG export
        File sketchesDir = new File(getCacheDir(), SKETCHES_DIR);
        if (!sketchesDir.exists() && !sketchesDir.mkdirs()) {
            Toast.makeText(this, "Failed to create sketch cache", Toast.LENGTH_SHORT).show();
            return;
        }
        File outFile = new File(sketchesDir, "floatsketch_" + System.currentTimeMillis() + ".png");
        if (!sketchView.exportToPngFile(outFile)) {
            Toast.makeText(this, "Failed to export sketch", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                getPackageName() + ".fileprovider",
                outFile
        );
        hideOverlay(true);
        ScreenCaptureService.dispatchUri(this, uri, isShare, "Cropped PNG copied!");
    }

    private IconGlyphView makeGlyph(IconGlyphView.Glyph glyph, String desc, int sizeDp) {
        IconGlyphView v = new IconGlyphView(this, glyph, desc);
        v.setButtonSizeDp(sizeDp);
        return v;
    }

    private static IconGlyphView.Glyph glyphForTool(SketchView.Tool tool) {
        switch (tool) {
            case LINE:
                return IconGlyphView.Glyph.LINE;
            case CIRCLE:
                return IconGlyphView.Glyph.CIRCLE;
            case BOX:
                return IconGlyphView.Glyph.RECT;
            case ARROW:
            default:
                return IconGlyphView.Glyph.ARROW;
        }
    }

    private LinearLayout.LayoutParams glyphParams(int marginEndDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        if (marginEndDp > 0) {
            lp.setMarginEnd(dp(marginEndDp));
        }
        return lp;
    }

    private LinearLayout.LayoutParams popoverLayoutParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        return lp;
    }

    private View makeHairlineDivider() {
        View v = new View(this);
        v.setBackgroundColor(0x26FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(20));
        lp.setMarginStart(dp(3));
        lp.setMarginEnd(dp(5));
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable makeRoundedBg(int fillColor, float radiusPx, int strokeColor, int strokeWidthPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, strokeColor);
        }
        return gd;
    }

    private Rect getScreenBounds() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return windowManager.getCurrentWindowMetrics().getBounds();
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    private void removeViewSafely(View view, boolean isAdded) {
        if (view == null || !isAdded) {
            return;
        }
        try {
            windowManager.removeView(view);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        ));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * Compact dock button displaying the live current ink color dot ringed by
     * stroke-thickness width (S / M / L).
     */
    private final class StyleDotView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int inkColor = 0xFF06B6D4;
        private int thicknessIdx = 1;

        StyleDotView(Context context) {
            super(context);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setColor(0x88FFFFFF);
            dotPaint.setStyle(Paint.Style.FILL);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(0xFF1A2030);
            setClickable(true);
            setFocusable(true);
            setContentDescription("Brush color, size, and canvas mode");
        }

        void update(int color, int thicknessIndex) {
            this.inkColor = color;
            this.thicknessIdx = thicknessIndex;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int px = dp(36);
            setMeasuredDimension(resolveSize(px, widthMeasureSpec), resolveSize(px, heightMeasureSpec));
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animate().scaleX(0.90f).scaleY(0.90f).setDuration(80).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animate().scaleX(1f).scaleY(1f).setDuration(180)
                        .setInterpolator(new OvershootInterpolator(1.5f)).start();
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float outerR = Math.min(cx, cy) - dp(4);
            canvas.drawCircle(cx, cy, outerR, bgPaint);

            float ringStroke = dp(1) + thicknessIdx * dp(1);
            ringPaint.setStrokeWidth(ringStroke);
            canvas.drawCircle(cx, cy, outerR - ringStroke * 0.5f, ringPaint);

            float dotRadius = dp(5) + thicknessIdx * dp(1);
            dotPaint.setColor(inkColor);
            canvas.drawCircle(cx, cy, dotRadius, dotPaint);
        }
    }
}
