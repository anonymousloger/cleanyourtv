package com.gathin.tvhome;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * logo_tiles: the finished mark of each app, kept in the app's cache folder so a rebuild of the tiles does not
 * draw, scan and rebuild every banner again. Without it Home spent about 2.3 s of its main thread on every
 * rebuild, and a rebuild is what a wake from standby does (onTrimMemory drops the tiles, and package broadcasts
 * that follow rebuild them again), so the TV hung for seconds each time it woke. A hit also skips loading the
 * app's banner or icon.
 *
 * An entry is one PNG named for the app, its last update time, where its artwork comes from and the mask's
 * version, with the glow colour sampled from the artwork at the end of the name. An app that updates, or a theme
 * that changes its banner, has a new name, so the old file is never read for it. Files nothing asked for in a
 * rebuild are removed by {@link #sweep()}.
 */
final class LogoCache {
    /** Bump when LogoMask draws differently, so every cached mark is made again. */
    static final int VERSION = 1;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();

    /** A cached mark and the glow colour that was sampled from the artwork it came from. */
    static final class Hit {
        final Drawable mark;
        final int ambient;

        Hit(Drawable mark, int ambient) {
            this.mark = mark;
            this.ambient = ambient;
        }
    }

    private final File dir;
    private final PackageManager pm;
    /** name without the glow colour -> the file for it. */
    private final Map<String, File> files = new HashMap<>();
    private final Set<String> used = new HashSet<>();

    LogoCache(Context context) {
        dir = new File(context.getCacheDir(), "logo");
        pm = context.getPackageManager();
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            String name = f.getName();
            int cut = name.lastIndexOf('_');
            if (name.endsWith(".png") && cut > 0) files.put(name.substring(0, cut), f);
        }
    }

    /** The key for a package's mark, or null when its update time cannot be read (then nothing is cached). */
    String key(String pkg, String source) {
        try {
            long updated = pm.getPackageInfo(pkg, 0).lastUpdateTime;
            return (pkg + "-" + updated + "-" + source + "-v" + VERSION + "-" + LogoMask.W + "x" + LogoMask.H)
                    .replaceAll("[^A-Za-z0-9._-]", "_");
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return null;
        }
    }

    Hit get(String key, Resources res) {
        File f = files.get(key);
        if (f == null) return null;
        used.add(key);
        try {
            Bitmap bitmap = BitmapFactory.decodeFile(f.getPath());
            if (bitmap == null) {
                files.remove(key);
                f.delete();
                return null;
            }
            String name = f.getName();
            int ambient = (int) Long.parseLong(name.substring(name.lastIndexOf('_') + 1, name.length() - 4), 16);
            return new Hit(LogoMask.wrap(res, bitmap), ambient);
        } catch (RuntimeException e) {
            files.remove(key);
            f.delete();
            return null;
        }
    }

    /** Remembers a mark just made; the file is written off the main thread. */
    void put(String key, Drawable mark, int ambient) {
        if (!(mark instanceof android.graphics.drawable.BitmapDrawable)) return;
        final Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable) mark).getBitmap();
        final File target = new File(dir, key + "_" + String.format("%08x", ambient) + ".png");
        used.add(key);
        files.put(key, target);
        WRITER.execute(() -> {
            File tmp = new File(dir, key + ".tmp");
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return;
                }
                if (!tmp.renameTo(target)) tmp.delete();
            } catch (java.io.IOException | RuntimeException e) {
                tmp.delete();
            }
        });
    }

    /** After a rebuild of every tile: drops the marks of apps that are gone, updated or no longer shown. */
    void sweep() {
        File[] all = dir.listFiles();
        if (all != null) {
            for (File f : all) {
                String name = f.getName();
                int cut = name.lastIndexOf('_');
                if (name.endsWith(".png") && cut > 0 && used.contains(name.substring(0, cut))) continue;
                if (name.endsWith(".png") || name.endsWith(".tmp")) {
                    // A write still in flight has its key in `used`; anything else is stale.
                    if (name.endsWith(".tmp") && used.contains(name.substring(0, name.length() - 4))) continue;
                    f.delete();
                }
            }
        }
        files.keySet().retainAll(used);
        used.clear();
    }
}
