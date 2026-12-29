package com.floatsketch.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import com.google.mlkit.vision.digitalink.recognition.Ink;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Unified editorial Canvas workspace powering the floating overlay, multi-page
 * notebooks, and PDF reader/annotator:
 * - Explicit touch state machine (TOUCH_IDLE / TOUCH_DRAW / TOUCH_PAN_ZOOM)
 * - Direct coordinate math + screen-space saveLayer first + historical points
 * - Zero-false-positive active stylus priority + API 33+ OS FLAG_CANCELED rollback
 * - 4 Pen engines: BALLPOINT, FOUNTAIN (velocity-sensitive), PENCIL, MONO_TECH
 * - 3 Highlighter engines: CHISEL, SOFT_ROUND, STRAIGHT_UNDERLINE
 * - Arbitrary ARGB color (driven by ColorStudioView), timed ink points for ML Kit
 * - JSON serialization for notebooks & per-page PDF annotations
 * - Optional underlay PDF page bitmap locked 1:1 to zoom/pan
 */
public class SketchView extends View {

    public enum Tool {
        PEN,
        INK_TO_TEXT,
        HIGHLIGHTER,
        ARROW,
        LINE,
        CIRCLE,
        BOX,
        TEXT,
        HAND,
        ERASER
    }

    public enum PenEngine {
        BALLPOINT("Ballpoint"),
        FOUNTAIN("Fountain"),
        PENCIL("Pencil"),
        MONO_TECH("Mono Tech");

        public final String label;

        PenEngine(String label) {
            this.label = label;
        }

        public static PenEngine fromName(String name) {
            if (name != null) {
                for (PenEngine e : values()) {
                    if (e.name().equalsIgnoreCase(name)) return e;
                }
            }
            return BALLPOINT;
        }
    }

    public enum HighlighterEngine {
        CHISEL("Chisel"),
        SOFT_ROUND("Round"),
        STRAIGHT_UNDERLINE("Underline");

        public final String label;

        HighlighterEngine(String label) {
            this.label = label;
        }

        public static HighlighterEngine fromName(String name) {
            if (name != null) {
                for (HighlighterEngine e : values()) {
                    if (e.name().equalsIgnoreCase(name)) return e;
                }
            }
            return CHISEL;
        }
    }

    public interface OnHistoryChangeListener {
        void onHistoryChanged(boolean canUndo, boolean canRedo);
    }

    public interface OnTransformChangeListener {
        void onTransformChanged(int zoomPercent, boolean isModified);
    }

    public interface OnTextPlaceRequestListener {
        void onRequestTextAt(float worldX, float worldY);
    }

    public interface OnContentChangedListener {
        void onContentChanged();
    }

    public interface OnInkBufferListener {
        void onInkBufferUpdated(boolean hasBuffer);
        void onInkBufferFlush(Ink ink, float width, float height);
    }

    public static final float MIN_ZOOM = 0.20f;
    public static final float MAX_ZOOM = 5.0f;
    private static final float AUTO_FIT_MAX_ZOOM = 2.5f;
    private static final float EXPORT_PADDING_DP = 48f;
    private static final int MAX_EXPORT_SIDE_PX = 2400;

    public static final int DEFAULT_HIGHLIGHTER_ALPHA = 95;
    public static final int PENCIL_ALPHA = 185;
    public static final float[] THICKNESS_VALUES = new float[] { 3f, 6f, 10f, 16f };
    public static final String[] THICKNESS_LABELS = new String[] { "XS", "S", "M", "L" };
    private static final float[] TEXT_SIZE_SP = new float[] { 16f, 22f, 30f, 40f };

    // Explicit touch state machine
    private static final int TOUCH_IDLE = 0;
    private static final int TOUCH_DRAW = 1;
    private static final int TOUCH_PAN_ZOOM = 2;

    private static final int MAX_UNDO_STEPS = 60;
    private static final long PINCH_CANCEL_WINDOW_MS = 120L;
    private static final float PINCH_CANCEL_DIST_DP = 12f;
    private static final long STYLUS_PRIORITY_COOLDOWN_MS = 500L;

    // Conservative Hold-to-Snap thresholds
    private static final long HOLD_SNAP_DELAY_MS = 550L;
    private static final float HOLD_MOVE_TOLERANCE_DP = 6f;
    private static final float HOLD_MIN_STROKE_DP = 80f;

    private static final class TimedPoint {
        final float x;
        final float y;
        final long t;

        TimedPoint(float x, float y, long t) {
            this.x = x;
            this.y = y;
            this.t = t;
        }
    }

    private static final class Stroke {
        final Tool tool;
        final PenEngine penEngine;
        final HighlighterEngine highlighterEngine;
        final int color;
        final float strokeWidth;
        final Path path;
        final List<TimedPoint> points;
        final float startX;
        final float startY;
        final float endX;
        final float endY;
        final boolean isDot;
        final String text;

        Stroke(Tool tool, PenEngine penEngine, HighlighterEngine highlighterEngine,
               int color, float strokeWidth, Path path, List<TimedPoint> points,
               float startX, float startY, float endX, float endY,
               boolean isDot, String text) {
            this.tool = tool;
            this.penEngine = (penEngine != null) ? penEngine : PenEngine.BALLPOINT;
            this.highlighterEngine = (highlighterEngine != null) ? highlighterEngine : HighlighterEngine.CHISEL;
            this.color = color;
            this.strokeWidth = strokeWidth;
            this.path = path;
            this.points = points;
            this.startX = startX;
            this.startY = startY;
            this.endX = endX;
            this.endY = endY;
            this.isDot = isDot;
            this.text = text;
        }
    }

    private final List<Stroke> strokes = new ArrayList<>();
    private final Deque<List<Stroke>> undoStack = new ArrayDeque<>();
    private final Deque<List<Stroke>> redoStack = new ArrayDeque<>();

    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eraserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint patternPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pageShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PorterDuffXfermode clearXfermode = new PorterDuffXfermode(PorterDuff.Mode.CLEAR);
    private final Path arrowHeadPath = new Path();
    private final RectF tempRect = new RectF();
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final ScaleGestureDetector scaleDetector;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private float zoomScale = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private ValueAnimator transformAnimator;

    // Optional PDF page underlay (in world coordinates [0..underlayW, 0..underlayH])
    private Bitmap underlayBitmap;
    private float underlayW = 0f;
    private float underlayH = 0f;
    private boolean pdfPageMode = false;
    private int pdfTintColor = 0;

    // Live Ink-to-Text recognition buffer (cleared once converted)
    private static final long INK_FLUSH_DELAY_MS = 1000L;
    private final List<Stroke> inkBufferStrokes = new ArrayList<>();
    private final Runnable inkFlushRunnable = this::flushInkBufferNow;

    private final float dotSpacing;
    private final float dotRadius;
    private final float minArrowLength;
    private final float boxCornerRadius;
    private final float exportPaddingPx;
    private final float pinchCancelDistPx;
    private final float holdMoveTolerancePx;
    private final float holdMinStrokePx;

    private BubblePrefs.BoardMode boardMode = BubblePrefs.BoardMode.LIVE;
    private BubblePrefs.BoardPattern boardPattern = BubblePrefs.BoardPattern.DOTS;
    private Tool currentTool = Tool.PEN;
    private PenEngine penEngine = PenEngine.BALLPOINT;
    private HighlighterEngine highlighterEngine = HighlighterEngine.CHISEL;
    private int currentInkColor = ThemePalette.ESPRESSO;
    private int thicknessIndex = 1;
    private boolean palmGuardEnabled = false;

    private OnHistoryChangeListener historyChangeListener;
    private OnTransformChangeListener transformChangeListener;
    private OnTextPlaceRequestListener textPlaceRequestListener;
    private OnContentChangedListener contentChangedListener;
    private OnInkBufferListener inkBufferListener;

    // Explicit touch state machine
    private int touchState = TOUCH_IDLE;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean stylusDown = false;
    private long lastStylusEventTimeMs = 0L;
    private long strokeDownTimeMs = 0L;
    private float downScreenX = 0f;
    private float downScreenY = 0f;
    private float prevFocusX = 0f;
    private float prevFocusY = 0f;

    // Active stroke data
    private Path activePath;
    private final List<TimedPoint> activePoints = new ArrayList<>();
    private final List<PointF> activeSamples = new ArrayList<>();
    private float activeScreenLength = 0f;
    private float lastSampleScreenX = 0f;
    private float lastSampleScreenY = 0f;
    private float holdAnchorScreenX = 0f;
    private float holdAnchorScreenY = 0f;
    private float startX;
    private float startY;
    private float lastX;
    private float lastY;
    private float currentX;
    private float currentY;
    private boolean activeMoved;

    // Hold-to-snap state
    private Tool snappedTool = null;
    private float snapStartX;
    private float snapStartY;
    private float snapEndX;
    private float snapEndY;
    private final Runnable holdSnapRunnable = this::attemptHoldToSnap;

    // Text label drag state
    private int draggingTextIndex = -1;
    private float textDragStartX;
    private float textDragStartY;
    private float textOrigX;
    private float textOrigY;
    private boolean textMoved = false;

