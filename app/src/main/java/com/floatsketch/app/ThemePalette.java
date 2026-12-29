package com.floatsketch.app;

/**
 * Bespoke "Parchment & Espresso" editorial stationery palette built strictly
 * around the four signature tones:
 *   Cream #FBECDC · Deep Espresso #342617 · Champagne #E4C7AB · Khaki Bronze #765A40
 */
public final class ThemePalette {

    public static final int CREAM = 0xFFFBECDC;
    public static final int ESPRESSO = 0xFF342617;
    public static final int CHAMPAGNE = 0xFFE4C7AB;
    public static final int KHAKI = 0xFF765A40;

    public final boolean isDark;
    public final int bg;
    public final int card;
    public final int elevated;
    public final int border;
    public final int textPrimary;
    public final int textSecondary;
    public final int activePillBg;
    public final int activePillText;
    public final int trackBg;
    public final int dotBackdrop;
    public final int dockBg;
    public final int dockBorder;
    public final int dockIconIdle;
    public final int dockActiveBg;
    public final int dockActiveText;
    public final int dangerBg;
    public final int dangerText;
    public final int readyColor;
    public final int readyBg;
    public final int warnColor;
    public final int warnBg;
    public final int navBarBg;

    private ThemePalette(boolean isDark, int bg, int card, int elevated, int border,
                         int textPrimary, int textSecondary,
                         int activePillBg, int activePillText,
                         int trackBg, int dotBackdrop,
                         int dockBg, int dockBorder, int dockIconIdle,
                         int dockActiveBg, int dockActiveText,
                         int dangerBg, int dangerText,
                         int readyColor, int readyBg,
                         int warnColor, int warnBg,
                         int navBarBg) {
        this.isDark = isDark;
        this.bg = bg;
        this.card = card;
        this.elevated = elevated;
        this.border = border;
        this.textPrimary = textPrimary;
        this.textSecondary = textSecondary;
        this.activePillBg = activePillBg;
        this.activePillText = activePillText;
        this.trackBg = trackBg;
        this.dotBackdrop = dotBackdrop;
        this.dockBg = dockBg;
        this.dockBorder = dockBorder;
        this.dockIconIdle = dockIconIdle;
        this.dockActiveBg = dockActiveBg;
        this.dockActiveText = dockActiveText;
        this.dangerBg = dangerBg;
        this.dangerText = dangerText;
        this.readyColor = readyColor;
        this.readyBg = readyBg;
        this.warnColor = warnColor;
        this.warnBg = warnBg;
        this.navBarBg = navBarBg;
    }

    public static ThemePalette forTheme(BubblePrefs.AppTheme theme) {
        if (theme == BubblePrefs.AppTheme.ESPRESSO_DARK) {
            return new ThemePalette(
                    true,
                    0xFF1E160D, // Deep roasted background
                    0xFF2B2014, // Cards
                    0xFF342617, // Elevated Espresso surface
                    0x59765A40, // Khaki hairline border
                    CREAM,      // Cream primary typography
                    0xFFC2A386, // Soft khaki secondary labels
                    CHAMPAGNE,  // Champagne active pills
                    ESPRESSO,   // Espresso text on Champagne pills
                    0xFF171009, // Track inset
                    0x66765A40, // Subtle dot grid
                    0xF02B2014, // Floating dock bg
                    0x80765A40, // Floating dock border
                    CREAM,      // Dock idle icon
                    CHAMPAGNE,  // Dock active pill
                    ESPRESSO,   // Dock active icon
                    0xFF6B3529, // Warm terracotta-espresso stop fill
                    CREAM,
                    0xFFB4CFAF, // Muted sage-parchment ready
                    0x2684A98C,
                    CHAMPAGNE,
                    0x26E4C7AB,
                    0xFF241A10
            );
        }

        // Parchment Light (Signature Default)
        return new ThemePalette(
                false,
                CREAM,      // Warm Cream background
                CHAMPAGNE,  // Champagne elevated cards
                0xFFF3E2D0, // Soft parchment inner stage
                0x4D765A40, // Subtle 1dp Khaki border
                ESPRESSO,   // Deep Espresso primary text
                KHAKI,      // Khaki Bronze secondary labels
                ESPRESSO,   // Deep Espresso active pills
                CREAM,      // Cream text inside active pills
                0xFFD8B899, // Recessed Champagne track
                0x44765A40, // Warm stationery dot grid
                0xF2342617, // Rich Espresso floating dock (crisp contrast over any app)
                0x66E4C7AB, // Champagne rim
                CREAM,      // Cream idle icons
                CHAMPAGNE,  // Champagne active pill
                ESPRESSO,   // Espresso icon inside active pill
                0xFF6B3529, // Deep roasted terracotta stop fill
                CREAM,
                0xFF3A5A40, // Deep botanical sage ready
                0x263A5A40,
                0xFF765A40, // Khaki warn
                0x29765A40,
                0xFFF1DAC3
        );
    }
}
