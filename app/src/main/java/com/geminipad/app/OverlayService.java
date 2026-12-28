package com.geminipad.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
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
 * Foreground specialUse service hosting a draggable floating pen bubble
 * and a full-screen note overlay with drawing tools, clipboard copy,
 * and direct sharing to Gemini.
 */
public class OverlayService extends Service {

    public static final String ACTION_START = "com.geminipad.app.action.START";
    public static final String ACTION_STOP = "com.geminipad.app.action.STOP";
    public static final String GEMINI_PACKAGE = "com.google.android.apps.bard";

    private static final String CHANNEL_ID = "geminipad_overlay_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final String SKETCHES_DIR = "sketches";
    private static final int MAX_CACHED_SKETCHES = 12;

    private static final int COLOR_BAR_BG = 0xFF1A1D26;
    private static final int COLOR_BAR_BORDER = 0xFF2B3142;
    private static final int COLOR_BTN_IDLE = 0xFF252A38;
    private static final int COLOR_BTN_ACTIVE = 0xFF4F6BFF;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF1F3F4;
    private static final int COLOR_TEXT_MUTED = 0xFFB0B7C5;
    private static final int COLOR_GEMINI_BG = 0xFF5A74FF;
    private static final int COLOR_HIDE_BG = 0xFF33394A;

    private static final int[] INK_COLORS = new int[] {
            0xFFF1F3F4, // White
            0xFF60A5FA, // Blue
            0xFFF87171, // Red
            0xFF34D399  // Green
    };

    private static volatile boolean running = false;

    private WindowManager windowManager;
    private BubbleView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private boolean bubbleAdded = false;

    private LinearLayout overlayRoot;
    private WindowManager.LayoutParams overlayParams;
    private boolean overlayAdded = false;

    private SketchView sketchView;
    private final Map<SketchView.Tool, TextView> toolButtons = new EnumMap<>(SketchView.Tool.class);
    private TextView gridButton;
    private TextView undoButton;
    private TextView redoButton;
    private View[] swatchViews;

    private ValueAnimator snapAnimator;
    private int touchSlop;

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
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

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

