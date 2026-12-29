package com.floatsketch.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * FloatSketch v5.1.1 "Parchment & Espresso" Editorial Studio Dashboard (by DEV STUDIO).
 * 3-tab bottom navigation:
 *  - Library (default launch screen): Saved Notebooks & PDFs
 *  - Studio: Strictly floating overlay controls, Quick-Draw QS mode & Bubble Designer
 *  - Settings: Storage & Memory, Privacy & Offline Mode, Appearance & Workspace
 */
public class MainActivity extends Activity {

    private static final int REQ_POST_NOTIFICATIONS = 501;
    private static final int REQ_OPEN_PDF = 502;
    private static final int REQ_BACKUP_EXPORT = 503;
    private static final int REQ_BACKUP_RESTORE = 504;
    private static final String STATE_TAB = "state_active_tab";
    private static final String STATE_SPLASH_SHOWN = "state_splash_shown";
    private static final int TAB_LIBRARY = 0;
    private static final int TAB_STUDIO = 1;
    private static final int TAB_SETTINGS = 2;
    private static final int FILTER_ALL = 0;
    private static final int FILTER_NOTEBOOKS = 1;
    private static final int FILTER_PDFS = 2;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService importExecutor = Executors.newSingleThreadExecutor();
    private final Runnable refreshRunnable = this::refreshStatus;

    private BubblePrefs prefs;
    private ThemePalette palette;
    private int activeTab = TAB_LIBRARY;
    private int libraryFilter = FILTER_ALL;
    private boolean splashShown = false;

    // Navigation containers
    private ScrollView libraryScroll;
    private ScrollView studioScroll;
    private ScrollView settingsScroll;
    private LinearLayout navLibraryBtn;
    private IconGlyphView navLibraryIcon;
    private TextView navLibraryLabel;
    private LinearLayout navStudioBtn;
    private IconGlyphView navStudioIcon;
    private TextView navStudioLabel;
    private LinearLayout navSettingsBtn;
    private IconGlyphView navSettingsIcon;
    private TextView navSettingsLabel;

    // Studio controls
    private BubbleView previewBubble;
    private TextView previewSpecPill;
    private TextView primaryToggleBtn;
    private TextView overlayChipText;
    private View overlayChipDot;
    private TextView notifChipText;
    private View notifChipDot;
    private final Map<BubblePrefs.AppTheme, TextView> themeButtons = new EnumMap<>(BubblePrefs.AppTheme.class);
    private final Map<BubblePrefs.Style, TextView> styleButtons = new EnumMap<>(BubblePrefs.Style.class);
    private final Map<BubblePrefs.BoardMode, LinearLayout> boardButtons = new EnumMap<>(BubblePrefs.BoardMode.class);
    private final Map<BubblePrefs.BoardPattern, TextView> patternButtons = new EnumMap<>(BubblePrefs.BoardPattern.class);
    private View[] colorSwatches;
    private TextView colorNamePill;
    private TextView sizeReadoutPill;
    private TextView alphaReadoutPill;
    private Switch autoDimSwitch;
    private Switch palmGuardSwitch;
    private Switch offlineModeSwitch;
    private View aiConfigCard;
    private TextView packStatusPill;
    private TextView deletePackBtn;

    // Storage & memory readouts
    private TextView storageNotebooksVal;
    private TextView storagePdfsVal;
    private TextView storageStickersVal;
    private TextView storageCacheVal;
    private TextView storageTotalVal;
    private TextView ramUsageVal;

    // Library dynamic containers
    private TextView[] filterChips;
    private TextView nbSectionHeader;
    private TextView pdfSectionHeader;
    private LinearLayout notebooksContainer;
    private LinearLayout recentPdfsContainer;
    private boolean wideScreen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashGuard.install(this);
        prefs = new BubblePrefs(this);
        palette = prefs.getPalette();
        wideScreen = getResources().getConfiguration().screenWidthDp >= 600;

        if (savedInstanceState != null) {
            activeTab = savedInstanceState.getInt(STATE_TAB, TAB_LIBRARY);
            splashShown = savedInstanceState.getBoolean(STATE_SPLASH_SHOWN, false);
        }

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(!palette.isDark);
        controller.setAppearanceLightNavigationBars(!palette.isDark);

