package com.floatsketch.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * SharedPreferences-backed configuration for the FloatSketch floating bubble
 * and default drawing canvas mode.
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
    public static final String DEFAULT_COLOR_HEX = "#2563EB";

    public static final String[] COLOR_HEX_PRESETS = new String[] {
            "#18181B", // Obsidian
            "#2563EB", // Cobalt
            "#059669", // Emerald
            "#E11D48", // Coral
            "#7C3AED", // Violet
            "#99FFFFFF" // Frosted Glass
    };

    public static final String[] COLOR_NAMES = new String[] {
            "Obsidian",
            "Cobalt",
            "Emerald",
            "Coral",
            "Violet",
            "Frosted Glass"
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

    public enum CanvasMode {
        TRANSPARENT("Screen"),
        DARK("Dark"),
        WHITE("White");

        public final String label;

        CanvasMode(String label) {
            this.label = label;
        }

        public CanvasMode next() {
            CanvasMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        public static CanvasMode fromName(String name) {
            if (name != null) {
                for (CanvasMode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) {
                        return m;
                    }
                }
            }
            return TRANSPARENT;
        }
    }

    private static final String KEY_STYLE = "style";
    private static final String KEY_COLOR_HEX = "colorHex";
    private static final String KEY_SIZE_DP = "sizeDp";
    private static final String KEY_ALPHA = "alpha";
    private static final String KEY_AUTO_DIM = "autoDim";
    private static final String KEY_DEFAULT_CANVAS_MODE = "defaultCanvasMode";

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

    public CanvasMode getDefaultCanvasMode() {
        return CanvasMode.fromName(
                prefs.getString(KEY_DEFAULT_CANVAS_MODE, CanvasMode.TRANSPARENT.name())
        );
    }

    public void setDefaultCanvasMode(CanvasMode mode) {
        CanvasMode safe = (mode != null) ? mode : CanvasMode.TRANSPARENT;
        prefs.edit().putString(KEY_DEFAULT_CANVAS_MODE, safe.name()).apply();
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
        String dimLabel = isAutoDim() ? "Auto-Dim" : "Always Bright";
        return getStyle().label + " • " + getSizeDp() + "dp • "
                + getAlphaPercent() + "% • " + dimLabel;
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
