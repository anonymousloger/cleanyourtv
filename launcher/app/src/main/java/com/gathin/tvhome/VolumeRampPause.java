package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * volume_ramp_pause: on firmware where a bound key-filtering helper makes a held volume key step once per press
 * and the helper never receives the volume key itself (Formenty FEL75P, Realtek Google TV 14: the window manager
 * handles it before the filter, so consume_volume_keys has nothing to repeat). The TV announces each volume
 * change, so the helper stops filtering for PAUSE_MS after one: the first tap moves one step, and a volume key
 * held within the pause ramps as it does with no helper bound. Every step of the ramp renews the pause. The remote
 * buttons the helpers answer do nothing until it ends, and a burst of volume events cannot keep
 * them dead for more than MAX_PAUSE_MS. start() puts filtering back, so a pause that never
 * finished does not leave the remote's mapped buttons dead. Off until config turns it on; started
 * only with key_filter on and gamepad_passthrough off, which owns the same flag.
 */
final class VolumeRampPause extends BroadcastReceiver implements Runnable {
    static final long PAUSE_MS = 2000;
    /** A held volume key renews the pause. A stream of volume events must not leave mapping off. */
    static final long MAX_PAUSE_MS = 8000;
    private static final int FILTER = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;

    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** What we last asked the system for. getServiceInfo can still show the old flag after it was dropped. */
    private boolean filtering = true;
    private boolean applied;
    private long burstStart;

    VolumeRampPause(AccessibilityService service) {
        this.service = service;
    }

    /** The service flags with key filtering on or off, every other flag kept. */
    static int flags(int flags, boolean filter) {
        return filter ? flags | FILTER : flags & ~FILTER;
    }

    void start() {
        // A pause that never put the filter back leaves every mapped button dead and volume ramping.
        filter(true);
        IntentFilter filter = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (Build.VERSION.SDK_INT >= 33) service.registerReceiver(this, filter, Context.RECEIVER_EXPORTED);
        else service.registerReceiver(this, filter);
    }

    void stop() {
        handler.removeCallbacks(this);
        filter(true);
        try {
            service.unregisterReceiver(this);
        } catch (RuntimeException ignored) {
        }
    }

    private void filter(boolean on) {
        if (applied && filtering == on) return;
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null) return;
        // Without the flag no more keys come, the UP of a button held right now included.
        if (!on) RemoteKeys.release(service);
        info.flags = flags(info.flags, on);
        service.setServiceInfo(info);
        applied = true;
        filtering = on;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        // The Look panel's switch, read on each change: both run in this process, so it takes effect at once.
        if (!service.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getBoolean(Config.LOOK_VOLUME_RAMP, true)) {
            handler.removeCallbacks(this);
            filter(true);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (filtering) burstStart = now;
        // Past this, stop extending. The callback already posted turns mapping back on.
        if (burstStart != 0 && now - burstStart > MAX_PAUSE_MS) return;
        filter(false);
        handler.removeCallbacks(this);
        handler.postDelayed(this, PAUSE_MS);
    }

    /** The pause ran out with no further volume change: mapped buttons work again. */
    @Override
    public void run() {
        filter(true);
        burstStart = 0;
    }
}
