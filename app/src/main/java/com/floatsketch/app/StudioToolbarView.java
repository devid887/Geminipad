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

/**
 * Premium movable, snap-to-edge, collapsible Floating Studio Pill Toolbar for FloatSketch v5.1.2.
 * Organizes controls into tactile clusters separated by hairline dividers:
 * Grip (⋮⋮) | Writing | Style (Color Swatch + Live Size Dot) | Insert & Canvas | History & Collapse.
 */
public final class StudioToolbarView extends FrameLayout {

    public interface OnActionListener {
        void onPenClicked(View anchor, boolean wasActive);
        void onHighlighterClicked(View anchor, boolean wasActive);
        void onWriteTextClicked(View anchor);
        void onEraserClicked(View anchor, boolean wasActive);
        void onLassoClicked();
        void onColorSwatchClicked(View anchor);
        void onSizeDotClicked(View anchor);
        void onTextClicked();
        void onStickerClicked();
        void onHandClicked();
        void onWristRestClicked();
        void onMoreClicked(View anchor);
        void onUndoClicked();
        void onRedoClicked();
        void onEdgeChanged(BubblePrefs.DockEdge newEdge);
        void onCollapsedChanged(boolean collapsed);
    }

    private final ThemePalette palette;
    private final BubblePrefs prefs;
    private final OnActionListener listener;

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
    private float sizeDp = BubblePrefs.DEFAULT_PEN_DP;
    private boolean sizeIsHighlighter = false;

    private View capsuleShell;
    private View collapsedHandle;
    private IconGlyphView penBtn, hlBtn, writeTextBtn, eraserBtn, lassoBtn;
    private ColorRingView colorSwatchView;
    private SizeDotView sizeDotView;
    private IconGlyphView textBtn, stickerBtn, handBtn, wristBtn, moreBtn;
    private IconGlyphView undoBtn, redoBtn, collapseBtn;

    // Drag tracking for grip handle
    private float dragDownRawX, dragDownRawY;
    private float dragStartTransX, dragStartTransY;
    private boolean isDragging = false;

    public StudioToolbarView(Context context, ThemePalette palette, BubblePrefs prefs,
                             OnActionListener listener) {
        super(context);
        this.palette = palette;
        this.prefs = prefs;
        this.listener = listener;
        this.currentEdge = prefs.getStudioPillEdge();
        this.collapsed = prefs.isStudioPillCollapsed();

        setClipChildren(false);
        setClipToPadding(false);
        setElevation(dp(26));
        rebuildLayout();
    }

    public BubblePrefs.DockEdge getCurrentEdge() {
        return currentEdge;
    }

