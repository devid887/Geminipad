package com.geminipad.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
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
 * Custom Canvas view supporting smooth freehand quadratic pen paths,
 * straight lines, physics vector arrowheads, eraser, dot-grid paper,
 * undo/redo history (including clear), and PNG export.
 */
public class SketchView extends View {

    public enum Tool {
        PEN,
        ARROW,
        LINE,
        ERASER
    }

    public interface OnHistoryChangeListener {
        void onHistoryChanged(boolean canUndo, boolean canRedo);
    }

    public static final int BACKGROUND_COLOR = 0xFF12141A;
    private static final int DOT_GRID_COLOR = 0xFF343C4E;
    private static final int DEFAULT_INK_COLOR = 0xFFF1F3F4;
    private static final int MAX_UNDO_STEPS = 50;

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
    private final Path arrowHeadPath = new Path();

    private final float penStrokeWidth;
    private final float shapeStrokeWidth;
    private final float eraserStrokeWidth;
    private final float dotSpacing;
    private final float dotRadius;
    private final float minArrowLength;

    private Tool currentTool = Tool.PEN;
    private int currentColor = DEFAULT_INK_COLOR;
    private boolean showDotGrid = true;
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

        penStrokeWidth = dp(3.4f);
        shapeStrokeWidth = dp(3.0f);
        eraserStrokeWidth = dp(24f);
        dotSpacing = dp(26f);
        dotRadius = dp(1.5f);
        minArrowLength = dp(4f);

        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        eraserPaint.setStyle(Paint.Style.STROKE);
        eraserPaint.setStrokeCap(Paint.Cap.ROUND);
        eraserPaint.setStrokeJoin(Paint.Join.ROUND);
        eraserPaint.setStrokeWidth(eraserStrokeWidth);
        eraserPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(DOT_GRID_COLOR);

        setFocusable(true);
        setClickable(true);
    }

    public void setOnHistoryChangeListener(OnHistoryChangeListener listener) {
        this.historyChangeListener = listener;
        notifyHistoryChanged();
    }

    public void setTool(Tool tool) {
        if (tool != null) {
            this.currentTool = tool;
        }
    }

    public Tool getTool() {
        return currentTool;
    }

    public void setInkColor(int color) {
        this.currentColor = color;
    }

    public int getInkColor() {
        return currentColor;
    }

    public void setShowDotGrid(boolean show) {
        if (this.showDotGrid != show) {
            this.showDotGrid = show;
            invalidate();
        }
    }

    public boolean isShowDotGrid() {
        return showDotGrid;
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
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
     * Renders the current sketch (background, optional dot grid, and ink layer)
     * to a PNG file on disk.
     */
    public boolean exportToPngFile(File outputFile) {
        if (outputFile == null) {
            return false;
        }
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false;
        }

        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            width = getResources().getDisplayMetrics().widthPixels;
            height = getResources().getDisplayMetrics().heightPixels;
        }
        if (width <= 0 || height <= 0) {
            return false;
        }

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas bitmapCanvas = new Canvas(bitmap);
            renderScene(bitmapCanvas, width, height);
            try (FileOutputStream fos = new FileOutputStream(outputFile)) {
                return bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
        } catch (IOException e) {
            return false;
        } finally {
            bitmap.recycle();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        renderScene(canvas, getWidth(), getHeight());
    }

    private void renderScene(Canvas canvas, int width, int height) {
        canvas.drawColor(BACKGROUND_COLOR);

        if (showDotGrid) {
            drawDotGrid(canvas, width, height);
        }

        // Draw ink and eraser inside an isolated layer so PorterDuff.Mode.CLEAR
        // erases only ink strokes while keeping the background and dot grid intact.
        int layerId = canvas.saveLayer(0f, 0f, width, height, null);
        for (Stroke stroke : strokes) {
            drawStroke(canvas, stroke);
        }
        drawActiveStroke(canvas);
        canvas.restoreToCount(layerId);
    }

    private void drawDotGrid(Canvas canvas, int width, int height) {
        float offset = dotSpacing * 0.5f;
        for (float y = offset; y < height; y += dotSpacing) {
            for (float x = offset; x < width; x += dotSpacing) {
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
                    fillPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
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
        }
    }

    private void drawActiveStroke(Canvas canvas) {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
            return;
        }
        switch (currentTool) {
            case PEN:
                if (activeMoved && activePath != null) {
                    drawPaint.setColor(currentColor);
                    drawPaint.setStrokeWidth(penStrokeWidth);
                    canvas.drawPath(activePath, drawPaint);
                } else {
                    fillPaint.setColor(currentColor);
                    fillPaint.setXfermode(null);
                    canvas.drawCircle(startX, startY, penStrokeWidth * 0.5f, fillPaint);
                }
                break;

            case ERASER:
                if (activeMoved && activePath != null) {
                    eraserPaint.setStrokeWidth(eraserStrokeWidth);
                    canvas.drawPath(activePath, eraserPaint);
                } else {
                    fillPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                    canvas.drawCircle(startX, startY, eraserStrokeWidth * 0.5f, fillPaint);
                    fillPaint.setXfermode(null);
                }
                break;

            case LINE:
                drawPaint.setColor(currentColor);
                drawPaint.setStrokeWidth(shapeStrokeWidth);
                canvas.drawLine(startX, startY, currentX, currentY, drawPaint);
                break;

            case ARROW:
                drawArrow(canvas, startX, startY, currentX, currentY, currentColor, shapeStrokeWidth);
                break;
        }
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
        float headLength = Math.min(Math.max(dp(15f), strokeWidth * 5.2f), distance * 0.65f);
        double wingAngle = Math.toRadians(28.0);

        float x1 = ex - headLength * (float) Math.cos(angle - wingAngle);
        float y1 = ey - headLength * (float) Math.sin(angle - wingAngle);
        float x2 = ex - headLength * (float) Math.cos(angle + wingAngle);
        float y2 = ey - headLength * (float) Math.sin(angle + wingAngle);

        // Trim shaft slightly back from tip so the rounded stroke cap stays cleanly inside the head.
        float shaftTrim = headLength * 0.62f;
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
                    if (Math.hypot(x - startX, y - startY) >= 1.5f) {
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
        if (currentTool == Tool.PEN || currentTool == Tool.ERASER) {
            float width = (currentTool == Tool.ERASER) ? eraserStrokeWidth : penStrokeWidth;
            int color = (currentTool == Tool.ERASER) ? 0 : currentColor;
            if (!activeMoved || activePath == null) {
                newStroke = new Stroke(currentTool, color, width, null, startX, startY, startX, startY, true);
            } else {
                activePath.lineTo(currentX, currentY);
                newStroke = new Stroke(currentTool, color, width, activePath, 0f, 0f, 0f, 0f, false);
            }
        } else if (activeMoved) {
            newStroke = new Stroke(
                    currentTool,
                    currentColor,
                    shapeStrokeWidth,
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
