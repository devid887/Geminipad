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
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.util.EnumMap;
import java.util.Map;

/**
 * Foreground specialUse service hosting the FloatSketch v4 calm matte floating bubble,
 * drag-to-dismiss target, notification Draw/Stop actions, Warm Matte Charcoal dock
 * with Shapes, Boards (6 boards + 4 patterns + zoom), and Style (10 inks + 4 weights)
 * popovers, and status-bar-cropped Live screenshot compositing.
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.floatsketch.app.action.START";
    public static final String ACTION_DRAW = "com.floatsketch.app.action.DRAW";
    public static final String ACTION_STOP = "com.floatsketch.app.action.STOP";

    private static final String CHANNEL_ID = "floatsketch_overlay_channel";
    private static final int NOTIFICATION_ID = 2001;

    private static final long AUTO_DIM_DELAY_MS = 3000L;
    private static final float AUTO_DIM_TARGET_ALPHA = 0.40f;
    private static final long HIDE_UI_DURATION_MS = 4000L;

    // Calm Matte Studio palette
    private static final int COLOR_DOCK_BG = 0xEB141417;
    private static final int COLOR_POPOVER_BG = 0xF5141417;
    private static final int COLOR_BORDER = 0xFF2B2B32;
    private static final int COLOR_SURFACE_SUB = 0xFF1F1F24;
    private static final int COLOR_ALABASTER = 0xFFEDE9E0;
    private static final int COLOR_DARK_TEXT = 0xFF121214;
    private static final int COLOR_OFF_WHITE = 0xFFF2EFE9;
    private static final int COLOR_MUTED_ASH = 0xFF8E8E98;
    private static final int COLOR_SAND = 0xFFD4A373;
    private static final int COLOR_TERRACOTTA = 0xFFC86D61;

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
    private TextView zoomPill;

    // Dock & popovers
    private LinearLayout dockContainer;
    private LinearLayout dockPill;
    private LinearLayout shapesPopover;
    private LinearLayout boardsPopover;
    private LinearLayout stylePopover;
    private boolean dockAtTop = true;
    private boolean uiTempHidden = false;
    private Insets safeInsets = Insets.NONE;
    private int statusBarHeightPx = 0;

    // Dock buttons
    private IconGlyphView penBtn;
    private IconGlyphView highlighterBtn;
    private IconGlyphView shapesBtn;
    private IconGlyphView eraserBtn;
    private IconGlyphView boardsBtn;
    private StyleDotView styleDotBtn;
    private IconGlyphView undoBtn;
    private IconGlyphView redoBtn;

    // Shapes popover
    private final Map<SketchView.Tool, IconGlyphView> shapeToolButtons = new EnumMap<>(SketchView.Tool.class);
    private SketchView.Tool lastShapeTool = SketchView.Tool.ARROW;

    // Boards popover
    private final Map<BubblePrefs.BoardMode, LinearLayout> boardCards = new EnumMap<>(BubblePrefs.BoardMode.class);
    private final Map<BubblePrefs.BoardPattern, TextView> patternPills = new EnumMap<>(BubblePrefs.BoardPattern.class);
    private LinearLayout patternRow;
    private LinearLayout zoomRow;
    private TextView popoverZoomLabel;

    // Style popover
    private View[] swatchViews;
    private View[] weightChips;
    private IconGlyphView hideUiBtn;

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
        // Privacy guarantee: wipe temporary cached PNGs when service shuts down
        ScreenCaptureService.purgeAllCachedSketches(this);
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
        channel.setDescription("Keeps the floating FloatSketch bubble active with Draw and Stop controls");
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
                .setContentText("Tap bubble to sketch")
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
            sketchView.setBoardMode(prefs.getDefaultBoardMode());
            sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
            refreshBoardsPopoverUi();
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
                                .setInterpolator(new OvershootInterpolator(1.2f)).start();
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
            dismissPill.setTextColor(0xFFFAF8F5);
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
                    .scaleX(inside ? 1.10f : 1.0f)
                    .scaleY(inside ? 1.10f : 1.0f)
                    .setDuration(130)
                    .setInterpolator(new OvershootInterpolator(1.1f))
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
                active ? COLOR_TERRACOTTA : 0xD9592E29,
                dp(999),
                active ? 0xFFFAF8F5 : 0x88E5B8B2,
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
        snapAnimator.setInterpolator(new OvershootInterpolator(0.9f));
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
            sketchView.setBoardMode(prefs.getDefaultBoardMode());
            sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
            refreshBoardsPopoverUi();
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
        sketchView.setBoardMode(prefs.getDefaultBoardMode());
        sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
        sketchView.setOnHistoryChangeListener(this::updateHistoryButtons);
        sketchView.setOnTransformChangeListener(this::onTransformChanged);
        overlayRoot.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Compact frosted zoom reset pill shown when zoomed or panned on non-Live boards
        zoomPill = new TextView(this);
        zoomPill.setText("100%");
        zoomPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        zoomPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        zoomPill.setTextColor(COLOR_OFF_WHITE);
        zoomPill.setBackground(makeRoundedBg(COLOR_DOCK_BG, dp(999), COLOR_BORDER, dp(1)));
        zoomPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomPill.setElevation(dp(8));
        zoomPill.setVisibility(View.GONE);
        zoomPill.setOnClickListener(v -> sketchView.resetView());
        overlayRoot.addView(zoomPill);

        // Floating container holding the matte dock + popovers
        dockContainer = new LinearLayout(this);
        dockContainer.setOrientation(LinearLayout.VERTICAL);
        dockContainer.setGravity(Gravity.CENTER_HORIZONTAL);

        dockPill = buildMatteDock();
        shapesPopover = buildShapesPopover();
        boardsPopover = buildBoardsPopover();
        stylePopover = buildStylePopover();

        shapesPopover.setVisibility(View.GONE);
        boardsPopover.setVisibility(View.GONE);
        stylePopover.setVisibility(View.GONE);

        dockContainer.addView(dockPill);
        dockContainer.addView(shapesPopover, popoverLayoutParams());
        dockContainer.addView(boardsPopover, popoverLayoutParams());
        dockContainer.addView(stylePopover, popoverLayoutParams());

        overlayRoot.addView(dockContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        ));

        ViewCompat.setOnApplyWindowInsetsListener(overlayRoot, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            statusBarHeightPx = statusBars.top;
            safeInsets = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            applyDockPlacement();
            return insets;
        });

        refreshToolState(SketchView.Tool.PEN);
        refreshBoardsPopoverUi();
        refreshStylePopoverUi();
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private LinearLayout buildMatteDock() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(makeRoundedBg(COLOR_DOCK_BG, dp(26), COLOR_BORDER, dp(1)));
        pill.setElevation(dp(14));
        pill.setPadding(dp(7), dp(5), dp(7), dp(5));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        IconGlyphView moveBtn = makeGlyph(IconGlyphView.Glyph.MOVE, "Move dock top or bottom", 34);
        moveBtn.setOnClickListener(v -> {
            dockAtTop = !dockAtTop;
            applyDockPlacement();
        });
        row.addView(moveBtn, glyphParams(2));

        row.addView(makeHairlineDivider());

        penBtn = makeGlyph(IconGlyphView.Glyph.PEN, "Pen", 34);
        penBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.PEN);
        });
        row.addView(penBtn, glyphParams(2));

        highlighterBtn = makeGlyph(IconGlyphView.Glyph.HIGHLIGHTER, "Highlighter", 34);
        highlighterBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.HIGHLIGHTER);
        });
        row.addView(highlighterBtn, glyphParams(2));

        shapesBtn = makeGlyph(glyphForTool(lastShapeTool), "Shape tools", 34);
        shapesBtn.setOnClickListener(v -> togglePopover(shapesPopover));
        row.addView(shapesBtn, glyphParams(2));

        eraserBtn = makeGlyph(IconGlyphView.Glyph.ERASER, "Eraser", 34);
        eraserBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.ERASER);
        });
        row.addView(eraserBtn, glyphParams(2));

        boardsBtn = makeGlyph(IconGlyphView.Glyph.BOARDS, "Boards and patterns", 34);
        boardsBtn.setOnClickListener(v -> togglePopover(boardsPopover));
        row.addView(boardsBtn, glyphParams(2));

        styleDotBtn = new StyleDotView(this);
        styleDotBtn.setOnClickListener(v -> togglePopover(stylePopover));
        row.addView(styleDotBtn, glyphParams(2));

        row.addView(makeHairlineDivider());

        undoBtn = makeGlyph(IconGlyphView.Glyph.UNDO, "Undo", 32);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, glyphParams(1));

        redoBtn = makeGlyph(IconGlyphView.Glyph.REDO, "Redo", 32);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, glyphParams(1));

        IconGlyphView trashBtn = makeGlyph(IconGlyphView.Glyph.TRASH, "Clear canvas", 32);
        trashBtn.setOnClickListener(v -> sketchView.clearCanvas());
        row.addView(trashBtn, glyphParams(2));

        row.addView(makeHairlineDivider());

        IconGlyphView copyBtn = makeGlyph(IconGlyphView.Glyph.COPY, "Copy PNG to clipboard", 34);
        copyBtn.setPrimaryPill(true);
        copyBtn.setAccentColor(COLOR_ALABASTER);
        copyBtn.setActiveIconColor(COLOR_DARK_TEXT);
        copyBtn.setPillCornerDp(17f);
        copyBtn.setOnClickListener(v -> handleExportAction(false));
        row.addView(copyBtn, glyphParams(2));

        IconGlyphView shareBtn = makeGlyph(IconGlyphView.Glyph.SHARE, "Share PNG", 34);
        shareBtn.setOnClickListener(v -> handleExportAction(true));
        row.addView(shareBtn, glyphParams(1));

        IconGlyphView hideBtn = makeGlyph(IconGlyphView.Glyph.HIDE, "Hide to bubble (long-press to stop)", 32);
        hideBtn.setIdleIconColor(COLOR_MUTED_ASH);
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
        pop.setBackground(makeRoundedBg(COLOR_POPOVER_BG, dp(20), COLOR_BORDER, dp(1)));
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
        btn.setOnClickListener(v -> {
            lastShapeTool = tool;
            selectTool(tool);
            closePopovers();
        });
        shapeToolButtons.put(tool, btn);
        parent.addView(btn, glyphParams(tool == SketchView.Tool.BOX ? 0 : 4));
    }

    private LinearLayout buildBoardsPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(COLOR_POPOVER_BG, dp(22), COLOR_BORDER, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

        // 2x3 visual board swatch grid
        BubblePrefs.BoardMode[] modes = BubblePrefs.BoardMode.values();
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            if (r == 0) {
                rlp.bottomMargin = dp(8);
            }
            for (int c = 0; c < 3; c++) {
                final BubblePrefs.BoardMode mode = modes[r * 3 + c];
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                card.setPadding(dp(6), dp(6), dp(6), dp(5));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT);
                if (c < 2) {
                    clp.setMarginEnd(dp(6));
                }
                card.setLayoutParams(clp);

                View swatch = new View(this);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(44), dp(26));
                slp.bottomMargin = dp(4);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(6));
                if (mode == BubblePrefs.BoardMode.LIVE) {
                    bg.setColor(0x22FFFFFF);
                    bg.setStroke(dp(1), COLOR_SAND, dp(4), dp(3));
                } else {
                    bg.setColor(mode.bgColor);
                    bg.setStroke(dp(1), mode.isLight ? 0x5518181B : 0x55FFFFFF);
                }
                swatch.setBackground(bg);
                card.addView(swatch, slp);

                TextView label = new TextView(this);
                label.setText(mode.label);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                label.setTextColor(COLOR_OFF_WHITE);
                label.setSingleLine(true);
                card.addView(label);

                card.setOnClickListener(v -> {
                    sketchView.setBoardMode(mode);
                    refreshBoardsPopoverUi();
                    refreshStylePopoverUi();
                });

                boardCards.put(mode, card);
                row.addView(card);
            }
            pop.addView(row, rlp);
        }

        // Pattern row (for non-Live boards)
        patternRow = new LinearLayout(this);
        patternRow.setOrientation(LinearLayout.HORIZONTAL);
        patternRow.setBackground(makeRoundedBg(COLOR_SURFACE_SUB, dp(12), COLOR_BORDER, dp(1)));
        patternRow.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        prLp.topMargin = dp(10);
        patternRow.setLayoutParams(prLp);

        for (BubblePrefs.BoardPattern pattern : BubblePrefs.BoardPattern.values()) {
            TextView tv = new TextView(this);
            tv.setText(pattern.label);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            tv.setSingleLine(true);
            tv.setOnClickListener(v -> {
                sketchView.setBoardPattern(pattern);
                refreshBoardsPopoverUi();
            });
            patternPills.put(pattern, tv);
            patternRow.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        pop.addView(patternRow);

        // Quick zoom row (for non-Live boards)
        zoomRow = new LinearLayout(this);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams zrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        zrLp.topMargin = dp(10);
        zoomRow.setLayoutParams(zrLp);

        TextView zoomTitle = new TextView(this);
        zoomTitle.setText("Zoom");
        zoomTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        zoomTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        zoomTitle.setTextColor(COLOR_MUTED_ASH);
        zoomRow.addView(zoomTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        IconGlyphView zoomOutBtn = makeGlyph(IconGlyphView.Glyph.MINUS, "Zoom out", 30);
        zoomOutBtn.setOnClickListener(v -> sketchView.zoomBy(0.8f));
        zoomRow.addView(zoomOutBtn, glyphParams(6));

        popoverZoomLabel = new TextView(this);
        popoverZoomLabel.setText("100%");
        popoverZoomLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        popoverZoomLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        popoverZoomLabel.setTextColor(COLOR_OFF_WHITE);
        popoverZoomLabel.setGravity(Gravity.CENTER);
        popoverZoomLabel.setPadding(dp(8), dp(4), dp(8), dp(4));
        popoverZoomLabel.setBackground(makeRoundedBg(COLOR_SURFACE_SUB, dp(8), COLOR_BORDER, dp(1)));
        popoverZoomLabel.setOnClickListener(v -> sketchView.resetView());
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT);
        zlp.setMarginEnd(dp(6));
        zoomRow.addView(popoverZoomLabel, zlp);

        IconGlyphView zoomInBtn = makeGlyph(IconGlyphView.Glyph.PLUS, "Zoom in", 30);
        zoomInBtn.setOnClickListener(v -> sketchView.zoomBy(1.25f));
        zoomRow.addView(zoomInBtn, glyphParams(0));

        pop.addView(zoomRow);
        return pop;
    }

    private LinearLayout buildStylePopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(COLOR_POPOVER_BG, dp(22), COLOR_BORDER, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(12), dp(12), dp(10));

        // 10 studio ink swatches arranged cleanly in 2 rows of 5
        swatchViews = new View[SketchView.INK_COLORS.length];
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            if (r == 0) {
                rlp.bottomMargin = dp(8);
            }
            for (int c = 0; c < 5; c++) {
                final int index = r * 5 + c;
                View sw = new View(this);
                int size = dp(28);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(size, size);
                if (c < 4) {
                    slp.setMarginEnd(dp(10));
                }
                sw.setLayoutParams(slp);
                sw.setOnClickListener(v -> {
                    sketchView.setSelectedSwatchIndex(index);
                    if (sketchView.getTool() == SketchView.Tool.ERASER) {
                        selectTool(SketchView.Tool.PEN);
                    }
                    refreshStylePopoverUi();
                });
                swatchViews[index] = sw;
                row.addView(sw);
            }
            pop.addView(row, rlp);
        }

        // Stroke weights (XS, S, M, L) + Hide UI 4s + Power/Stop
        LinearLayout weightsRow = new LinearLayout(this);
        weightsRow.setOrientation(LinearLayout.HORIZONTAL);
        weightsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        wlp.topMargin = dp(10);
        weightsRow.setLayoutParams(wlp);

        weightChips = new View[SketchView.THICKNESS_VALUES.length];
        float[] dotSizeDp = new float[] { 4f, 7f, 11f, 15f };
        for (int i = 0; i < SketchView.THICKNESS_VALUES.length; i++) {
            final int idx = i;
            FrameLayout chip = new FrameLayout(this);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(30), dp(30));
            clp.setMarginEnd(dp(4));
            chip.setLayoutParams(clp);
            chip.setContentDescription("Stroke " + SketchView.THICKNESS_LABELS[i]);

            View dot = new View(this);
            int d = Math.max(dp(4), Math.round(dp(Math.round(dotSizeDp[i]))));
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(d, d, Gravity.CENTER);
            dot.setLayoutParams(dlp);
            chip.addView(dot);

            chip.setOnClickListener(v -> {
                sketchView.setThicknessIndex(idx);
                refreshStylePopoverUi();
            });
            weightChips[i] = chip;
            weightsRow.addView(chip);
        }

        weightsRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        hideUiBtn = makeGlyph(IconGlyphView.Glyph.EYE, "Hide toolbar for 4 seconds", 30);
        hideUiBtn.setOnClickListener(v -> {
            closePopovers();
            hideDockTemporarily();
        });
        weightsRow.addView(hideUiBtn, glyphParams(2));

        IconGlyphView powerBtn = makeGlyph(IconGlyphView.Glyph.POWER, "Stop FloatSketch", 30);
        powerBtn.setIdleIconColor(COLOR_TERRACOTTA);
        powerBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            stopSelf();
        });
        weightsRow.addView(powerBtn, glyphParams(0));

        pop.addView(weightsRow);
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
        if (highlighterBtn != null) {
            highlighterBtn.setActive(selected == SketchView.Tool.HIGHLIGHTER);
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

    private void refreshBoardsPopoverUi() {
        if (sketchView == null) {
            return;
        }
        BubblePrefs.BoardMode activeMode = sketchView.getBoardMode();
        boolean isLive = (activeMode == BubblePrefs.BoardMode.LIVE);

        for (Map.Entry<BubblePrefs.BoardMode, LinearLayout> entry : boardCards.entrySet()) {
            boolean active = (entry.getKey() == activeMode);
            entry.getValue().setBackground(makeRoundedBg(
                    active ? 0x26EDE9E0 : COLOR_SURFACE_SUB,
                    dp(10),
                    active ? COLOR_ALABASTER : COLOR_BORDER,
                    active ? dp(1) : dp(1)
            ));
        }

        if (patternRow != null) {
            patternRow.setVisibility(isLive ? View.GONE : View.VISIBLE);
        }
        if (zoomRow != null) {
            zoomRow.setVisibility(isLive ? View.GONE : View.VISIBLE);
        }

        BubblePrefs.BoardPattern activePattern = sketchView.getBoardPattern();
        for (Map.Entry<BubblePrefs.BoardPattern, TextView> entry : patternPills.entrySet()) {
            boolean active = (entry.getKey() == activePattern);
            TextView tv = entry.getValue();
            tv.setTextColor(active ? COLOR_DARK_TEXT : COLOR_MUTED_ASH);
            tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            tv.setBackground(active ? makeRoundedBg(COLOR_ALABASTER, dp(9), 0, 0) : null);
        }

        if (popoverZoomLabel != null) {
            popoverZoomLabel.setText(sketchView.getZoomPercent() + "%");
        }
        if (boardsBtn != null) {
            boardsBtn.setActive(!isLive);
        }
    }

    private void refreshStylePopoverUi() {
        if (sketchView == null) {
            return;
        }
        int selectedSwatch = sketchView.getSelectedSwatchIndex();
        if (swatchViews != null) {
            for (int i = 0; i < swatchViews.length; i++) {
                boolean active = (i == selectedSwatch);
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.OVAL);
                gd.setColor(SketchView.INK_COLORS[i]);
                gd.setStroke(active ? dp(3) : dp(1), active ? COLOR_SAND : 0x44FFFFFF);
                swatchViews[i].setBackground(gd);
                swatchViews[i].setScaleX(active ? 1.14f : 1f);
                swatchViews[i].setScaleY(active ? 1.14f : 1f);
            }
        }

        if (weightChips != null) {
            int activeWeight = sketchView.getThicknessIndex();
            for (int i = 0; i < weightChips.length; i++) {
                boolean active = (i == activeWeight);
                FrameLayout chip = (FrameLayout) weightChips[i];
                chip.setBackground(makeRoundedBg(
                        active ? COLOR_ALABASTER : COLOR_SURFACE_SUB,
                        dp(9),
                        active ? COLOR_ALABASTER : COLOR_BORDER,
                        dp(1)
                ));
                View dot = chip.getChildAt(0);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(active ? COLOR_DARK_TEXT : COLOR_OFF_WHITE);
                dot.setBackground(dotBg);
            }
        }

        if (hideUiBtn != null) {
            hideUiBtn.setVisibility(sketchView.isLiveMode() ? View.VISIBLE : View.GONE);
        }
        if (styleDotBtn != null) {
            styleDotBtn.update(sketchView.getCurrentInkColor(), sketchView.getThicknessIndex());
        }
    }

    private void onTransformChanged(int zoomPercent, boolean isModified) {
        if (popoverZoomLabel != null) {
            popoverZoomLabel.setText(zoomPercent + "%");
        }
        if (zoomPill != null) {
            zoomPill.setText(zoomPercent + "%");
            zoomPill.setVisibility(isModified ? View.VISIBLE : View.GONE);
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
            refreshBoardsPopoverUi();
            refreshStylePopoverUi();
            target.setVisibility(View.VISIBLE);
            target.setAlpha(0f);
            target.setScaleX(0.95f);
            target.setScaleY(0.95f);
            target.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160)
                    .setInterpolator(new OvershootInterpolator(1.05f))
                    .start();
        }
    }

    private void closePopovers() {
        if (shapesPopover != null) {
            shapesPopover.setVisibility(View.GONE);
        }
        if (boardsPopover != null) {
            boardsPopover.setVisibility(View.GONE);
        }
        if (stylePopover != null) {
            stylePopover.setVisibility(View.GONE);
        }
    }

    private boolean isAnyPopoverOpen() {
        return (shapesPopover != null && shapesPopover.getVisibility() == View.VISIBLE)
                || (boardsPopover != null && boardsPopover.getVisibility() == View.VISIBLE)
                || (stylePopover != null && stylePopover.getVisibility() == View.VISIBLE);
    }

    private void applyDockPlacement() {
        if (dockContainer == null || dockPill == null
                || shapesPopover == null || boardsPopover == null || stylePopover == null) {
            return;
        }
        dockContainer.removeAllViews();
        if (dockAtTop) {
            dockContainer.addView(dockPill);
            dockContainer.addView(shapesPopover, popoverLayoutParams());
            dockContainer.addView(boardsPopover, popoverLayoutParams());
            dockContainer.addView(stylePopover, popoverLayoutParams());
        } else {
            dockContainer.addView(shapesPopover, popoverLayoutParams());
            dockContainer.addView(boardsPopover, popoverLayoutParams());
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

        if (zoomPill != null) {
            FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    (dockAtTop ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END
            );
            zlp.rightMargin = safeInsets.right + dp(14);
            zlp.bottomMargin = dockAtTop ? (safeInsets.bottom + dp(16)) : 0;
            zlp.topMargin = dockAtTop ? 0 : (safeInsets.top + dp(14));
            zoomPill.setLayoutParams(zlp);
        }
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

        if (sketchView.isLiveMode()) {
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
                    statusBarHeightPx,
                    isShare,
                    this::ensureBubbleAdded
            );

            hideOverlay(false);

            Intent permIntent = new Intent(this, CapturePermissionActivity.class);
            permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(permIntent);
            return;
        }

        // Non-Live board: instant zero-popup smart auto-crop PNG export keeping only latest 1 file
        File sketchesDir = ScreenCaptureService.prepareCleanSketchDir(this);
        if (sketchesDir == null) {
            Toast.makeText(this, "Failed to prepare cache", Toast.LENGTH_SHORT).show();
            return;
        }
        File outFile = new File(sketchesDir, "floatsketch_" + System.currentTimeMillis() + ".png");
        if (!sketchView.exportToPngFile(outFile)) {
            Toast.makeText(this, "Failed to export sketch", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = FileProvider.getUriForFile(
                this,
                getPackageName() + ".fileprovider",
                outFile
        );
        hideOverlay(true);
        ScreenCaptureService.dispatchUri(this, uri, isShare, "Board PNG copied");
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
        v.setBackgroundColor(COLOR_BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(19));
        lp.setMarginStart(dp(2));
        lp.setMarginEnd(dp(4));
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
     * Compact dock button displaying the live ink color dot ringed by stroke weight.
     */
    private final class StyleDotView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int inkColor = COLOR_OFF_WHITE;
        private int weightIdx = 1;

        StyleDotView(Context context) {
            super(context);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setColor(0x66F2EFE9);
            dotPaint.setStyle(Paint.Style.FILL);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(COLOR_SURFACE_SUB);
            setClickable(true);
            setFocusable(true);
            setContentDescription("Ink color, stroke weight, and stop menu");
        }

        void update(int color, int thicknessIndex) {
            this.inkColor = color;
            this.weightIdx = thicknessIndex;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int px = dp(34);
            setMeasuredDimension(resolveSize(px, widthMeasureSpec), resolveSize(px, heightMeasureSpec));
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animate().scaleX(0.90f).scaleY(0.90f).setDuration(80).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animate().scaleX(1f).scaleY(1f).setDuration(170)
                        .setInterpolator(new OvershootInterpolator(1.4f)).start();
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float outerR = Math.min(cx, cy) - dp(3);
            canvas.drawCircle(cx, cy, outerR, bgPaint);

            float ringStroke = dp(1) + weightIdx * dp(1) * 0.6f;
            ringPaint.setStrokeWidth(ringStroke);
            canvas.drawCircle(cx, cy, outerR - ringStroke * 0.5f, ringPaint);

            float dotRadius = dp(4) + weightIdx * dp(1);
            dotPaint.setColor(inkColor);
            canvas.drawCircle(cx, cy, dotRadius, dotPaint);
        }
    }
}
