package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DialClockTest {
    @Test public void rollStartsAtZeroAndEndsAtOne() {
        assertEquals(0f, DialClock.progress(0), 0f);
        assertEquals(1f, DialClock.progress(DialClock.ROLL_MS), 0f);
        assertEquals(1f, DialClock.progress(5000), 0f);
    }

    @Test public void rollIsEasedOut() {
        assertTrue(DialClock.progress(DialClock.ROLL_MS / 2) > 0.5f);
    }

    @Test public void twelveHourClockHasNoLeadingZero() {
        assertArrayEquals(new int[]{DialClock.BLANK, 8, 4, 3, 0, 7}, DialClock.wheels(8, 43, 7, false));
        assertArrayEquals(new int[]{DialClock.BLANK, 8, 4, 3, 0, 7}, DialClock.wheels(20, 43, 7, false));
        assertArrayEquals(new int[]{1, 1, 0, 0, 5, 9}, DialClock.wheels(23, 0, 59, false));
    }

    @Test public void midnightAndNoonAreTwelve() {
        assertArrayEquals(new int[]{1, 2, 0, 5, 0, 0}, DialClock.wheels(0, 5, 0, false));
        assertArrayEquals(new int[]{1, 2, 0, 5, 0, 0}, DialClock.wheels(12, 5, 0, false));
    }

    @Test public void twentyFourHourClockKeepsBothHourDigits() {
        assertArrayEquals(new int[]{0, 8, 4, 3, 0, 7}, DialClock.wheels(8, 43, 7, true));
        assertArrayEquals(new int[]{2, 0, 4, 3, 0, 7}, DialClock.wheels(20, 43, 7, true));
    }

    // Each wheel turns only when its own digit changes: from :09 to :10 both seconds wheels, from :10 to :11 one.
    @Test public void onlyTheWheelsThatChangedDiffer() {
        int[] a = DialClock.wheels(8, 43, 10, false), b = DialClock.wheels(8, 43, 11, false);
        int changed = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) changed++;
        assertEquals(1, changed);
        a = DialClock.wheels(8, 43, 9, false);
        b = DialClock.wheels(8, 43, 10, false);
        changed = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) changed++;
        assertEquals(2, changed);
    }
}
