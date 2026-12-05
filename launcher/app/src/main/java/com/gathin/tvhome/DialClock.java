package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.text.DateFormatSymbols;
import java.util.Calendar;
import java.util.Locale;

/**
 * clock_seconds: Home's clock as a counter dial. The hours and minutes are large; beside them, in one column, the
 * seconds sit over AM/PM. Every digit is its own wheel and turns only when its own value changes: the ones of the
 * seconds each second, the tens every ten, the minutes and hours when they come round. The old digit slides out at
 * the top while the new one comes in from below.
 *
 * It redraws once a second and for the short roll, and only while it is on screen: hidden (the default), or with
 * Home in the background, nothing is posted.
 */
public class DialClock extends View implements Runnable {
    /**
     * How long a digit takes to roll, and how often it is redrawn while it does. Every frame repaints the whole
     * screen on some boards (no partial updates), and the seconds roll once a second, so a long roll at the
     * display's rate kept Home drawing about 22 frames a second all day (10% of a core, plus the compositor).
     */
    static final long ROLL_MS = 200;
    static final long STEP_MS = 40;
    /** Wheels: hour tens, hour ones, minute tens, minute ones, second tens, second ones. */
    private static final int WHEELS = 6;
    /** A wheel that shows nothing: the hour's tens before ten o'clock on a 12-hour clock. */
    static final int BLANK = -1;

    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] shown = new int[WHEELS], previous = new int[WHEELS];
    private final long[] rolled = new long[WHEELS];
    private final String[] halves;
    private String half = "", halfBefore = "";
    private long halfRolled;
    private boolean started, running, is24;
    private String mode = "system";
    private final float bigCell, smallCell, colon, gap, bigCap, smallCap, tagCap, pad;

    public DialClock(Context context, AttributeSet attrs) {
        super(context, attrs);
        float sp = getResources().getDisplayMetrics().scaledDensity;
        pad = 3f * getResources().getDisplayMetrics().density;
        big.setColor(0xFFFFFFFF);
        big.setTextSize(52 * sp);
        big.setTypeface(UiFont.get(context, R.string.font_light));
        big.setTextAlign(Paint.Align.CENTER);
        small.setColor(0xD9FFFFFF);
        small.setTextSize(19 * sp);
        small.setTypeface(UiFont.get(context, R.string.font_light));
        small.setTextAlign(Paint.Align.CENTER);
        tag.setColor(0xB3FFFFFF);
        tag.setTextSize(13 * sp);
        tag.setTypeface(UiFont.get(context, R.string.font_medium));
        tag.setLetterSpacing(0.08f);
        tag.setTextAlign(Paint.Align.CENTER);
        // One width for every digit of a size, so a wheel turning from 1 to 2 does not push its neighbours.
        bigCell = widest(big);
        smallCell = widest(small);
        colon = big.measureText(":");
        gap = 10f * getResources().getDisplayMetrics().density;
        bigCap = capHeight(big);
        smallCap = capHeight(small);
        tagCap = capHeight(tag);
        String[] names = new DateFormatSymbols(Locale.getDefault()).getAmPmStrings();
        halves = new String[]{names[0].toUpperCase(Locale.getDefault()), names[1].toUpperCase(Locale.getDefault())};
        is24 = ClockFormat.is24(context, mode);
        for (int i = 0; i < WHEELS; i++) shown[i] = previous[i] = BLANK;
    }

    private static float widest(Paint paint) {
        float w = 0f;
        for (char c = '0'; c <= '9'; c++) w = Math.max(w, paint.measureText(String.valueOf(c)));
        return w;
    }

    private static float capHeight(Paint paint) {
        Rect box = new Rect();
        paint.getTextBounds("0", 0, 1, box);
        return box.height();
    }

    /** clock_format: "12", "24" or the TV's own setting. */
    void setFormat(String clockFormat) {
        mode = clockFormat;
        is24 = ClockFormat.is24(getContext(), mode);
        requestLayout();
    }

    /** Where a roll is, 0 to 1, eased so the digit settles instead of stopping dead. */
    static float progress(long elapsedMs) {
        if (elapsedMs >= ROLL_MS) return 1f;
        if (elapsedMs <= 0) return 0f;
        float t = 1f - (float) elapsedMs / ROLL_MS;
        return 1f - t * t * t;
    }

    /**
     * The six wheels for a time of day. A 12-hour clock shows 12 for midnight and noon and leaves the hour's tens
     * BLANK before ten; a 24-hour clock always has both hour digits.
     */
    static int[] wheels(int hourOfDay, int minute, int second, boolean is24) {
        int hour = is24 ? hourOfDay : hourOfDay % 12 == 0 ? 12 : hourOfDay % 12;
        return new int[]{is24 || hour >= 10 ? hour / 10 : BLANK, hour % 10, minute / 10, minute % 10,
                second / 10, second % 10};
    }

    private float sideWidth() {
        float w = 2 * smallCell;
        if (!is24) for (String name : halves) w = Math.max(w, tag.measureText(name));
        return w;
    }

    private float hourWidth() {
        return (shown[0] == BLANK && started ? 1 : 2) * bigCell;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        Paint.FontMetrics m = big.getFontMetrics();
        float w = hourWidth() + colon + 2 * bigCell + gap + sideWidth();
        setMeasuredDimension((int) Math.ceil(w), (int) Math.ceil(m.descent - m.ascent));
    }

    /** The large digits' baseline, so the row lines this view up as it did the text clock. */
    @Override
    public int getBaseline() {
        return Math.round(-big.getFontMetrics().ascent);
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        removeCallbacks(this);
        running = visible;
        if (visible) run();
    }

    /** Once a second, on the second. */
    @Override
    public void run() {
        if (!running) return;
        Calendar now = Calendar.getInstance();
        is24 = ClockFormat.is24(getContext(), mode);
        int[] next = wheels(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), now.get(Calendar.SECOND), is24);
        long at = SystemClock.uptimeMillis();
        boolean wider = started && (next[0] == BLANK) != (shown[0] == BLANK);
        for (int i = 0; i < WHEELS; i++) {
            if (next[i] == shown[i] && started) continue;
            previous[i] = shown[i];
            shown[i] = next[i];
            // The first time there is nothing to roll from: the digits are simply there.
            rolled[i] = started ? at : 0;
        }
        String name = is24 ? "" : halves[now.get(Calendar.AM_PM) == Calendar.PM ? 1 : 0];
        if (!name.equals(half)) {
            halfBefore = half;
            half = name;
            halfRolled = started ? at : 0;
        }
        if (!started || wider) requestLayout();
        started = true;
        invalidate();
        postDelayed(this, 1000 - now.get(Calendar.MILLISECOND));
    }

    private static String digit(int value) {
        return value == BLANK ? "" : String.valueOf(value);
    }

    /** One wheel: the old text leaves at the top of its window while the new one comes in from below. */
    private boolean roll(Canvas canvas, Paint paint, float x, float half, float base, float cap, String before,
                         String now, long since) {
        float t = progress(SystemClock.uptimeMillis() - since);
        float top = base - cap - pad, travel = cap + 2 * pad;
        canvas.save();
        canvas.clipRect(x - half, top, x + half, base + pad);
        if (t < 1f) canvas.drawText(before, x, base - t * travel, paint);
        canvas.drawText(now, x, base + (1f - t) * travel, paint);
        canvas.restore();
        return t < 1f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!started) return;
        float base = getBaseline();
        boolean moving = false;
        float x = 0f;
        for (int i = 0; i < 4; i++) {
            if (i == 2) {
                canvas.drawText(":", x + colon / 2f, base, big);
                x += colon;
            }
            if (i == 0 && shown[0] == BLANK) continue;
            moving |= roll(canvas, big, x + bigCell / 2f, bigCell / 2f, base, bigCap, digit(previous[i]),
                    digit(shown[i]), rolled[i]);
            x += bigCell;
        }
        x += gap;
        float side = sideWidth();
        // Seconds level with the top of the large digits, AM/PM on their baseline; alone, the seconds take the baseline.
        float secondsBase = is24 ? base : base - bigCap + smallCap;
        float sx = x + side / 2f - smallCell / 2f;
        for (int i = 4; i < WHEELS; i++) {
            moving |= roll(canvas, small, sx, smallCell / 2f, secondsBase, smallCap, digit(previous[i]),
                    digit(shown[i]), rolled[i]);
            sx += smallCell;
        }
        if (!is24) moving |= roll(canvas, tag, x + side / 2f, side / 2f, base, tagCap, halfBefore, half, halfRolled);
        if (moving) postInvalidateDelayed(STEP_MS);
    }
}
