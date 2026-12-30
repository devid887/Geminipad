package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Local permanent storage for FloatSketch v5.0.1:
 * - Multi-page notebooks (filesDir/notebooks/<id>/notebook.json + thumb.png)
 *   including full-page editable text documents and drawn strokes.
 * - Permanently imported PDFs (filesDir/pdfs/<uuid>.pdf + <uuid>_cover.png +
 *   <uuid>_annotations.json + index.json) with bookmarks & inserted note pages.
 */
public final class LibraryStore {

    private static final String NOTEBOOKS_DIR = "notebooks";
    private static final String PDFS_DIR = "pdfs";
    private static final String PDF_INDEX_FILE = "index.json";

    public static final String[] SUBJECTS = new String[] {
            "General", "Physics", "Chemistry", "Math", "Biology"
    };

    public static final String[] SPINE_COLORS = new String[] {
            "#4B6B56", // Sage
            "#A65D3F", // Terracotta
            "#765A40", // Khaki
            "#4C5B6E", // Slate
            "#342617"  // Espresso
    };

    public static final String[] SPINE_NAMES = new String[] {
            "Sage", "Terracotta", "Khaki", "Slate", "Espresso"
    };

    public static final class NotebookMeta {
        public final String id;
        public final String title;
        public final int pageCount;
        public final long updatedAt;
        public final File thumbFile;
        public final String subject;
        public final String spineColorHex;
        public final boolean pinned;
        public final String snippet;

        NotebookMeta(String id, String title, int pageCount, long updatedAt, File thumbFile,
                     String subject, String spineColorHex, boolean pinned, String snippet) {
            this.id = id;
            this.title = title;
            this.pageCount = pageCount;
            this.updatedAt = updatedAt;
            this.thumbFile = thumbFile;
            this.subject = (subject != null && !subject.isEmpty()) ? subject : "General";
            this.spineColorHex = (spineColorHex != null && !spineColorHex.isEmpty()) ? spineColorHex : "#765A40";
            this.pinned = pinned;
            this.snippet = (snippet != null) ? snippet : "";
        }
    }

    public static final class InsertedNotePage {
        public final String id;
        public final int afterPdfPage; // -1 means before page 0; 0 means after PDF page 0
        public String boardMode;
        public String boardPattern;

        public InsertedNotePage(String id, int afterPdfPage, String boardMode, String boardPattern) {
            this.id = id;
            this.afterPdfPage = afterPdfPage;
            this.boardMode = boardMode != null ? boardMode : BubblePrefs.BoardMode.WARM_PAPER.name();
            this.boardPattern = boardPattern != null ? boardPattern : BubblePrefs.BoardPattern.RULED.name();
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("afterPdfPage", afterPdfPage);
                o.put("boardMode", boardMode);
                o.put("boardPattern", boardPattern);
            } catch (JSONException ignored) {
            }
            return o;
        }

