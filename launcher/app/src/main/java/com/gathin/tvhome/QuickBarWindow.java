package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaRouter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Bottom bar for the remote's Settings button (the gear or wrench), drawn over whatever is playing.
 * It is not an activity, so the app underneath is not sent away. The Menu button is not handled.
 * HomeKeyService or InputKeyService has to be running for the button to arrive while another app
 * is in front. On Home, with neither helper running, the bar is drawn in the Home window instead.
 */
final class QuickBarWindow {
    private static final String PREFS = "quick_bar";
    private static final Handler TIMER = new Handler(Looper.getMainLooper());

    private static Context host;
    private static View bar;
    private static View dim;
    private static View pictureOff;
    private static HorizontalScrollView scroller;
    private static LinearLayout row;
    private static TextView hint;
    private static String order = "";
    private static int focusId = QuickBar.SETTINGS;
    private static boolean editing;
    private static boolean moving;
    /** Brightness or sleep is open, so Left and Right change that control. -1 is tile navigation. */
    private static int adjust = -1;
    /** Audio and Picture mode are select dials, open inside their own tiles. */
    private static boolean audioOpen;
    private static boolean pictureOpen;
    private static int audioAt;
    private static int pictureAt;
    /** A TV setting's dial (Sound mode, Color, Wide mode) is open in this tile, or -1. Same dial, other entries. */
    private static int sliceOpen = -1;
    private static String[] sliceItems = new String[0];
    private static int sliceAt;
    /** What the TV says each of its own settings is now, read when the bar opens and after each change. */
    private static final java.util.Map<Integer, TvControl.Row> TV = new java.util.HashMap<>();
    /** The panel backlight answers, so Brightness moves it instead of dimming the picture with a veil. */
    private static boolean tvBacklight;
    /**
     * The picture mode last sent from this bar, a number from QuickBar.PICTURE_MODES, or -1. The TV offers no
     * public way to read the live one, so this is what the tile shows.
     */
    private static int pictureMode = -1;
    private static List<MediaRouter.RouteInfo> audioList = new ArrayList<>();
    private static int brightPct = 100;
    private static Typeface typeface;
    private static int bright = 0;
    private static int sleep = 0;
    /** Width in px of the bar: its tiles and padding, or the screen less a margin when they do not all fit. */
    private static int barWidth;

    /** Material 3 dark scheme, in the warm red of the Home theme. */
    static final int PRIMARY = 0xFFFFB3AE, ON_PRIMARY = 0xFF561E1B, PRIMARY_CONTAINER = 0xFF73332F,
            ON_PRIMARY_CONTAINER = 0xFFFFDAD7, SECONDARY_CONTAINER = 0xFF5D3F3D, TERTIARY = 0xFFE6C28C,
            SURFACE = 0xF2271D1E, SURFACE_HIGH = 0xFF322828, SURFACE_HIGHEST = 0xFF3D3233, ON_SURFACE = 0xFFF0DEDD,
            ON_SURFACE_VARIANT = 0xFFD8C2C0, OUTLINE_VARIANT = 0xFF534342, ERROR = 0xFFFFB4AB;
    private static Runnable sleepTask;
    private static final Set<Integer> REFUSED = new HashSet<>();
    private static String frontPackage = "";
    /** TV Settings opened from a tile or a menu, so the gear's bounce leaves it alone until this time. */
    private static long allowUntil;
    private static boolean backedSettings;
    /** The Back we send to leave TV Settings must not also close the bar. */
    private static boolean passBack;

    private QuickBarWindow() {}

    /** The helper that is allowed to draw the bar. Home wins when both helpers are bound. */
    static boolean owns(Context context) {
        if (HomeKeyService.running != null) return context == HomeKeyService.running;
        if (InputKeyService.running != null) return context == InputKeyService.running;
        return context instanceof Activity;
    }

    /** Put the dim and a running sleep timer back after the helper reconnects. */
    static void attach(Context context) {
        if (host != null && host != context) removeViews();
        host = context;
        SharedPreferences prefs = prefs(context);
        order = prefs.getString("order", "");
        bright = prefs.getInt("bright", 0);
        brightPct = prefs.getInt("bright_pct", QuickBar.brightness(bright));
        sleep = prefs.getInt("sleep", 0);
        pictureMode = prefs.getInt("pic_mode", -1);
        applyDim();
        long at = prefs.getLong("sleep_at", 0);
        long delay = at - SystemClock.elapsedRealtime();
        if (at > 0 && delay > 0) schedule(delay);
        else if (at > 0) prefs(context).edit().remove("sleep_at").apply();
    }

    static void dismissIfHost(Context context) {
        if (host != context) return;
        dismiss();
    }

    static void dismiss() {
        removeViews();
        host = null;
        if (sleepTask != null) TIMER.removeCallbacks(sleepTask);
    }

