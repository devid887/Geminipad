package com.floatsketch.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.mlkit.vision.digitalink.recognition.Ink;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * FloatSketch v5.0.3 Editorial Notebook Studio:
 * - Segmented mode switcher: Draw | Text Page | Hybrid
 * - Full-page scrollable editable text document with formatting bar (H1/Body, Bullet, Checklist, S/M/L, Serif/Sans, Copy)
 * - Active Ink-to-Text (A✎) pen mode with 1,000ms auto-convert, floating ✓ Convert pill, Pack Manager & Convert Whole Page
 * - Full Eraser Popover (Area/Stroke modes, 8-90dp slider, S/M/L presets, Clear Page)
 * - Lasso Select/Move/Resize/Recolor/To-Text/Save-as-Sticker/Delete & movable/resizable TextBlocks
 * - WhatsApp-style Sticker & Animated GIF Drawer with custom pack import
 * - Complete page management: Prev/Next, visual Page Sorter Grid, Add, Duplicate, Move Left/Right, Delete, per-page Board & Cornell template
 */
public class NoteStudioActivity extends Activity {

    public static final String EXTRA_NOTEBOOK_ID = "extra_notebook_id";
    private static final int REQ_PICK_STICKER = 3011;

    private static final String DOC_DRAW = "DRAW";
    private static final String DOC_TEXT = "TEXT";
    private static final String DOC_HYBRID = "HYBRID";

    private static final float[] DOC_SIZES_SP = new float[] { 14f, 17f, 21f };
    private static final String[] DOC_SIZE_LABELS = new String[] { "S", "M", "L" };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Runnable autoSaveRunnable = this::persistNotebookAsync;

    private BubblePrefs prefs;
    private ThemePalette palette;

    private String notebookId;
    private String notebookTitle = "Untitled Note";
    private final List<JSONObject> pages = new ArrayList<>();
    private int currentPageIndex = 0;

    // Per-page document state
    private String currentDocMode = DOC_DRAW;
    private float docFontSizeSp = FontRegistry.DEFAULT_SIZE_SP;
    private String docFontStyleId = FontRegistry.FontStyle.EDITORIAL_SERIF.id;
    private boolean docFontBold = false;
    private boolean docFontItalic = false;
    private boolean suppressDocWatcher = false;

    // Views
    private EditText titleInput;
    private TextView savedStatusPill;
    private TextView modeDrawBtn;
    private TextView modeTextBtn;
    private TextView modeHybridBtn;
    private TextView pageIndicator;

    private LinearLayout workspaceSplit;
    private FrameLayout canvasStage;
    private SketchView sketchView;
    private ScrollView textPageScroll;
    private EditText documentInput;
    private View formattingBar;
    private TextView fmtSizeLabel;
    private SeekBar fmtSizeSeek;
    private TextView fmtFontBtn;
    private TextView fmtBoldBtn;
    private TextView fmtItalicBtn;
    private TextView zoomPill;
    private TextView convertNowPill;

    // Popovers & Modals
    private LinearLayout penMenu;
    private final java.util.Map<SketchView.PenEngine, LinearLayout> penEngineRows =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private final java.util.Map<SketchView.PenEngine, PenSwatchView> penEngineSwatches =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private final java.util.Map<SketchView.PenEngine, TextView> penEngineLabels =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private LinearLayout hlMenu;
    private LinearLayout inkToTextMenu;
    private LinearLayout eraserMenu;
    private SeekBar eraserSizeSeek;
    private TextView eraserSizeLabel;
    private TextView eraserAreaBtn;
    private TextView eraserStrokeBtn;
    private TextView packStatusPill;
    private LinearLayout boardsMenu;
    private ColorStudioView colorStudio;
    private boolean colorStudioRecolorsSelection = false;
    private StickerDrawerView stickerDrawer;
    private String pendingStickerPackId;
    private LinearLayout selectionPill;
    private LinearLayout ocrBar;
    private TextView ocrTextView;
    private String lastOcrText = "";
    private FrameLayout pageGridOverlay;
    private LinearLayout pageGridContainer;

    private LinearLayout textPromptBar;
    private EditText textPromptInput;
    private TextView textPromptActionBtn;
    private TextView blockFontSizeLabel;
    private SeekBar blockFontSizeSeek;
    private TextView blockFontStyleBtn;
    private TextView blockBoldBtn;
    private TextView blockItalicBtn;
    private float pendingBlockSizeSp = FontRegistry.DEFAULT_SIZE_SP;
    private String pendingBlockFontId = FontRegistry.FontStyle.NEAT_PRINT.id;
    private boolean pendingBlockBold = false;
    private boolean pendingBlockItalic = false;
    private boolean textPromptEditMode = false;
    private float pendingTextX;
    private float pendingTextY;

    private View topBarView;
    private View modeAndPageBarView;
    private View exitFullscreenPill;
    private boolean fullscreenEnabled = false;
    private StudioToolbarView studioToolbar;
    private PenStudioCard penStudioPopover;
    private FrameLayout dockSlot;
    private TextView ocrPlaceBtn;
    private TextView ocrAppendBtn;
    private TextView ocrReplaceBtn;
    private FrameLayout stageHostRef;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashGuard.install(this);
        prefs = new BubblePrefs(this);
        palette = prefs.getPalette();

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat ctrl =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        ctrl.setAppearanceLightStatusBars(!palette.isDark);
        ctrl.setAppearanceLightNavigationBars(!palette.isDark);

        loadOrInitNotebook(getIntent().getStringExtra(EXTRA_NOTEBOOK_ID));

        View root = buildUi();
        root.setFilterTouchesWhenObscured(true);
        setContentView(root);

