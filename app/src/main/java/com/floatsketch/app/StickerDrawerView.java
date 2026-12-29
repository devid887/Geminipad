package com.floatsketch.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * WhatsApp-style Sticker & Animated GIF bottom tray for FloatSketch v5.0.3:
 * - Horizontal pack bar: Recents (🕒), Favorites (★), built-in packs, custom packs, and + Pack Manager
 * - 4-column grid previewing static stickers and live animated GIFs
 * - Long-press any sticker to Favorite or Delete from custom pack
 */
public class StickerDrawerView extends LinearLayout {

    public interface Listener {
        void onStickerSelected(StickerStore.StickerItemMeta item);
        void onRequestAddMedia(String targetPackId);
        void onCloseRequested();
    }

    private static final String TAB_RECENTS = "__recents__";
    private static final String TAB_FAVORITES = "__favorites__";

    private final ThemePalette palette;
    private final Listener listener;
    private final LinearLayout packBarRow;
    private final LinearLayout customActionRow;
    private final LinearLayout gridContainer;
    private String activeTabId = StickerStore.PACK_STUDY;

    public StickerDrawerView(Context context, ThemePalette palette, Listener listener) {
        super(context);
        this.palette = palette;
        this.listener = listener;

        setOrientation(VERTICAL);
        setBackground(makeRounded(palette.card, dp(22), palette.border, dp(1)));
        setElevation(dp(18));
        setPadding(dp(10), dp(10), dp(10), dp(10));

        // Header row with title & close
        LinearLayout head = new LinearLayout(context);
        head.setOrientation(HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("Stickers & GIFs");
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        title.setTextColor(palette.textPrimary);
        head.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView close = makeChip("Close", false);
        close.setOnClickListener(v -> {
            if (listener != null) listener.onCloseRequested();
        });
        head.addView(close);
        addView(head, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Horizontal Pack Bar
        HorizontalScrollView packScroll = new HorizontalScrollView(context);
        packScroll.setHorizontalScrollBarEnabled(false);
        packBarRow = new LinearLayout(context);
        packBarRow.setOrientation(HORIZONTAL);
        packBarRow.setGravity(Gravity.CENTER_VERTICAL);
        packBarRow.setPadding(0, dp(8), 0, dp(8));
        packScroll.addView(packBarRow);
        addView(packScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Custom pack action row (+ Add Image / GIF)
        customActionRow = new LinearLayout(context);
        customActionRow.setOrientation(HORIZONTAL);
        customActionRow.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams cap = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        cap.bottomMargin = dp(6);
        addView(customActionRow, cap);

        // 4-column scrollable sticker grid
        ScrollView gridScroll = new ScrollView(context);
        gridScroll.setVerticalScrollBarEnabled(false);
        gridContainer = new LinearLayout(context);
        gridContainer.setOrientation(VERTICAL);
        gridScroll.addView(gridContainer);
        addView(gridScroll, new LayoutParams(LayoutParams.MATCH_PARENT, dp(210)));

        refresh();
    }

    public String getActiveCustomPackId() {
        if (!TAB_RECENTS.equals(activeTabId)
                && !TAB_FAVORITES.equals(activeTabId)
                && !activeTabId.startsWith("builtin_")) {
            return activeTabId;
        }
        return StickerStore.getOrCreateDefaultCustomPack(getContext()).id;
    }

    public void selectPack(String packId) {
        this.activeTabId = packId;
        refresh();
    }

    public void refresh() {
        Context ctx = getContext();
        List<StickerStore.StickerPack> packs = StickerStore.listPacks(ctx);

        packBarRow.removeAllViews();
        addPackTab(TAB_RECENTS, "🕒");
        addPackTab(TAB_FAVORITES, "★");
        for (StickerStore.StickerPack p : packs) {
            addPackTab(p.id, p.name);
        }

        TextView addPackBtn = makeChip("+ Pack", false);
        addPackBtn.setOnClickListener(v -> showCreatePackDialog());
        packBarRow.addView(addPackBtn);

        // Resolve items for active tab
        List<StickerStore.StickerItemMeta> items;
        StickerStore.StickerPack activeCustomPack = null;
        if (TAB_RECENTS.equals(activeTabId)) {
            items = StickerStore.listRecents(ctx);
        } else if (TAB_FAVORITES.equals(activeTabId)) {
            items = StickerStore.listFavorites(ctx);
        } else {
            StickerStore.StickerPack found = null;
            for (StickerStore.StickerPack p : packs) {
                if (p.id.equals(activeTabId)) {
                    found = p;
                    break;
                }
            }
            if (found == null && !packs.isEmpty()) {
                found = packs.get(0);
                activeTabId = found.id;
            }
            items = found != null ? found.items : java.util.Collections.emptyList();
            if (found != null && !found.builtIn) {
                activeCustomPack = found;
            }
        }

        customActionRow.removeAllViews();
        if (activeCustomPack != null) {
            final String targetId = activeCustomPack.id;
            TextView addMedia = makeChip("+ Add Image / GIF", true);
            addMedia.setOnClickListener(v -> {
                if (listener != null) listener.onRequestAddMedia(targetId);
            });
            customActionRow.addView(addMedia);
            customActionRow.setVisibility(View.VISIBLE);
        } else {
            customActionRow.setVisibility(View.GONE);
        }

        gridContainer.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText(TAB_RECENTS.equals(activeTabId) ? "No recent stickers yet."
                    : TAB_FAVORITES.equals(activeTabId) ? "Long-press any sticker to favorite it."
                    : "Tap + Add Image / GIF to populate this pack.");
            empty.setTextColor(palette.textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(28), dp(12), dp(28));
            gridContainer.addView(empty);
            return;
        }

        final String currentPackForDelete = activeCustomPack != null ? activeCustomPack.id : null;
        int cols = 4;
        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(HORIZONTAL);
            LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(8);
            for (int c = 0; c < cols; c++) {
                LayoutParams clp = new LayoutParams(0, dp(68), 1f);
                if (c < cols - 1) clp.setMarginEnd(dp(8));
                int idx = i + c;
                if (idx >= items.size()) {
                    row.addView(new View(ctx), clp);
                    continue;
                }
                final StickerStore.StickerItemMeta item = items.get(idx);
                FrameLayout cell = new FrameLayout(ctx);
                cell.setBackground(makeRounded(palette.elevated, dp(12), palette.border, dp(1)));
                cell.setPadding(dp(6), dp(6), dp(6), dp(6));

                ImageView iv = new ImageView(ctx);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                Drawable d = StickerStore.loadStickerDrawable(ctx, item.path, 160);
                if (d != null) {
                    iv.setImageDrawable(d);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                            && d instanceof AnimatedImageDrawable) {
                        ((AnimatedImageDrawable) d).start();
                    }
                }
                cell.addView(iv, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                if (item.isGif) {
                    TextView gifBadge = new TextView(ctx);
                    gifBadge.setText("GIF");
                    gifBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f);
                    gifBadge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    gifBadge.setTextColor(palette.activePillText);
                    gifBadge.setBackground(makeRounded(palette.activePillBg, dp(999), 0, 0));
                    gifBadge.setPadding(dp(4), dp(1), dp(4), dp(1));
                    cell.addView(gifBadge, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM | Gravity.END));
                }

                cell.setOnClickListener(v -> {
                    StickerStore.recordRecent(ctx, item.path);
                    if (listener != null) listener.onStickerSelected(item);
                });
                cell.setOnLongClickListener(v -> {
                    showStickerOptions(item, currentPackForDelete);
                    return true;
                });
                row.addView(cell, clp);
            }
            gridContainer.addView(row, rlp);
        }
    }

    private void addPackTab(String id, String label) {
        TextView tab = makeChip(label, id.equals(activeTabId));
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        tab.setOnClickListener(v -> {
            activeTabId = id;
            refresh();
        });
        packBarRow.addView(tab, lp);
    }

    private void showCreatePackDialog() {
        EditText input = new EditText(getContext());
        input.setHint("e.g. Physics, My GIFs");
        input.setSingleLine(true);
        FrameLayout wrap = new FrameLayout(getContext());
        wrap.setPadding(dp(18), dp(8), dp(18), 0);
        wrap.addView(input);

        new AlertDialog.Builder(getContext())
                .setTitle("New Sticker / GIF Pack")
                .setView(wrap)
                .setPositiveButton("Create", (d, w) -> {
                    String name = input.getText().toString().trim();
                    StickerStore.StickerPack created = StickerStore.createCustomPack(getContext(), name);
                    activeTabId = created.id;
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showStickerOptions(StickerStore.StickerItemMeta item, String customPackId) {
        boolean fav = StickerStore.isFavorite(getContext(), item.path);
        String favLabel = fav ? "Remove Favorite" : "Add to Favorites ★";
        String[] opts = customPackId != null
                ? new String[] { favLabel, "Delete from Pack" }
                : new String[] { favLabel };

        new AlertDialog.Builder(getContext())
                .setTitle(item.name)
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        boolean nowFav = StickerStore.toggleFavorite(getContext(), item.path);
                        Toast.makeText(getContext(),
                                nowFav ? "Added to Favorites" : "Removed from Favorites",
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    } else if (customPackId != null) {
                        StickerStore.deleteSticker(getContext(), customPackId, item.path);
                        Toast.makeText(getContext(), "Sticker deleted", Toast.LENGTH_SHORT).show();
                        refresh();
                    }
                })
                .show();
    }

    private TextView makeChip(String text, boolean active) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(active ? palette.activePillText : palette.textPrimary);
        tv.setBackground(makeRounded(
                active ? palette.activePillBg : palette.elevated,
                dp(999), palette.border, dp(1)));
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        return tv;
    }

    private GradientDrawable makeRounded(int fill, float r, int stroke, int sw) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(r);
        if (sw > 0) gd.setStroke(sw, stroke);
        return gd;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
