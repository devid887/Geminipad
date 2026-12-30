package com.floatsketch.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Flagship Visual Rising-Nib Pen & Highlighter Studio Card for FloatSketch v5.2.
 * - Custom Canvas-drawn vertical stationery tips with 14dp spring rise animation & live stroke preview
 * - Thickness (1–100) with scale-dot track & +/- steppers
 * - Opacity (10–100%) with checkered transparency-to-ink gradient track & +/- steppers
 * - 4 visual Line Style pills (Solid, Long Dash, Short Dash, Dotted)
 * - Inline "Straighten lines" toggle
 * - Favorite Star + expandable Favorites strip
 * - 8 curated color swatches + multi-color HSV wheel button
 */
public final class PenStudioCard extends LinearLayout {

    public enum Mode { PEN, HIGHLIGHTER }

    public interface Listener {
        void onPenChanged(SketchView.PenEngine engine, float sizeDp, int opacityPct,
                          SketchView.LineStyle lineStyle, boolean straighten);
        void onHighlighterChanged(SketchView.HighlighterEngine engine, float sizeDp, int opacityPct);
        void onColorSelected(int argbColor);
        void onRequestFullColorPicker();
        void onFavoriteApplied(BubblePrefs.FavoritePen fav);
        void onCloseRequested();
    }

    private static final SketchView.PenEngine[] PEN_ORDER = new SketchView.PenEngine[] {
            SketchView.PenEngine.FOUNTAIN,
            SketchView.PenEngine.BRUSH,
            SketchView.PenEngine.BALLPOINT,
            SketchView.PenEngine.PENCIL,
            SketchView.PenEngine.FINELINER,
            SketchView.PenEngine.DASHED
    };

    private static final String[] PEN_TIPS = new String[] {
            "Fountain", "Brush", "Ballpoint", "Pencil", "Fineliner", "Marker"
    };

    private static final SketchView.HighlighterEngine[] HL_ORDER = new SketchView.HighlighterEngine[] {
            SketchView.HighlighterEngine.CHISEL,
            SketchView.HighlighterEngine.SOFT_ROUND,
            SketchView.HighlighterEngine.STRAIGHT_UNDERLINE
    };

    private static final String[] HL_TIPS = new String[] {
            "Chisel", "Round", "Straight"
    };

    private static final int[] CURATED_COLORS = new int[] {
            0xFF342617, // Espresso
            0xFF1F2937, // Ink Slate
            0xFFFBECDC, // Cream Chalk
            0xFFA65D3F, // Terracotta
            0xFF4B6B56, // Sage
            0xFF4C5B6E, // Dusty Blue
            0xFFE9B872, // Warm Amber
            0xFF7B4F6B  // Plum
    };

    private final ThemePalette palette;
    private final BubblePrefs prefs;
    private final Listener listener;

    private Mode mode = Mode.PEN;
    private SketchView.PenEngine penEngine = SketchView.PenEngine.BALLPOINT;
    private SketchView.HighlighterEngine hlEngine = SketchView.HighlighterEngine.CHISEL;
    private SketchView.LineStyle lineStyle = SketchView.LineStyle.SOLID;
    private boolean straightenLines = false;
    private int inkColor = ThemePalette.ESPRESSO;
    private float sizeDp = BubblePrefs.DEFAULT_PEN_DP;
    private int opacityPct = 100;
    private boolean showingFavorites = false;

    private TextView starBtn;
    private TextView favsToggleBtn;
    private LinearLayout favsStripWrap;
    private LinearLayout favsStripRow;
    private LinearLayout nibsRow;
    private CustomTrackSlider sizeSlider;
    private TextView sizeBadge;
    private CustomTrackSlider opacitySlider;
    private TextView opacityBadge;
    private LinearLayout lineStyleRow;
    private LinearLayout straightenRow;
    private Switch straightenSwitch;
    private LinearLayout swatchesRow;