    /**
     * Settings opens or closes the bar. While it is up, Left, Right and Select stay here.
     * Volume and playback keys go on to the app. Menu always goes on to the app.
     * Returns true when this context ate the key.
     */
    static boolean handle(Context context, KeyEvent event, boolean settingsKey) {
        if (!owns(context)) return false;
        if (host != context) attach(context);
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            // Menu stays with the open app. It only drops a blanked picture, so the app can see it again.
            if (pictureOff != null && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) hidePicture();
            return false;
        }
        if (pictureOff != null) {
            if (isVolume(event)) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) hidePicture();
            return true;
        }
        if (settingsKey) {
            // Always eat the gear. On this board KEYCODE_SETTINGS is a global key: if it is not
            // consumed, com.google.android.tv.globalkeyhandler opens TV Settings.
            if (event.getAction() != KeyEvent.ACTION_UP || event.isCanceled()) return true;
            if (bar != null) {
                onMain(QuickBarWindow::hideBar);
                return true;
            }
            markGear();
            onMain(() -> show(context));
            return true;
        }
        if (bar == null) return false;
        return onKey(event);
    }

    private static boolean onKey(KeyEvent event) {
        int code = event.getKeyCode();
        boolean up = event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (passBack) {
                if (up) passBack = false;
                return false;
            }
            if (up) {
                if (audioOpen || pictureOpen || sliceOpen >= 0) {
                    closeDials();
                    rebuild();
                    return true;
                }
                if (adjust >= 0) {
                    adjust = -1;
                    rebuild();
                    return true;
                }
                if (moving) moving = false;
                else if (editing) editing = false;
                else {
                    hideBar();
                    return true;
                }
                rebuild();
            }
            return true;
        }
        // One row, so Up and Down have nothing to move to. They are swallowed so they do not reach the app behind.
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) return true;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (up) {
                int step = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                if (pictureOpen) {
                    pictureAt = QuickBar.wrap(pictureAt, step, QuickBar.PICTURE_MODES.length);
                } else if (sliceOpen >= 0) {
                    sliceAt = QuickBar.wrap(sliceAt, step, sliceItems.length);
                } else if (audioOpen) {
                    audioAt = QuickBar.wrap(audioAt, step, audioList.size());
                } else if (adjust == QuickBar.BRIGHTNESS) {
                    nudgeBright(step);
                    return true;
                } else if (adjust == QuickBar.SLEEP) {
                    nudgeSleep(step);
                    return true;
                } else if (moving) {
                    order = QuickBar.move(order, focusId, step);
                    save();
                } else {
                    focusId = neighbour(step);
                }
                rebuild();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (up) onSelect(event.getEventTime() - event.getDownTime() >= RemoteKeys.HOLD_MS);
            return true;
        }
        return false;
    }

    private static void onSelect(boolean held) {
        if (focusId == QuickBar.EDIT) {
            editing = !editing;
            moving = false;
            rebuild();
            return;
        }
        if (editing && held && !isHidden(focusId)) {
            moving = true;
            rebuild();
            return;
        }
        if (moving) {
            moving = false;
            rebuild();
            return;
        }
        if (editing) {
            order = isHidden(focusId) ? QuickBar.show(order, focusId) : QuickBar.hide(order, focusId);
            if (isHidden(focusId)) focusId = QuickBar.EDIT;
            save();
            rebuild();
            return;
        }
        if (focusId == QuickBar.BRIGHTNESS || focusId == QuickBar.SLEEP) {
            closeDials();
            adjust = adjust == focusId ? -1 : focusId;
            rebuild();
            return;
        }
        if (focusId == QuickBar.SOUND || focusId == QuickBar.COLOR || focusId == QuickBar.WIDE) {
            adjust = -1;
            audioOpen = false;
            pictureOpen = false;
            if (sliceOpen == focusId) applySlice();
            else openSlice(focusId);
            return;
        }
        if (focusId == QuickBar.AUTO_PICTURE || focusId == QuickBar.LIGHT) {
            closeDials();
            flipTv(focusId);
            return;
        }
        TvControl.Row tvPicture = TV.get(QuickBar.PICTURE);
        if (focusId == QuickBar.PICTURE && tvPicture != null && tvPicture.found) {
            adjust = -1;
            audioOpen = false;
            pictureOpen = false;
            if (sliceOpen == focusId) applySlice();
            else openSlice(focusId);
            return;
        }
        if (focusId == QuickBar.PICTURE) {
            adjust = -1;
            audioOpen = false;
            sliceOpen = -1;
            if (pictureOpen) {
                applyPicture();
            } else {
                pictureAt = Math.max(0, QuickBar.indexOfMode(pictureMode));
                pictureOpen = true;
                rebuild();
            }
            return;
        }
        if (focusId == QuickBar.AUDIO) {
            adjust = -1;
            pictureOpen = false;
            sliceOpen = -1;
            if (audioOpen) chooseAudio();
            else showAudio();
            return;
        }
        activate(focusId);
        rebuild();
    }

    /**
     * Sends the chosen picture mode to the TV's own settings app. Its receiver is exported and takes the mode as an
     * int extra, so this needs no permission; the app calls the TV's PQ.setPictureMode and refreshes its panel.
     */
    private static void applyPicture() {
        pictureOpen = false;
        int mode = QuickBar.PICTURE_MODES[QuickBar.wrap(pictureAt, 0, QuickBar.PICTURE_MODES.length)];
        try {
            host.getPackageManager().getPackageInfo(QuickBar.PICTURE_PACKAGE, 0);
            host.sendBroadcast(new Intent(QuickBar.PICTURE_ACTION)
                    .setComponent(new ComponentName(QuickBar.PICTURE_PACKAGE, QuickBar.PICTURE_RECEIVER))
                    .putExtra("mode", mode));
            pictureMode = mode;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            refuse(QuickBar.PICTURE);
        }
        save();
        rebuild();
    }

    /** The tile whose dial is open, or -1. */
    private static int dialId() {
        if (sliceOpen >= 0) return sliceOpen;
        if (pictureOpen) return QuickBar.PICTURE;
        if (audioOpen) return QuickBar.AUDIO;
        return adjust == QuickBar.SLEEP ? QuickBar.SLEEP : -1;
    }

    private static void activate(int id) {
        switch (id) {
            case QuickBar.SETTINGS:
                allowNextSettings();
                hideBar();
                try {
                    host.startActivity(SystemSettings.intent(host, Settings.ACTION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException | SecurityException e) {
                    Toast.makeText(host, R.string.not_available, Toast.LENGTH_SHORT).show();
                }
                return;
            case QuickBar.POWER:
                powerMenu();
                return;
            case QuickBar.PICTURE_OFF:
                hideBar();
                showPicture();
                return;
            case QuickBar.BLUETOOTH:
                if (!cycleAudio()) Toast.makeText(host, R.string.quick_bar_no_speaker, Toast.LENGTH_SHORT).show();
                break;
            case QuickBar.ACCESS:
                toggleCaptions();
                return;
            case QuickBar.PARENTAL:
                refuse(id);
                break;
            default:
                break;
        }
        save();
    }

    /** One note per tile. A TV that ignores the write still shows the choice on the tile. */
    private static void refuse(int id) {
        if (!REFUSED.add(id)) return;
        Toast.makeText(host, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    @SuppressWarnings("deprecation")
    private static boolean cycleAudio() {
        MediaRouter router = (MediaRouter) host.getSystemService(Context.MEDIA_ROUTER_SERVICE);
        if (router == null) return false;
        List<MediaRouter.RouteInfo> routes = new ArrayList<>();
        MediaRouter.RouteInfo current = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
        int selected = 0;
        for (int i = 0; i < router.getRouteCount(); i++) {
            MediaRouter.RouteInfo route = router.getRouteAt(i);
            if ((route.getSupportedTypes() & MediaRouter.ROUTE_TYPE_LIVE_AUDIO) == 0) continue;
            if (route.equals(current)) selected = routes.size();
            routes.add(route);
        }
        if (routes.size() <= 1) return false;
        MediaRouter.RouteInfo next = routes.get(QuickBar.cycle(selected, routes.size()));
        try {
            router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, next);
            return true;
        } catch (RuntimeException e) {
            refuse(QuickBar.AUDIO);
            return false;
        }
    }

    private static String tvPath(int id) {
        switch (id) {
            case QuickBar.PICTURE: return "MainMenu_Picture";
            case QuickBar.SOUND: return "MainMenu_Sound";
            case QuickBar.COLOR:
            case QuickBar.AUTO_PICTURE: return "MainMenu_Picture/Pic_Adv_Settings";
            case QuickBar.WIDE: return "MainMenu_Screen";
            case QuickBar.LIGHT:
            case QuickBar.BRIGHTNESS: return "MainMenu_Picture/Pic_Backlight";
            default: return null;
        }
    }

    private static String tvKey(int id) {
        switch (id) {
            case QuickBar.PICTURE: return "Pic_Picture_Mode";
            case QuickBar.SOUND: return "Sound_Item_Sound_Style";
            case QuickBar.COLOR: return "Pic_Color_Temperature";
            case QuickBar.WIDE: return "Dias_Pic_Aspect_Ratio";
            case QuickBar.AUTO_PICTURE: return "Pic_AI_PQ";
            case QuickBar.LIGHT: return "Pic_Dynamic_Backlight";
            case QuickBar.BRIGHTNESS: return "Pic_Backlight_SeekBar";
            default: return null;
        }
    }

    private static void closeDials() {
        audioOpen = false;
        pictureOpen = false;
        sliceOpen = -1;
    }

    /** Reads the TV's own value of every tile that is one of its settings, and redraws when the bar is open. */
    private static void refreshTv() {
        if (host == null) return;
        final int[] ids = {QuickBar.PICTURE, QuickBar.SOUND, QuickBar.COLOR, QuickBar.WIDE, QuickBar.AUTO_PICTURE, QuickBar.LIGHT,
                QuickBar.BRIGHTNESS};
        for (final int id : ids) {
            TvControl.read(host, tvPath(id), tvKey(id), row -> gotTv(id, row));
        }
    }

    private static void gotTv(int id, TvControl.Row row) {
        TV.put(id, row);
        if (id == QuickBar.BRIGHTNESS) {
            tvBacklight = row.found;
            if (row.found && adjust != QuickBar.BRIGHTNESS) brightPct = Math.max(row.min, Math.min(100, row.value));
        }
        if (bar != null) rebuild();
    }

    /** Opens the dial of a TV setting on the choices the TV lists, the one in force marked. */
    private static void openSlice(final int id) {
        TvControl.read(host, tvPath(id), tvKey(id), row -> {
            if (bar == null || focusId != id) return;
            TV.put(id, row);
            if (!row.found || row.choices.length == 0) {
                refuse(id);
                rebuild();
                return;
            }
            sliceItems = row.choices;
            sliceAt = Math.max(0, row.selected);
            sliceOpen = id;
            rebuild();
        });
    }

    private static void applySlice() {
        final int id = sliceOpen, at = sliceAt;
        sliceOpen = -1;
        rebuild();
        TvControl.pick(host, tvPath(id), tvKey(id), at, row -> gotTv(id, row));
    }

    /** A TV switch (AI picture, Dynamic backlight): the other state. */
    private static void flipTv(final int id) {
        TvControl.Row now = TV.get(id);
        if (now == null || !now.found) {
            refuse(id);
            return;
        }
        TvControl.toggle(host, tvPath(id), tvKey(id), !now.on, row -> gotTv(id, row));
    }

    private static void setBacklight(int percent) {
        TvControl.slide(host, tvPath(QuickBar.BRIGHTNESS), tvKey(QuickBar.BRIGHTNESS), percent, null);
    }

    /** The system power menu (power off, restart), over whatever is playing; not Settings. */
    private static void powerMenu() {
        hideBar();
        if (host instanceof AccessibilityService
                && ((AccessibilityService) host).performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)) {
            return;
        }
        Toast.makeText(host, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    private static boolean captionsOn() {
        try {
            return Settings.Secure.getInt(host.getContentResolver(), "accessibility_captioning_enabled", 0) == 1;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Subtitles on or off for apps that follow the system's caption setting. Needs the secure-settings grant. */
    private static void toggleCaptions() {
        try {
            Settings.Secure.putInt(host.getContentResolver(), "accessibility_captioning_enabled", captionsOn() ? 0 : 1);
        } catch (SecurityException e) {
            Toast.makeText(host, R.string.quick_bar_needs_grant, Toast.LENGTH_LONG).show();
        }
        rebuild();
    }

    private static void nudgeBright(int step) {
        brightPct = Math.max(tvBacklight ? 10 : 0, Math.min(100, brightPct + step * 5));
        if (tvBacklight) setBacklight(brightPct);
        else if (!writeBrightness(brightPct)) applyDim();
        save();
        rebuild();
    }

    private static void nudgeSleep(int step) {
        sleep = Math.floorMod(sleep + step, QuickBar.SLEEP_MINUTES.length);
        armSleep();
        save();
        rebuild();
    }

    @SuppressWarnings("deprecation")
    private static void showAudio() {
        audioList = audioRoutes();
        if (audioList.isEmpty()) {
            refuse(QuickBar.AUDIO);
            return;
        }
        audioAt = currentAudio();
        audioOpen = true;
        rebuild();
    }

    /** Position of the output that is in use in the list the dial shows, or 0. */
    @SuppressWarnings("deprecation")
    private static int currentAudio() {
        MediaRouter router = (MediaRouter) host.getSystemService(Context.MEDIA_ROUTER_SERVICE);
        MediaRouter.RouteInfo current = router == null ? null : router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
        for (int i = 0; i < audioList.size(); i++) if (audioList.get(i).equals(current)) return i;
        return 0;
    }

    @SuppressWarnings("deprecation")
    private static void chooseAudio() {
        audioOpen = false;
        if (audioAt >= 0 && audioAt < audioList.size()) {
            MediaRouter router = (MediaRouter) host.getSystemService(Context.MEDIA_ROUTER_SERVICE);
            try {
                if (router != null) router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, audioList.get(audioAt));
            } catch (RuntimeException e) {
                refuse(QuickBar.AUDIO);
            }
        }
        rebuild();
    }

    @SuppressWarnings("deprecation")
    private static List<MediaRouter.RouteInfo> audioRoutes() {
        List<MediaRouter.RouteInfo> routes = new ArrayList<>();
        MediaRouter router = host == null ? null : (MediaRouter) host.getSystemService(Context.MEDIA_ROUTER_SERVICE);
        if (router == null) return routes;
        for (int i = 0; i < router.getRouteCount(); i++) {
            MediaRouter.RouteInfo route = router.getRouteAt(i);
            if ((route.getSupportedTypes() & MediaRouter.ROUTE_TYPE_LIVE_AUDIO) == 0) continue;
            if (route.getName() == null || route.getName().length() == 0) continue;
            routes.add(route);
        }
        return routes;
    }

    private static Typeface face() {
        if (typeface == null && host != null) typeface = UiFont.get(host, R.string.font_medium);
        return typeface == null ? Typeface.DEFAULT : typeface;
    }

    /** Panel backlight. False when the firmware refuses the write, and the veil is used instead. */
    private static boolean writeBrightness(int percent) {
        try {
            Settings.System.putInt(host.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(host.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, percent * 255 / 100);
            remove(dim);
            dim = null;
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    private static void armSleep() {
        if (sleepTask != null) TIMER.removeCallbacks(sleepTask);
        int minutes = QuickBar.SLEEP_MINUTES[sleep % QuickBar.SLEEP_MINUTES.length];
        if (minutes <= 0) {
            prefs(host).edit().remove("sleep_at").apply();
            return;
        }
        long delay = minutes * 60_000L;
        prefs(host).edit().putLong("sleep_at", SystemClock.elapsedRealtime() + delay).apply();
        schedule(delay);
    }

    private static void schedule(long delay) {
        if (sleepTask != null) TIMER.removeCallbacks(sleepTask);
        sleepTask = () -> {
            if (host == null) return;
            prefs(host).edit().remove("sleep_at").apply();
            sleep = 0;
            save();
            // Standby when the helper is allowed to lock the screen. Otherwise blank the picture
            // and leave the app running, which is all a normal app can do.
            if (host instanceof AccessibilityService
                    && ((AccessibilityService) host).performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) {
                hideBar();
                return;
            }
            hideBar();
            showPicture();
        };
        TIMER.postDelayed(sleepTask, delay);
    }

    private static void show(Context context) {
        host = context;
        if (bar != null) return;
        LinearLayout stack = new LinearLayout(context);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setGravity(Gravity.CENTER_HORIZONTAL);
        stack.setClipChildren(false);
        // One row that scrolls sideways, its ends fading out. The scroll view has no padding of its own: its fading
        // edge clips to the padded area, which cut the focused tile's lifted outline and left a hard edge. The
        // breathing room is the row's padding instead, so it scrolls with the tiles.
        scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.setHorizontalFadingEdgeEnabled(true);
        scroller.setFadingEdgeLength(dp(28));
        GradientDrawable panel = new GradientDrawable();
        panel.setColor(SURFACE);
        panel.setCornerRadius(dp(28));
        scroller.setBackground(panel);
        row = new LinearLayout(context);
        row.setClipChildren(false);
        // The lifted, outlined focus tile draws into the padding above it, which a padded row clips by default.
        row.setClipToPadding(false);
        row.setPadding(dp(QuickBar.PAD), dp(QuickBar.PAD_V), dp(QuickBar.PAD), dp(QuickBar.PAD_V));
        scroller.addView(row, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        stack.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        hint = new TextView(context);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f);
        hint.setTextColor(0xB3FFFFFF);
        hint.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
        hint.setTypeface(face());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(10);
        stack.addView(hint, hp);
        try {
            rebuild();
        } catch (RuntimeException e) {
            Log.e("QuickBar", "bar layout failed", e);
        }
        try {
            windowManager().addView(stack, barParams());
        } catch (RuntimeException e) {
            Log.e("QuickBar", "overlay refused", e);
            scroller = null;
            row = null;
            hint = null;
            return;
        }
        bar = stack;
        refreshTv();
    }

    private static void hideBar() {
        if (bar != null) {
            try {
                windowManager().removeView(bar);
            } catch (RuntimeException ignored) {
            }
        }
        bar = null;
        scroller = null;
        row = null;
        hint = null;
        editing = false;
        moving = false;
        adjust = -1;
        audioOpen = false;
        pictureOpen = false;
        QuickDial.reset();
    }

    /** Lays every enabled tile out in one row; the row scrolls so the focused tile stays in view. */
    private static void rebuild() {
        if (row == null) return;
        row.removeAllViews();
        List<Integer> ids = new ArrayList<>();
        for (int id : QuickBar.base(order)) ids.add(id);
        if (editing) for (int id : QuickBar.hidden(order)) ids.add(id);
        ids.add(QuickBar.EDIT);
        if (!ids.contains(focusId)) focusId = ids.get(0);
        int open = dialId();
        if (open < 0) QuickDial.reset();
        int cell = dp(QuickBar.CELL_W), gap = dp(QuickBar.GAP);
        int pad = dp(QuickBar.PAD);
        int x = pad, focusLeft = 0, focusRight = 0;
        for (int i = 0; i < ids.size(); i++) {
            int id = ids.get(i);
            boolean wide = id == open || (id == QuickBar.BRIGHTNESS && adjust == id);
            int w = wide ? 2 * cell + gap : cell;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, dp(QuickBar.CELL_H));
            if (i > 0) {
                lp.setMarginStart(gap);
                x += gap;
            }
            if (id == focusId) {
                focusLeft = x;
                focusRight = x + w;
            }
            row.addView(tile(id), lp);
            x += w;
        }
        if (hint != null) hint.setText(hintText());
        // The window is as wide as the tiles, or the screen less a margin when they do not all fit. A wrap-content
        // overlay is first measured against a narrow default width and keeps it, so the width is set here instead.
        int screen = host.getResources().getDisplayMetrics().widthPixels;
        barWidth = Math.min(x + pad, screen - 2 * dp(QuickBar.MARGIN));
        if (bar != null && bar.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) bar.getLayoutParams();
            if (lp.width != barWidth) {
                lp.width = barWidth;
                try {
                    windowManager().updateViewLayout(bar, lp);
                } catch (RuntimeException ignored) {
                }
            }
        }
        final int left = focusLeft, right = focusRight, viewport = barWidth;
        if (scroller != null) {
            scroller.post(() -> {
                if (scroller == null) return;
                int to = QuickBar.scrollTarget(scroller.getScrollX(), viewport, left, right, dp(QuickBar.PAD));
                if (to != scroller.getScrollX()) scroller.smoothScrollTo(to, 0);
            });
        }
    }

    /**
     * One Material card. Every tile has the same parts in the same places: a tonal icon at the top, the title and a
     * value line at the bottom (blank when there is nothing to say, so titles line up across the row). Focus is a
     * primary container with an outline. A dial or slider tile is two cells wide and keeps the icon and title on top.
     */
    private static View tile(int id) {
        boolean focused = id == focusId, isEdit = id == QuickBar.EDIT;
        boolean dial = id == dialId(), slider = id == QuickBar.BRIGHTNESS && adjust == id;
        FrameLayout root = new FrameLayout(host);
        root.setTag(id);
        GradientDrawable card = new GradientDrawable();
        card.setCornerRadius(dp(18));
        if (focused) {
            card.setColor(PRIMARY_CONTAINER);
            card.setStroke(Math.max(2, dp(1.5f)), moving ? TERTIARY : PRIMARY);
            root.setTranslationY(-dp(3));
        } else if (editing || isEdit) {
            card.setColor(0);
            card.setStroke(Math.max(1, dp(1)), OUTLINE_VARIANT);
            if (editing && isHidden(id)) root.setAlpha(0.5f);
        } else {
            card.setColor(SURFACE_HIGH);
        }
        root.setBackground(card);
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(11), dp(11), dp(11), dp(10));
        root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        int ink = focused ? ON_PRIMARY_CONTAINER : ON_SURFACE;
        int quiet = focused ? ON_PRIMARY_CONTAINER : ON_SURFACE_VARIANT;
        LinearLayout head = new LinearLayout(host);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconCircle(id, focused), new LinearLayout.LayoutParams(dp(22), dp(22)));
        if (dial || slider) {
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            np.setMarginStart(dp(8));
            head.addView(label(titleOf(id), 10f, ink), np);
        }
        column.addView(head);
        column.addView(new View(host), new LinearLayout.LayoutParams(1, 0, 1f));
        if (dial) {
            QuickDial select = new QuickDial(host);
            select.set(id, dialItems(id), dialAt(id), dialApplied(id), face());
            column.addView(select, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(28)));
        } else if (slider) {
            LinearLayout line = new LinearLayout(host);
            line.setGravity(Gravity.CENTER_VERTICAL);
            QuickSlider level = new QuickSlider(host);
            level.set(brightPct, true, 0x33FFFFFF);
            line.addView(level, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            line.addView(label(brightPct + "%", 9.5f, ink));
            column.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(28)));
        } else {
            column.addView(label(titleOf(id), 10f, ink));
            LinearLayout valueRow = new LinearLayout(host);
            valueRow.setGravity(Gravity.CENTER_VERTICAL);
            String value = valueOf(id);
            if (editing && !isEdit) {
                TextView chip = label(value, 8f, focused ? ON_PRIMARY : ON_SURFACE);
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(dp(8));
                pill.setColor(focused ? PRIMARY : SURFACE_HIGHEST);
                chip.setBackground(pill);
                chip.setPadding(dp(7), dp(1), dp(7), dp(1));
                valueRow.addView(chip);
            } else {
                // A blank value still takes its line, so every title sits at the same height.
                valueRow.addView(label(value.length() > 0 ? value : " ", 8.5f, quiet));
                if (id == QuickBar.BRIGHTNESS) {
                    QuickSlider level = new QuickSlider(host);
                    level.set(brightPct, false, focused ? 0x2EFFFFFF : SECONDARY_CONTAINER);
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(4), 1f);
                    sp.setMarginStart(dp(8));
                    valueRow.addView(level, sp);
                }
            }
            column.addView(valueRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(14)));
        }
        if (id == QuickBar.SLEEP && sleep > 0 && !editing) {
            View dot = new View(host);
            GradientDrawable light = new GradientDrawable();
            light.setShape(GradientDrawable.OVAL);
            light.setColor(ERROR);
            dot.setBackground(light);
            FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(dp(6), dp(6), Gravity.TOP | Gravity.END);
            dp.setMargins(0, dp(14), dp(14), 0);
            root.addView(dot, dp);
        }
        return root;
    }

    private static View iconCircle(int id, boolean focused) {
        FrameLayout circle = new FrameLayout(host);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(focused ? PRIMARY : SECONDARY_CONTAINER);
        circle.setBackground(disc);
        int icon = iconOf(id);
        if (icon != 0) {
            ImageView glyph = new ImageView(host);
            glyph.setImageResource(icon);
            glyph.setColorFilter(focused ? ON_PRIMARY : ON_PRIMARY_CONTAINER);
            circle.addView(glyph, new FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER));
        }
        return circle;
    }

    private static TextView label(String text, float size, int color) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setTextColor(color);
        view.setTypeface(face());
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        return view;
    }

    /** The entries of the dial in tile id. */
    private static String[] dialItems(int id) {
        if (id == sliceOpen) return sliceItems;
        if (id == QuickBar.PICTURE) return host.getResources().getStringArray(R.array.quick_bar_picture_modes);
        String[] out;
        if (id == QuickBar.AUDIO) {
            out = new String[audioList.size()];
            for (int i = 0; i < out.length; i++) {
                CharSequence name = audioList.get(i).getName();
                out[i] = name == null ? "" : name.toString();
            }
            return out;
        }
        out = new String[QuickBar.SLEEP_MINUTES.length];
        for (int i = 0; i < out.length; i++) {
            int minutes = QuickBar.SLEEP_MINUTES[i];
            out[i] = minutes == 0 ? host.getString(R.string.quick_bar_off)
                    : host.getString(R.string.race_countdown_minutes, minutes);
        }
        return out;
    }

    private static int dialAt(int id) {
        if (id == sliceOpen) return sliceAt;
        return id == QuickBar.PICTURE ? pictureAt : id == QuickBar.AUDIO ? audioAt : sleep;
    }

    /** The entry already in force, which the dial marks with a check; Sleep applies as it scrolls, so none. */
    private static int dialApplied(int id) {
        TvControl.Row tv = TV.get(id);
        if (id == sliceOpen) return tv == null ? -1 : tv.selected;
        if (id == QuickBar.PICTURE) return QuickBar.indexOfMode(pictureMode);
        return id == QuickBar.AUDIO ? currentAudio() : -1;
    }

    private static String hintText() {
        if (moving) return host.getString(R.string.quick_bar_hint_moving);
        if (editing) return host.getString(R.string.quick_bar_hint_edit);
        if (pictureOpen || audioOpen || sliceOpen >= 0) return host.getString(R.string.quick_bar_hint_dial);
        if (adjust == QuickBar.SLEEP) return host.getString(R.string.quick_bar_hint_sleep);
        if (adjust >= 0) return host.getString(R.string.quick_bar_hint_adjust);
        return host.getString(R.string.quick_bar_hint);
    }

    private static int iconOf(int id) {
        switch (id) {
            case QuickBar.SETTINGS: return R.drawable.ic_settings;
            case QuickBar.PICTURE: return R.drawable.ic_picture;
            case QuickBar.BRIGHTNESS: return R.drawable.ic_qs_brightness;
            case QuickBar.PICTURE_OFF: return R.drawable.ic_qs_picture_off;
            case QuickBar.AUDIO: return R.drawable.ic_av;
            case QuickBar.SLEEP: return R.drawable.ic_qs_sleep;
            case QuickBar.NOTES: return R.drawable.ic_qs_notes;
            case QuickBar.BLUETOOTH: return R.drawable.ic_bluetooth;
            case QuickBar.SOUND: return R.drawable.ic_qs_sound;
            case QuickBar.AUTO_PICTURE: return R.drawable.ic_qs_auto;
            case QuickBar.COLOR: return R.drawable.ic_qs_color;
            case QuickBar.LIGHT: return R.drawable.ic_qs_light;
            case QuickBar.WIDE: return R.drawable.ic_qs_wide;
            case QuickBar.ACCESS: return R.drawable.ic_qs_access;
            case QuickBar.POWER: return R.drawable.ic_qs_power;
            case QuickBar.PARENTAL: return R.drawable.ic_qs_parental;
            default: return editing ? R.drawable.ic_qs_done : R.drawable.ic_qs_edit;
        }
    }

    private static String titleOf(int id) {
        switch (id) {
            case QuickBar.SETTINGS: return host.getString(R.string.quick_bar_settings);
            case QuickBar.PICTURE: return host.getString(R.string.quick_bar_picture);
            case QuickBar.BRIGHTNESS: return host.getString(R.string.quick_bar_brightness);
            case QuickBar.PICTURE_OFF: return host.getString(R.string.quick_bar_picture_off);
            case QuickBar.AUDIO: return host.getString(R.string.quick_bar_audio);
            case QuickBar.SLEEP: return host.getString(R.string.quick_bar_sleep);
            case QuickBar.NOTES: return host.getString(R.string.quick_bar_notes);
            case QuickBar.BLUETOOTH: return host.getString(R.string.quick_bar_bluetooth);
            case QuickBar.SOUND: return host.getString(R.string.quick_bar_sound);
            case QuickBar.AUTO_PICTURE: return host.getString(R.string.quick_bar_auto_picture);
            case QuickBar.COLOR: return host.getString(R.string.quick_bar_color);
            case QuickBar.LIGHT: return host.getString(R.string.quick_bar_light);
            case QuickBar.WIDE: return host.getString(R.string.quick_bar_wide);
            case QuickBar.ACCESS: return host.getString(R.string.quick_bar_access);
            case QuickBar.POWER: return host.getString(R.string.quick_bar_power);
            case QuickBar.PARENTAL: return host.getString(R.string.quick_bar_parental);
            default: return host.getString(editing ? R.string.quick_bar_done : R.string.quick_bar_edit);
        }
    }

    private static String valueOf(int id) {
        if (id == QuickBar.EDIT) return "";
        if (editing) {
            if (moving && id == focusId) return host.getString(R.string.quick_bar_move);
            return host.getString(isHidden(id) ? R.string.quick_bar_show : R.string.quick_bar_hide);
        }
        switch (id) {
            case QuickBar.PICTURE: {
                TvControl.Row tv = TV.get(id);
                if (tv != null && tv.found && tv.selected >= 0 && tv.selected < tv.choices.length) {
                    return tv.choices[tv.selected];
                }
                int at = QuickBar.indexOfMode(pictureMode);
                return at < 0 ? "" : host.getResources().getStringArray(R.array.quick_bar_picture_modes)[at];
            }
            case QuickBar.BLUETOOTH:
            case QuickBar.AUDIO: return audioName();
            case QuickBar.BRIGHTNESS: return brightPct + "%";
            case QuickBar.PICTURE_OFF:
                return host.getString(pictureOff != null ? R.string.quick_bar_on : R.string.quick_bar_off);
            case QuickBar.SLEEP:
                int minutes = QuickBar.SLEEP_MINUTES[sleep % QuickBar.SLEEP_MINUTES.length];
                return minutes == 0 ? host.getString(R.string.quick_bar_off)
                        : host.getString(R.string.race_countdown_minutes, minutes);
            case QuickBar.SOUND:
            case QuickBar.COLOR:
            case QuickBar.WIDE: {
                TvControl.Row row = TV.get(id);
                if (row == null) return "";
                return !row.found ? host.getString(R.string.not_available)
                        : row.selected >= 0 && row.selected < row.choices.length ? row.choices[row.selected] : "";
            }
            case QuickBar.AUTO_PICTURE:
            case QuickBar.LIGHT: {
                TvControl.Row row = TV.get(id);
                if (row == null) return "";
                return !row.found ? host.getString(R.string.not_available)
                        : host.getString(row.on ? R.string.quick_bar_on : R.string.quick_bar_off);
            }
            case QuickBar.ACCESS:
                return host.getString(captionsOn() ? R.string.quick_bar_on : R.string.quick_bar_off);
            case QuickBar.NOTES: return host.getString(R.string.quick_bar_none);
            case QuickBar.PARENTAL:
                return host.getString(R.string.not_available);
            default:
                return "";
        }
    }

    @SuppressWarnings("deprecation")
    private static String audioName() {
        MediaRouter router = (MediaRouter) host.getSystemService(Context.MEDIA_ROUTER_SERVICE);
        if (router == null) return host.getString(R.string.not_available);
        MediaRouter.RouteInfo selected = router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
        if (selected == null || selected.getName() == null) return host.getString(R.string.quick_bar_off);
        return selected.getName().toString();
    }

    private static boolean isHidden(int id) {
        for (int hidden : QuickBar.hidden(order)) if (hidden == id) return true;
        return false;
    }

    private static int neighbour(int step) {
        List<Integer> tiles = new ArrayList<>();
        for (int id : QuickBar.base(order)) tiles.add(id);
        if (editing) for (int id : QuickBar.hidden(order)) tiles.add(id);
        tiles.add(QuickBar.EDIT);
        int at = tiles.indexOf(focusId);
        if (at < 0) return tiles.get(0);
        int to = at + step;
        if (to < 0 || to >= tiles.size()) return focusId;
        return tiles.get(to);
    }

    private static void applyDim() {
        int alpha = QuickBar.dimAlpha(brightPct);
        if (alpha == 0) {
            remove(dim);
            dim = null;
            return;
        }
        if (host == null) return;
        if (dim == null) {
            dim = new View(host);
            dim.setBackgroundColor(Color.argb(alpha, 0, 0, 0));
            try {
                windowManager().addView(dim, fullParams());
            } catch (RuntimeException e) {
                dim = null;
                return;
            }
            // A new veil is the top window. Put the bar back above it.
            if (bar != null) {
                try {
                    windowManager().removeView(bar);
                    windowManager().addView(bar, barParams());
                } catch (RuntimeException e) {
                    bar = null;
                    scroller = null;
                    row = null;
                    hint = null;
                }
            }
        } else {
            dim.setBackgroundColor(Color.argb(alpha, 0, 0, 0));
        }
    }

    private static void showPicture() {
        if (host == null || pictureOff != null) return;
        pictureOff = new View(host);
        pictureOff.setBackgroundColor(Color.BLACK);
        try {
            windowManager().addView(pictureOff, fullParams());
        } catch (RuntimeException e) {
            pictureOff = null;
        }
    }

    private static void hidePicture() {
        remove(pictureOff);
        pictureOff = null;
    }

    private static void removeViews() {
        remove(bar);
        remove(dim);
        remove(pictureOff);
        bar = null;
        dim = null;
        pictureOff = null;
        scroller = null;
        row = null;
        hint = null;
        editing = false;
        moving = false;
        adjust = -1;
        audioOpen = false;
        typeface = null;
    }

    private static void remove(View view) {
        if (view == null || host == null) return;
        try {
            windowManager().removeView(view);
        } catch (RuntimeException ignored) {
        }
    }

    private static WindowManager.LayoutParams barParams() {
        WindowManager.LayoutParams params = baseParams();
        params.width = barWidth > 0 ? barWidth : WindowManager.LayoutParams.WRAP_CONTENT;
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.y = dp(20);
        return params;
    }

    private static WindowManager.LayoutParams fullParams() {
        WindowManager.LayoutParams params = baseParams();
        params.width = WindowManager.LayoutParams.MATCH_PARENT;
        params.height = WindowManager.LayoutParams.MATCH_PARENT;
        params.gravity = Gravity.TOP | Gravity.START;
        return params;
    }

    private static WindowManager.LayoutParams baseParams() {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= 30) params.setFitInsetsTypes(0);
        if (host instanceof Activity) {
            params.token = ((Activity) host).getWindow().getDecorView().getWindowToken();
        }
        return params;
    }

    /**
     * The gear was pressed. The system may still open TV Settings on its own; {@link #noteWindow}
     * sends that back. Showing the bar here covers the case where the helper sees the key first.
     */
    private static void markGear() {
        backedSettings = false;
    }

    /** A menu or tile is about to open TV Settings. The gear bounce ignores it for a moment. */
    static void allowNextSettings() {
        allowUntil = SystemClock.uptimeMillis() + 2500;
    }

    /**
     * HomeKeyService reports the window that just came forward. The gear never reaches the helper
     * on this board: the global key handler opens TV Settings itself. That screen is sent back
     * and the bar is shown over the app that was playing.
     */
    static void noteWindow(CharSequence pkg, CharSequence cls) {
        frontPackage = pkg == null ? "" : pkg.toString();
        boolean mainSettings = "com.android.tv.settings".contentEquals(pkg)
                && cls != null && cls.toString().endsWith(".MainSettings");
        if (!mainSettings) {
            backedSettings = false;
            return;
        }
        if (SystemClock.uptimeMillis() < allowUntil || backedSettings) return;
        backedSettings = true;
        Log.i("QuickBar", "TV Settings came forward from the gear");
        onMain(() -> {
            if (host != null && bar == null) show(host);
        });
        if (host instanceof AccessibilityService) {
            passBack = true;
            TIMER.postDelayed(() -> passBack = false, 800);
            ((AccessibilityService) host).performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        }
    }

    private static void onMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) action.run();
        else TIMER.post(action);
    }

    private static int overlayType() {
        if (host instanceof AccessibilityService) return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        // Hosted by Home, the bar is a panel attached to Home's own window: a plain TYPE_APPLICATION window with
        // that window's token is refused ("token is not valid").
        return WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
    }

    private static WindowManager windowManager() {
        return (WindowManager) host.getSystemService(Context.WINDOW_SERVICE);
    }

    private static void save() {
        if (host == null) return;
        prefs(host).edit()
                .putString("order", order)
                .putInt("bright", bright)
                .putInt("bright_pct", brightPct)
                .putInt("sleep", sleep)
                .putInt("pic_mode", pictureMode)
                .apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean isVolume(KeyEvent event) {
        int code = event.getKeyCode();
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    private static int dp(float value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}
