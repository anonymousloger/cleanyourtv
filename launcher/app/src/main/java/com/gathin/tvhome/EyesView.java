package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * eyes: the irises of a character in the wallpaper follow the focused view, blink now and then, and spin once when
 * the screen comes on. Each iris is cut out of the wallpaper itself and drawn back a few pixels off its place,
 * inside the eye's opening; a blink brings a lid down over that opening.
 *
 * The cut is the iris and nothing else: the red pixels inside the opening and the circle, with a soft edge
 * (irisAlpha). A round patch carried lid, lashes and the white of the eye along with it. The pupil and the
 * pattern's lines are holes in the cut, and show the shadow painted where the iris was. The spin turns the cut
 * inside the iris's own shape, over its mean colour, so the part a lid hides never swings into view.
 *
 * One entry per eye, in the coordinates of the wallpaper as shown on a 1920-wide screen:
 * "cx,cy,r,#fill,#lid,x1,y1,x2,y2,..." - the iris centre and radius, the shadow left where the iris moved away,
 * a lid colour (unused now: the lid is painted from the skin around the eye), and the eye opening as a polygon that follows the lids and stops at any hair in front.
 * More polygons may follow, each after a "|": parts of the same eye the iris never reaches, such as the white
 * beyond a strand of hair. The lid closes over those too. Only for a single fixed wallpaper: the numbers belong to one
 * picture. Nothing is posted while the view is off screen.
 */
final class EyesView extends View implements ViewTreeObserver.OnGlobalFocusChangeListener {
    static final float REFERENCE_WIDTH = 1920f;
    static final long SPIN_MS = 1500, CLOSE_MS = 110, SHUT_MS = 60, OPEN_MS = 160;
    private static final float SPIN_TURNS = 3f;
    /** How far the iris travels to the edge of its gaze, as a part of its radius. */
    private static final float REACH = 0.16f;

    /** One parsed eye, in reference coordinates. */
    static final class Eye {
        float cx, cy, r;
        int fill, lid;
        float[] opening;
        /** The polygons after a "|": more of the eye for the lid to close over. */
        float[][] more = new float[0][];
        /** Everything the lid covers, the opening included, and its bounds. */
        final Path lidClip = new Path();
        final RectF lidBounds = new RectF();
        /** The iris alone; the same shape in the shadow colour, and in the iris's mean colour for the spin. */
        Bitmap sprite, shadow, base;
        /** The closed lid, painted from the skin around the eye, and where it goes. */
        Bitmap lidSkin;
        int lidLeft, lidTop;
        final Path path = new Path();
        final RectF bounds = new RectF();
    }

