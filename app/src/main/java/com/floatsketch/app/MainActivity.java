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
import android.graphics.Path;
import android.graphics.RectF;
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
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
    private static final int FILTER_PINNED = 3;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService importExecutor = Executors.newSingleThreadExecutor();
    private final Runnable refreshRunnable = this::refreshStatus;

    private BubblePrefs prefs;
    private ThemePalette palette;
    private int activeTab = TAB_LIBRARY;
    private int libraryFilter = FILTER_ALL;
    private String librarySubjectFilter = "All";
    private String librarySearchQuery = "";
    private boolean splashShown = false;

    // Navigation containers
    private ScrollView libraryScroll;
    private ScrollView studioScroll;
    private ScrollView settingsScroll;
    private View fabNewBtn;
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
    private final List<TextView> subjectChips = new ArrayList<>();
    private TextView sortModeBtn;
    private TextView viewModeBtn;
    private LinearLayout pinnedCardContainer;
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

        // Clean Primary Action Pill (+ New) floating in bottom-right of Library
        TextView fab = new TextView(this);
        fab.setText("+ New");
        fab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        fab.setTypeface(Typeface.SERIF, Typeface.BOLD);
        fab.setTextColor(palette.activePillText);
        fab.setBackground(makeRipple(palette.activePillBg, dp(999), palette.border, dp(1)));
        fab.setElevation(dp(8));
        fab.setPadding(dp(20), dp(12), dp(20), dp(12));
        fab.setOnClickListener(v -> showNewItemChooser(v));
        fabNewBtn = fab;
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        fabLp.setMargins(0, 0, dp(18), dp(16));
        contentFrame.addView(fabNewBtn, fabLp);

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
        if (fabNewBtn != null) fabNewBtn.setVisibility(tab == TAB_LIBRARY ? View.VISIBLE : View.GONE);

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

        content.addView(buildHeader("Studio", "5.2", true), matchWrap());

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

        TextView libViewLbl = new TextView(this);
        libViewLbl.setText("Default Library View");
        libViewLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        libViewLbl.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        libViewLbl.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams lblLp = matchWrap();
        lblLp.topMargin = dp(12);
        lblLp.bottomMargin = dp(6);
        card.addView(libViewLbl, lblLp);

        LinearLayout libViewTrack = makeSegmentTrack(0);
        final TextView[] lvPills = new TextView[BubblePrefs.LibraryViewMode.values().length];
        Runnable styleLv = () -> {
            BubblePrefs.LibraryViewMode cur = prefs.getLibraryViewMode();
            BubblePrefs.LibraryViewMode[] modes = BubblePrefs.LibraryViewMode.values();
            for (int i = 0; i < modes.length; i++) {
                boolean act = (modes[i] == cur);
                lvPills[i].setTextColor(act ? palette.activePillText : palette.textSecondary);
                lvPills[i].setTypeface(Typeface.DEFAULT, act ? Typeface.BOLD : Typeface.NORMAL);
                lvPills[i].setBackground(act ? makeRect(palette.activePillBg, dp(999), 0, 0) : null);
            }
        };
        BubblePrefs.LibraryViewMode[] modes = BubblePrefs.LibraryViewMode.values();
        for (int i = 0; i < modes.length; i++) {
            final BubblePrefs.LibraryViewMode m = modes[i];
            TextView pill = makeSegmentPill(m == BubblePrefs.LibraryViewMode.SPINE_LIST ? "Book-Spine List" : "Paperclip Grid");
            pill.setOnClickListener(v -> {
                prefs.setLibraryViewMode(m);
                styleLv.run();
                refreshLibrary();
            });
            lvPills[i] = pill;
            libViewTrack.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleLv.run();
        card.addView(libViewTrack, matchWrap());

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
        info.setText("Version 5.2 (build 13) · by DEV STUDIO\nLocal-first editorial Notes, PDF Annotator & Floating Sketch Studio.");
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

    private static final class LibEntry {
        final boolean isPdf;
        final String id;
        final String title;
        final String subject;
        final String spineColorHex;
        final boolean pinned;
        final int pageCount;
        final long updatedAt;
        final String snippet;
        final File thumbFile;
        final String coverPath;

        LibEntry(LibraryStore.NotebookMeta m) {
            this.isPdf = false;
            this.id = m.id;
            this.title = m.title;
            this.subject = m.subject;
            this.spineColorHex = m.spineColorHex;
            this.pinned = m.pinned;
            this.pageCount = m.pageCount;
            this.updatedAt = m.updatedAt;
            this.snippet = m.snippet;
            this.thumbFile = m.thumbFile;
            this.coverPath = null;
        }

        LibEntry(LibraryStore.PdfEntry p) {
            this.isPdf = true;
            this.id = p.id;
            this.title = p.title;
            this.subject = p.subject;
            this.spineColorHex = p.spineColorHex;
            this.pinned = p.pinned;
            this.pageCount = Math.max(p.pageCount, p.getTotalVirtualPages());
            this.updatedAt = p.updatedAt;
            this.snippet = p.bookmarks.isEmpty()
                    ? "Annotated PDF document"
                    : (p.bookmarks.size() + " bookmarked page(s)");
            this.thumbFile = null;
            this.coverPath = p.coverPath;
        }
    }

    private ScrollView buildLibraryPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout outer = new FrameLayout(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(14), dp(20), dp(92)); // generous clearance for + New FAB

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                wideScreen ? Math.min(dp(980), getResources().getDisplayMetrics().widthPixels - dp(40))
                        : Math.min(dp(720), getResources().getDisplayMetrics().widthPixels),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        outer.addView(content, contentLp);

        content.addView(buildHeader("Library", null, true), matchWrap());

        // Live Editorial Search Bar
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setBackground(makeRect(palette.card, dp(16), palette.border, dp(1)));
        searchWrap.setPadding(dp(14), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams sLp = matchWrap();
        sLp.topMargin = dp(10);
        sLp.bottomMargin = dp(12);

        TextView searchIcon = new TextView(this);
        searchIcon.setText("\u2315 ");
        searchIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        searchIcon.setTextColor(palette.textSecondary);
        searchWrap.addView(searchIcon);

        EditText searchInput = new EditText(this);
        searchInput.setHint("Search notes & PDFs…");
        searchInput.setHintTextColor(palette.textSecondary);
        searchInput.setTextColor(palette.textPrimary);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setPadding(dp(4), dp(8), dp(4), dp(8));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                librarySearchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                refreshLibrary();
            }
        });
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(searchWrap, sLp);

        // Primary Type Filter Row + Sort & View Switcher
        LinearLayout controlBar = new LinearLayout(this);
        controlBar.setOrientation(LinearLayout.HORIZONTAL);
        controlBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cbLp = matchWrap();
        cbLp.bottomMargin = dp(8);

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] filterLabels = new String[] { "All", "Notebooks", "PDFs", "Pinned" };
        filterChips = new TextView[filterLabels.length];
        for (int i = 0; i < filterLabels.length; i++) {
            final int fIdx = i;
            TextView chip = new TextView(this);
            chip.setText(filterLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                libraryFilter = fIdx;
                refreshLibrary();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < filterLabels.length - 1) clp.setMarginEnd(dp(6));
            filterChips[i] = chip;
            filterRow.addView(chip, clp);
        }
        chipScroll.addView(filterRow);
        controlBar.addView(chipScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        sortModeBtn = new TextView(this);
        sortModeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sortModeBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        sortModeBtn.setTextColor(palette.textPrimary);
        sortModeBtn.setBackground(makeRipple(palette.card, dp(999), palette.border, dp(1)));
        sortModeBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        sortModeBtn.setOnClickListener(v -> {
            BubblePrefs.LibrarySortMode cur = prefs.getLibrarySortMode();
            BubblePrefs.LibrarySortMode[] vals = BubblePrefs.LibrarySortMode.values();
            BubblePrefs.LibrarySortMode next = vals[(cur.ordinal() + 1) % vals.length];
            prefs.setLibrarySortMode(next);
            refreshLibrary();
        });
        LinearLayout.LayoutParams smLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        smLp.setMarginStart(dp(6));
        controlBar.addView(sortModeBtn, smLp);

        viewModeBtn = new TextView(this);
        viewModeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        viewModeBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        viewModeBtn.setTextColor(palette.textPrimary);
        viewModeBtn.setBackground(makeRipple(palette.card, dp(999), palette.border, dp(1)));
        viewModeBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        viewModeBtn.setOnClickListener(v -> {
            BubblePrefs.LibraryViewMode cur = prefs.getLibraryViewMode();
            prefs.setLibraryViewMode(cur == BubblePrefs.LibraryViewMode.SPINE_LIST
                    ? BubblePrefs.LibraryViewMode.PAPERCLIP_GRID
                    : BubblePrefs.LibraryViewMode.SPINE_LIST);
            refreshLibrary();
        });
        LinearLayout.LayoutParams vmLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vmLp.setMarginStart(dp(6));
        controlBar.addView(viewModeBtn, vmLp);
        content.addView(controlBar, cbLp);

        // Subject filter chips row
        HorizontalScrollView subScroll = new HorizontalScrollView(this);
        subScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subjectChips.clear();
        String[] allSubjects = new String[] { "All", "Physics", "Chemistry", "Math", "Biology", "General" };
        for (int i = 0; i < allSubjects.length; i++) {
            final String subj = allSubjects[i];
            TextView sc = new TextView(this);
            sc.setText(subj);
            sc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            sc.setPadding(dp(10), dp(4), dp(10), dp(4));
            sc.setTag(subj);
            sc.setOnClickListener(v -> {
                librarySubjectFilter = subj;
                refreshLibrary();
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < allSubjects.length - 1) slp.setMarginEnd(dp(6));
            subjectChips.add(sc);
            subRow.addView(sc, slp);
        }
        subScroll.addView(subRow);
        LinearLayout.LayoutParams srLp = matchWrap();
        srLp.bottomMargin = dp(14);
        content.addView(subScroll, srLp);

        // Collapsible Pinned / Continue Studying Card (auto-hidden when empty)
        pinnedCardContainer = new LinearLayout(this);
        pinnedCardContainer.setOrientation(LinearLayout.VERTICAL);
        pinnedCardContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams pinLp = matchWrap();
        pinLp.bottomMargin = dp(16);
        content.addView(pinnedCardContainer, pinLp);

        // Unified Library container (Book-Spine List or Paperclip Grid)
        nbSectionHeader = makeSectionHeader("Collection");
        LinearLayout.LayoutParams nhLp = matchWrap();
        nhLp.bottomMargin = dp(10);
        content.addView(nbSectionHeader, nhLp);

        notebooksContainer = new LinearLayout(this);
        notebooksContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(notebooksContainer, matchWrap());

        // Hidden placeholders kept for field compatibility
        pdfSectionHeader = new TextView(this);
        pdfSectionHeader.setVisibility(View.GONE);
        recentPdfsContainer = new LinearLayout(this);
        recentPdfsContainer.setVisibility(View.GONE);

        content.addView(buildDevStudioFooter(), matchWrap());
        scroll.addView(outer);
        return scroll;
    }

    private void showNewItemChooser(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "New Notebook");
        menu.getMenu().add(0, 2, 1, "Import PDF");
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                openNoteStudio(null);
            } else if (item.getItemId() == 2) {
                pickPdfDocument();
            }
            return true;
        });
        menu.show();
    }

    private void refreshLibrary() {
        if (notebooksContainer == null || pinnedCardContainer == null) return;

        BubblePrefs.LibrarySortMode sortMode = prefs.getLibrarySortMode();
        BubblePrefs.LibraryViewMode viewMode = prefs.getLibraryViewMode();
        if (sortModeBtn != null) sortModeBtn.setText(sortMode.label + " \u25BE");
        if (viewModeBtn != null) {
            viewModeBtn.setText(viewMode == BubblePrefs.LibraryViewMode.SPINE_LIST ? "Grid" : "List");
        }

        if (filterChips != null) {
            for (int i = 0; i < filterChips.length; i++) {
                boolean active = (i == libraryFilter);
                filterChips[i].setTextColor(active ? palette.activePillText : palette.textPrimary);
                filterChips[i].setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
                filterChips[i].setBackground(makeRipple(
                        active ? palette.activePillBg : palette.card,
                        dp(999), active ? 0 : palette.border, active ? 0 : dp(1)));
            }
        }
        for (TextView sc : subjectChips) {
            boolean active = librarySubjectFilter.equalsIgnoreCase(String.valueOf(sc.getTag()));
            sc.setTextColor(active ? palette.activePillText : palette.textSecondary);
            sc.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            sc.setBackground(makeRipple(
                    active ? palette.activePillBg : palette.elevated,
                    dp(999), active ? 0 : palette.border, active ? 0 : dp(1)));
        }

        List<LibEntry> all = new ArrayList<>();
        for (LibraryStore.NotebookMeta m : LibraryStore.listNotebooks(this)) all.add(new LibEntry(m));
        for (LibraryStore.PdfEntry p : LibraryStore.listSavedPdfs(this)) all.add(new LibEntry(p));

        List<LibEntry> pinnedList = new ArrayList<>();
        for (LibEntry e : all) if (e.pinned) pinnedList.add(e);
        buildPinnedCard(pinnedList);

        List<LibEntry> filtered = new ArrayList<>();
        for (LibEntry e : all) {
            if (libraryFilter == FILTER_NOTEBOOKS && e.isPdf) continue;
            if (libraryFilter == FILTER_PDFS && !e.isPdf) continue;
            if (libraryFilter == FILTER_PINNED && !e.pinned) continue;
            if (!"All".equalsIgnoreCase(librarySubjectFilter)
                    && !e.subject.equalsIgnoreCase(librarySubjectFilter)) continue;
            if (!librarySearchQuery.isEmpty()) {
                String hay = (e.title + " " + e.subject + " " + e.snippet).toLowerCase(Locale.ROOT);
                if (!hay.contains(librarySearchQuery)) continue;
            }
            filtered.add(e);
        }

        switch (sortMode) {
            case TITLE:
                Collections.sort(filtered, Comparator.comparing(e -> e.title.toLowerCase(Locale.ROOT)));
                break;
            case PAGES:
                Collections.sort(filtered, Comparator.comparingInt((LibEntry e) -> e.pageCount).reversed());
                break;
            default:
                Collections.sort(filtered, Comparator.comparingLong((LibEntry e) -> e.updatedAt).reversed());
                break;
        }

        nbSectionHeader.setText(filtered.isEmpty() ? "Collection" : ("Collection · " + filtered.size()));
        notebooksContainer.removeAllViews();

        if (filtered.isEmpty()) {
            notebooksContainer.addView(makeEmptyState(
                    librarySearchQuery.isEmpty()
                            ? "Nothing here yet — tap + New to create a notebook or import a PDF."
                            : "No matches for \"" + librarySearchQuery + "\"."));
            return;
        }

        SimpleDateFormat fmt = new SimpleDateFormat("MMM d, yyyy", Locale.getDefault());
        if (viewMode == BubblePrefs.LibraryViewMode.SPINE_LIST) {
            for (LibEntry entry : filtered) {
                LinearLayout.LayoutParams lp = matchWrap();
                lp.bottomMargin = dp(10);
                notebooksContainer.addView(buildSpineListCard(entry, fmt), lp);
            }
        } else {
            int cols = wideScreen ? 3 : 2;
            for (int i = 0; i < filtered.size(); i += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = matchWrap();
                rlp.bottomMargin = dp(14);
                for (int c = 0; c < cols; c++) {
                    int idx = i + c;
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    if (c < cols - 1) clp.setMarginEnd(dp(12));
                    if (idx < filtered.size()) {
                        row.addView(buildPaperclipGridCard(filtered.get(idx), fmt), clp);
                    } else {
                        row.addView(new View(this), clp);
                    }
                }
                notebooksContainer.addView(row, rlp);
            }
        }
    }

    private void buildPinnedCard(List<LibEntry> pinnedList) {
        pinnedCardContainer.removeAllViews();
        if (pinnedList.isEmpty()) {
            pinnedCardContainer.setVisibility(View.GONE);
            return;
        }
        pinnedCardContainer.setVisibility(View.VISIBLE);
        boolean collapsed = prefs.isPinnedCardCollapsed();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRect(
                palette.isDark ? 0xFF2B2014 : 0xFFF3E2CE,
                dp(18), palette.border, dp(1)));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setClickable(true);
        head.setOnClickListener(v -> {
            prefs.setPinnedCardCollapsed(!collapsed);
            refreshLibrary();
        });

        TextView title = new TextView(this);
        title.setText("Pinned · Continue Studying (" + pinnedList.size() + ")");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        title.setTextColor(palette.textPrimary);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(this);
        chev.setText(collapsed ? "\u25B8" : "\u25BE");
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        chev.setTextColor(palette.textSecondary);
        head.addView(chev);
        card.addView(head);

        if (!collapsed) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = matchWrap();
            rlp.topMargin = dp(10);
            for (int i = 0; i < pinnedList.size(); i++) {
                final LibEntry e = pinnedList.get(i);
                LinearLayout pill = new LinearLayout(this);
                pill.setOrientation(LinearLayout.HORIZONTAL);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setBackground(makeRipple(palette.card, dp(12), palette.border, dp(1)));
                pill.setPadding(dp(10), dp(8), dp(12), dp(8));
                pill.setOnClickListener(v -> openEntry(e));

                View dot = new View(this);
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(BubblePrefs.parseColorSafe(e.spineColorHex, 0xFF765A40));
                dot.setBackground(d);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
                dlp.setMarginEnd(dp(8));
                pill.addView(dot, dlp);

                TextView t = new TextView(this);
                t.setText(e.title);
                t.setTypeface(Typeface.SERIF, Typeface.BOLD);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                t.setTextColor(palette.textPrimary);
                t.setMaxLines(1);
                pill.addView(t);

                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i < pinnedList.size() - 1) plp.setMarginEnd(dp(8));
                row.addView(pill, plp);
            }
            hs.addView(row);
            card.addView(hs, rlp);
        }
        pinnedCardContainer.addView(card, matchWrap());
    }

    private View buildSpineListCard(LibEntry entry, SimpleDateFormat fmt) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setBackground(makeRipple(palette.card, dp(16), palette.border, dp(1)));
        card.setClipToOutline(true);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openEntry(entry));

        int spineColor = BubblePrefs.parseColorSafe(entry.spineColorHex, entry.isPdf ? 0xFF4C5B6E : 0xFF765A40);
        FrameLayout spine = new FrameLayout(this);
        GradientDrawable spineBg = new GradientDrawable();
        spineBg.setShape(GradientDrawable.RECTANGLE);
        spineBg.setColor(spineColor);
        spineBg.setCornerRadii(new float[] { dp(16), dp(16), 0, 0, 0, 0, dp(16), dp(16) });
        spine.setBackground(spineBg);

        IconGlyphView spineIcon = new IconGlyphView(this,
                entry.isPdf ? IconGlyphView.Glyph.PDF : IconGlyphView.Glyph.NOTEBOOK,
                entry.isPdf ? "PDF" : "Notebook");
        spineIcon.setButtonSizeDp(26);
        spineIcon.setIdleIconColor(0xFFFBECDC);
        spineIcon.setClickable(false);
        spineIcon.setFocusable(false);
        spine.addView(spineIcon, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        card.addView(spine, new LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(10), dp(8), dp(10));

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText((entry.pinned ? "\u2605 " : "") + entry.title);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        title.setTextColor(palette.textPrimary);
        title.setMaxLines(1);
        topLine.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView moreBtn = new TextView(this);
        moreBtn.setText("\u22EE");
        moreBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        moreBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        moreBtn.setTextColor(palette.textSecondary);
        moreBtn.setPadding(dp(8), dp(0), dp(6), dp(0));
        moreBtn.setOnClickListener(v -> showItemOverflowMenu(v, entry));
        topLine.addView(moreBtn);
        body.addView(topLine);

        String kindLabel = entry.isPdf ? ("PDF · " + entry.pageCount + "p") : ("Notebook · " + entry.subject);
        TextView meta = new TextView(this);
        meta.setText(kindLabel + "  ·  " + fmt.format(new Date(entry.updatedAt)));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        meta.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams mLp = matchWrap();
        mLp.topMargin = dp(2);
        body.addView(meta, mLp);

        if (entry.snippet != null && !entry.snippet.isEmpty()) {
            TextView snip = new TextView(this);
            snip.setText(entry.snippet);
            snip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            snip.setTextColor(palette.textSecondary);
            snip.setMaxLines(2);
            LinearLayout.LayoutParams snLp = matchWrap();
            snLp.topMargin = dp(4);
            body.addView(snip, snLp);
        }

        card.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return card;
    }

    private View buildPaperclipGridCard(LibEntry entry, SimpleDateFormat fmt) {
        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setClipChildren(false);
        wrapper.setClipToPadding(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRipple(palette.card, dp(16), palette.border, dp(1)));
        card.setPadding(dp(10), dp(12), dp(10), dp(10));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> openEntry(entry));

        FrameLayout thumbHolder = new FrameLayout(this);
        thumbHolder.setBackground(makeRect(entry.isPdf ? Color.WHITE : palette.elevated, dp(10), palette.border, dp(1)));
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(108));
        thLp.bottomMargin = dp(8);
        thumbHolder.setLayoutParams(thLp);

        Bitmap bmp = entry.isPdf
                ? LibraryStore.loadThumbnail(entry.coverPath)
                : LibraryStore.loadThumbnail(entry.thumbFile);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(entry.isPdf ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bmp);
            thumbHolder.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else if (!entry.snippet.isEmpty()) {
            TextView prev = new TextView(this);
            prev.setText(entry.snippet);
            prev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            prev.setTypeface(FontRegistry.getTypeface("NEAT_PRINT", false, false));
            prev.setTextColor(palette.textSecondary);
            prev.setPadding(dp(8), dp(8), dp(8), dp(8));
            prev.setMaxLines(5);
            thumbHolder.addView(prev);
        } else {
            IconGlyphView ph = new IconGlyphView(this,
                    entry.isPdf ? IconGlyphView.Glyph.PDF : IconGlyphView.Glyph.NOTEBOOK, "Item");
            ph.setButtonSizeDp(28);
            ph.setClickable(false);
            ph.setFocusable(false);
            ph.setIdleIconColor(palette.textSecondary);
            thumbHolder.addView(ph, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }
        card.addView(thumbHolder);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText((entry.pinned ? "\u2605 " : "") + entry.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextColor(palette.textPrimary);
        title.setSingleLine(true);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView moreBtn = new TextView(this);
        moreBtn.setText("\u22EE");
        moreBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        moreBtn.setTextColor(palette.textSecondary);
        moreBtn.setPadding(dp(6), dp(0), dp(2), dp(0));
        moreBtn.setOnClickListener(v -> showItemOverflowMenu(v, entry));
        titleRow.addView(moreBtn);
        card.addView(titleRow);

        TextView info = new TextView(this);
        info.setText(entry.subject + " · " + entry.pageCount + "p · " + fmt.format(new Date(entry.updatedAt)));
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        info.setTextColor(palette.textSecondary);
        info.setSingleLine(true);
        card.addView(info);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(6);
        wrapper.addView(card, cardLp);

        PaperclipBadgeView clip = new PaperclipBadgeView(this, palette.isDark);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(20), dp(34), Gravity.TOP | Gravity.END);
        clp.rightMargin = dp(14);
        wrapper.addView(clip, clp);

        return wrapper;
    }

    private void openEntry(LibEntry entry) {
        if (entry.isPdf) openPdfAnnotator(entry.id);
        else openNoteStudio(entry.id);
    }

    private void showItemOverflowMenu(View anchor, LibEntry entry) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, entry.pinned ? "Unpin" : "Pin to Top");
        menu.getMenu().add(0, 2, 1, "Rename");
        menu.getMenu().add(0, 3, 2, "Subject & Spine Color");
        if (entry.isPdf) menu.getMenu().add(0, 4, 3, "Open to Export PDF");
        menu.getMenu().add(0, 5, 4, "Delete");

        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    if (entry.isPdf) LibraryStore.updatePdfMeta(this, entry.id, entry.subject, entry.spineColorHex, !entry.pinned);
                    else LibraryStore.updateNotebookMeta(this, entry.id, entry.subject, entry.spineColorHex, !entry.pinned);
                    refreshLibrary();
                    return true;
                case 2:
                    showRenameDialog(entry);
                    return true;
                case 3:
                    showSubjectSpineDialog(entry);
                    return true;
                case 4:
                    openPdfAnnotator(entry.id);
                    return true;
                case 5:
                    new AlertDialog.Builder(this)
                            .setTitle("Delete \"" + entry.title + "\"?")
                            .setMessage("This removes it permanently from local storage.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete", (d, w) -> {
                                if (entry.isPdf) LibraryStore.deletePdf(this, entry.id);
                                else LibraryStore.deleteNotebook(this, entry.id);
                                refreshLibrary();
                            }).show();
                    return true;
            }
            return false;
        });
        menu.show();
    }

    private void showRenameDialog(LibEntry entry) {
        EditText input = new EditText(this);
        input.setText(entry.title);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Rename")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        if (entry.isPdf) LibraryStore.renamePdf(this, entry.id, name);
                        else LibraryStore.renameNotebook(this, entry.id, name);
                        refreshLibrary();
                    }
                }).show();
    }

    private void showSubjectSpineDialog(LibEntry entry) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(12), dp(18), dp(8));

        final String[] chosenSubj = new String[] { entry.subject };
        final String[] chosenColor = new String[] { entry.spineColorHex };

        TextView sLbl = new TextView(this);
        sLbl.setText("Subject");
        sLbl.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        body.addView(sLbl);

        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView ss = new HorizontalScrollView(this);
        ss.setHorizontalScrollBarEnabled(false);
        final List<TextView> sPills = new ArrayList<>();
        for (String s : LibraryStore.SUBJECTS) {
            TextView tv = new TextView(this);
            tv.setText(s);
            tv.setPadding(dp(10), dp(6), dp(10), dp(6));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setOnClickListener(v -> {
                chosenSubj[0] = s;
                for (TextView p : sPills) {
                    boolean act = p.getText().toString().equals(chosenSubj[0]);
                    p.setTextColor(act ? palette.activePillText : palette.textPrimary);
                    p.setBackground(makeRect(act ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
                }
            });
            boolean act = s.equalsIgnoreCase(chosenSubj[0]);
            tv.setTextColor(act ? palette.activePillText : palette.textPrimary);
            tv.setBackground(makeRect(act ? palette.activePillBg : palette.elevated, dp(999), palette.border, dp(1)));
            sPills.add(tv);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(6));
            sRow.addView(tv, lp);
        }
        ss.addView(sRow);
        LinearLayout.LayoutParams ssLp = matchWrap();
        ssLp.topMargin = dp(8);
        ssLp.bottomMargin = dp(14);
        body.addView(ss, ssLp);

        TextView cLbl = new TextView(this);
        cLbl.setText("Spine Color");
        cLbl.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        body.addView(cLbl);

        LinearLayout cRow = new LinearLayout(this);
        cRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = matchWrap();
        crLp.topMargin = dp(8);
        final List<View> dots = new ArrayList<>();
        for (int i = 0; i < LibraryStore.SPINE_COLORS.length; i++) {
            final String hex = LibraryStore.SPINE_COLORS[i];
            View dot = new View(this);
            dot.setTag(hex);
            Runnable restyle = () -> {
                for (View d : dots) {
                    String h = String.valueOf(d.getTag());
                    GradientDrawable gd = new GradientDrawable();
                    gd.setShape(GradientDrawable.OVAL);
                    gd.setColor(BubblePrefs.parseColorSafe(h, 0xFF765A40));
                    gd.setStroke(dp(h.equalsIgnoreCase(chosenColor[0]) ? 3 : 1),
                            h.equalsIgnoreCase(chosenColor[0]) ? palette.activePillBg : palette.border);
                    d.setBackground(gd);
                }
            };
            dot.setOnClickListener(v -> {
                chosenColor[0] = hex;
                restyle.run();
            });
            dots.add(dot);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(34), dp(34));
            dlp.setMarginEnd(dp(10));
            cRow.addView(dot, dlp);
            if (i == LibraryStore.SPINE_COLORS.length - 1) restyle.run();
        }
        body.addView(cRow, crLp);

        new AlertDialog.Builder(this)
                .setTitle("Organize")
                .setView(body)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Apply", (d, w) -> {
                    if (entry.isPdf) {
                        LibraryStore.updatePdfMeta(this, entry.id, chosenSubj[0], chosenColor[0], entry.pinned);
                    } else {
                        LibraryStore.updateNotebookMeta(this, entry.id, chosenSubj[0], chosenColor[0], entry.pinned);
                    }
                    refreshLibrary();
                }).show();
    }

    /** Subtle Canvas-drawn metallic paperclip hooked onto the top-right edge of grid cards. */
    private static final class PaperclipBadgeView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final boolean isDark;

        PaperclipBadgeView(Context ctx, boolean isDark) {
            super(ctx);
            this.isDark = isDark;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float sw = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.9f, getResources().getDisplayMetrics());
            paint.reset();
            paint.setAntiAlias(true);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(sw);
            paint.setColor(isDark ? 0xFFD4CFC7 : 0xFF7D7871);

            float cx = w * 0.5f;
            float rx = w * 0.30f;
            path.reset();
            path.moveTo(cx - rx * 0.55f, h * 0.65f);
            path.lineTo(cx - rx * 0.55f, h * 0.25f);
            path.arcTo(new RectF(cx - rx * 0.55f, h * 0.06f, cx + rx * 0.95f, h * 0.44f), 180f, 180f, false);
            path.lineTo(cx + rx * 0.95f, h * 0.78f);
            path.arcTo(new RectF(cx - rx * 0.95f, h * 0.56f, cx + rx * 0.95f, h * 0.94f), 0f, 180f, false);
            path.lineTo(cx - rx * 0.95f, h * 0.28f);
            canvas.drawPath(path, paint);
        }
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
