package com.gathin.tvhome;

import android.annotation.TargetApi;
import android.app.PendingIntent;
import android.app.slice.Slice;
import android.app.slice.SliceItem;
import android.app.slice.SliceManager;
import android.app.slice.SliceSpec;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reads and changes the settings the Realtek TV exposes as slices (content://com.realtek.menuslices), so the quick
 * bar can set them itself instead of sending the owner into TV Settings. The provider answers any app without a
 * permission prompt. A row of a slice is one of three things, found by its key:
 * <ul>
 *   <li>a picker: one action per choice, the chosen one marked "selected" (Sound style, Color temperature);</li>
 *   <li>a switch: one action that flips the setting, "selected" when it is on, whatever state is sent with it;</li>
 *   <li>a slider: one action that takes the value in {@code android.app.slice.extra.SLIDER_VALUE}.</li>
 * </ul>
 * Binding is a binder call into another app, so everything here runs off the main thread and answers on it.
 * A TV without these slices answers {@code found == false}, and the caller keeps what it did before.
 */
final class TvControl {
    static final String BASE = "content://com.realtek.menuslices/";
    private static final String EXTRA_SLIDER = "android.app.slice.extra.SLIDER_VALUE";
    private static final String EXTRA_TOGGLE = "android.app.slice.extra.TOGGLE_STATE";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** What one row holds. {@link #found} is false when the TV has no such row. */
    static final class Row {
        boolean found;
        /** A picker's choices in order, the one in force (or -1), and a switch's state. */
        String[] choices = new String[0];
        int selected = -1;
        boolean on;
        /** A slider's range and value. */
        int min, max, value;
        final List<PendingIntent> actions = new ArrayList<>();
    }

    interface Done {
        void run(Row row);
    }

    private TvControl() {
    }

    /** The row for {@code key} in the slice at {@code path} (under {@link #BASE}), read in the background. */
    static void read(Context context, String path, String key, Done done) {
        final Context app = context.getApplicationContext();
        IO.execute(() -> {
            final Row row = load(app, path, key);
            MAIN.post(() -> done.run(row));
        });
    }

    /** Picks choice {@code index}, then reads the row again. */
    static void pick(Context context, String path, String key, int index, Done done) {
        change(context, path, key, done, row -> index >= 0 && index < row.actions.size()
                ? row.actions.get(index) : null, null);
    }

    /** Makes a switch {@code on}. It is only fired when it is not already: firing flips it. */
    static void toggle(Context context, String path, String key, boolean on, Done done) {
        change(context, path, key, done, row -> row.on == on || row.actions.isEmpty() ? null : row.actions.get(0),
                new Intent().putExtra(EXTRA_TOGGLE, on));
    }

    /** Sets a slider to {@code value}, within its own range. */
    static void slide(Context context, String path, String key, int value, Done done) {
        change(context, path, key, done, row -> row.actions.isEmpty() ? null : row.actions.get(0),
                new Intent().putExtra(EXTRA_SLIDER, value));
    }

    private interface Choose {
        PendingIntent from(Row row);
    }

    private static void change(Context context, String path, String key, Done done, Choose choose, Intent extra) {
        final Context app = context.getApplicationContext();
        IO.execute(() -> {
            Row row = load(app, path, key);
            PendingIntent action = row.found ? choose.from(row) : null;
            if (action != null) {
                try {
                    action.send(app, 0, extra == null ? new Intent() : extra);
                    // The provider applies the change on its own thread; a read straight after can still see the old one.
                    Thread.sleep(250);
                } catch (PendingIntent.CanceledException | InterruptedException ignored) {
                }
                row = load(app, path, key);
            }
            final Row result = row;
            if (done != null) MAIN.post(() -> done.run(result));
        });
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static Row load(Context context, String path, String key) {
        Row row = new Row();
        // Slices came with Android 9; below that the TV's settings are not reachable from here.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return row;
        try {
            SliceManager manager = context.getSystemService(SliceManager.class);
            if (manager == null) return row;
            Set<SliceSpec> specs = new HashSet<>(Arrays.asList(
                    new SliceSpec("androidx.slice.LIST", 1), new SliceSpec("androidx.slice.LIST", 2),
                    new SliceSpec("androidx.app.slice.LIST", 1), new SliceSpec("androidx.app.slice.BASIC", 1)));
            Slice slice = manager.bindSlice(Uri.parse(BASE + path), specs);
            Slice found = slice == null ? null : find(slice, key);
            if (found == null) return row;
            row.found = true;
            List<String> names = new ArrayList<>();
            for (SliceItem item : found.getItems()) {
                String format = item.getFormat();
                if (SliceItem.FORMAT_INT.equals(format)) {
                    if ("SUBTYPE_SEEKBAR_MIN".equals(item.getSubType())) row.min = item.getInt();
                    else if ("SUBTYPE_SEEKBAR_MAX".equals(item.getSubType())) row.max = item.getInt();
                    else if ("SUBTYPE_SEEKBAR_VALUE".equals(item.getSubType())) row.value = item.getInt();
                } else if (SliceItem.FORMAT_SLICE.equals(format) && item.getHints().contains("shortcut")) {
                    for (SliceItem inner : item.getSlice().getItems()) {
                        if (!SliceItem.FORMAT_ACTION.equals(inner.getFormat())) continue;
                        if (inner.getAction() != null) row.actions.add(inner.getAction());
                        names.add(titleOf(inner.getSlice()));
                        boolean chosen = inner.getHints().contains("selected");
                        if (chosen) row.selected = row.actions.size() - 1;
                        if (row.actions.size() == 1) row.on = chosen;
                    }
                }
            }
            row.choices = names.toArray(new String[0]);
        } catch (RuntimeException e) {
            row.found = false;
        }
        return row;
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static String titleOf(Slice slice) {
        if (slice == null) return "";
        for (SliceItem item : slice.getItems()) {
            if (SliceItem.FORMAT_TEXT.equals(item.getFormat()) && item.getHints().contains("title")
                    && item.getText() != null) return item.getText().toString();
        }
        return "";
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static Slice find(Slice slice, String key) {
        for (SliceItem item : slice.getItems()) {
            if (SliceItem.FORMAT_TEXT.equals(item.getFormat()) && "TAG_KEY".equals(item.getSubType())
                    && item.getText() != null && key.contentEquals(item.getText())) return slice;
        }
        for (SliceItem item : slice.getItems()) {
            if (SliceItem.FORMAT_SLICE.equals(item.getFormat())) {
                Slice inner = find(item.getSlice(), key);
                if (inner != null) return inner;
            }
        }
        return null;
    }
}
