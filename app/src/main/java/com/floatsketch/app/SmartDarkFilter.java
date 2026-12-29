package com.floatsketch.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;

/**
 * Document-aware 3-mode PDF reading appearance engine for FloatSketch v5.1:
 * - ORIGINAL: crisp native PDF rendering.
 * - WARM_PARCHMENT: soft warm cream glaze reducing eye strain.
 * - SMART_DARK: luminance-inverting, hue-preserving transformation so white textbook
 *   pages become calm dark espresso/charcoal with cream text while saturated photos,
 *   graphs, and diagrams keep natural recognizable colors.
 */
public final class SmartDarkFilter {

    public enum Mode {
        ORIGINAL("Original"),
        WARM_PARCHMENT("Warm"),
        SMART_DARK("Smart Dark");

        public final String label;

        Mode(String label) {
            this.label = label;
        }

        public static Mode fromName(String name) {
            if (name != null) {
                for (Mode m : values()) {
                    if (m.name().equalsIgnoreCase(name)) return m;
                }
            }
            return ORIGINAL;
        }

        public Mode next() {
            Mode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public static final int WARM_PARCHMENT_GLAZE = 0x28FBECDC;

    // Luminance-inverting, hue-preserving 4x5 ColorMatrix fallback (e.g. for fast preview)
    private static final ColorMatrixColorFilter HUE_PRESERVING_DARK_FILTER = new ColorMatrixColorFilter(
            new ColorMatrix(new float[] {
                    -0.33f, -0.67f, -0.67f, 0f, 255f,
                    -0.33f, -0.67f, -0.67f, 0f, 255f,
                    -0.33f, -0.67f, -0.67f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
            })
    );

    private SmartDarkFilter() {
    }

    /**
     * Applies a fast hue-preserving dark filter directly onto a Paint when needed.
     */
    public static void applyFastFilter(Paint paint, Mode mode) {
        if (paint == null) return;
        if (mode == Mode.SMART_DARK) {
            paint.setColorFilter(HUE_PRESERVING_DARK_FILTER);
        } else {
            paint.setColorFilter(null);
        }
    }

    /**
     * Produces a cached Smart-Dark bitmap from a rendered PDF page using per-pixel
     * HSL lightness inversion mapped onto FloatSketch's calm Espresso (#1E160D) →
     * Cream (#F5ECE0) palette while preserving colorful photos and diagrams naturally.
     */
    public static Bitmap transformToSmartDark(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);

        int[] row = new int[w];
        float[] hsl = new float[3];

        // Target dark paper (#1E160D) and warm ink (#F5ECE0)
        final int bgR = 0x1E, bgG = 0x16, bgB = 0x0D;
        final int fgR = 0xF5, fgG = 0xEC, fgB = 0xE0;

        for (int y = 0; y < h; y++) {
            src.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = row[x];
                int a = (c >>> 24) & 0xFF;
                if (a == 0) continue;

                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;

                rgbToHsl(r, g, b, hsl);
                float sat = hsl[1];
                float lum = hsl[2];

                // Neutral/near-neutral pixels (text, white page, gray rules):
                // map cleanly onto warm dark espresso → cream ramp for effortless reading.
                if (sat < 0.22f) {
                    float inv = 1f - lum;
                    int nr = Math.round(bgR + (fgR - bgR) * inv);
                    int ng = Math.round(bgG + (fgG - bgG) * inv);
                    int nb = Math.round(bgB + (fgB - bgB) * inv);
                    row[x] = (a << 24) | (nr << 16) | (ng << 8) | nb;
                } else {
                    // Colorful diagrams, highlighted text & photographs:
                    // keep natural hue & saturation, only gently dampen blazing white lightness
                    // so colors remain accurate without glare.
                    float adjustedLum;
                    if (sat >= 0.45f) {
                        adjustedLum = lum > 0.85f ? 0.78f : Math.max(0.18f, lum);
                    } else {
                        // Softly tinted background callout boxes: invert lightness smoothly
                        adjustedLum = 0.16f + (1f - lum) * 0.68f;
                    }
                    row[x] = hslToArgb(a, hsl[0], sat, adjustedLum);
                }
            }
            out.setPixels(row, 0, w, 0, y, w, 1);
        }
        return out;
    }

    private static void rgbToHsl(int r, int g, int b, float[] out) {
        float rf = r / 255f;
        float gf = g / 255f;
        float bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float delta = max - min;

        float l = (max + min) * 0.5f;
        float h = 0f;
        float s = 0f;
        if (delta > 0.0001f) {
            s = l > 0.5f ? delta / (2f - max - min) : delta / (max + min);
            if (max == rf) {
                h = ((gf - bf) / delta) + (gf < bf ? 6f : 0f);
            } else if (max == gf) {
                h = ((bf - rf) / delta) + 2f;
            } else {
                h = ((rf - gf) / delta) + 4f;
            }
            h /= 6f;
        }
        out[0] = h;
        out[1] = s;
        out[2] = l;
    }

    private static int hslToArgb(int a, float h, float s, float l) {
        float r, g, b;
        if (s <= 0.0001f) {
            r = g = b = l;
        } else {
            float q = l < 0.5f ? l * (1f + s) : l + s - l * s;
            float p = 2f * l - q;
            r = hueToRgb(p, q, h + 1f / 3f);
            g = hueToRgb(p, q, h);
            b = hueToRgb(p, q, h - 1f / 3f);
        }
        int ri = clamp255(Math.round(r * 255f));
        int gi = clamp255(Math.round(g * 255f));
        int bi = clamp255(Math.round(b * 255f));
        return (a << 24) | (ri << 16) | (gi << 8) | bi;
    }

    private static float hueToRgb(float p, float q, float t) {
        if (t < 0f) t += 1f;
        if (t > 1f) t -= 1f;
        if (t < 1f / 6f) return p + (q - p) * 6f * t;
        if (t < 0.5f) return q;
        if (t < 2f / 3f) return p + (q - p) * (2f / 3f - t) * 6f;
        return p;
    }

    private static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /**
     * Convenience helper returning an ARGB color useful for UI preview chips.
     */
    public static int previewSwatchColor(Mode mode) {
        switch (mode) {
            case WARM_PARCHMENT:
                return ThemePalette.CREAM;
            case SMART_DARK:
                return 0xFF1E160D;
            case ORIGINAL:
            default:
                return Color.WHITE;
        }
    }
}
