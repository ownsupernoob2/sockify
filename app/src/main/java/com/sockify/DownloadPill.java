package com.sockify;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * The bar across the top while songs download: the song being fetched with its cover, a line
 * along the bottom that fills as songs finish, and, when tapped, the queue and any errors.
 */
final class DownloadPill extends LinearLayout {
    private static final int GREEN = 0xFF1ED760;
    private static final int SHOWN_UPCOMING = 12;

    private final float density;
    private final GradientDrawable back = new GradientDrawable();
    private final ImageView cover;
    private final TextView title;
    private final TextView under;
    private final View fill;
    private final FrameLayout header;
    private final ScrollView scroll;
    private final LinearLayout rows;
    private final LinearLayout footer;
    private final Runnable hide = () -> setVisibility(GONE);

    private boolean expanded;
    private ValueAnimator animation;
    private String coverShown = "";
    private int fraction100;

    DownloadPill(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        back.setColor(0xFF262626);
        back.setCornerRadius(radius(false));
        setBackground(back);
        setClipToOutline(true);
        setElevation(8 * density);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), back.getCornerRadius());
            }
        });

        header = new FrameLayout(context);
        header.setOnClickListener((v) -> toggle());

        LinearLayout line = new LinearLayout(context);
        line.setOrientation(HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(8), 0, dp(16), 0);

        cover = new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(0xFF3A3A3A);
        cover.setClipToOutline(true);
        cover.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(6));
            }
        });
        line.addView(cover, new LayoutParams(dp(40), dp(40)));

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(VERTICAL);
        text.setPadding(dp(12), 0, 0, 0);
        title = new TextView(context);
        title.setTextColor(Color.WHITE);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        under = new TextView(context);
        under.setTextColor(0xFFB3B3B3);
        under.setTextSize(12);
        under.setSingleLine(true);
        under.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(title);
        text.addView(under);
        line.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(line, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        // The outline along the bottom, which fills as songs finish.
        View track = new View(context);
        track.setBackgroundColor(0x2EFFFFFF);
        header.addView(track, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3),
                Gravity.BOTTOM));
        fill = new View(context);
        fill.setBackgroundColor(Color.WHITE);
        header.addView(fill, new FrameLayout.LayoutParams(0, dp(3), Gravity.BOTTOM | Gravity.START));
        addView(header, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        rows = new LinearLayout(context);
        rows.setOrientation(VERTICAL);
        rows.setPadding(dp(12), dp(4), dp(12), dp(8));
        scroll = new ScrollView(context);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        scroll.addView(rows);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        // The buttons stay in view while the list scrolls.
        footer = new LinearLayout(context);
        footer.setOrientation(VERTICAL);
        footer.setPadding(dp(12), 0, dp(12), dp(6));
        footer.setVisibility(GONE);
        addView(footer, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setVisibility(GONE);
    }

    private int dp(float value) {
        return (int) (value * density);
    }

    private float radius(boolean open) {
        return (open ? 22 : 28) * density;
    }

    private void toggle() {
        expanded = !expanded;
        if (!expanded && !SongDownloader.isRunning() && !SongDownloader.isPaused() && !hasFailures()) {
            postDelayed(hide, 600);
        }
        animateRadius();
        render();
        resize(true);
        if (expanded) {
            for (int i = 0; i < Math.min(rows.getChildCount(), 10); i++) {
                View row = rows.getChildAt(i);
                row.setAlpha(0);
                row.setTranslationY(dp(10));
                row.animate().alpha(1).translationY(0).setStartDelay(60L + i * 30L).setDuration(220).start();
            }
        }
    }

    private void animateRadius() {
        ValueAnimator radius = ValueAnimator.ofFloat(back.getCornerRadius(), radius(expanded));
        radius.setDuration(260);
        radius.addUpdateListener((a) -> {
            back.setCornerRadius((float) a.getAnimatedValue());
            invalidateOutline();
        });
        radius.start();
    }

    private void resize(boolean animate) {
        int target = 0;
        if (expanded) {
            rows.measure(MeasureSpec.makeMeasureSpec(Math.max(getWidth() - dp(0), dp(300)), MeasureSpec.AT_MOST),
                    MeasureSpec.UNSPECIFIED);
            target = Math.min(rows.getMeasuredHeight(), dp(300));
        }
        int from = scroll.getLayoutParams().height;
        if (animation != null) animation.cancel();
        if (!animate || from == target) {
            setListHeight(target);
            return;
        }
        animation = ValueAnimator.ofInt(from, target);
        animation.setDuration(280);
        animation.setInterpolator(new DecelerateInterpolator(1.6f));
        animation.addUpdateListener((a) -> setListHeight((int) a.getAnimatedValue()));
        animation.start();
    }

    private void setListHeight(int height) {
        ViewGroup.LayoutParams params = scroll.getLayoutParams();
        params.height = height;
        scroll.setLayoutParams(params);
    }

    private boolean hasFailures() {
        for (SongDownloader.Item one : SongDownloader.items()) {
            if (one.state == SongDownloader.FAILED) return true;
        }
        return false;
    }

    /** Draws what the downloader is doing now. */
    void update() {
        List<SongDownloader.Item> items = SongDownloader.items();
        boolean running = SongDownloader.isRunning();
        removeCallbacks(hide);
        if (items.isEmpty()) {
            setVisibility(GONE);
            expanded = false;
            setListHeight(0);
            return;
        }
        setVisibility(VISIBLE);
        int done = 0;
        int failed = 0;
        SongDownloader.Item active = null;
        for (SongDownloader.Item one : items) {
            if (one.state == SongDownloader.DONE) done++;
            else if (one.state == SongDownloader.FAILED) failed++;
            else if (one.state == SongDownloader.ACTIVE && active == null) active = one;
        }
        int finished = done + failed;
        int total = items.size();

        if (running && active != null) {
            title.setText(active.title);
            under.setText((active.error.isEmpty() ? active.artists : active.error) + "  ·  " + (finished + 1) + " of " + total
                    + (failed > 0 ? "  ·  " + failed + " failed" : ""));
            showCover(active.cover);
        } else if (running) {
            title.setText("Downloading songs");
            under.setText(finished + " of " + total);
        } else if (SongDownloader.isPaused()) {
            title.setText("Paused");
            under.setText(finished + " of " + total + "  ·  Tap to resume or stop");
            showCover("");
        } else {
            title.setText(SongDownloader.status());
            under.setText(failed > 0 ? "Tap to see what went wrong" : "Saved on this phone");
            showCover("");
        }
        setFraction(running || SongDownloader.isPaused() ? finished * 100 / Math.max(total, 1) : 100);

        render(items, running);
        if (expanded) resize(true);
        if (!running && !SongDownloader.isPaused() && failed == 0 && !expanded) postDelayed(hide, 5000);
    }

    private void render() {
        render(SongDownloader.items(), SongDownloader.isRunning());
    }

    private void render(List<SongDownloader.Item> items, boolean running) {
        if (!expanded) {
            footer.setVisibility(GONE);
            return;
        }
        rows.removeAllViews();
        List<SongDownloader.Item> failed = new ArrayList<>();
        List<SongDownloader.Item> upcoming = new ArrayList<>();
        SongDownloader.Item active = null;
        int done = 0;
        for (SongDownloader.Item one : items) {
            if (one.state == SongDownloader.FAILED) failed.add(one);
            else if (one.state == SongDownloader.QUEUED) upcoming.add(one);
            else if (one.state == SongDownloader.ACTIVE) active = one;
            else done++;
        }
        if (active != null) rows.addView(row("↓", GREEN, active.title,
                active.error.isEmpty() ? active.artists : active.error, null));
        for (SongDownloader.Item one : failed) {
            rows.addView(row("!", 0xFFFF6B6B, one.title, one.artists, one.error));
        }
        for (int i = 0; i < Math.min(upcoming.size(), SHOWN_UPCOMING); i++) {
            SongDownloader.Item one = upcoming.get(i);
            rows.addView(row("•", 0xFF8A8A8A, one.title, one.artists, null));
        }
        if (upcoming.size() > SHOWN_UPCOMING) {
            rows.addView(row("", 0, "and " + (upcoming.size() - SHOWN_UPCOMING) + " more waiting", null, null));
        }
        if (done > 0) rows.addView(row("✓", GREEN, done + (done == 1 ? " song" : " songs") + " saved", null, null));

        LinearLayout buttons = new LinearLayout(getContext());
        buttons.setOrientation(HORIZONTAL);
        buttons.setPadding(0, dp(6), 0, 0);
        if (running) {
            buttons.addView(textButton("Pause", () -> SongDownloader.pauseRun()));
            buttons.addView(textButton("Stop", () -> SongDownloader.cancel()));
            buttons.addView(textButton("Cancel", () -> SongDownloader.discard()));
        } else if (SongDownloader.isPaused()) {
            buttons.addView(textButton("Resume", () -> SongDownloader.resume()));
            buttons.addView(textButton("Stop", () -> SongDownloader.cancel()));
            buttons.addView(textButton("Cancel", () -> SongDownloader.discard()));
        } else {
            if (!failed.isEmpty()) {
                buttons.addView(textButton("Retry failed", () -> {
                    SongDownloader.retryFailed(getContext());
                    update();
                }));
            }
            buttons.addView(textButton("Dismiss", () -> {
                SongDownloader.clearFinished();
                expanded = false;
                animateRadius();
                resize(false);
                update();
            }));
        }
        footer.removeAllViews();
        footer.addView(buttons);
        footer.setVisibility(VISIBLE);
    }

    private TextView textButton(String label, Runnable run) {
        TextView button = new TextView(getContext());
        button.setText(label);
        button.setTextColor(GREEN);
        button.setTextSize(13);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setPadding(dp(8), dp(8), dp(8), dp(8));
        button.setOnClickListener((v) -> run.run());
        return button;
    }

    private View row(String glyph, int color, String name, String by, String problem) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));
        TextView mark = new TextView(getContext());
        mark.setText(glyph);
        mark.setTextColor(color);
        mark.setTextSize(15);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setGravity(Gravity.CENTER);
        row.addView(mark, new LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout text = new LinearLayout(getContext());
        text.setOrientation(VERTICAL);
        TextView one = new TextView(getContext());
        one.setText(name);
        one.setTextColor(Color.WHITE);
        one.setTextSize(13);
        one.setSingleLine(true);
        one.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(one);
        String detail = problem != null && !problem.isEmpty() ? problem : by;
        if (detail != null && !detail.isEmpty()) {
            TextView two = new TextView(getContext());
            two.setText(detail);
            two.setTextColor(problem != null && !problem.isEmpty() ? 0xFFFF6B6B : 0xFF9A9A9A);
            two.setTextSize(11);
            two.setSingleLine(true);
            two.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(two);
        }
        row.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private void setFraction(int percent) {
        if (percent == fraction100 && fill.getWidth() > 0) return;
        fraction100 = percent;
        post(() -> {
            int to = header.getWidth() * percent / 100;
            ValueAnimator grow = ValueAnimator.ofInt(fill.getLayoutParams().width, to);
            grow.setDuration(350);
            grow.addUpdateListener((a) -> {
                ViewGroup.LayoutParams params = fill.getLayoutParams();
                params.width = (int) a.getAnimatedValue();
                fill.setLayoutParams(params);
            });
            grow.start();
        });
    }

    private void showCover(String address) {
        if (address.equals(coverShown)) return;
        coverShown = address;
        cover.setImageDrawable(null);
        if (address.isEmpty()) return;
        new Thread(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);
                try (InputStream in = connection.getInputStream()) {
                    Bitmap picture = BitmapFactory.decodeStream(in);
                    if (picture != null) {
                        post(() -> {
                            if (address.equals(coverShown)) cover.setImageBitmap(picture);
                        });
                    }
                } finally {
                    connection.disconnect();
                }
            } catch (Exception e) {
                // No cover: the grey tile stays.
            }
        }, "pill-cover").start();
    }
}
