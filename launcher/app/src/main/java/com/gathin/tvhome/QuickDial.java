package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * The quick bar's select dial, drawn inside the tile that opened it: one row of entries that scrolls sideways,
 * the chosen entry held in the middle on a pill, the entries beside it fading out towards the edges. An entry
 * that is already applied carries a check mark. The row slides from where it was, and the bar is rebuilt on every
 * key, so the last position is kept between views (see {@link #set}).
 */
final class QuickDial extends View {
    /** Where the dial last was and for which tile, so a rebuilt view slides on instead of jumping. */
    private static float lastPos = -1f;
    private static int lastKey = -1;

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float density;
    private String[] items = new String[0];
    private float[] left = new float[0], width = new float[0];
    private int current = -1;
    private float pos;
    private ValueAnimator slide;

    QuickDial(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        text.setTextSize(9.5f * density);
        text.setTextAlign(Paint.Align.CENTER);
        pill.setColor(QuickBarWindow.PRIMARY);
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeCap(Paint.Cap.ROUND);
        tick.setStrokeWidth(1.4f * density);
    }

    /** Forget the remembered position: the next dial starts on its entry. */
    static void reset() {
        lastKey = -1;
        lastPos = -1f;
    }

    /**
     * @param key      which tile this dial belongs to
     * @param selected the entry in the middle
     * @param applied  the entry that is already in force, or -1
     */
    void set(int key, String[] entries, int selected, int applied, Typeface face) {
        items = entries;
        current = applied;
        text.setTypeface(face);
        left = new float[entries.length];
        width = new float[entries.length];
        float x = 0;
        for (int i = 0; i < entries.length; i++) {
            float w = Math.max(55 * density, text.measureText(entries[i]) + 22 * density + (i == applied ? 14 * density : 0));
            left[i] = x;
            width[i] = w;
            x += w + 4 * density;
        }
        pos = lastKey == key && lastPos >= 0f ? Math.min(lastPos, entries.length - 1) : selected;
        lastKey = key;
        if (slide != null) slide.cancel();
        if (pos != selected) {
            slide = ValueAnimator.ofFloat(pos, selected);
            slide.setDuration(220);
            slide.setInterpolator(new DecelerateInterpolator());
            slide.addUpdateListener(a -> {
                pos = (float) a.getAnimatedValue();
                lastPos = pos;
                invalidate();
            });
            slide.start();
        } else {
            lastPos = pos;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (slide != null) slide.cancel();
        super.onDetachedFromWindow();
    }

    private float centre(int i) {
        return left[i] + width[i] / 2f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int n = items.length;
        if (n == 0) return;
        float w = getWidth(), h = getHeight();
        int a = Math.max(0, Math.min(n - 1, (int) Math.floor(pos))), b = Math.min(n - 1, a + 1);
        float f = pos - a;
        float middle = centre(a) + (centre(b) - centre(a)) * f;
        float shift = w / 2f - middle;
        float pillW = width[a] + (width[b] - width[a]) * f;
        box.set(w / 2f - pillW / 2f, 0, w / 2f + pillW / 2f, h);
        canvas.drawRoundRect(box, h / 2f, h / 2f, pill);
        float baseline = h / 2f - (text.ascent() + text.descent()) / 2f;
        for (int i = 0; i < n; i++) {
            float cx = centre(i) + shift;
            if (cx + width[i] / 2f < 0 || cx - width[i] / 2f > w) continue;
            // Fade out over the outer 18 percent at each edge.
            float edge = Math.max(0f, Math.min(1f, Math.min(cx, w - cx) / (0.18f * w)));
            boolean chosen = Math.abs(i - pos) < 0.5f;
            text.setColor(chosen ? QuickBarWindow.ON_PRIMARY : QuickBarWindow.ON_PRIMARY_CONTAINER);
            text.setAlpha(Math.round(255 * edge * (chosen ? 1f : 0.72f)));
            float shiftText = i == current ? -7 * density : 0f;
            canvas.drawText(items[i], cx + shiftText, baseline, text);
            if (i == current) {
                float x = cx + shiftText + text.measureText(items[i]) / 2f + 5 * density, y = h / 2f;
                tick.setColor(chosen ? QuickBarWindow.ON_PRIMARY : QuickBarWindow.ON_PRIMARY_CONTAINER);
                tick.setAlpha(text.getAlpha());
                canvas.drawLine(x, y, x + 2.5f * density, y + 2.5f * density, tick);
                canvas.drawLine(x + 2.5f * density, y + 2.5f * density, x + 7 * density, y - 3 * density, tick);
            }
        }
    }
}
