package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Custom Canvas drawing view supporting:
 * - Three canvas modes: TRANSPARENT (direct on-screen), DARK (#0F172A), WHITE (#FAF9F6)
 * - Tools: PEN, ARROW, LINE, CIRCLE, BOX, ERASER (isolated ink layer)
 * - Thickness presets: S (4f), M (8f), L (14f)
 * - Auto-adapting 5-color palette
 * - Dot grid toggle, snapshot Undo/Redo (including Clear)
 * - Smart auto-crop PNG export with 32dp padding and high-contrast background
 */
public class SketchView extends View {

    public enum Tool {
        PEN,
        ARROW,
        LINE,
        CIRCLE,
        BOX,
        ERASER
    }

    public interface OnHistoryChangeListener {
        void onHistoryChanged(boolean canUndo, boolean canRedo);
    }

    public static final int COLOR_BG_DARK = 0xFF0F172A;
    public static final int COLOR_BG_WHITE = 0xFFFAF9F6;

    private static final int COLOR_GRID_DARK = 0xFF283548;
    private static final int COLOR_GRID_WHITE = 0xFFD9D3C7;
    private static final int COLOR_GRID_TRANSPARENT = 0x3A94A3B8;

    public static final int INK_ADAPTIVE_LIGHT = 0xFFF8FAFC;
    public static final int INK_ADAPTIVE_DARK = 0xFF0F172A;

    public static final int[] FIXED_INK_COLORS = new int[] {
            0xFF22C55E, // Neon Green
            0xFF06B6D4, // Bright Cyan
            0xFFEF4444, // Crimson Red
            0xFFF59E0B, // Amber Yellow
            0xFFA855F7  // Electric Violet
    };

    public static final int INK_SWATCH_COUNT = 6;

    public static final float[] THICKNESS_VALUES = new float[] { 4f, 8f, 14f };
    public static final String[] THICKNESS_LABELS = new String[] { "S", "M", "L" };

    private static final int MAX_UNDO_STEPS = 60;
    private static final float CROP_PADDING_DP = 32f;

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
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PorterDuffXfermode clearXfermode = new PorterDuffXfermode(PorterDuff.Mode.CLEAR);
    private final Path arrowHeadPath = new Path();
    private final RectF tempRect = new RectF();

    private final float dotSpacing;
    private final float dotRadius;
    private final float minArrowLength;
    private final float boxCornerRadius;
    private final float cropPaddingPx;

    private BubblePrefs.CanvasMode canvasMode = BubblePrefs.CanvasMode.TRANSPARENT;
    private Tool currentTool = Tool.PEN;
    private int selectedSwatchIndex = 1; // Bright Cyan pops sharply over all apps
    private int thicknessIndex = 1; // M (8f)
    private boolean gridOnTemplates = true;
    private boolean gridOnTransparent = false;

    private OnHistoryChangeListener historyChangeListener;

    // Active touch tracking
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private Path activePath;
    private float startX;
    private float startY;
    private float lastX;
    private float lastY;
    private float currentX;
    private float currentY;
    private boolean activeMoved;

    public SketchView(Context context) {
        super(context);

        dotSpacing = dp(26f);
        dotRadius = dp(1.5f);
        minArrowLength = dp(5f);
        boxCornerRadius = dp(4f);
        cropPaddingPx = dp(CROP_PADDING_DP);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        eraserPaint.setStyle(Paint.Style.STROKE);
        eraserPaint.setStrokeCap(Paint.Cap.ROUND);
        eraserPaint.setStrokeJoin(Paint.Join.ROUND);
        eraserPaint.setXfermode(clearXfermode);

        dotPaint.setStyle(Paint.Style.FILL);

        setFocusable(true);
        setClickable(true);
        setBackgroundColor(Color.TRANSPARENT);
    }

    public static int getSwatchColor(int index, BubblePrefs.CanvasMode mode) {
        if (index >= 0 && index < FIXED_INK_COLORS.length) {
            return FIXED_INK_COLORS[index];
        }
        return (mode == BubblePrefs.CanvasMode.WHITE) ? INK_ADAPTIVE_DARK : INK_ADAPTIVE_LIGHT;
    }

    public void setOnHistoryChangeListener(OnHistoryChangeListener listener) {
        this.historyChangeListener = listener;
        notifyHistoryChanged();
    }

    public void setCanvasMode(BubblePrefs.CanvasMode mode) {
        BubblePrefs.CanvasMode safe = (mode != null) ? mode : BubblePrefs.CanvasMode.TRANSPARENT;
        if (this.canvasMode != safe) {
            this.canvasMode = safe;
            invalidate();
        }
    }

    public BubblePrefs.CanvasMode getCanvasMode() {
        return canvasMode;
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
        this.selectedSwatchIndex = Math.max(0, Math.min(INK_SWATCH_COUNT - 1, index));
    }

    public int getSelectedSwatchIndex() {
        return selectedSwatchIndex;
    }

    public int getCurrentInkColor() {
        return getSwatchColor(selectedSwatchIndex, canvasMode);
    }

    public int cycleThickness() {
        thicknessIndex = (thicknessIndex + 1) % THICKNESS_VALUES.length;
        return thicknessIndex;
    }

    public void setThicknessIndex(int index) {
        if (index >= 0 && index < THICKNESS_VALUES.length) {
            thicknessIndex = index;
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

    public float getEraserWidthPx() {
        return Math.max(dp(20f), getStrokeWidthPx() * 4.5f);
    }

    public boolean isShowDotGrid() {
        return (canvasMode == BubblePrefs.CanvasMode.TRANSPARENT)
                ? gridOnTransparent
                : gridOnTemplates;
    }

    public boolean toggleDotGrid() {
        if (canvasMode == BubblePrefs.CanvasMode.TRANSPARENT) {
            gridOnTransparent = !gridOnTransparent;
        } else {
            gridOnTemplates = !gridOnTemplates;
        }
        invalidate();
        return isShowDotGrid();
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

    /**
     * Renders ONLY the ink and eraser strokes onto a transparent ARGB_8888 bitmap
     * matching this view's exact size so ScreenCaptureService can composite it
     * pixel-accurately over the captured underlying screen.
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
     * Exports a smart auto-cropped PNG (32dp padding around drawn strokes).
     * Falls back to full view dimensions if canvas has no visible strokes.
     * In TRANSPARENT mode, chooses a crisp high-contrast background (#0F172A
     * for light/neon strokes, #FAF9F6 for dark strokes).
     */
    public boolean exportToPngFile(File outputFile) {
        if (outputFile == null) {
            return false;
        }
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }

        int viewW = getWidth();
        int viewH = getHeight();
        if (viewW <= 0 || viewH <= 0) {
            viewW = getResources().getDisplayMetrics().widthPixels;
            viewH = getResources().getDisplayMetrics().heightPixels;
        }
        if (viewW <= 0 || viewH <= 0) {
            return false;
        }

        RectF contentBounds = computeContentBounds();
        float cropLeft = 0f;
        float cropTop = 0f;
        float cropRight = viewW;
        float cropBottom = viewH;

        if (contentBounds != null) {
            cropLeft = Math.max(0f, (float) Math.floor(contentBounds.left - cropPaddingPx));
            cropTop = Math.max(0f, (float) Math.floor(contentBounds.top - cropPaddingPx));
            cropRight = Math.min(viewW, (float) Math.ceil(contentBounds.right + cropPaddingPx));
            cropBottom = Math.min(viewH, (float) Math.ceil(contentBounds.bottom + cropPaddingPx));
        }

        int exportW = Math.max(1, Math.round(cropRight - cropLeft));
        int exportH = Math.max(1, Math.round(cropBottom - cropTop));

        int exportBgColor = resolveExportBackgroundColor();
        boolean drawGridOnExport = (canvasMode != BubblePrefs.CanvasMode.TRANSPARENT) && isShowDotGrid();
        int exportGridColor = (canvasMode == BubblePrefs.CanvasMode.WHITE)
                ? COLOR_GRID_WHITE
                : COLOR_GRID_DARK;

        Bitmap bitmap = Bitmap.createBitmap(exportW, exportH, Bitmap.Config.ARGB_8888);
        try {
            Canvas exportCanvas = new Canvas(bitmap);
            exportCanvas.drawColor(exportBgColor);

            exportCanvas.save();
            exportCanvas.translate(-cropLeft, -cropTop);

            if (drawGridOnExport) {
                drawDotGrid(exportCanvas, cropLeft, cropTop, cropRight, cropBottom, exportGridColor);
            }

            int layerId = exportCanvas.saveLayer(cropLeft, cropTop, cropRight, cropBottom, null);
            for (Stroke stroke : strokes) {
                drawStroke(exportCanvas, stroke);
            }
            exportCanvas.restoreToCount(layerId);

            exportCanvas.restore();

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
                    float arrowPad = Math.max(pad, computeArrowHeadLength(stroke.strokeWidth,
                            (float) Math.hypot(stroke.endX - stroke.startX, stroke.endY - stroke.startY)));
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

    private int resolveExportBackgroundColor() {
        if (canvasMode == BubblePrefs.CanvasMode.DARK) {
            return COLOR_BG_DARK;
        }
        if (canvasMode == BubblePrefs.CanvasMode.WHITE) {
            return COLOR_BG_WHITE;
        }

        // TRANSPARENT mode: pick dark or light canvas based on average stroke luminance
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
            return COLOR_BG_DARK;
        }
        double avgLum = lumSum / count;
        return (avgLum >= 0.45) ? COLOR_BG_DARK : COLOR_BG_WHITE;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        if (canvasMode == BubblePrefs.CanvasMode.DARK) {
            canvas.drawColor(COLOR_BG_DARK);
        } else if (canvasMode == BubblePrefs.CanvasMode.WHITE) {
            canvas.drawColor(COLOR_BG_WHITE);
        }

        if (isShowDotGrid()) {
            int gridColor;
            if (canvasMode == BubblePrefs.CanvasMode.WHITE) {
                gridColor = COLOR_GRID_WHITE;
            } else if (canvasMode == BubblePrefs.CanvasMode.DARK) {
                gridColor = COLOR_GRID_DARK;
            } else {
                gridColor = COLOR_GRID_TRANSPARENT;
            }
            drawDotGrid(canvas, 0f, 0f, width, height, gridColor);
        }

        // Draw all ink & eraser strokes in an isolated layer so CLEAR never removes
        // the background or dot grid (and erases cleanly to true transparency).
        int layerId = canvas.saveLayer(0f, 0f, width, height, null);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        drawActiveStroke(canvas);
        canvas.restoreToCount(layerId);
    }

    private void drawDotGrid(Canvas canvas, float left, float top, float right, float bottom, int color) {
        dotPaint.setColor(color);
        float offset = dotSpacing * 0.5f;
        float startY = offset + (float) Math.floor(Math.max(0f, top - offset) / dotSpacing) * dotSpacing;
        float startX = offset + (float) Math.floor(Math.max(0f, left - offset) / dotSpacing) * dotSpacing;
        for (float y = startY; y <= bottom; y += dotSpacing) {
            for (float x = startX; x <= right; x += dotSpacing) {
                canvas.drawCircle(x, y, dotRadius, dotPaint);
            }
        }
    }

    private void drawStroke(Canvas canvas, Stroke stroke) {
        switch (stroke.tool) {
            case PEN:
                if (stroke.isDot) {
                    fillPaint.setColor(stroke.color);
                    fillPaint.setXfermode(null);
                    canvas.drawCircle(stroke.startX, stroke.startY, stroke.strokeWidth * 0.5f, fillPaint);
                } else if (stroke.path != null) {
                    drawPaint.setColor(stroke.color);
                    drawPaint.setStrokeWidth(stroke.strokeWidth);
                    canvas.drawPath(stroke.path, drawPaint);
                }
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
                drawPaint.setColor(stroke.color);
                drawPaint.setStrokeWidth(stroke.strokeWidth);
                canvas.drawLine(stroke.startX, stroke.startY, stroke.endX, stroke.endY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, stroke.startX, stroke.startY, stroke.endX, stroke.endY,
                        stroke.color, stroke.strokeWidth);
                break;

            case CIRCLE:
                drawPaint.setColor(stroke.color);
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
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return;
        }
        int inkColor = getCurrentInkColor();
        float strokeWidth = getStrokeWidthPx();

        switch (currentTool) {
            case PEN:
                if (activeMoved && activePath != null) {
                    drawPaint.setColor(inkColor);
                    drawPaint.setStrokeWidth(strokeWidth);
                    canvas.drawPath(activePath, drawPaint);
                } else {
                    fillPaint.setColor(inkColor);
                    fillPaint.setXfermode(null);
                    canvas.drawCircle(startX, startY, strokeWidth * 0.5f, fillPaint);
                }
                break;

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
                drawPaint.setStrokeWidth(strokeWidth);
                canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, startX, startY, currentX, currentY, inkColor, strokeWidth);
                break;

            case CIRCLE:
                drawPaint.setColor(inkColor);
                drawPaint.setStrokeWidth(strokeWidth);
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
                drawPaint.setStrokeWidth(strokeWidth);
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

        fillPaint.setColor(color);
        fillPaint.setXfermode(null);
        canvas.drawPath(arrowHeadPath, fillPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    return true;
                }
                activePointerId = event.getPointerId(0);
                startX = event.getX(0);
                startY = event.getY(0);
                lastX = startX;
                lastY = startY;
                currentX = startX;
                currentY = startY;
                activeMoved = false;

                if (currentTool == Tool.PEN || currentTool == Tool.ERASER) {
                    activePath = new Path();
                    activePath.moveTo(startX, startY);
                } else {
                    activePath = null;
                }
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                int index = event.findPointerIndex(activePointerId);
                if (index < 0) {
                    return true;
                }
                float x = event.getX(index);
                float y = event.getY(index);

                if (currentTool == Tool.PEN || currentTool == Tool.ERASER) {
                    float dx = Math.abs(x - lastX);
                    float dy = Math.abs(y - lastY);
                    if ((dx >= 1.5f || dy >= 1.5f) && activePath != null) {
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
                int pointerIndex = event.getActionIndex();
                int pointerId = event.getPointerId(pointerIndex);
                if (pointerId == activePointerId) {
                    currentX = event.getX(pointerIndex);
                    currentY = event.getY(pointerIndex);
                    commitActiveStroke();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                int index = event.findPointerIndex(activePointerId);
                if (index >= 0) {
                    currentX = event.getX(index);
                    currentY = event.getY(index);
                }
                commitActiveStroke();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                activePath = null;
                activeMoved = false;
                invalidate();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void commitActiveStroke() {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return;
        }

        Stroke newStroke = null;
        int inkColor = getCurrentInkColor();
        if (currentTool == Tool.PEN || currentTool == Tool.ERASER) {
            float width = (currentTool == Tool.ERASER) ? getEraserWidthPx() : getStrokeWidthPx();
            int color = (currentTool == Tool.ERASER) ? 0 : inkColor;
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

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }
}
