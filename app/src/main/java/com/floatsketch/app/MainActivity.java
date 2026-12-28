package com.floatsketch.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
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
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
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

import java.util.EnumMap;
import java.util.Map;

/**
 * Calm Matte Studio dashboard for FloatSketch v4.5 Pre-Release.
 * Responsive 2-column layout on wide screens (screenWidthDp >= 600) and
 * centered single-column (max 560dp) on phones.
 */
public class MainActivity extends Activity {

    private static final int REQ_POST_NOTIFICATIONS = 451;

    private static final int BG_CHARCOAL = 0xFF0E0E10;
    private static final int CARD_GRAPHITE = 0xFF17171A;
    private static final int CARD_BORDER = 0xFF26262B;
    private static final int STAGE_BG = 0xFF121215;
    private static final int SEGMENT_TRACK = 0xFF111114;
    private static final int TEXT_PRIMARY = 0xFFF2EFE9;
    private static final int TEXT_SECONDARY = 0xFF8E8E98;
    private static final int ALABASTER = 0xFFEDE9E0;
    private static final int DARK_INK = 0xFF121214;
    private static final int SAGE_MIST = 0xFF84A98C;
    private static final int WARM_SAND = 0xFFD4A373;
    private static final int TERRACOTTA = 0xFFC86D61;
    private static final int TERRACOTTA_TEXT = 0xFFFAF8F5;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = this::refreshStatus;

    private BubblePrefs prefs;

    private BubbleView previewBubble;
    private TextView previewSpecPill;

    private TextView primaryToggleBtn;
    private TextView overlayChipText;
    private View overlayChipDot;
    private TextView notifChipText;
    private View notifChipDot;

    private final Map<BubblePrefs.Style, TextView> styleButtons = new EnumMap<>(BubblePrefs.Style.class);
    private final Map<BubblePrefs.BoardMode, LinearLayout> boardButtons = new EnumMap<>(BubblePrefs.BoardMode.class);
    private final Map<BubblePrefs.BoardPattern, TextView> patternButtons = new EnumMap<>(BubblePrefs.BoardPattern.class);
    private View[] colorSwatches;
    private TextView colorNamePill;
    private TextView sizeReadoutPill;
    private TextView alphaReadoutPill;
    private Switch autoDimSwitch;
    private Switch palmGuardSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new BubblePrefs(this);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        View rootView = buildContentView();
        rootView.setFilterTouchesWhenObscured(true);
        setContentView(rootView);

        refreshStudioUi();
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(refreshRunnable);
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

