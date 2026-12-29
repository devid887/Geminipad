package com.floatsketch.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Built-in on-device crash reporter for FloatSketch v5.0.2.
 * Captures the top stack trace (max 2,500 chars) into private SharedPreferences
 * before chaining to the default uncaught exception handler, and surfaces a
 * Parchment-styled dialog on the next launch with Copy Error Log & Dismiss.
 */
public final class CrashGuard {

    private static final String PREFS_NAME = "floatsketch_crash_guard";
    private static final String KEY_LAST_TRACE = "last_crash_trace";
    private static final int MAX_TRACE_CHARS = 2500;

    private static volatile boolean installed = false;

    private CrashGuard() {
    }

    public static synchronized void install(Context context) {
        if (installed || context == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler defaultHandler =
                Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                String trace = Log.getStackTraceString(throwable);
                if (trace == null || trace.trim().isEmpty()) {
                    trace = String.valueOf(throwable);
                }
                if (trace.length() > MAX_TRACE_CHARS) {
                    trace = trace.substring(0, MAX_TRACE_CHARS) + "\n…(truncated)";
                }
                String header = "Thread: " + (thread != null ? thread.getName() : "unknown")
                        + "\n";
                String full = header + trace;
                if (full.length() > MAX_TRACE_CHARS) {
                    full = full.substring(0, MAX_TRACE_CHARS);
                }
                SharedPreferences sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                sp.edit().putString(KEY_LAST_TRACE, full).commit();
            } catch (Throwable ignored) {
            }
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
        installed = true;
    }

    public static String getSavedTrace(Context context) {
        if (context == null) return null;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String trace = sp.getString(KEY_LAST_TRACE, null);
        return (trace != null && !trace.trim().isEmpty()) ? trace : null;
    }

    public static void clearSavedTrace(Context context) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_TRACE)
                .apply();
    }

    public static void showPendingCrashDialogIfAny(Activity activity, ThemePalette palette) {
        if (activity == null || activity.isFinishing()) return;
        final String trace = getSavedTrace(activity);
        if (trace == null) return;

        int pad = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 18, activity.getResources().getDisplayMetrics()));
        int padSmall = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 12, activity.getResources().getDisplayMetrics()));
        float radius = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 14, activity.getResources().getDisplayMetrics());

        ScrollView scroll = new ScrollView(activity);
        scroll.setPadding(pad, padSmall, pad, padSmall);

        TextView msg = new TextView(activity);
        msg.setText(extractSummary(trace) + "\n\n" + trace);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        msg.setTypeface(Typeface.MONOSPACE);
        msg.setTextColor(palette != null ? palette.textPrimary : ThemePalette.ESPRESSO);
        msg.setTextIsSelectable(true);
        msg.setPadding(padSmall, padSmall, padSmall, padSmall);

        GradientDrawable box = new GradientDrawable();
        box.setShape(GradientDrawable.RECTANGLE);
        box.setCornerRadius(radius);
        box.setColor(palette != null ? palette.elevated : 0xFFF3E2D0);
        box.setStroke(2, palette != null ? palette.border : 0x4D765A40);
        msg.setBackground(box);

        scroll.addView(msg);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Previous Crash Report")
                .setView(scroll)
                .setPositiveButton("Copy Error Log", (d, w) -> {
                    ClipboardManager cb = (ClipboardManager)
                            activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cb != null) {
                        cb.setPrimaryClip(ClipData.newPlainText("FloatSketch Crash Log", trace));
                        Toast.makeText(activity, "Error log copied", Toast.LENGTH_SHORT).show();
                    }
                    clearSavedTrace(activity);
                })
                .setNegativeButton("Dismiss", (d, w) -> clearSavedTrace(activity))
                .create();

        dialog.setOnCancelListener(d -> clearSavedTrace(activity));
        try {
            dialog.show();
            if (dialog.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_DIP, 20, activity.getResources().getDisplayMetrics()));
                bg.setColor(palette != null ? palette.bg : ThemePalette.CREAM);
                bg.setStroke(2, palette != null ? palette.border : 0x4D765A40);
                dialog.getWindow().setBackgroundDrawable(bg);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String extractSummary(String trace) {
        String[] lines = trace.split("\n");
        if (lines.length >= 2) {
            return lines[1].trim();
        }
        return lines.length > 0 ? lines[0].trim() : "Unexpected error";
    }
}
