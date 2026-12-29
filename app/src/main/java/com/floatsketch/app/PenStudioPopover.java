package com.floatsketch.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/**
 * Floating Pen & Highlighter Studio Popover for FloatSketch v5.1.2.
 * Shows live StrokePreviewView, continuous thickness slider, 4 scaled-circle presets,
 * opacity slider, and the 6 Pen or 3 Highlighter engines with independent per-engine persistence.
 */
public final class PenStudioPopover extends LinearLayout {

    public enum Mode { PEN, HIGHLIGHTER }

    public interface OnStyleChangedListener {
        void onPenChanged(SketchView.PenEngine engine, float sizeDp, int opacityPct);
        void onHighlighterChanged(SketchView.HighlighterEngine engine, float sizeDp, int opacityPct);
    }

    private static final float[] PEN_PRESETS = new float[] { 2.0f, 4.0f, 8.0f, 16.0f };
    private static final String[] PEN_PRESET_LABELS = new String[] { "Fine", "Medium", "Bold", "Marker" };
    private static final float[] HL_PRESETS = new float[] { 10f, 18f, 28f, 42f };
    private static final String[] HL_PRESET_LABELS = new String[] { "Fine", "Medium", "Bold", "Wide" };

    private final ThemePalette palette;
    private final BubblePrefs prefs;
    private final OnStyleChangedListener listener;

    private Mode mode = Mode.PEN;
    private SketchView.PenEngine penEngine = SketchView.PenEngine.BALLPOINT;
    private SketchView.HighlighterEngine hlEngine = SketchView.HighlighterEngine.CHISEL;
    private int inkColor = ThemePalette.ESPRESSO;
    private float currentSizeDp = BubblePrefs.DEFAULT_PEN_DP;
    private int currentOpacityPct = 100;

    private final TextView titleView;
    private final StrokePreviewView previewView;
    private final TextView sizeValueView;
    private final SeekBar sizeSlider;
    private final LinearLayout presetRow;
    private final TextView opacityValueView;
    private final SeekBar opacitySlider;
    private final LinearLayout enginesContainer;
    private boolean updatingUi = false;

