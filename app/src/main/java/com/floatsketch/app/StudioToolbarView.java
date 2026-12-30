package com.floatsketch.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Slim Docked-by-Default Studio Toolbar with optional Movable Floating Pill Mode for FloatSketch v5.2.
 * Clusters separated by subtle 1dp Khaki hairlines:
 * Core Tools (Pen, HL, A✎, Eraser, Lasso) | 3 Quick-Swap Color Dots + ★ Favorite Pens |
 * Utility & History (Text, Stickers, Wrist Rest, Undo, Redo, ⋯ More).
 */
public final class StudioToolbarView extends FrameLayout {

    public interface OnActionListener {
        void onPenClicked(View anchor, boolean wasActive);
        void onHighlighterClicked(View anchor, boolean wasActive);
        void onWriteTextClicked(View anchor);
        void onEraserClicked(View anchor, boolean wasActive);
        void onLassoClicked();
        void onColorSwatchClicked(View anchor);
        void onQuickColorSelected(int slot, int color);
        void onFavoriteApplied(BubblePrefs.FavoritePen fav);
        void onSizeDotClicked(View anchor);
        void onTextClicked();
        void onStickerClicked();
        void onHandClicked();
        void onWristRestClicked();
        void onMoreClicked(View anchor);
        void onUndoClicked();
        void onRedoClicked();
        void onFloatingChanged(boolean floating);
        void onEdgeChanged(BubblePrefs.DockEdge newEdge);
        void onCollapsedChanged(boolean collapsed);
    }

    private final ThemePalette palette;
    private final BubblePrefs prefs;
    private final OnActionListener listener;

    private boolean floatingMode;
    private BubblePrefs.DockEdge currentEdge;
    private boolean collapsed;
    private boolean wristRestActive = false;
    private boolean showLasso = true;
    private boolean showSticker = true;
    private boolean showWriteText = true;
    private boolean canUndo = false;
    private boolean canRedo = false;
    private SketchView.Tool activeTool = SketchView.Tool.PEN;
    private int inkColor = ThemePalette.ESPRESSO;
    private int activeColorSlot = 0;
    private float sizeDp = BubblePrefs.DEFAULT_PEN_DP;
    private boolean sizeIsHighlighter = false;
    private boolean favStripVisible = false;

    private View capsuleShell;
    private View collapsedHandle;
    private LinearLayout favStripWrap;
    private LinearLayout favStripRow;
    private IconGlyphView penBtn, hlBtn, writeTextBtn, eraserBtn, lassoBtn;
    private final QuickColorDotView[] quickDots = new QuickColorDotView[3];
    private TextView favBtn;
    private SizeDotView sizeDotView;
    private IconGlyphView textBtn, stickerBtn, handBtn, wristBtn, moreBtn;
    private IconGlyphView undoBtn, redoBtn, collapseBtn;

    private float dragDownRawX, dragDownRawY;
    private float dragStartTransX, dragStartTransY;
    private boolean isDragging = false;

    public StudioToolbarView(Context context, ThemePalette palette, BubblePrefs prefs,
                             OnActionListener listener) {
        super(context);
        this.palette = palette;
        this.prefs = prefs;
        this.listener = listener;
        this.floatingMode = prefs.isStudioPillFloating();
        this.currentEdge = prefs.getStudioPillEdge();
        this.collapsed = floatingMode && prefs.isStudioPillCollapsed();
        this.inkColor = prefs.getQuickColorSlot(0);

        setClipChildren(false);
        setClipToPadding(false);
        setElevation(dp(26));
        rebuildLayout();
    }

    public boolean isFloatingMode() { return floatingMode; }

    public void setFloatingMode(boolean floating) {
        if (this.floatingMode == floating) return;
        this.floatingMode = floating;
        prefs.setStudioPillFloating(floating);
        if (!floating) {
            this.collapsed = false;
            this.currentEdge = BubblePrefs.DockEdge.BOTTOM;
            prefs.setStudioPillCollapsed(false);
        }
        rebuildLayout();
        if (listener != null) listener.onFloatingChanged(floating);
    }

    public BubblePrefs.DockEdge getCurrentEdge() { return currentEdge; }

    public boolean isVertical() {
        return floatingMode && (currentEdge == BubblePrefs.DockEdge.LEFT || currentEdge == BubblePrefs.DockEdge.RIGHT);
    }

