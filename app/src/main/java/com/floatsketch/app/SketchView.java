package com.floatsketch.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfDocument;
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
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Unified editorial Canvas workspace for FloatSketch v5.0.3:
 * - True calligraphic variable-width Fountain Pen ribbon engine (velocity + 38° nib angle, low-pass filtered)
 * - Movable, resizable, editable TextBlocks (placed directly at A✎ bounding box, double-tap edit, corner resize)
 * - Resizable Area & Stroke Eraser (8–90dp) with live circular footprint outline
 * - Lasso Select tool (animated dashed loop, move, corner-resize, pinch-scale, duplicate, recolor, To Text, Save as Sticker, Delete)
 * - Live Animated GIF / Sticker items (AnimatedImageDrawable on API 28+, static fallback on API 26–27)
 * - Preserves explicit touch state machine, active stylus priority, API 33+ FLAG_CANCELED rollback,
 *   direct coordinate math, screen-space saveLayer first, Cornell layout, and zero-crash ML Kit snapshots.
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
        LASSO,
        HAND,
        ERASER
    }

    public enum PenEngine {
        BALLPOINT("Ballpoint"),
        FOUNTAIN("Fountain"),
        PENCIL("Pencil"),
        BRUSH("Brush"),
        FINELINER("Fineliner"),
        DASHED("Dashed");

        public final String label;

        PenEngine(String label) {
            this.label = label;
        }

        public static PenEngine fromName(String name) {
            if (name != null) {
                if ("MONO_TECH".equalsIgnoreCase(name)) return FINELINER;
                for (PenEngine e : values()) {
                    if (e.name().equalsIgnoreCase(name)) return e;
                }
            }
            return BALLPOINT;
        }
    }

    public enum LineStyle {
        SOLID("Solid"),
        LONG_DASH("Long Dash"),
        SHORT_DASH("Short Dash"),
        DOTTED("Dotted");

        public final String label;

        LineStyle(String label) {
            this.label = label;
        }

        public static LineStyle fromName(String name) {
            if (name != null) {
                for (LineStyle ls : values()) {
                    if (ls.name().equalsIgnoreCase(name)) return ls;
                }
            }
            return SOLID;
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

    public enum EraserMode {
        AREA("Area"),
        STROKE("Stroke");

        public final String label;

        EraserMode(String label) {
            this.label = label;
        }

        public static EraserMode fromName(String name) {
            if (name != null) {
                for (EraserMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return AREA;
        }
    }

    public enum SelectionKind {
        NONE,
        TEXT_BLOCK,
        STICKER,
        LASSO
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

    public interface OnTextEditRequestListener {
        void onRequestEditText(String currentText);
    }

    public interface OnContentChangedListener {
        void onContentChanged();
    }

    public interface OnInkBufferListener {
        void onInkBufferUpdated(boolean hasBuffer);
        void onInkBufferFlush(Ink ink, float width, float height);
    }

    public interface OnSelectionListener {
        void onSelectionChanged(SelectionKind kind, RectF screenBounds);
    }

    public interface OnWristRestHeightChangeListener {
        void onWristRestHeightChanged(int heightDp);
    }

    public interface OnWristRestCloseListener {
        void onWristRestClosed();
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

    // Fountain pen calligraphic angle (~40°)
    private static final double NIB_ANGLE_RAD = Math.toRadians(40.0);

    // Explicit touch state machine
    private static final int TOUCH_IDLE = 0;
    private static final int TOUCH_DRAW = 1;
    private static final int TOUCH_PAN_ZOOM = 2;
    private static final int TOUCH_SEL_MOVE = 3;
    private static final int TOUCH_SEL_SCALE = 4;
    private static final int TOUCH_SEL_ROTATE = 5;
    private static final int TOUCH_LASSO_DRAW = 6;
    private static final int TOUCH_STROKE_ERASE = 7;
    private static final int TOUCH_WRIST_RESIZE = 8;

    private static final int MAX_UNDO_STEPS = 60;
    private static final long PINCH_CANCEL_WINDOW_MS = 120L;
    private static final float PINCH_CANCEL_DIST_DP = 12f;
    private static final long STYLUS_PRIORITY_COOLDOWN_MS = 500L;
    private static final long INK_FLUSH_DELAY_MS = 1000L;
    private static final long HOLD_SNAP_DELAY_MS = 550L;
    private static final float HOLD_MOVE_TOLERANCE_DP = 6f;
    private static final float HOLD_MIN_STROKE_DP = 80f;
    private static final long DOUBLE_TAP_MS = 320L;

    private static final class TimedPoint {
        final float x;
        final float y;
        final long t;
        final float w; // smoothed stroke width (used by FOUNTAIN / BRUSH pen)

        TimedPoint(float x, float y, long t, float w) {
            this.x = x;
            this.y = y;
            this.t = t;
            this.w = w;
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
        final String fontStyleId;
        final boolean bold;
        final boolean italic;
        LineStyle lineStyle = LineStyle.SOLID;

        Stroke(Tool tool, PenEngine penEngine, HighlighterEngine highlighterEngine,
               int color, float strokeWidth, Path path, List<TimedPoint> points,
               float startX, float startY, float endX, float endY,
               boolean isDot, String text) {
            this(tool, penEngine, highlighterEngine, color, strokeWidth, path, points,
                    startX, startY, endX, endY, isDot, text,
                    FontRegistry.FontStyle.EDITORIAL_SERIF.id, false, false);
        }

        Stroke(Tool tool, PenEngine penEngine, HighlighterEngine highlighterEngine,
               int color, float strokeWidth, Path path, List<TimedPoint> points,
               float startX, float startY, float endX, float endY,
               boolean isDot, String text, String fontStyleId, boolean bold, boolean italic) {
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
            this.fontStyleId = (fontStyleId != null && !fontStyleId.isEmpty())
                    ? fontStyleId : FontRegistry.FontStyle.EDITORIAL_SERIF.id;
            this.bold = bold;
            this.italic = italic;
        }

        Stroke copy() {
            List<TimedPoint> ptsCopy = null;
            Path pathCopy = null;
            if (points != null) {
                ptsCopy = new ArrayList<>(points.size());
                for (TimedPoint tp : points) {
                    ptsCopy.add(new TimedPoint(tp.x, tp.y, tp.t, tp.w));
                }
                pathCopy = buildSmoothPath(ptsCopy);
            } else if (path != null) {
                pathCopy = new Path(path);
            }
            Stroke out = new Stroke(tool, penEngine, highlighterEngine, color, strokeWidth,
                    pathCopy, ptsCopy, startX, startY, endX, endY, isDot, text,
                    fontStyleId, bold, italic);
            out.lineStyle = this.lineStyle;
            return out;
        }
    }

    private final class StickerItem {
        final String id;
        final String path;
        float x;
        float y;
        float width;
        float height;
        float rotation; // degrees
        Drawable drawable;
        final Drawable.Callback animCallback;

        StickerItem(String id, String path, float x, float y, float width, float height, float rotation) {
            this.id = id;
            this.path = path;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.rotation = rotation;
            this.animCallback = new Drawable.Callback() {
                @Override
                public void invalidateDrawable(Drawable who) {
                    postInvalidateOnAnimation();
                }

                @Override
                public void scheduleDrawable(Drawable who, Runnable what, long when) {
                    handler.postAtTime(what, when);
                }

                @Override
                public void unscheduleDrawable(Drawable who, Runnable what) {
                    handler.removeCallbacks(what);
                }
            };
            reloadDrawable();
        }

        void reloadDrawable() {
            stopAnimation();
            drawable = StickerStore.loadStickerDrawable(getContext(), path, 480);
            if (drawable != null) {
                drawable.setCallback(animCallback);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        && drawable instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) drawable).start();
                }
            }
        }

        void startAnimation() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && drawable instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) drawable).start();
            }
        }

        void stopAnimation() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && drawable instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) drawable).stop();
            }
        }

        StickerItem copy() {
            return new StickerItem(
                    "sk_" + UUID.randomUUID().toString().substring(0, 8),
                    path, x, y, width, height, rotation
            );
        }

        float centerX() { return x + width * 0.5f; }
        float centerY() { return y + height * 0.5f; }
    }

    private static final class Snapshot {
        final List<Stroke> strokes;
        final List<StickerData> stickers;

        Snapshot(List<Stroke> strokes, List<StickerData> stickers) {
            this.strokes = strokes;
            this.stickers = stickers;
        }
    }

    private static final class StickerData {
        final String id;
        final String path;
        final float x, y, w, h, rot;

        StickerData(String id, String path, float x, float y, float w, float h, float rot) {
            this.id = id; this.path = path; this.x = x; this.y = y;
            this.w = w; this.h = h; this.rot = rot;
        }
    }

    private final List<Stroke> strokes = new ArrayList<>();
    private final List<StickerItem> stickers = new ArrayList<>();
    private final Deque<Snapshot> undoStack = new ArrayDeque<>();
    private final Deque<Snapshot> redoStack = new ArrayDeque<>();

    // Paints
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint brushHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pencilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eraserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eraserCursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint patternPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pageShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selBoxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selHandleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selHandleStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wristFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wristBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wristPillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wristTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wristHatchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF wristCloseRect = new RectF();
    private final PorterDuffXfermode clearXfermode = new PorterDuffXfermode(PorterDuff.Mode.CLEAR);
    private final Map<Integer, BitmapShader> graphiteShaders = new HashMap<>();
    private Bitmap graphiteMaskBitmap;

    private final Path arrowHeadPath = new Path();
    private final Path ribbonPath = new Path();
    private final Path lassoPath = new Path();
    private final RectF tempRect = new RectF();
    private final RectF lastInkBufferBounds = new RectF();
    private final Paint.FontMetrics fontMetrics = new Paint.FontMetrics();

    private final ScaleGestureDetector scaleDetector;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private float zoomScale = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private ValueAnimator transformAnimator;

    // Optional PDF underlay
    private Bitmap underlayBitmap;
    private float underlayW = 0f;
    private float underlayH = 0f;
    private boolean pdfPageMode = false;
    private int pdfTintColor = 0;
    private SmartDarkFilter.Mode pdfReadingMode = SmartDarkFilter.Mode.ORIGINAL;
    private float marginLeftPct = 0f;
    private float marginTopPct = 0f;
    private float marginRightPct = 0f;
    private float marginBottomPct = 0f;
    private boolean marginRuled = true;
    private float cropLeft = 0f;
    private float cropTop = 0f;
    private float cropRight = 1f;
    private float cropBottom = 1f;
    private BubblePrefs.PageGuideMode pageGuideMode = BubblePrefs.PageGuideMode.OFF;
    private boolean lowPowerMode = false;
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint marginLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect srcCropRect = new Rect();

    // Live Ink-to-Text recognition buffer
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
    private final float wristMinHeightPx;
    private final float wristHandleHitPx;
    private final float wristSpillZonePx;
    private final float palmMajorThresholdPx;
    private final float cancelCommitMinLenPx;

    private BubblePrefs.BoardMode boardMode = BubblePrefs.BoardMode.LIVE;
    private BubblePrefs.BoardPattern boardPattern = BubblePrefs.BoardPattern.DOTS;
    private Tool currentTool = Tool.PEN;
    private PenEngine penEngine = PenEngine.BALLPOINT;
    private LineStyle currentLineStyle = LineStyle.SOLID;
    private boolean straightenLines = false;
    private HighlighterEngine highlighterEngine = HighlighterEngine.CHISEL;
    private EraserMode eraserMode = EraserMode.AREA;
    private float eraserSizeDp = BubblePrefs.DEFAULT_ERASER_DP;
    private int currentInkColor = ThemePalette.ESPRESSO;
    private int thicknessIndex = 1;
    private float penSizeDp = BubblePrefs.DEFAULT_PEN_DP;
    private int penOpacityPercent = 100;
    private float highlighterSizeDp = BubblePrefs.DEFAULT_HL_DP;
    private int highlighterOpacityPercent = 38;
    private boolean palmGuardEnabled = false;

    // Built-in Wrist Rest zone (rendered directly inside SketchView below all toolbars)
    private boolean wristRestEnabled = false;
    private float wristRestHeightPx;
    private int wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
    private float wristResizeStartY = 0f;
    private float wristResizeStartHeight = 0f;
    private OnWristRestHeightChangeListener wristRestHeightChangeListener;
    private OnWristRestCloseListener wristRestCloseListener;
    private final Set<Integer> ignoredPalmPointerIds = new HashSet<>();

    // Default TextBlock typography
    private float defaultTextSizeSp = FontRegistry.DEFAULT_SIZE_SP;
    private String defaultFontStyleId = FontRegistry.FontStyle.NEAT_PRINT.id;
    private boolean defaultFontBold = false;
    private boolean defaultFontItalic = false;

    private OnHistoryChangeListener historyChangeListener;
    private OnTransformChangeListener transformChangeListener;
    private OnTextPlaceRequestListener textPlaceRequestListener;
    private OnTextEditRequestListener textEditRequestListener;
    private OnContentChangedListener contentChangedListener;
    private OnInkBufferListener inkBufferListener;
    private OnSelectionListener selectionListener;

    // Touch state
    private int touchState = TOUCH_IDLE;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private int panPointerIdA = MotionEvent.INVALID_POINTER_ID;
    private int panPointerIdB = MotionEvent.INVALID_POINTER_ID;
    private boolean stylusDown = false;
    private long lastStylusEventTimeMs = 0L;
    private long strokeDownTimeMs = 0L;
    private float downScreenX = 0f;
    private float downScreenY = 0f;
    private float prevFocusX = 0f;
    private float prevFocusY = 0f;

    // Eraser live cursor outline
    private boolean showEraserCursor = false;
    private float eraserCursorWorldX = 0f;
    private float eraserCursorWorldY = 0f;
    private boolean strokeEraseSnapshotTaken = false;

    // Active stroke data
    private Path activePath;
    private final List<TimedPoint> activePoints = new ArrayList<>();
    private final List<PointF> activeSamples = new ArrayList<>();
    private float lastSmoothedWidth = 6f;
    private float activeScreenLength = 0f;
    private float lastSampleScreenX = 0f;
    private float lastSampleScreenY = 0f;
    private float holdAnchorScreenX = 0f;
    private float holdAnchorScreenY = 0f;
    private float startX, startY, lastX, lastY, currentX, currentY;
    private boolean activeMoved;

    // Hold-to-snap state
    private Tool snappedTool = null;
    private float snapStartX, snapStartY, snapEndX, snapEndY;
    private final Runnable holdSnapRunnable = this::attemptHoldToSnap;

    // Double-tap tracking for TextBlocks
    private long lastTapUpTimeMs = 0L;
    private float lastTapWorldX = 0f;
    private float lastTapWorldY = 0f;

    // Unified Selection state (TextBlock / Sticker / Lasso)
    private SelectionKind selectionKind = SelectionKind.NONE;
    private final Set<Integer> selectedStrokeIndices = new HashSet<>();
    private final Set<Integer> selectedStickerIndices = new HashSet<>();
    private final List<PointF> lassoPoints = new ArrayList<>();
    private final RectF selectionWorldBounds = new RectF();
    private float selDragLastWorldX, selDragLastWorldY;
    private float selAnchorWorldX, selAnchorWorldY;
    private float selStartDist = 1f;
    private float selStartRotAngle = 0f;
    private float selStartStickerRot = 0f;
    private float selLastScaleApplied = 1f;
    private boolean selDirty = false;
    private float dashPhase = 0f;
    private final Runnable dashAnimRunnable = new Runnable() {
        @Override
        public void run() {
            if (touchState == TOUCH_LASSO_DRAW || selectionKind != SelectionKind.NONE) {
                dashPhase -= 2.2f;
                invalidate();
                handler.postDelayed(this, 48L);
            }
        }
    };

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
        wristMinHeightPx = dp(80f);
        wristRestHeightPx = dp(160f);
        wristHandleHitPx = dp(24f);
        wristSpillZonePx = dp(48f);
        palmMajorThresholdPx = dp(42f);
        cancelCommitMinLenPx = dp(10f);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        ribbonPaint.setStyle(Paint.Style.FILL);
        ribbonPaint.setAntiAlias(true);

        brushHaloPaint.setStyle(Paint.Style.FILL);
        brushHaloPaint.setAntiAlias(true);
        brushHaloPaint.setMaskFilter(new BlurMaskFilter(dp(2.2f), BlurMaskFilter.Blur.NORMAL));

        pencilPaint.setStyle(Paint.Style.STROKE);
        pencilPaint.setStrokeCap(Paint.Cap.ROUND);
        pencilPaint.setStrokeJoin(Paint.Join.ROUND);
        pencilPaint.setAntiAlias(true);

        eraserPaint.setStyle(Paint.Style.STROKE);
        eraserPaint.setStrokeCap(Paint.Cap.ROUND);
        eraserPaint.setStrokeJoin(Paint.Join.ROUND);
        eraserPaint.setXfermode(clearXfermode);

        eraserCursorPaint.setStyle(Paint.Style.STROKE);
        eraserCursorPaint.setStrokeWidth(dp(1.5f));
        eraserCursorPaint.setColor(0xBB765A40);

        patternPaint.setStyle(Paint.Style.FILL);

        textPaint.setTypeface(FontRegistry.getTypeface(defaultFontStyleId, defaultFontBold, defaultFontItalic));
        textPaint.setStyle(Paint.Style.FILL);

        pageShadowPaint.setColor(0x33342617);
        pageShadowPaint.setStyle(Paint.Style.FILL);

        selBoxPaint.setStyle(Paint.Style.STROKE);
        selBoxPaint.setStrokeWidth(dp(1.8f));
        selBoxPaint.setColor(ThemePalette.KHAKI);

        selHandleFill.setStyle(Paint.Style.FILL);
        selHandleFill.setColor(ThemePalette.CREAM);
        selHandleStroke.setStyle(Paint.Style.STROKE);
        selHandleStroke.setStrokeWidth(dp(1.8f));
        selHandleStroke.setColor(ThemePalette.ESPRESSO);

        wristFillPaint.setStyle(Paint.Style.FILL);
        wristFillPaint.setColor(0xDCE4C7AB);
        wristBorderPaint.setStyle(Paint.Style.STROKE);
        wristBorderPaint.setStrokeWidth(dp(1.5f));
        wristBorderPaint.setColor(0xAA765A40);
        wristPillPaint.setStyle(Paint.Style.FILL);
        wristPillPaint.setColor(0xE8342617);
        wristTextPaint.setStyle(Paint.Style.FILL);
        wristTextPaint.setColor(ThemePalette.CREAM);
        wristTextPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 11f, getResources().getDisplayMetrics()));
        wristTextPaint.setTextAlign(Paint.Align.CENTER);
        wristTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        wristHatchPaint.setStyle(Paint.Style.STROKE);
        wristHatchPaint.setStrokeWidth(dp(1f));
        wristHatchPaint.setColor(0x18765A40);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (isLiveMode()) return false;
                float factor = detector.getScaleFactor();
                if (!Float.isFinite(factor) || factor <= 0f) return false;
                if (touchState == TOUCH_SEL_SCALE || (selectionKind == SelectionKind.LASSO && touchState == TOUCH_PAN_ZOOM)) {
                    scaleSelection(factor);
                    selDirty = true;
                    return true;
                }
                float nextZoom = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
                float ratio = nextZoom / zoomScale;
                float fx = detector.getFocusX();
                float fy = detector.getFocusY();
                panX = fx - (fx - panX) * ratio;
                panY = fy - (fy - panY) * ratio;
                zoomScale = nextZoom;
                notifyTransformChanged();
                invalidate();
                return true;
            }
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h > 0) {
            float maxPx = Math.max(wristMinHeightPx, h * 0.55f);
            wristRestHeightPx = clamp(wristRestHeightPx, wristMinHeightPx, maxPx);
        }
    }

    // ==================== CONFIGURATION & LISTENERS ====================

    public boolean isLiveMode() {
        return !pdfPageMode && boardMode == BubblePrefs.BoardMode.LIVE;
    }

    public void setPdfPageMode(boolean enabled) {
        this.pdfPageMode = enabled;
        if (enabled && boardMode == BubblePrefs.BoardMode.LIVE) {
            boardMode = BubblePrefs.BoardMode.PURE_WHITE;
        }
        invalidate();
    }

    public void setUnderlayBitmap(Bitmap bmp, float pageWorldWidth, float pageWorldHeight) {
        this.underlayBitmap = bmp;
        this.underlayW = Math.max(0f, pageWorldWidth);
        this.underlayH = Math.max(0f, pageWorldHeight);
        if (underlayW > 0f && underlayH > 0f) {
            post(this::fitUnderlayToView);
        }
        invalidate();
    }

    public void fitUnderlayToView() {
        if (underlayW <= 0f || underlayH <= 0f) return;
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) {
            vw = getResources().getDisplayMetrics().widthPixels;
            vh = Math.max(1, getResources().getDisplayMetrics().heightPixels - Math.round(dp(120)));
        }
        float mL = underlayW * marginLeftPct;
        float mT = underlayH * marginTopPct;
        float mR = underlayW * marginRightPct;
        float mB = underlayH * marginBottomPct;
        float visW = underlayW * Math.max(0.2f, cropRight - cropLeft) + mL + mR;
        float visH = underlayH * Math.max(0.2f, cropBottom - cropTop) + mT + mB;
        float originX = underlayW * cropLeft - mL;
        float originY = underlayH * cropTop - mT;
        float pad = dp(12f);
        float fit = Math.min((vw - pad * 2f) / Math.max(1f, visW), (vh - pad * 2f) / Math.max(1f, visH));
        zoomScale = clamp(fit, MIN_ZOOM, MAX_ZOOM);
        panX = (vw - visW * zoomScale) * 0.5f - originX * zoomScale;
        panY = (vh - visH * zoomScale) * 0.5f - originY * zoomScale;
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

    public void setOnTextEditRequestListener(OnTextEditRequestListener listener) {
        this.textEditRequestListener = listener;
    }

    public void setOnContentChangedListener(OnContentChangedListener listener) {
        this.contentChangedListener = listener;
    }

    public void setOnInkBufferListener(OnInkBufferListener listener) {
        this.inkBufferListener = listener;
    }

    public void setOnSelectionListener(OnSelectionListener listener) {
        this.selectionListener = listener;
    }

    public void setPdfTintColor(int argbColor) {
        this.pdfTintColor = argbColor;
        invalidate();
    }

    public int getPdfTintColor() { return pdfTintColor; }

    public void setPdfReadingMode(SmartDarkFilter.Mode mode) {
        this.pdfReadingMode = (mode != null) ? mode : SmartDarkFilter.Mode.ORIGINAL;
        this.pdfTintColor = (this.pdfReadingMode == SmartDarkFilter.Mode.WARM_PARCHMENT)
                ? SmartDarkFilter.WARM_PARCHMENT_GLAZE : 0;
        invalidate();
    }

    public SmartDarkFilter.Mode getPdfReadingMode() { return pdfReadingMode; }

    public void setPdfMargins(float leftPct, float topPct, float rightPct, float bottomPct, boolean ruled) {
        this.marginLeftPct = clamp(leftPct, 0f, 0.75f);
        this.marginTopPct = clamp(topPct, 0f, 0.75f);
        this.marginRightPct = clamp(rightPct, 0f, 0.75f);
        this.marginBottomPct = clamp(bottomPct, 0f, 0.75f);
        this.marginRuled = ruled;
        if (underlayW > 0f && underlayH > 0f) fitUnderlayToView();
        invalidate();
    }

    public void setPdfCropRect(float left, float top, float right, float bottom) {
        this.cropLeft = clamp(left, 0f, 0.45f);
        this.cropTop = clamp(top, 0f, 0.45f);
        this.cropRight = clamp(right, 0.55f, 1f);
        this.cropBottom = clamp(bottom, 0.55f, 1f);
        if (underlayW > 0f && underlayH > 0f) fitUnderlayToView();
        invalidate();
    }

    public void setPageGuideMode(BubblePrefs.PageGuideMode mode) {
        this.pageGuideMode = (mode != null) ? mode : BubblePrefs.PageGuideMode.OFF;
        invalidate();
    }

    public BubblePrefs.PageGuideMode getPageGuideMode() { return pageGuideMode; }

    public void setLowPowerMode(boolean enabled) {
        this.lowPowerMode = enabled;
        if (enabled) pauseAnimations();
        else resumeAnimations();
        invalidate();
    }

    public boolean isLowPowerMode() { return lowPowerMode; }

    public void setPalmGuardEnabled(boolean enabled) { this.palmGuardEnabled = enabled; }

    public void setWristRestEnabled(boolean enabled) {
        this.wristRestEnabled = enabled;
        if (!enabled) wristCloseRect.setEmpty();
        ignoredPalmPointerIds.clear();
        wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
        if (touchState == TOUCH_WRIST_RESIZE) touchState = TOUCH_IDLE;
        invalidate();
    }

    public boolean isWristRestEnabled() { return wristRestEnabled; }

    public void setWristRestHeightDp(int heightDp) {
        float minDp = 80f;
        float raw = dp(Math.max(minDp, heightDp));
        float maxPx = getHeight() > 0 ? Math.max(wristMinHeightPx, getHeight() * 0.55f) : dp(380f);
        this.wristRestHeightPx = clamp(raw, wristMinHeightPx, maxPx);
        invalidate();
    }

    public int getWristRestHeightDp() {
        float density = Math.max(0.5f, getResources().getDisplayMetrics().density);
        return Math.round(wristRestHeightPx / density);
    }

    public void setOnWristRestHeightChangeListener(OnWristRestHeightChangeListener listener) {
        this.wristRestHeightChangeListener = listener;
    }

    public void setOnWristRestCloseListener(OnWristRestCloseListener listener) {
        this.wristRestCloseListener = listener;
    }

    private float getEffectiveWristHeightPx() {
        if (!wristRestEnabled || isLiveMode()) return 0f;
        int vh = getHeight();
        if (vh <= 0) return wristRestHeightPx;
        float maxPx = Math.max(wristMinHeightPx, vh * 0.55f);
        return clamp(wristRestHeightPx, wristMinHeightPx, maxPx);
    }

    public void setDefaultTextStyle(float sizeSp, String fontStyleId, boolean bold, boolean italic) {
        this.defaultTextSizeSp = FontRegistry.clampSizeSp(sizeSp);
        this.defaultFontStyleId = (fontStyleId != null && !fontStyleId.isEmpty())
                ? fontStyleId : FontRegistry.FontStyle.NEAT_PRINT.id;
        this.defaultFontBold = bold;
        this.defaultFontItalic = italic;
    }

    public float getDefaultTextSizeSp() { return defaultTextSizeSp; }
    public String getDefaultFontStyleId() { return defaultFontStyleId; }
    public boolean isDefaultFontBold() { return defaultFontBold; }
    public boolean isDefaultFontItalic() { return defaultFontItalic; }

    public float getSelectedTextSizeSp() {
        if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return defaultTextSizeSp;
        int idx = selectedStrokeIndices.iterator().next();
        if (idx < 0 || idx >= strokes.size()) return defaultTextSizeSp;
        Stroke orig = strokes.get(idx);
        if (orig.tool != Tool.TEXT) return defaultTextSizeSp;
        float spPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, getResources().getDisplayMetrics());
        return FontRegistry.clampSizeSp((orig.strokeWidth * Math.max(0.25f, zoomScale)) / Math.max(0.5f, spPx));
    }

    public String getSelectedTextFontId() {
        if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return defaultFontStyleId;
        int idx = selectedStrokeIndices.iterator().next();
        if (idx < 0 || idx >= strokes.size()) return defaultFontStyleId;
        Stroke orig = strokes.get(idx);
        return orig.tool == Tool.TEXT ? orig.fontStyleId : defaultFontStyleId;
    }

    public boolean isSelectedTextBold() {
        if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return defaultFontBold;
        int idx = selectedStrokeIndices.iterator().next();
        if (idx < 0 || idx >= strokes.size()) return defaultFontBold;
        Stroke orig = strokes.get(idx);
        return orig.tool == Tool.TEXT ? orig.bold : defaultFontBold;
    }

    public boolean isSelectedTextItalic() {
        if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return defaultFontItalic;
        int idx = selectedStrokeIndices.iterator().next();
        if (idx < 0 || idx >= strokes.size()) return defaultFontItalic;
        Stroke orig = strokes.get(idx);
        return orig.tool == Tool.TEXT ? orig.italic : defaultFontItalic;
    }

    public void applySelectedTextStyle(float sizeSp, String fontStyleId, boolean bold, boolean italic) {
        setDefaultTextStyle(sizeSp, fontStyleId, bold, italic);
        runOnUi(() -> {
            if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return;
            int idx = selectedStrokeIndices.iterator().next();
            if (idx < 0 || idx >= strokes.size()) return;
            Stroke orig = strokes.get(idx);
            if (orig.tool != Tool.TEXT) return;
            pushUndoSnapshot();
            float worldSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                    defaultTextSizeSp, getResources().getDisplayMetrics()) / Math.max(0.25f, zoomScale);
            strokes.set(idx, new Stroke(
                    Tool.TEXT, orig.penEngine, orig.highlighterEngine,
                    orig.color, worldSize, null, null,
                    orig.startX, orig.startY, orig.endX, orig.endY, false, orig.text,
                    defaultFontStyleId, defaultFontBold, defaultFontItalic
            ));
            redoStack.clear();
            recomputeSelectionBounds();
            notifyHistoryChanged();
            notifyContentChanged();
            notifySelectionChanged();
            invalidate();
        });
    }

    public void setBoardMode(BubblePrefs.BoardMode mode) {
        BubblePrefs.BoardMode safe = (mode != null) ? mode : BubblePrefs.BoardMode.LIVE;
        if (this.boardMode == safe) return;
        this.boardMode = safe;
        if (safe == BubblePrefs.BoardMode.LIVE && !pdfPageMode) {
            resetLiveIdentityTransform();
        }
        notifyTransformChanged();
        invalidate();
    }

    public BubblePrefs.BoardMode getBoardMode() { return boardMode; }
    public void setBoardPattern(BubblePrefs.BoardPattern pattern) {
        this.boardPattern = (pattern != null) ? pattern : BubblePrefs.BoardPattern.DOTS;
        invalidate();
    }
    public BubblePrefs.BoardPattern getBoardPattern() { return boardPattern; }

    public void setTool(Tool tool) {
        Tool next = (tool != null) ? tool : Tool.PEN;
        if (this.currentTool != next && next != Tool.LASSO && next != Tool.TEXT) {
            clearSelection();
        }
        this.currentTool = next;
        cancelActiveStroke();
    }

    public Tool getTool() { return currentTool; }
    public void setPenEngine(PenEngine engine) {
        this.penEngine = (engine != null) ? engine : PenEngine.BALLPOINT;
        invalidate();
    }
    public PenEngine getPenEngine() { return penEngine; }
    public void setLineStyle(LineStyle style) {
        this.currentLineStyle = (style != null) ? style : LineStyle.SOLID;
        invalidate();
    }
    public LineStyle getLineStyle() { return currentLineStyle; }
    public void setStraightenLines(boolean straighten) {
        this.straightenLines = straighten;
    }
    public boolean isStraightenLines() { return straightenLines; }
    public void setHighlighterEngine(HighlighterEngine engine) {
        this.highlighterEngine = (engine != null) ? engine : HighlighterEngine.CHISEL;
        invalidate();
    }
    public HighlighterEngine getHighlighterEngine() { return highlighterEngine; }

    public void setEraserSizeDp(float sizeDp) {
        this.eraserSizeDp = clamp(sizeDp, BubblePrefs.MIN_ERASER_DP, BubblePrefs.MAX_ERASER_DP);
        invalidate();
    }
    public float getEraserSizeDp() { return eraserSizeDp; }

    public void setEraserMode(EraserMode mode) {
        this.eraserMode = (mode != null) ? mode : EraserMode.AREA;
    }
    public EraserMode getEraserMode() { return eraserMode; }

    public void setInkColor(int argbColor) {
        this.currentInkColor = argbColor;
    }
    public int getCurrentInkColor() { return currentInkColor; }
    public void setThicknessIndex(int index) {
        this.thicknessIndex = Math.max(0, Math.min(THICKNESS_VALUES.length - 1, index));
        float[] penPresets = new float[] { 2.0f, 4.0f, 8.0f, 16.0f };
        float[] hlPresets = new float[] { 10f, 18f, 28f, 42f };
        this.penSizeDp = penPresets[this.thicknessIndex];
        this.highlighterSizeDp = hlPresets[this.thicknessIndex];
    }
    public int getThicknessIndex() { return thicknessIndex; }

    public void setPenSizeDp(float sizeDp) {
        this.penSizeDp = clamp(sizeDp, BubblePrefs.MIN_PEN_DP, BubblePrefs.MAX_PEN_DP);
        invalidate();
    }
    public float getPenSizeDp() { return penSizeDp; }

    public void setPenOpacityPercent(int pct) {
        this.penOpacityPercent = Math.max(BubblePrefs.MIN_STROKE_OPACITY, Math.min(BubblePrefs.MAX_STROKE_OPACITY, pct));
        invalidate();
    }
    public int getPenOpacityPercent() { return penOpacityPercent; }

    public void setHighlighterSizeDp(float sizeDp) {
        this.highlighterSizeDp = clamp(sizeDp, BubblePrefs.MIN_HL_DP, BubblePrefs.MAX_HL_DP);
        invalidate();
    }
    public float getHighlighterSizeDp() { return highlighterSizeDp; }

    public void setHighlighterOpacityPercent(int pct) {
        this.highlighterOpacityPercent = Math.max(BubblePrefs.MIN_STROKE_OPACITY, Math.min(BubblePrefs.MAX_STROKE_OPACITY, pct));
        invalidate();
    }
    public int getHighlighterOpacityPercent() { return highlighterOpacityPercent; }

    private int getEffectivePenColor() {
        int a = Math.max(12, Math.min(255, Math.round(Color.alpha(currentInkColor) * (penOpacityPercent / 100f))));
        return Color.argb(a, Color.red(currentInkColor), Color.green(currentInkColor), Color.blue(currentInkColor));
    }

    private int getEffectiveHighlighterColor() {
        // Cap at 254 so explicitly chosen 100% opacity isn't mistaken for legacy un-scaled 255 strokes
        int a = Math.max(12, Math.min(254, Math.round(Color.alpha(currentInkColor) * (highlighterOpacityPercent / 100f))));
        return Color.argb(a, Color.red(currentInkColor), Color.green(currentInkColor), Color.blue(currentInkColor));
    }

    public float getStrokeWidthPx() { return dp(penSizeDp); }
    public float getHighlighterWidthPx() { return dp(highlighterSizeDp); }
    public float getEraserWidthPx() { return dp(eraserSizeDp) / Math.max(0.25f, zoomScale); }
    public float getTextSizeWorldPx() {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                defaultTextSizeSp, getResources().getDisplayMetrics())
                / Math.max(0.25f, zoomScale);
    }
    public int getZoomPercent() { return isLiveMode() ? 100 : Math.round(zoomScale * 100f); }

    // ==================== TEXT BLOCKS ====================

    public void addTextLabel(String text, float worldX, float worldY) {
        addTextLabelWithSize(text, worldX, worldY, getTextSizeWorldPx(), true);
    }

    public void placeTextAtLastInkBounds(String text) {
        runOnUi(() -> {
            if (text == null || text.trim().isEmpty()) return;
            if (!lastInkBufferBounds.isEmpty()) {
                float writtenH = Math.max(dp(18f), lastInkBufferBounds.height());
                float targetSize = clamp(writtenH * 0.65f, dp(16f) / Math.max(0.25f, zoomScale),
                        dp(46f) / Math.max(0.25f, zoomScale));
                float bx = lastInkBufferBounds.left;
                float by = lastInkBufferBounds.top + targetSize;
                addTextLabelWithSize(text, bx, by, targetSize, true);
            } else {
                float cx = toWorldX(Math.max(dp(40f), getWidth() * 0.12f));
                float cy = toWorldY(Math.max(dp(80f), getHeight() * 0.25f));
                addTextLabelWithSize(text, cx, cy, getTextSizeWorldPx(), true);
            }
        });
    }

    public RectF getLastInkBufferBounds() {
        return new RectF(lastInkBufferBounds);
    }

    private void addTextLabelWithSize(String text, float worldX, float worldY, float sizePx, boolean selectAfter) {
        runOnUi(() -> {
            if (text == null || text.trim().isEmpty()) return;
            pushUndoSnapshot();
            int idx = strokes.size();
            strokes.add(new Stroke(
                    Tool.TEXT, penEngine, highlighterEngine,
                    currentInkColor, sizePx, null, null,
                    worldX, worldY, worldX, worldY, false, text.trim(),
                    defaultFontStyleId, defaultFontBold, defaultFontItalic
            ));
            redoStack.clear();
            notifyHistoryChanged();
            notifyContentChanged();
            if (selectAfter) {
                selectSingleStroke(idx, SelectionKind.TEXT_BLOCK);
            }
            invalidate();
        });
    }

    public String getSelectedTextValue() {
        if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return "";
        int idx = selectedStrokeIndices.iterator().next();
        if (idx < 0 || idx >= strokes.size()) return "";
        Stroke orig = strokes.get(idx);
        return (orig.tool == Tool.TEXT && orig.text != null) ? orig.text : "";
    }

    public void editSelectedText(String newText) {
        runOnUi(() -> {
            if (selectionKind != SelectionKind.TEXT_BLOCK || selectedStrokeIndices.isEmpty()) return;
            if (newText == null || newText.trim().isEmpty()) return;
            int idx = selectedStrokeIndices.iterator().next();
            if (idx < 0 || idx >= strokes.size()) return;
            Stroke orig = strokes.get(idx);
            if (orig.tool != Tool.TEXT) return;
            pushUndoSnapshot();
            strokes.set(idx, new Stroke(
                    Tool.TEXT, orig.penEngine, orig.highlighterEngine,
                    orig.color, orig.strokeWidth, null, null,
                    orig.startX, orig.startY, orig.endX, orig.endY, false, newText.trim(),
                    orig.fontStyleId, orig.bold, orig.italic
            ));
            redoStack.clear();
            recomputeSelectionBounds();
            notifyHistoryChanged();
            notifyContentChanged();
            notifySelectionChanged();
            invalidate();
        });
    }

    // ==================== STICKERS & ANIMATED GIFS ====================

    public void addStickerAtCenter(String stickerPath) {
        runOnUi(() -> {
            if (stickerPath == null || stickerPath.isEmpty()) return;
            Drawable probe = StickerStore.loadStickerDrawable(getContext(), stickerPath, 480);
            float baseW = dp(130f) / Math.max(0.25f, zoomScale);
            float baseH = baseW;
            if (probe != null && probe.getIntrinsicWidth() > 0 && probe.getIntrinsicHeight() > 0) {
                float aspect = (float) probe.getIntrinsicHeight() / probe.getIntrinsicWidth();
                baseH = clamp(baseW * aspect, baseW * 0.25f, baseW * 2.2f);
            }
            float vw = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
            float vh = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels * 0.6f;
            float cx = toWorldX(vw * 0.5f);
            float cy = toWorldY(vh * 0.5f);

            pushUndoSnapshot();
            StickerItem item = new StickerItem(
                    "sk_" + UUID.randomUUID().toString().substring(0, 8),
                    stickerPath, cx - baseW * 0.5f, cy - baseH * 0.5f, baseW, baseH, 0f
            );
            int idx = stickers.size();
            stickers.add(item);
            redoStack.clear();
            selectSingleSticker(idx);
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    public void pauseAnimations() {
        for (StickerItem st : stickers) {
            st.stopAnimation();
        }
    }

    public void resumeAnimations() {
        if (lowPowerMode) return;
        for (StickerItem st : stickers) {
            st.startAnimation();
        }
    }

    // ==================== SELECTION OPERATIONS ====================

    public boolean hasSelection() {
        return selectionKind != SelectionKind.NONE
                && (!selectedStrokeIndices.isEmpty() || !selectedStickerIndices.isEmpty());
    }

    public RectF getSelectionScreenBounds() {
        if (!hasSelection() || selectionWorldBounds.isEmpty()) return null;
        return new RectF(
                toScreenX(selectionWorldBounds.left),
                toScreenY(selectionWorldBounds.top),
                toScreenX(selectionWorldBounds.right),
                toScreenY(selectionWorldBounds.bottom)
        );
    }

    public void clearSelection() {
        selectionKind = SelectionKind.NONE;
        selectedStrokeIndices.clear();
        selectedStickerIndices.clear();
        selectionWorldBounds.setEmpty();
        lassoPoints.clear();
        lassoPath.reset();
        handler.removeCallbacks(dashAnimRunnable);
        notifySelectionChanged();
        invalidate();
    }

    private void selectSingleStroke(int idx, SelectionKind kind) {
        selectedStrokeIndices.clear();
        selectedStickerIndices.clear();
        selectedStrokeIndices.add(idx);
        selectionKind = kind;
        recomputeSelectionBounds();
        startDashAnim();
        notifySelectionChanged();
    }

    private void selectSingleSticker(int idx) {
        selectedStrokeIndices.clear();
        selectedStickerIndices.clear();
        selectedStickerIndices.add(idx);
        selectionKind = SelectionKind.STICKER;
        recomputeSelectionBounds();
        startDashAnim();
        notifySelectionChanged();
    }

    public void scaleSelection(float factor) {
        runOnUi(() -> {
            if (!hasSelection() || !Float.isFinite(factor) || factor <= 0f) return;
            if (selectionWorldBounds.isEmpty()) recomputeSelectionBounds();
            float cx = selectionWorldBounds.centerX();
            float cy = selectionWorldBounds.centerY();
            float safeFactor = clamp(factor, 0.25f, 4.0f);
            applyScaleAround(cx, cy, safeFactor);
            recomputeSelectionBounds();
            notifyContentChanged();
            notifySelectionChanged();
            invalidate();
        });
    }

    public void scaleSelectionWithUndo(float factor) {
        if (!hasSelection()) return;
        pushUndoSnapshot();
        redoStack.clear();
        scaleSelection(factor);
        notifyHistoryChanged();
    }

    private void applyScaleAround(float cx, float cy, float factor) {
        for (int idx : selectedStrokeIndices) {
            if (idx < 0 || idx >= strokes.size()) continue;
            Stroke s = strokes.get(idx);
            if (s.tool == Tool.TEXT) {
                float nsx = cx + (s.startX - cx) * factor;
                float nsy = cy + (s.startY - cy) * factor;
                float nSize = clamp(s.strokeWidth * factor, dp(10f), dp(120f));
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        s.color, nSize, null, null, nsx, nsy, nsx, nsy, false, s.text,
                        s.fontStyleId, s.bold, s.italic));
            } else if (s.points != null && !s.points.isEmpty()) {
                List<TimedPoint> np = new ArrayList<>(s.points.size());
                for (TimedPoint tp : s.points) {
                    np.add(new TimedPoint(
                            cx + (tp.x - cx) * factor,
                            cy + (tp.y - cy) * factor,
                            tp.t,
                            Math.max(1f, tp.w * factor)
                    ));
                }
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        s.color, Math.max(1f, s.strokeWidth * factor),
                        buildSmoothPath(np), np,
                        cx + (s.startX - cx) * factor, cy + (s.startY - cy) * factor,
                        cx + (s.endX - cx) * factor, cy + (s.endY - cy) * factor,
                        s.isDot, s.text));
            } else {
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        s.color, Math.max(1f, s.strokeWidth * factor), null, null,
                        cx + (s.startX - cx) * factor, cy + (s.startY - cy) * factor,
                        cx + (s.endX - cx) * factor, cy + (s.endY - cy) * factor,
                        s.isDot, s.text));
            }
        }
        for (int idx : selectedStickerIndices) {
            if (idx < 0 || idx >= stickers.size()) continue;
            StickerItem st = stickers.get(idx);
            float scx = st.centerX();
            float scy = st.centerY();
            float ncx = cx + (scx - cx) * factor;
            float ncy = cy + (scy - cy) * factor;
            float nw = Math.max(dp(24f), st.width * factor);
            float nh = Math.max(dp(24f), st.height * factor);
            st.width = nw;
            st.height = nh;
            st.x = ncx - nw * 0.5f;
            st.y = ncy - nh * 0.5f;
        }
    }

    private void applyMove(float dx, float dy) {
        for (int idx : selectedStrokeIndices) {
            if (idx < 0 || idx >= strokes.size()) continue;
            Stroke s = strokes.get(idx);
            if (s.points != null && !s.points.isEmpty()) {
                List<TimedPoint> np = new ArrayList<>(s.points.size());
                for (TimedPoint tp : s.points) {
                    np.add(new TimedPoint(tp.x + dx, tp.y + dy, tp.t, tp.w));
                }
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        s.color, s.strokeWidth, buildSmoothPath(np), np,
                        s.startX + dx, s.startY + dy, s.endX + dx, s.endY + dy,
                        s.isDot, s.text, s.fontStyleId, s.bold, s.italic));
            } else {
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        s.color, s.strokeWidth, null, null,
                        s.startX + dx, s.startY + dy, s.endX + dx, s.endY + dy,
                        s.isDot, s.text, s.fontStyleId, s.bold, s.italic));
            }
        }
        for (int idx : selectedStickerIndices) {
            if (idx < 0 || idx >= stickers.size()) continue;
            StickerItem st = stickers.get(idx);
            st.x += dx;
            st.y += dy;
        }
        selectionWorldBounds.offset(dx, dy);
    }

    public void duplicateSelection() {
        runOnUi(() -> {
            if (!hasSelection()) return;
            pushUndoSnapshot();
            float off = dp(24f) / Math.max(0.25f, zoomScale);
            Set<Integer> newStrokes = new HashSet<>();
            for (int idx : new ArrayList<>(selectedStrokeIndices)) {
                if (idx < 0 || idx >= strokes.size()) continue;
                Stroke copy = strokes.get(idx).copy();
                int newIdx = strokes.size();
                strokes.add(copy);
                newStrokes.add(newIdx);
            }
            Set<Integer> newStickers = new HashSet<>();
            for (int idx : new ArrayList<>(selectedStickerIndices)) {
                if (idx < 0 || idx >= stickers.size()) continue;
                StickerItem copy = stickers.get(idx).copy();
                int newIdx = stickers.size();
                stickers.add(copy);
                newStickers.add(newIdx);
            }
            selectedStrokeIndices.clear();
            selectedStrokeIndices.addAll(newStrokes);
            selectedStickerIndices.clear();
            selectedStickerIndices.addAll(newStickers);
            applyMove(off, off);
            recomputeSelectionBounds();
            redoStack.clear();
            notifyHistoryChanged();
            notifyContentChanged();
            notifySelectionChanged();
            invalidate();
        });
    }

    public void recolorSelection(int newColor) {
        runOnUi(() -> {
            if (selectedStrokeIndices.isEmpty()) return;
            pushUndoSnapshot();
            for (int idx : selectedStrokeIndices) {
                if (idx < 0 || idx >= strokes.size()) continue;
                Stroke s = strokes.get(idx);
                if (s.tool == Tool.ERASER) continue;
                strokes.set(idx, new Stroke(s.tool, s.penEngine, s.highlighterEngine,
                        newColor, s.strokeWidth, s.path, s.points,
                        s.startX, s.startY, s.endX, s.endY, s.isDot, s.text,
                        s.fontStyleId, s.bold, s.italic));
            }
            redoStack.clear();
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    public void deleteSelection() {
        runOnUi(() -> {
            if (!hasSelection()) return;
            pushUndoSnapshot();
            List<Integer> stRemove = new ArrayList<>(selectedStrokeIndices);
            stRemove.sort((a, b) -> Integer.compare(b, a));
            for (int idx : stRemove) {
                if (idx >= 0 && idx < strokes.size()) strokes.remove(idx);
            }
            List<Integer> skRemove = new ArrayList<>(selectedStickerIndices);
            skRemove.sort((a, b) -> Integer.compare(b, a));
            for (int idx : skRemove) {
                if (idx >= 0 && idx < stickers.size()) {
                    stickers.get(idx).stopAnimation();
                    stickers.remove(idx);
                }
            }
            redoStack.clear();
            clearSelection();
            notifyHistoryChanged();
            notifyContentChanged();
        });
    }

    public List<HandwritingEngine.LineChunk> buildSelectedInkChunks() {
        List<Stroke> subset = new ArrayList<>();
        for (int idx : selectedStrokeIndices) {
            if (idx >= 0 && idx < strokes.size()) {
                Stroke s = strokes.get(idx);
                if (s.tool == Tool.PEN && s.points != null && !s.points.isEmpty()) {
                    subset.add(s);
                }
            }
        }
        return buildLineGroupedChunksFrom(subset);
    }

    public void replaceSelectedStrokesWithText(String text) {
        runOnUi(() -> {
            if (text == null || text.trim().isEmpty() || selectedStrokeIndices.isEmpty()) return;
            recomputeSelectionBounds();
            RectF box = new RectF(selectionWorldBounds);
            pushUndoSnapshot();
            List<Integer> toRemove = new ArrayList<>();
            for (int idx : selectedStrokeIndices) {
                if (idx >= 0 && idx < strokes.size() && strokes.get(idx).tool == Tool.PEN) {
                    toRemove.add(idx);
                }
            }
            toRemove.sort((a, b) -> Integer.compare(b, a));
            for (int idx : toRemove) strokes.remove(idx);

            float size = clamp(box.height() * 0.62f, dp(16f) / Math.max(0.25f, zoomScale),
                    dp(44f) / Math.max(0.25f, zoomScale));
            int newIdx = strokes.size();
            strokes.add(new Stroke(Tool.TEXT, penEngine, highlighterEngine,
                    currentInkColor, size, null, null,
                    box.left, box.top + size, box.left, box.top + size, false, text.trim(),
                    defaultFontStyleId, defaultFontBold, defaultFontItalic));
            redoStack.clear();
            selectSingleStroke(newIdx, SelectionKind.TEXT_BLOCK);
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    public Bitmap renderSelectionAsStickerBitmap() {
        if (!hasSelection()) return null;
        recomputeSelectionBounds();
        if (selectionWorldBounds.isEmpty()) return null;
        float pad = dp(12f);
        float wWorld = Math.max(8f, selectionWorldBounds.width() + pad * 2f);
        float hWorld = Math.max(8f, selectionWorldBounds.height() + pad * 2f);
        float scale = Math.min(3f, 440f / Math.max(wWorld, hWorld));
        int bw = Math.max(16, Math.round(wWorld * scale));
        int bh = Math.max(16, Math.round(hWorld * scale));

        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        c.scale(scale, scale);
        c.translate(-(selectionWorldBounds.left - pad), -(selectionWorldBounds.top - pad));

        for (int idx : selectedStrokeIndices) {
            if (idx >= 0 && idx < strokes.size()) {
                drawStroke(c, strokes.get(idx));
            }
        }
        for (int idx : selectedStickerIndices) {
            if (idx >= 0 && idx < stickers.size()) {
                drawSticker(c, stickers.get(idx), false);
            }
        }
        return bmp;
    }

    // ==================== ML KIT HANDWRITING -> TEXT ====================

    public boolean hasPenStrokes() {
        for (Stroke s : strokes) {
            if (s.tool == Tool.PEN && s.points != null && !s.points.isEmpty()) return true;
        }
        return false;
    }

    public Ink buildMlKitInk() {
        List<HandwritingEngine.StrokeSnapshot> snaps = new ArrayList<>();
        for (Stroke s : new ArrayList<>(strokes)) {
            if (s.tool != Tool.PEN || s.points == null || s.points.isEmpty()) continue;
            List<HandwritingEngine.InkPoint> pts = new ArrayList<>(s.points.size());
            for (TimedPoint tp : s.points) pts.add(new HandwritingEngine.InkPoint(tp.x, tp.y, tp.t));
            snaps.add(new HandwritingEngine.StrokeSnapshot(pts));
        }
        return HandwritingEngine.buildSafeInk(snaps);
    }

    public void replacePenStrokesWithText(String recognizedText) {
        runOnUi(() -> {
            if (recognizedText == null || recognizedText.trim().isEmpty()) return;
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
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
            if (!found) return;
            pushUndoSnapshot();
            strokes.removeIf(s -> s.tool == Tool.PEN);
            float size = clamp((maxY - minY) * 0.65f, dp(16f) / Math.max(0.25f, zoomScale),
                    dp(44f) / Math.max(0.25f, zoomScale));
            int newIdx = strokes.size();
            strokes.add(new Stroke(Tool.TEXT, penEngine, highlighterEngine,
                    currentInkColor, size, null, null,
                    minX, minY + size, minX, minY + size, false, recognizedText.trim(),
                    defaultFontStyleId, defaultFontBold, defaultFontItalic));
            redoStack.clear();
            selectSingleStroke(newIdx, SelectionKind.TEXT_BLOCK);
            notifyHistoryChanged();
            notifyContentChanged();
            invalidate();
        });
    }

    public boolean hasInkBuffer() { return !inkBufferStrokes.isEmpty(); }
    public void cancelPendingInkFlush() { handler.removeCallbacks(inkFlushRunnable); }

    public void clearInkBuffer() {
        runOnUi(() -> {
            handler.removeCallbacks(inkFlushRunnable);
            if (!inkBufferStrokes.isEmpty()) {
                inkBufferStrokes.clear();
                if (inkBufferListener != null) inkBufferListener.onInkBufferUpdated(false);
                invalidate();
            }
        });
    }

    public void flushInkBufferNow() {
        runOnUi(() -> {
            handler.removeCallbacks(inkFlushRunnable);
            if (inkBufferStrokes.isEmpty() || inkBufferListener == null) return;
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
                if (!pts.isEmpty()) snaps.add(new HandwritingEngine.StrokeSnapshot(pts));
            }
            if (minX < Float.MAX_VALUE) {
                lastInkBufferBounds.set(minX, minY, maxX, maxY);
            } else {
                lastInkBufferBounds.setEmpty();
            }
            Ink safeInk = HandwritingEngine.buildSafeInk(snaps);
            if (safeInk == null) {
                clearInkBuffer();
                return;
            }
            float w = (minX < Float.MAX_VALUE && getWidth() > 0) ? Math.max(1f, (maxX - minX) + dp(16f)) : 0f;
            float h = (minY < Float.MAX_VALUE && getHeight() > 0) ? Math.max(1f, (maxY - minY) + dp(16f)) : 0f;
            inkBufferListener.onInkBufferFlush(safeInk, w, h);
        });
    }

    public List<HandwritingEngine.LineChunk> buildLineGroupedInkChunks() {
        List<Stroke> penOnly = new ArrayList<>();
        for (Stroke s : new ArrayList<>(strokes)) {
            if (s.tool == Tool.PEN && s.points != null && !s.points.isEmpty()) penOnly.add(s);
        }
        return buildLineGroupedChunksFrom(penOnly);
    }

    private List<HandwritingEngine.LineChunk> buildLineGroupedChunksFrom(List<Stroke> penStrokes) {
        List<HandwritingEngine.StrokeSnapshot> penSnaps = new ArrayList<>();
        List<float[]> boundsList = new ArrayList<>();
        List<Float> heights = new ArrayList<>();

        for (Stroke s : penStrokes) {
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
        float lineCenterSum = 0f, lineBottom = -Float.MAX_VALUE;
        for (int idx : order) {
            float[] b = boundsList.get(idx);
            float cy = (b[1] + b[3]) * 0.5f;
            if (currentLine.isEmpty()) {
                currentLine.add(idx); lineCenterSum = cy; lineBottom = b[3];
            } else {
                float avgCy = lineCenterSum / currentLine.size();
                if (b[1] <= lineBottom + medianH * 0.25f || Math.abs(cy - avgCy) <= lineGapThreshold) {
                    currentLine.add(idx); lineCenterSum += cy;
                    if (b[3] > lineBottom) lineBottom = b[3];
                } else {
                    lines.add(currentLine); currentLine = new ArrayList<>();
                    currentLine.add(idx); lineCenterSum = cy; lineBottom = b[3];
                }
            }
        }
        if (!currentLine.isEmpty()) lines.add(currentLine);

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
                if (s.tool == Tool.PEN) { removed = true; break; }
            }
            if (!removed) return;
            pushUndoSnapshot();
            strokes.removeIf(s -> s.tool == Tool.PEN);
            redoStack.clear();
            clearSelection();
            notifyHistoryChanged();
            notifyContentChanged();
        });
    }

    // ==================== JSON SERIALIZATION ====================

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
                if (s.lineStyle != null && s.lineStyle != LineStyle.SOLID) {
                    o.put("lineStyle", s.lineStyle.name());
                }
                o.put("color", s.color);
                o.put("width", s.strokeWidth);
                o.put("sx", s.startX);
                o.put("sy", s.startY);
                o.put("ex", s.endX);
                o.put("ey", s.endY);
                o.put("dot", s.isDot);
                if (s.text != null) {
                    o.put("text", s.text);
                    o.put("fontStyleId", s.fontStyleId);
                    o.put("bold", s.bold);
                    o.put("italic", s.italic);
                }
                if (s.points != null && !s.points.isEmpty()) {
                    JSONArray pts = new JSONArray();
                    for (TimedPoint tp : s.points) {
                        JSONArray p = new JSONArray();
                        p.put(tp.x); p.put(tp.y); p.put(tp.t); p.put(tp.w);
                        pts.put(p);
                    }
                    o.put("pts", pts);
                }
                arr.put(o);
            }
            root.put("strokes", arr);

            JSONArray stArr = new JSONArray();
            for (StickerItem st : stickers) {
                JSONObject so = new JSONObject();
                so.put("id", st.id);
                so.put("path", st.path);
                so.put("x", st.x);
                so.put("y", st.y);
                so.put("w", st.width);
                so.put("h", st.height);
                so.put("rot", st.rotation);
                stArr.put(so);
            }
            root.put("stickers", stArr);
        } catch (JSONException ignored) {
        }
        return root;
    }

    public void loadFromJson(JSONObject root) {
        clearInkBuffer();
        clearSelection();
        for (StickerItem st : stickers) st.stopAnimation();
        strokes.clear();
        stickers.clear();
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
                    String fontStyleId = o.optString("fontStyleId", FontRegistry.FontStyle.EDITORIAL_SERIF.id);
                    boolean bold = o.optBoolean("bold", false);
                    boolean italic = o.optBoolean("italic", false);

                    List<TimedPoint> points = null;
                    Path path = null;
                    JSONArray pts = o.optJSONArray("pts");
                    if (pts != null && pts.length() > 0) {
                        points = new ArrayList<>(pts.length());
                        for (int j = 0; j < pts.length(); j++) {
                            JSONArray p = pts.optJSONArray(j);
                            if (p == null || p.length() < 2) continue;
                            float px = (float) p.optDouble(0, 0.0);
                            float py = (float) p.optDouble(1, 0.0);
                            long pt = p.length() >= 3 ? p.optLong(2, 0L) : 0L;
                            float pw = p.length() >= 4 ? (float) p.optDouble(3, width) : width;
                            points.add(new TimedPoint(px, py, pt, Math.max(0.8f, pw)));
                        }
                        path = buildSmoothPath(points);
                    }
                    Stroke loaded = new Stroke(tool, pe, he, color, width, path, points,
                            sx, sy, ex, ey, isDot, text, fontStyleId, bold, italic);
                    loaded.lineStyle = LineStyle.fromName(o.optString("lineStyle", LineStyle.SOLID.name()));
                    strokes.add(loaded);
                }
            }
            JSONArray stArr = root.optJSONArray("stickers");
            if (stArr != null) {
                for (int i = 0; i < stArr.length(); i++) {
                    JSONObject so = stArr.optJSONObject(i);
                    if (so == null) continue;
                    String path = so.optString("path", "");
                    if (path.isEmpty() || !new File(path).exists()) continue;
                    stickers.add(new StickerItem(
                            so.optString("id", "sk_" + i),
                            path,
                            (float) so.optDouble("x", 0.0),
                            (float) so.optDouble("y", 0.0),
                            Math.max(20f, (float) so.optDouble("w", 120.0)),
                            Math.max(20f, (float) so.optDouble("h", 120.0)),
                            (float) so.optDouble("rot", 0.0)
                    ));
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

    // ==================== EXPORT & RENDER HELPERS ====================

    public void renderAnnotationsOntoCanvas(Canvas canvas, float scaleX, float scaleY) {
        int layer = canvas.saveLayer(0f, 0f, canvas.getWidth(), canvas.getHeight(), null);
        canvas.save();
        canvas.scale(scaleX, scaleY);
        for (Stroke stroke : strokes) drawStroke(canvas, stroke);
        for (StickerItem st : stickers) drawSticker(canvas, st, false);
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
        float targetZoom = 1.0f, targetPanX = 0f, targetPanY = 0f;
        if (!bounds.isEmpty()) {
            float pad = dp(48f);
            float fit = Math.min((vw - pad * 2f) / Math.max(1f, bounds.width()),
                    (vh - pad * 2f) / Math.max(1f, bounds.height()));
            targetZoom = clamp(fit, MIN_ZOOM, AUTO_FIT_MAX_ZOOM);
            targetPanX = vw * 0.5f - bounds.centerX() * targetZoom;
            targetPanY = vh * 0.5f - bounds.centerY() * targetZoom;
        }
        animateTransformTo(targetZoom, targetPanX, targetPanY);
    }

    public void zoomBy(float factor) {
        if (isLiveMode()) return;
        cancelTransformAnimator();
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float next = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
        float ratio = next / zoomScale;
        panX = cx - (cx - panX) * ratio;
        panY = cy - (cy - panY) * ratio;
        zoomScale = next;
        notifyTransformChanged();
        invalidate();
    }

    private void animateTransformTo(float tz, float tx, float ty) {
        cancelTransformAnimator();
        final float sz = zoomScale, sx = panX, sy = panY;
        transformAnimator = ValueAnimator.ofFloat(0f, 1f);
        transformAnimator.setDuration(220);
        transformAnimator.setInterpolator(new DecelerateInterpolator());
        transformAnimator.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            zoomScale = sz + (tz - sz) * f;
            panX = sx + (tx - sx) * f;
            panY = sy + (ty - sy) * f;
            notifyTransformChanged();
            invalidate();
        });
        transformAnimator.start();
    }

    private void cancelTransformAnimator() {
        if (transformAnimator != null) { transformAnimator.cancel(); transformAnimator = null; }
    }

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public boolean hasStrokes() { return !strokes.isEmpty() || !stickers.isEmpty(); }

    public void undo() {
        if (undoStack.isEmpty()) return;
        clearSelection();
        redoStack.push(captureSnapshot());
        restoreSnapshot(undoStack.pop());
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        clearSelection();
        undoStack.push(captureSnapshot());
        restoreSnapshot(redoStack.pop());
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    public void clearCanvas() {
        clearInkBuffer();
        clearSelection();
        if (strokes.isEmpty() && stickers.isEmpty()) return;
        pushUndoSnapshot();
        for (StickerItem st : stickers) st.stopAnimation();
        strokes.clear();
        stickers.clear();
        redoStack.clear();
        invalidate();
        notifyHistoryChanged();
        notifyContentChanged();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(holdSnapRunnable);
        handler.removeCallbacks(inkFlushRunnable);
        handler.removeCallbacks(dashAnimRunnable);
        pauseAnimations();
        cancelTransformAnimator();
        super.onDetachedFromWindow();
    }

    public Bitmap exportInkOnlyBitmap() {
        int viewW = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        int viewH = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        Bitmap bitmap = Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        int layerId = canvas.saveLayer(0f, 0f, viewW, viewH, null);
        for (Stroke stroke : strokes) drawStroke(canvas, stroke);
        for (StickerItem st : stickers) drawSticker(canvas, st, false);
        canvas.restoreToCount(layerId);
        return bitmap;
    }

    public Bitmap exportThumbnailBitmap(int targetW, int targetH) {
        int w = Math.max(64, targetW);
        int h = Math.max(64, targetH);
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        BubblePrefs.BoardMode bm = (boardMode == BubblePrefs.BoardMode.LIVE)
                ? BubblePrefs.BoardMode.WARM_PAPER : boardMode;
        canvas.drawColor(bm.bgColor);
        if (boardPattern != BubblePrefs.BoardPattern.NONE) {
            drawBoardPattern(canvas, 0f, 0f, w, h, bm.patternColor, 0.45f);
        }
        RectF bounds = computeContentBounds();
        if (!bounds.isEmpty()) {
            float pad = Math.min(w, h) * 0.12f;
            float scale = Math.min((w - pad * 2f) / Math.max(1f, bounds.width()),
                    (h - pad * 2f) / Math.max(1f, bounds.height()));
            int layer = canvas.saveLayer(0f, 0f, w, h, null);
            canvas.save();
            canvas.translate(w * 0.5f - bounds.centerX() * scale, h * 0.5f - bounds.centerY() * scale);
            canvas.scale(scale, scale);
            for (Stroke s : strokes) drawStroke(canvas, s);
            for (StickerItem st : stickers) drawSticker(canvas, st, false);
            canvas.restore();
            canvas.restoreToCount(layer);
        }
        return bitmap;
    }

    public Bitmap exportToBitmap() {
        RectF content = computeContentBounds();
        if (content.isEmpty()) {
            int w = Math.max(1, getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels);
            int h = Math.max(1, getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels);
            Bitmap empty = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(empty);
            c.drawColor(isLiveMode() ? ThemePalette.ESPRESSO : boardMode.bgColor);
            if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
                drawBoardPattern(c, 0f, 0f, w, h, boardMode.patternColor, 1f);
            }
            return empty;
        }

        float pad = exportPaddingPx;
        float worldW = content.width() + pad * 2f;
        float worldH = content.height() + pad * 2f;
        float scale = Math.min(1f, MAX_EXPORT_SIDE_PX / Math.max(worldW, worldH));
        int outW = Math.max(1, Math.round(worldW * scale));
        int outH = Math.max(1, Math.round(worldH * scale));
        float originX = content.left - pad;
        float originY = content.top - pad;

        Bitmap bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(isLiveMode() ? chooseAutoContrastBg() : boardMode.bgColor);
        if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
            c.save(); c.scale(scale, scale); c.translate(-originX, -originY);
            drawBoardPattern(c, originX, originY, originX + worldW, originY + worldH, boardMode.patternColor, scale);
            c.restore();
        }
        int layer = c.saveLayer(0f, 0f, outW, outH, null);
        c.save(); c.scale(scale, scale); c.translate(-originX, -originY);
        for (Stroke s : strokes) drawStroke(c, s);
        for (StickerItem st : stickers) drawSticker(c, st, false);
        c.restore();
        c.restoreToCount(layer);
        return bmp;
    }

    public boolean exportToPngFile(File outputFile) {
        Bitmap bmp = exportToBitmap();
        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
            return bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        } catch (IOException e) {
            return false;
        } finally {
            bmp.recycle();
        }
    }

    /**
     * Exports infinite-canvas content across crisp A4 (595x842pt) or Letter (612x792pt)
     * print-ready PDF pages, gently shifting horizontal cuts to nearby whitespace gaps
     * so strokes are never sliced awkwardly mid-page.
     */
    public boolean exportPaginatedPdf(OutputStream out, BubblePrefs.PageGuideMode mode) {
        BubblePrefs.PageGuideMode pageSpec = (mode != null && mode != BubblePrefs.PageGuideMode.OFF)
                ? mode : BubblePrefs.PageGuideMode.A4_PORTRAIT;
        int pageW = Math.round(pageSpec.widthPt);
        int pageH = Math.round(pageSpec.heightPt);
        float marginPt = 24f;
        float usableW = pageW - marginPt * 2f;
        float usableH = pageH - marginPt * 2f;

        RectF content = computeContentBounds();
        PdfDocument doc = new PdfDocument();
        try {
            if (content.isEmpty()) {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, 1).create();
                PdfDocument.Page page = doc.startPage(info);
                Canvas c = page.getCanvas();
                c.drawColor(isLiveMode() ? ThemePalette.CREAM : boardMode.bgColor);
                if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
                    drawBoardPattern(c, 0f, 0f, pageW, pageH, boardMode.patternColor, 1f);
                }
                doc.finishPage(page);
                doc.writeTo(out);
                return true;
            }

            float pad = exportPaddingPx * 0.6f;
            float left = content.left - pad;
            float top = content.top - pad;
            float right = content.right + pad;
            float bottom = content.bottom + pad;
            float worldW = Math.max(1f, right - left);
            float scale = usableW / worldW;
            float maxSliceWorldH = usableH / Math.max(0.001f, scale);

            float curY = top;
            int pageNum = 1;
            int maxPages = 40;
            while (curY < bottom - 1f && pageNum <= maxPages) {
                float targetEnd = Math.min(bottom, curY + maxSliceWorldH);
                float cutY = (targetEnd < bottom)
                        ? findWhitespaceCutY(curY, targetEnd, maxSliceWorldH)
                        : bottom;
                if (cutY <= curY + 8f) cutY = targetEnd;

                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create();
                PdfDocument.Page page = doc.startPage(info);
                Canvas c = page.getCanvas();
                c.drawColor(isLiveMode() ? chooseAutoContrastBg() : boardMode.bgColor);
                if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
                    c.save();
                    c.translate(marginPt, marginPt);
                    c.scale(scale, scale);
                    c.translate(-left, -curY);
                    drawBoardPattern(c, left, curY, right, cutY, boardMode.patternColor, scale);
                    c.restore();
                }

                c.save();
                c.clipRect(marginPt, marginPt, marginPt + usableW, marginPt + Math.min(usableH, (cutY - curY) * scale));
                c.translate(marginPt, marginPt);
                c.scale(scale, scale);
                c.translate(-left, -curY);
                for (Stroke s : strokes) drawStroke(c, s);
                for (StickerItem st : stickers) drawSticker(c, st, false);
                c.restore();

                doc.finishPage(page);
                curY = cutY;
                pageNum++;
            }

            doc.writeTo(out);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            doc.close();
        }
    }

    private float findWhitespaceCutY(float startY, float targetEndY, float maxSliceH) {
        float searchMin = Math.max(startY + maxSliceH * 0.65f, targetEndY - maxSliceH * 0.28f);
        if (targetEndY <= searchMin + 12f) return targetEndY;

        int bins = 24;
        boolean[] occupied = new boolean[bins];
        float span = targetEndY - searchMin;
        RectF b = new RectF();
        for (Stroke s : strokes) {
            if (s.tool == Tool.ERASER) continue;
            computeStrokeBounds(s, b);
            if (b.bottom < searchMin || b.top > targetEndY) continue;
            int i0 = Math.max(0, (int) ((b.top - searchMin) / span * bins));
            int i1 = Math.min(bins - 1, (int) ((b.bottom - searchMin) / span * bins));
            for (int i = i0; i <= i1; i++) occupied[i] = true;
        }
        // Pick the lowest empty band closest to targetEndY
        for (int i = bins - 1; i >= 0; i--) {
            if (!occupied[i]) {
                return searchMin + ((i + 0.5f) / bins) * span;
            }
        }
        return targetEndY;
    }

    private int chooseAutoContrastBg() {
        int light = 0, dark = 0;
        for (Stroke s : strokes) {
            if (s.tool == Tool.ERASER) continue;
            if (isVeryLightColor(s.color)) light++;
            else if (isVeryDarkColor(s.color)) dark++;
        }
        return (dark > light) ? ThemePalette.CREAM : ThemePalette.ESPRESSO;
    }

    // ==================== DRAWING ====================

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int viewW = getWidth(), viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) return;

        if (isLiveMode()) {
            zoomScale = 1.0f; panX = 0f; panY = 0f;
            int layer = canvas.saveLayer(0f, 0f, viewW, viewH, null);
            for (Stroke stroke : strokes) drawStroke(canvas, stroke);
            for (Stroke stroke : inkBufferStrokes) drawStroke(canvas, stroke);
            for (StickerItem st : stickers) drawSticker(canvas, st, true);
            drawActiveStroke(canvas);
            canvas.restoreToCount(layer);
            drawOverlays(canvas);
            return;
        }

        // 1. Background
        canvas.drawColor(pdfPageMode ? (pdfReadingMode == SmartDarkFilter.Mode.SMART_DARK ? 0xFF120D08 : 0xFFE8D5BE) : boardMode.bgColor);

        // 2. Underlay PDF page (with expanded plain/ruled margins + non-destructive crop) or infinite pattern
        if (pdfPageMode && underlayBitmap != null && !underlayBitmap.isRecycled()) {
            canvas.save();
            canvas.translate(panX, panY);
            canvas.scale(zoomScale, zoomScale);

            float mL = underlayW * marginLeftPct;
            float mT = underlayH * marginTopPct;
            float mR = underlayW * marginRightPct;
            float mB = underlayH * marginBottomPct;
            float pageL = underlayW * cropLeft - mL;
            float pageT = underlayH * cropTop - mT;
            float pageR = underlayW * cropRight + mR;
            float pageB = underlayH * cropBottom + mB;

            canvas.drawRect(pageL + 4f, pageT + 6f, pageR + 4f, pageB + 6f, pageShadowPaint);

            // Margin sheet background
            fillPaint.setXfermode(null);
            int marginBg = (pdfReadingMode == SmartDarkFilter.Mode.SMART_DARK)
                    ? 0xFF1E160D
                    : (pdfReadingMode == SmartDarkFilter.Mode.WARM_PARCHMENT ? ThemePalette.CREAM : Color.WHITE);
            fillPaint.setColor(marginBg);
            canvas.drawRect(pageL, pageT, pageR, pageB, fillPaint);

            // Optional ruled lines in expanded margins
            if (marginRuled && (mL > 1f || mT > 1f || mR > 1f || mB > 1f)) {
                marginLinePaint.setColor(pdfReadingMode == SmartDarkFilter.Mode.SMART_DARK ? 0x33E4C7AB : 0x33765A40);
                marginLinePaint.setStrokeWidth(Math.max(0.75f, 1f / Math.max(0.3f, zoomScale)));
                float step = Math.max(18f, underlayH / 32f);
                for (float ry = pageT + step; ry < pageB; ry += step) {
                    canvas.drawLine(pageL + 6f, ry, pageR - 6f, ry, marginLinePaint);
                }
            }

            // Draw cropped portion of the PDF page bitmap cleanly
            int bw = underlayBitmap.getWidth();
            int bh = underlayBitmap.getHeight();
            srcCropRect.set(
                    Math.round(bw * cropLeft),
                    Math.round(bh * cropTop),
                    Math.max(Math.round(bw * cropLeft) + 1, Math.round(bw * cropRight)),
                    Math.max(Math.round(bh * cropTop) + 1, Math.round(bh * cropBottom))
            );
            tempRect.set(underlayW * cropLeft, underlayH * cropTop, underlayW * cropRight, underlayH * cropBottom);
            canvas.drawBitmap(underlayBitmap, srcCropRect, tempRect, bitmapPaint);
            if (pdfTintColor != 0) {
                fillPaint.setXfermode(null);
                fillPaint.setColor(pdfTintColor);
                canvas.drawRect(tempRect, fillPaint);
            }
            canvas.restore();
        } else {
            canvas.save();
            canvas.translate(panX, panY);
            canvas.scale(zoomScale, zoomScale);
            if (boardPattern != BubblePrefs.BoardPattern.NONE) {
                drawBoardPattern(canvas, toWorldX(0f), toWorldY(0f), toWorldX(viewW), toWorldY(viewH),
                        boardMode.patternColor, zoomScale);
            }
            if (pageGuideMode != BubblePrefs.PageGuideMode.OFF) {
                drawPageGuides(canvas, toWorldX(0f), toWorldY(0f), toWorldX(viewW), toWorldY(viewH));
            }
            canvas.restore();
        }

        // 3. Screen-space saveLayer FIRST so Eraser never punches holes in background
        int layer = canvas.saveLayer(0f, 0f, viewW, viewH, null);
        canvas.save();
        canvas.translate(panX, panY);
        canvas.scale(zoomScale, zoomScale);
        for (Stroke stroke : strokes) drawStroke(canvas, stroke);
        for (Stroke stroke : inkBufferStrokes) drawStroke(canvas, stroke);
        for (StickerItem st : stickers) drawSticker(canvas, st, true);
        drawActiveStroke(canvas);
        canvas.restore();
        canvas.restoreToCount(layer);

        // 4. Selection chrome, lasso loop, and eraser outline in screen space
        drawOverlays(canvas);
    }

    private void drawPageGuides(Canvas canvas, float wLeft, float wTop, float wRight, float wBottom) {
        if (pageGuideMode == BubblePrefs.PageGuideMode.OFF) return;
        float gw = pageGuideMode.widthPt * 1.4f;
        float gh = pageGuideMode.heightPt * 1.4f;
        if (gw <= 1f || gh <= 1f) return;

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setColor(boardMode.isLight ? 0x55765A40 : 0x55E4C7AB);
        guidePaint.setStrokeWidth(Math.max(1f, dp(1f) / Math.max(0.25f, zoomScale)));
        float dash = dp(7f) / Math.max(0.25f, zoomScale);
        guidePaint.setPathEffect(new DashPathEffect(new float[] { dash, dash * 0.8f }, 0f));

        float startX = (float) Math.floor(wLeft / gw) * gw;
        float startY = (float) Math.floor(wTop / gh) * gh;
        for (float x = startX; x <= wRight; x += gw) {
            canvas.drawLine(x, wTop, x, wBottom, guidePaint);
        }
        for (float y = startY; y <= wBottom; y += gh) {
            canvas.drawLine(wLeft, y, wRight, y, guidePaint);
        }
        guidePaint.setPathEffect(null);
    }

    private void drawOverlays(Canvas canvas) {
        // Active Lasso dashed path
        if (touchState == TOUCH_LASSO_DRAW && !lassoPoints.isEmpty()) {
            selBoxPaint.setColor(ThemePalette.KHAKI);
            selBoxPaint.setPathEffect(new DashPathEffect(new float[] { dp(6f), dp(5f) }, dashPhase));
            lassoPath.reset();
            for (int i = 0; i < lassoPoints.size(); i++) {
                float sx = toScreenX(lassoPoints.get(i).x);
                float sy = toScreenY(lassoPoints.get(i).y);
                if (i == 0) lassoPath.moveTo(sx, sy);
                else lassoPath.lineTo(sx, sy);
            }
            canvas.drawPath(lassoPath, selBoxPaint);
            selBoxPaint.setPathEffect(null);
        }

        // Selection dashed bounding box + resize / rotate handles
        if (hasSelection() && !selectionWorldBounds.isEmpty()) {
            float l = toScreenX(selectionWorldBounds.left) - dp(6f);
            float t = toScreenY(selectionWorldBounds.top) - dp(6f);
            float r = toScreenX(selectionWorldBounds.right) + dp(6f);
            float b = toScreenY(selectionWorldBounds.bottom) + dp(6f);

            selBoxPaint.setColor(ThemePalette.KHAKI);
            selBoxPaint.setPathEffect(new DashPathEffect(new float[] { dp(6f), dp(4f) }, dashPhase));
            canvas.drawRoundRect(l, t, r, b, dp(6f), dp(6f), selBoxPaint);
            selBoxPaint.setPathEffect(null);

            float hr = dp(6.5f);
            if (selectionKind == SelectionKind.TEXT_BLOCK) {
                drawHandle(canvas, r, b, hr);
            } else {
                drawHandle(canvas, l, t, hr);
                drawHandle(canvas, r, t, hr);
                drawHandle(canvas, l, b, hr);
                drawHandle(canvas, r, b, hr);
                if (selectionKind == SelectionKind.STICKER) {
                    float rotX = (l + r) * 0.5f;
                    float rotY = t - dp(24f);
                    selBoxPaint.setColor(ThemePalette.KHAKI);
                    canvas.drawLine(rotX, t, rotX, rotY, selBoxPaint);
                    drawHandle(canvas, rotX, rotY, hr);
                }
            }
        }

        // Live Eraser footprint ring
        if (showEraserCursor && currentTool == Tool.ERASER) {
            float sx = toScreenX(eraserCursorWorldX);
            float sy = toScreenY(eraserCursorWorldY);
            float r = (eraserMode == EraserMode.STROKE) ? dp(14f) : dp(eraserSizeDp) * 0.5f;
            eraserCursorPaint.setColor(eraserMode == EraserMode.STROKE ? 0xCC8C3B2B : 0xBB765A40);
            eraserCursorPaint.setPathEffect(eraserMode == EraserMode.STROKE
                    ? new DashPathEffect(new float[] { dp(4f), dp(3f) }, 0f) : null);
            canvas.drawCircle(sx, sy, r, eraserCursorPaint);
            eraserCursorPaint.setPathEffect(null);
        }

        // Built-in Wrist Rest palm exclusion strip (rendered in screen space, strictly below all toolbars/docks)
        float wrH = getEffectiveWristHeightPx();
        if (wrH > 0f && getWidth() > 0 && getHeight() > 0) {
            float vw = getWidth();
            float vh = getHeight();
            float top = vh - wrH;
            wristFillPaint.setColor(boardMode.isLight ? 0xD9E4C7AB : 0xD92B2014);
            wristBorderPaint.setColor(boardMode.isLight ? 0xCC765A40 : 0xCCE4C7AB);
            canvas.drawRect(0f, top, vw, vh, wristFillPaint);

            // Subtle diagonal hatch pattern inside palm zone
            wristHatchPaint.setColor(boardMode.isLight ? 0x1A765A40 : 0x20E4C7AB);
            float step = dp(18f);
            canvas.save();
            canvas.clipRect(0f, top, vw, vh);
            for (float hx = -wrH; hx < vw + wrH; hx += step) {
                canvas.drawLine(hx, vh, hx + wrH, top, wristHatchPaint);
            }
            canvas.restore();

            canvas.drawLine(0f, top, vw, top, wristBorderPaint);

            float pillW = Math.min(vw - dp(84f), dp(148f));
            float pillH = dp(24f);
            float pillL = (vw - pillW) * 0.5f;
            float pillT = top + dp(8f);
            tempRect.set(pillL, pillT, pillL + pillW, pillT + pillH);
            wristPillPaint.setColor(boardMode.isLight ? 0xEE342617 : 0xEEE4C7AB);
            canvas.drawRoundRect(tempRect, pillH * 0.5f, pillH * 0.5f, wristPillPaint);

            wristTextPaint.setColor(boardMode.isLight ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
            wristTextPaint.getFontMetrics(fontMetrics);
            float textY = tempRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) * 0.5f;
            canvas.drawText("\u2261  Wrist Rest", vw * 0.5f, textY, wristTextPaint);

            // One-tap ✕ close button on the right edge
            float closeSize = dp(28f);
            float closeR = vw - dp(12f);
            float closeL = closeR - closeSize;
            float closeT = top + dp(6f);
            wristCloseRect.set(closeL - dp(6f), closeT - dp(4f), closeR + dp(6f), closeT + closeSize + dp(4f));
            tempRect.set(closeL, closeT, closeR, closeT + closeSize);
            wristPillPaint.setColor(boardMode.isLight ? 0xDD342617 : 0xDDE4C7AB);
            canvas.drawRoundRect(tempRect, closeSize * 0.5f, closeSize * 0.5f, wristPillPaint);
            canvas.drawText("\u2715", tempRect.centerX(),
                    tempRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) * 0.5f, wristTextPaint);
        } else {
            wristCloseRect.setEmpty();
        }
    }

    private void drawHandle(Canvas canvas, float cx, float cy, float r) {
        canvas.drawCircle(cx, cy, r, selHandleFill);
        canvas.drawCircle(cx, cy, r, selHandleStroke);
    }

    private void drawSticker(Canvas canvas, StickerItem st, boolean live) {
        if (st.drawable == null) return;
        float cx = st.centerX();
        float cy = st.centerY();
        canvas.save();
        if (Math.abs(st.rotation) > 0.01f) {
            canvas.rotate(st.rotation, cx, cy);
        }
        st.drawable.setBounds(
                Math.round(st.x), Math.round(st.y),
                Math.round(st.x + st.width), Math.round(st.y + st.height)
        );
        st.drawable.draw(canvas);
        canvas.restore();
    }

    private void drawBoardPattern(Canvas canvas, float left, float top, float right, float bottom,
                                  int color, float effectiveZoom) {
        patternPaint.setColor(color);
        float step = dotSpacing;
        if (effectiveZoom < 0.25f) step *= 4f;
        else if (effectiveZoom < 0.45f) step *= 2f;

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
            for (float x = startX; x <= right + step; x += step) canvas.drawLine(x, top, x, bottom, patternPaint);
            for (float y = startY; y <= bottom + step; y += step) canvas.drawLine(left, y, right, y, patternPaint);
        } else if (boardPattern == BubblePrefs.BoardPattern.RULED) {
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(Math.max(1.2f, 1.4f / Math.max(0.25f, effectiveZoom)));
            float lineStep = step * 1.25f;
            float startY = (float) Math.floor(top / lineStep) * lineStep;
            for (float y = startY; y <= bottom + lineStep; y += lineStep) canvas.drawLine(left, y, right, y, patternPaint);
        } else if (boardPattern == BubblePrefs.BoardPattern.CORNELL) {
            float vw = Math.max(dp(360f), getWidth());
            float vh = Math.max(dp(640f), getHeight());
            float cueX = vw * 0.27f;
            float summaryY = vh * 0.78f;
            float lineStep = step * 1.25f;
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(Math.max(1.0f, 1.2f / Math.max(0.25f, effectiveZoom)));
            float startY = (float) Math.floor(top / lineStep) * lineStep;
            for (float y = startY; y <= bottom + lineStep; y += lineStep) {
                if (y < summaryY) canvas.drawLine(left, y, right, y, patternPaint);
            }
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
                drawPenStroke(canvas, stroke.penEngine, stroke.lineStyle, stroke.color, stroke.strokeWidth,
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
                drawPaint.setPathEffect(pathEffectForLineStyle(stroke.lineStyle, stroke.strokeWidth));
                canvas.drawLine(stroke.startX, stroke.startY, stroke.endX, stroke.endY, drawPaint);
                drawPaint.setPathEffect(null);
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
                    textPaint.setTypeface(FontRegistry.getTypeface(stroke.fontStyleId, stroke.bold, stroke.italic));
                    textPaint.setColor(stroke.color);
                    textPaint.setTextSize(stroke.strokeWidth);
                    String[] lines = stroke.text.split("\n");
                    textPaint.getFontMetrics(fontMetrics);
                    float lineH = (fontMetrics.descent - fontMetrics.ascent) * 1.15f;
                    for (int i = 0; i < lines.length; i++) {
                        canvas.drawText(lines[i], stroke.startX, stroke.startY + i * lineH, textPaint);
                    }
                }
                break;

            case HAND:
            case LASSO:
                break;
        }
    }

    private BitmapShader getGraphiteShader(int color) {
        int baseColor = scaleColorAlpha(color, 185f / 255f);
        BitmapShader cached = graphiteShaders.get(baseColor);
        if (cached != null) return cached;

        int size = 64;
        if (graphiteMaskBitmap == null) {
            graphiteMaskBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8);
            Random rng = new Random(0xF10A75L);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int v = rng.nextInt(100);
                    int a;
                    if (v < 24) a = 75 + rng.nextInt(50);
                    else if (v < 72) a = 155 + rng.nextInt(70);
                    else a = 220 + rng.nextInt(36);
                    graphiteMaskBitmap.setPixel(x, y, Color.argb(a, 0, 0, 0));
                }
            }
        }
        Bitmap colored = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(colored);
        Paint p = new Paint();
        p.setColor(baseColor);
        c.drawBitmap(graphiteMaskBitmap, 0f, 0f, p);
        BitmapShader shader = new BitmapShader(colored, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        if (graphiteShaders.size() > 16) graphiteShaders.clear();
        graphiteShaders.put(baseColor, shader);
        return shader;
    }

    private DashPathEffect pathEffectForLineStyle(LineStyle lineStyle, float width) {
        if (lineStyle == null || lineStyle == LineStyle.SOLID) return null;
        float w = Math.max(dp(1.5f), width);
        switch (lineStyle) {
            case LONG_DASH:
                return new DashPathEffect(new float[] { w * 4.5f, w * 2.2f }, 0f);
            case SHORT_DASH:
                return new DashPathEffect(new float[] { w * 2.0f, w * 1.8f }, 0f);
            case DOTTED:
                return new DashPathEffect(new float[] { Math.max(1f, w * 0.15f), w * 2.1f }, 0f);
            default:
                return null;
        }
    }

    private void drawPenStroke(Canvas canvas, PenEngine engine, LineStyle lineStyle, int color, float width,
                               Path path, List<TimedPoint> points,
                               float sx, float sy, boolean isDot) {
        if (isDot) {
            fillPaint.setXfermode(null);
            if (engine == PenEngine.PENCIL) {
                fillPaint.setColor(scaleColorAlpha(color, 155f / 255f));
            } else if (engine == PenEngine.BALLPOINT) {
                fillPaint.setColor(scaleColorAlpha(color, 235f / 255f));
            } else {
                fillPaint.setColor(color);
            }
            canvas.drawCircle(sx, sy, width * 0.5f, fillPaint);
            return;
        }

        if (engine == PenEngine.FOUNTAIN && points != null && points.size() >= 2) {
            if (lineStyle != null && lineStyle != LineStyle.SOLID && path != null) {
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setStrokeJoin(Paint.Join.ROUND);
                drawPaint.setColor(color);
                drawPaint.setStrokeWidth(width);
                drawPaint.setPathEffect(pathEffectForLineStyle(lineStyle, width));
                canvas.drawPath(path, drawPaint);
                drawPaint.setPathEffect(null);
            } else {
                drawVariableRibbon(canvas, points, color, false);
            }
            return;
        }

        if (engine == PenEngine.BRUSH && points != null && points.size() >= 2) {
            if (lineStyle != null && lineStyle != LineStyle.SOLID && path != null) {
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setStrokeJoin(Paint.Join.ROUND);
                drawPaint.setColor(color);
                drawPaint.setStrokeWidth(width * 1.15f);
                drawPaint.setPathEffect(pathEffectForLineStyle(lineStyle, width * 1.15f));
                canvas.drawPath(path, drawPaint);
                drawPaint.setPathEffect(null);
            } else {
                drawVariableRibbon(canvas, points, color, true);
            }
            return;
        }

        if (path == null) return;

        if (engine == PenEngine.PENCIL) {
            // Soft velocity-modulated graphite grain using repeating noise BitmapShader
            float avgAlpha = 158f;
            if (points != null && points.size() >= 2) {
                TimedPoint a = points.get(0);
                TimedPoint b = points.get(points.size() - 1);
                float dist = (float) Math.hypot(b.x - a.x, b.y - a.y);
                long dt = Math.max(10L, b.t - a.t);
                float speed = dist / dt;
                avgAlpha = clamp(195f - speed * 52f, 115f, 195f);
            }
            DashPathEffect pEff = pathEffectForLineStyle(lineStyle, width);
            pencilPaint.setShader(getGraphiteShader(color));
            pencilPaint.setAlpha(Math.round(avgAlpha * (Color.alpha(color) / 255f)));
            pencilPaint.setStrokeWidth(width * 1.15f);
            pencilPaint.setPathEffect(pEff);
            canvas.drawPath(path, pencilPaint);
            pencilPaint.setPathEffect(null);
            pencilPaint.setShader(null);

            drawPaint.setPathEffect(pEff);
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            drawPaint.setColor(scaleColorAlpha(color, 0.22f));
            drawPaint.setStrokeWidth(width * 1.55f);
            canvas.drawPath(path, drawPaint);
            drawPaint.setPathEffect(null);
            return;
        }

        if (engine == PenEngine.DASHED) {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            drawPaint.setColor(color);
            drawPaint.setStrokeWidth(width);
            DashPathEffect eff = (lineStyle != null && lineStyle != LineStyle.SOLID)
                    ? pathEffectForLineStyle(lineStyle, width)
                    : new DashPathEffect(new float[] { Math.max(dp(6f), width * 2.4f), Math.max(dp(5f), width * 1.9f) }, 0f);
            drawPaint.setPathEffect(eff);
            canvas.drawPath(path, drawPaint);
            drawPaint.setPathEffect(null);
            return;
        }

        if (engine == PenEngine.FINELINER) {
            DashPathEffect eff = pathEffectForLineStyle(lineStyle, width);
            drawPaint.setPathEffect(eff);
            drawPaint.setStrokeCap(eff != null ? Paint.Cap.ROUND : Paint.Cap.BUTT);
            drawPaint.setStrokeJoin(Paint.Join.MITER);
            drawPaint.setColor(color | 0xFF000000);
            drawPaint.setStrokeWidth(Math.max(1.5f, width * 0.85f));
            canvas.drawPath(path, drawPaint);
            drawPaint.setPathEffect(null);
            drawPaint.setStrokeJoin(Paint.Join.ROUND);
            return;
        }

        // BALLPOINT (0.5mm gel/ballpoint: dense alpha 235, crisp rounded caps)
        drawPaint.setPathEffect(pathEffectForLineStyle(lineStyle, width));
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        drawPaint.setColor(scaleColorAlpha(color, 235f / 255f));
        drawPaint.setStrokeWidth(width);
        canvas.drawPath(path, drawPaint);
        drawPaint.setPathEffect(null);
    }

    /**
     * Renders variable-width polygon ribbon strokes for both FOUNTAIN (sharp 40° calligraphic nib)
     * and BRUSH (expressive soft-feathered felt brush).
     */
    private void drawVariableRibbon(Canvas canvas, List<TimedPoint> pts, int color, boolean softBrush) {
        int n = pts.size();
        if (n < 2) return;

        float[] lx = new float[n];
        float[] ly = new float[n];
        float[] rx = new float[n];
        float[] ry = new float[n];

        for (int i = 0; i < n; i++) {
            TimedPoint p = pts.get(i);
            TimedPoint prev = pts.get(Math.max(0, i - 1));
            TimedPoint next = pts.get(Math.min(n - 1, i + 1));
            float dx = next.x - prev.x;
            float dy = next.y - prev.y;
            float len = (float) Math.hypot(dx, dy);
            float nx = (len > 0.001f) ? (-dy / len) : 0f;
            float ny = (len > 0.001f) ? (dx / len) : 1f;

            float taper = 1.0f;
            if (softBrush) {
                if (i == 0 || i == n - 1) taper = 0.30f;
                else if (i == 1 || i == n - 2) taper = 0.65f;
            } else {
                if (i == 0 || i == n - 1) taper = 0.25f;
                else if (i == 1 || i == n - 2) taper = 0.62f;
            }

            float hw = Math.max(0.45f, p.w * taper * 0.5f);
            lx[i] = p.x + nx * hw;
            ly[i] = p.y + ny * hw;
            rx[i] = p.x - nx * hw;
            ry[i] = p.y - ny * hw;
        }

        ribbonPath.reset();
        ribbonPath.moveTo(lx[0], ly[0]);
        for (int i = 1; i < n - 1; i++) {
            float mx = (lx[i] + lx[i + 1]) * 0.5f;
            float my = (ly[i] + ly[i + 1]) * 0.5f;
            ribbonPath.quadTo(lx[i], ly[i], mx, my);
        }
        ribbonPath.lineTo(lx[n - 1], ly[n - 1]);
        ribbonPath.lineTo(rx[n - 1], ry[n - 1]);
        for (int i = n - 2; i >= 1; i--) {
            float mx = (rx[i] + rx[i - 1]) * 0.5f;
            float my = (ry[i] + ry[i - 1]) * 0.5f;
            ribbonPath.quadTo(rx[i], ry[i], mx, my);
        }
        ribbonPath.lineTo(rx[0], ry[0]);
        ribbonPath.close();

        if (softBrush) {
            brushHaloPaint.setColor(scaleColorAlpha(color, 0.32f));
            canvas.drawPath(ribbonPath, brushHaloPaint);
            ribbonPaint.setColor(scaleColorAlpha(color, 0.90f));
        } else {
            ribbonPaint.setColor(color);
        }
        canvas.drawPath(ribbonPath, ribbonPaint);

        fillPaint.setXfermode(null);
        fillPaint.setColor(softBrush ? scaleColorAlpha(color, 0.85f) : color);
        canvas.drawCircle(pts.get(0).x, pts.get(0).y, Math.max(0.5f, pts.get(0).w * 0.16f), fillPaint);
        canvas.drawCircle(pts.get(n - 1).x, pts.get(n - 1).y, Math.max(0.5f, pts.get(n - 1).w * 0.16f), fillPaint);
    }

    private void drawHighlighterStroke(Canvas canvas, HighlighterEngine engine, int color,
                                       float width, Path path, float sx, float sy,
                                       float ex, float ey, boolean isDot) {
        int hlColor = (Color.alpha(color) >= 255)
                ? scaleColorAlpha(color, DEFAULT_HIGHLIGHTER_ALPHA / 255f)
                : color;
        if (engine == HighlighterEngine.STRAIGHT_UNDERLINE) {
            drawPaint.setStrokeCap(Paint.Cap.SQUARE);
            drawPaint.setColor(hlColor);
            drawPaint.setStrokeWidth(width * 0.85f);
            canvas.drawLine(sx, sy, ex, ey, drawPaint);
            return;
        }
        if (isDot) {
            fillPaint.setXfermode(null);
            fillPaint.setColor(hlColor);
            if (engine == HighlighterEngine.CHISEL) {
                canvas.save();
                canvas.rotate(-24f, sx, sy);
                canvas.drawRect(sx - width * 0.5f, sy - width * 0.28f, sx + width * 0.5f, sy + width * 0.28f, fillPaint);
                canvas.restore();
            } else {
                canvas.drawCircle(sx, sy, width * 0.5f, fillPaint);
            }
            return;
        }
        if (path == null) return;
        drawPaint.setColor(hlColor);
        drawPaint.setStrokeWidth(width);
        drawPaint.setStrokeCap(engine == HighlighterEngine.CHISEL ? Paint.Cap.SQUARE : Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(engine == HighlighterEngine.CHISEL ? Paint.Join.BEVEL : Paint.Join.ROUND);
        canvas.drawPath(path, drawPaint);
    }

    private void drawArrow(Canvas canvas, float sx, float sy, float ex, float ey, int color, float width) {
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setColor(color);
        drawPaint.setStrokeWidth(width);
        canvas.drawLine(sx, sy, ex, ey, drawPaint);

        float dx = ex - sx, dy = ey - sy;
        if (Math.hypot(dx, dy) < minArrowLength) return;
        double angle = Math.atan2(dy, dx);
        float headLen = Math.max(dp(14f), width * 3.1f);
        double wing = Math.toRadians(28);
        float x1 = ex - headLen * (float) Math.cos(angle - wing);
        float y1 = ey - headLen * (float) Math.sin(angle - wing);
        float x2 = ex - headLen * (float) Math.cos(angle + wing);
        float y2 = ey - headLen * (float) Math.sin(angle + wing);
        arrowHeadPath.reset();
        arrowHeadPath.moveTo(x1, y1);
        arrowHeadPath.lineTo(ex, ey);
        arrowHeadPath.lineTo(x2, y2);
        canvas.drawPath(arrowHeadPath, drawPaint);
    }

    private void drawActiveStroke(Canvas canvas) {
        if (touchState != TOUCH_DRAW || activePointerId == MotionEvent.INVALID_POINTER_ID) return;
        float width = getStrokeWidthPx();
        int penColor = getEffectivePenColor();
        if (snappedTool == Tool.LINE) {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setColor(penColor);
            drawPaint.setStrokeWidth(width);
            canvas.drawLine(snapStartX, snapStartY, snapEndX, snapEndY, drawPaint);
            return;
        }
        if (snappedTool == Tool.CIRCLE) {
            drawPaint.setStrokeCap(Paint.Cap.ROUND);
            drawPaint.setColor(penColor);
            drawPaint.setStrokeWidth(width);
            tempRect.set(snapStartX, snapStartY, snapEndX, snapEndY);
            canvas.drawOval(tempRect, drawPaint);
            return;
        }

        switch (currentTool) {
            case PEN:
            case INK_TO_TEXT:
                if (straightenLines && currentTool == Tool.PEN && activeMoved) {
                    drawPaint.setStrokeCap(Paint.Cap.ROUND);
                    drawPaint.setColor(penColor);
                    drawPaint.setStrokeWidth(width);
                    drawPaint.setPathEffect(pathEffectForLineStyle(currentLineStyle, width));
                    canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                    drawPaint.setPathEffect(null);
                } else {
                    drawPenStroke(canvas, penEngine, currentLineStyle, penColor, width,
                            activePath, activePoints, startX, startY, !activeMoved);
                }
                break;

            case HIGHLIGHTER: {
                float hw = getHighlighterWidthPx();
                int hlColor = getEffectiveHighlighterColor();
                if (highlighterEngine == HighlighterEngine.STRAIGHT_UNDERLINE) {
                    float[] snapped = snapOrthogonal(startX, startY, currentX, currentY);
                    drawHighlighterStroke(canvas, highlighterEngine, hlColor, hw,
                            null, startX, startY, snapped[0], snapped[1], false);
                } else {
                    drawHighlighterStroke(canvas, highlighterEngine, hlColor, hw,
                            activePath, startX, startY, currentX, currentY, !activeMoved);
                }
                break;
            }

            case ERASER:
                if (eraserMode == EraserMode.AREA) {
                    float ew = getEraserWidthPx();
                    if (activeMoved && activePath != null) {
                        eraserPaint.setStrokeWidth(ew);
                        canvas.drawPath(activePath, eraserPaint);
                    } else {
                        fillPaint.setXfermode(clearXfermode);
                        canvas.drawCircle(startX, startY, ew * 0.5f, fillPaint);
                        fillPaint.setXfermode(null);
                    }
                }
                break;

            case LINE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(penColor);
                drawPaint.setStrokeWidth(width);
                drawPaint.setPathEffect(pathEffectForLineStyle(currentLineStyle, width));
                canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                drawPaint.setPathEffect(null);
                break;

            case ARROW:
                drawArrow(canvas, startX, startY, currentX, currentY, penColor, width);
                break;

            case CIRCLE:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(penColor);
                drawPaint.setStrokeWidth(width);
                tempRect.set(Math.min(startX, currentX), Math.min(startY, currentY),
                        Math.max(startX, currentX), Math.max(startY, currentY));
                canvas.drawOval(tempRect, drawPaint);
                break;

            case BOX:
                drawPaint.setStrokeCap(Paint.Cap.ROUND);
                drawPaint.setColor(penColor);
                drawPaint.setStrokeWidth(width);
                tempRect.set(Math.min(startX, currentX), Math.min(startY, currentY),
                        Math.max(startX, currentX), Math.max(startY, currentY));
                canvas.drawRoundRect(tempRect, boxCornerRadius, boxCornerRadius, drawPaint);
                break;

            case TEXT:
            case LASSO:
            case HAND:
                break;
        }
    }

    // ==================== TOUCH STATE MACHINE ====================

    private float toWorldX(float sx) { return isLiveMode() ? sx : (sx - panX) / zoomScale; }
    private float toWorldY(float sy) { return isLiveMode() ? sy : (sy - panY) / zoomScale; }
    private float toScreenX(float wx) { return isLiveMode() ? wx : wx * zoomScale + panX; }
    private float toScreenY(float wy) { return isLiveMode() ? wy : wy * zoomScale + panY; }

    private boolean isStylusPriorityBlockingFinger(int toolType) {
        if (!palmGuardEnabled || toolType != MotionEvent.TOOL_TYPE_FINGER) return false;
        return stylusDown || (SystemClock.uptimeMillis() - lastStylusEventTimeMs < STYLUS_PRIORITY_COOLDOWN_MS);
    }

    private boolean isOsCanceledFlagSet(MotionEvent event) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0;
    }

    private boolean isPointerOnWristHandle(float sy) {
        float wrH = getEffectiveWristHeightPx();
        if (wrH <= 0f) return false;
        float top = getHeight() - wrH;
        return sy >= top - dp(8f) && sy <= top + wristHandleHitPx + dp(10f);
    }

    private boolean isPointerInsideWristRest(float sy) {
        float wrH = getEffectiveWristHeightPx();
        return wrH > 0f && sy >= getHeight() - wrH;
    }

    private boolean isSecondaryPalmContact(MotionEvent event, int idx, float sy) {
        if (!wristRestEnabled || isLiveMode()) return false;
        float wrH = getEffectiveWristHeightPx();
        if (wrH <= 0f) return false;
        float top = getHeight() - wrH;
        if (sy >= top) return true;
        if (sy >= top - wristSpillZonePx && activePointerId != MotionEvent.INVALID_POINTER_ID) return true;
        try {
            if (event.getTouchMajor(idx) > palmMajorThresholdPx) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private int countActiveCanvasPointers(MotionEvent event, int[] outFirstTwo) {
        int count = 0;
        int pc = event.getPointerCount();
        for (int i = 0; i < pc; i++) {
            int pid = event.getPointerId(i);
            if (ignoredPalmPointerIds.contains(pid)) continue;
            if (count < 2 && outFirstTwo != null) outFirstTwo[count] = i;
            count++;
        }
        return count;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int actionIdx = event.getActionIndex();
        int actionPid = event.getPointerId(actionIdx);
        int actionToolType = event.getToolType(actionIdx);

        if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
            lastStylusEventTimeMs = SystemClock.uptimeMillis();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                stylusDown = true;
            }
        }

        // Only feed ScaleGestureDetector when we truly have 2+ NON-IGNORED canvas pointers
        int[] activePair = new int[2];
        int activeCanvasCount = countActiveCanvasPointers(event, activePair);
        if (touchState == TOUCH_PAN_ZOOM && !isLiveMode() && activeCanvasCount >= 2) {
            scaleDetector.onTouchEvent(event);
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                cancelTransformAnimator();
                handler.removeCallbacks(holdSnapRunnable);
                if (currentTool == Tool.INK_TO_TEXT) handler.removeCallbacks(inkFlushRunnable);
                snappedTool = null;
                selDirty = false;
                ignoredPalmPointerIds.clear();
                wristResizePointerId = MotionEvent.INVALID_POINTER_ID;

                if (isStylusPriorityBlockingFinger(actionToolType)) {
                    touchState = TOUCH_IDLE;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    return true;
                }

                float sx = event.getX(0);
                float sy = event.getY(0);

                // 0. Built-in Wrist Rest close button, resize handle & palm absorption zone
                if (!isLiveMode() && wristRestEnabled) {
                    if (!wristCloseRect.isEmpty() && wristCloseRect.contains(sx, sy)) {
                        setWristRestEnabled(false);
                        if (wristRestCloseListener != null) {
                            wristRestCloseListener.onWristRestClosed();
                        }
                        touchState = TOUCH_IDLE;
                        activePointerId = MotionEvent.INVALID_POINTER_ID;
                        return true;
                    }
                    if (isPointerOnWristHandle(sy)) {
                        wristResizePointerId = actionPid;
                        wristResizeStartY = sy;
                        wristResizeStartHeight = getEffectiveWristHeightPx();
                        touchState = TOUCH_WRIST_RESIZE;
                        return true;
                    }
                    if (isPointerInsideWristRest(sy)) {
                        ignoredPalmPointerIds.add(actionPid);
                        touchState = TOUCH_IDLE;
                        activePointerId = MotionEvent.INVALID_POINTER_ID;
                        return true;
                    }
                }

                activePointerId = actionPid;
                strokeDownTimeMs = SystemClock.uptimeMillis();
                downScreenX = sx;
                downScreenY = sy;
                startX = toWorldX(downScreenX);
                startY = toWorldY(downScreenY);
                lastX = startX; lastY = startY;
                currentX = startX; currentY = startY;
                activeMoved = false;

                // 1. Check active selection handles first (move / resize / rotate)
                if (hasSelection()) {
                    if (hitRotateHandle(downScreenX, downScreenY)) {
                        pushUndoSnapshot();
                        StickerItem st = stickers.get(selectedStickerIndices.iterator().next());
                        selAnchorWorldX = st.centerX();
                        selAnchorWorldY = st.centerY();
                        selStartRotAngle = (float) Math.toDegrees(Math.atan2(startY - selAnchorWorldY, startX - selAnchorWorldX));
                        selStartStickerRot = st.rotation;
                        touchState = TOUCH_SEL_ROTATE;
                        return true;
                    }
                    if (hitScaleCornerHandle(downScreenX, downScreenY)) {
                        pushUndoSnapshot();
                        selAnchorWorldX = selectionWorldBounds.centerX();
                        selAnchorWorldY = selectionWorldBounds.centerY();
                        selStartDist = Math.max(8f, (float) Math.hypot(startX - selAnchorWorldX, startY - selAnchorWorldY));
                        selLastScaleApplied = 1f;
                        touchState = TOUCH_SEL_SCALE;
                        return true;
                    }
                    if (isInsideSelection(downScreenX, downScreenY)) {
                        pushUndoSnapshot();
                        selDragLastWorldX = startX;
                        selDragLastWorldY = startY;
                        touchState = TOUCH_SEL_MOVE;
                        return true;
                    }
                    clearSelection();
                }

                // 2. Hit-test existing Sticker
                if (currentTool == Tool.LASSO || currentTool == Tool.HAND) {
                    int hitSticker = findStickerAt(startX, startY);
                    if (hitSticker >= 0) {
                        selectSingleSticker(hitSticker);
                        pushUndoSnapshot();
                        selDragLastWorldX = startX;
                        selDragLastWorldY = startY;
                        touchState = TOUCH_SEL_MOVE;
                        return true;
                    }
                }

                // 3. Hand / Pan tool
                if (currentTool == Tool.HAND && !isLiveMode()) {
                    touchState = TOUCH_PAN_ZOOM;
                    prevFocusX = downScreenX;
                    prevFocusY = downScreenY;
                    return true;
                }

                // 4. Text tool (tap existing to select / double-tap to edit, tap empty to place)
                if (currentTool == Tool.TEXT) {
                    int hit = findTextLabelAt(startX, startY);
                    if (hit >= 0) {
                        long now = SystemClock.uptimeMillis();
                        boolean isDoubleTap = (now - lastTapUpTimeMs < DOUBLE_TAP_MS)
                                && Math.hypot(startX - lastTapWorldX, startY - lastTapWorldY) < dp(24f) / Math.max(0.25f, zoomScale);
                        selectSingleStroke(hit, SelectionKind.TEXT_BLOCK);
                        if (isDoubleTap && textEditRequestListener != null) {
                            Stroke tb = strokes.get(hit);
                            textEditRequestListener.onRequestEditText(tb.text != null ? tb.text : "");
                            touchState = TOUCH_IDLE;
                            return true;
                        }
                        pushUndoSnapshot();
                        selDragLastWorldX = startX;
                        selDragLastWorldY = startY;
                        touchState = TOUCH_SEL_MOVE;
                        return true;
                    }
                    touchState = TOUCH_DRAW;
                    return true;
                }

                // 5. Lasso tool
                if (currentTool == Tool.LASSO) {
                    lassoPoints.clear();
                    lassoPoints.add(new PointF(startX, startY));
                    touchState = TOUCH_LASSO_DRAW;
                    startDashAnim();
                    invalidate();
                    return true;
                }

                // 6. Stroke Eraser mode
                if (currentTool == Tool.ERASER && eraserMode == EraserMode.STROKE) {
                    showEraserCursor = true;
                    eraserCursorWorldX = startX;
                    eraserCursorWorldY = startY;
                    strokeEraseSnapshotTaken = false;
                    touchState = TOUCH_STROKE_ERASE;
                    eraseStrokesNear(startX, startY);
                    invalidate();
                    return true;
                }

                // 7. Standard drawing tools
                touchState = TOUCH_DRAW;
                if (currentTool == Tool.ERASER) {
                    showEraserCursor = true;
                    eraserCursorWorldX = startX;
                    eraserCursorWorldY = startY;
                }

                if (isFreehandTool(currentTool) && !isStraightHighlighter()) {
                    activePath = new Path();
                    activePath.moveTo(startX, startY);
                    activePoints.clear();
                    lastSmoothedWidth = getStrokeWidthPx() * 0.85f;
                    activePoints.add(new TimedPoint(startX, startY, event.getEventTime(), lastSmoothedWidth));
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
                if (stylusDown && actionToolType == MotionEvent.TOOL_TYPE_FINGER) return true;
                float py = event.getY(actionIdx);

                // Ignore palm touches resting inside or spilling over the Wrist Rest zone
                if (touchState == TOUCH_WRIST_RESIZE) {
                    ignoredPalmPointerIds.add(actionPid);
                    return true;
                }
                if (wristRestEnabled && !isLiveMode() && isSecondaryPalmContact(event, actionIdx, py)) {
                    ignoredPalmPointerIds.add(actionPid);
                    return true;
                }

                // If previous state was idle (e.g., palm landed first in Wrist Rest, now finger draws above!)
                if (touchState == TOUCH_IDLE && !isLiveMode() && wristRestEnabled) {
                    if (isPointerOnWristHandle(py)) {
                        wristResizePointerId = actionPid;
                        wristResizeStartY = py;
                        wristResizeStartHeight = getEffectiveWristHeightPx();
                        touchState = TOUCH_WRIST_RESIZE;
                        return true;
                    }
                    activePointerId = actionPid;
                    strokeDownTimeMs = SystemClock.uptimeMillis();
                    downScreenX = event.getX(actionIdx);
                    downScreenY = py;
                    startX = toWorldX(downScreenX);
                    startY = toWorldY(downScreenY);
                    lastX = startX; lastY = startY;
                    currentX = startX; currentY = startY;
                    activeMoved = false;
                    touchState = TOUCH_DRAW;
                    if (isFreehandTool(currentTool) && !isStraightHighlighter()) {
                        activePath = new Path();
                        activePath.moveTo(startX, startY);
                        activePoints.clear();
                        lastSmoothedWidth = getStrokeWidthPx() * 0.85f;
                        activePoints.add(new TimedPoint(startX, startY, event.getEventTime(), lastSmoothedWidth));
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
                    }
                    invalidate();
                    return true;
                }

                handler.removeCallbacks(holdSnapRunnable);
                if (isLiveMode()) return true;

                // Re-count ONLY non-ignored canvas pointers before entering PAN_ZOOM
                activeCanvasCount = countActiveCanvasPointers(event, activePair);
                if (activeCanvasCount < 2) return true;

                if (touchState == TOUCH_DRAW) {
                    long elapsed = SystemClock.uptimeMillis() - strokeDownTimeMs;
                    int aIdx = event.findPointerIndex(activePointerId);
                    float movedDist = (aIdx >= 0)
                            ? (float) Math.hypot(event.getX(aIdx) - downScreenX, event.getY(aIdx) - downScreenY)
                            : 0f;
                    if (elapsed < PINCH_CANCEL_WINDOW_MS || movedDist < pinchCancelDistPx) {
                        cancelActiveStroke();
                    } else if (currentTool != Tool.TEXT) {
                        commitActiveStroke();
                    }
                }

                showEraserCursor = false;
                touchState = TOUCH_PAN_ZOOM;
                panPointerIdA = event.getPointerId(activePair[0]);
                panPointerIdB = event.getPointerId(activePair[1]);
                prevFocusX = (event.getX(activePair[0]) + event.getX(activePair[1])) * 0.5f;
                prevFocusY = (event.getY(activePair[0]) + event.getY(activePair[1])) * 0.5f;
                scaleDetector.onTouchEvent(event);
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (touchState == TOUCH_WRIST_RESIZE) {
                    int idx = event.findPointerIndex(wristResizePointerId);
                    if (idx >= 0) {
                        float delta = wristResizeStartY - event.getY(idx);
                        float maxPx = getHeight() > 0 ? Math.max(wristMinHeightPx, getHeight() * 0.55f) : dp(380f);
                        wristRestHeightPx = clamp(wristResizeStartHeight + delta, wristMinHeightPx, maxPx);
                        invalidate();
                    }
                    return true;
                }

                if (touchState == TOUCH_PAN_ZOOM) {
                    if (isLiveMode()) return true;
                    if (activeCanvasCount >= 2) {
                        int i0 = activePair[0];
                        int i1 = activePair[1];
                        float fx = (event.getX(i0) + event.getX(i1)) * 0.5f;
                        float fy = (event.getY(i0) + event.getY(i1)) * 0.5f;
                        if (selectionKind != SelectionKind.LASSO) {
                            panX += (fx - prevFocusX);
                            panY += (fy - prevFocusY);
                        }
                        prevFocusX = fx;
                        prevFocusY = fy;
                        notifyTransformChanged();
                        invalidate();
                    } else if (currentTool == Tool.HAND) {
                        int idx = event.findPointerIndex(activePointerId);
                        if (idx >= 0 && !ignoredPalmPointerIds.contains(activePointerId)) {
                            float sx = event.getX(idx), sy = event.getY(idx);
                            panX += (sx - prevFocusX); panY += (sy - prevFocusY);
                            prevFocusX = sx; prevFocusY = sy;
                            notifyTransformChanged();
                            invalidate();
                        }
                    }
                    return true;
                }

                int idx = event.findPointerIndex(activePointerId);
                if (idx < 0 || ignoredPalmPointerIds.contains(activePointerId)) return true;
                float sx = event.getX(idx), sy = event.getY(idx);
                float wx = toWorldX(sx), wy = toWorldY(sy);

                if (touchState == TOUCH_SEL_MOVE) {
                    if (Math.hypot(sx - downScreenX, sy - downScreenY) > dp(3f)) selDirty = true;
                    applyMove(wx - selDragLastWorldX, wy - selDragLastWorldY);
                    selDragLastWorldX = wx;
                    selDragLastWorldY = wy;
                    notifySelectionChanged();
                    invalidate();
                    return true;
                }

                if (touchState == TOUCH_SEL_SCALE) {
                    selDirty = true;
                    float dist = Math.max(8f, (float) Math.hypot(wx - selAnchorWorldX, wy - selAnchorWorldY));
                    float totalScale = dist / selStartDist;
                    float deltaFactor = totalScale / selLastScaleApplied;
                    if (Float.isFinite(deltaFactor) && deltaFactor > 0.2f && deltaFactor < 5f) {
                        applyScaleAround(selAnchorWorldX, selAnchorWorldY, deltaFactor);
                        selLastScaleApplied = totalScale;
                        recomputeSelectionBounds();
                        notifySelectionChanged();
                        invalidate();
                    }
                    return true;
                }

                if (touchState == TOUCH_SEL_ROTATE) {
                    selDirty = true;
                    if (!selectedStickerIndices.isEmpty()) {
                        StickerItem st = stickers.get(selectedStickerIndices.iterator().next());
                        float ang = (float) Math.toDegrees(Math.atan2(wy - selAnchorWorldY, wx - selAnchorWorldX));
                        st.rotation = selStartStickerRot + (ang - selStartRotAngle);
                        invalidate();
                    }
                    return true;
                }

                if (touchState == TOUCH_LASSO_DRAW) {
                    lassoPoints.add(new PointF(wx, wy));
                    invalidate();
                    return true;
                }

                if (touchState == TOUCH_STROKE_ERASE) {
                    eraserCursorWorldX = wx;
                    eraserCursorWorldY = wy;
                    eraseStrokesNear(wx, wy);
                    invalidate();
                    return true;
                }

                if (touchState != TOUCH_DRAW) return true;
                if (snappedTool != null) return true;

                if (currentTool == Tool.ERASER) {
                    eraserCursorWorldX = wx;
                    eraserCursorWorldY = wy;
                }

                if (isFreehandTool(currentTool) && !isStraightHighlighter()) {
                    int hist = event.getHistorySize();
                    for (int h = 0; h < hist; h++) {
                        appendFreehandPoint(event.getHistoricalX(idx, h),
                                event.getHistoricalY(idx, h), event.getHistoricalEventTime(h));
                    }
                    appendFreehandPoint(sx, sy, event.getEventTime());
                } else {
                    if (Math.hypot(wx - startX, wy - startY) >= 2.0f) activeMoved = true;
                    currentX = wx;
                    currentY = wy;
                }
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    stylusDown = false;
                    lastStylusEventTimeMs = SystemClock.uptimeMillis();
                }
                ignoredPalmPointerIds.remove(actionPid);

                if (touchState == TOUCH_WRIST_RESIZE && actionPid == wristResizePointerId) {
                    wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
                    touchState = TOUCH_IDLE;
                    if (wristRestHeightChangeListener != null) {
                        wristRestHeightChangeListener.onWristRestHeightChanged(getWristRestHeightDp());
                    }
                    return true;
                }

                boolean osCanceled = isOsCanceledFlagSet(event);
                if (touchState == TOUCH_DRAW && actionPid == activePointerId) {
                    handler.removeCallbacks(holdSnapRunnable);
                    if (osCanceled && activeScreenLength <= cancelCommitMinLenPx) {
                        cancelActiveStroke();
                    } else {
                        currentX = toWorldX(event.getX(actionIdx));
                        currentY = toWorldY(event.getY(actionIdx));
                        commitActiveStroke();
                    }
                    touchState = TOUCH_IDLE;
                    showEraserCursor = false;
                    return true;
                }

                if (touchState == TOUCH_PAN_ZOOM) {
                    int remCount = 0;
                    int[] rem = new int[2];
                    int pc = event.getPointerCount();
                    for (int i = 0; i < pc; i++) {
                        if (i == actionIdx) continue;
                        int pid = event.getPointerId(i);
                        if (ignoredPalmPointerIds.contains(pid)) continue;
                        if (remCount < 2) rem[remCount] = i;
                        remCount++;
                    }
                    if (remCount >= 2) {
                        prevFocusX = (event.getX(rem[0]) + event.getX(rem[1])) * 0.5f;
                        prevFocusY = (event.getY(rem[0]) + event.getY(rem[1])) * 0.5f;
                    } else {
                        panPointerIdA = MotionEvent.INVALID_POINTER_ID;
                        panPointerIdB = MotionEvent.INVALID_POINTER_ID;
                        if (currentTool != Tool.HAND) touchState = TOUCH_IDLE;
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                handler.removeCallbacks(holdSnapRunnable);
                if (actionToolType == MotionEvent.TOOL_TYPE_STYLUS) {
                    stylusDown = false;
                    lastStylusEventTimeMs = SystemClock.uptimeMillis();
                }
                ignoredPalmPointerIds.clear();
                showEraserCursor = false;

                if (touchState == TOUCH_WRIST_RESIZE) {
                    wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
                    if (wristRestHeightChangeListener != null) {
                        wristRestHeightChangeListener.onWristRestHeightChanged(getWristRestHeightDp());
                    }
                } else if (touchState == TOUCH_SEL_MOVE || touchState == TOUCH_SEL_SCALE || touchState == TOUCH_SEL_ROTATE) {
                    if (!selDirty && !undoStack.isEmpty()) {
                        undoStack.pop();
                    } else if (selDirty) {
                        redoStack.clear();
                        notifyHistoryChanged();
                        notifyContentChanged();
                    }
                    lastTapUpTimeMs = SystemClock.uptimeMillis();
                    lastTapWorldX = startX;
                    lastTapWorldY = startY;
                    selDirty = false;
                    notifySelectionChanged();
                } else if (touchState == TOUCH_LASSO_DRAW) {
                    finalizeLassoSelection();
                } else if (touchState == TOUCH_STROKE_ERASE) {
                    if (strokeEraseSnapshotTaken) {
                        redoStack.clear();
                        notifyHistoryChanged();
                        notifyContentChanged();
                    }
                    strokeEraseSnapshotTaken = false;
                } else if (touchState == TOUCH_DRAW) {
                    if (currentTool == Tool.TEXT) {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID && textPlaceRequestListener != null) {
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
                panPointerIdA = MotionEvent.INVALID_POINTER_ID;
                panPointerIdB = MotionEvent.INVALID_POINTER_ID;
                wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
                stylusDown = false;
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(holdSnapRunnable);
                showEraserCursor = false;
                // Commit meaningful in-progress stroke above Wrist Rest instead of wiping writing
                if (touchState == TOUCH_DRAW && currentTool != Tool.TEXT
                        && activePointerId != MotionEvent.INVALID_POINTER_ID
                        && activeScreenLength > cancelCommitMinLenPx) {
                    commitActiveStroke();
                } else {
                    cancelActiveStroke();
                }
                ignoredPalmPointerIds.clear();
                touchState = TOUCH_IDLE;
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                panPointerIdA = MotionEvent.INVALID_POINTER_ID;
                panPointerIdB = MotionEvent.INVALID_POINTER_ID;
                wristResizePointerId = MotionEvent.INVALID_POINTER_ID;
                stylusDown = false;
                invalidate();
                return true;
            }

            default:
                return super.onTouchEvent(event);
        }
    }

    // ==================== CALLIGRAPHIC FOUNTAIN, BRUSH & FREEHAND SAMPLING ====================

    private void appendFreehandPoint(float sx, float sy, long eventTime) {
        float wx = toWorldX(sx);
        float wy = toWorldY(sy);
        float segScreenDist = (float) Math.hypot(sx - lastSampleScreenX, sy - lastSampleScreenY);

        if (segScreenDist >= 1.2f && activePath != null) {
            float dx = wx - lastX;
            float dy = wy - lastY;
            float worldDist = (float) Math.hypot(dx, dy);
            long prevT = activePoints.isEmpty() ? eventTime : activePoints.get(activePoints.size() - 1).t;
            long dt = Math.max(2L, eventTime - prevT);
            float velocity = worldDist / dt;

            float targetW;
            if (penEngine == PenEngine.BRUSH) {
                // Soft felt/calligraphy brush: expressive bounce 0.45x (fast) to 2.2x (slow)
                float velFactor = clamp(2.2f - velocity * 1.15f, 0.45f, 2.2f);
                targetW = getStrokeWidthPx() * velFactor;
            } else {
                // Fountain calligraphic nib: bold 1.85x downstrokes down to 0.25x razor hairlines at 40°
                float velFactor = clamp(1.65f - velocity * 0.85f, 0.30f, 1.65f);
                double strokeAngle = Math.atan2(dy, dx);
                float nibFactor = 0.55f + 0.62f * (float) Math.abs(Math.sin(strokeAngle - NIB_ANGLE_RAD));
                targetW = clamp(getStrokeWidthPx() * velFactor * nibFactor,
                        getStrokeWidthPx() * 0.25f, getStrokeWidthPx() * 1.85f);
            }
            lastSmoothedWidth = 0.68f * lastSmoothedWidth + 0.32f * targetW;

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
            activePoints.add(new TimedPoint(wx, wy, Math.max(prevT, eventTime), lastSmoothedWidth));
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

    private void eraseStrokesNear(float wx, float wy) {
        float tol = Math.max(dp(12f) / Math.max(0.25f, zoomScale), getStrokeWidthPx() * 2f);
        boolean erasedAny = false;
        for (int i = strokes.size() - 1; i >= 0; i--) {
            if (strokeHitTest(strokes.get(i), wx, wy, tol)) {
                if (!strokeEraseSnapshotTaken) {
                    pushUndoSnapshot();
                    strokeEraseSnapshotTaken = true;
                }
                strokes.remove(i);
                erasedAny = true;
            }
        }
        if (erasedAny) invalidate();
    }

    private boolean strokeHitTest(Stroke s, float wx, float wy, float tol) {
        if (s.tool == Tool.ERASER) return false;
        if (s.tool == Tool.TEXT) {
            computeTextBounds(s, tempRect);
            tempRect.inset(-tol, -tol);
            return tempRect.contains(wx, wy);
        }
        if (s.points != null && !s.points.isEmpty()) {
            for (TimedPoint tp : s.points) {
                if (Math.hypot(tp.x - wx, tp.y - wy) <= tol + s.strokeWidth * 0.5f) return true;
            }
            return false;
        }
        return pointToSegmentDist(wx, wy, s.startX, s.startY, s.endX, s.endY) <= tol + s.strokeWidth * 0.5f;
    }

    private static float pointToSegmentDist(float px, float py, float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1;
        float lenSq = dx * dx + dy * dy;
        if (lenSq < 0.001f) return (float) Math.hypot(px - x1, py - y1);
        float t = clamp(((px - x1) * dx + (py - y1) * dy) / lenSq, 0f, 1f);
        return (float) Math.hypot(px - (x1 + t * dx), py - (y1 + t * dy));
    }

    // ==================== LASSO HIT TEST & SELECTION HANDLES ====================

    private void finalizeLassoSelection() {
        selectedStrokeIndices.clear();
        selectedStickerIndices.clear();
        if (lassoPoints.size() < 4) {
            clearSelection();
            return;
        }
        for (int i = 0; i < strokes.size(); i++) {
            Stroke s = strokes.get(i);
            if (s.tool == Tool.ERASER) continue;
            if (s.tool == Tool.TEXT) {
                computeTextBounds(s, tempRect);
                if (isPointInPolygon(tempRect.centerX(), tempRect.centerY(), lassoPoints)) {
                    selectedStrokeIndices.add(i);
                }
            } else if (s.points != null && !s.points.isEmpty()) {
                int inside = 0;
                int step = Math.max(1, s.points.size() / 12);
                int total = 0;
                for (int j = 0; j < s.points.size(); j += step) {
                    TimedPoint tp = s.points.get(j);
                    total++;
                    if (isPointInPolygon(tp.x, tp.y, lassoPoints)) inside++;
                }
                if (total > 0 && inside * 2 >= total) selectedStrokeIndices.add(i);
            } else {
                float mx = (s.startX + s.endX) * 0.5f;
                float my = (s.startY + s.endY) * 0.5f;
                if (isPointInPolygon(mx, my, lassoPoints)) selectedStrokeIndices.add(i);
            }
        }
        for (int i = 0; i < stickers.size(); i++) {
            StickerItem st = stickers.get(i);
            if (isPointInPolygon(st.centerX(), st.centerY(), lassoPoints)) {
                selectedStickerIndices.add(i);
            }
        }
        lassoPoints.clear();
        lassoPath.reset();

        if (!selectedStrokeIndices.isEmpty() || !selectedStickerIndices.isEmpty()) {
            selectionKind = SelectionKind.LASSO;
            recomputeSelectionBounds();
            startDashAnim();
            notifySelectionChanged();
        } else {
            clearSelection();
        }
    }

    private static boolean isPointInPolygon(float px, float py, List<PointF> poly) {
        boolean inside = false;
        int n = poly.size();
        for (int i = 0, j = n - 1; i < n; j = i++) {
            PointF a = poly.get(i), b = poly.get(j);
            boolean intersect = ((a.y > py) != (b.y > py))
                    && (px < (b.x - a.x) * (py - a.y) / (b.y - a.y + 0.0001f) + a.x);
            if (intersect) inside = !inside;
        }
        return inside;
    }

    private void recomputeSelectionBounds() {
        selectionWorldBounds.setEmpty();
        boolean first = true;
        for (int idx : selectedStrokeIndices) {
            if (idx < 0 || idx >= strokes.size()) continue;
            computeStrokeBounds(strokes.get(idx), tempRect);
            if (tempRect.isEmpty()) continue;
            if (first) { selectionWorldBounds.set(tempRect); first = false; }
            else selectionWorldBounds.union(tempRect);
        }
        for (int idx : selectedStickerIndices) {
            if (idx < 0 || idx >= stickers.size()) continue;
            StickerItem st = stickers.get(idx);
            tempRect.set(st.x, st.y, st.x + st.width, st.y + st.height);
            if (first) { selectionWorldBounds.set(tempRect); first = false; }
            else selectionWorldBounds.union(tempRect);
        }
    }

    private boolean hitScaleCornerHandle(float sx, float sy) {
        if (!hasSelection() || selectionWorldBounds.isEmpty()) return false;
        float l = toScreenX(selectionWorldBounds.left) - dp(6f);
        float t = toScreenY(selectionWorldBounds.top) - dp(6f);
        float r = toScreenX(selectionWorldBounds.right) + dp(6f);
        float b = toScreenY(selectionWorldBounds.bottom) + dp(6f);
        float tol = dp(18f);
        if (selectionKind == SelectionKind.TEXT_BLOCK) {
            return Math.hypot(sx - r, sy - b) <= tol;
        }
        return Math.hypot(sx - l, sy - t) <= tol
                || Math.hypot(sx - r, sy - t) <= tol
                || Math.hypot(sx - l, sy - b) <= tol
                || Math.hypot(sx - r, sy - b) <= tol;
    }

    private boolean hitRotateHandle(float sx, float sy) {
        if (selectionKind != SelectionKind.STICKER || selectionWorldBounds.isEmpty()) return false;
        float rx = (toScreenX(selectionWorldBounds.left) + toScreenX(selectionWorldBounds.right)) * 0.5f;
        float ry = toScreenY(selectionWorldBounds.top) - dp(30f);
        return Math.hypot(sx - rx, sy - ry) <= dp(18f);
    }

    private boolean isInsideSelection(float sx, float sy) {
        if (!hasSelection() || selectionWorldBounds.isEmpty()) return false;
        float pad = dp(10f);
        return sx >= toScreenX(selectionWorldBounds.left) - pad
                && sx <= toScreenX(selectionWorldBounds.right) + pad
                && sy >= toScreenY(selectionWorldBounds.top) - pad
                && sy <= toScreenY(selectionWorldBounds.bottom) + pad;
    }

    private int findStickerAt(float wx, float wy) {
        for (int i = stickers.size() - 1; i >= 0; i--) {
            StickerItem st = stickers.get(i);
            if (wx >= st.x && wx <= st.x + st.width && wy >= st.y && wy <= st.y + st.height) {
                return i;
            }
        }
        return -1;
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

    private void computeStrokeBounds(Stroke s, RectF out) {
        if (s.tool == Tool.TEXT) {
            computeTextBounds(s, out);
            return;
        }
        if (s.points != null && !s.points.isEmpty()) {
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (TimedPoint tp : s.points) {
                if (tp.x < minX) minX = tp.x;
                if (tp.x > maxX) maxX = tp.x;
                if (tp.y < minY) minY = tp.y;
                if (tp.y > maxY) maxY = tp.y;
            }
            float pad = s.strokeWidth * 0.6f;
            out.set(minX - pad, minY - pad, maxX + pad, maxY + pad);
        } else {
            float pad = s.strokeWidth * 0.6f;
            out.set(Math.min(s.startX, s.endX) - pad, Math.min(s.startY, s.endY) - pad,
                    Math.max(s.startX, s.endX) + pad, Math.max(s.startY, s.endY) + pad);
        }
    }

    private void computeTextBounds(Stroke s, RectF out) {
        textPaint.setTypeface(FontRegistry.getTypeface(s.fontStyleId, s.bold, s.italic));
        textPaint.setTextSize(s.strokeWidth);
        textPaint.getFontMetrics(fontMetrics);
        String[] lines = (s.text != null ? s.text : "").split("\n");
        float maxW = 0f;
        for (String line : lines) {
            float lw = textPaint.measureText(line);
            if (lw > maxW) maxW = lw;
        }
        float lineH = (fontMetrics.descent - fontMetrics.ascent) * 1.15f;
        out.set(s.startX, s.startY + fontMetrics.ascent,
                s.startX + Math.max(dp(24f), maxW),
                s.startY + fontMetrics.descent + Math.max(0, lines.length - 1) * lineH);
    }

    private RectF computeContentBounds() {
        RectF bounds = new RectF();
        boolean first = true;
        for (Stroke s : strokes) {
            if (s.tool == Tool.ERASER) continue;
            computeStrokeBounds(s, tempRect);
            if (tempRect.isEmpty()) continue;
            if (first) { bounds.set(tempRect); first = false; }
            else bounds.union(tempRect);
        }
        for (StickerItem st : stickers) {
            tempRect.set(st.x, st.y, st.x + st.width, st.y + st.height);
            if (first) { bounds.set(tempRect); first = false; }
            else bounds.union(tempRect);
        }
        return bounds;
    }

    private void startDashAnim() {
        handler.removeCallbacks(dashAnimRunnable);
        handler.postDelayed(dashAnimRunnable, 48L);
    }

    // ==================== HOLD TO SNAP & COMMIT ====================

    private void attemptHoldToSnap() {
        if (touchState != TOUCH_DRAW || currentTool != Tool.PEN
                || activePointerId == MotionEvent.INVALID_POINTER_ID
                || snappedTool != null || activeScreenLength < holdMinStrokePx
                || activeSamples.size() < 6) return;

        PointF first = activeSamples.get(0);
        PointF last = activeSamples.get(activeSamples.size() - 1);
        float dx = last.x - first.x, dy = last.y - first.y;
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
                snapStartX = first.x; snapStartY = first.y; snapEndX = last.x; snapEndY = last.y;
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
        float bw = maxX - minX, bh = maxY - minY;
        float maxDim = Math.max(bw, bh);
        if (bw > 10f && bh > 10f && chordLen <= maxDim * 0.35f) {
            float cx = (minX + maxX) * 0.5f, cy = (minY + maxY) * 0.5f;
            float rx = bw * 0.5f, ry = bh * 0.5f;
            double errSum = 0.0;
            for (PointF p : activeSamples) {
                double nx = (p.x - cx) / rx, ny = (p.y - cy) / ry;
                errSum += Math.abs(Math.sqrt(nx * nx + ny * ny) - 1.0);
            }
            if ((errSum / activeSamples.size()) <= 0.24) {
                snappedTool = Tool.CIRCLE;
                snapStartX = minX; snapStartY = minY; snapEndX = maxX; snapEndY = maxY;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
            }
        }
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
        int inkColor = getEffectivePenColor();

        if (snappedTool == Tool.LINE || snappedTool == Tool.CIRCLE) {
            newStroke = new Stroke(snappedTool, penEngine, highlighterEngine,
                    inkColor, getStrokeWidthPx(), null, null,
                    snapStartX, snapStartY, snapEndX, snapEndY, false, null);
        } else if (straightenLines && currentTool == Tool.PEN && activeMoved) {
            newStroke = new Stroke(Tool.LINE, penEngine, highlighterEngine,
                    inkColor, getStrokeWidthPx(), null, null,
                    startX, startY, currentX, currentY, false, null);
        } else if (isStraightHighlighter() && activeMoved) {
            float[] snapped = snapOrthogonal(startX, startY, currentX, currentY);
            newStroke = new Stroke(Tool.HIGHLIGHTER, penEngine, highlighterEngine,
                    getEffectiveHighlighterColor(), getHighlighterWidthPx(), null, null,
                    startX, startY, snapped[0], snapped[1], false, null);
        } else if (isFreehandTool(currentTool)) {
            float width;
            int color;
            if (currentTool == Tool.ERASER) {
                width = getEraserWidthPx();
                color = 0;
            } else if (currentTool == Tool.HIGHLIGHTER) {
                width = getHighlighterWidthPx();
                color = getEffectiveHighlighterColor();
            } else {
                width = getStrokeWidthPx();
                color = inkColor;
            }
            if (!activeMoved || activePath == null) {
                newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                        color, width, null, new ArrayList<>(activePoints),
                        startX, startY, startX, startY, true, null);
            } else {
                activePath.lineTo(currentX, currentY);
                newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                        color, width, activePath, new ArrayList<>(activePoints),
                        0f, 0f, 0f, 0f, false, null);
            }
        } else if (activeMoved && currentTool != Tool.TEXT && currentTool != Tool.HAND && currentTool != Tool.LASSO) {
            newStroke = new Stroke(currentTool, penEngine, highlighterEngine,
                    inkColor, getStrokeWidthPx(), null, null,
                    startX, startY, currentX, currentY, false, null);
        }

        if (newStroke != null && (newStroke.tool == Tool.PEN || newStroke.tool == Tool.LINE)) {
            newStroke.lineStyle = currentLineStyle;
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
                if (inkBufferListener != null) inkBufferListener.onInkBufferUpdated(true);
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

    // ==================== UNDO / REDO SNAPSHOTS ====================

    private Snapshot captureSnapshot() {
        List<Stroke> sc = new ArrayList<>(strokes.size());
        for (Stroke s : strokes) sc.add(s.copy());
        List<StickerData> skc = new ArrayList<>(stickers.size());
        for (StickerItem st : stickers) {
            skc.add(new StickerData(st.id, st.path, st.x, st.y, st.width, st.height, st.rotation));
        }
        return new Snapshot(sc, skc);
    }

    private void restoreSnapshot(Snapshot snap) {
        strokes.clear();
        strokes.addAll(snap.strokes);
        for (StickerItem old : stickers) old.stopAnimation();
        stickers.clear();
        for (StickerData d : snap.stickers) {
            stickers.add(new StickerItem(d.id, d.path, d.x, d.y, d.w, d.h, d.rot));
        }
    }

    private void pushUndoSnapshot() {
        undoStack.push(captureSnapshot());
        while (undoStack.size() > MAX_UNDO_STEPS) undoStack.removeLast();
    }

    // ==================== HELPERS ====================

    private static Path buildSmoothPath(List<TimedPoint> pts) {
        if (pts == null || pts.isEmpty()) return null;
        Path p = new Path();
        p.moveTo(pts.get(0).x, pts.get(0).y);
        for (int i = 1; i < pts.size(); i++) {
            TimedPoint prev = pts.get(i - 1), cur = pts.get(i);
            p.quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f);
        }
        TimedPoint last = pts.get(pts.size() - 1);
        p.lineTo(last.x, last.y);
        return p;
    }

    private float[] snapOrthogonal(float sx, float sy, float ex, float ey) {
        return Math.abs(ex - sx) >= Math.abs(ey - sy) ? new float[] { ex, sy } : new float[] { sx, ey };
    }

    private boolean isStraightHighlighter() {
        return currentTool == Tool.HIGHLIGHTER && highlighterEngine == HighlighterEngine.STRAIGHT_UNDERLINE;
    }

    private void resetLiveIdentityTransform() {
        cancelTransformAnimator();
        zoomScale = 1.0f; panX = 0f; panY = 0f;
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

    private void notifyTransformChanged() {
        if (transformChangeListener != null) {
            boolean modified = !isLiveMode() && (Math.abs(zoomScale - 1.0f) > 0.01f
                    || Math.abs(panX) > 6f || Math.abs(panY) > 6f);
            transformChangeListener.onTransformChanged(getZoomPercent(), modified);
        }
    }

    private void notifyHistoryChanged() {
        if (historyChangeListener != null) {
            historyChangeListener.onHistoryChanged(!undoStack.isEmpty(), !redoStack.isEmpty());
        }
    }

    private void notifyContentChanged() {
        if (contentChangedListener != null) contentChangedListener.onContentChanged();
    }

    private void notifySelectionChanged() {
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectionKind, getSelectionScreenBounds());
        }
    }

    private void runOnUi(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) action.run();
        else handler.post(action);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