        FrameLayout outerHost = new FrameLayout(this);
        View rootView = buildRootView();
        outerHost.addView(rootView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (!splashShown) {
            splashShown = true;
            View splash = buildSplashOverlay();
            outerHost.addView(splash, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            uiHandler.postDelayed(() -> splash.animate()
                    .alpha(0f)
                    .setDuration(420)
                    .withEndAction(() -> outerHost.removeView(splash))
                    .start(), 680);
        }

        outerHost.setFilterTouchesWhenObscured(true);
        setContentView(outerHost);

        switchTab(activeTab);
        refreshStudioUi();
        refreshStatus();
        refreshLibrary();
        checkHandwritingPack();
        CrashGuard.showPendingCrashDialogIfAny(this, palette);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, activeTab);
        outState.putBoolean(STATE_SPLASH_SHOWN, splashShown);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshLibrary();
        checkHandwritingPack();
        if (activeTab == TAB_SETTINGS) refreshStorageStatsAsync();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(refreshRunnable);
        importExecutor.shutdown();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Toast.makeText(
                    this,
                    granted ? "Notifications enabled" : "Notifications denied",
                    Toast.LENGTH_SHORT
            ).show();
            refreshStatus();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_OPEN_PDF) {
            Toast.makeText(this, "Importing PDF to library…", Toast.LENGTH_SHORT).show();
            final String displayName = queryDisplayName(uri);
            importExecutor.execute(() -> {
                LibraryStore.PdfEntry imported =
                        LibraryStore.importPdfFromUri(getApplicationContext(), uri, displayName);
                uiHandler.post(() -> {
                    if (imported == null) {
                        Toast.makeText(this, "Could not import PDF", Toast.LENGTH_LONG).show();
                        return;
                    }
                    refreshLibrary();
                    openPdfAnnotator(imported.id);
                });
            });
        } else if (requestCode == REQ_BACKUP_EXPORT) {
            Toast.makeText(this, "Creating portable backup…", Toast.LENGTH_SHORT).show();
            importExecutor.execute(() -> {
                BackupManager.Result res = BackupManager.exportBackupToUri(getApplicationContext(), uri);
                uiHandler.post(() -> Toast.makeText(this, res.message, Toast.LENGTH_LONG).show());
            });
        } else if (requestCode == REQ_BACKUP_RESTORE) {
            Toast.makeText(this, "Restoring backup…", Toast.LENGTH_SHORT).show();
            importExecutor.execute(() -> {
                BackupManager.Result res = BackupManager.restoreBackupFromUri(getApplicationContext(), uri);
                uiHandler.post(() -> {
                    Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                    if (res.ok) refreshLibrary();
                });
            });
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.trim().isEmpty()) return name.trim();
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "PDF Document";
    }

    private View buildRootView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(palette.bg);

        FrameLayout contentFrame = new FrameLayout(this);
        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);

        libraryScroll = buildLibraryPage();
        studioScroll = buildStudioPage();
        settingsScroll = buildSettingsPage();

        contentFrame.addView(libraryScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        contentFrame.addView(studioScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        contentFrame.addView(settingsScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(contentFrame, frameLp);

        LinearLayout bottomNav = buildBottomNav();
        root.addView(bottomNav, matchWrap());

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            contentFrame.setPadding(bars.left, bars.top, bars.right, 0);
            bottomNav.setPadding(dp(12) + bars.left, dp(8), dp(12) + bars.right, dp(10) + bars.bottom);
            return insets;
        });

        return root;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setBackgroundColor(palette.navBarBg);
        nav.setElevation(dp(8));

        navLibraryBtn = makeNavItem(IconGlyphView.Glyph.LIBRARY, "Library", () -> switchTab(TAB_LIBRARY));
        navLibraryIcon = (IconGlyphView) navLibraryBtn.getChildAt(0);
        navLibraryLabel = (TextView) navLibraryBtn.getChildAt(1);

        navStudioBtn = makeNavItem(IconGlyphView.Glyph.STUDIO, "Studio", () -> switchTab(TAB_STUDIO));
        navStudioIcon = (IconGlyphView) navStudioBtn.getChildAt(0);
        navStudioLabel = (TextView) navStudioBtn.getChildAt(1);

        navSettingsBtn = makeNavItem(IconGlyphView.Glyph.SETTINGS, "Settings", () -> switchTab(TAB_SETTINGS));
        navSettingsIcon = (IconGlyphView) navSettingsBtn.getChildAt(0);
        navSettingsLabel = (TextView) navSettingsBtn.getChildAt(1);

        nav.addView(navLibraryBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(navStudioBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(navSettingsBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return nav;
    }

    private LinearLayout makeNavItem(IconGlyphView.Glyph glyph, String label, Runnable onClick) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(10), dp(6), dp(10), dp(6));
        item.setClickable(true);
        item.setFocusable(true);
        item.setOnClickListener(v -> onClick.run());

        IconGlyphView icon = new IconGlyphView(this, glyph, label);
        icon.setButtonSizeDp(28);
        icon.setClickable(false);
        icon.setFocusable(false);
        item.addView(icon);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.SERIF, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(2);
        item.addView(tv, tlp);
        return item;
    }

    private void switchTab(int tab) {
        activeTab = tab;
        libraryScroll.setVisibility(tab == TAB_LIBRARY ? View.VISIBLE : View.GONE);
        studioScroll.setVisibility(tab == TAB_STUDIO ? View.VISIBLE : View.GONE);
        settingsScroll.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        styleNavItem(navLibraryIcon, navLibraryLabel, tab == TAB_LIBRARY);
        styleNavItem(navStudioIcon, navStudioLabel, tab == TAB_STUDIO);
        styleNavItem(navSettingsIcon, navSettingsLabel, tab == TAB_SETTINGS);
        if (tab == TAB_LIBRARY) {
            refreshLibrary();
        } else if (tab == TAB_SETTINGS) {
            refreshStorageStatsAsync();
            checkHandwritingPack();
        }
    }

    private void styleNavItem(IconGlyphView icon, TextView label, boolean active) {
        icon.setActive(active);
        icon.setAccentColor(palette.activePillBg);
        icon.setActiveIconColor(palette.activePillText);
        icon.setIdleIconColor(palette.textSecondary);
        label.setTextColor(active ? palette.textPrimary : palette.textSecondary);
    }

    // ==================== STUDIO TAB (FLOATING OVERLAY ONLY) ====================

    private ScrollView buildStudioPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout outer = new FrameLayout(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(16), dp(20), dp(24));

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                wideScreen
                        ? FrameLayout.LayoutParams.MATCH_PARENT
                        : Math.min(dp(560), getResources().getDisplayMetrics().widthPixels),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        outer.addView(content, contentLp);

        content.addView(buildHeader("Studio", "5.1.2", true), matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Floating overlay, Quick-Draw tile & bubble designer");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        content.addView(subtitle, subLp);

        View previewCard = buildPreviewCard();
        View ctaButton = buildPrimaryCta();
        View permissionsCard = buildPermissionsCard();
        View quickDrawCard = buildQuickDrawCard();
        View bubbleDesignCard = buildBubbleDesignCard();
        View liveSessionCard = buildLiveCaptureCard();
        View footer = buildDevStudioFooter();

        if (wideScreen) {
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);
            columns.setBaselineAligned(false);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(previewCard, cardLp(14));
            leftCol.addView(permissionsCard, cardLp(14));
            leftCol.addView(ctaButton, cardLp(14));
            leftCol.addView(liveSessionCard, matchWrap());

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.addView(quickDrawCard, cardLp(14));
            rightCol.addView(bubbleDesignCard, matchWrap());

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.45f);
            leftLp.setMarginEnd(dp(16));
            columns.addView(leftCol, leftLp);
            columns.addView(rightCol, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.55f));
            content.addView(columns, matchWrap());
        } else {
            content.addView(previewCard, cardLp(14));
            content.addView(ctaButton, cardLp(14));
            content.addView(permissionsCard, cardLp(14));
            content.addView(quickDrawCard, cardLp(14));
            content.addView(bubbleDesignCard, cardLp(14));
            content.addView(liveSessionCard, matchWrap());
        }

        content.addView(footer, matchWrap());
        scroll.addView(outer);
        return scroll;
    }

    // ==================== SETTINGS TAB ====================

    private ScrollView buildSettingsPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout outer = new FrameLayout(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(16), dp(20), dp(28));

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                wideScreen
                        ? FrameLayout.LayoutParams.MATCH_PARENT
                        : Math.min(dp(560), getResources().getDisplayMetrics().widthPixels),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        outer.addView(content, contentLp);

        content.addView(buildHeader("Settings", null, true), matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Storage, offline privacy, workspace & theme preferences");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        content.addView(subtitle, subLp);

        View storageCard = buildStorageAndMemoryCard();
        View privacyCard = buildPrivacyAndOfflineCard();
        aiConfigCard = buildOptionalAiCard();
        aiConfigCard.setVisibility(prefs.isOfflineMode() ? View.GONE : View.VISIBLE);
        View appearanceCard = buildThemeAndWorkspaceCard();
        View boardCard = buildDefaultBoardCard();
        View toolbarCard = buildToolbarCustomizationCard();
        View aboutCard = buildAboutCard();

        if (wideScreen) {
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);
            columns.setBaselineAligned(false);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(storageCard, cardLp(14));
            leftCol.addView(privacyCard, cardLp(14));
            leftCol.addView(aiConfigCard, matchWrap());

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.addView(appearanceCard, cardLp(14));
            rightCol.addView(boardCard, cardLp(14));
            rightCol.addView(toolbarCard, cardLp(14));
            rightCol.addView(aboutCard, matchWrap());

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.48f);
            leftLp.setMarginEnd(dp(16));
            columns.addView(leftCol, leftLp);
            columns.addView(rightCol, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.52f));
            content.addView(columns, matchWrap());
        } else {
            content.addView(storageCard, cardLp(14));
            content.addView(privacyCard, cardLp(14));
            content.addView(aiConfigCard, cardLp(14));
            content.addView(appearanceCard, cardLp(14));
            content.addView(boardCard, cardLp(14));
            content.addView(toolbarCard, cardLp(14));
            content.addView(aboutCard, matchWrap());
        }

        content.addView(buildDevStudioFooter(), matchWrap());
        scroll.addView(outer);
        return scroll;
    }

    private View buildHeader(String heading, String badge, boolean showThemeToggle) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(heading);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 29);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextColor(palette.textPrimary);
        header.addView(title);

        if (badge != null) {
            TextView versionPill = new TextView(this);
            versionPill.setText(badge);
            versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            versionPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            versionPill.setTextColor(palette.textSecondary);
            versionPill.setPadding(dp(8), dp(3), dp(8), dp(3));
            versionPill.setBackground(makeRect(palette.card, dp(999), palette.border, dp(1)));
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            vp.setMarginStart(dp(10));
            header.addView(versionPill, vp);
        }

        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        if (showThemeToggle) {
            IconGlyphView themeBtn = new IconGlyphView(this, IconGlyphView.Glyph.SUN_MOON, "Toggle theme");
            themeBtn.setButtonSizeDp(36);
            themeBtn.setIdleIconColor(palette.textPrimary);
            themeBtn.setAccentColor(palette.card);
            themeBtn.setOnClickListener(v -> {
                BubblePrefs.AppTheme next = (prefs.getAppTheme() == BubblePrefs.AppTheme.PARCHMENT_LIGHT)
                        ? BubblePrefs.AppTheme.ESPRESSO_DARK
                        : BubblePrefs.AppTheme.PARCHMENT_LIGHT;
                prefs.setAppTheme(next);
                BubblePrefs.notifyPrefsChanged(this);
                recreate();
            });
            header.addView(themeBtn);
        }
        return header;
    }

    private View buildPreviewCard() {
        LinearLayout card = makeCard();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView micro = makeSectionHeader("Studio Preview");
        micro.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(micro);

        previewSpecPill = makeMonoValuePill();
        top.addView(previewSpecPill);
        card.addView(top, matchWrap());

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(makeRect(palette.elevated, dp(16), palette.border, dp(1)));
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(136));
        stageLp.topMargin = dp(12);
        stage.setLayoutParams(stageLp);

        EditorialDotBackdrop backdrop = new EditorialDotBackdrop(this, palette.dotBackdrop);
        stage.addView(backdrop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        previewBubble = new BubbleView(this);
        previewBubble.setDockedRight(true);
        previewBubble.setOnClickListener(v -> pulsePreviewDim());
        stage.addView(previewBubble, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView tapNote = new TextView(this);
        tapNote.setText("Tap bubble to preview idle dim");
        tapNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tapNote.setTextColor(palette.textSecondary);
        FrameLayout.LayoutParams noteLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START
        );
        noteLp.setMargins(dp(12), 0, 0, dp(9));
        stage.addView(tapNote, noteLp);

        card.addView(stage);
        return card;
    }

    private View buildBubbleDesignCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Bubble Design Studio"));

        LinearLayout styleTrack = makeSegmentTrack(10);
        for (BubblePrefs.Style style : BubblePrefs.Style.values()) {
            TextView pill = makeSegmentPill(style.label);
            pill.setOnClickListener(v -> {
                prefs.setStyle(style);
                onPrefsChanged();
            });
            styleButtons.put(style, pill);
            styleTrack.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(styleTrack, matchWrap());

        LinearLayout colorHeader = new LinearLayout(this);
        colorHeader.setOrientation(LinearLayout.HORIZONTAL);
        colorHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chLp = matchWrap();
        chLp.topMargin = dp(16);
        chLp.bottomMargin = dp(10);
        colorHeader.setLayoutParams(chLp);

        colorHeader.addView(makeRowTitle("Bubble Tone"),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        colorNamePill = makeMonoValuePill();
        colorHeader.addView(colorNamePill);
        card.addView(colorHeader);

        colorSwatches = new View[BubblePrefs.COLOR_HEX_PRESETS.length];
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = matchWrap();
            if (r == 0) rlp.bottomMargin = dp(10);
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                final String hex = BubblePrefs.COLOR_HEX_PRESETS[idx];

                FrameLayout cell = new FrameLayout(this);
                cell.setLayoutParams(new LinearLayout.LayoutParams(0, dp(42), 1f));

                View swatch = new View(this);
                int size = dp(34);
                swatch.setLayoutParams(new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
                swatch.setContentDescription(BubblePrefs.COLOR_NAMES[idx]);
                swatch.setOnClickListener(v -> {
                    prefs.setColorHex(hex);
                    onPrefsChanged();
                });

                colorSwatches[idx] = swatch;
                cell.addView(swatch);
                row.addView(cell);
            }
            card.addView(row, rlp);
        }

        sizeReadoutPill = addSliderHeader(card, "Size", 14);
        SeekBar sizeSeek = makeStyledSeekBar(BubblePrefs.MAX_SIZE_DP - BubblePrefs.MIN_SIZE_DP);
        sizeSeek.setProgress(prefs.getSizeDp() - BubblePrefs.MIN_SIZE_DP);
        sizeSeek.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    prefs.setSizeDp(BubblePrefs.MIN_SIZE_DP + progress);
                    onPrefsChanged();
                }
            }
        });
        card.addView(sizeSeek, matchWrap());

        alphaReadoutPill = addSliderHeader(card, "Opacity", 12);
        SeekBar alphaSeek = makeStyledSeekBar(BubblePrefs.MAX_ALPHA - BubblePrefs.MIN_ALPHA);
        alphaSeek.setProgress(prefs.getAlphaPercent() - BubblePrefs.MIN_ALPHA);
        alphaSeek.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    prefs.setAlphaPercent(BubblePrefs.MIN_ALPHA + progress);
                    onPrefsChanged();
                }
            }
        });
        card.addView(alphaSeek, matchWrap());

        LinearLayout dimRow = makeSwitchRow(
                "Auto-Dim when idle",
                "Softens to 40% after 3s of inactivity",
                prefs.isAutoDim(),
                (buttonView, checked) -> {
                    prefs.setAutoDim(checked);
                    onPrefsChanged();
                }
        );
        autoDimSwitch = (Switch) dimRow.getChildAt(1);
        card.addView(dimRow);
        return card;
    }

    private View buildSplashOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(palette.bg);
        overlay.setClickable(true);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout badge = new FrameLayout(this);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(0xFF222120);
        badge.setBackground(badgeBg);
        badge.setElevation(dp(8));
        ImageView quill = new ImageView(this);
        quill.setImageResource(R.drawable.ic_launcher_foreground);
        badge.addView(quill, new FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER));
        center.addView(badge, new LinearLayout.LayoutParams(dp(92), dp(92)));

        TextView appTitle = new TextView(this);
        appTitle.setText("FloatSketch");
        appTitle.setTypeface(Typeface.SERIF, Typeface.BOLD);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        appTitle.setTextColor(palette.textPrimary);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        center.addView(appTitle, tlp);

        overlay.addView(center, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout brandFoot = new LinearLayout(this);
        brandFoot.setOrientation(LinearLayout.HORIZONTAL);
        brandFoot.setGravity(Gravity.CENTER);
        ImageView pencil = new ImageView(this);
        pencil.setImageResource(R.drawable.ic_qs_pencil);
        pencil.setColorFilter(palette.textSecondary);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(16), dp(16));
        pLp.setMarginEnd(dp(7));
        brandFoot.addView(pencil, pLp);

        TextView devLabel = new TextView(this);
        devLabel.setText("BY DEV STUDIO");
        devLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        devLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        devLabel.setLetterSpacing(0.22f);
        devLabel.setTextColor(palette.textSecondary);
        brandFoot.addView(devLabel);

        FrameLayout.LayoutParams bfp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bfp.bottomMargin = dp(46);
        overlay.addView(brandFoot, bfp);
        return overlay;
    }

    private View buildDevStudioFooter() {
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(20), 0, dp(6));

        ImageView pencil = new ImageView(this);
        pencil.setImageResource(R.drawable.ic_qs_pencil);
        pencil.setColorFilter(palette.textSecondary);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(13), dp(13));
        pLp.setMarginEnd(dp(6));
        foot.addView(pencil, pLp);

        TextView tv = new TextView(this);
        tv.setText("FloatSketch · by DEV STUDIO");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setLetterSpacing(0.08f);
        tv.setTextColor(palette.textSecondary);
        foot.addView(tv);
        return foot;
    }

    private View buildQuickDrawCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Quick Settings Tile"));
        LinearLayout qdRow = makeSwitchRow(
                "Quick-Draw Mode (Zero Bubble)",
                "QS Pencil tile opens pad directly & closes cleanly after Copy/Save/Hide",
                prefs.isQuickDrawNoBubble(),
                (buttonView, checked) -> {
                    prefs.setQuickDrawNoBubble(checked);
                    FloatSketchTileService.requestTileRefresh(this);
                    onPrefsChanged();
                }
        );
        card.addView(qdRow);

        TextView hint = new TextView(this);
        hint.setText("Tip: Pull down Android Quick Settings, tap Edit, and drag the FloatSketch Pencil tile into your shade for instant drawing over any app.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams hlp = matchWrap();
        hlp.topMargin = dp(10);
        card.addView(hint, hlp);
        return card;
    }

    private View buildLiveCaptureCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Live Screen Capture"));
        card.addView(makeSwitchRow(
                "Ask Once Per Session",
                "Keep one active projection session so Copy & Share skip repeated prompts",
                prefs.isLiveSessionMode(),
                (buttonView, checked) -> {
                    prefs.setLiveSessionMode(checked);
                    if (!checked) ScreenCaptureService.endActiveSession(this);
                    onPrefsChanged();
                }
        ));
        return card;
    }

    private View buildStorageAndMemoryCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Storage & Memory"));

        storageNotebooksVal = addStatRow(card, "Notebooks", "Calculating…", 10);
        storagePdfsVal = addStatRow(card, "Saved PDFs", "Calculating…", 6);
        storageStickersVal = addStatRow(card, "Stickers & GIFs", "Calculating…", 6);
        storageCacheVal = addStatRow(card, "Temp Cache", "Calculating…", 6);
        storageTotalVal = addStatRow(card, "Total App Storage", "Calculating…", 8);
        ramUsageVal = addStatRow(card, "Active App RAM", formatRamUsage(), 6);

        TextView clearCacheBtn = new TextView(this);
        clearCacheBtn.setText("Clear Temp Cache");
        clearCacheBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        clearCacheBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        clearCacheBtn.setGravity(Gravity.CENTER);
        clearCacheBtn.setTextColor(palette.textPrimary);
        clearCacheBtn.setBackground(makeRipple(palette.elevated, dp(999), palette.border, dp(1)));
        clearCacheBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        clearCacheBtn.setOnClickListener(v -> clearTempCacheAndRefresh());
        LinearLayout.LayoutParams cclp = matchWrap();
        cclp.topMargin = dp(12);
        card.addView(clearCacheBtn, cclp);

        card.addView(makeSwitchRow(
                "Low-Power Reading Mode",
                "Pauses animated GIF stickers and reduces idle canvas repaints",
                prefs.isLowPowerReading(),
                (buttonView, checked) -> {
                    prefs.setLowPowerReading(checked);
                    onPrefsChanged();
                }
        ));

        // Full Local Backup / Restore (.zip)
        TextView bkLabel = makeRowTitle("Portable Local Backup (.zip)");
        LinearLayout.LayoutParams bklp = matchWrap();
        bklp.topMargin = dp(14);
        bklp.bottomMargin = dp(8);
        card.addView(bkLabel, bklp);

        LinearLayout bkRow = new LinearLayout(this);
        bkRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView exportBtn = new TextView(this);
        exportBtn.setText("Export Backup");
        exportBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        exportBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        exportBtn.setGravity(Gravity.CENTER);
        exportBtn.setTextColor(palette.activePillText);
        exportBtn.setBackground(makeRipple(palette.activePillBg, dp(999), 0, 0));
        exportBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        exportBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_TITLE, "FloatSketch_Backup_"
                    + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()) + ".zip");
            try {
                startActivityForResult(intent, REQ_BACKUP_EXPORT);
            } catch (RuntimeException e) {
                Toast.makeText(this, "No document picker available", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        elp.setMarginEnd(dp(8));
        bkRow.addView(exportBtn, elp);

        TextView restoreBtn = new TextView(this);
        restoreBtn.setText("Restore (.zip)");
        restoreBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        restoreBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        restoreBtn.setGravity(Gravity.CENTER);
        restoreBtn.setTextColor(palette.textPrimary);
        restoreBtn.setBackground(makeRipple(palette.elevated, dp(999), palette.border, dp(1)));
        restoreBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        restoreBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            try {
                startActivityForResult(intent, REQ_BACKUP_RESTORE);
            } catch (RuntimeException e) {
                Toast.makeText(this, "No document picker available", Toast.LENGTH_SHORT).show();
            }
        });
        bkRow.addView(restoreBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(bkRow, matchWrap());
        return card;
    }

    private TextView addStatRow(LinearLayout parent, String label, String initialVal, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setTextColor(palette.textSecondary);
        row.addView(lbl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = makeMonoValuePill();
        val.setText(initialVal);
        row.addView(val);
        parent.addView(row, lp);
        return val;
    }

    private void refreshStorageStatsAsync() {
        importExecutor.execute(() -> {
            File filesDir = getFilesDir();
            long nbBytes = folderSize(new File(filesDir, "notebooks"));
            long pdfBytes = folderSize(new File(filesDir, "pdfs"));
            long skBytes = folderSize(new File(filesDir, "stickers"));
            long cacheBytes = folderSize(getCacheDir());
            long totalBytes = nbBytes + pdfBytes + skBytes + cacheBytes;
            String ram = formatRamUsage();
            uiHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (storageNotebooksVal != null) storageNotebooksVal.setText(formatBytes(nbBytes));
                if (storagePdfsVal != null) storagePdfsVal.setText(formatBytes(pdfBytes));
                if (storageStickersVal != null) storageStickersVal.setText(formatBytes(skBytes));
                if (storageCacheVal != null) storageCacheVal.setText(formatBytes(cacheBytes));
                if (storageTotalVal != null) storageTotalVal.setText(formatBytes(totalBytes));
                if (ramUsageVal != null) ramUsageVal.setText(ram);
            });
        });
    }

    private void clearTempCacheAndRefresh() {
        importExecutor.execute(() -> {
            ScreenCaptureService.purgeAllCachedSketches(getApplicationContext());
            deleteChildren(getCacheDir());
            uiHandler.post(() -> {
                Toast.makeText(this, "Temp cache cleared", Toast.LENGTH_SHORT).show();
                refreshStorageStatsAsync();
            });
        });
    }

    private static long folderSize(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        File[] list = dir.listFiles();
        if (list == null) return 0L;
        long sum = 0L;
        for (File f : list) sum += folderSize(f);
        return sum;
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) deleteChildren(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String formatRamUsage() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        return usedMb + " / " + maxMb + " MB";
    }

    private View buildPrivacyAndOfflineCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Privacy & Offline Mode"));

        LinearLayout offlineRow = makeSwitchRow(
                "Strict Offline Mode",
                "Hard-blocks all outbound requests & hides optional AI controls",
                prefs.isOfflineMode(),
                (buttonView, checked) -> {
                    prefs.setOfflineMode(checked);
                    if (aiConfigCard != null) {
                        aiConfigCard.setVisibility(checked ? View.GONE : View.VISIBLE);
                    }
                    onPrefsChanged();
                }
        );
        offlineModeSwitch = (Switch) offlineRow.getChildAt(1);
        card.addView(offlineRow);

        TextView packLabel = makeRowTitle("Handwriting Pack (en-US)");
        LinearLayout.LayoutParams plLbl = matchWrap();
        plLbl.topMargin = dp(14);
        plLbl.bottomMargin = dp(6);
        card.addView(packLabel, plLbl);

        LinearLayout packRow = new LinearLayout(this);
        packRow.setOrientation(LinearLayout.HORIZONTAL);
        packRow.setGravity(Gravity.CENTER_VERTICAL);

        packStatusPill = new TextView(this);
        packStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        packStatusPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        packStatusPill.setGravity(Gravity.CENTER);
        packStatusPill.setPadding(dp(12), dp(10), dp(12), dp(10));
        packStatusPill.setClickable(true);
        packStatusPill.setFocusable(true);
        packStatusPill.setOnClickListener(v -> {
            if (HandwritingEngine.getCachedState() != HandwritingEngine.PackState.READY) {
                HandwritingEngine.downloadPack(this, prefs.isOfflineMode(), (state, msg) -> {
                    refreshPackStatusUi();
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                });
            }
        });
        packRow.addView(packStatusPill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        deletePackBtn = new TextView(this);
        deletePackBtn.setText("Delete");
        deletePackBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        deletePackBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        deletePackBtn.setTextColor(palette.dangerText);
        deletePackBtn.setBackground(makeRipple(palette.dangerBg, dp(999), 0, 0));
        deletePackBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        deletePackBtn.setOnClickListener(v -> HandwritingEngine.deletePack(this, (state, msg) -> {
            refreshPackStatusUi();
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMarginStart(dp(8));
        packRow.addView(deletePackBtn, dlp);
        card.addView(packRow, matchWrap());

        TextView summary = new TextView(this);
        summary.setText("Privacy Summary: Zero analytics, zero ads, zero telemetry, zero cloud sync. Notebooks, PDFs, annotations & stickers remain strictly local on this device.");
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        summary.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams slp = matchWrap();
        slp.topMargin = dp(12);
        card.addView(summary, slp);

        refreshPackStatusUi();
        return card;
    }

    private View buildThemeAndWorkspaceCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Appearance & Workspace"));

        LinearLayout themeTrack = makeSegmentTrack(10);
        for (BubblePrefs.AppTheme theme : BubblePrefs.AppTheme.values()) {
            TextView pill = makeSegmentPill(theme.label);
            pill.setOnClickListener(v -> {
                if (prefs.getAppTheme() != theme) {
                    prefs.setAppTheme(theme);
                    BubblePrefs.notifyPrefsChanged(this);
                    recreate();
                }
            });
            themeButtons.put(theme, pill);
            themeTrack.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(themeTrack, matchWrap());

        LinearLayout palmRow = makeSwitchRow(
                "Palm Guard (Stylus Priority)",
                "Filters finger touches while an active stylus is in use",
                prefs.isPalmGuardEnabled(),
                (buttonView, checked) -> {
                    prefs.setPalmGuardEnabled(checked);
                    onPrefsChanged();
                }
        );
        palmGuardSwitch = (Switch) palmRow.getChildAt(1);
        card.addView(palmRow);
        return card;
    }

    private View buildAboutCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("About FloatSketch"));
        TextView info = new TextView(this);
        info.setText("Version 5.1.2 (build 13) · by DEV STUDIO\nLocal-first editorial Notes, PDF Annotator & Floating Sketch Studio.");
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        info.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams ilp = matchWrap();
        ilp.topMargin = dp(6);
        card.addView(info, ilp);
        return card;
    }

    private View buildOptionalAiCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Optional BYOK AI"));
        TextView note = new TextView(this);
        note.setText("Hidden when Strict Offline Mode is ON. Keys are encrypted with AndroidKeyStore AES-256-GCM.");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        note.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams nlp = matchWrap();
        nlp.topMargin = dp(4);
        nlp.bottomMargin = dp(10);
        card.addView(note, nlp);

        AiSettingsStore store = new AiSettingsStore(this);
        TextView statusBtn = new TextView(this);
        statusBtn.setText(store.hasApiKey()
                ? "Configured (" + store.getProvider().label + " · " + store.getModel() + ")"
                : "Configure API Key (Optional)");
        statusBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        statusBtn.setTextColor(palette.activePillText);
        statusBtn.setBackground(makeRipple(palette.activePillBg, dp(999), 0, 0));
        statusBtn.setGravity(Gravity.CENTER);
        statusBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        statusBtn.setOnClickListener(v -> showByokConfigDialog(statusBtn));
        card.addView(statusBtn, matchWrap());
        return card;
    }

    private void showByokConfigDialog(TextView statusBtn) {
        AiSettingsStore store = new AiSettingsStore(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(6));

        final AiSettingsStore.Provider[] selected = new AiSettingsStore.Provider[] { store.getProvider() };
        LinearLayout provRow = new LinearLayout(this);
        provRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView primaryChip = makeSegmentPill("Google AI");
        TextView openAiChip = makeSegmentPill("OpenAI-Compat");
        EditText endpointInput = new EditText(this);
        endpointInput.setHint("Endpoint URL");
        endpointInput.setText(store.getEndpoint());
        endpointInput.setVisibility(selected[0] == AiSettingsStore.Provider.OPENAI_COMPAT ? View.VISIBLE : View.GONE);
        EditText modelInput = new EditText(this);
        modelInput.setHint("Model (default: " + AiSettingsStore.DEFAULT_PRIMARY_MODEL + ")");
        modelInput.setText(store.getModel());
        EditText keyInput = new EditText(this);
        keyInput.setHint("Paste API key (encrypted locally)");
        keyInput.setText(store.getDecryptedApiKey());

        styleSegmentPill(primaryChip, selected[0] == AiSettingsStore.Provider.BYOK_PRIMARY);
        styleSegmentPill(openAiChip, selected[0] == AiSettingsStore.Provider.OPENAI_COMPAT);
        primaryChip.setOnClickListener(v -> {
            selected[0] = AiSettingsStore.Provider.BYOK_PRIMARY;
            styleSegmentPill(primaryChip, true);
            styleSegmentPill(openAiChip, false);
            endpointInput.setVisibility(View.GONE);
            if (modelInput.getText().toString().trim().isEmpty()) {
                modelInput.setText(AiSettingsStore.DEFAULT_PRIMARY_MODEL);
            }
        });
        openAiChip.setOnClickListener(v -> {
            selected[0] = AiSettingsStore.Provider.OPENAI_COMPAT;
            styleSegmentPill(primaryChip, false);
            styleSegmentPill(openAiChip, true);
            endpointInput.setVisibility(View.VISIBLE);
        });
        provRow.addView(primaryChip, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        provRow.addView(openAiChip, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        form.addView(provRow);
        form.addView(endpointInput, matchWrap());
        form.addView(modelInput, matchWrap());
        form.addView(keyInput, matchWrap());

        new AlertDialog.Builder(this)
                .setTitle("Optional BYOK AI Key")
                .setView(form)
                .setPositiveButton("Save Encrypted", (d, w) -> {
                    store.setProvider(selected[0]);
                    store.setEndpoint(endpointInput.getText().toString());
                    store.setModel(modelInput.getText().toString());
                    store.setApiKey(keyInput.getText().toString());
                    statusBtn.setText(store.hasApiKey()
                            ? "Configured (" + store.getProvider().label + " · " + store.getModel() + ")"
                            : "Configure API Key (Optional)");
                    Toast.makeText(this, store.hasApiKey() ? "Encrypted with AndroidKeyStore" : "Key cleared",
                            Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Clear Key", (d, w) -> {
                    store.clearApiKey();
                    statusBtn.setText("Configure API Key (Optional)");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private View buildToolbarCustomizationCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Customize Toolbar"));
        card.addView(makeSwitchRow("Show Lasso Select", "Freehand select, resize & sticker cutout",
                prefs.isShowLassoTool(), (b, c) -> { prefs.setShowLassoTool(c); onPrefsChanged(); }));
        card.addView(makeSwitchRow("Show Stickers & GIFs", "WhatsApp-style sticker drawer in Notes/PDF",
                prefs.isShowStickerTool(), (b, c) -> { prefs.setShowStickerTool(c); onPrefsChanged(); }));
        card.addView(makeSwitchRow("Show Write-to-Text (A✎)", "Active handwriting conversion tool",
                prefs.isShowWriteTextTool(), (b, c) -> { prefs.setShowWriteTextTool(c); onPrefsChanged(); }));
        card.addView(makeSwitchRow("Show Shapes", "Arrow, Line, Circle & Box popover",
                prefs.isShowShapesTool(), (b, c) -> { prefs.setShowShapesTool(c); onPrefsChanged(); }));
        card.addView(makeSwitchRow("Show PDF Margins", "Expand note margins on textbook pages",
                prefs.isShowMarginTool(), (b, c) -> { prefs.setShowMarginTool(c); onPrefsChanged(); }));
        return card;
    }

    private void checkHandwritingPack() {
        HandwritingEngine.checkPackStatus(this, (state, msg) -> refreshPackStatusUi());
    }

    private void refreshPackStatusUi() {
        if (packStatusPill == null) return;
        HandwritingEngine.PackState state = HandwritingEngine.getCachedState();
        packStatusPill.setText(HandwritingEngine.getStatusLabel(state));
        if (state == HandwritingEngine.PackState.READY) {
            packStatusPill.setTextColor(palette.readyColor);
            packStatusPill.setBackground(makeRipple(palette.readyBg, dp(999), palette.readyColor, dp(1)));
        } else if (state == HandwritingEngine.PackState.DOWNLOADING) {
            packStatusPill.setTextColor(palette.warnColor);
            packStatusPill.setBackground(makeRipple(palette.warnBg, dp(999), palette.warnColor, dp(1)));
        } else {
            packStatusPill.setTextColor(palette.activePillText);
            packStatusPill.setBackground(makeRipple(palette.activePillBg, dp(999), 0, 0));
        }
        if (deletePackBtn != null) {
            deletePackBtn.setVisibility(state == HandwritingEngine.PackState.READY ? View.VISIBLE : View.GONE);
        }
    }

    private View buildDefaultBoardCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Default Board"));

        BubblePrefs.BoardMode[] modes = BubblePrefs.BoardMode.values();
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = matchWrap();
            rlp.topMargin = (r == 0) ? dp(12) : dp(8);
            for (int c = 0; c < 3; c++) {
                final BubblePrefs.BoardMode mode = modes[r * 3 + c];
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.HORIZONTAL);
                tile.setGravity(Gravity.CENTER_VERTICAL);
                tile.setPadding(dp(9), dp(9), dp(9), dp(9));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c < 2) tlp.setMarginEnd(dp(8));
                tile.setLayoutParams(tlp);

                View dot = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
                dlp.setMarginEnd(dp(7));
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                if (mode == BubblePrefs.BoardMode.LIVE) {
                    dotBg.setColor(0x00000000);
                    dotBg.setStroke(dp(1), ThemePalette.KHAKI);
                } else {
                    dotBg.setColor(mode.bgColor);
                    dotBg.setStroke(dp(1), mode.isLight ? 0x55342617 : 0x55FBECDC);
                }
                dot.setBackground(dotBg);
                tile.addView(dot, dlp);

                TextView lbl = new TextView(this);
                lbl.setText(mode.label);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                lbl.setSingleLine(true);
                tile.addView(lbl);

                tile.setClickable(true);
                tile.setFocusable(true);
                tile.setOnClickListener(v -> {
                    prefs.setDefaultBoardMode(mode);
                    onPrefsChanged();
                });

                boardButtons.put(mode, tile);
                row.addView(tile);
            }
            card.addView(row, rlp);
        }

        LinearLayout patternLabelRow = new LinearLayout(this);
        patternLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plLp = matchWrap();
        plLp.topMargin = dp(14);
        plLp.bottomMargin = dp(8);
        patternLabelRow.setLayoutParams(plLp);
        patternLabelRow.addView(makeRowTitle("Board Pattern"));
        card.addView(patternLabelRow);

        LinearLayout patternTrack = makeSegmentTrack(0);
        for (BubblePrefs.BoardPattern pattern : BubblePrefs.BoardPattern.values()) {
            TextView pill = makeSegmentPill(pattern.label);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            pill.setPadding(dp(3), dp(8), dp(3), dp(8));
            pill.setOnClickListener(v -> {
                prefs.setDefaultBoardPattern(pattern);
                onPrefsChanged();
            });
            patternButtons.put(pattern, pill);
            patternTrack.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(patternTrack, matchWrap());
        return card;
    }

    private View buildPermissionsCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionHeader("Permissions"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rl = matchWrap();
        rl.topMargin = dp(12);
        row.setLayoutParams(rl);

        LinearLayout overlayHolder = makePermissionChip(v -> requestOverlayPermission());
        overlayChipDot = overlayHolder.getChildAt(0);
        overlayChipText = (TextView) overlayHolder.getChildAt(1);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        olp.setMarginEnd(dp(8));
        row.addView(overlayHolder, olp);

        LinearLayout notifHolder = makePermissionChip(v -> requestNotificationPermission());
        notifChipDot = notifHolder.getChildAt(0);
        notifChipText = (TextView) notifHolder.getChildAt(1);
        row.addView(notifHolder, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(row);
        return card;
    }

    private View buildPrimaryCta() {
        primaryToggleBtn = new TextView(this);
        primaryToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        primaryToggleBtn.setTypeface(Typeface.SERIF, Typeface.BOLD);
        primaryToggleBtn.setGravity(Gravity.CENTER);
        primaryToggleBtn.setPadding(dp(20), dp(15), dp(20), dp(15));
        primaryToggleBtn.setClickable(true);
        primaryToggleBtn.setFocusable(true);
        primaryToggleBtn.setOnClickListener(v -> toggleOverlayService());
        return primaryToggleBtn;
    }

    // ==================== LIBRARY TAB ====================

    private ScrollView buildLibraryPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout outer = new FrameLayout(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(16), dp(20), dp(28));

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                wideScreen
                        ? FrameLayout.LayoutParams.MATCH_PARENT
                        : Math.min(dp(720), getResources().getDisplayMetrics().widthPixels),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        outer.addView(content, contentLp);

        content.addView(buildHeader("Library", null, true), matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Multi-page notebooks & annotated PDF documents");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        content.addView(subtitle, subLp);

        // Quick action row: + New Note & + Open PDF
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = matchWrap();
        alp.bottomMargin = dp(20);
        actions.setLayoutParams(alp);

        LinearLayout newNoteBtn = makeLibraryActionBtn(
                IconGlyphView.Glyph.NOTEBOOK, "+ New Note", true, v -> openNoteStudio(null));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nlp.setMarginEnd(dp(10));
        actions.addView(newNoteBtn, nlp);

        LinearLayout openPdfBtn = makeLibraryActionBtn(
                IconGlyphView.Glyph.PDF, "+ Open PDF", false, v -> pickPdfDocument());
        actions.addView(openPdfBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(actions);

        // Library filter chips: All | Notebooks | PDFs
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams frp = matchWrap();
        frp.bottomMargin = dp(16);
        String[] filterLabels = new String[] { "All", "Notebooks", "PDFs" };
        filterChips = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int fIdx = i;
            TextView chip = new TextView(this);
            chip.setText(filterLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                libraryFilter = fIdx;
                refreshLibrary();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < 2) clp.setMarginEnd(dp(8));
            filterChips[i] = chip;
            filterRow.addView(chip, clp);
        }
        content.addView(filterRow, frp);

        nbSectionHeader = makeSectionHeader("Notebooks");
        LinearLayout.LayoutParams nhLp = matchWrap();
        nhLp.bottomMargin = dp(10);
        content.addView(nbSectionHeader, nhLp);

        notebooksContainer = new LinearLayout(this);
        notebooksContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(notebooksContainer, matchWrap());

        pdfSectionHeader = makeSectionHeader("Saved PDFs");
        LinearLayout.LayoutParams phLp = matchWrap();
        phLp.topMargin = dp(22);
        phLp.bottomMargin = dp(10);
        content.addView(pdfSectionHeader, phLp);

        recentPdfsContainer = new LinearLayout(this);
        recentPdfsContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(recentPdfsContainer, matchWrap());
        content.addView(buildDevStudioFooter(), matchWrap());

        scroll.addView(outer);
        return scroll;
    }

    private LinearLayout makeLibraryActionBtn(IconGlyphView.Glyph glyph, String label,
                                              boolean primary, View.OnClickListener listener) {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(14), dp(14), dp(14), dp(14));
        btn.setBackground(makeRipple(
                primary ? palette.activePillBg : palette.card,
                dp(18),
                primary ? 0 : palette.border,
                primary ? 0 : dp(1)
        ));
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setOnClickListener(listener);

        IconGlyphView icon = new IconGlyphView(this, glyph, label);
        icon.setButtonSizeDp(24);
        icon.setClickable(false);
        icon.setFocusable(false);
        icon.setIdleIconColor(primary ? palette.activePillText : palette.textPrimary);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.setMarginEnd(dp(8));
        btn.addView(icon, ilp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setTypeface(Typeface.SERIF, Typeface.BOLD);
        tv.setTextColor(primary ? palette.activePillText : palette.textPrimary);
        btn.addView(tv);
        return btn;
    }

    private void refreshLibrary() {
        if (notebooksContainer == null || recentPdfsContainer == null) return;

        if (filterChips != null) {
            for (int i = 0; i < filterChips.length; i++) {
                boolean active = (i == libraryFilter);
                filterChips[i].setTextColor(active ? palette.activePillText : palette.textPrimary);
                filterChips[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
                filterChips[i].setBackground(makeRipple(
                        active ? palette.activePillBg : palette.card,
                        dp(999),
                        active ? 0 : palette.border,
                        active ? 0 : dp(1)));
            }
        }

        boolean showNotebooks = (libraryFilter == FILTER_ALL || libraryFilter == FILTER_NOTEBOOKS);
        boolean showPdfs = (libraryFilter == FILTER_ALL || libraryFilter == FILTER_PDFS);

        nbSectionHeader.setVisibility(showNotebooks ? View.VISIBLE : View.GONE);
        notebooksContainer.setVisibility(showNotebooks ? View.VISIBLE : View.GONE);
        pdfSectionHeader.setVisibility(showPdfs ? View.VISIBLE : View.GONE);
        recentPdfsContainer.setVisibility(showPdfs ? View.VISIBLE : View.GONE);

        LinearLayout.LayoutParams phLp = (LinearLayout.LayoutParams) pdfSectionHeader.getLayoutParams();
        phLp.topMargin = showNotebooks ? dp(22) : dp(0);
        pdfSectionHeader.setLayoutParams(phLp);

        notebooksContainer.removeAllViews();
        recentPdfsContainer.removeAllViews();

        SimpleDateFormat fmt = new SimpleDateFormat("MMM d", Locale.getDefault());
        int cols = wideScreen ? 3 : 2;

        if (showNotebooks) {
            List<LibraryStore.NotebookMeta> notebooks = LibraryStore.listNotebooks(this);
            if (notebooks.isEmpty()) {
                notebooksContainer.addView(makeEmptyState("No notebooks yet — tap + New Note to start writing."));
            } else {
                for (int i = 0; i < notebooks.size(); i += cols) {
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = matchWrap();
                    rlp.bottomMargin = dp(12);
                    for (int c = 0; c < cols; c++) {
                        int idx = i + c;
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                        if (c < cols - 1) clp.setMarginEnd(dp(12));
                        if (idx < notebooks.size()) {
                            row.addView(buildNotebookCard(notebooks.get(idx), fmt), clp);
                        } else {
                            row.addView(new View(this), clp);
                        }
                    }
                    notebooksContainer.addView(row, rlp);
                }
            }
        }

        if (showPdfs) {
            List<LibraryStore.PdfEntry> pdfs = LibraryStore.listSavedPdfs(this);
            if (pdfs.isEmpty()) {
                recentPdfsContainer.addView(makeEmptyState("No saved PDFs yet — tap + Open PDF to import permanently."));
            } else {
                for (int i = 0; i < pdfs.size(); i += cols) {
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = matchWrap();
                    rlp.bottomMargin = dp(12);
                    for (int c = 0; c < cols; c++) {
                        int idx = i + c;
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                        if (c < cols - 1) clp.setMarginEnd(dp(12));
                        if (idx < pdfs.size()) {
                            row.addView(buildSavedPdfCard(pdfs.get(idx), fmt), clp);
                        } else {
                            row.addView(new View(this), clp);
                        }
                    }
                    recentPdfsContainer.addView(row, rlp);
                }
            }
        }
    }

    private View buildNotebookCard(LibraryStore.NotebookMeta meta, SimpleDateFormat fmt) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRipple(palette.card, dp(18), palette.border, dp(1)));
        card.setPadding(dp(10), dp(10), dp(10), dp(12));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openNoteStudio(meta.id));
        card.setOnLongClickListener(v -> {
            showItemOptionsDialog("Notebook", meta.title,
                    newName -> {
                        LibraryStore.renameNotebook(this, meta.id, newName);
                        refreshLibrary();
                    },
                    () -> {
                        LibraryStore.deleteNotebook(this, meta.id);
                        refreshLibrary();
                    });
            return true;
        });

        FrameLayout thumbHolder = new FrameLayout(this);
        thumbHolder.setBackground(makeRect(palette.elevated, dp(12), palette.border, dp(1)));
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(108));
        thLp.bottomMargin = dp(8);
        thumbHolder.setLayoutParams(thLp);

        Bitmap thumb = LibraryStore.loadThumbnail(meta.thumbFile);
        if (thumb != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(thumb);
            thumbHolder.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            IconGlyphView placeholder = new IconGlyphView(this, IconGlyphView.Glyph.NOTEBOOK, "Notebook");
            placeholder.setButtonSizeDp(32);
            placeholder.setClickable(false);
            placeholder.setFocusable(false);
            placeholder.setIdleIconColor(palette.textSecondary);
            thumbHolder.addView(placeholder, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }
        card.addView(thumbHolder);

        TextView title = new TextView(this);
        title.setText(meta.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextColor(palette.textPrimary);
        title.setSingleLine(true);
        card.addView(title);

        String pagesLabel = meta.pageCount == 1 ? "1 page" : (meta.pageCount + " pages");
        TextView info = new TextView(this);
        info.setText(pagesLabel + " · " + fmt.format(new Date(meta.updatedAt)));
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        info.setTextColor(palette.textSecondary);
        info.setSingleLine(true);
        card.addView(info);
        return card;
    }

    private View buildSavedPdfCard(LibraryStore.PdfEntry pdf, SimpleDateFormat fmt) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRipple(palette.card, dp(18), palette.border, dp(1)));
        card.setPadding(dp(10), dp(10), dp(10), dp(12));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openPdfAnnotator(pdf.id));
        card.setOnLongClickListener(v -> {
            showItemOptionsDialog("PDF", pdf.title,
                    newName -> {
                        LibraryStore.renamePdf(this, pdf.id, newName);
                        refreshLibrary();
                    },
                    () -> {
                        LibraryStore.deletePdf(this, pdf.id);
                        refreshLibrary();
                    });
            return true;
        });

        FrameLayout thumbHolder = new FrameLayout(this);
        thumbHolder.setBackground(makeRect(Color.WHITE, dp(12), palette.border, dp(1)));
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(116));
        thLp.bottomMargin = dp(8);
        thumbHolder.setLayoutParams(thLp);

        Bitmap cover = LibraryStore.loadThumbnail(pdf.coverPath);
        if (cover != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setImageBitmap(cover);
            thumbHolder.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            IconGlyphView placeholder = new IconGlyphView(this, IconGlyphView.Glyph.PDF, "PDF");
            placeholder.setButtonSizeDp(32);
            placeholder.setClickable(false);
            placeholder.setFocusable(false);
            placeholder.setIdleIconColor(palette.textSecondary);
            thumbHolder.addView(placeholder, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }

        TextView pdfBadge = new TextView(this);
        pdfBadge.setText("PDF");
        pdfBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
        pdfBadge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pdfBadge.setTextColor(palette.activePillText);
        pdfBadge.setBackground(makeRect(palette.activePillBg, dp(999), 0, 0));
        pdfBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        blp.setMargins(0, dp(6), dp(6), 0);
        thumbHolder.addView(pdfBadge, blp);

        card.addView(thumbHolder);

        TextView title = new TextView(this);
        title.setText(pdf.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextColor(palette.textPrimary);
        title.setSingleLine(true);
        card.addView(title);

        int total = Math.max(pdf.pageCount, pdf.getTotalVirtualPages());
        String pagesLabel = total == 1 ? "1 page" : (total + " pages");
        TextView info = new TextView(this);
        info.setText(pagesLabel + " · " + fmt.format(new Date(pdf.updatedAt)));
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        info.setTextColor(palette.textSecondary);
        info.setSingleLine(true);
        card.addView(info);
        return card;
    }

    private interface RenameCallback {
        void onRename(String newName);
    }

    private void showItemOptionsDialog(String kind, String currentTitle,
                                       RenameCallback onRename, Runnable onDelete) {
        String[] options = new String[] { "Rename", "Delete" };
        new AlertDialog.Builder(this)
                .setTitle(currentTitle)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        EditText input = new EditText(this);
                        input.setText(currentTitle);
                        input.setSelection(currentTitle.length());
                        input.setSingleLine(true);
                        int pad = dp(18);
                        FrameLayout wrap = new FrameLayout(this);
                        wrap.setPadding(pad, dp(8), pad, 0);
                        wrap.addView(input);
                        new AlertDialog.Builder(this)
                                .setTitle("Rename " + kind)
                                .setView(wrap)
                                .setPositiveButton("Save", (rd, rw) -> {
                                    String next = input.getText().toString().trim();
                                    if (!next.isEmpty()) onRename.onRename(next);
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("Delete " + kind + "?")
                                .setMessage("Remove \"" + currentTitle + "\" permanently?")
                                .setPositiveButton("Delete", (dd, dw) -> onDelete.run())
                                .setNegativeButton("Cancel", null)
                                .show();
                    }
                })
                .show();
    }

    private TextView makeEmptyState(String msg) {
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTextColor(palette.textSecondary);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(16), dp(22), dp(16), dp(22));
        tv.setBackground(makeRect(palette.card, dp(16), palette.border, dp(1)));
        return tv;
    }

    private void openNoteStudio(String notebookId) {
        Intent intent = new Intent(this, NoteStudioActivity.class);
        if (notebookId != null) {
            intent.putExtra(NoteStudioActivity.EXTRA_NOTEBOOK_ID, notebookId);
        }
        startActivity(intent);
    }

    private void pickPdfDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OPEN_PDF);
        } catch (Exception e) {
            Toast.makeText(this, "No document picker available", Toast.LENGTH_SHORT).show();
        }
    }

    private void openPdfAnnotator(String pdfId) {
        Intent intent = new Intent(this, PdfAnnotatorActivity.class);
        intent.putExtra(PdfAnnotatorActivity.EXTRA_PDF_ID, pdfId);
        startActivity(intent);
    }

    // ==================== STUDIO HELPERS ====================

    private void onPrefsChanged() {
        refreshStudioUi();
        BubblePrefs.notifyPrefsChanged(this);
    }

    private void pulsePreviewDim() {
        if (previewBubble == null) return;
        if (!prefs.isAutoDim()) {
            previewBubble.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90)
                    .withEndAction(() -> previewBubble.animate().scaleX(1f).scaleY(1f).setDuration(130).start())
                    .start();
            return;
        }
        float dimmed = Math.min(prefs.getAlphaFraction(), 0.40f);
        previewBubble.animate().alpha(dimmed).setDuration(260)
                .withEndAction(() -> uiHandler.postDelayed(() -> {
                    if (previewBubble != null) {
                        previewBubble.animate().alpha(prefs.getAlphaFraction()).setDuration(220).start();
                    }
                }, 900))
                .start();
    }

    private void refreshStudioUi() {
        if (previewBubble != null) {
            previewBubble.applyPrefs(prefs);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBubble.getLayoutParams();
            lp.gravity = (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB)
                    ? (Gravity.CENTER_VERTICAL | Gravity.END)
                    : Gravity.CENTER;
            previewBubble.setLayoutParams(lp);
        }
        if (previewSpecPill != null) {
            previewSpecPill.setText(prefs.getSummary());
        }

        BubblePrefs.AppTheme activeTheme = prefs.getAppTheme();
        for (Map.Entry<BubblePrefs.AppTheme, TextView> e : themeButtons.entrySet()) {
            styleSegmentPill(e.getValue(), e.getKey() == activeTheme);
        }

        BubblePrefs.Style activeStyle = prefs.getStyle();
        for (Map.Entry<BubblePrefs.Style, TextView> e : styleButtons.entrySet()) {
            styleSegmentPill(e.getValue(), e.getKey() == activeStyle);
        }

        BubblePrefs.BoardMode activeBoard = prefs.getDefaultBoardMode();
        for (Map.Entry<BubblePrefs.BoardMode, LinearLayout> e : boardButtons.entrySet()) {
            boolean active = (e.getKey() == activeBoard);
            LinearLayout tile = e.getValue();
            tile.setBackground(makeRipple(
                    active ? palette.activePillBg : palette.elevated,
                    dp(12),
                    active ? palette.activePillBg : palette.border,
                    dp(1)
            ));
            TextView lbl = (TextView) tile.getChildAt(1);
            lbl.setTextColor(active ? palette.activePillText : palette.textSecondary);
            lbl.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        }

        BubblePrefs.BoardPattern activePattern = prefs.getDefaultBoardPattern();
        for (Map.Entry<BubblePrefs.BoardPattern, TextView> e : patternButtons.entrySet()) {
            styleSegmentPill(e.getValue(), e.getKey() == activePattern);
        }

        String activeHex = prefs.getColorHex();
        if (colorSwatches != null) {
            for (int i = 0; i < colorSwatches.length; i++) {
                String hex = BubblePrefs.COLOR_HEX_PRESETS[i];
                int color = Color.parseColor(hex);
                boolean selected = hex.equalsIgnoreCase(activeHex);
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.OVAL);
                gd.setColor(color);
                gd.setStroke(selected ? dp(3) : dp(1), selected ? palette.textPrimary : palette.border);
                colorSwatches[i].setBackground(gd);
                colorSwatches[i].setScaleX(selected ? 1.14f : 1f);
                colorSwatches[i].setScaleY(selected ? 1.14f : 1f);
            }
        }
        if (colorNamePill != null) colorNamePill.setText(prefs.getColorDisplayName());
        if (sizeReadoutPill != null) sizeReadoutPill.setText(prefs.getSizeDp() + " dp");
        if (alphaReadoutPill != null) alphaReadoutPill.setText(prefs.getAlphaPercent() + "%");
        if (autoDimSwitch != null && autoDimSwitch.isChecked() != prefs.isAutoDim()) {
            autoDimSwitch.setChecked(prefs.isAutoDim());
        }
        if (palmGuardSwitch != null && palmGuardSwitch.isChecked() != prefs.isPalmGuardEnabled()) {
            palmGuardSwitch.setChecked(prefs.isPalmGuardEnabled());
        }
        if (offlineModeSwitch != null && offlineModeSwitch.isChecked() != prefs.isOfflineMode()) {
            offlineModeSwitch.setChecked(prefs.isOfflineMode());
        }
    }

    private void refreshStatus() {
        boolean hasOverlay = Settings.canDrawOverlays(this);
        stylePermissionChip(
                (LinearLayout) overlayChipText.getParent(),
                overlayChipDot,
                overlayChipText,
                hasOverlay ? "Overlay Ready" : "Grant Overlay",
                hasOverlay
        );

        boolean hasNotif = hasNotificationPermission();
        stylePermissionChip(
                (LinearLayout) notifChipText.getParent(),
                notifChipDot,
                notifChipText,
                hasNotif ? "Alerts Ready" : "Allow Alerts",
                hasNotif
        );

        boolean active = OverlayService.isRunning();
        if (primaryToggleBtn != null) {
            if (active) {
                primaryToggleBtn.setText("Stop FloatSketch");
                primaryToggleBtn.setTextColor(palette.dangerText);
                primaryToggleBtn.setBackground(makeRipple(palette.dangerBg, dp(999), palette.border, dp(1)));
            } else {
                primaryToggleBtn.setText("Start FloatSketch");
                primaryToggleBtn.setTextColor(palette.activePillText);
                primaryToggleBtn.setBackground(makeRipple(palette.activePillBg, dp(999), 0, 0));
            }
        }
    }

    private void stylePermissionChip(LinearLayout chip, View dot, TextView text,
                                     String label, boolean granted) {
        int accent = granted ? palette.readyColor : palette.warnColor;
        int bg = granted ? palette.readyBg : palette.warnBg;
        chip.setBackground(makeRipple(bg, dp(999), accent, dp(1)));

        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        dot.setBackground(dotBg);

        text.setText(label);
        text.setTextColor(accent);
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void toggleOverlayService() {
        if (OverlayService.isRunning()) {
            stopService(new Intent(this, OverlayService.class));
            uiHandler.removeCallbacks(refreshRunnable);
            uiHandler.postDelayed(refreshRunnable, 220);
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant overlay permission first", Toast.LENGTH_SHORT).show();
            requestOverlayPermission();
            return;
        }
        Intent startIntent = new Intent(this, OverlayService.class);
        startIntent.setAction(OverlayService.ACTION_START);
        ContextCompat.startForegroundService(this, startIntent);
        uiHandler.removeCallbacks(refreshRunnable);
        uiHandler.postDelayed(refreshRunnable, 320);
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())
        );
        try {
            startActivity(intent);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "Notifications are enabled on this Android version", Toast.LENGTH_SHORT).show();
            return;
        }
        if (hasNotificationPermission()) {
            Toast.makeText(this, "Notification permission already granted", Toast.LENGTH_SHORT).show();
            return;
        }
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
    }

    // ==================== UI PRIMITIVES ====================

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(16));
        card.setBackground(makeRect(palette.card, dp(22), palette.border, dp(1)));
        return card;
    }

    private TextView makeSectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTypeface(Typeface.SERIF, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        return tv;
    }

    private TextView makeRowTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        return tv;
    }

    private TextView makeMonoValuePill() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(palette.textPrimary);
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        tv.setBackground(makeRect(palette.elevated, dp(999), palette.border, dp(1)));
        return tv;
    }

    private TextView addSliderHeader(LinearLayout parent, String title, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        lp.bottomMargin = dp(4);
        row.setLayoutParams(lp);

        row.addView(makeRowTitle(title), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = makeMonoValuePill();
        row.addView(pill);
        parent.addView(row);
        return pill;
    }

    private SeekBar makeStyledSeekBar(int max) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgressTintList(ColorStateList.valueOf(palette.activePillBg));
        sb.setThumbTintList(ColorStateList.valueOf(palette.textPrimary));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(palette.trackBg));
        sb.setPadding(dp(2), dp(6), dp(2), dp(6));
        return sb;
    }

    private LinearLayout makeSwitchRow(String title, String subtitle, boolean checked,
                                       Switch.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(makeRowTitle(title));
        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setTextColor(palette.textSecondary);
        textCol.addView(sub);
        row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{palette.activePillText, palette.textSecondary}
        ));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{palette.activePillBg, palette.trackBg}
        ));
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private LinearLayout makePermissionChip(View.OnClickListener listener) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(11), dp(12), dp(11));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(listener);

        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dlp.setMarginEnd(dp(8));
        chip.addView(dot, dlp);

        TextView label = new TextView(this);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setSingleLine(true);
        chip.addView(label);
        return chip;
    }

    private LinearLayout makeSegmentTrack(int topMarginDp) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(makeRect(palette.trackBg, dp(999), palette.border, dp(1)));
        track.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        track.setLayoutParams(lp);
        return track;
    }

    private TextView makeSegmentPill(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(8), dp(6), dp(8));
        tv.setSingleLine(true);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private void styleSegmentPill(TextView pill, boolean active) {
        pill.setTextColor(active ? palette.activePillText : palette.textSecondary);
        pill.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        pill.setBackground(active ? makeRect(palette.activePillBg, dp(999), 0, 0) : null);
    }

    private RippleDrawable makeRipple(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable content = makeRect(fill, radiusPx, stroke, strokeW);
        GradientDrawable mask = makeRect(0xFFFFFFFF, radiusPx, 0, 0);
        int rippleColor = palette.isDark ? 0x22FBECDC : 0x22342617;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private GradientDrawable makeRect(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeW > 0) gd.setStroke(strokeW, stroke);
        return gd;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private LinearLayout.LayoutParams cardLp(int bottomMarginDp) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(bottomMarginDp);
        return lp;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static final class EditorialDotBackdrop extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float spacingPx;
        private final float radiusPx;

        EditorialDotBackdrop(Context context, int dotColor) {
            super(context);
            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(dotColor);
            spacingPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 18f, context.getResources().getDisplayMetrics());
            radiusPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 1.25f, context.getResources().getDisplayMetrics());
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            float start = spacingPx * 0.5f;
            for (float y = start; y < h; y += spacingPx) {
                for (float x = start; x < w; x += spacingPx) {
                    canvas.drawCircle(x, y, radiusPx, dotPaint);
                }
            }
        }
    }

    private abstract static class SimpleSeekBarListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
