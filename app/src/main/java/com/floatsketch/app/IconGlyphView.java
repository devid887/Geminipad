package com.floatsketch.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/**
 * Pure Canvas minimalist vector icon button styled for FloatSketch v4's
 * calm matte charcoal dock (Warm Alabaster active pill, crisp 1.9dp rounded strokes,
 * spring press feedback).
 */
public class IconGlyphView extends View {

    public enum Glyph {
        PEN,
        HIGHLIGHTER,
        ARROW,
        LINE,
        CIRCLE,
        RECT,
        ERASER,
        UNDO,
        REDO,
        TRASH,
        COPY,
        SHARE,
        HIDE,
        POWER,
        GRID,
        BOARDS,
        MOVE,
        SHAPES,
        EYE,
        MINUS,
        PLUS,
        HAND,
        TEXT,
        SAVE
    }

    public static final int ACCENT_ALABASTER = 0xFFEDE9E0;
    public static final int ACCENT_DARK_TEXT = 0xFF121214;
    public static final int ACCENT_TERRACOTTA = 0xFFC86D61;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final OvershootInterpolator springInterpolator = new OvershootInterpolator(1.5f);

    private Glyph glyph;
    private boolean active = false;
    private boolean primaryPill = false;
    private int accentColor = ACCENT_ALABASTER;
    private int idleIconColor = 0xFFD9D6CE;
    private int activeIconColor = ACCENT_DARK_TEXT;
    private int sizeDp = 36;
    private float pillCornerDp = 12f;

    public IconGlyphView(Context context, Glyph glyph, String contentDescription) {
        super(context);
        this.glyph = glyph;

        bgPaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);

