package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EyesViewTest {
    @Test public void lidClosesHoldsAndOpens() {
        assertEquals(0f, EyesView.lid(0), 0f);
        assertEquals(1f, EyesView.lid(EyesView.CLOSE_MS), 0f);
        assertEquals(1f, EyesView.lid(EyesView.CLOSE_MS + EyesView.SHUT_MS - 1), 0f);
        assertEquals(0f, EyesView.lid(EyesView.CLOSE_MS + EyesView.SHUT_MS + EyesView.OPEN_MS), 0f);
    }

    @Test public void lidIsHalfShutHalfwayThroughClosing() {
        assertEquals(0.5f, EyesView.lid(EyesView.CLOSE_MS / 2), 0.01f);
    }

    // Only the red of the iris is cut out: lid, lashes and the white of the eye stay where they are.
    @Test public void onlyRedPixelsBelongToTheIris() {
        assertEquals(255, EyesView.irisAlpha(0xFFC01018, 5f, 30f));
        assertEquals(255, EyesView.irisAlpha(0xFF5A0A10, 5f, 30f));
        assertEquals(0, EyesView.irisAlpha(0xFF6A6870, 5f, 30f));
        assertEquals(0, EyesView.irisAlpha(0xFF080406, 5f, 30f));
    }

    @Test public void irisFadesOutAtTheCirclesEdge() {
        assertEquals(0, EyesView.irisAlpha(0xFFC01018, 30f, 30f));
        assertEquals(128, EyesView.irisAlpha(0xFFC01018, 29f, 30f), 1);
    }

    @Test public void blinksArePostedOnlyWhileAllowedAndVisible() {
        assertEquals(true, EyesView.blinkDue(true, true));
        assertEquals(false, EyesView.blinkDue(false, true));
        assertEquals(false, EyesView.blinkDue(true, false));
    }

    @Test public void spinSettlesOnZero() {
        assertTrue(EyesView.spinAngle(0) > 360f);
        assertEquals(0f, EyesView.spinAngle(EyesView.SPIN_MS), 0f);
        assertTrue(EyesView.spinAngle(EyesView.SPIN_MS / 2) < EyesView.spinAngle(EyesView.SPIN_MS / 4));
    }
}