    public boolean isVertical() {
        return currentEdge == BubblePrefs.DockEdge.LEFT || currentEdge == BubblePrefs.DockEdge.RIGHT;
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    public void setCollapsed(boolean collapsed) {
        if (this.collapsed == collapsed) return;
        this.collapsed = collapsed;
        prefs.setStudioPillCollapsed(collapsed);
        updateCollapsedVisibility();
        if (listener != null) listener.onCollapsedChanged(collapsed);
    }

    public void setEdge(BubblePrefs.DockEdge edge, boolean animate) {
        BubblePrefs.DockEdge safe = (edge != null) ? edge : BubblePrefs.DockEdge.BOTTOM;
        boolean orientationChanged = isVerticalEdge(safe) != isVertical();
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
        int m = dp(16);
        int topSafe = dp(56); // stay cleanly clear of header bar when snapped to Top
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
        if (colorSwatchView != null) colorSwatchView.setSwatchColor(color);
        if (sizeDotView != null) sizeDotView.update(color, sizeDp, isHighlighter);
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

    public View getAnchorForTool(SketchView.Tool tool) {
        if (tool == SketchView.Tool.HIGHLIGHTER) return hlBtn;
        if (tool == SketchView.Tool.ERASER) return eraserBtn;
        if (tool == SketchView.Tool.INK_TO_TEXT) return writeTextBtn;
        return penBtn;
    }

    public View getColorSwatchView() { return colorSwatchView; }
    public View getSizeDotView() { return sizeDotView; }
    public View getMoreButton() { return moreBtn; }

    @SuppressLint("ClickableViewAccessibility")
    private void rebuildLayout() {
        removeAllViews();
        final boolean vert = isVertical();
        Context ctx = getContext();

        // Rounded floating capsule shell
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(dp(24));
        pillBg.setColor(palette.isDark ? 0xF2261C12 : 0xF2FBECDC);
        pillBg.setStroke(dp(1), palette.isDark ? 0x66E4C7AB : 0x55765A40);

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(vert ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER);
        int pMain = dp(6);
        int pCross = dp(5);
        inner.setPadding(vert ? pCross : pMain, vert ? pMain : pCross,
                vert ? pCross : pMain, vert ? pMain : pCross);

        // 1. Grip handle (⋮⋮)
        IconGlyphView grip = makeGlyph(ctx, IconGlyphView.Glyph.GRIP, "Move toolbar");
        grip.setAlpha(0.75f);
        grip.setOnTouchListener((v, ev) -> handleGripTouch(ev));
        inner.addView(grip, makeBtnLp(vert));

        inner.addView(makeDivider(ctx, vert));

        // 2. Writing Cluster
        penBtn = makeGlyph(ctx, IconGlyphView.Glyph.PEN, "Pen");
        penBtn.setOnClickListener(v -> {
            if (listener != null) listener.onPenClicked(penBtn, activeTool == SketchView.Tool.PEN);
        });
        inner.addView(penBtn, makeBtnLp(vert));

        hlBtn = makeGlyph(ctx, IconGlyphView.Glyph.HIGHLIGHTER, "Highlighter");
        hlBtn.setOnClickListener(v -> {
            if (listener != null) listener.onHighlighterClicked(hlBtn, activeTool == SketchView.Tool.HIGHLIGHTER);
        });
        inner.addView(hlBtn, makeBtnLp(vert));

        writeTextBtn = makeGlyph(ctx, IconGlyphView.Glyph.WRITE_TEXT, "Write to Text");
        writeTextBtn.setVisibility(showWriteText ? VISIBLE : GONE);
        writeTextBtn.setOnClickListener(v -> {
            if (listener != null) listener.onWriteTextClicked(writeTextBtn);
        });
        inner.addView(writeTextBtn, makeBtnLp(vert));

        eraserBtn = makeGlyph(ctx, IconGlyphView.Glyph.ERASER, "Eraser");
        eraserBtn.setOnClickListener(v -> {
            if (listener != null) listener.onEraserClicked(eraserBtn, activeTool == SketchView.Tool.ERASER);
        });
        inner.addView(eraserBtn, makeBtnLp(vert));

        lassoBtn = makeGlyph(ctx, IconGlyphView.Glyph.LASSO, "Lasso select");
        lassoBtn.setVisibility(showLasso ? VISIBLE : GONE);
        lassoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onLassoClicked();
        });
        inner.addView(lassoBtn, makeBtnLp(vert));

        inner.addView(makeDivider(ctx, vert));

        // 3. Style Cluster: Color Swatch (with contrast ring) + Live Thickness Indicator Dot
        colorSwatchView = new ColorRingView(ctx, inkColor, palette.isDark);
        colorSwatchView.setContentDescription("Ink color");
        colorSwatchView.setOnClickListener(v -> {
            if (listener != null) listener.onColorSwatchClicked(colorSwatchView);
        });
        inner.addView(colorSwatchView, makeBtnLp(vert));

        sizeDotView = new SizeDotView(ctx, palette.isDark);
        sizeDotView.setContentDescription("Stroke thickness");
        sizeDotView.update(inkColor, sizeDp, sizeIsHighlighter);
        sizeDotView.setOnClickListener(v -> {
            if (listener != null) listener.onSizeDotClicked(sizeDotView);
        });
        inner.addView(sizeDotView, makeBtnLp(vert));

        inner.addView(makeDivider(ctx, vert));

        // 4. Insert & Canvas Cluster
        textBtn = makeGlyph(ctx, IconGlyphView.Glyph.TEXT, "Text box");
        textBtn.setOnClickListener(v -> {
            if (listener != null) listener.onTextClicked();
        });
        inner.addView(textBtn, makeBtnLp(vert));

        stickerBtn = makeGlyph(ctx, IconGlyphView.Glyph.STICKER, "Stickers & GIFs");
        stickerBtn.setVisibility(showSticker ? VISIBLE : GONE);
        stickerBtn.setOnClickListener(v -> {
            if (listener != null) listener.onStickerClicked();
        });
        inner.addView(stickerBtn, makeBtnLp(vert));

        handBtn = makeGlyph(ctx, IconGlyphView.Glyph.HAND, "Pan canvas");
        handBtn.setOnClickListener(v -> {
            if (listener != null) listener.onHandClicked();
        });
        inner.addView(handBtn, makeBtnLp(vert));

        wristBtn = makeGlyph(ctx, IconGlyphView.Glyph.WRIST_REST, "Wrist Rest");
        wristBtn.setOnClickListener(v -> {
            if (listener != null) listener.onWristRestClicked();
        });
        inner.addView(wristBtn, makeBtnLp(vert));

        moreBtn = makeGlyph(ctx, IconGlyphView.Glyph.MORE, "More options");
        moreBtn.setOnClickListener(v -> {
            if (listener != null) listener.onMoreClicked(moreBtn);
        });
        inner.addView(moreBtn, makeBtnLp(vert));

        inner.addView(makeDivider(ctx, vert));

        // 5. History & Collapse Cluster
        undoBtn = makeGlyph(ctx, IconGlyphView.Glyph.UNDO, "Undo");
        undoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onUndoClicked();
        });
        inner.addView(undoBtn, makeBtnLp(vert));

        redoBtn = makeGlyph(ctx, IconGlyphView.Glyph.REDO, "Redo");
        redoBtn.setOnClickListener(v -> {
            if (listener != null) listener.onRedoClicked();
        });
        inner.addView(redoBtn, makeBtnLp(vert));

        collapseBtn = makeGlyph(ctx, IconGlyphView.Glyph.COLLAPSE, "Collapse toolbar");
        collapseBtn.setOnClickListener(v -> setCollapsed(true));
        inner.addView(collapseBtn, makeBtnLp(vert));

        // Wrap in smooth scroll view so narrow portrait phones never clip
        FrameLayout shell = new FrameLayout(ctx);
        shell.setBackground(pillBg);
        shell.setElevation(dp(10));
        if (vert) {
            ScrollView sv = new ScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(OVER_SCROLL_NEVER);
            sv.addView(inner);
            shell.addView(sv, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        } else {
            HorizontalScrollView hsv = new HorizontalScrollView(ctx);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setOverScrollMode(OVER_SCROLL_NEVER);
            hsv.addView(inner);
            shell.addView(hsv, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
        capsuleShell = shell;
        addView(capsuleShell, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        // Collapsed sleek floating pill handle
        LinearLayout mini = new LinearLayout(ctx);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        mini.setGravity(Gravity.CENTER_VERTICAL);
        mini.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable miniBg = new GradientDrawable();
        miniBg.setShape(GradientDrawable.RECTANGLE);
        miniBg.setCornerRadius(dp(22));
        miniBg.setColor(palette.isDark ? 0xEE342617 : 0xEE342617);
        miniBg.setStroke(dp(1), 0x88E4C7AB);
        mini.setBackground(miniBg);
        mini.setElevation(dp(10));

        IconGlyphView miniPen = new IconGlyphView(ctx, IconGlyphView.Glyph.PEN, "Expand toolbar");
        miniPen.setButtonSizeDp(24);
        miniPen.setAccentColor(ThemePalette.CHAMPAGNE);
        miniPen.setIdleIconColor(ThemePalette.CREAM);
        miniPen.setActiveIconColor(ThemePalette.ESPRESSO);
        miniPen.setClickable(false);
        mini.addView(miniPen, new LinearLayout.LayoutParams(dp(24), dp(24)));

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

        // Restore live states
        refreshToolState(activeTool);
        setWristRestActive(wristRestActive);
        setHistoryState(canUndo, canRedo);
        updateCollapsedVisibility();
    }

    private void updateCollapsedVisibility() {
        if (capsuleShell != null) capsuleShell.setVisibility(collapsed ? GONE : VISIBLE);
        if (collapsedHandle != null) collapsedHandle.setVisibility(collapsed ? VISIBLE : GONE);
    }

    private boolean handleGripTouch(MotionEvent ev) {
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
                    if (collapsed) {
                        setCollapsed(false);
                    }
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

        float dTop = cy;
        float dBottom = ph - cy;
        float dLeft = cx;
        float dRight = pw - cx;

        float min = Math.min(Math.min(dTop, dBottom), Math.min(dLeft, dRight));
        BubblePrefs.DockEdge target;
        if (min == dLeft && pw > dp(520)) {
            target = BubblePrefs.DockEdge.LEFT;
        } else if (min == dRight && pw > dp(520)) {
            target = BubblePrefs.DockEdge.RIGHT;
        } else if (min == dTop) {
            target = BubblePrefs.DockEdge.TOP;
        } else {
            target = BubblePrefs.DockEdge.BOTTOM;
        }
        setEdge(target, true);
    }

    private IconGlyphView makeGlyph(Context ctx, IconGlyphView.Glyph glyph, String desc) {
        IconGlyphView v = new IconGlyphView(ctx, glyph, desc);
        v.setButtonSizeDp(42);
        v.setPillCornerDp(14f);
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

    private LinearLayout.LayoutParams makeBtnLp(boolean vert) {
        int s = dp(42);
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
            lp.topMargin = dp(5);
            lp.bottomMargin = dp(5);
        } else {
            lp.leftMargin = dp(5);
            lp.rightMargin = dp(5);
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

    /** High-contrast ink swatch ring so dark colors never vanish against Espresso or Cream docks. */
    private static final class ColorRingView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int swatchColor;

        ColorRingView(Context ctx, int initialColor, boolean isDarkDock) {
            super(ctx);
            this.swatchColor = initialColor;
            fill.setStyle(Paint.Style.FILL);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 2f, getResources().getDisplayMetrics()));
            ring.setColor(isDarkDock ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
            setClickable(true);
            setFocusable(true);
        }

        void setSwatchColor(int color) {
            this.swatchColor = Color.argb(255, Color.red(color), Color.green(color), Color.blue(color));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float r = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 11f, getResources().getDisplayMetrics());
            fill.setColor(swatchColor);
            canvas.drawCircle(cx, cy, r, fill);
            canvas.drawCircle(cx, cy, r, ring);
        }
    }

    /** Live Thickness Indicator Dot that visibly scales to match active pen/highlighter size. */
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
                    TypedValue.COMPLEX_UNIT_DIP, 13f, getResources().getDisplayMetrics());
            canvas.drawCircle(cx, cy, ringR, outer);

            float norm;
            if (isHighlighter) {
                norm = (sizeDp - BubblePrefs.MIN_HL_DP) / (BubblePrefs.MAX_HL_DP - BubblePrefs.MIN_HL_DP);
            } else {
                norm = (sizeDp - BubblePrefs.MIN_PEN_DP) / (BubblePrefs.MAX_PEN_DP - BubblePrefs.MIN_PEN_DP);
            }
            norm = Math.max(0f, Math.min(1f, norm));
            float minR = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2.2f, getResources().getDisplayMetrics());
            float maxR = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 10.2f, getResources().getDisplayMetrics());
            float dotR = minR + (maxR - minR) * (float) Math.sqrt(norm);
            dot.setColor(isDarkDock ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
            // Slightly tint toward active ink if it contrasts well with the dock
            double lum = 0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color);
            if ((isDarkDock && lum > 70) || (!isDarkDock && lum < 210)) {
                dot.setColor(Color.argb(255, Color.red(color), Color.green(color), Color.blue(color)));
            }
            canvas.drawCircle(cx, cy, dotR, dot);
        }
    }
}