    public boolean isCollapsed() { return collapsed; }

    public void setCollapsed(boolean collapsed) {
        if (!floatingMode) return;
        if (this.collapsed == collapsed) return;
        this.collapsed = collapsed;
        prefs.setStudioPillCollapsed(collapsed);
        updateCollapsedVisibility();
        if (listener != null) listener.onCollapsedChanged(collapsed);
    }

    public void setEdge(BubblePrefs.DockEdge edge, boolean animate) {
        BubblePrefs.DockEdge safe = (edge != null) ? edge : BubblePrefs.DockEdge.BOTTOM;
        boolean orientationChanged = floatingMode && (isVerticalEdge(safe) != isVertical());
        this.currentEdge = safe;
        prefs.setStudioPillEdge(safe);
        if (orientationChanged) {
            rebuildLayout();
        }
        applyParentGravityAndMargins(animate);
        if (listener != null) listener.onEdgeChanged(safe);
    }

    public void applyParentGravityAndMargins(boolean animate) {
        ViewGroup.LayoutParams rawLp = getLayoutParams();
        if (!(rawLp instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rawLp;

        if (!floatingMode) {
            lp.width = LayoutParams.MATCH_PARENT;
            lp.height = LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, 0, 0, 0);
            setLayoutParams(lp);
            setTranslationX(0f);
            setTranslationY(0f);
            return;
        }

        int m = dp(14);
        int topSafe = dp(56);
        lp.width = LayoutParams.WRAP_CONTENT;
        lp.height = LayoutParams.WRAP_CONTENT;
        lp.setMargins(m, m, m, m);

        switch (currentEdge) {
            case BOTTOM:
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.bottomMargin = m;
                break;
            case TOP:
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.topMargin = topSafe;
                break;
            case LEFT:
                lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
                lp.leftMargin = m;
                break;
            case RIGHT:
                lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
                lp.rightMargin = m;
                break;
        }
        setLayoutParams(lp);
        if (animate) {
            animate().translationX(0f).translationY(0f).setDuration(180).start();
        } else {
            setTranslationX(0f);
            setTranslationY(0f);
        }
    }

    public void setOptionalVisibility(boolean showLasso, boolean showSticker, boolean showWriteText) {
        this.showLasso = showLasso;
        this.showSticker = showSticker;
        this.showWriteText = showWriteText;
        if (lassoBtn != null) lassoBtn.setVisibility(showLasso ? VISIBLE : GONE);
        if (stickerBtn != null) stickerBtn.setVisibility(showSticker ? VISIBLE : GONE);
        if (writeTextBtn != null) writeTextBtn.setVisibility(showWriteText ? VISIBLE : GONE);
    }

    public void refreshToolState(SketchView.Tool tool) {
        this.activeTool = (tool != null) ? tool : SketchView.Tool.PEN;
        if (penBtn != null) penBtn.setActive(activeTool == SketchView.Tool.PEN);
        if (hlBtn != null) hlBtn.setActive(activeTool == SketchView.Tool.HIGHLIGHTER);
        if (writeTextBtn != null) writeTextBtn.setActive(activeTool == SketchView.Tool.INK_TO_TEXT);
        if (eraserBtn != null) eraserBtn.setActive(activeTool == SketchView.Tool.ERASER);
        if (lassoBtn != null) lassoBtn.setActive(activeTool == SketchView.Tool.LASSO);
        if (textBtn != null) textBtn.setActive(activeTool == SketchView.Tool.TEXT);
        if (handBtn != null) handBtn.setActive(activeTool == SketchView.Tool.HAND);
    }

    public void updateColorAndSize(int color, float sizeDp, boolean isHighlighter) {
        this.inkColor = color;
        this.sizeDp = sizeDp;
        this.sizeIsHighlighter = isHighlighter;
        if (quickDots[activeColorSlot] != null) {
            prefs.setQuickColorSlot(activeColorSlot, color);
        }
        refreshQuickDots();
        if (sizeDotView != null) sizeDotView.update(color, sizeDp, isHighlighter);
        if (penBtn != null && !isHighlighter) {
            double lum = 0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color);
            if ((palette.isDark && lum > 70) || (!palette.isDark && lum < 210)) {
                penBtn.setIdleIconColor(Color.argb(255, Color.red(color), Color.green(color), Color.blue(color)));
            }
        }
    }