        ensureBubbleAdded();
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (bubbleView != null && bubbleParams != null && bubbleAdded) {
            Rect screen = getScreenBounds();
            int size = bubbleParams.width;
            int margin = dp(8);
            if (bubbleParams.x > (screen.width() - size) / 2) {
                bubbleParams.x = Math.max(margin, screen.width() - size - margin);
            } else {
                bubbleParams.x = margin;
            }
            bubbleParams.y = clamp(bubbleParams.y, dp(48), Math.max(dp(48), screen.height() - size - dp(48)));
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (IllegalArgumentException ignored) {
                // View may have been detached during rotation
            }
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (snapAnimator != null) {
            snapAnimator.cancel();
            snapAnimator = null;
        }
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
                "GeminiPad Floating Overlay",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Keeps the floating GeminiPad pen bubble active over other apps");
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

        Intent stopIntent = new Intent(this, OverlayService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("GeminiPad Overlay")
                .setContentText("Tap the floating pen bubble to sketch")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openPending)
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
            setupBubbleTouchListener(bubbleView);
        }
        if (bubbleParams == null) {
            int bubbleSize = dp(56);
            Rect screen = getScreenBounds();
            bubbleParams = new WindowManager.LayoutParams(
                    bubbleSize,
                    bubbleSize,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            bubbleParams.gravity = Gravity.TOP | Gravity.START;
            bubbleParams.x = Math.max(dp(8), screen.width() - bubbleSize - dp(8));
            bubbleParams.y = Math.max(dp(120), (screen.height() - bubbleSize) / 2);
        }

        if (!overlayAdded) {
            try {
                windowManager.addView(bubbleView, bubbleParams);
                bubbleAdded = true;
            } catch (RuntimeException e) {
                Toast.makeText(this, "Could not show floating bubble", Toast.LENGTH_SHORT).show();
                stopSelf();
            }
        }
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
                        initialX = bubbleParams.x;
                        initialY = bubbleParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        isDragging = false;
                        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                        return true;

                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!isDragging && Math.hypot(dx, dy) > touchSlop) {
                            isDragging = true;
                        }
                        if (isDragging) {
                            Rect screen = getScreenBounds();
                            int size = bubbleParams.width;
                            bubbleParams.x = clamp(Math.round(initialX + dx), 0, Math.max(0, screen.width() - size));
                            bubbleParams.y = clamp(Math.round(initialY + dy), dp(24), Math.max(dp(24), screen.height() - size - dp(24)));
                            try {
                                windowManager.updateViewLayout(bubbleView, bubbleParams);
                            } catch (IllegalArgumentException ignored) {
                            }
                        }
                        return true;
                    }

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                        if (!isDragging && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            openOverlay();
                        } else {
                            snapBubbleToEdge();
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    private void snapBubbleToEdge() {
        if (!bubbleAdded || bubbleView == null || bubbleParams == null) {
            return;
        }
        Rect screen = getScreenBounds();
        int size = bubbleParams.width;
        int margin = dp(8);
        int startX = bubbleParams.x;
        int midX = (screen.width() - size) / 2;
        int targetX = (startX > midX) ? Math.max(margin, screen.width() - size - margin) : margin;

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

    private void openOverlay() {
        if (overlayAdded) {
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission revoked", Toast.LENGTH_SHORT).show();
            stopSelf();
            return;
        }

        if (overlayRoot == null) {
            buildOverlayUi();
        }
        if (overlayParams == null) {
            overlayParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
            overlayRoot.requestFocus();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to open overlay", Toast.LENGTH_SHORT).show();
            ensureBubbleAdded();
        }
    }

    private void hideOverlay() {
        if (!overlayAdded) {
            return;
        }
        removeViewSafely(overlayRoot, true);
        overlayAdded = false;
        ensureBubbleAdded();
    }

    private void buildOverlayUi() {
        overlayRoot = new LinearLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    hideOverlay();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        overlayRoot.setOrientation(LinearLayout.VERTICAL);
        overlayRoot.setBackgroundColor(SketchView.BACKGROUND_COLOR);
        overlayRoot.setFocusable(true);
        overlayRoot.setFocusableInTouchMode(true);

        ViewCompat.setOnApplyWindowInsetsListener(overlayRoot, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        // Top toolbar
        overlayRoot.addView(buildTopToolbar(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        // Divider under top toolbar
        overlayRoot.addView(createDivider());

        // Drawing canvas
        sketchView = new SketchView(this);
        sketchView.setInkColor(INK_COLORS[0]);
        sketchView.setOnHistoryChangeListener(this::updateHistoryButtons);
        overlayRoot.addView(sketchView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        // Divider above bottom toolbar
        overlayRoot.addView(createDivider());

        // Bottom toolbar (4 ink colors + Copy + → Gemini)
        overlayRoot.addView(buildBottomToolbar(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        updateToolHighlights(SketchView.Tool.PEN);
        updateGridHighlight();
        updateSwatchSelection(0);
        updateHistoryButtons(sketchView.canUndo(), sketchView.canRedo());
    }

    private View buildTopToolbar() {
        HorizontalScrollView scrollView = new HorizontalScrollView(this);
        scrollView.setBackgroundColor(COLOR_BAR_BG);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setFillViewport(true);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));

        TextView penBtn = createToolbarButton("Pen");
        penBtn.setOnClickListener(v -> selectTool(SketchView.Tool.PEN));
        toolButtons.put(SketchView.Tool.PEN, penBtn);
        row.addView(penBtn);

        TextView arrowBtn = createToolbarButton("Arrow");
        arrowBtn.setOnClickListener(v -> selectTool(SketchView.Tool.ARROW));
        toolButtons.put(SketchView.Tool.ARROW, arrowBtn);
        row.addView(arrowBtn);

        TextView lineBtn = createToolbarButton("Line");
        lineBtn.setOnClickListener(v -> selectTool(SketchView.Tool.LINE));
        toolButtons.put(SketchView.Tool.LINE, lineBtn);
        row.addView(lineBtn);

        TextView eraserBtn = createToolbarButton("Eraser");
        eraserBtn.setOnClickListener(v -> selectTool(SketchView.Tool.ERASER));
        toolButtons.put(SketchView.Tool.ERASER, eraserBtn);
        row.addView(eraserBtn);

        row.addView(createVerticalSpacer());

        gridButton = createToolbarButton("Grid");
        gridButton.setOnClickListener(v -> {
            sketchView.setShowDotGrid(!sketchView.isShowDotGrid());
            updateGridHighlight();
        });
        row.addView(gridButton);

        undoButton = createToolbarButton("Undo");
        undoButton.setOnClickListener(v -> sketchView.undo());
        row.addView(undoButton);

        redoButton = createToolbarButton("Redo");
        redoButton.setOnClickListener(v -> sketchView.redo());
        row.addView(redoButton);

        TextView clearBtn = createToolbarButton("Clear");
        clearBtn.setOnClickListener(v -> sketchView.clearCanvas());
        row.addView(clearBtn);

        row.addView(createVerticalSpacer());

        TextView hideBtn = createToolbarButton("Hide");
        hideBtn.setTextColor(COLOR_TEXT_PRIMARY);
        hideBtn.setBackground(makeRoundedBg(COLOR_HIDE_BG, dp(10), COLOR_BAR_BORDER, dp(1)));
        hideBtn.setOnClickListener(v -> hideOverlay());
        row.addView(hideBtn);

        scrollView.addView(row);
        return scrollView;
    }

    private View buildBottomToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(COLOR_BAR_BG);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout swatchesRow = new LinearLayout(this);
        swatchesRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchesRow.setGravity(Gravity.CENTER_VERTICAL);

        swatchViews = new View[INK_COLORS.length];
        for (int i = 0; i < INK_COLORS.length; i++) {
            final int index = i;
            View swatch = new View(this);
            int size = dp(30);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(dp(10));
            swatch.setLayoutParams(lp);
            swatch.setOnClickListener(v -> {
                sketchView.setInkColor(INK_COLORS[index]);
                if (sketchView.getTool() == SketchView.Tool.ERASER) {
                    selectTool(SketchView.Tool.PEN);
                }
                updateSwatchSelection(index);
            });
            swatchViews[i] = swatch;
            swatchesRow.addView(swatch);
        }

        bar.addView(swatchesRow, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
        ));

        TextView copyBtn = createActionButton("Copy", COLOR_BTN_IDLE, COLOR_TEXT_PRIMARY, COLOR_BAR_BORDER);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        copyLp.setMarginEnd(dp(8));
        copyBtn.setLayoutParams(copyLp);
        copyBtn.setOnClickListener(v -> copySketchToClipboard());
        bar.addView(copyBtn);

        TextView geminiBtn = createActionButton("→ Gemini", COLOR_GEMINI_BG, 0xFFFFFFFF, 0);
        geminiBtn.setOnClickListener(v -> sendSketchToGemini());
        bar.addView(geminiBtn);

        return bar;
    }

    private void selectTool(SketchView.Tool tool) {
        sketchView.setTool(tool);
        updateToolHighlights(tool);
    }

    private void updateToolHighlights(SketchView.Tool selected) {
        for (Map.Entry<SketchView.Tool, TextView> entry : toolButtons.entrySet()) {
            boolean active = entry.getKey() == selected;
            TextView btn = entry.getValue();
            btn.setBackground(makeRoundedBg(
                    active ? COLOR_BTN_ACTIVE : COLOR_BTN_IDLE,
                    dp(10),
                    active ? 0xFF7B93FF : COLOR_BAR_BORDER,
                    dp(1)
            ));
            btn.setTextColor(active ? 0xFFFFFFFF : COLOR_TEXT_MUTED);
            btn.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void updateGridHighlight() {
        if (gridButton == null || sketchView == null) {
            return;
        }
        boolean active = sketchView.isShowDotGrid();
        gridButton.setBackground(makeRoundedBg(
                active ? 0xFF2B3C6B : COLOR_BTN_IDLE,
                dp(10),
                active ? 0xFF5A74FF : COLOR_BAR_BORDER,
                dp(1)
        ));
        gridButton.setTextColor(active ? 0xFFFFFFFF : COLOR_TEXT_MUTED);
    }

    private void updateHistoryButtons(boolean canUndo, boolean canRedo) {
        if (undoButton != null) {
            undoButton.setEnabled(canUndo);
            undoButton.setAlpha(canUndo ? 1f : 0.38f);
        }
        if (redoButton != null) {
            redoButton.setEnabled(canRedo);
            redoButton.setAlpha(canRedo ? 1f : 0.38f);
        }
    }

    private void updateSwatchSelection(int selectedIndex) {
        if (swatchViews == null) {
            return;
        }
        for (int i = 0; i < swatchViews.length; i++) {
            boolean selected = (i == selectedIndex);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(INK_COLORS[i]);
            if (selected) {
                circle.setStroke(dp(3), 0xFF5A74FF);
            } else {
                circle.setStroke(dp(1), 0x55FFFFFF);
            }
            swatchViews[i].setBackground(circle);
            swatchViews[i].setScaleX(selected ? 1.12f : 1.0f);
            swatchViews[i].setScaleY(selected ? 1.12f : 1.0f);
        }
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

        File outFile = new File(sketchesDir, "sketch_" + System.currentTimeMillis() + ".png");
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
        ClipData clip = ClipData.newUri(getContentResolver(), "GeminiPad Sketch", uri);
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "Sketch PNG copied to clipboard", Toast.LENGTH_SHORT).show();
    }

    private void sendSketchToGemini() {
        Uri uri = exportSketchToUri();
        if (uri == null) {
            Toast.makeText(this, "Failed to export sketch", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent geminiIntent = new Intent(Intent.ACTION_SEND);
        geminiIntent.setType("image/png");
        geminiIntent.putExtra(Intent.EXTRA_STREAM, uri);
        geminiIntent.setClipData(ClipData.newRawUri("GeminiPad Sketch", uri));
        geminiIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        geminiIntent.setPackage(GEMINI_PACKAGE);

        hideOverlay();

        if (geminiIntent.resolveActivity(getPackageManager()) != null) {
            try {
                startActivity(geminiIntent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall back to system share sheet
            }
        }

        Intent fallbackIntent = new Intent(Intent.ACTION_SEND);
        fallbackIntent.setType("image/png");
        fallbackIntent.putExtra(Intent.EXTRA_STREAM, uri);
        fallbackIntent.setClipData(ClipData.newRawUri("GeminiPad Sketch", uri));
        fallbackIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        Intent chooser = Intent.createChooser(fallbackIntent, "Send sketch to...");
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app available to receive PNG", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView createToolbarButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(COLOR_TEXT_MUTED);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(8), dp(11), dp(8));
        tv.setBackground(makeRoundedBg(COLOR_BTN_IDLE, dp(10), COLOR_BAR_BORDER, dp(1)));
        tv.setSingleLine(true);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.setMarginEnd(dp(6));
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView createActionButton(String label, int bgColor, int textColor, int borderColor) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(textColor);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(14), dp(9), dp(14), dp(9));
        tv.setBackground(makeRoundedBg(bgColor, dp(12), borderColor, borderColor == 0 ? 0 : dp(1)));
        tv.setSingleLine(true);
        return tv;
    }

    private View createDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(COLOR_BAR_BORDER);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1))
        ));
        return divider;
    }

    private View createVerticalSpacer() {
        View spacer = new View(this);
        spacer.setBackgroundColor(COLOR_BAR_BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(22));
        lp.setMarginStart(dp(2));
        lp.setMarginEnd(dp(8));
        spacer.setLayoutParams(lp);
        return spacer;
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
            // Already removed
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
     * Circular floating pen bubble drawn purely with Canvas.
     */
    private final class BubbleView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint penPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path penPath = new Path();
        private final Path tipPath = new Path();
        private int lastSize = -1;

        BubbleView(Context context) {
            super(context);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(0x88FFFFFF);
            borderPaint.setStrokeWidth(dp(1.5f));

            penPaint.setStyle(Paint.Style.STROKE);
            penPaint.setColor(0xFFFFFFFF);
            penPaint.setStrokeCap(Paint.Cap.ROUND);
            penPaint.setStrokeJoin(Paint.Join.ROUND);
            penPaint.setStrokeWidth(dp(2.3f));

            setContentDescription("Open GeminiPad sketch overlay");
        }

        private float dp(float value) {
            return TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    value,
                    getResources().getDisplayMetrics()
            );
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            int size = Math.min(w, h);
            if (size <= 0) {
                return;
            }

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float radius = size * 0.5f - dp(2.5f);

            if (size != lastSize) {
                lastSize = size;
                bgPaint.setShader(new LinearGradient(
                        0f, 0f, size, size,
                        0xFF4F6BFF, 0xFF7B5CFF,
                        Shader.TileMode.CLAMP
                ));
            }

            canvas.drawCircle(cx, cy, radius, bgPaint);
            canvas.drawCircle(cx, cy, radius, borderPaint);

            // Simple diagonal pen icon centered inside bubble
            float u = radius * 0.48f;
            penPath.reset();
            penPath.moveTo(cx - u * 0.45f, cy + u * 0.15f);
            penPath.lineTo(cx + u * 0.55f, cy - u * 0.85f);
            penPath.lineTo(cx + u * 0.90f, cy - u * 0.50f);
            penPath.lineTo(cx - u * 0.10f, cy + u * 0.50f);
            penPath.close();
            canvas.drawPath(penPath, penPaint);

            tipPath.reset();
            tipPath.moveTo(cx - u * 0.45f, cy + u * 0.15f);
            tipPath.lineTo(cx - u * 0.78f, cy + u * 0.82f);
            tipPath.lineTo(cx - u * 0.10f, cy + u * 0.50f);
            canvas.drawPath(tipPath, penPaint);

            // Subtle baseline ink stroke under pen nib
            canvas.drawLine(cx - u * 0.85f, cy + u * 0.92f, cx + u * 0.75f, cy + u * 0.92f, penPaint);
        }
    }
}
