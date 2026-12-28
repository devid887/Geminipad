package com.floatsketch.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.TypedValue;
import android.view.View;

/**
 * Custom Canvas view rendering the FloatSketch floating bubble in all four
 * styles (CIRCLE, SQUIRCLE, RING, EDGE_TAB). Shared directly between the
 * MainActivity live preview and OverlayService so appearance stays identical.
 */
public class BubbleView extends View {

    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF shapeRect = new RectF();
    private final Path shapePath = new Path();
    private final Path nibBodyPath = new Path();
    private final Path nibTipPath = new Path();

    private BubblePrefs.Style style = BubblePrefs.Style.CIRCLE;
    private int bubbleColor = 0xFF2563EB;
    private int sizeDp = BubblePrefs.DEFAULT_SIZE_DP;
    private float baseAlpha = BubblePrefs.DEFAULT_ALPHA / 100f;
    private boolean dockedRight = true;
    private boolean previewMode = false;

    private int cachedShaderKey = 0;

    public BubbleView(Context context) {
        super(context);
        haloPaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setColor(0x55FFFFFF);

        iconStrokePaint.setStyle(Paint.Style.STROKE);
        iconStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        iconStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        iconFillPaint.setStyle(Paint.Style.FILL);

        handlePaint.setStyle(Paint.Style.STROKE);
        handlePaint.setStrokeCap(Paint.Cap.ROUND);

        setContentDescription("Open FloatSketch drawing overlay");
    }

    public void applyPrefs(BubblePrefs prefs) {
        if (prefs == null) {
            return;
        }
        boolean sizeOrStyleChanged = (this.style != prefs.getStyle()) || (this.sizeDp != prefs.getSizeDp());
        this.style = prefs.getStyle();
        this.bubbleColor = prefs.getColorInt();
        this.sizeDp = prefs.getSizeDp();
        this.baseAlpha = prefs.getAlphaFraction();
        this.cachedShaderKey = 0;

        setAlpha(baseAlpha);
        if (sizeOrStyleChanged) {
            requestLayout();
        }
        invalidate();
    }

    public void setDockedRight(boolean dockedRight) {
        if (this.dockedRight != dockedRight) {
            this.dockedRight = dockedRight;
            invalidate();
        }
    }

    public void setPreviewMode(boolean previewMode) {
        if (this.previewMode != previewMode) {
            this.previewMode = previewMode;
            invalidate();
        }
    }

    public BubblePrefs.Style getStyle() {
        return style;
    }

    public float getBaseAlpha() {
        return baseAlpha;
    }

    public int getBubbleWidthPx() {
        return computeWidthPx(getContext(), style, sizeDp);
    }

    public int getBubbleHeightPx() {
        return computeHeightPx(getContext(), style, sizeDp);
    }

    public static int computeWidthPx(Context context, BubblePrefs.Style style, int sizeDp) {
        int extraGlowPx = dpStatic(context, 6);
        if (style == BubblePrefs.Style.EDGE_TAB) {
            return Math.max(dpStatic(context, 24), dpStatic(context, Math.round(sizeDp * 0.56f)));
        }
        return dpStatic(context, sizeDp) + extraGlowPx;
    }

    public static int computeHeightPx(Context context, BubblePrefs.Style style, int sizeDp) {
        int extraGlowPx = dpStatic(context, 6);
        if (style == BubblePrefs.Style.EDGE_TAB) {
            return dpStatic(context, Math.round(sizeDp * 1.24f)) + extraGlowPx;
        }
        return dpStatic(context, sizeDp) + extraGlowPx;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = getBubbleWidthPx();
        int desiredH = getBubbleHeightPx();
        setMeasuredDimension(
                resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec)
        );
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float pad = dp(3.0f);
        boolean isLightFill = isLightColor(bubbleColor);
        boolean isFrosted = (Color.alpha(bubbleColor) < 220) && isLightFill;

        if (style == BubblePrefs.Style.EDGE_TAB) {
            drawEdgeTab(canvas, w, h, pad, isLightFill, isFrosted);
            return;
        }

        float side = Math.min(w, h) - pad * 2f;
        float left = (w - side) * 0.5f;
        float top = (h - side) * 0.5f;
        shapeRect.set(left, top, left + side, top + side);
        float cx = shapeRect.centerX();
        float cy = shapeRect.centerY();
        float radius = side * 0.5f;

        ensureFillShader(shapeRect.left, shapeRect.top, shapeRect.right, shapeRect.bottom);

