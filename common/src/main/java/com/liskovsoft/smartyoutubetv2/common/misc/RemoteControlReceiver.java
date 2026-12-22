package com.liskovsoft.smartyoutubetv2.common.misc;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

public class RemoteControlReceiver extends BroadcastReceiver {
    private static final String TAG = RemoteControlReceiver.class.getSimpleName();

    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, "Initializing remote control listener...");

        // Electric Eel (Oma & Opa): the TV started: the app opens by itself (when it isn't the TV's start screen already, which opens
        // anyway). Android lets an app open itself from here only with "over other apps" allowed (SYSTEM_ALERT_WINDOW): else tried
        // in vain, no harm.
        String action = intent != null ? intent.getAction() : null;
        if (action != null && (action.endsWith("BOOT_COMPLETED") || action.endsWith("QUICKBOOT_POWERON"))) {
            try {
                Intent open = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
                Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                android.content.pm.ResolveInfo current = context.getPackageManager().resolveActivity(home, 0);
                boolean isHome = current != null && current.activityInfo != null
                        && context.getPackageName().equals(current.activityInfo.packageName);
                if (open != null && !isHome) {
                    open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(open);
                }
            } catch (Throwable e) {
                Log.e(TAG, "autostart: " + e);
            }
        }

        // Fix unload from the memory on some devices?
        // NOTE: Starting from Android 12 (api 31) foreground service with type 'connectedDevice' not supported
        // Use 'mediaPlayback' type instead
        try {
            Utils.updateRemoteControlService(context);
        } catch (Exception e) {
            // ForegroundServiceStartNotAllowedException: startForegroundService() not allowed due to mAllowStartForeground false (Android 12)
            e.printStackTrace();
        }
    }
}
