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
import android.util.TypedValue;
import android.view.View;

import java.util.Random;

/**
 * Live mini stroke-preview swatch for each of the 6 distinct pen engines in FloatSketch v5.1.1.
 */
public final class PenSwatchView extends View {

    private final SketchView.PenEngine engine;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int inkColor;

    public PenSwatchView(Context context, SketchView.PenEngine engine, int inkColor) {
        super(context);
        this.engine = engine;
        this.inkColor = inkColor;
    }

    public void setInkColor(int color) {
        this.inkColor = color;
        invalidate();
    }

    public void setStrokeColor(int color) {
        setInkColor(color);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = Math.round(dp(56));
        int h = Math.round(dp(24));
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float pad = dp(5);
        float mid = h * 0.52f;
        float amp = h * 0.24f;

        path.reset();
        path.moveTo(pad, mid + amp * 0.3f);
        path.cubicTo(w * 0.32f, mid - amp, w * 0.68f, mid + amp, w - pad, mid - amp * 0.25f);

        paint.reset();
        paint.setAntiAlias(true);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(inkColor);

        switch (engine) {
            case BALLPOINT:
                paint.setAlpha(235);
                paint.setStrokeWidth(dp(2.4f));
                canvas.drawPath(path, paint);
                break;

            case FOUNTAIN: {
                // Dramatic thick-to-thin calligraphic ribbon preview
                paint.setStyle(Paint.Style.FILL);
                Path rib = new Path();
                int steps = 20;
                float[] xs = new float[steps + 1];
                float[] ys = new float[steps + 1];
                float[] ws = new float[steps + 1];
                for (int i = 0; i <= steps; i++) {
                    float t = i / (float) steps;
                    xs[i] = pad + (w - pad * 2f) * t;
                    ys[i] = mid + (float) Math.sin(t * Math.PI * 2.0) * amp * 0.72f;
                    ws[i] = dp(1.0f) + dp(3.6f) * (float) Math.abs(Math.cos(t * Math.PI * 1.4 - 0.5));
                }
                rib.moveTo(xs[0], ys[0] - ws[0] * 0.5f);
                for (int i = 1; i <= steps; i++) rib.lineTo(xs[i], ys[i] - ws[i] * 0.5f);
                for (int i = steps; i >= 0; i--) rib.lineTo(xs[i], ys[i] + ws[i] * 0.5f);
                rib.close();
                canvas.drawPath(rib, paint);
                break;
            }

            case PENCIL: {
                Bitmap grain = createMiniGrainBitmap(inkColor);
                paint.setShader(new BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
                paint.setAlpha(180);
                paint.setStrokeWidth(dp(3.4f));
                canvas.drawPath(path, paint);
                break;
            }

            case BRUSH:
                paint.setStrokeWidth(dp(4.8f));
                paint.setAlpha(205);
                paint.setMaskFilter(new BlurMaskFilter(dp(1.2f), BlurMaskFilter.Blur.NORMAL));
                canvas.drawPath(path, paint);
                break;

            case FINELINER:
                paint.setAlpha(255);
                paint.setStrokeWidth(dp(1.5f));
                canvas.drawPath(path, paint);
                break;

            case DASHED:
                paint.setAlpha(245);
                paint.setStrokeWidth(dp(2.2f));
                paint.setPathEffect(new DashPathEffect(new float[] { dp(5f), dp(4f) }, 0f));
                canvas.drawPath(path, paint);
                break;
        }
    }

    private static Bitmap createMiniGrainBitmap(int inkColor) {
        int size = 16;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Random r = new Random(42L);
        int red = Color.red(inkColor), green = Color.green(inkColor), blue = Color.blue(inkColor);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int a = 90 + r.nextInt(140);
                bmp.setPixel(x, y, Color.argb(a, red, green, blue));
            }
        }
        return bmp;
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
