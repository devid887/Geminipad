package com.floatsketch.app;

import android.graphics.Typeface;

/**
 * Guaranteed built-in Android font & handwriting styles for FloatSketch v5.1.1.
 * 100% offline, zero external font asset risks, live preview friendly.
 */
public final class FontRegistry {

    public static final float MIN_FONT_SP = 10f;
    public static final float MAX_FONT_SP = 64f;
    public static final float DEFAULT_FONT_SP = 18f;
    public static final float MIN_SIZE_SP = MIN_FONT_SP;
    public static final float MAX_SIZE_SP = MAX_FONT_SP;
    public static final float DEFAULT_SIZE_SP = DEFAULT_FONT_SP;

    public enum FontStyle {
        NEAT_PRINT("NEAT_PRINT", "Neat Print", "casual"),
        CURSIVE_SCRIPT("CURSIVE_SCRIPT", "Cursive Script", "cursive"),
        EDITORIAL_SERIF("EDITORIAL_SERIF", "Editorial Serif", "serif"),
        CLEAN_SANS("CLEAN_SANS", "Clean Sans", "sans-serif"),
        TYPEWRITER_MONO("TYPEWRITER_MONO", "Typewriter Mono", "monospace"),
        COMPACT_CONDENSED("COMPACT_CONDENSED", "Compact Condensed", "sans-serif-condensed");

        public final String id;
        public final String label;
        public final String familyName;

        FontStyle(String id, String label, String familyName) {
            this.id = id;
            this.label = label;
            this.familyName = familyName;
        }

        public static FontStyle fromId(String id) {
            if (id != null) {
                for (FontStyle s : values()) {
                    if (s.id.equalsIgnoreCase(id)) return s;
                }
            }
            return EDITORIAL_SERIF;
        }
    }

    private FontRegistry() {
    }

    public static FontStyle fromId(String id) {
        return FontStyle.fromId(id);
    }

    public static Typeface getTypeface(FontStyle style, boolean bold, boolean italic) {
        int tfStyle = Typeface.NORMAL;
        if (bold && italic) tfStyle = Typeface.BOLD_ITALIC;
        else if (bold) tfStyle = Typeface.BOLD;
        else if (italic) tfStyle = Typeface.ITALIC;

        FontStyle safe = (style != null) ? style : FontStyle.EDITORIAL_SERIF;
        Typeface base;
        switch (safe) {
            case EDITORIAL_SERIF:
                base = Typeface.SERIF;
                break;
            case CLEAN_SANS:
                base = Typeface.SANS_SERIF;
                break;
            case TYPEWRITER_MONO:
                base = Typeface.MONOSPACE;
                break;
            case NEAT_PRINT:
            case CURSIVE_SCRIPT:
            case COMPACT_CONDENSED:
            default:
                base = Typeface.create(safe.familyName, tfStyle);
                return base;
        }
        return Typeface.create(base, tfStyle);
    }

    public static Typeface getTypeface(String styleId, boolean bold, boolean italic) {
        return getTypeface(FontStyle.fromId(styleId), bold, italic);
    }

    public static float clampSizeSp(float sp) {
        return Math.max(MIN_FONT_SP, Math.min(MAX_FONT_SP, sp));
    }
}
