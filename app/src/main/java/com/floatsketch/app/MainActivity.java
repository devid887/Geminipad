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
 * Premium OLED dark-glass studio dashboard for FloatSketch v3.0.
 */
public class MainActivity extends Activity {

    private static final int REQ_POST_NOTIFICATIONS = 302;
    private static final String GEMINI_PACKAGE = "com.google.android.apps.bard";

    private static final int BG_OLED = 0xFF080A0F;
    private static final int CARD_BG = 0xFF111520;
    private static final int CARD_BORDER = 0xFF1F2638;
    private static final int SEGMENT_TRACK = 0xFF0B0E17;
    private static final int TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int TEXT_MUTED = 0xFF8B95A8;
    private static final int ACCENT_BLUE = 0xFF2563EB;
    private static final int ACCENT_CYAN = 0xFF22D3EE;
    private static final int BTN_DANGER = 0xFFE11D48;
    private static final int STATUS_OK = 0xFF34D399;
    private static final int STATUS_WARN = 0xFFFBBF24;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = this::refreshStatus;

    private BubblePrefs prefs;

    // Preview views
    private BubbleView previewBubble;
    private TextView previewSpecPill;

    // Controls & status
    private TextView primaryToggleBtn;
    private TextView overlayChip;
    private View overlayChipDot;
    private TextView notifChip;
    private View notifChipDot;

