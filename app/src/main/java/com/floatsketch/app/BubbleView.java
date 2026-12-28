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
 * Custom Canvas view rendering the FloatSketch v3 floating glass bubble
 * (CIRCLE, SQUIRCLE, RING, EDGE_TAB) with a luminous stylus nib glyph,
 * specular glass rim, and outer glow halo. Shared between MainActivity
 * preview and OverlayService.
 */
public class BubbleView extends View {

    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tipGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        specularPaint.setStyle(Paint.Style.STROKE);
        specularPaint.setStrokeCap(Paint.Cap.ROUND);

        iconStrokePaint.setStyle(Paint.Style.STROKE);
        iconStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        iconStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        iconFillPaint.setStyle(Paint.Style.FILL);
        tipGlowPaint.setStyle(Paint.Style.FILL);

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
        int extraGlowPx = dpStatic(context, 8);
        if (style == BubblePrefs.Style.EDGE_TAB) {
            return Math.max(dpStatic(context, 26), dpStatic(context, Math.round(sizeDp * 0.56f)));
        }
        return dpStatic(context, sizeDp) + extraGlowPx;
    }

    public static int computeHeightPx(Context context, BubblePrefs.Style style, int sizeDp) {
        int extraGlowPx = dpStatic(context, 8);
        if (style == BubblePrefs.Style.EDGE_TAB) {
            return dpStatic(context, Math.round(sizeDp * 1.26f)) + extraGlowPx;
        }
        return dpStatic(context, sizeDp) + extraGlowPx;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                resolveSize(getBubbleWidthPx(), widthMeasureSpec),
                resolveSize(getBubbleHeightPx(), heightMeasureSpec)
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

        float pad = dp(4.0f);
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

        int glowColor = applyAlpha(isLightFill ? 0xFF22D3EE : bubbleColor, isFrosted ? 0.36f : 0.45f);
        haloPaint.setColor(glowColor);
        haloPaint.setStrokeWidth(dp(2.8f));

        switch (style) {
            case CIRCLE:
                // Soft outer halo ring
                canvas.drawCircle(cx, cy, radius + dp(1.2f), haloPaint);
                // Glass orb fill
                canvas.drawCircle(cx, cy, radius, fillPaint);
                // Specular top arc
                specularPaint.setColor(isLightFill ? 0xCCFFFFFF : 0x55FFFFFF);
                specularPaint.setStrokeWidth(dp(1.2f));
                shapeRect.inset(dp(2.0f), dp(2.0f));
                canvas.drawArc(shapeRect, 205f, 110f, false, specularPaint);
                shapeRect.inset(-dp(2.0f), -dp(2.0f));
                // Crisp outer glass rim
                rimPaint.setStrokeWidth(dp(1.1f));
                rimPaint.setColor(isLightFill ? 0xAAFFFFFF : 0x44FFFFFF);
                canvas.drawCircle(cx, cy, radius - dp(0.55f), rimPaint);
                drawLuminousStylus(canvas, cx, cy, side * 0.255f, isLightFill);
                break;

            case SQUIRCLE: {
                float corner = side * 0.31f;
                shapeRect.inset(-dp(1.0f), -dp(1.0f));
                canvas.drawRoundRect(shapeRect, corner + dp(1.0f), corner + dp(1.0f), haloPaint);
                shapeRect.inset(dp(1.0f), dp(1.0f));
                canvas.drawRoundRect(shapeRect, corner, corner, fillPaint);
                shapeRect.inset(dp(0.6f), dp(0.6f));
                rimPaint.setStrokeWidth(dp(1.1f));
                rimPaint.setColor(isLightFill ? 0xAAFFFFFF : 0x44FFFFFF);
                canvas.drawRoundRect(shapeRect, corner - dp(0.6f), corner - dp(0.6f), rimPaint);
                drawLuminousStylus(canvas, cx, cy, side * 0.245f, isLightFill);
                break;
            }

            case RING: {
                float ringWidth = Math.max(dp(3.4f), side * 0.10f);
                float ringRadius = radius - ringWidth * 0.5f - dp(0.5f);

                fillPaint.setShader(null);
                fillPaint.setColor(isFrosted ? 0xB8FFFFFF : 0xDD080A0F);
                canvas.drawCircle(cx, cy, ringRadius, fillPaint);

                haloPaint.setColor(applyAlpha(isLightFill ? 0xFF22D3EE : bubbleColor, 0.38f));
                haloPaint.setStrokeWidth(dp(2.4f));
                canvas.drawCircle(cx, cy, radius - dp(0.4f), haloPaint);

                strokePaint.setColor(bubbleColor);
                strokePaint.setStrokeWidth(ringWidth);
                canvas.drawCircle(cx, cy, ringRadius, strokePaint);

                rimPaint.setColor(isLightFill ? 0x550F172A : 0x33FFFFFF);
                rimPaint.setStrokeWidth(dp(0.85f));
                canvas.drawCircle(cx, cy, ringRadius - ringWidth * 0.5f, rimPaint);

                drawLuminousStylus(canvas, cx, cy, side * 0.23f, isFrosted);
                break;
            }

            case EDGE_TAB:
                break;
        }
    }

    private void drawEdgeTab(Canvas canvas, int w, int h, float pad, boolean isLightFill, boolean isFrosted) {
        float top = pad;
        float bottom = h - pad;
        float left = dockedRight ? dp(2.5f) : 0f;
        float right = dockedRight ? w : w - dp(2.5f);

        shapeRect.set(left, top, right, bottom);
        float pillRadius = Math.min(shapeRect.width() * 0.90f, dp(18f));
        float[] radii = dockedRight
                ? new float[] { pillRadius, pillRadius, 0f, 0f, 0f, 0f, pillRadius, pillRadius }
                : new float[] { 0f, 0f, pillRadius, pillRadius, pillRadius, pillRadius, 0f, 0f };

        shapePath.reset();
        shapePath.addRoundRect(shapeRect, radii, Path.Direction.CW);

        ensureFillShader(shapeRect.left, shapeRect.top, shapeRect.right, shapeRect.bottom);
        canvas.drawPath(shapePath, fillPaint);

        rimPaint.setStrokeWidth(dp(1.1f));
        rimPaint.setColor(isLightFill ? 0xBBFFFFFF : 0x55FFFFFF);
        canvas.drawPath(shapePath, rimPaint);

        int accentFg = isLightFill ? 0xFF0F172A : 0xFFFFFFFF;
        float cx = shapeRect.centerX() + (dockedRight ? dp(0.6f) : -dp(0.6f));
        float cy = shapeRect.centerY();

        handlePaint.setColor(applyAlpha(accentFg, isFrosted ? 0.55f : 0.65f));
        handlePaint.setStrokeWidth(dp(1.9f));
        float gripX = dockedRight ? (shapeRect.right - dp(4.5f)) : (shapeRect.left + dp(4.5f));
        canvas.drawLine(gripX, cy - dp(11f), gripX, cy + dp(11f), handlePaint);

        float iconSize = Math.min(shapeRect.width() * 0.28f, dp(8.5f));
        float iconCx = dockedRight ? (cx - dp(2.3f)) : (cx + dp(2.3f));
        drawLuminousStylus(canvas, iconCx, cy, iconSize, isLightFill);
    }

    private void drawLuminousStylus(Canvas canvas, float cx, float cy, float u, boolean onLightBg) {
        int fg = onLightBg ? 0xFF0F172A : 0xFFF8FAFC;
        int accentDot = onLightBg ? 0xFF2563EB : 0xFF22D3EE;

        iconStrokePaint.setColor(fg);
        iconStrokePaint.setStrokeWidth(Math.max(dp(1.65f), u * 0.165f));
        iconFillPaint.setColor(applyAlpha(fg, onLightBg ? 0.14f : 0.22f));

        nibBodyPath.reset();
        nibBodyPath.moveTo(cx - u * 0.42f, cy + u * 0.16f);
        nibBodyPath.lineTo(cx + u * 0.52f, cy - u * 0.78f);
        nibBodyPath.lineTo(cx + u * 0.88f, cy - u * 0.42f);
        nibBodyPath.lineTo(cx - u * 0.06f, cy + u * 0.52f);
        nibBodyPath.close();
        canvas.drawPath(nibBodyPath, iconFillPaint);
        canvas.drawPath(nibBodyPath, iconStrokePaint);

        nibTipPath.reset();
        nibTipPath.moveTo(cx - u * 0.42f, cy + u * 0.16f);
        nibTipPath.lineTo(cx - u * 0.80f, cy + u * 0.80f);
        nibTipPath.lineTo(cx - u * 0.06f, cy + u * 0.52f);
        canvas.drawPath(nibTipPath, iconStrokePaint);

        // Luminous glowing tip dot
        tipGlowPaint.setColor(applyAlpha(accentDot, 0.45f));
        canvas.drawCircle(cx - u * 0.80f, cy + u * 0.80f, Math.max(dp(2.6f), u * 0.26f), tipGlowPaint);
        tipGlowPaint.setColor(accentDot);
        canvas.drawCircle(cx - u * 0.80f, cy + u * 0.80f, Math.max(dp(1.4f), u * 0.14f), tipGlowPaint);
    }

    private void ensureFillShader(float left, float top, float right, float bottom) {
        int key = 17;
        key = 31 * key + bubbleColor;
        key = 31 * key + Math.round(right - left);
        key = 31 * key + Math.round(bottom - top);
        if (key != cachedShaderKey || fillPaint.getShader() == null) {
            cachedShaderKey = key;
            int topColor = brighten(bubbleColor, 0.18f);
            int bottomColor = darken(bubbleColor, 0.22f);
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
        return (0.2126 * r + 0.7152 * g + 0.0722 * b) > 0.62;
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
