package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;

/**
 * Electric Eel (Oma & Opa), an experiment: Just Dance dancers over the start screen, a new one with each piece (see DancerView). Their
 * videos (from the game's .bik, alpha-packed: the picture in the upper half, its transparency as grey in the lower half) come with
 * the app (assets/dancers: put in by the private build, not in this repository), and more can be put on the TV in Movies/ElectricEel
 * Tanz. At the bottom right on the start screen, big in the middle under a disco ball when the piece behind plays as the whole video.
 * On by default; the key 1 or the settings turn them off.
 * To take the experiment out: this class, DancerView, DiscoBall and their calls (search "Dancers.").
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

    public static final String FOLDER = "ElectricEel Tanz";
    /** a source in the app ("asset:dancers/x.mp4"); else a file's path */
    public static final String ASSET = "asset:";

    /** the dancers there are: the app's, and the TV's own in Movies/ElectricEel Tanz (looked at again each time) */
    public static synchronized List<String> all(Context context) {
        if (sAll == null) {
            sAll = new ArrayList<>();
            try {
                String[] names = context.getAssets().list(ASSETS);
                if (names != null) {
                    Arrays.sort(names);
                    for (String n : names) {
                        if (n.endsWith(".mp4")) sAll.add(ASSET + ASSETS + "/" + n);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        List<String> out = new ArrayList<>(sAll);
        java.io.File dir = new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_MOVIES), FOLDER);
        java.io.File[] files = dir.listFiles();
        if (files != null) {
            for (java.io.File f : files) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (f.isFile() && f.length() > 0 && n.endsWith(".mp4")) out.add(f.getPath());
            }
        }
        return out;
    }

    public static boolean any(Context context) {
        return !all(context).isEmpty();
    }

    /** the dancer's name ("…/conversation.mp4": "conversation") */
    private static String song(String path) {
        String n = path.substring(path.lastIndexOf('/') + 1);
        return n.toLowerCase(java.util.Locale.ROOT);
    }

    /** the next dancer: another than the last few (as far as there are others) */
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
        while (sRecentSongs.size() > Math.min(6, all.size() - 1)) sRecentSongs.removeFirst();
        return pick;
    }
}
