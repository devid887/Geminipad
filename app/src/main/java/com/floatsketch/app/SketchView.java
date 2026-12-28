package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Custom Canvas drawing workspace supporting:
 * - 6 boards: LIVE (transparent), WARM_PAPER, MATTE_SLATE, CHALKBOARD, BLUEPRINT, PURE_WHITE
 * - 4 patterns: NONE, DOTS, GRAPH, RULED
 * - 2400x3200 virtual zoomable/pannable workspace (0.5x–4.0x) on non-Live boards
 *   with inverse Matrix coordinate mapping and stray-dot pinch cancellation
 * - Tools: PEN, HIGHLIGHTER (alpha 95), ARROW, LINE, CIRCLE, BOX, ERASER
 * - 10 curated studio ink swatches & 4 stroke weights (XS/S/M/L)
 * - Smart auto-crop PNG export in virtual coordinates & transparent ink-only export
 */
public class SketchView extends View {

    public enum Tool {
        PEN,
        HIGHLIGHTER,
        ARROW,
        LINE,
        CIRCLE,
        BOX,
        ERASER
    }

    public interface OnHistoryChangeListener {
        void onHistoryChanged(boolean canUndo, boolean canRedo);
    }

    public interface OnTransformChangeListener {
        void onTransformChanged(int zoomPercent, boolean isModified);
    }

    public static final float VIRTUAL_WIDTH = 2400f;
    public static final float VIRTUAL_HEIGHT = 3200f;
    public static final float MIN_ZOOM = 0.5f;
    public static final float MAX_ZOOM = 4.0f;

    public static final int[] INK_COLORS = new int[] {
            0xFFF2EFE9, // Chalk Bone
            0xFF18181B, // Ink Charcoal
            0xFF7EB087, // Sage
            0xFF5BC0EB, // Sky Cyan
            0xFFE9B872, // Warm Amber
            0xFFE06D61, // Coral
            0xFFA78BFA, // Soft Violet
            0xFF6096BA, // Steel Blue
            0xFFFDE047, // Highlighter Lemon
            0xFFE5989B  // Dusty Rose
    };

    public static final int HIGHLIGHTER_ALPHA = 95;
    public static final float[] THICKNESS_VALUES = new float[] { 3f, 6f, 10f, 16f };
    public static final String[] THICKNESS_LABELS = new String[] { "XS", "S", "M", "L" };

    private static final int MAX_UNDO_STEPS = 60;
    private static final float CROP_PADDING_DP = 32f;
    private static final long PINCH_CANCEL_WINDOW_MS = 80L;

    private static final class Stroke {
        final Tool tool;
        final int color;
        final float strokeWidth;
        final Path path;
        final float startX;
        final float startY;
        final float endX;
        final float endY;
        final boolean isDot;

        Stroke(Tool tool, int color, float strokeWidth, Path path,
               float startX, float startY, float endX, float endY, boolean isDot) {
            this.tool = tool;
            this.color = color;
            this.strokeWidth = strokeWidth;
            this.path = path;
            this.startX = startX;
            this.startY = startY;
            this.endX = endX;
            this.endY = endY;
            this.isDot = isDot;
        }
    }

    private final List<Stroke> strokes = new ArrayList<>();
    private final Deque<List<Stroke>> undoStack = new ArrayDeque<>();
    private final Deque<List<Stroke>> redoStack = new ArrayDeque<>();

    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eraserPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint patternPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PorterDuffXfermode clearXfermode = new PorterDuffXfermode(PorterDuff.Mode.CLEAR);
    private final Path arrowHeadPath = new Path();
    private final RectF tempRect = new RectF();

    // Zoom & pan matrix (used on non-Live boards)
    private final Matrix displayMatrix = new Matrix();
    private final Matrix inverseMatrix = new Matrix();
    private final float[] ptScratch = new float[2];
    private final ScaleGestureDetector scaleDetector;

    private float zoomScale = 1.0f;
    private float panX = 0f;
    private float panY = 0f;
    private float defaultPanX = 0f;
    private float defaultPanY = 0f;
    private boolean transformInitialized = false;

