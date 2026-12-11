package com.sockify;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** The sheet shown over the player when it hands over to the Spotify app, and on return. */
final class HandoffScreen {
    interface Choices {
        void openSpotify();

        void stay();

        void skipStepsFromNowOn();

        void noticeRead();

        /** Leaves the notice for one of Spotify's own account pages. */
        void account(String url);
    }

    private static final int GREEN = 0xFF1ED760;
    private static final int GREY = 0xFFB3B3B3;

    private final Activity activity;
    private final Choices choices;
    private final FrameLayout shade;
    private final LinearLayout sheet;
    private boolean asking;

    HandoffScreen(Activity activity, ViewGroup root, Choices choices) {
        this.activity = activity;
        this.choices = choices;

        sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(24), dp(24), dp(24), dp(16));
        GradientDrawable back = new GradientDrawable();
        back.setColor(0xFF1F1F1F);
        float r = dp(16);
        back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(back);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(sheet);

        shade = new FrameLayout(activity);
        shade.setBackgroundColor(0xB3000000);
        // Keeps taps from reaching the player underneath.
        shade.setClickable(true);
        shade.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        shade.setVisibility(View.GONE);
        root.addView(shade);
    }

    boolean shown() {
        return shade.getVisibility() == View.VISIBLE;
    }

    /** True while the question for someone coming back is up. */
    boolean asking() {
        return shown() && asking;
    }

    void hide() {
        shade.setVisibility(View.GONE);
    }

    /** Shown until the user has acknowledged it once. */
    void notice() {
        start("Before you start", "Sockify has a lot of bugs. We recommend using the Spotify app "
                + "to pick your music, with Sockify as the audio source, or using Sockify on "
                + "its own when Spotify isn't working.");
        main("Got it", choices::noticeRead);
        quiet("New here? Sign up for Spotify", () -> choices.account(
                "https://www.spotify.com/signup?forward_url=https%3A%2F%2Fopen.spotify.com%2F"));
        quiet("Log in", () -> choices.account(
                "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"));
    }

    void preparing() {
        start("Getting Sockify ready", "Starting your music, then on to Spotify.");
        ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(GREEN));
        sheet.addView(spinner, spaced(dp(40), dp(40), 16));
        quiet("Use Sockify instead", choices::stay);
    }

    void steps(String song, String artist) {
        start("Check the audio source", "In Spotify, tap the device icon on the song bar. "
                + "Under Connect, Sockify should be the one selected, like this:");
        sheet.addView(example(song, artist), spaced(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 16));
        text("If This phone is selected, tap Sockify in that list.", 14, GREY, 12);
        CheckBox skip = new CheckBox(activity);
        skip.setText("Don't show this again");
        skip.setTextColor(GREY);
        skip.setButtonTintList(ColorStateList.valueOf(GREEN));
        sheet.addView(skip, spaced(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 8));
        main("Open Spotify", () -> {
            if (skip.isChecked()) choices.skipStepsFromNowOn();
            choices.openSpotify();
        });
        quiet("Use Sockify", choices::stay);
    }

    void ask() {
        start("Back to Spotify?", "Open the Spotify app again, or carry on here in Sockify.");
        asking = true;
        main("Open Spotify", choices::openSpotify);
        quiet("Use Sockify", choices::stay);
    }

    private void start(String title, String body) {
        asking = false;
        sheet.removeAllViews();
        text(title, 22, Color.WHITE, 0).setTypeface(Typeface.DEFAULT_BOLD);
        text(body, 15, GREY, 8);
        shade.setVisibility(View.VISIBLE);
        shade.bringToFront();
    }

    /** A picture of the card Spotify shows in its Connect list when we are the source. */
    private View example(String song, String artist) {
        LinearLayout card = new LinearLayout(activity);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(rounded(0xFF2A2A2A, 12));

        LinearLayout words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = label("Sockify", 22, Color.WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        words.addView(name);
        TextView playing = label(song.isEmpty() || artist.isEmpty()
                ? "Your song – Artist" : song + " – " + artist, 14, GREEN);
        playing.setSingleLine(true);
        playing.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(playing);
        card.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageView icon = new ImageView(activity);
        icon.setImageResource(R.drawable.ic_computer);
        card.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        return card;
    }

    private void main(String label, Runnable run) {
        TextView button = button(label, Color.BLACK, run);
        button.setBackground(rounded(GREEN, 24));
        sheet.addView(button, spaced(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 16));
    }

    private void quiet(String label, Runnable run) {
        sheet.addView(button(label, Color.WHITE, run),
                spaced(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 8));
    }

    private TextView button(String label, int color, Runnable run) {
        TextView view = label(label, 16, color);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnClickListener(v -> run.run());
        return view;
    }

    private TextView text(String value, int size, int color, int above) {
        TextView view = label(value, size, color);
        sheet.addView(view, spaced(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, above));
        return view;
    }

    private TextView label(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private LinearLayout.LayoutParams spaced(int width, int height, int above) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(above);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        return params;
    }

    private int dp(int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }
}
