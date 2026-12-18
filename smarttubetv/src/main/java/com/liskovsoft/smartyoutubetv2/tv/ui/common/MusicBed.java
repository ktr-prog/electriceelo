package com.liskovsoft.smartyoutubetv2.tv.ui.common;

import android.content.Context;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * The music of the search screen (Oma & Opa): it comes in as the start screen's pieces go out, loops while the search is open, and goes
 * out again when the search is left (back to the pieces) or a video is opened. Where it left off, it goes on the next time. The music
 * is built into the app (asset search_music.opus, added by the build; without it: no music).
 */
public final class MusicBed {
    private static final String TAG = "MusicBed";
    private static final String ASSET = "search_music.opus";
    private static final float VOLUME = 0.5f;
    private static final long FADE_IN_MS = 1500, FADE_OUT_MS = 1200;
    private static final Handler sUi = new Handler(Looper.getMainLooper());
    private static MediaPlayer sPlayer;
    private static boolean sWanted;
    private static float sLevel;
    private static long sFadeStart;
    private static float sFadeFrom;
    private static boolean sFadingIn;

    private MusicBed() {
    }

    // what wants the music now: "search" (the search is open), "pause" (a video paused), "browse" (the start screen without pieces);
    // it plays while anything wants it ("wenn nichts anderes spielt"), a moment later when that ends (a change of screens doesn't stop it)
    private static final java.util.Set<String> sReasons = new java.util.HashSet<>();
    private static Context sApp;
    private static final Runnable sApply = () -> {
        if (!sReasons.isEmpty()) {
            if (sApp != null) start(sApp);
        } else {
            stop();
        }
    };

    public static void want(Context context, String reason, boolean on) {
        if (context != null) sApp = context.getApplicationContext();
        boolean changed = on ? sReasons.add(reason) : sReasons.remove(reason);
        if (!changed) return;
        sUi.removeCallbacks(sApply);
        sUi.postDelayed(sApply, on ? 0 : 400);
    }

    public static void start(Context context) {
        sWanted = true;
        Context app = context.getApplicationContext();
        if (sPlayer == null) {
            new Thread(() -> {
                File f = file(app);
                if (f == null) {
                    return;
                }
                sUi.post(() -> {
                    if (sPlayer != null || !sWanted) return;
                    try {
                        MediaPlayer p = new MediaPlayer();
                        p.setDataSource(f.getPath());
                        p.setLooping(true);
                        p.setVolume(0f, 0f);
                        p.setOnPreparedListener(mp -> {
                            if (sPlayer != mp) return;
                            if (sWanted) {
                                mp.start();
                                fade(true);
                            }
                        });
                        sPlayer = p;
                        p.prepareAsync();
                    } catch (Exception e) {
                        Log.w(TAG, "music: " + e);
                    }
                });
            }, "music-bed").start();
            return;
        }
        try {
            if (!sPlayer.isPlaying()) sPlayer.start();
        } catch (Exception ignored) {
        }
        fade(true);
    }

    public static void stop() {
        sWanted = false;
        if (sPlayer != null) fade(false);
    }

    private static void fade(boolean in) {
        sFadingIn = in;
        sFadeFrom = sLevel;
        sFadeStart = android.os.SystemClock.uptimeMillis();
        sUi.removeCallbacks(sTick);
        sUi.post(sTick);
    }

    private static final Runnable sTick = new Runnable() {
        @Override
        public void run() {
            MediaPlayer p = sPlayer;
            if (p == null) return;
            long t = android.os.SystemClock.uptimeMillis() - sFadeStart;
            float k = Math.min(1f, t / (float) (sFadingIn ? FADE_IN_MS : FADE_OUT_MS));
            sLevel = sFadingIn ? sFadeFrom + (1f - sFadeFrom) * k : sFadeFrom * (1f - k);
            float v = VOLUME * sLevel * sLevel;
            try {
                p.setVolume(v, v);
            } catch (Exception ignored) {
            }
            if (k < 1f) {
                sUi.postDelayed(this, 40);
            } else if (!sFadingIn) {
                try {
                    p.pause();               // goes on from here the next time
                } catch (Exception ignored) {
                }
            }
        }
    };

    /** the music as a file (MediaPlayer reads it from there; the asset in the app is packed) */
    private static File file(Context context) {
        //noinspection ResultOfMethodCallIgnored
        new File(context.getFilesDir(), ASSET).delete();             // the first, bigger copy
        File f = new File(context.getFilesDir(), "v2_" + ASSET);
        if (f.isFile() && f.length() > 0) return f;
        File tmp = new File(context.getFilesDir(), "v2_" + ASSET + ".tmp");
        try (InputStream in = context.getAssets().open(ASSET); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[256 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return null;
        }
        return tmp.renameTo(f) ? f : null;
    }
}
