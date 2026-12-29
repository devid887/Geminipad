package com.floatsketch.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen distraction-free multi-page editorial notebook editor.
 * Persists pages and thumbnail locally via LibraryStore (filesDir/notebooks/).
 */
public class NoteStudioActivity extends Activity {

    public static final String EXTRA_NOTEBOOK_ID = "extra_notebook_id";

    private BubblePrefs prefs;
    private ThemePalette palette;

    private String notebookId;
    private String notebookTitle = "Untitled Note";
    private final List<JSONObject> pages = new ArrayList<>();
    private int currentPageIndex = 0;

    private SketchView sketchView;
    private EditText titleInput;
    private TextView pageIndicator;
    private LinearLayout wristRestShield;
    private TextView zoomPill;

    // Popovers
    private LinearLayout penMenu;
    private LinearLayout hlMenu;
    private LinearLayout boardsMenu;
    private ColorStudioView colorStudio;
    private LinearLayout ocrBar;
    private TextView ocrTextView;
    private String lastOcrText = "";

    private LinearLayout textPromptBar;
    private EditText textPromptInput;
    private float pendingTextX;
    private float pendingTextY;

    // Toolbar icons
    private IconGlyphView penBtn;
    private IconGlyphView hlBtn;
    private IconGlyphView textBtn;
    private IconGlyphView handBtn;
    private IconGlyphView eraserBtn;
    private IconGlyphView undoBtn;
    private IconGlyphView redoBtn;
    private View colorDot;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new BubblePrefs(this);
        palette = prefs.getPalette();

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat ctrl =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        ctrl.setAppearanceLightStatusBars(!palette.isDark);
        ctrl.setAppearanceLightNavigationBars(!palette.isDark);

        String requestedId = getIntent().getStringExtra(EXTRA_NOTEBOOK_ID);
        loadOrInitNotebook(requestedId);

        View root = buildUi();
        root.setFilterTouchesWhenObscured(true);
        setContentView(root);

