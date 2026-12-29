package com.floatsketch.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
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

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * FloatSketch v5.0.3 Permanent PDF Reader & Annotator:
 * - Reads locally imported PDFs from LibraryStore (filesDir/pdfs/<uuid>.pdf)
 * - Auto-saves all annotations (strokes, highlights, movable text blocks, stickers/GIFs) to <uuid>_annotations.json
 * - Restores lastPageIndex, bookmarks, and inserted blank scratchpad note pages
 * - Visual Page Sorter Grid with Bookmarks Only filter & Insert Blank Note Page
 * - Sepia / Warm Tint reading comfort glaze, Read vs. Annotate mode toggle
 * - Active Ink-to-Text (A✎) mode placing text in-place at exact ink bounds
 * - Full Eraser Popover (Area/Stroke, 8-90dp slider, S/M/L presets, Clear Page)
 * - Lasso Select/Move/Resize/Recolor/To-Text/Save-as-Sticker/Delete & WhatsApp-style Sticker/GIF drawer
 * - Fixed Export Annotated PDF (to Documents/FloatSketch/<title>_annotated.pdf) + Share PDF
 */
public class PdfAnnotatorActivity extends Activity {

    public static final String EXTRA_PDF_ID = "extra_pdf_id";
    private static final int REQ_PICK_STICKER = 3022;
    private static final int WARM_TINT_COLOR = 0x28FBECDC;

    private static final class VirtualPage {
        final boolean isNote;
        final int pdfPageIndex;
        final LibraryStore.InsertedNotePage notePage;

        VirtualPage(int pdfPageIndex) {
            this.isNote = false;
            this.pdfPageIndex = pdfPageIndex;
            this.notePage = null;
        }

        VirtualPage(LibraryStore.InsertedNotePage notePage) {
            this.isNote = true;
            this.pdfPageIndex = notePage.afterPdfPage;
            this.notePage = notePage;
        }

