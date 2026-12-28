package com.floatsketch.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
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
 * Pure-Java dark-mode Bubble Design Studio and control panel for FloatSketch v2.
 * Live preview and all controls persist to BubblePrefs and notify OverlayService
 * immediately when running.
 */
public class MainActivity extends Activity {

    private static final int REQ_POST_NOTIFICATIONS = 201;
    private static final String GEMINI_PACKAGE = "com.google.android.apps.bard";

    private static final int BG_DARK = 0xFF0B1120;
    private static final int CARD_BG = 0xFF141C2E;
    private static final int PREVIEW_STAGE_BG = 0xFF0F172A;
    private static final int CARD_BORDER = 0xFF243047;
    private static final int TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int TEXT_MUTED = 0xFF94A3B8;
    private static final int ACCENT_BLUE = 0xFF2563EB;
    private static final int ACCENT_LIGHT = 0xFF60A5FA;
    private static final int BTN_SECONDARY = 0xFF1E293B;
    private static final int BTN_DANGER = 0xFF3F1D28;
    private static final int BTN_DANGER_TEXT = 0xFFFDA4AF;
    private static final int STATUS_OK = 0xFF34D399;
    private static final int STATUS_WARN = 0xFFFBBF24;
    private static final int STATUS_OFF = 0xFF64748B;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = this::refreshStatus;

    private BubblePrefs prefs;

    // Preview views
    private BubbleView previewBubble;
    private TextView previewSummary;

    // Status indicators
    private TextView overlayBadge;
    private TextView notifBadge;
    private TextView serviceBadge;

