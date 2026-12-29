package com.floatsketch.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Pure-Java interactive Color Studio featuring:
 * - 2D Saturation/Value shade square
 * - Horizontal 360° Hue spectrum bar
 * - Alpha/Opacity slider (10%–100%)
 * - Live preview swatch + editable #RRGGBB hex input
 * - 6 theme-matched curated quick swatches
 * - Persistent user Saved Custom Swatches row (+ to save, long-press to remove)
 */
public class ColorStudioView extends LinearLayout {

    public interface OnColorSelectedListener {
        void onColorChanged(int argbColor);
    }

    public static final int[] QUICK_SWATCHES = new int[] {
            0xFF342617, // Deep Espresso
            0xFF765A40, // Khaki Bronze
            0xFFFBECDC, // Cream
            0xFF3A5A40, // Botanical Sage
            0xFF8C3B2B, // Roasted Terracotta
            0xFF2E4A62  // Ink Slate
    };

    private final BubblePrefs prefs;
    private final ThemePalette palette;
    private final OnColorSelectedListener listener;

    private final SvSquareView svSquare;
    private final HueBarView hueBar;
    private final AlphaBarView alphaBar;
    private final View previewSwatch;
    private final EditText hexInput;
    private final LinearLayout customSwatchRow;

    private float currentHue = 28f;
    private float currentSat = 0.56f;
    private float currentVal = 0.20f;
    private int currentAlpha = 255;
    private boolean suppressHexWatcher = false;

