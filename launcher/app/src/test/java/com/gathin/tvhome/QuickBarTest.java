package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class QuickBarTest {
    @Test public void aFreshBarShowsTheDefaultTiles() {
        assertArrayEquals(QuickBar.DEFAULTS, QuickBar.base(""));
        assertArrayEquals(QuickBar.DEFAULTS, QuickBar.base(null));
    }

    @Test public void hidingATileDropsItAndTheRestStayInOrder() {
        String saved = QuickBar.hide("", QuickBar.BRIGHTNESS);
        assertArrayEquals(new int[]{
                QuickBar.SETTINGS, QuickBar.PICTURE, QuickBar.PICTURE_OFF,
                QuickBar.AUDIO, QuickBar.SLEEP, QuickBar.NOTES}, QuickBar.base(saved));
        assertEquals(QuickBar.BRIGHTNESS, QuickBar.hidden(saved)[0]);
    }

    @Test public void hidingTheLastTileDoesNotBringTheDefaultsBack() {
        String saved = "";
        for (int id : QuickBar.DEFAULTS) saved = QuickBar.hide(saved, id);
        assertEquals("-", saved);
        assertEquals(0, QuickBar.base(saved).length);
    }

    @Test public void aHiddenTileCanBeShownAgainAtTheEnd() {
        String saved = QuickBar.show(QuickBar.hide("", QuickBar.SETTINGS), QuickBar.BLUETOOTH);
        int[] tiles = QuickBar.base(saved);
        assertEquals(QuickBar.BLUETOOTH, tiles[tiles.length - 1]);
        assertEquals(QuickBar.PICTURE, tiles[0]);
    }

    @Test public void moveSwapsWithTheNeighbourAndStopsAtTheEnds() {
        String saved = QuickBar.move("", QuickBar.PICTURE, -1);
        assertEquals(QuickBar.PICTURE, QuickBar.base(saved)[0]);
        assertEquals(QuickBar.SETTINGS, QuickBar.base(saved)[1]);
        assertEquals(saved, QuickBar.move(saved, QuickBar.PICTURE, -1));
    }

    @Test public void fullBrightnessIsClearAndOffIsBlack() {
        assertEquals(0, QuickBar.dimAlpha(100));
        assertEquals(255, QuickBar.dimAlpha(0));
        assertEquals(51, QuickBar.dimAlpha(80));
    }

    @Test public void cycleWrapsAndBrightnessStepsDown() {
        assertEquals(0, QuickBar.cycle(4, 5));
        assertEquals(100, QuickBar.brightness(0));
        assertEquals(20, QuickBar.brightness(4));
        assertEquals(100, QuickBar.brightness(5));
    }

    @Test public void aTileOutsideTheViewScrollsJustEnoughToShowWithMargin() {
        // Viewport 500 wide, nothing scrolled: a tile at 520-620 comes into view with 24 to spare on its right.
        assertEquals(144, QuickBar.scrollTarget(0, 500, 520, 620, 24));
        // Already in view: stay where we are.
        assertEquals(0, QuickBar.scrollTarget(0, 500, 100, 200, 24));
        // Scrolled right, the tile is off the left edge: bring it back with the margin.
        assertEquals(176, QuickBar.scrollTarget(300, 500, 200, 300, 24));
        // The first tile at the start never scrolls below zero.
        assertEquals(0, QuickBar.scrollTarget(60, 500, 10, 110, 24));
    }

    @Test public void aSpanWiderThanTheViewLinesUpWithItsLeftEdge() {
        assertEquals(76, QuickBar.scrollTarget(0, 300, 100, 450, 24));
    }

    @Test public void aDialWrapsPastBothEnds() {
        assertEquals(7, QuickBar.wrap(0, -1, 8));
        assertEquals(0, QuickBar.wrap(7, 1, 8));
        assertEquals(3, QuickBar.wrap(2, 1, 8));
        assertEquals(0, QuickBar.wrap(0, 1, 0));
    }

    @Test public void pictureModesAreTheEightTheTvAccepted() {
        assertEquals(8, QuickBar.PICTURE_MODES.length);
        assertEquals(4, QuickBar.indexOfMode(2));
        assertEquals(-1, QuickBar.indexOfMode(12));
        assertEquals(7, QuickBar.indexOfMode(0));
    }
}