        applyCurrentPageToViews();
        refreshToolbarState();
        refreshPackStatusUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sketchView != null) sketchView.resumeAnimations();
        if (fullscreenEnabled) applySystemBarsForFullscreen(true);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && fullscreenEnabled) {
            applySystemBarsForFullscreen(true);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sketchView != null) {
            sketchView.cancelPendingInkFlush();
            sketchView.pauseAnimations();
        }
        handler.removeCallbacks(autoSaveRunnable);
        persistNotebookSync();
    }

    @Override
    protected void onDestroy() {
        if (sketchView != null) {
            sketchView.cancelPendingInkFlush();
            sketchView.pauseAnimations();
        }
        handler.removeCallbacksAndMessages(null);
        ioExecutor.shutdown();
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_STICKER && resultCode == RESULT_OK && data != null) {
            final String targetPack = pendingStickerPackId != null
                    ? pendingStickerPackId
                    : StickerStore.getOrCreateDefaultCustomPack(this).id;
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return;
            ioExecutor.execute(() -> {
                int added = 0;
                for (Uri uri : uris) {
                    String name = queryDisplayName(uri);
                    if (StickerStore.importStickerFromUri(getApplicationContext(), targetPack, uri, name) != null) {
                        added++;
                    }
                }
                final int count = added;
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (stickerDrawer != null) {
                        stickerDrawer.selectPack(targetPack);
                        stickerDrawer.setVisibility(View.VISIBLE);
                    }
                    Toast.makeText(this, count > 0
                            ? "Added " + count + " sticker(s)"
                            : "Could not import selected image", Toast.LENGTH_SHORT).show();
                });
            });
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (pageGridOverlay != null && pageGridOverlay.getVisibility() == View.VISIBLE) {
            pageGridOverlay.setVisibility(View.GONE);
            return;
        }
        if (textPromptBar != null && textPromptBar.getVisibility() == View.VISIBLE) {
            hideTextPrompt();
            return;
        }
        if (ocrBar != null && ocrBar.getVisibility() == View.VISIBLE) {
            ocrBar.setVisibility(View.GONE);
            return;
        }
        if (isAnyPopoverOpen()) {
            closePopovers();
            return;
        }
        if (sketchView != null && sketchView.hasSelection()) {
            sketchView.clearSelection();
            return;
        }
        persistNotebookSync();
        super.onBackPressed();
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
            BubblePrefs.BoardMode defMode = prefs.getDefaultBoardMode();
            if (defMode == BubblePrefs.BoardMode.LIVE) {
                defMode = BubblePrefs.BoardMode.WARM_PAPER;
            }
            pages.add(makeBlankPageJson(defMode, prefs.getDefaultBoardPattern(), DOC_DRAW));
        }
    }

    private JSONObject makeBlankPageJson(BubblePrefs.BoardMode mode,
                                         BubblePrefs.BoardPattern pattern,
                                         String docMode) {
        JSONObject p = new JSONObject();
        try {
            p.put("boardMode", mode.name());
            p.put("boardPattern", pattern.name());
            p.put("strokes", new JSONArray());
            p.put("pageText", "");
            p.put("docMode", docMode != null ? docMode : DOC_DRAW);
            p.put("docFontSizeSp", FontRegistry.DEFAULT_SIZE_SP);
            p.put("docFontStyleId", FontRegistry.FontStyle.EDITORIAL_SERIF.id);
            p.put("docFontBold", false);
            p.put("docFontItalic", false);
        } catch (JSONException ignored) {
        }
        return p;
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(palette.bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        ViewCompat.setOnApplyWindowInsetsListener(column, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime()
            );
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        topBarView = buildTopBar();
        column.addView(topBarView, matchWrap());
        modeAndPageBarView = buildModeAndPageBar();
        column.addView(modeAndPageBarView, matchWrap());

        // Main workspace container (supports Draw, Text Page, or Hybrid split)
        workspaceSplit = new LinearLayout(this);
        workspaceSplit.setOrientation(LinearLayout.VERTICAL);

        // Draw stage
        canvasStage = new FrameLayout(this);
        sketchView = new SketchView(this);
        sketchView.setBoardMode(BubblePrefs.BoardMode.WARM_PAPER);
        sketchView.setBoardPattern(prefs.getDefaultBoardPattern());
        SketchView.PenEngine initPen = SketchView.PenEngine.fromName(prefs.getPenEngineName());
        SketchView.HighlighterEngine initHl = SketchView.HighlighterEngine.fromName(prefs.getHighlighterEngineName());
        sketchView.setPenEngine(initPen);
        sketchView.setHighlighterEngine(initHl);
        sketchView.setPenSizeDp(prefs.getPenSizeDp(initPen.name()));
        sketchView.setPenOpacityPercent(prefs.getPenOpacityPercent(initPen.name()));
        sketchView.setHighlighterSizeDp(prefs.getHighlighterSizeDp(initHl.name()));
        sketchView.setHighlighterOpacityPercent(prefs.getHighlighterOpacityPercent(initHl.name()));
        sketchView.setLineStyle(SketchView.LineStyle.fromName(prefs.getLineStyleName()));
        sketchView.setStraightenLines(prefs.isStraightenLines());
        sketchView.setEraserSizeDp(prefs.getEraserSizeDp());
        sketchView.setEraserMode(SketchView.EraserMode.fromName(prefs.getEraserModeName()));
        sketchView.setDefaultTextStyle(
                prefs.getDefaultFontSizeSp(), prefs.getDefaultFontStyleId(),
                prefs.isDefaultFontBold(), prefs.isDefaultFontItalic());
        sketchView.setInkColor(ThemePalette.ESPRESSO);
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setWristRestEnabled(prefs.isWristRestEnabled());
        sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
        sketchView.setOnWristRestHeightChangeListener(heightDp -> prefs.setWristRestHeightDp(heightDp));
        sketchView.setOnWristRestCloseListener(() -> {
            prefs.setWristRestEnabled(false);
            if (studioToolbar != null) studioToolbar.setWristRestActive(false);
            Toast.makeText(this, "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
        });
        sketchView.setPageGuideMode(prefs.getPageGuideMode());
        sketchView.setLowPowerMode(prefs.isLowPowerReading());
        sketchView.setOnHistoryChangeListener((canUndo, canRedo) -> {
            if (studioToolbar != null) studioToolbar.setHistoryState(canUndo, canRedo);
        });
        sketchView.setOnTransformChangeListener((zoomPercent, modified) -> {
            if (zoomPill != null) {
                zoomPill.setText(zoomPercent + "%");
                zoomPill.setVisibility(modified ? View.VISIBLE : View.GONE);
            }
        });
        sketchView.setOnContentChangedListener(this::scheduleAutoSave);
        sketchView.setOnTextPlaceRequestListener(this::showTextPrompt);
        sketchView.setOnTextEditRequestListener(this::showEditTextPrompt);
        sketchView.setOnSelectionListener(this::updateSelectionPill);
        sketchView.setOnInkBufferListener(new SketchView.OnInkBufferListener() {
            @Override
            public void onInkBufferUpdated(boolean hasBuffer) {
                if (convertNowPill != null) {
                    convertNowPill.setVisibility(hasBuffer ? View.VISIBLE : View.GONE);
                }
            }

            @Override
            public void onInkBufferFlush(Ink ink, float width, float height) {
                convertBufferedInk(ink, width, height);
            }
        });
        canvasStage.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        zoomPill = new TextView(this);
        zoomPill.setText("100%");
        zoomPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        zoomPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        zoomPill.setTextColor(palette.dockIconIdle);
        zoomPill.setBackground(makeRounded(palette.dockBg, dp(999), palette.dockBorder, dp(1)));
        zoomPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        zoomPill.setElevation(dp(24));
        zoomPill.setVisibility(View.GONE);
        zoomPill.setOnClickListener(v -> sketchView.fitContentOrReset());
        FrameLayout.LayoutParams zp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        zp.setMargins(0, dp(10), dp(12), 0);
        canvasStage.addView(zoomPill, zp);

        // Floating ✓ Convert pill while writing in A✎ mode
        convertNowPill = new TextView(this);
        convertNowPill.setText("✓ Convert");
        convertNowPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        convertNowPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        convertNowPill.setTextColor(palette.activePillText);
        convertNowPill.setBackground(makeRounded(palette.activePillBg, dp(999), palette.border, dp(1)));
        convertNowPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        convertNowPill.setElevation(dp(26));
        convertNowPill.setVisibility(View.GONE);
        convertNowPill.setOnClickListener(v -> sketchView.flushInkBufferNow());
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        cp.setMargins(0, 0, dp(16), dp(82));
        canvasStage.addView(convertNowPill, cp);

        // Full-page editable text document layer
        textPageScroll = new ScrollView(this);
        textPageScroll.setFillViewport(true);
        textPageScroll.setVerticalScrollBarEnabled(true);

        documentInput = new EditText(this);
        documentInput.setGravity(Gravity.TOP | Gravity.START);
        documentInput.setBackground(null);
        documentInput.setHint("Start typing or write with A✎ to add text here…");
        documentInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        documentInput.setPadding(dp(20), dp(16), dp(20), dp(92));
        documentInput.setLineSpacing(dp(4), 1.18f);
        documentInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!suppressDocWatcher) {
                    scheduleAutoSave();
                }
            }
        });
        textPageScroll.addView(documentInput, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        workspaceSplit.addView(canvasStage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        workspaceSplit.addView(textPageScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout stageHost = new FrameLayout(this);
        stageHostRef = stageHost;
        stageHost.addView(workspaceSplit, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Floating selection pill (TextBlock / Sticker / Lasso)
        selectionPill = new LinearLayout(this);
        selectionPill.setOrientation(LinearLayout.HORIZONTAL);
        selectionPill.setGravity(Gravity.CENTER_VERTICAL);
        selectionPill.setBackground(makeRounded(palette.card, dp(999), palette.border, dp(1)));
        selectionPill.setElevation(dp(28));
        selectionPill.setPadding(dp(6), dp(5), dp(6), dp(5));
        selectionPill.setVisibility(View.GONE);
        stageHost.addView(selectionPill, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));

        // Visual Rising-Nib Pen Studio Card (elevated >= 28dp)
        penStudioPopover = new PenStudioCard(this, palette, prefs, new PenStudioCard.Listener() {
            @Override
            public void onPenChanged(SketchView.PenEngine engine, float sizeDp, int opacityPct,
                                     SketchView.LineStyle lineStyle, boolean straighten) {
                sketchView.setPenEngine(engine);
                sketchView.setPenSizeDp(sizeDp);
                sketchView.setPenOpacityPercent(opacityPct);
                sketchView.setLineStyle(lineStyle);
                sketchView.setStraightenLines(straighten);
                refreshToolbarState();
            }

            @Override
            public void onHighlighterChanged(SketchView.HighlighterEngine engine, float sizeDp, int opacityPct) {
                sketchView.setHighlighterEngine(engine);
                sketchView.setHighlighterSizeDp(sizeDp);
                sketchView.setHighlighterOpacityPercent(opacityPct);
                refreshToolbarState();
            }

            @Override
            public void onColorSelected(int argbColor) {
                sketchView.setInkColor(argbColor);
                updateColorDot();
            }

            @Override
            public void onRequestFullColorPicker() {
                colorStudioRecolorsSelection = false;
                togglePopover(colorStudio);
            }

            @Override
            public void onFavoriteApplied(BubblePrefs.FavoritePen fav) {
                applyFavoritePenPreset(fav);
                closePopovers();
            }

            @Override
            public void onCloseRequested() {
                penStudioPopover.setVisibility(View.GONE);
            }
        });
        penStudioPopover.setVisibility(View.GONE);
        FrameLayout.LayoutParams pspLp = new FrameLayout.LayoutParams(
                Math.min(dp(344), getResources().getDisplayMetrics().widthPixels - dp(24)),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pspLp.setMargins(dp(12), dp(12), dp(12), dp(12));
        stageHost.addView(penStudioPopover, pspLp);

        penMenu = buildPenEngineMenu();
        penMenu.setVisibility(View.GONE);
        stageHost.addView(penMenu, bottomPopoverLp());

        hlMenu = buildHighlighterMenu();
        hlMenu.setVisibility(View.GONE);
        stageHost.addView(hlMenu, bottomPopoverLp());

        inkToTextMenu = buildInkToTextMenu();
        inkToTextMenu.setVisibility(View.GONE);
        stageHost.addView(inkToTextMenu, bottomPopoverLp());

        eraserMenu = buildEraserMenu();
        eraserMenu.setVisibility(View.GONE);
        stageHost.addView(eraserMenu, bottomPopoverLp());

        boardsMenu = buildBoardsMenu();
        boardsMenu.setVisibility(View.GONE);
        stageHost.addView(boardsMenu, bottomPopoverLp());

        colorStudio = new ColorStudioView(this, prefs, palette, sketchView.getCurrentInkColor(), col -> {
            if (colorStudioRecolorsSelection && sketchView.hasSelection()) {
                sketchView.recolorSelection(col);
            } else {
                sketchView.setInkColor(col);
            }
            if (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE) {
                penStudioPopover.updateInkColor(col);
            }
            updateColorDot();
        });
        colorStudio.setElevation(dp(28));
        colorStudio.setVisibility(View.GONE);
        stageHost.addView(colorStudio, bottomPopoverLp());

        stickerDrawer = new StickerDrawerView(this, palette, new StickerDrawerView.Listener() {
            @Override
            public void onStickerSelected(StickerStore.StickerItemMeta item) {
                if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                sketchView.addStickerAtCenter(item.path);
                StickerStore.recordRecent(NoteStudioActivity.this, item.path);
                stickerDrawer.setVisibility(View.GONE);
                refreshToolbarState();
            }

            @Override
            public void onRequestAddMedia(String targetPackId) {
                launchStickerPicker(targetPackId);
            }

            @Override
            public void onCloseRequested() {
                stickerDrawer.setVisibility(View.GONE);
            }
        });
        stickerDrawer.setElevation(dp(28));
        stickerDrawer.setVisibility(View.GONE);
        FrameLayout.LayoutParams sdLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        sdLp.setMargins(dp(12), 0, dp(12), dp(12));
        stageHost.addView(stickerDrawer, sdLp);

        ocrBar = buildOcrResultBar();
        ocrBar.setElevation(dp(28));
        ocrBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams ocrLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        ocrLp.setMargins(dp(14), 0, dp(14), dp(12));
        stageHost.addView(ocrBar, ocrLp);

        textPromptBar = buildTextPromptBar();
        textPromptBar.setElevation(dp(30));
        textPromptBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams tpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        tpLp.setMargins(dp(20), 0, dp(20), 0);
        stageHost.addView(textPromptBar, tpLp);

        column.addView(stageHost, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        formattingBar = buildFormattingBar();
        formattingBar.setElevation(dp(24));
        formattingBar.setVisibility(View.GONE);
        column.addView(formattingBar, matchWrap());

        dockSlot = new FrameLayout(this);
        dockSlot.setElevation(dp(26));
        column.addView(dockSlot, matchWrap());

        // Slim Docked-by-Default Studio Toolbar with optional Floating Pill Mode
        studioToolbar = buildFloatingStudioPill();
        attachToolbarForCurrentMode();
        positionPopoversForEdge(studioToolbar.getCurrentEdge());

        root.addView(column);

        // Subtle semi-transparent Exit Full-Screen pill (alpha 0.65)
        IconGlyphView exitFsBtn = makeIcon(IconGlyphView.Glyph.EXIT_FULLSCREEN, "Exit Full-Screen", 38);
        exitFsBtn.setAlpha(0.65f);
        exitFsBtn.setBackground(makeRounded(palette.dockBg, dp(999), palette.dockBorder, dp(1)));
        exitFsBtn.setElevation(dp(30));
        exitFsBtn.setVisibility(View.GONE);
        exitFsBtn.setOnClickListener(v -> setFullscreen(false));
        exitFullscreenPill = exitFsBtn;
        FrameLayout.LayoutParams efsLp = new FrameLayout.LayoutParams(
                dp(38), dp(38), Gravity.TOP | Gravity.END);
        efsLp.setMargins(0, dp(14), dp(14), 0);
        root.addView(exitFullscreenPill, efsLp);

        // Full-screen visual Page Sorter Grid modal
        pageGridOverlay = buildPageGridOverlay();
        pageGridOverlay.setElevation(dp(32));
        pageGridOverlay.setVisibility(View.GONE);
        root.addView(pageGridOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        return root;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(palette.card);
        bar.setPadding(dp(8), dp(6), dp(12), dp(4));

        IconGlyphView backBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Back to Library", 36);
        backBtn.setOnClickListener(v -> {
            persistNotebookSync();
            finish();
        });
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
        titleInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!suppressDocWatcher) scheduleAutoSave();
            }
        });
        bar.addView(titleInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (AiSettingsStore.isAiAvailable(this)) {
            TextView aiPill = makeMenuPill("✦ AI", true);
            aiPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            aiPill.setPadding(dp(10), dp(4), dp(10), dp(4));
            aiPill.setOnClickListener(v -> {
                String txt = documentInput != null ? documentInput.getText().toString() : "";
                Bitmap diag = sketchView != null && sketchView.hasStrokes() ? sketchView.exportToBitmap() : null;
                AiSheetHelper.show(this, palette, txt, diag, result -> {
                    if (currentDocMode.equals(DOC_DRAW)) setDocMode(DOC_HYBRID);
                    appendTextToDocument(result, true);
                });
            });
            bar.addView(aiPill, gap(6));
        }

        savedStatusPill = new TextView(this);
        savedStatusPill.setText("Saved ✓");
        savedStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        savedStatusPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        savedStatusPill.setTextColor(palette.readyColor);
        savedStatusPill.setBackground(makeRounded(palette.readyBg, dp(999), 0, 0));
        savedStatusPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        bar.addView(savedStatusPill, gap(4));

        IconGlyphView fsBtn = makeIcon(IconGlyphView.Glyph.FULLSCREEN, "Full-Screen", 34);
        fsBtn.setOnClickListener(v -> setFullscreen(true));
        bar.addView(fsBtn);
        return bar;
    }

    private View buildModeAndPageBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(palette.card);
        bar.setPadding(dp(10), dp(4), dp(10), dp(8));

        // Segmented switcher: Draw | Text | Hybrid
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(makeRounded(palette.trackBg, dp(999), palette.border, dp(1)));
        seg.setPadding(dp(2), dp(2), dp(2), dp(2));

        modeDrawBtn = makeSegChip("Draw", () -> setDocMode(DOC_DRAW));
        modeTextBtn = makeSegChip("Text", () -> setDocMode(DOC_TEXT));
        modeHybridBtn = makeSegChip("Hybrid", () -> setDocMode(DOC_HYBRID));
        seg.addView(modeDrawBtn);
        seg.addView(modeTextBtn);
        seg.addView(modeHybridBtn);
        bar.addView(seg);

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // Interactive Page Bar (< Page X of Y > +)
        LinearLayout pagePill = new LinearLayout(this);
        pagePill.setOrientation(LinearLayout.HORIZONTAL);
        pagePill.setGravity(Gravity.CENTER_VERTICAL);
        pagePill.setBackground(makeRounded(palette.elevated, dp(999), palette.border, dp(1)));
        pagePill.setPadding(dp(2), dp(2), dp(4), dp(2));

        IconGlyphView prevBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Previous page", 28);
        prevBtn.setOnClickListener(v -> switchPage(currentPageIndex - 1));
        pagePill.addView(prevBtn);

        pageIndicator = new TextView(this);
        pageIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pageIndicator.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pageIndicator.setTextColor(palette.textPrimary);
        pageIndicator.setPadding(dp(6), dp(4), dp(6), dp(4));
        pageIndicator.setOnClickListener(v -> openPageGrid());
        pagePill.addView(pageIndicator);

        IconGlyphView nextBtn = makeIcon(IconGlyphView.Glyph.CHEVRON_RIGHT, "Next page", 28);
        nextBtn.setOnClickListener(v -> switchPage(currentPageIndex + 1));
        pagePill.addView(nextBtn);

        bar.addView(pagePill, gap(6));

        IconGlyphView addPageBtn = makeIcon(IconGlyphView.Glyph.PLUS, "Add page", 30);
        addPageBtn.setBackground(makeRounded(palette.elevated, dp(999), palette.border, dp(1)));
        addPageBtn.setOnClickListener(v -> addPageAfter(currentPageIndex));
        bar.addView(addPageBtn);

        return bar;
    }

    private View buildFormattingBar() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundColor(palette.elevated);
        wrap.setPadding(dp(10), dp(6), dp(10), dp(6));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView h1Btn = makeMenuPill("H1 / Body", false);
        h1Btn.setOnClickListener(v -> toggleHeadingOnCurrentLine());
        row.addView(h1Btn, gap(5));

        TextView bulletBtn = makeMenuPill("• Bullet", false);
        bulletBtn.setOnClickListener(v -> prefixCurrentLine("• "));
        row.addView(bulletBtn, gap(5));

        TextView checkBtn = makeMenuPill("☐ Check", false);
        checkBtn.setOnClickListener(v -> prefixCurrentLine("☐ "));
        row.addView(checkBtn, gap(6));

        fmtFontBtn = makeMenuPill("Editorial Serif ▾", false);
        fmtFontBtn.setOnClickListener(v -> showFontPickerDialog(docFontStyleId, chosenId -> {
            docFontStyleId = chosenId;
            applyDocumentTypography();
            scheduleAutoSave();
        }));
        row.addView(fmtFontBtn, gap(5));

        fmtBoldBtn = makeMenuPill("B", docFontBold);
        fmtBoldBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        fmtBoldBtn.setOnClickListener(v -> {
            docFontBold = !docFontBold;
            applyDocumentTypography();
            scheduleAutoSave();
        });
        row.addView(fmtBoldBtn, gap(4));

        fmtItalicBtn = makeMenuPill("I", docFontItalic);
        fmtItalicBtn.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        fmtItalicBtn.setOnClickListener(v -> {
            docFontItalic = !docFontItalic;
            applyDocumentTypography();
            scheduleAutoSave();
        });
        row.addView(fmtItalicBtn, gap(6));

        TextView copyAllBtn = makeMenuPill("Copy Text", true);
        copyAllBtn.setOnClickListener(v -> {
            String full = documentInput.getText().toString();
            if (full.isEmpty()) {
                Toast.makeText(this, "Page text is empty", Toast.LENGTH_SHORT).show();
                return;
            }
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newPlainText(notebookTitle, full));
                Toast.makeText(this, "Full page text copied", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(copyAllBtn);

        scroll.addView(row);
        wrap.addView(scroll, matchWrap());

        // Font size slider + - / + stepper (10pt to 64pt)
        LinearLayout sizeRow = new LinearLayout(this);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = matchWrap();
        srlp.topMargin = dp(4);

        TextView szTag = new TextView(this);
        szTag.setText("Size");
        szTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        szTag.setTextColor(palette.textSecondary);
        sizeRow.addView(szTag, gap(6));

        TextView minusBtn = makeMenuPill("−", false);
        minusBtn.setPadding(dp(10), dp(3), dp(10), dp(3));
        minusBtn.setOnClickListener(v -> {
            docFontSizeSp = FontRegistry.clampSizeSp(docFontSizeSp - 2f);
            applyDocumentTypography();
            scheduleAutoSave();
        });
        sizeRow.addView(minusBtn, gap(4));

        fmtSizeSeek = new SeekBar(this);
        fmtSizeSeek.setMax(Math.round(FontRegistry.MAX_SIZE_SP - FontRegistry.MIN_SIZE_SP));
        fmtSizeSeek.setProgress(Math.round(docFontSizeSp - FontRegistry.MIN_SIZE_SP));
        fmtSizeSeek.setProgressTintList(ColorStateList.valueOf(palette.activePillBg));
        fmtSizeSeek.setThumbTintList(ColorStateList.valueOf(palette.activePillBg));
        fmtSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    docFontSizeSp = FontRegistry.MIN_SIZE_SP + progress;
                    applyDocumentTypography();
                    scheduleAutoSave();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        sizeRow.addView(fmtSizeSeek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView plusBtn = makeMenuPill("+", false);
        plusBtn.setPadding(dp(10), dp(3), dp(10), dp(3));
        plusBtn.setOnClickListener(v -> {
            docFontSizeSp = FontRegistry.clampSizeSp(docFontSizeSp + 2f);
            applyDocumentTypography();
            scheduleAutoSave();
        });
        LinearLayout.LayoutParams plp = gap(6);
        plp.setMarginStart(dp(4));
        sizeRow.addView(plusBtn, plp);

        fmtSizeLabel = new TextView(this);
        fmtSizeLabel.setText(Math.round(docFontSizeSp) + "pt");
        fmtSizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        fmtSizeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        fmtSizeLabel.setTextColor(palette.textPrimary);
        fmtSizeLabel.setGravity(Gravity.END);
        sizeRow.addView(fmtSizeLabel, new LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT));

        wrap.addView(sizeRow, srlp);
        return wrap;
    }

    private interface FontPickedListener {
        void onFontPicked(String fontStyleId);
    }

    private void showFontPickerDialog(String currentId, FontPickedListener listener) {
        FontRegistry.FontStyle[] all = FontRegistry.FontStyle.values();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackgroundColor(palette.bg);
        list.setPadding(dp(14), dp(14), dp(14), dp(14));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Choose Font Style")
                .setView(list)
                .setNegativeButton("Close", null)
                .create();

        for (FontRegistry.FontStyle fs : all) {
            boolean active = fs.id.equals(currentId);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackground(makeRounded(
                    active ? palette.activePillBg : palette.card, dp(12), palette.border, dp(1)));

            TextView name = new TextView(this);
            name.setText(fs.label);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            name.setTypeface(FontRegistry.getTypeface(fs.id, false, false));
            name.setTextColor(active ? palette.activePillText : palette.textPrimary);
            row.addView(name);

            TextView preview = new TextView(this);
            preview.setText("The quick brown fox jumps · F = ma");
            preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            preview.setTypeface(FontRegistry.getTypeface(fs.id, false, false));
            preview.setTextColor(active ? palette.activePillText : palette.textSecondary);
            row.addView(preview);

            row.setOnClickListener(v -> {
                listener.onFontPicked(fs.id);
                dialog.dismiss();
            });
            LinearLayout.LayoutParams rlp = matchWrap();
            rlp.bottomMargin = dp(8);
            list.addView(row, rlp);
        }
        dialog.show();
    }

    private void attachToolbarForCurrentMode() {
        if (studioToolbar == null || dockSlot == null || stageHostRef == null) return;
        if (studioToolbar.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) studioToolbar.getParent()).removeView(studioToolbar);
        }
        if (studioToolbar.isFloatingMode()) {
            dockSlot.setVisibility(View.GONE);
            stageHostRef.addView(studioToolbar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            studioToolbar.applyParentGravityAndMargins(false);
        } else {
            dockSlot.setVisibility(View.VISIBLE);
            dockSlot.addView(studioToolbar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM));
            studioToolbar.applyParentGravityAndMargins(false);
        }
        positionPopoversForEdge(studioToolbar.getCurrentEdge());
    }

    private void applyFavoritePenPreset(BubblePrefs.FavoritePen fp) {
        if (fp == null) return;
        if (fp.isHighlighter) {
            SketchView.HighlighterEngine he = SketchView.HighlighterEngine.fromName(fp.engineName);
            prefs.setHighlighterEngineName(he.name());
            prefs.setHighlighterSizeDp(he.name(), fp.sizeDp);
            prefs.setHighlighterOpacityPercent(he.name(), fp.opacityPct);
            sketchView.setHighlighterEngine(he);
            sketchView.setHighlighterSizeDp(fp.sizeDp);
            sketchView.setHighlighterOpacityPercent(fp.opacityPct);
            sketchView.setInkColor(fp.color);
            if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
            sketchView.setTool(SketchView.Tool.HIGHLIGHTER);
        } else {
            SketchView.PenEngine pe = SketchView.PenEngine.fromName(fp.engineName);
            SketchView.LineStyle ls = SketchView.LineStyle.fromName(fp.lineStyle);
            prefs.setPenEngineName(pe.name());
            prefs.setPenSizeDp(pe.name(), fp.sizeDp);
            prefs.setPenOpacityPercent(pe.name(), fp.opacityPct);
            prefs.setLineStyleName(ls.name());
            prefs.setStraightenLines(fp.straightenLines);
            sketchView.setPenEngine(pe);
            sketchView.setPenSizeDp(fp.sizeDp);
            sketchView.setPenOpacityPercent(fp.opacityPct);
            sketchView.setLineStyle(ls);
            sketchView.setStraightenLines(fp.straightenLines);
            sketchView.setInkColor(fp.color);
            if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
            sketchView.setTool(SketchView.Tool.PEN);
        }
        refreshToolbarState();
    }

    private StudioToolbarView buildFloatingStudioPill() {
        StudioToolbarView pill = new StudioToolbarView(this, palette, prefs, new StudioToolbarView.OnActionListener() {
            @Override
            public void onPenClicked(View anchor, boolean wasActive) {
                if (wasActive) {
                    penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(),
                            sketchView.getLineStyle(), sketchView.isStraightenLines());
                    togglePopover(penStudioPopover);
                } else {
                    closePopovers();
                    if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                    sketchView.setTool(SketchView.Tool.PEN);
                    refreshToolbarState();
                }
            }

            @Override
            public void onHighlighterClicked(View anchor, boolean wasActive) {
                if (wasActive) {
                    penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
                    togglePopover(penStudioPopover);
                } else {
                    closePopovers();
                    if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                    sketchView.setTool(SketchView.Tool.HIGHLIGHTER);
                    refreshToolbarState();
                }
            }

            @Override
            public void onWriteTextClicked(View anchor) {
                if (sketchView.getTool() == SketchView.Tool.INK_TO_TEXT) {
                    togglePopover(inkToTextMenu);
                } else {
                    activateInkToTextMode();
                }
            }

            @Override
            public void onEraserClicked(View anchor, boolean wasActive) {
                if (wasActive) {
                    togglePopover(eraserMenu);
                } else {
                    closePopovers();
                    sketchView.setTool(SketchView.Tool.ERASER);
                    refreshToolbarState();
                }
            }

            @Override
            public void onLassoClicked() {
                closePopovers();
                if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                sketchView.setTool(SketchView.Tool.LASSO);
                refreshToolbarState();
            }

            @Override
            public void onColorSwatchClicked(View anchor) {
                colorStudioRecolorsSelection = false;
                togglePopover(colorStudio);
            }

            @Override
            public void onQuickColorSelected(int slot, int color) {
                sketchView.setInkColor(color);
                if (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE) {
                    penStudioPopover.updateInkColor(color);
                }
            }

            @Override
            public void onFavoriteApplied(BubblePrefs.FavoritePen fav) {
                applyFavoritePenPreset(fav);
            }

            @Override
            public void onSizeDotClicked(View anchor) {
                if (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER) {
                    penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
                } else {
                    penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(),
                            sketchView.getLineStyle(), sketchView.isStraightenLines());
                }
                togglePopover(penStudioPopover);
            }

            @Override
            public void onTextClicked() {
                closePopovers();
                if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                sketchView.setTool(SketchView.Tool.TEXT);
                refreshToolbarState();
            }

            @Override
            public void onStickerClicked() {
                if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                stickerDrawer.refresh();
                togglePopover(stickerDrawer);
            }

            @Override
            public void onHandClicked() {
                closePopovers();
                sketchView.setTool(SketchView.Tool.HAND);
                refreshToolbarState();
            }

            @Override
            public void onWristRestClicked() {
                toggleWristRest();
            }

            @Override
            public void onMoreClicked(View anchor) {
                rebuildBoardsMenuContent();
                togglePopover(boardsMenu);
            }

            @Override
            public void onUndoClicked() {
                sketchView.undo();
            }

            @Override
            public void onRedoClicked() {
                sketchView.redo();
            }

            @Override
            public void onFloatingChanged(boolean floating) {
                attachToolbarForCurrentMode();
            }

            @Override
            public void onEdgeChanged(BubblePrefs.DockEdge newEdge) {
                positionPopoversForEdge(newEdge);
            }

            @Override
            public void onCollapsedChanged(boolean collapsed) {
                if (collapsed) closePopovers();
            }
        });
        pill.setWristRestActive(prefs.isWristRestEnabled());
        pill.setOptionalVisibility(prefs.isShowLassoTool(), prefs.isShowStickerTool(), prefs.isShowWriteTextTool());
        return pill;
    }

    private void positionPopoversForEdge(BubblePrefs.DockEdge edge) {
        if (stageHostRef == null) return;
        boolean floating = studioToolbar != null && studioToolbar.isFloatingMode();
        int bottomM = floating ? ((edge == BubblePrefs.DockEdge.BOTTOM) ? dp(82) : dp(16)) : dp(12);
        int topM = (floating && edge == BubblePrefs.DockEdge.TOP) ? dp(126) : dp(12);
        int grav = (floating && edge == BubblePrefs.DockEdge.TOP)
                ? (Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                : (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        View[] pops = new View[] { penStudioPopover, penMenu, hlMenu, inkToTextMenu, eraserMenu, boardsMenu, colorStudio, ocrBar, stickerDrawer };
        for (View p : pops) {
            if (p != null && p.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) p.getLayoutParams();
                lp.gravity = grav;
                lp.topMargin = topM;
                lp.bottomMargin = bottomM;
                p.setLayoutParams(lp);
            }
        }
    }

    private void toggleWristRest() {
        boolean next = !sketchView.isWristRestEnabled();
        prefs.setWristRestEnabled(next);
        sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
        sketchView.setWristRestEnabled(next);
        if (studioToolbar != null) studioToolbar.setWristRestActive(next);
        Toast.makeText(this, next
                ? "Wrist Rest ON — drag bar to resize"
                : "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
    }

    private void setFullscreen(boolean enabled) {
        fullscreenEnabled = enabled;
        if (topBarView != null) topBarView.setVisibility(enabled ? View.GONE : View.VISIBLE);
        if (modeAndPageBarView != null) modeAndPageBarView.setVisibility(enabled ? View.GONE : View.VISIBLE);
        if (exitFullscreenPill != null) exitFullscreenPill.setVisibility(enabled ? View.VISIBLE : View.GONE);
        applySystemBarsForFullscreen(enabled);
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarsForFullscreen(boolean hide) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (hide) {
                    ctrl.hide(WindowInsets.Type.systemBars());
                } else {
                    ctrl.show(WindowInsets.Type.systemBars());
                }
            }
        } else {
            View decor = getWindow().getDecorView();
            if (hide) {
                decor.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        }
    }

    // ==================== ACTIVE INK-TO-TEXT MODE ====================

    private void activateInkToTextMode() {
        closePopovers();
        if (currentDocMode.equals(DOC_TEXT)) {
            setDocMode(DOC_HYBRID);
        }
        sketchView.setTool(SketchView.Tool.INK_TO_TEXT);
        refreshToolbarState();
        HandwritingEngine.checkPackStatus(this, (state, msg) -> {
            refreshPackStatusUi();
            if (state == HandwritingEngine.PackState.NOT_DOWNLOADED) {
                togglePopover(inkToTextMenu);
            }
        });
    }

    private LinearLayout buildInkToTextMenu() {
        LinearLayout pop = makePopoverBox();
        pop.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("Ink-to-Text (A✎) Mode");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        pop.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Write normally — pauses of 1s auto-convert straight into this page's text document.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(250), LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(4);
        hlp.bottomMargin = dp(10);
        pop.addView(hint, hlp);

        packStatusPill = makeMenuPill(HandwritingEngine.getStatusLabel(HandwritingEngine.getCachedState()), false);
        packStatusPill.setOnClickListener(v -> {
            if (HandwritingEngine.getCachedState() != HandwritingEngine.PackState.READY) {
                HandwritingEngine.downloadPack(this, prefs.isOfflineMode(), (state, msg) -> {
                    refreshPackStatusUi();
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                });
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.bottomMargin = dp(8);
        pop.addView(packStatusPill, plp);

        TextView convertPageBtn = makeMenuPill("Convert Whole Page to Text", true);
        convertPageBtn.setGravity(Gravity.CENTER);
        convertPageBtn.setOnClickListener(v -> {
            closePopovers();
            convertWholePageToText();
        });
        pop.addView(convertPageBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return pop;
    }

    private void refreshPackStatusUi() {
        if (packStatusPill == null) return;
        HandwritingEngine.PackState state = HandwritingEngine.getCachedState();
        packStatusPill.setText(HandwritingEngine.getStatusLabel(state));
        if (state == HandwritingEngine.PackState.READY) {
            packStatusPill.setTextColor(palette.readyColor);
            packStatusPill.setBackground(makeRounded(palette.readyBg, dp(999), palette.readyColor, dp(1)));
        } else if (state == HandwritingEngine.PackState.DOWNLOADING) {
            packStatusPill.setTextColor(palette.warnColor);
            packStatusPill.setBackground(makeRounded(palette.warnBg, dp(999), palette.warnColor, dp(1)));
        } else {
            packStatusPill.setTextColor(palette.activePillText);
            packStatusPill.setBackground(makeRounded(palette.activePillBg, dp(999), 0, 0));
        }
    }

    private void convertBufferedInk(Ink ink, float width, float height) {
        String pre = documentInput != null ? documentInput.getText().toString() : "";
        HandwritingEngine.recognizeWithContext(this, ink, width, height, pre, prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(NoteStudioActivity.this, statusMessage, Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            if (DOC_DRAW.equals(currentDocMode)) {
                                // Stay 100% in Draw mode: offer Place on Page / Copy / Dismiss
                                lastOcrText = recognizedText;
                                ocrTextView.setText(recognizedText);
                                if (ocrAppendBtn != null) ocrAppendBtn.setVisibility(View.GONE);
                                if (ocrReplaceBtn != null) ocrReplaceBtn.setVisibility(View.GONE);
                                if (ocrPlaceBtn != null) {
                                    ocrPlaceBtn.setVisibility(View.VISIBLE);
                                    ocrPlaceBtn.setTextColor(palette.activePillText);
                                    ocrPlaceBtn.setBackground(makeRounded(palette.activePillBg, dp(999), 0, 0));
                                }
                                ocrBar.setVisibility(View.VISIBLE);
                            } else {
                                appendTextToDocument(recognizedText, false);
                                if (sketchView != null) {
                                    sketchView.clearInkBuffer();
                                }
                                scheduleAutoSave();
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(NoteStudioActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private void convertWholePageToText() {
        List<HandwritingEngine.LineChunk> chunks = sketchView.buildLineGroupedInkChunks();
        if (chunks.isEmpty()) {
            Toast.makeText(this, "Write something with a pen first", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Converting " + chunks.size() + " line(s)…", Toast.LENGTH_SHORT).show();
        String pre = documentInput != null ? documentInput.getText().toString() : "";
        HandwritingEngine.recognizeLines(this, chunks, pre, prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(NoteStudioActivity.this, statusMessage, Toast.LENGTH_LONG).show();
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            lastOcrText = recognizedText;
                            ocrTextView.setText(recognizedText);
                            if (ocrAppendBtn != null) ocrAppendBtn.setVisibility(View.VISIBLE);
                            if (ocrReplaceBtn != null) ocrReplaceBtn.setVisibility(View.VISIBLE);
                            ocrBar.setVisibility(View.VISIBLE);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(NoteStudioActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private void appendTextToDocument(String text, boolean newParagraph) {
        if (text == null || text.trim().isEmpty() || documentInput == null) return;
        Editable ed = documentInput.getText();
        int cursor = Math.max(0, documentInput.getSelectionStart());
        String existing = ed.toString();
        String insert;
        if (existing.isEmpty()) {
            insert = text.trim();
        } else if (newParagraph) {
            insert = (cursor > 0 && existing.charAt(cursor - 1) == '\n')
                    ? text.trim() + "\n"
                    : "\n" + text.trim();
        } else {
            char before = cursor > 0 ? existing.charAt(cursor - 1) : '\n';
            String prefix = (before == ' ' || before == '\n') ? "" : " ";
            insert = prefix + text.trim();
        }
        suppressDocWatcher = true;
        ed.insert(Math.min(cursor, ed.length()), insert);
        suppressDocWatcher = false;
        scheduleAutoSave();
    }

    // ==================== FULL-PAGE DOCUMENT MODE & FORMATTING ====================

    private void setDocMode(String mode) {
        currentDocMode = mode;
        applyDocModeLayout();
        scheduleAutoSave();
    }

    private void applyDocModeLayout() {
        boolean showCanvas = !DOC_TEXT.equals(currentDocMode);
        boolean showText = !DOC_DRAW.equals(currentDocMode);

        canvasStage.setVisibility(showCanvas ? View.VISIBLE : View.GONE);
        textPageScroll.setVisibility(showText ? View.VISIBLE : View.GONE);
        formattingBar.setVisibility(showText ? View.VISIBLE : View.GONE);

        if (DOC_HYBRID.equals(currentDocMode)) {
            ((LinearLayout.LayoutParams) canvasStage.getLayoutParams()).weight = 0.50f;
            ((LinearLayout.LayoutParams) textPageScroll.getLayoutParams()).weight = 0.50f;
        } else {
            ((LinearLayout.LayoutParams) canvasStage.getLayoutParams()).weight = 1f;
            ((LinearLayout.LayoutParams) textPageScroll.getLayoutParams()).weight = 1f;
        }
        workspaceSplit.requestLayout();

        styleSegChip(modeDrawBtn, DOC_DRAW.equals(currentDocMode));
        styleSegChip(modeTextBtn, DOC_TEXT.equals(currentDocMode));
        styleSegChip(modeHybridBtn, DOC_HYBRID.equals(currentDocMode));
        applyDocumentThemeAndColors();
        applyDocumentTypography();
    }

    private void applyDocumentThemeAndColors() {
        BubblePrefs.BoardMode bm = sketchView.getBoardMode();
        if (bm == BubblePrefs.BoardMode.LIVE) bm = BubblePrefs.BoardMode.WARM_PAPER;
        int bg = bm.bgColor;
        int fg = bm.isLight ? ThemePalette.ESPRESSO : ThemePalette.CREAM;
        int hint = bm.isLight ? ThemePalette.KHAKI : 0xB3E4C7AB;
        textPageScroll.setBackgroundColor(bg);
        documentInput.setTextColor(fg);
        documentInput.setHintTextColor(hint);
    }

    private void applyDocumentTypography() {
        documentInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, FontRegistry.clampSizeSp(docFontSizeSp));
        documentInput.setTypeface(FontRegistry.getTypeface(docFontStyleId, docFontBold, docFontItalic));
        if (fmtSizeLabel != null) fmtSizeLabel.setText(Math.round(docFontSizeSp) + "pt");
        if (fmtSizeSeek != null) {
            int p = Math.max(0, Math.min(fmtSizeSeek.getMax(), Math.round(docFontSizeSp - FontRegistry.MIN_SIZE_SP)));
            if (fmtSizeSeek.getProgress() != p) fmtSizeSeek.setProgress(p);
        }
        if (fmtFontBtn != null) {
            FontRegistry.FontStyle fs = FontRegistry.fromId(docFontStyleId);
            fmtFontBtn.setText(fs.label + " ▾");
            fmtFontBtn.setTypeface(FontRegistry.getTypeface(fs.id, false, false));
        }
        if (fmtBoldBtn != null) {
            fmtBoldBtn.setTextColor(docFontBold ? palette.activePillText : palette.textPrimary);
            fmtBoldBtn.setBackground(makeRounded(
                    docFontBold ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (fmtItalicBtn != null) {
            fmtItalicBtn.setTextColor(docFontItalic ? palette.activePillText : palette.textPrimary);
            fmtItalicBtn.setBackground(makeRounded(
                    docFontItalic ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
    }

    private void prefixCurrentLine(String prefix) {
        Editable ed = documentInput.getText();
        int cursor = Math.max(0, documentInput.getSelectionStart());
        String s = ed.toString();
        int lineStart = cursor > 0 ? s.lastIndexOf('\n', cursor - 1) + 1 : 0;
        ed.insert(lineStart, prefix);
        documentInput.setSelection(Math.min(ed.length(), cursor + prefix.length()));
    }

    private void toggleHeadingOnCurrentLine() {
        Editable ed = documentInput.getText();
        int cursor = Math.max(0, documentInput.getSelectionStart());
        String s = ed.toString();
        int lineStart = cursor > 0 ? s.lastIndexOf('\n', cursor - 1) + 1 : 0;
        if (s.startsWith("# ", lineStart)) {
            ed.delete(lineStart, lineStart + 2);
        } else {
            ed.insert(lineStart, "# ");
        }
    }

    // ==================== PAGE SORTER & MANAGEMENT ====================

    private FrameLayout buildPageGridOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xD81E160D);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> overlay.setVisibility(View.GONE));

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(makeRounded(palette.bg, dp(22), palette.border, dp(1)));
        sheet.setPadding(dp(16), dp(16), dp(16), dp(16));
        sheet.setClickable(true);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Pages");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        title.setTextColor(palette.textPrimary);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        IconGlyphView close = makeIcon(IconGlyphView.Glyph.HIDE, "Close page grid", 34);
        close.setOnClickListener(v -> overlay.setVisibility(View.GONE));
        head.addView(close);
        sheet.addView(head);

        // Quick management actions
        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(10), 0, dp(12));

        TextView addAfter = makeMenuPill("+ Add After", true);
        addAfter.setOnClickListener(v -> { addPageAfter(currentPageIndex); refreshPageGrid(); });
        actions.addView(addAfter, gap(6));

        TextView dupBtn = makeMenuPill("Duplicate", false);
        dupBtn.setOnClickListener(v -> { duplicateCurrentPage(); refreshPageGrid(); });
        actions.addView(dupBtn, gap(6));

        TextView moveL = makeMenuPill("← Move", false);
        moveL.setOnClickListener(v -> { moveCurrentPage(-1); refreshPageGrid(); });
        actions.addView(moveL, gap(6));

        TextView moveR = makeMenuPill("Move →", false);
        moveR.setOnClickListener(v -> { moveCurrentPage(1); refreshPageGrid(); });
        actions.addView(moveR, gap(6));

        TextView delBtn = makeMenuPill("Delete", false);
        delBtn.setTextColor(palette.dangerText);
        delBtn.setBackground(makeRounded(palette.dangerBg, dp(999), 0, 0));
        delBtn.setOnClickListener(v -> confirmDeleteCurrentPage());
        actions.addView(delBtn);

        actScroll.addView(actions);
        sheet.addView(actScroll);

        ScrollView gridScroll = new ScrollView(this);
        pageGridContainer = new LinearLayout(this);
        pageGridContainer.setOrientation(LinearLayout.VERTICAL);
        gridScroll.addView(pageGridContainer);
        sheet.addView(gridScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(360)));

        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        slp.setMargins(dp(18), dp(24), dp(18), dp(24));
        overlay.addView(sheet, slp);
        return overlay;
    }

    private void openPageGrid() {
        captureCurrentPageToMemory();
        refreshPageGrid();
        pageGridOverlay.setVisibility(View.VISIBLE);
    }

    private void refreshPageGrid() {
        pageGridContainer.removeAllViews();
        int cols = getResources().getConfiguration().screenWidthDp >= 600 ? 3 : 2;
        SketchView scratch = new SketchView(this);

        for (int i = 0; i < pages.size(); i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = matchWrap();
            rlp.bottomMargin = dp(10);

            for (int c = 0; c < cols; c++) {
                final int idx = i + c;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c < cols - 1) clp.setMarginEnd(dp(10));

                if (idx >= pages.size()) {
                    row.addView(new View(this), clp);
                    continue;
                }

                JSONObject pageObj = pages.get(idx);
                boolean active = (idx == currentPageIndex);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(8), dp(8), dp(8), dp(8));
                card.setBackground(makeRounded(
                        palette.card, dp(14),
                        active ? palette.activePillBg : palette.border,
                        active ? dp(2) : dp(1)));
                card.setOnClickListener(v -> {
                    switchPage(idx);
                    pageGridOverlay.setVisibility(View.GONE);
                });

                FrameLayout thumbWrap = new FrameLayout(this);
                LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(100));
                twLp.bottomMargin = dp(6);

                scratch.loadFromJson(pageObj);
                Bitmap mini = scratch.exportThumbnailBitmap(220, 150);
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setImageBitmap(mini);
                thumbWrap.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                String txt = pageObj.optString("pageText", "").trim();
                if (!txt.isEmpty()) {
                    TextView snippet = new TextView(this);
                    snippet.setText(txt);
                    snippet.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
                    snippet.setMaxLines(4);
                    BubblePrefs.BoardMode bm = BubblePrefs.BoardMode.fromName(pageObj.optString("boardMode"));
                    snippet.setTextColor(bm.isLight ? ThemePalette.ESPRESSO : ThemePalette.CREAM);
                    snippet.setPadding(dp(6), dp(6), dp(6), dp(6));
                    thumbWrap.addView(snippet);
                }
                card.addView(thumbWrap, twLp);

                TextView label = new TextView(this);
                label.setText("Page " + (idx + 1) + (active ? " •" : ""));
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                label.setTypeface(Typeface.SERIF, active ? Typeface.BOLD : Typeface.NORMAL);
                label.setTextColor(palette.textPrimary);
                label.setGravity(Gravity.CENTER);
                card.addView(label);
                row.addView(card, clp);
            }
            pageGridContainer.addView(row, rlp);
        }
    }

    private void switchPage(int targetIndex) {
        if (targetIndex < 0 || targetIndex >= pages.size() || targetIndex == currentPageIndex) return;
        if (sketchView != null) sketchView.cancelPendingInkFlush();
        captureCurrentPageToMemory();
        currentPageIndex = targetIndex;
        applyCurrentPageToViews();
        scheduleAutoSave();
    }

    private void addPageAfter(int afterIndex) {
        captureCurrentPageToMemory();
        BubblePrefs.BoardMode mode = sketchView.getBoardMode();
        if (mode == BubblePrefs.BoardMode.LIVE) mode = BubblePrefs.BoardMode.WARM_PAPER;
        JSONObject blank = makeBlankPageJson(mode, sketchView.getBoardPattern(), currentDocMode);
        int insertAt = Math.max(0, Math.min(pages.size(), afterIndex + 1));
        pages.add(insertAt, blank);
        currentPageIndex = insertAt;
        applyCurrentPageToViews();
        scheduleAutoSave();
        Toast.makeText(this, "Added Page " + (insertAt + 1), Toast.LENGTH_SHORT).show();
    }

    private void duplicateCurrentPage() {
        captureCurrentPageToMemory();
        try {
            JSONObject copy = new JSONObject(pages.get(currentPageIndex).toString());
            pages.add(currentPageIndex + 1, copy);
            currentPageIndex++;
            applyCurrentPageToViews();
            scheduleAutoSave();
            Toast.makeText(this, "Page duplicated", Toast.LENGTH_SHORT).show();
        } catch (JSONException ignored) {
        }
    }

    private void moveCurrentPage(int delta) {
        int target = currentPageIndex + delta;
        if (target < 0 || target >= pages.size()) return;
        captureCurrentPageToMemory();
        Collections.swap(pages, currentPageIndex, target);
        currentPageIndex = target;
        applyCurrentPageToViews();
        scheduleAutoSave();
    }

    private void confirmDeleteCurrentPage() {
        if (pages.size() <= 1) {
            Toast.makeText(this, "A notebook needs at least 1 page", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Delete Page " + (currentPageIndex + 1) + "?")
                .setMessage("This page's drawings and text will be removed permanently.")
                .setPositiveButton("Delete", (d, w) -> {
                    pages.remove(currentPageIndex);
                    if (currentPageIndex >= pages.size()) currentPageIndex = pages.size() - 1;
                    applyCurrentPageToViews();
                    persistNotebookAsync();
                    if (pageGridOverlay.getVisibility() == View.VISIBLE) {
                        refreshPageGrid();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void captureCurrentPageToMemory() {
        if (currentPageIndex < 0 || currentPageIndex >= pages.size()) return;
        JSONObject p = sketchView.toJson();
        try {
            p.put("pageText", documentInput != null ? documentInput.getText().toString() : "");
            p.put("docMode", currentDocMode);
            p.put("docFontSizeSp", docFontSizeSp);
            p.put("docFontStyleId", docFontStyleId);
            p.put("docFontBold", docFontBold);
            p.put("docFontItalic", docFontItalic);
        } catch (JSONException ignored) {
        }
        pages.set(currentPageIndex, p);
    }

    private void applyCurrentPageToViews() {
        if (currentPageIndex < 0 || currentPageIndex >= pages.size()) return;
        JSONObject p = pages.get(currentPageIndex);
        sketchView.loadFromJson(p);
        suppressDocWatcher = true;
        documentInput.setText(p.optString("pageText", ""));
        currentDocMode = p.optString("docMode", DOC_DRAW);
        if (p.has("docFontSizeSp")) {
            docFontSizeSp = FontRegistry.clampSizeSp((float) p.optDouble("docFontSizeSp", FontRegistry.DEFAULT_SIZE_SP));
        } else {
            int legacyIdx = Math.max(0, Math.min(DOC_SIZES_SP.length - 1, p.optInt("textSizeIdx", 1)));
            docFontSizeSp = DOC_SIZES_SP[legacyIdx];
        }
        if (p.has("docFontStyleId")) {
            docFontStyleId = p.optString("docFontStyleId", FontRegistry.FontStyle.EDITORIAL_SERIF.id);
        } else {
            boolean legacySerif = p.optBoolean("textSerif", true);
            docFontStyleId = legacySerif
                    ? FontRegistry.FontStyle.EDITORIAL_SERIF.id
                    : FontRegistry.FontStyle.CLEAN_SANS.id;
        }
        docFontBold = p.optBoolean("docFontBold", false);
        docFontItalic = p.optBoolean("docFontItalic", false);
        suppressDocWatcher = false;

        applyDocModeLayout();
        pageIndicator.setText("Page " + (currentPageIndex + 1) + " of " + pages.size());
    }

    private void scheduleAutoSave() {
        if (savedStatusPill != null) {
            savedStatusPill.setText("Saving…");
            savedStatusPill.setTextColor(palette.warnColor);
            savedStatusPill.setBackground(makeRounded(palette.warnBg, dp(999), 0, 0));
        }
        handler.removeCallbacks(autoSaveRunnable);
        handler.postDelayed(autoSaveRunnable, 350);
    }

    private void persistNotebookAsync() {
        captureCurrentPageToMemory();
        final String title = safeTitle();
        final JSONArray snapshot = buildPagesSnapshot();
        final Bitmap thumb = sketchView.exportThumbnailBitmap(360, 260);
        ioExecutor.execute(() -> {
            try {
                LibraryStore.saveNotebook(getApplicationContext(), notebookId, title, snapshot, thumb);
            } finally {
                if (thumb != null && !thumb.isRecycled()) thumb.recycle();
            }
            handler.post(() -> {
                if (savedStatusPill != null) {
                    savedStatusPill.setText("Saved ✓");
                    savedStatusPill.setTextColor(palette.readyColor);
                    savedStatusPill.setBackground(makeRounded(palette.readyBg, dp(999), 0, 0));
                }
            });
        });
    }

    private void persistNotebookSync() {
        captureCurrentPageToMemory();
        String title = safeTitle();
        JSONArray snapshot = buildPagesSnapshot();
        Bitmap thumb = sketchView.exportThumbnailBitmap(360, 260);
        try {
            LibraryStore.saveNotebook(this, notebookId, title, snapshot, thumb);
        } finally {
            if (thumb != null && !thumb.isRecycled()) thumb.recycle();
        }
    }

    private String safeTitle() {
        String title = titleInput != null ? titleInput.getText().toString().trim() : notebookTitle;
        if (title.isEmpty()) title = "Untitled Note";
        notebookTitle = title;
        return title;
    }

    private JSONArray buildPagesSnapshot() {
        JSONArray arr = new JSONArray();
        for (JSONObject p : pages) {
            arr.put(p);
        }
        return arr;
    }

    // ==================== MENUS & HELPERS ====================

    private LinearLayout buildPenEngineMenu() {
        LinearLayout pop = makePopoverBox();
        pop.setOrientation(LinearLayout.VERTICAL);
        penEngineRows.clear();
        penEngineSwatches.clear();
        penEngineLabels.clear();

        SketchView.PenEngine[] engines = SketchView.PenEngine.values();
        for (int r = 0; r < engines.length; r += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2 && (r + c) < engines.length; c++) {
                final SketchView.PenEngine engine = engines[r + c];
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(8), dp(7), dp(10), dp(7));

                PenSwatchView sw = new PenSwatchView(this, engine, palette.textPrimary);
                card.addView(sw, new LinearLayout.LayoutParams(dp(46), dp(22)));

                TextView lbl = new TextView(this);
                lbl.setText(engine.label);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                lbl.setSingleLine(true);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                llp.setMarginStart(dp(6));
                card.addView(lbl, llp);

                card.setOnClickListener(v -> {
                    sketchView.setPenEngine(engine);
                    prefs.setPenEngineName(engine.name());
                    sketchView.setTool(SketchView.Tool.PEN);
                    refreshPenEngineMenuUi();
                    closePopovers();
                    refreshToolbarState();
                });

                penEngineRows.put(engine, card);
                penEngineSwatches.put(engine, sw);
                penEngineLabels.put(engine, lbl);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(128), LinearLayout.LayoutParams.WRAP_CONTENT);
                if (c == 0) clp.setMarginEnd(dp(6));
                row.addView(card, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (r + 2 < engines.length) rlp.bottomMargin = dp(6);
            pop.addView(row, rlp);
        }
        refreshPenEngineMenuUi();
        return pop;
    }

    private void refreshPenEngineMenuUi() {
        if (sketchView == null) return;
        SketchView.PenEngine activePen = sketchView.getPenEngine();
        for (java.util.Map.Entry<SketchView.PenEngine, LinearLayout> e : penEngineRows.entrySet()) {
            SketchView.PenEngine eng = e.getKey();
            boolean active = (eng == activePen);
            e.getValue().setBackground(makeRounded(
                    active ? palette.activePillBg : palette.elevated, dp(12), palette.border, active ? 0 : dp(1)));
            TextView tv = penEngineLabels.get(eng);
            if (tv != null) {
                tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
                tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            }
            PenSwatchView sw = penEngineSwatches.get(eng);
            if (sw != null) sw.setStrokeColor(active ? palette.activePillText : palette.textPrimary);
        }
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
            });
            pop.addView(tv, menuItemLp());
        }
        return pop;
    }

    private LinearLayout buildBoardsMenu() {
        LinearLayout pop = makePopoverBox();
        pop.setOrientation(LinearLayout.VERTICAL);
        return pop;
    }

    private void rebuildBoardsMenuContent() {
        boardsMenu.removeAllViews();
        HorizontalScrollView bScroll = new HorizontalScrollView(this);
        bScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout boardRow = new LinearLayout(this);
        boardRow.setOrientation(LinearLayout.HORIZONTAL);
        for (BubblePrefs.BoardMode mode : BubblePrefs.BoardMode.values()) {
            if (mode == BubblePrefs.BoardMode.LIVE) continue;
            TextView tv = makeMenuPill(mode.label, mode == sketchView.getBoardMode());
            tv.setOnClickListener(v -> {
                sketchView.setBoardMode(mode);
                applyDocumentThemeAndColors();
                scheduleAutoSave();
                closePopovers();
            });
            boardRow.addView(tv, menuItemLp());
        }
        bScroll.addView(boardRow);
        boardsMenu.addView(bScroll);

        HorizontalScrollView pScroll = new HorizontalScrollView(this);
        pScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout patRow = new LinearLayout(this);
        patRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(8);
        for (BubblePrefs.BoardPattern pat : BubblePrefs.BoardPattern.values()) {
            TextView tv = makeMenuPill(pat.label, pat == sketchView.getBoardPattern());
            tv.setOnClickListener(v -> {
                sketchView.setBoardPattern(pat);
                scheduleAutoSave();
                closePopovers();
            });
            patRow.addView(tv, menuItemLp());
        }
        TextView wr = makeMenuPill(sketchView.isWristRestEnabled() ? "Wrist Rest: On" : "Wrist Rest: Off",
                sketchView.isWristRestEnabled());
        wr.setOnClickListener(v -> {
            toggleWristRest();
            closePopovers();
        });
        patRow.addView(wr, menuItemLp());
        pScroll.addView(patRow);
        boardsMenu.addView(pScroll, prLp);

        // Page Guides row (Off / A4 / Letter)
        LinearLayout guideRow = new LinearLayout(this);
        guideRow.setOrientation(LinearLayout.HORIZONTAL);
        guideRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = dp(8);
        TextView gLbl = new TextView(this);
        gLbl.setText("Page Guides: ");
        gLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        gLbl.setTextColor(palette.textSecondary);
        guideRow.addView(gLbl);
        for (BubblePrefs.PageGuideMode gm : BubblePrefs.PageGuideMode.values()) {
            TextView pill = makeMenuPill(gm.label, gm == sketchView.getPageGuideMode());
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            pill.setPadding(dp(10), dp(5), dp(10), dp(5));
            pill.setOnClickListener(v -> {
                prefs.setPageGuideMode(gm);
                sketchView.setPageGuideMode(gm);
                closePopovers();
            });
            guideRow.addView(pill, menuItemLp());
        }
        boardsMenu.addView(guideRow, gLp);

        // Quick actions row (Full-Screen, Save PNG, Export PDF, Share PNG)
        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(8);

        TextView floatPill = makeMenuPill(
                studioToolbar != null && studioToolbar.isFloatingMode() ? "Dock Toolbar" : "Float Toolbar",
                studioToolbar != null && studioToolbar.isFloatingMode());
        floatPill.setOnClickListener(v -> {
            closePopovers();
            if (studioToolbar != null) {
                studioToolbar.setFloatingMode(!studioToolbar.isFloatingMode());
            }
        });
        actRow.addView(floatPill, menuItemLp());

        TextView fsPill = makeMenuPill(fullscreenEnabled ? "Exit Full-Screen" : "Full-Screen", fullscreenEnabled);
        fsPill.setOnClickListener(v -> {
            closePopovers();
            setFullscreen(!fullscreenEnabled);
        });
        actRow.addView(fsPill, menuItemLp());

        TextView savePill = makeMenuPill("Save PNG", false);
        savePill.setOnClickListener(v -> {
            closePopovers();
            exportPage(ScreenCaptureService.ExportAction.SAVE);
        });
        actRow.addView(savePill, menuItemLp());

        TextView pdfPill = makeMenuPill("Export PDF", false);
        pdfPill.setOnClickListener(v -> {
            closePopovers();
            exportPrintReadyPdf();
        });
        actRow.addView(pdfPill, menuItemLp());

        TextView sharePill = makeMenuPill("Share PNG", false);
        sharePill.setOnClickListener(v -> {
            closePopovers();
            exportPage(ScreenCaptureService.ExportAction.SHARE);
        });
        actRow.addView(sharePill);

        actScroll.addView(actRow);
        boardsMenu.addView(actScroll, aLp);
    }

    private LinearLayout buildOcrResultBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        bar.setElevation(dp(14));
        bar.setPadding(dp(14), dp(12), dp(14), dp(12));

        ocrTextView = new TextView(this);
        ocrTextView.setTextColor(palette.textPrimary);
        ocrTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        ocrTextView.setTypeface(Typeface.SERIF);
        ocrTextView.setMaxLines(6);
        bar.addView(ocrTextView);

        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);

        ocrPlaceBtn = makeMenuPill("Place on Page", true);
        ocrPlaceBtn.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty()) {
                if (currentDocMode.equals(DOC_TEXT)) setDocMode(DOC_HYBRID);
                sketchView.placeTextAtLastInkBounds(lastOcrText);
                sketchView.clearInkBuffer();
                scheduleAutoSave();
            }
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(ocrPlaceBtn, menuItemLp());

        TextView copy = makeMenuPill("Copy", false);
        copy.setOnClickListener(v -> {
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newPlainText("Recognized Text", lastOcrText));
                Toast.makeText(this, "Text copied", Toast.LENGTH_SHORT).show();
            }
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(copy, menuItemLp());

        TextView dismiss = makeMenuPill("Dismiss", false);
        dismiss.setOnClickListener(v -> {
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(dismiss, menuItemLp());

        ocrAppendBtn = makeMenuPill("Append to Text", false);
        ocrAppendBtn.setOnClickListener(v -> {
            appendTextToDocument(lastOcrText, true);
            if (currentDocMode.equals(DOC_DRAW)) setDocMode(DOC_HYBRID);
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(ocrAppendBtn, menuItemLp());

        ocrReplaceBtn = makeMenuPill("Replace Strokes", false);
        ocrReplaceBtn.setOnClickListener(v -> {
            appendTextToDocument(lastOcrText, true);
            sketchView.removeAllPenStrokes();
            if (currentDocMode.equals(DOC_DRAW)) setDocMode(DOC_HYBRID);
            ocrBar.setVisibility(View.GONE);
        });
        row.addView(ocrReplaceBtn);

        actScroll.addView(row);
        bar.addView(actScroll, rlp);
        return bar;
    }

    private LinearLayout buildTextPromptBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeRounded(palette.card, dp(20), palette.border, dp(1)));
        bar.setElevation(dp(30));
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

        // Font style & B / I row
        LinearLayout styleRow = new LinearLayout(this);
        styleRow.setOrientation(LinearLayout.HORIZONTAL);
        styleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(8);

        blockFontStyleBtn = makeMenuPill("Neat Print ▾", false);
        blockFontStyleBtn.setOnClickListener(v -> showFontPickerDialog(pendingBlockFontId, chosenId -> {
            pendingBlockFontId = chosenId;
            refreshBlockFontUi();
        }));
        styleRow.addView(blockFontStyleBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        blockBoldBtn = makeMenuPill("B", pendingBlockBold);
        blockBoldBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        blockBoldBtn.setOnClickListener(v -> {
            pendingBlockBold = !pendingBlockBold;
            refreshBlockFontUi();
        });
        LinearLayout.LayoutParams bLp = gap(4);
        bLp.setMarginStart(dp(6));
        styleRow.addView(blockBoldBtn, bLp);

        blockItalicBtn = makeMenuPill("I", pendingBlockItalic);
        blockItalicBtn.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        blockItalicBtn.setOnClickListener(v -> {
            pendingBlockItalic = !pendingBlockItalic;
            refreshBlockFontUi();
        });
        styleRow.addView(blockItalicBtn);
        bar.addView(styleRow, srLp);

        // Font size slider + - / + stepper (10pt to 64pt)
        LinearLayout sizeRow = new LinearLayout(this);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        szLp.topMargin = dp(8);

        TextView minus = makeMenuPill("−", false);
        minus.setPadding(dp(10), dp(4), dp(10), dp(4));
        minus.setOnClickListener(v -> {
            pendingBlockSizeSp = FontRegistry.clampSizeSp(pendingBlockSizeSp - 2f);
            refreshBlockFontUi();
        });
        sizeRow.addView(minus, gap(4));

        blockFontSizeSeek = new SeekBar(this);
        blockFontSizeSeek.setMax(Math.round(FontRegistry.MAX_SIZE_SP - FontRegistry.MIN_SIZE_SP));
        blockFontSizeSeek.setProgress(Math.round(pendingBlockSizeSp - FontRegistry.MIN_SIZE_SP));
        blockFontSizeSeek.setProgressTintList(ColorStateList.valueOf(palette.activePillBg));
        blockFontSizeSeek.setThumbTintList(ColorStateList.valueOf(palette.activePillBg));
        blockFontSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    pendingBlockSizeSp = FontRegistry.MIN_SIZE_SP + progress;
                    refreshBlockFontUi();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        sizeRow.addView(blockFontSizeSeek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView plus = makeMenuPill("+", false);
        plus.setPadding(dp(10), dp(4), dp(10), dp(4));
        plus.setOnClickListener(v -> {
            pendingBlockSizeSp = FontRegistry.clampSizeSp(pendingBlockSizeSp + 2f);
            refreshBlockFontUi();
        });
        LinearLayout.LayoutParams pLp = gap(6);
        pLp.setMarginStart(dp(4));
        sizeRow.addView(plus, pLp);

        blockFontSizeLabel = new TextView(this);
        blockFontSizeLabel.setText(Math.round(pendingBlockSizeSp) + "pt");
        blockFontSizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        blockFontSizeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        blockFontSizeLabel.setTextColor(palette.textPrimary);
        blockFontSizeLabel.setGravity(Gravity.END);
        sizeRow.addView(blockFontSizeLabel, new LinearLayout.LayoutParams(dp(38), LinearLayout.LayoutParams.WRAP_CONTENT));
        bar.addView(sizeRow, szLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(10);

        TextView cancel = makeMenuPill("Cancel", false);
        cancel.setOnClickListener(v -> hideTextPrompt());
        actions.addView(cancel, menuItemLp());

        textPromptActionBtn = makeMenuPill("Add", true);
        textPromptActionBtn.setOnClickListener(v -> {
            prefs.setDefaultFontSizeSp(pendingBlockSizeSp);
            prefs.setDefaultFontStyleId(pendingBlockFontId);
            prefs.setDefaultFontBold(pendingBlockBold);
            prefs.setDefaultFontItalic(pendingBlockItalic);
            sketchView.setDefaultTextStyle(pendingBlockSizeSp, pendingBlockFontId, pendingBlockBold, pendingBlockItalic);
            String txt = textPromptInput.getText().toString();
            if (textPromptEditMode) {
                sketchView.editSelectedText(txt);
                sketchView.applySelectedTextStyle(pendingBlockSizeSp, pendingBlockFontId, pendingBlockBold, pendingBlockItalic);
            } else if (!txt.trim().isEmpty()) {
                sketchView.addTextLabel(txt, pendingTextX, pendingTextY);
            }
            hideTextPrompt();
        });
        actions.addView(textPromptActionBtn, menuItemLp());
        bar.addView(actions, alp);
        refreshBlockFontUi();
        return bar;
    }

    private void refreshBlockFontUi() {
        if (blockFontSizeLabel != null) blockFontSizeLabel.setText(Math.round(pendingBlockSizeSp) + "pt");
        if (blockFontSizeSeek != null) {
            int p = Math.max(0, Math.min(blockFontSizeSeek.getMax(), Math.round(pendingBlockSizeSp - FontRegistry.MIN_SIZE_SP)));
            if (blockFontSizeSeek.getProgress() != p) blockFontSizeSeek.setProgress(p);
        }
        if (blockFontStyleBtn != null) {
            FontRegistry.FontStyle fs = FontRegistry.fromId(pendingBlockFontId);
            blockFontStyleBtn.setText(fs.label + " ▾");
            blockFontStyleBtn.setTypeface(FontRegistry.getTypeface(fs.id, false, false));
        }
        if (blockBoldBtn != null) {
            blockBoldBtn.setTextColor(pendingBlockBold ? palette.activePillText : palette.textPrimary);
            blockBoldBtn.setBackground(makeRounded(
                    pendingBlockBold ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (blockItalicBtn != null) {
            blockItalicBtn.setTextColor(pendingBlockItalic ? palette.activePillText : palette.textPrimary);
            blockItalicBtn.setBackground(makeRounded(
                    pendingBlockItalic ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (textPromptInput != null) {
            textPromptInput.setTypeface(FontRegistry.getTypeface(pendingBlockFontId, pendingBlockBold, pendingBlockItalic));
        }
    }

    private void showTextPrompt(float wx, float wy) {
        closePopovers();
        textPromptEditMode = false;
        pendingTextX = wx;
        pendingTextY = wy;
        pendingBlockSizeSp = prefs.getDefaultFontSizeSp();
        pendingBlockFontId = prefs.getDefaultFontStyleId();
        pendingBlockBold = prefs.isDefaultFontBold();
        pendingBlockItalic = prefs.isDefaultFontItalic();
        refreshBlockFontUi();
        textPromptInput.setText("");
        if (textPromptActionBtn != null) textPromptActionBtn.setText("Add");
        textPromptBar.setVisibility(View.VISIBLE);
        textPromptInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(textPromptInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void showEditTextPrompt(String currentText) {
        closePopovers();
        textPromptEditMode = true;
        if (sketchView != null) {
            pendingBlockSizeSp = sketchView.getSelectedTextSizeSp();
            pendingBlockFontId = sketchView.getSelectedTextFontId();
            pendingBlockBold = sketchView.isSelectedTextBold();
            pendingBlockItalic = sketchView.isSelectedTextItalic();
        }
        refreshBlockFontUi();
        textPromptInput.setText(currentText != null ? currentText : "");
        textPromptInput.setSelection(textPromptInput.getText().length());
        if (textPromptActionBtn != null) textPromptActionBtn.setText("Save");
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

    private void exportPage(ScreenCaptureService.ExportAction action) {
        Bitmap bmp = sketchView.exportToBitmap();
        try {
            ScreenCaptureService.dispatchBitmap(this, bmp, action, "Page PNG copied", "Saved to Pictures/FloatSketch");
        } finally {
            bmp.recycle();
        }
    }

    private void exportPrintReadyPdf() {
        final BubblePrefs.PageGuideMode gm = prefs.getPageGuideMode();
        final String safeName = safeTitle().replaceAll("[^a-zA-Z0-9._\\- ]+", "_").trim() + ".pdf";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOCUMENTS + File.separator + "FloatSketch");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);

            Uri outUri = resolver.insert(MediaStore.Files.getContentUri("external"), values);
            if (outUri == null) {
                Toast.makeText(this, "Could not create PDF file", Toast.LENGTH_SHORT).show();
                return;
            }
            boolean ok = false;
            try (OutputStream out = resolver.openOutputStream(outUri)) {
                if (out != null) ok = sketchView.exportPaginatedPdf(out, gm);
            } catch (IOException ignored) {
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(outUri, values, null, null);
            Toast.makeText(this, ok ? "Saved " + safeName + " to Documents/FloatSketch" : "PDF export failed",
                    Toast.LENGTH_LONG).show();
        } else {
            File dir = ScreenCaptureService.prepareCleanSketchDir(this);
            if (dir == null) return;
            File outFile = new File(dir, safeName);
            boolean ok = false;
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                ok = sketchView.exportPaginatedPdf(fos, gm);
            } catch (IOException ignored) {
            }
            if (ok) {
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", outFile);
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("application/pdf");
                share.putExtra(Intent.EXTRA_STREAM, uri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share, "Share PDF"));
            } else {
                Toast.makeText(this, "PDF export failed", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private LinearLayout buildEraserMenu() {
        LinearLayout pop = makePopoverBox();
        pop.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Eraser");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        eraserSizeLabel = new TextView(this);
        eraserSizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        eraserSizeLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        eraserSizeLabel.setTextColor(palette.textSecondary);
        headerRow.addView(eraserSizeLabel);
        pop.addView(headerRow, new LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT));

        eraserSizeSeek = new SeekBar(this);
        eraserSizeSeek.setMax(BubblePrefs.MAX_ERASER_DP - BubblePrefs.MIN_ERASER_DP);
        eraserSizeSeek.setProgress(prefs.getEraserSizeDp() - BubblePrefs.MIN_ERASER_DP);
        eraserSizeSeek.setProgressTintList(ColorStateList.valueOf(palette.activePillBg));
        eraserSizeSeek.setThumbTintList(ColorStateList.valueOf(palette.activePillBg));
        eraserSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int dpVal = BubblePrefs.MIN_ERASER_DP + progress;
                if (eraserSizeLabel != null) eraserSizeLabel.setText(dpVal + " dp");
                if (fromUser && sketchView != null) {
                    sketchView.setEraserSizeDp(dpVal);
                    prefs.setEraserSizeDp(dpVal);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(4);
        sLp.bottomMargin = dp(8);
        pop.addView(eraserSizeSeek, sLp);

        LinearLayout presetsRow = new LinearLayout(this);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        presetsRow.setGravity(Gravity.CENTER_VERTICAL);
        int[] presetVals = new int[] { 14, 32, 64 };
        String[] presetNames = new String[] { "Small 14dp", "Med 32dp", "Large 64dp" };
        for (int i = 0; i < presetVals.length; i++) {
            final int val = presetVals[i];
            TextView chip = makeMenuPill(presetNames[i], false);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setOnClickListener(v -> {
                prefs.setEraserSizeDp(val);
                sketchView.setEraserSizeDp(val);
                refreshEraserMenuUi();
            });
            presetsRow.addView(chip, menuItemLp());
        }
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(8);
        pop.addView(presetsRow, prLp);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        eraserAreaBtn = makeMenuPill("Area", false);
        eraserAreaBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.AREA.name());
            sketchView.setEraserMode(SketchView.EraserMode.AREA);
            refreshEraserMenuUi();
        });
        modeRow.addView(eraserAreaBtn, menuItemLp());

        eraserStrokeBtn = makeMenuPill("Stroke", false);
        eraserStrokeBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.STROKE.name());
            sketchView.setEraserMode(SketchView.EraserMode.STROKE);
            refreshEraserMenuUi();
        });
        modeRow.addView(eraserStrokeBtn, menuItemLp());

        modeRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView clearBtn = makeMenuPill("Clear Page", false);
        clearBtn.setTextColor(palette.dangerText);
        clearBtn.setBackground(makeRounded(palette.dangerBg, dp(999), 0, 0));
        clearBtn.setOnClickListener(v -> {
            sketchView.clearCanvas();
            closePopovers();
        });
        modeRow.addView(clearBtn);
        pop.addView(modeRow, new LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT));

        refreshEraserMenuUi();
        return pop;
    }

    private void refreshEraserMenuUi() {
        if (sketchView == null) return;
        int curDp = Math.round(sketchView.getEraserSizeDp());
        if (eraserSizeLabel != null) eraserSizeLabel.setText(curDp + " dp");
        if (eraserSizeSeek != null) {
            int p = Math.max(0, Math.min(eraserSizeSeek.getMax(), curDp - BubblePrefs.MIN_ERASER_DP));
            if (eraserSizeSeek.getProgress() != p) eraserSizeSeek.setProgress(p);
        }
        boolean isArea = sketchView.getEraserMode() == SketchView.EraserMode.AREA;
        if (eraserAreaBtn != null) {
            eraserAreaBtn.setTextColor(isArea ? palette.activePillText : palette.textPrimary);
            eraserAreaBtn.setBackground(makeRounded(isArea ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (eraserStrokeBtn != null) {
            eraserStrokeBtn.setTextColor(!isArea ? palette.activePillText : palette.textPrimary);
            eraserStrokeBtn.setBackground(makeRounded(!isArea ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
    }

    private void updateSelectionPill(SketchView.SelectionKind kind, RectF screenBounds) {
        if (selectionPill == null) return;
        if (kind == SketchView.SelectionKind.NONE || screenBounds == null) {
            selectionPill.setVisibility(View.GONE);
            return;
        }
        selectionPill.removeAllViews();
        if (kind == SketchView.SelectionKind.TEXT_BLOCK) {
            selectionPill.addView(makeSelAction("Edit", () -> showEditTextPrompt(sketchView.getSelectedTextValue())));
            selectionPill.addView(makeSelAction("Color", () -> {
                colorStudioRecolorsSelection = true;
                togglePopover(colorStudio);
            }));
            selectionPill.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            selectionPill.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
        } else if (kind == SketchView.SelectionKind.STICKER) {
            selectionPill.addView(makeSelAction("0.75×", () -> sketchView.scaleSelectionWithUndo(0.75f)));
            selectionPill.addView(makeSelAction("1.25×", () -> sketchView.scaleSelectionWithUndo(1.25f)));
            selectionPill.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            selectionPill.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
        } else if (kind == SketchView.SelectionKind.LASSO) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(makeSelAction("0.75×", () -> sketchView.scaleSelectionWithUndo(0.75f)));
            row.addView(makeSelAction("1.25×", () -> sketchView.scaleSelectionWithUndo(1.25f)));
            row.addView(makeSelAction("Duplicate", () -> sketchView.duplicateSelection()));
            row.addView(makeSelAction("Recolor", () -> {
                colorStudioRecolorsSelection = true;
                togglePopover(colorStudio);
            }));
            row.addView(makeSelAction("To Text", this::convertLassoToText));
            row.addView(makeSelAction("Sticker", this::saveLassoAsSticker));
            row.addView(makeSelDanger("Delete", () -> sketchView.deleteSelection()));
            hsv.addView(row);
            selectionPill.addView(hsv);
        }

        selectionPill.setVisibility(View.VISIBLE);
        selectionPill.measure(
                View.MeasureSpec.makeMeasureSpec(Math.max(1, getResources().getDisplayMetrics().widthPixels - dp(16)), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int pw = Math.min(selectionPill.getMeasuredWidth(), getResources().getDisplayMetrics().widthPixels - dp(16));
        int ph = selectionPill.getMeasuredHeight();
        int parentW = ((View) selectionPill.getParent()).getWidth();
        int parentH = ((View) selectionPill.getParent()).getHeight();
        int x = Math.round(screenBounds.centerX() - pw * 0.5f);
        int y = Math.round(screenBounds.top - ph - dp(12));
        if (y < dp(8)) y = Math.round(screenBounds.bottom + dp(12));
        if (parentW > 0) x = Math.max(dp(8), Math.min(parentW - pw - dp(8), x));
        if (parentH > 0) y = Math.max(dp(8), Math.min(parentH - ph - dp(8), y));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) selectionPill.getLayoutParams();
        lp.leftMargin = x;
        lp.topMargin = y;
        selectionPill.setLayoutParams(lp);
    }

    private TextView makeSelAction(String label, Runnable action) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        tv.setBackground(makeRounded(palette.elevated, dp(999), palette.border, dp(1)));
        tv.setPadding(dp(9), dp(5), dp(9), dp(5));
        tv.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(4));
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeSelDanger(String label, Runnable action) {
        TextView tv = makeSelAction(label, action);
        tv.setTextColor(palette.dangerText);
        tv.setBackground(makeRounded(palette.dangerBg, dp(999), 0, 0));
        return tv;
    }

    private void convertLassoToText() {
        List<HandwritingEngine.LineChunk> chunks = sketchView.buildSelectedInkChunks();
        if (chunks.isEmpty()) {
            Toast.makeText(this, "No handwritten strokes in selection", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Converting selection…", Toast.LENGTH_SHORT).show();
        HandwritingEngine.recognizeLines(this, chunks, "", prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        runOnUiThread(() -> Toast.makeText(NoteStudioActivity.this, statusMessage, Toast.LENGTH_SHORT).show());
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            sketchView.replaceSelectedStrokesWithText(recognizedText);
                            Toast.makeText(NoteStudioActivity.this, "Converted in place", Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> Toast.makeText(NoteStudioActivity.this, message, Toast.LENGTH_LONG).show());
                    }
                });
    }

    private void saveLassoAsSticker() {
        Bitmap cutout = sketchView.renderSelectionAsStickerBitmap();
        if (cutout == null) {
            Toast.makeText(this, "Selection is empty", Toast.LENGTH_SHORT).show();
            return;
        }
        ioExecutor.execute(() -> {
            try {
                StickerStore.StickerPack pack = StickerStore.getOrCreateDefaultCustomPack(getApplicationContext());
                StickerStore.StickerItemMeta saved = StickerStore.saveBitmapAsSticker(
                        getApplicationContext(), pack.id, "Cutout", cutout);
                handler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (stickerDrawer != null) stickerDrawer.refresh();
                    Toast.makeText(this, saved != null ? "Saved to " + pack.name : "Could not save sticker",
                            Toast.LENGTH_SHORT).show();
                });
            } finally {
                if (!cutout.isRecycled()) cutout.recycle();
            }
        });
    }

    private void launchStickerPicker(String targetPackId) {
        pendingStickerPackId = targetPackId;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "image/png", "image/webp", "image/gif", "image/jpeg" });
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_STICKER);
        } catch (RuntimeException e) {
            Toast.makeText(this, "No image picker available", Toast.LENGTH_SHORT).show();
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (RuntimeException ignored) {
        }
        return "Sticker";
    }

    private void togglePopover(View target) {
        boolean show = (target.getVisibility() != View.VISIBLE);
        closePopovers();
        if (show) {
            if (target == penMenu) refreshPenEngineMenuUi();
            if (target == inkToTextMenu) refreshPackStatusUi();
            if (target == eraserMenu) refreshEraserMenuUi();
            target.setVisibility(View.VISIBLE);
        }
    }

    private void closePopovers() {
        if (penStudioPopover != null) penStudioPopover.setVisibility(View.GONE);
        penMenu.setVisibility(View.GONE);
        hlMenu.setVisibility(View.GONE);
        inkToTextMenu.setVisibility(View.GONE);
        if (eraserMenu != null) eraserMenu.setVisibility(View.GONE);
        boardsMenu.setVisibility(View.GONE);
        colorStudio.setVisibility(View.GONE);
        if (stickerDrawer != null) stickerDrawer.setVisibility(View.GONE);
    }

    private boolean isAnyPopoverOpen() {
        return (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE)
                || penMenu.getVisibility() == View.VISIBLE
                || hlMenu.getVisibility() == View.VISIBLE
                || inkToTextMenu.getVisibility() == View.VISIBLE
                || (eraserMenu != null && eraserMenu.getVisibility() == View.VISIBLE)
                || boardsMenu.getVisibility() == View.VISIBLE
                || colorStudio.getVisibility() == View.VISIBLE
                || (stickerDrawer != null && stickerDrawer.getVisibility() == View.VISIBLE);
    }

    private void refreshToolbarState() {
        if (studioToolbar != null) {
            studioToolbar.setOptionalVisibility(
                    prefs.isShowLassoTool(), prefs.isShowStickerTool(), prefs.isShowWriteTextTool());
            studioToolbar.refreshToolState(sketchView.getTool());
            studioToolbar.setWristRestActive(sketchView.isWristRestEnabled());
        }
        updateColorDot();
    }

    private void updateColorDot() {
        if (studioToolbar != null) {
            boolean isHl = (sketchView.getTool() == SketchView.Tool.HIGHLIGHTER);
            float sz = isHl ? sketchView.getHighlighterSizeDp() : sketchView.getPenSizeDp();
            studioToolbar.updateColorAndSize(sketchView.getCurrentInkColor(), sz, isHl);
        }
    }

    private TextView makeSegChip(String label, Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void styleSegChip(TextView tv, boolean active) {
        tv.setTextColor(active ? palette.activePillText : palette.textSecondary);
        tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setBackground(active ? makeRounded(palette.activePillBg, dp(999), 0, 0) : null);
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
        pop.setElevation(dp(28));
        pop.setPadding(dp(10), dp(10), dp(10), dp(10));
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

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private FrameLayout.LayoutParams bottomPopoverLp() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(12);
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
