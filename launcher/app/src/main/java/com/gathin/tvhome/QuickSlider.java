package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * A level for the quick bar's Brightness tile: a thin progress line at rest, with a thumb while it is being
 * adjusted. Material's linear progress indicator and slider, in two colours.
 */
final class QuickSlider extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float density;
    private int percent;
    private boolean thumb;
    private int trackColor = QuickBarWindow.SECONDARY_CONTAINER;

    QuickSlider(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
    }

    void set(int value, boolean withThumb, int track) {
        percent = Math.max(0, Math.min(100, value));
        thumb = withThumb;
        trackColor = track;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), line = 4 * density, r = line / 2f;
        float inset = thumb ? 8 * density : 0f, span = w - 2 * inset;
        float y = h / 2f;
        paint.setColor(trackColor);
        box.set(inset, y - r, w - inset, y + r);
        canvas.drawRoundRect(box, r, r, paint);
        float end = inset + span * percent / 100f;
        paint.setColor(QuickBarWindow.PRIMARY);
        box.set(inset, y - r, Math.max(inset + line, end), y + r);
        canvas.drawRoundRect(box, r, r, paint);
        if (thumb) {
            paint.setAlpha(56);
            canvas.drawCircle(end, y, 8 * density, paint);
            paint.setColor(QuickBarWindow.PRIMARY);
            canvas.drawCircle(end, y, 5 * density, paint);
        }
    }
}