    private final List<Eye> eyes;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path lidPath = new Path();
    private final Random random = new Random();
    private final int left, top, right, bottom;
    private final int screenW, screenH;
    /** Where the eyes look, -1 to 1 on each axis, and where they are heading. */
    private float gazeX, gazeY, targetX, targetY = 0.6f;
    private long spinStart = -1, blinkStart = -1;
    private boolean visible;
    /** eye_blinks: false leaves the lids open. The gaze and the wake spin still run. */
    private final boolean blinks;
    private final Runnable blink = () -> {
        blinkStart = SystemClock.uptimeMillis();
        invalidate();
        scheduleBlink();
    };
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            spin();
        }
    };

    /** "cx,cy,r,#fill,#lid,x1,y1,..." with at least three polygon points; null for anything else. */
    static Eye parse(String entry) {
        if (entry == null) return null;
        String[] parts = entry.split("\\|");
        String[] p = parts[0].split(",");
        if (p.length < 11 || (p.length - 5) % 2 != 0) return null;
        try {
            Eye e = new Eye();
            e.more = new float[parts.length - 1][];
            for (int i = 1; i < parts.length; i++) {
                String[] q = parts[i].split(",");
                if (q.length < 6 || q.length % 2 != 0) return null;
                e.more[i - 1] = new float[q.length];
                for (int j = 0; j < q.length; j++) e.more[i - 1][j] = Float.parseFloat(q[j].trim());
            }
            e.cx = Float.parseFloat(p[0].trim());
            e.cy = Float.parseFloat(p[1].trim());
            e.r = Float.parseFloat(p[2].trim());
            e.fill = Color.parseColor(p[3].trim());
            e.lid = Color.parseColor(p[4].trim());
            e.opening = new float[p.length - 5];
            for (int i = 5; i < p.length; i++) e.opening[i - 5] = Float.parseFloat(p[i].trim());
            return e.r > 0 ? e : null;
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }

    /**
     * How much of a wallpaper pixel belongs to the iris, 0 to 255: how red it is (dark reds count in full), fading
     * out over the last two pixels before the circle's edge.
     */
    static int irisAlpha(int argb, float distance, float radius) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        int red = r - Math.max(g, b);
        int a = red <= 12 ? 0 : red >= 40 ? 255 : (red - 12) * 255 / 28;
        float edge = Math.max(0f, Math.min(1f, (radius - distance) / 2f));
        return Math.round(a * edge);
    }

    /**
     * The closed lid, painted from the face around the eye instead of one flat colour: every column takes the skin
     * above the opening and the skin below it and runs from one to the other, so the lid carries the picture's own
     * light and shadow. Of the pixels sampled the middle ones by brightness count: lashes and strands of hair are
     * darker than the skin they cross, and a glint or a lit strand is brighter.
     */
    private static Bitmap lidSkin(Bitmap wallpaper, float scale, float offX, float offY, Eye e, float k) {
        int margin = Math.round(22f * k);
        int left = (int) Math.floor(e.lidBounds.left), top = (int) Math.floor(e.lidBounds.top) - margin;
        int w = (int) Math.ceil(e.lidBounds.width()) + 1, h = (int) Math.ceil(e.lidBounds.height()) + 1 + 2 * margin;
        e.lidLeft = left;
        e.lidTop = top;
        Bitmap area = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        BitmapShader shader = new BitmapShader(wallpaper, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(offX - left, offY - top);
        shader.setLocalMatrix(m);
        paint.setShader(shader);
        new Canvas(area).drawRect(0, 0, w, h, paint);
        Bitmap shape = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas sc = new Canvas(shape);
        sc.translate(-left, -top);
        paint.setShader(null);
        paint.setColor(0xFFFFFFFF);
        sc.drawPath(e.lidClip, paint);
        int[] px = new int[w * h], in = new int[w * h];
        area.getPixels(px, 0, w, 0, 0, w, h);
        shape.getPixels(in, 0, w, 0, 0, w, h);
        area.recycle();
        // Where the opening starts and ends in each column; a column outside it borrows its neighbour's.
        int[] first = new int[w], last = new int[w];
        for (int x = 0; x < w; x++) {
            first[x] = last[x] = -1;
            for (int y = 0; y < h; y++) {
                if ((in[y * w + x] >>> 24) < 128) continue;
                if (first[x] < 0) first[x] = y;
                last[x] = y;
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 1; i < w; i++) {
                int x = pass == 0 ? i : w - 1 - i, from = pass == 0 ? x - 1 : x + 1;
                if (first[x] < 0 && first[from] >= 0) {
                    first[x] = first[from];
                    last[x] = last[from];
                }
            }
        }
        float[][] above = new float[w][], below = new float[w][];
        for (int x = 0; x < w; x++) {
            if (first[x] < 0) first[x] = last[x] = h / 2;
            above[x] = skin(px, w, h, x, first[x] - Math.round(17 * k), first[x] - Math.round(9 * k), k);
            below[x] = skin(px, w, h, x, last[x] + Math.round(4 * k), last[x] + Math.round(10 * k), k);
        }
        above = smooth(above, Math.round(6 * k));
        below = smooth(below, Math.round(6 * k));
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = in[y * w + x] >>> 24;
                float t = Math.max(0f, Math.min(1f, (y - first[x]) / (float) Math.max(1, last[x] - first[x])));
                int r = Math.round(above[x][0] + (below[x][0] - above[x][0]) * t);
                int g = Math.round(above[x][1] + (below[x][1] - above[x][1]) * t);
                int b = Math.round(above[x][2] + (below[x][2] - above[x][2]) * t);
                in[y * w + x] = a << 24 | r << 16 | g << 8 | b;
            }
        }
        shape.setPixels(in, 0, w, 0, 0, w, h);
        return shape;
    }

    /** The skin colour around column x between two rows: the mean of the middle third of the pixels there, by brightness. */
    private static float[] skin(int[] px, int w, int h, int x, int fromY, int toY, float k) {
        int step = Math.max(1, Math.round(2 * k)), reach = Math.round(6 * k);
        int[] found = new int[64];
        int n = 0;
        for (int y = fromY; y <= toY; y += step) {
            for (int dx = -reach; dx <= reach && n < found.length; dx += step) {
                int sx = Math.max(0, Math.min(w - 1, x + dx)), sy = Math.max(0, Math.min(h - 1, y));
                found[n++] = px[sy * w + sx];
            }
        }
        int[] light = new int[n];
        for (int i = 0; i < n; i++) light[i] = luma(found[i]);
        java.util.Arrays.sort(light);
        int floor = n == 0 ? 0 : light[n / 3], ceiling = n == 0 ? 0 : light[n * 2 / 3];
        float r = 0, g = 0, b = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (luma(found[i]) < floor || luma(found[i]) > ceiling) continue;
            r += (found[i] >> 16) & 0xFF;
            g += (found[i] >> 8) & 0xFF;
            b += found[i] & 0xFF;
            count++;
        }
        return count == 0 ? new float[]{0, 0, 0} : new float[]{r / count, g / count, b / count};
    }

    private static int luma(int argb) {
        return (((argb >> 16) & 0xFF) * 3 + ((argb >> 8) & 0xFF) * 6 + (argb & 0xFF)) / 10;
    }

    /** A running mean along the columns, so one odd sample does not paint a stripe down the lid. */
    private static float[][] smooth(float[][] in, int radius) {
        float[][] out = new float[in.length][3];
        for (int x = 0; x < in.length; x++) {
            int count = 0;
            for (int i = Math.max(0, x - radius); i <= Math.min(in.length - 1, x + radius); i++) {
                for (int c = 0; c < 3; c++) out[x][c] += in[i][c];
                count++;
            }
            for (int c = 0; c < 3; c++) out[x][c] /= count;
        }
        return out;
    }

    /** How far shut the lid is, 0 to 1, this long after a blink began. */
    static float lid(long elapsedMs) {
        if (elapsedMs < 0) return 0f;
        if (elapsedMs < CLOSE_MS) return (float) elapsedMs / CLOSE_MS;
        if (elapsedMs < CLOSE_MS + SHUT_MS) return 1f;
        long opening = elapsedMs - CLOSE_MS - SHUT_MS;
        return opening >= OPEN_MS ? 0f : 1f - (float) opening / OPEN_MS;
    }

    /** Degrees left to turn this long after a spin began: fast at first, settling on 0. */
    static float spinAngle(long elapsedMs) {
        if (elapsedMs < 0 || elapsedMs >= SPIN_MS) return 0f;
        float t = 1f - (float) elapsedMs / SPIN_MS;
        return 360f * SPIN_TURNS * t * t * t;
    }

    EyesView(Context context, List<String> entries, Bitmap shown, int screenW, int screenH, boolean blinks) {
        super(context);
        this.blinks = blinks;
        // The sprites are cut on a software canvas, which cannot read a hardware bitmap: take a copy for that.
        boolean hardware = Build.VERSION.SDK_INT >= 26 && shown.getConfig() == Bitmap.Config.HARDWARE;
        Bitmap wallpaper = hardware ? shown.copy(Bitmap.Config.ARGB_8888, false) : shown;
        this.screenW = screenW;
        this.screenH = screenH;
        float k = screenW / REFERENCE_WIDTH;
        // The wallpaper is centre-cropped onto the screen: the same transform takes it to the sprites.
        float scale = Math.max((float) screenW / wallpaper.getWidth(), (float) screenH / wallpaper.getHeight());
        float offX = (screenW - wallpaper.getWidth() * scale) / 2f, offY = (screenH - wallpaper.getHeight() * scale) / 2f;
        RectF all = new RectF();
        eyes = new ArrayList<>();
        for (String entry : entries) {
            Eye e = parse(entry);
            if (e == null) continue;
            e.cx *= k;
            e.cy *= k;
            e.r *= k;
            for (int i = 0; i < e.opening.length; i += 2) {
                float x = e.opening[i] * k, y = e.opening[i + 1] * k;
                if (i == 0) e.path.moveTo(x, y);
                else e.path.lineTo(x, y);
            }
            e.path.close();
            e.path.computeBounds(e.bounds, true);
            e.lidClip.addPath(e.path);
            for (float[] extra : e.more) {
                for (int i = 0; i < extra.length; i += 2) {
                    if (i == 0) e.lidClip.moveTo(extra[i] * k, extra[i + 1] * k);
                    else e.lidClip.lineTo(extra[i] * k, extra[i + 1] * k);
                }
                e.lidClip.close();
            }
            e.lidClip.computeBounds(e.lidBounds, true);
            int d = Math.round(e.r * 2);
            e.sprite = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
            Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            BitmapShader shader = new BitmapShader(wallpaper, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            m.postTranslate(offX - (e.cx - e.r), offY - (e.cy - e.r));
            shader.setLocalMatrix(m);
            cut.setShader(shader);
            new Canvas(e.sprite).drawRect(0, 0, d, d, cut);
            // The opening, in the sprite's own coordinates: nothing outside it is iris.
            Bitmap opening = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
            Canvas oc = new Canvas(opening);
            oc.translate(-(e.cx - e.r), -(e.cy - e.r));
            fill.setColor(0xFFFFFFFF);
            oc.drawPath(e.path, fill);
            int[] px = new int[d * d], in = new int[d * d], dark = new int[d * d], mean = new int[d * d];
            e.sprite.getPixels(px, 0, d, 0, 0, d, d);
            opening.getPixels(in, 0, d, 0, 0, d, d);
            opening.recycle();
            long sr = 0, sg = 0, sb = 0;
            int n = 0;
            for (int i = 0; i < px.length; i++) {
                float dx = i % d + 0.5f - e.r, dy = i / d + 0.5f - e.r;
                int a = irisAlpha(px[i], (float) Math.sqrt(dx * dx + dy * dy), e.r) * (in[i] >>> 24) / 255;
                if (a > 200) {
                    sr += (px[i] >> 16) & 0xFF;
                    sg += (px[i] >> 8) & 0xFF;
                    sb += px[i] & 0xFF;
                    n++;
                }
                in[i] = a;
                px[i] = a << 24 | (px[i] & 0xFFFFFF);
                dark[i] = a << 24 | (e.fill & 0xFFFFFF);
            }
            int rgb = n == 0 ? e.fill & 0xFFFFFF : (int) (sr / n) << 16 | (int) (sg / n) << 8 | (int) (sb / n);
            for (int i = 0; i < mean.length; i++) mean[i] = in[i] << 24 | rgb;
            e.sprite.setPixels(px, 0, d, 0, 0, d, d);
            e.shadow = Bitmap.createBitmap(dark, d, d, Bitmap.Config.ARGB_8888);
            e.base = Bitmap.createBitmap(mean, d, d, Bitmap.Config.ARGB_8888);
            e.lidSkin = lidSkin(wallpaper, scale, offX, offY, e, k);
            all.union(e.lidBounds);
            eyes.add(e);
        }
        if (hardware) wallpaper.recycle();
        left = (int) Math.floor(all.left);
        top = (int) Math.floor(all.top);
        right = (int) Math.ceil(all.right);
        bottom = (int) Math.ceil(all.bottom);
        lash.setColor(0xEB000000);
        lash.setStyle(Paint.Style.STROKE);
        lash.setStrokeWidth(2f * k);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    boolean isEmpty() {
        return eyes.isEmpty();
    }

    /** The view covers only the eyes, so a frame of the animation redraws that patch and nothing else. */
    int patchLeft() {
        return left;
    }

    int patchTop() {
        return top;
    }

    int patchWidth() {
        return right - left;
    }

    int patchHeight() {
        return bottom - top;
    }

    private void spin() {
        spinStart = SystemClock.uptimeMillis();
        invalidate();
    }

    /** A blink is posted only while the view is on screen and blinks are allowed. */
    static boolean blinkDue(boolean blinks, boolean visible) {
        return blinks && visible;
    }

    private void scheduleBlink() {
        removeCallbacks(blink);
        if (blinkDue(blinks, visible)) postDelayed(blink, 3500 + random.nextInt(5500));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(this);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(screenOn, filter, Context.RECEIVER_NOT_EXPORTED);
        else getContext().registerReceiver(screenOn, filter);
        spin();
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(this);
        try {
            getContext().unregisterReceiver(screenOn);
        } catch (RuntimeException ignored) {
        }
        removeCallbacks(blink);
        super.onDetachedFromWindow();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        visible = isVisible;
        scheduleBlink();
    }

    @Override
    public void onGlobalFocusChanged(View oldFocus, View newFocus) {
        if (newFocus == null || eyes.isEmpty()) return;
        int[] at = new int[2];
        newFocus.getLocationInWindow(at);
        float x = at[0] + newFocus.getWidth() / 2f, y = at[1] + newFocus.getHeight() / 2f;
        Eye first = eyes.get(0);
        targetX = Math.max(-1f, Math.min(1f, (x - first.cx) / (screenW * 0.45f)));
        targetY = Math.max(-1f, Math.min(1f, (y - first.cy) / (screenH * 0.45f)));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        gazeX += (targetX - gazeX) * 0.18f;
        gazeY += (targetY - gazeY) * 0.18f;
        boolean moving = Math.abs(targetX - gazeX) > 0.01f || Math.abs(targetY - gazeY) > 0.01f;
        float angle = spinStart < 0 ? 0f : spinAngle(now - spinStart);
        if (spinStart >= 0 && now - spinStart >= SPIN_MS) spinStart = -1;
        float shut = blinkStart < 0 ? 0f : lid(now - blinkStart);
        if (blinkStart >= 0 && now - blinkStart >= CLOSE_MS + SHUT_MS + OPEN_MS) blinkStart = -1;
        canvas.translate(-left, -top);
        for (Eye e : eyes) {
            float reach = e.r * REACH;
            float x = e.cx - e.r, y = e.cy - e.r;
            canvas.save();
            canvas.clipPath(e.path);
            if (angle != 0f) {
                // The spin stays inside the iris's own shape: its mean colour, the turning cut, then the shape as a mask.
                int layer = canvas.saveLayer(x, y, x + e.sprite.getWidth(), y + e.sprite.getHeight(), null);
                canvas.drawBitmap(e.base, x, y, bitmapPaint);
                canvas.save();
                canvas.rotate(angle, e.cx, e.cy);
                canvas.drawBitmap(e.sprite, x, y, bitmapPaint);
                canvas.restore();
                canvas.drawBitmap(e.shadow, x, y, maskPaint);
                canvas.restoreToCount(layer);
            } else {
                canvas.drawBitmap(e.shadow, x, y, bitmapPaint);
                canvas.drawBitmap(e.sprite, x + gazeX * reach, y + gazeY * reach * 0.6f, bitmapPaint);
            }
            canvas.restore();
            if (shut > 0f) {
                // A lid, not a shutter: its edge hangs lower in the middle, with the lashes along it.
                RectF b = e.lidBounds;
                float side = b.top + b.height() * shut * 0.8f, mid = b.top + b.height() * shut * 1.3f;
                canvas.save();
                canvas.clipPath(e.lidClip);
                lidPath.rewind();
                lidPath.moveTo(b.left, b.top - 2f);
                lidPath.lineTo(b.right, b.top - 2f);
                lidPath.lineTo(b.right, side);
                lidPath.quadTo(b.centerX(), mid, b.left, side);
                lidPath.close();
                canvas.save();
                canvas.clipPath(lidPath);
                canvas.drawBitmap(e.lidSkin, e.lidLeft, e.lidTop, bitmapPaint);
                canvas.restore();
                lidPath.rewind();
                lidPath.moveTo(b.right, side);
                lidPath.quadTo(b.centerX(), mid, b.left, side);
                canvas.drawPath(lidPath, lash);
                canvas.restore();
            }
        }
        if (moving || spinStart >= 0 || blinkStart >= 0) postInvalidateOnAnimation();
    }
}