    public PenStudioPopover(Context context, ThemePalette palette, BubblePrefs prefs,
                            OnStyleChangedListener listener) {
        super(context);
        this.palette = palette;
        this.prefs = prefs;
        this.listener = listener;

        setOrientation(VERTICAL);
        int pad = dp(12);
        setPadding(pad, pad, pad, pad);
        setElevation(dp(28));
        setClickable(true);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setColor(palette.isDark ? 0xF5261C12 : 0xF5FBECDC);
        cardBg.setCornerRadius(dp(20));
        cardBg.setStroke(dp(1), palette.isDark ? 0x66E4C7AB : 0x55765A40);
        setBackground(cardBg);

        // Header
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        titleView = new TextView(context);
        titleView.setText("Pen Studio");
        titleView.setTextColor(palette.textPrimary);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        titleView.setTypeface(Typeface.SERIF, Typeface.BOLD);
        header.addView(titleView, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        addView(header);

        // Live Stroke Preview
        previewView = new StrokePreviewView(context, palette);
        LayoutParams prevLp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(64));
        prevLp.topMargin = dp(8);
        addView(previewView, prevLp);

        // Thickness label + value
        LinearLayout sizeHead = new LinearLayout(context);
        sizeHead.setOrientation(HORIZONTAL);
        sizeHead.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams shLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        shLp.topMargin = dp(10);
        TextView sizeLbl = makeMicroLabel(context, "THICKNESS");
        sizeHead.addView(sizeLbl, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        sizeValueView = makePillValue(context, "4.0pt");
        sizeHead.addView(sizeValueView);
        addView(sizeHead, shLp);

        sizeSlider = makeStyledSeekBar(context);
        sizeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (updatingUi) return;
                if (mode == Mode.PEN) {
                    currentSizeDp = BubblePrefs.MIN_PEN_DP + progress * 0.5f;
                    prefs.setPenSizeDp(penEngine.name(), currentSizeDp);
                    updatePreviewAndReadouts();
                    highlightPresets();
                    if (PenStudioPopover.this.listener != null) {
                        PenStudioPopover.this.listener.onPenChanged(penEngine, currentSizeDp, currentOpacityPct);
                    }
                } else {
                    currentSizeDp = BubblePrefs.MIN_HL_DP + progress;
                    prefs.setHighlighterSizeDp(hlEngine.name(), currentSizeDp);
                    updatePreviewAndReadouts();
                    highlightPresets();
                    if (PenStudioPopover.this.listener != null) {
                        PenStudioPopover.this.listener.onHighlighterChanged(hlEngine, currentSizeDp, currentOpacityPct);
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        addView(sizeSlider, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 4 One-tap Size Presets
        presetRow = new LinearLayout(context);
        presetRow.setOrientation(HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams prLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(4);
        addView(presetRow, prLp);

        // Opacity label + value
        LinearLayout opHead = new LinearLayout(context);
        opHead.setOrientation(HORIZONTAL);
        opHead.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams ohLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ohLp.topMargin = dp(10);
        TextView opLbl = makeMicroLabel(context, "OPACITY");
        opHead.addView(opLbl, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        opacityValueView = makePillValue(context, "100%");
        opHead.addView(opacityValueView);
        addView(opHead, ohLp);

        opacitySlider = makeStyledSeekBar(context);
        opacitySlider.setMax(BubblePrefs.MAX_STROKE_OPACITY - BubblePrefs.MIN_STROKE_OPACITY);
        opacitySlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (updatingUi) return;
                currentOpacityPct = BubblePrefs.MIN_STROKE_OPACITY + progress;
                if (mode == Mode.PEN) {
                    prefs.setPenOpacityPercent(penEngine.name(), currentOpacityPct);
                    updatePreviewAndReadouts();
                    if (PenStudioPopover.this.listener != null) {
                        PenStudioPopover.this.listener.onPenChanged(penEngine, currentSizeDp, currentOpacityPct);
                    }
                } else {
                    prefs.setHighlighterOpacityPercent(hlEngine.name(), currentOpacityPct);
                    updatePreviewAndReadouts();
                    if (PenStudioPopover.this.listener != null) {
                        PenStudioPopover.this.listener.onHighlighterChanged(hlEngine, currentSizeDp, currentOpacityPct);
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        addView(opacitySlider, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Divider + Engine picker
        View div = new View(context);
        div.setBackgroundColor(palette.isDark ? 0x33E4C7AB : 0x33765A40);
        LayoutParams dlp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(1));
        dlp.topMargin = dp(10);
        dlp.bottomMargin = dp(8);
        addView(div, dlp);

        enginesContainer = new LinearLayout(context);
        enginesContainer.setOrientation(VERTICAL);
        addView(enginesContainer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void showPen(SketchView.PenEngine activeEngine, int color) {
        this.mode = Mode.PEN;
        this.penEngine = (activeEngine != null) ? activeEngine : SketchView.PenEngine.BALLPOINT;
        this.inkColor = color;
        this.currentSizeDp = prefs.getPenSizeDp(penEngine.name());
        this.currentOpacityPct = prefs.getPenOpacityPercent(penEngine.name());
        titleView.setText("Pen Studio");
        rebuildContent();
    }

    public void showHighlighter(SketchView.HighlighterEngine activeEngine, int color) {
        this.mode = Mode.HIGHLIGHTER;
        this.hlEngine = (activeEngine != null) ? activeEngine : SketchView.HighlighterEngine.CHISEL;
        this.inkColor = color;
        this.currentSizeDp = prefs.getHighlighterSizeDp(hlEngine.name());
        this.currentOpacityPct = prefs.getHighlighterOpacityPercent(hlEngine.name());
        titleView.setText("Highlighter Studio");
        rebuildContent();
    }

    public void updateInkColor(int color) {
        this.inkColor = color;
        updatePreviewAndReadouts();
        rebuildEngines();
    }

    public Mode getMode() { return mode; }

    private void rebuildContent() {
        updatingUi = true;
        if (mode == Mode.PEN) {
            int max = Math.round((BubblePrefs.MAX_PEN_DP - BubblePrefs.MIN_PEN_DP) * 2f);
            sizeSlider.setMax(max);
            sizeSlider.setProgress(Math.round((currentSizeDp - BubblePrefs.MIN_PEN_DP) * 2f));
        } else {
            int max = Math.round(BubblePrefs.MAX_HL_DP - BubblePrefs.MIN_HL_DP);
            sizeSlider.setMax(max);
            sizeSlider.setProgress(Math.round(currentSizeDp - BubblePrefs.MIN_HL_DP));
        }
        opacitySlider.setProgress(currentOpacityPct - BubblePrefs.MIN_STROKE_OPACITY);
        updatingUi = false;

        rebuildPresets();
        rebuildEngines();
        updatePreviewAndReadouts();
    }

    private void rebuildPresets() {
        presetRow.removeAllViews();
        float[] values = (mode == Mode.PEN) ? PEN_PRESETS : HL_PRESETS;
        String[] labels = (mode == Mode.PEN) ? PEN_PRESET_LABELS : HL_PRESET_LABELS;
        for (int i = 0; i < values.length; i++) {
            final float target = values[i];
            LinearLayout chip = new LinearLayout(getContext());
            chip.setOrientation(VERTICAL);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(6), dp(4), dp(6));
            chip.setTag(target);

            CircleDotView dot = new CircleDotView(getContext(),
                    mode == Mode.PEN ? (4f + i * 3.5f) : (7f + i * 3.2f),
                    palette.textPrimary);
            chip.addView(dot, new LayoutParams(dp(22), dp(22)));

            TextView tv = new TextView(getContext());
            tv.setText(labels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            tv.setTextColor(palette.textSecondary);
            LayoutParams tlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(2);
            chip.addView(tv, tlp);

            chip.setOnClickListener(v -> {
                currentSizeDp = target;
                updatingUi = true;
                if (mode == Mode.PEN) {
                    sizeSlider.setProgress(Math.round((currentSizeDp - BubblePrefs.MIN_PEN_DP) * 2f));
                    prefs.setPenSizeDp(penEngine.name(), currentSizeDp);
                    if (listener != null) listener.onPenChanged(penEngine, currentSizeDp, currentOpacityPct);
                } else {
                    sizeSlider.setProgress(Math.round(currentSizeDp - BubblePrefs.MIN_HL_DP));
                    prefs.setHighlighterSizeDp(hlEngine.name(), currentSizeDp);
                    if (listener != null) listener.onHighlighterChanged(hlEngine, currentSizeDp, currentOpacityPct);
                }
                updatingUi = false;
                updatePreviewAndReadouts();
                highlightPresets();
            });

            LayoutParams clp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.leftMargin = dp(6);
            presetRow.addView(chip, clp);
        }
        highlightPresets();
    }

    private void highlightPresets() {
        for (int i = 0; i < presetRow.getChildCount(); i++) {
            View child = presetRow.getChildAt(i);
            float val = (child.getTag() instanceof Float) ? (Float) child.getTag() : -1f;
            boolean active = Math.abs(val - currentSizeDp) < 0.75f;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(11));
            bg.setColor(active
                    ? (palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                    : (palette.isDark ? 0xFF2F2317 : 0xFFEAD4BD));
            bg.setStroke(dp(1), active ? palette.activePillBg : palette.border);
            child.setBackground(bg);

            if (child instanceof LinearLayout) {
                LinearLayout ll = (LinearLayout) child;
                int fg = active
                        ? (palette.isDark ? ThemePalette.ESPRESSO : ThemePalette.CREAM)
                        : palette.textPrimary;
                if (ll.getChildCount() > 0 && ll.getChildAt(0) instanceof CircleDotView) {
                    ((CircleDotView) ll.getChildAt(0)).setColor(fg);
                }
                if (ll.getChildCount() > 1 && ll.getChildAt(1) instanceof TextView) {
                    ((TextView) ll.getChildAt(1)).setTextColor(active ? fg : palette.textSecondary);
                }
            }
        }
    }

    private void rebuildEngines() {
        enginesContainer.removeAllViews();
        if (mode == Mode.PEN) {
            TextView lbl = makeMicroLabel(getContext(), "PEN ENGINE");
            LayoutParams lLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lLp.bottomMargin = dp(6);
            enginesContainer.addView(lbl, lLp);

            SketchView.PenEngine[] all = SketchView.PenEngine.values();
            LinearLayout row = null;
            for (int i = 0; i < all.length; i++) {
                if (i % 2 == 0) {
                    row = new LinearLayout(getContext());
                    row.setOrientation(HORIZONTAL);
                    LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
                    if (i > 0) rlp.topMargin = dp(6);
                    enginesContainer.addView(row, rlp);
                }
                final SketchView.PenEngine e = all[i];
                boolean active = (e == penEngine);
                LinearLayout item = new LinearLayout(getContext());
                item.setOrientation(VERTICAL);
                item.setGravity(Gravity.CENTER_HORIZONTAL);
                item.setPadding(dp(8), dp(6), dp(8), dp(6));

                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(12));
                bg.setColor(active
                        ? (palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                        : (palette.isDark ? 0xFF2F2317 : 0xFFEAD4BD));
                bg.setStroke(dp(1), active ? palette.activePillBg : palette.border);
                item.setBackground(bg);

                int fg = active ? (palette.isDark ? ThemePalette.ESPRESSO : ThemePalette.CREAM) : palette.textPrimary;
                int swatchColor = isLightColor(inkColor) && !active && !palette.isDark
                        ? ThemePalette.ESPRESSO : (active ? fg : inkColor);
                PenSwatchView swatch = new PenSwatchView(getContext(), e, swatchColor);
                item.addView(swatch, new LayoutParams(dp(58), dp(22)));

                TextView tv = new TextView(getContext());
                tv.setText(e.label);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                tv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
                tv.setTextColor(fg);
                item.addView(tv);

                item.setOnClickListener(v -> {
                    penEngine = e;
                    prefs.setPenEngineName(e.name());
                    currentSizeDp = prefs.getPenSizeDp(e.name());
                    currentOpacityPct = prefs.getPenOpacityPercent(e.name());
                    rebuildContent();
                    if (listener != null) listener.onPenChanged(penEngine, currentSizeDp, currentOpacityPct);
                });

                LayoutParams ilp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (i % 2 == 1) ilp.leftMargin = dp(6);
                row.addView(item, ilp);
            }
        } else {
            TextView lbl = makeMicroLabel(getContext(), "HIGHLIGHTER TIP");
            LayoutParams lLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lLp.bottomMargin = dp(6);
            enginesContainer.addView(lbl, lLp);

            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            SketchView.HighlighterEngine[] all = SketchView.HighlighterEngine.values();
            for (int i = 0; i < all.length; i++) {
                final SketchView.HighlighterEngine e = all[i];
                boolean active = (e == hlEngine);
                TextView chip = new TextView(getContext());
                chip.setText(e.label);
                chip.setGravity(Gravity.CENTER);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                chip.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
                chip.setPadding(dp(8), dp(9), dp(8), dp(9));
                chip.setTextColor(active
                        ? (palette.isDark ? ThemePalette.ESPRESSO : ThemePalette.CREAM)
                        : palette.textPrimary);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(11));
                bg.setColor(active
                        ? (palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                        : (palette.isDark ? 0xFF2F2317 : 0xFFEAD4BD));
                bg.setStroke(dp(1), active ? palette.activePillBg : palette.border);
                chip.setBackground(bg);

                chip.setOnClickListener(v -> {
                    hlEngine = e;
                    prefs.setHighlighterEngineName(e.name());
                    currentSizeDp = prefs.getHighlighterSizeDp(e.name());
                    currentOpacityPct = prefs.getHighlighterOpacityPercent(e.name());
                    rebuildContent();
                    if (listener != null) listener.onHighlighterChanged(hlEngine, currentSizeDp, currentOpacityPct);
                });

                LayoutParams clp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) clp.leftMargin = dp(6);
                row.addView(chip, clp);
            }
            enginesContainer.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
    }

    private void updatePreviewAndReadouts() {
        sizeValueView.setText(String.format(Locale.US, "%.1fpt", currentSizeDp));
        opacityValueView.setText(currentOpacityPct + "%");
        if (mode == Mode.PEN) {
            previewView.updatePen(penEngine, inkColor, currentSizeDp, currentOpacityPct);
        } else {
            previewView.updateHighlighter(hlEngine, inkColor, currentSizeDp, currentOpacityPct);
        }
    }

    private TextView makeMicroLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setLetterSpacing(0.10f);
        tv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        tv.setTextColor(palette.textSecondary);
        return tv;
    }

    private TextView makePillValue(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        tv.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(8));
        bg.setColor(palette.isDark ? 0xFF342617 : 0xFFEAD4BD);
        tv.setBackground(bg);
        return tv;
    }

    private SeekBar makeStyledSeekBar(Context ctx) {
        SeekBar sb = new SeekBar(ctx);
        int tint = palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO;
        sb.setProgressTintList(ColorStateList.valueOf(tint));
        sb.setThumbTintList(ColorStateList.valueOf(tint));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(palette.isDark ? 0x55E4C7AB : 0x44765A40));
        return sb;
    }

    private static boolean isLightColor(int color) {
        double lum = 0.2126 * android.graphics.Color.red(color)
                + 0.7152 * android.graphics.Color.green(color)
                + 0.0722 * android.graphics.Color.blue(color);
        return lum > 175.0;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private static final class CircleDotView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float diamDp;

        CircleDotView(Context ctx, float diamDp, int color) {
            super(ctx);
            this.diamDp = diamDp;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float r = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    diamDp * 0.5f, getResources().getDisplayMetrics());
            float maxR = Math.min(getWidth(), getHeight()) * 0.46f;
            canvas.drawCircle(getWidth() * 0.5f, getHeight() * 0.5f, Math.min(r, maxR), paint);
        }
    }
}
