package com.floatsketch.app;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.webkit.MimeTypeMap;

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
import java.util.List;
import java.util.UUID;

/**
 * Permanent local Sticker & Animated GIF Pack store for FloatSketch v5.0.3.
 * - Generates 2 crisp offline built-in packs on first launch (Study Badges, Stationery & Washi).
 * - Supports unlimited custom user packs with PNG/WebP/GIF/JPEG import (filesDir/stickers/).
 * - Tracks Recents & Favorites in packs.json.
 * - Decodes AnimatedImageDrawable on API 28+ (capped <= 480px) with static Bitmap fallback on API 26–27.
 */
public final class StickerStore {

    private static final String STICKERS_DIR = "stickers";
    private static final String INDEX_FILE = "packs.json";
    public static final String PACK_STUDY = "builtin_study";
    public static final String PACK_STATIONERY = "builtin_stationery";
    public static final String PACK_CUSTOM_DEFAULT = "custom_my_stickers";
    private static final int MAX_RECENTS = 24;
    private static final int MAX_DECODE_SIDE = 480;

    public static final class StickerItemMeta {
        public final String id;
        public final String path;
        public final String name;
        public final boolean isGif;

        public StickerItemMeta(String id, String path, String name, boolean isGif) {
            this.id = id;
            this.path = path;
            this.name = name;
            this.isGif = isGif;
        }
    }

    public static final class StickerPack {
        public final String id;
        public final String name;
        public final boolean builtIn;
        public final List<StickerItemMeta> items;

        public StickerPack(String id, String name, boolean builtIn, List<StickerItemMeta> items) {
            this.id = id;
            this.name = name;
            this.builtIn = builtIn;
            this.items = items != null ? items : new ArrayList<>();
        }
    }

    private StickerStore() {
    }