    private View buildContentView() {
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(BG_CHARCOAL);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        FrameLayout outer = new FrameLayout(this);

        boolean wideScreen = getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(18), dp(20), dp(30));

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                wideScreen ? FrameLayout.LayoutParams.MATCH_PARENT : Math.min(dp(560), getResources().getDisplayMetrics().widthPixels),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        outer.addView(content, contentLp);

        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    dp(20) + bars.left,
                    dp(18) + bars.top,
                    dp(20) + bars.right,
                    dp(28) + bars.bottom
            );
            return insets;
        });

        // Header
        content.addView(buildHeader(), matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Infinite floating canvas & quiet screen annotation");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(TEXT_SECONDARY);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        content.addView(subtitle, subLp);

        View previewCard = buildPreviewCard();
        View permissionsCard = buildPermissionsCard();
        View ctaButton = buildPrimaryCta();
        View appearanceCard = buildAppearanceCard();
        View boardCard = buildDefaultBoardCard();

        if (wideScreen) {
            // Balanced 2-column tablet / landscape studio layout
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);
            columns.setBaselineAligned(false);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(previewCard, cardLp(14));
            leftCol.addView(permissionsCard, cardLp(14));
            leftCol.addView(ctaButton, matchWrap());

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.addView(appearanceCard, cardLp(14));
            rightCol.addView(boardCard, matchWrap());

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.44f);
            leftLp.setMarginEnd(dp(16));
            columns.addView(leftCol, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f);
            columns.addView(rightCol, rightLp);

            content.addView(columns, matchWrap());
        } else {
            content.addView(previewCard, cardLp(14));
            content.addView(appearanceCard, cardLp(14));
            content.addView(boardCard, cardLp(14));
            content.addView(permissionsCard, cardLp(18));
            content.addView(ctaButton, matchWrap());
        }

        scrollView.addView(outer);
        return scrollView;
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("FloatSketch");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(-0.02f);
        title.setTextColor(TEXT_PRIMARY);
        header.addView(title);

        TextView versionPill = new TextView(this);
        versionPill.setText("4.5.1");
        versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        versionPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        versionPill.setTextColor(TEXT_SECONDARY);
        versionPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        versionPill.setBackground(makeRect(CARD_GRAPHITE, dp(999), CARD_BORDER, dp(1)));
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        vp.setMarginStart(dp(10));
        header.addView(versionPill, vp);
        return header;
    }

    private View buildPrimaryCta() {
        primaryToggleBtn = new TextView(this);
        primaryToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        primaryToggleBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        primaryToggleBtn.setGravity(Gravity.CENTER);
        primaryToggleBtn.setPadding(dp(20), dp(15), dp(20), dp(15));
        primaryToggleBtn.setClickable(true);
        primaryToggleBtn.setFocusable(true);
        primaryToggleBtn.setOnClickListener(v -> toggleOverlayService());
        return primaryToggleBtn;
    }

    private View buildPreviewCard() {
        LinearLayout card = makeCard();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView micro = makeMicroHeader("STUDIO PREVIEW");
        micro.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(micro);

        previewSpecPill = makeMonoValuePill();
        top.addView(previewSpecPill);
        card.addView(top, matchWrap());

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(makeRect(STAGE_BG, dp(16), CARD_BORDER, dp(1)));
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(136)
        );
        stageLp.topMargin = dp(12);
        stage.setLayoutParams(stageLp);

        WarmDotBackdropView backdrop = new WarmDotBackdropView(this);
        stage.addView(backdrop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        previewBubble = new BubbleView(this);
        previewBubble.setDockedRight(true);
        previewBubble.setOnClickListener(v -> pulsePreviewDim());
        stage.addView(previewBubble, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        ));

        TextView tapNote = new TextView(this);
        tapNote.setText("Tap bubble to preview idle dim");
        tapNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tapNote.setTextColor(0xFF6B6B74);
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

    private View buildAppearanceCard() {
        LinearLayout card = makeCard();
        card.addView(makeMicroHeader("BUBBLE APPEARANCE"));

        LinearLayout styleTrack = makeSegmentTrack(12);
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

        colorHeader.addView(makeRowTitle("Tone"),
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
            if (r == 0) {
                rlp.bottomMargin = dp(10);
            }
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

        sizeReadoutPill = addSliderHeader(card, "Size", 16);
        SeekBar sizeSeek = makeCalmSeekBar(BubblePrefs.MAX_SIZE_DP - BubblePrefs.MIN_SIZE_DP);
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

        alphaReadoutPill = addSliderHeader(card, "Opacity", 14);
        SeekBar alphaSeek = makeCalmSeekBar(BubblePrefs.MAX_ALPHA - BubblePrefs.MIN_ALPHA);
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

        // Auto-Dim switch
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

        // Palm Guard switch (hybrid palm rejection for Tab A8 & stylus tablets)
        LinearLayout palmRow = makeSwitchRow(
                "Palm Guard",
                "Prioritizes active stylus & OS palm rollback",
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

    private LinearLayout makeSwitchRow(String title, String subtitle, boolean checked,
                                       Switch.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(14);
        row.setLayoutParams(lp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(makeRowTitle(title));
        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setTextColor(TEXT_SECONDARY);
        textCol.addView(sub);
        row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ALABASTER, 0xFF7B7B85}
        ));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{SAGE_MIST, 0xFF28282E}
        ));
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private View buildDefaultBoardCard() {
        LinearLayout card = makeCard();
        card.addView(makeMicroHeader("DEFAULT BOARD"));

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
                if (c < 2) {
                    tlp.setMarginEnd(dp(8));
                }
                tile.setLayoutParams(tlp);

                View dot = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
                dlp.setMarginEnd(dp(7));
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                if (mode == BubblePrefs.BoardMode.LIVE) {
                    dotBg.setColor(0x00000000);
                    dotBg.setStroke(dp(1), WARM_SAND);
                } else {
                    dotBg.setColor(mode.bgColor);
                    dotBg.setStroke(dp(1), mode.isLight ? 0x5518181B : 0x55FFFFFF);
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
        card.addView(makeMicroHeader("PERMISSIONS"));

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

    private void onPrefsChanged() {
        refreshStudioUi();
        BubblePrefs.notifyPrefsChanged(this);
    }

    private void pulsePreviewDim() {
        if (previewBubble == null) {
            return;
        }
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

        BubblePrefs.Style activeStyle = prefs.getStyle();
        for (Map.Entry<BubblePrefs.Style, TextView> e : styleButtons.entrySet()) {
            styleSegmentPill(e.getValue(), e.getKey() == activeStyle);
        }

        BubblePrefs.BoardMode activeBoard = prefs.getDefaultBoardMode();
        for (Map.Entry<BubblePrefs.BoardMode, LinearLayout> e : boardButtons.entrySet()) {
            boolean active = (e.getKey() == activeBoard);
            LinearLayout tile = e.getValue();
            tile.setBackground(makeRipple(
                    active ? ALABASTER : SEGMENT_TRACK,
                    dp(12),
                    active ? ALABASTER : CARD_BORDER,
                    dp(1)
            ));
            TextView lbl = (TextView) tile.getChildAt(1);
            lbl.setTextColor(active ? DARK_INK : TEXT_SECONDARY);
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
                gd.setStroke(selected ? dp(3) : dp(1), selected ? ALABASTER : 0x3AFFFFFF);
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
                primaryToggleBtn.setTextColor(TERRACOTTA_TEXT);
                primaryToggleBtn.setBackground(makeRipple(TERRACOTTA, dp(999), 0x44FFFFFF, dp(1)));
            } else {
                primaryToggleBtn.setText("Start FloatSketch");
                primaryToggleBtn.setTextColor(DARK_INK);
                primaryToggleBtn.setBackground(makeRipple(ALABASTER, dp(999), 0, 0));
            }
        }
    }

    private void stylePermissionChip(LinearLayout chip, View dot, TextView text,
                                     String label, boolean granted) {
        int accent = granted ? SAGE_MIST : WARM_SAND;
        int bg = granted ? 0x1A84A98C : 0x14D4A373;
        int border = granted ? 0x5584A98C : 0x88D4A373;
        chip.setBackground(makeRipple(bg, dp(999), border, dp(1)));

        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        dot.setBackground(dotBg);

        text.setText(label);
        text.setTextColor(granted ? SAGE_MIST : WARM_SAND);
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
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

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(16));
        card.setBackground(makeRect(CARD_GRAPHITE, dp(22), CARD_BORDER, dp(1)));
        return card;
    }

    private TextView makeMicroHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setLetterSpacing(0.12f);
        tv.setTextColor(TEXT_SECONDARY);
        return tv;
    }

    private TextView makeRowTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(TEXT_PRIMARY);
        return tv;
    }

    private TextView makeMonoValuePill() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(TEXT_PRIMARY);
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        tv.setBackground(makeRect(0xFF232328, dp(999), CARD_BORDER, dp(1)));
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

    private SeekBar makeCalmSeekBar(int max) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgressTintList(ColorStateList.valueOf(WARM_SAND));
        sb.setThumbTintList(ColorStateList.valueOf(ALABASTER));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF28282E));
        sb.setPadding(dp(2), dp(6), dp(2), dp(6));
        return sb;
    }

    private LinearLayout makeSegmentTrack(int topMarginDp) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(makeRect(SEGMENT_TRACK, dp(999), CARD_BORDER, dp(1)));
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
        pill.setTextColor(active ? DARK_INK : TEXT_SECONDARY);
        pill.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        pill.setBackground(active ? makeRect(ALABASTER, dp(999), 0, 0) : null);
    }

    private RippleDrawable makeRipple(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable content = makeRect(fill, radiusPx, stroke, strokeW);
        GradientDrawable mask = makeRect(0xFFFFFFFF, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), content, mask);
    }

    private GradientDrawable makeRect(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeW > 0) {
            gd.setStroke(strokeW, stroke);
        }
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
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        ));
    }

    private static final class WarmDotBackdropView extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float spacingPx;
        private final float radiusPx;

        WarmDotBackdropView(Context context) {
            super(context);
            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(0xFF2B2A2E);
            spacingPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 18f, context.getResources().getDisplayMetrics());
            radiusPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 1.2f, context.getResources().getDisplayMetrics());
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
