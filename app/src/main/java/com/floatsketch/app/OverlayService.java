package com.floatsketch.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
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
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Map;

/**
 * Foreground specialUse service hosting the customizable FloatSketch floating bubble,
 * drag-to-dismiss target, notification Draw/Stop controls, and direct on-screen
 * annotation overlay with floating pill toolbar and smart auto-crop sharing.
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.floatsketch.app.action.START";
    public static final String ACTION_DRAW = "com.floatsketch.app.action.DRAW";
    public static final String ACTION_STOP = "com.floatsketch.app.action.STOP";
    public static final String GEMINI_PACKAGE = "com.google.android.apps.bard";

    private static final String CHANNEL_ID = "floatsketch_overlay_channel";
    private static final int NOTIFICATION_ID = 2001;
    private static final String SKETCHES_DIR = "sketches";
    private static final int MAX_CACHED_SKETCHES = 12;

    private static final long AUTO_DIM_DELAY_MS = 3000L;
    private static final float AUTO_DIM_TARGET_ALPHA = 0.40f;
    private static final long HIDE_UI_DURATION_MS = 4000L;
    private static final long STOP_CONFIRM_WINDOW_MS = 2500L;

    private static final int COLOR_PILL_BG = 0xE60F172A;
    private static final int COLOR_PILL_BORDER = 0x33FFFFFF;
    private static final int COLOR_BTN_IDLE = 0xFF1E293B;
    private static final int COLOR_BTN_ACTIVE = 0xFF2563EB;
    private static final int COLOR_BTN_DANGER = 0xFFE11D48;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_MUTED = 0xFFCBD5E1;

    private static volatile boolean running = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoDimRunnable = this::performAutoDim;
    private final Runnable restoreUiRunnable = this::restoreToolbarAfterTempHide;
    private final Runnable resetStopConfirmRunnable = this::resetStopConfirmation;

    private BubblePrefs prefs;
    private WindowManager windowManager;
    private int touchSlop;

    // Floating bubble
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private boolean bubbleAdded = false;
    private boolean bubbleOnRight = true;
    private ValueAnimator snapAnimator;

    // Drag-to-dismiss target pill (Stop Method 1)
    private TextView dismissPill;
    private WindowManager.LayoutParams dismissParams;
    private boolean dismissAdded = false;
    private boolean overDismissZone = false;

    // Full-screen overlay
    private FrameLayout overlayRoot;
    private WindowManager.LayoutParams overlayParams;
    private boolean overlayAdded = false;
    private SketchView sketchView;

    // Floating pill toolbar
    private LinearLayout toolbarPill;
    private LinearLayout expandedContent;
    private LinearLayout collapsedContent;
    private boolean toolbarAtTop = true;
    private boolean toolbarCollapsed = false;
    private boolean toolbarTempHidden = false;
    private Insets safeInsets = Insets.NONE;

    // Toolbar controls
    private TextView modeButton;
    private TextView collapsedModeButton;
    private TextView thicknessButton;
    private TextView gridButton;
    private TextView undoButton;
    private TextView redoButton;
    private TextView hideUiButton;
    private TextView moveToolbarButton;
    private TextView stopButton;
    private boolean stopArmed = false;

    private final Map<SketchView.Tool, TextView> toolButtons = new EnumMap<>(SketchView.Tool.class);
    private View[] swatchViews;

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
            positionBubbleForEdge(bubbleOnRight, false);
        }
        if (overlayAdded && toolbarPill != null) {
            applyToolbarPlacement();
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
            // Receiver already unregistered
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
        if (bubbleAdded) {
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
            bubbleParams.y = clamp(bubbleParams.y, dp(36), Math.max(dp(36), screen.height() - bh - dp(48)));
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
            bubbleParams.y = clamp(bubbleParams.y, dp(36), Math.max(dp(36), screen.height() - bh - dp(48)));

            if (bubbleAdded) {
                try {
                    windowManager.updateViewLayout(bubbleView, bubbleParams);
                } catch (IllegalArgumentException ignored) {
                    // View may be detaching
                }
                brightenBubbleImmediately();
                scheduleAutoDim();
            }
        }

        if (sketchView != null && !overlayAdded && !sketchView.hasStrokes()) {
            sketchView.setCanvasMode(prefs.getDefaultCanvasMode());
            refreshModeUi();
            refreshSwatchSelection();
            refreshGridButton();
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
        bubbleView.animate()
                .alpha(targetAlpha)
                .setDuration(350)
                .start();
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
                        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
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
                            bubbleParams.x = clamp(Math.round(initialX + dx), 0, Math.max(0, screen.width() - bw));
                            bubbleParams.y = clamp(Math.round(initialY + dy), dp(24), Math.max(dp(24), screen.height() - bh - dp(16)));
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
                        v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                        if (isDragging) {
                            boolean shouldStop = overDismissZone && event.getActionMasked() == MotionEvent.ACTION_UP;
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
        int pillW = dp(200);
        int pillH = dp(48);

        if (dismissPill == null) {
            dismissPill = new TextView(this);
            dismissPill.setText("✕  Drop here to stop");
            dismissPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            dismissPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            dismissPill.setTextColor(0xFFFFFFFF);
            dismissPill.setGravity(Gravity.CENTER);
            dismissPill.setSingleLine(true);
            dismissPill.setElevation(dp(8));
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
            dismissPill.setScaleX(0.95f);
            dismissPill.setScaleY(0.95f);
            windowManager.addView(dismissPill, dismissParams);
            dismissAdded = true;
            dismissPill.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180)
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
        int slop = dp(24);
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
                    .setDuration(120)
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
        GradientDrawable bg = makeRoundedBg(
                active ? 0xFFE11D48 : 0xCC7F1D1D,
                dp(999),
                active ? 0xFFFFFFFF : 0x99FDA4AF,
                active ? dp(2) : dp(1)
        );
        dismissPill.setBackground(bg);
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
        snapAnimator.setDuration(190);
        snapAnimator.setInterpolator(new DecelerateInterpolator());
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

    private void positionBubbleForEdge(boolean rightSide, boolean animate) {
        if (!bubbleAdded || bubbleView == null || bubbleParams == null) {
            return;
        }
        bubbleOnRight = rightSide;
        bubbleView.setDockedRight(rightSide);
        Rect screen = getScreenBounds();
        bubbleParams.x = computeDockX(screen.width(), bubbleParams.width, rightSide);
        bubbleParams.y = clamp(bubbleParams.y, dp(36), Math.max(dp(36), screen.height() - bubbleParams.height - dp(48)));
        if (!animate) {
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (IllegalArgumentException ignored) {
            }
        }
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
        resetStopConfirmation();

        if (overlayRoot == null) {
            buildOverlayUi();
        } else if (!sketchView.hasStrokes()) {
            sketchView.setCanvasMode(prefs.getDefaultCanvasMode());
            refreshModeUi();
            refreshSwatchSelection();
            refreshGridButton();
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
            toolbarTempHidden = false;
            toolbarPill.setVisibility(View.VISIBLE);
            toolbarPill.setAlpha(1f);
            applyToolbarPlacement();
            overlayRoot.requestFocus();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to open drawing overlay", Toast.LENGTH_SHORT).show();
            ensureBubbleAdded();
        }
    }

    private void hideOverlay() {
        handler.removeCallbacks(restoreUiRunnable);
        resetStopConfirmation();
        toolbarTempHidden = false;
        if (!overlayAdded) {
            return;
        }
        removeViewSafely(overlayRoot, true);
        overlayAdded = false;
        ensureBubbleAdded();
    }

    private void buildOverlayUi() {
        overlayRoot = new FrameLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    if (toolbarTempHidden) {
                        restoreToolbarAfterTempHide();
                    } else {
                        hideOverlay();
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

        // Floating pill toolbar
        toolbarPill = new LinearLayout(this);
        toolbarPill.setOrientation(LinearLayout.VERTICAL);
        toolbarPill.setBackground(makeRoundedBg(COLOR_PILL_BG, dp(18), COLOR_PILL_BORDER, dp(1)));
        toolbarPill.setElevation(dp(10));
        toolbarPill.setPadding(dp(8), dp(6), dp(8), dp(6));

        expandedContent = buildExpandedToolbar();
        collapsedContent = buildCollapsedToolbar();
        collapsedContent.setVisibility(View.GONE);

        toolbarPill.addView(expandedContent);
        toolbarPill.addView(collapsedContent);

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        overlayRoot.addView(toolbarPill, pillLp);

        ViewCompat.setOnApplyWindowInsetsListener(overlayRoot, (v, insets) -> {
            safeInsets = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            applyToolbarPlacement();
            return insets;
        });

        refreshToolHighlights(SketchView.Tool.PEN);
        refreshModeUi();
        refreshThicknessButton();
        refreshGridButton();
        refreshSwatchSelection();
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private LinearLayout buildExpandedToolbar() {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        // Row 1: Mode + Drawing Tools + Thickness + Grid + History + Clear
        HorizontalScrollView row1Scroll = new HorizontalScrollView(this);
        row1Scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setPadding(0, dp(2), 0, dp(4));

        modeButton = createChipButton("Screen");
        modeButton.setOnClickListener(v -> cycleCanvasMode());
        row1.addView(modeButton);

        row1.addView(createSpacerDivider());

        addToolButton(row1, SketchView.Tool.PEN, "Pen");
        addToolButton(row1, SketchView.Tool.ARROW, "↗");
        addToolButton(row1, SketchView.Tool.LINE, "╱");
        addToolButton(row1, SketchView.Tool.CIRCLE, "○");
        addToolButton(row1, SketchView.Tool.BOX, "□");
        addToolButton(row1, SketchView.Tool.ERASER, "Eraser");

        row1.addView(createSpacerDivider());

        thicknessButton = createChipButton("M");
        thicknessButton.setOnClickListener(v -> {
            sketchView.cycleThickness();
            refreshThicknessButton();
        });
        row1.addView(thicknessButton);

        gridButton = createChipButton("Grid");
        gridButton.setOnClickListener(v -> {
            sketchView.toggleDotGrid();
            refreshGridButton();
        });
        row1.addView(gridButton);

        undoButton = createChipButton("Undo");
        undoButton.setOnClickListener(v -> sketchView.undo());
        row1.addView(undoButton);

        redoButton = createChipButton("Redo");
        redoButton.setOnClickListener(v -> sketchView.redo());
        row1.addView(redoButton);

        TextView clearBtn = createChipButton("Clear");
        clearBtn.setOnClickListener(v -> sketchView.clearCanvas());
        row1.addView(clearBtn);

        row1Scroll.addView(row1);
        wrapper.addView(row1Scroll);

        // Thin row separator
        View sep = new View(this);
        sep.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1))
        );
        sepLp.topMargin = dp(2);
        sepLp.bottomMargin = dp(4);
        wrapper.addView(sep, sepLp);

        // Row 2: 5 ink swatches + Hide UI (4s) + Move + Collapse + Copy + Share + Hide + Stop
        HorizontalScrollView row2Scroll = new HorizontalScrollView(this);
        row2Scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, dp(2), 0, dp(2));

        swatchViews = new View[SketchView.INK_SWATCH_COUNT];
        for (int i = 0; i < SketchView.INK_SWATCH_COUNT; i++) {
            final int index = i;
            View swatch = new View(this);
            int size = dp(26);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(size, size);
            slp.setMarginEnd(dp(8));
            swatch.setLayoutParams(slp);
            swatch.setOnClickListener(v -> {
                sketchView.setSelectedSwatchIndex(index);
                if (sketchView.getTool() == SketchView.Tool.ERASER) {
                    selectTool(SketchView.Tool.PEN);
                }
                refreshSwatchSelection();
            });
            swatchViews[i] = swatch;
            row2.addView(swatch);
        }

        row2.addView(createSpacerDivider());

        hideUiButton = createChipButton("👁 4s");
        hideUiButton.setBackground(makeRoundedBg(0xFF0E7490, dp(10), 0xFF38BDF8, dp(1)));
        hideUiButton.setTextColor(0xFFFFFFFF);
        hideUiButton.setOnClickListener(v -> hideToolbarTemporarily());
        row2.addView(hideUiButton);

        moveToolbarButton = createChipButton("↕");
        moveToolbarButton.setOnClickListener(v -> {
            toolbarAtTop = !toolbarAtTop;
            applyToolbarPlacement();
        });
        row2.addView(moveToolbarButton);

        TextView collapseBtn = createChipButton("▴");
        collapseBtn.setOnClickListener(v -> setToolbarCollapsed(true));
        row2.addView(collapseBtn);

        TextView copyBtn = createChipButton("Copy");
        copyBtn.setTextColor(0xFFFFFFFF);
        copyBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        copyBtn.setBackground(makeRoundedBg(0xFF334155, dp(10), 0x55FFFFFF, dp(1)));
        copyBtn.setOnClickListener(v -> copySketchToClipboard());
        row2.addView(copyBtn);

        TextView shareBtn = createChipButton("→ Share");
        shareBtn.setTextColor(0xFFFFFFFF);
        shareBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        shareBtn.setBackground(makeRoundedBg(COLOR_BTN_ACTIVE, dp(10), 0xFF60A5FA, dp(1)));
        shareBtn.setOnClickListener(v -> shareSketch());
        row2.addView(shareBtn);

        TextView hideBtn = createChipButton("Hide");
        hideBtn.setOnClickListener(v -> hideOverlay());
        row2.addView(hideBtn);

        stopButton = createChipButton("⏻");
        styleStopButton(false);
        stopButton.setOnClickListener(v -> handleInToolbarStopTap());
        row2.addView(stopButton);

        row2Scroll.addView(row2);
        wrapper.addView(row2Scroll);

        return wrapper;
    }

    private LinearLayout buildCollapsedToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(2), dp(2), dp(2), dp(2));

        TextView expandBtn = createChipButton("▾ Tools");
        expandBtn.setTextColor(0xFFFFFFFF);
        expandBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        expandBtn.setBackground(makeRoundedBg(COLOR_BTN_ACTIVE, dp(10), 0xFF60A5FA, dp(1)));
        expandBtn.setOnClickListener(v -> setToolbarCollapsed(false));
        bar.addView(expandBtn);

        collapsedModeButton = createChipButton("Screen");
        collapsedModeButton.setOnClickListener(v -> cycleCanvasMode());
        bar.addView(collapsedModeButton);

        TextView miniHideUi = createChipButton("👁 4s");
        miniHideUi.setOnClickListener(v -> hideToolbarTemporarily());
        bar.addView(miniHideUi);

        TextView moveBtn = createChipButton("↕");
        moveBtn.setOnClickListener(v -> {
            toolbarAtTop = !toolbarAtTop;
            applyToolbarPlacement();
        });
        bar.addView(moveBtn);

        TextView hideBtn = createChipButton("Hide");
        hideBtn.setOnClickListener(v -> hideOverlay());
        bar.addView(hideBtn);

        return bar;
    }

    private void addToolButton(LinearLayout row, SketchView.Tool tool, String label) {
        TextView btn = createChipButton(label);
        btn.setOnClickListener(v -> selectTool(tool));
        toolButtons.put(tool, btn);
        row.addView(btn);
    }

    private void selectTool(SketchView.Tool tool) {
        sketchView.setTool(tool);
        refreshToolHighlights(tool);
    }

    private void cycleCanvasMode() {
        BubblePrefs.CanvasMode next = sketchView.getCanvasMode().next();
        sketchView.setCanvasMode(next);
        refreshModeUi();
        refreshSwatchSelection();
        refreshGridButton();
    }

    private void refreshModeUi() {
        BubblePrefs.CanvasMode mode = sketchView.getCanvasMode();
        String label = mode.label;
        int bgColor;
        int strokeColor;
        if (mode == BubblePrefs.CanvasMode.TRANSPARENT) {
            bgColor = 0xFF0E7490;
            strokeColor = 0xFF38BDF8;
        } else if (mode == BubblePrefs.CanvasMode.DARK) {
            bgColor = 0xFF1E293B;
            strokeColor = 0xFF64748B;
        } else {
            bgColor = 0xFFF1F5F9;
            strokeColor = 0xFF94A3B8;
        }

        int textColor = (mode == BubblePrefs.CanvasMode.WHITE) ? 0xFF0F172A : 0xFFFFFFFF;
        if (modeButton != null) {
            modeButton.setText(label);
            modeButton.setTextColor(textColor);
            modeButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            modeButton.setBackground(makeRoundedBg(bgColor, dp(10), strokeColor, dp(1)));
        }
        if (collapsedModeButton != null) {
            collapsedModeButton.setText(label);
            collapsedModeButton.setTextColor(textColor);
            collapsedModeButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            collapsedModeButton.setBackground(makeRoundedBg(bgColor, dp(10), strokeColor, dp(1)));
        }
        if (hideUiButton != null) {
            boolean showHideUi = (mode == BubblePrefs.CanvasMode.TRANSPARENT);
            hideUiButton.setVisibility(showHideUi ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshToolHighlights(SketchView.Tool selected) {
        for (Map.Entry<SketchView.Tool, TextView> entry : toolButtons.entrySet()) {
            boolean active = entry.getKey() == selected;
            TextView btn = entry.getValue();
            btn.setBackground(makeRoundedBg(
                    active ? COLOR_BTN_ACTIVE : COLOR_BTN_IDLE,
                    dp(10),
                    active ? 0xFF60A5FA : 0x22FFFFFF,
                    dp(1)
            ));
            btn.setTextColor(active ? 0xFFFFFFFF : COLOR_TEXT_MUTED);
            btn.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void refreshThicknessButton() {
        if (thicknessButton != null && sketchView != null) {
            thicknessButton.setText(sketchView.getThicknessLabel());
            thicknessButton.setTextColor(COLOR_TEXT_PRIMARY);
            thicknessButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
    }

    private void refreshGridButton() {
        if (gridButton == null || sketchView == null) {
            return;
        }
        boolean active = sketchView.isShowDotGrid();
        gridButton.setBackground(makeRoundedBg(
                active ? 0xFF1D4ED8 : COLOR_BTN_IDLE,
                dp(10),
                active ? 0xFF60A5FA : 0x22FFFFFF,
                dp(1)
        ));
        gridButton.setTextColor(active ? 0xFFFFFFFF : COLOR_TEXT_MUTED);
    }

    private void updateHistoryButtons(boolean canUndo, boolean canRedo) {
        if (undoButton != null) {
            undoButton.setEnabled(canUndo);
            undoButton.setAlpha(canUndo ? 1f : 0.35f);
        }
        if (redoButton != null) {
            redoButton.setEnabled(canRedo);
            redoButton.setAlpha(canRedo ? 1f : 0.35f);
        }
    }

    private void refreshSwatchSelection() {
        if (swatchViews == null || sketchView == null) {
            return;
        }
        int selectedIndex = sketchView.getSelectedSwatchIndex();
        BubblePrefs.CanvasMode mode = sketchView.getCanvasMode();

        for (int i = 0; i < swatchViews.length; i++) {
            int color = SketchView.getSwatchColor(i, mode);
            boolean selected = (i == selectedIndex);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(color);
            if (selected) {
                circle.setStroke(dp(3), 0xFF38BDF8);
            } else {
                circle.setStroke(dp(1), (color == SketchView.INK_ADAPTIVE_DARK) ? 0xAAFFFFFF : 0x66FFFFFF);
            }
            swatchViews[i].setBackground(circle);
            swatchViews[i].setScaleX(selected ? 1.15f : 1.0f);
            swatchViews[i].setScaleY(selected ? 1.15f : 1.0f);
        }
    }

    private void setToolbarCollapsed(boolean collapsed) {
        toolbarCollapsed = collapsed;
        if (expandedContent != null && collapsedContent != null) {
            expandedContent.setVisibility(collapsed ? View.GONE : View.VISIBLE);
            collapsedContent.setVisibility(collapsed ? View.VISIBLE : View.GONE);
        }
        applyToolbarPlacement();
    }

    private void applyToolbarPlacement() {
        if (toolbarPill == null) {
            return;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                toolbarCollapsed
                        ? FrameLayout.LayoutParams.WRAP_CONTENT
                        : FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (toolbarAtTop ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL
        );
        int sideMargin = dp(10);
        lp.leftMargin = sideMargin + safeInsets.left;
        lp.rightMargin = sideMargin + safeInsets.right;
        lp.topMargin = toolbarAtTop ? (safeInsets.top + dp(8)) : 0;
        lp.bottomMargin = toolbarAtTop ? 0 : (safeInsets.bottom + dp(10));
        toolbarPill.setLayoutParams(lp);
    }

    private void hideToolbarTemporarily() {
        if (toolbarPill == null || toolbarTempHidden) {
            return;
        }
        toolbarTempHidden = true;
        handler.removeCallbacks(restoreUiRunnable);
        toolbarPill.animate()
                .alpha(0f)
                .setDuration(150)
                .withEndAction(() -> {
                    if (toolbarTempHidden && toolbarPill != null) {
                        toolbarPill.setVisibility(View.INVISIBLE);
                    }
                })
                .start();
        Toast.makeText(this, "UI hidden for 4s — take your screenshot!", Toast.LENGTH_SHORT).show();
        handler.postDelayed(restoreUiRunnable, HIDE_UI_DURATION_MS);
    }

    private void restoreToolbarAfterTempHide() {
        handler.removeCallbacks(restoreUiRunnable);
        toolbarTempHidden = false;
        if (toolbarPill != null) {
            toolbarPill.setVisibility(View.VISIBLE);
            toolbarPill.animate().alpha(1f).setDuration(180).start();
        }
    }

    private void handleInToolbarStopTap() {
        if (stopArmed) {
            resetStopConfirmation();
            stopSelf();
            return;
        }
        stopArmed = true;
        styleStopButton(true);
        Toast.makeText(this, "Tap ⏻ again to stop FloatSketch", Toast.LENGTH_SHORT).show();
        handler.removeCallbacks(resetStopConfirmRunnable);
        handler.postDelayed(resetStopConfirmRunnable, STOP_CONFIRM_WINDOW_MS);
    }

    private void resetStopConfirmation() {
        handler.removeCallbacks(resetStopConfirmRunnable);
        stopArmed = false;
        styleStopButton(false);
    }

    private void styleStopButton(boolean armed) {
        if (stopButton == null) {
            return;
        }
        stopButton.setTextColor(armed ? 0xFFFFFFFF : 0xFFFDA4AF);
        stopButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        stopButton.setBackground(makeRoundedBg(
                armed ? COLOR_BTN_DANGER : 0xFF3F1D28,
                dp(10),
                armed ? 0xFFFFFFFF : 0x66FDA4AF,
                dp(1)
        ));
    }

    private Uri exportSketchToUri() {
        if (sketchView == null) {
            return null;
        }
        File sketchesDir = new File(getCacheDir(), SKETCHES_DIR);
        if (!sketchesDir.exists() && !sketchesDir.mkdirs()) {
            return null;
        }
        pruneOldSketches(sketchesDir);

        File outFile = new File(sketchesDir, "floatsketch_" + System.currentTimeMillis() + ".png");
        if (!sketchView.exportToPngFile(outFile)) {
            return null;
        }
        return FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", outFile);
    }

    private void pruneOldSketches(File sketchesDir) {
        File[] files = sketchesDir.listFiles();
        if (files == null || files.length < MAX_CACHED_SKETCHES) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int toDelete = files.length - (MAX_CACHED_SKETCHES - 1);
        for (int i = 0; i < toDelete; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    private void copySketchToClipboard() {
        Uri uri = exportSketchToUri();
        if (uri == null) {
            Toast.makeText(this, "Failed to export sketch", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            Toast.makeText(this, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipData clip = ClipData.newUri(getContentResolver(), "FloatSketch PNG", uri);
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "Cropped PNG copied! Paste in chat", Toast.LENGTH_SHORT).show();
        hideOverlay();
    }

    private void shareSketch() {
        Uri uri = exportSketchToUri();
        if (uri == null) {
            Toast.makeText(this, "Failed to export sketch", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent baseShare = new Intent(Intent.ACTION_SEND);
        baseShare.setType("image/png");
        baseShare.putExtra(Intent.EXTRA_STREAM, uri);
        baseShare.setClipData(ClipData.newRawUri("FloatSketch PNG", uri));
        baseShare.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent chooser = Intent.createChooser(baseShare, "Share sketch to AI or app");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent geminiDirect = new Intent(Intent.ACTION_SEND);
        geminiDirect.setType("image/png");
        geminiDirect.putExtra(Intent.EXTRA_STREAM, uri);
        geminiDirect.setClipData(ClipData.newRawUri("FloatSketch PNG", uri));
        geminiDirect.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        geminiDirect.setPackage(GEMINI_PACKAGE);
        if (geminiDirect.resolveActivity(getPackageManager()) != null) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[] { geminiDirect });
        }

        hideOverlay();

        try {
            startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app available to share PNG", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView createChipButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.0f);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(7), dp(10), dp(7));
        tv.setBackground(makeRoundedBg(COLOR_BTN_IDLE, dp(10), 0x22FFFFFF, dp(1)));
        tv.setSingleLine(true);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMarginEnd(dp(5));
        tv.setLayoutParams(lp);
        return tv;
    }

    private View createSpacerDivider() {
        View v = new View(this);
        v.setBackgroundColor(0x2AFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(20));
        lp.setMarginStart(dp(2));
        lp.setMarginEnd(dp(7));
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
            // Already detached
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
}