    public void refreshFavoritesStrip() {
        if (favStripRow == null) return;
        favStripRow.removeAllViews();
        List<BubblePrefs.FavoritePen> favs = prefs.getFavoritePens();
        if (favs.isEmpty()) {
            TextView hint = new TextView(getContext());
            hint.setText("Open Pen Studio and tap ☆ to save Favorite Pens");
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            hint.setTextColor(palette.textSecondary);
            hint.setPadding(dp(8), dp(4), dp(8), dp(4));
            favStripRow.addView(hint);
            return;
        }
        for (int i = 0; i < favs.size(); i++) {
            final BubblePrefs.FavoritePen fp = favs.get(i);
            TextView chip = new TextView(getContext());
            String name = fp.isHighlighter ? "HL" : fp.engineName.substring(0, 1) + fp.engineName.substring(1).toLowerCase();
            if ("FINELINER".equalsIgnoreCase(fp.engineName)) name = "Fine";
            if ("BALLPOINT".equalsIgnoreCase(fp.engineName)) name = "Ball";
            chip.setText("● " + name + " " + Math.round(fp.sizeDp));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            chip.setTextColor(palette.textPrimary);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(999));
            bg.setColor(palette.isDark ? 0xFF33261A : 0xFFEAD4BD);
            bg.setStroke(dp(1), Color.argb(230, Color.red(fp.color), Color.green(fp.color), Color.blue(fp.color)));
            chip.setBackground(bg);
            chip.setOnClickListener(v -> {
                if (listener != null) listener.onFavoriteApplied(fp);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            favStripRow.addView(chip, lp);
        }
    }

    public void setWristRestActive(boolean active) {
        this.wristRestActive = active;
        if (wristBtn != null) wristBtn.setActive(active);
    }

    public void setHistoryState(boolean canUndo, boolean canRedo) {
        this.canUndo = canUndo;
        this.canRedo = canRedo;
        if (undoBtn != null) {
            undoBtn.setAlpha(canUndo ? 1f : 0.35f);
            undoBtn.setEnabled(canUndo);
        }
        if (redoBtn != null) {
            redoBtn.setAlpha(canRedo ? 1f : 0.35f);
            redoBtn.setEnabled(canRedo);
        }
    }

    private void refreshQuickDots() {
        for (int i = 0; i < 3; i++) {
            if (quickDots[i] != null) {
                quickDots[i].update(prefs.getQuickColorSlot(i), i == activeColorSlot);
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void rebuildLayout() {
        removeAllViews();
        final boolean vert = isVertical();
        Context ctx = getContext();

        LinearLayout outerStack = new LinearLayout(ctx);
        outerStack.setOrientation(LinearLayout.VERTICAL);
        outerStack.setGravity(Gravity.CENTER_HORIZONTAL);

        // Sleek expandable 1-tap Favorite Pens strip
        favStripWrap = new LinearLayout(ctx);
        favStripWrap.setOrientation(LinearLayout.HORIZONTAL);
        favStripWrap.setVisibility(favStripVisible ? VISIBLE : GONE);
        GradientDrawable favBg = new GradientDrawable();
        favBg.setShape(GradientDrawable.RECTANGLE);
        favBg.setCornerRadius(dp(16));
        favBg.setColor(palette.isDark ? 0xF2241B12 : 0xF2FBECDC);
        favBg.setStroke(dp(1), palette.border);
        favStripWrap.setBackground(favBg);
        favStripWrap.setPadding(dp(8), dp(5), dp(8), dp(5));
        HorizontalScrollView fScroll = new HorizontalScrollView(ctx);
        fScroll.setHorizontalScrollBarEnabled(false);
        favStripRow = new LinearLayout(ctx);
        favStripRow.setOrientation(LinearLayout.HORIZONTAL);
        favStripRow.setGravity(Gravity.CENTER_VERTICAL);
        fScroll.addView(favStripRow);
        favStripWrap.addView(fScroll);
        refreshFavoritesStrip();

        LinearLayout.LayoutParams fWrapLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fWrapLp.bottomMargin = dp(6);
        if (!vert) outerStack.addView(favStripWrap, fWrapLp);

        // Docked full-width slim bar OR floating rounded capsule
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setColor(palette.isDark ? 0xF7241B12 : 0xF7FBECDC);
        if (floatingMode) {
            pillBg.setCornerRadius(dp(24));
            pillBg.setStroke(dp(1), palette.isDark ? 0x66E4C7AB : 0x55765A40);
        } else {
            pillBg.setCornerRadius(0f);
            pillBg.setStroke(0, 0);
        }

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(vert ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER);
        int pMain = dp(floatingMode ? 6 : 8);
        int pCross = dp(floatingMode ? 5 : 6);
        inner.setPadding(vert ? pCross : pMain, vert ? pMain : pCross,
                vert ? pCross : pMain, vert ? pMain : pCross);

        // Floating drag handle (only in Floating mode)
        if (floatingMode) {
            IconGlyphView grip = makeGlyph(ctx, IconGlyphView.Glyph.GRIP, "Move toolbar");
            grip.setAlpha(0.75f);
            grip.setOnTouchListener((v, ev) -> handleGripTouch(ev));
            inner.addView(grip, makeBtnLp(vert, 38));
            inner.addView(makeDivider(ctx, vert));
        }

        // Cluster 1: Core Writing Tools
        penBtn = makeGlyph(ctx, IconGlyphView.Glyph.PEN, "Pen");
        penBtn.setOnClickListener(v -> {
            if (listener != null) listener.onPenClicked(penBtn, activeTool == SketchView.Tool.PEN);
        });
        inner.addView(penBtn, makeBtnLp(vert, 40));

        hlBtn = makeGlyph(ctx, IconGlyphView.Glyph.HIGHLIGHTER, "Highlighter");
        hlBtn.setOnClickListener(v -> {
            if (listener != null) listener.onHighlighterClicked(hlBtn, activeTool == SketchView.Tool.HIGHLIGHTER);
        });
        inner.addView(hlBtn, makeBtnLp(vert, 40));

        writeTextBtn = makeGlyph(ctx, IconGlyphView.Glyph.WRITE_TEXT, "Write to Text");
        writeTextBtn.setVisibility(showWriteText ? VISIBLE : GONE);
        writeTextBtn.setOnClickListener(v -> {
            if (listener != null) listener.onWriteTextClicked(writeTextBtn);
        });
        inner.addView(writeTextBtn, makeBtnLp(vert, 40));

        eraserBtn = makeGlyph(ctx, IconGlyphView.Glyph.ERASER, "Eraser");
        eraserBtn.setOnClickListener(v -> {
            if (listener != null) listener.onEraserClicked(eraserBtn, activeTool == SketchView.Tool.ERASER);
        });
        inner.addView(eraserBtn, makeBtnLp(vert, 40));

        lassoBtn = makeGlyph(ctx, IconGlyphView.Glyph.LASSO, "Lasso select");
        lassoBtn.setVisibility(showLasso ? VISIBLE : GONE);
        lassoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onLassoClicked();
        });
        inner.addView(lassoBtn, makeBtnLp(vert, 40));

        inner.addView(makeDivider(ctx, vert));

        // Cluster 2: 3 Quick-Swap Color Dots + Size Dot + Favorite Pens (★)
        for (int i = 0; i < 3; i++) {
            final int slot = i;
            QuickColorDotView qd = new QuickColorDotView(ctx, palette.isDark);
            qd.setContentDescription("Quick color " + (i + 1));
            qd.setOnClickListener(v -> {
                if (activeColorSlot == slot) {
                    if (listener != null) listener.onColorSwatchClicked(qd);
                } else {
                    activeColorSlot = slot;
                    int col = prefs.getQuickColorSlot(slot);
                    inkColor = col;
                    refreshQuickDots();
                    if (sizeDotView != null) sizeDotView.update(col, sizeDp, sizeIsHighlighter);
                    if (listener != null) listener.onQuickColorSelected(slot, col);
                }
            });
            quickDots[i] = qd;
            inner.addView(qd, makeBtnLp(vert, 34));
        }

        sizeDotView = new SizeDotView(ctx, palette.isDark);
        sizeDotView.setContentDescription("Pen Studio & Size");
        sizeDotView.update(inkColor, sizeDp, sizeIsHighlighter);
        sizeDotView.setOnClickListener(v -> {
            if (listener != null) listener.onSizeDotClicked(sizeDotView);
        });
        inner.addView(sizeDotView, makeBtnLp(vert, 36));

        favBtn = new TextView(ctx);
        favBtn.setText(favStripVisible ? "★" : "☆");
        favBtn.setGravity(Gravity.CENTER);
        favBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        favBtn.setTextColor(favStripVisible ? 0xFFD99A36 : palette.textPrimary);
        favBtn.setContentDescription("Favorite Pens");
        favBtn.setOnClickListener(v -> {
            favStripVisible = !favStripVisible;
            favStripWrap.setVisibility(favStripVisible ? VISIBLE : GONE);
            favBtn.setText(favStripVisible ? "★" : "☆");
            favBtn.setTextColor(favStripVisible ? 0xFFD99A36 : palette.textPrimary);
            refreshFavoritesStrip();
        });
        inner.addView(favBtn, makeBtnLp(vert, 36));

        inner.addView(makeDivider(ctx, vert));

        // Cluster 3: Utility & History
        textBtn = makeGlyph(ctx, IconGlyphView.Glyph.TEXT, "Text box");
        textBtn.setOnClickListener(v -> {
            if (listener != null) listener.onTextClicked();
        });
        inner.addView(textBtn, makeBtnLp(vert, 40));

        stickerBtn = makeGlyph(ctx, IconGlyphView.Glyph.STICKER, "Stickers & GIFs");
        stickerBtn.setVisibility(showSticker ? VISIBLE : GONE);
        stickerBtn.setOnClickListener(v -> {
            if (listener != null) listener.onStickerClicked();
        });
        inner.addView(stickerBtn, makeBtnLp(vert, 40));

        handBtn = makeGlyph(ctx, IconGlyphView.Glyph.HAND, "Pan canvas");
        handBtn.setOnClickListener(v -> {
            if (listener != null) listener.onHandClicked();
        });
        inner.addView(handBtn, makeBtnLp(vert, 40));

        wristBtn = makeGlyph(ctx, IconGlyphView.Glyph.WRIST_REST, "Wrist Rest");
        wristBtn.setOnClickListener(v -> {
            if (listener != null) listener.onWristRestClicked();
        });
        inner.addView(wristBtn, makeBtnLp(vert, 40));

        undoBtn = makeGlyph(ctx, IconGlyphView.Glyph.UNDO, "Undo");
        undoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onUndoClicked();
        });
        inner.addView(undoBtn, makeBtnLp(vert, 38));

        redoBtn = makeGlyph(ctx, IconGlyphView.Glyph.REDO, "Redo");
        redoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onRedoClicked();
        });
        inner.addView(redoBtn, makeBtnLp(vert, 38));

        moreBtn = makeGlyph(ctx, IconGlyphView.Glyph.MORE, "More options");
        moreBtn.setOnClickListener(v -> {
            if (listener != null) listener.onMoreClicked(moreBtn);
        });
        inner.addView(moreBtn, makeBtnLp(vert, 38));

        if (floatingMode) {
            collapseBtn = makeGlyph(ctx, IconGlyphView.Glyph.COLLAPSE, "Collapse toolbar");
            collapseBtn.setOnClickListener(v -> setCollapsed(true));
            inner.addView(collapseBtn, makeBtnLp(vert, 36));
        }

        // Outer shell container
        LinearLayout shell = new LinearLayout(ctx);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(pillBg);
        shell.setElevation(dp(floatingMode ? 10 : 6));
        if (!floatingMode) {
            // Crisp top hairline divider on docked bar
            View topLine = new View(ctx);
            topLine.setBackgroundColor(palette.isDark ? 0x45E4C7AB : 0x40765A40);
            shell.addView(topLine, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1)));
        }

        if (vert) {
            ScrollView sv = new ScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(OVER_SCROLL_NEVER);
            sv.addView(inner);
            shell.addView(sv, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        } else {
            HorizontalScrollView hsv = new HorizontalScrollView(ctx);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setOverScrollMode(OVER_SCROLL_NEVER);
            hsv.setFillViewport(!floatingMode);
            hsv.addView(inner);
            shell.addView(hsv, new LinearLayout.LayoutParams(
                    floatingMode ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT));
        }

        outerStack.addView(shell, new LinearLayout.LayoutParams(
                floatingMode ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        capsuleShell = outerStack;
        addView(capsuleShell, new LayoutParams(
                floatingMode ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        // Collapsed floating handle
        LinearLayout mini = new LinearLayout(ctx);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        mini.setGravity(Gravity.CENTER_VERTICAL);
        mini.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable miniBg = new GradientDrawable();
        miniBg.setShape(GradientDrawable.RECTANGLE);
        miniBg.setCornerRadius(dp(22));
        miniBg.setColor(0xEE342617);
        miniBg.setStroke(dp(1), 0x88E4C7AB);
        mini.setBackground(miniBg);
        mini.setElevation(dp(10));

        IconGlyphView miniPen = new IconGlyphView(ctx, IconGlyphView.Glyph.PEN, "Expand toolbar");
        miniPen.setButtonSizeDp(22);
        miniPen.setAccentColor(ThemePalette.CHAMPAGNE);
        miniPen.setIdleIconColor(ThemePalette.CREAM);
        miniPen.setActiveIconColor(ThemePalette.ESPRESSO);
        miniPen.setClickable(false);
        mini.addView(miniPen, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView miniTxt = new TextView(ctx);
        miniTxt.setText(" Tools");
        miniTxt.setTextColor(ThemePalette.CREAM);
        miniTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        miniTxt.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        mini.addView(miniTxt);

        mini.setOnClickListener(v -> setCollapsed(false));
        mini.setOnTouchListener((v, ev) -> handleGripTouch(ev));
        collapsedHandle = mini;
        addView(collapsedHandle, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        refreshQuickDots();
        refreshToolState(activeTool);
        setWristRestActive(wristRestActive);
        setHistoryState(canUndo, canRedo);
        updateCollapsedVisibility();
    }

    private void updateCollapsedVisibility() {
        boolean showMini = floatingMode && collapsed;
        if (capsuleShell != null) capsuleShell.setVisibility(showMini ? GONE : VISIBLE);
        if (collapsedHandle != null) collapsedHandle.setVisibility(showMini ? VISIBLE : GONE);
    }

    private boolean handleGripTouch(MotionEvent ev) {
        if (!floatingMode) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragDownRawX = ev.getRawX();
                dragDownRawY = ev.getRawY();
                dragStartTransX = getTranslationX();
                dragStartTransY = getTranslationY();
                isDragging = false;
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getRawX() - dragDownRawX;
                float dy = ev.getRawY() - dragDownRawY;
                if (!isDragging && Math.hypot(dx, dy) > dp(8)) {
                    isDragging = true;
                }
                if (isDragging) {
                    setTranslationX(dragStartTransX + dx);
                    setTranslationY(dragStartTransY + dy);
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!isDragging) {
                    if (collapsed) setCollapsed(false);
                    return true;
                }
                isDragging = false;
                snapToNearestEdge();
                return true;
        }
        return false;
    }

    private void snapToNearestEdge() {
        View parent = (View) getParent();
        if (parent == null || parent.getWidth() <= 0 || parent.getHeight() <= 0) {
            applyParentGravityAndMargins(true);
            return;
        }
        float cx = getX() + getWidth() * 0.5f;
        float cy = getY() + getHeight() * 0.5f;
        float pw = parent.getWidth();
        float ph = parent.getHeight();
        float dTop = cy, dBottom = ph - cy, dLeft = cx, dRight = pw - cx;
        float min = Math.min(Math.min(dTop, dBottom), Math.min(dLeft, dRight));
        BubblePrefs.DockEdge target;
        if (min == dLeft && pw > dp(520)) target = BubblePrefs.DockEdge.LEFT;
        else if (min == dRight && pw > dp(520)) target = BubblePrefs.DockEdge.RIGHT;
        else if (min == dTop) target = BubblePrefs.DockEdge.TOP;
        else target = BubblePrefs.DockEdge.BOTTOM;
        setEdge(target, true);
    }

    private IconGlyphView makeGlyph(Context ctx, IconGlyphView.Glyph glyph, String desc) {
        IconGlyphView v = new IconGlyphView(ctx, glyph, desc);
        v.setButtonSizeDp(40);
        v.setPillCornerDp(13f);
        if (palette.isDark) {
            v.setAccentColor(ThemePalette.CHAMPAGNE);
            v.setIdleIconColor(ThemePalette.CREAM);
            v.setActiveIconColor(ThemePalette.ESPRESSO);
        } else {
            v.setAccentColor(ThemePalette.ESPRESSO);
            v.setIdleIconColor(ThemePalette.ESPRESSO);
            v.setActiveIconColor(ThemePalette.CREAM);
        }
        return v;
    }

    private LinearLayout.LayoutParams makeBtnLp(boolean vert, int sizeDp) {
        int s = dp(sizeDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        if (vert) {
            lp.topMargin = dp(1);
            lp.bottomMargin = dp(1);
        } else {
            lp.leftMargin = dp(1);
            lp.rightMargin = dp(1);
        }
        return lp;
    }

    private View makeDivider(Context ctx, boolean vert) {
        View d = new View(ctx);
        d.setBackgroundColor(palette.isDark ? 0x45E4C7AB : 0x40765A40);
        LinearLayout.LayoutParams lp = vert
                ? new LinearLayout.LayoutParams(dp(22), dp(1))
                : new LinearLayout.LayoutParams(dp(1), dp(22));
        if (vert) {
            lp.topMargin = dp(4);
            lp.bottomMargin = dp(4);
        } else {
            lp.leftMargin = dp(4);
            lp.rightMargin = dp(4);
        }
        d.setLayoutParams(lp);
        return d;
    }

    private static boolean isVerticalEdge(BubblePrefs.DockEdge edge) {
        return edge == BubblePrefs.DockEdge.LEFT || edge == BubblePrefs.DockEdge.RIGHT;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private static final class QuickColorDotView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean isDark;
        private int color = ThemePalette.ESPRESSO;
        private boolean selected = false;

        QuickColorDotView(Context ctx, boolean isDark) {
            super(ctx);
            this.isDark = isDark;
            fill.setStyle(Paint.Style.FILL);
            ring.setStyle(Paint.Style.STROKE);
            setClickable(true);
            setFocusable(true);
        }

        void update(int argb, boolean sel) {
            this.color = Color.argb(255, Color.red(argb), Color.green(argb), Color.blue(argb));
            this.selected = sel;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    selected ? 8.8f : 7.8f, getResources().getDisplayMetrics());
            fill.setColor(color);
            canvas.drawCircle(cx, cy, r, fill);
            ring.setStrokeWidth(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.5f,
                    getResources().getDisplayMetrics()));
            ring.setColor(isDark ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
            canvas.drawCircle(cx, cy, r, ring);
            if (selected) {
                ring.setStrokeWidth(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.6f,
                        getResources().getDisplayMetrics()));
                ring.setColor(isDark ? ThemePalette.CHAMPAGNE : ThemePalette.KHAKI);
                canvas.drawCircle(cx, cy, r + TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_DIP, 3.0f, getResources().getDisplayMetrics()), ring);
            }
        }
    }

    private static final class SizeDotView extends View {
        private final Paint outer = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean isDarkDock;
        private int color = ThemePalette.ESPRESSO;
        private float sizeDp = BubblePrefs.DEFAULT_PEN_DP;
        private boolean isHighlighter = false;

        SizeDotView(Context ctx, boolean isDarkDock) {
            super(ctx);
            this.isDarkDock = isDarkDock;
            outer.setStyle(Paint.Style.STROKE);
            outer.setStrokeWidth(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 1.3f, getResources().getDisplayMetrics()));
            outer.setColor(isDarkDock ? 0x66E4C7AB : 0x66765A40);
            dot.setStyle(Paint.Style.FILL);
            setClickable(true);
            setFocusable(true);
        }

        void update(int color, float sizeDp, boolean isHighlighter) {
            this.color = color;
            this.sizeDp = sizeDp;
            this.isHighlighter = isHighlighter;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float ringR = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 11.5f, getResources().getDisplayMetrics());
            canvas.drawCircle(cx, cy, ringR, outer);

            float norm = isHighlighter
                    ? (sizeDp - BubblePrefs.MIN_HL_DP) / (BubblePrefs.MAX_HL_DP - BubblePrefs.MIN_HL_DP)
                    : (sizeDp - BubblePrefs.MIN_PEN_DP) / (BubblePrefs.MAX_PEN_DP - BubblePrefs.MIN_PEN_DP);
            norm = Math.max(0f, Math.min(1f, norm));
            float minR = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2.0f, getResources().getDisplayMetrics());
            float maxR = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8.8f, getResources().getDisplayMetrics());
            float dotR = minR + (maxR - minR) * (float) Math.sqrt(norm);
            dot.setColor(isDarkDock ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
            double lum = 0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color);
            if ((isDarkDock && lum > 70) || (!isDarkDock && lum < 210)) {
                dot.setColor(Color.argb(255, Color.red(color), Color.green(color), Color.blue(color)));
            }
            canvas.drawCircle(cx, cy, dotR, dot);
        }
    }
}
