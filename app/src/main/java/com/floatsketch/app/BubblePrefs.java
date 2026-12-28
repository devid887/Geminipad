package com.floatsketch.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * SharedPreferences-backed configuration for FloatSketch v4.0 Calm Matte Studio.
 */
public final class BubblePrefs {

    public static final String PREFS_NAME = "floatsketch_prefs";
    public static final String ACTION_PREFS_CHANGED = "com.floatsketch.app.action.PREFS_CHANGED";

    public static final int MIN_SIZE_DP = 38;
    public static final int MAX_SIZE_DP = 64;
    public static final int DEFAULT_SIZE_DP = 48;

    public static final int MIN_ALPHA = 25;
    public static final int MAX_ALPHA = 100;
    public static final int DEFAULT_ALPHA = 85;

    public static final boolean DEFAULT_AUTO_DIM = true;
    public static final String DEFAULT_COLOR_HEX = "#5B7C99";

    public static final String[] COLOR_HEX_PRESETS = new String[] {
            "#18181B",   // Obsidian
            "#E8E3D9",   // Warm Bone
            "#6B8F71",   // Sage
            "#C69C6D",   // Sand
            "#B85D53",   // Terracotta
            "#5B7C99",   // Slate Blue
            "#8B6F9C",   // Dusty Plum
            "#99EAE6DF"  // Frosted Mist
    };

    public static final String[] COLOR_NAMES = new String[] {
            "Obsidian",
            "Warm Bone",
            "Sage",
            "Sand",
            "Terracotta",
            "Slate Blue",
            "Dusty Plum",
            "Frosted Mist"
    };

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
        LIVE("Live", 0x00000000, 0x38EDE9E0, false),
        WARM_PAPER("Warm Paper", 0xFFF5F1E8, 0xFFD2CABB, true),
        MATTE_SLATE("Matte Slate", 0xFF141417, 0xFF2B2B33, false),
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
        RULED("Ruled");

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

    public static final float MIN_WRIST_REST_FRACTION = 0.15f;
    public static final float MAX_WRIST_REST_FRACTION = 0.50f;
    public static final float DEFAULT_WRIST_REST_FRACTION = 0.24f;

    private static final String KEY_STYLE = "style";
    private static final String KEY_COLOR_HEX = "colorHex";
    private static final String KEY_SIZE_DP = "sizeDp";
    private static final String KEY_ALPHA = "alpha";
    private static final String KEY_AUTO_DIM = "autoDim";
    private static final String KEY_DEFAULT_BOARD_MODE = "defaultBoardMode";
    private static final String KEY_LEGACY_CANVAS_MODE = "defaultCanvasMode";
    private static final String KEY_DEFAULT_PATTERN = "defaultBoardPattern";
    private static final String KEY_PALM_GUARD = "palmGuard";
    private static final String KEY_WRIST_REST_ENABLED = "wristRestEnabled";
    private static final String KEY_WRIST_REST_FRACTION = "wristRestFraction";

    private final SharedPreferences prefs;

    public BubblePrefs(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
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
