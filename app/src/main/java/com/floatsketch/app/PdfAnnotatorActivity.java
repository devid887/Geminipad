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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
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
 * FloatSketch v5.1 Permanent PDF Reader & Annotator (by DEV STUDIO):
 * - 500+ page optimized single-thread PdfRenderer executor + LruCache (<= 48MB) warming current +/- 1
 * - 3-mode reading appearance: Original, Warm Parchment, Smart Dark (luminance-inverting, hue-preserving)
 * - One-tap Margin Expansion (Left/Right/Top/Bottom: 0%, +25%, +50%, Plain/Ruled) persisted & exported
 * - Non-destructive Quick Page Crop overlay with drag handles & one-tap Reset
 * - Customizable Toolbar, Low-Power Reading Mode, and optional BYOK AI (hidden when Offline Mode is ON)
 */
public class PdfAnnotatorActivity extends Activity {

    public static final String EXTRA_PDF_ID = "extra_pdf_id";
    private static final int REQ_PICK_STICKER = 3022;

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

    private static final class CachedPage {
        final Bitmap bitmap;
        final int pageW;
        final int pageH;
        final boolean isSmartDark;

        CachedPage(Bitmap bitmap, int pageW, int pageH, boolean isSmartDark) {
            this.bitmap = bitmap;
            this.pageW = pageW;
            this.pageH = pageH;
            this.isSmartDark = isSmartDark;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService renderExecutor = Executors.newSingleThreadExecutor();
    private final Object rendererLock = new Object();
    private final Runnable autoSaveRunnable = this::saveAllAsync;

    private BubblePrefs prefs;
    private ThemePalette palette;

    private LibraryStore.PdfEntry pdfEntry;
    private JSONObject allAnnotations = new JSONObject();
    private final List<VirtualPage> virtualPages = new ArrayList<>();

    private ParcelFileDescriptor pfd;
    private PdfRenderer pdfRenderer;
    private LruCache<Integer, CachedPage> pageCache;
    private CachedPage activeCachedPage;
    private int currentVirtualIndex = 0;
    private boolean readMode = false;
    private SmartDarkFilter.Mode readingMode = SmartDarkFilter.Mode.ORIGINAL;
    private boolean gridBookmarksOnly = false;

    // Views
    private SketchView sketchView;
    private TextView titleView;
    private TextView savedPill;
    private TextView pageIndicator;
    private TextView bookmarkBtn;
    private TextView tintBtn;
    private TextView marginsBtn;
    private TextView cropBtn;
    private TextView readModePill;
    private TextView convertNowPill;
    private ColorStudioView colorStudio;
    private boolean colorStudioRecolorsSelection = false;
    private LinearLayout inkToTextMenu;
    private LinearLayout penMenu;
    private final java.util.Map<SketchView.PenEngine, LinearLayout> penEngineRows =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private final java.util.Map<SketchView.PenEngine, PenSwatchView> penEngineSwatches =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private final java.util.Map<SketchView.PenEngine, TextView> penEngineLabels =
            new java.util.EnumMap<>(SketchView.PenEngine.class);
    private LinearLayout marginsMenu;
    private FrameLayout cropOverlay;
    private CropOverlayView cropOverlayView;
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
    private TextView packStatusPill;
    private LinearLayout ocrBar;
    private TextView ocrTextView;
    private String lastOcrText = "";
    private FrameLayout pageGridOverlay;
    private LinearLayout pageGridContainer;
    private TextView bookmarksFilterPill;

    private View topBarView;
    private View pageRowView;
    private View exitFullscreenPill;
    private boolean fullscreenEnabled = false;
    private FrameLayout stageRef;
    private StudioToolbarView studioToolbar;
    private PenStudioCard penStudioPopover;
    private FrameLayout dockSlot;
    private LinearLayout moreMenu;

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

        readingMode = SmartDarkFilter.Mode.fromName(pdfEntry.readingMode);
        long maxBytes = Math.min(Runtime.getRuntime().maxMemory() / 8L, 48L * 1024L * 1024L);
        int cacheKb = (int) Math.max(4096L, maxBytes / 1024L);
        pageCache = new LruCache<Integer, CachedPage>(cacheKb) {
            @Override
            protected int sizeOf(Integer key, CachedPage value) {
                if (value == null || value.bitmap == null) return 1;
                return Math.max(1, value.bitmap.getByteCount() / 1024);
            }

            @Override
            protected void entryRemoved(boolean evicted, Integer key, CachedPage oldValue, CachedPage newValue) {
                // Keep active bitmap alive while displayed; defer recycle if still active
                if (evicted && oldValue != null && oldValue != activeCachedPage
                        && oldValue.bitmap != null && !oldValue.bitmap.isRecycled()) {
                    oldValue.bitmap.recycle();
                }
            }
        };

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
        saveAllSync();
    }