        String getAnnotationKey() {
            return isNote ? ("note_" + notePage.id) : ("pdf_" + pdfPageIndex);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Runnable autoSaveRunnable = this::saveAllAsync;

    private BubblePrefs prefs;
    private ThemePalette palette;

    private LibraryStore.PdfEntry pdfEntry;
    private JSONObject allAnnotations = new JSONObject();
    private final List<VirtualPage> virtualPages = new ArrayList<>();

    private ParcelFileDescriptor pfd;
    private PdfRenderer pdfRenderer;
    private Bitmap currentRenderedPage;
    private int currentVirtualIndex = 0;
    private boolean readMode = false;
    private boolean warmTintEnabled = false;
    private boolean gridBookmarksOnly = false;

    // Views
    private SketchView sketchView;
    private TextView titleView;
    private TextView savedPill;
    private TextView pageIndicator;
    private TextView bookmarkBtn;
    private TextView tintBtn;
    private TextView readModePill;
    private TextView convertNowPill;
    private ColorStudioView colorStudio;
    private boolean colorStudioRecolorsSelection = false;
    private LinearLayout inkToTextMenu;
    private LinearLayout eraserMenu;
    private SeekBar eraserSizeSeek;
    private TextView eraserSizeLabel;
    private TextView eraserAreaBtn;
    private TextView eraserStrokeBtn;
    private StickerDrawerView stickerDrawer;
    private String pendingStickerPackId;
    private LinearLayout selectionPill;
    private LinearLayout textPromptBar;
    private EditText textPromptInput;
    private TextView textPromptActionBtn;
    private boolean textPromptEditMode = false;
    private float pendingTextX;
    private float pendingTextY;
    private TextView packStatusPill;
    private LinearLayout ocrBar;
    private TextView ocrTextView;
    private String lastOcrText = "";
    private FrameLayout pageGridOverlay;
    private LinearLayout pageGridContainer;
    private TextView bookmarksFilterPill;

    private IconGlyphView penBtn;
    private IconGlyphView inkToTextBtn;
    private IconGlyphView hlBtn;
    private IconGlyphView underlineBtn;
    private IconGlyphView lassoBtn;
    private IconGlyphView textBtn;
    private IconGlyphView stickerBtn;
    private IconGlyphView eraserBtn;
    private IconGlyphView undoBtn;
    private IconGlyphView redoBtn;
    private View colorDot;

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

        String pdfId = getIntent().getStringExtra(EXTRA_PDF_ID);
        pdfEntry = LibraryStore.getPdfEntry(this, pdfId);
        if (pdfEntry == null || pdfEntry.localPath == null || !new File(pdfEntry.localPath).exists()) {
            Toast.makeText(this, "PDF not found in library", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        allAnnotations = LibraryStore.loadPdfAnnotations(this, pdfEntry.id);

        View root = buildUi();
        root.setFilterTouchesWhenObscured(true);
        setContentView(root);

        if (!openPdfRenderer()) {
            Toast.makeText(this, "Could not open saved PDF", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        rebuildVirtualPages();
        int startPage = Math.max(0, Math.min(virtualPages.size() - 1, pdfEntry.lastPageIndex));
        renderVirtualPage(startPage);
        refreshToolbarState();
        refreshPackStatusUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sketchView != null) sketchView.resumeAnimations();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sketchView != null) {
            sketchView.cancelPendingInkFlush();
            sketchView.pauseAnimations();
        }
        handler.removeCallbacks(autoSaveRunnable);
        saveAllSync();
    }

    @Override
    protected void onDestroy() {
        if (sketchView != null) {
            sketchView.cancelPendingInkFlush();
            sketchView.pauseAnimations();
        }
        handler.removeCallbacksAndMessages(null);
        closePdfResources();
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
        saveAllSync();
        super.onBackPressed();
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(palette.bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        ViewCompat.setOnApplyWindowInsetsListener(column, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        // Header Row 1: Back, Title, Saved ✓
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(palette.card);
        top.setPadding(dp(8), dp(6), dp(12), dp(2));

        IconGlyphView back = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Back to Library", 36);
        back.setOnClickListener(v -> {
            saveAllSync();
            finish();
        });
        top.addView(back);

        titleView = new TextView(this);
        titleView.setText(pdfEntry.title);
        titleView.setTypeface(Typeface.SERIF, Typeface.BOLD);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleView.setTextColor(palette.textPrimary);
        titleView.setSingleLine(true);
        top.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        savedPill = new TextView(this);
        savedPill.setText("Saved ✓");
        savedPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        savedPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        savedPill.setTextColor(palette.readyColor);
        savedPill.setBackground(makeRounded(palette.readyBg, dp(999), 0, 0));
        savedPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        top.addView(savedPill);
        column.addView(top);

        // Header Row 2: Bookmark, Sepia Tint, Page Bar (< Page X of Y >), Insert Note Page
        LinearLayout pageRow = new LinearLayout(this);
        pageRow.setOrientation(LinearLayout.HORIZONTAL);
        pageRow.setGravity(Gravity.CENTER_VERTICAL);
        pageRow.setBackgroundColor(palette.card);
        pageRow.setPadding(dp(10), dp(4), dp(10), dp(8));

        bookmarkBtn = makePill("☆", false);
        bookmarkBtn.setOnClickListener(v -> toggleBookmark());
        pageRow.addView(bookmarkBtn, gap(6));

        tintBtn = makePill("Warm", false);
        tintBtn.setOnClickListener(v -> {
            warmTintEnabled = !warmTintEnabled;
            sketchView.setPdfTintColor(warmTintEnabled ? WARM_TINT_COLOR : 0);
            refreshPageChrome();
        });
        pageRow.addView(tintBtn, gap(6));

        pageRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout pagePill = new LinearLayout(this);
        pagePill.setOrientation(LinearLayout.HORIZONTAL);
        pagePill.setGravity(Gravity.CENTER_VERTICAL);
        pagePill.setBackground(makeRounded(palette.elevated, dp(999), palette.border, dp(1)));
        pagePill.setPadding(dp(2), dp(2), dp(2), dp(2));

        IconGlyphView prev = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Previous page", 28);
        prev.setOnClickListener(v -> switchPage(currentVirtualIndex - 1));
        pagePill.addView(prev);

        pageIndicator = new TextView(this);
        pageIndicator.setText("Page 1 of 1");
        pageIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pageIndicator.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pageIndicator.setTextColor(palette.textPrimary);
        pageIndicator.setPadding(dp(6), dp(4), dp(6), dp(4));
        pageIndicator.setOnClickListener(v -> openPageGrid());
        pagePill.addView(pageIndicator);

        IconGlyphView next = makeIcon(IconGlyphView.Glyph.CHEVRON_RIGHT, "Next page", 28);
        next.setOnClickListener(v -> switchPage(currentVirtualIndex + 1));
        pagePill.addView(next);
        pageRow.addView(pagePill, gap(6));

        IconGlyphView insertNoteBtn = makeIcon(IconGlyphView.Glyph.PLUS, "Insert blank note page", 30);
        insertNoteBtn.setBackground(makeRounded(palette.elevated, dp(999), palette.border, dp(1)));
        insertNoteBtn.setOnClickListener(v -> insertBlankNoteAfterCurrent());
        pageRow.addView(insertNoteBtn);
        column.addView(pageRow);

        // Stage
        FrameLayout stage = new FrameLayout(this);
        sketchView = new SketchView(this);
        sketchView.setPdfPageMode(true);
        sketchView.setPenEngine(SketchView.PenEngine.fromName(prefs.getPenEngineName()));
        sketchView.setHighlighterEngine(SketchView.HighlighterEngine.CHISEL);
        sketchView.setEraserSizeDp(prefs.getEraserSizeDp());
        sketchView.setEraserMode(SketchView.EraserMode.fromName(prefs.getEraserModeName()));
        sketchView.setInkColor(ThemePalette.ESPRESSO);
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setOnHistoryChangeListener((canUndo, canRedo) -> {
            if (undoBtn != null) { undoBtn.setEnabled(canUndo); undoBtn.setAlpha(canUndo ? 1f : 0.35f); }
            if (redoBtn != null) { redoBtn.setEnabled(canRedo); redoBtn.setAlpha(canRedo ? 1f : 0.35f); }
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
        stage.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        selectionPill = new LinearLayout(this);
        selectionPill.setOrientation(LinearLayout.HORIZONTAL);
        selectionPill.setGravity(Gravity.CENTER_VERTICAL);
        selectionPill.setBackground(makeRounded(palette.card, dp(999), palette.border, dp(1)));
        selectionPill.setElevation(dp(16));
        selectionPill.setPadding(dp(6), dp(5), dp(6), dp(5));
        selectionPill.setVisibility(View.GONE);
        stage.addView(selectionPill, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));

        convertNowPill = new TextView(this);
        convertNowPill.setText("✓ Convert");
        convertNowPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        convertNowPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        convertNowPill.setTextColor(palette.activePillText);
        convertNowPill.setBackground(makeRounded(palette.activePillBg, dp(999), palette.border, dp(1)));
        convertNowPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        convertNowPill.setElevation(dp(10));
        convertNowPill.setVisibility(View.GONE);
        convertNowPill.setOnClickListener(v -> sketchView.flushInkBufferNow());
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        cp.setMargins(0, 0, dp(14), dp(14));
        stage.addView(convertNowPill, cp);

        colorStudio = new ColorStudioView(this, prefs, palette, sketchView.getCurrentInkColor(), col -> {
            if (colorStudioRecolorsSelection && sketchView.hasSelection()) {
                sketchView.recolorSelection(col);
            } else {
                sketchView.setInkColor(col);
            }
            updateColorDot();
        });
        colorStudio.setVisibility(View.GONE);
        stage.addView(colorStudio, bottomPopoverLp());

        inkToTextMenu = buildInkToTextMenu();
        inkToTextMenu.setVisibility(View.GONE);
        stage.addView(inkToTextMenu, bottomPopoverLp());

        eraserMenu = buildEraserMenu();
        eraserMenu.setVisibility(View.GONE);
        stage.addView(eraserMenu, bottomPopoverLp());

        stickerDrawer = new StickerDrawerView(this, palette, new StickerDrawerView.Listener() {
            @Override
            public void onStickerSelected(StickerStore.StickerItemMeta item) {
                readMode = false;
                sketchView.addStickerAtCenter(item.path);
                StickerStore.recordRecent(PdfAnnotatorActivity.this, item.path);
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
        stickerDrawer.setVisibility(View.GONE);
        FrameLayout.LayoutParams sdLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        sdLp.setMargins(dp(10), 0, dp(10), dp(8));
        stage.addView(stickerDrawer, sdLp);

        textPromptBar = buildTextPromptBar();
        textPromptBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams tpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        tpLp.setMargins(dp(20), 0, dp(20), 0);
        stage.addView(textPromptBar, tpLp);

        ocrBar = buildOcrBar();
        ocrBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams oLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        oLp.setMargins(dp(14), dp(12), dp(14), 0);
        stage.addView(ocrBar, oLp);

        column.addView(stage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom annotation dock
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setBackgroundColor(palette.card);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(7), dp(10), dp(8));

        readModePill = makePill("Annotate", false);
        readModePill.setOnClickListener(v -> toggleReadMode());
        row.addView(readModePill, gap(6));

        penBtn = makeIcon(IconGlyphView.Glyph.PEN, "Margin pen", 34);
        penBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.PEN, null));
        row.addView(penBtn, gap(3));

        inkToTextBtn = makeIcon(IconGlyphView.Glyph.WRITE_TEXT, "Active Ink-to-Text mode (A✎)", 34);
        inkToTextBtn.setOnClickListener(v -> {
            if (sketchView.getTool() == SketchView.Tool.INK_TO_TEXT && !readMode) {
                togglePopover(inkToTextMenu);
            } else {
                activateInkToTextMode();
            }
        });
        row.addView(inkToTextBtn, gap(3));

        hlBtn = makeIcon(IconGlyphView.Glyph.HIGHLIGHTER, "Chisel highlighter", 34);
        hlBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.HIGHLIGHTER,
                SketchView.HighlighterEngine.CHISEL));
        row.addView(hlBtn, gap(3));

        underlineBtn = makeIcon(IconGlyphView.Glyph.LINE, "Straight underline highlighter", 34);
        underlineBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.HIGHLIGHTER,
                SketchView.HighlighterEngine.STRAIGHT_UNDERLINE));
        row.addView(underlineBtn, gap(3));

        lassoBtn = makeIcon(IconGlyphView.Glyph.LASSO, "Lasso select & resize", 34);
        lassoBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.LASSO, null));
        row.addView(lassoBtn, gap(3));

        textBtn = makeIcon(IconGlyphView.Glyph.TEXT, "Text label", 34);
        textBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.TEXT, null));
        row.addView(textBtn, gap(3));

