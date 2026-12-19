package com.liskovsoft.smartyoutubetv2.common.offline;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.provider.Settings;
import android.util.Log;

import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

/**
 * Electric Eel for Oma & Opa: the settings it starts with, set once also on an app that was installed before (no clock and no end time
 * in the player, 480p for the quickest start), and the Wi-Fi settings once when the app starts without a line.
 */
public final class OmaOpaSetup {
    private static final String TAG = "OmaOpaSetup";
    private static boolean sNetChecked;
    private static boolean sRemoteStarted;

    private OmaOpaSetup() {
    }

    private static volatile boolean sReady;
    private static boolean sPreloading;

    /** what the app reads at its start is read (see preload) */
    public static boolean isReady() {
        return sReady;
    }

    /**
     * Read off the screen's thread, before the start screen shows (a short loading screen covers it, see ModernBrowseActivity): the
     * app's stores from the disk (History, Start, the saved videos, SponsorBlock), the pictures kept, the History kept outside the app
     * (after a new install: a file to unpack). On the screen's thread, all that made the menus stick at first.
     */
    public static synchronized void preload(Context context) {
        if (sPreloading) return;
        sPreloading = true;
        Context app = context.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                for (String name : new String[] {"home_cache", "local_history", "video_backups", "sponsor_cache"}) {
                    app.getSharedPreferences(name, Context.MODE_PRIVATE).getAll();
                }
                CoverStore.warmUp();
                LocalHistory.init(app);
                VideoBackups.init(app);
                VideoBackups.byPlays(app);
                LocalHistory.videos(app);
                VideoBackups.fixTitles(app);        // saved videos without a title (file name or YouTube)
            } catch (Throwable e) {
                Log.w(TAG, "preload: " + e);
            }
            sReady = true;
        }, "preload");
        t.setPriority(Thread.NORM_PRIORITY + 1);
        t.start();
    }

    public static void apply(Context context) {
        preload(context);
        SharedPreferences p = context.getSharedPreferences("video_backups", Context.MODE_PRIVATE);
        if (!p.getBoolean("setup_v1", false)) {
            try {
                PlayerData pd = PlayerData.instance(context);
                pd.setClockEnabled(false);
                pd.setGlobalClockEnabled(false);
                pd.setGlobalEndingTimeEnabled(false);
                pd.setEndingTimeEnabled(false);
                pd.setFormat(pd.getDefaultVideoFormat());
                GeneralData.instance(context).setGlobalClockEnabled(false);
            } catch (Throwable t) {
                Log.w(TAG, "setup: " + t);
            }
            p.edit().putBoolean("setup_v1", true).apply();
        }
        if (!p.getBoolean("setup_v2", false)) {
            try {
                GeneralData gd = GeneralData.instance(context);
                gd.setScreensaverTimeoutMs(GeneralData.SCREENSAVER_TIMEOUT_NEVER);   // no dimmed screen
                gd.setScreensaverDisabled(true);                                       // nor the TV's own screensaver over the app
            } catch (Throwable t) {
                Log.w(TAG, "setup v2: " + t);
            }
            p.edit().putBoolean("setup_v2", true).apply();
        }
        if (!p.getBoolean("setup_v3", false)) {
            try {
                // casting without a code: the TV shows in the YouTube app's cast list on the same Wi-Fi (DIAL), and the code works too
                com.liskovsoft.smartyoutubetv2.common.prefs.RemoteControlData rc =
                        com.liskovsoft.smartyoutubetv2.common.prefs.RemoteControlData.instance(context);
                rc.enableDeviceLink(true);
                rc.enableDial(true);
            } catch (Throwable t) {
                Log.w(TAG, "setup v3: " + t);
            }
            p.edit().putBoolean("setup_v3", true).apply();
        }
        if (!p.getBoolean("setup_v4", false)) {
            try {
                // no cards over the video (info cards, end screen)
                com.liskovsoft.smartyoutubetv2.common.prefs.InfoCardData.instance(context).setShowEnabled(false);
                com.liskovsoft.smartyoutubetv2.common.prefs.EndScreenData.instance(context).setShowEnabled(false);
            } catch (Throwable t) {
                Log.w(TAG, "setup v4: " + t);
            }
            p.edit().putBoolean("setup_v4", true).apply();
        }
        if (!p.getBoolean("setup_v5", false)) {
            try {
                // no picture in picture: the screens are one task (the player would leave it for a window of its own)
                com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData pd = com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData.instance(context);
                if (pd.getBackgroundMode() == com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData.BACKGROUND_MODE_PIP) {
                    pd.setBackgroundMode(com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData.BACKGROUND_MODE_DEFAULT);
                }
            } catch (Throwable t) {
                Log.w(TAG, "setup v5: " + t);
            }
            p.edit().putBoolean("setup_v5", true).apply();
        }
        if (!sRemoteStarted) {
            sRemoteStarted = true;
            try {
                com.liskovsoft.smartyoutubetv2.common.utils.Utils.updateRemoteControlService(context);
            } catch (Throwable t) {
                Log.w(TAG, "remote: " + t);
            }
        }
    }

    /** a network with internet (as Android sees it) */
    public static boolean isOnline(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm != null && cm.getActiveNetwork() != null ? cm.getNetworkCapabilities(cm.getActiveNetwork()) : null;
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable t) {
            return true;
        }
    }

    /** once per start of the app: without a line, the Wi-Fi settings of the device open (then never again until the next start) */
    public static void checkLine(Context context) {
        if (sNetChecked) {
            return;
        }
        sNetChecked = true;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm != null && cm.getActiveNetwork() != null ? cm.getNetworkCapabilities(cm.getActiveNetwork()) : null;
            boolean online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            if (!online) {
                Intent i = new Intent(Settings.ACTION_WIFI_SETTINGS);
                if (!(context instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
            }
        } catch (Throwable t) {
            Log.w(TAG, "line: " + t);
        }
    }
}
