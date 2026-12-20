package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;

/**
 * Electric Eel (Oma & Opa), an experiment: Just Dance dancers over the start screen, one mashup block after the other (see
 * DancerView). Their blocks come with the app (assets/dancers: put in by the private build, not in this repository): short videos, the
 * picture in the upper two thirds, its transparency in the lower third. Small at the top right on the start screen, big in the middle
 * with a spotlight when the piece behind plays as the whole video. On by default; the key 1 or the settings turn them off.
 * To take the experiment out: this class, DancerView, Spotlight and their calls (search "Dancers.").
 */
public final class Dancers {
    public static final String ASSETS = "dancers";
    private static final Random RANDOM = new Random();
    private static final LinkedList<String> sRecentSongs = new LinkedList<>();
    private static List<String> sAll;
    /** the start screen, told of a toggle (see BackdropClips) */
    public static volatile Runnable sChanged;

    private Dancers() {
    }

    public static boolean isOn(Context context) {
        return context.getSharedPreferences("dancers", Context.MODE_PRIVATE).getBoolean("on", true);
    }

    /** @return on after the toggle */
    public static boolean toggle(Context context) {
        boolean on = !isOn(context);
        context.getSharedPreferences("dancers", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply();
        Runnable changed = sChanged;
        if (changed != null) changed.run();
        return on;
    }

    /** the blocks there are (asset paths) */
    public static synchronized List<String> all(Context context) {
        if (sAll == null) {
            sAll = new ArrayList<>();
            try {
                String[] names = context.getAssets().list(ASSETS);
                if (names != null) {
                    Arrays.sort(names);
                    for (String n : names) {
                        if (n.endsWith(".mp4")) sAll.add(ASSETS + "/" + n);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return sAll;
    }

    public static boolean any(Context context) {
        return !all(context).isEmpty();
    }

    /** the song a block is from ("beauty_136.mp4": "beauty") */
    private static String song(String path) {
        String n = path.substring(path.lastIndexOf('/') + 1);
        int u = n.lastIndexOf('_');
        return u > 0 ? n.substring(0, u) : n;
    }

    /** the next block, as in a mashup: from another song than the last few */
    @Nullable
    public static synchronized String next(Context context) {
        List<String> all = all(context);
        if (all.isEmpty()) return null;
        String pick = null;
        for (int i = 0; i < 12; i++) {
            pick = all.get(RANDOM.nextInt(all.size()));
            if (!sRecentSongs.contains(song(pick))) break;
        }
        sRecentSongs.addLast(song(pick));
        while (sRecentSongs.size() > 6) sRecentSongs.removeFirst();
        return pick;
    }
}
