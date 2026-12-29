package com.floatsketch.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Shared optional BYOK AI bottom sheet for NoteStudioActivity and PdfAnnotatorActivity.
 * Strictly guarded by BubblePrefs.isOfflineMode() == false && AiSettingsStore.hasApiKey().
 */
public final class AiSheetHelper {

    public interface InsertCallback {
        void onInsertText(String text);
    }

    private AiSheetHelper() {
    }

    public static void show(Activity activity, ThemePalette palette,
                            String pageText, Bitmap optionalDiagram,
                            InsertCallback onInsert) {
        BubblePrefs prefs = new BubblePrefs(activity);
        if (prefs.isOfflineMode()) {
            Toast.makeText(activity, "Offline Mode is ON", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!new AiSettingsStore(activity).hasApiKey()) {
            Toast.makeText(activity, "Add your optional API key in Studio → AI", Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundColor(palette.card);
        sheet.setPadding(dp(activity, 18), dp(activity, 16), dp(activity, 18), dp(activity, 16));

        TextView title = new TextView(activity);
        title.setText("✦ Study Assistant (BYOK)");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTextColor(palette.textPrimary);
        sheet.addView(title);

        TextView sub = new TextView(activity);
        sub.setText("Uses your encrypted personal API key · by DEV STUDIO");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = dp(activity, 10);
        sheet.addView(sub, slp);

        EditText customInput = new EditText(activity);
        customInput.setHint("Ask anything about this page…");
        customInput.setTextColor(palette.textPrimary);
        customInput.setHintTextColor(palette.textSecondary);
        customInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        customInput.setBackground(roundRect(palette.elevated, dp(activity, 12), palette.border, dp(activity, 1)));
        customInput.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        sheet.addView(customInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView outputView = new TextView(activity);
        outputView.setText("Choose an action below.");
        outputView.setTextColor(palette.textPrimary);
        outputView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        outputView.setTypeface(Typeface.SERIF);
        outputView.setLineSpacing(dp(activity, 3), 1.15f);
        outputView.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));

        ScrollView outScroll = new ScrollView(activity);
        outScroll.setBackground(roundRect(palette.bg, dp(activity, 12), palette.border, dp(activity, 1)));
        outScroll.addView(outputView);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 180));
        olp.topMargin = dp(activity, 10);
        olp.bottomMargin = dp(activity, 10);
        sheet.addView(outScroll, olp);

        final String[] lastReply = new String[] { "" };
        LinearLayout actionRow = new LinearLayout(activity);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.END);

        TextView copyBtn = makeChip(activity, palette, "Copy", false);
        copyBtn.setOnClickListener(v -> {
            if (lastReply[0].isEmpty()) return;
            ClipboardManager cb = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) {
                cb.setPrimaryClip(ClipData.newPlainText("FloatSketch AI", lastReply[0]));
                Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show();
            }
        });
        actionRow.addView(copyBtn, marginEnd(activity, 8));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(sheet)
                .setNegativeButton("Close", null)
                .create();

        TextView insertBtn = makeChip(activity, palette, "Insert as Note Text", true);
        insertBtn.setOnClickListener(v -> {
            if (!lastReply[0].isEmpty() && onInsert != null) {
                onInsert.onInsertText(lastReply[0]);
                dialog.dismiss();
            }
        });
        actionRow.addView(insertBtn);

        String[] labels = new String[] {
                "Summarize Page", "Explain Diagram", "Clean Up Notes", "3-Question Quiz", "Ask Anything"
        };
        String[] prompts = new String[] {
                "Summarize this page concisely in clean bullet points.",
                "Explain the attached diagram or visual notes step by step clearly.",
                "Clean up, organize, and fix grammar/formatting in these study notes without losing meaning.",
                "Generate a 3-question quiz with concise answers based on this page.",
                ""
        };

        for (int i = 0; i < labels.length; i += 2) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(activity, 6);
            for (int c = 0; c < 2 && (i + c) < labels.length; c++) {
                final int idx = i + c;
                TextView btn = makeChip(activity, palette, labels[idx], idx == 4);
                btn.setGravity(Gravity.CENTER);
                btn.setOnClickListener(v -> {
                    String instr = prompts[idx];
                    if (idx == 4) {
                        instr = customInput.getText().toString().trim();
                        if (instr.isEmpty()) {
                            Toast.makeText(activity, "Type a question first", Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    outputView.setText("Thinking…");
                    Bitmap sendBmp = (idx == 1) ? optionalDiagram : null;
                    AiClient.runPrompt(activity, instr, pageText, sendBmp, new AiClient.Callback() {
                        @Override
                        public void onSuccess(String text) {
                            lastReply[0] = text;
                            outputView.setText(text);
                        }

                        @Override
                        public void onError(String message) {
                            outputView.setText("Error: " + message);
                        }
                    });
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c == 0 && (i + 1) < labels.length) blp.setMarginEnd(dp(activity, 6));
                row.addView(btn, blp);
            }
            sheet.addView(row, rlp);
        }

        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = dp(activity, 8);
        sheet.addView(actionRow, arLp);
        dialog.show();
    }

    private static TextView makeChip(Context ctx, ThemePalette palette, String text, boolean primary) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(primary ? palette.activePillText : palette.textPrimary);
        tv.setBackground(roundRect(primary ? palette.activePillBg : palette.elevated,
                dp(ctx, 999), palette.border, dp(ctx, 1)));
        tv.setPadding(dp(ctx, 11), dp(ctx, 8), dp(ctx, 11), dp(ctx, 8));
        tv.setClickable(true);
        return tv;
    }

    private static LinearLayout.LayoutParams marginEnd(Context ctx, int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(ctx, endDp));
        return lp;
    }

    private static GradientDrawable roundRect(int fill, float r, int stroke, int sw) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(r);
        if (sw > 0) gd.setStroke(sw, stroke);
        return gd;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