    public ColorStudioView(Context context, BubblePrefs prefs, ThemePalette palette,
                           int initialColor, OnColorSelectedListener listener) {
        super(context);
        this.prefs = prefs;
        this.palette = palette;
        this.listener = listener;

        setOrientation(VERTICAL);
        setPadding(dp(12), dp(12), dp(12), dp(10));
        setBackground(makeRoundedBg(palette.card, dp(20), palette.border, dp(1)));
        setElevation(dp(16));

        float[] hsv = new float[3];
        Color.colorToHSV(initialColor, hsv);
        currentHue = hsv[0];
        currentSat = hsv[1];
        currentVal = hsv[2];
        currentAlpha = Math.max(26, Color.alpha(initialColor));

        // 2D Saturation / Value shade square
        svSquare = new SvSquareView(context);
        LayoutParams svLp = new LayoutParams(dp(236), dp(132));
        svLp.bottomMargin = dp(10);
        addView(svSquare, svLp);

        // Horizontal 360° Hue spectrum bar
        hueBar = new HueBarView(context);
        LayoutParams hbLp = new LayoutParams(dp(236), dp(22));
        hbLp.bottomMargin = dp(8);
        addView(hueBar, hbLp);

        // Opacity / Alpha slider (10% - 100%)
        alphaBar = new AlphaBarView(context);
        LayoutParams abLp = new LayoutParams(dp(236), dp(22));
        abLp.bottomMargin = dp(10);
        addView(alphaBar, abLp);

        // Live preview swatch + #RRGGBB editable input
        LinearLayout previewRow = new LinearLayout(context);
        previewRow.setOrientation(HORIZONTAL);
        previewRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams prLp = new LayoutParams(dp(236), LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(10);
        previewRow.setLayoutParams(prLp);

        previewSwatch = new View(context);
        LayoutParams psLp = new LayoutParams(dp(34), dp(34));
        psLp.setMarginEnd(dp(10));
        previewRow.addView(previewSwatch, psLp);

        hexInput = new EditText(context);
        hexInput.setSingleLine(true);
        hexInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hexInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hexInput.setTextColor(palette.textPrimary);
        hexInput.setHintTextColor(palette.textSecondary);
        hexInput.setHint("#RRGGBB");
        hexInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hexInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        hexInput.setFilters(new InputFilter[] { new InputFilter.LengthFilter(7) });
        hexInput.setBackground(makeRoundedBg(palette.elevated, dp(10), palette.border, dp(1)));
        hexInput.setPadding(dp(10), dp(7), dp(10), dp(7));
        hexInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressHexWatcher) {
                    return;
                }
                String txt = s.toString().trim();
                if (txt.length() == 7 && txt.startsWith("#")) {
                    try {
                        int parsed = Color.parseColor(txt);
                        float[] newHsv = new float[3];
                        Color.colorToHSV(parsed, newHsv);
                        currentHue = newHsv[0];
                        currentSat = newHsv[1];
                        currentVal = newHsv[2];
                        refreshVisuals(false);
                        emitColor();
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        });
        previewRow.addView(hexInput, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(previewRow);

        // 6 curated theme-matched quick swatches
        LinearLayout quickRow = new LinearLayout(context);
        quickRow.setOrientation(HORIZONTAL);
        quickRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams qrLp = new LayoutParams(dp(236), LayoutParams.WRAP_CONTENT);
        qrLp.bottomMargin = dp(8);
        quickRow.setLayoutParams(qrLp);

        for (int i = 0; i < QUICK_SWATCHES.length; i++) {
            final int c = QUICK_SWATCHES[i];
            View sw = new View(context);
            LayoutParams slp = new LayoutParams(dp(28), dp(28));
            if (i < QUICK_SWATCHES.length - 1) {
                slp.setMarginEnd(dp(10));
            }
            sw.setLayoutParams(slp);
            sw.setBackground(makeCircleBg(c, palette.border));
            sw.setOnClickListener(v -> setColorInternal(c, true));
            quickRow.addView(sw);
        }
        addView(quickRow);

        // Saved Custom Swatches row (+ to save, long-press to remove)
        TextView savedLabel = new TextView(context);
        savedLabel.setText("SAVED SWATCHES");
        savedLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        savedLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        savedLabel.setLetterSpacing(0.10f);
        savedLabel.setTextColor(palette.textSecondary);
        LayoutParams slLp = new LayoutParams(dp(236), LayoutParams.WRAP_CONTENT);
        slLp.bottomMargin = dp(5);
        addView(savedLabel, slLp);

        HorizontalScrollView savedScroll = new HorizontalScrollView(context);
        savedScroll.setHorizontalScrollBarEnabled(false);
        customSwatchRow = new LinearLayout(context);
        customSwatchRow.setOrientation(HORIZONTAL);
        customSwatchRow.setGravity(Gravity.CENTER_VERTICAL);
        savedScroll.addView(customSwatchRow);
        addView(savedScroll, new LayoutParams(dp(236), LayoutParams.WRAP_CONTENT));

        rebuildCustomSwatches();
        refreshVisuals(true);
    }

    public EditText getHexInput() {
        return hexInput;
    }

    public void setColor(int argbColor) {
        setColorInternal(argbColor, false);
    }

    private void setColorInternal(int argbColor, boolean notify) {
        float[] hsv = new float[3];
        Color.colorToHSV(argbColor, hsv);
        currentHue = hsv[0];
        currentSat = hsv[1];
        currentVal = hsv[2];
        currentAlpha = Math.max(26, Color.alpha(argbColor));
        refreshVisuals(true);
        if (notify) {
            emitColor();
        }
    }

    public int getCurrentColor() {
        return Color.HSVToColor(currentAlpha, new float[] { currentHue, currentSat, currentVal });
    }

    private void emitColor() {
        if (listener != null) {
            listener.onColorChanged(getCurrentColor());
        }
    }

    private void refreshVisuals(boolean updateHexText) {
        int argb = getCurrentColor();
        previewSwatch.setBackground(makeRoundedBg(argb, dp(10), palette.border, dp(1)));
        svSquare.invalidate();
        hueBar.invalidate();
        alphaBar.invalidate();

        if (updateHexText) {
            suppressHexWatcher = true;
            String hex = String.format("#%06X", (0xFFFFFF & argb));
            hexInput.setText(hex);
            hexInput.setSelection(hex.length());
            suppressHexWatcher = false;
        }
    }

    private void rebuildCustomSwatches() {
        customSwatchRow.removeAllViews();

        TextView addBtn = new TextView(getContext());
        addBtn.setText("+");
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        addBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        addBtn.setTextColor(palette.textPrimary);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setBackground(makeCircleBg(palette.elevated, palette.border));
        LayoutParams alp = new LayoutParams(dp(28), dp(28));
        alp.setMarginEnd(dp(8));
        addBtn.setLayoutParams(alp);
        addBtn.setContentDescription("Save current color swatch");
        addBtn.setOnClickListener(v -> {
            prefs.addCustomSwatch(getCurrentColor());
            rebuildCustomSwatches();
            Toast.makeText(getContext(), "Swatch saved", Toast.LENGTH_SHORT).show();
        });
        customSwatchRow.addView(addBtn);

        List<Integer> saved = prefs.getCustomSwatches();
        for (int i = 0; i < saved.size(); i++) {
            final int idx = i;
            final int col = saved.get(i);
            View sw = new View(getContext());
            LayoutParams slp = new LayoutParams(dp(28), dp(28));
            slp.setMarginEnd(dp(8));
            sw.setLayoutParams(slp);
            sw.setBackground(makeCircleBg(col, palette.border));
            sw.setOnClickListener(v -> setColorInternal(col, true));
            sw.setOnLongClickListener(v -> {
                prefs.removeCustomSwatchAt(idx);
                rebuildCustomSwatches();
                Toast.makeText(getContext(), "Swatch removed", Toast.LENGTH_SHORT).show();
                return true;
            });
            customSwatchRow.addView(sw);
        }
    }

    private GradientDrawable makeCircleBg(int fill, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fill);
        gd.setStroke(dp(1), stroke);
        return gd;
    }