        applyCurrentPageToCanvas();
        refreshToolbarState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        persistNotebookNow();
    }

    private void loadOrInitNotebook(String requestedId) {
        if (requestedId != null && !requestedId.isEmpty()) {
            JSONObject existing = LibraryStore.loadNotebook(this, requestedId);
            if (existing != null) {
                notebookId = requestedId;
                notebookTitle = existing.optString("title", "Untitled Note");
                JSONArray arr = existing.optJSONArray("pages");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject p = arr.optJSONObject(i);
                        if (p != null) pages.add(p);
                    }
                }
            }
        }
        if (notebookId == null) {
            notebookId = LibraryStore.createNotebookId();
            notebookTitle = "Untitled Note";
        }
        if (pages.isEmpty()) {
            JSONObject blank = new JSONObject();
            try {
                BubblePrefs.BoardMode defMode = prefs.getDefaultBoardMode();
                if (defMode == BubblePrefs.BoardMode.LIVE) {
                    defMode = BubblePrefs.BoardMode.WARM_PAPER;
                }
                blank.put("boardMode", defMode.name());
                blank.put("boardPattern", prefs.getDefaultBoardPattern().name());
                blank.put("strokes", new JSONArray());
            } catch (JSONException ignored) {
            }
            pages.add(blank);
        }
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(palette.bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        ViewCompat.setOnApplyWindowInsetsListener(column, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        // Top editorial header bar
        column.addView(buildTopBar(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        // Canvas stage
        FrameLayout canvasStage = new FrameLayout(this);
        sketchView = new SketchView(this);
        sketchView.setBoardMode(BubblePrefs.BoardMode.WARM_PAPER);
        sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
        sketchView.setPenEngine(SketchView.PenEngine.fromName(prefs.getPenEngineName()));
        sketchView.setHighlighterEngine(SketchView.HighlighterEngine.fromName(prefs.getHighlighterEngineName()));
        sketchView.setInkColor(ThemePalette.ESPRESSO);
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setOnHistoryChangeListener((canUndo, canRedo) -> {
            if (undoBtn != null) { undoBtn.setEnabled(canUndo); undoBtn.setAlpha(canUndo ? 1f : 0.35f); }
            if (redoBtn != null) { redoBtn.setEnabled(canRedo); redoBtn.setAlpha(canRedo ? 1f : 0.35f); }
        });
        sketchView.setOnTransformChangeListener((zoomPercent, modified) -> {
            if (zoomPill != null) {
                zoomPill.setText(zoomPercent + "%");
                zoomPill.setVisibility(modified ? View.VISIBLE : View.GONE);
            }
        });
        sketchView.setOnTextPlaceRequestListener(this::showTextPrompt);
        canvasStage.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        wristRestShield = buildWristRestShield();
        wristRestShield.setVisibility(prefs.isWristRestEnabled() ? View.VISIBLE : View.GONE);
        canvasStage.addView(wristRestShield, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                Math.round(getResources().getDisplayMetrics().heightPixels * prefs.getWristRestFraction()),
                Gravity.BOTTOM
        ));

        zoomPill = new TextView(this);
        zoomPill.setText("100%");
        zoomPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        zoomPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        zoomPill.setTextColor(palette.dockIconIdle);
        zoomPill.setBackground(makeRounded(palette.dockBg, dp(999), palette.dockBorder, dp(1)));
        zoomPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomPill.setVisibility(View.GONE);
        zoomPill.setOnClickListener(v -> sketchView.fitContentOrReset());
        FrameLayout.LayoutParams zp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        zp.setMargins(0, dp(12), dp(12), 0);
        canvasStage.addView(zoomPill, zp);

        // Popovers anchored near bottom toolbar
        penMenu = buildPenEngineMenu();
        penMenu.setVisibility(View.GONE);
        canvasStage.addView(penMenu, bottomPopoverLp());

        hlMenu = buildHighlighterMenu();
        hlMenu.setVisibility(View.GONE);
        canvasStage.addView(hlMenu, bottomPopoverLp());

        boardsMenu = buildBoardsMenu();
        boardsMenu.setVisibility(View.GONE);
        canvasStage.addView(boardsMenu, bottomPopoverLp());

        colorStudio = new ColorStudioView(this, prefs, palette, sketchView.getCurrentInkColor(), col -> {
            sketchView.setInkColor(col);
            updateColorDot();
        });
        colorStudio.setVisibility(View.GONE);
        canvasStage.addView(colorStudio, bottomPopoverLp());

        ocrBar = buildOcrResultBar();
        ocrBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams ocrLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        ocrLp.setMargins(dp(14), dp(14), dp(14), 0);
        canvasStage.addView(ocrBar, ocrLp);

        textPromptBar = buildTextPromptBar();
        textPromptBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams tpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        tpLp.setMargins(dp(20), 0, dp(20), 0);
        canvasStage.addView(textPromptBar, tpLp);

        column.addView(canvasStage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        // Bottom tool dock
        column.addView(buildBottomToolDock(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        root.addView(column);
        return root;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(palette.card);
        bar.setPadding(dp(8), dp(8), dp(10), dp(8));

        IconGlyphView backBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Back to Library", 36);
        backBtn.setOnClickListener(v -> finish());
        bar.addView(backBtn);

        titleInput = new EditText(this);
        titleInput.setText(notebookTitle);
        titleInput.setTypeface(Typeface.SERIF, Typeface.BOLD);
        titleInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        titleInput.setTextColor(palette.textPrimary);
        titleInput.setHintTextColor(palette.textSecondary);
        titleInput.setSingleLine(true);
        titleInput.setBackground(null);
        titleInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        bar.addView(titleInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Page navigation controls (< 1 / 3 > +)
        IconGlyphView prevBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Previous page", 30);
        prevBtn.setOnClickListener(v -> switchPage(currentPageIndex - 1));
        bar.addView(prevBtn);

        pageIndicator = new TextView(this);
        pageIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        pageIndicator.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pageIndicator.setTextColor(palette.textPrimary);
        pageIndicator.setPadding(dp(4), 0, dp(4), 0);
        bar.addView(pageIndicator);

        IconGlyphView nextBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_RIGHT, "Next page", 30);
        nextBtn.setOnClickListener(v -> switchPage(currentPageIndex + 1));
        bar.addView(nextBtn);

        IconGlyphView addPageBtn = makeIcon(IconGlyphView.Glyph.PLUS, "Add page", 30);
        addPageBtn.setOnClickListener(v -> addNewPage());
        bar.addView(addPageBtn);

        return bar;
    }

    private View buildBottomToolDock() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setBackgroundColor(palette.card);
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(7), dp(10), dp(8));

        penBtn = makeIcon(IconGlyphView.Glyph.PEN, "Pen engines", 36);
        penBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.PEN) {
                togglePopover(penMenu);
            } else {
                closePopovers();
                sketchView.setTool(SketchView.Tool.PEN);
                refreshToolbarState();
            }
        });
        row.addView(penBtn, gap(3));

        hlBtn = makeIcon(IconGlyphView.Glyph.HIGHLIGHTER, "Highlighter engines", 36);
        hlBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER) {
                togglePopover(hlMenu);
            } else {
                closePopovers();
                sketchView.setTool(SketchView.Tool.HIGHLIGHTER);
                refreshToolbarState();
            }
        });
        row.addView(hlBtn, gap(3));

        textBtn = makeIcon(IconGlyphView.Glyph.TEXT, "Text label", 34);
        textBtn.setOnClickListener(v -> {
            closePopovers();
            sketchView.setTool(SketchView.Tool.TEXT);
            refreshToolbarState();
        });
        row.addView(textBtn, gap(3));

        IconGlyphView ocrBtn = makeIcon(IconGlyphView.Glyph.WRITE_TEXT, "Convert handwriting to text", 34);
        ocrBtn.setOnClickListener(v -> runHandwritingToText());
        row.addView(ocrBtn, gap(3));

        handBtn = makeIcon(IconGlyphView.Glyph.HAND, "Pan canvas", 34);
        handBtn.setOnClickListener(v -> {
            closePopovers();
            sketchView.setTool(SketchView.Tool.HAND);
            refreshToolbarState();
        });
        row.addView(handBtn, gap(3));

        eraserBtn = makeIcon(IconGlyphView.Glyph.ERASER, "Eraser", 34);
        eraserBtn.setOnClickListener(v -> {
            closePopovers();
            sketchView.setTool(SketchView.Tool.ERASER);
            refreshToolbarState();
        });
        row.addView(eraserBtn, gap(4));

        // Color Studio dot button
        FrameLayout colorWrap = new FrameLayout(this);
        colorWrap.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        colorDot = new View(this);
        colorWrap.addView(colorDot, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        colorWrap.setOnClickListener(v -> togglePopover(colorStudio));
        row.addView(colorWrap, gap(4));

        IconGlyphView boardsBtn = makeIcon(IconGlyphView.Glyph.BOARDS, "Boards and Wrist Rest", 34);
        boardsBtn.setOnClickListener(v -> togglePopover(boardsMenu));
        row.addView(boardsBtn, gap(4));

        undoBtn = makeIcon(IconGlyphView.Glyph.UNDO, "Undo", 32);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, gap(2));

        redoBtn = makeIcon(IconGlyphView.Glyph.REDO, "Redo", 32);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, gap(2));

        IconGlyphView saveBtn = makeIcon(IconGlyphView.Glyph.SAVE, "Save page to Gallery", 34);
        saveBtn.setOnClickListener(v -> exportPage(ScreenCaptureService.ExportAction.SAVE));
        row.addView(saveBtn, gap(2));

        IconGlyphView shareBtn = makeIcon(IconGlyphView.Glyph.SHARE, "Share page PNG", 34);
        shareBtn.setOnClickListener(v -> exportPage(ScreenCaptureService.ExportAction.SHARE));
        row.addView(shareBtn, gap(0));

        scroll.addView(row);
        return scroll;
    }

    private LinearLayout buildPenEngineMenu() {
        LinearLayout pop = makePopoverBox();
        for (SketchView.PenEngine engine : SketchView.PenEngine.values()) {
            TextView tv = makeMenuPill(engine.label, engine == sketchView.getPenEngine());
            tv.setOnClickListener(v -> {
                sketchView.setPenEngine(engine);
                prefs.setPenEngineName(engine.name());
                sketchView.setTool(SketchView.Tool.PEN);
                closePopovers();
                refreshToolbarState();
                Toast.makeText(this, engine.label + " pen", Toast.LENGTH_SHORT).show();
            });
            pop.addView(tv, menuItemLp());
        }
        return pop;
    }

    private LinearLayout buildHighlighterMenu() {
        LinearLayout pop = makePopoverBox();
        for (SketchView.HighlighterEngine engine : SketchView.HighlighterEngine.values()) {
            TextView tv = makeMenuPill(engine.label, engine == sketchView.getHighlighterEngine());
            tv.setOnClickListener(v -> {
                sketchView.setHighlighterEngine(engine);
                prefs.setHighlighterEngineName(engine.name());
                sketchView.setTool(SketchView.Tool.HIGHLIGHTER);
                closePopovers();
                refreshToolbarState();
                Toast.makeText(this, engine.label + " highlighter", Toast.LENGTH_SHORT).show();
            });
            pop.addView(tv, menuItemLp());
        }
        return pop;
    }

    private LinearLayout buildBoardsMenu() {
        LinearLayout pop = makePopoverBox();
        pop.setOrientation(LinearLayout.VERTICAL);

        LinearLayout boardRow = new LinearLayout(this);
        boardRow.setOrientation(LinearLayout.HORIZONTAL);
        for (BubblePrefs.BoardMode mode : BubblePrefs.BoardMode.values()) {
            if (mode == BubblePrefs.BoardMode.LIVE) continue;
            TextView tv = makeMenuPill(mode.label, mode == sketchView.getBoardMode());
            tv.setOnClickListener(v -> {
                sketchView.setBoardMode(mode);
                closePopovers();
            });
            boardRow.addView(tv, menuItemLp());
        }
        pop.addView(boardRow);

        LinearLayout patRow = new LinearLayout(this);
        patRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(8);
        for (BubblePrefs.BoardPattern pat : BubblePrefs.BoardPattern.values()) {
            TextView tv = makeMenuPill(pat.label, pat == sketchView.getBoardPattern());
            tv.setOnClickListener(v -> {
                sketchView.setBoardPattern(pat);
                closePopovers();
            });
            patRow.addView(tv, menuItemLp());
        }
        TextView wr = makeMenuPill(prefs.isWristRestEnabled() ? "Wrist Rest: On" : "Wrist Rest: Off",
                prefs.isWristRestEnabled());
        wr.setOnClickListener(v -> {
            boolean next = !prefs.isWristRestEnabled();
            prefs.setWristRestEnabled(next);
            wristRestShield.setVisibility(next ? View.VISIBLE : View.GONE);
            closePopovers();
        });
        patRow.addView(wr, menuItemLp());
        pop.addView(patRow, prLp);
        return pop;
    }

    private LinearLayout buildOcrResultBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        bar.setElevation(dp(14));
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        ocrTextView = new TextView(this);
        ocrTextView.setTextColor(palette.textPrimary);
        ocrTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        ocrTextView.setTypeface(Typeface.SERIF);
        bar.addView(ocrTextView);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);

        TextView dismiss = makeMenuPill("Dismiss", false);
        dismiss.setOnClickListener(v -> ocrBar.setVisibility(View.GONE));
        row.addView(dismiss, menuItemLp());

        TextView copy = makeMenuPill("Copy Text", false);
        copy.setOnClickListener(v -> {
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newPlainText("Recognized Text", lastOcrText));
                Toast.makeText(this, "Text copied", Toast.LENGTH_SHORT).show();
            }
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(copy, menuItemLp());

        TextView replace = makeMenuPill("Replace Strokes", true);
        replace.setOnClickListener(v -> {
            sketchView.replacePenStrokesWithText(lastOcrText);
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(replace, menuItemLp());

        bar.addView(row, rlp);
        return bar;
    }

    private LinearLayout buildTextPromptBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRounded(palette.card, dp(20), palette.border, dp(1)));
        bar.setElevation(dp(18));
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        textPromptInput = new EditText(this);
        textPromptInput.setHint("Type label…");
        textPromptInput.setTextColor(palette.textPrimary);
        textPromptInput.setHintTextColor(palette.textSecondary);
        textPromptInput.setSingleLine(true);
        textPromptInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        textPromptInput.setBackground(makeRounded(palette.elevated, dp(12), palette.border, dp(1)));
        textPromptInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        bar.addView(textPromptInput);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(8);

        TextView cancel = makeMenuPill("Cancel", false);
        cancel.setOnClickListener(v -> hideTextPrompt());
        actions.addView(cancel, menuItemLp());

        TextView add = makeMenuPill("Add", true);
        add.setOnClickListener(v -> {
            String txt = textPromptInput.getText().toString();
            if (!txt.trim().isEmpty()) {
                sketchView.addTextLabel(txt, pendingTextX, pendingTextY);
            }
            hideTextPrompt();
        });
        actions.addView(add, menuItemLp());
        bar.addView(actions, alp);
        return bar;
    }

    private void showTextPrompt(float wx, float wy) {
        closePopovers();
        pendingTextX = wx;
        pendingTextY = wy;
        textPromptInput.setText("");
        textPromptBar.setVisibility(View.VISIBLE);
        textPromptInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(textPromptInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideTextPrompt() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(textPromptInput.getWindowToken(), 0);
        textPromptBar.setVisibility(View.GONE);
    }

    private void runHandwritingToText() {
        if (!sketchView.hasPenStrokes()) {
            Toast.makeText(this, "Write something with a pen first", Toast.LENGTH_SHORT).show();
            return;
        }
        closePopovers();
        Toast.makeText(this, "Recognizing handwriting…", Toast.LENGTH_SHORT).show();
        HandwritingEngine.recognize(this, sketchView.buildMlKitInk(), prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        Toast.makeText(NoteStudioActivity.this, statusMessage, Toast.LENGTH_LONG).show();
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        lastOcrText = recognizedText;
                        ocrTextView.setText(recognizedText);
                        ocrBar.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onError(String message) {
                        Toast.makeText(NoteStudioActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private LinearLayout buildWristRestShield() {
        LinearLayout shield = new LinearLayout(this);
        shield.setOrientation(LinearLayout.VERTICAL);
        shield.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));

        LinearLayout handle = new LinearLayout(this);
        handle.setGravity(Gravity.CENTER);
        handle.setOrientation(LinearLayout.VERTICAL);
        handle.setPadding(0, dp(8), 0, dp(6));

        View grip = new View(this);
        grip.setBackground(makeRounded(palette.textSecondary, dp(999), 0, 0));
        handle.addView(grip, new LinearLayout.LayoutParams(dp(44), dp(4)));

        TextView lbl = new TextView(this);
        lbl.setText("Wrist Rest — drag to resize");
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lbl.setTextColor(palette.textSecondary);
        handle.addView(lbl);

        handle.setOnTouchListener(new View.OnTouchListener() {
            private float startY;
            private int startH;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int sh = Math.max(1, getResources().getDisplayMetrics().heightPixels);
                int minH = Math.round(sh * BubblePrefs.MIN_WRIST_REST_FRACTION);
                int maxH = Math.round(sh * BubblePrefs.MAX_WRIST_REST_FRACTION);
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    startY = e.getRawY();
                    startH = wristRestShield.getHeight();
                    return true;
                }
                if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    int nh = Math.max(minH, Math.min(maxH, startH + Math.round(startY - e.getRawY())));
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) wristRestShield.getLayoutParams();
                    lp.height = nh;
                    wristRestShield.setLayoutParams(lp);
                    prefs.setWristRestFraction((float) nh / sh);
                    return true;
                }
                return true;
            }
        });
        shield.addView(handle);

        View absorber = new View(this);
        absorber.setOnTouchListener((v, e) -> true);
        shield.addView(absorber, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return shield;
    }

    private void switchPage(int targetIndex) {
        if (targetIndex < 0 || targetIndex >= pages.size() || targetIndex == currentPageIndex) return;
        captureCurrentPageToMemory();
        currentPageIndex = targetIndex;
        applyCurrentPageToCanvas();
        persistNotebookNow();
    }

    private void addNewPage() {
        captureCurrentPageToMemory();
        JSONObject blank = new JSONObject();
        try {
            blank.put("boardMode", sketchView.getBoardMode().name());
            blank.put("boardPattern", sketchView.getBoardPattern().name());
            blank.put("strokes", new JSONArray());
        } catch (JSONException ignored) {
        }
        pages.add(blank);
        currentPageIndex = pages.size() - 1;
        applyCurrentPageToCanvas();
        persistNotebookNow();
    }

    private void captureCurrentPageToMemory() {
        if (currentPageIndex >= 0 && currentPageIndex < pages.size()) {
            pages.set(currentPageIndex, sketchView.toJson());
        }
    }

    private void applyCurrentPageToCanvas() {
        if (currentPageIndex >= 0 && currentPageIndex < pages.size()) {
            sketchView.loadFromJson(pages.get(currentPageIndex));
        }
        pageIndicator.setText((currentPageIndex + 1) + " / " + pages.size());
    }

    private void persistNotebookNow() {
        captureCurrentPageToMemory();
        String title = titleInput != null ? titleInput.getText().toString().trim() : notebookTitle;
        if (title.isEmpty()) title = "Untitled Note";
        notebookTitle = title;

        JSONArray arr = new JSONArray();
        for (JSONObject p : pages) {
            arr.put(p);
        }
        Bitmap thumb = sketchView.exportThumbnailBitmap(360, 260);
        try {
            LibraryStore.saveNotebook(this, notebookId, notebookTitle, arr, thumb);
        } finally {
            thumb.recycle();
        }
    }

    private void exportPage(ScreenCaptureService.ExportAction action) {
        Bitmap bmp = sketchView.exportToBitmap();
        try {
            ScreenCaptureService.dispatchBitmap(this, bmp, action, "Page PNG copied", "Saved to Pictures/FloatSketch");
        } finally {
            bmp.recycle();
        }
    }

    private void togglePopover(View target) {
        boolean show = (target.getVisibility() != View.VISIBLE);
        closePopovers();
        if (show) target.setVisibility(View.VISIBLE);
    }

    private void closePopovers() {
        penMenu.setVisibility(View.GONE);
        hlMenu.setVisibility(View.GONE);
        boardsMenu.setVisibility(View.GONE);
        colorStudio.setVisibility(View.GONE);
    }

    private void refreshToolbarState() {
        SketchView.Tool t = sketchView.getTool();
        penBtn.setActive(t == SketchView.Tool.PEN);
        hlBtn.setActive(t == SketchView.Tool.HIGHLIGHTER);
        textBtn.setActive(t == SketchView.Tool.TEXT);
        handBtn.setActive(t == SketchView.Tool.HAND);
        eraserBtn.setActive(t == SketchView.Tool.ERASER);
        updateColorDot();
    }

    private void updateColorDot() {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(sketchView.getCurrentInkColor());
        gd.setStroke(dp(1), palette.border);
        colorDot.setBackground(gd);
    }

    private IconGlyphView makeIcon(IconGlyphView.Glyph g, String desc, int sizeDp) {
        IconGlyphView v = new IconGlyphView(this, g, desc);
        v.setButtonSizeDp(sizeDp);
        v.setIdleIconColor(palette.textPrimary);
        v.setAccentColor(palette.activePillBg);
        v.setActiveIconColor(palette.activePillText);
        return v;
    }

    private LinearLayout makePopoverBox() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.HORIZONTAL);
        pop.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        pop.setElevation(dp(14));
        pop.setPadding(dp(8), dp(8), dp(8), dp(8));
        return pop;
    }

    private TextView makeMenuPill(String text, boolean active) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
        tv.setBackground(makeRounded(active ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        return tv;
    }

    private FrameLayout.LayoutParams bottomPopoverLp() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private LinearLayout.LayoutParams gap(int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (endDp > 0) lp.setMarginEnd(dp(endDp));
        return lp;
    }

    private LinearLayout.LayoutParams menuItemLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        return lp;
    }

    private GradientDrawable makeRounded(int fill, float r, int stroke, int sw) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(r);
        if (sw > 0) gd.setStroke(sw, stroke);
        return gd;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
