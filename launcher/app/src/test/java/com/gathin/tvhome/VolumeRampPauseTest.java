package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class VolumeRampPauseTest {
    // FLAG_REQUEST_FILTER_KEY_EVENTS is 0x20; 0x02 stands for any other flag the service declares.
    @Test public void pauseDropsOnlyTheKeyFilterFlag() {
        assertEquals(0x02, VolumeRampPause.flags(0x22, false));
    }

    @Test public void resumePutsTheKeyFilterFlagBack() {
        assertEquals(0x22, VolumeRampPause.flags(0x02, true));
    }

    @Test public void repeatedCallsChangeNothing() {
        assertEquals(0x02, VolumeRampPause.flags(0x02, false));
        assertEquals(0x22, VolumeRampPause.flags(0x22, true));
    }
}