        setClickable(true);
        setFocusable(true);
        setContentDescription(contentDescription);
    }

    public void setGlyph(Glyph glyph) {
        if (glyph != null && this.glyph != glyph) {
            this.glyph = glyph;
            invalidate();
        }
    }

    public void setActive(boolean active) {
        if (this.active != active) {
            this.active = active;
            invalidate();
        }
    }

    public void setPrimaryPill(boolean primaryPill) {
        if (this.primaryPill != primaryPill) {
            this.primaryPill = primaryPill;
            invalidate();
        }
    }

    public void setAccentColor(int accentColor) {
        if (this.accentColor != accentColor) {
            this.accentColor = accentColor;
            invalidate();
        }
    }

    public void setActiveIconColor(int color) {
        if (this.activeIconColor != color) {
            this.activeIconColor = color;
            invalidate();
        }
    }

    public void setIdleIconColor(int color) {
        if (this.idleIconColor != color) {
            this.idleIconColor = color;
            invalidate();
        }
    }

    public void setButtonSizeDp(int sizeDp) {
        if (this.sizeDp != sizeDp) {
            this.sizeDp = sizeDp;
            requestLayout();
        }
    }

    public void setPillCornerDp(float cornerDp) {
        this.pillCornerDp = cornerDp;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int px = dpInt(sizeDp);
        setMeasuredDimension(
                resolveSize(px, widthMeasureSpec),
                resolveSize(px, heightMeasureSpec)
        );
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return super.onTouchEvent(event);
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            animate().cancel();
            animate().scaleX(0.90f).scaleY(0.90f).setDuration(80).start();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            animate().cancel();
            animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(springInterpolator).start();
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float inset = dp(2.0f);
        rect.set(inset, inset, w - inset, h - inset);
        float radius = dp(pillCornerDp);

        boolean filled = active || primaryPill;
        if (filled) {
            bgPaint.setColor(accentColor);
            canvas.drawRoundRect(rect, radius, radius, bgPaint);

            rimPaint.setColor(0x33FFFFFF);
            rimPaint.setStrokeWidth(dp(0.8f));
            canvas.drawRoundRect(rect, radius, radius, rimPaint);
        }

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float u = Math.min(w, h) * 0.245f;

        int iconColor = filled ? activeIconColor : idleIconColor;
        strokePaint.setColor(iconColor);
        strokePaint.setStrokeWidth(dp(1.85f));
        fillPaint.setColor(iconColor);

        switch (glyph) {
            case PEN:
                drawPen(canvas, cx, cy, u);
                break;
            case HIGHLIGHTER:
                drawHighlighter(canvas, cx, cy, u);
                break;
            case ARROW:
                drawArrow(canvas, cx, cy, u);
                break;
            case LINE:
                canvas.drawLine(cx - u * 0.82f, cy + u * 0.78f, cx + u * 0.82f, cy - u * 0.78f, strokePaint);
                break;
            case CIRCLE:
                canvas.drawCircle(cx, cy, u * 0.76f, strokePaint);
                break;
            case RECT:
                rect.set(cx - u * 0.76f, cy - u * 0.62f, cx + u * 0.76f, cy + u * 0.62f);
                canvas.drawRoundRect(rect, dp(2.2f), dp(2.2f), strokePaint);
                break;
            case ERASER:
                drawEraser(canvas, cx, cy, u);
                break;
            case UNDO:
                drawUndo(canvas, cx, cy, u);
                break;
            case REDO:
                drawRedo(canvas, cx, cy, u);
                break;
            case TRASH:
                drawTrash(canvas, cx, cy, u);
                break;
            case COPY:
                drawCopy(canvas, cx, cy, u);
                break;
            case SHARE:
                drawShare(canvas, cx, cy, u);
                break;
            case HIDE:
                drawHide(canvas, cx, cy, u);
                break;
            case POWER:
                drawPower(canvas, cx, cy, u);
                break;
            case GRID:
                drawGrid(canvas, cx, cy, u);
                break;
            case BOARDS:
                drawBoards(canvas, cx, cy, u);
                break;
            case MOVE:
                drawMove(canvas, cx, cy, u);
                break;
            case SHAPES:
                drawShapes(canvas, cx, cy, u);
                break;
            case EYE:
                drawEye(canvas, cx, cy, u);
                break;
            case MINUS:
                canvas.drawLine(cx - u * 0.68f, cy, cx + u * 0.68f, cy, strokePaint);
                break;
            case PLUS:
                canvas.drawLine(cx - u * 0.68f, cy, cx + u * 0.68f, cy, strokePaint);
                canvas.drawLine(cx, cy - u * 0.68f, cx, cy + u * 0.68f, strokePaint);
                break;
            case HAND:
                drawHand(canvas, cx, cy, u);
                break;
            case TEXT:
                drawText(canvas, cx, cy, u);
                break;
            case SAVE:
                drawSave(canvas, cx, cy, u);
                break;
        }
    }

    private void drawPen(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.44f, cy + u * 0.24f);
        path.lineTo(cx + u * 0.48f, cy - u * 0.74f);
        path.lineTo(cx + u * 0.80f, cy - u * 0.42f);
        path.lineTo(cx - u * 0.12f, cy + u * 0.56f);
        path.lineTo(cx - u * 0.76f, cy + u * 0.80f);
        path.close();
        canvas.drawPath(path, strokePaint);
        canvas.drawLine(cx + u * 0.22f, cy - u * 0.44f, cx + u * 0.52f, cy - u * 0.14f, strokePaint);
    }

    private void drawHighlighter(Canvas canvas, float cx, float cy, float u) {
        // Broad chisel marker angled with subtle highlight swipe
        path.reset();
        path.moveTo(cx - u * 0.36f, cy + u * 0.14f);
        path.lineTo(cx + u * 0.36f, cy - u * 0.72f);
        path.lineTo(cx + u * 0.82f, cy - u * 0.30f);
        path.lineTo(cx + u * 0.10f, cy + u * 0.56f);
        path.close();
        canvas.drawPath(path, strokePaint);

        // Chisel bevel tip
        path.reset();
        path.moveTo(cx - u * 0.36f, cy + u * 0.14f);
        path.lineTo(cx - u * 0.72f, cy + u * 0.54f);
        path.lineTo(cx - u * 0.18f, cy + u * 0.58f);
        path.lineTo(cx + u * 0.10f, cy + u * 0.56f);
        canvas.drawPath(path, strokePaint);

        // Underline highlighter stroke
        strokePaint.setAlpha(150);
        canvas.drawLine(cx - u * 0.78f, cy + u * 0.84f, cx + u * 0.68f, cy + u * 0.84f, strokePaint);
        strokePaint.setAlpha(255);
    }

    private void drawArrow(Canvas canvas, float cx, float cy, float u) {
        float x1 = cx - u * 0.76f;
        float y1 = cy + u * 0.76f;
        float x2 = cx + u * 0.74f;
        float y2 = cy - u * 0.74f;
        canvas.drawLine(x1, y1, x2, y2, strokePaint);
        path.reset();
        path.moveTo(x2 - u * 0.62f, y2);
        path.lineTo(x2, y2);
        path.lineTo(x2, y2 + u * 0.62f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawEraser(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.80f, cy + u * 0.24f);
        path.lineTo(cx + u * 0.10f, cy - u * 0.72f);
        path.lineTo(cx + u * 0.80f, cy - u * 0.06f);
        path.lineTo(cx + u * 0.06f, cy + u * 0.72f);
        path.lineTo(cx - u * 0.42f, cy + u * 0.72f);
        path.close();
        canvas.drawPath(path, strokePaint);
        canvas.drawLine(cx - u * 0.32f, cy - u * 0.22f, cx + u * 0.36f, cy + u * 0.44f, strokePaint);
        canvas.drawLine(cx + u * 0.04f, cy + u * 0.72f, cx + u * 0.80f, cy + u * 0.72f, strokePaint);
    }

    private void drawUndo(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.40f, cy - u * 0.64f);
        path.lineTo(cx - u * 0.84f, cy - u * 0.20f);
        path.lineTo(cx - u * 0.40f, cy + u * 0.24f);
        canvas.drawPath(path, strokePaint);

        path.reset();
        path.moveTo(cx - u * 0.80f, cy - u * 0.20f);
        path.lineTo(cx + u * 0.22f, cy - u * 0.20f);
        path.cubicTo(cx + u * 0.90f, cy - u * 0.20f, cx + u * 0.90f, cy + u * 0.72f, cx + u * 0.16f, cy + u * 0.72f);
        path.lineTo(cx - u * 0.24f, cy + u * 0.72f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawRedo(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx + u * 0.40f, cy - u * 0.64f);
        path.lineTo(cx + u * 0.84f, cy - u * 0.20f);
        path.lineTo(cx + u * 0.40f, cy + u * 0.24f);
        canvas.drawPath(path, strokePaint);

        path.reset();
        path.moveTo(cx + u * 0.80f, cy - u * 0.20f);
        path.lineTo(cx - u * 0.22f, cy - u * 0.20f);
        path.cubicTo(cx - u * 0.90f, cy - u * 0.20f, cx - u * 0.90f, cy + u * 0.72f, cx - u * 0.16f, cy + u * 0.72f);
        path.lineTo(cx + u * 0.24f, cy + u * 0.72f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawTrash(Canvas canvas, float cx, float cy, float u) {
        canvas.drawLine(cx - u * 0.76f, cy - u * 0.44f, cx + u * 0.76f, cy - u * 0.44f, strokePaint);
        canvas.drawLine(cx - u * 0.28f, cy - u * 0.72f, cx + u * 0.28f, cy - u * 0.72f, strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.54f, cy - u * 0.42f);
        path.lineTo(cx - u * 0.44f, cy + u * 0.76f);
        path.lineTo(cx + u * 0.44f, cy + u * 0.76f);
        path.lineTo(cx + u * 0.54f, cy - u * 0.42f);
        canvas.drawPath(path, strokePaint);
        canvas.drawLine(cx - u * 0.18f, cy - u * 0.08f, cx - u * 0.16f, cy + u * 0.46f, strokePaint);
        canvas.drawLine(cx + u * 0.18f, cy - u * 0.08f, cx + u * 0.16f, cy + u * 0.46f, strokePaint);
    }

    private void drawCopy(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.70f, cy + u * 0.28f);
        path.lineTo(cx - u * 0.70f, cy - u * 0.62f);
        path.lineTo(cx + u * 0.22f, cy - u * 0.62f);
        canvas.drawPath(path, strokePaint);
        rect.set(cx - u * 0.28f, cy - u * 0.22f, cx + u * 0.72f, cy + u * 0.78f);
        canvas.drawRoundRect(rect, dp(2.0f), dp(2.0f), strokePaint);
    }

    private void drawShare(Canvas canvas, float cx, float cy, float u) {
        canvas.drawLine(cx, cy + u * 0.22f, cx, cy - u * 0.74f, strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.42f, cy - u * 0.34f);
        path.lineTo(cx, cy - u * 0.76f);
        path.lineTo(cx + u * 0.42f, cy - u * 0.34f);
        canvas.drawPath(path, strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.76f, cy + u * 0.12f);
        path.lineTo(cx - u * 0.76f, cy + u * 0.72f);
        path.lineTo(cx + u * 0.76f, cy + u * 0.72f);
        path.lineTo(cx + u * 0.76f, cy + u * 0.12f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawHide(Canvas canvas, float cx, float cy, float u) {
        canvas.drawLine(cx - u * 0.54f, cy - u * 0.54f, cx + u * 0.54f, cy + u * 0.54f, strokePaint);
        canvas.drawLine(cx + u * 0.54f, cy - u * 0.54f, cx - u * 0.54f, cy + u * 0.54f, strokePaint);
    }

    private void drawPower(Canvas canvas, float cx, float cy, float u) {
        rect.set(cx - u * 0.68f, cy - u * 0.60f, cx + u * 0.68f, cy + u * 0.76f);
        canvas.drawArc(rect, -52f, 284f, false, strokePaint);
        canvas.drawLine(cx, cy - u * 0.82f, cx, cy - u * 0.08f, strokePaint);
    }

    private void drawGrid(Canvas canvas, float cx, float cy, float u) {
        float dotR = Math.max(dp(1.3f), u * 0.15f);
        float step = u * 0.60f;
        for (int row = -1; row <= 1; row++) {
            for (int col = -1; col <= 1; col++) {
                canvas.drawCircle(cx + col * step, cy + row * step, dotR, fillPaint);
            }
        }
    }

    private void drawBoards(Canvas canvas, float cx, float cy, float u) {
        // Layered rounded boards icon
        rect.set(cx - u * 0.78f, cy - u * 0.64f, cx + u * 0.42f, cy + u * 0.42f);
        canvas.drawRoundRect(rect, dp(2.0f), dp(2.0f), strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.28f, cy + u * 0.70f);
        path.lineTo(cx + u * 0.78f, cy + u * 0.70f);
        path.lineTo(cx + u * 0.78f, cy - u * 0.26f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawMove(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.42f, cy - u * 0.28f);
        path.lineTo(cx, cy - u * 0.72f);
        path.lineTo(cx + u * 0.42f, cy - u * 0.28f);
        canvas.drawPath(path, strokePaint);

        path.reset();
        path.moveTo(cx - u * 0.42f, cy + u * 0.28f);
        path.lineTo(cx, cy + u * 0.72f);
        path.lineTo(cx + u * 0.42f, cy + u * 0.28f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawShapes(Canvas canvas, float cx, float cy, float u) {
        canvas.drawCircle(cx - u * 0.26f, cy - u * 0.20f, u * 0.46f, strokePaint);
        rect.set(cx - u * 0.04f, cy - u * 0.04f, cx + u * 0.76f, cy + u * 0.76f);
        canvas.drawRoundRect(rect, dp(1.8f), dp(1.8f), strokePaint);
    }

    private void drawEye(Canvas canvas, float cx, float cy, float u) {
        path.reset();
        path.moveTo(cx - u * 0.88f, cy);
        path.quadTo(cx, cy - u * 0.76f, cx + u * 0.88f, cy);
        path.quadTo(cx, cy + u * 0.76f, cx - u * 0.88f, cy);
        canvas.drawPath(path, strokePaint);
        canvas.drawCircle(cx, cy, u * 0.23f, fillPaint);
    }

    private void drawHand(Canvas canvas, float cx, float cy, float u) {
        // Minimal open palm silhouette for one-finger panning
        path.reset();
        path.moveTo(cx - u * 0.56f, cy + u * 0.20f);
        path.lineTo(cx - u * 0.78f, cy - u * 0.14f);
        path.quadTo(cx - u * 0.82f, cy - u * 0.34f, cx - u * 0.62f, cy - u * 0.30f);
        path.lineTo(cx - u * 0.34f, cy + u * 0.04f);
        path.lineTo(cx - u * 0.34f, cy - u * 0.64f);
        path.quadTo(cx - u * 0.34f, cy - u * 0.82f, cx - u * 0.14f, cy - u * 0.82f);
        path.lineTo(cx - u * 0.14f, cy - u * 0.76f);
        path.quadTo(cx + u * 0.06f, cy - u * 0.90f, cx + u * 0.20f, cy - u * 0.72f);
        path.quadTo(cx + u * 0.40f, cy - u * 0.84f, cx + u * 0.50f, cy - u * 0.60f);
        path.lineTo(cx + u * 0.56f, cy - u * 0.14f);
        path.quadTo(cx + u * 0.56f, cy + u * 0.78f, cx - u * 0.02f, cy + u * 0.80f);
        path.quadTo(cx - u * 0.46f, cy + u * 0.80f, cx - u * 0.56f, cy + u * 0.20f);
        canvas.drawPath(path, strokePaint);
    }

    private void drawText(Canvas canvas, float cx, float cy, float u) {
        // Clean editorial capital T
        canvas.drawLine(cx - u * 0.68f, cy - u * 0.64f, cx + u * 0.68f, cy - u * 0.64f, strokePaint);
        canvas.drawLine(cx - u * 0.68f, cy - u * 0.64f, cx - u * 0.68f, cy - u * 0.42f, strokePaint);
        canvas.drawLine(cx + u * 0.68f, cy - u * 0.64f, cx + u * 0.68f, cy - u * 0.42f, strokePaint);
        canvas.drawLine(cx, cy - u * 0.64f, cx, cy + u * 0.72f, strokePaint);
        canvas.drawLine(cx - u * 0.28f, cy + u * 0.72f, cx + u * 0.28f, cy + u * 0.72f, strokePaint);
    }

    private void drawSave(Canvas canvas, float cx, float cy, float u) {
        // Minimal download-to-tray icon for Save to Gallery
        canvas.drawLine(cx, cy - u * 0.76f, cx, cy + u * 0.22f, strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.42f, cy - u * 0.18f);
        path.lineTo(cx, cy + u * 0.26f);
        path.lineTo(cx + u * 0.42f, cy - u * 0.18f);
        canvas.drawPath(path, strokePaint);
        path.reset();
        path.moveTo(cx - u * 0.74f, cy + u * 0.24f);
        path.lineTo(cx - u * 0.74f, cy + u * 0.74f);
        path.lineTo(cx + u * 0.74f, cy + u * 0.74f);
        path.lineTo(cx + u * 0.74f, cy + u * 0.24f);
        canvas.drawPath(path, strokePaint);
    }

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }

    private int dpInt(int value) {
        return Math.round(dp(value));
    }
}