    public PenStudioCard(Context context, ThemePalette palette, BubblePrefs prefs, Listener listener) {
        super(context);
        this.palette = palette;
        this.prefs = prefs;
        this.listener = listener;
        this.lineStyle = SketchView.LineStyle.fromName(prefs.getLineStyleName());
        this.straightenLines = prefs.isStraightenLines();

        setOrientation(VERTICAL);
        int p = dp(12);
        setPadding(p, dp(10), p, p);
        setElevation(dp(28));
        setClickable(true);
        setClipChildren(false);
        setClipToPadding(false);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(palette.isDark ? 0xF7241B12 : 0xF7FBECDC);
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), palette.isDark ? 0x66E4C7AB : 0x55765A40);
        setBackground(bg);

        buildSkeleton(context);
    }

    private void buildSkeleton(Context ctx) {
        // 1. Top Header: Star | View Favorites | Close
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        starBtn = new TextView(ctx);
        starBtn.setText("☆");
        starBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        starBtn.setGravity(Gravity.CENTER);
        starBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
        starBtn.setTextColor(palette.textPrimary);
        starBtn.setOnClickListener(v -> {
            BubblePrefs.FavoritePen fp = new BubblePrefs.FavoritePen(
                    null, mode == Mode.HIGHLIGHTER,
                    mode == Mode.HIGHLIGHTER ? hlEngine.name() : penEngine.name(),
                    sizeDp, opacityPct, lineStyle.name(), straightenLines, inkColor);
            prefs.toggleFavoritePen(fp);
            refreshStarButton();
            rebuildFavoritesStrip();
            boolean nowFav = isCurrentFavorite();
            Toast.makeText(getContext(), nowFav ? "Saved to Favorite Pens ★" : "Removed from Favorites",
                    Toast.LENGTH_SHORT).show();
        });
        header.addView(starBtn);

        favsToggleBtn = new TextView(ctx);
        favsToggleBtn.setText("Favorites");
        favsToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        favsToggleBtn.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        favsToggleBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        favsToggleBtn.setOnClickListener(v -> {
            showingFavorites = !showingFavorites;
            favsStripWrap.setVisibility(showingFavorites ? VISIBLE : GONE);
            rebuildFavoritesStrip();
            styleFavToggle();
        });
        LayoutParams fLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        fLp.leftMargin = dp(4);
        header.addView(favsToggleBtn, fLp);

        View spacer = new View(ctx);
        header.addView(spacer, new LayoutParams(0, 1, 1f));

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("✕");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        closeBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        closeBtn.setTextColor(palette.textSecondary);
        closeBtn.setPadding(dp(10), dp(4), dp(6), dp(4));
        closeBtn.setOnClickListener(v -> {
            if (listener != null) listener.onCloseRequested();
        });
        header.addView(closeBtn);
        addView(header);

        // Optional inline Favorites strip
        favsStripWrap = new LinearLayout(ctx);
        favsStripWrap.setOrientation(VERTICAL);
        favsStripWrap.setVisibility(GONE);
        HorizontalScrollView fScroll = new HorizontalScrollView(ctx);
        fScroll.setHorizontalScrollBarEnabled(false);
        favsStripRow = new LinearLayout(ctx);
        favsStripRow.setOrientation(HORIZONTAL);
        favsStripRow.setPadding(0, dp(6), 0, dp(2));
        fScroll.addView(favsStripRow);
        favsStripWrap.addView(fScroll);
        addView(favsStripWrap);

        // 2. Rising Pen Nibs Row
        nibsRow = new LinearLayout(ctx);
        nibsRow.setOrientation(HORIZONTAL);
        nibsRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        nibsRow.setClipChildren(false);
        nibsRow.setClipToPadding(false);
        nibsRow.setPadding(dp(2), dp(22), dp(2), dp(4));
        addView(nibsRow, new LayoutParams(LayoutParams.MATCH_PARENT, dp(104)));

        // Subtle divider
        addView(makeHairline(ctx, 2, 8));

        // 3. Thickness Control Row (- | scale-dot track | circular badge 1-100 | +)
        LinearLayout sizeRow = new LinearLayout(ctx);
        sizeRow.setOrientation(HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        sizeRow.addView(makeStepBtn(ctx, "−", () -> nudgeSize(-5)));
        sizeSlider = new CustomTrackSlider(ctx, false, palette.isDark, v -> {
            sizeDp = mapNormToSizeDp(v);
            persistSize();
            updateReadoutsAndNibPreview();
            notifyChange();
        });
        sizeRow.addView(sizeSlider, new LayoutParams(0, dp(30), 1f));
        sizeBadge = makeNumericBadge(ctx, "10");
        LayoutParams sbLp = new LayoutParams(dp(34), dp(26));
        sbLp.leftMargin = dp(6);
        sbLp.rightMargin = dp(4);
        sizeRow.addView(sizeBadge, sbLp);
        sizeRow.addView(makeStepBtn(ctx, "+", () -> nudgeSize(+5)));
        addView(sizeRow);

        // 4. Opacity Control Row (- | checkered track | % badge | +)
        LinearLayout opRow = new LinearLayout(ctx);
        opRow.setOrientation(HORIZONTAL);
        opRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams opLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        opLp.topMargin = dp(6);
        opRow.addView(makeStepBtn(ctx, "−", () -> nudgeOpacity(-5)));
        opacitySlider = new CustomTrackSlider(ctx, true, palette.isDark, v -> {
            opacityPct = Math.max(10, Math.min(100, Math.round(10f + v * 90f)));
            persistOpacity();
            updateReadoutsAndNibPreview();
            notifyChange();
        });
        opRow.addView(opacitySlider, new LayoutParams(0, dp(30), 1f));
        opacityBadge = makeNumericBadge(ctx, "100");
        LayoutParams obLp = new LayoutParams(dp(34), dp(26));
        obLp.leftMargin = dp(6);
        obLp.rightMargin = dp(4);
        opRow.addView(opacityBadge, obLp);
        opRow.addView(makeStepBtn(ctx, "+", () -> nudgeOpacity(+5)));
        addView(opRow, opLp);

        // 5. Line Style Selector Row (Solid, Long Dash, Short Dash, Dotted)
        lineStyleRow = new LinearLayout(ctx);
        lineStyleRow.setOrientation(HORIZONTAL);
        lineStyleRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams lsLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lsLp.topMargin = dp(10);
        addView(lineStyleRow, lsLp);

        // 6. Straighten Lines Toggle Row
        straightenRow = new LinearLayout(ctx);
        straightenRow.setOrientation(HORIZONTAL);
        straightenRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams stLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(8);
        TextView stLbl = new TextView(ctx);
        stLbl.setText("Straighten lines");
        stLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        stLbl.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        stLbl.setTextColor(palette.textPrimary);
        straightenRow.addView(stLbl, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        straightenSwitch = new Switch(ctx);
        straightenSwitch.setChecked(straightenLines);
        straightenSwitch.setOnCheckedChangeListener((btn, checked) -> {
            straightenLines = checked;
            prefs.setStraightenLines(checked);
            refreshStarButton();
            notifyChange();
        });
        straightenRow.addView(straightenSwitch);
        addView(straightenRow, stLp);

        addView(makeHairline(ctx, 8, 8));

        // 7. Bottom Swatch Strip (8 curated + HSV wheel)
        HorizontalScrollView swScroll = new HorizontalScrollView(ctx);
        swScroll.setHorizontalScrollBarEnabled(false);
        swatchesRow = new LinearLayout(ctx);
        swatchesRow.setOrientation(HORIZONTAL);
        swatchesRow.setGravity(Gravity.CENTER_VERTICAL);
        swScroll.addView(swatchesRow);
        addView(swScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public void showPen(SketchView.PenEngine activeEngine, int color,
                        SketchView.LineStyle activeLineStyle, boolean activeStraighten) {
        this.mode = Mode.PEN;
        this.penEngine = (activeEngine != null) ? activeEngine : SketchView.PenEngine.BALLPOINT;
        this.inkColor = color;
        this.lineStyle = (activeLineStyle != null) ? activeLineStyle : SketchView.LineStyle.SOLID;
        this.straightenLines = activeStraighten;
        this.sizeDp = prefs.getPenSizeDp(penEngine.name());
        this.opacityPct = prefs.getPenOpacityPercent(penEngine.name());
        lineStyleRow.setVisibility(VISIBLE);
        straightenRow.setVisibility(VISIBLE);
        straightenSwitch.setChecked(straightenLines);
        refreshAll();
    }

    public void showHighlighter(SketchView.HighlighterEngine activeEngine, int color) {
        this.mode = Mode.HIGHLIGHTER;
        this.hlEngine = (activeEngine != null) ? activeEngine : SketchView.HighlighterEngine.CHISEL;
        this.inkColor = color;
        this.sizeDp = prefs.getHighlighterSizeDp(hlEngine.name());
        this.opacityPct = prefs.getHighlighterOpacityPercent(hlEngine.name());
        lineStyleRow.setVisibility(GONE);
        straightenRow.setVisibility(GONE);
        refreshAll();
    }

    public void updateInkColor(int color) {
        this.inkColor = color;
        updateReadoutsAndNibPreview();
        rebuildSwatches();
        refreshStarButton();
    }

    private void refreshAll() {
        styleFavToggle();
        rebuildNibsRow();
        rebuildLineStyles();
        rebuildSwatches();
        rebuildFavoritesStrip();
        updateReadoutsAndNibPreview();
        refreshStarButton();
    }

    private void styleFavToggle() {
        favsToggleBtn.setTextColor(showingFavorites
                ? (palette.isDark ? ThemePalette.ESPRESSO : ThemePalette.CREAM)
                : palette.textSecondary);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999));
        bg.setColor(showingFavorites
                ? (palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                : (palette.isDark ? 0xFF33261A : 0xFFEAD4BD));
        favsToggleBtn.setBackground(bg);
    }

    private boolean isCurrentFavorite() {
        return prefs.isFavoritePen(mode == Mode.HIGHLIGHTER,
                mode == Mode.HIGHLIGHTER ? hlEngine.name() : penEngine.name(),
                sizeDp, opacityPct, lineStyle.name(), straightenLines, inkColor);
    }

    private void refreshStarButton() {
        boolean fav = isCurrentFavorite();
        starBtn.setText(fav ? "★" : "☆");
        starBtn.setTextColor(fav ? 0xFFD99A36 : palette.textPrimary);
    }

    private void rebuildFavoritesStrip() {
        favsStripRow.removeAllViews();
        List<BubblePrefs.FavoritePen> list = prefs.getFavoritePens();
        if (list.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText("Tap ☆ to save this pen preset");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            empty.setTextColor(palette.textSecondary);
            empty.setPadding(dp(4), dp(4), dp(4), dp(4));
            favsStripRow.addView(empty);
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            final BubblePrefs.FavoritePen fp = list.get(i);
            TextView chip = new TextView(getContext());
            String label = (fp.isHighlighter ? "HL " : "") + shortEngineLabel(fp.engineName) + " " + Math.round(fp.sizeDp);
            chip.setText("● " + label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            chip.setTextColor(palette.textPrimary);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(999));
            bg.setColor(palette.isDark ? 0xFF33261A : 0xFFEAD4BD);
            bg.setStroke(dp(1), Color.argb(220, Color.red(fp.color), Color.green(fp.color), Color.blue(fp.color)));
            chip.setBackground(bg);

            chip.setOnClickListener(v -> {
                if (listener != null) listener.onFavoriteApplied(fp);
            });
            chip.setOnLongClickListener(v -> {
                prefs.removeFavoritePen(fp.id);
                rebuildFavoritesStrip();
                refreshStarButton();
                Toast.makeText(getContext(), "Removed favorite pen", Toast.LENGTH_SHORT).show();
                return true;
            });
            LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            favsStripRow.addView(chip, lp);
        }
    }

    private void rebuildNibsRow() {
        nibsRow.removeAllViews();
        if (mode == Mode.PEN) {
            for (int i = 0; i < PEN_ORDER.length; i++) {
                final SketchView.PenEngine e = PEN_ORDER[i];
                boolean active = (e == penEngine);
                PenNibView tip = new PenNibView(getContext(), false, i, PEN_TIPS[i], active,
                        inkColor, sizeDp, opacityPct, lineStyle, palette.isDark);
                tip.setOnClickListener(v -> {
                    penEngine = e;
                    prefs.setPenEngineName(e.name());
                    sizeDp = prefs.getPenSizeDp(e.name());
                    opacityPct = prefs.getPenOpacityPercent(e.name());
                    animateAndRefreshNibs();
                    updateReadoutsAndNibPreview();
                    refreshStarButton();
                    notifyChange();
                });
                LayoutParams lp = new LayoutParams(0, dp(90), 1f);
                nibsRow.addView(tip, lp);
            }
        } else {
            for (int i = 0; i < HL_ORDER.length; i++) {
                final SketchView.HighlighterEngine e = HL_ORDER[i];
                boolean active = (e == hlEngine);
                PenNibView tip = new PenNibView(getContext(), true, i, HL_TIPS[i], active,
                        inkColor, sizeDp, opacityPct, SketchView.LineStyle.SOLID, palette.isDark);
                tip.setOnClickListener(v -> {
                    hlEngine = e;
                    prefs.setHighlighterEngineName(e.name());
                    sizeDp = prefs.getHighlighterSizeDp(e.name());
                    opacityPct = prefs.getHighlighterOpacityPercent(e.name());
                    animateAndRefreshNibs();
                    updateReadoutsAndNibPreview();
                    refreshStarButton();
                    notifyChange();
                });
                LayoutParams lp = new LayoutParams(0, dp(90), 1f);
                nibsRow.addView(tip, lp);
            }
        }
    }

    private void animateAndRefreshNibs() {
        for (int i = 0; i < nibsRow.getChildCount(); i++) {
            View child = nibsRow.getChildAt(i);
            if (!(child instanceof PenNibView)) continue;
            PenNibView nib = (PenNibView) child;
            boolean active = (mode == Mode.PEN)
                    ? (PEN_ORDER[i] == penEngine)
                    : (HL_ORDER[i] == hlEngine);
            nib.setSelectedAndStyle(active, inkColor, sizeDp, opacityPct, lineStyle);
            nib.animate()
                    .translationY(active ? -dp(14) : 0f)
                    .setDuration(220)
                    .setInterpolator(new OvershootInterpolator(1.3f))
                    .start();
        }
    }

    private void rebuildLineStyles() {
        lineStyleRow.removeAllViews();
        SketchView.LineStyle[] all = SketchView.LineStyle.values();
        for (int i = 0; i < all.length; i++) {
            final SketchView.LineStyle ls = all[i];
            boolean active = (ls == lineStyle);
            LineStylePillView pill = new LineStylePillView(getContext(), ls, active, palette);
            pill.setOnClickListener(v -> {
                lineStyle = ls;
                prefs.setLineStyleName(ls.name());
                rebuildLineStyles();
                updateReadoutsAndNibPreview();
                refreshStarButton();
                notifyChange();
            });
            LayoutParams lp = new LayoutParams(0, dp(30), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            lineStyleRow.addView(pill, lp);
        }
    }

    private void rebuildSwatches() {
        swatchesRow.removeAllViews();
        for (int i = 0; i < CURATED_COLORS.length; i++) {
            final int col = CURATED_COLORS[i];
            boolean active = (Color.red(col) == Color.red(inkColor)
                    && Color.green(col) == Color.green(inkColor)
                    && Color.blue(col) == Color.blue(inkColor));
            SwatchCircleView sv = new SwatchCircleView(getContext(), col, active, false, palette.isDark);
            sv.setOnClickListener(v -> {
                inkColor = col;
                if (listener != null) listener.onColorSelected(col);
                rebuildSwatches();
                updateReadoutsAndNibPreview();
                refreshStarButton();
            });
            LayoutParams lp = new LayoutParams(dp(30), dp(30));
            if (i > 0) lp.leftMargin = dp(6);
            swatchesRow.addView(sv, lp);
        }

        // Far-right multi-color HSV wheel trigger
        SwatchCircleView wheel = new SwatchCircleView(getContext(), inkColor, false, true, palette.isDark);
        wheel.setContentDescription("Open full HSV color picker");
        wheel.setOnClickListener(v -> {
            if (listener != null) listener.onRequestFullColorPicker();
        });
        LayoutParams wlp = new LayoutParams(dp(30), dp(30));
        wlp.leftMargin = dp(8);
        swatchesRow.addView(wheel, wlp);
    }

    private void updateReadoutsAndNibPreview() {
        float normSize = mapSizeDpToNorm(sizeDp);
        sizeSlider.setValueAndColor(normSize, inkColor);
        sizeBadge.setText(String.valueOf(Math.max(1, Math.min(100, Math.round(1f + normSize * 99f)))));

        float normOp = (opacityPct - 10f) / 90f;
        opacitySlider.setValueAndColor(normOp, inkColor);
        opacityBadge.setText(String.valueOf(opacityPct));

        for (int i = 0; i < nibsRow.getChildCount(); i++) {
            View child = nibsRow.getChildAt(i);
            if (!(child instanceof PenNibView)) continue;
            PenNibView nib = (PenNibView) child;
            boolean active = (mode == Mode.PEN)
                    ? (PEN_ORDER[i] == penEngine)
                    : (HL_ORDER[i] == hlEngine);
            nib.setSelectedAndStyle(active, inkColor, sizeDp, opacityPct, lineStyle);
            nib.setTranslationY(active ? -dp(14) : 0f);
        }
    }

    private void nudgeSize(int deltaScale) {
        int cur = Math.round(1f + mapSizeDpToNorm(sizeDp) * 99f);
        int next = Math.max(1, Math.min(100, cur + deltaScale));
        sizeDp = mapNormToSizeDp((next - 1f) / 99f);
        persistSize();
        updateReadoutsAndNibPreview();
        refreshStarButton();
        notifyChange();
    }

    private void nudgeOpacity(int delta) {
        opacityPct = Math.max(10, Math.min(100, opacityPct + delta));
        persistOpacity();
        updateReadoutsAndNibPreview();
        refreshStarButton();
        notifyChange();
    }

    private float mapSizeDpToNorm(float dpVal) {
        float min = (mode == Mode.PEN) ? BubblePrefs.MIN_PEN_DP : BubblePrefs.MIN_HL_DP;
        float max = (mode == Mode.PEN) ? BubblePrefs.MAX_PEN_DP : BubblePrefs.MAX_HL_DP;
        return Math.max(0f, Math.min(1f, (dpVal - min) / (max - min)));
    }

    private float mapNormToSizeDp(float norm) {
        float min = (mode == Mode.PEN) ? BubblePrefs.MIN_PEN_DP : BubblePrefs.MIN_HL_DP;
        float max = (mode == Mode.PEN) ? BubblePrefs.MAX_PEN_DP : BubblePrefs.MAX_HL_DP;
        return min + Math.max(0f, Math.min(1f, norm)) * (max - min);
    }

    private void persistSize() {
        if (mode == Mode.PEN) prefs.setPenSizeDp(penEngine.name(), sizeDp);
        else prefs.setHighlighterSizeDp(hlEngine.name(), sizeDp);
    }

    private void persistOpacity() {
        if (mode == Mode.PEN) prefs.setPenOpacityPercent(penEngine.name(), opacityPct);
        else prefs.setHighlighterOpacityPercent(hlEngine.name(), opacityPct);
    }

    private void notifyChange() {
        if (listener == null) return;
        if (mode == Mode.PEN) listener.onPenChanged(penEngine, sizeDp, opacityPct, lineStyle, straightenLines);
        else listener.onHighlighterChanged(hlEngine, sizeDp, opacityPct);
    }

    private View makeHairline(Context ctx, int topDp, int botDp) {
        View v = new View(ctx);
        v.setBackgroundColor(palette.isDark ? 0x33E4C7AB : 0x33765A40);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(botDp);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView makeStepBtn(Context ctx, String symbol, Runnable onClick) {
        TextView tv = new TextView(ctx);
        tv.setText(symbol);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        tv.setPadding(dp(8), dp(2), dp(8), dp(2));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private TextView makeNumericBadge(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tv.setTextColor(palette.isDark ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999));
        bg.setColor(palette.isDark ? 0xFF342617 : 0xFFEAD4BD);
        bg.setStroke(dp(1), palette.border);
        tv.setBackground(bg);
        return tv;
    }

    private static String shortEngineLabel(String eng) {
        if (eng == null) return "Pen";
        if (eng.equalsIgnoreCase("STRAIGHT_UNDERLINE")) return "Line";
        if (eng.equalsIgnoreCase("SOFT_ROUND")) return "Round";
        if (eng.equalsIgnoreCase("FINELINER")) return "Fine";
        if (eng.equalsIgnoreCase("BALLPOINT")) return "Ball";
        return eng.substring(0, 1).toUpperCase() + eng.substring(1).toLowerCase();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    // ==================== CUSTOM RISING NIB VIEW ====================

    private static final class PenNibView extends View {
        private final boolean isHl;
        private final int tipIndex;
        private final String label;
        private final boolean isDark;
        private boolean selected;
        private int inkColor;
        private float sizeDp;
        private int opacityPct;
        private SketchView.LineStyle lineStyle;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        PenNibView(Context ctx, boolean isHl, int tipIndex, String label, boolean selected,
                   int inkColor, float sizeDp, int opacityPct, SketchView.LineStyle lineStyle, boolean isDark) {
            super(ctx);
            this.isHl = isHl;
            this.tipIndex = tipIndex;
            this.label = label;
            this.selected = selected;
            this.inkColor = inkColor;
            this.sizeDp = sizeDp;
            this.opacityPct = opacityPct;
            this.lineStyle = lineStyle != null ? lineStyle : SketchView.LineStyle.SOLID;
            this.isDark = isDark;
            setClickable(true);
            setFocusable(true);
            setContentDescription(label);
        }

        void setSelectedAndStyle(boolean sel, int color, float sz, int op, SketchView.LineStyle ls) {
            this.selected = sel;
            this.inkColor = color;
            this.sizeDp = sz;
            this.opacityPct = op;
            this.lineStyle = ls != null ? ls : SketchView.LineStyle.SOLID;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float cx = w * 0.5f;
            float baseBody = h - dp(14);
            float bodyTop = dp(24);
            float bodyW = isHl ? dp(22) : dp(15);

            int opaqueInk = Color.argb(255, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
            int barrelColor = isDark ? 0xFF3E3022 : 0xFFE9D8C6;
            int barrelStroke = selected
                    ? (isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                    : (isDark ? 0x66E4C7AB : 0x55765A40);
            int metalColor = isDark ? 0xFFCBC4B9 : 0xFF6B655D;

            // Live curved stroke preview floating right above the selected tip
            if (selected) {
                float py = dp(8);
                paint.reset();
                paint.setAntiAlias(true);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                int a = Math.max(20, Math.min(255, Math.round(255 * (opacityPct / 100f))));
                paint.setColor(Color.argb(a, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor)));
                float sw = Math.min(dp(8), Math.max(dp(1.8f), dp(sizeDp * 0.42f)));
                paint.setStrokeWidth(sw);
                if (!isHl && lineStyle != SketchView.LineStyle.SOLID) {
                    float d = (lineStyle == SketchView.LineStyle.LONG_DASH) ? dp(7) :
                            (lineStyle == SketchView.LineStyle.SHORT_DASH) ? dp(4) : dp(1);
                    float g = dp(3.5f);
                    paint.setPathEffect(new DashPathEffect(new float[] { d, g }, 0f));
                }
                path.reset();
                path.moveTo(cx - dp(16), py + dp(3));
                path.quadTo(cx, py - dp(6), cx + dp(16), py + dp(3));
                canvas.drawPath(path, paint);
                paint.setPathEffect(null);
            }

            // Pen / Highlighter Barrel
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(barrelColor);
            rect.set(cx - bodyW * 0.5f, bodyTop + dp(20), cx + bodyW * 0.5f, baseBody);
            canvas.drawRoundRect(rect, dp(4), dp(4), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(selected ? 1.4f : 0.9f));
            paint.setColor(barrelStroke);
            canvas.drawRoundRect(rect, dp(4), dp(4), paint);

            // Colored collar band matching active ink
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(opaqueInk);
            rect.set(cx - bodyW * 0.5f + dp(0.6f), bodyTop + dp(24), cx + bodyW * 0.5f - dp(0.6f), bodyTop + dp(31));
            canvas.drawRect(rect, paint);

            // Distinct Stationery Tip Geometry
            float tipTop = bodyTop;
            float neckY = bodyTop + dp(21);
            paint.setStyle(Paint.Style.FILL);

            if (isHl) {
                paint.setColor(opaqueInk);
                path.reset();
                if (tipIndex == 0) { // Chisel angled flat tip
                    path.moveTo(cx - dp(8), neckY);
                    path.lineTo(cx - dp(6), tipTop + dp(5));
                    path.lineTo(cx + dp(7), tipTop + dp(1));
                    path.lineTo(cx + dp(8), neckY);
                } else if (tipIndex == 1) { // Soft round bullet tip
                    path.moveTo(cx - dp(7), neckY);
                    path.lineTo(cx - dp(7), tipTop + dp(9));
                    path.quadTo(cx, tipTop, cx + dp(7), tipTop + dp(9));
                    path.lineTo(cx + dp(7), neckY);
                } else { // Straight marker block tip
                    path.moveTo(cx - dp(8), neckY);
                    path.lineTo(cx - dp(8), tipTop + dp(4));
                    path.lineTo(cx + dp(8), tipTop + dp(4));
                    path.lineTo(cx + dp(8), neckY);
                }
                path.close();
                canvas.drawPath(path, paint);
            } else {
                switch (tipIndex) {
                    case 0: // Fountain Nib with split slit
                        paint.setColor(metalColor);
                        path.reset();
                        path.moveTo(cx - dp(6), neckY);
                        path.lineTo(cx - dp(7), tipTop + dp(12));
                        path.lineTo(cx, tipTop);
                        path.lineTo(cx + dp(7), tipTop + dp(12));
                        path.lineTo(cx + dp(6), neckY);
                        path.close();
                        canvas.drawPath(path, paint);
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(dp(1.2f));
                        paint.setColor(opaqueInk);
                        canvas.drawLine(cx, tipTop + dp(1), cx, tipTop + dp(11), paint);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(cx, tipTop + dp(11.5f), dp(1.6f), paint);
                        break;

                    case 1: // Calligraphy Brush tapered bristles
                        paint.setColor(opaqueInk);
                        path.reset();
                        path.moveTo(cx - dp(5), neckY);
                        path.quadTo(cx - dp(7), tipTop + dp(9), cx, tipTop);
                        path.quadTo(cx + dp(7), tipTop + dp(9), cx + dp(5), neckY);
                        path.close();
                        canvas.drawPath(path, paint);
                        break;

                    case 2: // Ballpoint cone + tiny ball
                        paint.setColor(metalColor);
                        path.reset();
                        path.moveTo(cx - dp(6.5f), neckY);
                        path.lineTo(cx - dp(1.6f), tipTop + dp(3));
                        path.lineTo(cx + dp(1.6f), tipTop + dp(3));
                        path.lineTo(cx + dp(6.5f), neckY);
                        path.close();
                        canvas.drawPath(path, paint);
                        paint.setColor(opaqueInk);
                        canvas.drawCircle(cx, tipTop + dp(2), dp(2.2f), paint);
                        break;

                    case 3: // Graphite Pencil wood cone + lead point
                        paint.setColor(0xFFD7B68A);
                        path.reset();
                        path.moveTo(cx - dp(7), neckY);
                        path.lineTo(cx, tipTop);
                        path.lineTo(cx + dp(7), neckY);
                        path.close();
                        canvas.drawPath(path, paint);
                        paint.setColor(0xFF4A4642);
                        path.reset();
                        path.moveTo(cx - dp(2.4f), tipTop + dp(7));
                        path.lineTo(cx, tipTop);
                        path.lineTo(cx + dp(2.4f), tipTop + dp(7));
                        path.close();
                        canvas.drawPath(path, paint);
                        break;

                    case 4: // Technical Fineliner stepped needle
                        paint.setColor(metalColor);
                        canvas.drawRect(cx - dp(4.5f), tipTop + dp(11), cx + dp(4.5f), neckY, paint);
                        canvas.drawRect(cx - dp(1.8f), tipTop + dp(2), cx + dp(1.8f), tipTop + dp(11), paint);
                        paint.setColor(opaqueInk);
                        canvas.drawRect(cx - dp(1.4f), tipTop, cx + dp(1.4f), tipTop + dp(3), paint);
                        break;

                    default: // Marker / Mono broad bullet
                        paint.setColor(opaqueInk);
                        path.reset();
                        path.moveTo(cx - dp(5.5f), neckY);
                        path.lineTo(cx - dp(4.5f), tipTop + dp(6));
                        path.quadTo(cx, tipTop, cx + dp(4.5f), tipTop + dp(6));
                        path.lineTo(cx + dp(5.5f), neckY);
                        path.close();
                        canvas.drawPath(path, paint);
                        break;
                }
            }

            // Tiny crisp label below barrel
            paint.reset();
            paint.setAntiAlias(true);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 8.8f,
                    getResources().getDisplayMetrics()));
            paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, selected ? Typeface.BOLD : Typeface.NORMAL));
            paint.setColor(selected
                    ? (isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                    : (isDark ? 0xAAFBECDC : 0xAA765A40));
            canvas.drawText(label, cx, h - dp(2), paint);
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }
    }

    // ==================== CUSTOM SLIDER (SCALE DOTS / CHECKERED OPACITY) ====================

    private static final class CustomTrackSlider extends View {
        interface OnValueListener { void onChanged(float norm); }

        private final boolean checkered;
        private final boolean isDark;
        private final OnValueListener listener;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private float value = 0.5f;
        private int inkColor = ThemePalette.ESPRESSO;

        CustomTrackSlider(Context ctx, boolean checkered, boolean isDark, OnValueListener listener) {
            super(ctx);
            this.checkered = checkered;
            this.isDark = isDark;
            this.listener = listener;
        }

        void setValueAndColor(float norm, int color) {
            this.value = Math.max(0f, Math.min(1f, norm));
            this.inkColor = Color.argb(255, Color.red(color), Color.green(color), Color.blue(color));
            invalidate();
        }

        @Override
        @SuppressLint("ClickableViewAccessibility")
        public boolean onTouchEvent(MotionEvent ev) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                float pad = dp(10);
                float usable = Math.max(1f, getWidth() - pad * 2f);
                float norm = Math.max(0f, Math.min(1f, (ev.getX() - pad) / usable));
                this.value = norm;
                invalidate();
                if (listener != null) listener.onChanged(norm);
                return true;
            }
            return super.onTouchEvent(ev);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float pad = dp(10);
            float cy = getHeight() * 0.5f;
            float trackH = dp(checkered ? 11 : 7);
            trackRect.set(pad, cy - trackH * 0.5f, getWidth() - pad, cy + trackH * 0.5f);

            paint.reset();
            paint.setAntiAlias(true);

            if (checkered) {
                // Draw genuine checkered transparency background inside rounded track
                canvas.save();
                Path clip = new Path();
                clip.addRoundRect(trackRect, trackH * 0.5f, trackH * 0.5f, Path.Direction.CW);
                canvas.clipPath(clip);
                float cell = dp(5);
                for (float y = trackRect.top; y < trackRect.bottom; y += cell) {
                    int row = Math.round((y - trackRect.top) / cell);
                    for (float x = trackRect.left; x < trackRect.right; x += cell) {
                        int col = Math.round((x - trackRect.left) / cell);
                        paint.setColor(((row + col) % 2 == 0)
                                ? (isDark ? 0xFF4B3D30 : 0xFFE6DDD2)
                                : (isDark ? 0xFF2D2218 : 0xFFFFFFFF));
                        canvas.drawRect(x, y, x + cell, y + cell, paint);
                    }
                }
                int clearInk = Color.argb(0, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
                paint.setShader(new LinearGradient(trackRect.left, 0f, trackRect.right, 0f,
                        clearInk, inkColor, Shader.TileMode.CLAMP));
                canvas.drawRect(trackRect, paint);
                paint.setShader(null);
                canvas.restore();
            } else {
                paint.setColor(isDark ? 0xFF3E3022 : 0xFFE7D1BA);
                canvas.drawRoundRect(trackRect, trackH * 0.5f, trackH * 0.5f, paint);

                // Subtle scale dots along thickness track
                paint.setColor(isDark ? 0x66E4C7AB : 0x66765A40);
                for (int i = 1; i <= 5; i++) {
                    float dx = trackRect.left + trackRect.width() * (i / 6f);
                    canvas.drawCircle(dx, cy, dp(1.5f), paint);
                }

                // Active filled segment
                float activeR = trackRect.left + trackRect.width() * value;
                paint.setColor(isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO);
                canvas.drawRoundRect(trackRect.left, trackRect.top, Math.max(trackRect.left + trackH, activeR),
                        trackRect.bottom, trackH * 0.5f, trackH * 0.5f, paint);
            }

            // Crisp thumb knob
            float tx = trackRect.left + trackRect.width() * value;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isDark ? ThemePalette.CREAM : ThemePalette.CREAM);
            canvas.drawCircle(tx, cy, dp(8.5f), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(isDark ? ThemePalette.ESPRESSO : ThemePalette.ESPRESSO);
            canvas.drawCircle(tx, cy, dp(8.5f), paint);
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }
    }

    // ==================== LINE STYLE PREVIEW PILL ====================

    private static final class LineStylePillView extends View {
        private final SketchView.LineStyle style;
        private final boolean active;
        private final ThemePalette palette;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        LineStylePillView(Context ctx, SketchView.LineStyle style, boolean active, ThemePalette palette) {
            super(ctx);
            this.style = style;
            this.active = active;
            this.palette = palette;
            setClickable(true);
            setContentDescription(style.label);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(10));
            bg.setColor(active
                    ? (palette.isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO)
                    : (palette.isDark ? 0xFF33261A : 0xFFEAD4BD));
            bg.setStroke(Math.round(dp(1)), active ? palette.activePillBg : palette.border);
            bg.setBounds(0, 0, Math.round(w), Math.round(h));
            bg.draw(canvas);

            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(2.4f));
            paint.setColor(active
                    ? (palette.isDark ? ThemePalette.ESPRESSO : ThemePalette.CREAM)
                    : palette.textPrimary);
            switch (style) {
                case LONG_DASH:
                    paint.setPathEffect(new DashPathEffect(new float[] { dp(10), dp(5) }, 0f));
                    break;
                case SHORT_DASH:
                    paint.setPathEffect(new DashPathEffect(new float[] { dp(5), dp(4.5f) }, 0f));
                    break;
                case DOTTED:
                    paint.setPathEffect(new DashPathEffect(new float[] { dp(0.6f), dp(5) }, 0f));
                    break;
                default:
                    paint.setPathEffect(null);
                    break;
            }
            float pad = dp(10);
            canvas.drawLine(pad, h * 0.5f, w - pad, h * 0.5f, paint);
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }
    }

    // ==================== SWATCH / HSV WHEEL CIRCLE ====================

    private static final class SwatchCircleView extends View {
        private final int color;
        private final boolean active;
        private final boolean isWheel;
        private final boolean isDark;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SwatchCircleView(Context ctx, int color, boolean active, boolean isWheel, boolean isDark) {
            super(ctx);
            this.color = color;
            this.active = active;
            this.isWheel = isWheel;
            this.isDark = isDark;
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - dp(4);
            paint.reset();
            paint.setAntiAlias(true);
            if (isWheel) {
                Shader sg = new SweepGradient(cx, cy,
                        new int[] { 0xFFE5484D, 0xFFF5A623, 0xFF4CC38A, 0xFF3E63DD, 0xFF8E4EC6, 0xFFE5484D },
                        null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(4.5f));
                paint.setShader(sg);
                canvas.drawCircle(cx, cy, r - dp(1), paint);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawCircle(cx, cy, r - dp(5.5f), paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawCircle(cx, cy, active ? r - dp(2) : r, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.2f));
                paint.setColor(isDark ? 0x88FBECDC : 0x55342617);
                canvas.drawCircle(cx, cy, active ? r - dp(2) : r, paint);
                if (active) {
                    paint.setStrokeWidth(dp(2));
                    paint.setColor(isDark ? ThemePalette.CHAMPAGNE : ThemePalette.ESPRESSO);
                    canvas.drawCircle(cx, cy, r + dp(1.5f), paint);
                }
            }
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }
    }
}