    // Studio controls
    private final Map<BubblePrefs.Style, TextView> styleButtons = new EnumMap<>(BubblePrefs.Style.class);
    private final Map<BubblePrefs.CanvasMode, TextView> canvasModeButtons = new EnumMap<>(BubblePrefs.CanvasMode.class);
    private View[] colorSwatches;
    private TextView colorNameLabel;
    private TextView sizeValueLabel;
    private TextView alphaValueLabel;
    private Switch autoDimSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new BubblePrefs(this);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        setContentView(buildContentView());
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
        scrollView.setBackgroundColor(BG_DARK);
        scrollView.setFillViewport(true);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(18), dp(18), dp(28));

        ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    dp(18) + bars.left,
                    dp(16) + bars.top,
                    dp(18) + bars.right,
                    dp(26) + bars.bottom
            );
            return insets;
        });

        // Header
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("FloatSketch");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(TEXT_PRIMARY);
        headerRow.addView(title);

        TextView versionBadge = new TextView(this);
        versionBadge.setText("V2");
        versionBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        versionBadge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        versionBadge.setTextColor(0xFF93C5FD);
        versionBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        versionBadge.setBackground(makeRoundedRect(0x332563EB, dp(999), 0x663B82F6, dp(1)));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        badgeLp.setMarginStart(dp(10));
        headerRow.addView(versionBadge, badgeLp);
        container.addView(headerRow, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Direct on-screen drawing bubble & smart sketch studio");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(16);
        container.addView(subtitle, subLp);

        // Live Bubble Preview Card
        container.addView(buildPreviewCard(), cardParams(14));

        // Controls & Permissions Card
        container.addView(buildControlsCard(), cardParams(14));

        // Bubble Design Studio Card
        container.addView(buildStudioCard(), cardParams(16));

        // Compact footer hint
        TextView hint = new TextView(this);
        hint.setText("Stop anytime: drag bubble to the bottom ✕ pill, tap Stop on the notification, or double-tap ⏻ in the toolbar.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(TEXT_MUTED);
        hint.setLineSpacing(dp(2), 1f);
        container.addView(hint, matchWrap());

        scrollView.addView(container);
        return scrollView;
    }

    private View buildPreviewCard() {
        LinearLayout card = makeCard();

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = makeSectionLabel("LIVE PREVIEW");
        label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(label);

        previewSummary = new TextView(this);
        previewSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        previewSummary.setTextColor(ACCENT_LIGHT);
        topRow.addView(previewSummary);
        card.addView(topRow, matchWrap());

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(makeRoundedRect(PREVIEW_STAGE_BG, dp(14), CARD_BORDER, dp(1)));
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(110)
        );
        stageLp.topMargin = dp(10);
        stage.setLayoutParams(stageLp);

        // Subtle mock background lines so opacity & Frosted Glass show clearly
        LinearLayout mockLines = new LinearLayout(this);
        mockLines.setOrientation(LinearLayout.VERTICAL);
        mockLines.setGravity(Gravity.CENTER_VERTICAL);
        mockLines.setPadding(dp(18), dp(14), dp(18), dp(14));
        addMockLine(mockLines, 0.58f, 0xFF1E293B);
        addMockLine(mockLines, 0.82f, 0xFF172033);
        addMockLine(mockLines, 0.46f, 0xFF1E293B);
        stage.addView(mockLines, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        previewBubble = new BubbleView(this);
        previewBubble.setPreviewMode(true);
        previewBubble.setDockedRight(true);
        previewBubble.setOnClickListener(v -> previewAutoDimPulse());
        stage.addView(previewBubble, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        ));

        TextView tapHint = new TextView(this);
        tapHint.setText("Tap bubble to preview idle dim");
        tapHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tapHint.setTextColor(0xFF64748B);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START
        );
        hintLp.setMargins(dp(12), 0, 0, dp(8));
        stage.addView(tapHint, hintLp);

        card.addView(stage);
        return card;
    }

    private void addMockLine(LinearLayout parent, float widthFraction, int color) {
        View line = new View(this);
        line.setBackground(makeRoundedRect(color, dp(6), 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Math.round(getResources().getDisplayMetrics().widthPixels * widthFraction * 0.65f),
                dp(10)
        );
        lp.topMargin = dp(6);
        lp.bottomMargin = dp(6);
        parent.addView(line, lp);
    }

    private void previewAutoDimPulse() {
        if (previewBubble == null) {
            return;
        }
        float base = prefs.getAlphaFraction();
        if (!prefs.isAutoDim()) {
            previewBubble.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90)
                    .withEndAction(() -> previewBubble.animate().scaleX(1f).scaleY(1f).setDuration(110).start())
                    .start();
            return;
        }
        float dimmed = Math.min(base, 0.40f);
        previewBubble.animate().alpha(dimmed).setDuration(260)
                .withEndAction(() -> uiHandler.postDelayed(() -> {
                    if (previewBubble != null) {
                        previewBubble.animate().alpha(prefs.getAlphaFraction()).setDuration(200).start();
                    }
                }, 900))
                .start();
    }

    private View buildControlsCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionLabel("STATUS & CONTROLS"));

        // Compact inline status badges
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srLp = matchWrap();
        srLp.topMargin = dp(8);
        srLp.bottomMargin = dp(12);
        statusRow.setLayoutParams(srLp);

        overlayBadge = makeStatusPill();
        notifBadge = makeStatusPill();
        serviceBadge = makeStatusPill();

        statusRow.addView(overlayBadge, weightParams(6));
        statusRow.addView(notifBadge, weightParams(6));
        statusRow.addView(serviceBadge, weightParams(0));
        card.addView(statusRow);

        // Permissions row
        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = matchWrap();
        prLp.bottomMargin = dp(10);
        permRow.setLayoutParams(prLp);

        TextView overlayPermBtn = makeButton("Overlay Perm", BTN_SECONDARY, TEXT_PRIMARY, CARD_BORDER, 13f);
        overlayPermBtn.setOnClickListener(v -> requestOverlayPermission());
        permRow.addView(overlayPermBtn, weightParams(8));

        TextView notifPermBtn = makeButton("Notifications", BTN_SECONDARY, TEXT_PRIMARY, CARD_BORDER, 13f);
        notifPermBtn.setOnClickListener(v -> requestNotificationPermission());
        permRow.addView(notifPermBtn, weightParams(0));
        card.addView(permRow);

        // Start / Stop / Gemini row
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView startBtn = makeButton("Start", ACCENT_BLUE, 0xFFFFFFFF, 0, 14f);
        startBtn.setOnClickListener(v -> startOverlayService());
        actionRow.addView(startBtn, weightParams(8));

        TextView stopBtn = makeButton("Stop", BTN_DANGER, BTN_DANGER_TEXT, 0xFF6B2838, 14f);
        stopBtn.setOnClickListener(v -> stopOverlayService());
        actionRow.addView(stopBtn, weightParams(8));

        TextView geminiBtn = makeButton("Gemini", 0xFF1E3A8A, 0xFFDBEAFE, 0xFF3B82F6, 14f);
        geminiBtn.setOnClickListener(v -> launchGemini());
        actionRow.addView(geminiBtn, weightParams(0));

        card.addView(actionRow, matchWrap());
        return card;
    }

    private View buildStudioCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionLabel("BUBBLE DESIGN STUDIO"));

        // Style selector
        card.addView(makeSubLabel("Style", 10, 8));
        LinearLayout styleRow = new LinearLayout(this);
        styleRow.setOrientation(LinearLayout.HORIZONTAL);
        BubblePrefs.Style[] styles = BubblePrefs.Style.values();
        for (int i = 0; i < styles.length; i++) {
            final BubblePrefs.Style style = styles[i];
            TextView btn = makeSegmentButton(style.label);
            btn.setOnClickListener(v -> {
                prefs.setStyle(style);
                onPrefsUpdated();
            });
            styleButtons.put(style, btn);
            styleRow.addView(btn, weightParams(i < styles.length - 1 ? 6 : 0));
        }
        card.addView(styleRow, matchWrap());

        // Color swatches
        LinearLayout colorHeader = new LinearLayout(this);
        colorHeader.setOrientation(LinearLayout.HORIZONTAL);
        colorHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chLp = matchWrap();
        chLp.topMargin = dp(16);
        chLp.bottomMargin = dp(8);
        colorHeader.setLayoutParams(chLp);

        TextView colorTitle = new TextView(this);
        colorTitle.setText("Color");
        colorTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        colorTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        colorTitle.setTextColor(TEXT_PRIMARY);
        colorHeader.addView(colorTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        colorNameLabel = new TextView(this);
        colorNameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        colorNameLabel.setTextColor(ACCENT_LIGHT);
        colorHeader.addView(colorNameLabel);
        card.addView(colorHeader);

        LinearLayout swatchRow = new LinearLayout(this);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchRow.setGravity(Gravity.CENTER_VERTICAL);

        colorSwatches = new View[BubblePrefs.COLOR_HEX_PRESETS.length];
        for (int i = 0; i < BubblePrefs.COLOR_HEX_PRESETS.length; i++) {
            final String hex = BubblePrefs.COLOR_HEX_PRESETS[i];
            View swatch = new View(this);
            int size = dp(36);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(size, size);
            if (i < BubblePrefs.COLOR_HEX_PRESETS.length - 1) {
                slp.setMarginEnd(dp(10));
            }
            swatch.setLayoutParams(slp);
            swatch.setContentDescription(BubblePrefs.COLOR_NAMES[i]);
            swatch.setOnClickListener(v -> {
                prefs.setColorHex(hex);
                onPrefsUpdated();
            });
            colorSwatches[i] = swatch;
            swatchRow.addView(swatch);
        }
        card.addView(swatchRow, matchWrap());

        // Size slider (38dp..64dp)
        sizeValueLabel = addSliderHeader(card, "Size", 16);
        SeekBar sizeSeek = createStyledSeekBar(BubblePrefs.MAX_SIZE_DP - BubblePrefs.MIN_SIZE_DP);
        sizeSeek.setProgress(prefs.getSizeDp() - BubblePrefs.MIN_SIZE_DP);
        sizeSeek.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    prefs.setSizeDp(BubblePrefs.MIN_SIZE_DP + progress);
                    onPrefsUpdated();
                }
            }
        });
        card.addView(sizeSeek, matchWrap());

        // Opacity slider (25%..100%)
        alphaValueLabel = addSliderHeader(card, "Opacity", 14);
        SeekBar alphaSeek = createStyledSeekBar(BubblePrefs.MAX_ALPHA - BubblePrefs.MIN_ALPHA);
        alphaSeek.setProgress(prefs.getAlphaPercent() - BubblePrefs.MIN_ALPHA);
        alphaSeek.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    prefs.setAlphaPercent(BubblePrefs.MIN_ALPHA + progress);
                    onPrefsUpdated();
                }
            }
        });
        card.addView(alphaSeek, matchWrap());

        // Auto-Dim switch
        LinearLayout dimRow = new LinearLayout(this);
        dimRow.setOrientation(LinearLayout.HORIZONTAL);
        dimRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams drLp = matchWrap();
        drLp.topMargin = dp(16);
        drLp.bottomMargin = dp(8);
        dimRow.setLayoutParams(drLp);

        LinearLayout dimTextCol = new LinearLayout(this);
        dimTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView dimTitle = new TextView(this);
        dimTitle.setText("Auto-Dim when idle");
        dimTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        dimTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        dimTitle.setTextColor(TEXT_PRIMARY);
        dimTextCol.addView(dimTitle);

        TextView dimSub = new TextView(this);
        dimSub.setText("Fades to 40% after 3s idle; brightens on touch");
        dimSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        dimSub.setTextColor(TEXT_MUTED);
        dimTextCol.addView(dimSub);
        dimRow.addView(dimTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        autoDimSwitch = new Switch(this);
        autoDimSwitch.setChecked(prefs.isAutoDim());
        ColorStateList thumbColors = new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{0xFFFFFFFF, 0xFF94A3B8}
        );
        ColorStateList trackColors = new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}
                },
                new int[]{ACCENT_BLUE, 0xFF334155}
        );
        autoDimSwitch.setThumbTintList(thumbColors);
        autoDimSwitch.setTrackTintList(trackColors);
        autoDimSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.setAutoDim(isChecked);
            onPrefsUpdated();
        });
        dimRow.addView(autoDimSwitch);
        card.addView(dimRow);

        // Default canvas mode
        card.addView(makeSubLabel("Default Canvas Mode", 10, 8));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        BubblePrefs.CanvasMode[] modes = BubblePrefs.CanvasMode.values();
        for (int i = 0; i < modes.length; i++) {
            final BubblePrefs.CanvasMode mode = modes[i];
            TextView btn = makeSegmentButton(mode.label);
            btn.setOnClickListener(v -> {
                prefs.setDefaultCanvasMode(mode);
                onPrefsUpdated();
            });
            canvasModeButtons.put(mode, btn);
            modeRow.addView(btn, weightParams(i < modes.length - 1 ? 8 : 0));
        }
        card.addView(modeRow, matchWrap());

        return card;
    }

    private void onPrefsUpdated() {
        refreshStudioUi();
        BubblePrefs.notifyPrefsChanged(this);
    }

    private void refreshStudioUi() {
        // Preview bubble placement: dock right when EDGE_TAB selected
        if (previewBubble != null) {
            previewBubble.applyPrefs(prefs);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBubble.getLayoutParams();
            if (prefs.getStyle() == BubblePrefs.Style.EDGE_TAB) {
                lp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
                lp.rightMargin = 0;
            } else {
                lp.gravity = Gravity.CENTER;
                lp.rightMargin = 0;
            }
            previewBubble.setLayoutParams(lp);
        }
        if (previewSummary != null) {
            previewSummary.setText(prefs.getSummary());
        }

        // Style pills
        BubblePrefs.Style selectedStyle = prefs.getStyle();
        for (Map.Entry<BubblePrefs.Style, TextView> entry : styleButtons.entrySet()) {
            styleSegmentButton(entry.getValue(), entry.getKey() == selectedStyle);
        }

        // Canvas mode pills
        BubblePrefs.CanvasMode selectedMode = prefs.getDefaultCanvasMode();
        for (Map.Entry<BubblePrefs.CanvasMode, TextView> entry : canvasModeButtons.entrySet()) {
            styleSegmentButton(entry.getValue(), entry.getKey() == selectedMode);
        }

        // Color swatches
        String activeHex = prefs.getColorHex();
        if (colorSwatches != null) {
            for (int i = 0; i < colorSwatches.length; i++) {
                String hex = BubblePrefs.COLOR_HEX_PRESETS[i];
                int color = Color.parseColor(hex);
                boolean selected = hex.equalsIgnoreCase(activeHex);

                GradientDrawable circle = new GradientDrawable();
                circle.setShape(GradientDrawable.OVAL);
                circle.setColor(color);
                if (selected) {
                    circle.setStroke(dp(3), ACCENT_LIGHT);
                } else {
                    circle.setStroke(dp(1), 0x55FFFFFF);
                }
                colorSwatches[i].setBackground(circle);
                colorSwatches[i].setScaleX(selected ? 1.12f : 1.0f);
                colorSwatches[i].setScaleY(selected ? 1.12f : 1.0f);
            }
        }
        if (colorNameLabel != null) {
            colorNameLabel.setText(prefs.getColorDisplayName());
        }

        // Readouts
        if (sizeValueLabel != null) {
            sizeValueLabel.setText(prefs.getSizeDp() + " dp");
        }
        if (alphaValueLabel != null) {
            alphaValueLabel.setText(prefs.getAlphaPercent() + "%");
        }
        if (autoDimSwitch != null && autoDimSwitch.isChecked() != prefs.isAutoDim()) {
            autoDimSwitch.setChecked(prefs.isAutoDim());
        }
    }

    private void refreshStatus() {
        boolean hasOverlay = Settings.canDrawOverlays(this);
        setStatusPill(overlayBadge, hasOverlay ? "Overlay ✓" : "Overlay !", hasOverlay ? STATUS_OK : STATUS_WARN);

        boolean hasNotif = hasNotificationPermission();
        setStatusPill(notifBadge, hasNotif ? "Alerts ✓" : "Alerts •", hasNotif ? STATUS_OK : STATUS_OFF);

        boolean running = OverlayService.isRunning();
        setStatusPill(serviceBadge, running ? "Active ●" : "Stopped ○", running ? STATUS_OK : STATUS_OFF);
    }

    private void setStatusPill(TextView pill, String text, int color) {
        if (pill == null) {
            return;
        }
        pill.setText(text);
        pill.setTextColor(color);
        int bgTint = (color & 0x00FFFFFF) | 0x22000000;
        pill.setBackground(makeRoundedRect(bgTint, dp(999), (color & 0x00FFFFFF) | 0x44000000, dp(1)));
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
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

    private void startOverlayService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Grant overlay permission first", Toast.LENGTH_SHORT).show();
            requestOverlayPermission();
            return;
        }
        Intent intent = new Intent(this, OverlayService.class);
        intent.setAction(OverlayService.ACTION_START);
        ContextCompat.startForegroundService(this, intent);
        uiHandler.removeCallbacks(refreshRunnable);
        uiHandler.postDelayed(refreshRunnable, 350);
    }

    private void stopOverlayService() {
        stopService(new Intent(this, OverlayService.class));
        uiHandler.removeCallbacks(refreshRunnable);
        uiHandler.postDelayed(refreshRunnable, 250);
    }

    private void launchGemini() {
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(GEMINI_PACKAGE);
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launchIntent);
        } else {
            Toast.makeText(this, "Gemini app is not installed", Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        card.setBackground(makeRoundedRect(CARD_BG, dp(18), CARD_BORDER, dp(1)));
        return card;
    }

    private TextView makeSectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setLetterSpacing(0.09f);
        label.setTextColor(TEXT_MUTED);
        return label;
    }

    private TextView makeSubLabel(String text, int topMarginDp, int bottomMarginDp) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setTextColor(TEXT_PRIMARY);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        lp.bottomMargin = dp(bottomMarginDp);
        label.setLayoutParams(lp);
        return label;
    }

    private TextView addSliderHeader(LinearLayout parent, String titleText, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topMarginDp);
        lp.bottomMargin = dp(4);
        row.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(TEXT_PRIMARY);
        row.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(this);
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        value.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        value.setTextColor(ACCENT_LIGHT);
        row.addView(value);

        parent.addView(row);
        return value;
    }

    private SeekBar createStyledSeekBar(int max) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT_BLUE));
        sb.setThumbTintList(ColorStateList.valueOf(0xFFF8FAFC));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF334155));
        sb.setPadding(dp(4), dp(4), dp(4), dp(4));
        return sb;
    }

    private TextView makeStatusPill() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(8), dp(6), dp(8), dp(6));
        tv.setSingleLine(true);
        return tv;
    }

    private TextView makeSegmentButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.0f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        tv.setSingleLine(true);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private void styleSegmentButton(TextView btn, boolean selected) {
        if (btn == null) {
            return;
        }
        btn.setTextColor(selected ? 0xFFFFFFFF : TEXT_MUTED);
        btn.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        btn.setBackground(makeRippleRounded(
                selected ? ACCENT_BLUE : BTN_SECONDARY,
                dp(10),
                selected ? ACCENT_LIGHT : CARD_BORDER,
                dp(1)
        ));
    }

    private TextView makeButton(String text, int bgColor, int textColor, int borderColor, float textSizeSp) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(textColor);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), dp(12), dp(10), dp(12));
        button.setSingleLine(true);
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(makeRippleRounded(bgColor, dp(12), borderColor, borderColor == 0 ? 0 : dp(1)));
        return button;
    }

    private RippleDrawable makeRippleRounded(int fillColor, float radiusPx, int strokeColor, int strokeWidthPx) {
        GradientDrawable content = makeRoundedRect(fillColor, radiusPx, strokeColor, strokeWidthPx);
        GradientDrawable mask = makeRoundedRect(0xFFFFFFFF, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
    }

    private GradientDrawable makeRoundedRect(int fillColor, float radiusPx, int strokeColor, int strokeWidthPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, strokeColor);
        }
        return gd;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private LinearLayout.LayoutParams cardParams(int bottomMarginDp) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(bottomMarginDp);
        return lp;
    }

    private LinearLayout.LayoutParams weightParams(int endMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
        );
        if (endMarginDp > 0) {
            lp.setMarginEnd(dp(endMarginDp));
        }
        return lp;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                getResources().getDisplayMetrics()
        ));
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
