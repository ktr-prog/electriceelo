package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;

/**
 * Electric Eel (Oma & Opa): the dancer at the bottom right of the start screen (a figure drawn by the app, dancing to the piece behind:
 * see NeonDancer, BeatMap, BackdropClips). On by default; the key 1 or the settings turn her off.
 * To take her out: this class, NeonDancer, BeatMap and their calls (search "Dancers.").
 */
public final class Dancers {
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
}
