package com.gathin.tvhome;

import android.content.Context;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

/**
 * The quick bar's button. There is no Info key on this remote, so the first spare press is stored
 * and used from then on. Navigation, volume, Home, Back, Menu and the gear are not candidates.
 */
final class KeyCapture {
    private static final String PREFS = "quick_bar";
    private static final String KEY = "keycode";

    private KeyCapture() {}

    static int saved(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 0);
    }

    static boolean matches(Context context, KeyEvent event) {
        int code = saved(context);
        return code != 0 && event.getKeyCode() == code;
    }

    /** Store this press and report it. False when the press is not a spare button. */
    static boolean remember(Context context, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) return false;
        if (!candidate(event)) return false;
        int code = event.getKeyCode();
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, code).apply();
        String name = KeyEvent.keyCodeToString(code);
        Log.i("KeyWatch", "mapped code=" + code + " scan=" + event.getScanCode() + " " + name);
        Toast.makeText(context, context.getString(R.string.quick_bar_mapped, name), Toast.LENGTH_SHORT).show();
        return true;
    }

    /** Every spare press, including ones that are not stored, so a later press can be read back. */
    static void log(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) return;
        if (!candidate(event)) return;
        Log.i("KeyWatch", "code=" + event.getKeyCode() + " scan=" + event.getScanCode()
                + " " + KeyEvent.keyCodeToString(event.getKeyCode()));
    }

    private static boolean candidate(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_UNKNOWN || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_SETTINGS
                || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
                || code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_POWER
                || code == KeyEvent.KEYCODE_WAKEUP) return false;
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) return false;
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) return false;
        if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN) return false;
        return code != KeyEvent.KEYCODE_MEDIA_PLAY && code != KeyEvent.KEYCODE_MEDIA_PAUSE
                && code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && code != KeyEvent.KEYCODE_MEDIA_NEXT
                && code != KeyEvent.KEYCODE_MEDIA_PREVIOUS && code != KeyEvent.KEYCODE_MEDIA_STOP
                && code != KeyEvent.KEYCODE_MEDIA_REWIND && code != KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
    }
}
