package com.gathin.tvhome;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/**
 * logo_tiles: an app's banner (or its icon) reduced to its mark in one whitish grey on a transparent tile, so the
 * row reads as logos on the wallpaper instead of coloured boxes. The mark is whatever differs from the artwork's
 * background, which is sampled along its border; a gradient or photo background has no single colour, so there the
 * mark is the near-white part. On dark artwork it is always the bright part: a dark banner is seldom one flat
 * colour, and its lighter corners would come out as a grey plate (Zee 5). An icon whose border is already
 * transparent often still has a flat plate behind the glyph (an adaptive icon's background); that plate is taken
 * out too, or the tile would be a solid grey rounded square with the glyph gone.
 */
final class LogoMask {
    /**
     * The tile the mark is stored at. It is painted at twice this size and scaled down, so fine strokes and
     * anti-aliased edges survive the focus zoom and a 4K panel instead of stepping.
     */
    static final int W = 640, H = 360;
    /** The grey every mark is drawn in, without alpha. */
    static final int GREY = 0xE6E6EA;
    private static final int SAMPLE = 2;

    private LogoMask() {
    }

    static int ramp(int v, int lo, int hi) {
        if (v <= lo) return 0;
        if (v >= hi) return 255;
        float t = (v - lo) / (float) (hi - lo);
        t = t * t * (3f - 2f * t);
        return Math.round(t * 255f);
    }

    /** ARGB pixels in, the mark's ARGB pixels out (GREY with the mark as alpha). Changes the array in place. */
    static int[] mask(int[] px, int w, int h) {
        int inset = Math.max(1, Math.min(w, h) / 25);
        long r = 0, g = 0, b = 0;
        int opaque = 0, border = 0;
        for (int pass = 0; pass < 2; pass++) {
            // Pass 0 adds up the opaque border pixels; pass 1 measures how far they stray from their mean.
            long dev = 0;
            int mr = opaque == 0 ? 0 : (int) (r / opaque), mg = opaque == 0 ? 0 : (int) (g / opaque),
                    mb = opaque == 0 ? 0 : (int) (b / opaque);
            for (int i = inset; i < (w - inset) + (h - inset); i += 2) {
                boolean horizontal = i < w - inset;
                int j = horizontal ? i : i - (w - inset) + inset;
                if (!horizontal && j >= h - inset) break;
                for (int side = 0; side < 2; side++) {
                    int x = horizontal ? j : (side == 0 ? inset : w - 1 - inset);
                    int y = horizontal ? (side == 0 ? inset : h - 1 - inset) : j;
                    int p = px[y * w + x];
                    if (pass == 0) border++;
                    if ((p >>> 24) <= 200) continue;
                    int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
                    if (pass == 0) {
                        opaque++;
                        r += pr;
                        g += pg;
                        b += pb;
                    } else {
                        dev += Math.max(Math.abs(pr - mr), Math.max(Math.abs(pg - mg), Math.abs(pb - mb)));
                    }
                }
            }
            if (pass == 0) continue;
            boolean transparent = opaque * 10 < border * 3;
            boolean busy = !transparent && dev / opaque > 28;
            boolean dark = Math.max(mr, Math.max(mg, mb)) < 80;
            // A flat plate behind a glyph on a transparent icon. -1 keeps the whole opaque shape.
            int plate = transparent ? plateColor(px) : -1;
            int prPlate = (plate >> 16) & 0xFF, pgPlate = (plate >> 8) & 0xFF, pbPlate = plate & 0xFF;
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                int a = p >>> 24, pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
                int v;
                if (plate >= 0) v = ramp(Math.max(Math.abs(pr - prPlate), Math.max(Math.abs(pg - pgPlate), Math.abs(pb - pbPlate))), 16, 52);
                else if (transparent) v = 255;
                else if (dark) v = ramp(Math.max(pr, Math.max(pg, pb)), 110, 176);
                else if (busy) v = ramp(Math.min(pr, Math.min(pg, pb)), 140, 210);
                else v = ramp(Math.max(Math.abs(pr - mr), Math.max(Math.abs(pg - mg), Math.abs(pb - mb))), 12, 48);
                px[i] = (v * a / 255) << 24 | GREY;
            }
        }
        return px;
    }

    /**
     * The flat colour behind a glyph when it covers most of an already-transparent icon, as 0xRRGGBB, or -1 when
     * the opaque pixels are the mark themselves (a one-colour logo, or artwork with no majority plate).
     */
    private static int plateColor(int[] px) {
        int[] hist = new int[4096];
        int opaque = 0, bestKey = 0, bestN = 0;
        for (int p : px) {
            if ((p >>> 24) <= 200) continue;
            opaque++;
            int key = ((p >> 20) & 0xF) << 8 | ((p >> 12) & 0xF) << 4 | ((p >> 4) & 0xF);
            int n = ++hist[key];
            if (n > bestN) {
                bestN = n;
                bestKey = key;
            }
        }
        if (opaque < 8 || bestN * 2 < opaque) return -1;
        int br = ((bestKey >> 8) & 0xF) * 16 + 8;
        int bg = ((bestKey >> 4) & 0xF) * 16 + 8;
        int bb = (bestKey & 0xF) * 16 + 8;
        int others = 0;
        for (int p : px) {
            if ((p >>> 24) <= 200) continue;
            int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
            if (Math.max(Math.abs(pr - br), Math.max(Math.abs(pg - bg), Math.abs(pb - bb))) > 16) others++;
        }
        if (others == 0) return -1;
        return (br << 16) | (bg << 8) | bb;
    }

    /** The mark of a banner (16:9) or an icon (square, centred on a 16:9 tile); null if there is nothing to draw. */
    static Drawable of(Resources res, Drawable live, boolean banner) {
        if (live == null) return null;
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        int w = banner ? W : H;
        int sw = w * SAMPLE, sh = H * SAMPLE;
        Bitmap big = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, sw, sh);
        d.setFilterBitmap(true);
        d.draw(new Canvas(big));
        int[] px = new int[sw * sh];
        big.getPixels(px, 0, sw, 0, 0, sw, sh);
        big.setPixels(mask(px, sw, sh), 0, sw, 0, 0, sw, sh);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setDither(true);
        float left = (W - w) / 2f;
        canvas.drawBitmap(big, null, new RectF(left, 0f, left + w, H), paint);
        big.recycle();
        return wrap(res, out);
    }

    /** A mark's bitmap as the tile draws it; also what {@link LogoCache} makes of one read back from its folder. */
    static Drawable wrap(Resources res, Bitmap out) {
        out.setHasMipMap(true);
        BitmapDrawable drawable = new BitmapDrawable(res, out);
        drawable.setFilterBitmap(true);
        drawable.setMipMap(true);
        return drawable;
    }
}
