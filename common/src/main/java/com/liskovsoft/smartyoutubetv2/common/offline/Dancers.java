package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.os.Environment;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Electric Eel (Oma & Opa), an experiment: dancers over the start screen's pieces (see DancerView). Their videos are the TV's own
 * (not in the app): alpha-packed MP4s (the picture on top, its transparency as grey below) in Movies/ElectricEel Tanz (kept across
 * new installs) or in the app's own folder (Android/data/&lt;app&gt;/files/Tanz). On by default; a key or the settings turn them off.
 * To take the experiment out: this class, DancerView and their few calls (search "Dancers.").
 */
public final class Dancers {
    public static final String FOLDER = "ElectricEel Tanz";
    private static final Random RANDOM = new Random();
    private static String sLast;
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

    /** all the dancers' videos there are */
    public static List<File> all(Context context) {
        List<File> out = new ArrayList<>();
        List<File> dirs = new ArrayList<>();
        dirs.add(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER));
        File own = context.getExternalFilesDir(null);
        if (own != null) dirs.add(new File(own, "Tanz"));
        for (File d : dirs) {
            File[] files = d.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (f.isFile() && f.length() > 0 && (n.endsWith(".mp4") || n.endsWith(".webm"))) out.add(f);
            }
        }
        return out;
    }

    /** a dancer for the next piece: another than the last one, if there's more than one */
    @Nullable
    public static File next(Context context) {
        List<File> all = all(context);
        if (all.isEmpty()) return null;
        if (all.size() > 1 && sLast != null) {
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).getPath().equals(sLast)) all.remove(i);
            }
        }
        File f = all.get(RANDOM.nextInt(all.size()));
        sLast = f.getPath();
        return f;
    }
}