    private final float dotSpacing;
    private final float dotRadius;
    private final float minArrowLength;
    private final float boxCornerRadius;
    private final float cropPaddingPx;
    private final float pinchCancelDistPx;

    private BubblePrefs.BoardMode boardMode = BubblePrefs.BoardMode.LIVE;
    private BubblePrefs.BoardPattern boardPattern = BubblePrefs.BoardPattern.DOTS;
    private Tool currentTool = Tool.PEN;
    private int selectedSwatchIndex = 0; // Chalk Bone default on dark/live boards
    private int thicknessIndex = 1; // S (6f)

    private OnHistoryChangeListener historyChangeListener;
    private OnTransformChangeListener transformChangeListener;

    // Active single-finger stroke state
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private long strokeDownTimeMs = 0L;
    private float downScreenX = 0f;
    private float downScreenY = 0f;
    private Path activePath;
    private float startX;
    private float startY;
    private float lastX;
    private float lastY;
    private float currentX;
    private float currentY;
    private boolean activeMoved;

    // Two-finger pan/pinch tracking
    private boolean inMultiTouchGesture = false;
    private float prevFocusX = 0f;
    private float prevFocusY = 0f;

    public SketchView(Context context) {
        super(context);

        dotSpacing = dp(28f);
        dotRadius = dp(1.5f);
        minArrowLength = dp(5f);
        boxCornerRadius = dp(4f);
        cropPaddingPx = dp(CROP_PADDING_DP);
        pinchCancelDistPx = dp(10f);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        eraserPaint.setStyle(Paint.Style.STROKE);
        eraserPaint.setStrokeCap(Paint.Cap.ROUND);
        eraserPaint.setStrokeJoin(Paint.Join.ROUND);
        eraserPaint.setXfermode(clearXfermode);

        patternPaint.setStyle(Paint.Style.FILL);
        patternPaint.setStrokeWidth(1.2f);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f);
        borderPaint.setColor(0x33FFFFFF);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (isLiveMode()) {
                    return false;
                }
                float factor = detector.getScaleFactor();
                float newScale = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
                float appliedFactor = newScale / zoomScale;
                float fx = detector.getFocusX();
                float fy = detector.getFocusY();