    private GradientDrawable makeRoundedBg(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeW > 0) {
            gd.setStroke(strokeW, stroke);
        }
        return gd;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        ));
    }

    private final class SvSquareView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float cachedHue = -1f;
        private Shader valShader;
        private int cachedH = -1;

        SvSquareView(Context context) {
            super(context);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(2));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            borderPaint.setColor(palette.border);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int w = Math.max(1, getWidth());
            int h = Math.max(1, getHeight());
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                    || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(true);
                currentSat = Math.max(0f, Math.min(1f, event.getX() / w));
                currentVal = 1f - Math.max(0f, Math.min(1f, event.getY() / h));
                refreshVisuals(true);
                emitColor();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (valShader == null || cachedH != h) {
                cachedH = h;
                valShader = new LinearGradient(0f, 0f, 0f, h, 0xFFFFFFFF, 0xFF000000, Shader.TileMode.CLAMP);
            }
            if (cachedHue != currentHue) {
                cachedHue = currentHue;
                int pureHue = Color.HSVToColor(new float[] { currentHue, 1f, 1f });
                Shader satShader = new LinearGradient(0f, 0f, w, 0f, 0xFFFFFFFF, pureHue, Shader.TileMode.CLAMP);
                paint.setShader(new ComposeShader(valShader, satShader, PorterDuff.Mode.MULTIPLY));
            }

            rect.set(0f, 0f, w, h);
            float r = dp(12);
            canvas.drawRoundRect(rect, r, r, paint);
            canvas.drawRoundRect(rect, r, r, borderPaint);

            float px = currentSat * w;
            float py = (1f - currentVal) * h;
            ringPaint.setColor(currentVal > 0.55f && currentSat < 0.45f ? 0xFF342617 : 0xFFFFFFFF);
            canvas.drawCircle(px, py, dp(7), ringPaint);
        }
    }

    private final class HueBarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] spectrum = new int[] {
                0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF,
                0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
        };

        HueBarView(Context context) {
            super(context);
            thumbPaint.setStyle(Paint.Style.STROKE);
            thumbPaint.setStrokeWidth(dp(2));
            thumbPaint.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0) {
                paint.setShader(new LinearGradient(0f, 0f, w, 0f, spectrum, null, Shader.TileMode.CLAMP));
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int w = Math.max(1, getWidth());
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                    || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(true);
                float frac = Math.max(0f, Math.min(1f, event.getX() / w));
                currentHue = frac * 360f;
                refreshVisuals(true);
                emitColor();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float h = getHeight();
            float r = h * 0.5f;
            rect.set(0f, 0f, getWidth(), h);
            canvas.drawRoundRect(rect, r, r, paint);

            float tx = Math.max(r, Math.min(getWidth() - r, (currentHue / 360f) * getWidth()));
            canvas.drawCircle(tx, h * 0.5f, h * 0.42f, thumbPaint);
        }
    }

    private final class AlphaBarView extends View {
        private final Paint checkerPaint = new Paint();
        private final Paint gradientPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        AlphaBarView(Context context) {
            super(context);
            checkerPaint.setColor(0x33765A40);
            thumbPaint.setStyle(Paint.Style.STROKE);
            thumbPaint.setStrokeWidth(dp(2));
            thumbPaint.setColor(palette.textPrimary);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            borderPaint.setColor(palette.border);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int w = Math.max(1, getWidth());
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                    || event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                getParent().requestDisallowInterceptTouchEvent(true);
                float frac = Math.max(0.10f, Math.min(1f, event.getX() / w));
                currentAlpha = Math.round(frac * 255f);
                refreshVisuals(false);
                emitColor();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float r = h * 0.5f;
            int step = dp(6);
            for (int y = 0; y < h; y += step) {
                for (int x = 0; x < w; x += step) {
                    if (((x / step) + (y / step)) % 2 == 0) {
                        canvas.drawRect(x, y, x + step, y + step, checkerPaint);
                    }
                }
            }

            int opaque = Color.HSVToColor(255, new float[] { currentHue, currentSat, currentVal });
            int transp = Color.HSVToColor(26, new float[] { currentHue, currentSat, currentVal });
            gradientPaint.setShader(new LinearGradient(0f, 0f, w, 0f, transp, opaque, Shader.TileMode.CLAMP));
            rect.set(0f, 0f, w, h);
            canvas.drawRoundRect(rect, r, r, gradientPaint);
            canvas.drawRoundRect(rect, r, r, borderPaint);

            float frac = (currentAlpha / 255f - 0.10f) / 0.90f;
            frac = Math.max(0f, Math.min(1f, frac));
            float tx = r + frac * Math.max(0f, w - h);
            canvas.drawCircle(tx, h * 0.5f, h * 0.42f, thumbPaint);
        }
    }
}