    public SketchView(Context context) {
        super(context);

        dotSpacing = dp(28f);
        dotRadius = dp(1.5f);
        minArrowLength = dp(5f);
        boxCornerRadius = dp(4f);
        exportPaddingPx = dp(EXPORT_PADDING_DP);
        pinchCancelDistPx = dp(PINCH_CANCEL_DIST_DP);
        holdMoveTolerancePx = dp(HOLD_MOVE_TOLERANCE_DP);
        holdMinStrokePx = dp(HOLD_MIN_STROKE_DP);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        eraserPaint.setStyle(Paint.Style.STROKE);
        eraserPaint.setStrokeCap(Paint.Cap.ROUND);
        eraserPaint.setStrokeJoin(Paint.Join.ROUND);
        eraserPaint.setXfermode(clearXfermode);

        patternPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        pageShadowPaint.setColor(0x28342617);
        pageShadowPaint.setStyle(Paint.Style.FILL);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (touchState != TOUCH_PAN_ZOOM || isLiveMode()) {
                    return false;
                }
                cancelTransformAnimator();
                float factor = detector.getScaleFactor();
                float newScale = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
                float appliedFactor = newScale / zoomScale;
                float fx = detector.getFocusX();
                float fy = detector.getFocusY();

                panX = fx - (fx - panX) * appliedFactor;
                panY = fy - (fy - panY) * appliedFactor;
                zoomScale = newScale;
                notifyTransformChanged();
                invalidate();
                return true;
            }
        });

        setFocusable(true);
        setClickable(true);
        setBackgroundColor(Color.TRANSPARENT);
    }

    private float toWorldX(float sx) {
        return isLiveMode() ? sx : (sx - panX) / zoomScale;
    }

    private float toWorldY(float sy) {
        return isLiveMode() ? sy : (sy - panY) / zoomScale;
    }

    public boolean isLiveMode() {
        return !pdfPageMode && boardMode == BubblePrefs.BoardMode.LIVE;
    }

    public void setPdfPageMode(boolean enabled) {
        this.pdfPageMode = enabled;
        invalidate();
    }

    public void setUnderlayBitmap(Bitmap bmp, float pageWorldWidth, float pageWorldHeight) {
        this.underlayBitmap = bmp;
        this.underlayW = pageWorldWidth;
        this.underlayH = pageWorldHeight;
        this.pdfPageMode = (bmp != null);
        fitUnderlayToView();
        invalidate();
    }

    public void fitUnderlayToView() {
        if (!pdfPageMode || underlayW <= 0f || underlayH <= 0f) {
            return;
        }
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) {
            post(this::fitUnderlayToView);
            return;
        }
        float pad = dp(12f);
        float fit = Math.min((vw - pad * 2f) / underlayW, (vh - pad * 2f) / underlayH);
        zoomScale = clamp(fit, MIN_ZOOM, MAX_ZOOM);
        panX = (vw - underlayW * zoomScale) * 0.5f;
        panY = (vh - underlayH * zoomScale) * 0.5f;
        notifyTransformChanged();
        invalidate();
    }

    public void setOnHistoryChangeListener(OnHistoryChangeListener listener) {
        this.historyChangeListener = listener;
        notifyHistoryChanged();
    }

    public void setOnTransformChangeListener(OnTransformChangeListener listener) {
        this.transformChangeListener = listener;
        notifyTransformChanged();
    }

    public void setOnTextPlaceRequestListener(OnTextPlaceRequestListener listener) {
        this.textPlaceRequestListener = listener;
    }

    public void setOnContentChangedListener(OnContentChangedListener listener) {
        this.contentChangedListener = listener;
    }

    public void setOnInkBufferListener(OnInkBufferListener listener) {
        this.inkBufferListener = listener;
    }

    public void setPdfTintColor(int argbColor) {
        this.pdfTintColor = argbColor;
        invalidate();
    }

    public int getPdfTintColor() {
        return pdfTintColor;
    }

    public void setPalmGuardEnabled(boolean enabled) {
        this.palmGuardEnabled = enabled;
    }

    public void setBoardMode(BubblePrefs.BoardMode mode) {
        BubblePrefs.BoardMode safe = (mode != null) ? mode : BubblePrefs.BoardMode.LIVE;
        if (this.boardMode == safe) {
            return;
        }
        boolean wasLight = this.boardMode.isLight;
        this.boardMode = safe;

        // Keep ink readable when switching between light & dark boards
        if (safe.isLight && !wasLight && isVeryLightColor(currentInkColor)) {
            currentInkColor = ThemePalette.ESPRESSO;
        } else if (!safe.isLight && wasLight && isVeryDarkColor(currentInkColor)) {
            currentInkColor = ThemePalette.CREAM;
        }

        if (isLiveMode()) {
            resetLiveIdentityTransform();
        }
        notifyTransformChanged();
        invalidate();
    }

    public BubblePrefs.BoardMode getBoardMode() {
        return boardMode;
    }

    public void setBoardPattern(BubblePrefs.BoardPattern pattern) {
        BubblePrefs.BoardPattern safe = (pattern != null) ? pattern : BubblePrefs.BoardPattern.DOTS;
        if (this.boardPattern != safe) {
            this.boardPattern = safe;
            invalidate();
        }
    }

    public BubblePrefs.BoardPattern getBoardPattern() {
        return boardPattern;
    }

    public void setTool(Tool tool) {
        if (tool != null) {
            this.currentTool = tool;
        }
    }

    public Tool getTool() {
        return currentTool;
    }

    public void setPenEngine(PenEngine engine) {
        if (engine != null) {
            this.penEngine = engine;
        }
    }

    public PenEngine getPenEngine() {
        return penEngine;
    }

    public void setHighlighterEngine(HighlighterEngine engine) {
        if (engine != null) {
            this.highlighterEngine = engine;
        }
    }

    public HighlighterEngine getHighlighterEngine() {
        return highlighterEngine;
    }

    public void setInkColor(int argbColor) {
        this.currentInkColor = argbColor;
    }

    public int getCurrentInkColor() {
        return currentInkColor;
    }

    public void setThicknessIndex(int index) {
        if (index >= 0 && index < THICKNESS_VALUES.length) {
            this.thicknessIndex = index;
        }
    }

    public int getThicknessIndex() {
        return thicknessIndex;
    }

    public float getStrokeWidthPx() {
        return THICKNESS_VALUES[thicknessIndex];
    }

    public float getHighlighterWidthPx() {
        return Math.max(dp(14f), getStrokeWidthPx() * 2.8f);
    }

    public float getEraserWidthPx() {
        return Math.max(dp(20f), getStrokeWidthPx() * 4.2f);
    }

    public float getTextSizeWorldPx() {
        float spPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                TEXT_SIZE_SP[thicknessIndex],
                getResources().getDisplayMetrics()
        );
        return isLiveMode() ? spPx : (spPx / Math.max(0.25f, zoomScale));
    }

    public int getZoomPercent() {
        return isLiveMode() ? 100 : Math.round(zoomScale * 100f);
    }

    public void addTextLabel(String text, float worldX, float worldY) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        String trimmed = text.trim();
        float sizePx = getTextSizeWorldPx();
        pushUndoSnapshot();
        strokes.add(new Stroke(
                Tool.TEXT, penEngine, highlighterEngine,
                currentInkColor, sizePx, null, null,
                worldX, worldY, worldX, worldY, false, trimmed
        ));
        redoStack.clear();
        notifyHistoryChanged();
        notifyContentChanged();
        invalidate();
    }

    // ---- ML Kit Handwriting -> Text ----

    public boolean hasPenStrokes() {
        for (Stroke s : strokes) {
            if (s.tool == Tool.PEN && s.points != null && !s.points.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public Ink buildMlKitInk() {
        List<HandwritingEngine.StrokeSnapshot> snaps = new ArrayList<>();
        for (Stroke s : new ArrayList<>(strokes)) {
            if (s.tool != Tool.PEN || s.points == null || s.points.isEmpty()) continue;
            List<HandwritingEngine.InkPoint> pts = new ArrayList<>(s.points.size());
            for (TimedPoint tp : s.points) {
                pts.add(new HandwritingEngine.InkPoint(tp.x, tp.y, tp.t));
            }
            snaps.add(new HandwritingEngine.StrokeSnapshot(pts));
        }
        return HandwritingEngine.buildSafeInk(snaps);
    }

    public void replacePenStrokesWithText(String recognizedText) {
        runOnUi(() -> {
            if (recognizedText == null || recognizedText.trim().isEmpty()) {
                return;
            }
            float minX = Float.MAX_VALUE;
            float minY = Float.MAX_VALUE;
            float maxY = -Float.MAX_VALUE;
            boolean found = false;

            for (Stroke s : strokes) {
                if (s.tool == Tool.PEN && s.points != null && !s.points.isEmpty()) {
                    for (TimedPoint tp : s.points) {
                        if (!Float.isFinite(tp.x) || !Float.isFinite(tp.y)) continue;
                        if (tp.x < minX) minX = tp.x;
                        if (tp.y < minY) minY = tp.y;
                        if (tp.y > maxY) maxY = tp.y;
                        found = true;
                    }
                }
            }
            if (!found) {
                return;
            }

            pushUndoSnapshot();
            strokes.removeIf(s -> s.tool == Tool.PEN);
            float textSize = getTextSizeWorldPx();
            float baselineY = (minY + maxY) * 0.5f + textSize * 0.3f;
            strokes.add(new Stroke(
                    Tool.TEXT, penEngine, highlighterEngine,
                    currentInkColor, textSize, null, null,
                    minX, baselineY, minX, baselineY, false, recognizedText.trim()
            ));
            redoStack.clear();
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    public boolean hasInkBuffer() {
        return !inkBufferStrokes.isEmpty();
    }

    public void cancelPendingInkFlush() {
        handler.removeCallbacks(inkFlushRunnable);
    }

    public void clearInkBuffer() {
        runOnUi(() -> {
            handler.removeCallbacks(inkFlushRunnable);
            if (!inkBufferStrokes.isEmpty()) {
                inkBufferStrokes.clear();
                if (inkBufferListener != null) {
                    inkBufferListener.onInkBufferUpdated(false);
                }
                invalidate();
            }
        });
    }

    public void flushInkBufferNow() {
        runOnUi(() -> {
            handler.removeCallbacks(inkFlushRunnable);
            if (inkBufferStrokes.isEmpty() || inkBufferListener == null) {
                return;
            }
            List<HandwritingEngine.StrokeSnapshot> snaps = new ArrayList<>(inkBufferStrokes.size());
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (Stroke s : new ArrayList<>(inkBufferStrokes)) {
                if (s.points == null || s.points.isEmpty()) continue;
                List<HandwritingEngine.InkPoint> pts = new ArrayList<>(s.points.size());
                for (TimedPoint tp : s.points) {
                    if (!Float.isFinite(tp.x) || !Float.isFinite(tp.y)) continue;
                    pts.add(new HandwritingEngine.InkPoint(tp.x, tp.y, tp.t));
                    if (tp.x < minX) minX = tp.x;
                    if (tp.x > maxX) maxX = tp.x;
                    if (tp.y < minY) minY = tp.y;
                    if (tp.y > maxY) maxY = tp.y;
                }
                if (!pts.isEmpty()) {
                    snaps.add(new HandwritingEngine.StrokeSnapshot(pts));
                }
            }
            Ink safeInk = HandwritingEngine.buildSafeInk(snaps);
            if (safeInk == null) {
                clearInkBuffer();
                return;
            }
            float w = (minX < Float.MAX_VALUE && getWidth() > 0)
                    ? Math.max(1f, (maxX - minX) + dp(16f))
                    : 0f;
            float h = (minY < Float.MAX_VALUE && getHeight() > 0)
                    ? Math.max(1f, (maxY - minY) + dp(16f))
                    : 0f;
            inkBufferListener.onInkBufferFlush(safeInk, w, h);
        });
    }

    /**
     * Groups all PEN strokes on the page into vertically separated lines using immutable
     * snapshots so ML Kit preserves multi-line paragraphs cleanly without racing.
     */
    public List<HandwritingEngine.LineChunk> buildLineGroupedInkChunks() {
        List<HandwritingEngine.StrokeSnapshot> penSnaps = new ArrayList<>();
        List<float[]> boundsList = new ArrayList<>();
        List<Float> heights = new ArrayList<>();

        for (Stroke s : new ArrayList<>(strokes)) {
            if (s.tool != Tool.PEN || s.points == null || s.points.isEmpty()) continue;
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            List<HandwritingEngine.InkPoint> pts = new ArrayList<>(s.points.size());
            for (TimedPoint tp : s.points) {
                if (!Float.isFinite(tp.x) || !Float.isFinite(tp.y)) continue;
                pts.add(new HandwritingEngine.InkPoint(tp.x, tp.y, tp.t));
                if (tp.x < minX) minX = tp.x;
                if (tp.x > maxX) maxX = tp.x;
                if (tp.y < minY) minY = tp.y;
                if (tp.y > maxY) maxY = tp.y;
            }
            if (pts.isEmpty()) continue;
            penSnaps.add(new HandwritingEngine.StrokeSnapshot(pts));
            boundsList.add(new float[] { minX, minY, maxX, maxY });
            heights.add(Math.max(4f, maxY - minY));
        }

        List<HandwritingEngine.LineChunk> result = new ArrayList<>();
        if (penSnaps.isEmpty()) return result;

        List<Integer> order = new ArrayList<>(penSnaps.size());
        for (int i = 0; i < penSnaps.size(); i++) order.add(i);
        order.sort((a, b) -> {
            float cyA = (boundsList.get(a)[1] + boundsList.get(a)[3]) * 0.5f;
            float cyB = (boundsList.get(b)[1] + boundsList.get(b)[3]) * 0.5f;
            return Float.compare(cyA, cyB);
        });

        List<Float> sortedH = new ArrayList<>(heights);
        sortedH.sort(Float::compare);
        float medianH = sortedH.get(sortedH.size() / 2);
        float lineGapThreshold = Math.max(dp(18f), medianH * 1.15f);

        List<List<Integer>> lines = new ArrayList<>();
        List<Integer> currentLine = new ArrayList<>();
        float lineCenterSum = 0f;
        float lineBottom = -Float.MAX_VALUE;

        for (int idx : order) {
            float[] b = boundsList.get(idx);
            float cy = (b[1] + b[3]) * 0.5f;
            if (currentLine.isEmpty()) {
                currentLine.add(idx);
                lineCenterSum = cy;
                lineBottom = b[3];
            } else {
                float avgCy = lineCenterSum / currentLine.size();
                boolean overlapsVertically = (b[1] <= lineBottom + medianH * 0.25f);
                if (overlapsVertically || Math.abs(cy - avgCy) <= lineGapThreshold) {
                    currentLine.add(idx);
                    lineCenterSum += cy;
                    if (b[3] > lineBottom) lineBottom = b[3];
                } else {
                    lines.add(currentLine);
                    currentLine = new ArrayList<>();
                    currentLine.add(idx);
                    lineCenterSum = cy;
                    lineBottom = b[3];
                }
            }
        }
        if (!currentLine.isEmpty()) {
            lines.add(currentLine);
        }

        for (List<Integer> line : lines) {
            line.sort((a, b) -> Float.compare(boundsList.get(a)[0], boundsList.get(b)[0]));
            List<HandwritingEngine.StrokeSnapshot> lineSnaps = new ArrayList<>(line.size());
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (int idx : line) {
                lineSnaps.add(penSnaps.get(idx));
                float[] b = boundsList.get(idx);
                if (b[0] < minX) minX = b[0];
                if (b[1] < minY) minY = b[1];
                if (b[2] > maxX) maxX = b[2];
                if (b[3] > maxY) maxY = b[3];
            }
            Ink safeInk = HandwritingEngine.buildSafeInk(lineSnaps);
            if (safeInk != null) {
                float w = getWidth() > 0 ? Math.max(1f, (maxX - minX) + dp(16f)) : 0f;
                float h = getHeight() > 0 ? Math.max(1f, (maxY - minY) + dp(16f)) : 0f;
                result.add(new HandwritingEngine.LineChunk(safeInk, w, h));
            }
        }
        return result;
    }

    public void removeAllPenStrokes() {
        runOnUi(() -> {
            boolean removed = false;
            for (Stroke s : strokes) {
                if (s.tool == Tool.PEN) {
                    removed = true;
                    break;
                }
            }
            if (!removed) return;
            pushUndoSnapshot();
            strokes.removeIf(s -> s.tool == Tool.PEN);
            redoStack.clear();
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    private void runOnUi(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            handler.post(action);
        }
    }

    // ---- JSON Serialization (Notebooks & PDF Page Annotations) ----

    public JSONObject toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("boardMode", boardMode.name());
            root.put("boardPattern", boardPattern.name());
            JSONArray arr = new JSONArray();
            for (Stroke s : strokes) {
                JSONObject o = new JSONObject();
                o.put("tool", s.tool.name());
                o.put("penEngine", s.penEngine.name());
                o.put("highlighterEngine", s.highlighterEngine.name());
                o.put("color", s.color);
                o.put("width", s.strokeWidth);
                o.put("sx", s.startX);
                o.put("sy", s.startY);
                o.put("ex", s.endX);
                o.put("ey", s.endY);
                o.put("dot", s.isDot);
                if (s.text != null) {
                    o.put("text", s.text);
                }
                if (s.points != null && !s.points.isEmpty()) {
                    JSONArray pts = new JSONArray();
                    for (TimedPoint tp : s.points) {
                        JSONArray p = new JSONArray();
                        p.put(tp.x);
                        p.put(tp.y);
                        p.put(tp.t);
                        pts.put(p);
                    }
                    o.put("pts", pts);
                }
                arr.put(o);
            }
            root.put("strokes", arr);
        } catch (JSONException ignored) {
        }
        return root;
    }

    public void loadFromJson(JSONObject root) {
        clearInkBuffer();
        strokes.clear();
        undoStack.clear();
        redoStack.clear();
        if (root != null) {
            if (!pdfPageMode && root.has("boardMode")) {
                boardMode = BubblePrefs.BoardMode.fromName(root.optString("boardMode"));
            }
            if (root.has("boardPattern")) {
                boardPattern = BubblePrefs.BoardPattern.fromName(root.optString("boardPattern"));
            }
            JSONArray arr = root.optJSONArray("strokes");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    Tool tool = parseToolSafe(o.optString("tool"));
                    PenEngine pe = PenEngine.fromName(o.optString("penEngine"));
                    HighlighterEngine he = HighlighterEngine.fromName(o.optString("highlighterEngine"));
                    int color = o.optInt("color", ThemePalette.ESPRESSO);
                    float width = (float) o.optDouble("width", 6.0);
                    float sx = (float) o.optDouble("sx", 0.0);
                    float sy = (float) o.optDouble("sy", 0.0);
                    float ex = (float) o.optDouble("ex", 0.0);
                    float ey = (float) o.optDouble("ey", 0.0);
                    boolean isDot = o.optBoolean("dot", false);
                    String text = o.has("text") ? o.optString("text") : null;

                    List<TimedPoint> points = null;
                    Path path = null;
                    JSONArray pts = o.optJSONArray("pts");
                    if (pts != null && pts.length() > 0) {
                        points = new ArrayList<>(pts.length());
                        path = new Path();
                        for (int j = 0; j < pts.length(); j++) {
                            JSONArray p = pts.optJSONArray(j);
                            if (p == null || p.length() < 2) continue;
                            float px = (float) p.optDouble(0, 0.0);
                            float py = (float) p.optDouble(1, 0.0);
                            long pt = p.length() >= 3 ? p.optLong(2, 0L) : 0L;
                            points.add(new TimedPoint(px, py, pt));
                            if (j == 0) {
                                path.moveTo(px, py);
                            } else {
                                TimedPoint prev = points.get(points.size() - 2);
                                path.quadTo(prev.x, prev.y, (prev.x + px) * 0.5f, (prev.y + py) * 0.5f);
                            }
                        }
                        if (!points.isEmpty()) {
                            TimedPoint lastPt = points.get(points.size() - 1);
                            path.lineTo(lastPt.x, lastPt.y);
                        }
                    }
                    strokes.add(new Stroke(tool, pe, he, color, width, path, points,
                            sx, sy, ex, ey, isDot, text));
                }
            }
        }
        notifyHistoryChanged();
        invalidate();
    }

    private static Tool parseToolSafe(String name) {
        if (name != null) {
            for (Tool t : Tool.values()) {
                if (t.name().equalsIgnoreCase(name)) return t;
            }
        }
        return Tool.PEN;
    }

    public void renderAnnotationsOntoCanvas(Canvas canvas, float scaleX, float scaleY) {
        int layer = canvas.saveLayer(0f, 0f, canvas.getWidth(), canvas.getHeight(), null);
        canvas.save();
        canvas.scale(scaleX, scaleY);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        canvas.restore();
        canvas.restoreToCount(layer);
    }

    public void fitContentOrReset() {
        if (pdfPageMode && underlayW > 0f && underlayH > 0f) {
            fitUnderlayToView();
            return;
        }
        if (isLiveMode()) {
            resetLiveIdentityTransform();
            notifyTransformChanged();
            invalidate();
            return;
        }
        int vw = Math.max(1, getWidth());
        int vh = Math.max(1, getHeight());
        RectF bounds = computeContentBounds();

        float targetZoom = 1.0f;
        float targetPanX = 0f;
        float targetPanY = 0f;

        if (bounds != null) {
            float bw = Math.max(1f, bounds.width() + exportPaddingPx * 2f);
            float bh = Math.max(1f, bounds.height() + exportPaddingPx * 2f);
            targetZoom = clamp(Math.min(vw / bw, vh / bh), MIN_ZOOM, AUTO_FIT_MAX_ZOOM);
            targetPanX = vw * 0.5f - bounds.centerX() * targetZoom;
            targetPanY = vh * 0.5f - bounds.centerY() * targetZoom;
        }

        animateTransformTo(targetZoom, targetPanX, targetPanY);
    }

    public void zoomBy(float factor) {
        if (isLiveMode()) {
            return;
        }
        cancelTransformAnimator();
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float newScale = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
        float applied = newScale / zoomScale;
        panX = cx - (cx - panX) * applied;
        panY = cy - (cy - panY) * applied;
        zoomScale = newScale;
        notifyTransformChanged();
        invalidate();
    }

    private void animateTransformTo(float targetZoom, float targetPanX, float targetPanY) {
        cancelTransformAnimator();
        final float startZ = zoomScale;
        final float startX = panX;
        final float startY = panY;

        transformAnimator = ValueAnimator.ofFloat(0f, 1f);
        transformAnimator.setDuration(240);
        transformAnimator.setInterpolator(new DecelerateInterpolator());
        transformAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            zoomScale = startZ + (targetZoom - startZ) * t;
            panX = startX + (targetPanX - startX) * t;
            panY = startY + (targetPanY - startY) * t;
            notifyTransformChanged();
            invalidate();
        });
        transformAnimator.start();
    }

    private void cancelTransformAnimator() {
        if (transformAnimator != null) {
            transformAnimator.cancel();
            transformAnimator = null;
        }
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public boolean hasStrokes() {
        return !strokes.isEmpty();
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.push(new ArrayList<>(strokes));
        strokes.clear();
        strokes.addAll(undoStack.pop());
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(new ArrayList<>(strokes));
        strokes.clear();
        strokes.addAll(redoStack.pop());
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    public void clearCanvas() {
        clearInkBuffer();
        if (strokes.isEmpty()) return;
        pushUndoSnapshot();
        strokes.clear();
        redoStack.clear();
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(holdSnapRunnable);
        handler.removeCallbacks(inkFlushRunnable);
        cancelTransformAnimator();
        super.onDetachedFromWindow();
    }

    public Bitmap exportInkOnlyBitmap() {
        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) {
            viewW = getResources().getDisplayMetrics().widthPixels;
            viewH = getResources().getDisplayMetrics().heightPixels;
        }
        if (viewW <= 0 || viewH <= 0) return null;

        Bitmap bitmap = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);

        int layerId = canvas.saveLayer(0f, 0f, viewW, viewH, null);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        canvas.restoreToCount(layerId);
        return bitmap;
    }

    public Bitmap exportThumbnailBitmap(int targetW, int targetH) {
        Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(isLiveMode() ? BubblePrefs.BoardMode.WARM_PAPER.bgColor : boardMode.bgColor);

        RectF bounds = computeContentBounds();
        if (bounds != null) {
            float bw = Math.max(1f, bounds.width() + 40f);
            float bh = Math.max(1f, bounds.height() + 40f);
            float scale = Math.min(targetW / bw, targetH / bh);
            float ox = targetW * 0.5f - bounds.centerX() * scale;
            float oy = targetH * 0.5f - bounds.centerY() * scale;
            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);
            for (Stroke s : strokes) {
                drawStroke(canvas, s);
            }
            canvas.restore();
        }
        return bmp;
    }

    public Bitmap exportToBitmap() {
        RectF bounds = computeContentBounds();
        float worldL, worldT, worldR, worldB;

        if (bounds != null) {
            float worldPad = exportPaddingPx / Math.max(0.25f, isLiveMode() ? 1f : zoomScale);
            worldPad = clamp(worldPad, exportPaddingPx * 0.5f, exportPaddingPx * 2.0f);
            worldL = bounds.left - worldPad;
            worldT = bounds.top - worldPad;
            worldR = bounds.right + worldPad;
            worldB = bounds.bottom + worldPad;
        } else {
            float vw = Math.max(1, getWidth());
            float vh = Math.max(1, getHeight());
            worldL = toWorldX(0f);
            worldT = toWorldY(0f);
            worldR = toWorldX(vw);
            worldB = toWorldY(vh);
        }

        float rawW = Math.max(1f, worldR - worldL);
        float rawH = Math.max(1f, worldB - worldT);
        float maxSide = Math.max(rawW, rawH);
        float exportScale = (maxSide > MAX_EXPORT_SIDE_PX) ? (MAX_EXPORT_SIDE_PX / maxSide) : 1.0f;

        int outW = Math.max(1, Math.round(rawW * exportScale));
        int outH = Math.max(1, Math.round(rawH * exportScale));

        int bgColor = isLiveMode() ? resolveFallbackLiveBg() : boardMode.bgColor;
        Bitmap bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(bgColor);

        if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
            canvas.save();
            canvas.scale(exportScale, exportScale);
            canvas.translate(-worldL, -worldT);
            drawBoardPattern(canvas, worldL, worldT, worldR, worldB, boardMode.patternColor, exportScale);
            canvas.restore();
        }

        int layerId = canvas.saveLayer(0f, 0f, outW, outH, null);
        canvas.save();
        canvas.scale(exportScale, exportScale);
        canvas.translate(-worldL, -worldT);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        canvas.restore();
        canvas.restoreToCount(layerId);
        return bitmap;
    }

    public boolean exportToPngFile(File outputFile) {
        if (outputFile == null) return false;
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
        Bitmap bitmap = exportToBitmap();
        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
            return bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
        } catch (IOException e) {
            return false;
        } finally {
            bitmap.recycle();
        }
    }

    private RectF computeContentBounds() {
        RectF total = new RectF();
        boolean hasAny = false;

        for (Stroke stroke : strokes) {
            if (stroke.tool == Tool.ERASER) continue;
            float pad = stroke.strokeWidth * 0.5f + 4f;
            boolean valid = false;

            switch (stroke.tool) {
                case PEN:
                case HIGHLIGHTER:
                    if (stroke.isDot) {
                        tempRect.set(stroke.startX - pad, stroke.startY - pad,
                                stroke.startX + pad, stroke.startY + pad);
                        valid = true;
                    } else if (stroke.path != null) {
                        stroke.path.computeBounds(tempRect, true);
                        tempRect.inset(-pad, -pad);
                        valid = true;
                    }
                    break;
                case ARROW: {
                    float dist = (float) Math.hypot(stroke.endX - stroke.startX, stroke.endY - stroke.startY);
                    float arrowPad = Math.max(pad, computeArrowHeadLength(stroke.strokeWidth, dist));
                    tempRect.set(Math.min(stroke.startX, stroke.endX) - arrowPad,
                            Math.min(stroke.startY, stroke.endY) - arrowPad,
                            Math.max(stroke.startX, stroke.endX) + arrowPad,
                            Math.max(stroke.startY, stroke.endY) + arrowPad);
                    valid = true;
                    break;
                }
                case LINE:
                case CIRCLE:
                case BOX:
                    tempRect.set(Math.min(stroke.startX, stroke.endX) - pad,
                            Math.min(stroke.startY, stroke.endY) - pad,
                            Math.max(stroke.startX, stroke.endX) + pad,
                            Math.max(stroke.startY, stroke.endY) + pad);
                    valid = true;
                    break;
                case TEXT:
                    if (stroke.text != null && !stroke.text.isEmpty()) {
                        computeTextBounds(stroke, tempRect);
                        tempRect.inset(-6f, -6f);
                        valid = true;
                    }
                    break;
                case HAND:
                case ERASER:
                    break;
            }

            if (valid) {
                if (!hasAny) {
                    total.set(tempRect);
                    hasAny = true;
                } else {
                    total.union(tempRect);
                }
            }
        }
        return hasAny ? total : null;
    }

    private void computeTextBounds(Stroke stroke, RectF out) {
        textPaint.setTextSize(stroke.strokeWidth);
        textPaint.getFontMetrics(fontMetrics);
        float tw = textPaint.measureText(stroke.text);
        out.set(stroke.startX, stroke.startY + fontMetrics.ascent,
                stroke.startX + tw, stroke.startY + fontMetrics.descent);
    }

    private int resolveFallbackLiveBg() {
        double lumSum = 0.0;
        int count = 0;
        for (Stroke stroke : strokes) {
            if (stroke.tool == Tool.ERASER) continue;
            float r = Color.red(stroke.color) / 255f;
            float g = Color.green(stroke.color) / 255f;
            float b = Color.blue(stroke.color) / 255f;
            lumSum += (0.2126 * r + 0.7152 * g + 0.0722 * b);
            count++;
        }
        return (count == 0 || (lumSum / count) >= 0.45)
                ? BubblePrefs.BoardMode.MATTE_SLATE.bgColor
                : BubblePrefs.BoardMode.WARM_PAPER.bgColor;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) return;

        if (isLiveMode()) {
            zoomScale = 1.0f;
            panX = 0f;
            panY = 0f;
            int layer = canvas.saveLayer(0f, 0f, viewW, viewH, null);
            for (Stroke stroke : strokes) {
                drawStroke(canvas, stroke);
            }
            for (Stroke stroke : inkBufferStrokes) {
                drawStroke(canvas, stroke);
            }
            drawActiveStroke(canvas);
            canvas.restoreToCount(layer);
            return;
        }

        // 1. Full-bleed background fill
        canvas.drawColor(pdfPageMode ? 0xFFE8D5BE : boardMode.bgColor);

        // 2. Underlay PDF page or infinite tiled patterns
        if (pdfPageMode && underlayBitmap != null && !underlayBitmap.isRecycled()) {
            canvas.save();
            canvas.translate(panX, panY);
            canvas.scale(zoomScale, zoomScale);
            canvas.drawRect(4f, 6f, underlayW + 4f, underlayH + 6f, pageShadowPaint);
            tempRect.set(0f, 0f, underlayW, underlayH);
            canvas.drawBitmap(underlayBitmap, null, tempRect, bitmapPaint);
            if (pdfTintColor != 0) {
                fillPaint.setXfermode(null);
                fillPaint.setColor(pdfTintColor);
                canvas.drawRect(tempRect, fillPaint);
            }
            canvas.restore();
        } else if (boardPattern != BubblePrefs.BoardPattern.NONE) {
            float wL = toWorldX(0f);
            float wT = toWorldY(0f);
            float wR = toWorldX(viewW);
            float wB = toWorldY(viewH);

            canvas.save();
            canvas.translate(panX, panY);
            canvas.scale(zoomScale, zoomScale);
            drawBoardPattern(canvas, wL, wT, wR, wB, boardMode.patternColor, zoomScale);
            canvas.restore();
        }

        // 3. saveLayer in SCREEN coordinates FIRST, then translate/scale inside it
        int layer = canvas.saveLayer(0f, 0f, viewW, viewH, null);
        canvas.save();
        canvas.translate(panX, panY);
        canvas.scale(zoomScale, zoomScale);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        for (Stroke stroke : inkBufferStrokes) {
            drawStroke(canvas, stroke);
        }
        drawActiveStroke(canvas);
        canvas.restore();
        canvas.restoreToCount(layer);
    }

    private void drawBoardPattern(Canvas canvas, float left, float top, float right, float bottom,
                                  int color, float effectiveZoom) {
        patternPaint.setColor(color);
        float step = dotSpacing;
        if (effectiveZoom < 0.25f) {
            step *= 4f;
        } else if (effectiveZoom < 0.45f) {
            step *= 2f;
        }

        if (boardPattern == BubblePrefs.BoardPattern.DOTS) {
            patternPaint.setStyle(Paint.Style.FILL);
            float radius = dotRadius / Math.max(0.35f, Math.min(1.0f, effectiveZoom));
            float startY = (float) Math.floor(top / step) * step;
            float startX = (float) Math.floor(left / step) * step;
            for (float y = startY; y <= bottom + step; y += step) {
                for (float x = startX; x <= right + step; x += step) {
                    canvas.drawCircle(x, y, radius, patternPaint);
                }
            }
        } else if (boardPattern == BubblePrefs.BoardPattern.GRAPH) {
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(Math.max(1f, 1.2f / Math.max(0.25f, effectiveZoom)));
            float startX = (float) Math.floor(left / step) * step;
            float startY = (float) Math.floor(top / step) * step;
            for (float x = startX; x <= right + step; x += step) {
                canvas.drawLine(x, top, x, bottom, patternPaint);
            }
            for (float y = startY; y <= bottom + step; y += step) {
                canvas.drawLine(left, y, right, y, patternPaint);
            }
        } else if (boardPattern == BubblePrefs.BoardPattern.RULED) {
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(Math.max(1.2f, 1.4f / Math.max(0.25f, effectiveZoom)));
            float lineStep = step * 1.25f;
            float startY = (float) Math.floor(top / lineStep) * lineStep;
            for (float y = startY; y <= bottom + lineStep; y += lineStep) {
                canvas.drawLine(left, y, right, y, patternPaint);
            }
        } else if (boardPattern == BubblePrefs.BoardPattern.CORNELL) {
            // Classic Cornell study-notes layout: ruled notes area, left cue column, bottom summary band
            float vw = Math.max(dp(360f), getWidth());
            float vh = Math.max(dp(640f), getHeight());
            float cueX = vw * 0.27f;
            float summaryY = vh * 0.78f;
            float lineStep = step * 1.25f;

            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(Math.max(1.0f, 1.2f / Math.max(0.25f, effectiveZoom)));
            float startY = (float) Math.floor(top / lineStep) * lineStep;
            for (float y = startY; y <= bottom + lineStep; y += lineStep) {
                if (y < summaryY) {
                    canvas.drawLine(left, y, right, y, patternPaint);
                }
            }
            // Bold cue divider & summary rule in slightly stronger khaki-tinted stroke
            patternPaint.setColor(scaleColorAlpha(color, 1.9f));
            patternPaint.setStrokeWidth(Math.max(2f, 2.2f / Math.max(0.35f, effectiveZoom)));
            canvas.drawLine(cueX, top, cueX, summaryY, patternPaint);
            canvas.drawLine(left, summaryY, right, summaryY, patternPaint);
        }
    }

    private void drawStroke(Canvas canvas, Stroke stroke) {
        switch (stroke.tool) {
            case PEN:
            case INK_TO_TEXT:
                drawPenStroke(canvas, stroke.penEngine, stroke.color, stroke.strokeWidth,
                        stroke.path, stroke.points, stroke.startX, stroke.startY, stroke.isDot);
                break;

            case HIGHLIGHTER:
                drawHighlighterStroke(canvas, stroke.highlighterEngine, stroke.color,
                        stroke.strokeWidth, stroke.path, stroke.startX, stroke.startY,
                        stroke.endX, stroke.endY, stroke.isDot);
                break;

            case ERASER:
                if (stroke.isDot) {
                    fillPaint.setXfermode(clearXfermode);
                    canvas.drawCircle(stroke.startX, stroke.startY, stroke.strokeWidth * 0.5f, fillPaint);
                    fillPaint.setXfermode(null);
                } else if (stroke.path != null) {
                    eraserPaint.setStrokeWidth(stroke.strokeWidth);
                    canvas.drawPath(stroke.path, eraserPaint);
                }
                break;

            case LINE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(stroke.color);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                canvas.drawLine(stroke.startX, stroke.startY, stroke.endX, stroke.endY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, stroke.startX, stroke.startY, stroke.endX, stroke.endY,
                        stroke.color, stroke.strokeWidth);
                break;

            case CIRCLE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(stroke.color);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                tempRect.set(Math.min(stroke.startX, stroke.endX), Math.min(stroke.startY, stroke.endY),
                        Math.max(stroke.startX, stroke.endX), Math.max(stroke.startY, stroke.endY));
                canvas.drawOval(tempRect, drawPaint);
                break;

            case BOX:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(stroke.color);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                tempRect.set(Math.min(stroke.startX, stroke.endX), Math.min(stroke.startY, stroke.endY),
                        Math.max(stroke.startX, stroke.endX), Math.max(stroke.startY, stroke.endY));
                canvas.drawRoundRect(tempRect, boxCornerRadius, boxCornerRadius, drawPaint);
                break;

            case TEXT:
                if (stroke.text != null && !stroke.text.isEmpty()) {
                    textPaint.setColor(stroke.color);
                    textPaint.setTextSize(stroke.strokeWidth);
                    canvas.drawText(stroke.text, stroke.startX, stroke.startY, textPaint);
                }
                break;

            case HAND:
                break;
        }
    }

    private void drawPenStroke(Canvas canvas, PenEngine engine, int color, float width,
                               Path path, List<TimedPoint> points,
                               float sx, float sy, boolean isDot) {
        if (isDot) {
            fillPaint.setXfermode(null);
            fillPaint.setColor(engine == PenEngine.PENCIL ? scaleColorAlpha(color, PENCIL_ALPHA / 255f) : color);
            canvas.drawCircle(sx, sy, width * 0.5f, fillPaint);
            return;
        }

        if (engine == PenEngine.FOUNTAIN && points != null && points.size() >= 2) {
            drawPaint.setColor(color);
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            for (int i = 1; i < points.size(); i++) {
                TimedPoint p0 = points.get(i - 1);
                TimedPoint p1 = points.get(i);
                float dist = (float) Math.hypot(p1.x - p0.x, p1.y - p0.y);
                long dt = Math.max(4L, p1.t - p0.t);
                float velocity = dist / dt; // px/ms
                float factor = clamp(1.36f - velocity * 0.48f, 0.48f, 1.38f);
                // Slightly fuller on downward strokes for calligraphic nib character
                if (p1.y > p0.y) {
                    factor = Math.min(1.45f, factor * 1.12f);
                }
                drawPaint.setStrokeWidth(Math.max(1.2f, width * factor));
                canvas.drawLine(p0.x, p0.y, p1.x, p1.y, drawPaint);
            }
            return;
        }

        if (path == null) return;

        if (engine == PenEngine.PENCIL) {
            // Soft graphite grain: feathered outer pass + textured core
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            drawPaint.setColor(scaleColorAlpha(color, 0.24f));
            drawPaint.setStrokeWidth(width * 1.45f);
            canvas.drawPath(path, drawPaint);

            drawPaint.setColor(scaleColorAlpha(color, PENCIL_ALPHA / 255f));
            drawPaint.setStrokeWidth(width * 0.92f);
            canvas.drawPath(path, drawPaint);
            return;
        }

        if (engine == PenEngine.MONO_TECH) {
            // Crisp zero-taper constant-width technical pen
            drawPaint.setStrokeCap(Paint.Cap.BUTT);
            drawPaint.setStrokeJoin(Paint.Join.MITER);
            drawPaint.setColor(color);
            drawPaint.setStrokeWidth(width);
            canvas.drawPath(path, drawPaint);
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            return;
        }

        // BALLPOINT (default smooth uniform anti-aliased ink)
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        drawPaint.setColor(color);
        drawPaint.setStrokeWidth(width);
        canvas.drawPath(path, drawPaint);
    }

    private void drawHighlighterStroke(Canvas canvas, HighlighterEngine engine, int color, float width,
                                       Path path, float sx, float sy, float ex, float ey, boolean isDot) {
        int baseAlpha = Color.alpha(color);
        int effAlpha = (baseAlpha >= 245) ? DEFAULT_HIGHLIGHTER_ALPHA : Math.min(baseAlpha, 140);
        int markerColor = Color.argb(effAlpha, Color.red(color), Color.green(color), Color.blue(color));

        if (engine == HighlighterEngine.STRAIGHT_UNDERLINE) {
            drawPaint.setStrokeCap(Paint.Cap.SQUARE);
            drawPaint.setStrokeJoin(Paint.Join.MITER);
            drawPaint.setColor(markerColor);
            drawPaint.setStrokeWidth(width);
            canvas.drawLine(sx, sy, ex, ey, drawPaint);
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            return;
        }

        if (isDot) {
            fillPaint.setXfermode(null);
            fillPaint.setColor(markerColor);
            canvas.drawCircle(sx, sy, width * 0.5f, fillPaint);
            return;
        }

        if (path == null) return;
        drawPaint.setColor(markerColor);
        drawPaint.setStrokeWidth(width);
        if (engine == HighlighterEngine.CHISEL) {
            drawPaint.setStrokeCap(Paint.Cap.SQUARE);
            drawPaint.setStrokeJoin(Paint.Join.BEVEL);
        } else {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
        }
        canvas.drawPath(path, drawPaint);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    private void drawActiveStroke(Canvas canvas) {
        if (touchState != TOUCH_DRAW || activePointerId == MotionEvent.INVALID_POINTER_ID) return;
        int inkColor = currentInkColor;
        float width = getStrokeWidthPx();

        if (snappedTool == Tool.LINE) {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setColor(inkColor);
            drawPaint.setStrokeWidth(width);
            canvas.drawLine(snapStartX, snapStartY, snapEndX, snapEndY, drawPaint);
            return;
        }
        if (snappedTool == Tool.CIRCLE) {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setColor(inkColor);
            drawPaint.setStrokeWidth(width);
            tempRect.set(snapStartX, snapStartY, snapEndX, snapEndY);
            canvas.drawOval(tempRect, drawPaint);
            return;
        }

        switch (currentTool) {
            case PEN:
            case INK_TO_TEXT:
                drawPenStroke(canvas, penEngine, inkColor, width,
                        activePath, activePoints, startX, startY, !activeMoved);
                break;

            case HIGHLIGHTER: {
                float hw = getHighlighterWidthPx();
                if (highlighterEngine == HighlighterEngine.STRAIGHT_UNDERLINE) {
                    float[] snapped = snapOrthogonal(startX, startY, currentX, currentY);
                    drawHighlighterStroke(canvas, highlighterEngine, inkColor, hw,
                            null, startX, startY, snapped[0], snapped[1], false);
                } else {
                    drawHighlighterStroke(canvas, highlighterEngine, inkColor, hw,
                            activePath, startX, startY, currentX, currentY, !activeMoved);
                }
                break;
            }

            case ERASER: {
                float ew = getEraserWidthPx();
                if (activeMoved && activePath != null) {
                    eraserPaint.setStrokeWidth(ew);
                    canvas.drawPath(activePath, eraserPaint);
                } else {
                    fillPaint.setXfermode(clearXfermode);
                    canvas.drawCircle(startX, startY, ew * 0.5f, fillPaint);
                    fillPaint.setXfermode(null);
                }
                break;
            }

            case LINE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(inkColor);
                drawPaint.setStrokeWidth(width);
                canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, startX, startY, currentX, currentY, inkColor, width);
                break;

            case CIRCLE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(inkColor);
                drawPaint.setStrokeWidth(width);
                tempRect.set(Math.min(startX, currentX), Math.min(startY, currentY),
                        Math.max(startX, currentX), Math.max(startY, currentY));
                canvas.drawOval(tempRect, drawPaint);
                break;

            case BOX:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(inkColor);
                drawPaint.setStrokeWidth(width);
                tempRect.set(Math.min(startX, currentX), Math.min(startY, currentY),
                        Math.max(startX, currentX), Math.max(startY, currentY));
                canvas.drawRoundRect(tempRect, boxCornerRadius, boxCornerRadius, drawPaint);
                break;

            case TEXT:
            case HAND:
                break;
        }
    }

    private float[] snapOrthogonal(float sx, float sy, float ex, float ey) {
        if (Math.abs(ex - sx) >= Math.abs(ey - sy)) {
            return new float[] { ex, sy };
        }
        return new float[] { sx, ey };
    }

    private float computeArrowHeadLength(float strokeWidth, float distance) {
        return Math.min(Math.max(dp(14f), strokeWidth * 3.8f), Math.max(dp(14f), distance * 0.65f));
    }

    private void drawArrow(Canvas canvas, float sx, float sy, float ex, float ey,
                           int color, float strokeWidth) {
        float dx = ex - sx;
        float dy = ey - sy;
        float distance = (float) Math.hypot(dx, dy);

        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setColor(color);
        drawPaint.setStrokeWidth(strokeWidth);

        if (distance < minArrowLength) {
            canvas.drawLine(sx, sy, ex, ey, drawPaint);
            return;
        }

        double angle = Math.atan2(dy, dx);
        float headLength = Math.min(Math.max(dp(14f), strokeWidth * 3.8f), distance * 0.65f);
        double wingAngle = Math.toRadians(28.0);

        float x1 = ex - headLength * (float) Math.cos(angle - wingAngle);
        float y1 = ey - headLength * (float) Math.sin(angle - wingAngle);
        float x2 = ex - headLength * (float) Math.cos(angle + wingAngle);
        float y2 = ey - headLength * (float) Math.sin(angle + wingAngle);

        float shaftTrim = headLength * 0.60f;
        canvas.drawLine(sx, sy, ex - shaftTrim * (float) Math.cos(angle),
                ey - shaftTrim * (float) Math.sin(angle), drawPaint);

        arrowHeadPath.reset();
        arrowHeadPath.moveTo(ex, ey);
        arrowHeadPath.lineTo(x1, y1);
        arrowHeadPath.lineTo(x2, y2);
        arrowHeadPath.close();

        fillPaint.setXfermode(null);
        fillPaint.setColor(color);
        canvas.drawPath(arrowHeadPath, fillPaint);
    }

    private boolean isStylusPriorityBlockingFinger(int toolType) {
        if (!palmGuardEnabled || toolType != MotionEvent.TOOL_TYPE_FINGER) {
            return false;
        }
        return stylusDown
                || (lastStylusEventTimeMs > 0L
                && (SystemClock.uptimeMillis() - lastStylusEventTimeMs) <= STYLUS_PRIORITY_COOLDOWN_MS);
    }

    private boolean isOsCanceledFlagSet(MotionEvent event) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int actionIdx = event.getActionIndex();
        int actionToolType = event.getToolType(actionIdx);
        int pointerCount = event.getPointerCount();

        if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
            lastStylusEventTimeMs = SystemClock.uptimeMillis();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                stylusDown = true;
            }
        }

        if (touchState == TOUCH_PAN_ZOOM && !isLiveMode() && pointerCount >= 2) {
            scaleDetector.onTouchEvent(event);
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                cancelTransformAnimator();
                handler.removeCallbacks(holdSnapRunnable);
                if (currentTool == Tool.INK_TO_TEXT) {
                    handler.removeCallbacks(inkFlushRunnable);
                }
                snappedTool = null;
                draggingTextIndex = -1;
                textMoved = false;

                if (isStylusPriorityBlockingFinger(actionToolType)) {
                    touchState = TOUCH_IDLE;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    return true;
                }

                activePointerId = event.getPointerId(0);
                strokeDownTimeMs = SystemClock.uptimeMillis();
                downScreenX = event.getX(0);
                downScreenY = event.getY(0);

                if (currentTool == Tool.HAND && !isLiveMode()) {
                    touchState = TOUCH_PAN_ZOOM;
                    prevFocusX = downScreenX;
                    prevFocusY = downScreenY;
                    return true;
                }

                touchState = TOUCH_DRAW;
                startX = toWorldX(downScreenX);
                startY = toWorldY(downScreenY);
                lastX = startX;
                lastY = startY;
                currentX = startX;
                currentY = startY;
                activeMoved = false;

                if (currentTool == Tool.TEXT) {
                    int hit = findTextLabelAt(startX, startY);
                    if (hit >= 0) {
                        Stroke target = strokes.get(hit);
                        draggingTextIndex = hit;
                        textDragStartX = startX;
                        textDragStartY = startY;
                        textOrigX = target.startX;
                        textOrigY = target.startY;
                        pushUndoSnapshot();
                        redoStack.clear();
                    }
                    return true;
                }

                if (isFreehandTool(currentTool) && !isStraightHighlighter()) {
                    activePath = new Path();
                    activePath.moveTo(startX, startY);
                    activePoints.clear();
                    activePoints.add(new TimedPoint(startX, startY, event.getEventTime()));
                    activeSamples.clear();
                    activeSamples.add(new PointF(startX, startY));
                    activeScreenLength = 0f;
                    lastSampleScreenX = downScreenX;
                    lastSampleScreenY = downScreenY;
                    holdAnchorScreenX = downScreenX;
                    holdAnchorScreenY = downScreenY;
                    if (currentTool == Tool.PEN) {
                        handler.postDelayed(holdSnapRunnable, HOLD_SNAP_DELAY_MS);
                    }
                } else {
                    activePath = null;
                    activePoints.clear();
                }
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                handler.removeCallbacks(holdSnapRunnable);
                if (stylusDown && actionToolType == MotionEvent.TOOL_TYPE_FINGER) {
                    return true;
                }
                if (isLiveMode()) {
                    return true;
                }

                if (touchState == TOUCH_DRAW && pointerCount >= 2) {
                    long elapsed = SystemClock.uptimeMillis() - strokeDownTimeMs;
                    float movedDist = (float) Math.hypot(
                            event.getX(0) - downScreenX,
                            event.getY(0) - downScreenY
                    );
                    if (elapsed < PINCH_CANCEL_WINDOW_MS || movedDist < pinchCancelDistPx) {
                        cancelActiveStroke();
                    } else if (currentTool != Tool.TEXT) {
                        commitActiveStroke();
                    } else if (draggingTextIndex >= 0) {
                        if (!textMoved && !undoStack.isEmpty()) undoStack.pop();
                        draggingTextIndex = -1;
                        textMoved = false;
                    }
                }

                touchState = TOUCH_PAN_ZOOM;
                prevFocusX = (event.getX(0) + event.getX(1)) * 0.5f;
                prevFocusY = (event.getY(0) + event.getY(1)) * 0.5f;
                scaleDetector.onTouchEvent(event);
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (touchState == TOUCH_PAN_ZOOM) {
                    if (isLiveMode()) return true;
                    if (pointerCount >= 2) {
                        float fx = (event.getX(0) + event.getX(1)) * 0.5f;
                        float fy = (event.getY(0) + event.getY(1)) * 0.5f;
                        panX += (fx - prevFocusX);
                        panY += (fy - prevFocusY);
                        prevFocusX = fx;
                        prevFocusY = fy;
                        notifyTransformChanged();
                        invalidate();
                    } else if (currentTool == Tool.HAND) {
                        int idx = event.findPointerIndex(activePointerId);
                        if (idx >= 0) {
                            float sx = event.getX(idx);
                            float sy = event.getY(idx);
                            panX += (sx - prevFocusX);
                            panY += (sy - prevFocusY);
                            prevFocusX = sx;
                            prevFocusY = sy;
                            notifyTransformChanged();
                            invalidate();
                        }
                    }
                    return true;
                }

                if (touchState != TOUCH_DRAW) return true;

                int idx = event.findPointerIndex(activePointerId);
                if (idx < 0) return true;

                if (currentTool == Tool.TEXT) {
                    float sx = event.getX(idx);
                    float sy = event.getY(idx);
                    float wx = toWorldX(sx);
                    float wy = toWorldY(sy);
                    if (draggingTextIndex >= 0 && draggingTextIndex < strokes.size()) {
                        if (Math.hypot(sx - downScreenX, sy - downScreenY) > dp(4f)) {
                            textMoved = true;
                        }
                        Stroke orig = strokes.get(draggingTextIndex);
                        float nx = textOrigX + (wx - textDragStartX);
                        float ny = textOrigY + (wy - textDragStartY);
                        strokes.set(draggingTextIndex, new Stroke(
                                Tool.TEXT, orig.penEngine, orig.highlighterEngine,
                                orig.color, orig.strokeWidth, null, null,
                                nx, ny, nx, ny, false, orig.text
                        ));
                        invalidate();
                    }
                    return true;
                }

                if (snappedTool != null) return true;

                if (isFreehandTool(currentTool) && !isStraightHighlighter()) {
                    int historySize = event.getHistorySize();
                    for (int h = 0; h < historySize; h++) {
                        appendFreehandPoint(
                                event.getHistoricalX(idx, h),
                                event.getHistoricalY(idx, h),
                                event.getHistoricalEventTime(h)
                        );
                    }
                    appendFreehandPoint(event.getX(idx), event.getY(idx), event.getEventTime());
                } else {
                    float wx = toWorldX(event.getX(idx));
                    float wy = toWorldY(event.getY(idx));
                    if (Math.hypot(wx - startX, wy - startY) >= 2.0f) {
                        activeMoved = true;
                    }
                    currentX = wx;
                    currentY = wy;
                }

                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                handler.removeCallbacks(holdSnapRunnable);
                if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    stylusDown = false;
                    lastStylusEventTimeMs = SystemClock.uptimeMillis();
                }

                boolean osCanceled = isOsCanceledFlagSet(event);
                int liftedId = event.getPointerId(actionIdx);

                if (touchState == TOUCH_DRAW && liftedId == activePointerId) {
                    if (osCanceled) {
                        cancelActiveStroke();
                    } else {
                        currentX = toWorldX(event.getX(actionIdx));
                        currentY = toWorldY(event.getY(actionIdx));
                        commitActiveStroke();
                    }
                    touchState = TOUCH_IDLE;
                    return true;
                }

                if (touchState == TOUCH_PAN_ZOOM && pointerCount >= 3) {
                    int a = (actionIdx == 0) ? 1 : 0;
                    int b = (actionIdx <= 1) ? 2 : 1;
                    prevFocusX = (event.getX(a) + event.getX(b)) * 0.5f;
                    prevFocusY = (event.getY(a) + event.getY(b)) * 0.5f;
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                handler.removeCallbacks(holdSnapRunnable);
                if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    stylusDown = false;
                    lastStylusEventTimeMs = SystemClock.uptimeMillis();
                }

                if (touchState == TOUCH_DRAW) {
                    if (currentTool == Tool.TEXT) {
                        if (draggingTextIndex >= 0) {
                            if (!textMoved && !undoStack.isEmpty()) undoStack.pop();
                            else if (textMoved) notifyHistoryChanged();
                            draggingTextIndex = -1;
                            textMoved = false;
                        } else if (activePointerId != MotionEvent.INVALID_POINTER_ID
                                && textPlaceRequestListener != null) {
                            textPlaceRequestListener.onRequestTextAt(startX, startY);
                        }
                    } else {
                        int idx = event.findPointerIndex(activePointerId);
                        if (idx >= 0) {
                            currentX = toWorldX(event.getX(idx));
                            currentY = toWorldY(event.getY(idx));
                        }
                        commitActiveStroke();
                    }
                }

                touchState = TOUCH_IDLE;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                stylusDown = false;
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(holdSnapRunnable);
                if (draggingTextIndex >= 0) {
                    if (!undoStack.isEmpty()) {
                        strokes.clear();
                        strokes.addAll(undoStack.pop());
                    }
                    draggingTextIndex = -1;
                    textMoved = false;
                }
                cancelActiveStroke();
                touchState = TOUCH_IDLE;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                stylusDown = false;
                return true;
            }

            default:
                return super.onTouchEvent(event);
        }
    }

    private void appendFreehandPoint(float sx, float sy, long eventTime) {
        float wx = toWorldX(sx);
        float wy = toWorldY(sy);
        float segScreenDist = (float) Math.hypot(sx - lastSampleScreenX, sy - lastSampleScreenY);

        if (segScreenDist >= 1.2f && activePath != null) {
            float midX = (lastX + wx) * 0.5f;
            float midY = (lastY + wy) * 0.5f;
            activePath.quadTo(lastX, lastY, midX, midY);
            lastX = wx;
            lastY = wy;
            activeMoved = true;
            activeScreenLength += segScreenDist;
            lastSampleScreenX = sx;
            lastSampleScreenY = sy;
            activeSamples.add(new PointF(wx, wy));
            activePoints.add(new TimedPoint(wx, wy, eventTime));
        }

        currentX = wx;
        currentY = wy;

        if (currentTool == Tool.PEN && snappedTool == null) {
            float holdDrift = (float) Math.hypot(sx - holdAnchorScreenX, sy - holdAnchorScreenY);
            if (holdDrift > holdMoveTolerancePx) {
                holdAnchorScreenX = sx;
                holdAnchorScreenY = sy;
                handler.removeCallbacks(holdSnapRunnable);
                handler.postDelayed(holdSnapRunnable, HOLD_SNAP_DELAY_MS);
            }
        }
    }

    private void attemptHoldToSnap() {
        if (touchState != TOUCH_DRAW || currentTool != Tool.PEN
                || activePointerId == MotionEvent.INVALID_POINTER_ID
                || snappedTool != null || activeScreenLength < holdMinStrokePx
                || activeSamples.size() < 6) {
            return;
        }

        PointF first = activeSamples.get(0);
        PointF last = activeSamples.get(activeSamples.size() - 1);
        float dx = last.x - first.x;
        float dy = last.y - first.y;
        float chordLen = (float) Math.hypot(dx, dy);

        float lineTolWorld = Math.max(dp(12f) / Math.max(0.25f, zoomScale), chordLen * 0.10f);
        if (chordLen > (dp(50f) / Math.max(0.25f, zoomScale))) {
            float maxPerp = 0f;
            for (PointF p : activeSamples) {
                float perp = Math.abs(dy * p.x - dx * p.y + last.x * first.y - last.y * first.x) / chordLen;
                if (perp > maxPerp) maxPerp = perp;
            }
            if (maxPerp <= lineTolWorld) {
                snappedTool = Tool.LINE;
                snapStartX = first.x;
                snapStartY = first.y;
                snapEndX = last.x;
                snapEndY = last.y;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
                return;
            }
        }

        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (PointF p : activeSamples) {
            if (p.x < minX) minX = p.x;
            if (p.x > maxX) maxX = p.x;
            if (p.y < minY) minY = p.y;
            if (p.y > maxY) maxY = p.y;
        }
        float bw = maxX - minX;
        float bh = maxY - minY;
        float maxDim = Math.max(bw, bh);
        if (bw > 10f && bh > 10f && chordLen <= maxDim * 0.35f) {
            float cx = (minX + maxX) * 0.5f;
            float cy = (minY + maxY) * 0.5f;
            float rx = bw * 0.5f;
            float ry = bh * 0.5f;
            double errSum = 0.0;
            for (PointF p : activeSamples) {
                double nx = (p.x - cx) / rx;
                double ny = (p.y - cy) / ry;
                errSum += Math.abs(Math.sqrt(nx * nx + ny * ny) - 1.0);
            }
            if ((errSum / activeSamples.size()) <= 0.24) {
                snappedTool = Tool.CIRCLE;
                snapStartX = minX;
                snapStartY = minY;
                snapEndX = maxX;
                snapEndY = maxY;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
            }
        }
    }

    private int findTextLabelAt(float wx, float wy) {
        for (int i = strokes.size() - 1; i >= 0; i--) {
            Stroke s = strokes.get(i);
            if (s.tool != Tool.TEXT || s.text == null) continue;
            computeTextBounds(s, tempRect);
            float pad = dp(12f) / Math.max(0.25f, zoomScale);
            tempRect.inset(-pad, -pad);
            if (tempRect.contains(wx, wy)) return i;
        }
        return -1;
    }

    private void cancelActiveStroke() {
        handler.removeCallbacks(holdSnapRunnable);
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        activePath = null;
        activePoints.clear();
        activeSamples.clear();
        activeMoved = false;
        snappedTool = null;
        invalidate();
    }

    private void commitActiveStroke() {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) return;
        handler.removeCallbacks(holdSnapRunnable);

        Stroke newStroke = null;
        int inkColor = currentInkColor;

        if (snappedTool == Tool.LINE || snappedTool == Tool.CIRCLE) {
            newStroke = new Stroke(snappedTool, penEngine, highlighterEngine,
                    inkColor, getStrokeWidthPx(), null, null,
                    snapStartX, snapStartY, snapEndX, snapEndY, false, null);
        } else if (isStraightHighlighter() && activeMoved) {
            float[] snapped = snapOrthogonal(startX, startY, currentX, currentY);
            newStroke = new Stroke(Tool.HIGHLIGHTER, penEngine, highlighterEngine,
                    inkColor, getHighlighterWidthPx(), null, null,
                    startX, startY, snapped[0], snapped[1], false, null);
        } else if (isFreehandTool(currentTool)) {
            float width;
            int color;
            if (currentTool == Tool.ERASER) {
                width = getEraserWidthPx();
                color = 0;
            } else if (currentTool == Tool.HIGHLIGHTER) {
                width = getHighlighterWidthPx();
                color = inkColor;
            } else {
                width = getStrokeWidthPx();
                color = inkColor;
            }
            if (!activeMoved || activePath == null) {
                newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                        color, width, null,
                        new ArrayList<>(activePoints), startX, startY, startX, startY, true, null);
            } else {
                activePath.lineTo(currentX, currentY);
                newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                        color, width, activePath,
                        new ArrayList<>(activePoints), 0f, 0f, 0f, 0f, false, null);
            }
        } else if (activeMoved && currentTool != Tool.TEXT && currentTool != Tool.HAND) {
            newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                    inkColor, getStrokeWidthPx(), null, null,
                    startX, startY, currentX, currentY, false, null);
        }

        activePointerId = MotionEvent.INVALID_POINTER_ID;
        activePath = null;
        activePoints.clear();
        activeSamples.clear();
        activeMoved = false;
        snappedTool = null;

        if (newStroke != null) {
            if (newStroke.tool == Tool.INK_TO_TEXT) {
                inkBufferStrokes.add(newStroke);
                if (inkBufferListener != null) {
                    inkBufferListener.onInkBufferUpdated(true);
                }
                handler.removeCallbacks(inkFlushRunnable);
                handler.postDelayed(inkFlushRunnable, INK_FLUSH_DELAY_MS);
            } else {
                pushUndoSnapshot();
                strokes.add(newStroke);
                redoStack.clear();
                notifyHistoryChanged();
                notifyContentChanged();
            }
        }
        invalidate();
    }

    private boolean isStraightHighlighter() {
        return currentTool == Tool.HIGHLIGHTER && highlighterEngine == HighlighterEngine.STRAIGHT_UNDERLINE;
    }

    private void resetLiveIdentityTransform() {
        cancelTransformAnimator();
        zoomScale = 1.0f;
        panX = 0f;
        panY = 0f;
    }

    private void notifyTransformChanged() {
        if (transformChangeListener != null) {
            boolean modified = !isLiveMode() && (
                    Math.abs(zoomScale - 1.0f) > 0.01f
                            || Math.abs(panX) > 6f
                            || Math.abs(panY) > 6f
            );
            transformChangeListener.onTransformChanged(getZoomPercent(), modified);
        }
    }

    private static boolean isFreehandTool(Tool tool) {
        return tool == Tool.PEN || tool == Tool.INK_TO_TEXT || tool == Tool.HIGHLIGHTER || tool == Tool.ERASER;
    }

    private static boolean isVeryLightColor(int color) {
        return (0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color)) > 200;
    }

    private static boolean isVeryDarkColor(int color) {
        return (0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color)) < 65;
    }

    private static int scaleColorAlpha(int color, float scale) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * scale)));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    private void pushUndoSnapshot() {
        undoStack.push(new ArrayList<>(strokes));
        while (undoStack.size() > MAX_UNDO_STEPS) {
            undoStack.removeLast();
        }
    }

    private void notifyHistoryChanged() {
        if (historyChangeListener != null) {
            historyChangeListener.onHistoryChanged(!undoStack.isEmpty(), !redoStack.isEmpty());
        }
    }

    private void notifyContentChanged() {
        if (contentChangedListener != null) {
            contentChangedListener.onContentChanged();
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }
}