    // Studio controls
    private final Map<BubblePrefs.Style, TextView> styleButtons = new EnumMap<>(BubblePrefs.Style.class);
    private final Map<BubblePrefs.CanvasMode, TextView> canvasModeButtons = new EnumMap<>(BubblePrefs.CanvasMode.class);
    private View[] colorSwatches;
    private TextView colorNamePill;
    private TextView sizeReadoutPill;
    private TextView alphaReadoutPill;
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
        scrollView.setBackgroundColor(BG_OLED);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(30));

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    dp(18) + bars.left,
                    dp(18) + bars.top,
                    dp(18) + bars.right,
                    dp(28) + bars.bottom
            );
            return insets;
        });

        // Header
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

        TextView verPill = new TextView(this);
        verPill.setText("3.0");
        verPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        verPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        verPill.setTextColor(ACCENT_CYAN);
        verPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        verPill.setBackground(makeRect(0x1F22D3EE, dp(999), 0x4D22D3EE, dp(1)));
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        vp.setMarginStart(dp(10));
        header.addView(verPill, vp);
        root.addView(header, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("Live screen annotation & floating sketch studio");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        subtitle.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(18);
        root.addView(subtitle, subLp);

        // Hero Studio Preview Card
        root.addView(buildPreviewCard(), cardLp(14));

        // Bubble Appearance Card
        root.addView(buildAppearanceCard(), cardLp(14));

        // Canvas Defaults Card
        root.addView(buildCanvasDefaultsCard(), cardLp(14));

        // Permissions Card
        root.addView(buildPermissionsCard(), cardLp(18));

        // Primary Action Pill (Start / Stop FloatSketch)
        primaryToggleBtn = new TextView(this);
        primaryToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        primaryToggleBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        primaryToggleBtn.setTextColor(0xFFFFFFFF);
        primaryToggleBtn.setGravity(Gravity.CENTER);
        primaryToggleBtn.setPadding(dp(20), dp(15), dp(20), dp(15));
        primaryToggleBtn.setClickable(true);
        primaryToggleBtn.setFocusable(true);
        primaryToggleBtn.setOnClickListener(v -> toggleOverlayService());
        LinearLayout.LayoutParams primLp = matchWrap();
        primLp.bottomMargin = dp(10);
        root.addView(primaryToggleBtn, primLp);

        // Secondary Open Gemini Pill
        TextView geminiBtn = new TextView(this);
        geminiBtn.setText("Open Gemini");
        geminiBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        geminiBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        geminiBtn.setTextColor(0xFFE2E8F0);
        geminiBtn.setGravity(Gravity.CENTER);
        geminiBtn.setPadding(dp(18), dp(13), dp(18), dp(13));
        geminiBtn.setBackground(makeRipple(CARD_BG, dp(999), CARD_BORDER, dp(1)));
        geminiBtn.setClickable(true);
        geminiBtn.setFocusable(true);
        geminiBtn.setOnClickListener(v -> launchGemini());
        root.addView(geminiBtn, matchWrap());

        scrollView.addView(root);
        return scrollView;
    }

    private View buildPreviewCard() {
        LinearLayout card = makeGlassCard();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView header = makeMicroHeader("STUDIO PREVIEW");
        header.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(header);

        previewSpecPill = new TextView(this);
        previewSpecPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        previewSpecPill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        previewSpecPill.setTextColor(ACCENT_CYAN);
        previewSpecPill.setPadding(dp(9), dp(3), dp(9), dp(3));
        previewSpecPill.setBackground(makeRect(0x1F06B6D4, dp(999), 0x3322D3EE, dp(1)));
        top.addView(previewSpecPill);
        card.addView(top, matchWrap());

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(makeRect(0xFF0A0D16, dp(16), CARD_BORDER, dp(1)));
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(130)
        );
        stageLp.topMargin = dp(12);
        stage.setLayoutParams(stageLp);

        DotGridBackdropView backdrop = new DotGridBackdropView(this);
        stage.addView(backdrop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        previewBubble = new BubbleView(this);
        previewBubble.setPreviewMode(true);
        previewBubble.setDockedRight(true);
        previewBubble.setOnClickListener(v -> pulsePreviewDim());
        stage.addView(previewBubble, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        ));

        TextView tapNote = new TextView(this);
        tapNote.setText("Tap to test idle dim");
        tapNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tapNote.setTextColor(0xFF64748B);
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
        LinearLayout card = makeGlassCard();
        card.addView(makeMicroHeader("BUBBLE APPEARANCE"));

        // Segmented style pills
        LinearLayout styleTrack = makeSegmentTrack(12);
        BubblePrefs.Style[] styles = BubblePrefs.Style.values();
        for (BubblePrefs.Style style : styles) {
            TextView pill = makeSegmentPill(style.label);
            pill.setOnClickListener(v -> {
                prefs.setStyle(style);
                onPrefsChanged();
            });
            styleButtons.put(style, pill);
            styleTrack.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(styleTrack, matchWrap());

        // Color header + swatches
        LinearLayout colorHeader = new LinearLayout(this);
        colorHeader.setOrientation(LinearLayout.HORIZONTAL);
        colorHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chLp = matchWrap();
        chLp.topMargin = dp(16);
        chLp.bottomMargin = dp(10);
        colorHeader.setLayoutParams(chLp);

        TextView colorLabel = makeRowTitle("Preset Color");
        colorHeader.addView(colorLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        colorNamePill = makeValuePill();
        colorHeader.addView(colorNamePill);
        card.addView(colorHeader);

        LinearLayout swatchRow = new LinearLayout(this);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchRow.setGravity(Gravity.CENTER_VERTICAL);
        colorSwatches = new View[BubblePrefs.COLOR_HEX_PRESETS.length];
        for (int i = 0; i < BubblePrefs.COLOR_HEX_PRESETS.length; i++) {
            final String hex = BubblePrefs.COLOR_HEX_PRESETS[i];
            View sw = new View(this);
            int size = dp(36);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(size, size);
            if (i < BubblePrefs.COLOR_HEX_PRESETS.length - 1) {
                slp.setMarginEnd(dp(11));
            }
            sw.setLayoutParams(slp);
            sw.setContentDescription(BubblePrefs.COLOR_NAMES[i]);
            sw.setOnClickListener(v -> {
                prefs.setColorHex(hex);
                onPrefsChanged();
            });
            colorSwatches[i] = sw;
            swatchRow.addView(sw);
        }
        card.addView(swatchRow, matchWrap());

        // Size slider
        sizeReadoutPill = addSliderHeader(card, "Size", 18);
        SeekBar sizeSeek = makeThinSeekBar(BubblePrefs.MAX_SIZE_DP - BubblePrefs.MIN_SIZE_DP);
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

        // Opacity slider
        alphaReadoutPill = addSliderHeader(card, "Opacity", 14);
        SeekBar alphaSeek = makeThinSeekBar(BubblePrefs.MAX_ALPHA - BubblePrefs.MIN_ALPHA);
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

        // Auto-dim switch
        LinearLayout dimRow = new LinearLayout(this);
        dimRow.setOrientation(LinearLayout.HORIZONTAL);
        dimRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams drLp = matchWrap();
        drLp.topMargin = dp(16);
        dimRow.setLayoutParams(drLp);

        LinearLayout dimText = new LinearLayout(this);
        dimText.setOrientation(LinearLayout.VERTICAL);
        dimText.addView(makeRowTitle("Auto-Dim when idle"));
        TextView dimSub = new TextView(this);
        dimSub.setText("Fades to 40% after 3s so text stays readable");
        dimSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        dimSub.setTextColor(TEXT_MUTED);
        dimText.addView(dimSub);
        dimRow.addView(dimText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        autoDimSwitch = new Switch(this);
        autoDimSwitch.setChecked(prefs.isAutoDim());
        autoDimSwitch.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{0xFFFFFFFF, 0xFF94A3B8}
        ));
        autoDimSwitch.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT_BLUE, 0xFF252D40}
        ));
        autoDimSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            prefs.setAutoDim(checked);
            onPrefsChanged();
        });
        dimRow.addView(autoDimSwitch);
        card.addView(dimRow);

        return card;
    }

    private View buildCanvasDefaultsCard() {
        LinearLayout card = makeGlassCard();
        card.addView(makeMicroHeader("CANVAS DEFAULTS"));

        LinearLayout track = makeSegmentTrack(12);
        BubblePrefs.CanvasMode[] modes = BubblePrefs.CanvasMode.values();
        for (BubblePrefs.CanvasMode mode : modes) {
            TextView pill = makeSegmentPill(mode.label);
            pill.setOnClickListener(v -> {
                prefs.setDefaultCanvasMode(mode);
                onPrefsChanged();
            });
            canvasModeButtons.put(mode, pill);
            track.addView(pill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(track, matchWrap());

        TextView note = new TextView(this);
        note.setText("Live mode captures the real screen behind your annotations on Copy or Share.");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        note.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams nl = matchWrap();
        nl.topMargin = dp(10);
        card.addView(note, nl);
        return card;
    }

    private View buildPermissionsCard() {
        LinearLayout card = makeGlassCard();
        card.addView(makeMicroHeader("PERMISSIONS"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rl = matchWrap();
        rl.topMargin = dp(12);
        row.setLayoutParams(rl);

        LinearLayout overlayHolder = makePermissionChipHolder(v -> requestOverlayPermission());
        overlayChipDot = overlayHolder.getChildAt(0);
        overlayChip = (TextView) overlayHolder.getChildAt(1);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        olp.setMarginEnd(dp(8));
        row.addView(overlayHolder, olp);

        LinearLayout notifHolder = makePermissionChipHolder(v -> requestNotificationPermission());
        notifChipDot = notifHolder.getChildAt(0);
        notifChip = (TextView) notifHolder.getChildAt(1);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(notifHolder, nlp);

        card.addView(row);
        return card;
    }

    private LinearLayout makePermissionChipHolder(View.OnClickListener clickListener) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(11), dp(12), dp(11));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(clickListener);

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

        BubblePrefs.CanvasMode activeMode = prefs.getDefaultCanvasMode();
        for (Map.Entry<BubblePrefs.CanvasMode, TextView> e : canvasModeButtons.entrySet()) {
            styleSegmentPill(e.getValue(), e.getKey() == activeMode);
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
                gd.setStroke(selected ? dp(3) : dp(1), selected ? ACCENT_CYAN : 0x44FFFFFF);
                colorSwatches[i].setBackground(gd);
                colorSwatches[i].setScaleX(selected ? 1.14f : 1f);
                colorSwatches[i].setScaleY(selected ? 1.14f : 1f);
            }
        }
        if (colorNamePill != null) {
            colorNamePill.setText(prefs.getColorDisplayName());
        }
        if (sizeReadoutPill != null) {
            sizeReadoutPill.setText(prefs.getSizeDp() + " dp");
        }
        if (alphaReadoutPill != null) {
            alphaReadoutPill.setText(prefs.getAlphaPercent() + "%");
        }
        if (autoDimSwitch != null && autoDimSwitch.isChecked() != prefs.isAutoDim()) {
            autoDimSwitch.setChecked(prefs.isAutoDim());
        }
    }

    private void refreshStatus() {
        boolean hasOverlay = Settings.canDrawOverlays(this);
        stylePermissionChip(
                (LinearLayout) overlayChip.getParent(),
                overlayChipDot,
                overlayChip,
                hasOverlay ? "Overlay Ready" : "Grant Overlay",
                hasOverlay
        );

        boolean hasNotif = hasNotificationPermission();
        stylePermissionChip(
                (LinearLayout) notifChip.getParent(),
                notifChipDot,
                notifChip,
                hasNotif ? "Alerts Ready" : "Allow Alerts",
                hasNotif
        );

        boolean active = OverlayService.isRunning();
        if (primaryToggleBtn != null) {
            primaryToggleBtn.setText(active ? "Stop FloatSketch" : "Start FloatSketch");
            primaryToggleBtn.setBackground(makeRipple(
                    active ? BTN_DANGER : ACCENT_BLUE,
                    dp(999),
                    active ? 0x66FDA4AF : 0x6660A5FA,
                    dp(1)
            ));
        }
    }

    private void stylePermissionChip(LinearLayout chip, View dot, TextView text,
                                     String label, boolean granted) {
        int color = granted ? STATUS_OK : STATUS_WARN;
        int bg = (color & 0x00FFFFFF) | 0x1A000000;
        int border = (color & 0x00FFFFFF) | 0x44000000;
        chip.setBackground(makeRipple(bg, dp(999), border, dp(1)));

        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(color);
        dot.setBackground(dotBg);

        text.setText(label);
        text.setTextColor(color);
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

    private void launchGemini() {
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(GEMINI_PACKAGE);
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launchIntent);
        } else {
            Toast.makeText(this, "Gemini app is not installed", Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout makeGlassCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(16));
        card.setBackground(makeRect(CARD_BG, dp(20), CARD_BORDER, dp(1)));
        return card;
    }

    private TextView makeMicroHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setLetterSpacing(0.12f);
        tv.setTextColor(TEXT_MUTED);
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

    private TextView makeValuePill() {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(ACCENT_CYAN);
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        tv.setBackground(makeRect(0x1F06B6D4, dp(999), 0x3322D3EE, dp(1)));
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
        TextView pill = makeValuePill();
        row.addView(pill);
        parent.addView(row);
        return pill;
    }

    private SeekBar makeThinSeekBar(int max) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT_BLUE));
        sb.setThumbTintList(ColorStateList.valueOf(0xFFF8FAFC));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF252D40));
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
        pill.setTextColor(active ? 0xFFFFFFFF : TEXT_MUTED);
        pill.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        pill.setBackground(active ? makeRect(ACCENT_BLUE, dp(999), 0x55FFFFFF, dp(1)) : null);
    }

    private RippleDrawable makeRipple(int fill, float radiusPx, int stroke, int strokeW) {
        GradientDrawable content = makeRect(fill, radiusPx, stroke, strokeW);
        GradientDrawable mask = makeRect(0xFFFFFFFF, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x2EFFFFFF), content, mask);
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

    /**
     * Subtle dot-grid backdrop rendered inside the Studio Preview hero card.
     */
    private static final class DotGridBackdropView extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float spacingPx;
        private final float radiusPx;

        DotGridBackdropView(Context context) {
            super(context);
            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(0xFF253048);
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