        stickerBtn = makeIcon(IconGlyphView.Glyph.STICKER, "Stickers & GIFs", 34);
        stickerBtn.setOnClickListener(v -> {
            readMode = false;
            stickerDrawer.refresh();
            togglePopover(stickerDrawer);
            refreshToolbarState();
        });
        row.addView(stickerBtn, gap(3));

        eraserBtn = makeIcon(IconGlyphView.Glyph.ERASER, "Eraser (tap again for size/mode)", 34);
        eraserBtn.setOnClickListener(v -> {
            if (!readMode && sketchView.getTool() == SketchView.Tool.ERASER) {
                togglePopover(eraserMenu);
            } else {
                selectAnnotateTool(SketchView.Tool.ERASER, null);
            }
        });
        eraserBtn.setOnLongClickListener(v -> {
            selectAnnotateTool(SketchView.Tool.ERASER, null);
            togglePopover(eraserMenu);
            return true;
        });
        row.addView(eraserBtn, gap(3));

        FrameLayout colorWrap = new FrameLayout(this);
        colorWrap.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        colorDot = new View(this);
        colorWrap.addView(colorDot, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        colorWrap.setOnClickListener(v -> {
            colorStudioRecolorsSelection = false;
            togglePopover(colorStudio);
        });
        row.addView(colorWrap, gap(3));

        undoBtn = makeIcon(IconGlyphView.Glyph.UNDO, "Undo", 32);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, gap(2));

