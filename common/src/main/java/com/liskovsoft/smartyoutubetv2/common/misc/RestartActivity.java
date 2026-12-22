package com.liskovsoft.smartyoutubetv2.common.misc;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

/**
 * Electric Eel (Oma & Opa): "App neu starten" (see AppDataSourceManager). Runs in a process of its own (":restart"): it ends the
 * app's process, opens the app again (a fresh process), and ends itself. (From inside the app's own process, the new start would land
 * in the process about to end.)
 */
public class RestartActivity extends Activity {
    private static final String EXTRA_PID = "pid";

    public static void restart(Context context) {
        Intent i = new Intent(context, RestartActivity.class);
        i.putExtra(EXTRA_PID, Process.myPid());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int pid = getIntent().getIntExtra(EXTRA_PID, -1);
        if (pid > 0) {
            Process.killProcess(pid);
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (open != null) {
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(open);
        }
        finish();
        Runtime.getRuntime().exit(0);
    }
}
