package com.floatsketch.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.mlkit.vision.digitalink.recognition.Ink;

import org.json.JSONObject;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Foreground specialUse service hosting FloatSketch v5.0.3:
 * - Warm Espresso & Champagne floating dock matching the active ThemePalette
 * - 4 Pen engines (including true calligraphic Fountain Pen) & 3 Highlighter engines
 * - Eraser Popover (Area/Stroke, 8-90dp slider, S/M/L presets, Clear Page)
 * - Lasso Select/Move/Resize/Recolor/To-Text/Save-as-Sticker/Delete & movable/resizable TextBlocks
 * - Full ColorStudioView popover with HSV square, Hue/Alpha bars, hex input & saved swatches
 * - On-device ML Kit Handwriting-to-Text (A✎) with floating Replace / Copy / Dismiss bar
 * - Preserves infinite canvas, Live capture, Wrist Rest, Quick Text, Save to Gallery,
 *   drag-to-dismiss, notification Draw/Stop actions, and adaptive tablet side dock.
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.floatsketch.app.action.START";
    public static final String ACTION_DRAW = "com.floatsketch.app.action.DRAW";
    public static final String ACTION_QUICK_DRAW = "com.floatsketch.app.action.QUICK_DRAW";
    public static final String ACTION_STOP = "com.floatsketch.app.action.STOP";

    private static final String CHANNEL_ID = "floatsketch_overlay_channel";
    private static final int NOTIFICATION_ID = 2001;

    private static final long AUTO_DIM_DELAY_MS = 3000L;
    private static final float AUTO_DIM_TARGET_ALPHA = 0.40f;
    private static final long HIDE_UI_DURATION_MS = 4000L;

    private static volatile boolean running = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoDimRunnable = this::performAutoDim;
    private final Runnable restoreUiRunnable = this::restoreDockAfterTempHide;
    private final Runnable repositionRunnable = () -> repositionForDisplayChange(getResources().getConfiguration());
    private final Runnable reposition180Runnable = () -> repositionForDisplayChange(getResources().getConfiguration());
    private final Runnable reposition450Runnable = () -> repositionForDisplayChange(getResources().getConfiguration());

    private BubblePrefs prefs;
    private BubblePrefs.AppTheme appliedTheme;
    private ThemePalette palette;
    private WindowManager windowManager;
    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    private int touchSlop;
    private boolean quickDrawSession = false;

    // Floating bubble (normalized relX/relY prevent disappearance on 90°/180° rotations)
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private boolean bubbleAdded = false;
    private boolean bubbleOnRight = true;
    private float bubbleRelX = 1.0f;
    private float bubbleRelY = 0.46f;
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

    // Text label prompt bar & typography controls
    private LinearLayout textPromptBar;
    private TextView textPromptHeader;
    private EditText textPromptInput;
    private TextView textPromptActionBtn;
    private TextView textFontSizeLabel;
    private TextView textFontStyleBtn;
    private TextView textBoldBtn;
    private TextView textItalicBtn;
    private float pendingTextSizeSp = FontRegistry.DEFAULT_SIZE_SP;
    private String pendingFontStyleId = FontRegistry.FontStyle.NEAT_PRINT.id;
    private boolean pendingFontBold = false;
    private boolean pendingFontItalic = false;
    private boolean textPromptEditMode = false;
    private float pendingTextWorldX;
    private float pendingTextWorldY;

    // Floating selection pill
    private LinearLayout selectionPill;
    private boolean colorStudioRecolorsSelection = false;

    // Handwriting-to-Text result bar & active Ink-to-Text controls
    private LinearLayout ocrBar;
    private TextView ocrStatusText;
    private LinearLayout ocrActionsRow;
    private TextView convertNowPill;
    private TextView packStatusPill;
    private String lastOcrText = "";

    // Adaptive dock & popovers
    private LinearLayout dockContainer;
    private LinearLayout dockPill;
    private LinearLayout penPopover;
    private LinearLayout hlPopover;
    private LinearLayout inkToTextPopover;
    private LinearLayout eraserPopover;
    private SeekBar eraserSizeSeek;
    private TextView eraserSizeLabel;
    private TextView eraserAreaBtn;
    private TextView eraserStrokeBtn;
    private LinearLayout shapesPopover;
    private LinearLayout boardsPopover;
    private LinearLayout stylePopover;
    private PenStudioCard penStudioPopover;
    private ColorStudioView colorStudio;
    private boolean dockAtPrimaryEdge = true; // top (horizontal) or right (vertical)
    private boolean verticalDock = false;
    private boolean uiTempHidden = false;
    private Insets safeInsets = Insets.NONE;
    private int statusBarHeightPx = 0;

    // Dock buttons
    private IconGlyphView penBtn;
    private IconGlyphView highlighterBtn;
    private IconGlyphView shapesBtn;
    private IconGlyphView writeTextBtn;
    private IconGlyphView lassoBtn;
    private IconGlyphView textBtn;
    private IconGlyphView handBtn;
    private IconGlyphView eraserBtn;
    private IconGlyphView wristRestBtn;
    private IconGlyphView boardsBtn;
    private StyleDotView styleDotBtn;
    private StyleDotView sizeDotBtn;
    private IconGlyphView undoBtn;
    private IconGlyphView redoBtn;

    // Sub-menus
    private final Map<SketchView.PenEngine, LinearLayout> penEngineRows = new EnumMap<>(SketchView.PenEngine.class);
    private final Map<SketchView.PenEngine, PenSwatchView> penEngineSwatches = new EnumMap<>(SketchView.PenEngine.class);
    private final Map<SketchView.PenEngine, TextView> penEngineLabels = new EnumMap<>(SketchView.PenEngine.class);
    private final Map<SketchView.HighlighterEngine, TextView> hlEngineButtons = new EnumMap<>(SketchView.HighlighterEngine.class);
    private final Map<SketchView.Tool, IconGlyphView> shapeToolButtons = new EnumMap<>(SketchView.Tool.class);
    private SketchView.Tool lastShapeTool = SketchView.Tool.ARROW;

    // Boards popover
    private final Map<BubblePrefs.BoardMode, LinearLayout> boardCards = new EnumMap<>(BubblePrefs.BoardMode.class);
    private final Map<BubblePrefs.BoardPattern, TextView> patternPills = new EnumMap<>(BubblePrefs.BoardPattern.class);
    private LinearLayout patternRow;
    private LinearLayout zoomRow;
    private LinearLayout wristRestToggleRow;
    private Switch palmGuardSwitch;
    private Switch wristRestSwitch;
    private TextView popoverZoomLabel;

    // Style popover
    private View[] weightChips;
    private IconGlyphView hideUiBtn;

    private final BroadcastReceiver prefsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BubblePrefs.ACTION_PREFS_CHANGED.equals(intent.getAction())) {
                applyLivePrefs();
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
        CrashGuard.install(this);
        prefs = new BubblePrefs(this);
        appliedTheme = prefs.getAppTheme();
        palette = ThemePalette.forTheme(appliedTheme);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        ContextCompat.registerReceiver(
                this,
                prefsReceiver,
                new IntentFilter(BubblePrefs.ACTION_PREFS_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
        );

        if (displayManager != null) {
            displayListener = new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int displayId) {}
                @Override public void onDisplayRemoved(int displayId) {}
                @Override
                public void onDisplayChanged(int displayId) {
                    scheduleRotationReposition();
                }
            };
            displayManager.registerDisplayListener(displayListener, handler);
        }

        createNotificationChannel();
        startForegroundCompat(buildNotification());
        running = true;
        FloatSketchTileService.requestTileRefresh(this);
    }

    private void scheduleRotationReposition() {
        handler.removeCallbacks(repositionRunnable);
        handler.removeCallbacks(reposition180Runnable);
        handler.removeCallbacks(reposition450Runnable);
        handler.post(repositionRunnable);
        handler.postDelayed(reposition180Runnable, 180L);
        handler.postDelayed(reposition450Runnable, 450L);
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

        if (ACTION_QUICK_DRAW.equals(action)) {
            quickDrawSession = true;
            openOverlay();
            return START_STICKY;
        }

        if (ACTION_DRAW.equals(action)) {
            quickDrawSession = false;
            openOverlay();
            return START_STICKY;
        }

        quickDrawSession = false;
        if (!overlayAdded) {
            ensureBubbleAdded();
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        scheduleRotationReposition();
    }

    private void repositionForDisplayChange(Configuration config) {
        Rect visible = getLiveVisibleBounds();
        int safeL = visible.left;
        int safeT = Math.max(dp(12), visible.top);
        int safeR = visible.right;
        int safeB = visible.bottom;
        int availW = Math.max(1, safeR - safeL);
        int availH = Math.max(1, safeB - safeT);

        if (bubbleAdded && bubbleView != null && bubbleParams != null) {
            int bw = bubbleParams.width;
            int bh = bubbleParams.height;
            int maxX = Math.max(safeL, safeR - bw);
            int maxY = Math.max(safeT, safeB - bh);

            int edgeMargin = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) ? 0 : dp(8);
            int dockedX = bubbleOnRight
                    ? clamp(safeR - bw - edgeMargin, safeL, maxX)
                    : clamp(safeL + edgeMargin, safeL, maxX);
            if (bubbleRelX <= 0.02f || bubbleRelX >= 0.98f) {
                bubbleParams.x = dockedX;
            } else {
                bubbleParams.x = clamp(safeL + Math.round(bubbleRelX * Math.max(1, availW - bw)), safeL, maxX);
            }
            bubbleParams.y = clamp(safeT + Math.round(bubbleRelY * Math.max(1, availH - bh)), safeT, maxY);
            if (!overlayAdded) {
                bubbleView.setVisibility(View.VISIBLE);
            }
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (RuntimeException ignored) {
            }
        }

        if (overlayAdded && overlayRoot != null && overlayParams != null) {
            overlayParams.width = WindowManager.LayoutParams.MATCH_PARENT;
            overlayParams.height = WindowManager.LayoutParams.MATCH_PARENT;
            try {
                windowManager.updateViewLayout(overlayRoot, overlayParams);
            } catch (RuntimeException ignored) {
            }
            if (dockContainer != null) {
                boolean shouldBeVertical = shouldUseVerticalDock(config);
                if (shouldBeVertical != verticalDock) {
                    verticalDock = shouldBeVertical;
                    rebuildDockPillOrientation();
                }
                applyDockPlacement();
            }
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
        if (displayManager != null && displayListener != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (RuntimeException ignored) {
            }
            displayListener = null;
        }
        try {
            unregisterReceiver(prefsReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        removeDismissPill();
        if (sketchView != null) {
            sketchView.pauseAnimations();
        }
        removeViewSafely(overlayRoot, overlayAdded);
        overlayAdded = false;
        removeViewSafely(bubbleView, bubbleAdded);
        bubbleAdded = false;
        ScreenCaptureService.endActiveSession(this);
        ScreenCaptureService.purgeAllCachedSketches(this);
        FloatSketchTileService.requestTileRefresh(this);
        super.onDestroy();
    }

    private boolean shouldUseVerticalDock(Configuration config) {
        return config.orientation == Configuration.ORIENTATION_LANDSCAPE
                && (config.smallestScreenWidthDp >= 600 || config.screenWidthDp >= 720);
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
                .setSmallIcon(R.drawable.ic_qs_pencil)
                .setContentTitle("FloatSketch Active")
                .setContentText("Tap bubble to sketch")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPending)
                .addAction(R.drawable.ic_qs_pencil, "Draw", drawPending)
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
        Rect visible = getLiveVisibleBounds();
        int safeL = visible.left;
        int safeT = Math.max(dp(12), visible.top);
        int safeR = visible.right;
        int safeB = visible.bottom;
        int availW = Math.max(1, safeR - safeL);
        int availH = Math.max(1, safeB - safeT);

        if (bubbleParams == null) {
            bubbleParams = new WindowManager.LayoutParams(
                    bw,
                    bh,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            bubbleParams.gravity = Gravity.TOP | Gravity.START;
            bubbleRelX = 1.0f;
            bubbleRelY = 0.46f;
        } else {
            bubbleParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            bubbleParams.width = bw;
            bubbleParams.height = bh;
        }
        int edgeMargin = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) ? 0 : dp(8);
        bubbleParams.x = bubbleOnRight
                ? clamp(safeR - bw - edgeMargin, safeL, Math.max(safeL, safeR - bw))
                : clamp(safeL + edgeMargin, safeL, Math.max(safeL, safeR - bw));
        bubbleParams.y = clamp(safeT + Math.round(bubbleRelY * Math.max(1, availH - bh)),
                safeT, Math.max(safeT, safeB - bh));
        bubbleView.setVisibility(View.VISIBLE);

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

    private void applyLivePrefs() {
        BubblePrefs.AppTheme latestTheme = prefs.getAppTheme();
        boolean themeChanged = (latestTheme != appliedTheme);
        if (themeChanged) {
            appliedTheme = latestTheme;
            palette = ThemePalette.forTheme(appliedTheme);
            if (dismissPill != null) {
                styleDismissPill(overDismissZone);
            }
        }

        if (bubbleView != null && bubbleParams != null) {
            bubbleView.applyPrefs(prefs);
            int bw = bubbleView.getBubbleWidthPx();
            int bh = bubbleView.getBubbleHeightPx();
            bubbleParams.width = bw;
            bubbleParams.height = bh;
            bubbleView.setDockedRight(bubbleOnRight);

            Rect visible = getLiveVisibleBounds();
            int edgeMargin = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) ? 0 : dp(8);
            bubbleParams.x = bubbleOnRight
                    ? clamp(visible.right - bw - edgeMargin, visible.left, Math.max(visible.left, visible.right - bw))
                    : clamp(visible.left + edgeMargin, visible.left, Math.max(visible.left, visible.right - bw));
            bubbleParams.y = clamp(bubbleParams.y, Math.max(dp(12), visible.top),
                    Math.max(Math.max(dp(12), visible.top), visible.bottom - bh));

            if (bubbleAdded) {
                try {
                    windowManager.updateViewLayout(bubbleView, bubbleParams);
                } catch (IllegalArgumentException ignored) {
                }
                brightenBubbleImmediately();
                scheduleAutoDim();
            }
        }

        if (themeChanged && overlayRoot != null) {
            rebuildOverlayForThemeChange();
            return;
        }

        if (sketchView != null) {
            sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
            sketchView.setWristRestEnabled(prefs.isWristRestEnabled());
            sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
            sketchView.setPenEngine(SketchView.PenEngine.fromName(prefs.getPenEngineName()));
            sketchView.setHighlighterEngine(SketchView.HighlighterEngine.fromName(prefs.getHighlighterEngineName()));
            sketchView.setDefaultTextStyle(
                    prefs.getDefaultFontSizeSp(), prefs.getDefaultFontStyleId(),
                    prefs.isDefaultFontBold(), prefs.isDefaultFontItalic());
            if (!overlayAdded && !sketchView.hasStrokes()) {
                sketchView.setBoardMode(prefs.getDefaultBoardMode());
                sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
            }
            refreshEngineMenusUi();
            refreshBoardsPopoverUi();
            refreshStylePopoverUi();
        }
    }

    private void rebuildOverlayForThemeChange() {
        JSONObject saved = (sketchView != null) ? sketchView.toJson() : null;
        int savedColor = (sketchView != null) ? sketchView.getCurrentInkColor() : ThemePalette.CREAM;
        int savedThickness = (sketchView != null) ? sketchView.getThicknessIndex() : 1;
        SketchView.Tool savedTool = (sketchView != null) ? sketchView.getTool() : SketchView.Tool.PEN;

        boolean wasOpen = overlayAdded;
        if (wasOpen) {
            removeViewSafely(overlayRoot, true);
            overlayAdded = false;
        }
        overlayRoot = null;
        buildOverlayUi();
        if (sketchView != null) {
            if (saved != null) {
                sketchView.loadFromJson(saved);
            }
            sketchView.setInkColor(savedColor);
            sketchView.setThicknessIndex(savedThickness);
            sketchView.setTool(savedTool);
            if (colorStudio != null) {
                colorStudio.setColor(savedColor);
            }
            refreshToolState(savedTool);
            refreshEngineMenusUi();
            refreshBoardsPopoverUi();
            refreshStylePopoverUi();
            updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
        }
        if (wasOpen && overlayParams != null) {
            try {
                windowManager.addView(overlayRoot, overlayParams);
                overlayAdded = true;
                applyDockPlacement();
            } catch (RuntimeException ignored) {
                ensureBubbleAdded();
            }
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
                            Rect visible = getLiveVisibleBounds();
                            int bw = bubbleParams.width;
                            int bh = bubbleParams.height;
                            int safeL = visible.left;
                            int safeT = Math.max(dp(12), visible.top);
                            int safeR = visible.right;
                            int safeB = visible.bottom;
                            int maxX = Math.max(safeL, safeR - bw);
                            int maxY = Math.max(safeT, safeB - bh);
                            bubbleParams.x = clamp(Math.round(initialX + dx), safeL, maxX);
                            bubbleParams.y = clamp(Math.round(initialY + dy), safeT, maxY);
                            bubbleRelX = (float) (bubbleParams.x - safeL) / Math.max(1, maxX - safeL);
                            bubbleRelY = (float) (bubbleParams.y - safeT) / Math.max(1, maxY - safeT);
                            try {
                                windowManager.updateViewLayout(bubbleView, bubbleParams);
                            } catch (RuntimeException ignored) {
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
            dismissPill.setTextColor(ThemePalette.CREAM);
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
                active ? 0xFF8C3B2B : 0xE6342617,
                dp(999),
                active ? ThemePalette.CREAM : ThemePalette.CHAMPAGNE,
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
        Rect visible = getLiveVisibleBounds();
        int bw = bubbleParams.width;
        int bh = bubbleParams.height;
        int safeL = visible.left;
        int safeT = Math.max(dp(12), visible.top);
        int safeR = visible.right;
        int safeB = visible.bottom;
        int startX = bubbleParams.x;
        boolean rightSide = (startX + bw * 0.5f) > ((safeL + safeR) * 0.5f);
        bubbleOnRight = rightSide;
        bubbleRelX = rightSide ? 1.0f : 0.0f;
        bubbleRelY = (float) (bubbleParams.y - safeT) / Math.max(1, (safeB - bh) - safeT);
        bubbleView.setDockedRight(rightSide);

        int edgeMargin = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) ? 0 : dp(8);
        int maxX = Math.max(safeL, safeR - bw);
        int targetX = rightSide ? clamp(safeR - bw - edgeMargin, safeL, maxX) : clamp(safeL + edgeMargin, safeL, maxX);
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
            } catch (RuntimeException ignored) {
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
            verticalDock = shouldUseVerticalDock(getResources().getConfiguration());
            buildOverlayUi();
        } else {
            boolean wantVertical = shouldUseVerticalDock(getResources().getConfiguration());
            if (wantVertical != verticalDock) {
                verticalDock = wantVertical;
                rebuildDockPillOrientation();
            }
            sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
            sketchView.setWristRestEnabled(prefs.isWristRestEnabled());
            sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
            sketchView.setPenEngine(SketchView.PenEngine.fromName(prefs.getPenEngineName()));
            sketchView.setHighlighterEngine(SketchView.HighlighterEngine.fromName(prefs.getHighlighterEngineName()));
            sketchView.setEraserSizeDp(prefs.getEraserSizeDp());
            sketchView.setEraserMode(SketchView.EraserMode.fromName(prefs.getEraserModeName()));
            sketchView.setDefaultTextStyle(
                    prefs.getDefaultFontSizeSp(), prefs.getDefaultFontStyleId(),
                    prefs.isDefaultFontBold(), prefs.isDefaultFontItalic());
            if (!sketchView.hasStrokes()) {
                sketchView.setBoardMode(prefs.getDefaultBoardMode());
                sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
            }
            refreshEngineMenusUi();
            refreshBoardsPopoverUi();
            refreshStylePopoverUi();
            refreshEraserPopoverUi();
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
            overlayParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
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
            dismissTextPrompt();
            dismissOcrBar();
            uiTempHidden = false;
            dockContainer.setVisibility(View.VISIBLE);
            dockContainer.setAlpha(1f);
            applyDockPlacement();
            if (sketchView != null) sketchView.resumeAnimations();
            overlayRoot.requestFocus();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to open drawing overlay", Toast.LENGTH_SHORT).show();
            ensureBubbleAdded();
        }
    }

    private void hideOverlay(boolean restoreBubble) {
        handler.removeCallbacks(restoreUiRunnable);
        closePopovers();
        dismissTextPrompt();
        dismissOcrBar();
        if (sketchView != null) {
            sketchView.clearInkBuffer();
            sketchView.clearSelection();
            sketchView.pauseAnimations();
        }
        uiTempHidden = false;
        if (overlayAdded) {
            removeViewSafely(overlayRoot, true);
            overlayAdded = false;
        }
        if (restoreBubble) {
            if (quickDrawSession || prefs.isQuickDrawNoBubble()) {
                stopSelf();
            } else {
                ensureBubbleAdded();
            }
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
                    if (textPromptBar != null && textPromptBar.getVisibility() == View.VISIBLE) {
                        dismissTextPrompt();
                    } else if (ocrBar != null && ocrBar.getVisibility() == View.VISIBLE) {
                        dismissOcrBar();
                    } else if (uiTempHidden) {
                        restoreDockAfterTempHide();
                    } else if (isAnyPopoverOpen()) {
                        closePopovers();
                    } else if (sketchView != null && sketchView.hasSelection()) {
                        sketchView.clearSelection();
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
        BubblePrefs.BoardMode initMode = prefs.getDefaultBoardMode();
        sketchView.setBoardMode(initMode);
        sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setWristRestEnabled(prefs.isWristRestEnabled());
        sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
        sketchView.setOnWristRestHeightChangeListener(heightDp -> prefs.setWristRestHeightDp(heightDp));
        sketchView.setOnWristRestCloseListener(() -> {
            prefs.setWristRestEnabled(false);
            if (wristRestBtn != null) wristRestBtn.setActive(false);
            if (wristRestSwitch != null && wristRestSwitch.isChecked()) wristRestSwitch.setChecked(false);
            Toast.makeText(OverlayService.this, "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
        });
        SketchView.PenEngine initPen = SketchView.PenEngine.fromName(prefs.getPenEngineName());
        SketchView.HighlighterEngine initHl = SketchView.HighlighterEngine.fromName(prefs.getHighlighterEngineName());
        sketchView.setPenEngine(initPen);
        sketchView.setHighlighterEngine(initHl);
        sketchView.setPenSizeDp(prefs.getPenSizeDp(initPen.name()));
        sketchView.setPenOpacityPercent(prefs.getPenOpacityPercent(initPen.name()));
        sketchView.setHighlighterSizeDp(prefs.getHighlighterSizeDp(initHl.name()));
        sketchView.setHighlighterOpacityPercent(prefs.getHighlighterOpacityPercent(initHl.name()));
        sketchView.setLineStyle(SketchView.LineStyle.fromName(prefs.getLineStyleName()));
        sketchView.setStraightenLines(prefs.isStraightenLines());
        sketchView.setEraserSizeDp(prefs.getEraserSizeDp());
        sketchView.setEraserMode(SketchView.EraserMode.fromName(prefs.getEraserModeName()));
        sketchView.setDefaultTextStyle(
                prefs.getDefaultFontSizeSp(), prefs.getDefaultFontStyleId(),
                prefs.isDefaultFontBold(), prefs.isDefaultFontItalic());
        sketchView.setInkColor(initMode.isLight ? ThemePalette.ESPRESSO : ThemePalette.CREAM);
        sketchView.setOnHistoryChangeListener(this::updateHistoryButtons);
        sketchView.setOnTransformChangeListener(this::onTransformChanged);
        sketchView.setOnTextPlaceRequestListener(this::showTextPromptAt);
        sketchView.setOnTextEditRequestListener(this::showEditTextPrompt);
        sketchView.setOnSelectionListener(this::updateSelectionPill);
        sketchView.setOnInkBufferListener(new SketchView.OnInkBufferListener() {
            @Override
            public void onInkBufferUpdated(boolean hasBuffer) {
                if (convertNowPill != null) {
                    convertNowPill.setVisibility(hasBuffer ? View.VISIBLE : View.GONE);
                }
            }

            @Override
            public void onInkBufferFlush(Ink ink, float width, float height) {
                convertBufferedInk(ink, width, height);
            }
        });
        overlayRoot.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Floating selection pill (TextBlock / Sticker / Lasso)
        selectionPill = new LinearLayout(this);
        selectionPill.setOrientation(LinearLayout.HORIZONTAL);
        selectionPill.setGravity(Gravity.CENTER_VERTICAL);
        selectionPill.setBackground(makeRoundedBg(palette.card, dp(999), palette.border, dp(1)));
        selectionPill.setElevation(dp(28));
        selectionPill.setPadding(dp(6), dp(5), dp(6), dp(5));
        selectionPill.setVisibility(View.GONE);
        overlayRoot.addView(selectionPill, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START
        ));

        // Compact zoom fit/reset pill
        zoomPill = new TextView(this);
        zoomPill.setText("100%");
        zoomPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        zoomPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        zoomPill.setTextColor(palette.dockIconIdle);
        zoomPill.setBackground(makeRoundedBg(palette.dockBg, dp(999), palette.dockBorder, dp(1)));
        zoomPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomPill.setElevation(dp(24));
        zoomPill.setVisibility(View.GONE);
        zoomPill.setOnClickListener(v -> sketchView.fitContentOrReset());
        overlayRoot.addView(zoomPill);

        // Floating ✓ Convert pill while writing in A✎ mode
        convertNowPill = new TextView(this);
        convertNowPill.setText("✓ Convert");
        convertNowPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        convertNowPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        convertNowPill.setTextColor(palette.activePillText);
        convertNowPill.setBackground(makeRoundedBg(palette.activePillBg, dp(999), palette.border, dp(1)));
        convertNowPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        convertNowPill.setElevation(dp(26));
        convertNowPill.setVisibility(View.GONE);
        convertNowPill.setOnClickListener(v -> sketchView.flushInkBufferNow());
        FrameLayout.LayoutParams cnp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END
        );
        cnp.rightMargin = dp(16);
        cnp.bottomMargin = dp(24);
        overlayRoot.addView(convertNowPill, cnp);

        // Quick Text Label floating prompt bar
        textPromptBar = buildTextPromptBar();
        textPromptBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams promptLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL
        );
        promptLp.leftMargin = dp(20);
        promptLp.rightMargin = dp(20);
        overlayRoot.addView(textPromptBar, promptLp);

        // Handwriting-to-Text (OCR) result bar
        ocrBar = buildOcrBar();
        ocrBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams ocrLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        ocrLp.leftMargin = dp(18);
        ocrLp.rightMargin = dp(18);
        ocrLp.bottomMargin = dp(26);
        overlayRoot.addView(ocrBar, ocrLp);

        // Adaptive dock & popovers (strictly elevated above SketchView's built-in Wrist Rest)
        dockContainer = new LinearLayout(this);
        dockContainer.setGravity(Gravity.CENTER);
        dockContainer.setElevation(dp(26));

        dockPill = buildEspressoDock();
        penStudioPopover = new PenStudioCard(this, palette, prefs, new PenStudioCard.Listener() {
            @Override
            public void onPenChanged(SketchView.PenEngine engine, float sizeDp, int opacityPct,
                                     SketchView.LineStyle lineStyle, boolean straighten) {
                sketchView.setPenEngine(engine);
                sketchView.setPenSizeDp(sizeDp);
                sketchView.setPenOpacityPercent(opacityPct);
                sketchView.setLineStyle(lineStyle);
                sketchView.setStraightenLines(straighten);
                refreshStylePopoverUi();
                refreshEngineMenusUi();
            }

            @Override
            public void onHighlighterChanged(SketchView.HighlighterEngine engine, float sizeDp, int opacityPct) {
                sketchView.setHighlighterEngine(engine);
                sketchView.setHighlighterSizeDp(sizeDp);
                sketchView.setHighlighterOpacityPercent(opacityPct);
                refreshStylePopoverUi();
                refreshEngineMenusUi();
            }

            @Override
            public void onColorSelected(int argbColor) {
                sketchView.setInkColor(argbColor);
                refreshStylePopoverUi();
            }

            @Override
            public void onRequestFullColorPicker() {
                colorStudioRecolorsSelection = false;
                togglePopover(stylePopover);
            }

            @Override
            public void onFavoriteApplied(BubblePrefs.FavoritePen fav) {
                if (fav == null) return;
                if (fav.isHighlighter) {
                    SketchView.HighlighterEngine he = SketchView.HighlighterEngine.fromName(fav.engineName);
                    prefs.setHighlighterEngineName(he.name());
                    prefs.setHighlighterSizeDp(he.name(), fav.sizeDp);
                    prefs.setHighlighterOpacityPercent(he.name(), fav.opacityPct);
                    sketchView.setHighlighterEngine(he);
                    sketchView.setHighlighterSizeDp(fav.sizeDp);
                    sketchView.setHighlighterOpacityPercent(fav.opacityPct);
                    sketchView.setInkColor(fav.color);
                    selectTool(SketchView.Tool.HIGHLIGHTER);
                } else {
                    SketchView.PenEngine pe = SketchView.PenEngine.fromName(fav.engineName);
                    SketchView.LineStyle ls = SketchView.LineStyle.fromName(fav.lineStyle);
                    prefs.setPenEngineName(pe.name());
                    prefs.setPenSizeDp(pe.name(), fav.sizeDp);
                    prefs.setPenOpacityPercent(pe.name(), fav.opacityPct);
                    prefs.setLineStyleName(ls.name());
                    prefs.setStraightenLines(fav.straightenLines);
                    sketchView.setPenEngine(pe);
                    sketchView.setPenSizeDp(fav.sizeDp);
                    sketchView.setPenOpacityPercent(fav.opacityPct);
                    sketchView.setLineStyle(ls);
                    sketchView.setStraightenLines(fav.straightenLines);
                    sketchView.setInkColor(fav.color);
                    selectTool(SketchView.Tool.PEN);
                }
                refreshStylePopoverUi();
                refreshEngineMenusUi();
                closePopovers();
            }

            @Override
            public void onCloseRequested() {
                penStudioPopover.setVisibility(View.GONE);
            }
        });
        penPopover = buildPenPopover();
        hlPopover = buildHighlighterPopover();
        inkToTextPopover = buildInkToTextPopover();
        eraserPopover = buildEraserPopover();
        shapesPopover = buildShapesPopover();
        boardsPopover = buildBoardsPopover();
        stylePopover = buildStylePopover();

        penStudioPopover.setVisibility(View.GONE);
        penPopover.setVisibility(View.GONE);
        hlPopover.setVisibility(View.GONE);
        inkToTextPopover.setVisibility(View.GONE);
        eraserPopover.setVisibility(View.GONE);
        shapesPopover.setVisibility(View.GONE);
        boardsPopover.setVisibility(View.GONE);
        stylePopover.setVisibility(View.GONE);

        overlayRoot.addView(dockContainer);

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
        refreshEngineMenusUi();
        refreshBoardsPopoverUi();
        refreshStylePopoverUi();
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private LinearLayout buildTextPromptBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        bar.setElevation(dp(30));
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        textPromptHeader = new TextView(this);
        textPromptHeader.setText("Add Text Label");
        textPromptHeader.setTypeface(Typeface.SERIF, Typeface.BOLD);
        textPromptHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        textPromptHeader.setTextColor(palette.textPrimary);
        bar.addView(textPromptHeader);

        textPromptInput = new EditText(this);
        textPromptInput.setHint("e.g. 30°, F = ma, R1");
        textPromptInput.setHintTextColor(palette.textSecondary);
        textPromptInput.setTextColor(palette.textPrimary);
        textPromptInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        textPromptInput.setSingleLine(true);
        textPromptInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        textPromptInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        textPromptInput.setBackground(makeRoundedBg(palette.elevated, dp(12), palette.border, dp(1)));
        textPromptInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        textPromptInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitTextPrompt();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        ilp.topMargin = dp(8);
        ilp.bottomMargin = dp(8);
        bar.addView(textPromptInput, ilp);

        // Compact typography bar (Font size -/+, Font style cycle, B / I)
        LinearLayout fontRow = new LinearLayout(this);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        fontRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView minusBtn = makeChipButton("−");
        minusBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        minusBtn.setOnClickListener(v -> {
            pendingTextSizeSp = FontRegistry.clampSizeSp(pendingTextSizeSp - 2f);
            refreshTextPromptFontRow();
        });
        fontRow.addView(minusBtn, glyphParams(4));

        textFontSizeLabel = new TextView(this);
        textFontSizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        textFontSizeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        textFontSizeLabel.setTextColor(palette.textPrimary);
        textFontSizeLabel.setGravity(Gravity.CENTER);
        fontRow.addView(textFontSizeLabel, new LinearLayout.LayoutParams(dp(42), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView plusBtn = makeChipButton("+");
        plusBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        plusBtn.setOnClickListener(v -> {
            pendingTextSizeSp = FontRegistry.clampSizeSp(pendingTextSizeSp + 2f);
            refreshTextPromptFontRow();
        });
        fontRow.addView(plusBtn, glyphParams(6));

        textFontStyleBtn = makeChipButton("Neat Print");
        textFontStyleBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        textFontStyleBtn.setOnClickListener(v -> {
            FontRegistry.FontStyle[] all = FontRegistry.FontStyle.values();
            FontRegistry.FontStyle cur = FontRegistry.fromId(pendingFontStyleId);
            int next = (cur.ordinal() + 1) % all.length;
            pendingFontStyleId = all[next].id;
            refreshTextPromptFontRow();
        });
        fontRow.addView(textFontStyleBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        textBoldBtn = makeChipButton("B");
        textBoldBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        textBoldBtn.setOnClickListener(v -> {
            pendingFontBold = !pendingFontBold;
            refreshTextPromptFontRow();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.setMarginStart(dp(4));
        fontRow.addView(textBoldBtn, bLp);

        textItalicBtn = makeChipButton("I");
        textItalicBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        textItalicBtn.setOnClickListener(v -> {
            pendingFontItalic = !pendingFontItalic;
            refreshTextPromptFontRow();
        });
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        iLp.setMarginStart(dp(4));
        fontRow.addView(textItalicBtn, iLp);

        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.bottomMargin = dp(10);
        bar.addView(fontRow, fLp);
        refreshTextPromptFontRow();

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("Cancel");
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cancelBtn.setTextColor(palette.textSecondary);
        cancelBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        cancelBtn.setOnClickListener(v -> dismissTextPrompt());
        actions.addView(cancelBtn);

        textPromptActionBtn = new TextView(this);
        textPromptActionBtn.setText("Add");
        textPromptActionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        textPromptActionBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        textPromptActionBtn.setTextColor(palette.activePillText);
        textPromptActionBtn.setBackground(makeRoundedBg(palette.activePillBg, dp(999), 0, 0));
        textPromptActionBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        textPromptActionBtn.setOnClickListener(v -> commitTextPrompt());
        actions.addView(textPromptActionBtn);

        bar.addView(actions);
        return bar;
    }

    private void refreshTextPromptFontRow() {
        if (textFontSizeLabel != null) {
            textFontSizeLabel.setText(Math.round(pendingTextSizeSp) + "pt");
        }
        if (textFontStyleBtn != null) {
            FontRegistry.FontStyle fs = FontRegistry.fromId(pendingFontStyleId);
            textFontStyleBtn.setText(fs.label);
            textFontStyleBtn.setTypeface(FontRegistry.getTypeface(fs.id, false, false));
            textFontStyleBtn.setTextColor(palette.textPrimary);
            textFontStyleBtn.setBackground(makeRoundedBg(palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (textBoldBtn != null) {
            textBoldBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            textBoldBtn.setTextColor(pendingFontBold ? palette.activePillText : palette.textPrimary);
            textBoldBtn.setBackground(makeRoundedBg(
                    pendingFontBold ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (textItalicBtn != null) {
            textItalicBtn.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
            textItalicBtn.setTextColor(pendingFontItalic ? palette.activePillText : palette.textPrimary);
            textItalicBtn.setBackground(makeRoundedBg(
                    pendingFontItalic ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (textPromptInput != null) {
            textPromptInput.setTypeface(FontRegistry.getTypeface(pendingFontStyleId, pendingFontBold, pendingFontItalic));
        }
    }

    private LinearLayout buildOcrBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        bar.setElevation(dp(20));
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        ocrStatusText = new TextView(this);
        ocrStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        ocrStatusText.setTypeface(Typeface.SERIF, Typeface.NORMAL);
        ocrStatusText.setTextColor(palette.textPrimary);
        bar.addView(ocrStatusText);

        ocrActionsRow = new LinearLayout(this);
        ocrActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        ocrActionsRow.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        rlp.topMargin = dp(10);
        ocrActionsRow.setLayoutParams(rlp);

        TextView dismissBtn = makeOcrActionButton("Dismiss", false);
        dismissBtn.setOnClickListener(v -> dismissOcrBar());
        ocrActionsRow.addView(dismissBtn);

        TextView copyBtn = makeOcrActionButton("Copy", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        clp.setMarginStart(dp(6));
        copyBtn.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("FloatSketch Text", lastOcrText));
                    Toast.makeText(this, "Text copied", Toast.LENGTH_SHORT).show();
                }
            }
            dismissOcrBar();
        });
        ocrActionsRow.addView(copyBtn, clp);

        TextView placeBtn = makeOcrActionButton("Place", false);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        plp.setMarginStart(dp(6));
        placeBtn.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty() && sketchView != null) {
                sketchView.placeTextAtLastInkBounds(lastOcrText);
            }
            dismissOcrBar();
        });
        ocrActionsRow.addView(placeBtn, plp);

        TextView replaceBtn = makeOcrActionButton("Replace", true);
        LinearLayout.LayoutParams rplp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        rplp.setMarginStart(dp(6));
        replaceBtn.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty() && sketchView != null) {
                sketchView.replacePenStrokesWithText(lastOcrText);
                Toast.makeText(this, "Converted to text", Toast.LENGTH_SHORT).show();
            }
            dismissOcrBar();
        });
        ocrActionsRow.addView(replaceBtn, rplp);

        bar.addView(ocrActionsRow);
        return bar;
    }

    private TextView makeOcrActionButton(String label, boolean primary) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(primary ? palette.activePillText : palette.textPrimary);
        tv.setBackground(makeRoundedBg(
                primary ? palette.activePillBg : palette.elevated,
                dp(999),
                primary ? 0 : palette.border,
                primary ? 0 : dp(1)
        ));
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        return tv;
    }

    private void activateInkToTextMode() {
        closePopovers();
        dismissTextPrompt();
        selectTool(SketchView.Tool.INK_TO_TEXT);
        HandwritingEngine.checkPackStatus(this, (state, msg) -> {
            refreshPackStatusUi();
            if (state == HandwritingEngine.PackState.NOT_DOWNLOADED) {
                togglePopover(inkToTextPopover);
            }
        });
    }

    private LinearLayout buildInkToTextPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

        TextView title = new TextView(this);
        title.setText("Ink-to-Text (A✎) Mode");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        pop.addView(title);

        packStatusPill = makeChipButton(HandwritingEngine.getStatusLabel(HandwritingEngine.getCachedState()));
        packStatusPill.setGravity(Gravity.CENTER);
        packStatusPill.setOnClickListener(v -> {
            if (HandwritingEngine.getCachedState() != HandwritingEngine.PackState.READY) {
                HandwritingEngine.downloadPack(this, prefs.isOfflineMode(), (state, msg) -> {
                    refreshPackStatusUi();
                    Toast.makeText(OverlayService.this, msg, Toast.LENGTH_SHORT).show();
                });
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(248), LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        plp.bottomMargin = dp(8);
        pop.addView(packStatusPill, plp);

        TextView wholePageBtn = makeOcrActionButton("Convert Whole Page to Text", true);
        wholePageBtn.setGravity(Gravity.CENTER);
        wholePageBtn.setOnClickListener(v -> {
            closePopovers();
            runHandwritingRecognition();
        });
        pop.addView(wholePageBtn, new LinearLayout.LayoutParams(dp(248), LinearLayout.LayoutParams.WRAP_CONTENT));
        refreshPackStatusUi();
        return pop;
    }

    private void refreshPackStatusUi() {
        if (packStatusPill == null) return;
        HandwritingEngine.PackState st = HandwritingEngine.getCachedState();
        packStatusPill.setText(HandwritingEngine.getStatusLabel(st));
        if (st == HandwritingEngine.PackState.READY) {
            packStatusPill.setTextColor(palette.readyColor);
            packStatusPill.setBackground(makeRoundedBg(palette.readyBg, dp(999), palette.readyColor, dp(1)));
        } else if (st == HandwritingEngine.PackState.DOWNLOADING) {
            packStatusPill.setTextColor(palette.warnColor);
            packStatusPill.setBackground(makeRoundedBg(palette.warnBg, dp(999), palette.warnColor, dp(1)));
        } else {
            packStatusPill.setTextColor(palette.activePillText);
            packStatusPill.setBackground(makeRoundedBg(palette.activePillBg, dp(999), 0, 0));
        }
    }

    private void convertBufferedInk(Ink ink, float width, float height) {
        dismissTextPrompt();
        ocrStatusText.setText("Converting…");
        ocrActionsRow.setVisibility(View.GONE);
        ocrBar.setVisibility(View.VISIBLE);
        HandwritingEngine.recognizeWithContext(
                this, ink, width, height, lastOcrText, prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            if (ocrBar != null && ocrStatusText != null) {
                                ocrStatusText.setText(statusMessage);
                                ocrActionsRow.setVisibility(View.GONE);
                                ocrBar.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            if (sketchView != null) sketchView.clearInkBuffer();
                            lastOcrText = recognizedText;
                            if (ocrBar != null && ocrStatusText != null) {
                                ocrStatusText.setText(recognizedText);
                                ocrActionsRow.setVisibility(View.VISIBLE);
                                ocrBar.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            dismissOcrBar();
                            Toast.makeText(OverlayService.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private void runHandwritingRecognition() {
        List<HandwritingEngine.LineChunk> chunks = sketchView != null
                ? sketchView.buildLineGroupedInkChunks()
                : null;
        if (chunks == null || chunks.isEmpty()) {
            Toast.makeText(this, "Write something with a pen first", Toast.LENGTH_SHORT).show();
            return;
        }
        closePopovers();
        dismissTextPrompt();
        lastOcrText = "";
        ocrStatusText.setText("Recognizing handwriting…");
        ocrActionsRow.setVisibility(View.GONE);
        ocrBar.setVisibility(View.VISIBLE);

        HandwritingEngine.recognizeLines(
                this,
                chunks,
                null,
                prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            if (ocrBar != null && ocrStatusText != null) {
                                ocrStatusText.setText(statusMessage);
                                ocrActionsRow.setVisibility(View.GONE);
                                ocrBar.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            lastOcrText = recognizedText;
                            if (ocrBar != null && ocrStatusText != null) {
                                ocrStatusText.setText(recognizedText);
                                ocrActionsRow.setVisibility(View.VISIBLE);
                                ocrBar.setVisibility(View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        handler.post(() -> {
                            refreshPackStatusUi();
                            dismissOcrBar();
                            Toast.makeText(OverlayService.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                }
        );
    }

    private void dismissOcrBar() {
        if (ocrBar != null) {
            ocrBar.setVisibility(View.GONE);
        }
        lastOcrText = "";
    }

    private void showTextPromptAt(float worldX, float worldY) {
        if (textPromptBar == null || textPromptInput == null || !overlayAdded) {
            return;
        }
        closePopovers();
        dismissOcrBar();
        textPromptEditMode = false;
        pendingTextWorldX = worldX;
        pendingTextWorldY = worldY;
        pendingTextSizeSp = prefs.getDefaultFontSizeSp();
        pendingFontStyleId = prefs.getDefaultFontStyleId();
        pendingFontBold = prefs.isDefaultFontBold();
        pendingFontItalic = prefs.isDefaultFontItalic();
        refreshTextPromptFontRow();
        if (textPromptHeader != null) textPromptHeader.setText("Add Text Label");
        if (textPromptActionBtn != null) textPromptActionBtn.setText("Add");
        textPromptInput.setText("");
        showTextPromptCommon();
    }

    private void showEditTextPrompt(String currentText) {
        if (textPromptBar == null || textPromptInput == null || !overlayAdded) {
            return;
        }
        closePopovers();
        dismissOcrBar();
        textPromptEditMode = true;
        if (sketchView != null) {
            pendingTextSizeSp = sketchView.getSelectedTextSizeSp();
            pendingFontStyleId = sketchView.getSelectedTextFontId();
            pendingFontBold = sketchView.isSelectedTextBold();
            pendingFontItalic = sketchView.isSelectedTextItalic();
        }
        refreshTextPromptFontRow();
        if (textPromptHeader != null) textPromptHeader.setText("Edit Text");
        if (textPromptActionBtn != null) textPromptActionBtn.setText("Save");
        textPromptInput.setText(currentText != null ? currentText : "");
        textPromptInput.setSelection(textPromptInput.getText().length());
        showTextPromptCommon();
    }

    private void showTextPromptCommon() {
        textPromptBar.setVisibility(View.VISIBLE);

        overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        overlayParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        try {
            windowManager.updateViewLayout(overlayRoot, overlayParams);
        } catch (IllegalArgumentException ignored) {
        }

        textPromptInput.requestFocus();
        handler.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && textPromptInput != null) {
                imm.showSoftInput(textPromptInput, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 60);
    }

    private void commitTextPrompt() {
        if (textPromptInput != null && sketchView != null) {
            prefs.setDefaultFontSizeSp(pendingTextSizeSp);
            prefs.setDefaultFontStyleId(pendingFontStyleId);
            prefs.setDefaultFontBold(pendingFontBold);
            prefs.setDefaultFontItalic(pendingFontItalic);
            sketchView.setDefaultTextStyle(pendingTextSizeSp, pendingFontStyleId, pendingFontBold, pendingFontItalic);
            String value = textPromptInput.getText().toString();
            if (textPromptEditMode) {
                sketchView.editSelectedText(value);
                sketchView.applySelectedTextStyle(pendingTextSizeSp, pendingFontStyleId, pendingFontBold, pendingFontItalic);
            } else if (!value.trim().isEmpty()) {
                sketchView.addTextLabel(value, pendingTextWorldX, pendingTextWorldY);
            }
        }
        dismissTextPrompt();
    }

    private void dismissTextPrompt() {
        if (textPromptBar == null || textPromptBar.getVisibility() != View.VISIBLE) {
            return;
        }
        hideSoftKeyboard(textPromptInput);
        textPromptBar.setVisibility(View.GONE);
        if (overlayParams != null && overlayAdded) {
            overlayParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
            try {
                windowManager.updateViewLayout(overlayRoot, overlayParams);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (overlayRoot != null) {
            overlayRoot.requestFocus();
        }
    }

    private void hideSoftKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && view != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void rebuildDockPillOrientation() {
        if (dockPill == null) {
            return;
        }
        LinearLayout newPill = buildEspressoDock();
        dockContainer.removeAllViews();
        dockPill = newPill;
        refreshToolState(sketchView.getTool());
        refreshEngineMenusUi();
        refreshBoardsPopoverUi();
        refreshStylePopoverUi();
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private LinearLayout buildEspressoDock() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(verticalDock ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setBackground(makeRoundedBg(palette.dockBg, dp(26), palette.dockBorder, dp(1)));
        pill.setElevation(dp(14));
        pill.setPadding(dp(verticalDock ? 5 : 7), dp(verticalDock ? 7 : 5),
                dp(verticalDock ? 5 : 7), dp(verticalDock ? 7 : 5));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(verticalDock ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        IconGlyphView moveBtn = makeGlyph(IconGlyphView.Glyph.MOVE, "Move dock position", 34);
        moveBtn.setOnClickListener(v -> {
            dockAtPrimaryEdge = !dockAtPrimaryEdge;
            applyDockPlacement();
        });
        row.addView(moveBtn, dockItemParams(2));

        row.addView(makeDockDivider());

        penBtn = makeGlyph(IconGlyphView.Glyph.PEN, "Pen (tap again for size & nibs)", 34);
        penBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.PEN) {
                penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(), sketchView.getLineStyle(), sketchView.isStraightenLines());
                togglePopover(penStudioPopover);
            } else {
                closePopovers();
                selectTool(SketchView.Tool.PEN);
            }
        });
        penBtn.setOnLongClickListener(v -> {
            selectTool(SketchView.Tool.PEN);
            penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(), sketchView.getLineStyle(), sketchView.isStraightenLines());
            togglePopover(penStudioPopover);
            return true;
        });
        row.addView(penBtn, dockItemParams(2));

        highlighterBtn = makeGlyph(IconGlyphView.Glyph.HIGHLIGHTER, "Highlighter (tap again for size & tips)", 34);
        highlighterBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER) {
                penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
                togglePopover(penStudioPopover);
            } else {
                closePopovers();
                selectTool(SketchView.Tool.HIGHLIGHTER);
            }
        });
        highlighterBtn.setOnLongClickListener(v -> {
            selectTool(SketchView.Tool.HIGHLIGHTER);
            penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
            togglePopover(penStudioPopover);
            return true;
        });
        row.addView(highlighterBtn, dockItemParams(2));

        shapesBtn = makeGlyph(glyphForTool(lastShapeTool), "Shape tools", 34);
        shapesBtn.setOnClickListener(v -> togglePopover(shapesPopover));
        row.addView(shapesBtn, dockItemParams(2));

        writeTextBtn = makeGlyph(IconGlyphView.Glyph.WRITE_TEXT, "Active Ink-to-Text mode (A✎)", 34);
        writeTextBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.INK_TO_TEXT) {
                togglePopover(inkToTextPopover);
            } else {
                activateInkToTextMode();
            }
        });
        writeTextBtn.setOnLongClickListener(v -> {
            togglePopover(inkToTextPopover);
            return true;
        });
        row.addView(writeTextBtn, dockItemParams(2));

        lassoBtn = makeGlyph(IconGlyphView.Glyph.LASSO, "Lasso select & resize", 34);
        lassoBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.LASSO);
        });
        row.addView(lassoBtn, dockItemParams(2));

        textBtn = makeGlyph(IconGlyphView.Glyph.TEXT, "Quick text label", 34);
        textBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.TEXT);
        });
        row.addView(textBtn, dockItemParams(2));

        handBtn = makeGlyph(IconGlyphView.Glyph.HAND, "Pan canvas", 34);
        handBtn.setOnClickListener(v -> {
            closePopovers();
            selectTool(SketchView.Tool.HAND);
        });
        row.addView(handBtn, dockItemParams(2));

        eraserBtn = makeGlyph(IconGlyphView.Glyph.ERASER, "Eraser (tap again for size/mode)", 34);
        eraserBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.ERASER) {
                togglePopover(eraserPopover);
            } else {
                closePopovers();
                selectTool(SketchView.Tool.ERASER);
            }
        });
        eraserBtn.setOnLongClickListener(v -> {
            selectTool(SketchView.Tool.ERASER);
            togglePopover(eraserPopover);
            return true;
        });
        row.addView(eraserBtn, dockItemParams(2));

        wristRestBtn = makeGlyph(IconGlyphView.Glyph.WRIST_REST, "Wrist Rest", 34);
        wristRestBtn.setActive(prefs.isWristRestEnabled());
        wristRestBtn.setOnClickListener(v -> {
            if (sketchView.isLiveMode()) {
                Toast.makeText(this, "Switch to a board to use Wrist Rest", Toast.LENGTH_SHORT).show();
                return;
            }
            boolean next = !sketchView.isWristRestEnabled();
            prefs.setWristRestEnabled(next);
            sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
            sketchView.setWristRestEnabled(next);
            wristRestBtn.setActive(next);
            if (wristRestSwitch != null && wristRestSwitch.isChecked() != next) {
                wristRestSwitch.setChecked(next);
            }
            Toast.makeText(this, next
                    ? "Wrist Rest ON — drag bar to resize"
                    : "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
        });
        row.addView(wristRestBtn, dockItemParams(2));

        boardsBtn = makeGlyph(IconGlyphView.Glyph.BOARDS, "Boards, patterns, Palm Guard & Wrist Rest", 34);
        boardsBtn.setOnClickListener(v -> togglePopover(boardsPopover));
        row.addView(boardsBtn, dockItemParams(2));

        styleDotBtn = new StyleDotView(this);
        styleDotBtn.setOnClickListener(v -> {
            colorStudioRecolorsSelection = false;
            togglePopover(stylePopover);
        });
        row.addView(styleDotBtn, dockItemParams(2));

        sizeDotBtn = new StyleDotView(this);
        sizeDotBtn.setContentDescription("Stroke thickness");
        sizeDotBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER) {
                penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
            } else {
                penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(), sketchView.getLineStyle(), sketchView.isStraightenLines());
            }
            togglePopover(penStudioPopover);
        });
        row.addView(sizeDotBtn, dockItemParams(2));

        row.addView(makeDockDivider());

        undoBtn = makeGlyph(IconGlyphView.Glyph.UNDO, "Undo", 32);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, dockItemParams(1));

        redoBtn = makeGlyph(IconGlyphView.Glyph.REDO, "Redo", 32);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, dockItemParams(1));

        IconGlyphView trashBtn = makeGlyph(IconGlyphView.Glyph.TRASH, "Clear canvas", 32);
        trashBtn.setOnClickListener(v -> sketchView.clearCanvas());
        row.addView(trashBtn, dockItemParams(2));

        row.addView(makeDockDivider());

        IconGlyphView saveBtn = makeGlyph(IconGlyphView.Glyph.SAVE, "Save to Gallery", 34);
        saveBtn.setOnClickListener(v -> handleExportAction(ScreenCaptureService.ExportAction.SAVE));
        row.addView(saveBtn, dockItemParams(2));

        IconGlyphView copyBtn = makeGlyph(IconGlyphView.Glyph.COPY, "Copy PNG to clipboard", 34);
        copyBtn.setPrimaryPill(true);
        copyBtn.setAccentColor(palette.dockActiveBg);
        copyBtn.setActiveIconColor(palette.dockActiveText);
        copyBtn.setPillCornerDp(17f);
        copyBtn.setOnClickListener(v -> handleExportAction(ScreenCaptureService.ExportAction.COPY));
        row.addView(copyBtn, dockItemParams(2));

        IconGlyphView shareBtn = makeGlyph(IconGlyphView.Glyph.SHARE, "Share PNG", 34);
        shareBtn.setOnClickListener(v -> handleExportAction(ScreenCaptureService.ExportAction.SHARE));
        row.addView(shareBtn, dockItemParams(1));

        IconGlyphView hideBtn = makeGlyph(IconGlyphView.Glyph.HIDE, "Hide to bubble (long-press to stop)", 32);
        hideBtn.setIdleIconColor(ThemePalette.CHAMPAGNE);
        hideBtn.setOnClickListener(v -> hideOverlay(true));
        hideBtn.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            stopSelf();
            return true;
        });
        row.addView(hideBtn, dockItemParams(0));

        if (verticalDock) {
            ScrollView vScroll = new ScrollView(this);
            vScroll.setVerticalScrollBarEnabled(false);
            vScroll.addView(row);
            pill.addView(vScroll);
        } else {
            HorizontalScrollView hScroll = new HorizontalScrollView(this);
            hScroll.setHorizontalScrollBarEnabled(false);
            hScroll.addView(row);
            pill.addView(hScroll);
        }
        return pill;
    }

    private LinearLayout buildPenPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        pop.setElevation(dp(28));
        pop.setPadding(dp(10), dp(10), dp(10), dp(10));

        penEngineRows.clear();
        penEngineSwatches.clear();
        penEngineLabels.clear();

        SketchView.PenEngine[] engines = SketchView.PenEngine.values();
        for (int r = 0; r < engines.length; r += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2 && (r + c) < engines.length; c++) {
                final SketchView.PenEngine engine = engines[r + c];
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(8), dp(6), dp(10), dp(6));

                PenSwatchView swatch = new PenSwatchView(this, engine, palette.textPrimary);
                card.addView(swatch, new LinearLayout.LayoutParams(dp(44), dp(22)));

                TextView label = new TextView(this);
                label.setText(engine.label);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                label.setSingleLine(true);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                );
                llp.setMarginStart(dp(6));
                card.addView(label, llp);

                card.setOnClickListener(v -> {
                    prefs.setPenEngineName(engine.name());
                    sketchView.setPenEngine(engine);
                    selectTool(SketchView.Tool.PEN);
                    refreshEngineMenusUi();
                    closePopovers();
                });

                penEngineRows.put(engine, card);
                penEngineSwatches.put(engine, swatch);
                penEngineLabels.put(engine, label);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(122), LinearLayout.LayoutParams.WRAP_CONTENT);
                if (c == 0) clp.setMarginEnd(dp(6));
                row.addView(card, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (r + 2 < engines.length) rlp.bottomMargin = dp(6);
            pop.addView(row, rlp);
        }
        return pop;
    }

    private LinearLayout buildHighlighterPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.HORIZONTAL);
        pop.setGravity(Gravity.CENTER_VERTICAL);
        pop.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(8), dp(6), dp(8), dp(6));

        SketchView.HighlighterEngine[] engines = SketchView.HighlighterEngine.values();
        for (int i = 0; i < engines.length; i++) {
            final SketchView.HighlighterEngine engine = engines[i];
            TextView tv = makeChipButton(engine.label);
            tv.setOnClickListener(v -> {
                prefs.setHighlighterEngineName(engine.name());
                sketchView.setHighlighterEngine(engine);
                selectTool(SketchView.Tool.HIGHLIGHTER);
                refreshEngineMenusUi();
                closePopovers();
            });
            hlEngineButtons.put(engine, tv);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            if (i < engines.length - 1) {
                lp.setMarginEnd(dp(6));
            }
            pop.addView(tv, lp);
        }
        return pop;
    }

    private TextView makeChipButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        tv.setSingleLine(true);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private LinearLayout buildShapesPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.HORIZONTAL);
        pop.setGravity(Gravity.CENTER_VERTICAL);
        pop.setBackground(makeRoundedBg(palette.dockBg, dp(20), palette.dockBorder, dp(1)));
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
        pop.setBackground(makeRoundedBg(palette.card, dp(22), palette.border, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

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
                    bg.setColor(0x22765A40);
                    bg.setStroke(dp(1), ThemePalette.KHAKI, dp(4), dp(3));
                } else {
                    bg.setColor(mode.bgColor);
                    bg.setStroke(dp(1), mode.isLight ? 0x55342617 : 0x55FBECDC);
                }
                swatch.setBackground(bg);
                card.addView(swatch, slp);

                TextView label = new TextView(this);
                label.setText(mode.label);
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                label.setTextColor(palette.textPrimary);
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

        // Pattern selector
        patternRow = new LinearLayout(this);
        patternRow.setOrientation(LinearLayout.HORIZONTAL);
        patternRow.setBackground(makeRoundedBg(palette.elevated, dp(12), palette.border, dp(1)));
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
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(4), dp(6), dp(4), dp(6));
            tv.setSingleLine(true);
            tv.setOnClickListener(v -> {
                sketchView.setBoardPattern(pattern);
                refreshBoardsPopoverUi();
            });
            patternPills.put(pattern, tv);
            patternRow.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        pop.addView(patternRow);

        // Quick zoom row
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
        zoomTitle.setTextColor(palette.textSecondary);
        zoomRow.addView(zoomTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        IconGlyphView zoomOutBtn = makeThemedIcon(IconGlyphView.Glyph.MINUS, "Zoom out", 30);
        zoomOutBtn.setOnClickListener(v -> sketchView.zoomBy(0.8f));
        zoomRow.addView(zoomOutBtn, glyphParams(6));

        popoverZoomLabel = new TextView(this);
        popoverZoomLabel.setText("100%");
        popoverZoomLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        popoverZoomLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        popoverZoomLabel.setTextColor(palette.textPrimary);
        popoverZoomLabel.setGravity(Gravity.CENTER);
        popoverZoomLabel.setPadding(dp(8), dp(4), dp(8), dp(4));
        popoverZoomLabel.setBackground(makeRoundedBg(palette.elevated, dp(8), palette.border, dp(1)));
        popoverZoomLabel.setOnClickListener(v -> sketchView.fitContentOrReset());
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT);
        zlp.setMarginEnd(dp(6));
        zoomRow.addView(popoverZoomLabel, zlp);

        IconGlyphView zoomInBtn = makeThemedIcon(IconGlyphView.Glyph.PLUS, "Zoom in", 30);
        zoomInBtn.setOnClickListener(v -> sketchView.zoomBy(1.25f));
        zoomRow.addView(zoomInBtn, glyphParams(0));

        pop.addView(zoomRow);

        // Palm Guard switch
        LinearLayout palmRow = makeToggleRow("Palm Guard", prefs.isPalmGuardEnabled(), (buttonView, checked) -> {
            prefs.setPalmGuardEnabled(checked);
            if (sketchView != null) {
                sketchView.setPalmGuardEnabled(checked);
            }
        });
        palmGuardSwitch = (Switch) palmRow.getChildAt(1);
        pop.addView(palmRow);

        // Wrist Rest shield switch (non-Live boards)
        wristRestToggleRow = makeToggleRow("Wrist Rest", prefs.isWristRestEnabled(), (buttonView, checked) -> {
            prefs.setWristRestEnabled(checked);
            if (sketchView != null) {
                sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
                sketchView.setWristRestEnabled(checked);
            }
            if (wristRestBtn != null) wristRestBtn.setActive(checked);
            Toast.makeText(OverlayService.this, checked
                    ? "Wrist Rest ON — drag bar to resize"
                    : "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
        });
        wristRestSwitch = (Switch) wristRestToggleRow.getChildAt(1);
        pop.addView(wristRestToggleRow);

        return pop;
    }

    private LinearLayout makeToggleRow(String title, boolean initial,
                                       Switch.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{palette.activePillText, palette.textSecondary}
        ));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{palette.activePillBg, palette.trackBg}
        ));
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private LinearLayout buildStylePopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setGravity(Gravity.CENTER_HORIZONTAL);

        colorStudio = new ColorStudioView(this, prefs, palette, sketchView.getCurrentInkColor(), color -> {
            if (colorStudioRecolorsSelection && sketchView.hasSelection()) {
                sketchView.recolorSelection(color);
            } else {
                sketchView.setInkColor(color);
                if (sketchView.getTool() == SketchView.Tool.ERASER
                        || sketchView.getTool() == SketchView.Tool.HAND) {
                    selectTool(SketchView.Tool.PEN);
                }
            }
            refreshStylePopoverUi();
        });
        pop.addView(colorStudio);

        LinearLayout weightsRow = new LinearLayout(this);
        weightsRow.setOrientation(LinearLayout.HORIZONTAL);
        weightsRow.setGravity(Gravity.CENTER_VERTICAL);
        weightsRow.setBackground(makeRoundedBg(palette.card, dp(18), palette.border, dp(1)));
        weightsRow.setElevation(dp(16));
        weightsRow.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                dp(260),
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        wlp.topMargin = dp(6);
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
            int d = Math.max(dp(4), dp(Math.round(dotSizeDp[i])));
            dot.setLayoutParams(new FrameLayout.LayoutParams(d, d, Gravity.CENTER));
            chip.addView(dot);

            chip.setOnClickListener(v -> {
                sketchView.setThicknessIndex(idx);
                refreshStylePopoverUi();
            });
            weightChips[i] = chip;
            weightsRow.addView(chip);
        }

        weightsRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        hideUiBtn = makeThemedIcon(IconGlyphView.Glyph.EYE, "Hide toolbar for 4 seconds", 30);
        hideUiBtn.setOnClickListener(v -> {
            closePopovers();
            hideDockTemporarily();
        });
        weightsRow.addView(hideUiBtn, glyphParams(2));

        IconGlyphView powerBtn = makeThemedIcon(IconGlyphView.Glyph.POWER, "Stop FloatSketch", 30);
        powerBtn.setIdleIconColor(0xFF8C3B2B);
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

        if (penBtn != null) penBtn.setActive(selected == SketchView.Tool.PEN);
        if (writeTextBtn != null) {
            writeTextBtn.setVisibility(prefs.isShowWriteTextTool() ? View.VISIBLE : View.GONE);
            writeTextBtn.setActive(selected == SketchView.Tool.INK_TO_TEXT);
        }
        if (highlighterBtn != null) highlighterBtn.setActive(selected == SketchView.Tool.HIGHLIGHTER);
        if (lassoBtn != null) {
            lassoBtn.setVisibility(prefs.isShowLassoTool() ? View.VISIBLE : View.GONE);
            lassoBtn.setActive(selected == SketchView.Tool.LASSO);
        }
        if (textBtn != null) textBtn.setActive(selected == SketchView.Tool.TEXT);
        if (handBtn != null) handBtn.setActive(selected == SketchView.Tool.HAND);
        if (eraserBtn != null) eraserBtn.setActive(selected == SketchView.Tool.ERASER);
        if (shapesBtn != null) {
            shapesBtn.setVisibility(prefs.isShowShapesTool() ? View.VISIBLE : View.GONE);
            shapesBtn.setGlyph(glyphForTool(lastShapeTool));
            shapesBtn.setActive(isShape);
        }
        for (Map.Entry<SketchView.Tool, IconGlyphView> entry : shapeToolButtons.entrySet()) {
            entry.getValue().setActive(entry.getKey() == selected);
        }
    }

    private void refreshEngineMenusUi() {
        if (sketchView == null) {
            return;
        }
        SketchView.PenEngine activePen = sketchView.getPenEngine();
        for (Map.Entry<SketchView.PenEngine, LinearLayout> e : penEngineRows.entrySet()) {
            SketchView.PenEngine eng = e.getKey();
            boolean active = (eng == activePen);
            LinearLayout card = e.getValue();
            card.setBackground(makeRoundedBg(
                    active ? palette.activePillBg : palette.elevated,
                    dp(12),
                    active ? 0 : palette.border,
                    active ? 0 : dp(1)
            ));
            TextView tv = penEngineLabels.get(eng);
            if (tv != null) {
                tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
                tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            }
            PenSwatchView sw = penEngineSwatches.get(eng);
            if (sw != null) {
                sw.setStrokeColor(active ? palette.activePillText : palette.textPrimary);
            }
        }

        SketchView.HighlighterEngine activeHl = sketchView.getHighlighterEngine();
        for (Map.Entry<SketchView.HighlighterEngine, TextView> e : hlEngineButtons.entrySet()) {
            boolean active = (e.getKey() == activeHl);
            TextView tv = e.getValue();
            tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
            tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            tv.setBackground(makeRoundedBg(
                    active ? palette.activePillBg : palette.elevated,
                    dp(999),
                    active ? 0 : palette.border,
                    active ? 0 : dp(1)
            ));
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
                    active ? palette.elevated : 0x00000000,
                    dp(10),
                    active ? palette.activePillBg : palette.border,
                    active ? dp(2) : dp(1)
            ));
        }

        if (patternRow != null) patternRow.setVisibility(isLive ? View.GONE : View.VISIBLE);
        if (zoomRow != null) zoomRow.setVisibility(isLive ? View.GONE : View.VISIBLE);
        if (wristRestToggleRow != null) wristRestToggleRow.setVisibility(isLive ? View.GONE : View.VISIBLE);
        if (palmGuardSwitch != null && palmGuardSwitch.isChecked() != prefs.isPalmGuardEnabled()) {
            palmGuardSwitch.setChecked(prefs.isPalmGuardEnabled());
        }
        if (wristRestSwitch != null && wristRestSwitch.isChecked() != prefs.isWristRestEnabled()) {
            wristRestSwitch.setChecked(prefs.isWristRestEnabled());
        }

        BubblePrefs.BoardPattern activePattern = sketchView.getBoardPattern();
        for (Map.Entry<BubblePrefs.BoardPattern, TextView> entry : patternPills.entrySet()) {
            boolean active = (entry.getKey() == activePattern);
            TextView tv = entry.getValue();
            tv.setTextColor(active ? palette.activePillText : palette.textSecondary);
            tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            tv.setBackground(active ? makeRoundedBg(palette.activePillBg, dp(9), 0, 0) : null);
        }

        if (popoverZoomLabel != null) {
            popoverZoomLabel.setText(sketchView.getZoomPercent() + "%");
        }
        if (boardsBtn != null) {
            boardsBtn.setActive(!isLive);
        }
        if (handBtn != null) {
            handBtn.setVisibility(isLive ? View.GONE : View.VISIBLE);
            if (isLive && sketchView.getTool() == SketchView.Tool.HAND) {
                selectTool(SketchView.Tool.PEN);
            }
        }
    }

    private void refreshStylePopoverUi() {
        if (sketchView == null) {
            return;
        }
        if (weightChips != null) {
            int activeWeight = sketchView.getThicknessIndex();
            for (int i = 0; i < weightChips.length; i++) {
                boolean active = (i == activeWeight);
                FrameLayout chip = (FrameLayout) weightChips[i];
                chip.setBackground(makeRoundedBg(
                        active ? palette.activePillBg : palette.elevated,
                        dp(9),
                        active ? palette.activePillBg : palette.border,
                        dp(1)
                ));
                View dot = chip.getChildAt(0);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(active ? palette.activePillText : palette.textPrimary);
                dot.setBackground(dotBg);
            }
        }

        if (hideUiBtn != null) {
            hideUiBtn.setVisibility(sketchView.isLiveMode() ? View.VISIBLE : View.GONE);
        }
        if (styleDotBtn != null) {
            styleDotBtn.update(sketchView.getCurrentInkColor(), sketchView.getThicknessIndex());
        }
        if (sizeDotBtn != null) {
            boolean isHl = (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER);
            float sz = isHl ? sketchView.getHighlighterSizeDp() : sketchView.getPenSizeDp();
            int approxIdx = isHl
                    ? Math.round((sz - BubblePrefs.MIN_HL_DP) / (BubblePrefs.MAX_HL_DP - BubblePrefs.MIN_HL_DP) * 3f)
                    : Math.round((sz - BubblePrefs.MIN_PEN_DP) / (BubblePrefs.MAX_PEN_DP - BubblePrefs.MIN_PEN_DP) * 3f);
            sizeDotBtn.update(sketchView.getCurrentInkColor(), clamp(approxIdx, 0, 3));
        }
        if (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE) {
            penStudioPopover.updateInkColor(sketchView.getCurrentInkColor());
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

    private LinearLayout buildEraserPopover() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Eraser");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        eraserSizeLabel = new TextView(this);
        eraserSizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        eraserSizeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        eraserSizeLabel.setTextColor(palette.textSecondary);
        headerRow.addView(eraserSizeLabel);
        pop.addView(headerRow, new LinearLayout.LayoutParams(dp(256), LinearLayout.LayoutParams.WRAP_CONTENT));

        eraserSizeSeek = new SeekBar(this);
        eraserSizeSeek.setMax(BubblePrefs.MAX_ERASER_DP - BubblePrefs.MIN_ERASER_DP);
        eraserSizeSeek.setProgress(prefs.getEraserSizeDp() - BubblePrefs.MIN_ERASER_DP);
        eraserSizeSeek.setProgressTintList(ColorStateList.valueOf(palette.activePillBg));
        eraserSizeSeek.setThumbTintList(ColorStateList.valueOf(palette.activePillBg));
        eraserSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int dpVal = BubblePrefs.MIN_ERASER_DP + progress;
                if (eraserSizeLabel != null) eraserSizeLabel.setText(dpVal + " dp");
                if (fromUser && sketchView != null) {
                    sketchView.setEraserSizeDp(dpVal);
                    prefs.setEraserSizeDp(dpVal);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(256), LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        sLp.bottomMargin = dp(8);
        pop.addView(eraserSizeSeek, sLp);

        LinearLayout presetsRow = new LinearLayout(this);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] presetVals = new int[] { 14, 32, 64 };
        String[] presetNames = new String[] { "Small 14", "Med 32", "Large 64" };
        for (int i = 0; i < presetVals.length; i++) {
            final int val = presetVals[i];
            TextView chip = makeChipButton(presetNames[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setTextColor(palette.textPrimary);
            chip.setBackground(makeRoundedBg(palette.elevated, dp(999), palette.border, dp(1)));
            chip.setOnClickListener(v -> {
                prefs.setEraserSizeDp(val);
                sketchView.setEraserSizeDp(val);
                refreshEraserPopoverUi();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < presetVals.length - 1) clp.setMarginEnd(dp(6));
            presetsRow.addView(chip, clp);
        }
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(256), LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(8);
        pop.addView(presetsRow, prLp);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        eraserAreaBtn = makeChipButton("Area");
        eraserAreaBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.AREA.name());
            sketchView.setEraserMode(SketchView.EraserMode.AREA);
            refreshEraserPopoverUi();
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mLp.setMarginEnd(dp(6));
        modeRow.addView(eraserAreaBtn, mLp);

        eraserStrokeBtn = makeChipButton("Stroke");
        eraserStrokeBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.STROKE.name());
            sketchView.setEraserMode(SketchView.EraserMode.STROKE);
            refreshEraserPopoverUi();
        });
        modeRow.addView(eraserStrokeBtn);

        modeRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView clearBtn = makeChipButton("Clear");
        clearBtn.setTextColor(palette.dangerText);
        clearBtn.setBackground(makeRoundedBg(palette.dangerBg, dp(999), 0, 0));
        clearBtn.setOnClickListener(v -> {
            sketchView.clearCanvas();
            closePopovers();
        });
        modeRow.addView(clearBtn);
        pop.addView(modeRow, new LinearLayout.LayoutParams(dp(256), LinearLayout.LayoutParams.WRAP_CONTENT));

        refreshEraserPopoverUi();
        return pop;
    }

    private void refreshEraserPopoverUi() {
        if (sketchView == null) return;
        int curDp = Math.round(sketchView.getEraserSizeDp());
        if (eraserSizeLabel != null) eraserSizeLabel.setText(curDp + " dp");
        if (eraserSizeSeek != null) {
            int p = Math.max(0, Math.min(eraserSizeSeek.getMax(), curDp - BubblePrefs.MIN_ERASER_DP));
            if (eraserSizeSeek.getProgress() != p) eraserSizeSeek.setProgress(p);
        }
        boolean isArea = sketchView.getEraserMode() == SketchView.EraserMode.AREA;
        if (eraserAreaBtn != null) {
            eraserAreaBtn.setTextColor(isArea ? palette.activePillText : palette.textPrimary);
            eraserAreaBtn.setBackground(makeRoundedBg(isArea ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (eraserStrokeBtn != null) {
            eraserStrokeBtn.setTextColor(!isArea ? palette.activePillText : palette.textPrimary);
            eraserStrokeBtn.setBackground(makeRoundedBg(!isArea ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
    }

    private void updateSelectionPill(SketchView.SelectionKind kind, RectF screenBounds) {
        if (selectionPill == null) return;
        if (kind == SketchView.SelectionKind.NONE || screenBounds == null) {
            selectionPill.setVisibility(View.GONE);
            return;
        }
        selectionPill.removeAllViews();
        if (kind == SketchView.SelectionKind.TEXT_BLOCK) {
            selectionPill.addView(makeSelAction("Edit", () -> showEditTextPrompt(sketchView.getSelectedTextValue())));
            selectionPill.addView(makeSelAction("Color", () -> {
                colorStudioRecolorsSelection = true;
                togglePopover(stylePopover);
            }));
            selectionPill.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            selectionPill.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
        } else if (kind == SketchView.SelectionKind.STICKER) {
            selectionPill.addView(makeSelAction("0.75×", () -> sketchView.scaleSelectionWithUndo(0.75f)));
            selectionPill.addView(makeSelAction("1.25×", () -> sketchView.scaleSelectionWithUndo(1.25f)));
            selectionPill.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            selectionPill.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
        } else if (kind == SketchView.SelectionKind.LASSO) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(makeSelAction("0.75×", () -> sketchView.scaleSelectionWithUndo(0.75f)));
            row.addView(makeSelAction("1.25×", () -> sketchView.scaleSelectionWithUndo(1.25f)));
            row.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            row.addView(makeSelAction("Recolor", () -> {
                colorStudioRecolorsSelection = true;
                togglePopover(stylePopover);
            }));
            row.addView(makeSelAction("To Text", this::convertLassoToText));
            row.addView(makeSelAction("Sticker", this::saveLassoAsSticker));
            row.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
            hsv.addView(row);
            selectionPill.addView(hsv);
        }

        Rect screen = getScreenBounds();
        selectionPill.setVisibility(View.VISIBLE);
        selectionPill.measure(
                View.MeasureSpec.makeMeasureSpec(Math.max(1, screen.width() - dp(16)), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int pw = Math.min(selectionPill.getMeasuredWidth(), screen.width() - dp(16));
        int ph = selectionPill.getMeasuredHeight();
        int x = Math.round(screenBounds.centerX() - pw * 0.5f);
        int y = Math.round(screenBounds.top - ph - dp(12));
        if (y < safeInsets.top + dp(12)) y = Math.round(screenBounds.bottom + dp(12));
        x = clamp(x, safeInsets.left + dp(8), Math.max(safeInsets.left + dp(8), screen.width() - pw - safeInsets.right - dp(8)));
        y = clamp(y, safeInsets.top + dp(8), Math.max(safeInsets.top + dp(8), screen.height() - ph - safeInsets.bottom - dp(8)));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) selectionPill.getLayoutParams();
        lp.leftMargin = x;
        lp.topMargin = y;
        selectionPill.setLayoutParams(lp);
    }

    private TextView makeSelAction(String label, Runnable action) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        tv.setBackground(makeRoundedBg(palette.elevated, dp(999), palette.border, dp(1)));
        tv.setPadding(dp(9), dp(5), dp(9), dp(5));
        tv.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(4));
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeSelDanger(String label, Runnable action) {
        TextView tv = makeSelAction(label, action);
        tv.setTextColor(palette.dangerText);
        tv.setBackground(makeRoundedBg(palette.dangerBg, dp(999), 0, 0));
        return tv;
    }

    private void convertLassoToText() {
        List<HandwritingEngine.LineChunk> chunks = sketchView != null
                ? sketchView.buildSelectedInkChunks() : null;
        if (chunks == null || chunks.isEmpty()) {
            Toast.makeText(this, "No handwritten strokes in selection", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Converting selection…", Toast.LENGTH_SHORT).show();
        HandwritingEngine.recognizeLines(this, chunks, "", prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        handler.post(() -> Toast.makeText(OverlayService.this, statusMessage, Toast.LENGTH_SHORT).show());
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        handler.post(() -> {
                            if (sketchView != null) {
                                sketchView.replaceSelectedStrokesWithText(recognizedText);
                            }
                            Toast.makeText(OverlayService.this, "Converted in place", Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        handler.post(() -> Toast.makeText(OverlayService.this, message, Toast.LENGTH_LONG).show());
                    }
                });
    }

    private void saveLassoAsSticker() {
        if (sketchView == null) return;
        Bitmap cutout = sketchView.renderSelectionAsStickerBitmap();
        if (cutout == null) {
            Toast.makeText(this, "Selection is empty", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            try {
                StickerStore.StickerPack pack = StickerStore.getOrCreateDefaultCustomPack(getApplicationContext());
                StickerStore.StickerItemMeta saved = StickerStore.saveBitmapAsSticker(
                        getApplicationContext(), pack.id, "Cutout", cutout);
                handler.post(() -> Toast.makeText(OverlayService.this,
                        saved != null ? "Saved to " + pack.name : "Could not save sticker",
                        Toast.LENGTH_SHORT).show());
            } finally {
                if (!cutout.isRecycled()) cutout.recycle();
            }
        }).start();
    }

    private void togglePopover(LinearLayout target) {
        if (target == null) {
            return;
        }
        boolean show = (target.getVisibility() != View.VISIBLE);
        closePopovers();
        if (show) {
            if (target == stylePopover && colorStudio != null) {
                colorStudio.setColor(sketchView.getCurrentInkColor());
            }
            if (target == inkToTextPopover) {
                refreshPackStatusUi();
            }
            if (target == eraserPopover) {
                refreshEraserPopoverUi();
            }
            refreshEngineMenusUi();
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
        if (colorStudio != null && stylePopover != null && stylePopover.getVisibility() == View.VISIBLE) {
            hideSoftKeyboard(colorStudio.getHexInput());
        }
        if (penStudioPopover != null) penStudioPopover.setVisibility(View.GONE);
        if (penPopover != null) penPopover.setVisibility(View.GONE);
        if (hlPopover != null) hlPopover.setVisibility(View.GONE);
        if (inkToTextPopover != null) inkToTextPopover.setVisibility(View.GONE);
        if (eraserPopover != null) eraserPopover.setVisibility(View.GONE);
        if (shapesPopover != null) shapesPopover.setVisibility(View.GONE);
        if (boardsPopover != null) boardsPopover.setVisibility(View.GONE);
        if (stylePopover != null) stylePopover.setVisibility(View.GONE);
    }

    private boolean isAnyPopoverOpen() {
        return (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE)
                || (penPopover != null && penPopover.getVisibility() == View.VISIBLE)
                || (hlPopover != null && hlPopover.getVisibility() == View.VISIBLE)
                || (inkToTextPopover != null && inkToTextPopover.getVisibility() == View.VISIBLE)
                || (eraserPopover != null && eraserPopover.getVisibility() == View.VISIBLE)
                || (shapesPopover != null && shapesPopover.getVisibility() == View.VISIBLE)
                || (boardsPopover != null && boardsPopover.getVisibility() == View.VISIBLE)
                || (stylePopover != null && stylePopover.getVisibility() == View.VISIBLE);
    }

    private void applyDockPlacement() {
        if (dockContainer == null || dockPill == null
                || penStudioPopover == null
                || penPopover == null || hlPopover == null || inkToTextPopover == null
                || eraserPopover == null
                || shapesPopover == null || boardsPopover == null || stylePopover == null) {
            return;
        }

        dockContainer.removeAllViews();
        dockContainer.setOrientation(verticalDock ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        boolean dockFirst = verticalDock ? !dockAtPrimaryEdge : dockAtPrimaryEdge;
        if (dockFirst) {
            dockContainer.addView(dockPill);
            addPopoversToDock();
        } else {
            addPopoversToDock();
            dockContainer.addView(dockPill);
        }

        int gravity;
        if (verticalDock) {
            gravity = (dockAtPrimaryEdge ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL;
        } else {
            gravity = (dockAtPrimaryEdge ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                gravity
        );
        lp.leftMargin = safeInsets.left + dp(8);
        lp.rightMargin = safeInsets.right + dp(8);
        lp.topMargin = safeInsets.top + dp(10);
        lp.bottomMargin = safeInsets.bottom + dp(12);
        dockContainer.setLayoutParams(lp);

        if (zoomPill != null) {
            int zGrav = verticalDock
                    ? (Gravity.TOP | (dockAtPrimaryEdge ? Gravity.START : Gravity.END))
                    : ((dockAtPrimaryEdge ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END);
            FrameLayout.LayoutParams zlp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    zGrav
            );
            zlp.leftMargin = safeInsets.left + dp(14);
            zlp.rightMargin = safeInsets.right + dp(14);
            zlp.topMargin = safeInsets.top + dp(14);
            zlp.bottomMargin = safeInsets.bottom + dp(18);
            zoomPill.setLayoutParams(zlp);
        }
    }

    private void addPopoversToDock() {
        LinearLayout.LayoutParams pspLp = popoverLayoutParams();
        pspLp.width = Math.min(dp(344), getResources().getDisplayMetrics().widthPixels - dp(28));
        dockContainer.addView(penStudioPopover, pspLp);
        dockContainer.addView(penPopover, popoverLayoutParams());
        dockContainer.addView(hlPopover, popoverLayoutParams());
        dockContainer.addView(inkToTextPopover, popoverLayoutParams());
        dockContainer.addView(eraserPopover, popoverLayoutParams());
        dockContainer.addView(shapesPopover, popoverLayoutParams());
        dockContainer.addView(boardsPopover, popoverLayoutParams());
        dockContainer.addView(stylePopover, popoverLayoutParams());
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
                        dockContainer.setVisibility(View.GONE);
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

    private void handleExportAction(ScreenCaptureService.ExportAction action) {
        if (sketchView == null) {
            return;
        }
        closePopovers();
        dismissTextPrompt();
        dismissOcrBar();

        if (sketchView.isLiveMode()) {
            int[] loc = new int[2];
            sketchView.getLocationOnScreen(loc);
            Bitmap inkBitmap = sketchView.exportInkOnlyBitmap();
            if (inkBitmap == null) {
                Toast.makeText(this, "Failed to prepare sketch", Toast.LENGTH_SHORT).show();
                return;
            }

            final Runnable afterCapture = () -> {
                if (quickDrawSession || prefs.isQuickDrawNoBubble()) {
                    stopSelf();
                } else {
                    ensureBubbleAdded();
                }
            };

            // Reuse active Live Session Mode VirtualDisplay/ImageReader when available (zero prompt!)
            if (prefs.isLiveSessionMode() && ScreenCaptureService.hasActiveSession()) {
                hideOverlay(false);
                boolean ok = ScreenCaptureService.captureFromActiveSession(
                        inkBitmap, loc[0], loc[1], statusBarHeightPx, action, afterCapture::run);
                if (ok) {
                    return;
                }
            }

            ScreenCaptureService.prepareSession(
                    inkBitmap,
                    loc[0],
                    loc[1],
                    statusBarHeightPx,
                    action,
                    afterCapture::run
            );

            hideOverlay(false);

            Intent permIntent = new Intent(this, CapturePermissionActivity.class);
            permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(permIntent);
            return;
        }

        Bitmap exported = sketchView.exportToBitmap();
        hideOverlay(true);
        try {
            ScreenCaptureService.dispatchBitmap(
                    this,
                    exported,
                    action,
                    "Board PNG copied",
                    "Saved to Pictures/FloatSketch"
            );
        } finally {
            exported.recycle();
        }
    }

    private IconGlyphView makeGlyph(IconGlyphView.Glyph glyph, String desc, int sizeDp) {
        IconGlyphView v = new IconGlyphView(this, glyph, desc);
        v.setButtonSizeDp(sizeDp);
        v.setIdleIconColor(palette.dockIconIdle);
        v.setAccentColor(palette.dockActiveBg);
        v.setActiveIconColor(palette.dockActiveText);
        return v;
    }

    private IconGlyphView makeThemedIcon(IconGlyphView.Glyph glyph, String desc, int sizeDp) {
        IconGlyphView v = new IconGlyphView(this, glyph, desc);
        v.setButtonSizeDp(sizeDp);
        v.setIdleIconColor(palette.textPrimary);
        v.setAccentColor(palette.activePillBg);
        v.setActiveIconColor(palette.activePillText);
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

    private LinearLayout.LayoutParams dockItemParams(int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        if (gapDp > 0) {
            if (verticalDock) {
                lp.bottomMargin = dp(gapDp);
            } else {
                lp.setMarginEnd(dp(gapDp));
            }
        }
        return lp;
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
        if (verticalDock) {
            lp.setMarginStart(dp(8));
            lp.setMarginEnd(dp(8));
        } else {
            lp.topMargin = dp(8);
            lp.bottomMargin = dp(8);
        }
        return lp;
    }

    private View makeDockDivider() {
        View v = new View(this);
        v.setBackgroundColor(palette.dockBorder);
        LinearLayout.LayoutParams lp;
        if (verticalDock) {
            lp = new LinearLayout.LayoutParams(dp(19), Math.max(1, dp(1)));
            lp.topMargin = dp(2);
            lp.bottomMargin = dp(4);
        } else {
            lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(19));
            lp.setMarginStart(dp(2));
            lp.setMarginEnd(dp(4));
        }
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
            return windowManager.getMaximumWindowMetrics().getBounds();
        }
        DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    private Rect getLiveVisibleBounds() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
                Rect b = metrics.getBounds();
                android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                );
                return new Rect(
                        b.left + insets.left,
                        b.top + insets.top,
                        Math.max(b.left + insets.left + 1, b.right - insets.right),
                        Math.max(b.top + insets.top + 1, b.bottom - insets.bottom)
                );
            } catch (RuntimeException ignored) {
            }
        }
        DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
        return new Rect(0, dp(24), dm.widthPixels, Math.max(dp(120), dm.heightPixels - dp(24)));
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

    private final class StyleDotView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int inkColor = ThemePalette.CREAM;
        private int weightIdx = 1;

        StyleDotView(Context context) {
            super(context);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setColor(0x88E4C7AB);
            dotPaint.setStyle(Paint.Style.FILL);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(0x33E4C7AB);
            setClickable(true);
            setFocusable(true);
            setContentDescription("Color Studio, stroke weight, and stop menu");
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
