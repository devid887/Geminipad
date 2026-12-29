package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Local JSON persistence for multi-page editorial notebooks (filesDir/notebooks/)
 * and per-page PDF annotations keyed by SHA-256 URI hash (filesDir/pdf_notes/).
 */
public final class LibraryStore {

    private static final String NOTEBOOKS_DIR = "notebooks";
    private static final String PDF_NOTES_DIR = "pdf_notes";
    private static final String RECENT_PDFS_FILE = "recent_pdfs.json";
    private static final int MAX_RECENT_PDFS = 16;

    public static final class NotebookMeta {
        public final String id;
        public final String title;
        public final int pageCount;
        public final long updatedAt;
        public final File thumbFile;

        NotebookMeta(String id, String title, int pageCount, long updatedAt, File thumbFile) {
            this.id = id;
            this.title = title;
            this.pageCount = pageCount;
            this.updatedAt = updatedAt;
            this.thumbFile = thumbFile;
        }
    }

    public static final class RecentPdf {
        public final String uriString;
        public final String title;
        public final long openedAt;

        RecentPdf(String uriString, String title, long openedAt) {
            this.uriString = uriString;
            this.title = title;
            this.openedAt = openedAt;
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

    private static File getPdfNotesRoot(Context context) {
        File dir = new File(context.getFilesDir(), PDF_NOTES_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static List<NotebookMeta> listNotebooks(Context context) {
        List<NotebookMeta> results = new ArrayList<>();
        File[] dirs = getNotebooksRoot(context).listFiles();
        if (dirs == null) {
            return results;
        }
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            File jsonFile = new File(dir, "notebook.json");
            if (!jsonFile.exists()) {
                continue;
            }
            try {
                JSONObject obj = new JSONObject(readFileText(jsonFile));
                String id = obj.optString("id", dir.getName());
                String title = obj.optString("title", "Untitled Note");
                int pageCount = Math.max(1, obj.optJSONArray("pages") != null
                        ? obj.optJSONArray("pages").length()
                        : 1);
                long updatedAt = obj.optLong("updatedAt", jsonFile.lastModified());
                File thumb = new File(dir, "thumb.png");
                results.add(new NotebookMeta(id, title, pageCount, updatedAt, thumb.exists() ? thumb : null));
            } catch (JSONException | IOException ignored) {
            }
        }
        Collections.sort(results, Comparator.comparingLong((NotebookMeta m) -> m.updatedAt).reversed());
        return results;
    }

    public static JSONObject loadNotebook(Context context, String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        File jsonFile = new File(new File(getNotebooksRoot(context), id), "notebook.json");
        if (!jsonFile.exists()) {
            return null;
        }
        try {
            return new JSONObject(readFileText(jsonFile));
        } catch (JSONException | IOException e) {
            return null;
        }
    }

    public static void saveNotebook(Context context, String id, String title,
                                    JSONArray pagesArray, Bitmap thumbBitmap) {
        if (id == null || id.isEmpty() || pagesArray == null) {
            return;
        }
        File dir = getNotebookDir(context, id);
        JSONObject root = new JSONObject();
        try {
            root.put("id", id);
            root.put("title", (title != null && !title.trim().isEmpty()) ? title.trim() : "Untitled Note");
            root.put("updatedAt", System.currentTimeMillis());
            root.put("pages", pagesArray);
            writeFileText(new File(dir, "notebook.json"), root.toString());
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

    public static void deleteNotebook(Context context, String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        File dir = new File(getNotebooksRoot(context), id);
        if (!dir.exists()) {
            return;
        }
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
        if (thumbFile == null || !thumbFile.exists()) {
            return null;
        }
        return BitmapFactory.decodeFile(thumbFile.getAbsolutePath());
    }

    // ---- PDF Annotations & Recent PDFs ----

    public static String hashUri(String uriString) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((uriString != null ? uriString : "").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(12, bytes.length); i++) {
                sb.append(String.format("%02x", bytes[i]));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf((uriString != null ? uriString : "").hashCode());
        }
    }

    private static File getPdfAnnotationFile(Context context, String uriHash, int pageIndex) {
        File dir = new File(getPdfNotesRoot(context), uriHash);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, "page_" + pageIndex + ".json");
    }

    public static JSONObject loadPdfPageAnnotations(Context context, String uriString, int pageIndex) {
        File file = getPdfAnnotationFile(context, hashUri(uriString), pageIndex);
        if (!file.exists()) {
            return null;
        }
        try {
            return new JSONObject(readFileText(file));
        } catch (JSONException | IOException e) {
            return null;
        }
    }

    public static void savePdfPageAnnotations(Context context, String uriString,
                                              int pageIndex, JSONObject data) {
        if (uriString == null || data == null) {
            return;
        }
        File file = getPdfAnnotationFile(context, hashUri(uriString), pageIndex);
        try {
            writeFileText(file, data.toString());
        } catch (IOException ignored) {
        }
    }

    public static void recordRecentPdf(Context context, String uriString, String title) {
        if (uriString == null || uriString.isEmpty()) {
            return;
        }
        List<RecentPdf> list = listRecentPdfs(context);
        list.removeIf(item -> uriString.equals(item.uriString));
        list.add(0, new RecentPdf(
                uriString,
                (title != null && !title.isEmpty()) ? title : "PDF Document",
                System.currentTimeMillis()
        ));
        while (list.size() > MAX_RECENT_PDFS) {
            list.remove(list.size() - 1);
        }

        JSONArray arr = new JSONArray();
        for (RecentPdf item : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("uri", item.uriString);
                o.put("title", item.title);
                o.put("openedAt", item.openedAt);
                arr.put(o);
            } catch (JSONException ignored) {
            }
        }
        try {
            writeFileText(new File(getPdfNotesRoot(context), RECENT_PDFS_FILE), arr.toString());
        } catch (IOException ignored) {
        }
    }

    public static List<RecentPdf> listRecentPdfs(Context context) {
        List<RecentPdf> list = new ArrayList<>();
        File file = new File(getPdfNotesRoot(context), RECENT_PDFS_FILE);
        if (!file.exists()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(readFileText(file));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.has("uri")) {
                    list.add(new RecentPdf(
                            o.optString("uri"),
                            o.optString("title", "PDF Document"),
                            o.optLong("openedAt", 0L)
                    ));
                }
            }
        } catch (JSONException | IOException ignored) {
        }
        return list;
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

    private static void writeFileText(File file, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
