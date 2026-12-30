package com.floatsketch.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * SharedPreferences-backed configuration for FloatSketch v5.0.
 */
public final class BubblePrefs {

    public static final String PREFS_NAME = "floatsketch_prefs";
    public static final String ACTION_PREFS_CHANGED = "com.floatsketch.app.action.PREFS_CHANGED";

    public static final int MIN_SIZE_DP = 38;
    public static final int MAX_SIZE_DP = 64;
    public static final int DEFAULT_SIZE_DP = 48;

    public static final int MIN_ALPHA = 25;
    public static final int MAX_ALPHA = 100;
    public static final int DEFAULT_ALPHA = 90;

    public static final float MIN_WRIST_REST_FRACTION = 0.15f;
    public static final float MAX_WRIST_REST_FRACTION = 0.50f;
    public static final float DEFAULT_WRIST_REST_FRACTION = 0.24f;

    public static final boolean DEFAULT_AUTO_DIM = true;
    public static final String DEFAULT_COLOR_HEX = "#342617";

    public static final String[] COLOR_HEX_PRESETS = new String[] {
            "#342617",   // Espresso
            "#765A40",   // Khaki Bronze
            "#E4C7AB",   // Champagne
            "#FBECDC",   // Cream
            "#5C6B57",   // Sage Olive
            "#4A6174",   // Slate
            "#7C4D46",   // Terracotta
            "#99E4C7AB"  // Frosted Parchment
    };

    public static final String[] COLOR_NAMES = new String[] {
            "Espresso",
            "Khaki Bronze",
            "Champagne",
            "Cream",
            "Sage Olive",
            "Slate",
            "Terracotta",
            "Frosted"
    };

    public enum AppTheme {
        PARCHMENT_LIGHT("Parchment"),
        ESPRESSO_DARK("Espresso");

        public final String label;

        AppTheme(String label) {
            this.label = label;
        }

        public static AppTheme fromName(String name) {
            if (name != null) {
                for (AppTheme t : values()) {
                    if (t.name().equalsIgnoreCase(name)) {
                        return t;
                    }
                }
            }
            return PARCHMENT_LIGHT;
        }
    }

    public enum Style {
        CIRCLE("Circle"),
        SQUIRCLE("Squircle"),
        RING("Ring"),
        EDGE_TAB("Edge Tab");

        public final String label;

        Style(String label) {
            this.label = label;
        }

        public static Style fromName(String name) {
            if (name != null) {
                for (Style s : values()) {
                    if (s.name().equalsIgnoreCase(name)) {
                        return s;
                    }
                }
            }
            return CIRCLE;
        }
    }

    public enum BoardMode {
        LIVE("Live", 0x00000000, 0x38FBECDC, false),
        WARM_PAPER("Parchment", 0xFFFBECDC, 0xFFD9BE9E, true),
        MATTE_SLATE("Espresso", 0xFF1E160D, 0xFF423121, false),
        CHALKBOARD("Chalkboard", 0xFF1A3027, 0xFF2E4D40, false),
        BLUEPRINT("Blueprint", 0xFF10243E, 0xFF27476E, false),
        PURE_WHITE("Pure White", 0xFFFFFFFF, 0xFFD4D4D8, true);

        public final String label;
        public final int bgColor;
        public final int patternColor;
        public final boolean isLight;

        BoardMode(String label, int bgColor, int patternColor, boolean isLight) {
            this.label = label;
            this.bgColor = bgColor;
            this.patternColor = patternColor;
            this.isLight = isLight;
        }

