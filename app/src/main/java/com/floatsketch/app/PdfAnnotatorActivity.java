package com.floatsketch.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Built-in PDF Reader & Annotator powered by android.graphics.pdf.PdfRenderer
 * and android.graphics.pdf.PdfDocument. Supports Read vs Annotate mode,
 * Chisel / Straight Underline highlights, margin pens, ML Kit handwriting-to-text,
 * per-page JSON persistence keyed by URI SHA-256 hash, and annotated PDF export
 * to Documents/FloatSketch.
 */
public class PdfAnnotatorActivity extends Activity {

    public static final String EXTRA_PDF_URI = "extra_pdf_uri";

    private BubblePrefs prefs;
    private ThemePalette palette;

    private Uri pdfUri;
    private String pdfUriString;
    private String pdfTitle = "PDF Document";
    private ParcelFileDescriptor pfd;
    private PdfRenderer pdfRenderer;
    private Bitmap currentRenderedPage;
    private int currentPageIndex = 0;
    private int pageCount = 0;
    private boolean readMode = false;

    private SketchView sketchView;
    private TextView titleView;
    private TextView pageIndicator;
    private TextView readModePill;
    private ColorStudioView colorStudio;
    private LinearLayout ocrBar;
    private TextView ocrTextView;
    private String lastOcrText = "";

    private IconGlyphView penBtn;
    private IconGlyphView hlBtn;
    private IconGlyphView underlineBtn;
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

