package com.sockify;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * What shows while Spotify's page starts: a shimmering outline of the home page, so there is
 * a layout from the first moment, with the Sockify bars dancing over it. It fades away once
 * the page has real content, instead of everything popping in.
 */
final class LoadingView extends View {
    private static final int BASE = 0xFF1C1C1C;
    private static final int SHINE = 0xFF303030;
    private static final int GREEN = 0xFF1ED760;

    private final float density;
    private final Paint block = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint word = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private final long began = SystemClock.uptimeMillis();
    private LinearGradient shine;
    private boolean leaving;

    LoadingView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setClickable(true);
        plate.setColor(0xEE121212);
        bar.setColor(GREEN);
        word.setColor(Color_WHITE);
        word.setTextAlign(Paint.Align.CENTER);
        word.setTextSize(20 * density);
        word.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        word.setLetterSpacing(0.08f);
    }

    private static final int Color_WHITE = 0xFFFFFFFF;

    private float dp(float value) {
        return value * density;
    }

    private void box(Canvas canvas, float l, float t, float r, float b, float radius) {
        rect.set(l, t, r, b);
        canvas.drawRoundRect(rect, radius, radius, block);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        shine = new LinearGradient(0, 0, w * 0.55f, 0, new int[]{BASE, SHINE, BASE},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        block.setShader(shine);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float t = (SystemClock.uptimeMillis() - began) / 1000f;
        canvas.drawColor(0xFF121212);

        // The shine sweeps across every block together.
        float sweep = (t % 1.5f) / 1.5f;
        matrix.setTranslate(-w * 0.55f + sweep * (w * 1.55f), 0);
        shine.setLocalMatrix(matrix);

        float pad = dp(16);
        float y = dp(18);
        // Profile picture and the filter chips.
        canvas.drawCircle(pad + dp(20), y + dp(20), dp(20), block);
        float x = pad + dp(52);
        float[] chips = {58, 76, 96, 100};
        for (float chip : chips) {
            box(canvas, x, y + dp(4), x + dp(chip), y + dp(36), dp(16));
            x += dp(chip) + dp(8);
        }
        // The grid of shortcuts.
        y += dp(60);
        float cell = (w - pad * 2 - dp(8)) / 2;
        for (int row = 0; row < 4; row++) {
            box(canvas, pad, y, pad + cell, y + dp(56), dp(6));
            box(canvas, pad + cell + dp(8), y, w - pad, y + dp(56), dp(6));
            y += dp(64);
        }
        // A shelf: a heading and two covers with their captions.
        y += dp(20);
        box(canvas, pad, y, pad + dp(170), y + dp(22), dp(6));
        y += dp(40);
        float cover = (w - pad * 2 - dp(14)) / 2;
        float stop = Math.min(y + cover, h);
        box(canvas, pad, y, pad + cover, stop, dp(8));
        box(canvas, pad + cover + dp(14), y, w - pad, stop, dp(8));
        if (y + cover + dp(40) < h) {
            box(canvas, pad, y + cover + dp(12), pad + cover * 0.8f, y + cover + dp(26), dp(5));
            box(canvas, pad + cover + dp(14), y + cover + dp(12), pad + cover + dp(14) + cover * 0.7f,
                    y + cover + dp(26), dp(5));
        }

        // The bars, straight over the outline.
        float centre = w / 2f;
        float middle = h * 0.36f;
        int bars = 5;
        float width = dp(10);
        float gap = dp(8);
        float left = centre - (bars * width + (bars - 1) * gap) / 2;
        for (int i = 0; i < bars; i++) {
            float wave = 0.5f + 0.5f * (float) Math.sin(t * 5.2 + i * 1.15);
            float height = dp(14) + dp(44) * wave;
            float bx = left + i * (width + gap);
            rect.set(bx, middle - height / 2, bx + width, middle + height / 2);
            canvas.drawRoundRect(rect, width / 2, width / 2, bar);
        }

        if (getVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    /** Fades away, once. */
    void finish() {
        if (leaving) return;
        leaving = true;
        // Not so fast that the page behind seems to flash in.
        long wait = Math.max(0, 700 - (SystemClock.uptimeMillis() - began));
        animate().alpha(0f).setStartDelay(wait).setDuration(450)
                .withEndAction(() -> setVisibility(GONE)).start();
    }
}