        redoBtn = makeIcon(IconGlyphView.Glyph.REDO, "Redo", 32);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, gap(4));

        IconGlyphView sharePdfBtn = makeIcon(IconGlyphView.Glyph.SHARE, "Share Annotated PDF", 34);
        sharePdfBtn.setOnClickListener(v -> exportAnnotatedPdf(true));
        row.addView(sharePdfBtn, gap(3));

        IconGlyphView exportBtn = makeIcon(IconGlyphView.Glyph.EXPORT_PDF, "Save Annotated PDF", 36);
        exportBtn.setPrimaryPill(true);
        exportBtn.setAccentColor(palette.activePillBg);
        exportBtn.setActiveIconColor(palette.activePillText);
        exportBtn.setOnClickListener(v -> exportAnnotatedPdf(false));
        row.addView(exportBtn, gap(0));

        scroll.addView(row);
        column.addView(scroll);
        root.addView(column);

        pageGridOverlay = buildPageGridOverlay();
        pageGridOverlay.setVisibility(View.GONE);
        root.addView(pageGridOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        return root;
    }

    // ==================== INK-TO-TEXT ====================

    private void activateInkToTextMode() {
        readMode = false;
        closePopovers();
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
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        pop.setElevation(dp(14));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

        TextView title = new TextView(this);
        title.setText("Ink-to-Text (A✎)");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        pop.addView(title);

        packStatusPill = makePill(HandwritingEngine.getStatusLabel(HandwritingEngine.getCachedState()), false);
        packStatusPill.setOnClickListener(v -> {
            if (HandwritingEngine.getCachedState() != HandwritingEngine.PackState.READY) {
                HandwritingEngine.downloadPack(this, prefs.isOfflineMode(), (state, msg) -> {
                    refreshPackStatusUi();
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                });
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(248), LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        plp.bottomMargin = dp(8);
        pop.addView(packStatusPill, plp);

        TextView wholePageBtn = makePill("Convert Whole Page to Text", true);
        wholePageBtn.setGravity(Gravity.CENTER);
        wholePageBtn.setOnClickListener(v -> {
            closePopovers();
            convertWholePageToText();
        });
        pop.addView(wholePageBtn, new LinearLayout.LayoutParams(dp(248), LinearLayout.LayoutParams.WRAP_CONTENT));
        return pop;
    }

    private void refreshPackStatusUi() {
        if (packStatusPill == null) return;
        HandwritingEngine.PackState st = HandwritingEngine.getCachedState();
        packStatusPill.setText(HandwritingEngine.getStatusLabel(st));
        if (st == HandwritingEngine.PackState.READY) {
            packStatusPill.setTextColor(palette.readyColor);
            packStatusPill.setBackground(makeRounded(palette.readyBg, dp(999), palette.readyColor, dp(1)));
        } else if (st == HandwritingEngine.PackState.DOWNLOADING) {
            packStatusPill.setTextColor(palette.warnColor);
            packStatusPill.setBackground(makeRounded(palette.warnBg, dp(999), palette.warnColor, dp(1)));
        } else {
            packStatusPill.setTextColor(palette.activePillText);
            packStatusPill.setBackground(makeRounded(palette.activePillBg, dp(999), 0, 0));
        }
    }

    private void convertBufferedInk(Ink ink, float width, float height) {
        HandwritingEngine.recognizeWithContext(this, ink, width, height, lastOcrText, prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(PdfAnnotatorActivity.this, statusMessage, Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            if (sketchView != null) sketchView.clearInkBuffer();
                            lastOcrText = recognizedText;
                            ocrTextView.setText(recognizedText);
                            ocrBar.setVisibility(View.VISIBLE);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(PdfAnnotatorActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private void convertWholePageToText() {
        List<HandwritingEngine.LineChunk> chunks = sketchView.buildLineGroupedInkChunks();
        if (chunks.isEmpty()) {
            Toast.makeText(this, "Write a margin note with the pen first", Toast.LENGTH_SHORT).show();
            return;
        }
        HandwritingEngine.recognizeLines(this, chunks, "", prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(PdfAnnotatorActivity.this, statusMessage, Toast.LENGTH_LONG).show();
                        });
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            lastOcrText = recognizedText;
                            ocrTextView.setText(recognizedText);
                            ocrBar.setVisibility(View.VISIBLE);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            refreshPackStatusUi();
                            Toast.makeText(PdfAnnotatorActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
    }

    private LinearLayout buildOcrBar() {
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

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(8);

        TextView dismiss = makePill("Dismiss", false);
        dismiss.setOnClickListener(v -> ocrBar.setVisibility(View.GONE));
        actions.addView(dismiss, gap(6));

        TextView copy = makePill("Copy", false);
        copy.setOnClickListener(v -> {
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newPlainText("Margin Note", lastOcrText));
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }
            ocrBar.setVisibility(View.GONE);
        });
        actions.addView(copy, gap(6));

        TextView place = makePill("Place on Page", true);
        place.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty()) {
                sketchView.placeTextAtLastInkBounds(lastOcrText);
            }
            ocrBar.setVisibility(View.GONE);
        });
        actions.addView(place);

        bar.addView(actions, alp);
        return bar;
    }

    // ==================== VIRTUAL PAGES, BOOKMARKS & PAGE GRID ====================

    private void rebuildVirtualPages() {
        virtualPages.clear();
        for (int i = 0; i < pdfEntry.pageCount; i++) {
            virtualPages.add(new VirtualPage(i));
            for (LibraryStore.InsertedNotePage np : pdfEntry.insertedNotePages) {
                if (np.afterPdfPage == i) {
                    virtualPages.add(new VirtualPage(np));
                }
            }
        }
    }

    private void insertBlankNoteAfterCurrent() {
        captureCurrentPageToMemory();
        VirtualPage cur = virtualPages.get(currentVirtualIndex);
        int afterPdfIdx = cur.pdfPageIndex;
        LibraryStore.InsertedNotePage np = new LibraryStore.InsertedNotePage(
                "np_" + System.currentTimeMillis(),
                afterPdfIdx,
                BubblePrefs.BoardMode.WARM_PAPER.name(),
                BubblePrefs.BoardPattern.RULED.name()
        );
        pdfEntry.insertedNotePages.add(np);
        rebuildVirtualPages();
        int targetIdx = currentVirtualIndex + 1;
        for (int i = 0; i < virtualPages.size(); i++) {
            if (virtualPages.get(i).isNote && np.id.equals(virtualPages.get(i).notePage.id)) {
                targetIdx = i;
                break;
            }
        }
        renderVirtualPage(targetIdx);
        scheduleAutoSave();
        Toast.makeText(this, "Inserted blank note page", Toast.LENGTH_SHORT).show();
    }

    private void toggleBookmark() {
        if (pdfEntry.bookmarks.contains(currentVirtualIndex)) {
            pdfEntry.bookmarks.remove(Integer.valueOf(currentVirtualIndex));
        } else {
            pdfEntry.bookmarks.add(currentVirtualIndex);
        }
        refreshPageChrome();
        scheduleAutoSave();
    }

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

        bookmarksFilterPill = makePill("★ Bookmarks", false);
        bookmarksFilterPill.setOnClickListener(v -> {
            gridBookmarksOnly = !gridBookmarksOnly;
            refreshPageGrid();
        });
        head.addView(bookmarksFilterPill, gap(8));

        IconGlyphView close = makeIcon(IconGlyphView.Glyph.HIDE, "Close", 34);
        close.setOnClickListener(v -> overlay.setVisibility(View.GONE));
        head.addView(close);
        sheet.addView(head);

        ScrollView gs = new ScrollView(this);
        pageGridContainer = new LinearLayout(this);
        pageGridContainer.setOrientation(LinearLayout.VERTICAL);
        pageGridContainer.setPadding(0, dp(12), 0, 0);
        gs.addView(pageGridContainer);
        sheet.addView(gs, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(380)));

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
        bookmarksFilterPill.setTextColor(gridBookmarksOnly ? palette.activePillText : palette.textPrimary);
        bookmarksFilterPill.setBackground(makeRounded(
                gridBookmarksOnly ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < virtualPages.size(); i++) {
            if (!gridBookmarksOnly || pdfEntry.bookmarks.contains(i)) {
                indices.add(i);
            }
        }
        if (indices.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No bookmarked pages yet.");
            empty.setTextColor(palette.textSecondary);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(24), dp(16), dp(24));
            pageGridContainer.addView(empty);
            return;
        }

        int cols = getResources().getConfiguration().screenWidthDp >= 600 ? 3 : 2;
        for (int i = 0; i < indices.size(); i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(10);

            for (int c = 0; c < cols; c++) {
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c < cols - 1) clp.setMarginEnd(dp(10));

                if (i + c >= indices.size()) {
                    row.addView(new View(this), clp);
                    continue;
                }
                final int vIdx = indices.get(i + c);
                VirtualPage vp = virtualPages.get(vIdx);
                boolean active = (vIdx == currentVirtualIndex);
                boolean bookmarked = pdfEntry.bookmarks.contains(vIdx);

                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(8), dp(8), dp(8), dp(8));
                card.setBackground(makeRounded(
                        palette.card, dp(14),
                        active ? palette.activePillBg : palette.border,
                        active ? dp(2) : dp(1)));
                card.setOnClickListener(v -> {
                    switchPage(vIdx);
                    pageGridOverlay.setVisibility(View.GONE);
                });

                FrameLayout preview = new FrameLayout(this);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(104));
                plp.bottomMargin = dp(6);
                if (vp.isNote) {
                    preview.setBackground(makeRounded(ThemePalette.CREAM, dp(8), palette.border, dp(1)));
                    TextView noteTag = new TextView(this);
                    noteTag.setText("Scratchpad\nNote Page");
                    noteTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    noteTag.setTypeface(Typeface.SERIF, Typeface.ITALIC);
                    noteTag.setTextColor(ThemePalette.KHAKI);
                    noteTag.setGravity(Gravity.CENTER);
                    preview.addView(noteTag, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                } else {
                    Bitmap mini = renderPdfThumbnail(vp.pdfPageIndex, 190);
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    if (mini != null) iv.setImageBitmap(mini);
                    preview.setBackgroundColor(Color.WHITE);
                    preview.addView(iv, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                }
                card.addView(preview, plp);

                TextView lbl = new TextView(this);
                lbl.setText((vp.isNote ? "Note " : "Page ") + (vIdx + 1) + (bookmarked ? " ★" : ""));
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                lbl.setTypeface(Typeface.SERIF, active ? Typeface.BOLD : Typeface.NORMAL);
                lbl.setTextColor(palette.textPrimary);
                lbl.setGravity(Gravity.CENTER);
                card.addView(lbl);
                row.addView(card, clp);
            }
            pageGridContainer.addView(row, rlp);
        }
    }

    private Bitmap renderPdfThumbnail(int pdfPageIndex, int maxSide) {
        if (pdfRenderer == null || pdfPageIndex < 0 || pdfPageIndex >= pdfEntry.pageCount) return null;
        try {
            PdfRenderer.Page p = pdfRenderer.openPage(pdfPageIndex);
            try {
                float s = maxSide / (float) Math.max(1, Math.max(p.getWidth(), p.getHeight()));
                int tw = Math.max(1, Math.round(p.getWidth() * s));
                int th = Math.max(1, Math.round(p.getHeight() * s));
                Bitmap b = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
                b.eraseColor(Color.WHITE);
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return b;
            } finally {
                p.close();
            }
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ==================== RENDER & PERSIST ====================

    private boolean openPdfRenderer() {
        try {
            File f = new File(pdfEntry.localPath);
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            pdfRenderer = new PdfRenderer(pfd);
            pdfEntry.pageCount = pdfRenderer.getPageCount();
            return pdfEntry.pageCount > 0;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private void switchPage(int target) {
        if (target < 0 || target >= virtualPages.size() || target == currentVirtualIndex) return;
        if (sketchView != null) sketchView.cancelPendingInkFlush();
        captureCurrentPageToMemory();
        renderVirtualPage(target);
        scheduleAutoSave();
    }

    private void renderVirtualPage(int virtualIndex) {
        if (virtualIndex < 0 || virtualIndex >= virtualPages.size()) return;
        currentVirtualIndex = virtualIndex;
        pdfEntry.lastPageIndex = virtualIndex;
        VirtualPage vp = virtualPages.get(virtualIndex);

        if (vp.isNote) {
            if (currentRenderedPage != null && !currentRenderedPage.isRecycled()) {
                sketchView.setUnderlayBitmap(null, 0f, 0f);
                currentRenderedPage.recycle();
                currentRenderedPage = null;
            }
            sketchView.setPdfPageMode(false);
            sketchView.setBoardMode(BubblePrefs.BoardMode.fromName(vp.notePage.boardMode));
            sketchView.setBoardPattern(BubblePrefs.BoardPattern.fromName(vp.notePage.boardPattern));
            sketchView.loadFromJson(allAnnotations.optJSONObject(vp.getAnnotationKey()));
        } else {
            sketchView.setPdfPageMode(true);
            sketchView.setPdfTintColor(warmTintEnabled ? WARM_TINT_COLOR : 0);
            PdfRenderer.Page page = pdfRenderer.openPage(vp.pdfPageIndex);
            try {
                int pw = page.getWidth();
                int ph = page.getHeight();
                float scale = Math.min(2.5f, Math.max(1.5f,
                        (getResources().getDisplayMetrics().widthPixels * 1.5f) / Math.max(1, pw)));
                int bmpW = Math.max(1, Math.round(pw * scale));
                int bmpH = Math.max(1, Math.round(ph * scale));
                Bitmap bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                if (currentRenderedPage != null && !currentRenderedPage.isRecycled()) {
                    sketchView.setUnderlayBitmap(null, pw, ph);
                    currentRenderedPage.recycle();
                }
                currentRenderedPage = bmp;
                sketchView.setUnderlayBitmap(bmp, pw, ph);
                sketchView.loadFromJson(allAnnotations.optJSONObject(vp.getAnnotationKey()));
            } finally {
                page.close();
            }
        }
        refreshPageChrome();
    }

    private void refreshPageChrome() {
        boolean isBm = pdfEntry.bookmarks.contains(currentVirtualIndex);
        bookmarkBtn.setText(isBm ? "★" : "☆");
        bookmarkBtn.setTextColor(isBm ? palette.activePillText : palette.textPrimary);
        bookmarkBtn.setBackground(makeRounded(
                isBm ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        tintBtn.setTextColor(warmTintEnabled ? palette.activePillText : palette.textPrimary);
        tintBtn.setBackground(makeRounded(
                warmTintEnabled ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        VirtualPage vp = virtualPages.get(currentVirtualIndex);
        String prefix = vp.isNote ? "Note " : "Page ";
        pageIndicator.setText(prefix + (currentVirtualIndex + 1) + " of " + virtualPages.size());
    }

    private void captureCurrentPageToMemory() {
        if (sketchView == null || virtualPages.isEmpty()
                || currentVirtualIndex < 0 || currentVirtualIndex >= virtualPages.size()) {
            return;
        }
        VirtualPage vp = virtualPages.get(currentVirtualIndex);
        try {
            allAnnotations.put(vp.getAnnotationKey(), sketchView.toJson());
        } catch (JSONException ignored) {
        }
    }

    private void scheduleAutoSave() {
        if (savedPill != null) {
            savedPill.setText("Saving…");
            savedPill.setTextColor(palette.warnColor);
            savedPill.setBackground(makeRounded(palette.warnBg, dp(999), 0, 0));
        }
        handler.removeCallbacks(autoSaveRunnable);
        handler.postDelayed(autoSaveRunnable, 300);
    }

    private void saveAllAsync() {
        captureCurrentPageToMemory();
        final String snapshotJson = allAnnotations.toString();
        final LibraryStore.PdfEntry entryCopy = pdfEntry;
        ioExecutor.execute(() -> {
            try {
                LibraryStore.savePdfAnnotations(getApplicationContext(), entryCopy.id, new JSONObject(snapshotJson));
                LibraryStore.savePdfEntry(getApplicationContext(), entryCopy);
            } catch (JSONException ignored) {
            }
            handler.post(() -> {
                if (savedPill != null) {
                    savedPill.setText("Saved ✓");
                    savedPill.setTextColor(palette.readyColor);
                    savedPill.setBackground(makeRounded(palette.readyBg, dp(999), 0, 0));
                }
            });
        });
    }

    private void saveAllSync() {
        captureCurrentPageToMemory();
        if (pdfEntry != null) {
            LibraryStore.savePdfAnnotations(this, pdfEntry.id, allAnnotations);
            LibraryStore.savePdfEntry(this, pdfEntry);
        }
    }

    // ==================== EXPORT ANNOTATED PDF ====================

    private void exportAnnotatedPdf(boolean shareViaSheet) {
        if (pdfRenderer == null) return;
        saveAllSync();
        Toast.makeText(this, "Exporting annotated PDF…", Toast.LENGTH_SHORT).show();

        final String safeName = pdfEntry.title.replaceAll("[^a-zA-Z0-9._\\- ]+", "_").trim()
                + "_annotated.pdf";

        ioExecutor.execute(() -> {
            PdfDocument doc = new PdfDocument();
            try {
                // Create scratch SketchView on main? Use offscreen Bitmap/Canvas on worker thread cleanly:
                int defaultW = 612;
                int defaultH = 792;
                for (int i = 0; i < virtualPages.size(); i++) {
                    VirtualPage vp = virtualPages.get(i);
                    JSONObject pageAnn = allAnnotations.optJSONObject(vp.getAnnotationKey());

                    if (vp.isNote) {
                        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(defaultW, defaultH, i + 1).create();
                        PdfDocument.Page dst = doc.startPage(info);
                        Canvas c = dst.getCanvas();
                        BubblePrefs.BoardMode bm = BubblePrefs.BoardMode.fromName(vp.notePage.boardMode);
                        c.drawColor(bm.bgColor);
                        if (pageAnn != null) {
                            drawAnnotationJsonOnMainOrScratch(c, pageAnn, defaultW, defaultH, bm,
                                    BubblePrefs.BoardPattern.fromName(vp.notePage.boardPattern));
                        }
                        doc.finishPage(dst);
                    } else {
                        PdfRenderer.Page src = pdfRenderer.openPage(vp.pdfPageIndex);
                        int pw = src.getWidth();
                        int ph = src.getHeight();
                        defaultW = pw;
                        defaultH = ph;
                        Bitmap pageBmp = Bitmap.createBitmap(pw * 2, ph * 2, Bitmap.Config.ARGB_8888);
                        pageBmp.eraseColor(Color.WHITE);
                        src.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                        src.close();

                        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create();
                        PdfDocument.Page dst = doc.startPage(info);
                        Canvas c = dst.getCanvas();
                        c.drawBitmap(pageBmp, null, new Rect(0, 0, pw, ph), null);
                        pageBmp.recycle();

                        if (pageAnn != null) {
                            drawAnnotationJsonOnMainOrScratch(c, pageAnn, pw, ph, null, null);
                        }
                        doc.finishPage(dst);
                    }
                }

                if (shareViaSheet || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    File dir = ScreenCaptureService.prepareCleanSketchDir(getApplicationContext());
                    if (dir == null) {
                        handler.post(() -> Toast.makeText(this, "Export failed", Toast.LENGTH_SHORT).show());
                        return;
                    }
                    File outFile = new File(dir, safeName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        doc.writeTo(fos);
                    }
                    Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", outFile);
                    handler.post(() -> {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("application/pdf");
                        share.putExtra(Intent.EXTRA_STREAM, uri);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "Share annotated PDF"));
                    });
                } else {
                    ContentResolver resolver = getContentResolver();
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOCUMENTS + File.separator + "FloatSketch");
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);

                    Uri outUri = resolver.insert(MediaStore.Files.getContentUri("external"), values);
                    if (outUri != null) {
                        try (OutputStream out = resolver.openOutputStream(outUri)) {
                            if (out != null) doc.writeTo(out);
                        }
                        values.clear();
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        resolver.update(outUri, values, null, null);
                        handler.post(() -> Toast.makeText(
                                this, "Saved " + safeName + " to Documents/FloatSketch", Toast.LENGTH_LONG).show());
                    } else {
                        handler.post(() -> Toast.makeText(this, "Export failed", Toast.LENGTH_SHORT).show());
                    }
                }
            } catch (IOException | RuntimeException e) {
                handler.post(() -> Toast.makeText(this, "Could not export PDF", Toast.LENGTH_SHORT).show());
            } finally {
                doc.close();
            }
        });
    }

    private void drawAnnotationJsonOnMainOrScratch(Canvas c, JSONObject pageAnn,
                                                   int width, int height,
                                                   BubblePrefs.BoardMode noteBoardMode,
                                                   BubblePrefs.BoardPattern notePattern) {
        final Object lock = new Object();
        final Bitmap[] overlayOut = new Bitmap[1];
        handler.post(() -> {
            try {
                SketchView scratch = new SketchView(this);
                scratch.setPdfPageMode(noteBoardMode == null);
                if (noteBoardMode != null) scratch.setBoardMode(noteBoardMode);
                if (notePattern != null) scratch.setBoardPattern(notePattern);
                scratch.loadFromJson(pageAnn);
                Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas bc = new Canvas(b);
                scratch.renderAnnotationsOntoCanvas(bc, 1f, 1f);
                overlayOut[0] = b;
            } finally {
                synchronized (lock) {
                    lock.notifyAll();
                }
            }
        });
        synchronized (lock) {
            try {
                lock.wait(2500L);
            } catch (InterruptedException ignored) {
            }
        }
        if (overlayOut[0] != null && !overlayOut[0].isRecycled()) {
            c.drawBitmap(overlayOut[0], 0f, 0f, null);
            overlayOut[0].recycle();
        }
    }

    // ==================== TOOLBAR & HELPERS ====================

    private void selectAnnotateTool(SketchView.Tool tool, SketchView.HighlighterEngine hlEngine) {
        readMode = false;
        closePopovers();
        sketchView.setTool(tool);
        if (hlEngine != null) sketchView.setHighlighterEngine(hlEngine);
        refreshToolbarState();
    }

    private void toggleReadMode() {
        readMode = !readMode;
        closePopovers();
        sketchView.setTool(readMode ? SketchView.Tool.HAND : SketchView.Tool.PEN);
        refreshToolbarState();
    }

    private LinearLayout buildEraserMenu() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        pop.setElevation(dp(14));
        pop.setPadding(dp(12), dp(12), dp(12), dp(12));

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
            TextView chip = makePill(presetNames[i], false);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setOnClickListener(v -> {
                prefs.setEraserSizeDp(val);
                sketchView.setEraserSizeDp(val);
                refreshEraserMenuUi();
            });
            presetsRow.addView(chip, gap(6));
        }
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(8);
        pop.addView(presetsRow, prLp);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        eraserAreaBtn = makePill("Area", false);
        eraserAreaBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.AREA.name());
            sketchView.setEraserMode(SketchView.EraserMode.AREA);
            refreshEraserMenuUi();
        });
        modeRow.addView(eraserAreaBtn, gap(6));

        eraserStrokeBtn = makePill("Stroke", false);
        eraserStrokeBtn.setOnClickListener(v -> {
            prefs.setEraserModeName(SketchView.EraserMode.STROKE.name());
            sketchView.setEraserMode(SketchView.EraserMode.STROKE);
            refreshEraserMenuUi();
        });
        modeRow.addView(eraserStrokeBtn, gap(6));

        modeRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView clearBtn = makePill("Clear Page", false);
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

        TextView cancel = makePill("Cancel", false);
        cancel.setOnClickListener(v -> hideTextPrompt());
        actions.addView(cancel, gap(6));

        textPromptActionBtn = makePill("Add", true);
        textPromptActionBtn.setOnClickListener(v -> {
            String txt = textPromptInput.getText().toString();
            if (textPromptEditMode) {
                sketchView.editSelectedText(txt);
            } else if (!txt.trim().isEmpty()) {
                sketchView.addTextLabel(txt, pendingTextX, pendingTextY);
            }
            hideTextPrompt();
        });
        actions.addView(textPromptActionBtn);
        bar.addView(actions, alp);
        return bar;
    }

    private void showTextPrompt(float wx, float wy) {
        closePopovers();
        textPromptEditMode = false;
        pendingTextX = wx;
        pendingTextY = wy;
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
                        runOnUiThread(() -> Toast.makeText(PdfAnnotatorActivity.this, statusMessage, Toast.LENGTH_SHORT).show());
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            sketchView.replaceSelectedStrokesWithText(recognizedText);
                            Toast.makeText(PdfAnnotatorActivity.this, "Converted in place", Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> Toast.makeText(PdfAnnotatorActivity.this, message, Toast.LENGTH_LONG).show());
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
            if (target == inkToTextMenu) refreshPackStatusUi();
            if (target == eraserMenu) refreshEraserMenuUi();
            target.setVisibility(View.VISIBLE);
        }
    }

    private void closePopovers() {
        colorStudio.setVisibility(View.GONE);
        inkToTextMenu.setVisibility(View.GONE);
        if (eraserMenu != null) eraserMenu.setVisibility(View.GONE);
        if (stickerDrawer != null) stickerDrawer.setVisibility(View.GONE);
    }

    private boolean isAnyPopoverOpen() {
        return colorStudio.getVisibility() == View.VISIBLE
                || inkToTextMenu.getVisibility() == View.VISIBLE
                || (eraserMenu != null && eraserMenu.getVisibility() == View.VISIBLE)
                || (stickerDrawer != null && stickerDrawer.getVisibility() == View.VISIBLE);
    }

    private void refreshToolbarState() {
        SketchView.Tool t = sketchView.getTool();
        SketchView.HighlighterEngine he = sketchView.getHighlighterEngine();

        readModePill.setText(readMode ? "Read Mode" : "Annotate");
        readModePill.setTextColor(readMode ? palette.activePillText : palette.textPrimary);
        readModePill.setBackground(makeRounded(
                readMode ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        penBtn.setActive(!readMode && t == SketchView.Tool.PEN);
        inkToTextBtn.setActive(!readMode && t == SketchView.Tool.INK_TO_TEXT);
        hlBtn.setActive(!readMode && t == SketchView.Tool.HIGHLIGHTER
                && he != SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
        underlineBtn.setActive(!readMode && t == SketchView.Tool.HIGHLIGHTER
                && he == SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
        if (lassoBtn != null) lassoBtn.setActive(!readMode && t == SketchView.Tool.LASSO);
        if (textBtn != null) textBtn.setActive(!readMode && t == SketchView.Tool.TEXT);
        eraserBtn.setActive(!readMode && t == SketchView.Tool.ERASER);
        updateColorDot();
    }

    private void updateColorDot() {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(sketchView.getCurrentInkColor());
        gd.setStroke(dp(1), palette.border);
        colorDot.setBackground(gd);
    }

    private void closePdfResources() {
        if (sketchView != null) sketchView.setUnderlayBitmap(null, 0f, 0f);
        if (currentRenderedPage != null && !currentRenderedPage.isRecycled()) {
            currentRenderedPage.recycle();
            currentRenderedPage = null;
        }
        if (pdfRenderer != null) {
            pdfRenderer.close();
            pdfRenderer = null;
        }
        if (pfd != null) {
            try {
                pfd.close();
            } catch (IOException ignored) {
            }
            pfd = null;
        }
    }

    private IconGlyphView makeIcon(IconGlyphView.Glyph g, String desc, int sizeDp) {
        IconGlyphView v = new IconGlyphView(this, g, desc);
        v.setButtonSizeDp(sizeDp);
        v.setIdleIconColor(palette.textPrimary);
        v.setAccentColor(palette.activePillBg);
        v.setActiveIconColor(palette.activePillText);
        return v;
    }

    private TextView makePill(String label, boolean active) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
        tv.setBackground(makeRounded(active ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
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