        String uriStr = getIntent().getStringExtra(EXTRA_PDF_URI);
        if (uriStr == null || uriStr.isEmpty()) {
            Toast.makeText(this, "No PDF selected", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        pdfUriString = uriStr;
        pdfUri = Uri.parse(uriStr);
        pdfTitle = queryDisplayName(pdfUri);
        LibraryStore.recordRecentPdf(this, pdfUriString, pdfTitle);

        View root = buildUi();
        root.setFilterTouchesWhenObscured(true);
        setContentView(root);

        if (!openPdfRenderer()) {
            Toast.makeText(this, "Could not open PDF", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        renderPage(0);
        refreshToolbarState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveCurrentPageAnnotations();
    }

    @Override
    protected void onDestroy() {
        closePdfResources();
        super.onDestroy();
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

        // Top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(palette.card);
        top.setPadding(dp(8), dp(8), dp(10), dp(8));

        IconGlyphView back = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Back", 36);
        back.setOnClickListener(v -> finish());
        top.addView(back);

        titleView = new TextView(this);
        titleView.setText(pdfTitle);
        titleView.setTypeface(Typeface.SERIF, Typeface.BOLD);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        titleView.setTextColor(palette.textPrimary);
        titleView.setSingleLine(true);
        top.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        IconGlyphView prev = makeIcon(IconGlyphView.Glyph.CHEVRON_LEFT, "Previous page", 30);
        prev.setOnClickListener(v -> switchPage(currentPageIndex - 1));
        top.addView(prev);

        pageIndicator = new TextView(this);
        pageIndicator.setText("0 / 0");
        pageIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        pageIndicator.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pageIndicator.setTextColor(palette.textPrimary);
        pageIndicator.setPadding(dp(4), 0, dp(4), 0);
        top.addView(pageIndicator);

        IconGlyphView next = makeIcon(IconGlyphView.Glyph.CHEVRON_RIGHT, "Next page", 30);
        next.setOnClickListener(v -> switchPage(currentPageIndex + 1));
        top.addView(next);

        column.addView(top);

        // PDF + Annotation canvas stage
        FrameLayout stage = new FrameLayout(this);
        sketchView = new SketchView(this);
        sketchView.setPdfPageMode(true);
        sketchView.setPenEngine(SketchView.PenEngine.BALLPOINT);
        sketchView.setHighlighterEngine(SketchView.HighlighterEngine.CHISEL);
        sketchView.setInkColor(0xFF342617);
        sketchView.setPalmGuardEnabled(prefs.isPalmGuardEnabled());
        sketchView.setOnHistoryChangeListener((canUndo, canRedo) -> {
            if (undoBtn != null) { undoBtn.setEnabled(canUndo); undoBtn.setAlpha(canUndo ? 1f : 0.35f); }
            if (redoBtn != null) { redoBtn.setEnabled(canRedo); redoBtn.setAlpha(canRedo ? 1f : 0.35f); }
        });
        stage.addView(sketchView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        colorStudio = new ColorStudioView(this, prefs, palette, sketchView.getCurrentInkColor(), col -> {
            sketchView.setInkColor(col);
            updateColorDot();
        });
        colorStudio.setVisibility(View.GONE);
        FrameLayout.LayoutParams csLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        csLp.bottomMargin = dp(10);
        stage.addView(colorStudio, csLp);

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

        readModePill = new TextView(this);
        readModePill.setText("Annotate");
        readModePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        readModePill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        readModePill.setPadding(dp(11), dp(7), dp(11), dp(7));
        readModePill.setOnClickListener(v -> toggleReadMode());
        row.addView(readModePill, gap(6));

        penBtn = makeIcon(IconGlyphView.Glyph.PEN, "Margin pen", 34);
        penBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.PEN, null));
        row.addView(penBtn, gap(3));

        hlBtn = makeIcon(IconGlyphView.Glyph.HIGHLIGHTER, "Chisel highlighter", 34);
        hlBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.HIGHLIGHTER,
                SketchView.HighlighterEngine.CHISEL));
        row.addView(hlBtn, gap(3));

        underlineBtn = makeIcon(IconGlyphView.Glyph.LINE, "Straight underline highlighter", 34);
        underlineBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.HIGHLIGHTER,
                SketchView.HighlighterEngine.STRAIGHT_UNDERLINE));
        row.addView(underlineBtn, gap(3));

        eraserBtn = makeIcon(IconGlyphView.Glyph.ERASER, "Eraser", 34);
        eraserBtn.setOnClickListener(v -> selectAnnotateTool(SketchView.Tool.ERASER, null));
        row.addView(eraserBtn, gap(3));

        IconGlyphView ocrBtn = makeIcon(IconGlyphView.Glyph.WRITE_TEXT, "Convert margin notes to text", 34);
        ocrBtn.setOnClickListener(v -> runHandwritingToText());
        row.addView(ocrBtn, gap(3));

        FrameLayout colorWrap = new FrameLayout(this);
        colorWrap.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        colorDot = new View(this);
        colorWrap.addView(colorDot, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        colorWrap.setOnClickListener(v -> colorStudio.setVisibility(
                colorStudio.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        row.addView(colorWrap, gap(3));

        undoBtn = makeIcon(IconGlyphView.Glyph.UNDO, "Undo", 32);
        undoBtn.setOnClickListener(v -> sketchView.undo());
        row.addView(undoBtn, gap(2));

        redoBtn = makeIcon(IconGlyphView.Glyph.REDO, "Redo", 32);
        redoBtn.setOnClickListener(v -> sketchView.redo());
        row.addView(redoBtn, gap(4));

        IconGlyphView exportBtn = makeIcon(IconGlyphView.Glyph.EXPORT_PDF, "Export Annotated PDF", 36);
        exportBtn.setPrimaryPill(true);
        exportBtn.setAccentColor(palette.activePillBg);
        exportBtn.setActiveIconColor(palette.activePillText);
        exportBtn.setOnClickListener(v -> exportAnnotatedPdf());
        row.addView(exportBtn, gap(0));

        scroll.addView(row);
        column.addView(scroll);
        root.addView(column);
        return root;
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

        TextView replace = makePill("Replace", true);
        replace.setOnClickListener(v -> {
            sketchView.replacePenStrokesWithText(lastOcrText);
            ocrBar.setVisibility(View.GONE);
        });
        actions.addView(replace);

        bar.addView(actions, alp);
        return bar;
    }

    private void selectAnnotateTool(SketchView.Tool tool, SketchView.HighlighterEngine hlEngine) {
        readMode = false;
        colorStudio.setVisibility(View.GONE);
        sketchView.setTool(tool);
        if (hlEngine != null) {
            sketchView.setHighlighterEngine(hlEngine);
        }
        refreshToolbarState();
    }

    private void toggleReadMode() {
        readMode = !readMode;
        colorStudio.setVisibility(View.GONE);
        sketchView.setTool(readMode ? SketchView.Tool.HAND : SketchView.Tool.PEN);
        refreshToolbarState();
    }

    private void runHandwritingToText() {
        if (!sketchView.hasPenStrokes()) {
            Toast.makeText(this, "Write a margin note with the pen first", Toast.LENGTH_SHORT).show();
            return;
        }
        HandwritingEngine.recognize(this, sketchView.buildMlKitInk(), prefs.isOfflineMode(),
                new HandwritingEngine.Callback() {
                    @Override
                    public void onDownloading(String statusMessage) {
                        Toast.makeText(PdfAnnotatorActivity.this, statusMessage, Toast.LENGTH_LONG).show();
                    }

                    @Override
                    public void onResult(String recognizedText) {
                        lastOcrText = recognizedText;
                        ocrTextView.setText(recognizedText);
                        ocrBar.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onError(String message) {
                        Toast.makeText(PdfAnnotatorActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private boolean openPdfRenderer() {
        try {
            pfd = getContentResolver().openFileDescriptor(pdfUri, "r");
            if (pfd == null) return false;
            pdfRenderer = new PdfRenderer(pfd);
            pageCount = pdfRenderer.getPageCount();
            return pageCount > 0;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private void switchPage(int target) {
        if (pdfRenderer == null || target < 0 || target >= pageCount || target == currentPageIndex) return;
        saveCurrentPageAnnotations();
        renderPage(target);
    }

    private void renderPage(int pageIndex) {
        if (pdfRenderer == null || pageIndex < 0 || pageIndex >= pageCount) return;
        currentPageIndex = pageIndex;

        PdfRenderer.Page page = pdfRenderer.openPage(pageIndex);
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

            JSONObject saved = LibraryStore.loadPdfPageAnnotations(this, pdfUriString, pageIndex);
            sketchView.loadFromJson(saved);
            pageIndicator.setText((pageIndex + 1) + " / " + pageCount);
        } finally {
            page.close();
        }
    }

    private void saveCurrentPageAnnotations() {
        if (pdfUriString == null || sketchView == null) return;
        LibraryStore.savePdfPageAnnotations(this, pdfUriString, currentPageIndex, sketchView.toJson());
    }

    private void exportAnnotatedPdf() {
        if (pdfRenderer == null) return;
        saveCurrentPageAnnotations();
        Toast.makeText(this, "Exporting annotated PDF…", Toast.LENGTH_SHORT).show();

        PdfDocument doc = new PdfDocument();
        SketchView scratch = new SketchView(this);
        scratch.setPdfPageMode(true);

        try {
            for (int i = 0; i < pageCount; i++) {
                PdfRenderer.Page src = pdfRenderer.openPage(i);
                int pw = src.getWidth();
                int ph = src.getHeight();

                Bitmap pageBmp = Bitmap.createBitmap(pw * 2, ph * 2, Bitmap.Config.ARGB_8888);
                pageBmp.eraseColor(Color.WHITE);
                src.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                src.close();

                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create();
                PdfDocument.Page dst = doc.startPage(info);
                Canvas c = dst.getCanvas();
                c.drawBitmap(pageBmp, null, new android.graphics.Rect(0, 0, pw, ph), null);
                pageBmp.recycle();

                JSONObject pageAnn = LibraryStore.loadPdfPageAnnotations(this, pdfUriString, i);
                if (pageAnn != null) {
                    scratch.loadFromJson(pageAnn);
                    scratch.renderAnnotationsOntoCanvas(c, 1f, 1f);
                }
                doc.finishPage(dst);
            }

            String outName = "FloatSketch_" + System.currentTimeMillis() + ".pdf";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, outName);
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
                    Toast.makeText(this, "Saved to Documents/FloatSketch", Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "Export failed", Toast.LENGTH_SHORT).show();
                }
            } else {
                File dir = ScreenCaptureService.prepareCleanSketchDir(this);
                if (dir != null) {
                    File outFile = new File(dir, outName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        doc.writeTo(fos);
                    }
                    Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", outFile);
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("application/pdf");
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, "Export annotated PDF"));
                }
            }
        } catch (IOException | RuntimeException e) {
            Toast.makeText(this, "Could not export PDF", Toast.LENGTH_SHORT).show();
        } finally {
            doc.close();
        }
    }

    private void refreshToolbarState() {
        SketchView.Tool t = sketchView.getTool();
        SketchView.HighlighterEngine he = sketchView.getHighlighterEngine();

        readModePill.setText(readMode ? "Read Mode" : "Annotate");
        readModePill.setTextColor(readMode ? palette.activePillText : palette.textPrimary);
        readModePill.setBackground(makeRounded(
                readMode ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));

        penBtn.setActive(!readMode && t == SketchView.Tool.PEN);
        hlBtn.setActive(!readMode && t == SketchView.Tool.HIGHLIGHTER
                && he != SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
        underlineBtn.setActive(!readMode && t == SketchView.Tool.HIGHLIGHTER
                && he == SketchView.HighlighterEngine.STRAIGHT_UNDERLINE);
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

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "PDF Document";
    }

    private void closePdfResources() {
        if (sketchView != null) {
            sketchView.setUnderlayBitmap(null, 0f, 0f);
        }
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
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        return tv;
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