    @Override
    protected void onDestroy() {
        if (sketchView != null) {
            sketchView.cancelPendingInkFlush();
            sketchView.pauseAnimations();
        }
        handler.removeCallbacksAndMessages(null);
        renderExecutor.shutdownNow();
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
        if (cropOverlay != null && cropOverlay.getVisibility() == View.VISIBLE) {
            cropOverlay.setVisibility(View.GONE);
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

        // Header Row 1: Back, Title, optional ✦ AI, Saved ✓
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

        if (AiSettingsStore.isAiAvailable(this)) {
            TextView aiPill = makePill("✦ AI", true);
            aiPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            aiPill.setPadding(dp(9), dp(3), dp(9), dp(3));
            aiPill.setOnClickListener(v -> {
                Bitmap sendBmp = activeCachedPage != null ? activeCachedPage.bitmap : null;
                AiSheetHelper.show(this, palette, lastOcrText, sendBmp, text -> {
                    sketchView.addTextLabel(text, dp(24), dp(48));
                    scheduleAutoSave();
                });
            });
            top.addView(aiPill, gap(6));
        }

        topBarView = top;
        savedPill = new TextView(this);
        savedPill.setText("Saved ✓");
        savedPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        savedPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        savedPill.setTextColor(palette.readyColor);
        savedPill.setBackground(makeRounded(palette.readyBg, dp(999), 0, 0));
        savedPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        top.addView(savedPill, gap(4));

        IconGlyphView fsBtn = makeIcon(IconGlyphView.Glyph.FULLSCREEN, "Full-Screen", 34);
        fsBtn.setOnClickListener(v -> setFullscreen(true));
        top.addView(fsBtn);
        column.addView(top);

        // Header Row 2 (scrollable so small phones stay clean): Read/Annotate, Bookmark, Reading Mode, Margins, Crop, Page Bar, Insert Note
        HorizontalScrollView pageRowScroll = new HorizontalScrollView(this);
        pageRowView = pageRowScroll;
        pageRowScroll.setBackgroundColor(palette.card);
        pageRowScroll.setHorizontalScrollBarEnabled(false);

        LinearLayout pageRow = new LinearLayout(this);
        pageRow.setOrientation(LinearLayout.HORIZONTAL);
        pageRow.setGravity(Gravity.CENTER_VERTICAL);
        pageRow.setPadding(dp(10), dp(4), dp(10), dp(8));

        readModePill = makePill("Annotate", false);
        readModePill.setOnClickListener(v -> toggleReadMode());
        pageRow.addView(readModePill, gap(6));

        bookmarkBtn = makePill("☆", false);
        bookmarkBtn.setOnClickListener(v -> toggleBookmark());
        pageRow.addView(bookmarkBtn, gap(6));

        tintBtn = makePill(readingMode.label, false);
        tintBtn.setOnClickListener(v -> cycleReadingMode());
        pageRow.addView(tintBtn, gap(6));

        marginsBtn = makePill("Margins", false);
        marginsBtn.setVisibility(prefs.isShowMarginTool() ? View.VISIBLE : View.GONE);
        marginsBtn.setOnClickListener(v -> togglePopover(marginsMenu));
        pageRow.addView(marginsBtn, gap(6));

        cropBtn = makePill("Crop", false);
        cropBtn.setOnClickListener(v -> openCropOverlay());
        pageRow.addView(cropBtn, gap(8));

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
        pageRowScroll.addView(pageRow);
        column.addView(pageRowScroll);

        // Stage
        FrameLayout stage = new FrameLayout(this);
        stageRef = stage;
        sketchView = new SketchView(this);
        sketchView.setPdfPageMode(true);
        sketchView.setPdfReadingMode(readingMode);
        sketchView.setPdfMargins(pdfEntry.marginLeftPct, pdfEntry.marginTopPct,
                pdfEntry.marginRightPct, pdfEntry.marginBottomPct, pdfEntry.marginRuled);
        sketchView.setPdfCropRect(pdfEntry.cropLeft, pdfEntry.cropTop,
                pdfEntry.cropRight, pdfEntry.cropBottom);
        sketchView.setLowPowerMode(prefs.isLowPowerReading());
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
        sketchView.setInkColor(readingMode == SmartDarkFilter.Mode.SMART_DARK ? ThemePalette.CREAM : ThemePalette.ESPRESSO);
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setWristRestEnabled(prefs.isWristRestEnabled());
        sketchView.setWristRestHeightDp(prefs.getWristRestHeightDp());
        sketchView.setOnWristRestHeightChangeListener(heightDp -> prefs.setWristRestHeightDp(heightDp));
        sketchView.setOnWristRestCloseListener(() -> {
            prefs.setWristRestEnabled(false);
            if (studioToolbar != null) studioToolbar.setWristRestActive(false);
            Toast.makeText(this, "Wrist Rest OFF", Toast.LENGTH_SHORT).show();
        });
        sketchView.setDefaultTextStyle(
                prefs.getDefaultFontSizeSp(), prefs.getDefaultFontStyleId(),
                prefs.isDefaultFontBold(), prefs.isDefaultFontItalic());
        sketchView.setOnHistoryChangeListener((canUndo, canRedo) -> {
            if (studioToolbar != null) studioToolbar.setHistoryState(canUndo, canRedo);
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
        selectionPill.setElevation(dp(28));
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
        convertNowPill.setElevation(dp(26));
        convertNowPill.setVisibility(View.GONE);
        convertNowPill.setOnClickListener(v -> sketchView.flushInkBufferNow());
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        cp.setMargins(0, 0, dp(16), dp(16));
        stage.addView(convertNowPill, cp);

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
        stage.addView(penStudioPopover, pspLp);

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
        stage.addView(colorStudio, bottomPopoverLp());

        penMenu = buildPenMenu();
        penMenu.setElevation(dp(28));
        penMenu.setVisibility(View.GONE);
        stage.addView(penMenu, bottomPopoverLp());

        inkToTextMenu = buildInkToTextMenu();
        inkToTextMenu.setElevation(dp(28));
        inkToTextMenu.setVisibility(View.GONE);
        stage.addView(inkToTextMenu, bottomPopoverLp());

        marginsMenu = buildMarginsMenu();
        marginsMenu.setElevation(dp(28));
        marginsMenu.setVisibility(View.GONE);
        stage.addView(marginsMenu, bottomPopoverLp());

        eraserMenu = buildEraserMenu();
        eraserMenu.setElevation(dp(28));
        eraserMenu.setVisibility(View.GONE);
        stage.addView(eraserMenu, bottomPopoverLp());

        moreMenu = new LinearLayout(this);
        moreMenu.setOrientation(LinearLayout.VERTICAL);
        moreMenu.setBackground(makeRounded(palette.card, dp(18), palette.border, dp(1)));
        moreMenu.setElevation(dp(28));
        moreMenu.setPadding(dp(10), dp(10), dp(10), dp(10));
        moreMenu.setVisibility(View.GONE);
        stage.addView(moreMenu, bottomPopoverLp());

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
        stickerDrawer.setElevation(dp(28));
        stickerDrawer.setVisibility(View.GONE);
        FrameLayout.LayoutParams sdLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        sdLp.setMargins(dp(12), 0, dp(12), dp(12));
        stage.addView(stickerDrawer, sdLp);

        textPromptBar = buildTextPromptBar();
        textPromptBar.setElevation(dp(30));
        textPromptBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams tpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        tpLp.setMargins(dp(20), 0, dp(20), 0);
        stage.addView(textPromptBar, tpLp);

        ocrBar = buildOcrBar();
        ocrBar.setElevation(dp(28));
        ocrBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams oLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        oLp.setMargins(dp(14), 0, dp(14), dp(12));
        stage.addView(ocrBar, oLp);

        column.addView(stage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        dockSlot = new FrameLayout(this);
        dockSlot.setElevation(dp(26));
        column.addView(dockSlot, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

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

        pageGridOverlay = buildPageGridOverlay();
        pageGridOverlay.setElevation(dp(32));
        pageGridOverlay.setVisibility(View.GONE);
        root.addView(pageGridOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        cropOverlay = buildCropOverlay();
        cropOverlay.setElevation(dp(32));
        cropOverlay.setVisibility(View.GONE);
        root.addView(cropOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        return root;
    }

    private void attachToolbarForCurrentMode() {
        if (studioToolbar == null || dockSlot == null || stageRef == null) return;
        if (studioToolbar.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) studioToolbar.getParent()).removeView(studioToolbar);
        }
        if (studioToolbar.isFloatingMode()) {
            dockSlot.setVisibility(View.GONE);
            stageRef.addView(studioToolbar, new FrameLayout.LayoutParams(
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
        readMode = false;
        if (fp.isHighlighter) {
            SketchView.HighlighterEngine he = SketchView.HighlighterEngine.fromName(fp.engineName);
            prefs.setHighlighterEngineName(he.name());
            prefs.setHighlighterSizeDp(he.name(), fp.sizeDp);
            prefs.setHighlighterOpacityPercent(he.name(), fp.opacityPct);
            sketchView.setHighlighterEngine(he);
            sketchView.setHighlighterSizeDp(fp.sizeDp);
            sketchView.setHighlighterOpacityPercent(fp.opacityPct);
            sketchView.setInkColor(fp.color);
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
            sketchView.setTool(SketchView.Tool.PEN);
        }
        refreshToolbarState();
    }

    private StudioToolbarView buildFloatingStudioPill() {
        StudioToolbarView pill = new StudioToolbarView(this, palette, prefs, new StudioToolbarView.OnActionListener() {
            @Override
            public void onPenClicked(View anchor, boolean wasActive) {
                if (!readMode && wasActive) {
                    penStudioPopover.showPen(sketchView.getPenEngine(), sketchView.getCurrentInkColor(),
                            sketchView.getLineStyle(), sketchView.isStraightenLines());
                    togglePopover(penStudioPopover);
                } else {
                    selectAnnotateTool(SketchView.Tool.PEN, null);
                }
            }

            @Override
            public void onHighlighterClicked(View anchor, boolean wasActive) {
                if (!readMode && wasActive) {
                    penStudioPopover.showHighlighter(sketchView.getHighlighterEngine(), sketchView.getCurrentInkColor());
                    togglePopover(penStudioPopover);
                } else {
                    selectAnnotateTool(SketchView.Tool.HIGHLIGHTER, sketchView.getHighlighterEngine());
                }
            }

            @Override
            public void onWriteTextClicked(View anchor) {
                if (!readMode && sketchView.getTool() == SketchView.Tool.INK_TO_TEXT) {
                    togglePopover(inkToTextMenu);
                } else {
                    activateInkToTextMode();
                }
            }

            @Override
            public void onEraserClicked(View anchor, boolean wasActive) {
                if (!readMode && wasActive) {
                    togglePopover(eraserMenu);
                } else {
                    selectAnnotateTool(SketchView.Tool.ERASER, null);
                }
            }

            @Override
            public void onLassoClicked() {
                selectAnnotateTool(SketchView.Tool.LASSO, null);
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
                selectAnnotateTool(SketchView.Tool.TEXT, null);
            }

            @Override
            public void onStickerClicked() {
                readMode = false;
                sketchView.setTool(SketchView.Tool.HAND);
                stickerDrawer.refresh();
                togglePopover(stickerDrawer);
                refreshToolbarState();
            }

            @Override
            public void onHandClicked() {
                if (!readMode) {
                    readMode = true;
                    sketchView.setTool(SketchView.Tool.HAND);
                } else {
                    readMode = false;
                    sketchView.setTool(SketchView.Tool.PEN);
                }
                closePopovers();
                refreshToolbarState();
            }

            @Override
            public void onWristRestClicked() {
                toggleWristRest();
            }

            @Override
            public void onMoreClicked(View anchor) {
                rebuildMoreMenuContent();
                togglePopover(moreMenu);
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

    private void rebuildMoreMenuContent() {
        if (moreMenu == null) return;
        moreMenu.removeAllViews();

        HorizontalScrollView s1 = new HorizontalScrollView(this);
        s1.setHorizontalScrollBarEnabled(false);
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);

        TextView wrPill = makePill(sketchView.isWristRestEnabled() ? "Wrist Rest: On" : "Wrist Rest: Off",
                sketchView.isWristRestEnabled());
        wrPill.setOnClickListener(v -> {
            toggleWristRest();
            closePopovers();
        });
        r1.addView(wrPill, gap(6));

        TextView floatPill = makePill(
                studioToolbar != null && studioToolbar.isFloatingMode() ? "Dock Toolbar" : "Float Toolbar",
                studioToolbar != null && studioToolbar.isFloatingMode());
        floatPill.setOnClickListener(v -> {
            closePopovers();
            if (studioToolbar != null) {
                studioToolbar.setFloatingMode(!studioToolbar.isFloatingMode());
            }
        });
        r1.addView(floatPill, gap(6));

        TextView ulPill = makePill("Straight Underline",
                !readMode && sketchView.getTool() == SketchView.Tool.HIGHLIGHTER
                        && sketchView.getHighlighterEngine() == SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
        ulPill.setOnClickListener(v -> {
            closePopovers();
            selectAnnotateTool(SketchView.Tool.HIGHLIGHTER, SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
        });
        r1.addView(ulPill, gap(6));

        TextView fsPill = makePill(fullscreenEnabled ? "Exit Full-Screen" : "Full-Screen", fullscreenEnabled);
        fsPill.setOnClickListener(v -> {
            closePopovers();
            setFullscreen(!fullscreenEnabled);
        });
        r1.addView(fsPill);
        s1.addView(r1);
        moreMenu.addView(s1);

        HorizontalScrollView s2 = new HorizontalScrollView(this);
        s2.setHorizontalScrollBarEnabled(false);
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(8);

        TextView marginsPill = makePill("Margins", false);
        marginsPill.setOnClickListener(v -> togglePopover(marginsMenu));
        r2.addView(marginsPill, gap(6));

        TextView cropPill = makePill("Crop", false);
        cropPill.setOnClickListener(v -> {
            closePopovers();
            openCropOverlay();
        });
        r2.addView(cropPill, gap(6));

        TextView sharePill = makePill("Share PDF", false);
        sharePill.setOnClickListener(v -> {
            closePopovers();
            exportAnnotatedPdf(true);
        });
        r2.addView(sharePill, gap(6));

        TextView savePill = makePill("Save Annotated PDF", true);
        savePill.setOnClickListener(v -> {
            closePopovers();
            exportAnnotatedPdf(false);
        });
        r2.addView(savePill);
        s2.addView(r2);
        moreMenu.addView(s2, r2Lp);
    }

    private void positionPopoversForEdge(BubblePrefs.DockEdge edge) {
        if (stageRef == null) return;
        boolean floating = studioToolbar != null && studioToolbar.isFloatingMode();
        int bottomM = floating ? ((edge == BubblePrefs.DockEdge.BOTTOM) ? dp(82) : dp(16)) : dp(12);
        int topM = (floating && edge == BubblePrefs.DockEdge.TOP) ? dp(126) : dp(12);
        int grav = (floating && edge == BubblePrefs.DockEdge.TOP)
                ? (Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                : (Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        View[] pops = new View[] { penStudioPopover, penMenu, inkToTextMenu, marginsMenu, eraserMenu, moreMenu, colorStudio, ocrBar, stickerDrawer };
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
        if (pageRowView != null) pageRowView.setVisibility(enabled ? View.GONE : View.VISIBLE);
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

    private LinearLayout buildPenMenu() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRounded(palette.card, dp(20), palette.border, dp(1)));
        pop.setPadding(dp(10), dp(10), dp(10), dp(10));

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
                card.addView(sw, new LinearLayout.LayoutParams(dp(44), dp(22)));

                TextView lbl = new TextView(this);
                lbl.setText(engine.label);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                lbl.setSingleLine(true);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                llp.setMarginStart(dp(6));
                card.addView(lbl, llp);

                card.setOnClickListener(v -> {
                    prefs.setPenEngineName(engine.name());
                    sketchView.setPenEngine(engine);
                    readMode = false;
                    sketchView.setTool(SketchView.Tool.PEN);
                    refreshPenMenuUi();
                    closePopovers();
                    refreshToolbarState();
                });

                penEngineRows.put(engine, card);
                penEngineSwatches.put(engine, sw);
                penEngineLabels.put(engine, lbl);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(124), LinearLayout.LayoutParams.WRAP_CONTENT);
                if (c == 0) clp.setMarginEnd(dp(6));
                row.addView(card, clp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (r + 2 < engines.length) rlp.bottomMargin = dp(6);
            pop.addView(row, rlp);
        }
        refreshPenMenuUi();
        return pop;
    }

    private void refreshPenMenuUi() {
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

        TextView place = makePill("Place on Page", true);
        place.setOnClickListener(v -> {
            if (!lastOcrText.isEmpty()) {
                sketchView.placeTextAtLastInkBounds(lastOcrText);
                sketchView.clearInkBuffer();
                scheduleAutoSave();
            }
            ocrBar.setVisibility(View.GONE);
        });
        actions.addView(place, gap(6));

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

        TextView dismiss = makePill("Dismiss", false);
        dismiss.setOnClickListener(v -> ocrBar.setVisibility(View.GONE));
        actions.addView(dismiss);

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

    private void cycleReadingMode() {
        readingMode = readingMode.next();
        pdfEntry.readingMode = readingMode.name();
        sketchView.setPdfReadingMode(readingMode);
        if (readingMode == SmartDarkFilter.Mode.SMART_DARK
                && sketchView.getCurrentInkColor() == ThemePalette.ESPRESSO) {
            sketchView.setInkColor(ThemePalette.CREAM);
        } else if (readingMode != SmartDarkFilter.Mode.SMART_DARK
                && sketchView.getCurrentInkColor() == ThemePalette.CREAM) {
            sketchView.setInkColor(ThemePalette.ESPRESSO);
        }
        if (pageCache != null) pageCache.evictAll();
        renderVirtualPage(currentVirtualIndex);
        refreshToolbarState();
        scheduleAutoSave();
    }

    private void renderVirtualPage(int virtualIndex) {
        if (virtualIndex < 0 || virtualIndex >= virtualPages.size()) return;
        currentVirtualIndex = virtualIndex;
        pdfEntry.lastPageIndex = virtualIndex;
        VirtualPage vp = virtualPages.get(virtualIndex);

        if (vp.isNote) {
            activeCachedPage = null;
            sketchView.setUnderlayBitmap(null, 0f, 0f);
            sketchView.setPdfPageMode(false);
            sketchView.setBoardMode(BubblePrefs.BoardMode.fromName(vp.notePage.boardMode));
            sketchView.setBoardPattern(BubblePrefs.BoardPattern.fromName(vp.notePage.boardPattern));
            sketchView.loadFromJson(allAnnotations.optJSONObject(vp.getAnnotationKey()));
            refreshPageChrome();
            return;
        }

        sketchView.setPdfPageMode(true);
        sketchView.setPdfReadingMode(readingMode);
        sketchView.setPdfMargins(pdfEntry.marginLeftPct, pdfEntry.marginTopPct,
                pdfEntry.marginRightPct, pdfEntry.marginBottomPct, pdfEntry.marginRuled);
        sketchView.setPdfCropRect(pdfEntry.cropLeft, pdfEntry.cropTop,
                pdfEntry.cropRight, pdfEntry.cropBottom);
        sketchView.loadFromJson(allAnnotations.optJSONObject(vp.getAnnotationKey()));

        final int pdfIdx = vp.pdfPageIndex;
        final boolean wantDark = (readingMode == SmartDarkFilter.Mode.SMART_DARK);
        CachedPage hit = pageCache != null ? pageCache.get(pdfIdx) : null;
        if (hit != null && hit.isSmartDark == wantDark && hit.bitmap != null && !hit.bitmap.isRecycled()) {
            activeCachedPage = hit;
            sketchView.setUnderlayBitmap(hit.bitmap, hit.pageW, hit.pageH);
            refreshPageChrome();
            prewarmAdjacentPages(virtualIndex, wantDark);
            return;
        }

        // Render asynchronously on dedicated single-thread executor (500+ page friendly!)
        final int requestVirtualIdx = virtualIndex;
        renderExecutor.execute(() -> {
            CachedPage rendered = renderPdfPageCached(pdfIdx, wantDark, 1.45f);
            handler.post(() -> {
                if (isFinishing() || isDestroyed() || currentVirtualIndex != requestVirtualIdx) return;
                if (rendered != null) {
                    activeCachedPage = rendered;
                    if (pageCache != null) pageCache.put(pdfIdx, rendered);
                    sketchView.setUnderlayBitmap(rendered.bitmap, rendered.pageW, rendered.pageH);
                }
                refreshPageChrome();
                prewarmAdjacentPages(requestVirtualIdx, wantDark);
            });
        });
        refreshPageChrome();
    }

    private void prewarmAdjacentPages(int centerVirtualIdx, boolean wantDark) {
        if (pageCache == null || pdfRenderer == null) return;
        int[] neighbors = new int[] { centerVirtualIdx - 1, centerVirtualIdx + 1 };
        for (int n : neighbors) {
            if (n < 0 || n >= virtualPages.size()) continue;
            VirtualPage vp = virtualPages.get(n);
            if (vp.isNote) continue;
            final int pdfIdx = vp.pdfPageIndex;
            CachedPage existing = pageCache.get(pdfIdx);
            if (existing != null && existing.isSmartDark == wantDark) continue;
            renderExecutor.execute(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (pageCache != null && pageCache.get(pdfIdx) != null) return;
                CachedPage p = renderPdfPageCached(pdfIdx, wantDark, 1.2f);
                if (p != null && pageCache != null) {
                    pageCache.put(pdfIdx, p);
                }
            });
        }
    }

    private CachedPage renderPdfPageCached(int pdfPageIndex, boolean wantSmartDark, float targetMult) {
        synchronized (rendererLock) {
            if (pdfRenderer == null || pdfPageIndex < 0 || pdfPageIndex >= pdfEntry.pageCount) return null;
            PdfRenderer.Page page = null;
            try {
                page = pdfRenderer.openPage(pdfPageIndex);
                int pw = page.getWidth();
                int ph = page.getHeight();
                float scale = Math.min(2.2f, Math.max(1.0f,
                        (getResources().getDisplayMetrics().widthPixels * targetMult) / Math.max(1, pw)));
                int bmpW = Math.max(1, Math.round(pw * scale));
                int bmpH = Math.max(1, Math.round(ph * scale));
                Bitmap raw = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
                raw.eraseColor(Color.WHITE);
                page.render(raw, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                if (wantSmartDark) {
                    Bitmap dark = SmartDarkFilter.transformToSmartDark(raw);
                    raw.recycle();
                    return (dark != null) ? new CachedPage(dark, pw, ph, true) : null;
                }
                return new CachedPage(raw, pw, ph, false);
            } catch (RuntimeException e) {
                return null;
            } finally {
                if (page != null) page.close();
            }
        }
    }

    private void refreshPageChrome() {
        boolean isBm = pdfEntry.bookmarks.contains(currentVirtualIndex);
        bookmarkBtn.setText(isBm ? "★" : "☆");
        bookmarkBtn.setTextColor(isBm ? palette.activePillText : palette.textPrimary);
        bookmarkBtn.setBackground(makeRounded(
                isBm ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        boolean styled = readingMode != SmartDarkFilter.Mode.ORIGINAL;
        tintBtn.setText(readingMode.label);
        tintBtn.setTextColor(styled ? palette.activePillText : palette.textPrimary);
        tintBtn.setBackground(makeRounded(
                styled ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        if (marginsBtn != null) {
            boolean hm = pdfEntry.hasMargins();
            marginsBtn.setTextColor(hm ? palette.activePillText : palette.textPrimary);
            marginsBtn.setBackground(makeRounded(
                    hm ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }
        if (cropBtn != null) {
            boolean hc = pdfEntry.hasCrop();
            cropBtn.setTextColor(hc ? palette.activePillText : palette.textPrimary);
            cropBtn.setBackground(makeRounded(
                    hc ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        }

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
                        int pw, ph;
                        Bitmap pageBmp;
                        synchronized (rendererLock) {
                            PdfRenderer.Page src = pdfRenderer.openPage(vp.pdfPageIndex);
                            pw = src.getWidth();
                            ph = src.getHeight();
                            defaultW = pw;
                            defaultH = ph;
                            pageBmp = Bitmap.createBitmap(pw * 2, ph * 2, Bitmap.Config.ARGB_8888);
                            pageBmp.eraseColor(Color.WHITE);
                            src.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            src.close();
                        }

                        int mL = Math.round(pw * pdfEntry.marginLeftPct);
                        int mT = Math.round(ph * pdfEntry.marginTopPct);
                        int mR = Math.round(pw * pdfEntry.marginRightPct);
                        int mB = Math.round(ph * pdfEntry.marginBottomPct);
                        int outW = pw + mL + mR;
                        int outH = ph + mT + mB;

                        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(outW, outH, i + 1).create();
                        PdfDocument.Page dst = doc.startPage(info);
                        Canvas c = dst.getCanvas();
                        c.drawColor(Color.WHITE);
                        if (pdfEntry.marginRuled && (mL > 0 || mT > 0 || mR > 0 || mB > 0)) {
                            Paint lineP = new Paint(Paint.ANTI_ALIAS_FLAG);
                            lineP.setColor(0x33765A40);
                            lineP.setStrokeWidth(0.9f);
                            float step = Math.max(18f, ph / 32f);
                            for (float ry = step; ry < outH; ry += step) {
                                c.drawLine(6f, ry, outW - 6f, ry, lineP);
                            }
                        }
                        c.drawBitmap(pageBmp, null, new Rect(mL, mT, mL + pw, mT + ph), null);
                        pageBmp.recycle();

                        if (pageAnn != null) {
                            c.save();
                            c.translate(mL, mT);
                            drawAnnotationJsonOnMainOrScratch(c, pageAnn, pw, ph, null, null);
                            c.restore();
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

        blockFontStyleBtn = makePill("Neat Print ▾", false);
        blockFontStyleBtn.setOnClickListener(v -> showFontPickerDialog(pendingBlockFontId, chosenId -> {
            pendingBlockFontId = chosenId;
            refreshBlockFontUi();
        }));
        styleRow.addView(blockFontStyleBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        blockBoldBtn = makePill("B", pendingBlockBold);
        blockBoldBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        blockBoldBtn.setOnClickListener(v -> {
            pendingBlockBold = !pendingBlockBold;
            refreshBlockFontUi();
        });
        LinearLayout.LayoutParams bLp = gap(4);
        bLp.setMarginStart(dp(6));
        styleRow.addView(blockBoldBtn, bLp);

        blockItalicBtn = makePill("I", pendingBlockItalic);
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

        TextView minus = makePill("−", false);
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

        TextView plus = makePill("+", false);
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

        TextView cancel = makePill("Cancel", false);
        cancel.setOnClickListener(v -> hideTextPrompt());
        actions.addView(cancel, gap(6));

        textPromptActionBtn = makePill("Add", true);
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
        actions.addView(textPromptActionBtn);
        bar.addView(actions, alp);
        refreshBlockFontUi();
        return bar;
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
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            list.addView(row, rlp);
        }
        dialog.show();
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
            if (target == penMenu) refreshPenMenuUi();
            if (target == inkToTextMenu) refreshPackStatusUi();
            if (target == eraserMenu) refreshEraserMenuUi();
            target.setVisibility(View.VISIBLE);
        }
    }

    private LinearLayout buildMarginsMenu() {
        LinearLayout pop = new LinearLayout(this);
        pop.setOrientation(LinearLayout.VERTICAL);
        pop.setBackground(makeRounded(palette.card, dp(20), palette.border, dp(1)));
        pop.setElevation(dp(16));
        pop.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView title = new TextView(this);
        title.setText("Expand Page Margins");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        pop.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        rlp.bottomMargin = dp(8);

        TextView lBtn = makePill("L: " + Math.round(pdfEntry.marginLeftPct * 100) + "%", pdfEntry.marginLeftPct > 0f);
        TextView rBtn = makePill("R: " + Math.round(pdfEntry.marginRightPct * 100) + "%", pdfEntry.marginRightPct > 0f);
        TextView tBtn = makePill("T: " + Math.round(pdfEntry.marginTopPct * 100) + "%", pdfEntry.marginTopPct > 0f);
        TextView bBtn = makePill("B: " + Math.round(pdfEntry.marginBottomPct * 100) + "%", pdfEntry.marginBottomPct > 0f);

        lBtn.setOnClickListener(v -> {
            pdfEntry.marginLeftPct = nextMarginPct(pdfEntry.marginLeftPct);
            applyMarginsAndStyle(lBtn, "L", pdfEntry.marginLeftPct);
        });
        rBtn.setOnClickListener(v -> {
            pdfEntry.marginRightPct = nextMarginPct(pdfEntry.marginRightPct);
            applyMarginsAndStyle(rBtn, "R", pdfEntry.marginRightPct);
        });
        tBtn.setOnClickListener(v -> {
            pdfEntry.marginTopPct = nextMarginPct(pdfEntry.marginTopPct);
            applyMarginsAndStyle(tBtn, "T", pdfEntry.marginTopPct);
        });
        bBtn.setOnClickListener(v -> {
            pdfEntry.marginBottomPct = nextMarginPct(pdfEntry.marginBottomPct);
            applyMarginsAndStyle(bBtn, "B", pdfEntry.marginBottomPct);
        });

        row.addView(lBtn, gap(5));
        row.addView(rBtn, gap(5));
        row.addView(tBtn, gap(5));
        row.addView(bBtn);
        pop.addView(row, rlp);

        LinearLayout optRow = new LinearLayout(this);
        optRow.setOrientation(LinearLayout.HORIZONTAL);
        optRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView ruledToggle = makePill(pdfEntry.marginRuled ? "Ruled Lines" : "Plain Margin", pdfEntry.marginRuled);
        ruledToggle.setOnClickListener(v -> {
            pdfEntry.marginRuled = !pdfEntry.marginRuled;
            ruledToggle.setText(pdfEntry.marginRuled ? "Ruled Lines" : "Plain Margin");
            ruledToggle.setTextColor(pdfEntry.marginRuled ? palette.activePillText : palette.textPrimary);
            ruledToggle.setBackground(makeRounded(
                    pdfEntry.marginRuled ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
            sketchView.setPdfMargins(pdfEntry.marginLeftPct, pdfEntry.marginTopPct,
                    pdfEntry.marginRightPct, pdfEntry.marginBottomPct, pdfEntry.marginRuled);
            scheduleAutoSave();
        });
        optRow.addView(ruledToggle, gap(8));

        TextView resetBtn = makePill("Reset", false);
        resetBtn.setOnClickListener(v -> {
            pdfEntry.marginLeftPct = 0f;
            pdfEntry.marginTopPct = 0f;
            pdfEntry.marginRightPct = 0f;
            pdfEntry.marginBottomPct = 0f;
            applyMarginsAndStyle(lBtn, "L", 0f);
            applyMarginsAndStyle(rBtn, "R", 0f);
            applyMarginsAndStyle(tBtn, "T", 0f);
            applyMarginsAndStyle(bBtn, "B", 0f);
            closePopovers();
        });
        optRow.addView(resetBtn);
        pop.addView(optRow);
        return pop;
    }

    private float nextMarginPct(float cur) {
        if (cur < 0.1f) return 0.25f;
        if (cur < 0.4f) return 0.50f;
        return 0f;
    }

    private void applyMarginsAndStyle(TextView chip, String side, float pct) {
        boolean active = pct > 0.001f;
        chip.setText(side + ": " + Math.round(pct * 100) + "%");
        chip.setTextColor(active ? palette.activePillText : palette.textPrimary);
        chip.setBackground(makeRounded(active ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
        sketchView.setPdfMargins(pdfEntry.marginLeftPct, pdfEntry.marginTopPct,
                pdfEntry.marginRightPct, pdfEntry.marginBottomPct, pdfEntry.marginRuled);
        refreshPageChrome();
        scheduleAutoSave();
    }

    private FrameLayout buildCropOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xE01E160D);
        overlay.setClickable(true);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(18), dp(20), dp(18), dp(20));
        sheet.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("Crop Reading View");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        title.setTextColor(ThemePalette.CREAM);
        sheet.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Drag edges to trim white textbook borders (non-destructive)");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        hint.setTextColor(ThemePalette.CHAMPAGNE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(4);
        hlp.bottomMargin = dp(12);
        sheet.addView(hint, hlp);

        cropOverlayView = new CropOverlayView(this);
        sheet.addView(cropOverlayView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(14);

        TextView cancel = makePill("Cancel", false);
        cancel.setOnClickListener(v -> overlay.setVisibility(View.GONE));
        actions.addView(cancel, gap(8));

        TextView reset = makePill("Reset Full Page", false);
        reset.setOnClickListener(v -> {
            pdfEntry.cropLeft = 0f;
            pdfEntry.cropTop = 0f;
            pdfEntry.cropRight = 1f;
            pdfEntry.cropBottom = 1f;
            sketchView.setPdfCropRect(0f, 0f, 1f, 1f);
            refreshPageChrome();
            scheduleAutoSave();
            overlay.setVisibility(View.GONE);
        });
        actions.addView(reset, gap(8));

        TextView apply = makePill("Apply Crop", true);
        apply.setOnClickListener(v -> {
            pdfEntry.cropLeft = cropOverlayView.cropL;
            pdfEntry.cropTop = cropOverlayView.cropT;
            pdfEntry.cropRight = cropOverlayView.cropR;
            pdfEntry.cropBottom = cropOverlayView.cropB;
            sketchView.setPdfCropRect(pdfEntry.cropLeft, pdfEntry.cropTop,
                    pdfEntry.cropRight, pdfEntry.cropBottom);
            refreshPageChrome();
            scheduleAutoSave();
            overlay.setVisibility(View.GONE);
        });
        actions.addView(apply);

        sheet.addView(actions, alp);
        overlay.addView(sheet, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return overlay;
    }

    private void openCropOverlay() {
        if (activeCachedPage == null || activeCachedPage.bitmap == null || activeCachedPage.bitmap.isRecycled()) {
            Toast.makeText(this, "Open a PDF page to crop", Toast.LENGTH_SHORT).show();
            return;
        }
        closePopovers();
        cropOverlayView.setState(activeCachedPage.bitmap,
                pdfEntry.cropLeft, pdfEntry.cropTop, pdfEntry.cropRight, pdfEntry.cropBottom);
        cropOverlay.setVisibility(View.VISIBLE);
    }

    private final class CropOverlayView extends View {
        private Bitmap previewBmp;
        float cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f;
        private final RectF imgRect = new RectF();
        private final Paint dimPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int dragEdge = 0; // 1=L, 2=T, 3=R, 4=B

        CropOverlayView(Context ctx) {
            super(ctx);
            dimPaint.setColor(0x99000000);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(2));
            borderPaint.setColor(ThemePalette.CHAMPAGNE);
            handlePaint.setStyle(Paint.Style.FILL);
            handlePaint.setColor(ThemePalette.CREAM);
        }

        void setState(Bitmap bmp, float l, float t, float r, float b) {
            this.previewBmp = bmp;
            this.cropL = l;
            this.cropT = t;
            this.cropR = r;
            this.cropB = b;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (previewBmp == null || previewBmp.isRecycled()) return;
            float vw = getWidth(), vh = getHeight();
            float scale = Math.min(vw / previewBmp.getWidth(), vh / previewBmp.getHeight());
            float dw = previewBmp.getWidth() * scale;
            float dh = previewBmp.getHeight() * scale;
            float ox = (vw - dw) * 0.5f;
            float oy = (vh - dh) * 0.5f;
            imgRect.set(ox, oy, ox + dw, oy + dh);
            c.drawBitmap(previewBmp, null, imgRect, null);

            float cl = ox + dw * cropL;
            float ct = oy + dh * cropT;
            float cr = ox + dw * cropR;
            float cb = oy + dh * cropB;

            c.drawRect(ox, oy, ox + dw, ct, dimPaint);
            c.drawRect(ox, cb, ox + dw, oy + dh, dimPaint);
            c.drawRect(ox, ct, cl, cb, dimPaint);
            c.drawRect(cr, ct, ox + dw, cb, dimPaint);
            c.drawRect(cl, ct, cr, cb, borderPaint);

            float hr = dp(9);
            c.drawCircle(cl, (ct + cb) * 0.5f, hr, handlePaint);
            c.drawCircle(cr, (ct + cb) * 0.5f, hr, handlePaint);
            c.drawCircle((cl + cr) * 0.5f, ct, hr, handlePaint);
            c.drawCircle((cl + cr) * 0.5f, cb, hr, handlePaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (imgRect.isEmpty()) return false;
            float x = e.getX(), y = e.getY();
            float cl = imgRect.left + imgRect.width() * cropL;
            float ct = imgRect.top + imgRect.height() * cropT;
            float cr = imgRect.left + imgRect.width() * cropR;
            float cb = imgRect.top + imgRect.height() * cropB;
            float tol = dp(30);

            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                float dL = Math.abs(x - cl);
                float dR = Math.abs(x - cr);
                float dT = Math.abs(y - ct);
                float dB = Math.abs(y - cb);
                float min = Math.min(Math.min(dL, dR), Math.min(dT, dB));
                if (min > tol) { dragEdge = 0; return true; }
                if (min == dL) dragEdge = 1;
                else if (min == dT) dragEdge = 2;
                else if (min == dR) dragEdge = 3;
                else dragEdge = 4;
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && dragEdge != 0) {
                float nx = (x - imgRect.left) / Math.max(1f, imgRect.width());
                float ny = (y - imgRect.top) / Math.max(1f, imgRect.height());
                if (dragEdge == 1) cropL = Math.max(0f, Math.min(0.45f, nx));
                else if (dragEdge == 2) cropT = Math.max(0f, Math.min(0.45f, ny));
                else if (dragEdge == 3) cropR = Math.max(0.55f, Math.min(1f, nx));
                else if (dragEdge == 4) cropB = Math.max(0.55f, Math.min(1f, ny));
                invalidate();
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                dragEdge = 0;
            }
            return true;
        }
    }

    private void closePopovers() {
        if (penStudioPopover != null) penStudioPopover.setVisibility(View.GONE);
        if (moreMenu != null) moreMenu.setVisibility(View.GONE);
        colorStudio.setVisibility(View.GONE);
        if (penMenu != null) penMenu.setVisibility(View.GONE);
        inkToTextMenu.setVisibility(View.GONE);
        if (marginsMenu != null) marginsMenu.setVisibility(View.GONE);
        if (eraserMenu != null) eraserMenu.setVisibility(View.GONE);
        if (stickerDrawer != null) stickerDrawer.setVisibility(View.GONE);
    }

    private boolean isAnyPopoverOpen() {
        return (penStudioPopover != null && penStudioPopover.getVisibility() == View.VISIBLE)
                || (moreMenu != null && moreMenu.getVisibility() == View.VISIBLE)
                || colorStudio.getVisibility() == View.VISIBLE
                || (penMenu != null && penMenu.getVisibility() == View.VISIBLE)
                || inkToTextMenu.getVisibility() == View.VISIBLE
                || (marginsMenu != null && marginsMenu.getVisibility() == View.VISIBLE)
                || (eraserMenu != null && eraserMenu.getVisibility() == View.VISIBLE)
                || (stickerDrawer != null && stickerDrawer.getVisibility() == View.VISIBLE);
    }

    private void refreshToolbarState() {
        SketchView.Tool t = sketchView.getTool();

        readModePill.setText(readMode ? "Read Mode" : "Annotate");
        readModePill.setTextColor(readMode ? palette.activePillText : palette.textPrimary);
        readModePill.setBackground(makeRounded(
                readMode ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        if (marginsBtn != null) {
            marginsBtn.setVisibility(prefs.isShowMarginTool() ? View.VISIBLE : View.GONE);
        }
        if (studioToolbar != null) {
            studioToolbar.setOptionalVisibility(
                    prefs.isShowLassoTool(), prefs.isShowStickerTool(), prefs.isShowWriteTextTool());
            studioToolbar.refreshToolState(readMode ? SketchView.Tool.HAND : t);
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

    private void closePdfResources() {
        if (sketchView != null) sketchView.setUnderlayBitmap(null, 0f, 0f);
        activeCachedPage = null;
        if (pageCache != null) {
            pageCache.evictAll();
        }
        synchronized (rendererLock) {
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
        lp.bottomMargin = dp(12);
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
