package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LogoMaskTest {
    private static int[] flat(int w, int h, int background) {
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, background);
        return px;
    }

    // A white mark on a flat blue banner: the mark stays, the background goes.
    @Test public void markOnAFlatBackgroundIsKept() {
        int w = 50, h = 50;
        int[] px = flat(w, h, 0xFF0A78FF);
        px[25 * w + 25] = 0xFFFFFFFF;
        LogoMask.mask(px, w, h);
        assertEquals(0xFF000000 | LogoMask.GREY, px[25 * w + 25]);
        assertEquals(LogoMask.GREY, px[10 * w + 10]);
    }

    // Artwork with a transparent border is already a mark: its shape is kept, in grey.
    @Test public void transparentArtworkKeepsItsShape() {
        int w = 50, h = 50;
        int[] px = flat(w, h, 0x00000000);
        px[25 * w + 25] = 0xFFE50914;
        LogoMask.mask(px, w, h);
        assertEquals(0xFF000000 | LogoMask.GREY, px[25 * w + 25]);
        assertEquals(LogoMask.GREY, px[0]);
    }

    // A dark banner with a lighter corner (Zee 5): the corner is background too, only the bright mark stays.
    @Test public void lighterCornerOfADarkBannerIsNotAMark() {
        int w = 50, h = 50;
        int[] px = flat(w, h, 0xFF0C0C14);
        for (int y = 30; y < h; y++) for (int x = 0; x < 20; x++) px[y * w + x] = 0xFF5A5A6E;
        px[25 * w + 25] = 0xFFFFFFFF;
        LogoMask.mask(px, w, h);
        assertEquals(0xFF000000 | LogoMask.GREY, px[25 * w + 25]);
        assertEquals(LogoMask.GREY, px[40 * w + 10]);
    }

    @Test public void rampIsClampedAtBothEnds() {
        assertEquals(0, LogoMask.ramp(10, 28, 90));
        assertEquals(255, LogoMask.ramp(200, 28, 90));
    }

    // The middle of the ramp eases, so an anti-aliased edge stays a soft grey instead of a hard step.
    @Test public void rampEasesThroughTheMiddle() {
        assertEquals(128, LogoMask.ramp(42, 14, 70));
        int w = 50, h = 50;
        int[] px = flat(w, h, 0xFF0A78FF);
        px[25 * w + 25] = 0xFF2A78FF;
        LogoMask.mask(px, w, h);
        int alpha = px[25 * w + 25] >>> 24;
        assertEquals(true, alpha > 0 && alpha < 255);
    }

    // An adaptive icon: a transparent border, a flat plate and a small glyph. The plate goes, the glyph stays.
    @Test public void flatPlateBehindAGlyphIsNotTheMark() {
        int w = 50, h = 50;
        int[] px = flat(w, h, 0x00000000);
        for (int y = 4; y < 46; y++) for (int x = 4; x < 46; x++) px[y * w + x] = 0xFF0A78FF;
        px[25 * w + 25] = 0xFFFFFFFF;
        LogoMask.mask(px, w, h);
        assertEquals(0xFF000000 | LogoMask.GREY, px[25 * w + 25]);
        assertEquals(LogoMask.GREY, px[20 * w + 20]);
        assertEquals(LogoMask.GREY, px[0]);
    }
}