                panX = fx - (fx - panX) * appliedFactor;
                panY = fy - (fy - panY) * appliedFactor;
                zoomScale = newScale;
                clampPanAndRebuildMatrix();
                notifyTransformChanged();
                invalidate();
                return true;
            }
        });

        setFocusable(true);
        setClickable(true);
        setBackgroundColor(Color.TRANSPARENT);
    }

    public boolean isLiveMode() {
        return boardMode == BubblePrefs.BoardMode.LIVE;
    }

    public void setOnHistoryChangeListener(OnHistoryChangeListener listener) {
        this.historyChangeListener = listener;
        notifyHistoryChanged();
    }

    public void setOnTransformChangeListener(OnTransformChangeListener listener) {
        this.transformChangeListener = listener;
        notifyTransformChanged();
    }

    public void setBoardMode(BubblePrefs.BoardMode mode) {
        BubblePrefs.BoardMode safe = (mode != null) ? mode : BubblePrefs.BoardMode.LIVE;
        if (this.boardMode == safe) {
            return;
        }
        boolean wasLight = this.boardMode.isLight;
        this.boardMode = safe;

        // Auto-flip Chalk Bone <-> Ink Charcoal if user was on the contrasting default
        if (safe.isLight && !wasLight && selectedSwatchIndex == 0) {
            selectedSwatchIndex = 1;
        } else if (!safe.isLight && wasLight && selectedSwatchIndex == 1) {
            selectedSwatchIndex = 0;
        }

        if (isLiveMode()) {
            resetLiveIdentityTransform();
        } else {
            centerVirtualWorkspace();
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

    public void setSelectedSwatchIndex(int index) {
        this.selectedSwatchIndex = Math.max(0, Math.min(INK_COLORS.length - 1, index));
    }

    public int getSelectedSwatchIndex() {
        return selectedSwatchIndex;
    }

    public int getCurrentInkColor() {
        return INK_COLORS[selectedSwatchIndex];
    }

    public void setThicknessIndex(int index) {
        if (index >= 0 && index < THICKNESS_VALUES.length) {
            this.thicknessIndex = index;
        }
    }

    public int getThicknessIndex() {
        return thicknessIndex;
    }

    public String getThicknessLabel() {
        return THICKNESS_LABELS[thicknessIndex];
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

    public int getZoomPercent() {
        return isLiveMode() ? 100 : Math.round(zoomScale * 100f);
    }

    public void resetView() {
        if (isLiveMode()) {
            resetLiveIdentityTransform();
        } else {
            centerVirtualWorkspace();
        }
        notifyTransformChanged();
        invalidate();
    }

    public void zoomBy(float factor) {
        if (isLiveMode()) {
            return;
        }
        ensureTransformInitialized();
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float newScale = clamp(zoomScale * factor, MIN_ZOOM, MAX_ZOOM);
        float applied = newScale / zoomScale;
        panX = cx - (cx - panX) * applied;
        panY = cy - (cy - panY) * applied;
        zoomScale = newScale;
        clampPanAndRebuildMatrix();
        notifyTransformChanged();
        invalidate();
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
        if (undoStack.isEmpty()) {
            return;
        }
        redoStack.push(new ArrayList<>(strokes));
        strokes.clear();
        strokes.addAll(undoStack.pop());
        invalidate();
        notifyHistoryChanged();
    }

    public void redo() {
        if (redoStack.isEmpty()) {
            return;
        }
        undoStack.push(new ArrayList<>(strokes));
        strokes.clear();
        strokes.addAll(redoStack.pop());
        invalidate();
        notifyHistoryChanged();
    }

    public void clearCanvas() {
        if (strokes.isEmpty()) {
            return;
        }
        pushUndoSnapshot();
        strokes.clear();
        redoStack.clear();
        invalidate();
        notifyHistoryChanged();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            if (isLiveMode()) {
                resetLiveIdentityTransform();
            } else if (!transformInitialized) {
                centerVirtualWorkspace();
            } else {
                defaultPanX = (w - VIRTUAL_WIDTH) * 0.5f;
                defaultPanY = (h - VIRTUAL_HEIGHT) * 0.5f;
                clampPanAndRebuildMatrix();
            }
            notifyTransformChanged();
        }
    }

    /**
     * Renders ONLY ink & eraser strokes onto a transparent ARGB_8888 bitmap
     * matching this view's exact screen dimensions for Live screenshot compositing.
     */
    public Bitmap exportInkOnlyBitmap() {
        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) {
            viewW = getResources().getDisplayMetrics().widthPixels;
            viewH = getResources().getDisplayMetrics().heightPixels;
        }
        if (viewW <= 0 || viewH <= 0) {
            return null;
        }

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

    /**
     * Exports a smart auto-cropped PNG in virtual board coordinates with 32dp padding.
     */
    public boolean exportToPngFile(File outputFile) {
        if (outputFile == null) {
            return false;
        }
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }

        float maxW = isLiveMode() ? Math.max(1, getWidth()) : VIRTUAL_WIDTH;
        float maxH = isLiveMode() ? Math.max(1, getHeight()) : VIRTUAL_HEIGHT;

        RectF bounds = computeContentBounds();
        float cropL;
        float cropT;
        float cropR;
        float cropB;

        if (bounds != null) {
            cropL = Math.max(0f, (float) Math.floor(bounds.left - cropPaddingPx));
            cropT = Math.max(0f, (float) Math.floor(bounds.top - cropPaddingPx));
            cropR = Math.min(maxW, (float) Math.ceil(bounds.right + cropPaddingPx));
            cropB = Math.min(maxH, (float) Math.ceil(bounds.bottom + cropPaddingPx));
        } else if (isLiveMode()) {
            cropL = 0f;
            cropT = 0f;
            cropR = Math.max(1, getWidth());
            cropB = Math.max(1, getHeight());
        } else {
            // Blank board fallback: export centered viewport region
            float vw = Math.max(1, getWidth());
            float vh = Math.max(1, getHeight());
            cropL = Math.max(0f, (VIRTUAL_WIDTH - vw) * 0.5f);
            cropT = Math.max(0f, (VIRTUAL_HEIGHT - vh) * 0.5f);
            cropR = Math.min(VIRTUAL_WIDTH, cropL + vw);
            cropB = Math.min(VIRTUAL_HEIGHT, cropT + vh);
        }

        int exportW = Math.max(1, Math.round(cropR - cropL));
        int exportH = Math.max(1, Math.round(cropB - cropT));

        int bgColor = isLiveMode() ? resolveFallbackLiveBg() : boardMode.bgColor;
        Bitmap bitmap = Bitmap.createBitmap(exportW, exportH, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(bgColor);

            canvas.save();
            canvas.translate(-cropL, -cropT);

            if (!isLiveMode() && boardPattern != BubblePrefs.BoardPattern.NONE) {
                drawBoardPattern(canvas, cropL, cropT, cropR, cropB, boardMode.patternColor);
            }

            int layerId = canvas.saveLayer(cropL, cropT, cropR, cropB, null);
            for (Stroke stroke : strokes) {
                drawStroke(canvas, stroke);
            }
            canvas.restoreToCount(layerId);

            canvas.restore();

            try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                return bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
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
            if (stroke.tool == Tool.ERASER) {
                continue;
            }
            float pad = stroke.strokeWidth * 0.5f + dp(2f);
            boolean valid = false;

            switch (stroke.tool) {
                case PEN:
                case HIGHLIGHTER:
                    if (stroke.isDot) {
                        tempRect.set(
                                stroke.startX - pad,
                                stroke.startY - pad,
                                stroke.startX + pad,
                                stroke.startY + pad
                        );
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
                    tempRect.set(
                            Math.min(stroke.startX, stroke.endX) - arrowPad,
                            Math.min(stroke.startY, stroke.endY) - arrowPad,
                            Math.max(stroke.startX, stroke.endX) + arrowPad,
                            Math.max(stroke.startY, stroke.endY) + arrowPad
                    );
                    valid = true;
                    break;
                }

                case LINE:
                case CIRCLE:
                case BOX:
                    tempRect.set(
                            Math.min(stroke.startX, stroke.endX) - pad,
                            Math.min(stroke.startY, stroke.endY) - pad,
                            Math.max(stroke.startX, stroke.endX) + pad,
                            Math.max(stroke.startY, stroke.endY) + pad
                    );
                    valid = true;
                    break;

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

    private int resolveFallbackLiveBg() {
        double lumSum = 0.0;
        int count = 0;
        for (Stroke stroke : strokes) {
            if (stroke.tool == Tool.ERASER) {
                continue;
            }
            float r = Color.red(stroke.color) / 255f;
            float g = Color.green(stroke.color) / 255f;
            float b = Color.blue(stroke.color) / 255f;
            lumSum += (0.2126 * r + 0.7152 * g + 0.0722 * b);
            count++;
        }
        if (count == 0) {
            return BubblePrefs.BoardMode.MATTE_SLATE.bgColor;
        }
        return ((lumSum / count) >= 0.45)
                ? BubblePrefs.BoardMode.MATTE_SLATE.bgColor
                : BubblePrefs.BoardMode.WARM_PAPER.bgColor;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) {
            return;
        }

        if (isLiveMode()) {
            // Live mode stays 1:1 transparent with no zoom/pan
            int layerId = canvas.saveLayer(0f, 0f, viewW, viewH, null);
            for (Stroke stroke : strokes) {
                drawStroke(canvas, stroke);
            }
            drawActiveStroke(canvas);
            canvas.restoreToCount(layerId);
            return;
        }

        ensureTransformInitialized();

        // Calm darker surround outside the 2400x3200 virtual board when zoomed out
        canvas.drawColor(0xFF0A0A0C);

        canvas.save();
        canvas.concat(displayMatrix);

        tempRect.set(0f, 0f, VIRTUAL_WIDTH, VIRTUAL_HEIGHT);
        fillPaint.setXfermode(null);
        fillPaint.setColor(boardMode.bgColor);
        canvas.drawRect(tempRect, fillPaint);

        if (boardPattern != BubblePrefs.BoardPattern.NONE) {
            drawBoardPattern(canvas, 0f, 0f, VIRTUAL_WIDTH, VIRTUAL_HEIGHT, boardMode.patternColor);
        }

        canvas.drawRect(tempRect, borderPaint);
        canvas.restore();

        // Viewport-sized isolated layer so ERASER clears only ink without touching board/pattern
        int layerId = canvas.saveLayer(0f, 0f, viewW, viewH, null);
        canvas.save();
        canvas.concat(displayMatrix);
        canvas.clipRect(0f, 0f, VIRTUAL_WIDTH, VIRTUAL_HEIGHT);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        drawActiveStroke(canvas);
        canvas.restore();
        canvas.restoreToCount(layerId);
    }

    private void drawBoardPattern(Canvas canvas, float left, float top, float right, float bottom, int color) {
        patternPaint.setColor(color);
        float step = dotSpacing;

        if (boardPattern == BubblePrefs.BoardPattern.DOTS) {
            patternPaint.setStyle(Paint.Style.FILL);
            float offset = step * 0.5f;
            float startY = offset + (float) Math.floor(Math.max(0f, top - offset) / step) * step;
            float startX = offset + (float) Math.floor(Math.max(0f, left - offset) / step) * step;
            for (float y = startY; y <= bottom; y += step) {
                for (float x = startX; x <= right; x += step) {
                    canvas.drawCircle(x, y, dotRadius, patternPaint);
                }
            }
        } else if (boardPattern == BubblePrefs.BoardPattern.GRAPH) {
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(1.2f);
            float startX = (float) Math.floor(Math.max(0f, left) / step) * step;
            float startY = (float) Math.floor(Math.max(0f, top) / step) * step;
            for (float x = startX; x <= right; x += step) {
                canvas.drawLine(x, top, x, bottom, patternPaint);
            }
            for (float y = startY; y <= bottom; y += step) {
                canvas.drawLine(left, y, right, y, patternPaint);
            }
        } else if (boardPattern == BubblePrefs.BoardPattern.RULED) {
            patternPaint.setStyle(Paint.Style.STROKE);
            patternPaint.setStrokeWidth(1.4f);
            float lineStep = step * 1.25f;
            float startY = lineStep + (float) Math.floor(Math.max(0f, top - lineStep) / lineStep) * lineStep;
            for (float y = startY; y <= bottom; y += lineStep) {
                canvas.drawLine(left, y, right, y, patternPaint);
            }
        }
    }

    private void drawStroke(Canvas canvas, Stroke stroke) {
        switch (stroke.tool) {
            case PEN:
                drawPaint.setColor(stroke.color);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                if (stroke.isDot) {
                    fillPaint.setXfermode(null);
                    fillPaint.setColor(stroke.color);
                    fillPaint.setAlpha(255);
                    canvas.drawCircle(stroke.startX, stroke.startY, stroke.strokeWidth * 0.5f, fillPaint);
                } else if (stroke.path != null) {
                    canvas.drawPath(stroke.path, drawPaint);
                }
                break;

            case HIGHLIGHTER: {
                int markerColor = applyAlpha(stroke.color, HIGHLIGHTER_ALPHA);
                if (stroke.isDot) {
                    fillPaint.setXfermode(null);
                    fillPaint.setColor(markerColor);
                    canvas.drawCircle(stroke.startX, stroke.startY, stroke.strokeWidth * 0.5f, fillPaint);
                } else if (stroke.path != null) {
                    drawPaint.setColor(markerColor);
                    drawPaint.setStrokeWidth(stroke.strokeWidth);
                    canvas.drawPath(stroke.path, drawPaint);
                }
                break;
            }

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
                drawPaint.setColor(stroke.color);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                canvas.drawLine(stroke.startX, stroke.startY, stroke.endX, stroke.endY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, stroke.startX, stroke.startY, stroke.endX, stroke.endY,
                        stroke.color, stroke.strokeWidth);
                break;

            case CIRCLE:
                drawPaint.setColor(stroke.color);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                tempRect.set(
                        Math.min(stroke.startX, stroke.endX),
                        Math.min(stroke.startY, stroke.endY),
                        Math.max(stroke.startX, stroke.endX),
                        Math.max(stroke.startY, stroke.endY)
                );
                canvas.drawOval(tempRect, drawPaint);
                break;

            case BOX:
                drawPaint.setColor(stroke.color);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                tempRect.set(
                        Math.min(stroke.startX, stroke.endX),
                        Math.min(stroke.startY, stroke.endY),
                        Math.max(stroke.startX, stroke.endX),
                        Math.max(stroke.startY, stroke.endY)
                );
                canvas.drawRoundRect(tempRect, boxCornerRadius, boxCornerRadius, drawPaint);
                break;
        }
    }

    private void drawActiveStroke(Canvas canvas) {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID || inMultiTouchGesture) {
            return;
        }
        int inkColor = getCurrentInkColor();
        float width = getStrokeWidthPx();

        switch (currentTool) {
            case PEN:
                if (activeMoved && activePath != null) {
                    drawPaint.setColor(inkColor);
                    drawPaint.setAlpha(255);
                    drawPaint.setStrokeWidth(width);
                    canvas.drawPath(activePath, drawPaint);
                } else {
                    fillPaint.setXfermode(null);
                    fillPaint.setColor(inkColor);
                    fillPaint.setAlpha(255);
                    canvas.drawCircle(startX, startY, width * 0.5f, fillPaint);
                }
                break;

            case HIGHLIGHTER: {
                float hw = getHighlighterWidthPx();
                int markerColor = applyAlpha(inkColor, HIGHLIGHTER_ALPHA);
                if (activeMoved && activePath != null) {
                    drawPaint.setColor(markerColor);
                    drawPaint.setStrokeWidth(hw);
                    canvas.drawPath(activePath, drawPaint);
                } else {
                    fillPaint.setXfermode(null);
                    fillPaint.setColor(markerColor);
                    canvas.drawCircle(startX, startY, hw * 0.5f, fillPaint);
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
                drawPaint.setColor(inkColor);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(width);
                canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, startX, startY, currentX, currentY, inkColor, width);
                break;

            case CIRCLE:
                drawPaint.setColor(inkColor);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(width);
                tempRect.set(
                        Math.min(startX, currentX),
                        Math.min(startY, currentY),
                        Math.max(startX, currentX),
                        Math.max(startY, currentY)
                );
                canvas.drawOval(tempRect, drawPaint);
                break;

            case BOX:
                drawPaint.setColor(inkColor);
                drawPaint.setAlpha(255);
                drawPaint.setStrokeWidth(width);
                tempRect.set(
                        Math.min(startX, currentX),
                        Math.min(startY, currentY),
                        Math.max(startX, currentX),
                        Math.max(startY, currentY)
                );
                canvas.drawRoundRect(tempRect, boxCornerRadius, boxCornerRadius, drawPaint);
                break;
        }
    }

    private float computeArrowHeadLength(float strokeWidth, float distance) {
        return Math.min(Math.max(dp(14f), strokeWidth * 3.8f), Math.max(dp(14f), distance * 0.65f));
    }

    private void drawArrow(Canvas canvas, float sx, float sy, float ex, float ey,
                           int color, float strokeWidth) {
        float dx = ex - sx;
        float dy = ey - sy;
        float distance = (float) Math.hypot(dx, dy);

        drawPaint.setColor(color);
        drawPaint.setAlpha(255);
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
        float shaftEndX = ex - shaftTrim * (float) Math.cos(angle);
        float shaftEndY = ey - shaftTrim * (float) Math.sin(angle);
        canvas.drawLine(sx, sy, shaftEndX, shaftEndY, drawPaint);

        arrowHeadPath.reset();
        arrowHeadPath.moveTo(ex, ey);
        arrowHeadPath.lineTo(x1, y1);
        arrowHeadPath.lineTo(x2, y2);
        arrowHeadPath.close();

        fillPaint.setXfermode(null);
        fillPaint.setColor(color);
        fillPaint.setAlpha(255);
        canvas.drawPath(arrowHeadPath, fillPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isLiveMode()) {
            scaleDetector.onTouchEvent(event);
        }

        int action = event.getActionMasked();
        int pointerCount = event.getPointerCount();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                inMultiTouchGesture = false;
                activePointerId = event.getPointerId(0);
                strokeDownTimeMs = SystemClock.uptimeMillis();
                downScreenX = event.getX(0);
                downScreenY = event.getY(0);

                mapScreenToBoard(downScreenX, downScreenY);
                startX = ptScratch[0];
                startY = ptScratch[1];
                lastX = startX;
                lastY = startY;
                currentX = startX;
                currentY = startY;
                activeMoved = false;

                if (isFreehandTool(currentTool)) {
                    activePath = new Path();
                    activePath.moveTo(startX, startY);
                } else {
                    activePath = null;
                }
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                if (!isLiveMode() && pointerCount >= 2) {
                    long elapsed = SystemClock.uptimeMillis() - strokeDownTimeMs;
                    float movedDist = (float) Math.hypot(
                            event.getX(0) - downScreenX,
                            event.getY(0) - downScreenY
                    );
                    if (elapsed < PINCH_CANCEL_WINDOW_MS || movedDist < pinchCancelDistPx) {
                        // Cancel accidental single-finger stroke start before pinch leaves a stray dot
                        cancelActiveStroke();
                    } else {
                        commitActiveStroke();
                    }
                    inMultiTouchGesture = true;
                    prevFocusX = (event.getX(0) + event.getX(1)) * 0.5f;
                    prevFocusY = (event.getY(0) + event.getY(1)) * 0.5f;
                    return true;
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (inMultiTouchGesture && !isLiveMode() && pointerCount >= 2) {
                    float fx = (event.getX(0) + event.getX(1)) * 0.5f;
                    float fy = (event.getY(0) + event.getY(1)) * 0.5f;
                    panX += (fx - prevFocusX);
                    panY += (fy - prevFocusY);
                    prevFocusX = fx;
                    prevFocusY = fy;
                    clampPanAndRebuildMatrix();
                    notifyTransformChanged();
                    invalidate();
                    return true;
                }

                if (inMultiTouchGesture) {
                    return true;
                }

                int index = event.findPointerIndex(activePointerId);
                if (index < 0) {
                    return true;
                }
                float sx = event.getX(index);
                float sy = event.getY(index);
                mapScreenToBoard(sx, sy);
                float x = ptScratch[0];
                float y = ptScratch[1];

                if (isFreehandTool(currentTool)) {
                    float dx = Math.abs(x - lastX);
                    float dy = Math.abs(y - lastY);
                    if ((dx >= 1.2f || dy >= 1.2f) && activePath != null) {
                        float midX = (lastX + x) * 0.5f;
                        float midY = (lastY + y) * 0.5f;
                        activePath.quadTo(lastX, lastY, midX, midY);
                        lastX = x;
                        lastY = y;
                        activeMoved = true;
                    }
                } else {
                    if (Math.hypot(x - startX, y - startY) >= 2.0f) {
                        activeMoved = true;
                    }
                }
                currentX = x;
                currentY = y;
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (inMultiTouchGesture) {
                    if (pointerCount <= 2) {
                        // Ending gesture cleanly once down to a single lifted finger
                        return true;
                    }
                    int upIdx = event.getActionIndex();
                    int a = (upIdx == 0) ? 1 : 0;
                    int b = (upIdx <= 1) ? 2 : 1;
                    prevFocusX = (event.getX(a) + event.getX(b)) * 0.5f;
                    prevFocusY = (event.getY(a) + event.getY(b)) * 0.5f;
                    return true;
                }
                int pointerIndex = event.getActionIndex();
                if (event.getPointerId(pointerIndex) == activePointerId) {
                    mapScreenToBoard(event.getX(pointerIndex), event.getY(pointerIndex));
                    currentX = ptScratch[0];
                    currentY = ptScratch[1];
                    commitActiveStroke();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                if (inMultiTouchGesture) {
                    inMultiTouchGesture = false;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    return true;
                }
                int index = event.findPointerIndex(activePointerId);
                if (index >= 0) {
                    mapScreenToBoard(event.getX(index), event.getY(index));
                    currentX = ptScratch[0];
                    currentY = ptScratch[1];
                }
                commitActiveStroke();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                inMultiTouchGesture = false;
                cancelActiveStroke();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void cancelActiveStroke() {
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        activePath = null;
        activeMoved = false;
        invalidate();
    }

    private void commitActiveStroke() {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return;
        }

        Stroke newStroke = null;
        int inkColor = getCurrentInkColor();
        if (isFreehandTool(currentTool)) {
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
                newStroke = new Stroke(currentTool, color, width, null, startX, startY, startX, startY, true);
            } else {
                activePath.lineTo(currentX, currentY);
                newStroke = new Stroke(currentTool, color, width, activePath, 0f, 0f, 0f, 0f, false);
            }
        } else if (activeMoved) {
            newStroke = new Stroke(
                    currentTool,
                    inkColor,
                    getStrokeWidthPx(),
                    null,
                    startX,
                    startY,
                    currentX,
                    currentY,
                    false
            );
        }

        activePointerId = MotionEvent.INVALID_POINTER_ID;
        activePath = null;
        activeMoved = false;

        if (newStroke != null) {
            pushUndoSnapshot();
            strokes.add(newStroke);
            redoStack.clear();
            notifyHistoryChanged();
        }
        invalidate();
    }

    private void mapScreenToBoard(float sx, float sy) {
        if (isLiveMode()) {
            ptScratch[0] = sx;
            ptScratch[1] = sy;
            return;
        }
        ensureTransformInitialized();
        ptScratch[0] = sx;
        ptScratch[1] = sy;
        displayMatrix.invert(inverseMatrix);
        inverseMatrix.mapPoints(ptScratch);
    }

    private void ensureTransformInitialized() {
        if (!transformInitialized && getWidth() > 0 && getHeight() > 0) {
            centerVirtualWorkspace();
        }
    }

    private void resetLiveIdentityTransform() {
        zoomScale = 1.0f;
        panX = 0f;
        panY = 0f;
        displayMatrix.reset();
        inverseMatrix.reset();
    }

    private void centerVirtualWorkspace() {
        int vw = Math.max(1, getWidth());
        int vh = Math.max(1, getHeight());
        zoomScale = 1.0f;
        defaultPanX = (vw - VIRTUAL_WIDTH) * 0.5f;
        defaultPanY = (vh - VIRTUAL_HEIGHT) * 0.5f;
        panX = defaultPanX;
        panY = defaultPanY;
        transformInitialized = true;
        rebuildMatrix();
    }

    private void clampPanAndRebuildMatrix() {
        float vw = Math.max(1, getWidth());
        float vh = Math.max(1, getHeight());
        float scaledW = VIRTUAL_WIDTH * zoomScale;
        float scaledH = VIRTUAL_HEIGHT * zoomScale;
        float marginX = vw * 0.25f;
        float marginY = vh * 0.25f;

        if (scaledW <= vw) {
            panX = (vw - scaledW) * 0.5f;
        } else {
            panX = clamp(panX, vw - scaledW - marginX, marginX);
        }
        if (scaledH <= vh) {
            panY = (vh - scaledH) * 0.5f;
        } else {
            panY = clamp(panY, vh - scaledH - marginY, marginY);
        }
        rebuildMatrix();
    }

    private void rebuildMatrix() {
        displayMatrix.reset();
        displayMatrix.postScale(zoomScale, zoomScale);
        displayMatrix.postTranslate(panX, panY);
        displayMatrix.invert(inverseMatrix);
    }

    private void notifyTransformChanged() {
        if (transformChangeListener != null) {
            boolean modified = !isLiveMode() && (
                    Math.abs(zoomScale - 1.0f) > 0.01f
                            || Math.abs(panX - defaultPanX) > 4f
                            || Math.abs(panY - defaultPanY) > 4f
            );
            transformChangeListener.onTransformChanged(getZoomPercent(), modified);
        }
    }

    private static boolean isFreehandTool(Tool tool) {
        return tool == Tool.PEN || tool == Tool.HIGHLIGHTER || tool == Tool.ERASER;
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

    private static int applyAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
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
