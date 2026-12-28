package com.geminipad.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Minimal pure-Java dark control screen for granting overlay and notification
 * permissions, starting/stopping OverlayService, and launching Gemini.
 */
public class MainActivity extends Activity {

    private static final int REQ_POST_NOTIFICATIONS = 101;
    private static final String GEMINI_PACKAGE = "com.google.android.apps.bard";

    private static final int BG_DARK = 0xFF0F1117;
    private static final int CARD_BG = 0xFF1A1D26;
    private static final int CARD_BORDER = 0xFF2B3142;
    private static final int TEXT_PRIMARY = 0xFFF1F3F4;
    private static final int TEXT_MUTED = 0xFF9AA2B1;
    private static final int ACCENT_BLUE = 0xFF5A74FF;
    private static final int BTN_SECONDARY = 0xFF252A38;
    private static final int BTN_DANGER = 0xFF3A2328;
    private static final int BTN_DANGER_TEXT = 0xFFFF8E96;
    private static final int STATUS_OK = 0xFF34D399;
    private static final int STATUS_WARN = 0xFFFBBF24;
    private static final int STATUS_OFF = 0xFF8B93A7;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = this::refreshStatus;

    private TextView overlayStatusBadge;
    private TextView notifStatusBadge;
    private TextView serviceStatusBadge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        setContentView(buildContentView());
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
        container.setPadding(dp(20), dp(24), dp(20), dp(28));

        ViewCompat.setOnApplyWindowInsetsListener(container, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
            );
            v.setPadding(
                    dp(20) + bars.left,
                    dp(24) + bars.top,
                    dp(20) + bars.right,
                    dp(28) + bars.bottom
            );
            return insets;
        });

        // Header
        TextView title = new TextView(this);
        title.setText("GeminiPad");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(TEXT_PRIMARY);
        container.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Floating sketch bubble for quick math & physics notes");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams subLp = matchWrap();
        subLp.topMargin = dp(6);
        subLp.bottomMargin = dp(20);
        subtitle.setLayoutParams(subLp);
        container.addView(subtitle);

        // Status Card
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        statusCard.setBackground(makeRoundedRect(CARD_BG, dp(16), CARD_BORDER, dp(1)));
        LinearLayout.LayoutParams cardLp = matchWrap();
        cardLp.bottomMargin = dp(20);
        statusCard.setLayoutParams(cardLp);

        overlayStatusBadge = addStatusRow(statusCard, "Overlay permission", true);
        notifStatusBadge = addStatusRow(statusCard, "Notifications", true);
        serviceStatusBadge = addStatusRow(statusCard, "Overlay service", false);
        container.addView(statusCard);

        // Permissions section
        container.addView(makeSectionLabel("PERMISSIONS"));

        TextView overlayPermBtn = makeButton("Grant Overlay Permission", BTN_SECONDARY, TEXT_PRIMARY, CARD_BORDER);
        overlayPermBtn.setOnClickListener(v -> requestOverlayPermission());
        container.addView(overlayPermBtn, buttonParams(10));

        TextView notifPermBtn = makeButton("Allow Notifications", BTN_SECONDARY, TEXT_PRIMARY, CARD_BORDER);
        notifPermBtn.setOnClickListener(v -> requestNotificationPermission());
        container.addView(notifPermBtn, buttonParams(22));

        // Service Controls section
        container.addView(makeSectionLabel("OVERLAY SERVICE"));

        LinearLayout serviceRow = new LinearLayout(this);
        serviceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = matchWrap();
        rowLp.bottomMargin = dp(22);
        serviceRow.setLayoutParams(rowLp);

        TextView startBtn = makeButton("Start Overlay", ACCENT_BLUE, 0xFFFFFFFF, 0);
        startBtn.setOnClickListener(v -> startOverlayService());
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        startLp.setMarginEnd(dp(8));
        serviceRow.addView(startBtn, startLp);

        TextView stopBtn = makeButton("Stop Overlay", BTN_DANGER, BTN_DANGER_TEXT, 0xFF5A3139);
        stopBtn.setOnClickListener(v -> stopOverlayService());
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stopLp.setMarginStart(dp(8));
        serviceRow.addView(stopBtn, stopLp);

        container.addView(serviceRow);

        // Gemini launch section
        container.addView(makeSectionLabel("SHORTCUT"));

        TextView geminiBtn = makeButton("Launch Gemini", 0xFF283566, 0xFFDCE4FF, ACCENT_BLUE);
        geminiBtn.setOnClickListener(v -> launchGemini());
        container.addView(geminiBtn, buttonParams(20));

        // Usage tip
        TextView tip = new TextView(this);
        tip.setText("Tip: Drag the pen bubble anywhere on screen. Tap it to open the full-screen canvas with Pen, Arrow vectors, Line, Eraser, Dot-Grid, Undo/Redo, Copy, and → Gemini.");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tip.setTextColor(TEXT_MUTED);
        tip.setLineSpacing(dp(3), 1f);
        container.addView(tip, matchWrap());

        scrollView.addView(container);
        return scrollView;
    }

    private TextView addStatusRow(LinearLayout parent, String label, boolean addBottomDivider) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView titleView = new TextView(this);
        titleView.setText(label);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleView.setTextColor(TEXT_PRIMARY);
        row.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        row.addView(badge);

        parent.addView(row, matchWrap());

        if (addBottomDivider) {
            View divider = new View(this);
            divider.setBackgroundColor(CARD_BORDER);
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Math.max(1, dp(1))
            );
            parent.addView(divider, divLp);
        }
        return badge;
    }

    private void refreshStatus() {
        boolean hasOverlay = Settings.canDrawOverlays(this);
        setBadge(overlayStatusBadge, hasOverlay ? "Granted" : "Required", hasOverlay ? STATUS_OK : STATUS_WARN);

        boolean hasNotif = hasNotificationPermission();
        setBadge(notifStatusBadge, hasNotif ? "Granted" : "Optional", hasNotif ? STATUS_OK : STATUS_OFF);

        boolean running = OverlayService.isRunning();
        setBadge(serviceStatusBadge, running ? "Running" : "Stopped", running ? STATUS_OK : STATUS_OFF);
    }

    private void setBadge(TextView badge, String text, int color) {
        if (badge == null) {
            return;
        }
        badge.setText(text);
        badge.setTextColor(color);
        int bgTint = (color & 0x00FFFFFF) | 0x22000000;
        badge.setBackground(makeRoundedRect(bgTint, dp(999), 0, 0));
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
            Toast.makeText(this, "Notifications are already enabled on this Android version", Toast.LENGTH_SHORT).show();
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
            Toast.makeText(this, "Please grant overlay permission first", Toast.LENGTH_SHORT).show();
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
        Intent intent = new Intent(this, OverlayService.class);
        stopService(intent);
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

    private TextView makeSectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setLetterSpacing(0.08f);
        label.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(8);
        label.setLayoutParams(lp);
        return label;
    }

    private TextView makeButton(String text, int bgColor, int textColor, int borderColor) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(textColor);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(16), dp(14), dp(16), dp(14));
        button.setClickable(true);
        button.setFocusable(true);

        GradientDrawable content = makeRoundedRect(bgColor, dp(12), borderColor, borderColor == 0 ? 0 : dp(1));
        GradientDrawable mask = makeRoundedRect(0xFFFFFFFF, dp(12), 0, 0);
        RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
        button.setBackground(ripple);
        return button;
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

    private LinearLayout.LayoutParams buttonParams(int bottomMarginDp) {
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
}