        public static BoardMode fromName(String name) {
            if (name != null) {
                if ("TRANSPARENT".equalsIgnoreCase(name)) {
                    return LIVE;
                }
                if ("DARK".equalsIgnoreCase(name)) {
                    return MATTE_SLATE;
                }
                if ("WHITE".equalsIgnoreCase(name)) {
                    return PURE_WHITE;
                }
                for (BoardMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) {
                        return m;
                    }
                }
            }
            return LIVE;
        }
    }

    public enum BoardPattern {
        NONE("None"),
        DOTS("Dots"),
        GRAPH("Graph"),
        RULED("Ruled"),
        CORNELL("Cornell");

        public final String label;

        BoardPattern(String label) {
            this.label = label;
        }

        public static BoardPattern fromName(String name) {
            if (name != null) {
                for (BoardPattern p : values()) {
                    if (p.name().equalsIgnoreCase(name)) {
                        return p;
                    }
                }
            }
            return DOTS;
        }
    }

    public enum PageGuideMode {
        OFF("Off", 0f, 0f),
        A4_PORTRAIT("A4", 595f, 842f),
        LETTER_PORTRAIT("Letter", 612f, 792f);

        public final String label;
        public final float widthPt;
        public final float heightPt;

        PageGuideMode(String label, float widthPt, float heightPt) {
            this.label = label;
            this.widthPt = widthPt;
            this.heightPt = heightPt;
        }

        public static PageGuideMode fromName(String name) {
            if (name != null) {
                for (PageGuideMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return OFF;
        }
    }

    private static final String KEY_APP_THEME = "appTheme";
    private static final String KEY_STYLE = "style";
    private static final String KEY_COLOR_HEX = "colorHex";
    private static final String KEY_SIZE_DP = "sizeDp";
    private static final String KEY_ALPHA = "alpha";
    private static final String KEY_AUTO_DIM = "autoDim";
    private static final String KEY_DEFAULT_BOARD_MODE = "defaultBoardMode";
    private static final String KEY_LEGACY_CANVAS_MODE = "defaultCanvasMode";
    private static final String KEY_DEFAULT_PATTERN = "defaultBoardPattern";
    private static final String KEY_PAGE_GUIDE = "pageGuideMode";
    private static final String KEY_PALM_GUARD = "palmGuard";
    private static final String KEY_WRIST_REST_ENABLED = "wristRestEnabled";
    private static final String KEY_WRIST_REST_FRACTION = "wristRestFraction";
    private static final String KEY_OFFLINE_MODE = "offlineMode";
    private static final String KEY_LIVE_SESSION_MODE = "liveSessionMode";
    private static final String KEY_QUICK_DRAW_NO_BUBBLE = "quickDrawNoBubble";
    private static final String KEY_LOW_POWER_READING = "lowPowerReading";
    private static final String KEY_SHOW_LASSO = "tbShowLasso";
    private static final String KEY_SHOW_STICKER = "tbShowSticker";
    private static final String KEY_SHOW_WRITE_TEXT = "tbShowWriteText";
    private static final String KEY_SHOW_SHAPES = "tbShowShapes";
    private static final String KEY_SHOW_MARGIN = "tbShowMargin";
    private static final String KEY_CUSTOM_SWATCHES = "customSwatches";
    private static final String KEY_PEN_ENGINE = "penEngine";
    private static final String KEY_HIGHLIGHTER_ENGINE = "highlighterEngine";
    private static final int MAX_CUSTOM_SWATCHES = 10;

    private final SharedPreferences prefs;

    public BubblePrefs(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public AppTheme getAppTheme() {
        return AppTheme.fromName(prefs.getString(KEY_APP_THEME, AppTheme.PARCHMENT_LIGHT.name()));
    }

    public void setAppTheme(AppTheme theme) {
        prefs.edit().putString(KEY_APP_THEME, (theme != null ? theme : AppTheme.PARCHMENT_LIGHT).name()).apply();
    }

    public ThemePalette getPalette() {
        return ThemePalette.forTheme(getAppTheme());
    }

    public Style getStyle() {
        return Style.fromName(prefs.getString(KEY_STYLE, Style.CIRCLE.name()));
    }

    public void setStyle(Style style) {
        prefs.edit().putString(KEY_STYLE, (style != null ? style : Style.CIRCLE).name()).apply();
    }

    public String getColorHex() {
        String value = prefs.getString(KEY_COLOR_HEX, DEFAULT_COLOR_HEX);
        return (value != null && !value.isEmpty()) ? value : DEFAULT_COLOR_HEX;
    }

    public void setColorHex(String hex) {
        String safe = (hex != null && !hex.isEmpty()) ? hex : DEFAULT_COLOR_HEX;
        prefs.edit().putString(KEY_COLOR_HEX, safe).apply();
    }

    public int getColorInt() {
        return parseColorSafe(getColorHex(), Color.parseColor(DEFAULT_COLOR_HEX));
    }

    public int getSizeDp() {
        return clamp(prefs.getInt(KEY_SIZE_DP, DEFAULT_SIZE_DP), MIN_SIZE_DP, MAX_SIZE_DP);
    }

    public void setSizeDp(int sizeDp) {
        prefs.edit().putInt(KEY_SIZE_DP, clamp(sizeDp, MIN_SIZE_DP, MAX_SIZE_DP)).apply();
    }

    public int getAlphaPercent() {
        return clamp(prefs.getInt(KEY_ALPHA, DEFAULT_ALPHA), MIN_ALPHA, MAX_ALPHA);
    }

    public void setAlphaPercent(int alphaPercent) {
        prefs.edit().putInt(KEY_ALPHA, clamp(alphaPercent, MIN_ALPHA, MAX_ALPHA)).apply();
    }

    public float getAlphaFraction() {
        return getAlphaPercent() / 100f;
    }

    public boolean isAutoDim() {
        return prefs.getBoolean(KEY_AUTO_DIM, DEFAULT_AUTO_DIM);
    }

    public void setAutoDim(boolean autoDim) {
        prefs.edit().putBoolean(KEY_AUTO_DIM, autoDim).apply();
    }

    public BoardMode getDefaultBoardMode() {
        String saved = prefs.getString(KEY_DEFAULT_BOARD_MODE, null);
        if (saved == null) {
            saved = prefs.getString(KEY_LEGACY_CANVAS_MODE, BoardMode.LIVE.name());
        }
        return BoardMode.fromName(saved);
    }

    public void setDefaultBoardMode(BoardMode mode) {
        BoardMode safe = (mode != null) ? mode : BoardMode.LIVE;
        prefs.edit().putString(KEY_DEFAULT_BOARD_MODE, safe.name()).apply();
    }

    public BoardPattern getDefaultBoardPattern() {
        return BoardPattern.fromName(prefs.getString(KEY_DEFAULT_PATTERN, BoardPattern.DOTS.name()));
    }

    public void setDefaultBoardPattern(BoardPattern pattern) {
        BoardPattern safe = (pattern != null) ? pattern : BoardPattern.DOTS;
        prefs.edit().putString(KEY_DEFAULT_PATTERN, safe.name()).apply();
    }

    public boolean isPalmGuardEnabled() {
        return prefs.getBoolean(KEY_PALM_GUARD, false);
    }

    public void setPalmGuardEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PALM_GUARD, enabled).apply();
    }

    public boolean isWristRestEnabled() {
        return prefs.getBoolean(KEY_WRIST_REST_ENABLED, false);
    }

    public void setWristRestEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_WRIST_REST_ENABLED, enabled).apply();
    }

    public float getWristRestFraction() {
        float val = prefs.getFloat(KEY_WRIST_REST_FRACTION, DEFAULT_WRIST_REST_FRACTION);
        return Math.max(MIN_WRIST_REST_FRACTION, Math.min(MAX_WRIST_REST_FRACTION, val));
    }

    public void setWristRestFraction(float fraction) {
        float clamped = Math.max(MIN_WRIST_REST_FRACTION, Math.min(MAX_WRIST_REST_FRACTION, fraction));
        prefs.edit().putFloat(KEY_WRIST_REST_FRACTION, clamped).apply();
    }

    public boolean isOfflineMode() {
        return prefs.getBoolean(KEY_OFFLINE_MODE, true);
    }

    public void setOfflineMode(boolean offline) {
        prefs.edit().putBoolean(KEY_OFFLINE_MODE, offline).apply();
    }

    public boolean isLiveSessionMode() {
        return prefs.getBoolean(KEY_LIVE_SESSION_MODE, true);
    }

    public void setLiveSessionMode(boolean enabled) {
        prefs.edit().putBoolean(KEY_LIVE_SESSION_MODE, enabled).apply();
    }

    public boolean isQuickDrawNoBubble() {
        return prefs.getBoolean(KEY_QUICK_DRAW_NO_BUBBLE, false);
    }

    public void setQuickDrawNoBubble(boolean enabled) {
        prefs.edit().putBoolean(KEY_QUICK_DRAW_NO_BUBBLE, enabled).apply();
    }

    public boolean isLowPowerReading() {
        return prefs.getBoolean(KEY_LOW_POWER_READING, false);
    }

    public void setLowPowerReading(boolean enabled) {
        prefs.edit().putBoolean(KEY_LOW_POWER_READING, enabled).apply();
    }

    public PageGuideMode getPageGuideMode() {
        return PageGuideMode.fromName(prefs.getString(KEY_PAGE_GUIDE, PageGuideMode.OFF.name()));
    }

    public void setPageGuideMode(PageGuideMode mode) {
        prefs.edit().putString(KEY_PAGE_GUIDE, (mode != null ? mode : PageGuideMode.OFF).name()).apply();
    }

    public boolean isShowLassoTool() { return prefs.getBoolean(KEY_SHOW_LASSO, true); }
    public void setShowLassoTool(boolean show) { prefs.edit().putBoolean(KEY_SHOW_LASSO, show).apply(); }

    public boolean isShowStickerTool() { return prefs.getBoolean(KEY_SHOW_STICKER, true); }
    public void setShowStickerTool(boolean show) { prefs.edit().putBoolean(KEY_SHOW_STICKER, show).apply(); }

    public boolean isShowWriteTextTool() { return prefs.getBoolean(KEY_SHOW_WRITE_TEXT, true); }
    public void setShowWriteTextTool(boolean show) { prefs.edit().putBoolean(KEY_SHOW_WRITE_TEXT, show).apply(); }

    public boolean isShowShapesTool() { return prefs.getBoolean(KEY_SHOW_SHAPES, true); }
    public void setShowShapesTool(boolean show) { prefs.edit().putBoolean(KEY_SHOW_SHAPES, show).apply(); }

    public boolean isShowMarginTool() { return prefs.getBoolean(KEY_SHOW_MARGIN, true); }
    public void setShowMarginTool(boolean show) { prefs.edit().putBoolean(KEY_SHOW_MARGIN, show).apply(); }

    public String getPenEngineName() {
        return prefs.getString(KEY_PEN_ENGINE, "BALLPOINT");
    }

    public void setPenEngineName(String name) {
        prefs.edit().putString(KEY_PEN_ENGINE, name != null ? name : "BALLPOINT").apply();
    }

    public static final int MIN_ERASER_DP = 8;
    public static final int MAX_ERASER_DP = 90;
    public static final int DEFAULT_ERASER_DP = 32;
    private static final String KEY_ERASER_SIZE_DP = "eraserSizeDp";
    private static final String KEY_ERASER_MODE = "eraserMode";

    public int getEraserSizeDp() {
        return clamp(prefs.getInt(KEY_ERASER_SIZE_DP, DEFAULT_ERASER_DP), MIN_ERASER_DP, MAX_ERASER_DP);
    }

    public void setEraserSizeDp(int sizeDp) {
        prefs.edit().putInt(KEY_ERASER_SIZE_DP, clamp(sizeDp, MIN_ERASER_DP, MAX_ERASER_DP)).apply();
    }

    public String getEraserModeName() {
        return prefs.getString(KEY_ERASER_MODE, "AREA");
    }

    public void setEraserModeName(String modeName) {
        prefs.edit().putString(KEY_ERASER_MODE, modeName != null ? modeName : "AREA").apply();
    }

    public static final int DEFAULT_WRIST_REST_DP = 160;
    public static final int MIN_WRIST_REST_DP = 80;
    private static final String KEY_WRIST_REST_HEIGHT_DP = "wristRestHeightDp";
    private static final String KEY_DEFAULT_FONT_STYLE = "defaultFontStyle";
    private static final String KEY_DEFAULT_FONT_SIZE_SP = "defaultFontSizeSp";
    private static final String KEY_DEFAULT_FONT_BOLD = "defaultFontBold";
    private static final String KEY_DEFAULT_FONT_ITALIC = "defaultFontItalic";

    public int getWristRestHeightDp() {
        return Math.max(MIN_WRIST_REST_DP, prefs.getInt(KEY_WRIST_REST_HEIGHT_DP, DEFAULT_WRIST_REST_DP));
    }

    public void setWristRestHeightDp(int dpVal) {
        prefs.edit().putInt(KEY_WRIST_REST_HEIGHT_DP, Math.max(MIN_WRIST_REST_DP, dpVal)).apply();
    }

    public String getDefaultFontStyleId() {
        return prefs.getString(KEY_DEFAULT_FONT_STYLE, FontRegistry.FontStyle.EDITORIAL_SERIF.id);
    }

    public void setDefaultFontStyleId(String id) {
        prefs.edit().putString(KEY_DEFAULT_FONT_STYLE,
                FontRegistry.FontStyle.fromId(id).id).apply();
    }

    public float getDefaultFontSizeSp() {
        return FontRegistry.clampSizeSp(prefs.getFloat(KEY_DEFAULT_FONT_SIZE_SP, FontRegistry.DEFAULT_FONT_SP));
    }

    public void setDefaultFontSizeSp(float sp) {
        prefs.edit().putFloat(KEY_DEFAULT_FONT_SIZE_SP, FontRegistry.clampSizeSp(sp)).apply();
    }

    public boolean isDefaultFontBold() {
        return prefs.getBoolean(KEY_DEFAULT_FONT_BOLD, false);
    }

    public void setDefaultFontBold(boolean bold) {
        prefs.edit().putBoolean(KEY_DEFAULT_FONT_BOLD, bold).apply();
    }

    public boolean isDefaultFontItalic() {
        return prefs.getBoolean(KEY_DEFAULT_FONT_ITALIC, false);
    }

    public void setDefaultFontItalic(boolean italic) {
        prefs.edit().putBoolean(KEY_DEFAULT_FONT_ITALIC, italic).apply();
    }

    public String getHighlighterEngineName() {
        return prefs.getString(KEY_HIGHLIGHTER_ENGINE, "CHISEL");
    }

    public void setHighlighterEngineName(String name) {
        prefs.edit().putString(KEY_HIGHLIGHTER_ENGINE, name != null ? name : "CHISEL").apply();
    }

    // ==================== V5.1.2 PER-TOOL SIZE, OPACITY & STUDIO PILL ====================

    public static final float MIN_PEN_DP = 1.5f;
    public static final float MAX_PEN_DP = 36f;
    public static final float DEFAULT_PEN_DP = 4.0f;

    public static final float MIN_HL_DP = 8f;
    public static final float MAX_HL_DP = 56f;
    public static final float DEFAULT_HL_DP = 18f;

    public static final int MIN_STROKE_OPACITY = 10;
    public static final int MAX_STROKE_OPACITY = 100;

    private static final String KEY_PEN_SIZE_PREFIX = "penSizeDp_";
    private static final String KEY_PEN_OPACITY_PREFIX = "penOpacity_";
    private static final String KEY_HL_SIZE_PREFIX = "hlSizeDp_";
    private static final String KEY_HL_OPACITY_PREFIX = "hlOpacity_";
    private static final String KEY_STUDIO_PILL_EDGE = "studioPillEdge";
    private static final String KEY_STUDIO_PILL_COLLAPSED = "studioPillCollapsed";

    public enum DockEdge {
        BOTTOM,
        TOP,
        LEFT,
        RIGHT;

        public static DockEdge fromName(String name) {
            if (name != null) {
                for (DockEdge e : values()) {
                    if (e.name().equalsIgnoreCase(name)) return e;
                }
            }
            return BOTTOM;
        }
    }

    public float getPenSizeDp(String engineName) {
        String key = KEY_PEN_SIZE_PREFIX + (engineName != null ? engineName : "BALLPOINT");
        float fallback = DEFAULT_PEN_DP;
        if ("FOUNTAIN".equalsIgnoreCase(engineName)) fallback = 5.5f;
        else if ("BRUSH".equalsIgnoreCase(engineName)) fallback = 8.0f;
        else if ("FINELINER".equalsIgnoreCase(engineName)) fallback = 2.5f;
        else if ("PENCIL".equalsIgnoreCase(engineName)) fallback = 3.5f;
        else if ("DASHED".equalsIgnoreCase(engineName)) fallback = 3.0f;
        float v = prefs.getFloat(key, fallback);
        return Math.max(MIN_PEN_DP, Math.min(MAX_PEN_DP, v));
    }

    public void setPenSizeDp(String engineName, float dpVal) {
        String key = KEY_PEN_SIZE_PREFIX + (engineName != null ? engineName : "BALLPOINT");
        prefs.edit().putFloat(key, Math.max(MIN_PEN_DP, Math.min(MAX_PEN_DP, dpVal))).apply();
    }

    public int getPenOpacityPercent(String engineName) {
        String key = KEY_PEN_OPACITY_PREFIX + (engineName != null ? engineName : "BALLPOINT");
        int fallback = "PENCIL".equalsIgnoreCase(engineName) ? 75 : 100;
        return clamp(prefs.getInt(key, fallback), MIN_STROKE_OPACITY, MAX_STROKE_OPACITY);
    }

    public void setPenOpacityPercent(String engineName, int pct) {
        String key = KEY_PEN_OPACITY_PREFIX + (engineName != null ? engineName : "BALLPOINT");
        prefs.edit().putInt(key, clamp(pct, MIN_STROKE_OPACITY, MAX_STROKE_OPACITY)).apply();
    }

    public float getHighlighterSizeDp(String engineName) {
        String key = KEY_HL_SIZE_PREFIX + (engineName != null ? engineName : "CHISEL");
        float fallback = "STRAIGHT_UNDERLINE".equalsIgnoreCase(engineName) ? 14f : DEFAULT_HL_DP;
        float v = prefs.getFloat(key, fallback);
        return Math.max(MIN_HL_DP, Math.min(MAX_HL_DP, v));
    }

    public void setHighlighterSizeDp(String engineName, float dpVal) {
        String key = KEY_HL_SIZE_PREFIX + (engineName != null ? engineName : "CHISEL");
        prefs.edit().putFloat(key, Math.max(MIN_HL_DP, Math.min(MAX_HL_DP, dpVal))).apply();
    }

    public int getHighlighterOpacityPercent(String engineName) {
        String key = KEY_HL_OPACITY_PREFIX + (engineName != null ? engineName : "CHISEL");
        return clamp(prefs.getInt(key, 38), MIN_STROKE_OPACITY, MAX_STROKE_OPACITY);
    }

    public void setHighlighterOpacityPercent(String engineName, int pct) {
        String key = KEY_HL_OPACITY_PREFIX + (engineName != null ? engineName : "CHISEL");
        prefs.edit().putInt(key, clamp(pct, MIN_STROKE_OPACITY, MAX_STROKE_OPACITY)).apply();
    }

    public DockEdge getStudioPillEdge() {
        return DockEdge.fromName(prefs.getString(KEY_STUDIO_PILL_EDGE, DockEdge.BOTTOM.name()));
    }

    public void setStudioPillEdge(DockEdge edge) {
        prefs.edit().putString(KEY_STUDIO_PILL_EDGE, (edge != null ? edge : DockEdge.BOTTOM).name()).apply();
    }

    public boolean isStudioPillCollapsed() {
        return prefs.getBoolean(KEY_STUDIO_PILL_COLLAPSED, false);
    }

    public void setStudioPillCollapsed(boolean collapsed) {
        prefs.edit().putBoolean(KEY_STUDIO_PILL_COLLAPSED, collapsed).apply();
    }

    // ==================== V5.2 STUDIO, FAVORITES & LIBRARY PREFS ====================

    private static final String KEY_STUDIO_PILL_FLOATING = "studioPillFloating";
    private static final String KEY_LINE_STYLE = "penLineStyle";
    private static final String KEY_STRAIGHTEN_LINES = "penStraightenLines";
    private static final String KEY_QUICK_COLOR_PREFIX = "quickColorSlot_";
    private static final String KEY_FAVORITE_PENS = "favoritePensJson";
    private static final String KEY_LIBRARY_VIEW_MODE = "libraryViewMode";
    private static final String KEY_LIBRARY_SORT_MODE = "librarySortMode";
    private static final String KEY_PINNED_COLLAPSED = "libraryPinnedCollapsed";

    private static final int[] DEFAULT_QUICK_COLORS = new int[] {
            0xFF342617, // Espresso
            0xFFA65D3F, // Terracotta
            0xFF4B6B56  // Sage
    };

    public enum LibraryViewMode {
        SPINE_LIST("List"),
        PAPERCLIP_GRID("Grid");

        public final String label;

        LibraryViewMode(String label) {
            this.label = label;
        }

        public static LibraryViewMode fromName(String name) {
            if (name != null) {
                for (LibraryViewMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return SPINE_LIST;
        }
    }

    public enum LibrarySortMode {
        RECENT("Recent"),
        TITLE("Title"),
        PAGES("Pages");

        public final String label;

        LibrarySortMode(String label) {
            this.label = label;
        }

        public static LibrarySortMode fromName(String name) {
            if (name != null) {
                for (LibrarySortMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return RECENT;
        }
    }

    public static final class FavoritePen {
        public final String id;
        public final boolean isHighlighter;
        public final String engineName;
        public final float sizeDp;
        public final int opacityPct;
        public final String lineStyle;
        public final boolean straightenLines;
        public final int color;

        public FavoritePen(String id, boolean isHighlighter, String engineName,
                           float sizeDp, int opacityPct, String lineStyle,
                           boolean straightenLines, int color) {
            this.id = (id != null && !id.isEmpty()) ? id : ("fp_" + UUID.randomUUID().toString().substring(0, 8));
            this.isHighlighter = isHighlighter;
            this.engineName = engineName != null ? engineName : (isHighlighter ? "CHISEL" : "BALLPOINT");
            this.sizeDp = sizeDp;
            this.opacityPct = opacityPct;
            this.lineStyle = lineStyle != null ? lineStyle : "SOLID";
            this.straightenLines = straightenLines;
            this.color = color;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("hl", isHighlighter);
                o.put("engine", engineName);
                o.put("size", sizeDp);
                o.put("opacity", opacityPct);
                o.put("line", lineStyle);
                o.put("straight", straightenLines);
                o.put("color", color);
            } catch (JSONException ignored) {
            }
            return o;
        }

        public static FavoritePen fromJson(JSONObject o) {
            return new FavoritePen(
                    o.optString("id"),
                    o.optBoolean("hl", false),
                    o.optString("engine", "BALLPOINT"),
                    (float) o.optDouble("size", DEFAULT_PEN_DP),
                    o.optInt("opacity", 100),
                    o.optString("line", "SOLID"),
                    o.optBoolean("straight", false),
                    o.optInt("color", ThemePalette.ESPRESSO)
            );
        }

        public boolean matchesConfig(boolean hl, String eng, float sz, int op, String ls, boolean str, int col) {
            return isHighlighter == hl
                    && engineName.equalsIgnoreCase(eng)
                    && Math.abs(sizeDp - sz) < 0.6f
                    && Math.abs(opacityPct - op) <= 2
                    && lineStyle.equalsIgnoreCase(ls)
                    && straightenLines == str
                    && color == col;
        }
    }

    public boolean isStudioPillFloating() {
        return prefs.getBoolean(KEY_STUDIO_PILL_FLOATING, false);
    }

    public void setStudioPillFloating(boolean floating) {
        prefs.edit().putBoolean(KEY_STUDIO_PILL_FLOATING, floating).apply();
    }

    public String getLineStyleName() {
        return prefs.getString(KEY_LINE_STYLE, "SOLID");
    }

    public void setLineStyleName(String lineStyle) {
        prefs.edit().putString(KEY_LINE_STYLE, lineStyle != null ? lineStyle : "SOLID").apply();
    }

    public boolean isStraightenLines() {
        return prefs.getBoolean(KEY_STRAIGHTEN_LINES, false);
    }

    public void setStraightenLines(boolean straighten) {
        prefs.edit().putBoolean(KEY_STRAIGHTEN_LINES, straighten).apply();
    }

    public int getQuickColorSlot(int slot) {
        int safe = Math.max(0, Math.min(2, slot));
        return prefs.getInt(KEY_QUICK_COLOR_PREFIX + safe, DEFAULT_QUICK_COLORS[safe]);
    }

    public void setQuickColorSlot(int slot, int color) {
        int safe = Math.max(0, Math.min(2, slot));
        prefs.edit().putInt(KEY_QUICK_COLOR_PREFIX + safe, color).apply();
    }

    public List<FavoritePen> getFavoritePens() {
        List<FavoritePen> list = new ArrayList<>();
        String raw = prefs.getString(KEY_FAVORITE_PENS, "");
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) list.add(FavoritePen.fromJson(o));
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public void saveFavoritePens(List<FavoritePen> list) {
        JSONArray arr = new JSONArray();
        for (FavoritePen fp : list) arr.put(fp.toJson());
        prefs.edit().putString(KEY_FAVORITE_PENS, arr.toString()).apply();
    }

    public void toggleFavoritePen(FavoritePen candidate) {
        List<FavoritePen> list = getFavoritePens();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).matchesConfig(candidate.isHighlighter, candidate.engineName,
                    candidate.sizeDp, candidate.opacityPct, candidate.lineStyle,
                    candidate.straightenLines, candidate.color)) {
                list.remove(i);
                saveFavoritePens(list);
                return;
            }
        }
        list.add(0, candidate);
        while (list.size() > 16) list.remove(list.size() - 1);
        saveFavoritePens(list);
    }

    public boolean isFavoritePen(boolean hl, String eng, float sz, int op, String ls, boolean str, int col) {
        for (FavoritePen fp : getFavoritePens()) {
            if (fp.matchesConfig(hl, eng, sz, op, ls, str, col)) return true;
        }
        return false;
    }

    public void removeFavoritePen(String id) {
        List<FavoritePen> list = getFavoritePens();
        list.removeIf(fp -> fp.id.equals(id));
        saveFavoritePens(list);
    }

    public LibraryViewMode getLibraryViewMode() {
        return LibraryViewMode.fromName(prefs.getString(KEY_LIBRARY_VIEW_MODE, LibraryViewMode.SPINE_LIST.name()));
    }

    public void setLibraryViewMode(LibraryViewMode mode) {
        prefs.edit().putString(KEY_LIBRARY_VIEW_MODE, (mode != null ? mode : LibraryViewMode.SPINE_LIST).name()).apply();
    }

    public LibrarySortMode getLibrarySortMode() {
        return LibrarySortMode.fromName(prefs.getString(KEY_LIBRARY_SORT_MODE, LibrarySortMode.RECENT.name()));
    }

    public void setLibrarySortMode(LibrarySortMode mode) {
        prefs.edit().putString(KEY_LIBRARY_SORT_MODE, (mode != null ? mode : LibrarySortMode.RECENT).name()).apply();
    }

    public boolean isPinnedCardCollapsed() {
        return prefs.getBoolean(KEY_PINNED_COLLAPSED, false);
    }

    public void setPinnedCardCollapsed(boolean collapsed) {
        prefs.edit().putBoolean(KEY_PINNED_COLLAPSED, collapsed).apply();
    }

    public List<Integer> getCustomSwatches() {
        List<Integer> list = new ArrayList<>();
        String raw = prefs.getString(KEY_CUSTOM_SWATCHES, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                try {
                    list.add(Color.parseColor(trimmed));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return list;
    }

    public void addCustomSwatch(int argbColor) {
        List<Integer> list = getCustomSwatches();
        list.remove(Integer.valueOf(argbColor));
        list.add(0, argbColor);
        while (list.size() > MAX_CUSTOM_SWATCHES) {
            list.remove(list.size() - 1);
        }
        saveCustomSwatches(list);
    }

    public void removeCustomSwatchAt(int index) {
        List<Integer> list = getCustomSwatches();
        if (index >= 0 && index < list.size()) {
            list.remove(index);
            saveCustomSwatches(list);
        }
    }

    private void saveCustomSwatches(List<Integer> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format("#%08X", list.get(i)));
        }
        prefs.edit().putString(KEY_CUSTOM_SWATCHES, sb.toString()).apply();
    }

    public String getColorDisplayName() {
        String hex = getColorHex();
        for (int i = 0; i < COLOR_HEX_PRESETS.length; i++) {
            if (COLOR_HEX_PRESETS[i].equalsIgnoreCase(hex)) {
                return COLOR_NAMES[i];
            }
        }
        return hex;
    }

    public String getSummary() {
        String dimLabel = isAutoDim() ? "Auto-Dim" : "Steady";
        return getStyle().label + " · " + getSizeDp() + "dp · "
                + getAlphaPercent() + "% · " + dimLabel;
    }

    public static void notifyPrefsChanged(Context context) {
        Intent intent = new Intent(ACTION_PREFS_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    public static int parseColorSafe(String hex, int fallback) {
        try {
            return Color.parseColor(hex);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
