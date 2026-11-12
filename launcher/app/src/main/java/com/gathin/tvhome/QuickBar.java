package com.gathin.tvhome;

import java.util.Arrays;

/**
 * Which tiles the Settings-key bar shows, and in what order. The bar stays over the open app
 * (Netflix, for example). The Menu key is not one of these tiles and is never handled here.
 */
final class QuickBar {
    static final int SETTINGS = 0;
    static final int PICTURE = 1;
    static final int BRIGHTNESS = 2;
    static final int PICTURE_OFF = 3;
    static final int AUDIO = 4;
    static final int SLEEP = 5;
    static final int NOTES = 6;
    static final int BLUETOOTH = 7;
    static final int SOUND = 8;
    static final int AUTO_PICTURE = 9;
    static final int COLOR = 10;
    static final int LIGHT = 11;
    static final int WIDE = 12;
    static final int ACCESS = 13;
    static final int POWER = 14;
    static final int PARENTAL = 15;
    /** Not stored. Always drawn at the end of the row. */
    static final int EDIT = 16;
    static final int COUNT = 16;

    static final int[] DEFAULTS = {SETTINGS, PICTURE, BRIGHTNESS, PICTURE_OFF, AUDIO, SLEEP, NOTES};
    /** Screen brightness as a percent. 100 leaves the picture alone. */
    static final int[] BRIGHTNESS_STEPS = {100, 80, 60, 40, 20};
    /** Minutes until the screen blanks. 0 is off. */
    static final int[] SLEEP_MINUTES = {0, 15, 30, 60, 90};

    /**
     * Picture modes this TV takes, in dial order. Each number was sent to the Realtek panel's receiver and the
     * panel's Picture mode row then showed the name (Standard, Dynamic, Cinema, Low Blue, Film Maker, ECO, Game,
     * User). Modes the panel falls back from, such as PC Mode, IMAX Enhanced, Vivid, Gentle and Sport, are not here.
     */
    static final int[] PICTURE_MODES = {9, 8, 4, 14, 2, 11, 6, 0};
    static final String PICTURE_PACKAGE = "com.realtek.slices";
    static final String PICTURE_RECEIVER = "com.realtek.slices.SettingCustomReceiver";
    static final String PICTURE_ACTION = "com.realtek.slices.CONSOLE_CHANGE_PICTURE_MODE";
    /**
     * Geometry of the bar in dp. Every tile is one cell; an open dial or slider is two. PAD is the space between the
     * bar's edge and its tiles, PAD_V above and below them, MARGIN the least space left to the screen's edge.
     */
    static final int CELL_W = 100, CELL_H = 84, GAP = 8, PAD = 14, PAD_V = 12, MARGIN = 24;

    private QuickBar() {}

    /** Position of a picture mode number in {@link #PICTURE_MODES}, or -1. */
    static int indexOfMode(int mode) {
        for (int i = 0; i < PICTURE_MODES.length; i++) if (PICTURE_MODES[i] == mode) return i;
        return -1;
    }

    /** Moves an index by one step around a list of this size. */
    static int wrap(int index, int step, int size) {
        return size <= 0 ? 0 : Math.floorMod(index + step, size);
    }

    /**
     * Where to scroll a row so the span [left, right) is in view with margin to spare on each side. A span wider than
     * the viewport lines up with its left edge.
     */
    static int scrollTarget(int scrollX, int viewport, int left, int right, int margin) {
        if (right - left + 2 * margin >= viewport || left - margin < scrollX) return Math.max(0, left - margin);
        if (right + margin > scrollX + viewport) return right + margin - viewport;
        return scrollX;
    }

    /** Saved order. Empty means the defaults. "-" means the user hid every tile. */
    static int[] base(String saved) {
        if (saved == null || saved.isEmpty()) return DEFAULTS.clone();
        return parse(saved);
    }

    static int[] hidden(String saved) {
        boolean[] on = new boolean[COUNT];
        for (int id : base(saved)) on[id] = true;
        int n = 0;
        for (int i = 0; i < COUNT; i++) if (!on[i]) n++;
        int[] out = new int[n];
        int w = 0;
        for (int i = 0; i < COUNT; i++) if (!on[i]) out[w++] = i;
        return out;
    }

    static String hide(String saved, int id) {
        int[] ids = base(saved);
        int[] next = new int[ids.length];
        int n = 0;
        for (int value : ids) if (value != id) next[n++] = value;
        return join(Arrays.copyOf(next, n));
    }

    static String show(String saved, int id) {
        if (id < 0 || id >= COUNT) return join(base(saved));
        int[] ids = base(saved);
        for (int value : ids) if (value == id) return join(ids);
        int[] next = Arrays.copyOf(ids, ids.length + 1);
        next[ids.length] = id;
        return join(next);
    }

    /** Swap {@code id} one place left or right. A step off the end leaves the order as it is. */
    static String move(String saved, int id, int direction) {
        int[] ids = base(saved);
        int at = -1;
        for (int i = 0; i < ids.length; i++) if (ids[i] == id) at = i;
        int to = at + direction;
        if (at < 0 || to < 0 || to >= ids.length) return join(ids);
        int swap = ids[to];
        ids[to] = ids[at];
        ids[at] = swap;
        return join(ids);
    }

    static int cycle(int index, int size) {
        if (size <= 1) return 0;
        if (index < 0) index = 0;
        return (index + 1) % size;
    }

    static int brightness(int index) {
        int i = index % BRIGHTNESS_STEPS.length;
        if (i < 0) i += BRIGHTNESS_STEPS.length;
        return BRIGHTNESS_STEPS[i];
    }

    /** How dark the veil over the playing app is. 100 percent is clear. */
    static int dimAlpha(int percent) {
        if (percent >= 100) return 0;
        if (percent <= 0) return 255;
        return (100 - percent) * 255 / 100;
    }

    private static int[] parse(String saved) {
        if (saved == null || saved.isEmpty() || "-".equals(saved)) return new int[0];
        String[] parts = saved.split(",");
        int[] ids = new int[parts.length];
        int n = 0;
        for (String part : parts) {
            try {
                int id = Integer.parseInt(part.trim());
                if (id >= 0 && id < COUNT) ids[n++] = id;
            } catch (NumberFormatException ignored) {
                // a broken saved order drops that entry and keeps the rest
            }
        }
        return Arrays.copyOf(ids, n);
    }

    private static String join(int[] ids) {
        if (ids.length == 0) return "-";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ids.length; i++) {
            if (i > 0) out.append(',');
            out.append(ids[i]);
        }
        return out.toString();
    }
}
