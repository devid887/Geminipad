package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;

import java.util.Random;

/**
 * Live real-time stroke preview canvas for FloatSketch v5.1.2 Pen & Highlighter Studio Popover.
 * Renders the exact active pen or highlighter texture, color, opacity, and thickness.
 */
public final class StrokePreviewView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wavePath = new Path();
    private final Path ribbonPath = new Path();

    private boolean highlighterMode = false;
    private SketchView.PenEngine penEngine = SketchView.PenEngine.BALLPOINT;
    private SketchView.HighlighterEngine hlEngine = SketchView.HighlighterEngine.CHISEL;
    private int inkColor = ThemePalette.ESPRESSO;
    private float sizeDp = 4.0f;
    private int opacityPercent = 100;
    private int bgColor;
    private int borderColor;

    public StrokePreviewView(Context context, ThemePalette palette) {
        super(context);
        this.bgColor = palette.isDark ? 0xFF23190F : 0xFFFFF8F0;
        this.borderColor = palette.border;
        applyBackground();
        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setMaskFilter(new BlurMaskFilter(dp(2f), BlurMaskFilter.Blur.NORMAL));
    }

    private void applyBackground() {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(12f));
        gd.setStroke(Math.round(dp(1f)), borderColor);
        setBackground(gd);
    }

    public void updatePen(SketchView.PenEngine engine, int color, float sizeDp, int opacityPct) {
        this.highlighterMode = false;
        this.penEngine = (engine != null) ? engine : SketchView.PenEngine.BALLPOINT;
        this.inkColor = color;
        this.sizeDp = Math.max(1.5f, Math.min(36f, sizeDp));
        this.opacityPercent = Math.max(10, Math.min(100, opacityPct));
        // Auto-adjust preview paper contrast if ink matches background
        boolean lightInk = isLight(color);
        this.bgColor = lightInk ? 0xFF241A10 : 0xFFFFF8F0;
        applyBackground();
        invalidate();
    }

    public void updateHighlighter(SketchView.HighlighterEngine engine, int color, float sizeDp, int opacityPct) {
        this.highlighterMode = true;
        this.hlEngine = (engine != null) ? engine : SketchView.HighlighterEngine.CHISEL;
        this.inkColor = color;
        this.sizeDp = Math.max(8f, Math.min(56f, sizeDp));
        this.opacityPercent = Math.max(10, Math.min(100, opacityPct));
        boolean lightInk = isLight(color);
        this.bgColor = lightInk ? 0xFF241A10 : 0xFFFFF8F0;
        applyBackground();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int h = Math.round(dp(64f));
        setMeasuredDimension(resolveSize(Math.round(dp(240f)), widthMeasureSpec),
                resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 1f || h <= 1f) return;

        float pad = dp(18f);
        float mid = h * 0.5f;
        float amp = Math.min(h * 0.28f, dp(16f));

        // Clamp visual stroke width slightly so very thick markers still show graceful curves
        float strokePx = Math.min(h * 0.62f, dp(sizeDp));
        int alpha = Math.round(Color.alpha(inkColor) * (opacityPercent / 100f));
        int drawColor = Color.argb(Math.max(12, Math.min(255, alpha)),
                Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));

        if (highlighterMode) {
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(drawColor);
            paint.setStrokeWidth(strokePx);
            if (hlEngine == SketchView.HighlighterEngine.STRAIGHT_UNDERLINE) {
                paint.setStrokeCap(Paint.Cap.SQUARE);
                canvas.drawLine(pad, mid, w - pad, mid, paint);
            } else {
                paint.setStrokeCap(hlEngine == SketchView.HighlighterEngine.CHISEL
                        ? Paint.Cap.SQUARE : Paint.Cap.ROUND);
                paint.setStrokeJoin(hlEngine == SketchView.HighlighterEngine.CHISEL
                        ? Paint.Join.BEVEL : Paint.Join.ROUND);
                wavePath.reset();
                wavePath.moveTo(pad, mid + amp * 0.22f);
                wavePath.cubicTo(w * 0.34f, mid - amp * 0.68f, w * 0.66f, mid + amp * 0.68f, w - pad, mid - amp * 0.20f);
                canvas.drawPath(wavePath, paint);
            }
            return;
        }

        wavePath.reset();
        wavePath.moveTo(pad, mid + amp * 0.25f);
        wavePath.cubicTo(w * 0.33f, mid - amp, w * 0.67f, mid + amp, w - pad, mid - amp * 0.22f);

        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(drawColor);
        paint.setStrokeWidth(strokePx);

        switch (penEngine) {
            case BALLPOINT:
                paint.setAlpha(Math.round(alpha * (235f / 255f)));
                canvas.drawPath(wavePath, paint);
                break;

            case FOUNTAIN:
                drawRibbon(canvas, pad, w - pad, mid, amp, strokePx, drawColor, false);
                break;

            case BRUSH:
                drawRibbon(canvas, pad, w - pad, mid, amp, strokePx, drawColor, true);
                break;

            case PENCIL: {
                Bitmap grain = createGrainBitmap(drawColor);
                paint.setShader(new BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
                paint.setAlpha(Math.round(alpha * 0.78f));
                paint.setStrokeWidth(strokePx * 1.12f);
                canvas.drawPath(wavePath, paint);
                paint.setShader(null);
                paint.setAlpha(Math.round(alpha * 0.22f));
                paint.setStrokeWidth(strokePx * 1.48f);
                canvas.drawPath(wavePath, paint);
                break;
            }

            case FINELINER:
                paint.setStrokeCap(Paint.Cap.BUTT);
                paint.setStrokeJoin(Paint.Join.MITER);
                paint.setStrokeWidth(Math.max(1.5f, strokePx * 0.85f));
                canvas.drawPath(wavePath, paint);
                break;

            case DASHED: {
                float dash = Math.max(dp(6f), strokePx * 2.1f);
                float gap = Math.max(dp(5f), strokePx * 1.7f);
                paint.setPathEffect(new DashPathEffect(new float[] { dash, gap }, 0f));
                canvas.drawPath(wavePath, paint);
                paint.setPathEffect(null);
                break;
            }
        }
    }

    private void drawRibbon(Canvas canvas, float x0, float x1, float mid, float amp,
                            float strokePx, int color, boolean softBrush) {
        int steps = 28;
        float[] lx = new float[steps + 1];
        float[] ly = new float[steps + 1];
        float[] rx = new float[steps + 1];
        float[] ry = new float[steps + 1];
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float x = x0 + (x1 - x0) * t;
            float y = mid + (float) Math.sin(t * Math.PI * 2.0) * amp * 0.75f;
            float taper = (i == 0 || i == steps) ? 0.24f : ((i == 1 || i == steps - 1) ? 0.62f : 1.0f);
            float mod = softBrush
                    ? (0.45f + 0.90f * (float) Math.abs(Math.sin(t * Math.PI * 1.6 + 0.3)))
                    : (0.28f + 1.05f * (float) Math.abs(Math.cos(t * Math.PI * 1.7 - 0.5)));
            float hw = Math.max(0.7f, strokePx * mod * taper * 0.45f);
            lx[i] = x;
            ly[i] = y - hw;
            rx[i] = x;
            ry[i] = y + hw;
        }
        ribbonPath.reset();
        ribbonPath.moveTo(lx[0], ly[0]);
        for (int i = 1; i <= steps; i++) ribbonPath.lineTo(lx[i], ly[i]);
        for (int i = steps; i >= 0; i--) ribbonPath.lineTo(rx[i], ry[i]);
        ribbonPath.close();

        if (softBrush) {
            haloPaint.setColor(Color.argb(Math.round(Color.alpha(color) * 0.30f),
                    Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawPath(ribbonPath, haloPaint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(ribbonPath, paint);
    }

    private static Bitmap createGrainBitmap(int color) {
        int size = 24;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Random r = new Random(0xC0FFEEL);
        int red = Color.red(color), green = Color.green(color), blue = Color.blue(color);
        int baseA = Color.alpha(color);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int a = Math.round(baseA * (0.35f + r.nextFloat() * 0.65f));
                bmp.setPixel(x, y, Color.argb(a, red, green, blue));
            }
        }
        return bmp;
    }

    private static boolean isLight(int color) {
        double lum = 0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color);
        return lum > 175.0;
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