    private static File getRootDir(Context context) {
        File dir = new File(context.getFilesDir(), STICKERS_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static File getPackDir(Context context, String packId) {
        File dir = new File(getRootDir(context), packId);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static synchronized void ensureBuiltInPacks(Context context) {
        JSONObject root = loadRawIndex(context);
        JSONArray packs = root.optJSONArray("packs");
        if (packs == null) packs = new JSONArray();

        boolean hasStudy = false;
        boolean hasStationery = false;
        for (int i = 0; i < packs.length(); i++) {
            JSONObject p = packs.optJSONObject(i);
            if (p == null) continue;
            String id = p.optString("id");
            if (PACK_STUDY.equals(id)) hasStudy = true;
            if (PACK_STATIONERY.equals(id)) hasStationery = true;
        }

        boolean changed = false;
        if (!hasStudy) {
            JSONObject study = buildStudyBadgesPack(context);
            if (study != null) {
                packs.put(study);
                changed = true;
            }
        }
        if (!hasStationery) {
            JSONObject stat = buildStationeryPack(context);
            if (stat != null) {
                packs.put(stat);
                changed = true;
            }
        }
        if (changed) {
            try {
                root.put("packs", packs);
                if (!root.has("recents")) root.put("recents", new JSONArray());
                if (!root.has("favorites")) root.put("favorites", new JSONArray());
                saveRawIndex(context, root);
            } catch (JSONException ignored) {
            }
        }
    }

    public static synchronized List<StickerPack> listPacks(Context context) {
        ensureBuiltInPacks(context);
        JSONObject root = loadRawIndex(context);
        JSONArray packs = root.optJSONArray("packs");
        List<StickerPack> out = new ArrayList<>();
        if (packs == null) return out;
        for (int i = 0; i < packs.length(); i++) {
            JSONObject p = packs.optJSONObject(i);
            if (p == null) continue;
            String id = p.optString("id");
            String name = p.optString("name", "Pack");
            boolean builtIn = p.optBoolean("builtIn", false);
            List<StickerItemMeta> items = new ArrayList<>();
            JSONArray arr = p.optJSONArray("items");
            if (arr != null) {
                for (int j = 0; j < arr.length(); j++) {
                    JSONObject io = arr.optJSONObject(j);
                    if (io == null) continue;
                    String path = io.optString("path");
                    if (new File(path).exists()) {
                        items.add(new StickerItemMeta(
                                io.optString("id"),
                                path,
                                io.optString("name", "Sticker"),
                                io.optBoolean("isGif", false)
                        ));
                    }
                }
            }
            out.add(new StickerPack(id, name, builtIn, items));
        }
        return out;
    }

    public static synchronized List<StickerItemMeta> listRecents(Context context) {
        ensureBuiltInPacks(context);
        return resolvePathsList(context, loadRawIndex(context).optJSONArray("recents"));
    }

    public static synchronized List<StickerItemMeta> listFavorites(Context context) {
        ensureBuiltInPacks(context);
        return resolvePathsList(context, loadRawIndex(context).optJSONArray("favorites"));
    }

    private static List<StickerItemMeta> resolvePathsList(Context context, JSONArray paths) {
        List<StickerItemMeta> out = new ArrayList<>();
        if (paths == null) return out;
        for (int i = 0; i < paths.length(); i++) {
            String path = paths.optString(i, "");
            if (path.isEmpty()) continue;
            File f = new File(path);
            if (!f.exists()) continue;
            String low = f.getName().toLowerCase();
            boolean isGif = low.endsWith(".gif") || low.endsWith(".webp");
            out.add(new StickerItemMeta(path, path, f.getName(), isGif));
        }
        return out;
    }

    public static synchronized void recordRecent(Context context, String path) {
        if (path == null || path.isEmpty()) return;
        JSONObject root = loadRawIndex(context);
        JSONArray prev = root.optJSONArray("recents");
        List<String> list = new ArrayList<>();
        list.add(path);
        if (prev != null) {
            for (int i = 0; i < prev.length() && list.size() < MAX_RECENTS; i++) {
                String s = prev.optString(i);
                if (!s.isEmpty() && !s.equals(path)) list.add(s);
            }
        }
        JSONArray next = new JSONArray();
        for (String s : list) next.put(s);
        try {
            root.put("recents", next);
            saveRawIndex(context, root);
        } catch (JSONException ignored) {
        }
    }

    public static synchronized boolean isFavorite(Context context, String path) {
        if (path == null || path.isEmpty()) return false;
        JSONArray favs = loadRawIndex(context).optJSONArray("favorites");
        if (favs == null) return false;
        for (int i = 0; i < favs.length(); i++) {
            if (path.equals(favs.optString(i))) return true;
        }
        return false;
    }

    public static synchronized boolean toggleFavorite(Context context, String path) {
        if (path == null || path.isEmpty()) return false;
        JSONObject root = loadRawIndex(context);
        JSONArray prev = root.optJSONArray("favorites");
        List<String> list = new ArrayList<>();
        boolean existed = false;
        if (prev != null) {
            for (int i = 0; i < prev.length(); i++) {
                String s = prev.optString(i);
                if (path.equals(s)) {
                    existed = true;
                } else if (!s.isEmpty()) {
                    list.add(s);
                }
            }
        }
        if (!existed) {
            list.add(0, path);
        }
        JSONArray next = new JSONArray();
        for (String s : list) next.put(s);
        try {
            root.put("favorites", next);
            saveRawIndex(context, root);
        } catch (JSONException ignored) {
        }
        return !existed;
    }

    public static synchronized StickerPack createCustomPack(Context context, String name) {
        ensureBuiltInPacks(context);
        String clean = (name != null && !name.trim().isEmpty()) ? name.trim() : "My Pack";
        String id = "custom_" + UUID.randomUUID().toString().substring(0, 8);
        return createPackWithId(context, id, clean);
    }

    private static StickerPack createPackWithId(Context context, String id, String name) {
        JSONObject root = loadRawIndex(context);
        JSONArray packs = root.optJSONArray("packs");
        if (packs == null) packs = new JSONArray();
        try {
            JSONObject obj = new JSONObject();
            obj.put("id", id);
            obj.put("name", name);
            obj.put("builtIn", false);
            obj.put("items", new JSONArray());
            packs.put(obj);
            root.put("packs", packs);
            saveRawIndex(context, root);
        } catch (JSONException ignored) {
        }
        getPackDir(context, id);
        return new StickerPack(id, name, false, new ArrayList<>());
    }

    public static synchronized StickerPack getOrCreateDefaultCustomPack(Context context) {
        for (StickerPack p : listPacks(context)) {
            if (!p.builtIn) return p;
        }
        return createPackWithId(context, PACK_CUSTOM_DEFAULT, "My Stickers");
    }

    public static synchronized StickerItemMeta importStickerFromUri(Context context, String packId,
                                                                   Uri uri, String displayName) {
        if (uri == null) return null;
        ensureBuiltInPacks(context);
        if (packId == null || packId.isEmpty() || packId.startsWith("builtin_")) {
            packId = getOrCreateDefaultCustomPack(context).id;
        }
        String ext = guessExtension(context.getContentResolver(), uri, displayName);
        String itemId = "st_" + UUID.randomUUID().toString().substring(0, 8);
        File outFile = new File(getPackDir(context, packId), itemId + "." + ext);

        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(outFile)) {
            if (in == null) return null;
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (IOException | SecurityException e) {
            //noinspection ResultOfMethodCallIgnored
            outFile.delete();
            return null;
        }

        boolean isGif = "gif".equalsIgnoreCase(ext) || "webp".equalsIgnoreCase(ext);
        String cleanName = (displayName != null && !displayName.trim().isEmpty())
                ? displayName.trim() : "Sticker";
        addItemToPack(context, packId, itemId, outFile.getAbsolutePath(), cleanName, isGif);
        return new StickerItemMeta(itemId, outFile.getAbsolutePath(), cleanName, isGif);
    }

    public static synchronized StickerItemMeta saveBitmapAsSticker(Context context, String packId,
                                                                   String label, Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        ensureBuiltInPacks(context);
        if (packId == null || packId.isEmpty() || packId.startsWith("builtin_")) {
            packId = getOrCreateDefaultCustomPack(context).id;
        }
        String itemId = "cut_" + UUID.randomUUID().toString().substring(0, 8);
        File outFile = new File(getPackDir(context, packId), itemId + ".png");
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 95, fos);
        } catch (IOException e) {
            return null;
        }
        String name = (label != null && !label.trim().isEmpty()) ? label.trim() : "Cutout";
        addItemToPack(context, packId, itemId, outFile.getAbsolutePath(), name, false);
        return new StickerItemMeta(itemId, outFile.getAbsolutePath(), name, false);
    }

    private static void addItemToPack(Context context, String packId, String itemId,
                                      String path, String name, boolean isGif) {
        JSONObject root = loadRawIndex(context);
        JSONArray packs = root.optJSONArray("packs");
        if (packs == null) return;
        for (int i = 0; i < packs.length(); i++) {
            JSONObject p = packs.optJSONObject(i);
            if (p != null && packId.equals(p.optString("id"))) {
                JSONArray items = p.optJSONArray("items");
                if (items == null) items = new JSONArray();
                try {
                    JSONObject io = new JSONObject();
                    io.put("id", itemId);
                    io.put("path", path);
                    io.put("name", name);
                    io.put("isGif", isGif);
                    items.put(io);
                    p.put("items", items);
                    saveRawIndex(context, root);
                } catch (JSONException ignored) {
                }
                return;
            }
        }
    }

    public static synchronized void deleteSticker(Context context, String packId, String path) {
        if (path == null || path.isEmpty()) return;
        JSONObject root = loadRawIndex(context);
        JSONArray packs = root.optJSONArray("packs");
        if (packs != null) {
            for (int i = 0; i < packs.length(); i++) {
                JSONObject p = packs.optJSONObject(i);
                if (p == null) continue;
                if (packId != null && !packId.equals(p.optString("id"))) continue;
                if (p.optBoolean("builtIn", false)) continue;
                JSONArray items = p.optJSONArray("items");
                if (items == null) continue;
                JSONArray next = new JSONArray();
                for (int j = 0; j < items.length(); j++) {
                    JSONObject io = items.optJSONObject(j);
                    if (io != null && !path.equals(io.optString("path"))) {
                        next.put(io);
                    }
                }
                try {
                    p.put("items", next);
                } catch (JSONException ignored) {
                }
            }
        }
        removeFromStringArray(root, "recents", path);
        removeFromStringArray(root, "favorites", path);
        saveRawIndex(context, root);
        //noinspection ResultOfMethodCallIgnored
        new File(path).delete();
    }

    private static void removeFromStringArray(JSONObject root, String key, String target) {
        JSONArray arr = root.optJSONArray(key);
        if (arr == null) return;
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i);
            if (!target.equals(s)) next.put(s);
        }
        try {
            root.put(key, next);
        } catch (JSONException ignored) {
        }
    }

    public static Drawable loadStickerDrawable(Context context, String path, int maxSidePx) {
        if (path == null || path.isEmpty()) return null;
        File file = new File(path);
        if (!file.exists()) return null;
        final int cap = Math.max(64, Math.min(MAX_DECODE_SIDE, maxSidePx));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                ImageDecoder.Source source = ImageDecoder.createSource(file);
                Drawable d = ImageDecoder.decodeDrawable(source, (decoder, info, src) -> {
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    int maxDim = Math.max(w, h);
                    if (maxDim > cap && maxDim > 0) {
                        float scale = cap / (float) maxDim;
                        decoder.setTargetSize(
                                Math.max(1, Math.round(w * scale)),
                                Math.max(1, Math.round(h * scale)));
                    }
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
                if (d instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                }
                return d;
            } catch (Throwable ignored) {
            }
        }
        return loadStaticBitmapDrawable(context, file, cap);
    }

    private static Drawable loadStaticBitmapDrawable(Context context, File file, int maxSide) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > maxSide) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            if (bmp == null) return null;
            return new BitmapDrawable(context.getResources(), bmp);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String guessExtension(ContentResolver resolver, Uri uri, String displayName) {
        if (displayName != null) {
            int dot = displayName.lastIndexOf('.');
            if (dot >= 0 && dot < displayName.length() - 1) {
                String e = displayName.substring(dot + 1).toLowerCase();
                if (e.equals("png") || e.equals("webp") || e.equals("gif") || e.equals("jpg") || e.equals("jpeg")) {
                    return e.equals("jpeg") ? "jpg" : e;
                }
            }
        }
        String mime = resolver.getType(uri);
        if (mime != null) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (ext != null && !ext.isEmpty()) return ext;
        }
        return "png";
    }

    // ==================== BUILT-IN OFFLINE STUDY & STATIONERY PACKS ====================

    private static JSONObject buildStudyBadgesPack(Context context) {
        File dir = getPackDir(context, PACK_STUDY);
        JSONArray items = new JSONArray();
        addGenerated(items, dir, "imp", "IMP", renderPillBadge("IMP", 0xFF8C3B2B, ThemePalette.CREAM, 0xFF6B2A1E));
        addGenerated(items, dir, "exam", "EXAM", renderPillBadge("EXAM", 0xFF342617, ThemePalette.CHAMPAGNE, 0xFF765A40));
        addGenerated(items, dir, "formula", "FORMULA", renderPillBadge("FORMULA", 0xFF2E4A62, ThemePalette.CREAM, 0xFF5B7C99));
        addGenerated(items, dir, "solved", "SOLVED ✓", renderPillBadge("SOLVED ✓", 0xFF3A5A40, ThemePalette.CREAM, 0xFF6B8F71));
        addGenerated(items, dir, "doubt", "DOUBT ?", renderPillBadge("DOUBT ?", 0xFF765A40, ThemePalette.CREAM, 0xFFE4C7AB));
        addGenerated(items, dir, "note", "NOTE", renderPillBadge("NOTE", 0xFFE4C7AB, ThemePalette.ESPRESSO, 0xFF765A40));
        addGenerated(items, dir, "star", "Star", renderStarSticker());
        addGenerated(items, dir, "bulb", "Idea", renderLightbulbSticker());
        addGenerated(items, dir, "alert", "Alert", renderAlertSticker());
        addGenerated(items, dir, "target", "Target", renderTargetSticker());

        return wrapPackJson(PACK_STUDY, "Study Badges", true, items);
    }

    private static JSONObject buildStationeryPack(Context context) {
        File dir = getPackDir(context, PACK_STATIONERY);
        JSONArray items = new JSONArray();
        addGenerated(items, dir, "washi_cream", "Cream Tape", renderWashiTape(0xE8FBECDC, 0x44765A40));
        addGenerated(items, dir, "washi_champagne", "Champagne Tape", renderWashiTape(0xE8E4C7AB, 0x55765A40));
        addGenerated(items, dir, "washi_sage", "Sage Tape", renderWashiTape(0xD984A98C, 0x553A5A40));
        addGenerated(items, dir, "pin", "Paperclip", renderPinSticker());
        addGenerated(items, dir, "sticky_cream", "Cream Note", renderStickyNote(0xFFFBECDC, 0xFF765A40));
        addGenerated(items, dir, "sticky_sage", "Sage Note", renderStickyNote(0xFFCDE0CE, 0xFF3A5A40));
        addGenerated(items, dir, "sticky_sand", "Sand Note", renderStickyNote(0xFFE4C7AB, 0xFF765A40));
        addGenerated(items, dir, "sticky_terra", "Terracotta Note", renderStickyNote(0xFFD9A399, 0xFF7C352B));
        addGenerated(items, dir, "ribbon", "Bookmark", renderRibbonSticker());
        addGenerated(items, dir, "check", "Check", renderStampSticker(true));
        addGenerated(items, dir, "cross", "Cross", renderStampSticker(false));

        return wrapPackJson(PACK_STATIONERY, "Stationery", true, items);
    }

    private static JSONObject wrapPackJson(String id, String name, boolean builtIn, JSONArray items) {
        JSONObject p = new JSONObject();
        try {
            p.put("id", id);
            p.put("name", name);
            p.put("builtIn", builtIn);
            p.put("items", items);
        } catch (JSONException ignored) {
        }
        return p;
    }

    private static void addGenerated(JSONArray items, File dir, String id, String label, Bitmap bmp) {
        if (bmp == null) return;
        File f = new File(dir, id + ".png");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 95, fos);
            JSONObject io = new JSONObject();
            io.put("id", id);
            io.put("path", f.getAbsolutePath());
            io.put("name", label);
            io.put("isGif", false);
            items.put(io);
        } catch (IOException | JSONException ignored) {
        } finally {
            bmp.recycle();
        }
    }

    private static Bitmap renderPillBadge(String text, int bg, int fg, int border) {
        int w = 260, h = 112;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF r = new RectF(10, 14, w - 10, h - 14);
        p.setColor(0x28342617);
        c.drawRoundRect(new RectF(12, 18, w - 8, h - 10), 42, 42, p);
        p.setColor(bg);
        c.drawRoundRect(r, 42, 42, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        p.setColor(border);
        c.drawRoundRect(r, 42, 42, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(fg);
        p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        float textSize = text.length() >= 8 ? 30f : 38f;
        p.setTextSize(textSize);
        Paint.FontMetrics fm = p.getFontMetrics();
        float baseline = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(text, w * 0.5f, baseline, p);
        return bmp;
    }

    private static Bitmap renderStarSticker() {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Path star = new Path();
        float cx = s * 0.5f, cy = s * 0.5f, rOuter = 86f, rInner = 40f;
        for (int i = 0; i < 10; i++) {
            double ang = Math.toRadians(-90 + i * 36);
            float rad = (i % 2 == 0) ? rOuter : rInner;
            float x = cx + (float) Math.cos(ang) * rad;
            float y = cy + (float) Math.sin(ang) * rad;
            if (i == 0) star.moveTo(x, y); else star.lineTo(x, y);
        }
        star.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFE4B363);
        c.drawPath(star, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(7);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(ThemePalette.ESPRESSO);
        c.drawPath(star, p);
        return bmp;
    }

    private static Bitmap renderLightbulbSticker() {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFF3D58D);
        c.drawCircle(110, 92, 54, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(ThemePalette.ESPRESSO);
        c.drawCircle(110, 92, 54, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(ThemePalette.KHAKI);
        c.drawRoundRect(new RectF(86, 146, 134, 180), 10, 10, p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(ThemePalette.ESPRESSO);
        c.drawLine(86, 160, 134, 160, p);
        c.drawLine(90, 174, 130, 174, p);
        return bmp;
    }

    private static Bitmap renderAlertSticker() {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Path tri = new Path();
        tri.moveTo(110, 26);
        tri.lineTo(194, 182);
        tri.lineTo(26, 182);
        tri.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF8C3B2B);
        c.drawPath(tri, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(ThemePalette.CREAM);
        c.drawPath(tri, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(ThemePalette.CREAM);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.SERIF);
        p.setFakeBoldText(true);
        p.setTextSize(82f);
        c.drawText("!", 110, 162, p);
        return bmp;
    }

    private static Bitmap renderTargetSticker() {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(ThemePalette.CREAM);
        c.drawCircle(110, 110, 80, p);
        p.setColor(0xFF8C3B2B);
        c.drawCircle(110, 110, 56, p);
        p.setColor(ThemePalette.CREAM);
        c.drawCircle(110, 110, 32, p);
        p.setColor(0xFF8C3B2B);
        c.drawCircle(110, 110, 14, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setColor(ThemePalette.ESPRESSO);
        c.drawCircle(110, 110, 80, p);
        c.drawLine(112, 108, 184, 36, p);
        return bmp;
    }

    private static Bitmap renderWashiTape(int fill, int stripe) {
        int w = 300, h = 90;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Path tape = new Path();
        tape.moveTo(14, 16);
        tape.lineTo(w - 10, 16);
        tape.lineTo(w - 18, 30);
        tape.lineTo(w - 6, 46);
        tape.lineTo(w - 16, 62);
        tape.lineTo(w - 8, h - 16);
        tape.lineTo(12, h - 16);
        tape.lineTo(20, 58);
        tape.lineTo(8, 42);
        tape.lineTo(18, 28);
        tape.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(fill);
        c.drawPath(tape, p);
        c.save();
        c.clipPath(tape);
        p.setColor(stripe);
        p.setStrokeWidth(12);
        for (int x = -40; x < w + 60; x += 34) {
            c.drawLine(x, 0, x - 36, h, p);
        }
        c.restore();
        return bmp;
    }

    private static Bitmap renderPinSticker() {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(10);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(ThemePalette.KHAKI);
        Path clip = new Path();
        clip.moveTo(78, 134);
        clip.lineTo(142, 70);
        clip.arcTo(new RectF(112, 40, 174, 102), -45, 180, false);
        clip.lineTo(66, 148);
        clip.arcTo(new RectF(46, 114, 108, 176), 135, 180, false);
        clip.lineTo(128, 92);
        c.drawPath(clip, p);
        return bmp;
    }

    private static Bitmap renderStickyNote(int fill, int accent) {
        int s = 240;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x28342617);
        c.drawRoundRect(new RectF(24, 30, s - 16, s - 12), 14, 14, p);
        p.setColor(fill);
        c.drawRoundRect(new RectF(20, 22, s - 20, s - 20), 14, 14, p);
        p.setColor(accent);
        p.setAlpha(60);
        c.drawRect(20, 22, s - 20, 56, p);
        p.setAlpha(255);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        p.setColor(accent);
        c.drawRoundRect(new RectF(20, 22, s - 20, s - 20), 14, 14, p);
        return bmp;
    }

    private static Bitmap renderRibbonSticker() {
        int w = 160, h = 240;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Path r = new Path();
        r.moveTo(32, 18);
        r.lineTo(w - 32, 18);
        r.lineTo(w - 32, h - 20);
        r.lineTo(w * 0.5f, h - 68);
        r.lineTo(32, h - 20);
        r.close();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF8C3B2B);
        c.drawPath(r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5);
        p.setColor(ThemePalette.CHAMPAGNE);
        c.drawPath(r, p);
        return bmp;
    }

    private static Bitmap renderStampSticker(boolean check) {
        int s = 220;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int col = check ? 0xFF3A5A40 : 0xFF8C3B2B;
        p.setColor(col);
        p.setAlpha(35);
        c.drawCircle(110, 110, 82, p);
        p.setAlpha(255);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(10);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(col);
        c.drawCircle(110, 110, 82, p);
        Path sym = new Path();
        if (check) {
            sym.moveTo(68, 114);
            sym.lineTo(98, 144);
            sym.lineTo(156, 80);
        } else {
            sym.moveTo(74, 74);
            sym.lineTo(146, 146);
            sym.moveTo(146, 74);
            sym.lineTo(74, 146);
        }
        c.drawPath(sym, p);
        return bmp;
    }

    // ==================== INDEX IO ====================

    private static JSONObject loadRawIndex(Context context) {
        File f = new File(getRootDir(context), INDEX_FILE);
        if (!f.exists()) return new JSONObject();
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            return new JSONObject(sb.toString());
        } catch (IOException | JSONException e) {
            return new JSONObject();
        }
    }

    private static void saveRawIndex(Context context, JSONObject root) {
        File f = new File(getRootDir(context), INDEX_FILE);
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (IOException ignored) {
            return;
        }
        if (!tmp.renameTo(f)) {
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