        public static InsertedNotePage fromJson(JSONObject o) {
            return new InsertedNotePage(
                    o.optString("id", "note_" + System.nanoTime()),
                    o.optInt("afterPdfPage", 0),
                    o.optString("boardMode", BubblePrefs.BoardMode.WARM_PAPER.name()),
                    o.optString("boardPattern", BubblePrefs.BoardPattern.RULED.name())
            );
        }
    }

    public static final class PdfEntry {
        public final String id;
        public String title;
        public final String localPath;
        public final String coverPath;
        public int pageCount;
        public int lastPageIndex;
        public final List<Integer> bookmarks;
        public final List<InsertedNotePage> insertedNotePages;
        public String readingMode;
        public float marginLeftPct;
        public float marginTopPct;
        public float marginRightPct;
        public float marginBottomPct;
        public boolean marginRuled;
        public float cropLeft;
        public float cropTop;
        public float cropRight;
        public float cropBottom;
        public String subject;
        public String spineColorHex;
        public boolean pinned;
        public long updatedAt;

        public PdfEntry(String id, String title, String localPath, String coverPath,
                        int pageCount, int lastPageIndex,
                        List<Integer> bookmarks,
                        List<InsertedNotePage> insertedNotePages,
                        long updatedAt) {
            this.id = id;
            this.title = title;
            this.localPath = localPath;
            this.coverPath = coverPath;
            this.pageCount = pageCount;
            this.lastPageIndex = lastPageIndex;
            this.bookmarks = bookmarks != null ? bookmarks : new ArrayList<>();
            this.insertedNotePages = insertedNotePages != null ? insertedNotePages : new ArrayList<>();
            this.readingMode = SmartDarkFilter.Mode.ORIGINAL.name();
            this.marginLeftPct = 0f;
            this.marginTopPct = 0f;
            this.marginRightPct = 0f;
            this.marginBottomPct = 0f;
            this.marginRuled = true;
            this.cropLeft = 0f;
            this.cropTop = 0f;
            this.cropRight = 1f;
            this.cropBottom = 1f;
            this.subject = "General";
            this.spineColorHex = "#4C5B6E";
            this.pinned = false;
            this.updatedAt = updatedAt;
        }

        public boolean hasMargins() {
            return marginLeftPct > 0.001f || marginTopPct > 0.001f
                    || marginRightPct > 0.001f || marginBottomPct > 0.001f;
        }

        public boolean hasCrop() {
            return cropLeft > 0.005f || cropTop > 0.005f
                    || cropRight < 0.995f || cropBottom < 0.995f;
        }

        public int getTotalVirtualPages() {
            return pageCount + insertedNotePages.size();
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
                o.put("localPath", localPath);
                o.put("coverPath", coverPath != null ? coverPath : "");
                o.put("pageCount", pageCount);
                o.put("lastPageIndex", lastPageIndex);
                o.put("readingMode", readingMode != null ? readingMode : SmartDarkFilter.Mode.ORIGINAL.name());
                o.put("marginLeftPct", marginLeftPct);
                o.put("marginTopPct", marginTopPct);
                o.put("marginRightPct", marginRightPct);
                o.put("marginBottomPct", marginBottomPct);
                o.put("marginRuled", marginRuled);
                o.put("cropLeft", cropLeft);
                o.put("cropTop", cropTop);
                o.put("cropRight", cropRight);
                o.put("cropBottom", cropBottom);
                o.put("subject", subject != null ? subject : "General");
                o.put("spineColorHex", spineColorHex != null ? spineColorHex : "#4C5B6E");
                o.put("pinned", pinned);
                o.put("updatedAt", updatedAt);
                JSONArray bmArr = new JSONArray();
                for (Integer bm : bookmarks) {
                    bmArr.put(bm);
                }
                o.put("bookmarks", bmArr);
                JSONArray npArr = new JSONArray();
                for (InsertedNotePage np : insertedNotePages) {
                    npArr.put(np.toJson());
                }
                o.put("insertedNotePages", npArr);
            } catch (JSONException ignored) {
            }
            return o;
        }

        public static PdfEntry fromJson(JSONObject o) {
            List<Integer> bms = new ArrayList<>();
            JSONArray bmArr = o.optJSONArray("bookmarks");
            if (bmArr != null) {
                for (int i = 0; i < bmArr.length(); i++) {
                    bms.add(bmArr.optInt(i));
                }
            }
            List<InsertedNotePage> nps = new ArrayList<>();
            JSONArray npArr = o.optJSONArray("insertedNotePages");
            if (npArr != null) {
                for (int i = 0; i < npArr.length(); i++) {
                    JSONObject no = npArr.optJSONObject(i);
                    if (no != null) nps.add(InsertedNotePage.fromJson(no));
                }
            }
            PdfEntry e = new PdfEntry(
                    o.optString("id"),
                    o.optString("title", "PDF Document"),
                    o.optString("localPath"),
                    o.optString("coverPath", null),
                    o.optInt("pageCount", 0),
                    o.optInt("lastPageIndex", 0),
                    bms,
                    nps,
                    o.optLong("updatedAt", 0L)
            );
            e.readingMode = o.optString("readingMode", SmartDarkFilter.Mode.ORIGINAL.name());
            e.marginLeftPct = (float) o.optDouble("marginLeftPct", 0.0);
            e.marginTopPct = (float) o.optDouble("marginTopPct", 0.0);
            e.marginRightPct = (float) o.optDouble("marginRightPct", 0.0);
            e.marginBottomPct = (float) o.optDouble("marginBottomPct", 0.0);
            e.marginRuled = o.optBoolean("marginRuled", true);
            e.cropLeft = (float) Math.max(0.0, Math.min(0.45, o.optDouble("cropLeft", 0.0)));
            e.cropTop = (float) Math.max(0.0, Math.min(0.45, o.optDouble("cropTop", 0.0)));
            e.cropRight = (float) Math.max(0.55, Math.min(1.0, o.optDouble("cropRight", 1.0)));
            e.cropBottom = (float) Math.max(0.55, Math.min(1.0, o.optDouble("cropBottom", 1.0)));
            e.subject = o.optString("subject", "General");
            e.spineColorHex = o.optString("spineColorHex", "#4C5B6E");
            e.pinned = o.optBoolean("pinned", false);
            return e;
        }
    }

    private LibraryStore() {
    }

    public static String createNotebookId() {
        return "nb_" + System.currentTimeMillis();
    }

    private static File getNotebooksRoot(Context context) {
        File dir = new File(context.getFilesDir(), NOTEBOOKS_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static File getNotebookDir(Context context, String id) {
        File dir = new File(getNotebooksRoot(context), id);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static File getPdfsRoot(Context context) {
        File dir = new File(context.getFilesDir(), PDFS_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    // ==================== NOTEBOOKS ====================

    public static synchronized List<NotebookMeta> listNotebooks(Context context) {
        List<NotebookMeta> results = new ArrayList<>();
        File[] dirs = getNotebooksRoot(context).listFiles();
        if (dirs == null) return results;
        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            File jsonFile = new File(dir, "notebook.json");
            if (!jsonFile.exists()) continue;
            try {
                JSONObject obj = new JSONObject(readFileText(jsonFile));
                String id = obj.optString("id", dir.getName());
                String title = obj.optString("title", "Untitled Note");
                JSONArray pages = obj.optJSONArray("pages");
                int pageCount = Math.max(1, pages != null ? pages.length() : 1);
                long updatedAt = obj.optLong("updatedAt", jsonFile.lastModified());
                String subject = obj.optString("subject", "General");
                String spineColor = obj.optString("spineColorHex", "#765A40");
                boolean pinned = obj.optBoolean("pinned", false);
                String snippet = extractSnippet(pages);
                File thumb = new File(dir, "thumb.png");
                results.add(new NotebookMeta(id, title, pageCount, updatedAt,
                        thumb.exists() ? thumb : null, subject, spineColor, pinned, snippet));
            } catch (JSONException | IOException ignored) {
            }
        }
        Collections.sort(results, Comparator.comparingLong((NotebookMeta m) -> m.updatedAt).reversed());
        return results;
    }

    private static String extractSnippet(JSONArray pages) {
        if (pages == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pages.length() && sb.length() < 120; i++) {
            JSONObject p = pages.optJSONObject(i);
            if (p == null) continue;
            String pt = p.optString("pageText", "").trim();
            if (!pt.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(pt.replace('\n', ' '));
            }
        }
        String out = sb.toString().trim();
        return out.length() > 140 ? out.substring(0, 140) + "…" : out;
    }

    public static synchronized JSONObject loadNotebook(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        File jsonFile = new File(new File(getNotebooksRoot(context), id), "notebook.json");
        if (!jsonFile.exists()) return null;
        try {
            return new JSONObject(readFileText(jsonFile));
        } catch (JSONException | IOException e) {
            return null;
        }
    }

    public static synchronized void saveNotebook(Context context, String id, String title,
                                                 JSONArray pagesArray, Bitmap thumbBitmap) {
        if (id == null || id.isEmpty() || pagesArray == null) return;
        File dir = getNotebookDir(context, id);
        JSONObject existing = loadNotebook(context, id);
        JSONObject root = new JSONObject();
        try {
            root.put("id", id);
            root.put("title", (title != null && !title.trim().isEmpty()) ? title.trim() : "Untitled Note");
            root.put("updatedAt", System.currentTimeMillis());
            root.put("subject", existing != null ? existing.optString("subject", "General") : "General");
            root.put("spineColorHex", existing != null ? existing.optString("spineColorHex", "#765A40") : "#765A40");
            root.put("pinned", existing != null && existing.optBoolean("pinned", false));
            root.put("pages", pagesArray);
            writeFileTextAtomic(new File(dir, "notebook.json"), root.toString());
        } catch (JSONException | IOException ignored) {
        }
        if (thumbBitmap != null && !thumbBitmap.isRecycled()) {
            File thumbFile = new File(dir, "thumb.png");
            try (FileOutputStream fos = new FileOutputStream(thumbFile)) {
                thumbBitmap.compress(Bitmap.CompressFormat.PNG, 85, fos);
            } catch (IOException ignored) {
            }
        }
    }

    public static synchronized void updateNotebookMeta(Context context, String id,
                                                       String subject, String spineColorHex, boolean pinned) {
        JSONObject existing = loadNotebook(context, id);
        if (existing == null) return;
        try {
            existing.put("subject", (subject != null && !subject.isEmpty()) ? subject : "General");
            existing.put("spineColorHex", (spineColorHex != null && !spineColorHex.isEmpty()) ? spineColorHex : "#765A40");
            existing.put("pinned", pinned);
            writeFileTextAtomic(new File(getNotebookDir(context, id), "notebook.json"), existing.toString());
        } catch (JSONException | IOException ignored) {
        }
    }

    public static synchronized void renameNotebook(Context context, String id, String newTitle) {
        JSONObject existing = loadNotebook(context, id);
        if (existing == null) return;
        String safe = (newTitle != null && !newTitle.trim().isEmpty()) ? newTitle.trim() : "Untitled Note";
        try {
            existing.put("title", safe);
            existing.put("updatedAt", System.currentTimeMillis());
            writeFileTextAtomic(new File(getNotebookDir(context, id), "notebook.json"), existing.toString());
        } catch (JSONException | IOException ignored) {
        }
    }

    public static synchronized void deleteNotebook(Context context, String id) {
        if (id == null || id.isEmpty()) return;
        File dir = new File(getNotebooksRoot(context), id);
        if (!dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File f : children) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    public static Bitmap loadThumbnail(File thumbFile) {
        if (thumbFile == null || !thumbFile.exists()) return null;
        return BitmapFactory.decodeFile(thumbFile.getAbsolutePath());
    }

    public static Bitmap loadThumbnail(String path) {
        if (path == null || path.isEmpty()) return null;
        return loadThumbnail(new File(path));
    }

    // ==================== PERMANENT LOCAL PDF LIBRARY ====================

    public static PdfEntry importPdfFromUri(Context context, Uri sourceUri, String displayName) {
        if (sourceUri == null) return null;
        String id = UUID.randomUUID().toString();
        File root = getPdfsRoot(context);
        File pdfFile = new File(root, id + ".pdf");
        File coverFile = new File(root, id + "_cover.png");

        try (InputStream in = context.getContentResolver().openInputStream(sourceUri);
             FileOutputStream out = new FileOutputStream(pdfFile)) {
            if (in == null) return null;
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (IOException | SecurityException e) {
            //noinspection ResultOfMethodCallIgnored
            pdfFile.delete();
            return null;
        }

        int pageCount = 0;
        String coverPath = null;
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(pfd)) {
            pageCount = renderer.getPageCount();
            if (pageCount > 0) {
                PdfRenderer.Page p0 = renderer.openPage(0);
                try {
                    int pw = Math.max(1, p0.getWidth());
                    int ph = Math.max(1, p0.getHeight());
                    float scale = 320f / Math.max(pw, ph);
                    int tw = Math.max(1, Math.round(pw * scale));
                    int th = Math.max(1, Math.round(ph * scale));
                    Bitmap bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    p0.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    try (FileOutputStream fos = new FileOutputStream(coverFile)) {
                        bmp.compress(Bitmap.CompressFormat.PNG, 85, fos);
                        coverPath = coverFile.getAbsolutePath();
                    } finally {
                        bmp.recycle();
                    }
                } finally {
                    p0.close();
                }
            }
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            pdfFile.delete();
            //noinspection ResultOfMethodCallIgnored
            coverFile.delete();
            return null;
        }

        String title = (displayName != null && !displayName.trim().isEmpty())
                ? displayName.trim()
                : "PDF Document";
        if (title.toLowerCase().endsWith(".pdf")) {
            title = title.substring(0, title.length() - 4).trim();
            if (title.isEmpty()) title = "PDF Document";
        }

        PdfEntry entry = new PdfEntry(
                id,
                title,
                pdfFile.getAbsolutePath(),
                coverPath,
                pageCount,
                0,
                new ArrayList<>(),
                new ArrayList<>(),
                System.currentTimeMillis()
        );
        savePdfEntry(context, entry);
        return entry;
    }

    public static synchronized List<PdfEntry> listSavedPdfs(Context context) {
        List<PdfEntry> list = new ArrayList<>();
        File indexFile = new File(getPdfsRoot(context), PDF_INDEX_FILE);
        if (!indexFile.exists()) return list;
        try {
            JSONArray arr = new JSONArray(readFileText(indexFile));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                PdfEntry e = PdfEntry.fromJson(o);
                if (e.localPath != null && new File(e.localPath).exists()) {
                    list.add(e);
                }
            }
        } catch (JSONException | IOException ignored) {
        }
        Collections.sort(list, Comparator.comparingLong((PdfEntry e) -> e.updatedAt).reversed());
        return list;
    }

    public static synchronized PdfEntry getPdfEntry(Context context, String id) {
        if (id == null || id.isEmpty()) return null;
        for (PdfEntry e : listSavedPdfs(context)) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    public static synchronized void savePdfEntry(Context context, PdfEntry entry) {
        if (entry == null || entry.id == null || entry.id.isEmpty()) return;
        entry.updatedAt = System.currentTimeMillis();
        List<PdfEntry> all = listSavedPdfs(context);
        all.removeIf(e -> entry.id.equals(e.id));
        all.add(0, entry);
        writePdfIndex(context, all);
    }

    public static synchronized void renamePdf(Context context, String id, String newTitle) {
        PdfEntry e = getPdfEntry(context, id);
        if (e == null) return;
        String safe = (newTitle != null && !newTitle.trim().isEmpty()) ? newTitle.trim() : "PDF Document";
        if (safe.toLowerCase().endsWith(".pdf")) {
            safe = safe.substring(0, safe.length() - 4).trim();
            if (safe.isEmpty()) safe = "PDF Document";
        }
        e.title = safe;
        savePdfEntry(context, e);
    }

    public static synchronized void updatePdfMeta(Context context, String id,
                                                  String subject, String spineColorHex, boolean pinned) {
        PdfEntry e = getPdfEntry(context, id);
        if (e == null) return;
        e.subject = (subject != null && !subject.isEmpty()) ? subject : "General";
        e.spineColorHex = (spineColorHex != null && !spineColorHex.isEmpty()) ? spineColorHex : "#4C5B6E";
        e.pinned = pinned;
        savePdfEntry(context, e);
    }

    public static synchronized void deletePdf(Context context, String id) {
        if (id == null || id.isEmpty()) return;
        List<PdfEntry> all = listSavedPdfs(context);
        PdfEntry target = null;
        for (PdfEntry e : all) {
            if (id.equals(e.id)) {
                target = e;
                break;
            }
        }
        all.removeIf(e -> id.equals(e.id));
        writePdfIndex(context, all);
        File root = getPdfsRoot(context);
        if (target != null && target.localPath != null) {
            //noinspection ResultOfMethodCallIgnored
            new File(target.localPath).delete();
        } else {
            //noinspection ResultOfMethodCallIgnored
            new File(root, id + ".pdf").delete();
        }
        //noinspection ResultOfMethodCallIgnored
        new File(root, id + "_cover.png").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(root, id + "_annotations.json").delete();
    }

    public static synchronized JSONObject loadPdfAnnotations(Context context, String pdfId) {
        if (pdfId == null || pdfId.isEmpty()) return new JSONObject();
        File file = new File(getPdfsRoot(context), pdfId + "_annotations.json");
        if (!file.exists()) return new JSONObject();
        try {
            return new JSONObject(readFileText(file));
        } catch (JSONException | IOException e) {
            return new JSONObject();
        }
    }

    public static synchronized void savePdfAnnotations(Context context, String pdfId, JSONObject allAnnotations) {
        if (pdfId == null || pdfId.isEmpty() || allAnnotations == null) return;
        File file = new File(getPdfsRoot(context), pdfId + "_annotations.json");
        try {
            writeFileTextAtomic(file, allAnnotations.toString());
        } catch (IOException ignored) {
        }
    }

    private static void writePdfIndex(Context context, List<PdfEntry> list) {
        JSONArray arr = new JSONArray();
        for (PdfEntry e : list) {
            arr.put(e.toJson());
        }
        try {
            writeFileTextAtomic(new File(getPdfsRoot(context), PDF_INDEX_FILE), arr.toString());
        } catch (IOException ignored) {
        }
    }

    private static String readFileText(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static void writeFileTextAtomic(File target, String content) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
