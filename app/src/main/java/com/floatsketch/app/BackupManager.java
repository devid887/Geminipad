package com.floatsketch.app;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Local-first portable backup & restore (.zip) for FloatSketch v5.1:
 * Packages all notebooks (raw JSON + portable .md Markdown exports of every page),
 * saved PDFs + annotations, and custom sticker packs with zero cloud lock-in.
 */
public final class BackupManager {

    private static final String[] ROOT_FOLDERS = new String[] { "notebooks", "pdfs", "stickers" };
    private static final String MARKDOWN_FOLDER = "markdown_exports/";

    public static final class Result {
        public final boolean ok;
        public final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private BackupManager() {
    }

    public static Result exportBackupToUri(Context context, Uri destUri) {
        if (destUri == null) return new Result(false, "Invalid destination");
        File filesRoot = context.getFilesDir();
        int fileCount = 0;
        int mdCount = 0;

        try (OutputStream rawOut = context.getContentResolver().openOutputStream(destUri);
             ZipOutputStream zos = rawOut != null ? new ZipOutputStream(new BufferedOutputStream(rawOut)) : null) {
            if (zos == null) {
                return new Result(false, "Could not open output file");
            }

            // 1. Copy raw folders: notebooks/, pdfs/, stickers/
            for (String folder : ROOT_FOLDERS) {
                File dir = new File(filesRoot, folder);
                if (dir.exists()) {
                    fileCount += addDirectoryToZip(dir, folder, zos);
                }
            }

            // 2. Generate open portable Markdown (.md) exports for every notebook page
            File nbRoot = new File(filesRoot, "notebooks");
            File[] nbDirs = nbRoot.listFiles();
            if (nbDirs != null) {
                for (File nbDir : nbDirs) {
                    if (!nbDir.isDirectory()) continue;
                    File nbJson = new File(nbDir, "notebook.json");
                    if (!nbJson.exists()) continue;
                    String md = buildNotebookMarkdown(nbJson);
                    if (md != null && !md.isEmpty()) {
                        String safeTitle = nbDir.getName().replaceAll("[^a-zA-Z0-9._-]+", "_");
                        ZipEntry entry = new ZipEntry(MARKDOWN_FOLDER + safeTitle + ".md");
                        zos.putNextEntry(entry);
                        zos.write(md.getBytes(StandardCharsets.UTF_8));
                        zos.closeEntry();
                        mdCount++;
                    }
                }
            }

            // 3. Include minimal manifest metadata
            JSONObject meta = new JSONObject();
            meta.put("app", "FloatSketch");
            meta.put("formatVersion", 1);
            meta.put("exportedAt", System.currentTimeMillis());
            meta.put("rawFiles", fileCount);
            meta.put("markdownExports", mdCount);
            zos.putNextEntry(new ZipEntry("backup_manifest.json"));
            zos.write(meta.toString(2).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();

            return new Result(true, "Backed up " + fileCount + " file(s) & " + mdCount + " Markdown export(s)");
        } catch (Throwable t) {
            return new Result(false, "Backup failed: " + (t.getMessage() != null ? t.getMessage() : "I/O error"));
        }
    }

    public static Result restoreBackupFromUri(Context context, Uri srcUri) {
        if (srcUri == null) return new Result(false, "Invalid backup file");
        File filesRoot = context.getFilesDir();
        String canonicalRoot;
        try {
            canonicalRoot = filesRoot.getCanonicalPath() + File.separator;
        } catch (IOException e) {
            return new Result(false, "Storage unavailable");
        }

        int restored = 0;
        byte[] buffer = new byte[16 * 1024];

        try (InputStream rawIn = context.getContentResolver().openInputStream(srcUri);
             ZipInputStream zis = rawIn != null ? new ZipInputStream(new BufferedInputStream(rawIn)) : null) {
            if (zis == null) {
                return new Result(false, "Could not open backup archive");
            }

            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                if (!isAllowedRestorePath(name)) {
                    zis.closeEntry();
                    continue;
                }

                File outFile = new File(filesRoot, name);
                String canonicalOut = outFile.getCanonicalPath();
                // Zip-slip path traversal guard
                if (!canonicalOut.startsWith(canonicalRoot)) {
                    zis.closeEntry();
                    continue;
                }

                File parent = outFile.getParentFile();
                if (parent != null && !parent.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }

                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    int n;
                    while ((n = zis.read(buffer)) >= 0) {
                        fos.write(buffer, 0, n);
                    }
                    fos.flush();
                }
                restored++;
                zis.closeEntry();
            }

            if (restored == 0) {
                return new Result(false, "No FloatSketch data found in selected zip");
            }
            return new Result(true, "Restored " + restored + " file(s) from backup");
        } catch (Throwable t) {
            return new Result(false, "Restore failed: " + (t.getMessage() != null ? t.getMessage() : "I/O error"));
        }
    }

    private static boolean isAllowedRestorePath(String name) {
        return name.startsWith("notebooks/") || name.startsWith("pdfs/") || name.startsWith("stickers/");
    }

    private static int addDirectoryToZip(File dir, String zipPrefix, ZipOutputStream zos) throws IOException {
        int count = 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        byte[] buf = new byte[16 * 1024];
        for (File child : children) {
            String path = zipPrefix + "/" + child.getName();
            if (child.isDirectory()) {
                count += addDirectoryToZip(child, path, zos);
            } else if (child.isFile()) {
                ZipEntry ze = new ZipEntry(path);
                zos.putNextEntry(ze);
                try (FileInputStream fis = new FileInputStream(child)) {
                    int n;
                    while ((n = fis.read(buf)) >= 0) {
                        zos.write(buf, 0, n);
                    }
                }
                zos.closeEntry();
                count++;
            }
        }
        return count;
    }

    private static String buildNotebookMarkdown(File nbJsonFile) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try (FileInputStream fis = new FileInputStream(nbJsonFile)) {
                int n;
                while ((n = fis.read(buf)) >= 0) {
                    baos.write(buf, 0, n);
                }
            }
            JSONObject root = new JSONObject(baos.toString("UTF-8"));
            String title = root.optString("title", "Untitled Note");
            JSONArray pages = root.optJSONArray("pages");
            StringBuilder md = new StringBuilder();
            md.append("# ").append(title).append("\n\n");
            if (pages != null) {
                for (int i = 0; i < pages.length(); i++) {
                    JSONObject p = pages.optJSONObject(i);
                    if (p == null) continue;
                    md.append("## Page ").append(i + 1).append("\n\n");
                    String pageText = p.optString("pageText", "").trim();
                    if (!pageText.isEmpty()) {
                        md.append(pageText).append("\n\n");
                    }
                    JSONArray strokes = p.optJSONArray("strokes");
                    if (strokes != null) {
                        for (int j = 0; j < strokes.length(); j++) {
                            JSONObject s = strokes.optJSONObject(j);
                            if (s != null && "TEXT".equals(s.optString("tool"))) {
                                String t = s.optString("text", "").trim();
                                if (!t.isEmpty()) {
                                    md.append("> ").append(t).append("\n");
                                }
                            }
                        }
                        md.append("\n");
                    }
                }
            }
            return md.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