        int glowColor = applyAlpha(bubbleColor, isFrosted ? 0.35f : 0.42f);
        haloPaint.setColor(glowColor);
        haloPaint.setStrokeWidth(dp(2.6f));

        switch (style) {
            case CIRCLE:
                canvas.drawCircle(cx, cy, radius + dp(0.9f), haloPaint);
                canvas.drawCircle(cx, cy, radius, fillPaint);
                rimPaint.setStrokeWidth(dp(1.25f));
                rimPaint.setColor(isLightFill ? 0x99FFFFFF : 0x55FFFFFF);
                canvas.drawCircle(cx, cy, radius - dp(0.7f), rimPaint);
                drawStylusIcon(canvas, cx, cy, side * 0.27f, isLightFill ? 0xFF0F172A : 0xFFFFFFFF);
                break;

            case SQUIRCLE: {
                float corner = side * 0.30f;
                canvas.drawRoundRect(shapeRect, corner, corner, fillPaint);
                haloPaint.setStrokeWidth(dp(2.2f));
                shapeRect.inset(-dp(0.8f), -dp(0.8f));
                canvas.drawRoundRect(shapeRect, corner + dp(0.8f), corner + dp(0.8f), haloPaint);
                shapeRect.inset(dp(1.5f), dp(1.5f));
                rimPaint.setStrokeWidth(dp(1.2f));
                rimPaint.setColor(isLightFill ? 0xAAFFFFFF : 0x55FFFFFF);
                canvas.drawRoundRect(shapeRect, corner - dp(0.8f), corner - dp(0.8f), rimPaint);
                drawStylusIcon(canvas, cx, cy, side * 0.26f, isLightFill ? 0xFF0F172A : 0xFFFFFFFF);
                break;
            }

            case RING: {
                float ringWidth = Math.max(dp(3.4f), side * 0.105f);
                float ringRadius = radius - ringWidth * 0.5f - dp(0.5f);

                // Translucent dark-slate core so the ring always looks razor-sharp
                fillPaint.setShader(null);
                fillPaint.setColor(isFrosted ? 0x99FFFFFF : 0xCC0B1222);
                canvas.drawCircle(cx, cy, ringRadius, fillPaint);

                // Soft outer halo
                haloPaint.setColor(applyAlpha(bubbleColor, 0.35f));
                haloPaint.setStrokeWidth(dp(2.2f));
                canvas.drawCircle(cx, cy, radius - dp(0.4f), haloPaint);

                // Bold ring stroke
                strokePaint.setColor(bubbleColor);
                strokePaint.setStrokeWidth(ringWidth);
                canvas.drawCircle(cx, cy, ringRadius, strokePaint);

                // Crisp inner rim
                rimPaint.setColor(isLightFill ? 0x660F172A : 0x33FFFFFF);
                rimPaint.setStrokeWidth(dp(0.9f));
                canvas.drawCircle(cx, cy, ringRadius - ringWidth * 0.5f, rimPaint);

                int iconColor = isFrosted ? 0xFF0F172A : 0xFFFFFFFF;
                drawStylusIcon(canvas, cx, cy, side * 0.24f, iconColor);
                break;
            }

            case EDGE_TAB:
                // Handled above
                break;
        }
    }

    private void drawEdgeTab(Canvas canvas, int w, int h, float pad, boolean isLightFill, boolean isFrosted) {
        float top = pad;
        float bottom = h - pad;
        float left = dockedRight ? dp(2.5f) : 0f;
        float right = dockedRight ? w : w - dp(2.5f);
        if (previewMode) {
            // Flush to the right edge of preview stage when docked right
            left = dockedRight ? dp(2f) : 0f;
            right = dockedRight ? w : w - dp(2f);
        }

        shapeRect.set(left, top, right, bottom);
        float pillRadius = Math.min(shapeRect.width() * 0.85f, dp(18f));
        float[] radii = dockedRight
                ? new float[] { pillRadius, pillRadius, 0f, 0f, 0f, 0f, pillRadius, pillRadius }
                : new float[] { 0f, 0f, pillRadius, pillRadius, pillRadius, pillRadius, 0f, 0f };

        shapePath.reset();
        shapePath.addRoundRect(shapeRect, radii, Path.Direction.CW);

        ensureFillShader(shapeRect.left, shapeRect.top, shapeRect.right, shapeRect.bottom);
        canvas.drawPath(shapePath, fillPaint);

        // Crisp translucent rim
        rimPaint.setStrokeWidth(dp(1.2f));
        rimPaint.setColor(isLightFill ? 0xBBFFFFFF : 0x66FFFFFF);
        canvas.drawPath(shapePath, rimPaint);

        // Subtle vertical grip indicator near outer edge + compact stylus nib
        int accentFg = isLightFill ? 0xFF0F172A : 0xFFFFFFFF;
        float cx = shapeRect.centerX() + (dockedRight ? dp(0.5f) : -dp(0.5f));
        float cy = shapeRect.centerY();

        handlePaint.setColor(applyAlpha(accentFg, isFrosted ? 0.55f : 0.65f));
        handlePaint.setStrokeWidth(dp(2.0f));
        float gripX = dockedRight ? (shapeRect.right - dp(4.5f)) : (shapeRect.left + dp(4.5f));
        canvas.drawLine(gripX, cy - dp(10f), gripX, cy + dp(10f), handlePaint);

        float iconSize = Math.min(shapeRect.width() * 0.30f, dp(8.5f));
        float iconCx = dockedRight ? (cx - dp(2.2f)) : (cx + dp(2.2f));
        drawStylusIcon(canvas, iconCx, cy, iconSize, accentFg);
    }

    private void drawStylusIcon(Canvas canvas, float cx, float cy, float u, int color) {
        iconStrokePaint.setColor(color);
        iconStrokePaint.setStrokeWidth(Math.max(dp(1.6f), u * 0.17f));
        iconFillPaint.setColor(applyAlpha(color, 0.24f));

        // Sleek angled stylus body
        nibBodyPath.reset();
        nibBodyPath.moveTo(cx - u * 0.42f, cy + u * 0.18f);
        nibBodyPath.lineTo(cx + u * 0.52f, cy - u * 0.76f);
        nibBodyPath.lineTo(cx + u * 0.88f, cy - u * 0.40f);
        nibBodyPath.lineTo(cx - u * 0.06f, cy + u * 0.54f);
        nibBodyPath.close();
        canvas.drawPath(nibBodyPath, iconFillPaint);
        canvas.drawPath(nibBodyPath, iconStrokePaint);

        // Tapered nib tip
        nibTipPath.reset();
        nibTipPath.moveTo(cx - u * 0.42f, cy + u * 0.18f);
        nibTipPath.lineTo(cx - u * 0.80f, cy + u * 0.82f);
        nibTipPath.lineTo(cx - u * 0.06f, cy + u * 0.54f);
        canvas.drawPath(nibTipPath, iconStrokePaint);

        // Subtle glowing ink glide underneath
        iconStrokePaint.setColor(applyAlpha(color, 0.78f));
        canvas.drawLine(cx - u * 0.78f, cy + u * 0.94f, cx + u * 0.62f, cy + u * 0.94f, iconStrokePaint);
    }

    private void ensureFillShader(float left, float top, float right, float bottom) {
        int key = 17;
        key = 31 * key + bubbleColor;
        key = 31 * key + Math.round(right - left);
        key = 31 * key + Math.round(bottom - top);
        if (key != cachedShaderKey || fillPaint.getShader() == null) {
            cachedShaderKey = key;
            int topColor = brighten(bubbleColor, 0.14f);
            int bottomColor = darken(bubbleColor, 0.16f);
            fillPaint.setShader(new LinearGradient(
                    left, top, right, bottom,
                    topColor, bottomColor,
                    Shader.TileMode.CLAMP
            ));
        }
    }

    private static boolean isLightColor(int color) {
        float r = Color.red(color) / 255f;
        float g = Color.green(color) / 255f;
        float b = Color.blue(color) / 255f;
        double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return luminance > 0.62;
    }

    private static int applyAlpha(int color, float alphaScale) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * alphaScale)));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int brighten(int color, float amount) {
        int a = Color.alpha(color);
        int r = Math.min(255, Math.round(Color.red(color) + (255 - Color.red(color)) * amount));
        int g = Math.min(255, Math.round(Color.green(color) + (255 - Color.green(color)) * amount));
        int b = Math.min(255, Math.round(Color.blue(color) + (255 - Color.blue(color)) * amount));
        return Color.argb(a, r, g, b);
    }

    private static int darken(int color, float amount) {
        int a = Color.alpha(color);
        int r = Math.max(0, Math.round(Color.red(color) * (1f - amount)));
        int g = Math.max(0, Math.round(Color.green(color) * (1f - amount)));
        int b = Math.max(0, Math.round(Color.blue(color) * (1f - amount)));
        return Color.argb(a, r, g, b);
    }

    private float dp(float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        );
    }

    private static int dpStatic(Context context, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                context.getResources().getDisplayMetrics()
        ));
    }
}
