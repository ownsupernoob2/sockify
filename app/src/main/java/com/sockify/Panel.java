package com.sockify;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.ImageView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** The sheet that slides up over the player, holding the app menu or the ad statistics. */
final class Panel {
    /** java.util.function needs Android 7, and we still run on 6. */
    interface Flipped {
        void to(boolean on);
    }

    private static final int GREEN = 0xFF1ED760;
    private static final int GREY = 0xFFB3B3B3;
    private static final int SHEET = 0xFF1F1F1F;
    private static final int CARD = 0xFF2A2A2A;
    // By outcome: skipped, muted, heard. Told apart with any colour vision, and always labelled.
    private static final int[] COLOURS = {0xFF199E70, 0xFFC98500, 0xFF9085E9};
    private static final String[] NAMES = {"Skipped", "Muted", "Heard"};

    private final Activity activity;
    private final Dialog dialog;
    private final LinearLayout page;
    private final ScrollView scroll;

    Panel(Activity activity) {
        this.activity = activity;
        page = column();
        page.setPadding(dp(16), dp(12), dp(16), dp(20));

        scroll = new ScrollView(activity);
        GradientDrawable back = new GradientDrawable();
        back.setColor(SHEET);
        float r = dp(20);
        back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        scroll.setBackground(back);
        scroll.setClipToOutline(true);
        scroll.addView(page);

        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    void dismiss() {
        dialog.dismiss();
    }

    boolean isShowing() {
        return dialog.isShowing();
    }

    /** The link at the top of a page that goes back to the menu. */
    void back(String label, Runnable run) {
        TextView link = label("\u2039  " + label, 15, GREY);
        link.setPadding(dp(4), dp(8), dp(16), dp(8));
        link.setOnClickListener(v -> run.run());
        page.addView(link, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** A few quiet words, for when there is nothing to list. */
    void note(String text) {
        add(label(text, 14, GREY), 16, 4);
    }

    /** Empties the sheet for another page, and shows it. */
    void begin() {
        page.removeAllViews();
        scroll.scrollTo(0, 0);
        View handle = new View(activity);
        handle.setBackground(rounded(0xFF5A5A5A, 2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(36), dp(4));
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.bottomMargin = dp(12);
        page.addView(handle, params);
        dialog.show();
    }

    void title(String title, String under) {
        TextView name = label(title, 22, Color.WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        add(name, 0, 4);
        add(label(under, 13, GREY), 2, 4);
    }

    void section(String name) {
        TextView view = label(name, 13, GREY);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        add(view, 20, 4);
    }

    /** A row that does something when tapped. */
    void action(String name, String about, Runnable run) {
        LinearLayout row = row(name, about);
        tappable(row, CARD, run);
        add(row, 6, 0);
    }

    /** A row of a list that can be searched: its words, a small cover (loaded when it can) and what it does. */
    static final class Entry {
        final String name;
        final String about;
        final Supplier<Bitmap> cover;
        final Runnable run;

        Entry(String name, String about, Supplier<Bitmap> cover, Runnable run) {
            this.name = name;
            this.about = about;
            this.cover = cover;
            this.run = run;
        }
    }

    private static final ExecutorService COVERS = Executors.newFixedThreadPool(2);

    /** A search box over a list of rows with covers; typing narrows it, with no redraw of the sheet. */
    void list(String hint, List<Entry> entries, int most) {
        EditText box = new EditText(activity);
        box.setHint(hint);
        box.setHintTextColor(GREY);
        box.setTextColor(Color.WHITE);
        box.setTextSize(15);
        box.setSingleLine(true);
        box.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        box.setBackground(rounded(0xFF2A2A2A, 10));
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout results = column();
        box.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                fill(results, entries, s.toString(), most);
            }
        });
        add(box, 8, 0);
        add(results, 6, 0);
        fill(results, entries, "", most);
    }

    private void fill(LinearLayout results, List<Entry> entries, String query, int most) {
        results.removeAllViews();
        String wanted = query.toLowerCase(java.util.Locale.ROOT).trim();
        int shown = 0;
        for (Entry one : entries) {
            if (!wanted.isEmpty()
                    && !one.name.toLowerCase(java.util.Locale.ROOT).contains(wanted)
                    && !(one.about != null && one.about.toLowerCase(java.util.Locale.ROOT).contains(wanted))) {
                continue;
            }
            if (shown++ >= most) break;
            LinearLayout row = row(one.name, one.about);
            ImageView cover = new ImageView(activity);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(rounded(0xFF333333, 6));
            cover.setClipToOutline(true);
            cover.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(6));
                }
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(48), dp(48));
            size.rightMargin = dp(12);
            row.addView(cover, 0, size);
            if (one.cover != null) {
                COVERS.execute(() -> {
                    if (!cover.isAttachedToWindow()) return; // Typed past it already.
                    Bitmap picture = one.cover.get();
                    if (picture != null) cover.post(() -> cover.setImageBitmap(picture));
                });
            }
            tappable(row, CARD, one.run);
            LinearLayout.LayoutParams params = full();
            params.topMargin = dp(6);
            results.addView(row, params);
        }
        if (shown == 0 && !wanted.isEmpty()) {
            TextView none = label("Nothing matches \u201c" + query.trim() + "\u201d", 14, GREY);
            none.setPadding(dp(4), dp(16), dp(4), dp(16));
            results.addView(none);
        }
    }

    /** A row with a switch; tapping anywhere on it flips it. */
    void toggle(String name, String about, boolean on, Flipped changed) {
        LinearLayout row = row(name, about);
        Switch flip = new Switch(activity);
        flip.setChecked(on);
        int[][] states = {{android.R.attr.state_checked}, {}};
        flip.setThumbTintList(new ColorStateList(states, new int[]{GREEN, 0xFFEEEEEE}));
        flip.setTrackTintList(new ColorStateList(states, new int[]{GREEN, 0xFF777777}));
        flip.setOnCheckedChangeListener((view, value) -> changed.to(value));
        row.addView(flip);
        tappable(row, CARD, flip::toggle);
        add(row, 6, 0);
    }

    /** The card on the menu that leads to the statistics. */
    void summary(AdStats stats, Runnable open) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        int skipped = stats.counts[AdStats.SKIPPED];
        TextView number = label(String.valueOf(skipped), 40, GREEN);
        number.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(number);
        card.addView(label(skipped == 1 ? "ad break skipped" : "ad breaks skipped", 15, Color.WHITE));
        TextView more = label("See how well it's working ›", 13, GREY);
        more.setPadding(0, dp(8), 0, 0);
        card.addView(more);
        tappable(card, CARD, open);
        add(card, 14, 0);
    }

    void statistics(AdStats stats, Runnable back) {
        TextView link = label("‹  Menu", 15, GREY);
        link.setPadding(dp(4), dp(8), dp(16), dp(8));
        link.setOnClickListener(v -> back.run());
        page.addView(link, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        int total = stats.total();
        if (total == 0) {
            title("Ad stats", "No ads yet. Sockify counts them as you listen.");
            return;
        }
        title("Ad stats", "Since " + DateUtils.formatDateTime(activity, stats.since,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH));

        LinearLayout hero = column();
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setBackground(rounded(CARD, 14));
        TextView share = label(Math.round(100f * stats.counts[AdStats.SKIPPED] / total) + "%",
                48, Color.WHITE);
        share.setTypeface(Typeface.DEFAULT_BOLD);
        hero.addView(share);
        hero.addView(label("of ad breaks skipped", 15, GREY));

        // One bar split by outcome, with the card showing through between the parts.
        LinearLayout bar = new LinearLayout(activity);
        for (int i = 0; i < 3; i++) {
            if (stats.counts[i] == 0) continue;
            View part = new View(activity);
            part.setBackground(rounded(COLOURS[i], 4));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(12),
                    stats.counts[i]);
            if (bar.getChildCount() > 0) params.leftMargin = dp(2);
            bar.addView(part, params);
        }
        LinearLayout.LayoutParams below = full();
        below.topMargin = dp(14);
        hero.addView(bar, below);

        for (int i = 0; i < 3; i++) {
            LinearLayout key = new LinearLayout(activity);
            key.setGravity(Gravity.CENTER_VERTICAL);
            key.setPadding(0, dp(10), 0, 0);
            key.addView(dot(COLOURS[i]));
            key.addView(label(NAMES[i], 15, Color.WHITE),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            key.addView(label(String.valueOf(stats.counts[i]), 15, Color.WHITE));
            hero.addView(key, full());
        }
        add(hero, 14, 0);

        LinearLayout tiles = new LinearLayout(activity);
        tiles.addView(tile(String.valueOf(total), total == 1 ? "ad break" : "ad breaks"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        second.leftMargin = dp(6);
        tiles.addView(tile(Math.round((float) stats.totalSeconds / total) + " s",
                "average length"), second);
        add(tiles, 6, 0);

        section("Latest");
        for (AdStats.Break ad : stats.recent) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(4), dp(10));
            row.addView(label(DateUtils.formatDateTime(activity, ad.at, DateUtils.FORMAT_SHOW_TIME
                            | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH), 14, GREY),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(dot(COLOURS[ad.outcome]));
            row.addView(label(NAMES[ad.outcome] + " · " + ad.seconds + " s", 14, Color.WHITE));
            add(row, 0, 0);
        }
        add(label("Skipped means the break was over within " + AdStats.QUICK_SECONDS
                + " seconds. Some breaks hold more than one ad. These numbers stay on this phone.",
                12, GREY), 16, 4);
    }

    private LinearLayout tile(String value, String about) {
        LinearLayout tile = column();
        tile.setPadding(dp(16), dp(14), dp(16), dp(14));
        tile.setBackground(rounded(CARD, 14));
        TextView number = label(value, 26, Color.WHITE);
        number.setTypeface(Typeface.DEFAULT_BOLD);
        tile.addView(number);
        tile.addView(label(about, 13, GREY));
        return tile;
    }

    private View dot(int colour) {
        View dot = new View(activity);
        dot.setBackground(rounded(colour, 5));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(10), dp(10));
        params.rightMargin = dp(8);
        dot.setLayoutParams(params);
        return dot;
    }

    private LinearLayout row(String name, String about) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(16), dp(10), dp(12), dp(10));
        LinearLayout words = column();
        words.addView(label(name, 16, Color.WHITE));
        if (about != null) words.addView(label(about, 13, GREY));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.rightMargin = dp(8);
        row.addView(words, params);
        return row;
    }

    private void tappable(View view, int colour, Runnable run) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                rounded(colour, 14), null));
        view.setFocusable(true);
        view.setOnClickListener(v -> run.run());
    }

    private void add(View view, int above, int inset) {
        LinearLayout.LayoutParams params = full();
        params.topMargin = dp(above);
        params.leftMargin = params.rightMargin = dp(inset);
        page.addView(view, params);
    }

    private LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView label(String value, int size, int colour) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(colour);
        return view;
    }

    private GradientDrawable rounded(int colour, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }
}
